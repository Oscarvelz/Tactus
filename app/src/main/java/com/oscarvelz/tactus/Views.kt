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
 * The Tactus Seal: since 1.9.0, the navy glass shield Oscar chose from the
 * mockups (round 1, number 3): a deep navy glass disc with a chrome rim, a
 * pale silver-blue shield outline and a solid keyhole at its heart. Drawn,
 * never an image, so it stays crisp at every size from the 36 dp header
 * medallion to the centre unlock door. The shield's line carries the state:
 * bright and solid when locked, breathing softly when ready. The mark's
 * glass wears the theme: navy keeps the chosen mockup's face exactly, and
 * gold wears obsidian glass with a gold rim and line (Oscar's ruling,
 * 2026-12-20: the theme changes the seal's colour too; nothing stays blue
 * under gold, nor gold under navy).
 */
class SealView(ctx: Context) : View(ctx) {

    var locked: Boolean = false
    /** 0..1, a silver arc that sweeps the rim (hold-to-unlock, tap progress). */
    var ringProgress: Float = 0f
    /** Tap segments around the rim: total and filled. */
    var tapSegments: Int = 0
    var tapFilled: Int = 0
    /** -1 off; 0..1 an outward ripple that stops at the rim. */
    var ripple: Float = -1f
    /** 0..1 slow breathing phase for the ready state. */
    var breathe: Float = 0f
    /** 0..1 slow ambient animation: the shield's glow pulses. */
    var animPhase: Float = 0f
    /** Kept for the call sites that name the floating form; the seal is a
     *  glass medallion in every place now. */
    var glassDisc: Boolean = false

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    // The medallion's face, one per theme: glass deep, mid and light, the
    // chrome and its dimmer half, the line colour, and the unfilled segment.
    private class Face(
        val deep: Int, val mid: Int, val light: Int,
        val chrome: Int, val chromeDim: Int, val line: Int, val segOff: Int
    )

    // The chosen mockup's own colours: navy glass, chrome, silver-blue line.
    private val navyFace = Face(
        0xFF0A142E.toInt(), 0xFF16264A.toInt(), 0xFF2A3D6B.toInt(),
        0xFFD7E1F2.toInt(), 0xFF8FA5CC.toInt(), 0xFFA9C0FA.toInt(), 0xFF3D5480.toInt()
    )
    // Obsidian glass: warm dark glass lit bronze at the top, a gold rim and
    // line, pale gold where the chrome sits in the navy face.
    private val goldFace = Face(
        0xFF0C0A07.toInt(), 0xFF1D1811.toInt(), 0xFF3A3122.toInt(),
        0xFFF2E3B6.toInt(), 0xFF9A7F3F.toInt(), 0xFFE3C878.toInt(), 0xFF4A3E22.toInt()
    )

    private fun face(): Face = if (context.themeId == "NAVY") navyFace else goldFace

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2f; val cy = h / 2f
        val r = min(w, h) / 2f
        val pulse = kotlin.math.sin(animPhase * 2 * Math.PI).toFloat()
        // The face's colours, local names over the drawing's own vocabulary.
        val f = face()
        val navyLight = f.light; val navyMid = f.mid; val navyDeep = f.deep
        val silver = f.chrome; val silverDim = f.chromeDim; val line = f.line; val segOff = f.segOff

        // The glass disc: lighter toward the top-left, deep at the edge.
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(
            cx - r * 0.35f, cy - r * 0.4f, r * 1.55f,
            intArrayOf(navyLight, navyMid, navyDeep),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r - r * 0.01f, p)
        p.shader = null

