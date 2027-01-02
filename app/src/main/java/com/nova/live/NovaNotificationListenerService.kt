package com.nova.live

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject

class NovaNotificationListenerService : NotificationListenerService() {

    data class Entry(
        val key: String,
        val app: String,
        val pkg: String,
        val title: String,
        val text: String,
        val time: Long,
        val hasReply: Boolean,
        val replyIntent: PendingIntent?,
        val replyInputs: List<RemoteInput>
    )

    companion object {
        private const val MAX_ENTRIES = 80
        private const val AUTO_REPLY_COOLDOWN_MS = 10 * 60 * 1000L
        private const val LOG_PREFS = "nova_notification_log"
        private const val LOG_KEY = "items"
        private const val MAX_LOG = 160
        private val logLock = Any()
        @Volatile
        private var instance: NovaNotificationListenerService? = null
        private val entries = LinkedHashMap<String, Entry>()
        private val autoReplyAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
        private val autoReplyHandler = Handler(Looper.getMainLooper())
        private val AUTO_REPLY_PACKAGES = setOf(
            "com.whatsapp", "com.whatsapp.w4b",
            "com.google.android.apps.messaging", "com.samsung.android.messaging",
            "com.android.messaging", "com.android.mms", "com.oneplus.messaging",
            "com.coloros.mms", "com.oplus.mms", "com.miui.messaging"
        )

        fun isEnabled(ctx: Context): Boolean {
            val expected = ComponentName(ctx, NovaNotificationListenerService::class.java)
            val enabled = try {
                Settings.Secure.getString(
                    ctx.contentResolver,
                    "enabled_notification_listeners"
                )
            } catch (_: Throwable) {
                null
            } ?: return false
            return enabled.split(':').any { entry ->
                val comp = ComponentName.unflattenFromString(entry.trim())
                comp != null &&
                    comp.packageName == expected.packageName &&
                    comp.className == expected.className
            }
        }

        fun snapshot(): List<Entry> = synchronized(entries) { entries.values.toList() }

        fun history(ctx: Context, hours: Int = 24, limit: Int = 80): List<Entry> {
            val cutoff = System.currentTimeMillis() - hours.coerceIn(1, 168) * 3_600_000L
            val out = mutableListOf<Entry>()
            try {
                synchronized(logLock) {
                    val sp = ctx.getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE)
                    val arr = try {
                        JSONArray(sp.getString(LOG_KEY, "[]") ?: "[]")
                    } catch (_: Throwable) {
                        JSONArray()
                    }
                    for (i in arr.length() - 1 downTo 0) {
                        val o = arr.optJSONObject(i) ?: continue
                        val at = o.optLong("at", 0L)
                        if (at < cutoff) continue
                        out.add(
                            Entry(
                                key = "log:$i",
                                app = o.optString("app", "App"),
                                pkg = o.optString("pkg", ""),
                                title = o.optString("title", ""),
                                text = o.optString("text", ""),
                                time = at,
                                hasReply = false,
                                replyIntent = null,
                                replyInputs = emptyList()
                            )
                        )
                        if (out.size >= limit) break
                    }
                }
            } catch (_: Throwable) {
            }
            return out
        }

