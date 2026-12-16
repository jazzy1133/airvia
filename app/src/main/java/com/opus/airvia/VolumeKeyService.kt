package com.opus.airvia

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast

/**
 * Opt-in fallback for the volume buttons (issue #5).
 *
 * [VolumeKeys] relies on Android ranking Airvia's remote-volume media
 * session above the foreground app's own session. On some OEM stacks
 * (Xiaomi HyperOS) it doesn't, and the keys leak to the phone stream.
 * An accessibility service that requests key-event filtering sees the
 * hardware volume keys BEFORE the media-session stack does, so routing
 * no longer depends on that ranking.
 *
 * Deliberately narrow:
 *  - Acts only while a cast is active; otherwise every key is passed
 *    through untouched, so the buttons are the phone's again.
 *  - Draws its own volume bar ([VolumeBarOverlay]); the system bar is
 *    laggy and unreadable for a remote session on HyperOS.
 *  - Handles only KEYCODE_VOLUME_UP / KEYCODE_VOLUME_DOWN.
 *  - Reads no screen content: the config requests no event types and
 *    [onAccessibilityEvent] is a no-op.
 *
 * Enabling the service in system Accessibility settings is the opt-in;
 * there is no other switch.
 */
class VolumeKeyService : AccessibilityService() {
    private var toast: Toast? = null
    private var overlay: VolumeBarOverlay? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        overlay = VolumeBarOverlay(this)
        LogBus.log("[volume] key service connected (opt-in fallback on)")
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
        // Not casting: let the system handle the key normally.
        if (!CastEngine.isActive || CastEngine.activeCount == 0) return false

        // Consume both DOWN and UP so the system never sees half a press.
        // Held keys auto-repeat as further DOWN events.
        if (event.action == KeyEvent.ACTION_DOWN) {
            val dir = if (code == KeyEvent.KEYCODE_VOLUME_UP) 1 else -1
            // Apply the step, then draw our own bar from the new level
            // in the same call: no system round trip, so no lag.
            // onKeyEvent already runs on the main thread: no posting.
            CastEngine.stepAllVolumes(dir * STEP_PCT)
            val level = CastEngine.volumePct
            if (overlay?.show(level) != true) showLevel()
        }
        return true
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
        toast?.cancel()
        overlay?.remove()
        overlay = null
        LogBus.log("[volume] key service stopped")
        super.onDestroy()
    }

    companion object {
        /** Fallback step; matches the media-session path in [VolumeKeys]. */
        private const val STEP_PCT = 5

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
