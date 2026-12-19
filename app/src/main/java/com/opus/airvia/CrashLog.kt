package com.opus.airvia

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Crash log (1.3.17): uncaught exceptions are written to a local
 * file — stack trace plus the tail of the in-memory log, which
 * otherwise dies with the process — so the next launch's diagnostics
 * bundle (Log tab copy/share) carries the crash with it. Modelled on
 * Boxless's CrashLog: local file only, no network code, the log
 * leaves the device only when the user shares it.
 *
 * The writer sits behind the small [LogSink] seam so the formatting,
 * trimming and handler-delegation logic is JVM-testable. The Android
 * glue (file location, version/device facts) lives in
 * CrashLogAndroid.kt; this file is the pure core.
 *
 * The logger must never be able to crash the app itself: every
 * public entry point swallows Throwable from its own I/O, and the
 * handler always delegates to the previously installed default
 * handler after writing — the process still dies normally.
 */
interface LogSink {
    /** Whole current content, "" when empty/unreadable. */
    fun readAll(): String

    /** Replace the whole content. */
    fun writeAll(text: String)

    /** Append text verbatim. */
    fun append(text: String)
}

/** Real sink: a single plain-text file on disk. */
class FileLogSink(private val file: File) : LogSink {
    override fun readAll(): String =
        try {
            if (file.isFile) file.readText(Charsets.UTF_8) else ""
        } catch (t: Throwable) {
            ""
        }

    override fun writeAll(text: String) {
        file.parentFile?.mkdirs()
        file.writeText(text, Charsets.UTF_8)
    }

    override fun append(text: String) {
        file.parentFile?.mkdirs()
        file.appendText(text, Charsets.UTF_8)
    }
}

object CrashLog {

    /** Hard cap: once the file grows past this, it is trimmed … */
    const val MAX_BYTES = 256 * 1024

    /** … back to roughly this much, cutting only at entry boundaries. */
    const val KEEP_BYTES = 128 * 1024

    /** Every entry begins with this header marker at the start of a line. */
    private const val HEADER = "========== ["

    /** Crash entries carry this marker in their header title. */
    private const val CRASH_MARKER = "] CRASH in thread"

    @Volatile
    private var sink: LogSink? = null

    @Volatile
    private var appVersion = "?"

    @Volatile
    private var deviceInfo = ""

    /** Tail of the in-memory log at crash time (LogBus snapshot). */
    @Volatile
    private var logTail: () -> List<String> = { emptyList() }

    @Volatile
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    @Volatile
    private var handlerInstalled = false

    @Volatile
    private var startMarkerWritten = false

    /**
     * Last-resort process kill, used only if there was NO previous
     * default handler to delegate to (does not happen on Android,
     * where the runtime always installs one). The pure-JVM default
     * just exits; tests replace it.
     */
    @Volatile
    var fallbackKill: () -> Unit = { kotlin.system.exitProcess(10) }

    private val lock = Any()

    /**
     * Wire the logger to [sink]: installs the uncaught-exception
     * handler (first call only — the previously installed default
     * handler is captured once and always delegated to) and appends
     * one app-start marker per process. Safe to call from both the
     * activity and the service.
     */
    fun init(
        sink: LogSink,
        versionName: String,
        versionCode: Int,
        deviceInfo: String,
        logTail: () -> List<String> = { emptyList() },
    ) {
        this.sink = sink
        this.deviceInfo = deviceInfo
        this.logTail = logTail
        appVersion = "v$versionName ($versionCode)"
        if (!handlerInstalled) {
            try {
                val prev = Thread.getDefaultUncaughtExceptionHandler()
                val handler = Thread.UncaughtExceptionHandler { thread, error ->
                    // Write FIRST, synchronously — the process is dying.
                    try {
                        appendEntry(formatCrash(thread.name, error))
                    } catch (t: Throwable) {
                        // The logger must never make a crash worse.
                    }
                    // Then die normally: the system handler prints
                    // the trace and kills the process. No swallowing,
                    // no restart loop.
                    val p = previousHandler
                    if (p != null) {
                        p.uncaughtException(thread, error)
                    } else {
                        try {
                            fallbackKill()
                        } catch (t: Throwable) {
                            // Nothing sensible left to do.
                        }
                    }
                }
                previousHandler = prev
                Thread.setDefaultUncaughtExceptionHandler(handler)
                handlerInstalled = true
            } catch (t: Throwable) {
                // Even handler installation must not break startup.
            }
        }
        if (!startMarkerWritten) {
            startMarkerWritten = true
            appendEntry(formatStart(versionName, versionCode))
        }
    }

