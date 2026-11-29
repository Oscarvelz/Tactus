package com.oscarvelz.tactus

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/**
 * One design language, two palettes.
 * GOLD (default) follows the app icon: fine gold line work on near black.
 * NAVY keeps the inspiration app's deep blues. Geometry never changes:
 * cards with a 1dp border, no shadows, tonal steps background -> sunken -> card -> raised.
 */
data class Palette(
    val bg: Int, val bgDeep: Int, val card: Int, val raised: Int, val sunken: Int,
    val border: Int, val borderQuiet: Int,
    val text: Int, val textSecondary: Int, val textDisabled: Int,
    val accent: Int, val accentBright: Int, val accentSoft: Int, val accentPressed: Int,
    val switchOffTrack: Int, val switchOffThumb: Int, val switchOnThumb: Int,
    val danger: Int, val dangerSoft: Int, val scrim: Int
)

private fun c(hex: String) = Color.parseColor(hex)

val GOLD = Palette(
    bg = c("#141318"), bgDeep = c("#100F13"), card = c("#1B1A21"), raised = c("#23222B"), sunken = c("#17161C"),
    border = c("#3AD4AF37"), borderQuiet = c("#26E3C878"),
    text = c("#F2EEE3"), textSecondary = c("#A79F8D"), textDisabled = c("#6B6659"),
    accent = c("#D4AF37"), accentBright = c("#E3C878"), accentSoft = c("#2ED4AF37"), accentPressed = c("#B8912B"),
    switchOffTrack = c("#3A383F"), switchOffThumb = c("#8E887A"), switchOnThumb = c("#141318"),
    danger = c("#C96A5E"), dangerSoft = c("#2EC96A5E"), scrim = c("#B3141318")
)

val NAVY = Palette(
    bg = c("#0B1530"), bgDeep = c("#081021"), card = c("#1B2A52"), raised = c("#24355F"), sunken = c("#141F40"),
    border = c("#2E7C9BF5"), borderQuiet = c("#1AFFFFFF"),
    text = c("#EDF1FB"), textSecondary = c("#9AA8CC"), textDisabled = c("#5F6E94"),
    accent = c("#7C9BF5"), accentBright = c("#A9C0FA"), accentSoft = c("#2E7C9BF5"), accentPressed = c("#5F83E0"),
    switchOffTrack = c("#2C3B66"), switchOffThumb = c("#7E8DB3"), switchOnThumb = c("#FFFFFF"),
    danger = c("#D77E7E"), dangerSoft = c("#2ED77E7E"), scrim = c("#B30B1530")
)

/** GOLD or NAVY */
var Context.themeId: String
    get() = sp().getString("theme_id", "GOLD") ?: "GOLD"
    set(v) { sp().edit().putString("theme_id", v).apply() }

fun Context.pal(): Palette = if (themeId == "NAVY") NAVY else GOLD

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

/** A card surface: filled, 1dp border, rounded. No shadows anywhere in this app. */
fun Context.cardBg(fill: Int, border: Int, radiusDp: Int = 20): GradientDrawable =
    GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(1), border)
    }

fun Context.card(fill: Int = pal().card, border: Int = pal().border, radiusDp: Int = 20): GradientDrawable =
    cardBg(fill, border, radiusDp)

fun TextView.tTitle() { setTextColor(context.pal().text); textSize = 24f; setTypeface(typeface, android.graphics.Typeface.BOLD) }
fun TextView.tCardTitle() { setTextColor(context.pal().text); textSize = 16f; setTypeface(typeface, android.graphics.Typeface.BOLD) }
fun TextView.tBody() { setTextColor(context.pal().text); textSize = 14f }
fun TextView.tSecondary() { setTextColor(context.pal().textSecondary); textSize = 13f }
fun TextView.tSection() {
    setTextColor(context.pal().accentBright); textSize = 11f
    setTypeface(typeface, android.graphics.Typeface.BOLD); letterSpacing = 0.18f
}

fun Switch.tintSwitch() {
    val p = context.pal()
    thumbTintList = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(p.switchOnThumb, p.switchOffThumb)
    )
    trackTintList = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(p.accent, p.switchOffTrack)
    )
}

fun SeekBar.tintSeek() {
    val p = context.pal()
    progressTintList = ColorStateList.valueOf(p.accent)
    progressBackgroundTintList = ColorStateList.valueOf(p.switchOffTrack)
    thumbTintList = ColorStateList.valueOf(p.accentBright)
}

/** A tappable chip: selected = accent-soft ground + accent border + bright text. */
fun TextView.styleChip(selected: Boolean) {
    val p = context.pal()
    background = context.cardBg(if (selected) p.accentSoft else p.sunken, if (selected) p.accent else p.borderQuiet, 12)
    setTextColor(if (selected) p.accentBright else p.textSecondary)
    textSize = 13f
    gravity = android.view.Gravity.CENTER
    setPadding(context.dp(10), context.dp(9), context.dp(10), context.dp(9))
}

fun View.padAll(l: Int, t: Int, r: Int, b: Int) {
    setPadding(context.dp(l), context.dp(t), context.dp(r), context.dp(b))
}

/** A full-width door button: a card you tap. */
fun android.widget.Button.tDoor() {
    background = context.card()
    setTextColor(context.pal().text)
    textSize = 15f
    isAllCaps = false
    setPadding(context.dp(16), context.dp(13), context.dp(16), context.dp(13))
}
