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

class UnlockActivity : ThemedActivity() {
    private val methods = listOf("BOTH", "SEAL", "VOLUME")
    private val methodNames = listOf("Seal + volume key", "Center seal only", "Volume key only")
    private lateinit var gestureCard: View
    private lateinit var tapsCard: View
    private lateinit var sealHoldCard: View
    private lateinit var sizeCard: View
    private lateinit var opCard: View
    private lateinit var volumeHoldCard: View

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

        val gCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(); padAll(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        }
        gCard.addView(TextView(this).apply { text = "How the center seal opens"; tBody() })
        gCard.addView(chipRow(listOf("Counted taps", "Press and hold"), if (sealGesture == "HOLD") 1 else 0) { i ->
            sealGesture = if (i == 1) "HOLD" else "TAPS"; refreshVisibility()
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        gestureCard = gCard
        root.addView(gestureCard)

        root.addView(switchCard("Floating bubble, movable among six places", bubbleEnabled) {
            bubbleEnabled = it
            LockService.standby(this@UnlockActivity)
        })
        root.addView(switchCard("Bubble can unlock while locked", bubbleUnlock) {
            bubbleUnlock = it
        })
        root.addView(sliderCard("Bubble size", 36, 64, bubbleSizeDp, { "$it dp" }) {
            bubbleSizeDp = it
            LockService.standby(this@UnlockActivity)
        })
        root.addView(sliderCard("Bubble transparency", 20, 100, bubbleOpacityPct, { "$it%" }) {
            bubbleOpacityPct = it
            LockService.standby(this@UnlockActivity)
        })
        root.addView(sliderCard("Bubble showing while hidden", 10, 100, bubblePeekPct, { "$it%" }) {
            bubblePeekPct = it
            LockService.standby(this@UnlockActivity)
        })

        tapsCard = sliderCard("Center seal: taps to unlock", 0, 4, unlockTaps - 1, { "${it + 1}" }) { unlockTaps = it + 1 }
        sealHoldCard = sliderCard("Center seal: hold time to unlock", 0, 4, sealHoldSeconds - 1, { "${it + 1} s" }) { sealHoldSeconds = it + 1 }
        sizeCard = sliderCard("Center seal size", 56, 140, sealSizeDp, { "$it dp" }) { sealSizeDp = it }
        opCard = sliderCard("Center seal transparency", 20, 100, sealOpacityPct, { "$it%" }) { sealOpacityPct = it }
        volumeHoldCard = sliderCard("Volume key: hold time to unlock", 0, 7, volumeHoldSeconds - 3, { "${it + 3} s" }) { volumeHoldSeconds = it + 3 }
        root.addView(tapsCard)
        root.addView(sealHoldCard)
        root.addView(sizeCard)
        root.addView(opCard)
        root.addView(volumeHoldCard)
        root.addView(sliderCard("Home seal: hold time to unlock", 0, 4, homeHoldSeconds - 1, { "${it + 1} s" }) { homeHoldSeconds = it + 1 })

        val note = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(fill = pal().sunken, border = pal().borderQuiet, radiusDp = 16); padAll(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) }
        }
        note.addView(TextView(this).apply {
            text = "Counted taps must all land inside three seconds. After that the count wipes itself clean, so loose taps in a pocket never add up. With press and hold, the rim around the seal fills while you hold; let go early and it empties. The floating bubble, when you allow it, opens with the same gesture you chose here. Drag the bubble and let go near its place and it rests a little off that place; flick it or carry it farther to change places."
            tSecondary()
        })
        root.addView(note)
        refreshVisibility()
    }

    private fun refreshVisibility() {
        val sealOn = unlockMethod != "VOLUME"
        gestureCard.visibility = if (sealOn) View.VISIBLE else View.GONE
        tapsCard.visibility = if (sealOn && sealGesture == "TAPS") View.VISIBLE else View.GONE
        sealHoldCard.visibility = if (sealOn && sealGesture == "HOLD") View.VISIBLE else View.GONE
        sizeCard.visibility = if (sealOn) View.VISIBLE else View.GONE
        opCard.visibility = if (sealOn) View.VISIBLE else View.GONE
        volumeHoldCard.visibility = if (unlockMethod == "SEAL") View.GONE else View.VISIBLE
    }
}

class ScreenActivity : ThemedActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = roomRoot()
        roomHeader(root, "Screen & shield")
        root.addView(switchCard("Keep screen on while locked", keepScreenOn) { keepScreenOn = it })
        root.addView(switchCard("Show the center seal when the screen is touched", showBlockIcon) { showBlockIcon = it })
        root.addView(switchCard("Block the notification panel while locked", panelGuard) { panelGuard = it })
        root.addView(switchCard("Block split screen and Recents while locked", recentsGuard) { recentsGuard = it })
        root.addView(switchCard("Block the power menu while locked", powerMenuGuard) { powerMenuGuard = it })
        root.addView(switchCard("Turn the screen back on if it goes off while locked", screenRelight) { screenRelight = it })
        root.addView(switchCard("Disable volume keys while locked", disableVolumeKeys) { disableVolumeKeys = it })

        val powerNote = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = card(fill = pal().sunken, border = pal().borderQuiet, radiusDp = 16); padAll(16, 14, 16, 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(16) }
        }
        powerNote.addView(TextView(this).apply {
            text = "Blocking the power menu works through the accessibility service and closes the menu the moment it appears, Emergency option included. Holding the power button down for about ten seconds forces the phone off at the hardware level; no app can stop that."
            tSecondary()
        })
        powerNote.addView(TextView(this).apply {
            text = "The power button's single click cannot be blocked; it never reaches any app. With the relight on, the screen lights again the moment it goes off, by that click or by its own timeout, so while locked it does not stay off. That costs battery."
            tSecondary(); setPadding(0, dp(8), 0, 0)
        })
        root.addView(powerNote)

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

class AppearanceActivity : ThemedActivity() {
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
            text = "One design, two palettes. Every screen, the seal and the lock itself wear the theme you choose."
            tSecondary()
        })
        root.addView(note)
    }
}
