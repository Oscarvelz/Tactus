package com.oscarvelz.tactus

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.Bundle
import android.view.View

/**
 * The deep lock, the mechanism the example app uses and overlays alone cannot match:
 * Android's own Lock Task Mode. This invisible activity comes to the front when the
 * lock starts and asks the system to pin the device to it. While pinned, the system
 * itself refuses the notification shade, Home, Recents and system dialogs — no
 * accessibility trick is racing the shade any more, the shade simply cannot open.
 * The overlay windows still do the touch eating, and the Seal still floats above
 * this activity, so the way back in is unchanged.
 *
 * If the phone refuses pinning (some makers gate it behind a system setting),
 * the exception is swallowed and the overlay lock carries on alone, as before.
 */
class LockHolderActivity : Activity() {

    companion object {
        @Volatile var instance: LockHolderActivity? = null

        /** End the pin and close the holder. Called from the unlock path. */
        fun release() {
            instance?.let { h ->
                try { h.stopLockTask() } catch (_: Exception) { /* not pinned */ }
                h.finish()
            }
            instance = null
        }

        fun isPinned(ctx: Context): Boolean {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            return am.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_PINNED ||
                am.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_LOCKED
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        instance = this
        // A window with nothing in it: transparent by theme, here to hold the pin.
        setContentView(View(this).apply { setBackgroundColor(0) })
        if (!lockActive) {
            finish()
            return
        }
        if (!isPinned(this)) {
            try {
                startLockTask()
            } catch (_: Exception) {
                // Pinning refused on this phone: the overlay lock still stands.
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // If the lock ended while this activity was away, the holder leaves too.
        if (!lockActive) release()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
        // Killed while the lock should still be on: bring the lock back,
        // and the service will raise the holder again with it.
        if (lockActive) LockService.start(this)
    }

    @Deprecated("The holder never leaves by Back")
    override fun onBackPressed() {
        // Swallowed on purpose: while locked, Back does nothing here.
    }
}
