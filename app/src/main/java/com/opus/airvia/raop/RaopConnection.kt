package com.opus.airvia.raop

import com.opus.airvia.LipSync
import com.opus.airvia.LogBus
import com.opus.airvia.ap2.AppleSenderHeaders
import com.opus.airvia.ap2.X25519
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.random.Random

/**
 * One RAOP (AirPlay 1 audio) session to a speaker: RTSP handshake
 * (OPTIONS → ANNOUNCE → SETUP → RECORD), paced RTP carrying verbatim ALAC
 * frames (AES-128-CBC encrypted in RSA/et=1 mode, plain in clear/et=0 mode),
 * timing requests/replies, 1-second sync packets,
 * 15-second OPTIONS heartbeat, volume, FLUSH-pause and TEARDOWN.
 *
 * Protocol details follow the RAOP reverse-engineering notes in
 * docs/raop-sender.md. Timing/sync byte layouts are the standard RAOP
 * reconstruction; they are marked where they must be confirmed against a
 * real HomePod.
 *
 * Threading: all RTSP exchanges are serialized on [rtspLock]. Audio
 * sending, timing, retransmit replies and heartbeat each run on their own
 * thread. Call [teardown] to stop everything.
 */
class RaopConnection(
    private val host: String,
    private val port: Int = 5000,
    private val localIp: String,
    /**
     * True = classic RSA mode (et=1): ANNOUNCE carries a=rsaaeskey/a=aesiv
     * and RTP payloads are AES-128-CBC encrypted. False = clear mode
     * (et=0): no key lines in the SDP and RTP carries plain ALAC frames.
     * Chosen by RaopTransport from the speaker's TXT `et`; offering a mode
     * the speaker didn't advertise gets the ANNOUNCE rejected with 406.
     */
    private val encryptAudio: Boolean = true,
    /**
     * Send POST /auth-setup UPFRONT (after OPTIONS, before ANNOUNCE).
     * Since 1.3.17 (issue #14) the caller sets this only for the one
     * class proven to need it upfront — AirPort receivers with et=4
     * (pyatv/CenturyPlay gate; AirPort Express fw 7.8 403s ANNOUNCE
     * without it) — byte-identical to the 1.3.12 behaviour for them,
     * including continue-to-ANNOUNCE if the exchange fails. Every
     * other et=4 receiver (Denon, Sonos RAOP) uses [authSetupOn403]
     * instead: sending auth-setup upfront to a receiver that never
     * answers it (Denon AVR-X1000) burned the full 12 s read timeout
     * and continued on a possibly desynced socket. The name is kept
     * from 1.3.11; the gate decision itself is [authSetupMode].
     */
    private val requiresMfiAuth: Boolean = false,
    /**
     * Supplies the RAOP Digest password (the code shown on the
     * receiver's screen) when a 401 challenges us (1.3.16, issue
     * #13). Null = no prompt available (e.g. the doctor path) — a
     * 401 then fails exactly as before. Invoked at most once per
     * connection: the password is cached in-memory for the session
     * (never logged, never persisted) so later requests retry
     * silently. Set by the caller (CastEngine.runRaop) from the
     * RAOP-purpose PIN prompt.
     */
    private val passwordProvider: (() -> String?)? = null,
    /**
     * Send POST /auth-setup only if ANNOUNCE is refused with 403,
     * then retry ANNOUNCE once (1.3.17, issue #14 — the
     * pyatv/CenturyPlay pattern for non-AirPort et=4 receivers).
     * A receiver that answers ANNOUNCE 200 never sees auth-setup at
     * all. If the 403-triggered exchange itself fails or hangs, the
     * attempt fails cleanly — never continue past it on the same
     * socket (the desync that plausibly wedged the Denon). The 401
     * Digest retry (1.3.16) composes after the ANNOUNCE retry,
     * inside rtspExchange as before.
     */
    private val authSetupOn403: Boolean = false,
    /**
     * Legacy MFi AVR session (1.3.18, issue #14 round 2): only for
     * the exact AirTunes/141.9 signature
     * ([com.opus.airvia.RoutePolicy.legacyMfiAvr] — Denon AVR-X1000,
     * Pioneer VSX-529), whose RECORD is never answered by any
     * ack-gated sender (pyatv and libraop hang identically). The
     * session shape mirrors the senders that work on this class
     * (iTunes/AirMusic): POST /auth-setup as the very first request
     * in iTunes form (no OPTIONS, no X-Apple-* headers), ANNOUNCE
     * with a random Apple-Challenge and swapped o=/c=, rtptime
     * bounded < 2^30, and audio+sync starting if RECORD is
     * unanswered after ~2.5 s (a reader thread consumes the late
     * ack so the RTSP stream stays in sync). Auth-setup hang/error
     * throws [LegacyAuthSetupFailed] so the caller retries once
     * with today's plain session on a fresh socket. Every
     * non-gated receiver keeps today's bytes exactly.
     */
    private val legacyMfiSession: Boolean = false,
    /**
     * Which legacy shape to run (1.3.20, issue #14 round 3). Only
     * consulted when [legacyMfiSession] is true. Default
     * [LegacyAttempt.V1_AUTH_FIRST] is the exact 1.3.18/1.3.19
     * behaviour (auth-setup first, then ANNOUNCE) — the Tune toggle
     * "Legacy AVR session v2" OFF path. The v2 attempts are the
     * bounded ladder in [LegacyAttempt]; the caller (CastEngine)
     * runs them in order, each on a fresh socket, only for the
     * exact legacy gate. Non-gated receivers never see any of this.
     */
    private val legacyAttempt: LegacyAttempt = LegacyAttempt.V1_AUTH_FIRST,
) {
    /**
     * Legacy session shapes (1.3.20, issue #14 round 3). ChrisS85's
     * 1.3.19 log proved auth-setup-first is never answered by the
     * Denon, so the audio-early RECORD behind it never executed on
     * hardware. The v2 ladder finally runs it, then the two
     * remaining untried forms, each bounded and log-labelled:
     *  1. legacy shape with NO auth-setup (OPTIONS static challenge
     *     -> ANNOUNCE random challenge, swapped o=/c=, clear SDP ->
     *     SETUP -> audio-early RECORD);
     *  2. OPTIONS -> auth-setup (no X-Apple-*, static pyatv/OwnTone
     *     key body, 8 s cap) -> same legacy ANNOUNCE/SETUP/RECORD;
     *  3. RSA (rsaaeskey/aesiv SDP, encrypted audio) with the same
     *     legacy shape and audio-early RECORD, no auth-setup.
     * A RECORD that stays silent is NOT a failure of an attempt —
     * audio+sync start anyway and the session streams (that is the
     * hypothesis under test); the ladder only advances on a hard
     * handshake failure (ANNOUNCE/SETUP refused or timed out, fast
     * RECORD error, auth-setup hang in attempt 2).
     */
    enum class LegacyAttempt {
        /** 1.3.18/1.3.19: auth-setup first (CSeq 1), no OPTIONS. */
        V1_AUTH_FIRST,

        /** v2 attempt 1: OPTIONS, no auth-setup, clear, audio-early. */
        V2_NO_AUTH,

        /** v2 attempt 2: OPTIONS -> static-key auth-setup (8 s). */
        V2_OPTIONS_AUTH,

        /** v2 attempt 3: OPTIONS, no auth-setup, RSA, audio-early. */
        V2_RSA,
    }

    /**
     * The gated legacy auth-setup-first exchange hung or errored
     * (1.3.18, issue #14 round 2): the socket is already closed;
     * the caller retries once with a plain clear session on a
     * fresh socket, never continuing desynced on this one.
     */
    class LegacyAuthSetupFailed(message: String) : Exception(message)
    /** Supplies decoded 44.1 kHz stereo 16-bit PCM frames. */
    interface PcmSource {
        /**
         * Fill [left]/[right]. Returns sample count (> 0), -1 on end of
         * stream, or -2 when no data is available yet (poll again).
         */
        fun readFrame(left: ShortArray, right: ShortArray): Int
    }

    var pcmSource: PcmSource? = null

    // ---- RTSP ----
    // Internal (not private) so unit tests can inject a loopback socket
    // to verify refreshLocalIpFromSocket().
    internal var rtsp: Socket? = null
    private var rtspReader: BufferedReader? = null
    // ReentrantLock (not a monitor) since 1.3.18: the legacy
    // RECORD reader thread holds it across the ack wait while the
    // connect thread proceeds to start audio+sync.
    private val rtspLock = ReentrantLock()

    // Queued control changes (volume / metadata). The setters used to
    // run a synchronous RTSP exchange on the caller's (main) thread —
    // the same defect fixed in Ap2AudioSession 1.2.1. They now only
    // record the latest value; the heartbeat thread (this connection's
    // periodic RTSP owner) flushes them within ~250 ms.
    private val pendingVolumePct =
        java.util.concurrent.atomic.AtomicInteger(-1)
    private val pendingMetadata =
        java.util.concurrent.atomic.AtomicReference<Triple<String, String, String>?>(null)
    private var cseq = 0
    private val sessionId = Random.nextInt(1, Int.MAX_VALUE)
    // Digest auth state (1.3.16, issue #13): per-connection only,
    // never logged, never persisted. The password is cached after
    // the first prompt so later requests in the same session retry
    // silently; HA1 is keyed by realm (recomputed if the realm
    // changes). authPromptAllowed is true during connect() and
    // false after — the heartbeat thread must never prompt.
    private var cachedPassword: String? = null
    private var cachedHa1Realm: String? = null
    private var cachedHa1: String? = null
    // Winning Digest variant (1.3.19, issue #13 round 2): username
    // + hex case that a 401 challenge accepted on this connection,
    // so SETUP/RECORD/heartbeat reuse it instead of re-walking the
    // variant ladder. Null until a variant succeeds.
    private var cachedDigestUsername: String? = null
    private var cachedDigestUppercase: Boolean? = null
    @Volatile private var authPromptAllowed = true
    // Sender identity headers every classic RAOP sender (iTunes, lox-airplay-sender,
    // pyatv) puts on every RTSP request. The HomePod rejects handshakes missing them.
    private val dacpId: String = buildString {
        repeat(16) { append("0123456789ABCDEF"[Random.nextInt(16)]) }
    }
    private val activeRemote: Long = Random.nextLong(1, 4294967296L)
    /**
     * The RTSP session id assigned by the receiver in its SETUP response.
     * Null until SETUP succeeds — ANNOUNCE/SETUP must NOT carry a Session header.
     */
    internal var rtspSession: String? = null

    /**
     * The local IP used in the ANNOUNCE request URI and the SDP o=/c= lines.
     * Defaults to the constructor value, but [connect] refreshes it from the
     * actual RTSP socket's local address — the constructor value comes from
     * WifiManager, which returns 0.0.0.0 on Android 10+ without location
     * permission, and an ANNOUNCE to rtsp://0.0.0.0/... is rejected by the
     * receiver. Internal for unit tests.
     */
    internal var effectiveLocalIp: String = localIp

    // ---- RTP ----
    private var audioPort = 0
    /**
     * The receiver's control port, from the SETUP response Transport:
     * the destination for sync packets and retransmit replies. Internal
     * so unit tests can verify SETUP parsing. Zero when the receiver
     * named none (sync/resend then fall back as documented at the
     * call sites).
     */
    internal var controlPort = 0
    private var timingPort = 0
    private var rtpSocket: DatagramSocket? = null
    private var timingSocket: DatagramSocket? = null
    private val ssrc = Random.nextInt()
    private var seq = Random.nextInt(0, 65536)
    private var rtpTime = Random.nextInt()

    // Fixed sync epoch (see Ap2AudioPackets.syncNtp): the NTP paired
    // with rtpTime at RECORD. Sync packets derive their NTP from the
    // RTP timestamp through this anchor — never a fresh wall-clock
    // sample, which would rewrite the receiver's clock every second.
    @Volatile private var syncEpochNtp = 0L
    @Volatile private var syncEpochTs = 0

    /**
     * Per-speaker lip-sync trim (1.3.17, issue #8), ±500 ms: shifts
     * the sync mapping so this receiver plays later (positive) or
     * earlier (negative) — see [LipSync]. Read by the timing loop
     * for every sync packet, so slider changes apply live within a
     * second. 0 (default) leaves every sync packet byte-identical.
     */
    @Volatile
    var delayMs: Int = 0
        set(value) {
            field = LipSync.clamp(value)
        }

    private val running = AtomicBoolean(false)
    private val streaming = AtomicBoolean(false)
    private var senderThread: Thread? = null
    private var heartbeatThread: Thread? = null
    private var timingResponderThread: Thread? = null
    private var syncThread: Thread? = null
    private var retransmitThread: Thread? = null
    private var recordReaderThread: Thread? = null

    /** Legacy session: RECORD sent, ack not yet consumed (1.3.18). */
    @Volatile private var legacyRecordAckPending = false

    /** Legacy progress SET_PARAMETER queued until the RECORD ack
     *  frees the RTSP lock (1.3.18, issue #14 round 2). */
    private val pendingProgress = AtomicBoolean(false)

    /** Recent RTP packets by sequence number, for retransmit replies. */
    private val history = LinkedHashMap<Int, ByteArray>()
    private val historyLock = Any()

    private data class RtspResponse(
        val status: Int,
        val headers: Map<String, String>,
        val body: String? = null,
    )

    // ------------------------------------------------------------------
    // RTSP
    // ------------------------------------------------------------------

    private fun readResponse(): RtspResponse {
        val r = rtspReader ?: throw IOException("RTSP not connected")
        val statusLine = r.readLine() ?: throw IOException("RTSP closed by peer")
        val status = statusLine.split(" ").getOrNull(1)?.toIntOrNull()
            ?: throw IOException("bad RTSP status: $statusLine")
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = r.readLine() ?: break
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        // Capture (not just drain) any body — a 406 may carry an explanation.
        val len = headers["content-length"]?.toIntOrNull() ?: 0
        var left = len.toLong()
        val buf = CharArray(1024)
        val bodySb = StringBuilder()
        while (left > 0) {
            val n = r.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) break
            bodySb.append(buf, 0, n)
            left -= n
        }
        return RtspResponse(status, headers, bodySb.toString().takeIf { it.isNotEmpty() })
    }

    /** Serialize one RTSP request (pure — no I/O, unit-testable). */
    internal fun buildRtspRequest(
        method: String,
        uri: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        contentType: String? = null,
    ): String {
        val bytes = buildRtspRequestBytes(
            method, uri, headers, body?.toByteArray(Charsets.UTF_8), contentType)
        return String(bytes, Charsets.UTF_8)
    }

    /**
     * Byte-exact form of [buildRtspRequest]: the auth-setup body is
     * binary (0x01 + 32 raw key bytes) and must not pass through a
     * UTF-8 String round-trip. Internal so unit tests can verify the
     * request bytes. The String form above delegates here, so both
     * paths build identical heads.
     */
    internal fun buildRtspRequestBytes(
        method: String,
        uri: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        contentType: String? = null,
    ): ByteArray {
        cseq++
        val sb = StringBuilder()
        sb.append(method).append(' ').append(uri).append(" RTSP/1.0\r\n")
        sb.append("CSeq: ").append(cseq).append("\r\n")
        // Standard sender headers, exactly like iTunes / lox-airplay-sender.
        sb.append("User-Agent: ").append(USER_AGENT).append("\r\n")
        sb.append("DACP-ID: ").append(dacpId).append("\r\n")
        sb.append("Active-Remote: ").append(activeRemote).append("\r\n")
        sb.append("Client-Instance: ").append(dacpId).append("\r\n")
        // Sender identity real Apple senders put on every RTSP request
        // (1.3.11, issue #11) — Sonos 403s handshakes without them.
        // The gated legacy session (1.3.18, issue #14 round 2) drops
        // the trio: no iTunes/AirFoil/libraop/OwnTone auth-setup
        // carries it, and Airvia's 1.3.16 auth-setup with it was
        // itself never answered by the Denon.
        if (!legacyMfiSession) {
            for ((k, v) in AppleSenderHeaders.headers(sessionId.toString())) {
                sb.append(k).append(": ").append(v).append("\r\n")
            }
        }
        // The receiver assigns the session id in its SETUP response; never
        // send a Session header before that (a bogus one gets ANNOUNCE rejected).
        rtspSession?.let { sb.append("Session: ").append(it).append("\r\n") }
        for ((k, v) in headers) sb.append(k).append(": ").append(v).append("\r\n")
        if (body != null) {
            if (contentType != null) sb.append("Content-Type: ").append(contentType).append("\r\n")
            sb.append("Content-Length: ").append(body.size).append("\r\n")
        }
        sb.append("\r\n")
        val head = sb.toString().toByteArray(Charsets.UTF_8)
        return if (body != null) head + body else head
    }

    /** Extract the receiver-assigned session id from a SETUP response. */
    internal fun parseSessionId(headers: Map<String, String>): String =
        headers["session"]?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IOException("SETUP response missing Session header")

    private fun rtspExchange(
        method: String,
        uri: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        contentType: String? = null,
        authRetry: Boolean = true,
    ): RtspResponse {
        return rtspExchangeBytes(
            method, uri, headers, body?.toByteArray(Charsets.UTF_8), contentType, authRetry)
    }

    /** Binary-body form of [rtspExchange]: the auth-setup body is raw
     *  bytes, not text. The String form above delegates here.
     *
     *  Digest retry (1.3.16, issue #13): on a 401 carrying a Digest
     *  challenge, prompts once per connection (via [passwordProvider]),
     *  then retries the identical request with an `Authorization`
     *  header. Variant ladder (1.3.19, issue #13 round 2): the
     *  Prowise clone rejected the classic form (username `iTunes`,
     *  UPPERCASE hex) indistinguishably from a wrong code, so a
     *  second 401 retries the SAME entered code — never re-prompting
     *  — with lowercase hex, then (only for the clone-fingerprint
     *  realm `airplay`) username `AirPlay` + lowercase. Max 3
     *  authenticated attempts, each with the fresh nonce from the
     *  latest 401. The winning variant is cached per connection.
     *  A 401 without a parseable Digest challenge, a cancelled
     *  prompt, or a prompt from a thread that must not prompt
     *  (heartbeat) returns the original 401 response untouched.
     *  [authRetry] = false disables the retry entirely (TEARDOWN,
     *  /auth-setup).
     */
    private fun rtspExchangeBytes(
        method: String,
        uri: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        contentType: String? = null,
        authRetry: Boolean = true,
    ): RtspResponse {
        rtspLock.lock()
        try {
            val sock = rtsp ?: throw IOException("RTSP not connected")
            val resp = sendRtspRequest(sock, method, uri, headers, body, contentType)
            if (!authRetry || resp.status != 401) return resp
            var challenge = resp.headers["www-authenticate"] ?: return resp
            var parsed = parseWwwAuthenticate(challenge) ?: return resp
            var password = cachedPassword
            if (password == null) {
                if (!authPromptAllowed) return resp
                password = try {
                    passwordProvider?.invoke()
                } catch (_: Exception) {
                    null
                } ?: return resp
                cachedPassword = password
            }
            // Variant ladder: cached winner first (later requests in
            // the session), else classic form, lowercase, then the
            // realm-gated AirPlay username. Deduped, capped at 3
            // authenticated attempts total.
            val realm0 = parsed.first
            val variants = ArrayList<Pair<String, Boolean>>()
            val cachedUser = cachedDigestUsername
            val cachedUpper = cachedDigestUppercase
            if (cachedUser != null && cachedUpper != null) {
                variants.add(cachedUser to cachedUpper)
            }
            variants.add(DIGEST_USERNAME to true)
            variants.add(DIGEST_USERNAME to false)
            if (realm0 == "airplay") {
                variants.add(DIGEST_USERNAME_AIRPLAY to false)
            }
            val ladder = variants.distinct().take(3)
            for ((index, variant) in ladder.withIndex()) {
                val (username, uppercase) = variant
                val (realm, nonce) = parsed
                val qop = parseDigestQop(challenge)
                val cnonce = if (qop?.contains("auth") == true) {
                    buildString {
                        repeat(16) {
                            append("0123456789abcdef"[Random.nextInt(16)])
                        }
                    }
                } else {
                    null
                }
                val ha1 = if (cachedHa1Realm == realm && cachedHa1 != null &&
                    cachedDigestUsername == username &&
                    cachedDigestUppercase == uppercase
                ) {
                    cachedHa1!!
                } else {
                    md5Hex(
                        "$username:$realm:$password"
                            .toByteArray(Charsets.UTF_8),
                        uppercase,
                    )
                }
                LogBus.log(
                    "[raop] $method 401 — retrying with Digest auth " +
                        "(attempt ${index + 1}/${ladder.size}, " +
                        "username=$username, " +
                        "hex=${if (uppercase) "uppercase" else "lowercase"}, " +
                        "realm=\"$realm\", " +
                        "qop=${qop ?: "absent"})",
                )
                val authHeader = digestAuthorizationHa1(
                    username, realm, nonce, method, uri, ha1, qop,
                    cnonce, uppercase,
                )
                val retryResp = sendRtspRequest(
                    sock, method, uri,
                    headers + ("Authorization" to authHeader),
                    body, contentType,
                )
                if (retryResp.status != 401) {
                    // Cache the winning variant + HA1 for the rest
                    // of this connection (SETUP/RECORD/heartbeat).
                    cachedDigestUsername = username
                    cachedDigestUppercase = uppercase
                    cachedHa1 = ha1
                    cachedHa1Realm = realm
                    return retryResp
                }
                // Fresh nonce for the next variant, from this 401.
                val nextChallenge =
                    retryResp.headers["www-authenticate"] ?: break
                parsed = parseWwwAuthenticate(nextChallenge) ?: break
                challenge = nextChallenge
            }
            LogBus.log("[raop] $method 401 after auth — receiver rejected the code")
            throw IllegalStateException(
                "$method failed: 401 (receiver rejected the code — " +
                    "it may need a configured AirPlay password rather " +
                    "than the on-screen pairing code)",
            )
        } finally {
            rtspLock.unlock()
        }
    }

    /** One RTSP request/response round-trip (pure I/O, no auth logic). */
    private fun sendRtspRequest(
        sock: Socket,
        method: String,
        uri: String,
        headers: Map<String, String>,
        body: ByteArray?,
        contentType: String?,
    ): RtspResponse {
        writeRtspRequest(sock, method, uri, headers, body, contentType)
        val resp = readResponse()
        logRtspResponse(method, resp)
        return resp
    }

    /** Write one RTSP request without reading the response (the
     *  legacy RECORD path reads on its own reader thread, 1.3.18). */
    private fun writeRtspRequest(
        sock: Socket,
        method: String,
        uri: String,
        headers: Map<String, String>,
        body: ByteArray?,
        contentType: String?,
    ) {
        val request = buildRtspRequestBytes(method, uri, headers, body, contentType)
        // A binary body (auth-setup's raw key bytes) must not be
        // dumped into the log — log the head only, with the size.
        // The Digest response hash is likewise never logged.
        val logText = if (body != null && contentType == "application/octet-stream") {
            val headEnd = String(request, Charsets.UTF_8).indexOf("\r\n\r\n")
            val head = if (headEnd >= 0) String(request.copyOfRange(0, headEnd), Charsets.UTF_8) else ""
            "$head\n<${body.size}B binary body>"
        } else {
            String(request, Charsets.UTF_8).trimEnd()
                .replace(Regex("response=\"[^\"]*\""), "response=\"<redacted>\"")
        }
        LogBus.logBlock("RTSP → $method $uri", logText)
        sock.getOutputStream().write(request)
        sock.getOutputStream().flush()
    }

    private fun logRtspResponse(method: String, resp: RtspResponse) {
        val respDump = buildString {
            append("status=${resp.status}")
            for ((k, v) in resp.headers) {
                // The Digest challenge nonce is single-use; log its
                // presence, never its value.
                if (k == "www-authenticate") append("\n  $k: <digest challenge present>")
                else append("\n  $k: $v")
            }
            if (resp.body != null) append("\n  body: ${resp.body}")
        }
        LogBus.logBlock("RTSP ← $method", respDump)
    }

    /**
     * MFi authentication exchange (1.3.11, issue #11): Sonos receivers
     * (RAOP TXT `et` contains `4`) refuse session requests with 403
     * unless this runs first. Body is 0x01 (unencrypted) + a fresh
     * 32-byte Curve25519 public key; the response is ignored by design
     * (pyatv/OwnTone parity) — it only has to be READ so the RTSP
     * stream stays in sync, which rtspExchangeBytes does.
     */
    private fun authSetup(): Int {
        val resp = authSetupExchange(staticKey = false)
        LogBus.log("[raop] auth-setup -> ${resp.status} (MFi gate; response ignored)")
        return resp.status
    }

    /**
     * One /auth-setup exchange. [staticKey] selects the static
     * pyatv/OwnTone Curve25519 public key instead of a fresh
     * X25519 keypair (1.3.20, issue #14 round 3 attempt 2 — the
     * one body form never tried on the Denon; key content is
     * almost certainly not validated, but the trial must match
     * the documented OwnTone/PipeWire form exactly). The default
     * fresh-key form is byte-identical to before for every
     * existing caller (AirPort upfront, ANNOUNCE-403, v1 legacy).
     */
    private fun authSetupExchange(staticKey: Boolean): RtspResponse {
        val publicKey = if (staticKey) {
            STATIC_AUTH_SETUP_PUBLIC_KEY
        } else {
            X25519.generateKeyPair().publicKey
        }
        return rtspExchangeBytes(
            "POST", "/auth-setup", emptyMap(),
            buildAuthSetupBody(publicKey), "application/octet-stream",
            authRetry = false,
        )
    }

    /**
     * Legacy v2 attempt 2 auth-setup (1.3.20, issue #14 round 3):
     * OPTIONS has already run; this is the documented
     * OwnTone/PipeWire sequence — POST /auth-setup with no
     * X-Apple-* headers (legacy header suppression), the static
     * key body, and an 8 s read cap (documented old-firmware
     * replies take 1-2 s; the 3 s v1 cap may simply be short for
     * a waking MFi chip). A hang/error/non-200 closes the socket
     * and throws [LegacyAuthSetupFailed] so the caller advances
     * to attempt 3 on a fresh socket — never continue desynced
     * on this one. Proof line logs the response body size from
     * Content-Length (~1076 B = a real MFi answer).
     */
    private fun legacyAuthSetupAfterOptions() {
        val sock = rtsp ?: throw LegacyAuthSetupFailed(
            "legacy v2 attempt 2 auth-setup: not connected",
        )
        val prevTimeout = try { sock.soTimeout } catch (_: Exception) { 12_000 }
        try {
            sock.soTimeout = LEGACY_V2_AUTH_SETUP_TIMEOUT_MS
            val resp = authSetupExchange(staticKey = true)
            val bodyBytes = resp.headers["content-length"]?.toIntOrNull() ?: 0
            LogBus.log(
                "[raop] legacy v2 attempt 2: auth-setup -> " +
                    "${resp.status} (body ${bodyBytes}B)",
            )
            if (resp.status != 200) {
                throw LegacyAuthSetupFailed(
                    "legacy v2 attempt 2 auth-setup answered ${resp.status}",
                )
            }
        } catch (e: LegacyAuthSetupFailed) {
            try { sock.close() } catch (_: Exception) {}
            throw e
        } catch (e: Exception) {
            try { sock.close() } catch (_: Exception) {}
            throw LegacyAuthSetupFailed(
                "legacy v2 attempt 2 auth-setup failed: " +
                    "${e.message ?: e.javaClass.simpleName}",
            )
        } finally {
            try { sock.soTimeout = prevTimeout } catch (_: Exception) {}
        }
    }

    /**
     * Legacy auth-setup-first (1.3.18, issue #14 round 2): the
     * iTunes form — POST /auth-setup as literally the first request
     * (CSeq 1, no OPTIONS before it, no X-Apple-* headers via the
     * gated header suppression), read wait capped at 3 s. On hang
     * or error the socket is closed and [LegacyAuthSetupFailed] is
     * thrown so the caller retries once with today's plain session
     * on a fresh socket — never continue desynced on this one.
     */
    private fun legacyAuthSetupFirst() {
        val sock = rtsp ?: throw LegacyAuthSetupFailed("auth-setup-first: not connected")
        val prevTimeout = try { sock.soTimeout } catch (_: Exception) { 12_000 }
        try {
            sock.soTimeout = LEGACY_AUTH_SETUP_TIMEOUT_MS
            val status = authSetup()
            if (status != 200) {
                throw LegacyAuthSetupFailed("auth-setup-first answered $status")
            }
        } catch (e: LegacyAuthSetupFailed) {
            try { sock.close() } catch (_: Exception) {}
            throw e
        } catch (e: Exception) {
            try { sock.close() } catch (_: Exception) {}
            throw LegacyAuthSetupFailed(
                "auth-setup-first failed: ${e.message ?: e.javaClass.simpleName}",
            )
        } finally {
            try { sock.soTimeout = prevTimeout } catch (_: Exception) {}
        }
    }

    // Session URI uses the sender's local IP, like iTunes/lox-airplay-sender/pyatv.
    // Uses effectiveLocalIp: the real source IP of the RTSP socket, refreshed
    // in connect() — the constructor value may be 0.0.0.0 (see field docs).
    internal fun sessionUri() = "rtsp://$effectiveLocalIp/$sessionId"

    internal fun buildSdp(): String {
        // Fixed stream format every classic RAOP sender uses: 44.1 kHz,
        // stereo, 16-bit, 352 samples per ALAC frame.
        // Encrypted (et=1) mode carries the well-known fixed AES key/IV
        // triple: a=rsaaeskey is the AES key RSA-OAEP-wrapped with Apple's
        // public key (precomputed once — every receiver holds the same
        // private key), a=aesiv is the fixed IV. Matches lox-airplay-sender,
        // node-airplay-sender and node_airtunes byte-for-byte.
        // Clear (et=0) mode omits BOTH key lines — a receiver treats "both
        // absent" as unencrypted and "exactly one present" as a 456 error,
        // so sending only one of them is worse than sending neither.
        val keyLines = if (encryptAudio) {
            "a=rsaaeskey:${RaopCrypto.RSA_AES_KEY_B64}\r\n" +
                "a=aesiv:${RaopCrypto.aesIvB64()}\r\n"
        } else {
            ""
        }
        // Legacy session (1.3.18): o=/c= swapped, the AirMusic
        // session shape for this receiver class. Non-gated SDP is
        // byte-identical to OwnTone clear / CenturyPlay.
        val originIp = if (legacyMfiSession) host else effectiveLocalIp
        val connectIp = if (legacyMfiSession) effectiveLocalIp else host
        return "v=0\r\n" +
            "o=iTunes $sessionId 0 IN IP4 $originIp\r\n" +
            "s=iTunes\r\n" +
            "c=IN IP4 $connectIp\r\n" +
            "t=0 0\r\n" +
            "m=audio 0 RTP/AVP 96\r\n" +
            "a=rtpmap:96 AppleLossless\r\n" +
            "a=fmtp:96 352 0 16 40 10 14 2 255 0 0 44100\r\n" +
            keyLines
    }

    /**
     * Refresh [effectiveLocalIp] from the connected RTSP socket's real local
     * address. The constructor's localIp comes from WifiManager, which on
     * Android 10+ without ACCESS_FINE_LOCATION returns 0.0.0.0 — and an
     * ANNOUNCE to rtsp://0.0.0.0/... is rejected with 406. The socket's own
     * local address is always the true source IP and needs no permission.
     * Internal so unit tests can drive it with a loopback socket.
     */
    internal fun refreshLocalIpFromSocket() {
        val ip = try {
            rtsp?.localAddress?.hostAddress
        } catch (_: Exception) {
            null
        }
        effectiveLocalIp = resolveEffectiveIp(ip)
    }

    /**
     * Pick the IP to use for the ANNOUNCE URI/SDP. Only accepts IPv4: the
     * SDP uses "IN IP4" and classic RAOP is IPv4-only. Rejects blank,
     * "0.0.0.0" (WifiManager failure on Android 10+ without location
     * permission) and IPv6 (dual-stack networks) — keeping the current
     * value in those cases. Pure logic, unit-tested without sockets.
     */
    internal fun resolveEffectiveIp(candidate: String?): String {
        if (!candidate.isNullOrBlank() && candidate != "0.0.0.0" && ":" !in candidate) {
            return candidate
        }
        return effectiveLocalIp
    }

    internal fun parseTransport(header: String) {
        // e.g. RTP/AVP/UDP;unicast;interleaved=0-1;mode=record;
        //      server_port=6000;control_port=6001;timing_port=6002
        for (part in header.split(";")) {
            val kv = part.split("=")
            if (kv.size != 2) continue
            when (kv[0].trim()) {
                "server_port" -> audioPort = kv[1].trim().toIntOrNull() ?: 0
                "control_port" -> controlPort = kv[1].trim().toIntOrNull() ?: 0
                "timing_port" -> timingPort = kv[1].trim().toIntOrNull() ?: 0
            }
        }
        if (audioPort == 0) throw IOException("SETUP response missing server_port")
        // timing_port is optional on some receivers; fall back to audio+1.
        if (timingPort == 0) timingPort = audioPort + 1
    }

    /** Run the RTSP handshake through RECORD. Throws on failure. */
    fun connect() {
        LogBus.log("connect: TCP ${host}:${port}")
        // 3 s connect bound (1.3.18, issue #11 A4): explicit, where
        // Socket(host, port) had none — a silent-drop network could
        // hang the connect far beyond the clear-error budget.
        val sock = Socket()
        try {
            sock.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
        } catch (e: Exception) {
            try { sock.close() } catch (_: Exception) {}
            throw e
        }
        rtsp = sock.apply { soTimeout = 12_000 }
        rtspReader = BufferedReader(InputStreamReader(rtsp!!.getInputStream(), Charsets.UTF_8))
        // Use the socket's real source IP for the ANNOUNCE URI/SDP — the
        // constructor value may be 0.0.0.0 (WifiManager on Android 10+
        // without location permission), which the receiver rejects.
        refreshLocalIpFromSocket()
        LogBus.log("connect: localIp=$localIp effectiveLocalIp=$effectiveLocalIp")

        // Bind our UDP sockets and start the timing RESPONDER before
        // ANNOUNCE (1.3.18, issue #14 round 2, global): every
        // reference sender (pyatv, libraop, OwnTone, CenturyPlay)
        // answers timing requests from before the handshake; Airvia
        // was the only sender that could deadlock against a receiver
        // that waits for timing replies before answering RECORD.
        // The sync SENDER still starts only after the epoch anchors
        // at RECORD (see below) — no sync packet is ever sent before
        // the anchor exists, and no wire bytes change for receivers
        // that answer RECORD normally.
        rtpSocket = DatagramSocket().apply { soTimeout = 500 }
        timingSocket = DatagramSocket().apply { soTimeout = 500 }
        running.set(true)
        timingResponderThread = thread("raop-timing") { timingResponderLoop() }

        var resp: RtspResponse
        if (legacyMfiSession) {
            // Gated legacy session. ANNOUNCE always carries a random
            // Apple-Challenge and the swapped o=/c= SDP; what differs
            // per attempt is only what runs before it (1.3.20,
            // issue #14 round 3 — see LegacyAttempt):
            //  v1: auth-setup first in iTunes form, no OPTIONS
            //      (exact 1.3.18/1.3.19 bytes, toggle OFF);
            //  v2 attempt 1/3: OPTIONS (static challenge), no
            //      auth-setup at all — audio-early RECORD finally
            //      executes (attempt 3 differs only by RSA SDP);
            //  v2 attempt 2: OPTIONS, then static-key auth-setup
            //      with an 8 s cap, then ANNOUNCE.
            when (legacyAttempt) {
                LegacyAttempt.V1_AUTH_FIRST -> legacyAuthSetupFirst()
                LegacyAttempt.V2_NO_AUTH, LegacyAttempt.V2_RSA -> {
                    LogBus.log(
                        "[raop] legacy v2 attempt " +
                            "${if (legacyAttempt == LegacyAttempt.V2_RSA) 3 else 1}/3: " +
                            "legacy shape, no auth-setup" +
                            if (legacyAttempt == LegacyAttempt.V2_RSA) {
                                " (RSA rsaaeskey)"
                            } else {
                                " (clear)"
                            },
                    )
                    resp = rtspExchange(
                        "OPTIONS", "*",
                        mapOf("Apple-Challenge" to APPLE_CHALLENGE),
                    )
                    check(resp.status == 200) {
                        "OPTIONS failed: ${resp.status}"
                    }
                }
                LegacyAttempt.V2_OPTIONS_AUTH -> {
                    LogBus.log(
                        "[raop] legacy v2 attempt 2/3: OPTIONS -> " +
                            "auth-setup (static key, 8s cap) -> legacy shape",
                    )
                    resp = rtspExchange(
                        "OPTIONS", "*",
                        mapOf("Apple-Challenge" to APPLE_CHALLENGE),
                    )
                    check(resp.status == 200) {
                        "OPTIONS failed: ${resp.status}"
                    }
                    legacyAuthSetupAfterOptions()
                }
            }
            resp = rtspExchange(
                "ANNOUNCE", sessionUri(),
                mapOf("Apple-Challenge" to randomAppleChallenge()),
                body = buildSdp(), contentType = "application/sdp",
            )
            check(resp.status == 200) { "ANNOUNCE failed: ${resp.status}" }
        } else {
            // OPTIONS carries the static Apple-Challenge like iTunes/lox; no Session yet.
            resp = rtspExchange("OPTIONS", "*", mapOf("Apple-Challenge" to APPLE_CHALLENGE))
            check(resp.status == 200) { "OPTIONS failed: ${resp.status}" }

            // MFi gate, upfront form (1.3.11, issue #11; after OPTIONS
            // since 1.3.12; re-gated 1.3.17, issue #14): only AirPort
            // et=4 receivers get /auth-setup before ANNOUNCE now — the
            // pyatv/CenturyPlay gate. Best-effort exactly as before: a
            // receiver that doesn't want it answers an error and the
            // session continues; only a dead socket aborts the connect
            // (ANNOUNCE throws next anyway). Never sent to HomePod /
            // shairport-sync / Kodi, whose handshakes are untouched.
            if (requiresMfiAuth) {
                try {
                    authSetup()
                } catch (e: Exception) {
                    LogBus.log("[raop] auth-setup failed (${e.message}) — continuing to ANNOUNCE anyway")
                }
            }

            // ANNOUNCE: standard sender headers only — no Session (none exists yet)
            // and no Apple-Challenge (lox/pyatv don't send one here).
            resp = rtspExchange(
                "ANNOUNCE", sessionUri(),
                body = buildSdp(), contentType = "application/sdp",
            )
            if (resp.status == 403 && authSetupOn403) {
                // MFi gate, on-demand form (1.3.17, issue #14): this
                // receiver enforces /auth-setup (the documented Sonos /
                // et=4-Denon refusal). Run it once and retry ANNOUNCE
                // once. Unlike the upfront form, a failure here FAILS
                // the attempt: continuing past a hung auth-setup on the
                // same socket is the desync that wedged the Denon in
                // issue #14 (a late auth-setup 200 would be consumed as
                // the ANNOUNCE response). The retry goes through
                // rtspExchange, so a 401 on it still gets the 1.3.16
                // Digest retry — 403 → auth-setup → ANNOUNCE → 401 →
                // Digest composes.
                LogBus.log("[raop] ANNOUNCE 403 — running /auth-setup, retrying ANNOUNCE once")
                authSetup()
                resp = rtspExchange(
                    "ANNOUNCE", sessionUri(),
                    body = buildSdp(), contentType = "application/sdp",
                )
            }
            check(resp.status == 200) { "ANNOUNCE failed: ${resp.status}" }
        }

        // SETUP: still no Session header — the response assigns it.
        // The control/timing ports advertised are the UDP sockets
        // bound above.
        resp = rtspExchange(
            "SETUP", sessionUri(),
            mapOf(
                "Transport" to "RTP/AVP/UDP;unicast;interleaved=0-1;mode=record" +
                    ";control_port=${rtpSocket!!.localPort};timing_port=${timingSocket!!.localPort}",
            ),
        )
        check(resp.status == 200) { "SETUP failed: ${resp.status}" }
        rtspSession = parseSessionId(resp.headers)
        parseTransport(resp.headers["transport"] ?: "")

        // Retransmit listener live before RECORD (1.3.18 global):
        // the receiver's control port is known now, and a receiver
        // that starts asking for retransmits immediately must find
        // a reader on the socket.
        retransmitThread = thread("raop-retransmit") { retransmitLoop() }

        // Legacy rtptime base bounded < 2^30 (1.3.18, AirMusic
        // shape) before the 2 s lead is added.
        if (legacyMfiSession) rtpTime = legacyRtpTimeBase(rtpTime)
        // First packet plays 2 s in the future so the receiver can buffer.
        // From here on rtspExchange automatically attaches Session: <id>.
        rtpTime += 88200
        if (legacyMfiSession) {
            legacyRecord()
        } else {
            resp = rtspExchange(
                "RECORD", sessionUri(),
                mapOf(
                    "Range" to "npt=0-",
                    "RTP-Info" to rtpInfo(seq, rtpTime),
                ),
            )
            check(resp.status == 200) { "RECORD failed: ${resp.status}" }
            // Anchor the sync epoch: this rtpTime maps to this wall clock
            // for the rest of the session.
            syncEpochTs = rtpTime
            syncEpochNtp = ntpNow()
        }
        // The handshake is done: from here on a 401 must retry with
        // the cached HA1 only — the heartbeat thread never prompts.
        authPromptAllowed = false
        // Issue #10: shift the audio 0.25 s ahead of the anchor (see
        // RAOP_AUDIO_LEAD_FRAMES) — applied here, after anchoring, so
        // packets, RTP-Info and sync all move together.
        rtpTime += RAOP_AUDIO_LEAD_FRAMES

        heartbeatThread = thread("raop-heartbeat") { heartbeatLoop() }
        syncThread = thread("raop-sync") { syncLoop() }
    }

    /**
     * Legacy RECORD (1.3.18, issue #14 round 2): send RECORD on a
     * reader thread that holds [rtspLock] until the response is
     * consumed, and wait only ~2.5 s for the ack. If it arrives,
     * behaviour is today's. If not, anchor the sync epoch at the
     * RECORD send and return so audio+sync start flowing anyway —
     * every ack-gated sender hangs on this receiver class, every
     * pipelining sender (iTunes/AirMusic) works. The reader keeps
     * holding the lock until the late ack arrives or the socket
     * dies (12 s read timeout backstop), so subsequent exchanges
     * (progress/volume/metadata/heartbeat) drain in order and the
     * RTSP stream stays in sync. A fast failure (closed socket,
     * non-200) still fails the connect.
     */
    private fun legacyRecord() {
        val sock = rtsp ?: throw IOException("RTSP not connected")
        val recordRtpTime = rtpTime
        val sentNtp = ntpNow()
        val recordSentNs = System.nanoTime()
        val latch = CountDownLatch(1)
        val ackStatus = java.util.concurrent.atomic.AtomicInteger(-1)
        val ackFailure = java.util.concurrent.atomic.AtomicReference<Exception?>(null)
        legacyRecordAckPending = true
        recordReaderThread = thread("raop-record-reader") {
            rtspLock.lock()
            try {
                writeRtspRequest(
                    sock, "RECORD", sessionUri(),
                    mapOf(
                        "Range" to "npt=0-",
                        "RTP-Info" to rtpInfo(seq, recordRtpTime),
                    ),
                    null, null,
                )
                val resp = readResponse()
                logRtspResponse("RECORD", resp)
                // Proof line (1.3.20, issue #14 round 3): an ack
                // that lands after the audio-early wait expired
                // proves the receiver was deferring RECORD until
                // audio arrived.
                if (System.nanoTime() - recordSentNs >
                    LEGACY_RECORD_ACK_WAIT_MS * 1_000_000L
                ) {
                    LogBus.log(
                        "[raop] late RTSP \u2190 RECORD " +
                            "status=${resp.status} after audio started",
                    )
                }
                ackStatus.set(resp.status)
            } catch (e: Exception) {
                ackFailure.set(e)
            } finally {
                legacyRecordAckPending = false
                latch.countDown()
                rtspLock.unlock()
            }
        }
        val acked = latch.await(LEGACY_RECORD_ACK_WAIT_MS, TimeUnit.MILLISECONDS)
        // Anchor at RECORD send either way (legacy only): the audio
        // timeline starts when RECORD went out, ack or not.
        syncEpochTs = recordRtpTime
        syncEpochNtp = sentNtp
        if (acked) {
            ackFailure.get()?.let {
                throw IOException("RECORD failed: ${it.message}", it)
            }
            check(ackStatus.get() == 200) { "RECORD failed: ${ackStatus.get()}" }
            // Progress right after the ack (AirMusic shape).
            sendProgressNow()
        } else {
            LogBus.log(
                "[raop] RECORD unanswered after " +
                    "${LEGACY_RECORD_ACK_WAIT_MS}ms — starting audio+sync " +
                    "anyway (legacy MFi AVR session)",
            )
            // Progress queued: the heartbeat flush sends it once the
            // late ack frees the RTSP lock.
            pendingProgress.set(true)
        }
    }

    /** progress SET_PARAMETER (legacy session, AirMusic shape). */
    private fun sendProgressNow() {
        try {
            rtspExchange(
                "SET_PARAMETER", sessionUri(),
                body = "progress: $rtpTime/$rtpTime/$rtpTime",
                contentType = "text/parameters",
            )
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------
    // Streaming
    // ------------------------------------------------------------------

    /** Start (or restart) the paced RTP sender thread. */
    fun startSender() {
        if (streaming.getAndSet(true)) return
        senderThread = thread("raop-sender") { senderLoop() }
    }

    fun stopSender() {
        streaming.set(false)
        try {
            senderThread?.join(2500)
        } catch (_: InterruptedException) {
        }
        senderThread = null
    }

    private fun senderLoop() {
        // Small preroll so the first packets arrive before their play time.
        var nextNs = System.nanoTime() + 250_000_000L
        // Flow accounting for the in-app log: a packets-sent counter
        // every ~5 s, plus a distinct starvation line (throttled to
        // first occurrence + at most every 10 s) so a field report of
        // "connected but silent" shows whether audio actually left the
        // phone. Nothing is logged per packet; quiet while audio flows.
        var packetsSent = 0L
        var lastFlowLogMs = System.currentTimeMillis()
        var lastStarveLogMs = 0L
        val left = ShortArray(AlacEncoder.FRAME_SAMPLES)
        val right = ShortArray(AlacEncoder.FRAME_SAMPLES)
        val addr = try {
            InetAddress.getByName(host)
        } catch (e: Exception) {
            return
        }
        try {
            while (streaming.get()) {
                val n = try {
                    pcmSource?.readFrame(left, right) ?: -1
                } catch (e: Exception) {
                    -1
                }
                if (n == -1) break // end of stream
                if (n == -2) {
                    val starveNowMs = System.currentTimeMillis()
                    if (starveNowMs - lastStarveLogMs >= 10_000) {
                        lastStarveLogMs = starveNowMs
                        LogBus.log(
                            "[raop] audio source starved: no PCM data " +
                                "($packetsSent packets sent so far)",
                        )
                    }
                    Thread.sleep(50)
                    continue
                }
                if (n <= 0 || n > AlacEncoder.FRAME_SAMPLES) continue

                val frame = AlacEncoder.encodeFrame(left, right, n)
                // Clear (et=0) mode sends the ALAC frame as-is; RSA (et=1)
                // mode AES-encrypts it with the fixed key/IV from the SDP.
                val enc = if (encryptAudio) RaopCrypto.encryptPayload(frame) else frame
                val pkt = ByteArray(12 + enc.size)
                pkt[0] = 0x80.toByte()
                pkt[1] = 0x60.toByte() // PT 96, no marker
                pkt[2] = (seq ushr 8).toByte()
                pkt[3] = seq.toByte()
                writeU32(pkt, 4, rtpTime)
                writeU32(pkt, 8, ssrc)
                System.arraycopy(enc, 0, pkt, 12, enc.size)
                try {
                    rtpSocket?.send(DatagramPacket(pkt, pkt.size, addr, audioPort))
                } catch (_: Exception) {
                    break
                }

                synchronized(historyLock) {
                    history[seq] = pkt
                    while (history.size > 256) {
                        val it = history.keys.iterator()
                        it.next()
                        it.remove()
                    }
                }
                packetsSent++
                val flowNowMs = System.currentTimeMillis()
                if (flowNowMs - lastFlowLogMs >= 5_000) {
                    lastFlowLogMs = flowNowMs
                    LogBus.log("[raop] flow: $packetsSent packets sent")
                }
                seq = (seq + 1) and 0xFFFF
                rtpTime += n

                // Pace to real time; never let a stall spiral the schedule.
                nextNs += (n * 1_000_000_000L) / AlacEncoder.SAMPLE_RATE
                val waitMs = (nextNs - System.nanoTime()) / 1_000_000L
                if (waitMs > 0) {
                    Thread.sleep(waitMs)
                } else if (waitMs < -2000) {
                    nextNs = System.nanoTime()
                }
            }
        } catch (_: InterruptedException) {
        } finally {
            streaming.set(false)
        }
    }

    // ------------------------------------------------------------------
    // Timing / sync / heartbeat
    // ------------------------------------------------------------------

    private fun ntpNow(): Long {
        val ms = System.currentTimeMillis()
        val secs = ms / 1000 + 2208988800L // 1900 epoch
        val frac = ((ms % 1000) * 4294967L)
        return (secs shl 32) or frac
    }

    /**
     * Timing RESPONDER (split from the sync sender in 1.3.18,
     * issue #14 round 2): live from before ANNOUNCE, answering
     * 0xD2 timing requests with 0xD3 replies (pyatv layout; the
     * reply is verified against shairport-sync, issue #10).
     * NOTE: never ORIGINATE timing requests. In RAOP the receiver
     * initiates timing exchanges; senders only answer.
     * libshairplay (Kodi) never drains its timing socket, so an
     * originated request wedges its select loop and audio is never
     * processed (issue #2, proven on the local rig).
     */
    private fun timingResponderLoop() {
        val sock = timingSocket ?: return
        val buf = ByteArray(64)
        try {
            while (running.get()) {
                try {
                    val dp = DatagramPacket(buf, buf.size)
                    sock.receive(dp)
                    if (dp.length >= 32 && buf[0] == 0x80.toByte() && buf[1] == 0xD2.toByte()) {
                        val rx = ntpNow()
                        val reply = buildTimingReply(buf, rx, ntpNow())
                        try {
                            sock.send(DatagramPacket(reply, reply.size, dp.address, dp.port))
                        } catch (_: Exception) {
                        }
                    }
                } catch (_: java.net.SocketTimeoutException) {
                    // poll again
                } catch (_: Exception) {
                    if (!running.get()) break
                }
            }
        } catch (_: InterruptedException) {
        }
    }

    /**
     * Sync SENDER (split from the timing responder in 1.3.18):
     * started only after the sync epoch anchors at RECORD, so no
     * sync packet is ever sent before the anchor exists. One sync
     * packet per second mapping RTP time to NTP through the fixed
     * session epoch — never a fresh wall-clock sample, which would
     * rewrite the receiver's clock every second.
     */
    private fun syncLoop() {
        val addr = try {
            InetAddress.getByName(host)
        } catch (e: Exception) {
            return
        }
        val sock = timingSocket ?: return
        var firstSync = true
        try {
            while (running.get()) {
                // Sync packet: RTP<->NTP mapping. Destination is the
                // receiver's CONTROL port: a libshairplay-family
                // receiver ignores the sync contents, but the
                // packet's arrival is what gives it a valid return
                // address for its retransmit requests. It is
                // therefore sent from the RTP socket — the socket
                // the retransmit listener owns — so that return
                // address is exactly where 0xD5 requests arrive.
                // Falls back to the timing port only when the
                // receiver named no control port.
                // Lip-sync trim (1.3.17, issue #8): shift the
                // mapping by the per-speaker offset. 0 ms adds 0
                // — byte-identical sync packets.
                val syncNtp = syncEpochNtp + LipSync.offsetNtp(delayMs) +
                    ((rtpTime - syncEpochTs).toLong() shl 32) / 44100L
                val p = buildSyncPacket(firstSync, rtpTime, syncNtp)
                firstSync = false
                val destPort = if (controlPort != 0) controlPort else timingPort
                try {
                    (rtpSocket ?: sock).send(DatagramPacket(p, p.size, addr, destPort))
                } catch (_: Exception) {
                }
                Thread.sleep(1000)
            }
        } catch (_: InterruptedException) {
        }
    }

    private fun retransmitLoop() {
        val sock = rtpSocket ?: return
        val buf = ByteArray(64)
        try {
            while (running.get()) {
                try {
                    val dp = DatagramPacket(buf, buf.size)
                    sock.receive(dp)
                    // Retransmit request: 0x80 0xD5, first seq + count.
                    if (dp.length >= 8 && buf[0] == 0x80.toByte() && buf[1] == 0xD5.toByte()) {
                        val first = ((buf[4].toInt() and 0xFF) shl 8) or (buf[5].toInt() and 0xFF)
                        val count = ((buf[6].toInt() and 0xFF) shl 8) or (buf[7].toInt() and 0xFF)
                        val addr = dp.address
                        val port = dp.port
                        synchronized(historyLock) {
                            for (i in 0 until minOf(count, 32)) {
                                val resendSeq = (first + i) and 0xFFFF
                                val pkt = history[resendSeq] ?: continue
                                // Proper resend packet: 4-byte 0x56
                                // header (with the original sequence
                                // number) + the original audio packet
                                // verbatim — a bare verbatim resend is
                                // discarded by libshairplay-family
                                // receivers. Addressed to the receiver's
                                // control port; falls back to the
                                // request's source port when SETUP named
                                // no control port.
                                val resend = buildResendPacket(resendSeq, pkt)
                                val destPort = if (controlPort != 0) controlPort else port
                                try {
                                    sock.send(DatagramPacket(resend, resend.size, addr, destPort))
                                } catch (_: Exception) {
                                    break
                                }
                            }
                        }
                    }
                } catch (_: java.net.SocketTimeoutException) {
                } catch (_: Exception) {
                    if (!running.get()) break
                }
            }
        } catch (_: InterruptedException) {
        }
    }

    private fun heartbeatLoop() {
        var lastOptionsMs = System.currentTimeMillis()
        try {
            while (running.get()) {
                Thread.sleep(250)
                if (!running.get()) break
                // Queued volume/metadata changes flush here, on this
                // thread, within ~250 ms (see pendingVolumePct docs).
                flushPendingControls()
                if (System.currentTimeMillis() - lastOptionsMs >= 15_000) {
                    lastOptionsMs = System.currentTimeMillis()
                    try {
                        // HomePods drop the session without a periodic OPTIONS.
                        // rtspExchange attaches the real Session id automatically.
                        val resp = rtspExchange("OPTIONS", sessionUri())
                        if (resp.status != 200) break
                    } catch (_: Exception) {
                        break
                    }
                }
            }
        } catch (_: InterruptedException) {
        }
    }

    // ------------------------------------------------------------------
    // Transport control
    // ------------------------------------------------------------------

    /** Pause: stop the sender and flush the receiver's buffer. */
    fun pause() {
        stopSender()
        try {
            rtspExchange(
                "FLUSH", sessionUri(),
                mapOf("RTP-Info" to rtpInfo(seq, rtpTime)),
            )
        } catch (_: Exception) {
        }
    }

    /** Resume after [pause]: re-RECORD continuing the same seq/rtptime. */
    fun resume() {
        if (!running.get()) return
        try {
            val resp = rtspExchange(
                "RECORD", sessionUri(),
                mapOf(
                    "Range" to "npt=0-",
                    "RTP-Info" to rtpInfo(seq, rtpTime),
                ),
            )
            check(resp.status == 200) { "RECORD (resume) failed: ${resp.status}" }
            startSender()
        } catch (e: Exception) {
            throw IOException("RAOP resume failed", e)
        }
    }

    /**
     * Set device volume. [percent] 0..100 maps to RAOP's -30 dB..0 dB
     * (0 dB = full volume, -144 dB = mute). Non-blocking: the value is
     * recorded and flushed by the heartbeat thread (see field docs).
     */
    fun setVolume(percent: Int) {
        if (!running.get()) return
        pendingVolumePct.set(percent.coerceIn(0, 100))
    }

    /** Heartbeat-thread only: transmit a queued volume change. */
    private fun sendVolumeNow(percent: Int) {
        val db = -30.0 + (percent / 100.0) * 30.0
        try {
            rtspExchange(
                "SET_PARAMETER", sessionUri(),
                // Locale.US pinned: the default-locale format used
                // before could render "-15,000000" on comma-decimal
                // locales — a malformed parameter body.
                body = "volume: %.6f".format(java.util.Locale.US, db),
                contentType = "text/parameters",
            )
        } catch (_: Exception) {
        }
    }

    /**
     * Push now-playing text metadata (DMAP). Fields are capped under
     * 128 UTF-8 bytes by [com.opus.airvia.Dmap], so the body survives
     * this connection's UTF-8 String request path byte-exactly.
     * Artwork is not sent on the classic path. Non-blocking: recorded
     * here, flushed by the heartbeat thread like volume.
     */
    fun setMetadata(title: String, artist: String, album: String) {
        if (!running.get()) return
        pendingMetadata.set(Triple(title, artist, album))
    }

    /** Heartbeat-thread only: transmit queued metadata. */
    private fun sendMetadataNow(title: String, artist: String, album: String) {
        val body = com.opus.airvia.Dmap.metadataBody(title, artist, album)
        if (body.isEmpty()) return
        try {
            rtspExchange(
                "SET_PARAMETER", sessionUri(),
                body = String(body, Charsets.UTF_8),
                contentType = "application/x-dmap-tagged",
            )
        } catch (_: Exception) {
        }
    }

    /** Heartbeat-thread only: flush queued progress, volume, metadata. */
    private fun flushPendingControls() {
        // Legacy progress queued behind a late RECORD ack (1.3.18):
        // this exchange blocks on the RTSP lock until the reader
        // consumes the ack, then goes out in order.
        if (pendingProgress.getAndSet(false)) sendProgressNow()
        val v = pendingVolumePct.getAndSet(-1)
        if (v >= 0) sendVolumeNow(v)
        val m = pendingMetadata.getAndSet(null)
        if (m != null) sendMetadataNow(m.first, m.second, m.third)
    }

    fun teardown() {
        running.set(false)
        stopSender()
        if (legacyRecordAckPending) {
            // RECORD ack still outstanding (1.3.18 legacy session):
            // a TEARDOWN exchange would queue behind the wedged
            // RECORD handler and block on the reader's lock. Closing
            // the socket is the certain session release and unblocks
            // the reader immediately — teardown stays bounded.
            try {
                rtsp?.close()
            } catch (_: Exception) {
            }
            try {
                recordReaderThread?.join(1500)
            } catch (_: InterruptedException) {
            }
        } else {
            try {
                // TEARDOWN wait capped at 2 s (1.3.18 global,
                // CenturyPlay precedent): the response is ignored
                // anyway, and a wedged receiver (Denon: TEARDOWN
                // silent for the full 12 s) must not stall teardown.
                // Healthy receivers answer in ms — no wire change.
                rtsp?.soTimeout = TEARDOWN_TIMEOUT_MS
                rtspExchange("TEARDOWN", sessionUri(), authRetry = false)
            } catch (_: Exception) {
            }
        }
        heartbeatThread?.interrupt()
        timingResponderThread?.interrupt()
        syncThread?.interrupt()
        retransmitThread?.interrupt()
        try {
            heartbeatThread?.join(1500)
            timingResponderThread?.join(1500)
            syncThread?.join(1500)
            retransmitThread?.join(1500)
        } catch (_: InterruptedException) {
        }
        try {
            rtsp?.close()
        } catch (_: Exception) {
        }
        try {
            rtpSocket?.close()
        } catch (_: Exception) {
        }
        try {
            timingSocket?.close()
        } catch (_: Exception) {
        }
        rtsp = null
        rtpSocket = null
        timingSocket = null
    }

    private fun thread(name: String, block: () -> Unit): Thread =
        Thread(block, name).apply { isDaemon = true; start() }


    /** When the /auth-setup exchange runs for one receiver. */
    enum class AuthSetupMode {
        /** Never sent (et has no MFi mode 4). */
        NONE,

        /** After OPTIONS, before ANNOUNCE (AirPort et=4 only). */
        UPFRONT,

        /** Only after an ANNOUNCE 403, then retry ANNOUNCE once. */
        ON_403,
    }

    companion object {
        /** Sender User-Agent, byte-identical to lox-airplay-sender's (iTunes 11.3.1). */
        const val USER_AGENT =
            "iTunes/11.3.1 (Windows; Microsoft Windows 10 x64 (Build 19044); x64) (dt:2)"
        /** Static Apple-Challenge sent on OPTIONS, like iTunes/lox (never verified). */
        const val APPLE_CHALLENGE = "SdX9kFJVxgKVMFof/Znj4Q"

        // ---- HTTP Digest auth (1.3.16, issue #13) --------------------
        /** Digest username every classic RAOP sender uses (libraop parity). */
        const val DIGEST_USERNAME = "iTunes"
        /**
         * Clone-fingerprint Digest username (1.3.19, issue #13
         * round 2): foxCast answers realm `airplay` with username
         * `AirPlay`. Only tried as the third variant, gated on
         * that exact realm.
         */
        const val DIGEST_USERNAME_AIRPLAY = "AirPlay"
        /**
         * Digest hex case (1.3.16, issue #13): ShairTunes computes the
         * digest with uppercase hex ("not a standard digest — uses
         * capital hex digits, in conflict with the RFC"), i.e. real
         * AirPlay senders emit UPPERCASE. One-line flip if the live
         * test disagrees.
         */
        const val DIGEST_HEX_UPPERCASE = true

        /**
         * MD5 hex of [input] in the requested case (1.3.19: the
         * variant ladder needs both; default keeps the classic
         * uppercase form). Pure.
         */
        internal fun md5Hex(
            input: ByteArray,
            uppercase: Boolean = DIGEST_HEX_UPPERCASE,
        ): String {
            val digest = java.security.MessageDigest.getInstance("MD5").digest(input)
            val hex = StringBuilder(digest.size * 2)
            for (b in digest) {
                val h = "%02x".format(b)
                hex.append(if (uppercase) h.uppercase() else h)
            }
            return hex.toString()
        }

        /**
         * Parse a `WWW-Authenticate: Digest realm="…", nonce="…"` value.
         * Returns realm to nonce, or null when the challenge is not a
         * parseable Digest challenge (no prompt, plain 401 failure).
         * Pure — unit-tested.
         */
        internal fun parseWwwAuthenticate(header: String): Pair<String, String>? {
            if (!header.trimStart().startsWith("Digest", ignoreCase = true)) return null
            val realm = Regex("realm=\"([^\"]*)\"").find(header)?.groupValues?.getOrNull(1)
                ?: return null
            val nonce = Regex("nonce=\"([^\"]*)\"").find(header)?.groupValues?.getOrNull(1)
                ?: return null
            if (realm.isEmpty() || nonce.isEmpty()) return null
            return realm to nonce
        }

        /** The `qop` token of a Digest challenge, if it carries one. Pure. */
        internal fun parseDigestQop(header: String): String? =
            Regex("qop=\"?([a-z, ]+)\"?").find(header)?.groupValues?.getOrNull(1)
                ?.trim()?.takeIf { it.isNotEmpty() }

        /**
         * RFC 2069 Digest `Authorization` header value (no-qop form,
         * unless [qop] carries "auth" — then the RFC 2617
         * `qop=auth,nc=00000001,cnonce=…` form). HA2 is computed over
         * the exact method + request-target [uri] as sent. Pure —
         * unit-tested against a known MD5 vector.
         */
        internal fun digestAuthorization(
            username: String,
            realm: String,
            nonce: String,
            method: String,
            uri: String,
            password: String,
            qop: String? = null,
            cnonce: String? = null,
            uppercase: Boolean = DIGEST_HEX_UPPERCASE,
        ): String {
            val ha1 = md5Hex(
                "$username:$realm:$password".toByteArray(Charsets.UTF_8),
                uppercase,
            )
            return digestAuthorizationHa1(
                username, realm, nonce, method, uri, ha1, qop,
                cnonce, uppercase,
            )
        }

        /** [digestAuthorization] with a precomputed HA1 (cached per connection). */
        internal fun digestAuthorizationHa1(
            username: String,
            realm: String,
            nonce: String,
            method: String,
            uri: String,
            ha1: String,
            qop: String? = null,
            cnonce: String? = null,
            uppercase: Boolean = DIGEST_HEX_UPPERCASE,
        ): String {
            val ha2 = md5Hex("$method:$uri".toByteArray(Charsets.UTF_8), uppercase)
            return if (qop?.contains("auth") == true && cnonce != null) {
                val response = md5Hex(
                    "$ha1:$nonce:00000001:$cnonce:auth:$ha2"
                        .toByteArray(Charsets.UTF_8),
                    uppercase,
                )
                "Digest username=\"$username\", realm=\"$realm\", nonce=\"$nonce\", " +
                    "uri=\"$uri\", response=\"$response\", qop=auth, nc=00000001, cnonce=\"$cnonce\""
            } else {
                val response = md5Hex(
                    "$ha1:$nonce:$ha2".toByteArray(Charsets.UTF_8),
                    uppercase,
                )
                "Digest username=\"$username\", realm=\"$realm\", nonce=\"$nonce\", " +
                    "uri=\"$uri\", response=\"$response\""
            }
        }

        /**
         * True when the speaker's RAOP TXT `et` contains the MFi mode
         * `4` (1.3.11, issue #11): such receivers may enforce the
         * /auth-setup exchange. Exact-token match — "14" or "40"
         * must NOT count. Pure — unit-tested. WHEN the exchange runs
         * is [authSetupMode]'s decision (1.3.17).
         */
        internal fun requiresMfiAuth(et: String?): Boolean =
            et?.split(',')?.any { it.trim() == "4" } == true


        /**
         * The /auth-setup gate (1.3.17, issue #14), pyatv/CenturyPlay
         * parity: upfront only when `et` contains 4 AND the model
         * starts with "AirPort" (the one class proven to 403 ANNOUNCE
         * without it — AirPort Express fw 7.8); every other et=4
         * receiver (Denon, Sonos RAOP) gets it only on an ANNOUNCE
         * 403, so a receiver that never answers auth-setup (Denon
         * AVR-X1000) is never sent one it didn't ask for. et without
         * 4 → never. Pure — unit-tested.
         */
        internal fun authSetupMode(et: String?, model: String?): AuthSetupMode = when {
            !requiresMfiAuth(et) -> AuthSetupMode.NONE
            model?.startsWith("AirPort") == true -> AuthSetupMode.UPFRONT
            else -> AuthSetupMode.ON_403
        }

        /**
         * RTP-Info header value (1.3.17, issue #14): rtptime is a
         * uint32 on the wire, but [rtpTime] starts from a full-range
         * signed Random.nextInt(), so ~50% of sessions used to emit
         * a negative rtptime ("rtptime=-41334861" in the Denon log).
         * Format unsigned — wire-identical for positive values, and
         * the binary RTP/sync timestamps (writeU32) are untouched.
         * Pure — unit-tested.
         */
        internal fun rtpInfo(seq: Int, rtpTime: Int): String =
            "seq=$seq;rtptime=${rtpTime.toUInt()}"

        /**
         * 33-byte /auth-setup body: 0x01 (unencrypted) + the 32-byte
         * Curve25519 public key (pyatv/OwnTone parity). Pure.
         */
        internal fun buildAuthSetupBody(publicKey: ByteArray): ByteArray {
            require(publicKey.size == 32) { "auth-setup public key must be 32 bytes" }
            return byteArrayOf(0x01) + publicKey
        }

        private fun writeU32(buf: ByteArray, off: Int, v: Int) {
            for (i in 0 until 4) buf[off + i] = (v ushr ((3 - i) * 8)).toByte()
        }

        private fun writeU64(buf: ByteArray, off: Int, v: Long) {
            for (i in 0 until 8) buf[off + i] = (v ushr ((7 - i) * 8)).toByte()
        }

        /**
         * Sync packet (payload type 0x54): maps RTP time to NTP time
         * for the receiver; built once per second by the timing loop.
         * The FIRST sync of a session uses first byte 0x90, all later
         * ones 0x80 — the classic sender pattern (pyatv). [rtpTs] is
         * the stream timestamp at the head position and [ntp] its
         * paired wall-clock time, both derived from the session's
         * fixed sync epoch (see the syncEpochNtp field docs). Pure —
         * unit-tested without sockets.
         */
        internal fun buildSyncPacket(first: Boolean, rtpTs: Int, ntp: Long): ByteArray {
            val p = ByteArray(20)
            p[0] = (if (first) 0x90 else 0x80).toByte()
            p[1] = 0xD4.toByte()
            p[2] = 0x00
            p[3] = 0x07
            writeU32(p, 4, rtpTs)
            writeU64(p, 8, ntp)
            writeU32(p, 16, rtpTs)
            return p
        }

        /**
         * Retransmit reply (payload type 0x56): a 4-byte header —
         * 0x80, 0xD6, the original packet's sequence number —
         * followed by the original audio packet verbatim. Pure —
         * unit-tested without sockets.
         */
        internal fun buildResendPacket(origSeq: Int, original: ByteArray): ByteArray {
            val out = ByteArray(4 + original.size)
            out[0] = 0x80.toByte()
            out[1] = 0xD6.toByte()
            out[2] = (origSeq ushr 8).toByte()
            out[3] = origSeq.toByte()
            System.arraycopy(original, 0, out, 4, original.size)
            return out
        }

        /**
         * 32-byte 0xD3 reply to a 0xD2 timing request (issue #10).
         * Layout (pyatv TimingPacket — same as
         * Ap2AudioPackets.timingResponse): offset 8 = reftime (echo the
         * request's sendtime), 16 = receive, 24 = transmit. The old
         * inline code had all three fields shifted one slot (receive
         * at 8, transmit at 16, the request's offset 24 — always 0 —
         * echoed into 24), so the receiver read transmit=0, its clock
         * sync broke ("Yikes: distant_transmit_time is before
         * distant_receive_time") and every audio packet was judged
         * out-of-date. HomePods tolerate the misplaced fields;
         * shairport-sync does not. Pure — unit-tested without sockets.
         */
        internal fun buildTimingReply(request: ByteArray, rxNtp: Long, txNtp: Long): ByteArray {
            val reply = ByteArray(32)
            reply[0] = 0x80.toByte()
            reply[1] = 0xD3.toByte()
            reply[2] = 0x00
            reply[3] = 0x07
            System.arraycopy(request, 8, reply, 8, 8) // reftime = request sendtime
            writeU64(reply, 16, rxNtp) // receive time
            writeU64(reply, 24, txNtp) // transmit time
            return reply
        }

        /**
         * Extra audio lead for classic RAOP (issue #10): shairport-sync
         * measured the audio ~5689 frames behind its clock and dropped
         * every packet; +11025 frames (0.25 s) makes the frame
         * difference positive. Applied to rtpTime AFTER the sync anchor
         * is set, so packets, RTP-Info and sync all move together and
         * playout lands 0.25 s in the future.
         */
        const val RAOP_AUDIO_LEAD_FRAMES = 11025

        /** TCP connect bound (1.3.18, issue #11 A4). */
        const val CONNECT_TIMEOUT_MS = 3000

        /** TEARDOWN response wait cap (1.3.18, issue #14 round 2). */
        const val TEARDOWN_TIMEOUT_MS = 2000

        /** Legacy auth-setup-first read cap (1.3.18, issue #14). */
        const val LEGACY_AUTH_SETUP_TIMEOUT_MS = 3000

        /**
         * Legacy v2 attempt 2 auth-setup read cap (1.3.20, issue
         * #14 round 3): 8 s — documented old-firmware MFi replies
         * take 1-2 s (PipeWire issue 2673, AirTunes/103.2), so the
         * 3 s v1 cap may be short for a waking MFi chip; bounded
         * well under the 12 s RTSP default so the ladder stays
         * finite.
         */
        const val LEGACY_V2_AUTH_SETUP_TIMEOUT_MS = 8000

        /**
         * Static Curve25519 public key for the v2 attempt 2
         * /auth-setup body (1.3.20, issue #14 round 3): the exact
         * pyatv/OwnTone key (owntone-server raop.c), sent as
         * 0x01 + these 32 bytes. Never verified by open senders;
         * matching the documented form is the point of the trial.
         */
        internal val STATIC_AUTH_SETUP_PUBLIC_KEY = byteArrayOf(
            0x59, 0x02, 0xED.toByte(), 0xE9.toByte(), 0x0D, 0x4E,
            0xF2.toByte(), 0xBD.toByte(), 0x4C, 0xB6.toByte(), 0x8A.toByte(),
            0x63, 0x30, 0x03, 0x82.toByte(), 0x07, 0xA9.toByte(), 0x4D,
            0xBD.toByte(), 0x50, 0xD8.toByte(), 0xAA.toByte(), 0x46, 0x5B,
            0x5D, 0x8C.toByte(), 0x01, 0x2A, 0x0C, 0x7E, 0x1D, 0x4E,
        )

        /**
         * Legacy RECORD ack wait before audio+sync start anyway
         * (1.3.18, issue #14 round 2). ~2.5 s: long enough for a
         * healthy gated receiver to ack, short enough that the
         * wedged class starts playing promptly.
         */
        const val LEGACY_RECORD_ACK_WAIT_MS = 2500L

        /**
         * Legacy rtptime base (1.3.18, AirMusic shape): bounded so
         * base + 88200 lead + audio-lead frames stays < 2^30.
         * Pure — unit-tested.
         */
        internal fun legacyRtpTimeBase(raw: Int): Int =
            (raw and Int.MAX_VALUE) %
                ((1 shl 30) - 88200 - RAOP_AUDIO_LEAD_FRAMES)

        /** Random 16-byte Apple-Challenge, base64 (legacy ANNOUNCE). */
        internal fun randomAppleChallenge(): String {
            val bytes = ByteArray(16)
            java.security.SecureRandom().nextBytes(bytes)
            return java.util.Base64.getEncoder().encodeToString(bytes)
        }
    }
}
