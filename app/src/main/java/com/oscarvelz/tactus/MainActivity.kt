package com.oscarvelz.tactus

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast


class MainActivity : Activity() {

    private fun label(text: String) = TextView(this).apply {
        this.text = text; textSize = 15f; setPadding(0, 28, 0, 6)
    }

    private fun valueLabel() = TextView(this).apply { textSize = 14f }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        root.addView(TextView(this).apply { text = "Tactus"; textSize = 30f })
        root.addView(TextView(this).apply {
            text = "Lock the touch screen while the screen stays on. Open the app you want, then lock."
            textSize = 15f; setPadding(0, 8, 0, 8)
        })

        val status = TextView(this).apply { textSize = 16f; setPadding(0, 12, 0, 12) }
        fun refreshStatus() { status.text = if (lockActive) "Now: LOCKED" else "Now: unlocked" }
        refreshStatus()
        root.addView(status)

        val lockBtn = Button(this).apply {
            text = "LOCK TOUCH"
            textSize = 19f
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(this@MainActivity, "First allow Display over other apps", Toast.LENGTH_LONG).show()
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    return@setOnClickListener
                }
                LockService.start(this@MainActivity)
                refreshStatus()
                finish()
            }
        }
        root.addView(lockBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 170))

        val unlockBtn = Button(this).apply {
            text = "Unlock now"
            setOnClickListener { LockService.unlock(this@MainActivity); refreshStatus() }
        }
        root.addView(unlockBtn)

        root.addView(label("Lock what"))
        val modeSpinner = Spinner(this)
        val modes = listOf("FULL", "EDGES", "CUSTOM")
        modeSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("Full screen", "Edges only", "My areas only"))
        modeSpinner.setSelection(modes.indexOf(lockMode).coerceAtLeast(0))
        root.addView(modeSpinner)

        val customBtn = Button(this).apply {
            text = "Edit my lock areas"
            setOnClickListener { startActivity(Intent(this@MainActivity, CustomAreaActivity::class.java)) }
        }
        root.addView(customBtn)

        root.addView(label("Unlock with"))
        val methodSpinner = Spinner(this)
        val methods = listOf("BOTH", "FLOATING", "VOLUME")
        methodSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("Floating button and volume hold", "Floating button only", "Volume hold only (clean screen)"))
        methodSpinner.setSelection(methods.indexOf(unlockMethod).coerceAtLeast(0))
        root.addView(methodSpinner)

        root.addView(label("Floating button: taps to unlock"))
        val tapsVal = valueLabel()
        val tapsSeek = SeekBar(this).apply {
            max = 4; progress = unlockTaps - 1
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { tapsVal.text = "${p + 1}"; unlockTaps = p + 1 }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        tapsVal.text = "$unlockTaps"
        root.addView(tapsSeek); root.addView(tapsVal)

        root.addView(label("Volume hold to unlock (seconds)"))
        val holdVal = valueLabel()
        val holdSeek = SeekBar(this).apply {
            max = 7; progress = volumeHoldSeconds - 3
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { holdVal.text = "${p + 3}"; volumeHoldSeconds = p + 3 }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        holdVal.text = "$volumeHoldSeconds"
        root.addView(holdSeek); root.addView(holdVal)

        root.addView(label("Floating button size"))
        val sizeVal = valueLabel()
        val sizeSeek = SeekBar(this).apply {
            max = 48; progress = floatSizeDp - 40
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { sizeVal.text = "${p + 40} dp"; floatSizeDp = p + 40 }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        sizeVal.text = "$floatSizeDp dp"
        root.addView(sizeSeek); root.addView(sizeVal)

        root.addView(label("Floating button idle opacity"))
        val opVal = valueLabel()
        val opSeek = SeekBar(this).apply {
            max = 100; progress = floatIdleOpacity
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { opVal.text = "$p%"; floatIdleOpacity = p }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        opVal.text = "$floatIdleOpacity%"
        root.addView(opSeek); root.addView(opVal)

        fun switchRow(text: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(TextView(this).apply { this.text = text; textSize = 15f }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Switch(this).apply { isChecked = checked; setOnCheckedChangeListener { _, v -> onChange(v) } })
            return row
        }
        root.addView(switchRow("Keep screen on while locked", keepScreenOn) { keepScreenOn = it })
        root.addView(switchRow("Show lock sign when a locked area is touched", showBlockIcon) { showBlockIcon = it })
        root.addView(switchRow("Disable volume keys while locked", disableVolumeKeys) { disableVolumeKeys = it })

        modeSpinner.setOnItemSelectedListener(object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) { lockMode = modes[pos] }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        })
        methodSpinner.setOnItemSelectedListener(object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) { unlockMethod = methods[pos] }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        })

        root.addView(label("Permissions and staying alive"))
        root.addView(Button(this).apply {
            text = "Display over other apps"
            setOnClickListener { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        })
        root.addView(Button(this).apply {
            text = "Accessibility (volume unlock)"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        root.addView(Button(this).apply {
            text = "Stop the lock from disappearing"
            setOnClickListener { startActivity(Intent(this@MainActivity, SurvivalActivity::class.java)) }
        })
        root.addView(TextView(this).apply {
            text = "Tactus has no ads, no tracking and no Internet permission. Nothing about your use leaves this phone."
            textSize = 13f; setPadding(0, 32, 0, 0)
        })

        setContentView(ScrollView(this).apply { addView(root) })
    }
}