        private fun persistLog(ctx: Context, entry: Entry) {
            try {
                synchronized(logLock) {
                    val sp = ctx.getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE)
                    val arr = try {
                        JSONArray(sp.getString(LOG_KEY, "[]") ?: "[]")
                    } catch (_: Throwable) {
                        JSONArray()
                    }
                    val recent = mutableListOf<JSONObject>()
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { recent.add(it) }
                    val last = recent.lastOrNull()
                    val duplicate = last != null &&
                        last.optString("pkg") == entry.pkg &&
                        last.optString("title") == entry.title &&
                        last.optString("text") == entry.text &&
                        kotlin.math.abs(entry.time - last.optLong("at", 0L)) < 10 * 60_000L
                    if (!duplicate) {
                        recent.add(
                            JSONObject()
                                .put("app", entry.app)
                                .put("pkg", entry.pkg)
                                .put("title", entry.title)
                                .put("text", entry.text)
                                .put("at", entry.time)
                        )
                    }
                    while (recent.size > MAX_LOG) recent.removeAt(0)
                    val out = JSONArray()
                    for (o in recent) out.put(o)
                    sp.edit().putString(LOG_KEY, out.toString()).apply()
                }
            } catch (_: Throwable) {
            }
        }

        fun dismiss(key: String): Boolean {
            val svc = instance ?: return false
            return try {
                svc.cancelNotification(key)
                synchronized(entries) { entries.remove(key) }
                true
            } catch (_: Throwable) {
                false
            }
        }

        fun sendReply(context: Context, key: String, text: String): Boolean {
            val entry = synchronized(entries) { entries[key] } ?: return false
            val pending = entry.replyIntent ?: return false
            val inputs = entry.replyInputs
            if (inputs.isEmpty()) return false
            return try {
                val intent = Intent()
                val results = Bundle()
                for (input in inputs) {
                    val resultKey = input.resultKey ?: continue
                    results.putCharSequence(resultKey, text)
                }
                RemoteInput.addResultsToIntent(inputs.toTypedArray(), intent, results)
                pending.send(context, 0, intent)
                true
            } catch (_: Throwable) {
                false
            }
        }

        private fun isAutoReplyTarget(ctx: Context, pkg: String): Boolean {
            if (pkg in AUTO_REPLY_PACKAGES) return true
            val defaultSms = try {
                Settings.Secure.getString(ctx.contentResolver, "sms_default_application")
            } catch (_: Throwable) {
                null
            }
            return defaultSms != null && pkg == defaultSms
        }

        private fun maybeAutoReply(ctx: Context, pkg: String, entry: Entry) {
            try {
                if (!entry.hasReply) return
                val mode = Prefs.autoReplyMode(ctx)
                if (mode == "off") return
                if (!isAutoReplyTarget(ctx, pkg)) return
                if (mode == "dnd") {
                    val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    val filter = try {
                        nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
                    } catch (_: Throwable) {
                        NotificationManager.INTERRUPTION_FILTER_ALL
                    }
                    if (filter == NotificationManager.INTERRUPTION_FILTER_ALL) return
                }
                val message = Prefs.autoReplyMessage(ctx)
                val looksLikeAutoReply = entry.text.equals(message, ignoreCase = true) ||
                    entry.text.contains("baad me reply karta hoon", ignoreCase = true)
                if (looksLikeAutoReply) return
                val senderKey = pkg + "|" + entry.title.lowercase()
                val now = System.currentTimeMillis()
                val last = autoReplyAt[senderKey] ?: 0L
                if (now - last < AUTO_REPLY_COOLDOWN_MS) return
                autoReplyAt[senderKey] = now
                if (autoReplyAt.size > 200) {
                    val cutoff = now - AUTO_REPLY_COOLDOWN_MS
                    autoReplyAt.entries.removeAll { it.value < cutoff }
                }
                autoReplyHandler.postDelayed({
                    val sent = try {
                        sendReply(ctx, entry.key, message)
                    } catch (_: Throwable) {
                        false
                    }
                    if (sent) {
                        try {
                            Prefs.get(ctx).edit().putString(
                                Prefs.KEY_AUTO_REPLY_LAST,
                                JSONObject()
                                    .put("at", now)
                                    .put("app", entry.app)
                                    .put("from", entry.title)
                                    .put("message", message)
                                    .toString()
                            ).apply()
                        } catch (_: Throwable) {
                        }
                    } else if (autoReplyAt[senderKey] == now) {
                        autoReplyAt.remove(senderKey)
                    }
                }, 700L)
            } catch (_: Throwable) {
            }
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        try {
            activeNotifications?.forEach { record(it, fromConnect = true) }
        } catch (_: Throwable) {
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (instance === this) instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        record(sbn, fromConnect = false)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val key = sbn?.key ?: return
        synchronized(entries) { entries.remove(key) }
        if (sbn.notification?.category == Notification.CATEGORY_CALL) CallRingState.clear()
    }

    private fun record(sbn: StatusBarNotification?, fromConnect: Boolean = false) {
        val notification = sbn ?: return
        val key = notification.key ?: return
        val n = notification.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (notification.packageName == packageName) return
        val extras = n.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return
        if (!fromConnect) {
            if (NotificationSpeakCore.isCallCategory(n.category) &&
                NotificationSpeakCore.looksLikeIncomingCall(title, text, n.fullScreenIntent != null)
            ) {
                CallRingState.onIncoming()
            }
            try {
                NotificationSpeaker.onIncoming(
                    applicationContext,
                    notification.packageName,
                    appLabel(notification.packageName),
                    title,
                    text,
                    n.category,
                    key,
                    n.fullScreenIntent != null
                )
            } catch (_: Throwable) {
            }
        }
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        var replyIntent: PendingIntent? = null
        val replyInputs = mutableListOf<RemoteInput>()
        try {
            n.actions?.forEach { action ->
                if (replyIntent != null) return@forEach
                val inputs = action.remoteInputs ?: return@forEach
                if (inputs.any { it.allowFreeFormInput }) {
                    replyIntent = action.actionIntent
                    replyInputs.addAll(inputs)
                }
            }
        } catch (_: Throwable) {
        }
        val entry = Entry(
            key = key,
            app = appLabel(notification.packageName),
            pkg = notification.packageName,
            title = title,
            text = text,
            time = notification.postTime,
            hasReply = replyIntent != null && replyInputs.isNotEmpty(),
            replyIntent = replyIntent,
            replyInputs = replyInputs
        )
        synchronized(entries) {
            entries.remove(key)
            entries[key] = entry
            while (entries.size > MAX_ENTRIES) {
                val iterator = entries.keys.iterator()
                if (iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                } else {
                    break
                }
            }
        }
        if (!fromConnect) {
            try {
                Proactive.onNotification(applicationContext, notification.packageName, entry.app, title, text)
            } catch (_: Throwable) {
            }
            try {
                NotificationTriage.onIncoming(applicationContext, entry.app, notification.packageName, title, text)
            } catch (_: Throwable) {
            }
            try {
                persistLog(applicationContext, entry)
            } catch (_: Throwable) {
            }
            try {
                maybeAutoReply(applicationContext, notification.packageName, entry)
            } catch (_: Throwable) {
            }
        }
    }

    private fun appLabel(pkg: String): String = try {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) {
        pkg
    }
}
