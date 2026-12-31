package app.mnemora.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import app.mnemora.MainActivity
import app.mnemora.R
import app.mnemora.data.AppSwitchStore
import app.mnemora.domain.AppSwitchFormatter

/**
 * Home-screen widget showing the last recorded app switch and total switch count.
 * Reads real encrypted-vault state only; shows an honest empty label if nothing is recorded yet.
 */
class MnemoraWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val store = AppSwitchStore.get(context)
        val health = store.health.value

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val statusPrefix = if (health.isPaused) "Paused · " else ""
        val lastLine = if (!health.lastAppLabel.isNullOrBlank()) {
            "$statusPrefix${health.lastAppLabel}"
        } else if (health.isPaused) {
            "Recording paused"
        } else {
            "No activity recorded yet"
        }

        val metaLine = if (health.lastSwitchMs != null) {
            val time = AppSwitchFormatter.formatClockTime(health.lastSwitchMs)
            "$time · ${health.totalSwitches} visit(s)"
        } else {
            "Tap to open Day Book"
        }

        for (widgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_mnemora).apply {
                setTextViewText(R.id.widget_last_app, lastLine)
                setTextViewText(R.id.widget_meta, metaLine)
                setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            }
            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }

    companion object {
        fun requestUpdate(context: Context) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, MnemoraWidgetProvider::class.java)
                )
                if (ids.isNotEmpty()) {
                    val intent = Intent(context, MnemoraWidgetProvider::class.java).apply {
                        action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                        putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                    }
                    context.sendBroadcast(intent)
                }
            }
        }
    }
}
