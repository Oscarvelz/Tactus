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
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var seal: SealView
    private lateinit var stateLabel: TextView
    private lateinit var stateHint: TextView
    private lateinit var readinessLine: TextView
    private lateinit var modeChips: LinearLayout
    private lateinit var editAreasRow: TextView
    private var breatheAnim: ValueAnimator? = null
    private val handler = Handler(Looper.getMainLooper())
    private var holdStart = 0L
    private var holding = false

    private val modes = listOf("FULL", "EDGES", "CUSTOM")
    private val modeNames = listOf("Full screen", "Edges", "My areas")
    private val methods = listOf("BOTH", "FLOATING", "VOLUME")
    private val methodNames = listOf("Button + volume", "Button only", "Volume only")

    private lateinit var floatCards: List<View>
    private lateinit var volumeCards: List<View>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = pal()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
            padAll(16, 20, 16, 24)
        }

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
        fun dot(label: String): TextView {
            val t = TextView(this).apply { textSize = 13f }
            dots.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            t.tag = label
            return t
        }
        dot("Overlay"); dot("Volume key"); dot("Battery")
        readiness.addView(dots)
        readinessLine = TextView(this).apply { tSecondary(); setPadding(0, dp(8), 0, 0) }
        readiness.addView(readinessLine)
        readiness.setOnClickListener { openFirstMissing() }
        root.addView(readiness, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })
        readiness.tag = dots

        // The plinth: the Seal, its state, and what gets locked.
        val plinth = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = card(fill = p.raised)
            padAll(16, 20, 16, 16)
        }
        seal = SealView(this)
        val sealSize = dp(236)
        plinth.addView(seal, LinearLayout.LayoutParams(sealSize, sealSize))
        stateLabel = TextView(this).apply { tCardTitle(); gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0) }
        plinth.addView(stateLabel)
        stateHint = TextView(this).apply { tSecondary(); gravity = Gravity.CENTER }
        plinth.addView(stateHint)
        modeChips = chipRow(modeNames, modes.indexOf(lockMode).coerceAtLeast(0)) { i ->
            lockMode = modes[i]
            editAreasRow.visibility = if (modes[i] == "CUSTOM") View.VISIBLE else View.GONE
        }
        plinth.addView(modeChips, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) })
        editAreasRow = TextView(this).apply {
            text = "Edit my lock areas  ›"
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

        // UNLOCK
        root.addView(sectionLabel("UNLOCK"))
        val methodCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(); padAll(16, 14, 16, 14)
        }
        methodCard.addView(TextView(this).apply { text = "Unlock with"; tBody() })
        methodCard.addView(chipRow(methodNames, methods.indexOf(unlockMethod).coerceAtLeast(0)) { i ->
            unlockMethod = methods[i]; refreshMethodVisibility()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        root.addView(methodCard)

        val tapsCard = sliderCard("Floating button: taps to unlock", 0, 4, unlockTaps - 1, { "${it + 1}" }) { unlockTaps = it + 1 }
        val sizeCard = sliderCard("Floating button size", 0, 48, floatSizeDp - 40, { "${it + 40} dp" }) { floatSizeDp = it + 40 }
        val opCard = sliderCard("Floating button idle opacity", 0, 100, floatIdleOpacity, { "$it%" }) { floatIdleOpacity = it }
        val holdCard = sliderCard("Volume hold to unlock", 0, 7, volumeHoldSeconds - 3, { "${it + 3} s" }) { volumeHoldSeconds = it + 3 }
        floatCards = listOf(tapsCard, sizeCard, opCard)
        volumeCards = listOf(holdCard)
        floatCards.forEach { root.addView(it) }
        volumeCards.forEach { root.addView(it) }

        // SCREEN
        root.addView(sectionLabel("SCREEN"))
        root.addView(switchCard("Keep screen on while locked", keepScreenOn) { keepScreenOn = it })
        root.addView(switchCard("Show the seal when a locked area is touched", showBlockIcon) { showBlockIcon = it })
        root.addView(switchCard("Disable volume keys while locked", disableVolumeKeys) { disableVolumeKeys = it })

        // APPEARANCE
        root.addView(sectionLabel("APPEARANCE"))
        val themeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(); padAll(16, 14, 16, 14)
        }
        themeCard.addView(TextView(this).apply { text = "Theme"; tBody() })
        themeCard.addView(chipRow(listOf("Obsidian Gold", "Midnight Navy"), if (themeId == "NAVY") 1 else 0) { i ->
            themeId = if (i == 1) "NAVY" else "GOLD"
            recreate()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        root.addView(themeCard)

        // STAYING ALIVE
        root.addView(sectionLabel("STAYING ALIVE"))
        root.addView(doorCard("Display over other apps", { overlayState() }) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })
        root.addView(doorCard("Accessibility (volume unlock)", { a11yState() }) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(doorCard("Stop the lock from disappearing", { batteryState() }) {
            startActivity(Intent(this, SurvivalActivity::class.java))
        })

        // Closing card: the promise, inside a card, not loose text.
        val promise = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(fill = p.sunken, border = p.borderQuiet, radiusDp = 16); padAll(16, 14, 16, 14)
        }
        promise.addView(TextView(this).apply {
            text = "No ads, no tracking, no Internet permission. Nothing about your use leaves this phone."
            tSecondary()
        })
        root.addView(promise, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) })

        setContentView(ScrollView(this).apply { setBackgroundColor(p.bg); addView(root) })
        refreshMethodVisibility()
    }

    override fun onResume() {
        super.onResume()
        refreshState()
        startBreathing()
    }

    override fun onPause() {
        breatheAnim?.cancel(); breatheAnim = null
        cancelHold()
        super.onPause()
    }

    private fun startBreathing() {
        breatheAnim?.cancel()
        if (lockActive) { seal.breathe = 0f; seal.invalidate(); return }
        breatheAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2600; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE
            addUpdateListener { seal.breathe = it.animatedValue as Float; seal.invalidate() }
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
        startBreathing()
    }

    private fun overlayOk() = Settings.canDrawOverlays(this)
    private fun a11yOk(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val mine = ComponentName(this, LockAccessibilityService::class.java).flattenToString()
        return enabled.split(':').any { it.equals(mine, ignoreCase = true) }
    }
    private fun batteryOk(): Boolean =
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)

    private fun overlayState() = if (overlayOk()) "Allowed" else "Not allowed"
    private fun a11yState() = if (a11yOk()) "On" else "Off"
    private fun batteryState() = if (batteryOk()) "No restrictions" else "Restricted"

    private fun refreshReadiness() {
        val card = findViewByTagDots() ?: return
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

    private var dotsRow: LinearLayout? = null
    private fun findViewByTagDots(): LinearLayout? {
        if (dotsRow != null) return dotsRow
        // The readiness card is the third child of the root; find its dots row by walking once.
        val scroll = window.decorView.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as? ScrollView ?: return null
        val root = scroll.getChildAt(0) as? LinearLayout ?: return null
        val card = root.getChildAt(1) as? LinearLayout ?: return null
        dotsRow = card.getChildAt(0) as? LinearLayout
        return dotsRow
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
                val f = (System.currentTimeMillis() - holdStart) / 900f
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

    private fun refreshMethodVisibility() {
        val m = unlockMethod
        floatCards.forEach { it.visibility = if (m == "VOLUME") View.GONE else View.VISIBLE }
        volumeCards.forEach { it.visibility = if (m == "FLOATING") View.GONE else View.VISIBLE }
    }

    // ---- builders ----

    private fun sectionLabel(text: String): TextView = TextView(this).apply {
        this.text = text; tSection()
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(24); bottomMargin = dp(8); leftMargin = dp(4)
        }
    }

    private fun chipRow(options: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = mutableListOf<TextView>()
        options.forEachIndexed { i, name ->
            val chip = TextView(this).apply {
                text = name
                styleChip(i == selected)
                setOnClickListener {
                    chips.forEachIndexed { j, c -> c.styleChip(j == i) }
                    onSelect(i)
                }
            }
            chips.add(chip)
            row.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (i > 0) leftMargin = dp(8)
            })
        }
        return row
    }

    private fun sliderCard(title: String, min: Int, max: Int, value: Int, format: (Int) -> String, onChange: (Int) -> Unit): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(); padAll(16, 14, 16, 12)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(TextView(this).apply { text = title; tBody() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valLabel = TextView(this).apply { text = format(value); setTextColor(pal().accentBright); textSize = 14f }
        head.addView(valLabel)
        card.addView(head)
        card.addView(SeekBar(this).apply {
            this.max = max - min; progress = value - min
            tintSeek()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, pr: Int, u: Boolean) { valLabel.text = format(pr + min); onChange(pr + min) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        })
        return card
    }

    private fun switchCard(title: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = card(); padAll(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        card.addView(TextView(this).apply { text = title; tBody() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(Switch(this).apply {
            isChecked = checked; tintSwitch()
            setOnCheckedChangeListener { _, v -> onChange(v) }
        })
        return card
    }

    private fun doorCard(title: String, state: () -> String, onClick: () -> Unit): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = card(); padAll(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
            setOnClickListener { onClick() }
        }
        card.addView(TextView(this).apply { text = title; tBody() }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val stateLabel = TextView(this).apply { tSecondary() }
        stateLabel.tag = state
        card.addView(stateLabel)
        card.addView(TextView(this).apply { text = " ›"; setTextColor(pal().accentBright); textSize = 16f })
        doorStateLabels.add(stateLabel)
        return card
    }

    private val doorStateLabels = mutableListOf<TextView>()

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            doorStateLabels.forEach { tv -> (tv.tag as? () -> String)?.let { tv.text = it() } }
            if (::seal.isInitialized) refreshState()
        }
    }
}
