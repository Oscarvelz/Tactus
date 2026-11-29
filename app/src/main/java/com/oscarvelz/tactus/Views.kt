package com.oscarvelz.tactus

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlin.math.min

/**
 * The Tactus Seal: a fingerprint medallion, drawn, never an emoji and never a padlock clip-art.
 * Fine ridges flow around a dark keyhole heart, their arcs broken at different points so the
 * mark reads as a fingerprint and not as a target. The outer ring carries the state:
 * open at the top when ready, closed when locked. Used large on the home screen,
 * and at the centre of the locked screen as the unlock door itself.
 */
class SealView(ctx: Context) : View(ctx) {

    var locked: Boolean = false
    /** 0..1, an accent arc that sweeps the ring (hold-to-unlock, tap progress). */
    var ringProgress: Float = 0f
    /** Tap segments around the ring: total and filled. */
    var tapSegments: Int = 0
    var tapFilled: Int = 0
    /** -1 off; 0..1 an outward ripple that stops at the ring. */
    var ripple: Float = -1f
    /** 0..1 slow breathing phase for the ready state. */
    var breathe: Float = 0f
    /** 0..1 slow ambient animation: the ridge field drifts a few degrees and back, the halo pulses. */
    var animPhase: Float = 0f
    /** Floating medallion form: smoked glass disc. Home form: mounted on the plinth card. */
    var glassDisc: Boolean = false

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    // Ridge shapes: (radius fraction, start angle, sweep, stroke dp) — fixed, so the mark is always the same mark.
    private val ridges = listOf(
        Ridge(0.30f, -35f, 295f, 2.6f), Ridge(0.40f, 20f, 270f, 2.4f), Ridge(0.50f, -60f, 305f, 2.3f),
        Ridge(0.60f, 35f, 255f, 2.1f), Ridge(0.69f, -20f, 290f, 2.0f), Ridge(0.78f, 60f, 240f, 1.9f),
        Ridge(0.86f, -45f, 295f, 1.8f)
    )
    private data class Ridge(val frac: Float, val start: Float, val sweep: Float, val strokeDp: Float)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pal = context.pal()
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f
        val r = min(w, h) / 2f
        val density = resources.displayMetrics.density
        // The ridge field sits a breath above centre, the way a real whorl does.
        val ry = cy - r * 0.03f

