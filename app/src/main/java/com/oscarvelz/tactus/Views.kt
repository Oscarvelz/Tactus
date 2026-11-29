package com.oscarvelz.tactus

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.min

/**
 * The Tactus Seal: a fingerprint medallion, drawn, never an emoji and never a padlock clip-art.
 * Concentric ridges flow around a dark keyhole heart. The outer ring carries the state:
 * open at the top when ready, closed when locked. Used large on the home screen,
 * small on the floating unlock button and as the centre hint on a locked screen.
 */
class SealView(ctx: Context) : View(ctx) {

    var locked: Boolean = false
    /** 0..1, an accent arc that sweeps the ring (hold-to-unlock, tap progress). */
    var ringProgress: Float = 0f
    /** Tap segments around the ring (floating button): total and filled. */
    var tapSegments: Int = 0
    var tapFilled: Int = 0
    /** -1 off; 0..1 an outward ripple that stops at the ring (centre hint). */
    var ripple: Float = -1f
    /** 0..1 slow breathing phase for the ready state. */
    var breathe: Float = 0f
    /** Floating-button / hint form: smoked glass disc. Home form: mounted on the plinth card. */
    var glassDisc: Boolean = false

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    // Ridge shapes: (radius fraction, start angle, sweep) — fixed so the mark is always the same mark.
    private val ridges = listOf(
        Triple(0.30f, -30f, 300f), Triple(0.40f, 15f, 285f), Triple(0.50f, -55f, 310f),
        Triple(0.60f, 30f, 270f), Triple(0.69f, -15f, 295f), Triple(0.78f, 55f, 255f),
        Triple(0.86f, -40f, 300f)
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pal = context.pal()
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f
        val r = min(w, h) / 2f
        val density = resources.displayMetrics.density

        if (glassDisc) {
            p.style = Paint.Style.FILL
            p.color = if (locked) pal.bgDeep else pal.raised
            p.alpha = 235
            canvas.drawCircle(cx, cy, r - density * 1f, p)
            p.alpha = 255
        }

        // Outer ring: open at the top when ready, closed when locked.
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = density * 2.2f
        p.color = if (locked) pal.accent else pal.accentBright
        if (!locked) p.alpha = (170 + (breathe * 60)).toInt().coerceIn(0, 255)
        val ringRect = RectF(cx - r * 0.94f, cy - r * 0.94f, cx + r * 0.94f, cy + r * 0.94f)
        if (locked) canvas.drawCircle(cx, cy, r * 0.94f, p)
        else canvas.drawArc(ringRect, -90f + 28f, 360f - 56f, false, p)
        p.alpha = 255

        // Tap segments (floating button): small arcs outside the ridges.
        if (tapSegments > 1) {
            val segRect = RectF(cx - r * 0.80f, cy - r * 0.80f, cx + r * 0.80f, cy + r * 0.80f)
            val step = 360f / tapSegments
            for (i in 0 until tapSegments) {
                p.color = if (i < tapFilled) pal.accent else pal.borderQuiet
                p.strokeWidth = density * 3f
                canvas.drawArc(segRect, -90f + i * step + 4f, step - 8f, false, p)
            }
        }

        // Ripple (centre hint): grows from the heart and stops at the ring.
        if (ripple >= 0f) {
            p.color = pal.accent
            p.strokeWidth = density * 1.6f
            p.alpha = ((1f - ripple) * 200).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * (0.2f + ripple * 0.72f), p)
            p.alpha = 255
        }

        // Ridges.
        p.strokeWidth = density * 2.4f
        for ((frac, start, sweep) in ridges) {
            val rad = r * frac
            val rf = RectF(cx - rad, cy - rad, cx + rad, cy + rad)
            p.color = pal.accentBright
            p.alpha = if (locked) 90 else 235
            canvas.drawArc(rf, start, sweep, false, p)
        }
        p.alpha = 255

        // Keyhole heart: dark negative when ready, solid gold point when locked.
        if (locked) {
            p.style = Paint.Style.FILL
            p.color = pal.accent
            canvas.drawCircle(cx, cy, r * 0.075f, p)
        } else {
            p.style = Paint.Style.FILL
            p.color = if (glassDisc) pal.bgDeep else pal.bg
            canvas.drawCircle(cx, cy - r * 0.045f, r * 0.085f, p)
            val path = android.graphics.Path()
            path.moveTo(cx - r * 0.055f, cy + r * 0.01f)
            path.lineTo(cx + r * 0.055f, cy + r * 0.01f)
            path.lineTo(cx + r * 0.028f, cy + r * 0.16f)
            path.lineTo(cx - r * 0.028f, cy + r * 0.16f)
            path.close()
            canvas.drawPath(path, p)
        }

        // Progress sweep (hold to unlock on the Seal, final-tap flourish on the button).
        if (ringProgress > 0f) {
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = density * 3.4f
            p.color = pal.accentBright
            canvas.drawArc(ringRect, -90f, 360f * ringProgress.coerceIn(0f, 1f), false, p)
        }
    }

    companion object {
        /** The seal as a small standalone medallion view with a glass disc. */
        fun medallion(ctx: Context, sizeDp: Int): SealView {
            val s = SealView(ctx)
            s.glassDisc = true
            val px = ctx.dp(sizeDp)
            s.layoutParams = android.view.ViewGroup.LayoutParams(px, px)
            return s
        }
    }
}
