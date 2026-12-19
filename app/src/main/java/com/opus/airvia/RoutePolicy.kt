package com.opus.airvia

/**
 * AirPlay protocol routing policy (1.3.0) — pure decision logic for the
 * connection-timeout handling the user fixed on 2026-10-19 (issue #2:
 * tbart's ~28 s Kodi connect was ~24 s of AP2 timeouts against a port
 * that never answers; RAOP itself connects in ~1 s).
 *
 * Rules (see research reports §13 / 1.3.1 §2):
 *  - An EXPLICIT per-speaker choice (AirPlay 1 first / AirPlay 2 first)
 *    is honoured literally: it picks which protocol goes FIRST — even
 *    when PIN credentials are stored (1.3.1: the choice was silently
 *    ignored in 1.3.0 whenever a pairing existed; the fallback then
 *    pair-verifies / streams the other protocol as before). A failure
 *    always falls through to the other protocol when it exists (never
 *    a lockout).
 *  - AUTO + stored PIN credentials starts with AP2 / pair-verify,
 *    uncapped — the credential path is never the slow one and Auto
 *    must not lose it by accident.
 *  - AUTO otherwise follows the learned protocol (what worked last
 *    time).
 *  - No history + no credentials + a RAOP service was discovered on a
 *    DIFFERENT port than the AirPlay service (the split-service Kodi
 *    signature — its AirPlay port is a toy that never answers): the
 *    first AP2 attempt is CAPPED, so the silent port costs ~4 s, not
 *    ~24 s. Same-port RAOP (every Apple receiver advertises it) does
 *    NOT engage the cap: there the AP2 port is the real one and the
 *    proven flow keeps its full timeouts.
 *  - The RAOP fallback itself always exists (targeting the split port
 *    when known, else the AirPlay port) — that is today's behaviour;
 *    the policy only orders attempts and sets the cap.
 *  - AP1-only receivers (1.3.17, issue #14): a receiver whose
 *    advertised `features`/`ft` carries NO AirPlay 2 bit (Denon
 *    AVR-X1000: ft=0x44F8A00, AirTunes/141.9) cannot do AP2 pairing
 *    at all — trying AP2 first burned ~27 s of pairing timeouts and
 *    plausibly wedged its single session slot before RAOP even ran.
 *    In AUTO with no credentials and no learned protocol, such a
 *    receiver goes RAOP-first. Since 1.3.18 (issue #14 round 2)
 *    the legacy MFi AVR class has NO AP2 fallback: pairing cannot
 *    succeed there, and the fallback only burned ~27 s of pairing
 *    timeouts against a possibly wedged single-session receiver.
 *    Since 1.3.19 (issue #13 round 2), a non-legacy AP1-only
 *    receiver advertising FairPlay `et` 3/5 (Prowise/AirReceiver
 *    clones — features carry no AP2 bit, yet transient AP2 pairing
 *    is proven on ChrisS85's screen) keeps a bounded AP2 fallback
 *    after RAOP failure; RAOP still goes first, so genuine
 *    AppleTV2,1/Reflector/AirServer working RAOP is untouched.
 *    Missing or unparsable features = unknown = today's behaviour
 *    exactly. Explicit pref (either direction),
 *    stored credentials and learned protocol all still win above
 *    the rule — an explicit RAOP-first choice keeps its AP2
 *    fallback, so the never-a-lockout promise holds for a choice
 *    the user made deliberately.
 */

enum class AirProtocol { AP2, RAOP }

enum class ProtocolPref { AUTO, AP2, RAOP }

data class RouteDecision(
    /** Protocol to attempt first. */
    val first: AirProtocol,
    /** Protocol to fall through to on failure, or null. */
    val fallback: AirProtocol?,
    /**
     * Cap for the first AP2 attempt's read timeouts, ms; 0 = uncapped
     * (today's constants — byte-identical behaviour).
     */
    val capFirstAp2Ms: Int,
)

object RoutePolicy {
    /** Capped first-AP2 budget when a RAOP fallback exists (ms). */
    const val CAPPED_AP2_MS = 4000

    /**
     * AirPlay 2 feature bits (1.3.17, issue #14): 38 unified media
     * control, 40 buffered audio, 41 PTP, 43 system pairing, 46 HK
     * pairing, 48 CoreUtils pairing/encryption, 49 AirPlay video v2,
     * 51 unified pair-setup+MFi. pyatv's AP2 test is bits 38/48; the
     * wider set is a conservative superset — a receiver setting ANY
     * of them keeps today's AP2-first route, and the Denon sets none.
     */
    private val AP2_FEATURE_BITS = intArrayOf(38, 40, 41, 43, 46, 48, 49, 51)