    /** "=== app start <timestamp> v<version>" launch marker. */
    fun formatStart(versionName: String, versionCode: Int): String =
        header("app start v$versionName ($versionCode)")

    /**
     * Full crash entry: UTC time, version, thread, device, trace +
     * causes, then the in-memory log tail that led up to it.
     */
    fun formatCrash(threadName: String, error: Throwable): String {
        val sw = StringWriter()
        error.printStackTrace(PrintWriter(sw))
        val sb = StringBuilder()
        sb.append(header("CRASH in thread \"$threadName\" — Airvia $appVersion"))
        if (deviceInfo.isNotEmpty()) sb.append("\nDevice: ").append(deviceInfo)
        sb.append('\n').append(sw.toString().trimEnd())
        val tail = try {
            logTail()
        } catch (t: Throwable) {
            emptyList()
        }
        if (tail.isNotEmpty()) {
            sb.append("\n--- log tail before crash ---\n")
            sb.append(tail.joinToString("\n"))
        }
        return sb.toString()
    }

    /**
     * The most recent crash entry in the file, or null when none was
     * ever saved. Read by the diagnostics bundle so a shared log
     * carries the previous crash with it.
     */
    fun lastCrashText(): String? {
        val content = try {
            sink?.readAll() ?: return null
        } catch (t: Throwable) {
            return null
        }
        if (content.isEmpty()) return null
        val idx = content.lastIndexOf(CRASH_MARKER)
        if (idx < 0) return null
        val start = content.lastIndexOf(HEADER, idx)
        if (start < 0) return null
        return content.substring(start).trimEnd().ifEmpty { null }
    }

    /**
     * Append one entry, trimming first if the file would exceed
     * [MAX_BYTES]. Entries are joined by a single newline and the
     * file never ends mid-entry. Package-visible for the JVM tests.
     */
    internal fun appendEntry(entry: String) {
        val s = sink ?: return
        try {
            synchronized(lock) {
                val existing = try {
                    s.readAll()
                } catch (t: Throwable) {
                    ""
                }
                val base = existing.trimEnd('\n')
                val combined = if (base.isEmpty()) entry else base + "\n" + entry
                if (utf8Size(combined) > MAX_BYTES) {
                    s.writeAll(trimToEntries(combined, KEEP_BYTES))
                } else if (base.isEmpty()) {
                    s.append(entry)
                } else {
                    s.append("\n" + entry)
                }
            }
        } catch (t: Throwable) {
            // Logging must never crash the app.
        }
    }

    /**
     * Cut [content] down so its tail fits in ~[keepBytes], keeping
     * whole entries only: the result always starts at an entry
     * header, and a single oversized newest entry is kept entire
     * rather than cut.
     */
    internal fun trimToEntries(content: String, keepBytes: Int): String {
        val starts = ArrayList<Int>()
        var i = content.indexOf(HEADER)
        while (i >= 0) {
            if (i == 0 || content[i - 1] == '\n') starts.add(i)
            i = content.indexOf(HEADER, i + 1)
        }
        if (starts.size <= 1) return content
        var chosen = starts[starts.size - 1]
        for (s in starts) {
            if (utf8Size(content.substring(s)) <= keepBytes) {
                chosen = s
                break
            }
        }
        return content.substring(chosen)
    }

    // ------------------------------------------------------------ helpers

    private fun header(title: String): String =
        HEADER + utcNow() + "] " + title + " =========="

    private fun utcNow(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date())
    }

    private fun utf8Size(s: String): Int = s.toByteArray(Charsets.UTF_8).size
}
