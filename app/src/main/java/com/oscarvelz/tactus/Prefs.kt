package com.oscarvelz.tactus

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** All lock state lives here, on disk, never only in memory.
 *  That is the core persistence rule: any restart rebuilds the lock from these values. */

private const val PREFS_FILE = "tactus_prefs"

fun Context.sp(): SharedPreferences = getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

var Context.lockActive: Boolean
    get() = sp().getBoolean("lock_active", false)
    set(v) { sp().edit().putBoolean("lock_active", v).apply() }

/** FULL, EDGES or CUSTOM */
var Context.lockMode: String
    get() = sp().getString("lock_mode", "FULL") ?: "FULL"
    set(v) { sp().edit().putString("lock_mode", v).apply() }

/** SEAL, VOLUME or BOTH (the 1.1 floating button was renamed SEAL in 1.2) */
var Context.unlockMethod: String
    get() {
        val raw = sp().getString("unlock_method", "BOTH") ?: "BOTH"
        return if (raw == "FLOATING") "SEAL" else raw
    }
    set(v) { sp().edit().putString("unlock_method", v).apply() }

/** While locked, slam the notification panel shut the moment it opens. */
var Context.panelGuard: Boolean
    get() = sp().getBoolean("panel_guard", true)
    set(v) { sp().edit().putBoolean("panel_guard", v).apply() }

/** While locked, close the Recents and split screen surfaces the moment
 *  they appear (Oscar's report, 2026-12-24: a split screen was created
 *  over the lock). Those surfaces are hosted by the launcher and the
 *  system, in layers above the lock's windows, so the lock's own windows
 *  cannot eat their touches; the accessibility guard closes them
 *  instead. On by default, like the panel guard. */
var Context.recentsGuard: Boolean
    get() = sp().getBoolean("recents_guard", true)
    set(v) { sp().edit().putBoolean("recents_guard", v).apply() }

/** Block the power menu while locked (Oscar's choice, 2026-12-19: this one
 *  only, not the keep-screen-on switch). Off by default. While the lock is
 *  up, the accessibility service closes the power menu the moment it
 *  appears, so the phone cannot be powered off or restarted past the lock.
 *  It cannot stop a forced hardware power off; no app can. */
var Context.powerMenuGuard: Boolean
    get() = sp().getBoolean("power_menu_guard", false)
    set(v) { sp().edit().putBoolean("power_menu_guard", v).apply() }

/** Relight guard (Oscar, 2026-12-20): while locked, if the screen goes off,
 *  turn it back on at once, so the power button's single click gains
 *  nothing. The click itself cannot be blocked; it never reaches any app.
 *  Off by default; while it is on, the screen does not stay off while
 *  locked, which costs battery. */
var Context.screenRelight: Boolean
    get() = sp().getBoolean("screen_relight", false)
    set(v) { sp().edit().putBoolean("screen_relight", v).apply() }

/** The fixed bubble in the bottom-left corner: the door that is always there,
 *  tap to lock when open, counted taps to unlock when locked. */
var Context.bubbleEnabled: Boolean
    get() = sp().getBoolean("bubble_enabled", true)
    set(v) { sp().edit().putBoolean("bubble_enabled", v).apply() }

/** While locked, the bubble stays at its seat as a second door back, opening
 *  with the same gesture the owner chose for the centre seal. OFF by default
 *  (Oscar's ruling, 2026-12-06: while the screen is locked the bubble is not
 *  seen at all; the one centre button is enough). Whoever wants the bubble
 *  door turns it on himself: the choice is the user's, the default is the
 *  total lock. */
var Context.bubbleUnlock: Boolean
    get() = sp().getBoolean("bubble_unlock", false)
    set(v) { sp().edit().putBoolean("bubble_unlock", v).apply() }

/** The bubble's standing opacity, percent: the amount its owner set rules
 *  at rest, at work, always (the law Logos settled in its own 1.4.224). */
var Context.bubbleOpacityPct: Int
    get() = sp().getInt("bubble_opacity_pct", 100).coerceIn(20, 100)
    set(v) { sp().edit().putInt("bubble_opacity_pct", v).apply() }

/** How much of the bubble shows while it hides at its edge, percent of
 *  the jewel (Logos's dock measure, default 50, the half). */
var Context.bubblePeekPct: Int
    get() = sp().getInt("bubble_peek_pct", 50).coerceIn(10, 100)
    set(v) { sp().edit().putInt("bubble_peek_pct", v).apply() }

/** The short displacement (Oscar's ask, 2026-12-15, Logos's own courtesy):
 *  a drag that ends near the bubble's seat leaves it resting a little off
 *  the seat, by these pixel offsets, and the six seats stand untouched.
 *  The nudge belongs to the seat it was made on: naming another seat with
 *  a flick or a full drag clears it. */
