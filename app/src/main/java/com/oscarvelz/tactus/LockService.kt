package com.oscarvelz.tactus

import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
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
 * The ways back in: the Seal at the centre of the screen (a touch anywhere calls
 * it up, tapping it the set number of times unlocks) and the volume hold.
 * The bubble in the bottom-left corner exists only while unlocked: it is the
 * way to lock again without opening the app, it hides itself when idle, and
 * while the lock is on it is nowhere on the screen.
 */
class LockService : Service() {

    companion object {
        const val ACTION_UNLOCK_VOLUME = "com.oscarvelz.tactus.UNLOCK_VOLUME"
        const val ACTION_UNLOCK_NOTIFICATION = "com.oscarvelz.tactus.UNLOCK_NOTIFICATION"
        const val ACTION_LOCK = "com.oscarvelz.tactus.LOCK"
        const val ACTION_STANDBY = "com.oscarvelz.tactus.STANDBY"
        const val EXTRA_SUMMON = "com.oscarvelz.tactus.SUMMON"
        private const val CHANNEL = "tactus_lock"
        @Volatile var isRunning = false

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, LockService::class.java).setAction(ACTION_LOCK))
        }

        /** Keep the service alive showing only the corner bubble, so the lock
         *  is one tap away without ever opening the app. A summon (the app
         *  itself was opened) also brings back a bubble he slid away. */
        fun standby(ctx: Context, summon: Boolean = false) {
            try {
                ContextCompat.startForegroundService(
                    ctx,
                    Intent(ctx, LockService::class.java).setAction(ACTION_STANDBY).putExtra(EXTRA_SUMMON, summon)
                )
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
    private var bubbleParams: WindowManager.LayoutParams? = null
    /** The bubble's movement is Logos's, ported from its BubbleService: six
     *  named seats, a drag that follows the hand inside the edge corridor, a
     *  flick that names a seat by direction and length, an outward slide
     *  that docks it at its own edge, and two gates at the top while it is
     *  held: Close and Open app. */
    private var bubbleDocked = false
    /** True while the tap-to-lock confirmation effect plays on the bubble. */
    private var confirming = false
    /** Set when the Close gate takes it: it stays gone until the app is
     *  opened or a lock cycle brings it back. */
    private var bubbleDismissed = false
    private var bubbleAnimator: ValueAnimator? = null
    private val dockRun = Runnable { dockBubble() }
    private var longRun: Runnable? = null
    private var bubbleDownX = 0f
    private var bubbleDownY = 0f
    private var bubbleStartX = 0
    private var bubbleStartY = 0
    private var bubbleMoved = false
    private var bubbleLongHit = false
    private var bubbleWasDocked = false
    private var gateViews = listOf<TextView>()
    private var gateRects = listOf<Rect>()
    private var gateHover = -1
    private var gateHoverSince = 0L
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
                if (intent?.getBooleanExtra(EXTRA_SUMMON, false) == true) bubbleDismissed = false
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
        bubbleDismissed = false // a new lock cycle re-arms the bubble for the next unlock
        startForegroundWithNotification()
        if (isRunning) teardownLockWindows()
        buildOverlays()
        isRunning = true
        // The bubble, when its owner allows it, stays at its seat as a second
        // door back, opening with the same gesture he chose for the centre
        // seal: it is the door he will actually use, since coming back to the
        // app is a trip he should never have to make. With the choice off,
        // the lock is total and the centre seal is the way back.
        if (bubbleEnabled && bubbleUnlock) showLockedBubble() else removeBubble()
        armRelightGuard()
        Persistence.armWatchdog(this)
    }

    // ---- The relight guard (Oscar, 2026-12-20) ----
    // The power button's single click never reaches any app; Android keeps
    // it. What can be taken from the click is its result: while locked and
    // this guard is on, the moment the screen goes off, by that click or by
    // its own timeout, a wake lock with ACQUIRE_CAUSES_WAKEUP lights it
    // again, and what the light finds is the lock. The screen may blink;
    // it does not stay off.

    private var screenOffReceiver: BroadcastReceiver? = null
    private var relightLock: PowerManager.WakeLock? = null

    private fun armRelightGuard() {
        if (!screenRelight || screenOffReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (lockActive && screenRelight) relightScreen()
            }
        }
        try {
            registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
            screenOffReceiver = receiver
        } catch (_: Exception) { /* the lock itself stands without the guard */ }
    }

    private fun disarmRelightGuard() {
        screenOffReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) { /* already gone */ }
        }
        screenOffReceiver = null
        relightLock?.let { if (it.isHeld) it.release() }
        relightLock = null
    }

    private fun relightScreen() {
        try {
            val pm = getSystemService(PowerManager::class.java) ?: return
            relightLock?.let { if (it.isHeld) it.release() }
            @Suppress("DEPRECATION")
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "tactus:relight"
            )
            wl.setReferenceCounted(false)
            wl.acquire(5_000L)
            relightLock = wl
        } catch (_: Exception) { /* best effort; the lock itself stands */ }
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

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun bubbleHalf(): Int = bubbleSizePx / 2

    /** The six seats, Logos's own (its BubbleService, 1.4.231/233): 0 top-left,
     *  1 top-right, 2 bottom-left, 3 bottom-right, 4 middle-left, 5 middle-right.
     *  A seat is a NAME, never pixels: it is re-measured against the real screen
     *  every time, so it cannot drift. The seat his hand last chose is kept. */
    private fun seatPosition(seat: Int): Pair<Int, Int> {
        val (sw, sh) = realScreenSize()
        val bw = bubbleSizePx
        val x = if (seat % 2 == 1) sw - bw - dp(4) else dp(4)
        val y = when {
            seat >= 4 -> (sh - bw) / 2
            seat >= 2 -> sh - bw - dp(24)
            else -> dp(28)
        }
        return Pair(x, y)
    }

    /** The seat wearing its short displacement: the six seats stand as
     *  named, and the owner's nudge (a drag that ended near home) shifts
     *  the rest a little off the seat, clamped to the screen. */
    private fun nudgedSeatPosition(): Pair<Int, Int> {
        val (sx, sy) = seatPosition(bubbleSeat)
        if (bubbleNudgeX == 0 && bubbleNudgeY == 0) return Pair(sx, sy)
        val (sw, sh) = realScreenSize()
        val x = (sx + bubbleNudgeX).coerceIn(0, sw - bubbleSizePx)
        val y = (sy + bubbleNudgeY).coerceIn(dp(20), sh - bubbleSizePx - dp(16))
        return Pair(x, y)
    }

    /** Where the bubble rests: its (nudged) seat, shifted outward past its
     *  own edge while docked, leaving the owner's chosen percent of the
     *  jewel showing (Logos's dock formula, its look measure). */
    private fun bubbleRestPosition(): Pair<Int, Int> {
        val (x, y) = nudgedSeatPosition()
        if (!bubbleDocked) return Pair(x, y)
        val over = bubbleSizePx * (100 - bubblePeekPct) / 100 + dp(4)
        return if (bubbleSeat % 2 == 1) Pair(x + over, y) else Pair(x - over, y)
    }

    /** Glide (or place) the bubble at its rest position: Logos's 220 ms glide. */
    private fun placeBubble(animate: Boolean) {
        val b = bubble ?: return
        val params = bubbleParams ?: return
        val (tx, ty) = bubbleRestPosition()
        bubbleAnimator?.cancel()
        if (!animate || (params.x == tx && params.y == ty)) {
            params.x = tx; params.y = ty
            windowHosts[b]?.let { try { it.updateViewLayout(b, params) } catch (_: Exception) {} }
            return
        }
        val sx = params.x; val sy = params.y
        bubbleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            addUpdateListener {
                val f = it.animatedValue as Float
                params.x = sx + ((tx - sx) * f).toInt()
                params.y = sy + ((ty - sy) * f).toInt()
                windowHosts[b]?.let { w -> try { w.updateViewLayout(b, params) } catch (_: Exception) {} }
            }
            start()
        }
    }

    private fun armDockTimer(delayMs: Long = 3000) {
        handler.removeCallbacks(dockRun)
        handler.postDelayed(dockRun, delayMs)
    }

    /** The dock: after a short idle wait the bubble glides out to its seat's
     *  own edge and stays there, half shown, until a hand takes it. */
    private fun dockBubble() {
        if (bubbleDocked || bubble == null || lockActive) return
        bubbleDocked = true
        placeBubble(true)
    }

    private fun undockBubble() {
        handler.removeCallbacks(dockRun)
        if (!bubbleDocked) return
        bubbleDocked = false
        placeBubble(true)
    }

    private fun nearestSeat(cx: Int, cy: Int): Int {
        val hw = bubbleHalf()
        var best = bubbleSeat; var bestD = Long.MAX_VALUE
        for (s in 0..5) {
            val (sx, sy) = seatPosition(s)
            val dx = (sx + hw - cx).toLong(); val dy = (sy + hw - cy).toLong()
            val dd = dx * dx + dy * dy
            if (dd < bestD) { bestD = dd; best = s }
        }
        return best
    }

    /** The flick judge, Logos 1.4.235/240 ported whole: a flick names a
     *  DIRECTION from the current seat. Places standing on the gesture's own
     *  line (within ~23 degrees) are judged first: a short flick takes the
     *  nearest of them, a long one the farthest. Only when no place stands
     *  on the line does the wider field (~45 degrees) answer with its best
     *  aligned place. A gesture aimed where no place lies wins nothing. */
    private fun flickTarget(dx: Float, dy: Float, far: Boolean): Int? {
        val len = Math.hypot(dx.toDouble(), dy.toDouble())
        if (len < 1.0) return null
        val ux = dx / len; val uy = dy / len
        val home = bubbleSeat
        val (hx, hy) = seatPosition(home)
        var lineBest: Int? = null
        var lineProj = if (far) Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
        var wideBest: Int? = null
        var wideDot = 0.0
        var wideProj = Double.POSITIVE_INFINITY
        for (s in 0..5) {
            if (s == home) continue
            val (sx, sy) = seatPosition(s)
            val vx = (sx - hx).toDouble(); val vy = (sy - hy).toDouble()
            val vl = Math.hypot(vx, vy); if (vl < 1.0) continue
            val dot = ux * (vx / vl) + uy * (vy / vl)
            if (dot < 0.70) continue
            val proj = vx * ux + vy * uy
            if (dot >= 0.92 && (if (far) proj > lineProj else proj < lineProj)) { lineProj = proj; lineBest = s }
            if (wideBest == null || dot > wideDot || (dot == wideDot && proj < wideProj)) { wideDot = dot; wideProj = proj; wideBest = s }
        }
        return lineBest ?: wideBest
    }

    /** The drag's corridor, Logos 1.4.270: while the hand carries the bubble,
     *  its centre travels only inside the four edge bands (88 dp in from each
     *  side); a finger that walks into the middle leaves the jewel at the
     *  band's inner edge, sliding along it. */
    private fun dragWindowFor(cx: Int, cy: Int): Pair<Int, Int> {
        val (sw, sh) = realScreenSize()
        val bw = bubbleSizePx
        val minCx = dp(4) + bw / 2; val maxCx = sw - dp(4) - bw / 2
        val minCy = dp(28) + bw / 2; val maxCy = sh - dp(24) - bw / 2
        var ccx = cx.coerceIn(minCx, maxCx)
        var ccy = cy.coerceIn(minCy, maxCy)
        val band = dp(88)
        val inBand = ccx <= minCx + band || ccx >= maxCx - band || ccy <= minCy + band || ccy >= maxCy - band
        if (!inBand) {
            val dL = ccx - (minCx + band); val dR = (maxCx - band) - ccx
            val dT = ccy - (minCy + band); val dB = (maxCy - band) - ccy
            when (minOf(dL, dR, dT, dB)) {
                dL -> ccx = minCx + band
                dR -> ccx = maxCx - band
                dT -> ccy = minCy + band
                else -> ccy = maxCy - band
            }
        }
        return Pair(ccx - bw / 2, ccy - bw / 2)
    }

    /** While the bubble is held and dragged, two gates stand at the top of
     *  the screen, Logos's own: Close and Open app. A gate takes the release
     *  only when the hand rested on it for a beat (400 ms), so a gesture
     *  that merely crosses a gate on its way somewhere never fires it. */
    private fun showGates() {
        if (gateViews.isNotEmpty()) return
        val ctx = hostCtx()
        val (sw, _) = realScreenSize()
        val gw = dp(118); val gh = dp(46); val gy = dp(52); val gap = dp(14)
        val x0 = (sw - (gw * 2 + gap)) / 2
        val rects = mutableListOf<Rect>()
        val views = mutableListOf<TextView>()
        listOf("Close", "Open app").forEachIndexed { i, label ->
            val gx = x0 + i * (gw + gap)
            rects.add(Rect(gx, gy, gx + gw, gy + gh))
            val tv = TextView(ctx).apply {
                text = label
                tBody()
                gravity = Gravity.CENTER
                background = ctx.card()
            }
            val lp = WindowManager.LayoutParams(
                gw, gh, preferredType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START; x = gx; y = gy }
            addWindow(tv, lp)
            views.add(tv)
        }
        gateViews = views; gateRects = rects; gateHover = -1; gateHoverSince = 0L
    }

    private fun hideGates() {
        gateViews.forEach { removeWindow(it) }
        gateViews = listOf(); gateRects = listOf(); gateHover = -1; gateHoverSince = 0L
    }

    private fun updateGateHover(rawX: Float, rawY: Float) {
        var idx = -1
        gateRects.forEachIndexed { i, r -> if (rawX >= r.left && rawX < r.right && rawY >= r.top && rawY < r.bottom) idx = i }
        if (idx != gateHover) {
            gateHover = idx
            gateHoverSince = System.currentTimeMillis()
            val ctx = hostCtx()
            gateViews.forEachIndexed { i, tv ->
                tv.background = if (i == idx) ctx.card(ctx.pal().raised, ctx.pal().accent) else ctx.card()
            }
        }
    }

    private fun openApp() {
        try {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            )
        } catch (_: Exception) {}
    }

    /** The bubble: a small Seal that lives only while the screen is UNLOCKED.
     *  Its one job is to lock again without opening the app; while locked it
     *  is nowhere on the screen, and the centre seal is the only way back.
     *  The moment an unlock lands, it appears at its seat, the place his hand
     *  last chose among the six. */
    private fun showBubble() {
        if (bubbleDismissed) return // the Close gate took it; only a summon or a new lock cycle brings it back
        if (!bubbleEnabled || lockActive) { removeBubble(); return }
        val sizePx = (bubbleSizeDp * resources.displayMetrics.density).toInt()
        // Rebuild if the size changed, if the best layer changed under it,
        // or if the bubble on screen is the locked door (wrong face, wrong hand).
        if (bubble != null && (bubbleSizePx != sizePx || bubbleType != preferredType() || bubbleIsDoor)) removeBubble()
        if (bubble != null) {
            bubbleDocked = false
            bubble?.alpha = bubbleOpacityPct / 100f
            placeBubble(false)
            armDockTimer()
            return
        }
        val b = SealView(hostCtx()).apply {
            glassDisc = true
            locked = false
            alpha = bubbleOpacityPct / 100f
            setOnTouchListener { _, ev -> onBubbleTouched(ev) }
        }
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        val params = WindowManager.LayoutParams(
            sizePx, sizePx,
            preferredType(),
            flags, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        bubbleSizePx = sizePx // the seat is measured with the size already set
        val (sx, sy) = seatPosition(bubbleSeat)
        params.x = sx; params.y = sy
        addWindow(b, params)
        if (windowHosts.containsKey(b)) {
            bubble = b
            bubbleType = params.type // the layer it actually landed on, after any fallback
            bubbleParams = params
            bubbleDocked = false
            bubbleIsDoor = false
            armDockTimer()
        } else { bubble = null; bubbleSizePx = 0 }
    }

    /** The tap on the bubble no longer makes it vanish without a word: first
     *  the seal confirms, a wave runs out from its heart, a silver arc sweeps
     *  the rim full and the jewel swells a breath, and only when the sweep
     *  completes does the lock land and the bubble leave (1.10.0, Oscar's
     *  order: an effect of confirmation before disappearing). */
    private fun confirmThenLock() {
        val b = bubble ?: run { engageLock(); return }
        if (confirming) return
        confirming = true
        handler.removeCallbacks(dockRun)
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 430
        anim.addUpdateListener {
            val t = it.animatedValue as Float
            b.ripple = t
            b.ringProgress = t
            val s = 1f + 0.10f * kotlin.math.sin(t * Math.PI).toFloat()
            b.scaleX = s; b.scaleY = s
            b.invalidate()
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(a: android.animation.Animator) {
                confirming = false
                b.ringProgress = 0f; b.ripple = -1f
                b.scaleX = 1f; b.scaleY = 1f
                if (bubble != null) engageLock()
            }
            override fun onAnimationCancel(a: android.animation.Animator) { confirming = false }
        })
        anim.start()
    }

    /** True while the bubble on screen is the locked door, not the standby jewel. */
    private var bubbleIsDoor = false
    private var bubbleTapCount = 0
    private var bubbleWindowEndAt = 0L
    private var bubbleResetRun: Runnable? = null
    private var bubbleHolding = false
    private var bubbleHoldStart = 0L

    /** The locked door: while the lock holds, the bubble rests at its seat,
     *  undocked and undraggable, findable at a glance, and opens with the
     *  very gesture its owner chose for the centre seal: the counted taps
     *  with their strict three-second window, or the press and hold whose
     *  rim fills. It never docks and never wanders while it stands guard. */
    private fun showLockedBubble() {
        removeBubble()
        if (!bubbleEnabled || !bubbleUnlock) return
        val sizePx = (bubbleSizeDp * resources.displayMetrics.density).toInt()
        val b = SealView(hostCtx()).apply {
            glassDisc = true
            locked = true
            alpha = bubbleOpacityPct / 100f
            tapSegments = if (sealGesture == "HOLD") 0 else unlockTaps
            tapFilled = 0
            if (sealGesture == "HOLD") {
                setOnTouchListener { _, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { startBubbleHold(); true }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { cancelBubbleHold(); true }
                        else -> true
                    }
                }
            } else setOnClickListener { onBubbleUnlockTap() }
        }
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        val params = WindowManager.LayoutParams(
            sizePx, sizePx,
            preferredType(),
            flags, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }
        bubbleSizePx = sizePx
        val (sx, sy) = seatPosition(bubbleSeat)
        params.x = sx; params.y = sy
        addWindow(b, params)
        if (windowHosts.containsKey(b)) {
            bubble = b
            bubbleType = params.type
            bubbleParams = params
            bubbleDocked = false
            bubbleIsDoor = true
        } else { bubble = null; bubbleSizePx = 0 }
    }

    /** A counted tap on the locked door: the same law as the centre seal.
     *  The first tap opens a three-second window that never extends; when
     *  it closes, the count wipes itself clean. */
    private fun onBubbleUnlockTap() {
        val now = System.currentTimeMillis()
        if (now > bubbleWindowEndAt) {
            bubbleTapCount = 0
            bubbleWindowEndAt = now + 3000
        }
        bubbleTapCount++
        bubble?.let { it.tapSegments = unlockTaps; it.tapFilled = bubbleTapCount; it.invalidate() }
        bubbleResetRun?.let { handler.removeCallbacks(it) }
        bubbleResetRun = Runnable {
            bubbleTapCount = 0
            bubbleWindowEndAt = 0L
            bubble?.let { it.tapFilled = 0; it.invalidate() }
        }
        handler.postDelayed(bubbleResetRun!!, (bubbleWindowEndAt - now).coerceAtLeast(0))
        if (bubbleTapCount >= unlockTaps) doUnlock()
    }

    /** Press and hold the locked door: the rim fills over the chosen
     *  seconds; a full rim opens the lock. Let go early and it empties. */
    private fun startBubbleHold() {
        if (bubble == null) return
        bubbleHolding = true
        bubbleHoldStart = System.currentTimeMillis()
        handler.post(object : Runnable {
            override fun run() {
                if (!bubbleHolding) return
                val b = bubble ?: return
                val f = (System.currentTimeMillis() - bubbleHoldStart) / (sealHoldSeconds * 1000f)
                b.ringProgress = f.coerceAtMost(1f)
                b.invalidate()
                if (f >= 1f) {
                    bubbleHolding = false
                    b.ringProgress = 0f
                    doUnlock()
                } else handler.postDelayed(this, 16)
            }
        })
    }

    private fun cancelBubbleHold() {
        if (!bubbleHolding) return
        bubbleHolding = false
        bubble?.let { it.ringProgress = 0f; it.invalidate() }
    }

    private fun removeBubble() {
        handler.removeCallbacks(dockRun)
        longRun?.let { handler.removeCallbacks(it) }
        bubbleResetRun?.let { handler.removeCallbacks(it) }
        bubbleAnimator?.cancel()
        hideGates()
        bubble?.let { removeWindow(it) }
        bubble = null
        bubbleSizePx = 0
        bubbleType = 0
        bubbleParams = null
        bubbleDocked = false
        bubbleMoved = false
        bubbleLongHit = false
        bubbleIsDoor = false
        bubbleTapCount = 0
        bubbleWindowEndAt = 0L
        bubbleHolding = false
    }

    /** The bubble's hand, Logos's attachDrag ported: a tap locks (a tap on
     *  the docked bubble only wakes it); a slow drag carries it inside the
     *  edge corridor and rests it at the nearest seat; a fast flick names a
     *  seat by direction and length; a slide pushed outward past its seat
     *  docks it at its edge; a long press opens the app; and while it is
     *  dragged, the two top gates stand: Close and Open app. */
    private fun onBubbleTouched(ev: MotionEvent): Boolean {
        if (confirming) return true // the confirmation effect owns the bubble until the lock lands
        val params = bubbleParams ?: return true
        val b = bubble ?: return true
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                bubbleWasDocked = bubbleDocked
                if (bubbleDocked) undockBubble()
                handler.removeCallbacks(dockRun)
                bubbleLongHit = false
                bubbleMoved = false
                bubbleDownX = ev.rawX; bubbleDownY = ev.rawY
                bubbleStartX = params.x; bubbleStartY = params.y
                longRun = Runnable {
                    if (!bubbleMoved) {
                        bubbleLongHit = true
                        openApp()
                    }
                }
                handler.postDelayed(longRun!!, 500)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - bubbleDownX; val dy = ev.rawY - bubbleDownY
                if (Math.abs(dx) + Math.abs(dy) > dp(9)) bubbleMoved = true
                if (bubbleMoved) {
                    longRun?.let { handler.removeCallbacks(it) }
                    if (bubbleDocked) undockBubble()
                    if (gateViews.isEmpty()) showGates()
                    val (nx, ny) = dragWindowFor(bubbleStartX + bubbleHalf() + dx.toInt(), bubbleStartY + bubbleHalf() + dy.toInt())
                    params.x = nx; params.y = ny
                    windowHosts[b]?.let { try { it.updateViewLayout(b, params) } catch (_: Exception) {} }
                    updateGateHover(ev.rawX, ev.rawY)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                longRun?.let { handler.removeCallbacks(it) }
                val target = if (gateHover >= 0 && System.currentTimeMillis() - gateHoverSince >= 400) gateHover else -1
                hideGates()
                when {
                    bubbleLongHit -> bubbleLongHit = false
                    !bubbleMoved -> {
                        if (bubbleWasDocked) armDockTimer(15_000) // the wake earns a longer grace; the deed waits for a second tap
                        else if (lockActive) removeBubble()
                        else confirmThenLock()
                    }
                    target == 0 -> { bubbleDismissed = true; removeBubble(); return true }
                    target == 1 -> { placeBubble(true); openApp() }
                    else -> {
                        val fdx = ev.rawX - bubbleDownX; val fdy = ev.rawY - bubbleDownY
                        val dist = Math.hypot(fdx.toDouble(), fdy.toDouble())
                        val dur = ev.eventTime - ev.downTime
                        val isFlick = dist >= dp(24) && dur in 1..400 && dist / dur >= 0.45
                        val flick = if (isFlick) flickTarget(fdx, fdy, far = dist >= dp(130)) else null
                        if (flick != null) {
                            bubbleSeat = flick
                            bubbleNudgeX = 0; bubbleNudgeY = 0
                            placeBubble(true)
                        } else {
                            val hw = bubbleHalf()
                            val nearSeat = nearestSeat(params.x + hw, params.y + hw)
                            // The outward slide is judged on the FINGER (Logos
                            // 1.4.271): it travelled toward the seat's own edge
                            // and its release passed the seat's centre that way.
                            val (hx, hy) = seatPosition(bubbleSeat)
                            val sign = if (bubbleSeat % 2 == 1) 1 else -1
                            val pastHome = (ev.rawX - (hx + hw)) * sign >= dp(16)
                            val outSlide = dist >= dp(30) && pastHome && fdx * sign > 0 &&
                                Math.abs(fdx.toDouble()) >= 0.55 * dist
                            when {
                                outSlide -> dockBubble()
                                nearSeat != bubbleSeat -> {
                                    bubbleSeat = nearSeat
                                    bubbleNudgeX = 0; bubbleNudgeY = 0
                                    placeBubble(true)
                                }
                                else -> {
                                    // The short displacement (Oscar, 2026-12-15):
                                    // a drag that ends near its own seat leaves
                                    // the bubble resting a little off the seat,
                                    // as Logos allows; the six seats stand.
                                    val offX = params.x - hx; val offY = params.y - hy
                                    if (Math.hypot(offX.toDouble(), offY.toDouble()) <= dp(72)) {
                                        bubbleNudgeX = offX.coerceIn(-dp(72), dp(72))
                                        bubbleNudgeY = offY.coerceIn(-dp(72), dp(72))
                                    } else {
                                        bubbleNudgeX = 0; bubbleNudgeY = 0
                                    }
                                    placeBubble(true)
                                }
                            }
                        }
                    }
                }
                if (bubble != null && !bubbleDocked) armDockTimer()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                longRun?.let { handler.removeCallbacks(it) }
                hideGates()
                if (bubbleMoved) {
                    val hw = bubbleHalf()
                    val nearSeat = nearestSeat(params.x + hw, params.y + hw)
                    val (hx, hy) = seatPosition(bubbleSeat)
                    if (nearSeat != bubbleSeat) {
                        bubbleSeat = nearSeat
                        bubbleNudgeX = 0; bubbleNudgeY = 0
                    } else {
                        val offX = params.x - hx; val offY = params.y - hy
                        if (Math.hypot(offX.toDouble(), offY.toDouble()) <= dp(72)) {
                            bubbleNudgeX = offX.coerceIn(-dp(72), dp(72))
                            bubbleNudgeY = offY.coerceIn(-dp(72), dp(72))
                        } else { bubbleNudgeX = 0; bubbleNudgeY = 0 }
                    }
                    placeBubble(true)
                }
                if (bubble != null && !bubbleDocked) armDockTimer()
                return true
            }
        }
        return true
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

    /** The real full screen, system bars included. displayMetrics leaves the
     *  navigation strip out on some phones, and a lock that stops short of it
     *  leaves a live, touchable strip along the bottom edge. */
    private fun realScreenSize(): Pair<Int, Int> {
        val wmgr = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= 30) {
            // MAXIMUM window metrics, never the current ones (Oscar's
            // report, 2026-12-19): currentWindowMetrics hands a service
            // the application area WITHOUT the system bars, so the lock
            // stopped above the bottom gesture strip and that strip
            // stayed alive to the touch, the phone's own control free
            // under the lock. The maximum bounds are the physical
            // display whole, gesture strip and status bar included,
            // which is what a lock has to cover.
            val b = wmgr.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            @Suppress("DEPRECATION") val p = android.graphics.Point()
            @Suppress("DEPRECATION") wmgr.defaultDisplay.getRealSize(p)
            p.x to p.y
        }
    }

    private fun buildOverlays() {
        wm = getSystemService(WindowManager::class.java)
        val metrics = resources.displayMetrics
        val (fullW, fullH) = realScreenSize()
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
        val (fullW, fullH) = realScreenSize()
        val seal = SealView(hostCtx()).apply {
            glassDisc = true
            locked = true
            tapSegments = if (sealGesture == "HOLD") 0 else unlockTaps
            tapFilled = 0
            visibility = View.GONE
            if (sealGesture == "HOLD") {
                setOnTouchListener { _, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { startSealHold(); true }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { cancelSealHold(); true }
                        else -> true
                    }
                }
            } else setOnClickListener { onSealTapped() }
        }
        val params = overlayParams(sizePx, sizePx, (fullW - sizePx) / 2, (fullH - sizePx) / 2)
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
        seal.tapSegments = if (sealGesture == "HOLD") 0 else unlockTaps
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
            centerSeal?.let { it.visibility = View.GONE; it.tapFilled = 0; it.ringProgress = 0f; it.invalidate() }
            tapCount = 0
            windowEndAt = 0L
        }, "sealHide", android.os.SystemClock.uptimeMillis() + delay)
    }

    private var sealHolding = false
    private var sealHoldStart = 0L

    /** Press and hold the centre seal: the rim fills over the chosen seconds;
     *  a full rim opens the lock. Let go early and the fill empties. */
    private fun startSealHold() {
        if (centerSeal == null) return
        sealHolding = true
        sealHoldStart = System.currentTimeMillis()
        handler.removeCallbacksAndMessages("sealHide") // the seal rests while the finger is down
        handler.post(object : Runnable {
            override fun run() {
                if (!sealHolding) return
                val s = centerSeal ?: return
                val f = (System.currentTimeMillis() - sealHoldStart) / (sealHoldSeconds * 1000f)
                s.ringProgress = f.coerceAtMost(1f)
                s.invalidate()
                if (f >= 1f) {
                    sealHolding = false
                    s.ringProgress = 0f
                    doUnlock()
                } else handler.postDelayed(this, 16)
            }
        })
    }

    private fun cancelSealHold() {
        if (!sealHolding) return
        sealHolding = false
        centerSeal?.let { it.ringProgress = 0f; it.invalidate() }
        scheduleSealHideAt(System.currentTimeMillis() + 4000)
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
        sealHolding = false
        tapCount = 0
        windowEndAt = 0L
        disarmRelightGuard()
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
