package com.oscarvelz.tactus

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast


/**
 * Three jobs only:
 * 1. Volume hold unlock: while locked, holding either volume key for the set time unlocks.
 *    A 10 second hold is always honoured as the emergency rescue, whatever the settings say.
 * 2. Swallow volume key presses while locked, if the user asked for hardware keys disabled.
 * 3. Panel guard: while locked, the moment the notification panel opens, dismiss it,
 *    so quick settings tiles cannot be tapped behind the lock.
 * It reads no screen content (canRetrieveWindowContent is false) and collects nothing.
 */
class LockAccessibilityService : AccessibilityService() {

    private var volumeDownAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var pendingUnlock: Runnable? = null
    private var lastPanelDismissAt = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !lockActive || !panelGuard) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (event.packageName?.toString() != "com.android.systemui") return
        val now = System.currentTimeMillis()
        if (now - lastPanelDismissAt < 500) return
        lastPanelDismissAt = now
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        }
    }
    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!lockActive) return false
        val isVolume = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (!isVolume) return false
        if (unlockMethod == "SEAL" && !disableVolumeKeys) return false

        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (volumeDownAt == 0L) {
                    volumeDownAt = System.currentTimeMillis()
                    val holdMs = volumeHoldSeconds * 1000L
                    pendingUnlock = Runnable { fireUnlock() }
                    handler.postDelayed(pendingUnlock!!, holdMs)
                    // Emergency rescue: 10 seconds always unlocks, even if the set hold is longer.
                    handler.postDelayed({ if (lockActive && volumeDownAt != 0L) fireUnlock() }, 10_000)
                }
            }
            KeyEvent.ACTION_UP -> {
                volumeDownAt = 0L
                pendingUnlock?.let { handler.removeCallbacks(it) }
                pendingUnlock = null
            }
        }
        return disableVolumeKeys // consume the press if hardware keys are disabled while locked
    }

    private fun fireUnlock() {
        volumeDownAt = 0L
        Toast.makeText(this, getString(R.string.notif_unlock), Toast.LENGTH_SHORT).show()
        startService(Intent(this, LockService::class.java).setAction(LockService.ACTION_UNLOCK_VOLUME))
    }
}
