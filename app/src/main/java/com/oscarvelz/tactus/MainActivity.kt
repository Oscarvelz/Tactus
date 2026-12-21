package com.oscarvelz.tactus

import android.animation.ValueAnimator
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.sin

/**
 * The home hub: only what the moment needs lives here.
 * Readiness, the Seal, what gets locked — and four doors with icons
 * that hold every other setting in its own room. No long scroll.
 */
class MainActivity : ThemedActivity() {

    private lateinit var seal: SealView
    private lateinit var stateLabel: TextView
    private lateinit var stateHint: TextView
    private lateinit var readinessLine: TextView
    private lateinit var editAreasRow: TextView
    private var anim: ValueAnimator? = null
    private val handler = Handler(Looper.getMainLooper())
    private var holdStart = 0L
    private var holding = false
    private lateinit var scroll: ScrollView
    private lateinit var rootLayout: LinearLayout
    private val doorRows = mutableListOf<LinearLayout>()

    private companion object { const val TILE_H = 158 }

    private val modes = listOf("FULL", "EDGES", "CUSTOM")
    private val modeNames = listOf("Whole screen", "Screen edges", "My zones")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keep the corner bubble alive whenever the app is opened, so locking
        // never requires opening the app again.
        if (bubbleEnabled && !lockActive && Settings.canDrawOverlays(this)) LockService.standby(this, summon = true)
        val p = pal()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(p.bg)
            padAll(16, 20, 16, 24)
        }
        rootLayout = root

        // Header: wordmark and the mark itself.
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "TACTUS"; textSize = 20f; letterSpacing = 0.32f
            setTextColor(p.text); setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(SealView.medallion(this, 36))
        root.addView(header)

        // Readiness card: three dots, one door.
        val readiness = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = card()
            padAll(16, 14, 16, 14)
        }
        val dots = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("Overlay", "Volume key", "Battery").forEach {
            val t = TextView(this).apply { textSize = 13f }
            dots.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        readiness.addView(dots)
        readinessLine = TextView(this).apply { tSecondary(); setPadding(0, dp(8), 0, 0) }
        readiness.addView(readinessLine)
        readiness.setOnClickListener { openFirstMissing() }
        root.addView(readiness, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
        dotsRow = dots

        // The plinth: the Seal, its state, and what gets locked.
        val plinth = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = card(fill = p.raised)
            padAll(16, 20, 16, 16)
        }
        seal = SealView(this)
        val sealSize = dp(216)
        plinth.addView(seal, LinearLayout.LayoutParams(sealSize, sealSize))
        stateLabel = TextView(this).apply { tCardTitle(); gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0) }
        plinth.addView(stateLabel)
        stateHint = TextView(this).apply { tSecondary(); gravity = Gravity.CENTER }
        plinth.addView(stateHint)
        plinth.addView(chipRow(modeNames, modes.indexOf(lockMode).coerceAtLeast(0)) { i ->
            lockMode = modes[i]
            editAreasRow.visibility = if (modes[i] == "CUSTOM") View.VISIBLE else View.GONE
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        editAreasRow = TextView(this).apply {
            text = "Draw my zones  ›"
            styleChip(false)
            setOnClickListener { startActivity(Intent(this@MainActivity, CustomAreaActivity::class.java)) }
        }
        plinth.addView(editAreasRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        root.addView(plinth, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })

        seal.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (lockActive) startHold() else tapToLock()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { cancelHold(); true }
                else -> false
            }
        }

        // The rooms: every other setting behind its door, each with its glyph.
        root.addView(sectionLabel("ROOMS"))
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        grid.addView(doorRow(
            doorTile(GlyphView.Kind.UNLOCK, "Unlocking", "Ways back in, seal size and feel") { startActivity(Intent(this, UnlockActivity::class.java)) },
            doorTile(GlyphView.Kind.SCREEN, "Screen & shield", "Panel guard, screen on, my zones") { startActivity(Intent(this, ScreenActivity::class.java)) }
        ))
        grid.addView(doorRow(
            doorTile(GlyphView.Kind.APPEARANCE, "Appearance", "Obsidian Gold or Midnight Navy") { startActivity(Intent(this, AppearanceActivity::class.java)) },
            doorTile(GlyphView.Kind.ALIVE, "Staying alive", "Battery and permissions") { startActivity(Intent(this, SurvivalActivity::class.java)) }
        ))
        root.addView(grid)

        // Closing card: the promise, inside a card, not loose text.
        val promise = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(fill = p.sunken, border = p.borderQuiet, radiusDp = 16); padAll(16, 14, 16, 14)
        }
        promise.addView(TextView(this).apply {
            text = "No ads, no tracking, no Internet permission. Nothing about your use leaves this phone."
            tSecondary()
        })
        root.addView(promise, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })

        scroll = ScrollView(this).apply { setBackgroundColor(p.bg); addView(root) }
        setContentView(scroll)
        // Pop-up and split windows (Oscar's report, 2026-12-12): the home was
        // measured for a full screen, so in a floating window the plinth
        // alone overflowed the viewport and the seal filled the window.
        // The home now fits itself to the window it actually has, and
        // refits when the window is resized. On a full screen the numbers
        // resolve to exactly the old measures, so nothing changes there.
        scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            fitToWindow(scroll.width, scroll.height)
        }
    }

    private fun fitToWindow(w: Int, h: Int) {
        if (w == 0 || h == 0) return
        // The seal takes what the window leaves after everything else on
        // the home is paid for (about 344 dp: header, readiness, the
        // plinth's own text and chips, margins), so in a pop-up the whole
        // first group stands complete in the window, nothing clipped at
        // the bottom edge (Oscar's screenshots, 2026-12-15). On a full
        // screen the budget is generous and the cap restores 216 dp.
        val sealTarget = if (h < dp(720))
            minOf(dp(216), maxOf(dp(96), h - dp(344)), w - dp(96))
        else
            minOf(dp(216), w - dp(96))
        val lp = seal.layoutParams
        if (lp.width != sealTarget) {
            lp.width = sealTarget; lp.height = sealTarget
            seal.layoutParams = lp
        }
        // When the whole home is shorter than the window, it stands
        // centred in it (the root's gravity does the centring once its
        // minimum height fills the viewport).
        if (rootLayout.minimumHeight != h) rootLayout.minimumHeight = h
        val tileTarget = if (h < dp(720)) maxOf(dp(110), minOf(dp(TILE_H), (h * 0.17f).toInt())) else dp(TILE_H)
        for (row in doorRows) {
            val rlp = row.layoutParams
            if (rlp.height != tileTarget) { rlp.height = tileTarget; row.layoutParams = rlp }
        }
    }

    private fun doorRow(left: LinearLayout, right: LinearLayout): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(TILE_H)).apply { topMargin = dp(12) }
        }
        doorRows.add(row)
        row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        row.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = dp(12) })
        return row
    }

    private fun doorTile(kind: GlyphView.Kind, title: String, sub: String, onClick: () -> Unit): LinearLayout {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = card()
            padAll(14, 14, 14, 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setOnClickListener { onClick() }
        }
        val glyph = GlyphView(this, kind)
        tile.addView(glyph, LinearLayout.LayoutParams(dp(44), dp(44)))
        tile.addView(TextView(this).apply {
            text = title; tCardTitle(); textSize = 15f; setPadding(0, dp(10), 0, 0)
        })
        tile.addView(TextView(this).apply { text = sub; tSecondary() })
        return tile
    }

    override fun onResume() {
        super.onResume()
        refreshState()
        startAnimation()
    }

    override fun onPause() {
        anim?.cancel(); anim = null
        cancelHold()
        super.onPause()
    }

    private fun startAnimation() {
        anim?.cancel()
        if (lockActive) { seal.animPhase = 0f; seal.breathe = 0f; seal.invalidate(); return }
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 9000; repeatCount = ValueAnimator.INFINITE; repeatMode = ValueAnimator.RESTART
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                seal.animPhase = f
                seal.breathe = (sin(f * 2 * Math.PI).toFloat() + 1f) / 2f
                seal.invalidate()
            }
            start()
        }
    }

    private fun refreshState() {
        val locked = lockActive
        seal.locked = locked
        seal.invalidate()
        stateLabel.text = if (locked) "Touch is locked" else "Touch is open"
        stateHint.text = if (locked) "Hold the seal to unlock" else "Tap the seal to lock"
        editAreasRow.visibility = if (lockMode == "CUSTOM") View.VISIBLE else View.GONE
        refreshReadiness()
        startAnimation()
    }

    private fun overlayOk() = Settings.canDrawOverlays(this)
    private fun a11yOk(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val mine = ComponentName(this, LockAccessibilityService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(mine, ignoreCase = true) }
    }
    private fun batteryOk(): Boolean =
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    private var dotsRow: LinearLayout? = null
    private fun refreshReadiness() {
        val card = dotsRow ?: return
        val states = listOf(overlayOk(), a11yOk(), batteryOk())
        val labels = listOf("Overlay", "Volume key", "Battery")
        for (i in 0 until card.childCount) {
            val t = card.getChildAt(i) as TextView
            val ok = states[i]
            t.text = (if (ok) "● " else "○ ") + labels[i]
            t.setTextColor(if (ok) pal().accentBright else pal().danger)
        }
        val missing = labels.filterIndexed { i, _ -> !states[i] }
        readinessLine.text = if (missing.isEmpty()) "Everything the lock needs is ready."
            else "Tap here to set up: ${missing.joinToString(", ").lowercase()}."
    }

    private fun openFirstMissing() {
        when {
            !overlayOk() -> startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            !a11yOk() -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            !batteryOk() -> startActivity(Intent(this, SurvivalActivity::class.java))
            else -> Toast.makeText(this, "Everything is ready", Toast.LENGTH_SHORT).show()
        }
    }

    private fun tapToLock() {
        if (!overlayOk()) {
            Toast.makeText(this, "First allow Display over other apps", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        LockService.start(this)
        refreshState()
        finish()
    }

    private fun startHold() {
        holding = true
        holdStart = System.currentTimeMillis()
        handler.post(object : Runnable {
            override fun run() {
                if (!holding) return
                val f = (System.currentTimeMillis() - holdStart) / (homeHoldSeconds * 1000f)
                seal.ringProgress = f.coerceAtMost(1f)
                seal.invalidate()
                if (f >= 1f) {
                    holding = false
                    seal.ringProgress = 0f
                    LockService.unlock(this@MainActivity)
                    refreshState()
                } else handler.postDelayed(this, 16)
            }
        })
    }

    private fun cancelHold() {
        if (holding) { holding = false; seal.ringProgress = 0f; seal.invalidate() }
    }
}
