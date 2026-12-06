package com.oscarvelz.tactus

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The rooms behind the home doors. Each holds its own territory and nothing else. */

private fun Activity.roomRoot(): LinearLayout {
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(pal().bg)
        padAll(16, 20, 16, 24)
    }
    setContentView(ScrollView(this).apply { setBackgroundColor(pal().bg); addView(root) })
    return root
}

class UnlockActivity : Activity() {
    private val methods = listOf("BOTH", "SEAL", "VOLUME")
    private val methodNames = listOf("Seal + volume key", "Center seal only", "Volume key only")
    private lateinit var sealCards: List<View>
    private lateinit var volumeCards: List<View>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = roomRoot()
        roomHeader(root, "Unlocking")

        val methodCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(); padAll(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        methodCard.addView(TextView(this).apply { text = "Your way back in"; tBody() })
        methodCard.addView(chipRow(methodNames, methods.indexOf(unlockMethod).coerceAtLeast(0)) { i ->
            unlockMethod = methods[i]; refreshVisibility()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        root.addView(methodCard)

        root.addView(switchCard("Floating bubble, movable among six places", bubbleEnabled) {
            bubbleEnabled = it
            LockService.standby(this@UnlockActivity)
        })
        root.addView(sliderCard("Bubble size", 36, 64, bubbleSizeDp, { "$it dp" }) {
            bubbleSizeDp = it
            LockService.standby(this@UnlockActivity)
        })

        val tapsCard = sliderCard("Center seal: taps to unlock", 0, 4, unlockTaps - 1, { "${it + 1}" }) { unlockTaps = it + 1 }
        val sizeCard = sliderCard("Center seal size", 56, 140, sealSizeDp, { "$it dp" }) { sealSizeDp = it }
        val opCard = sliderCard("Center seal transparency", 20, 100, sealOpacityPct, { "$it%" }) { sealOpacityPct = it }
        val holdCard = sliderCard("Volume key: hold time to unlock", 0, 7, volumeHoldSeconds - 3, { "${it + 3} s" }) { volumeHoldSeconds = it + 3 }
        sealCards = listOf(tapsCard, sizeCard, opCard)
        volumeCards = listOf(holdCard)
        sealCards.forEach { root.addView(it) }
        volumeCards.forEach { root.addView(it) }

        val note = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(fill = pal().sunken, border = pal().borderQuiet, radiusDp = 16); padAll(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) }
        }
        note.addView(TextView(this).apply {
            text = "Counted taps must all land inside three seconds. After that the count wipes itself clean, so loose taps in a pocket never add up."
            tSecondary()
        })
        root.addView(note)
        refreshVisibility()
    }

    private fun refreshVisibility() {
        val m = unlockMethod
        sealCards.forEach { it.visibility = if (m == "VOLUME") View.GONE else View.VISIBLE }
        volumeCards.forEach { it.visibility = if (m == "SEAL") View.GONE else View.VISIBLE }
    }
}

class ScreenActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = roomRoot()
        roomHeader(root, "Screen & shield")
        root.addView(switchCard("Keep screen on while locked", keepScreenOn) { keepScreenOn = it })
        root.addView(switchCard("Show the center seal when the screen is touched", showBlockIcon) { showBlockIcon = it })
        root.addView(switchCard("Block the notification panel while locked", panelGuard) { panelGuard = it })
        root.addView(switchCard("Disable volume keys while locked", disableVolumeKeys) { disableVolumeKeys = it })

        root.addView(sectionLabel("MY ZONES"))
        val zonesCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(); padAll(16, 14, 16, 14)
        }
        zonesCard.addView(TextView(this).apply {
            text = "Areas where touches do nothing. The same areas shield a damaged part of the screen that touches itself."
            tSecondary()
        })
        zonesCard.addView(Button(this).apply {
            text = "Draw my zones"
            tDoor()
            setOnClickListener { startActivity(Intent(this@ScreenActivity, CustomAreaActivity::class.java)) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        root.addView(zonesCard)
    }
}

class AppearanceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = roomRoot()
        roomHeader(root, "Appearance")

        val preview = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = card(fill = pal().raised)
            padAll(16, 20, 16, 20)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        preview.addView(SealView.medallion(this, 120))
        preview.addView(TextView(this).apply {
            text = if (themeId == "NAVY") "Midnight Navy" else "Obsidian Gold"
            tCardTitle(); gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
        })
        root.addView(preview)

        val themeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(); padAll(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        themeCard.addView(TextView(this).apply { text = "Theme"; tBody() })
        themeCard.addView(chipRow(listOf("Obsidian Gold", "Midnight Navy"), if (themeId == "NAVY") 1 else 0) { i ->
            themeId = if (i == 1) "NAVY" else "GOLD"
            recreate()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        root.addView(themeCard)

        val note = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(fill = pal().sunken, border = pal().borderQuiet, radiusDp = 16); padAll(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) }
        }
        note.addView(TextView(this).apply {
            text = "One design, two palettes. Gold follows the icon; navy keeps the deep blue the idea came from. Every screen, the seal and the lock itself wear the theme you choose."
            tSecondary()
        })
        root.addView(note)
    }
}