    /**
     * Classify AP2 capability from a receiver's advertised
     * `features`/`ft` TXT value ("0xLOW,0xHIGH" or a single word).
     * Pure.
     *
     *  - null/blank/unparsable → null (unknown: caller keeps today's
     *    behaviour exactly — the fail-closed branch that protects
     *    every receiver whose TXT was never recorded);
     *  - any AP2 feature bit set → true;
     *  - features present and no AP2 bit set → false (AP1-only).
     *
     * Strict parsing: unlike Ap2Pairing.featuresBit (which answers
     * false on garbage — right for its auth-setup gate), garbage here
     * must NOT classify as AP1-only, or a malformed TXT could route
     * a HomePod to the RAOP dead end.
     */
    fun ap2Capable(features: String?): Boolean? {
        if (features.isNullOrBlank()) return null
        val parts = features.split(",").map { it.trim() }
        if (parts.size > 2 || parts.any { it.isEmpty() }) return null
        val words = LongArray(2)
        for ((i, part) in parts.withIndex()) {
            words[i] = parseFeatureWord(part) ?: return null
        }
        return AP2_FEATURE_BITS.any { bit ->
            ((words[bit / 32] ushr (bit % 32)) and 1L) == 1L
        }
    }

    /**
     * The recorded AirTunes/141.9 MFi-AVR feature word (1.3.18,
     * issue #14 round 2): Denon AVR-X1000 and Pioneer VSX-529 both
     * advertise exactly this single word. Deliberately exact — it
     * is the only signature proven to hang at RECORD.
     */
    const val LEGACY_MFI_AVR_FEATURES = 0x44F8A00L

    /**
     * Legacy MFi AVR gate (1.3.18, issue #14 round 2): true only
     * for the exact recorded 141.9 signature — single feature word
     * [LEGACY_MFI_AVR_FEATURES], AP1-only classification, `et`
     * contains MFi mode 4 and not RSA mode 1, and the model is not
     * an AirPort (defensive; AirPort auth-setup stays byte-
     * identical). Everything else — Sonos (AP2 bits), HomePod/ATV
     * (et 0,1 / 0,3,5), Prowise (features 0x527FFFF7,0x8),
     * shairport/Kodi
     * (et 0,1), other old et=0,4 AVRs with a different `ft`, and
     * missing/garbage features — is false (fail-closed). Pure.
     */
    fun legacyMfiAvr(features: String?, et: String?, model: String? = null): Boolean {
        if (model?.startsWith("AirPort") == true) return false
        if (ap2Capable(features) != false) return false
        val parts = features!!.split(",").map { it.trim() }
        if (parts.size != 1) return false
        if (parseFeatureWord(parts[0]) != LEGACY_MFI_AVR_FEATURES) return false
        val modes = et?.split(',')?.map { it.trim() }?.toSet() ?: return false
        return "4" in modes && "1" !in modes
    }

    /**
     * FairPlay-clone AP2-fallback predicate (1.3.19, issue #13
     * round 2): AP1-only by feature bits, not the exact legacy MFi
     * AVR signature, and `et` contains FairPlay mode 3 or 5. This
     * is the Prowise/AirReceiver clone class — no AP2 feature bit,
     * yet AP2 transient pairing is proven on the real screen — and
     * also genuine AppleTV2,1/Reflector/AirServer, whose working
     * RAOP still goes first and only an already-failed session pays
     * for one AP2 attempt. `et` alone never selects AP2 first.
     * Missing/garbage et fails closed. Pure.
     */
    fun fairPlayCloneFallback(
        ap2Capable: Boolean?,
        et: String?,
        legacyMfiAvr: Boolean,
    ): Boolean {
        if (ap2Capable != false || legacyMfiAvr) return false
        val modes = et?.split(',')?.map { it.trim() }?.toSet() ?: return false
        return "3" in modes || "5" in modes
    }

    /**
     * RAOP-fallback skip predicate (1.3.18, issue #11 A4): when the
     * AP2 attempt died at TCP connect and RAOP would dial the same
     * host:port, the same dead endpoint cannot succeed seconds
     * later — skip the fallback and fail fast with a clear error.
     * Split-service receivers (RAOP on a different port) and any
     * post-connect AP2 failure (403/pairing/SETUP — the proven
     * Sonos/Denon ladder) keep the fallback. Pure.
     */
    fun shouldSkipRaopFallback(
        ap2ConnectFailed: Boolean,
        ap2Port: Int,
        raopPort: Int?,
    ): Boolean = ap2ConnectFailed && (raopPort == null || raopPort == ap2Port)

