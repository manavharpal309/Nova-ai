package com.nova.live

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

object TermuxTool {

    const val PERMISSION_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"

    private const val TERMUX_PKG = "com.termux"
    private const val RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
    private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"

    private const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    private const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"
    private const val EXTRA_COMMAND_LABEL = "com.termux.RUN_COMMAND_COMMAND_LABEL"
    private const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"

    private const val RESULT_BUNDLE_KEY = "result"
    private const val RESULT_STDOUT_KEY = "stdout"
    private const val RESULT_STDERR_KEY = "stderr"
    private const val RESULT_STDOUT_LEN_KEY = "stdout_original_length"
    private const val RESULT_STDERR_LEN_KEY = "stderr_original_length"
    private const val RESULT_EXIT_CODE_KEY = "exitCode"
    private const val RESULT_ERR_KEY = "err"
    private const val RESULT_ERRMSG_KEY = "errmsg"

    const val EXTRA_RESULT_JOB_ID = "com.nova.live.TERMUX_JOB_ID"
    const val ACTION_RESULT = "com.nova.live.TERMUX_RESULT"

    private const val TERMUX_BASH = "/data/data/com.termux/files/usr/bin/bash"
    private const val TERMUX_BIN = "/data/data/com.termux/files/usr/bin"
    private const val TERMUX_PREFIX = "/data/data/com.termux/files/usr"
    private const val TERMUX_HOME = "/data/data/com.termux/files/home"
    private const val BUILD_SCRIPT = TERMUX_HOME + "/nova/build-apk.sh"
    private const val OPENCODE_BIN = TERMUX_BIN + "/opencode"

    private const val BUILD_WAIT_MS = 900_000L
    private const val CHECK_WAIT_MS = 25_000L
    private const val OPENCODE_WAIT_MS = 480_000L

    private const val EXTERNAL_APPS_HINT =
        "Termux me allow-external-apps on nahi hai. Termux me ye chalao: " +
            "echo 'allow-external-apps=true' >> ~/.termux/termux.properties && termux-reload-settings " +
            "(phir Termux restart karo) aur dobara try karo."

    private const val PERMISSION_HINT =
        "Settings > Apps > Nova > Permissions > Additional permissions me 'Run commands in Termux environment' on karo " +
            "(ya permission prompt me Allow dabao), phir dobara bolo."

    class Job(
        val id: Int,
        val kind: String,
        val label: String,
        val shownCommand: String,
        val startedAt: Long
    ) {
        val latch = CountDownLatch(1)
        @Volatile
        var parsed: JSONObject? = null
        @Volatile
        var finishedAt: Long? = null
    }

