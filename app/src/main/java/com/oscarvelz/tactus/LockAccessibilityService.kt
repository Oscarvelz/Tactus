package com.oscarvelz.tactus

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast


/**
 * Its jobs:
 * 1. Volume hold unlock: while locked, holding either volume key for the set time unlocks.
 *    A 10 second hold is always honoured as the emergency rescue, whatever the settings say.
 * 2. Swallow volume key presses while locked, if the user asked for hardware keys disabled.
 * 3. Panel guard: while locked, the moment the notification panel starts to
 *    appear, dismiss it — three times across its opening animation, because
 *    one early dismiss gets swallowed on some phones. A thin strip in the
 *    accessibility layer also sits over the top edge, where the pull begins,
 *    and eats that gesture before it becomes a pull.
 * 4. Power menu guard (opt-in): while locked, the moment the power menu
 *    appears, close it with the back action, on the same three-shot rhythm,
 *    so the phone cannot be powered off or restarted past the lock. It
 *    cannot stop a forced hardware power off; no app can.
 * 5. Recents and split screen guard: while locked, the moment the Recents
 *    view or the split screen app picker appears, close it. Those surfaces
 *    are hosted by the launcher and the system in layers above the lock's
 *    windows (Oscar's report, 2026-12-24: a split screen was created over
 *    the lock), so the lock cannot eat their touches; the guard answers
 *    with the back action and the recents toggle on the same rhythm.
 * It reads no screen content (canRetrieveWindowContent is false) and collects nothing.
 */
class LockAccessibilityService : AccessibilityService() {

    companion object {
        /** The live service instance. While it exists, the lock's windows are
         *  hosted from here so they can live in the accessibility layer (2032),
         *  above the notification shade: the example app's actual mechanism,
         *  read from its decompiled window factory. */
        @Volatile var instance: LockAccessibilityService? = null
    }

    private var volumeDownAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private var pendingUnlock: Runnable? = null
    private var lastPanelAt = 0L
    private var lastPowerAt = 0L
    private var lastRecentsAt = 0L
    private var topStrip: View? = null
    private var polling = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        startPolling()
        // If a lock is already up on the app layer, rebuild it on this layer.
        if (lockActive) try { LockService.start(applicationContext) } catch (_: Exception) {}
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        polling = false
        removeStrip()
        super.onDestroy()
        // Our windows in the accessibility layer die with this service. If the
        // lock is on, rebuild it on the app layer instead of letting it vanish.
        if (lockActive) try { LockService.start(applicationContext) } catch (_: Exception) {}
    }

    private fun startPolling() {
        if (polling) return
        polling = true
        handler.post(object : Runnable {
            override fun run() {
                if (!polling) return
                syncStrip()
                handler.postDelayed(this, 1500)
            }
        })
    }

    private fun statusBarHeightPx(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        val h = if (id > 0) resources.getDimensionPixelSize(id) else 0
        return if (h > 0) h else (24 * resources.displayMetrics.density).toInt()
    }

    /** A transparent strip over the top edge, in the accessibility layer. */
    private fun syncStrip() {
        val want = lockActive && panelGuard
        if (want && topStrip == null) {
            val wm = getSystemService(WindowManager::class.java) ?: return
            val v = View(this).apply {
                setBackgroundColor(0)
                setOnTouchListener { _, _ -> true }
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                statusBarHeightPx() + (10 * resources.displayMetrics.density).toInt(),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP }
            try {
                wm.addView(v, lp)
                topStrip = v
            } catch (e: Exception) {
                topStrip = null
            }
        } else if (!want && topStrip != null) {
            removeStrip()
        }
    }

    private fun removeStrip() {
        val v = topStrip ?: return
        topStrip = null
        try { getSystemService(WindowManager::class.java)?.removeView(v) } catch (e: Exception) { /* already gone */ }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        syncStrip()
        if (event == null || !lockActive) return
        if (Build.VERSION.SDK_INT < 31) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val now = System.currentTimeMillis()
        // The power menu guard judges first, on its own signature, so its
        // shots are not spent by the panel guard's throttle.
        if (pkg == "com.android.systemui" && powerMenuGuard && isPowerMenuEvent(event)) {
            if (now - lastPowerAt >= 900) {
                lastPowerAt = now
                closePowerMenu()
                handler.postDelayed({ closePowerMenu() }, 180)
                handler.postDelayed({ closePowerMenu() }, 450)
            }
            return
        }
        // The recents and split screen guard judges next, on its own
        // packages: the launcher and the multiwindow service host those
        // surfaces, not the system UI.
        if (recentsGuard && isRecentsEvent(event, pkg)) {
            if (now - lastRecentsAt >= 900) {
                lastRecentsAt = now
                closeRecents()
                handler.postDelayed({
                    try { performGlobalAction(GLOBAL_ACTION_RECENTS) } catch (_: Exception) { /* not available */ }
                }, 180)
                handler.postDelayed({ closeRecents() }, 450)
            }
            return
        }
        if (pkg != "com.android.systemui") return
        if (!panelGuard) return
        if (now - lastPanelAt < 900) return
        lastPanelAt = now
        // The shade takes a few hundred ms to open; dismiss across the whole
        // animation so at least one shot lands after it has settled.
        dismissShade()
        handler.postDelayed({ dismissShade() }, 180)
        handler.postDelayed({ dismissShade() }, 450)
    }

    /** The power menu's signature: the system UI's global actions window,
     *  named by its class on stock Android and Samsung alike, or carrying
     *  its own words. Judged on the event only; no screen content is read. */
    private fun isPowerMenuEvent(event: AccessibilityEvent): Boolean {
        val cls = event.className?.toString()?.lowercase() ?: ""
        if (cls.contains("globalactions")) return true
        val words = listOf("power off", "restart", "emergency", "apagar", "reiniciar", "emergencia")
        val texts = event.text.joinToString(" ").lowercase()
        return words.any { texts.contains(it) }
    }

    private fun closePowerMenu() {
        try { performGlobalAction(GLOBAL_ACTION_BACK) } catch (e: Exception) { /* not available */ }
    }

    /** The Recents and split screen signature: a window from the system UI,
     *  the launcher or the multiwindow service whose class names the
     *  recents, overview or split surfaces, or whose own words name the
     *  app picker. Judged on the event only; no screen content is read. */
    private fun isRecentsEvent(event: AccessibilityEvent, pkg: String): Boolean {
        if (pkg != "com.android.systemui" &&
            pkg != "com.sec.android.app.launcher" &&
            pkg != "com.samsung.android.multiwindow" &&
            pkg != "com.android.launcher3" &&
            pkg != "com.google.android.apps.nexuslauncher") return false
        val cls = event.className?.toString()?.lowercase() ?: ""
        if (cls.contains("recent") || cls.contains("overview") ||
            cls.contains("quickstep") || cls.contains("split") ||
            cls.contains("multiwindow")) return true
        val words = listOf("select app", "split screen", "open in split", "seleccionar", "pantalla dividida")
        val texts = event.text.joinToString(" ").lowercase()
        return words.any { texts.contains(it) }
    }

    private fun closeRecents() {
        try { performGlobalAction(GLOBAL_ACTION_BACK) } catch (e: Exception) { /* not available */ }
    }

    private fun dismissShade() {
        try { performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) } catch (e: Exception) { /* not available */ }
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
