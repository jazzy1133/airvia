package com.opus.airvia

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Android glue for [CrashLog] (1.3.17): the crash file lives in the
 * app's private files dir; version/device facts come from the
 * package manager and Build. Called from MainActivity and
 * CastService onCreate — [CrashLog.init] installs the handler once
 * and writes one start marker per process, so calling it from both
 * entry points is safe. Never throws: a logger must not break
 * startup.
 */
object CrashLogAndroid {

    fun init(ctx: Context) {
        try {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            @Suppress("DEPRECATION")
            val vc = pi.versionCode
            CrashLog.init(
                sink = FileLogSink(File(ctx.filesDir, "crash-log.txt")),
                versionName = pi.versionName ?: "?",
                versionCode = vc,
                deviceInfo = "${Build.MANUFACTURER} ${Build.MODEL} · " +
                    "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                logTail = { LogBus.snapshot() },
            )
        } catch (_: Throwable) {
            // Startup must never break on the logger.
        }
    }
}