        if (glassDisc) {
            // Smoked glass: lighter at the heart, deep at the edge, one hairline of light at the rim.
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(pal.raised, pal.bgDeep),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r - density * 0.5f, p)
            p.shader = null
        }

        // Soft halo behind the ring, pulsing with the ambient animation.
        val pulse = kotlin.math.sin(animPhase * 2 * Math.PI).toFloat()
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.color = pal.accent
        p.alpha = (26 + pulse * 12).toInt().coerceIn(4, 60)
        p.strokeWidth = density * 6f
        canvas.drawCircle(cx, cy, r * 0.94f, p)
        p.alpha = 255

        // Outer ring: open at the top when ready, closed when locked.
        p.strokeWidth = density * 1.7f
        p.color = if (locked) pal.accent else pal.accentBright
        if (!locked) p.alpha = (170 + (breathe * 60)).toInt().coerceIn(0, 255)
        val ringRect = RectF(cx - r * 0.94f, cy - r * 0.94f, cx + r * 0.94f, cy + r * 0.94f)
        if (locked) canvas.drawCircle(cx, cy, r * 0.94f, p)
        else canvas.drawArc(ringRect, -90f + 28f, 360f - 56f, false, p)
        p.alpha = 255

        // Tap segments: small arcs between the ridges and the ring.
        if (tapSegments > 1) {
            val segRect = RectF(cx - r * 0.815f, cy - r * 0.815f, cx + r * 0.815f, cy + r * 0.815f)
            val step = 360f / tapSegments
            for (i in 0 until tapSegments) {
                p.color = if (i < tapFilled) pal.accent else pal.borderQuiet
                p.strokeWidth = density * 2.6f
                canvas.drawArc(segRect, -90f + i * step + 4f, step - 8f, false, p)
            }
        }

        // Ripple: grows from the heart and stops at the ring.
        if (ripple >= 0f) {
            p.color = pal.accent
            p.strokeWidth = density * 1.4f
            p.alpha = ((1f - ripple) * 200).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * (0.2f + ripple * 0.72f), p)
            p.alpha = 255
        }

        // Ridges, drifting a few degrees with the ambient animation when ready.
        val drift = if (locked) 0f else pulse * 5f
        for (ridge in ridges) {
            val rad = r * ridge.frac
            val rf = RectF(cx - rad, ry - rad, cx + rad, ry + rad)
            p.color = pal.accentBright
            p.alpha = if (locked) 110 else 235
            p.strokeWidth = density * ridge.strokeDp
            canvas.drawArc(rf, ridge.start + drift, ridge.sweep, false, p)
        }
        p.alpha = 255

        // Keyhole heart: dark negative when ready, solid gold point when locked.
        if (locked) {
            p.style = Paint.Style.FILL
            p.color = pal.accent
            canvas.drawCircle(cx, ry, r * 0.07f, p)
        } else {
            p.style = Paint.Style.FILL
            p.color = if (glassDisc) pal.bgDeep else pal.bg
            canvas.drawCircle(cx, ry - r * 0.04f, r * 0.08f, p)
            val path = android.graphics.Path()
            path.moveTo(cx - r * 0.052f, ry + r * 0.012f)
            path.lineTo(cx + r * 0.052f, ry + r * 0.012f)
            path.lineTo(cx + r * 0.026f, ry + r * 0.155f)
            path.lineTo(cx - r * 0.026f, ry + r * 0.155f)
            path.close()
            canvas.drawPath(path, p)
        }

        // Progress sweep (hold to unlock on the home Seal).
        if (ringProgress > 0f) {
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = density * 3f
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

/** Small line glyphs for the home doors, drawn in the theme accent on a soft disc. */
class GlyphView(ctx: Context, private val kind: Kind) : View(ctx) {
    enum class Kind { UNLOCK, SCREEN, APPEARANCE, ALIVE }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pal = context.pal()
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f
        val r = min(w, h) / 2f
        val d = resources.displayMetrics.density
        p.style = Paint.Style.FILL
        p.color = pal.accentSoft
        canvas.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE
        p.color = pal.accentBright
        p.strokeWidth = d * 1.8f
        p.strokeCap = Paint.Cap.ROUND
        when (kind) {
            Kind.UNLOCK -> {
                // The open ring: our way back in.
                val rect = RectF(cx - r * 0.52f, cy - r * 0.52f, cx + r * 0.52f, cy + r * 0.52f)
                canvas.drawArc(rect, -90f + 35f, 360f - 70f, false, p)
                p.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, r * 0.13f, p)
            }
            Kind.SCREEN -> {
                // A screen, with the seal's heart inside.
                val rect = RectF(cx - r * 0.55f, cy - r * 0.42f, cx + r * 0.55f, cy + r * 0.42f)
                canvas.drawRoundRect(rect, d * 4f, d * 4f, p)
                p.style = Paint.Style.FILL
                canvas.drawCircle(cx, cy, r * 0.12f, p)
            }
            Kind.APPEARANCE -> {
                // A circle half in light: the two themes.
                val rect = RectF(cx - r * 0.5f, cy - r * 0.5f, cx + r * 0.5f, cy + r * 0.5f)
                canvas.drawArc(rect, 90f, 180f, false, p)
                canvas.drawArc(rect, -90f, 180f, false, p)
                p.style = Paint.Style.FILL
                canvas.drawArc(rect, 90f, 180f, true, p)
            }
            Kind.ALIVE -> {
                // A pulse line: the lock that stays alive.
                val path = android.graphics.Path()
                path.moveTo(cx - r * 0.58f, cy)
                path.lineTo(cx - r * 0.22f, cy)
                path.lineTo(cx - r * 0.08f, cy - r * 0.34f)
                path.lineTo(cx + r * 0.10f, cy + r * 0.34f)
                path.lineTo(cx + r * 0.24f, cy)
                path.lineTo(cx + r * 0.58f, cy)
                canvas.drawPath(path, p)
            }
        }
    }
}

/**
 * A wave where the finger lands: two rings run outward and fade, like a stone in still water.
 * Drawn by the lock service over the blocked screen; it never takes a touch itself.
 */
class RippleView(ctx: Context) : View(ctx) {
    /** 0..1 across the wave's short life. */
    var progress: Float = 0f

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pal = context.pal()
        val cx = width / 2f; val cy = height / 2f
        val maxR = min(width, height) / 2f
        val density = resources.displayMetrics.density
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        for (i in 0..1) {
            val t = (progress - i * 0.18f).coerceIn(0f, 1f)
            if (t <= 0f) continue
            p.color = pal.accentBright
            p.alpha = ((1f - t) * 190).toInt().coerceIn(0, 255)
            p.strokeWidth = density * (2.2f - t * 1.2f)
            canvas.drawCircle(cx, cy, maxR * (0.15f + t * 0.85f), p)
        }
        // The heart of the wave: a small bright point that fades first.
        p.style = Paint.Style.FILL
        p.color = pal.accentBright
        p.alpha = ((1f - progress) * 220).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, density * 3f, p)
        p.alpha = 255
    }
}
