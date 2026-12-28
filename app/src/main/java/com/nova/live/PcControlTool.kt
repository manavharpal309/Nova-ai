package com.nova.live

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.Locale

object PcControlTool {

    private const val TERMUX_HOME = "/data/data/com.termux/files/home"

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun shq(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun needsConfig(): JSONObject =
        JSONObject().put("ok", false)
            .put("needs_pc_config", true)
            .put("error", "PC Control set nahi hai. Nova Settings > Connectors & Sync > PC Control me PC ka host/IP, username aur port (default 22) save karo.")

    private fun expandLocal(raw: String): String {
        val t = raw.trim()
        return when {
            t.isEmpty() -> TERMUX_HOME
            t == "~" -> TERMUX_HOME
            t.startsWith("~/") -> TERMUX_HOME + "/" + t.removePrefix("~/")
            t.startsWith("/") -> t
            else -> "/sdcard/" + t
        }
    }

    private fun sshCall(host: String, user: String, port: Int, pass: String, remote: String): String {
        val target = shq("$user@$host")
        val script = "export PATH=/data/data/com.termux/files/usr/bin:\$PATH; $remote"
        val opts = "-p $port -o StrictHostKeyChecking=accept-new -o ConnectTimeout=12 -o ServerAliveInterval=15 " +
            (if (pass.isNotEmpty()) "" else "-o BatchMode=yes")
        return if (pass.isNotEmpty()) {
            "if command -v sshpass >/dev/null 2>&1; then SSHPASS=${shq(pass)} sshpass -e ssh $opts $target " +
                "bash -lc ${shq(script)}; else echo NOVA_SSHPASS_MISSING >&2; exit 97; fi"
        } else {
            "ssh $opts $target bash -lc ${shq(script)}"
        }
    }

    private fun scpCall(port: Int, pass: String, recursive: Boolean, src: String, dst: String): String {
        val opts = "-P $port -o StrictHostKeyChecking=accept-new -o ConnectTimeout=12 " +
            (if (recursive) "-r " else "") +
            (if (pass.isNotEmpty()) "" else "-o BatchMode=yes ")
        return if (pass.isNotEmpty()) {
            "if command -v sshpass >/dev/null 2>&1; then SSHPASS=${shq(pass)} sshpass -e scp $opts ${shq(src)} ${shq(dst)}; " +
                "else echo NOVA_SSHPASS_MISSING >&2; exit 97; fi"
        } else {
            "scp $opts ${shq(src)} ${shq(dst)}"
        }
    }

    private fun finish(res: JSONObject): JSONObject {
        if (res.optBoolean("ok")) return res
        val code = res.optInt("exit_code", -1)
        if (code == 97 || res.optString("stderr").contains("NOVA_SSHPASS_MISSING")) {
            return fail("SSH password auth ke liye Termux me 'pkg install sshpass' chalao, ya PC par SSH key setup karo (Termux me ssh-keygen, phir public key PC ke ~/.ssh/authorized_keys me daalo).")
        }
        if (code == 255) {
            val old = res.optString("error")
            res.put(
                "error",
                old + "\nSSH connect nahi hua. Host/IP, port, username aur same Wi-Fi check karo. " +
                    "Password auth ke liye Termux me sshpass chahiye; warna PC par SSH key setup karo."
            )
        }
        return res
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "status" }
        if (!TermuxTool.isInstalled(ctx)) {
            return fail("PC Control ke liye Termux app (com.termux) installed hona chahiye.")
        }
        if (!TermuxTool.hasPermission(ctx)) {
            return JSONObject().put("ok", false)
                .put("needs_termux_permission", true)
                .put("error", "PC Control Termux ka SSH/SCP/ADB use karta hai. Nova ko Settings > Apps > Nova > Permissions > Additional permissions me 'Run commands in Termux environment' allow karo, phir dobara try karo.")
        }
        val host = Prefs.pcHost(ctx)
        val user = Prefs.pcUser(ctx)
        val port = Prefs.pcPort(ctx)
        val pass = Prefs.pcPassword(ctx)
        val timeout = args.optInt("timeout_seconds", 60).coerceIn(10, 300)

        return try {
            when (action) {
                "adb_devices", "adb_list" -> termux(
                    ctx,
                    "export PATH=/data/data/com.termux/files/usr/bin:\$PATH; adb devices -l",
                    30
                )
                "adb_connect", "adb" -> {
                    val address = args.optString("address").trim().ifEmpty { args.optString("target").trim() }
                    if (address.isEmpty()) return fail("address is required, for example 192.168.1.20:5555")
                    termux(
                        ctx,
                        "export PATH=/data/data/com.termux/files/usr/bin:\$PATH; adb connect ${shq(address)} && adb devices -l",
                        40
                    )
                }
                "status" -> {
                    if (host.isEmpty() || user.isEmpty()) return needsConfig()
                    val cmd = sshCall(host, user, port, pass, "echo NOVA_PC_OK; hostname; uname -s")
                    finish(termux(ctx, cmd, 30))
                }
                "exec", "run", "shell" -> {
                    val command = args.optString("command").trim()
                    if (command.isEmpty()) return fail("command is required")
                    if (host.isEmpty() || user.isEmpty()) return needsConfig()
                    finish(termux(ctx, sshCall(host, user, port, pass, command), timeout))
                }
                "push", "upload" -> {
                    val sourceRaw = args.optString("source").trim().ifEmpty { args.optString("local").trim() }
                    val dest = args.optString("dest").trim().ifEmpty { args.optString("remote").trim() }.ifEmpty { "~/" }
                    if (sourceRaw.isEmpty()) return fail("source (phone file path) is required")
                    if (host.isEmpty() || user.isEmpty()) return needsConfig()
                    val source = expandLocal(sourceRaw)
                    if (!File(source).exists()) return fail("Phone par file nahi mili: $source")
                    val remoteTarget = "$user@$host:$dest"
                    finish(termux(ctx, scpCall(port, pass, args.optBoolean("recursive", false) || File(source).isDirectory, source, remoteTarget), timeout))
                }
                "pull", "download" -> {
                    val source = args.optString("source").trim().ifEmpty { args.optString("remote").trim() }
                    val destRaw = args.optString("dest").trim().ifEmpty { args.optString("local").trim() }.ifEmpty { "/sdcard/Download" }
                    if (source.isEmpty()) return fail("source (PC file path) is required")
                    if (host.isEmpty() || user.isEmpty()) return needsConfig()
                    val dest = expandLocal(destRaw)
                    val remoteSource = "$user@$host:$source"
                    finish(termux(ctx, scpCall(port, pass, args.optBoolean("recursive", false), remoteSource, dest), timeout))
                }
                else -> fail("action must be exec, push, pull, adb_connect, adb_devices or status")
            }
        } catch (t: Throwable) {
            fail("PC control failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun termux(ctx: Context, command: String, timeoutSec: Int): JSONObject {
        val args = JSONObject()
            .put("command", command)
            .put("timeout_seconds", timeoutSec)
            .put("label", "PC Control")
        return TermuxTool.run(ctx, args)
    }
}