        // The glass sheen: one soft highlight pooled at the top, clipped to the disc.
        val clip = android.graphics.Path()
        clip.addCircle(cx, cy, r - r * 0.01f, android.graphics.Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        p.color = 0xFFFFFF
        p.alpha = 16
        val sheen = RectF(cx - r * 0.95f, cy - r * 1.25f, cx + r * 0.55f, cy - r * 0.25f)
        canvas.drawOval(sheen, p)
        p.alpha = 255
        canvas.restore()

        // The chrome rim: a lit ring with a brighter arc across the top, and a
        // hairline of light just inside it.
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.color = silverDim
        p.strokeWidth = r * 0.055f
        canvas.drawCircle(cx, cy, r * 0.955f, p)
        p.color = silver
        val rimRect = RectF(cx - r * 0.955f, cy - r * 0.955f, cx + r * 0.955f, cy + r * 0.955f)
        canvas.drawArc(rimRect, -150f, 120f, false, p)
        p.color = line
        p.alpha = 110
        p.strokeWidth = r * 0.014f
        canvas.drawCircle(cx, cy, r * 0.885f, p)
        p.alpha = 255

        // Tap segments ride just inside the rim.
        if (tapSegments > 1) {
            val segRect = RectF(cx - r * 0.83f, cy - r * 0.83f, cx + r * 0.83f, cy + r * 0.83f)
            val step = 360f / tapSegments
            p.strokeWidth = r * 0.05f
            for (i in 0 until tapSegments) {
                p.color = if (i < tapFilled) silver else segOff
                canvas.drawArc(segRect, -90f + i * step + 4f, step - 8f, false, p)
            }
        }

        // Ripple: grows from the heart and stops at the rim.
        if (ripple >= 0f) {
            p.color = line
            p.strokeWidth = r * 0.03f
            p.alpha = ((1f - ripple) * 200).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, r * (0.2f + ripple * 0.66f), p)
            p.alpha = 255
        }

        // The shield: a classic outline, peaked at the top, pointed at the base.
        val sw = r * 1.04f; val sh = r * 1.16f
        val top = cy - sh / 2f; val bottom = cy + sh / 2f
        val shield = android.graphics.Path()
        shield.moveTo(cx, top)
        shield.quadTo(cx + sw * 0.30f, top + sh * 0.10f, cx + sw / 2f, top + sh * 0.17f)
        shield.lineTo(cx + sw / 2f, cy + sh * 0.10f)
        shield.quadTo(cx + sw / 2f, cy + sh * 0.37f, cx, bottom)
        shield.quadTo(cx - sw / 2f, cy + sh * 0.37f, cx - sw / 2f, cy + sh * 0.10f)
        shield.lineTo(cx - sw / 2f, top + sh * 0.17f)
        shield.quadTo(cx - sw * 0.30f, top + sh * 0.10f, cx, top)
        shield.close()
        // A soft glow under the line while ready, breathing with the ambient phase.
        if (!locked) {
            p.style = Paint.Style.STROKE
            p.strokeJoin = Paint.Join.ROUND
            p.color = line
            p.alpha = (40 + pulse * 18 + breathe * 14).toInt().coerceIn(8, 90)
            p.strokeWidth = r * 0.11f
            canvas.drawPath(shield, p)
        }
        p.style = Paint.Style.STROKE
        p.strokeJoin = Paint.Join.ROUND
        p.color = line
        p.alpha = if (locked) 255 else (215 + (breathe * 40)).toInt().coerceIn(0, 255)
        p.strokeWidth = r * 0.048f
        canvas.drawPath(shield, p)
        p.alpha = 255

        // The keyhole heart: solid silver, always read at any size.
        p.style = Paint.Style.FILL
        p.color = if (locked) silver else line
        if (!locked) p.alpha = (215 + (breathe * 40)).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy - sh * 0.02f, r * 0.115f, p)
        val stem = android.graphics.Path()
        stem.moveTo(cx - r * 0.058f, cy + sh * 0.045f)
        stem.lineTo(cx + r * 0.058f, cy + sh * 0.045f)
        stem.lineTo(cx + r * 0.092f, cy + sh * 0.27f)
        stem.lineTo(cx - r * 0.092f, cy + sh * 0.27f)
        stem.close()
        canvas.drawPath(stem, p)
        p.alpha = 255

        // Progress sweep (hold to unlock on the home Seal): a silver arc on the rim.
        if (ringProgress > 0f) {
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            p.strokeWidth = r * 0.05f
            p.color = silver
            val progRect = RectF(cx - r * 0.885f, cy - r * 0.885f, cx + r * 0.885f, cy + r * 0.885f)
            canvas.drawArc(progRect, -90f, 360f * ringProgress.coerceIn(0f, 1f), false, p)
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
