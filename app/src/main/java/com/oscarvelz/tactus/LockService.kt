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
import androidx.core.content.ContextCompat


/**
 * The lock itself: a foreground service holding overlay windows that eat every touch.
 * The screen underneath keeps playing and stays on; touches do nothing.
 * The way back in is the Seal at the centre of the screen: a touch anywhere calls it up,
 * and tapping the Seal the set number of times unlocks. There is no floating bubble.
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
            LockHolderActivity.release()
            Persistence.disarmWatchdog(ctx)
            ctx.stopService(Intent(ctx, LockService::class.java))
        }
    }

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val blockers = mutableListOf<View>()
    private val waves = mutableListOf<RippleView>()
    private var centerSeal: SealView? = null
    private var intentionalStop = false
    private var tapCount = 0
    /** The counting window: every counted tap must land before this instant, or the count wipes.
     *  Three seconds from the first tap, never extended. A tap cannot stay counted in a pocket. */
    private var windowEndAt = 0L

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
        raiseHolder()
        Persistence.armWatchdog(this)
        return START_STICKY
    }

    /** Bring the invisible holder activity to the front so it can pin the device
     *  with Lock Task Mode. The overlay permission exempts us from the background
     *  activity-launch limits; if a phone still refuses, the overlay lock stands alone. */
    private fun raiseHolder() {
        if (LockHolderActivity.instance != null) return
        try {
            startActivity(
                Intent(this, LockHolderActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            )
        } catch (_: Exception) { /* overlay-only lock on this phone */ }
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
            if (ev.action == MotionEvent.ACTION_DOWN) onLockedAreaTouched(ev.rawX, ev.rawY)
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
        if (unlockMethod != "VOLUME") buildCenterSeal()
    }

    private fun addBlocker(params: WindowManager.LayoutParams) {
        val v = newBlocker()
        blockers.add(v)
        wm.addView(v, params)
    }

    private fun buildCenterSeal() {
        val sizePx = (sealSizeDp * resources.displayMetrics.density).toInt()
        val metrics = resources.displayMetrics
        val seal = SealView(this).apply {
            glassDisc = true
            locked = true
            tapSegments = unlockTaps
            tapFilled = 0
            visibility = View.GONE
            setOnClickListener { onSealTapped() }
        }
        val params = overlayParams(sizePx, sizePx, (metrics.widthPixels - sizePx) / 2, (metrics.heightPixels - sizePx) / 2)
        centerSeal = seal
        wm.addView(seal, params)
    }

    private fun onLockedAreaTouched(x: Float, y: Float) {
        if (!showBlockIcon) return
        spawnWave(x, y)
        if (unlockMethod != "VOLUME") revealSeal()
    }

    /** A wave where the finger landed: two rings run outward and fade. It takes no touches. */
    private fun spawnWave(x: Float, y: Float) {
        val sizePx = (170 * resources.displayMetrics.density).toInt()
        val wave = RippleView(this)
        val params = overlayParams(sizePx, sizePx, (x - sizePx / 2).toInt(), (y - sizePx / 2).toInt())
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try { wm.addView(wave, params) } catch (_: Exception) { return }
        waves.add(wave)
        var step = 0
        handler.post(object : Runnable {
            override fun run() {
                step++
                wave.progress = step / 14f
                wave.invalidate()
                if (step < 14) handler.postDelayed(this, 45)
                else {
                    try { wm.removeView(wave) } catch (_: Exception) {}
                    waves.remove(wave)
                }
            }
        })
    }

    /** Call the Seal up at the centre: one ripple out from the heart, stopped at the ring. */
    private fun revealSeal() {
        val seal = centerSeal ?: return
        if (seal.visibility == View.VISIBLE) return // already up: touches do not extend its life
        seal.visibility = View.VISIBLE
        seal.alpha = sealOpacityPct / 100f
        seal.tapSegments = unlockTaps
        seal.tapFilled = tapCount
        seal.invalidate()
        seal.ripple = 0f
        var step = 0
        handler.post(object : Runnable {
            override fun run() {
                val s = centerSeal ?: return
                step++
                s.ripple = (step / 12f).coerceAtMost(1f)
                s.invalidate()
                if (step < 12) handler.postDelayed(this, 40)
                else { s.ripple = -1f; s.invalidate() }
            }
        })
        // If a count is running, the window's end rules the hide. Otherwise the seal rests 4 seconds.
        val now = System.currentTimeMillis()
        val hideAt = if (windowEndAt > now) windowEndAt else now + 4000
        scheduleSealHideAt(hideAt)
    }

    private fun scheduleSealHideAt(wallTimeMs: Long) {
        handler.removeCallbacksAndMessages("sealHide")
        val delay = (wallTimeMs - System.currentTimeMillis()).coerceAtLeast(0)
        handler.postAtTime({
            centerSeal?.let { it.visibility = View.GONE; it.tapFilled = 0; it.invalidate() }
            tapCount = 0
            windowEndAt = 0L
        }, "sealHide", android.os.SystemClock.uptimeMillis() + delay)
    }

    private fun onSealTapped() {
        val now = System.currentTimeMillis()
        if (now > windowEndAt) {
            // A new count opens its own three-second window. Nothing older counts.
            tapCount = 0
            windowEndAt = now + 3000
        }
        tapCount++
        centerSeal?.let { it.tapSegments = unlockTaps; it.tapFilled = tapCount; it.invalidate() }
        scheduleSealHideAt(windowEndAt)
        if (tapCount >= unlockTaps) doUnlock()
    }

    private fun doUnlock() {
        intentionalStop = true
        unlock(this)
    }

    private fun teardown() {
        blockers.forEach { try { wm.removeView(it) } catch (_: Exception) {} }
        blockers.clear()
        waves.forEach { try { wm.removeView(it) } catch (_: Exception) {} }
        waves.clear()
        centerSeal?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        centerSeal = null
        handler.removeCallbacksAndMessages(null)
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