var Context.bubbleNudgeX: Int
    get() = sp().getInt("bubble_nudge_x", 0)
    set(v) { sp().edit().putInt("bubble_nudge_x", v).apply() }
var Context.bubbleNudgeY: Int
    get() = sp().getInt("bubble_nudge_y", 0)
    set(v) { sp().edit().putInt("bubble_nudge_y", v).apply() }

/** Size of the corner bubble, dp. */
var Context.bubbleSizeDp: Int
    get() = sp().getInt("bubble_size_dp", 44).coerceIn(32, 72)
    set(v) { sp().edit().putInt("bubble_size_dp", v).apply() }

/** The bubble's seat among Logos's six: 0 top-left, 1 top-right, 2 bottom-left,
 *  3 bottom-right, 4 middle-left, 5 middle-right. A name, never pixels. */
var Context.bubbleSeat: Int
    get() = sp().getInt("bubble_seat", 2).coerceIn(0, 5)
    set(v) { sp().edit().putInt("bubble_seat", v).apply() }

/** Size of the centre seal on the locked screen, dp. */
var Context.sealSizeDp: Int
    get() = sp().getInt("seal_size_dp", 76)
    set(v) { sp().edit().putInt("seal_size_dp", v).apply() }

/** Opacity of the centre seal on the locked screen, 20..100 percent. */
var Context.sealOpacityPct: Int
    get() = sp().getInt("seal_opacity_pct", 95)
    set(v) { sp().edit().putInt("seal_opacity_pct", v).apply() }

var Context.unlockTaps: Int
    get() = sp().getInt("unlock_taps", 2)
    set(v) { sp().edit().putInt("unlock_taps", v).apply() }

/** How the centre seal opens the lock: TAPS (counted taps) or HOLD (press and hold). */
var Context.sealGesture: String
    get() = sp().getString("seal_gesture", "TAPS") ?: "TAPS"
    set(v) { sp().edit().putString("seal_gesture", v).apply() }

/** Seconds the centre seal must be held when its gesture is HOLD. */
var Context.sealHoldSeconds: Int
    get() = sp().getInt("seal_hold_seconds", 2).coerceIn(1, 5)
    set(v) { sp().edit().putInt("seal_hold_seconds", v).apply() }

/** Seconds the home seal must be held to unlock from inside the app. */
var Context.homeHoldSeconds: Int
    get() = sp().getInt("home_hold_seconds", 1).coerceIn(1, 5)
    set(v) { sp().edit().putInt("home_hold_seconds", v).apply() }

var Context.volumeHoldSeconds: Int
    get() = sp().getInt("volume_hold_seconds", 5)
    set(v) { sp().edit().putInt("volume_hold_seconds", v).apply() }

var Context.keepScreenOn: Boolean
    get() = sp().getBoolean("keep_screen_on", true)
    set(v) { sp().edit().putBoolean("keep_screen_on", v).apply() }

var Context.disableVolumeKeys: Boolean
    get() = sp().getBoolean("disable_volume_keys", false)
    set(v) { sp().edit().putBoolean("disable_volume_keys", v).apply() }

var Context.floatSizeDp: Int
    get() = sp().getInt("float_size_dp", 56)
    set(v) { sp().edit().putInt("float_size_dp", v).apply() }

/** 0..100, opacity of the floating button when idle */
var Context.floatIdleOpacity: Int
    get() = sp().getInt("float_idle_opacity", 35)
    set(v) { sp().edit().putInt("float_idle_opacity", v).apply() }

var Context.showBlockIcon: Boolean
    get() = sp().getBoolean("show_block_icon", true)
    set(v) { sp().edit().putBoolean("show_block_icon", v).apply() }

/** A custom lock zone as normalised rect (0..1). */
data class Zone(val left: Float, val top: Float, val right: Float, val bottom: Float)

var Context.customZones: List<Zone>
    get() {
        val raw = sp().getString("custom_zones", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { i ->
            val o: JSONObject = arr.getJSONObject(i)
            Zone(o.getDouble("l").toFloat(), o.getDouble("t").toFloat(),
                 o.getDouble("r").toFloat(), o.getDouble("b").toFloat())
        }
    }
    set(v) {
        val arr = JSONArray()
        v.forEach { z ->
            arr.put(JSONObject().put("l", z.left.toDouble()).put("t", z.top.toDouble())
                .put("r", z.right.toDouble()).put("b", z.bottom.toDouble()))
        }
        sp().edit().putString("custom_zones", arr.toString()).apply()
    }
