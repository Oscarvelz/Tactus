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
class SurvivalActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(pal().bg); padAll(16, 20, 16, 24)
        }
        root.addView(TextView(this).apply { text = "Stop the lock from disappearing"; tTitle() })
        root.addView(TextView(this).apply {
            text = "Phone makers kill background apps to save battery. When that happens to a touch lock, its service dies and the screen quietly unlocks. " +
                "Tactus already fights back on its own: its lock state is saved, its service restarts if it is killed or swiped away, the lock returns after a reboot, and a watchdog checks every 15 minutes. " +
                "These two doors below remove the cause."
            tBody(); setPadding(0, dp(12), 0, dp(16))
        })

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(); padAll(16, 14, 16, 14)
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
 */
class CustomAreaActivity : Activity() {
    private lateinit var canvas: FrameLayout
    private var selected: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(pal().bg) }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(10), dp(8), dp(6)) }
        fun barBtn(text: String, onClick: () -> Unit) = Button(this).apply {
            this.text = text; tDoor(); textSize = 13f
            setPadding(dp(8), dp(9), dp(8), dp(9))
            setOnClickListener { onClick() }
        }
        bar.addView(barBtn("Add") { addBlock(0.3f, 0.3f, 0.6f, 0.5f) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(barBtn("Bigger") { resizeSelected(1.2f) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(barBtn("Smaller") { resizeSelected(0.85f) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(barBtn("Delete") { selected?.let { canvas.removeView(it) }; selected = null }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(barBtn("Save") { save() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(bar)
        root.addView(TextView(this).apply {
            text = "Drag each block where touches must do nothing. These areas are also your shield for a damaged screen area that touches itself."
            tSecondary(); setPadding(dp(16), dp(2), dp(16), dp(10))
        })
        canvas = FrameLayout(this).apply { setBackgroundColor(pal().sunken) }
        root.addView(canvas, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        canvas.post {
            customZones.forEach { z -> addBlock(z.left, z.top, z.right, z.bottom) }
        }
    }

    private fun addBlock(l: Float, t: Float, r: Float, b: Float) {
        val w = canvas.width; val h = canvas.height
        if (w == 0 || h == 0) return
        val v = View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(pal().accentSoft)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), pal().accent)
            }
            layoutParams = FrameLayout.LayoutParams(((r - l) * w).toInt().coerceAtLeast(40), ((b - t) * h).toInt().coerceAtLeast(40))
            x = l * w; y = t * h
        }
        var dx = 0f; var dy = 0f
        v.setOnTouchListener { view, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { dx = ev.rawX - view.x; dy = ev.rawY - view.y; select(view); true }
                MotionEvent.ACTION_MOVE -> {
                    view.x = (ev.rawX - dx).coerceIn(0f, (canvas.width - view.width).toFloat())
                    view.y = (ev.rawY - dy).coerceIn(0f, (canvas.height - view.height).toFloat())
                    true
                }
                else -> false
            }
        }
        canvas.addView(v)
        select(v)
    }

    private fun select(v: View) {
        selected = v
        for (i in 0 until canvas.childCount) canvas.getChildAt(i).alpha = if (canvas.getChildAt(i) == v) 1f else 0.6f
    }

    private fun resizeSelected(f: Float) {
        val v = selected ?: return
        val lp = v.layoutParams as FrameLayout.LayoutParams
        lp.width = (lp.width * f).toInt().coerceIn(40, canvas.width)
        lp.height = (lp.height * f).toInt().coerceIn(40, canvas.height)
        v.layoutParams = lp
    }

    private fun save() {
        val w = canvas.width.toFloat(); val h = canvas.height.toFloat()
        if (w == 0f || h == 0f) return
        val zones = mutableListOf<Zone>()
        for (i in 0 until canvas.childCount) {
            val v = canvas.getChildAt(i)
            zones.add(Zone(v.x / w, v.y / h, (v.x + v.width) / w, (v.y + v.height) / h))
        }
        customZones = zones
        Toast.makeText(this, "Saved ${zones.size} area(s)", Toast.LENGTH_SHORT).show()
        finish()
    }
}
