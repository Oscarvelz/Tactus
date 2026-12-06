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
 * The ways back in: the Seal at the centre of the screen (a touch anywhere calls
 * it up, tapping it the set number of times unlocks), the volume hold, and the
 * fixed bubble in the bottom-left corner, which is also the way to lock without
 * opening the app: one tap when open, the counted taps when locked.
 */
class LockService : Service() {

    companion object {
        const val ACTION_UNLOCK_VOLUME = "com.oscarvelz.tactus.UNLOCK_VOLUME"
        const val ACTION_UNLOCK_NOTIFICATION = "com.oscarvelz.tactus.UNLOCK_NOTIFICATION"
        const val ACTION_LOCK = "com.oscarvelz.tactus.LOCK"
        const val ACTION_STANDBY = "com.oscarvelz.tactus.STANDBY"
        private const val CHANNEL = "tactus_lock"
        @Volatile var isRunning = false

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, LockService::class.java).setAction(ACTION_LOCK))
        }

        /** Keep the service alive showing only the corner bubble, so the lock
         *  is one tap away without ever opening the app. */
        fun standby(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, LockService::class.java).setAction(ACTION_STANDBY))
            } catch (_: Exception) { /* background start refused on this phone */ }
        }

        fun unlock(ctx: Context) {
            ctx.lockActive = false
            Persistence.disarmWatchdog(ctx)
            if (ctx.bubbleEnabled) standby(ctx) // the bubble stays; only the lock leaves
            else ctx.stopService(Intent(ctx, LockService::class.java))
        }
    }

    private lateinit var wm: WindowManager
    /** Which WindowManager actually holds each window on screen: windows in the
     *  accessibility layer belong to the accessibility service's manager, and a
     *  window can only be removed by the manager that added it. */
    private val windowHosts = mutableMapOf<View, WindowManager>()
    private val handler = Handler(Looper.getMainLooper())
    private val blockers = mutableListOf<View>()
    private val waves = mutableListOf<RippleView>()
    private var centerSeal: SealView? = null
    private var bubble: SealView? = null
    private var bubbleSizePx = 0
    private var bubbleType = 0
    private var bubbleTapCount = 0
    private var bubbleWindowEndAt = 0L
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
            // Without the overlay permission there is no lock and no bubble. Fail honestly.
            lockActive = false
            stopSelf()
            return START_NOT_STICKY
        }
        wm = getSystemService(WindowManager::class.java)
        when (intent?.action) {
            ACTION_STANDBY -> {
                if (!lockActive && !bubbleEnabled) { stopSelf(); return START_NOT_STICKY }
                startForegroundWithNotification()
                if (!lockActive) {
                    teardownLockWindows()
                    showBubble()
                }
                return START_STICKY
            }
            ACTION_LOCK -> engageLock()
            else -> {
                // A restart with no action named: rebuild whatever state the disk says.
                if (lockActive) engageLock()
                else if (bubbleEnabled) {
                    startForegroundWithNotification()
                    showBubble()
                } else {
                    stopSelf()
                    return START_NOT_STICKY
                }
            }
        }
        return START_STICKY
    }

    /** The lock itself: state on disk, notification up, windows built, bubble on top.
     *  Rebuilding on every engage is deliberate: it re-hosts the windows on the
     *  best layer available right now (the accessibility layer when that
     *  service is alive, the app layer otherwise). */
    private fun engageLock() {
        lockActive = true
        startForegroundWithNotification()
        if (isRunning) teardownLockWindows()
        buildOverlays()
        isRunning = true
        showBubble()
        Persistence.armWatchdog(this)
    }

    /** The context that hosts the lock's windows: the accessibility service
     *  while it lives, this service otherwise. Windows created from the
     *  accessibility service may use TYPE_ACCESSIBILITY_OVERLAY (2032), the
     *  layer above the notification shade, so the shade cannot come over the
     *  lock at all. That is the example app's mechanism, taken from its code:
     *  its window factory picks 2032 when its accessibility service hosts the
     *  window, 2038 when not, and retries as 2038 if the 2032 add fails. */
    private fun hostCtx(): Context = LockAccessibilityService.instance ?: this

    private fun preferredType(): Int =
        if (LockAccessibilityService.instance != null)
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    /** Add a window on its host's manager; if the accessibility layer refuses
     *  it, flip the type to the app overlay and retry, exactly as the
     *  example app's window holder does. */
    private fun addWindow(v: View, params: WindowManager.LayoutParams) {
        val host = LockAccessibilityService.instance
        val target: WindowManager? =
            if (params.type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY && host != null)
                host.getSystemService(WindowManager::class.java)
            else wm
        if (target != null) {
            try {
                target.addView(v, params)
                windowHosts[v] = target
                return
            } catch (_: Exception) { /* fall through to the app-layer retry */ }
        }
        if (params.type == WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY) {
            params.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            try {
                wm.addView(v, params)
                windowHosts[v] = wm
            } catch (_: Exception) { /* no layer took it; the lock reports through its other doors */ }
        }
    }

    private fun removeWindow(v: View) {
        val host = windowHosts.remove(v) ?: wm
        try { host.removeView(v) } catch (_: Exception) {}
    }

    /** The bubble: a small Seal fixed in the bottom-left corner, always in the
     *  same place, so the hand finds it without looking. Open ring: tap to lock.
     *  Closed ring: the counted taps unlock, under the same three-second rule
     *  as the centre seal, and its segments fill as the count lands. */
    private fun showBubble() {
        if (!bubbleEnabled) { removeBubble(); return }
        val sizePx = (bubbleSizeDp * resources.displayMetrics.density).toInt()
        val existing = bubble
        // Rebuild if the size changed, or if the best layer changed under it:
        // a bubble left on the app layer would sit under blockers that moved
        // up to the accessibility layer, visible but unreachable.
        if (existing != null && (bubbleSizePx != sizePx || bubbleType != preferredType())) removeBubble()
        val current = bubble
        if (current != null) {
            current.locked = lockActive
            current.tapSegments = unlockTaps
            current.tapFilled = 0
            current.invalidate()
            return
        }
        val margin = (16 * resources.displayMetrics.density).toInt()
        val b = SealView(hostCtx()).apply {
            glassDisc = true
            locked = lockActive
            tapSegments = unlockTaps
            tapFilled = 0
            setOnClickListener { onBubbleTapped() }
        }
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (lockActive && keepScreenOn) flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val params = WindowManager.LayoutParams(
            sizePx, sizePx,
            preferredType(),
            flags, PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            x = margin; y = margin
        }
        addWindow(b, params)
        if (windowHosts.containsKey(b)) {
            bubble = b
            bubbleSizePx = sizePx
            bubbleType = params.type // the layer it actually landed on, after any fallback
        } else bubble = null
    }

    private fun removeBubble() {
        bubble?.let { removeWindow(it) }
        bubble = null
        bubbleSizePx = 0
        bubbleType = 0
        bubbleTapCount = 0
        bubbleWindowEndAt = 0L
    }

    private fun onBubbleTapped() {
        if (!lockActive) {
            engageLock()
            return
        }
        val now = System.currentTimeMillis()
        if (now > bubbleWindowEndAt) {
            bubbleTapCount = 0
            bubbleWindowEndAt = now + 3000
        }
        bubbleTapCount++
        bubble?.let { it.tapSegments = unlockTaps; it.tapFilled = bubbleTapCount; it.invalidate() }
        handler.postDelayed({
            if (bubbleWindowEndAt == now + 3000) {
                bubbleTapCount = 0
                bubbleWindowEndAt = 0L
                bubble?.let { b -> b.tapFilled = 0; b.invalidate() }
            }
        }, 3000)
        if (bubbleTapCount >= unlockTaps) doUnlock()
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
        val type = preferredType()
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
        val v = View(hostCtx())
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
        addWindow(v, params)
    }

    private fun buildCenterSeal() {
        val sizePx = (sealSizeDp * resources.displayMetrics.density).toInt()
        val metrics = resources.displayMetrics
        val seal = SealView(hostCtx()).apply {
            glassDisc = true
            locked = true
            tapSegments = unlockTaps
            tapFilled = 0
            visibility = View.GONE
            setOnClickListener { onSealTapped() }
        }
        val params = overlayParams(sizePx, sizePx, (metrics.widthPixels - sizePx) / 2, (metrics.heightPixels - sizePx) / 2)
        centerSeal = seal
        addWindow(seal, params)
    }

    private fun onLockedAreaTouched(x: Float, y: Float) {
        if (!showBlockIcon) return
        spawnWave(x, y)
        if (unlockMethod != "VOLUME") revealSeal()
    }

    /** A wave where the finger landed: two rings run outward and fade. It takes no touches. */
    private fun spawnWave(x: Float, y: Float) {
        val sizePx = (170 * resources.displayMetrics.density).toInt()
        val wave = RippleView(hostCtx())
        val params = overlayParams(sizePx, sizePx, (x - sizePx / 2).toInt(), (y - sizePx / 2).toInt())
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        addWindow(wave, params)
        if (!windowHosts.containsKey(wave)) return
        waves.add(wave)
        var step = 0
        handler.post(object : Runnable {
            override fun run() {
                step++
                wave.progress = step / 14f
                wave.invalidate()
                if (step < 14) handler.postDelayed(this, 45)
                else {
                    removeWindow(wave)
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

    /** Remove only the lock's windows; the bubble (and the service) may live on. */
    private fun teardownLockWindows() {
        blockers.forEach { removeWindow(it) }
        blockers.clear()
        waves.forEach { removeWindow(it) }
        waves.clear()
        centerSeal?.let { removeWindow(it) }
        centerSeal = null
        handler.removeCallbacksAndMessages(null)
        tapCount = 0
        windowEndAt = 0L
        isRunning = false
    }

    private fun teardown() {
        teardownLockWindows()
        removeBubble()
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
