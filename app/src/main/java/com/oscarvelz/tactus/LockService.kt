package com.oscarvelz.tactus

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.content.ContextCompat


/**
 * The lock itself: a foreground service holding overlay windows that eat every touch.
 * The screen underneath keeps playing and stays on; touches do nothing.
 */
class LockService : Service() {

    companion object {
        const val ACTION_UNLOCK_VOLUME = "com.oscarvelz.tactus.UNLOCK_VOLUME"
        const val ACTION_UNLOCK_NOTIFICATION = "com.oscarvelz.tactus.UNLOCK_NOTIFICATION"
        private const val CHANNEL = "tactus_lock"
        @Volatile var isRunning = false

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, LockService::class.java))
        }

        fun unlock(ctx: Context) {
            ctx.lockActive = false
            Persistence.disarmWatchdog(ctx)
            ctx.stopService(Intent(ctx, LockService::class.java))
        }
    }

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val blockers = mutableListOf<View>()
    private var floatButton: SealView? = null
    private var hintView: SealView? = null
    private var intentionalStop = false
    private var tapCount = 0
    private var lastTapAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_UNLOCK_VOLUME) {
            doUnlock()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            // Without the overlay permission there is no lock. Fail honestly, not silently.
            lockActive = false
            stopSelf()
            return START_NOT_STICKY
        }
        lockActive = true
        startForegroundWithNotification()
        if (!isRunning) {
            buildOverlays()
            isRunning = true
        }
        Persistence.armWatchdog(this)
        return START_STICKY
    }

    private fun startForegroundWithNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW))
        val unlockPi = PendingIntent.getBroadcast(
            this, 7, Intent(this, NotificationActionReceiver::class.java).setAction(ACTION_UNLOCK_NOTIFICATION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif: Notification = Notification.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.notif_locked))
            .setSmallIcon(R.drawable.ic_lock_tile)
            .setOngoing(true)
            .addAction(0, getString(R.string.notif_unlock), unlockPi)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notif)
        }
    }

    private fun overlayParams(width: Int, height: Int, x: Int = 0, y: Int = 0): WindowManager.LayoutParams {
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        if (keepScreenOn) flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        return WindowManager.LayoutParams(width, height, type, flags, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x; this.y = y
        }
    }

    private fun newBlocker(): View {
        val v = View(this)
        v.setBackgroundColor(Color.TRANSPARENT)
        v.setOnTouchListener { _, ev ->
            if (ev.action == MotionEvent.ACTION_DOWN) onLockedAreaTouched()
            true // eat every touch: that is the whole point
        }
        return v
    }

    private fun buildOverlays() {
        wm = getSystemService(WindowManager::class.java)
        val metrics = resources.displayMetrics
        val fullW = metrics.widthPixels
        val fullH = metrics.heightPixels
        when (lockMode) {
            "EDGES" -> {
                val strip = (28 * metrics.density).toInt()
                addBlocker(overlayParams(strip, fullH, 0, 0))
                addBlocker(overlayParams(strip, fullH, fullW - strip, 0))
            }
            "CUSTOM" -> {
                val zones = customZones
                if (zones.isEmpty()) {
                    addBlocker(overlayParams(fullW, fullH))
                } else zones.forEach { z ->
                    val l = (z.left * fullW).toInt(); val t = (z.top * fullH).toInt()
                    val w = ((z.right - z.left) * fullW).toInt().coerceAtLeast(1)
                    val h = ((z.bottom - z.top) * fullH).toInt().coerceAtLeast(1)
                    addBlocker(overlayParams(w, h, l, t))
                }
            }
            else -> addBlocker(overlayParams(fullW, fullH))
        }
        if (unlockMethod != "VOLUME") buildFloatButton()
    }

    private fun addBlocker(params: WindowManager.LayoutParams) {
        val v = newBlocker()
        blockers.add(v)
        wm.addView(v, params)
    }

    private fun buildFloatButton() {
        val sizeDp = floatSizeDp
        val sizePx = (sizeDp * resources.displayMetrics.density).toInt()
        val btn = SealView(this).apply {
            glassDisc = true
            tapSegments = unlockTaps
            tapFilled = 0
            alpha = 0f // hidden until the locked area is touched
            setOnClickListener { onFloatTapped() }
        }
        val metrics = resources.displayMetrics
        val params = overlayParams(sizePx, sizePx, metrics.widthPixels - sizePx - 16, metrics.heightPixels / 2)
        params.gravity = Gravity.TOP or Gravity.START
        floatButton = btn
        wm.addView(btn, params)
    }

    private fun onLockedAreaTouched() {
        if (showBlockIcon) flashHint()
        revealFloatButton()
    }

    private fun flashHint() {
        // The Seal in the centre: one ripple runs out from the heart and stops at the ring.
        if (hintView != null) return
        val hint = SealView(this).apply {
            glassDisc = true
            locked = true
            ripple = 0f
            alpha = 0.95f
        }
        val size = (76 * resources.displayMetrics.density).toInt()
        val metrics = resources.displayMetrics
        val params = overlayParams(size, size, (metrics.widthPixels - size) / 2, (metrics.heightPixels - size) / 2)
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        hintView = hint
        try { wm.addView(hint, params) } catch (_: Exception) { hintView = null; return }
        // Animate the ripple in small steps, then fade the medallion away.
        var step = 0
        handler.post(object : Runnable {
            override fun run() {
                val h = hintView ?: return
                step++
                h.ripple = step / 12f
                if (step >= 12) h.alpha = 0.95f - (step - 12) / 6f * 0.95f
                h.invalidate()
                if (step < 18) handler.postDelayed(this, 45)
                else removeHint()
            }
        })
    }

    private fun removeHint() {
        hintView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        hintView = null
    }

    private fun revealFloatButton() {
        val btn = floatButton ?: return
        btn.alpha = 1f
        handler.removeCallbacksAndMessages("idle")
        handler.postAtTime({
            btn.alpha = floatIdleOpacity / 100f
        }, "idle", android.os.SystemClock.uptimeMillis() + 2000)
    }

    private fun onFloatTapped() {
        val now = System.currentTimeMillis()
        if (now - lastTapAt > 1500) tapCount = 0
        lastTapAt = now
        tapCount++
        floatButton?.let { it.tapSegments = unlockTaps; it.tapFilled = tapCount; it.invalidate() }
        revealFloatButton()
        if (tapCount >= unlockTaps) doUnlock()
    }

    private fun doUnlock() {
        intentionalStop = true
        unlock(this)
    }

    private fun teardown() {
        blockers.forEach { try { wm.removeView(it) } catch (_: Exception) {} }
        blockers.clear()
        floatButton?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        floatButton = null
        removeHint()
        isRunning = false
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiped away in Recents while locked: come straight back.
        if (lockActive && !intentionalStop) Persistence.scheduleRestart(this)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        teardown()
        if (lockActive && !intentionalStop) Persistence.scheduleRestart(this)
        super.onDestroy()
    }
}
