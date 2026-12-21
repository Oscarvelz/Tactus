package com.oscarvelz.tactus

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * The survival screen: why touch locks disappear, and the doors that stop it.
 * The original app explains this in text. We show the live battery state and open the real settings.
 */
class SurvivalActivity : ThemedActivity() {
    private var permRefresh: (() -> Unit)? = null

    override fun onResume() {
        super.onResume()
        permRefresh?.invoke()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(pal().bg); padAll(16, 20, 16, 24)
        }
        root.addView(TextView(this).apply {
            text = "‹  TACTUS"; textSize = 13f; letterSpacing = 0.22f
            setTextColor(pal().accentBright); setTypeface(typeface, android.graphics.Typeface.BOLD)
            setOnClickListener { finish() }
        })
        root.addView(TextView(this).apply { text = "Staying alive"; tTitle(); setPadding(0, dp(10), 0, 0) })
        root.addView(TextView(this).apply { text = "Stop the lock from disappearing"; tCardTitle(); setPadding(0, dp(8), 0, 0) })
        root.addView(TextView(this).apply {
            text = "Phone makers kill background apps to save battery. When that happens to a touch lock, its service dies and the screen quietly unlocks. " +
                "Tactus already fights back on its own: its lock state is saved, its service restarts if it is killed or swiped away, the lock returns after a reboot, and a watchdog checks every 15 minutes. " +
                "These two doors below remove the cause."
            tBody(); setPadding(0, dp(12), 0, dp(16))
        })

