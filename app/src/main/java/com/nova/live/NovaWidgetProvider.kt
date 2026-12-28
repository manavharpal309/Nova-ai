package com.nova.live

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class NovaWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            appWidgetManager.updateAppWidget(appWidgetId, buildViews(context))
        }
    }

    private fun buildViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_nova)
        views.setOnClickPendingIntent(
            R.id.widget_chat,
            pending(context, ACTION_WIDGET_CHAT, 1)
        )
        views.setOnClickPendingIntent(
            R.id.widget_scan,
            pending(context, ACTION_WIDGET_SCAN, 2)
        )
        views.setOnClickPendingIntent(
            R.id.widget_agent,
            pending(context, ACTION_WIDGET_AGENT, 3)
        )
        views.setOnClickPendingIntent(
            R.id.widget_voice,
            pending(context, ACTION_WIDGET_VOICE, 4)
        )
        views.setTextViewText(
            R.id.widget_version,
            "Personal AI · v" + Updater.currentVersionName(context)
        )
        return views
    }

    private fun pending(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(action)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        const val ACTION_WIDGET_CHAT = "com.nova.live.action.WIDGET_CHAT"
        const val ACTION_WIDGET_SCAN = "com.nova.live.action.WIDGET_SCAN"
        const val ACTION_WIDGET_AGENT = "com.nova.live.action.WIDGET_AGENT"
        const val ACTION_WIDGET_VOICE = "com.nova.live.action.WIDGET_VOICE"

        fun requestPin(context: Context): Boolean {
            return try {
                val manager = AppWidgetManager.getInstance(context)
                if (!manager.isRequestPinAppWidgetSupported) return false
                manager.requestPinAppWidget(
                    ComponentName(context, NovaWidgetProvider::class.java),
                    null,
                    null
                )
            } catch (_: Throwable) {
                false
            }
        }
    }
}
