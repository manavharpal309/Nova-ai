package com.nova.live

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import org.json.JSONObject

object ScreenTimeTool {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun hasAccess(context: Context): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return false
            val mode = appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Throwable) {
            false
        }
    }

    fun run(context: Context, args: JSONObject): JSONObject {
        if (!hasAccess(context)) {
            return JSONObject()
                .put("ok", false)
                .put(
                    "error",
                    "Usage access permission is off. Ask the user to allow Usage access for Nova in the settings screen that just opened, then try again."
                )
                .put("needs_usage_access", true)
        }
        val period = args.optString("period").trim().lowercase().ifEmpty { "today" }
        val limit = args.optInt("limit", 10).let { if (it <= 0) 10 else it.coerceIn(1, 30) }
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val todayStart = cal.timeInMillis
        val now = System.currentTimeMillis()
        val start: Long
        val end: Long
        val label: String
        when (period) {
            "yesterday" -> {
                val y = java.util.Calendar.getInstance().apply {
                    timeInMillis = todayStart
                    add(java.util.Calendar.DAY_OF_YEAR, -1)
                }
                start = y.timeInMillis
                end = todayStart
                label = "yesterday"
            }
            "week", "7days", "7d" -> {
                val w = java.util.Calendar.getInstance().apply {
                    timeInMillis = todayStart
                    add(java.util.Calendar.DAY_OF_YEAR, -6)
                }
                start = w.timeInMillis
                end = now
                label = "last 7 days"
            }
            else -> {
                start = todayStart
                end = now
                label = "today"
            }
        }
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return fail("Usage stats service unavailable")
        val stats = try {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end)
        } catch (t: Throwable) {
            return fail("Could not read usage stats: ${t.message ?: t.javaClass.simpleName}")
        }.orEmpty()
        val totals = HashMap<String, Long>()
        for (s in stats) {
            if (s.totalTimeInForeground > 0) {
                totals[s.packageName] = (totals[s.packageName] ?: 0L) + s.totalTimeInForeground
            }
        }
        if (totals.isEmpty()) return ok("No usage data available for $label.")
        val pm = context.packageManager
        val sorted = totals.entries.sortedByDescending { it.value }.take(limit)
        val totalMs = totals.values.sum()
        val lines = sorted.mapIndexed { idx, e ->
            val appLabel = try {
                val ai = pm.getApplicationInfo(e.key, 0)
                pm.getApplicationLabel(ai).toString()
            } catch (_: Throwable) {
                e.key
            }
            "${idx + 1}. $appLabel — ${formatDuration(e.value)}"
        }
        return ok("Screen time $label: ${formatDuration(totalMs)}\nTop apps:\n" + lines.joinToString("\n"))
    }

    private fun formatDuration(ms: Long): String {
        val totalMin = ms / 60_000L
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            totalMin > 0 -> "${m}m"
            else -> "${ms / 1000}s"
        }
    }
}
