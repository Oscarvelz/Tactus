package com.oscarvelz.tactus

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews

/** Quick Settings tile: one tap locks, one tap unlocks. */
class LockTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = if (lockActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (lockActive) {
            LockService.unlock(this)
        } else if (Settings.canDrawOverlays(this)) {
            LockService.start(this)
        } else {
            val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) {
                val pi = PendingIntent.getActivity(this, 3, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION") startActivityAndCollapse(i)
            }
        }
        onStartListening()
    }
}

/** Home screen widget: tap to lock or unlock. Free, unlike the original's premium widget. */
class TactusWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> mgr.updateAppWidget(id, buildViews(ctx)) }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_TOGGLE) {
            if (ctx.lockActive) LockService.unlock(ctx)
            else if (Settings.canDrawOverlays(ctx)) LockService.start(ctx)
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, TactusWidgetProvider::class.java))
            onUpdate(ctx, mgr, ids)
        }
    }

    private fun buildViews(ctx: Context): RemoteViews {
        val views = RemoteViews(ctx.packageName, R.layout.widget_tactus)
        views.setTextViewText(R.id.widget_label, if (ctx.lockActive) "🔓 Unlock" else "🔒 Lock touch")
        val pi = PendingIntent.getBroadcast(
            ctx, 9, Intent(ctx, TactusWidgetProvider::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_root, pi)
        return views
    }

    companion object { const val ACTION_TOGGLE = "com.oscarvelz.tactus.WIDGET_TOGGLE" }
}
