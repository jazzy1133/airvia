package com.opus.airvia

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

/**
 * Opt-in FALLBACK for the volume buttons (issue #5).
 *
 * The primary path is [VolumeKeys]: a remote-volume media session that
 * Android routes the hardware keys to. Android picks the playing
 * session that most recently started or resumed (AOSP
 * MediaSessionStack), so a music app resumed after the cast began can
 * take the keys — on stock Android too, and always on Android 12.0 and
 * on builds that turn off volume keys for remote sessions. Then the
 * key moves the phone's own media volume instead of the speaker.
 *
 * An accessibility service with key filtering sees the keys before the
 * media-session stack does. To stay a fallback, it decides per key
 * with [KeyFallback]:
 *  - by default it passes every key through and watches whether our
 *    VolumeProvider gets called; when it does, nothing else happens
 *    and the system volume bar shows as usual;
 *  - when a key misses our session, it applies the missed steps to the
 *    speaker, handles keys itself for the rest of the cast (with its
 *    own bar, [VolumeBarOverlay]) and remembers that this phone needs
 *    it, so later casts are handled from the first key.
 *
 * Narrow by design: only KEYCODE_VOLUME_UP/DOWN, only while casting,
 * no event types requested and no screen content read.
 */
class VolumeKeyService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private var toast: Toast? = null
    private var overlay: VolumeBarOverlay? = null
    private val fallback = KeyFallback()
    private var seenEpoch = -1

    /** Key codes whose DOWN was passed on: their UP is passed too, so
     *  the system never sees half a press when the mode flips. */
    private val passedDown = HashSet<Int>()

    private val check = Runnable { runCheck() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        overlay = VolumeBarOverlay(this)
        VolumeKeys.providerListener = { onProviderCalled() }
        LogBus.log("[volume] key fallback service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty: we only filter key events.
    }

    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP &&
            code != KeyEvent.KEYCODE_VOLUME_DOWN
        ) {
            return false
        }
        syncCastState()

        if (event.action == KeyEvent.ACTION_UP) {
            if (passedDown.remove(code)) return false
            return fallback.intercepting
        }
        if (event.action != KeyEvent.ACTION_DOWN) return fallback.intercepting

        val dir = if (code == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1
        return when (fallback.onKeyDown(dir, SystemClock.uptimeMillis())) {
            KeyFallback.Decision.PASS -> {
                if (VolumeKeys.casting) {
                    passedDown.add(code)
                    // Give the system time to deliver it to our session.
                    main.removeCallbacks(check)
                    main.postDelayed(check, KeyFallback.PROBE_WINDOW_MS)
                }
                false
            }
            KeyFallback.Decision.CONSUME -> {
                step(dir)
                true
            }
        }
    }

    /** Start/stop the per-cast state when the cast changes. */
    private fun syncCastState() {
        val casting = VolumeKeys.casting && CastEngine.activeCount > 0
        if (casting && seenEpoch != VolumeKeys.castEpoch) {
            seenEpoch = VolumeKeys.castEpoch
            val remembered = Prefs.keyLeakAt(this) > 0
            fallback.onCastStart(rememberedLeak = remembered)
            passedDown.clear()
            LogBus.log(
                "[volume] fallback " +
                    if (remembered) "handling keys (needed on this phone before)"
                    else "standing by: watching whether keys reach the speaker",
            )
        } else if (!casting && seenEpoch != -1) {
            seenEpoch = -1
            fallback.onCastStop()
            main.removeCallbacks(check)
            passedDown.clear()
        }
    }

    private fun onProviderCalled() {
        val wasUnknown = fallback.outcome == KeyFallback.Outcome.UNKNOWN
        fallback.onProviderCallback(SystemClock.uptimeMillis())
        if (wasUnknown && fallback.outcome == KeyFallback.Outcome.ROUTED) {
            main.removeCallbacks(check)
            Prefs.saveKeyRouted(this)
            LogBus.log("[volume] key reached Airvia's session — fallback not needed")
        }
    }

    private fun runCheck() {
        val leaked = fallback.onCheck(SystemClock.uptimeMillis()) ?: return
        Prefs.saveKeyLeak(this, "probe")
        LogBus.log(
            "[volume] key missed Airvia's session (went to the phone) — " +
                "fallback now handles the buttons",
        )
        if (leaked != 0) step(leaked)
    }

    /** Apply [steps] key presses to every speaker and show the bar. */
    private fun step(steps: Int) {
        CastEngine.stepAllVolumes(steps * STEP_PCT)
        val level = CastEngine.volumePct
        if (overlay?.show(level) != true) showLevel()
    }

    /** Fallback only: toast, used when the overlay can't be shown. */
    private fun showLevel() {
        val sessions = CastEngine.snapshot()
        if (sessions.isEmpty()) return
        val text = if (sessions.size == 1) {
            "Speaker volume ${sessions[0].volumePct}%"
        } else {
            "Speakers: " + sessions.joinToString(" · ") { "${it.volumePct}%" }
        }
        toast?.cancel()
        toast = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT)
            .also { it.show() }
    }

    override fun onDestroy() {
        main.removeCallbacks(check)
        VolumeKeys.providerListener = null
        toast?.cancel()
        overlay?.remove()
        overlay = null
        LogBus.log("[volume] key fallback service stopped")
        super.onDestroy()
    }

    companion object {
        /** Fallback step; matches the media-session path in [VolumeKeys]. */
        private const val STEP_PCT = 5

        /**
         * Open the Accessibility list. The one-service details screen
         * (ACCESSIBILITY_DETAILS_SETTINGS) would be ideal, but Android
         * guards it with OPEN_ACCESSIBILITY_DETAILS_SETTINGS, a
         * system-only permission (confirmed on HyperOS 3 / Android 16).
         * The AOSP extra below scrolls to and highlights our entry where
         * supported; the Tune card shows the path.
         */
        fun openAccessibilitySettings(ctx: Context) {
            val me = ComponentName(ctx, VolumeKeyService::class.java).flattenToString()
            val list = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(":settings:fragment_args_key", me)
                .putExtra(
                    ":settings:show_fragment_args",
                    android.os.Bundle().apply { putString(":settings:fragment_args_key", me) },
                )
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                ctx.startActivity(list)
            } catch (_: Exception) {
            }
        }

        /** True when the user has enabled this service in Settings. */
        fun isEnabled(ctx: Context): Boolean {
            val enabled = try {
                Settings.Secure.getString(
                    ctx.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                )
            } catch (_: Exception) {
                null
            } ?: return false
            val me = ComponentName(ctx, VolumeKeyService::class.java)
            return enabled.split(':').any {
                val c = ComponentName.unflattenFromString(it)
                c != null && c == me
            }
        }
    }
}
