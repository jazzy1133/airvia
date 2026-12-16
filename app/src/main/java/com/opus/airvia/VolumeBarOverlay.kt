package com.opus.airvia

import android.content.Context
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.view.WindowManager

/**
 * Airvia's own on-screen volume bar, drawn by [VolumeKeyService] as an
 * accessibility overlay (no extra permission). Used instead of the
 * system bar because (a) it is updated synchronously from the key
 * handler — no round trip through the media-session stack — and (b)
 * HyperOS draws the system bar for a remote session with a transparent
 * track, so the level can't be read against the full range.
 *
 * Main thread only. Auto-hides after [HIDE_MS].
 */
class VolumeBarOverlay(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private var view: BarView? = null

    private val hide = Runnable { fadeOut() }

    /** True while the exit animation runs; a new [show] cancels it. */
    private var hiding = false

    /** Show (or update) the bar at [pct] 0..100. Returns false if the
     *  overlay window couldn't be added. */
    fun show(pct: Int): Boolean {
        return try {
            val level = pct.coerceIn(0, 100)
            val existing = view
            if (existing != null) {
                if (hiding) {
                    // Interrupted exit: snap back to fully visible.
                    hiding = false
                    existing.animate().cancel()
                    existing.visibility = View.VISIBLE
                    existing.alpha = 1f
                    existing.translationY = 0f
                    existing.scaleX = 1f
                    existing.scaleY = 1f
                }
                existing.setLevel(level, animate = true)
            } else {
                val v = BarView(ctx)
                v.setLevel(level, animate = false)
                val d = ctx.resources.displayMetrics.density
                v.alpha = 0f
                v.translationY = -ENTER_OFFSET_DP * d
                v.scaleX = 0.92f
                v.scaleY = 0.92f
                wm.addView(v, params())
                view = v
                v.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(320)
                    .setInterpolator(OvershootInterpolator(1.1f))
                    .start()
            }
            main.removeCallbacks(hide)
            main.postDelayed(hide, HIDE_MS)
            true
        } catch (_: Exception) {
            view = null
            false
        }
    }

    /** Animated exit, then detach. */
    private fun fadeOut() {
        val v = view ?: return
        hiding = true
        val d = ctx.resources.displayMetrics.density
        v.animate()
            .alpha(0f)
            .translationY(-EXIT_OFFSET_DP * d)
            .scaleX(0.96f)
            .scaleY(0.96f)
            .setDuration(240)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (hiding && view === v) {
                    // Draw nothing first, THEN detach a moment later, so
                    // the window's removal can't flash a last frame.
                    v.visibility = View.INVISIBLE
                    main.postDelayed({ if (hiding && view === v) remove() }, 120)
                }
            }
            .start()
    }

    fun remove() {
        main.removeCallbacks(hide)
        hiding = false
        val v = view ?: return
        view = null
        v.stopAnimations()
        try {
            wm.removeViewImmediate(v)
        } catch (_: Exception) {
        }
    }

    private fun params(): WindowManager.LayoutParams {
        val d = ctx.resources.displayMetrics.density
        return WindowManager.LayoutParams(
            (WIDTH_DP * d).toInt(),
            (HEIGHT_DP * d).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                // Windows added through WindowManager are NOT hardware
                // accelerated unless asked; without this every frame
                // of the animation is drawn on the CPU and looks choppy.
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Empty animation style: without it the system plays its own
            // default fade on add/remove of the window, which showed up
            // as a ghost flicker after our own exit animation.
            windowAnimations = android.R.style.Animation
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (TOP_MARGIN_DP * d).toInt()
        }
    }

    /**
     * Dark pill: speaker icon, full-width track, filled level with a
     * knob, percent. The fill glides to each new level and the icon
     * gives a small pulse on every change.
     */
    private class BarView(ctx: Context) : View(ctx) {
        private val d = ctx.resources.displayMetrics.density
        private var target = 0
        private var shown = 0f
        private var pulse = 0f
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF0242428.toInt() }
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFFFFF }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 14f * d
            textAlign = Paint.Align.RIGHT
        }

        // By name: this project's build compiles Kotlin before it
        // generates R, so R.drawable isn't visible to source files.
        private fun icon(ctx: Context, name: String) = ctx.resources
            .getIdentifier(name, "drawable", ctx.packageName)
            .takeIf { it != 0 }
            ?.let { ctx.getDrawable(it) }

        private val up = icon(ctx, "ic_volume_up")
        private val down = icon(ctx, "ic_volume_down")
        private val rect = RectF()

        init {
            // Alpha/translation/scale animate on the GPU as one layer.
            setLayerType(LAYER_TYPE_HARDWARE, null)
        }

        private var levelAnim: ValueAnimator? = null
        private var pulseAnim: ValueAnimator? = null

        fun setLevel(p: Int, animate: Boolean) {
            val changed = p != target
            target = p
            levelAnim?.cancel()
            if (!animate) {
                shown = p.toFloat()
                invalidate()
                return
            }
            levelAnim = ValueAnimator.ofFloat(shown, p.toFloat()).apply {
                duration = 240
                interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)
                addUpdateListener {
                    shown = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
            if (changed) {
                pulseAnim?.cancel()
                pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 280
                    addUpdateListener {
                        pulse = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        }

        fun stopAnimations() {
            levelAnim?.cancel()
            pulseAnim?.cancel()
            animate().cancel()
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            rect.set(0f, 0f, w, h)
            c.drawRoundRect(rect, h / 2, h / 2, bg)

            // Icon with a small "bump" on each change (peaks mid-way).
            val icon = if (target <= 40) down else up
            val isz = (24 * d).toInt()
            val ix = (16 * d).toInt()
            val iy = ((h - isz) / 2).toInt()
            val bump = 1f + 0.22f * Math.sin(Math.PI * pulse).toFloat()
            c.save()
            c.scale(bump, bump, ix + isz / 2f, iy + isz / 2f)
            icon?.setBounds(ix, iy, ix + isz, iy + isz)
            icon?.draw(c)
            c.restore()

            val tl = ix + isz + 12 * d
            val tr = w - 62 * d
            val th = 6 * d
            val ty = (h - th) / 2
            rect.set(tl, ty, tr, ty + th)
            c.drawRoundRect(rect, th / 2, th / 2, track)

            val fx = tl + (tr - tl) * shown / 100f
            rect.set(tl, ty, fx, ty + th)
            c.drawRoundRect(rect, th / 2, th / 2, fill)
            // Knob at the end of the fill.
            c.drawCircle(fx, h / 2, 6.5f * d, fill)

            val base = h / 2 - (text.descent() + text.ascent()) / 2
            c.drawText("${Math.round(shown)}%", w - 18 * d, base, text)
        }
    }

    private companion object {
        const val HIDE_MS = 1500L
        const val WIDTH_DP = 280
        const val HEIGHT_DP = 52
        const val TOP_MARGIN_DP = 56
        const val ENTER_OFFSET_DP = 28
        const val EXIT_OFFSET_DP = 16
    }
}