    private val nextId = AtomicInteger(2000)
    private val jobs = ConcurrentHashMap<Int, Job>()
    private val order = ArrayDeque<Int>()

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun isInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(TERMUX_PKG, 0)
        true
    } catch (_: Throwable) {
        false
    }

    fun hasPermission(ctx: Context): Boolean = try {
        ctx.checkSelfPermission(PERMISSION_RUN_COMMAND) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private fun permissionError(): JSONObject = JSONObject()
        .put("ok", false)
        .put("needs_termux_permission", true)
        .put("error", "Nova ko Termux RUN_COMMAND permission nahi mili. $PERMISSION_HINT")

    private fun notInstalledError(): JSONObject = JSONObject()
        .put("ok", false)
        .put("needs_termux_install", true)
        .put("error", "Termux app (com.termux) installed nahi hai. Termux install karo, phir dobara bolo.")

    private fun clip(text: String, max: Int): String {
        if (text.length <= max) return text
        return text.takeLast(max).trimStart()
    }

    private fun shq(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun stripAnsi(text: String): String =
        text.replace(Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]"), "")

    private fun parseMarkers(stdout: String): Map<String, String> {
        val map = HashMap<String, String>()
        for (rawLine in stdout.lineSequence()) {
            val line = rawLine.trimEnd('\r').trim()
            if (!line.startsWith("NOVA_BUILD_")) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val key = line.substring(0, eq).trim()
            val value = line.substring(eq + 1).trim()
            map[key] = value
        }
        return map
    }

    private fun transportError(raw: JSONObject, job: Job?): JSONObject {
        val out = try {
            JSONObject(raw.toString())
        } catch (_: Throwable) {
            JSONObject().put("ok", false).put("error", raw.optString("error", "Termux error"))
        }
        out.put("ok", false)
        job?.let { out.put("job_id", it.id) }
        if (out.optBoolean("needs_termux_external_apps")) {
            out.put("hint", EXTERNAL_APPS_HINT)
        }
        return out
    }

    private fun parseBundle(bundle: Bundle?): JSONObject {
        if (bundle == null) {
            return JSONObject()
                .put("ok", false)
                .put("error", "Termux se empty result bundle aaya.")
        }
        val stdout = bundle.getString(RESULT_STDOUT_KEY, "") ?: ""
        val stderr = bundle.getString(RESULT_STDERR_KEY, "") ?: ""
        val exitCode = bundle.getInt(RESULT_EXIT_CODE_KEY, -1)
        val err = bundle.getInt(RESULT_ERR_KEY, 0)
        val errmsg = bundle.getString(RESULT_ERRMSG_KEY, "") ?: ""
        val outLen = bundle.getString(RESULT_STDOUT_LEN_KEY, "") ?: ""
        val errLen = bundle.getString(RESULT_STDERR_LEN_KEY, "") ?: ""
        val out = JSONObject()
            .put("stdout", stdout)
            .put("stderr", stderr)
            .put("exit_code", exitCode)
            .put("termux_err", err)
            .put("termux_errmsg", errmsg)
            .put("stdout_original_length", outLen)
            .put("stderr_original_length", errLen)
        if (err != Activity.RESULT_OK) {
            val msg = errmsg.ifBlank { "Termux internal error (err=$err)" }
            out.put("ok", false)
            out.put("error", msg)
            if (errmsg.contains("allow-external-apps", ignoreCase = true) ||
                errmsg.contains("allow_external_apps", ignoreCase = true)
            ) {
                out.put("needs_termux_external_apps", true)
            }
        } else {
            out.put("ok", true)
        }
        return out
    }

    // Called by TermuxResultReceiver when Termux returns the background command result.
    fun deliver(jobId: Int, resultBundle: Bundle?) {
        val job = jobs[jobId] ?: return
        if (job.latch.count == 0L) return
        val raw = parseBundle(resultBundle)
        job.parsed = when (job.kind) {
            "build" -> normalizeBuild(job, raw)
            "check" -> normalizeCheck(job, raw)
            "opencode" -> normalizeOpencode(job, raw)
            else -> normalizeRun(job, raw)
        }
        job.finishedAt = System.currentTimeMillis()
        job.latch.countDown()
    }

    private fun normalizeCheck(job: Job, raw: JSONObject): JSONObject {
        if (!raw.optBoolean("ok")) return transportError(raw, job)
        val stdout = raw.optString("stdout", "")
        val stderr = raw.optString("stderr", "")
        val exitCode = raw.optInt("exit_code", -1)
        val bridgeOk = exitCode == 0 && stdout.contains("NOVA_TERMUX_OK")
        val out = JSONObject()
            .put("job_id", job.id)
            .put("exit_code", exitCode)
        if (!bridgeOk) {
            out.put("ok", false)
            out.put("error", "Termux bridge test failed (exit=$exitCode). stdout: ${clip(stdout, 800)} stderr: ${clip(stderr, 800)}")
            out.put("hint", "Check Termux is installed and updated, allow-external-apps=true is set, and Nova has RUN_COMMAND permission. $PERMISSION_HINT")
            return out
        }
        val checks = JSONObject()
        for (rawLine in stdout.lineSequence()) {
            val line = rawLine.trim()
            val eq = line.indexOf('=')
            if (eq > 0 && !line.startsWith("NOVA_TERMUX_OK")) {
                checks.put(line.substring(0, eq), line.substring(eq + 1))
            }
        }
        val ready = checks.optString("java17") == "ok" &&
            checks.optString("gradlew") == "ok" &&
            checks.optString("build_apk_script") == "ok" &&
            checks.optString("keystore") == "ok" &&
            checks.optString("android_sdk") == "ok"
        val summary = StringBuilder()
        summary.append("Termux bridge working (real command executed).")
        if (checks.length() > 0) {
            val keys = checks.keys()
            val parts = ArrayList<String>()
            while (keys.hasNext()) {
                val k = keys.next()
                parts.add("$k=${checks.optString(k)}")
            }
            summary.append(" Environment: ").append(parts.joinToString(", ")).append(".")
        }
        summary.append(if (ready) " Build environment is READY." else " Build environment is NOT fully ready.")
        out.put("ok", true)
        out.put("result", summary.toString())
        out.put("checks", checks)
        out.put("ready_for_build", ready)
        return out
    }

    private fun normalizeRun(job: Job, raw: JSONObject): JSONObject {
        if (!raw.optBoolean("ok")) return transportError(raw, job)
        val exitCode = raw.optInt("exit_code", -1)
        val stdout = raw.optString("stdout", "")
        val stderr = raw.optString("stderr", "")
        val duration = ((job.finishedAt ?: System.currentTimeMillis()) - job.startedAt).coerceAtLeast(0)
        val out = JSONObject()
            .put("job_id", job.id)
            .put("exit_code", exitCode)
            .put("duration_ms", duration)
            .put("stdout", clip(stdout, 12000))
            .put("stderr", clip(stderr, 6000))
        if (stdout.length > 12000) out.put("stdout_truncated", true)
        if (stderr.length > 6000) out.put("stderr_truncated", true)
        val shownOut = clip(stdout.trim(), 6000)
        val shownErr = clip(stderr.trim(), 3000)
        if (exitCode == 0) {
            out.put("ok", true)
            out.put(
                "result",
                "Command exited 0 in ${duration}ms." +
                    (if (shownOut.isNotEmpty()) "\nstdout:\n$shownOut" else "") +
                    (if (shownErr.isNotEmpty()) "\nstderr:\n$shownErr" else "")
            )
        } else {
            out.put("ok", false)
            out.put(
                "error",
                "Command failed with exit code $exitCode in ${duration}ms." +
                    (if (shownErr.isNotEmpty()) "\nstderr:\n$shownErr" else "") +
                    (if (shownOut.isNotEmpty()) "\nstdout:\n$shownOut" else "")
            )
        }
        return out
    }

    private fun normalizeBuild(job: Job, raw: JSONObject): JSONObject {
        if (!raw.optBoolean("ok")) return transportError(raw, job)
        val stdout = raw.optString("stdout", "")
        val exitCode = raw.optInt("exit_code", -1)
        val m = parseMarkers(stdout)
        val status = m["NOVA_BUILD_STATUS"].orEmpty()
        val stage = m["NOVA_BUILD_STAGE"].orEmpty()
        val apk = m["NOVA_BUILD_APK"].orEmpty()
        val sha = m["NOVA_BUILD_APK_SHA256"].orEmpty()
        val out = JSONObject()
            .put("job_id", job.id)
            .put("task", m["NOVA_BUILD_TASK"].orEmpty().ifEmpty { "assembleRelease" })
            .put("exit_code", exitCode)
            .put("build_status", status.ifEmpty { "UNKNOWN" })
        if (stage.isNotEmpty()) out.put("stage", stage)
        m["NOVA_BUILD_LOG"]?.takeIf { it.isNotEmpty() }?.let { out.put("log_path", it) }
        m["NOVA_BUILD_SECONDS"]?.toIntOrNull()?.let { out.put("duration_seconds", it) }
        if (exitCode == 0 && status == "OK" && apk.isNotEmpty() && sha.isNotEmpty()) {
            m["NOVA_BUILD_PACKAGE"]?.takeIf { it.isNotEmpty() }?.let { out.put("package", it) }
            m["NOVA_BUILD_VERSION_NAME"]?.takeIf { it.isNotEmpty() }?.let { out.put("version_name", it) }
            m["NOVA_BUILD_VERSION_CODE"]?.takeIf { it.isNotEmpty() }?.let { out.put("version_code", it) }
            m["NOVA_BUILD_APK_BUILT"]?.takeIf { it.isNotEmpty() }?.let { out.put("apk_built_path", it) }
            m["NOVA_BUILD_APK_SIZE"]?.toLongOrNull()?.let { out.put("apk_size_bytes", it) }
            m["NOVA_BUILD_FINISHED_AT"]?.takeIf { it.isNotEmpty() }?.let { out.put("finished_at", it) }
            out.put("ok", true)
            out.put("apk_path", apk)
            out.put("apk_sha256", sha)
            out.put(
                "result",
                "REAL APK BUILD SUCCEEDED. task=${out.optString("task")}, " +
                    "version=${out.optString("version_name", "?")} (${out.optString("version_code", "?")}), " +
                    "package=${out.optString("package", "com.nova.live")}, apk=${apk}, " +
                    "size_bytes=${out.optLong("apk_size_bytes", -1)}, sha256=$sha, " +
                    "duration_seconds=${out.optInt("duration_seconds", -1)}, gradle_log=${out.optString("log_path")}. " +
                    "Verified: fresh Gradle APK, apksigner verified, package/version match build.gradle."
            )
        } else {
            out.put("ok", false)
            val err = m["NOVA_BUILD_ERROR"].orEmpty().ifEmpty {
                "APK build failed (gradle exit=$exitCode" + (if (stage.isNotEmpty()) ", stage=$stage" else "") + ")"
            }
            out.put("error", err)
            val tail = clip(stdout.trim(), 3500)
            if (tail.isNotEmpty()) out.put("output_tail", tail)
        }
        return out
    }

    private fun normalizeOpencode(job: Job, raw: JSONObject): JSONObject {
        if (!raw.optBoolean("ok")) return transportError(raw, job)
        val stdout = stripAnsi(raw.optString("stdout", ""))
        val stderr = stripAnsi(raw.optString("stderr", ""))
        val exitCode = raw.optInt("exit_code", -1)
        val texts = ArrayList<String>()
        var sessionId = ""
        var cost = 0.0
        var tokens = 0L
        var toolEvents = 0
        var errorEvent = ""
        for (rawLine in stdout.lineSequence()) {
            val line = rawLine.trim()
            if (!line.startsWith("{")) continue
            val ev = try {
                JSONObject(line)
            } catch (_: Throwable) {
                continue
            }
            val type = ev.optString("type")
            val part = ev.optJSONObject("part")
            if (sessionId.isEmpty()) {
                sessionId = ev.optString("sessionID").ifEmpty { part?.optString("sessionID").orEmpty() }
            }
            when (type) {
                "text" -> {
                    val t = part?.optString("text").orEmpty()
                    if (t.isNotBlank()) texts.add(t.trim())
                }
                "tool" -> toolEvents++
                "step_finish" -> {
                    val tk = part?.optJSONObject("tokens")
                    if (tk != null) tokens += tk.optLong("total", 0L)
                    cost += part?.optDouble("cost", 0.0) ?: 0.0
                }
                "error" -> {
                    val msg = part?.optString("error").orEmpty()
                        .ifEmpty { ev.optString("error") }
                        .ifEmpty { part?.optString("message").orEmpty() }
                    if (msg.isNotBlank()) errorEvent = msg
                }
            }
        }
        val answer = texts.joinToString("\n\n").trim()
        val duration = ((job.finishedAt ?: System.currentTimeMillis()) - job.startedAt).coerceAtLeast(0)
        val out = JSONObject()
            .put("job_id", job.id)
            .put("kind", "opencode")
            .put("completed", true)
            .put("exit_code", exitCode)
            .put("duration_ms", duration)
            .put("tokens", tokens)
            .put("cost_usd", cost)
        if (sessionId.isNotEmpty()) out.put("session_id", sessionId)
        if (toolEvents > 0) out.put("tool_events", toolEvents)
        val cleanStderr = clip(stderr.trim(), 2000)
        val cleanStdout = clip(stdout.trim(), 2500)
        if (exitCode == 0 && errorEvent.isEmpty() && answer.isNotEmpty()) {
            out.put("ok", true)
            out.put("result", buildString {
                append("OpenCode task complete in ").append(duration / 1000).append("s")
                if (sessionId.isNotEmpty()) append(" (session_id=").append(sessionId).append(")")
                append("; tokens=").append(tokens).append(", cost=$").append(cost).append(".\n\n")
                append(clip(answer, 6000))
            })
        } else if (exitCode == 0 && errorEvent.isEmpty() && answer.isEmpty()) {
            out.put("ok", false)
            out.put(
                "error",
                "OpenCode exited 0 lekin koi final text output nahi mila. " +
                    (if (cleanStderr.isNotEmpty()) "stderr: $cleanStderr" else "stdout tail: $cleanStdout")
            )
        } else {
            out.put("ok", false)
            out.put("error", buildString {
                append("OpenCode failed (exit=").append(exitCode).append(", ").append(duration / 1000).append("s). ")
                if (errorEvent.isNotEmpty()) append(errorEvent).append(' ')
                if (cleanStderr.isNotEmpty()) append("stderr: ").append(cleanStderr)
                if (cleanStdout.isNotEmpty()) append(" stdout: ").append(cleanStdout)
            }.trim())
        }
        return out
    }

    private fun start(
        ctx: Context,
        kind: String,
        label: String,
        command: String,
        workdir: String,
        shownCommand: String
    ): Pair<Job?, JSONObject?> {
        val app = ctx.applicationContext
        if (!isInstalled(app)) return null to notInstalledError()
        if (!hasPermission(app)) return null to permissionError()

        val id = nextId.incrementAndGet()
        val job = Job(id, kind, label.take(120), shownCommand.take(300), System.currentTimeMillis())
        jobs[id] = job
        synchronized(order) {
            order.addLast(id)
            if (order.size > 40) {
                val it = order.iterator()
                while (it.hasNext() && order.size > 30) {
                    val oldId = it.next()
                    val old = jobs[oldId]
                    if (old == null || old.latch.count == 0L) {
                        jobs.remove(oldId)
                        it.remove()
                    }
                }
            }
        }

        val resultIntent = Intent(app, TermuxResultReceiver::class.java).apply {
            action = ACTION_RESULT
            putExtra(EXTRA_RESULT_JOB_ID, id)
        }
        var pFlags = PendingIntent.FLAG_ONE_SHOT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            pFlags = pFlags or PendingIntent.FLAG_MUTABLE
        }
        val pendingIntent = PendingIntent.getBroadcast(app, id, resultIntent, pFlags)

        val intent = Intent().apply {
            setClassName(TERMUX_PKG, RUN_COMMAND_SERVICE)
            action = ACTION_RUN_COMMAND
            putExtra(EXTRA_COMMAND_PATH, TERMUX_BASH)
            putExtra(EXTRA_ARGUMENTS, arrayOf("-c", command))
            putExtra(EXTRA_WORKDIR, workdir)
            putExtra(EXTRA_BACKGROUND, true)
            putExtra(EXTRA_SESSION_ACTION, "0")
            putExtra(EXTRA_COMMAND_LABEL, "Nova: $label")
            putExtra(EXTRA_PENDING_INTENT, pendingIntent)
        }

        return try {
            try {
                app.startService(intent)
            } catch (e: IllegalStateException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    app.startForegroundService(intent)
                } else {
                    throw e
                }
            }
            job to null
        } catch (t: Throwable) {
            jobs.remove(id)
            val msg = "${t.javaClass.simpleName}: ${t.message ?: "unknown"}"
            val err = JSONObject()
                .put("ok", false)
                .put("error", "Termux ko command nahi bheji ja saki. $msg")
            if (msg.contains("ermission", ignoreCase = true)) {
                err.put("needs_termux_permission", true)
                err.put("hint", PERMISSION_HINT)
            } else {
                err.put("hint", "Check Termux installed hai, Termux app ko ek baar open karke running rakho, aur allow-external-apps=true set hai. $PERMISSION_HINT")
            }
            null to err
        }
    }

    private fun await(job: Job, timeoutMs: Long): JSONObject? {
        return try {
            if (!job.latch.await(timeoutMs, TimeUnit.MILLISECONDS)) null else job.parsed
        } catch (_: InterruptedException) {
            null
        }
    }

    fun check(ctx: Context): JSONObject {
        val command = listOf(
            "echo NOVA_TERMUX_OK",
            "echo \"whoami=\$(id -un 2>/dev/null || echo unknown)\"",
            "echo \"pwd=\$(pwd)\"",
            "echo \"java17=\$([ -x /data/data/com.termux/files/usr/lib/jvm/java-17-openjdk/bin/java ] && echo ok || echo missing)\"",
            "echo \"gradlew=\$([ -f /data/data/com.termux/files/home/nova/gradlew ] && echo ok || echo missing)\"",
            "echo \"build_apk_script=\$([ -f /data/data/com.termux/files/home/nova/build-apk.sh ] && echo ok || echo missing)\"",
            "echo \"keystore=\$([ -f /data/data/com.termux/files/home/nova/nova-release.keystore ] && echo ok || echo missing)\"",
            "echo \"android_sdk=\$([ -d /data/data/com.termux/files/home/android-sdk/platforms/android-35 ] && echo ok || echo missing)\""
        ).joinToString("\n")
        val (job, err) = start(ctx, "check", "Termux bridge check", command, TERMUX_HOME, "termux_check")
        if (job == null) return err ?: fail("Termux check start nahi ho saka")
        val finished = await(job, CHECK_WAIT_MS)
        return finished ?: JSONObject()
            .put("ok", false)
            .put("job_id", job.id)
            .put("error", "Termux ne 25s me jawab nahi diya. Termux app open karke running rakho, battery optimization se Nova/Termux ko unrestrict karo, allow-external-apps=true set karo aur Termux 0.109+ hona chahiye. $PERMISSION_HINT")
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val command = args.optString("command").trim()
        if (command.isEmpty()) return fail("command is required")
        val workdir = args.optString("workdir").trim().ifEmpty { TERMUX_HOME }
        val timeoutSec = args.optInt("timeout_seconds", 120).coerceIn(5, 900)
        val label = args.optString("label").trim().ifEmpty { "Termux command" }.take(80)
        val (job, err) = start(ctx, "run", label, command, workdir, command.replace(Regex("\\s+"), " ").trim())
        if (job == null) return err ?: fail("Termux command start nahi ho saki")
        val finished = await(job, timeoutSec * 1000L + 5000L)
        if (finished != null) return finished
        return JSONObject()
            .put("ok", true)
            .put("pending", true)
            .put("completed", false)
            .put("job_id", job.id)
            .put("result", "Command abhi chal raha hai (job_id=${job.id}, ${timeoutSec}s tak result nahi aaya). Abhi success mat bolo; termux_job action=status job_id=${job.id} se status poochho.")
    }

    fun buildApk(ctx: Context, args: JSONObject): JSONObject {
        val task = args.optString("task").trim().ifEmpty { "assembleRelease" }
        if (task != "assembleRelease" && task != "assembleDebug") {
            return fail("task must be assembleRelease or assembleDebug")
        }
        val command = "SCRIPT=\"$BUILD_SCRIPT\"; " +
            "if [ ! -f \"\$SCRIPT\" ]; then echo NOVA_BUILD_STATUS=FAILED; " +
            "echo NOVA_BUILD_ERROR=build-apk.sh\\ not\\ found\\ in\\ Termux\\ at\\ $BUILD_SCRIPT; exit 9; fi; " +
            "exec $TERMUX_BASH \"\$SCRIPT\" $task"
        val (job, err) = start(
            ctx,
            "build",
            "Build Nova APK ($task)",
            command,
            TERMUX_HOME,
            "build-apk.sh $task"
        )
        if (job == null) return err ?: fail("APK build start nahi ho saki")
        val finished = await(job, BUILD_WAIT_MS)
        if (finished != null) return finished
        return JSONObject()
            .put("ok", true)
            .put("pending", true)
            .put("completed", false)
            .put("job_id", job.id)
            .put("result", "APK build still chal raha hai (job_id=${job.id}, 15 min tak finish nahi hua). Abhi success mat bolo. termux_job action=status job_id=${job.id} se status poochho; finished hone par wahi real apk_path, size aur sha256 milega.")
    }

    fun opencode(ctx: Context, args: JSONObject): JSONObject {
        val app = ctx.applicationContext
        val task = args.optString("task").trim().ifEmpty { args.optString("goal").trim() }
        if (task.isEmpty()) return fail("task is required")
        val home = TERMUX_HOME.trimEnd('/')
        val rawDir = args.optString("workdir").trim().trimEnd('/')
        val workdir = if (rawDir.isEmpty()) "$home/nova" else rawDir
        if (workdir != home && !workdir.startsWith("$home/")) {
            return fail("workdir Termux home ke andar hona chahiye (e.g. $home/nova)")
        }
        if (workdir.contains("..")) return fail("workdir me .. allowed nahi hai")
        val model = args.optString("model").trim().ifEmpty { Prefs.opencodeModel(app) }
        val sessionId = args.optString("session_id").trim()
        val command = buildString {
            append("export HOME=").append(shq(TERMUX_HOME))
            append(" PREFIX=").append(shq(TERMUX_PREFIX))
            append(" TMPDIR=").append(shq(TERMUX_PREFIX + "/tmp"))
            append(" PATH=").append(shq(TERMUX_BIN)).append(":\$PATH; ")
            append("if [ ! -x ").append(shq(OPENCODE_BIN)).append(" ]; then echo ").append(shq("opencode CLI nahi mila: " + OPENCODE_BIN)).append(" >&2; exit 10; fi; ")
            append("if [ ! -d ").append(shq(workdir)).append(" ]; then echo ").append(shq("workdir not found: " + workdir)).append(" >&2; exit 11; fi; ")
            append("cd ").append(shq(workdir)).append(" && exec ").append(shq(OPENCODE_BIN))
            append(" run --auto --format json -m ").append(shq(model))
            if (sessionId.isNotEmpty()) append(" -s ").append(shq(sessionId))
            append(" ").append(shq(task))
        }
        val label = "OpenCode: " + task.replace(Regex("\\s+"), " ").take(70)
        val (job, err) = start(app, "opencode", label, command, workdir, "opencode run -m $model")
        if (job == null) return err ?: fail("OpenCode start nahi ho saka")
        val finished = await(job, OPENCODE_WAIT_MS)
        if (finished != null) return finished
        return JSONObject()
            .put("ok", true)
            .put("pending", true)
            .put("completed", false)
            .put("job_id", job.id)
            .put("model", model)
            .put(
                "result",
                "OpenCode abhi kaam kar raha hai (job_id=${job.id}; 8 min me finish nahi hua). Abhi success mat bolo. " +
                    "termux_job action=status job_id=${job.id} wait_seconds=60 se poll karo; opencode long coding tasks me 10-20 min le sakta hai. " +
                    "Finish hone par real output aur session_id milega; us session_id se follow-up kar sakte ho."
            )
    }

    fun jobStatus(args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "status" }
        if (action == "list") {
            val snapshot = synchronized(order) { order.toList() }
            if (snapshot.isEmpty()) return ok("Abhi koi Termux job nahi hai.")
            val list = JSONArray()
            val sb = StringBuilder("Termux jobs (newest first):")
            for (jid in snapshot.asReversed().take(15)) {
                val job = jobs[jid] ?: continue
                val done = job.latch.count == 0L
                val item = JSONObject()
                    .put("job_id", job.id)
                    .put("kind", job.kind)
                    .put("label", job.label)
                    .put("status", if (done) "finished" else "running")
                val parsed = job.parsed
                if (done && parsed != null) {
                    item.put("ok", parsed.optBoolean("ok"))
                    if (job.kind == "build") {
                        item.put("apk_path", parsed.optString("apk_path", ""))
                        item.put("version_name", parsed.optString("version_name", ""))
                        item.put("build_status", parsed.optString("build_status", ""))
                    }
                }
                list.put(item)
                sb.append("\n- #").append(job.id).append(" ").append(job.kind).append(" (")
                    .append(if (done) "finished" else "running").append("): ")
                    .append(job.label.take(70))
            }
            return JSONObject()
                .put("ok", true)
                .put("result", sb.toString())
                .put("jobs", list)
        }
        var id = args.optInt("job_id", 0)
        if (id <= 0) {
            id = synchronized(order) { order.lastOrNull() ?: 0 }
        }
        val job = jobs[id]
            ?: return fail("Job $id nahi mila. termux_job action=list se jobs dekho.")
        if (job.latch.count > 0L) {
            val waitSec = args.optInt("wait_seconds", 0).coerceIn(0, 120)
            if (waitSec > 0) {
                await(job, waitSec * 1000L)
            }
        }
        if (job.latch.count > 0L) {
            val elapsed = System.currentTimeMillis() - job.startedAt
            return JSONObject()
                .put("ok", true)
                .put("pending", true)
                .put("completed", false)
                .put("job_id", job.id)
                .put("kind", job.kind)
                .put("label", job.label)
                .put("elapsed_ms", elapsed)
                .put("result", "Job #${job.id} (${job.kind}) abhi bhi chal raha hai (${elapsed / 1000}s). Abhi success mat bolo; thodi der baad phir poochho.")
        }
        val parsed = job.parsed
        val out = if (parsed != null) JSONObject(parsed.toString()) else JSONObject().put("ok", false).put("error", "Job finished without result")
        out.put("job_id", job.id)
        out.put("kind", job.kind)
        out.put("completed", true)
        return out
    }
}

class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val jobId = intent.getIntExtra(TermuxTool.EXTRA_RESULT_JOB_ID, -1)
        if (jobId <= 0) return
        val bundle = try {
            intent.getBundleExtra("result") ?: intent.extras
        } catch (_: Throwable) {
            null
        }
        TermuxTool.deliver(jobId, bundle)
    }
}
