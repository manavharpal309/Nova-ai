package com.nova.live

import android.content.Context
import android.content.Intent
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.reflect.KClass

object HealthTool {

    private const val PROVIDER = "com.google.android.apps.healthdata"

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun permissions(): Set<String> = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class)
    )

    fun sdkStatus(ctx: Context): Int = try {
        HealthConnectClient.getSdkStatus(ctx, PROVIDER)
    } catch (_: Throwable) {
        HealthConnectClient.SDK_UNAVAILABLE
    }

    fun requestIntent(ctx: Context): Intent =
        PermissionController.createRequestPermissionResultContract().createIntent(ctx, permissions())

    fun isAvailable(ctx: Context): Boolean = sdkStatus(ctx) == HealthConnectClient.SDK_AVAILABLE

    fun hasPermissions(ctx: Context): Boolean = try {
        if (!isAvailable(ctx)) {
            false
        } else {
            runBlocking {
                withTimeoutOrNull(1200L) {
                    val client = HealthConnectClient.getOrCreate(ctx, PROVIDER)
                    client.permissionController.getGrantedPermissions().containsAll(permissions())
                } ?: false
            }
        }
    } catch (_: Throwable) {
        false
    }

    fun unavailableError(status: Int): JSONObject {
        val msg = if (status == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) {
            "Health Connect app update/install chahiye. Play Store se 'Health Connect by Android' (com.google.android.apps.healthdata) install ya update karo, phir Nova ko Health Connect me allow karke dobara bolo."
        } else {
            "Is device par Health Connect available nahi hai. Android 11 me Play Store se 'Health Connect by Android' app install karo, phir Nova Settings > Permissions & Kaam > Health Connect se permission do."
        }
        return JSONObject().put("ok", false).put("needs_health_connect", true).put("error", msg)
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "summary" }
        val status = sdkStatus(ctx)
        if (status != HealthConnectClient.SDK_AVAILABLE) return unavailableError(status)
        return try {
            val client = HealthConnectClient.getOrCreate(ctx, PROVIDER)
            val granted = runBlocking { withTimeout(15_000L) { client.permissionController.getGrantedPermissions() } }
            if (action == "status") {
                val missing = permissions() - granted
                if (missing.isNotEmpty()) {
                    return JSONObject().put("ok", false)
                        .put("needs_health_permission", true)
                        .put("error", "Health Connect permissions adhoori hain (${missing.size} missing). Nova Settings > Permissions & Kaam > Health Connect par tap karke allow karo, phir dobara bolo.")
                }
                return ok("Health Connect ready hai · ${granted.size} read permissions granted · provider available")
            }
            val missing = permissions() - granted
            if (missing.isNotEmpty()) {
                return JSONObject().put("ok", false)
                    .put("needs_health_permission", true)
                    .put("error", "Health Connect permissions nahi mile (${missing.size} missing). Nova Settings > Permissions & Kaam > Health Connect par tap karke allow karo, phir dobara bolo.")
            }
            when (action) {
                "summary" -> runBlocking { withTimeout(20_000L) { summary(client) } }
                "steps" -> runBlocking { withTimeout(20_000L) { steps(client, args.optInt("days", 1)) } }
                "sleep" -> runBlocking { withTimeout(20_000L) { sleep(client, args.optInt("days", 1)) } }
                "heart_rate", "heart", "hr" -> runBlocking { withTimeout(20_000L) { heartRate(client, args.optInt("days", 1)) } }
                "workouts", "exercise", "activities" -> runBlocking { withTimeout(20_000L) { workouts(client, args.optInt("days", 7)) } }
                else -> fail("action must be summary, steps, sleep, heart_rate, workouts or status")
            }
        } catch (t: Throwable) {
            fail("Health data read failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private suspend fun readAll(
        client: HealthConnectClient,
        recordClass: KClass<out Record>,
        start: Instant,
        end: Instant,
        max: Int = 4000
    ): List<Record> {
        val out = mutableListOf<Record>()
        var token: String? = null
        var pages = 0
        do {
            val request = ReadRecordsRequest(
                recordType = recordClass,
                timeRangeFilter = TimeRangeFilter.between(start, end),
                ascendingOrder = true,
                pageSize = 1000,
                pageToken = token
            )
            val response = client.readRecords(request)
            out.addAll(response.records)
            token = response.pageToken
            pages++
        } while (token != null && out.size < max && pages < 8)
        return out
    }

    private fun zone(): ZoneId = ZoneId.systemDefault()

    private fun dayStart(daysAgo: Long): Instant =
        LocalDate.now(zone()).minusDays(daysAgo).atStartOfDay(zone()).toInstant()

    private fun fmtTime(instant: Instant): String =
        DateTimeFormatter.ofPattern("h:mm a", Locale.US).withZone(zone()).format(instant)

    private fun fmtDate(date: LocalDate): String =
        date.format(DateTimeFormatter.ofPattern("d MMM", Locale.US))

    private fun fmtInt(value: Long): String = String.format(Locale.US, "%,d", value)

    private fun fmtDouble(value: Double, decimals: Int = 1): String =
        String.format(Locale.US, "%.${decimals}f", value)

    private fun durationText(totalMinutes: Long): String {
        val m = totalMinutes.coerceAtLeast(0)
        val h = m / 60
        val min = m % 60
        return if (h > 0) "${h}h ${min}m" else "${min}m"
    }

    private suspend fun summary(client: HealthConnectClient): JSONObject {
        val now = Instant.now()
        val today = dayStart(0)
        val weekAgo = dayStart(6)
        val lines = mutableListOf<String>()
        lines.add("Health summary (" + fmtDate(LocalDate.now(zone())) + "):")

        val steps = readAll(client, StepsRecord::class, today, now).filterIsInstance<StepsRecord>()
        val stepTotal = steps.sumOf { it.count }
        lines.add("Steps: " + if (steps.isEmpty()) "no data" else fmtInt(stepTotal))

        val dist = readAll(client, DistanceRecord::class, today, now).filterIsInstance<DistanceRecord>()
        val meters = dist.sumOf { it.distance.inMeters }
        lines.add("Distance: " + if (dist.isEmpty()) "no data" else fmtDouble(meters / 1000.0, 2) + " km")

        val total = readAll(client, TotalCaloriesBurnedRecord::class, today, now)
            .filterIsInstance<TotalCaloriesBurnedRecord>().sumOf { it.energy.inKilocalories }
        val active = readAll(client, ActiveCaloriesBurnedRecord::class, today, now)
            .filterIsInstance<ActiveCaloriesBurnedRecord>().sumOf { it.energy.inKilocalories }
        lines.add(
            "Calories burned: " + if (total <= 0.0 && active <= 0.0) "no data"
            else "${fmtInt(total.toLong())} kcal (active ${fmtInt(active.toLong())} kcal)"
        )

        val hrRecords = readAll(client, HeartRateRecord::class, now.minus(Duration.ofHours(24)), now)
            .filterIsInstance<HeartRateRecord>()
        val samples = hrRecords.flatMap { it.samples }.sortedBy { it.time }
        if (samples.isEmpty()) {
            lines.add("Heart rate: no data (last 24h)")
        } else {
            val latest = samples.last()
            val values = samples.map { it.beatsPerMinute }
            lines.add(
                "Heart rate: ${latest.beatsPerMinute} bpm (latest ${fmtTime(latest.time)}) · " +
                    "min ${values.minOrNull()}, max ${values.maxOrNull()}, avg ${fmtDouble(values.average(), 0)} (24h)"
            )
        }

        val sleepStart = LocalDate.now(zone()).minusDays(1).atTime(LocalTime.of(18, 0)).atZone(zone()).toInstant()
        val sleepRecords = readAll(client, SleepSessionRecord::class, sleepStart, now)
            .filterIsInstance<SleepSessionRecord>()
            .filter { it.endTime.isAfter(sleepStart) && it.startTime.isBefore(now) }
        if (sleepRecords.isEmpty()) {
            lines.add("Sleep: no data (last night)")
        } else {
            val minutes = sleepRecords.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }
            val first = sleepRecords.minOf { it.startTime }
            val last = sleepRecords.maxOf { it.endTime }
            lines.add("Sleep: ${durationText(minutes)} (${fmtTime(first)} - ${fmtTime(last)})")
        }

        val workoutsWeek = readAll(client, ExerciseSessionRecord::class, weekAgo, now)
            .filterIsInstance<ExerciseSessionRecord>()
        lines.add("Workouts (7d): ${workoutsWeek.size}")
        val recent = workoutsWeek.sortedBy { it.startTime }.takeLast(3)
        for (w in recent) {
            val mins = Duration.between(w.startTime, w.endTime).toMinutes().coerceAtLeast(1)
            val title = w.title?.takeIf { it.isNotBlank() } ?: "workout"
            lines.add("- ${fmtDate(w.startTime.atZone(zone()).toLocalDate())}: $title · ${durationText(mins)}")
        }
        return ok(lines.joinToString("\n"))
    }

    private suspend fun steps(client: HealthConnectClient, daysRaw: Int): JSONObject {
        val days = daysRaw.coerceIn(1, 30)
        val start = dayStart((days - 1).toLong())
        val records = readAll(client, StepsRecord::class, start, Instant.now())
            .filterIsInstance<StepsRecord>()
        if (records.isEmpty()) return ok("Last $days day(s) me koi steps data nahi mila.")
        val byDay = records.groupBy { it.startTime.atZone(zone()).toLocalDate() }
            .mapValues { entry -> entry.value.sumOf { it.count } }
            .toSortedMap()
        val lines = mutableListOf<String>()
        lines.add("Steps (last $days day(s)):")
        for ((date, count) in byDay) {
            lines.add("${fmtDate(date)}: ${fmtInt(count)} steps")
        }
        val total = byDay.values.sum()
        if (days > 1) lines.add("Total: ${fmtInt(total)} steps · daily avg ${fmtInt(total / days)}")
        return ok(lines.joinToString("\n"))
    }

    private suspend fun sleep(client: HealthConnectClient, daysRaw: Int): JSONObject {
        val days = daysRaw.coerceIn(1, 30)
        val start = dayStart((days - 1).toLong())
        val now = Instant.now()
        val records = readAll(client, SleepSessionRecord::class, start, now)
            .filterIsInstance<SleepSessionRecord>()
        if (records.isEmpty()) return ok("Last $days day(s) me koi sleep data nahi mila.")
        val byDay = records.groupBy { it.startTime.atZone(zone()).toLocalDate() }.toSortedMap()
        val lines = mutableListOf<String>()
        lines.add("Sleep (last $days day(s)):")
        for ((date, sessions) in byDay) {
            val minutes = sessions.sumOf { Duration.between(it.startTime, it.endTime).toMinutes() }
            val first = sessions.minOf { it.startTime }
            val last = sessions.maxOf { it.endTime }
            val note = sessions.mapNotNull { it.title?.takeIf { t -> t.isNotBlank() } }.distinct().joinToString(", ")
            lines.add("${fmtDate(date)}: ${durationText(minutes)} (${fmtTime(first)} - ${fmtTime(last)})" + if (note.isNotEmpty()) " · $note" else "")
        }
        return ok(lines.joinToString("\n"))
    }

    private suspend fun heartRate(client: HealthConnectClient, daysRaw: Int): JSONObject {
        val days = daysRaw.coerceIn(1, 14)
        val start = dayStart((days - 1).toLong())
        val now = Instant.now()
        val records = readAll(client, HeartRateRecord::class, start, now)
            .filterIsInstance<HeartRateRecord>()
        val samples = records.flatMap { it.samples }.sortedBy { it.time }
        if (samples.isEmpty()) return ok("Last $days day(s) me koi heart rate data nahi mila.")
        val lines = mutableListOf<String>()
        lines.add("Heart rate (last $days day(s)):")
        if (days == 1) {
            val latest = samples.last()
            val values = samples.map { it.beatsPerMinute }
            lines.add("Latest: ${latest.beatsPerMinute} bpm at ${fmtTime(latest.time)}")
            lines.add("Min: ${values.minOrNull()} · Max: ${values.maxOrNull()} · Avg: ${fmtDouble(values.average(), 1)} · Samples: ${values.size}")
        } else {
            val byDay = samples.groupBy { it.time.atZone(zone()).toLocalDate() }.toSortedMap()
            for ((date, list) in byDay) {
                val values = list.map { it.beatsPerMinute }
                lines.add(
                    "${fmtDate(date)}: min ${values.minOrNull()} · max ${values.maxOrNull()} · " +
                        "avg ${fmtDouble(values.average(), 0)} · last ${list.maxByOrNull { it.time }?.beatsPerMinute} bpm"
                )
            }
        }
        return ok(lines.joinToString("\n"))
    }

    private suspend fun workouts(client: HealthConnectClient, daysRaw: Int): JSONObject {
        val days = daysRaw.coerceIn(1, 60)
        val start = dayStart((days - 1).toLong())
        val records = readAll(client, ExerciseSessionRecord::class, start, Instant.now())
            .filterIsInstance<ExerciseSessionRecord>()
            .sortedByDescending { it.startTime }
        if (records.isEmpty()) return ok("Last $days day(s) me koi workout/exercise session nahi mila.")
        val lines = mutableListOf<String>()
        lines.add("Workouts (last $days day(s), ${records.size}):")
        for (w in records.take(15)) {
            val mins = Duration.between(w.startTime, w.endTime).toMinutes().coerceAtLeast(1)
            val title = w.title?.takeIf { it.isNotBlank() } ?: "Workout"
            val notes = w.notes?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            lines.add("- ${fmtDate(w.startTime.atZone(zone()).toLocalDate())}, ${fmtTime(w.startTime)}: $title · ${durationText(mins)}$notes")
        }
        return ok(lines.joinToString("\n"))
    }
}
