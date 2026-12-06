package com.oscarvelz.tactus

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** After a reboot or an app update, a lock that was on comes back on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (ctx.lockActive) LockService.start(ctx)
        else if (ctx.bubbleEnabled) LockService.standby(ctx)
    }
}

/** Receives the restart alarm set when the service is destroyed or the task is swiped away. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (ctx.lockActive) LockService.start(ctx)
    }
}

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == LockService.ACTION_UNLOCK_NOTIFICATION) LockService.unlock(ctx)
    }
}

object Persistence {
    /** Ask Android to restart the lock service in about a second. */
    fun scheduleRestart(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            ctx, 41, Intent(ctx, RestartReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 1000, pi)
        } catch (_: SecurityException) {
            am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 1000, pi)
        }
    }

    /** Every 15 minutes (the Android minimum): if a lock should be on and the service is dead, revive it. */
    fun armWatchdog(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<WatchdogWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("tactus_watchdog", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun disarmWatchdog(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork("tactus_watchdog")
    }
}

class WatchdogWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        if (applicationContext.lockActive && !LockService.isRunning) {
            ContextCompat.startForegroundService(
                applicationContext, Intent(applicationContext, LockService::class.java)
            )
        }
        return Result.success()
    }
}