        // The two permissions the lock stands on, each with its own door.
        val permCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(); padAll(16, 14, 16, 14)
        }
        val permStatus = TextView(this).apply { textSize = 15f }
        fun refreshPerms() {
            val overlay = Settings.canDrawOverlays(this@SurvivalActivity)
            val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
            val mine = android.content.ComponentName(this@SurvivalActivity, LockAccessibilityService::class.java).flattenToString()
            val a11y = enabled.split(':').any { it.equals(mine, ignoreCase = true) }
            permStatus.text = "Overlay ${if (overlay) "●" else "○"}    Volume key & panel guard ${if (a11y) "●" else "○"}"
            permStatus.setTextColor(if (overlay && a11y) pal().accentBright else pal().danger)
        }
        refreshPerms()
        permCard.addView(permStatus)
        permCard.addView(Button(this).apply {
            text = "Display over other apps"
            tDoor()
            setOnClickListener { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        permCard.addView(Button(this).apply {
            text = "Accessibility (volume key, panel guard)"
            tDoor()
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        root.addView(permCard)
        permRefresh = { refreshPerms() }

        // Why there is no system pinning here: pinning forces this app to the
        // front, so whatever was playing disappears behind a black screen.
        // The lock stays a transparent layer over the living screen instead.

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(); padAll(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        val batteryStatus = TextView(this).apply { textSize = 15f }
        fun refresh() {
            val ok = pm.isIgnoringBatteryOptimizations(packageName)
            batteryStatus.text = if (ok) "●  Battery: no restrictions" else "○  Battery: restricted, the phone may kill the lock"
            batteryStatus.setTextColor(if (ok) pal().accentBright else pal().danger)
        }
        refresh()
        statusCard.addView(batteryStatus)
        statusCard.addView(Button(this).apply {
            text = "Set battery to No restrictions"
            tDoor()
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        statusCard.addView(Button(this).apply {
            text = "Refresh battery state"
            tDoor()
            setOnClickListener { refresh() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        root.addView(statusCard)
        val noteCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(fill = pal().sunken, border = pal().borderQuiet, radiusDp = 16); padAll(16, 14, 16, 14)
        }
        noteCard.addView(TextView(this).apply {
            text = "Also, on Xiaomi, Samsung and similar phones: open Settings, Apps, Tactus, and allow Autostart if the phone offers it. " +
                "And when you clear recent apps, leave Tactus's card, or lock it there with the card's menu. " +
                "One honest limit: Force Stop in Settings stops any app for good. Nothing can undo that but opening the app again."
            tSecondary()
        })
        root.addView(noteCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
        setContentView(ScrollView(this).apply { setBackgroundColor(pal().bg); addView(root) })
    }
}

/**
 * Editor for custom lock areas: add blocks, drag them, resize the selected one, save.
 * The same blocks serve as the ghost touch shield: mark a damaged area once and it stays blocked.
 * Wrap pass (2026-12-19, Oscar's capture): the actions live in one tray with the
 * room's standard header, the instruction is one line inside the tray, and the
 * stage holds a drawn frame of the real screen in its own proportions. Blocks
 * live inside the frame and save fractions of it, so a block lands on the
 * locked screen where it was drawn. Before the frame, fractions were of the
 * canvas under the toolbar and every zone landed lower than drawn.
 * Bigger, Smaller and Delete stay hidden until a block exists: a button that
 * changes nothing when touched does not belong on the surface (Oscar,
 * 2026-12-19, caught on his capture of the wrapped page).
 */
class CustomAreaActivity : ThemedActivity() {
    private lateinit var stage: FrameLayout
    private lateinit var frame: FrameLayout
    private lateinit var hint: TextView
    private val blocks = mutableListOf<View>()
    private var selected: View? = null
    private lateinit var btnBigger: Button
    private lateinit var btnSmaller: Button
    private lateinit var btnDelete: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(pal().bg); padAll(16, 20, 16, 16)
        }
        roomHeader(root, "My zones")

        // The five actions live in one tray, equal in size; Save wears the
        // accent border because it is the door that finishes. The one line
        // of instruction lives inside the tray, never loose on the ground.
        val tray = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(); padAll(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun trayBtn(text: String, save: Boolean = false, onClick: () -> Unit) = Button(this).apply {
            this.text = text; isAllCaps = false; textSize = 13f
            setTextColor(if (save) pal().accentBright else pal().text)
            if (save) setTypeface(typeface, android.graphics.Typeface.BOLD)
            background = card(fill = pal().raised, border = if (save) pal().accent else pal().borderQuiet, radiusDp = 16)
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener { onClick() }
        }
        fun btnLp(first: Boolean) = LinearLayout.LayoutParams(0, dp(46), 1f).apply { if (!first) leftMargin = dp(8) }
        btnBigger = trayBtn("Bigger") { resizeSelected(1.2f) }
        btnSmaller = trayBtn("Smaller") { resizeSelected(0.85f) }
        btnDelete = trayBtn("Delete") { deleteSelected() }
        listOf(btnBigger, btnSmaller, btnDelete).forEach { it.visibility = View.GONE }
        row.addView(trayBtn("Add") { addBlock() }, btnLp(true))
        row.addView(btnBigger, btnLp(false))
        row.addView(btnSmaller, btnLp(false))
        row.addView(btnDelete, btnLp(false))
        row.addView(trayBtn("Save", save = true) { save() }, btnLp(false))
        tray.addView(row)
        tray.addView(TextView(this).apply {
            text = "Drag each block where touches must do nothing."
            tSecondary(); setPadding(0, dp(10), 0, 0)
        })
        root.addView(tray)

        stage = FrameLayout(this).apply {
            background = card(fill = pal().sunken, border = pal().borderQuiet)
        }
        root.addView(stage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })
        frame = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(pal().bg)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), pal().border)
            }
        }
        stage.addView(frame)
        hint = TextView(this).apply {
            text = "No areas yet. Add places the first block."
            tSecondary(); gravity = android.view.Gravity.CENTER
        }
        frame.addView(hint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        stage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitFrame() }
        stage.post {
            fitFrame()
            frame.post {
                customZones.forEach { z -> addBlock(z) }
                refreshHint()
            }
        }
    }

    /** The physical display's size, the same measure the lock itself uses,
     *  so the drawn frame keeps the screen's true proportions. */
    private fun realDisplaySize(): Pair<Int, Int> {
        return if (android.os.Build.VERSION.SDK_INT >= 30) {
            val b = windowManager.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val p = android.graphics.Point()
            @Suppress("DEPRECATION") windowManager.defaultDisplay.getRealSize(p)
            p.x to p.y
        }
    }

    /** Fit the screen frame inside the stage, centered, and put every
     *  block back at its saved fraction of the frame. */
    private fun fitFrame() {
        val sw = stage.width; val sh = stage.height
        if (sw == 0 || sh == 0) return
        val (dw, dh) = realDisplaySize()
        if (dw == 0 || dh == 0) return
        val inset = dp(14)
        val scale = minOf((sw - inset * 2).toFloat() / dw, (sh - inset * 2).toFloat() / dh)
        val fw = (dw * scale).toInt().coerceAtLeast(1)
        val fh = (dh * scale).toInt().coerceAtLeast(1)
        frame.layoutParams = FrameLayout.LayoutParams(fw, fh)
        frame.x = ((sw - fw) / 2).toFloat()
        frame.y = ((sh - fh) / 2).toFloat()
        blocks.forEach { placeBlock(it) }
    }

    private fun addBlock(zone: Zone? = null) {
        val z = zone ?: run {
            // A new block is born centered, and each next one steps a little
            // down and right so blocks never stack exactly on each other.
            val off = (blocks.size % 5) * 0.045f
            val l = (0.33f + off).coerceAtMost(0.58f)
            val t = (0.36f + off).coerceAtMost(0.60f)
            Zone(l, t, (l + 0.34f).coerceAtMost(0.97f), (t + 0.24f).coerceAtMost(0.97f))
        }
        val v = View(this).apply { tag = z }
        var dx = 0f; var dy = 0f
        v.setOnTouchListener { view, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { dx = ev.rawX - view.x; dy = ev.rawY - view.y; select(view); true }
                MotionEvent.ACTION_MOVE -> {
                    val fw = frame.width; val fh = frame.height
                    if (fw == 0 || fh == 0) return@setOnTouchListener true
                    view.x = (ev.rawX - dx).coerceIn(0f, (fw - view.width).toFloat())
                    view.y = (ev.rawY - dy).coerceIn(0f, (fh - view.height).toFloat())
                    view.tag = Zone(view.x / fw, view.y / fh, (view.x + view.width) / fw, (view.y + view.height) / fh)
                    true
                }
                else -> false
            }
        }
        frame.addView(v)
        blocks.add(v)
        select(v)
        placeBlock(v)
        refreshHint()
    }

    /** Position a block from its saved fraction of the frame, and paint it:
     *  the selected block wears a thicker, brighter border at full strength;
     *  the rest rest quieter. Selection never rides on one signal alone. */
    private fun placeBlock(v: View) {
        val fw = frame.width; val fh = frame.height
        if (fw == 0 || fh == 0) return
        val z = v.tag as Zone
        v.layoutParams = FrameLayout.LayoutParams(
            ((z.right - z.left) * fw).toInt().coerceAtLeast(dp(40)),
            ((z.bottom - z.top) * fh).toInt().coerceAtLeast(dp(40))
        )
        v.x = z.left * fw
        v.y = z.top * fh
        paintBlock(v)
    }

    private fun paintBlock(v: View) {
        val isSel = v == selected
        v.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(pal().accentSoft)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(if (isSel) 2 else 1), if (isSel) pal().accentBright else pal().accent)
        }
        v.alpha = if (isSel) 1f else 0.55f
    }

    private fun select(v: View) {
        selected = v
        blocks.forEach { paintBlock(it) }
    }

    private fun deleteSelected() {
        val v = selected ?: return
        frame.removeView(v)
        blocks.remove(v)
        selected = blocks.lastOrNull()
        blocks.forEach { paintBlock(it) }
        refreshHint()
    }

    private fun resizeSelected(f: Float) {
        val v = selected ?: return
        val z = v.tag as Zone
        val cx = (z.left + z.right) / 2f; val cy = (z.top + z.bottom) / 2f
        val fw = frame.width; val fh = frame.height
        val minW = if (fw > 0) dp(40).toFloat() / fw else 0.05f
        val minH = if (fh > 0) dp(40).toFloat() / fh else 0.05f
        val w = ((z.right - z.left) * f).coerceIn(minW, 1f)
        val h = ((z.bottom - z.top) * f).coerceIn(minH, 1f)
        val l = (cx - w / 2f).coerceIn(0f, 1f - w)
        val t = (cy - h / 2f).coerceIn(0f, 1f - h)
        v.tag = Zone(l, t, l + w, t + h)
        placeBlock(v)
    }

    private fun refreshHint() {
        val has = blocks.isNotEmpty()
        hint.visibility = if (has) View.GONE else View.VISIBLE
        // The block tools exist only while a block does. With no block they
        // would change nothing when touched, so they are not on the surface.
        val vis = if (has) View.VISIBLE else View.GONE
        btnBigger.visibility = vis
        btnSmaller.visibility = vis
        btnDelete.visibility = vis
    }

    private fun save() {
        val zones = blocks.map { it.tag as Zone }
        customZones = zones
        Toast.makeText(this, "Saved ${zones.size} area(s)", Toast.LENGTH_SHORT).show()
        finish()
    }
}
