package com.nova.live

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

object Diag {
    private const val PREFS = "nova_diag"
    private const val KEY_ISSUES = "issues_v1"
    private const val KEY_CRASH = "last_crash"
    private const val KEY_CRASH_COUNT = "crash_count"
    private const val KEY_STARTUP = "startup_ms_v1"
    private const val KEY_STARTUP_LAST = "startup_last_ms"
    private const val MAX_ISSUES = 40
    private const val MAX_MESSAGE = 260

    private val lock = Any()
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun report(context: Context, source: String, message: String) {
        val clean = AuditCore.redactSecrets(message)
            .trim()
            .replace(Regex("\\s+"), " ")
            .take(MAX_MESSAGE)
        if (clean.isEmpty()) return
        val app = context.applicationContext ?: context
        val tag = "[$source] $clean"
        var changed = false
        synchronized(lock) {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val list = readLocked(prefs)
            if (list.none { it.contains(tag) }) {
                val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
                list.add("$ts $tag")
                while (list.size > MAX_ISSUES) list.removeAt(0)
                prefs.edit().putString(KEY_ISSUES, list.joinToString("\n")).apply()
                changed = true
            }
        }
        if (changed) notifyListeners()
    }

    fun resolve(context: Context, source: String) {
        val app = context.applicationContext ?: context
        val needle = "[$source] "
        var changed = false
        synchronized(lock) {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val list = readLocked(prefs)
            val kept = list.filterNot { it.contains(needle) }
            if (kept.size != list.size) {
                prefs.edit().putString(KEY_ISSUES, kept.joinToString("\n")).apply()
                changed = true
            }
        }
        if (changed) notifyListeners()
    }

    fun issues(context: Context): List<String> {
        val app = context.applicationContext ?: context
        synchronized(lock) {
            return readLocked(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)).toList()
        }
    }

    fun clear(context: Context) {
        val app = context.applicationContext ?: context
        synchronized(lock) {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_ISSUES)
                .remove(KEY_CRASH)
                .apply()
        }
        notifyListeners()
    }

    fun recordCrash(context: Context, t: Throwable) {
        try {
            val app = context.applicationContext ?: context
            val sw = StringWriter()
            t.printStackTrace(PrintWriter(sw))
            val text = AuditCore.redactSecrets(sw.toString()).take(4000)
            try {
                File(app.filesDir, "last_crash.txt").writeText(text)
            } catch (_: Throwable) {
            }
            synchronized(lock) {
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val count = prefs.getInt(KEY_CRASH_COUNT, 0) + 1
                prefs.edit()
                    .putString(KEY_CRASH, text)
                    .putInt(KEY_CRASH_COUNT, count)
                    .commit()
            }
        } catch (_: Throwable) {
        }
    }

    fun consumeCrash(context: Context): String? {
        val app = context.applicationContext ?: context
        synchronized(lock) {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val text = prefs.getString(KEY_CRASH, null) ?: return null
            prefs.edit().remove(KEY_CRASH).apply()
            return AuditCore.redactSecrets(text)
        }
    }

    fun crashCount(context: Context): Int {
        val app = context.applicationContext ?: context
        synchronized(lock) {
            return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_CRASH_COUNT, 0)
        }
    }

    fun recordStartup(context: Context, ms: Long) {
        if (ms <= 0L) return
        val app = context.applicationContext ?: context
        try {
            synchronized(lock) {
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val csv = AuditCore.appendStartup(prefs.getString(KEY_STARTUP, null), ms)
                prefs.edit()
                    .putString(KEY_STARTUP, csv)
                    .putLong(KEY_STARTUP_LAST, ms)
                    .apply()
            }
        } catch (_: Throwable) {
        }
    }

    fun startupSummary(context: Context): String {
        val app = context.applicationContext ?: context
        return try {
            synchronized(lock) {
                val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                AuditCore.startupSummary(
                    prefs.getString(KEY_STARTUP, null),
                    prefs.getLong(KEY_STARTUP_LAST, 0L)
                )
            }
        } catch (_: Throwable) {
            "no data"
        }
    }

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun readLocked(prefs: android.content.SharedPreferences): MutableList<String> {
        val raw = prefs.getString(KEY_ISSUES, "").orEmpty()
        return raw.lines()
            .filter { it.isNotBlank() }
            .map { AuditCore.redactSecrets(it) }
            .toMutableList()
    }

    private fun notifyListeners() {
        if (listeners.isEmpty()) return
        main.post {
            for (listener in listeners) {
                try {
                    listener()
                } catch (_: Throwable) {
                }
            }
        }
    }
}