    /** Clear error for a dead endpoint (1.3.18, issue #11 A4). Pure. */
    fun unreachableMessage(name: String, host: String, port: Int): String =
        "Couldn't reach '$name' at $host:$port — speaker off, or " +
            "its address changed? Rescan / pick it from the list."

    /**
     * Clear error for the AUTO AP1-only branch (1.3.18, issue #14
     * round 2): name the receiver class instead of surfacing a
     * generic timeout. Pure.
     */
    fun ap1OnlyFailureMessage(original: String?): String =
        if (original != null && "RECORD" in original) {
            "AirPlay 1 receiver — RECORD not answered"
        } else {
            "AirPlay 1-only receiver — ${original ?: "connection failed"}"
        }

    /** One features word, hex ("0x…") or decimal; null on garbage. */
    private fun parseFeatureWord(s: String): Long? = try {
        if (s.startsWith("0x", ignoreCase = true)) {
            java.lang.Long.parseUnsignedLong(s.substring(2), 16)
        } else {
            // Decimal form must be unsigned digits only — a sign or
            // stray character is garbage, not a feature word.
            if (s.all { it.isDigit() }) {
                java.lang.Long.parseUnsignedLong(s, 10)
            } else {
                null
            }
        }
    } catch (_: Exception) {
        null
    }

    fun decide(
        hasCreds: Boolean,
        pref: ProtocolPref,
        learned: AirProtocol?,
        /** A `_raop._tcp` service was discovered on a port different
         *  from the AirPlay port (split-service receiver). */
        raopSplitPort: Boolean,
        /**
         * AP2 capability from advertised features (1.3.17, issue
         * #14): false = AP1-only receiver, true = AP2 bits present,
         * null = unknown. Only ever consulted in AUTO with no
         * credentials and no learned protocol.
         */
        ap2Capable: Boolean? = null,
        /**
         * RAOP TXT `et` modes (1.3.19, issue #13 round 2): only
         * consulted with [ap2Capable] == false, to restore the AP2
         * fallback for the FairPlay-clone class. Null = no
         * fallback restored (fail-closed).
         */
        et: String? = null,
        /**
         * Exact legacy MFi AVR signature (1.3.19): that class
         * keeps RAOP with NO AP2 fallback even if et ever carried
         * a FairPlay mode.
         */
        legacyMfiAvr: Boolean = false,
    ): RouteDecision {
        return when (pref) {
            // Explicit choices win outright (1.3.1) — including over a
            // stored pairing. The fallback is unchanged: AP2 there
            // pair-verifies when credentials exist.
            ProtocolPref.AP2 -> RouteDecision(
                AirProtocol.AP2, AirProtocol.RAOP, 0,
            )
            ProtocolPref.RAOP -> RouteDecision(
                AirProtocol.RAOP, AirProtocol.AP2, 0,
            )
            // Auto + stored PIN credentials: AP2/verify first,
            // uncapped (the Oct-19 guardrail, Auto-scoped since 1.3.1).
            ProtocolPref.AUTO -> if (hasCreds) {
                RouteDecision(AirProtocol.AP2, AirProtocol.RAOP, 0)
            } else when (learned) {
                AirProtocol.RAOP -> RouteDecision(
                    AirProtocol.RAOP, AirProtocol.AP2, 0,
                )
                AirProtocol.AP2 -> RouteDecision(
                    AirProtocol.AP2, AirProtocol.RAOP, 0,
                )
                // AP1-only receiver (1.3.17, issue #14): advertised
                // features carry no AP2 bit — go RAOP first instead
                // of burning ~27 s of pairing timeouts against it.
                // The legacy MFi AVR class keeps no AP2 fallback
                // (1.3.18: ChrisS85's 1.3.17 log burned ≥15 s more
                // poking a wedged single-session Denon). The
                // FairPlay-clone class regains a bounded AP2
                // fallback after RAOP failure (1.3.19, issue #13:
                // Prowise features have no AP2 bit yet AP2 pairing
                // is proven on it). The escape hatch remains the
                // explicit per-speaker pref above (either direction
                // keeps its fallback).
                null -> if (ap2Capable == false) {
                    RouteDecision(
                        AirProtocol.RAOP,
                        if (fairPlayCloneFallback(
                                ap2Capable, et, legacyMfiAvr,
                            )
                        ) {
                            AirProtocol.AP2
                        } else {
                            null
                        },
                        0,
                    )
                } else {
                    RouteDecision(
                        AirProtocol.AP2,
                        AirProtocol.RAOP,
                        if (raopSplitPort) CAPPED_AP2_MS else 0,
                    )
                }
            }
        }
    }
}
