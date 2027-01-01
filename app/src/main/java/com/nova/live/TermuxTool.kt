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
    private const val OPENCODE_LIVE_SCRIPT = TERMUX_HOME + "/.nova/opencode_live.py"
    private const val OPENCODE_RUN_SCRIPT = TERMUX_HOME + "/.nova/opencode_run.py"
    private const val OPENCODE_POLL_MS = 1200L
    private const val JOBS_DIR = TERMUX_HOME + "/.nova/jobs"
    private const val SETSID_BIN = TERMUX_BIN + "/setsid"
    private const val TAIL_BIN = TERMUX_BIN + "/tail"

    private const val BUILD_WAIT_MS = 900_000L
    private const val CHECK_WAIT_MS = 25_000L
    private const val OPENCODE_WAIT_MS = 480_000L
    private const val QUICK_WAIT_MS = 20_000L
    private const val MAX_JOBS_KEPT = 30
    private const val LOG_TAIL_DEFAULT = 200

    private const val OPENCODE_LIVE_PY = """import base64, json, os, sys

def one_line(s, n):
    s = " ".join(str(s).split())
    return s if len(s) <= n else s[: n - 1] + "…"

def main():
    log_path = sys.argv[1]
    err_path = sys.argv[2]
    state_path = sys.argv[3]
    st = {
        "off": 0, "carry": "", "steps": 0, "tools": 0, "errors": 0,
        "tokens": 0, "cost": 0.0, "session": "", "status": "Soch rahi hai…",
        "file": "", "last_error": "", "answer": "", "texts": [],
        "events": [], "err_pending": False, "last_marker": ""
    }
    try:
        if os.path.isfile(state_path):
            with open(state_path, "r", encoding="utf-8") as f:
                loaded = json.load(f)
            if isinstance(loaded, dict):
                st.update(loaded)
    except Exception:
        pass
    events = list(st.get("events") or [])
    texts = list(st.get("texts") or [])

    def emit(kind, text, limit=220):
        if kind == "code":
            t = str(text)[:1200]
        else:
            t = one_line(text, limit)
        events.append({"k": kind, "t": t})
        if len(events) > 60:
            del events[: len(events) - 60]

    carry = b""
    try:
        raw_carry = st.get("carry") or ""
        if raw_carry:
            carry = base64.b64decode(raw_carry.encode("ascii"))
    except Exception:
        carry = b""
    off = int(st.get("off") or 0)
    lines = []
    if os.path.isfile(log_path):
        try:
            size = os.path.getsize(log_path)
            if size < off:
                off = 0
                carry = b""
            with open(log_path, "rb") as f:
                f.seek(off)
                data = f.read(524288)
            if data:
                off += len(data)
                buf = carry + data
                idx = buf.rfind(b"\n")
                if idx >= 0:
                    lines = buf[: idx + 1].decode("utf-8", "replace").splitlines()
                    carry = buf[idx + 1 :]
                else:
                    carry = buf
        except Exception:
            pass
    st["off"] = off
    st["carry"] = base64.b64encode(carry).decode("ascii") if carry else ""

    for raw in lines:
        raw = raw.strip()
        if not raw.startswith("{"):
            continue
        try:
            ev = json.loads(raw)
        except Exception:
            continue
        t = ev.get("type") or ""
        part = ev.get("part") or {}
        sid_now = ev.get("sessionID") or part.get("sessionID") or ""
        if sid_now:
            st["session"] = sid_now
        if t == "step_start":
            st["steps"] = int(st.get("steps") or 0) + 1
            if int(st.get("steps") or 0) > 1:
                st["status"] = "Soch rahi hai…"
        elif t == "text":
            txt = (part.get("text") or "").strip()
            if txt:
                texts.append(txt)
                if len(texts) > 12:
                    del texts[:-12]
                emit("text", txt, 500)
                st["status"] = "Jawab likh rahi hai…"
        elif t == "tool_use":
            tool = part.get("tool") or ""
            state = part.get("state") or {}
            stat = state.get("status") or ""
            inp = state.get("input") or {}
            meta = state.get("metadata") or {}
            title = state.get("title") or ""
            out = state.get("output") or ""
            st["tools"] = int(st.get("tools") or 0) + 1
            err_now = False
            if tool in ("read", "write", "edit"):
                fp = inp.get("filePath") or title or ""
                if fp:
                    st["file"] = os.path.basename(str(fp))
            if tool == "bash":
                cmd = str(inp.get("command") or title or "")
                emit("cmd", "> " + one_line(cmd, 160))
                st["status"] = "Command chal raha hai: " + one_line(cmd, 80)
                exit_code = meta.get("exit", meta.get("exitCode"))
                if stat == "error" or (isinstance(exit_code, int) and exit_code != 0):
                    err_now = True
                    out_txt = one_line(out, 180) if out else ("exit " + str(exit_code))
                    emit("error", "Command fail: " + out_txt, 240)
                    st["last_error"] = out_txt
                    st["status"] = "Error aaya — fix kar rahi hai…"
            elif tool == "edit":
                name = os.path.basename(str(inp.get("filePath") or title or "file"))
                fd = meta.get("filediff") or {}
                adds, dels = fd.get("additions"), fd.get("deletions")
                tag = ""
                if isinstance(adds, int) or isinstance(dels, int):
                    tag = " (+{} −{})".format(adds or 0, dels or 0)
                emit("edit", "Edit " + name + tag)
                diff = meta.get("diff") or fd.get("patch") or ""
                shown = []
                for ln in str(diff).splitlines():
                    if ln.startswith(("+++", "---", "Index:", "===")):
                        continue
                    if ln.startswith(("+", "-", "@@")):
                        shown.append(ln[:180])
                    if len(shown) >= 8:
                        break
                if shown:
                    emit("code", "\n".join(shown))
                st["status"] = "Code edit kiya: " + name
                if stat == "error":
                    err_now = True
                    msg = one_line(out or "edit failed", 180)
                    emit("error", "Edit fail: " + msg, 240)
                    st["last_error"] = msg
                    st["status"] = "Error aaya — fix kar rahi hai…"
            elif tool == "write":
                name = os.path.basename(str(inp.get("filePath") or title or "file"))
                content = str(inp.get("content") or "")
                nlines = content.count("\n") + 1 if content else 0
                emit("write", "Write " + name + (" ({} lines)".format(nlines) if nlines else ""))
                preview = ["+ " + ln[:180] for ln in content.splitlines()[:6]]
                if preview:
                    emit("code", "\n".join(preview))
                st["status"] = "File likh rahi hai: " + name
                if stat == "error":
                    err_now = True
                    msg = one_line(out or "write failed", 180)
                    emit("error", "Write fail: " + msg, 240)
                    st["last_error"] = msg
                    st["status"] = "Error aaya — fix kar rahi hai…"
            elif tool == "read":
                name = os.path.basename(str(inp.get("filePath") or title or "file"))
                emit("read", "Read " + name)
                st["status"] = "File padh rahi hai: " + name
            elif tool in ("glob", "grep", "list", "codesearch", "code_search"):
                what = inp.get("pattern") or title or tool
                emit("search", tool + ": " + one_line(what, 120))
                st["status"] = "Search kar rahi hai…"
            elif tool in ("todowrite", "todo", "task", "plan"):
                emit("plan", one_line(title or tool, 160))
                st["status"] = "Plan bana rahi hai…"
            elif tool in ("webfetch", "websearch", "fetch"):
                what = inp.get("url") or inp.get("query") or title or ""
                emit("web", tool + ": " + one_line(what, 140))
                st["status"] = "Web check kar rahi hai…"
            else:
                emit("tool", tool + (": " + title if title else ""), 160)
                st["status"] = (tool or "Tool") + " chala raha hai…"
            if stat == "error" and not err_now:
                err_now = True
                msg = one_line(out or (tool + " failed"), 180)
                emit("error", tool + " fail: " + msg, 240)
                st["last_error"] = msg
                st["status"] = "Error aaya — fix kar rahi hai…"
            if err_now:
                st["errors"] = int(st.get("errors") or 0) + 1
                st["err_pending"] = True
            elif tool in ("bash", "edit", "write") and st.get("err_pending"):
                if tool == "bash":
                    target = one_line(inp.get("command") or title or "command", 100)
                else:
                    target = os.path.basename(str(inp.get("filePath") or title or "file"))
                emit("fixed", "Fix ho gaya: " + target, 160)
                st["err_pending"] = False
                st["status"] = "Fix ho gaya ✓"
        elif t == "step_finish":
            tk = part.get("tokens") or {}
            try:
                st["tokens"] = int(st.get("tokens") or 0) + int(tk.get("total") or 0)
            except Exception:
                pass
            try:
                st["cost"] = float(st.get("cost") or 0.0) + float(part.get("cost") or 0.0)
            except Exception:
                pass
        elif t == "error":
            st["errors"] = int(st.get("errors") or 0) + 1
            st["err_pending"] = True
            e = part.get("error") or ev.get("error") or part.get("message") or "Error"
            if isinstance(e, dict):
                e = e.get("message") or e.get("name") or json.dumps(e)
            msg = one_line(e, 200)
            emit("error", "Error: " + msg, 240)
            st["last_error"] = msg
            st["status"] = "Error aaya — fix kar rahi hai…"
        elif t == "reasoning":
            st["status"] = "Soch rahi hai…"

    st["events"] = events
    st["texts"] = texts
    st["answer"] = "\n\n".join(texts[-4:]).strip()[-2000:]

    stderr = ""
    try:
        if os.path.isfile(err_path):
            with open(err_path, "rb") as f:
                f.seek(0, 2)
                sz = f.tell()
                f.seek(max(0, sz - 4096))
                raw = f.read().decode("utf-8", "replace")
            raw_lines = [x.strip() for x in raw.splitlines() if x.strip()]
            for line in raw_lines:
                if line.startswith("NOVA_FALLBACK="):
                    marker = line[len("NOVA_FALLBACK="):].strip()
                    if marker and marker != st.get("last_marker"):
                        st["last_marker"] = marker
                        st["errors"] = int(st.get("errors") or 0) + 1
                        emit("error", "Free limit: " + marker, 220)
                        parts = marker.split(" -> ")
                        nxt = parts[-1].strip() if len(parts) > 1 else ""
                        st["last_error"] = "Free usage limit: " + marker
                        st["status"] = ("Dusra free model try kar rahi hai: " + nxt) if nxt else "Free usage limit reached"
                elif line.startswith("NOVA_OPENCODE_ERROR="):
                    marker = line[len("NOVA_OPENCODE_ERROR="):].strip()
                    if marker and marker != st.get("last_marker"):
                        st["last_marker"] = marker
                        st["errors"] = int(st.get("errors") or 0) + 1
                        emit("error", marker, 240)
                        st["last_error"] = marker
                        st["status"] = "Fail ho gaya — error aaya"
            err_lines = [one_line(x, 200) for x in raw_lines]
            keys = ("error", "exception", "unexpected", "panic", "traceback", "fatal")
            err_lines = [x for x in err_lines if any(k in x.lower() for k in keys)]
            stderr = "\n".join(err_lines[-2:])
    except Exception:
        pass

    try:
        tmp = state_path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(st, f, ensure_ascii=False)
        os.replace(tmp, state_path)
    except Exception:
        pass

    out = {
        "exists": True,
        "steps": st.get("steps", 0),
        "tools": st.get("tools", 0),
        "errors": st.get("errors", 0),
        "tokens": st.get("tokens", 0),
        "cost": st.get("cost", 0.0),
        "session": st.get("session", ""),
        "status": st.get("status", ""),
        "file": st.get("file", ""),
        "last_error": st.get("last_error", ""),
        "answer": st.get("answer", ""),
        "stderr": stderr,
        "events": events[-40:],
    }
    js = json.dumps(out, ensure_ascii=False)
    while len(js) > 8500 and len(out["events"]) > 1:
        out["events"].pop(0)
        js = json.dumps(out, ensure_ascii=False)
    print(js)

main()
"""

    private const val OPENCODE_RUN_PY = """import os, signal, subprocess, sys, threading

QUOTA_KEYS = ("free usage limit reached", "usage limit reached", "free-limit")
OPENCODE_BIN_DEFAULT = "/data/data/com.termux/files/usr/bin/opencode"

def err_line(text):
    try:
        sys.stderr.buffer.write((str(text) + "\n").encode("utf-8", "replace"))
        sys.stderr.buffer.flush()
    except Exception:
        pass

def kill_hard(p):
    try:
        if p.poll() is None:
            os.killpg(p.pid, signal.SIGKILL)
    except Exception:
        pass

def main():
    args = sys.argv[1:]
    if len(args) < 3:
        err_line("NOVA_OPENCODE_ERROR=opencode runner args missing")
        sys.exit(2)
    requested = args[0].strip()
    session = args[1].strip()
    task = args[2]
    models = []
    for m in [requested] + args[3:]:
        m = m.strip()
        if m and m not in models:
            models.append(m)
    if not models:
        err_line("NOVA_OPENCODE_ERROR=koi opencode model select nahi hua")
        sys.exit(2)
    bin_path = os.environ.get("NOVA_OPENCODE_BIN") or OPENCODE_BIN_DEFAULT
    env = dict(os.environ)
    for idx, model in enumerate(models):
        cmd = [bin_path, "run", "--print-logs", "--log-level", "ERROR",
               "--auto", "--format", "json", "-m", model]
        if session and idx == 0:
            cmd += ["-s", session]
        cmd += ["--", task]
        try:
            proc = subprocess.Popen(cmd, env=env, stdout=subprocess.PIPE,
                                    stderr=subprocess.PIPE, start_new_session=True)
        except Exception as e:
            err_line("NOVA_OPENCODE_ERROR=opencode start fail: %s" % e)
            sys.exit(1)
        quota_hit = [False]

        def pump_out(p=proc):
            try:
                while True:
                    chunk = p.stdout.readline()
                    if not chunk:
                        break
                    sys.stdout.buffer.write(chunk)
                    sys.stdout.buffer.flush()
            except Exception:
                pass

        def pump_err(p=proc, m=model, i=idx, flag=quota_hit):
            try:
                while True:
                    raw = p.stderr.readline()
                    if not raw:
                        break
                    sys.stderr.buffer.write(raw)
                    sys.stderr.buffer.flush()
                    low = raw.decode("utf-8", "replace").lower()
                    if not flag[0] and any(k in low for k in QUOTA_KEYS):
                        flag[0] = True
                        if i + 1 < len(models):
                            err_line("NOVA_FALLBACK=%s -> %s" % (m, models[i + 1]))
                        else:
                            err_line("NOVA_OPENCODE_ERROR=Saare free models ka usage limit reach ho gaya. Thodi der baad retry karo ya OpenCode Go subscribe karo.")
                        try:
                            os.killpg(p.pid, signal.SIGTERM)
                        except Exception:
                            pass
                        timer = threading.Timer(1.5, lambda pp=p: kill_hard(pp))
                        timer.daemon = True
                        timer.start()
            except Exception:
                pass

        t_out = threading.Thread(target=pump_out)
        t_err = threading.Thread(target=pump_err)
        t_out.start()
        t_err.start()
        rc = proc.wait()
        t_out.join(timeout=2.0)
        t_err.join(timeout=2.0)
        if quota_hit[0]:
            if idx + 1 < len(models):
                continue
            sys.exit(1)
        sys.exit(rc)

main()
"""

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
        val startedAt: Long,
        val command: String = "",
        val workdir: String = TERMUX_HOME,
        val tracked: Boolean = true
    ) {
        val latch = CountDownLatch(1)
        @Volatile
        var parsed: JSONObject? = null
        @Volatile
        var finishedAt: Long? = null
        @Volatile
        var stopped: Boolean = false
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

    private fun jobOutLog(id: Int): String = "$JOBS_DIR/$id.out.log"
    private fun jobErrLog(id: Int): String = "$JOBS_DIR/$id.err.log"
    private fun jobPidFile(id: Int): String = "$JOBS_DIR/$id.pid"
    private fun jobExitFile(id: Int): String = "$JOBS_DIR/$id.exit"
    private fun jobLiveState(id: Int): String = "$JOBS_DIR/$id.live.json"

    private fun wrapCommand(id: Int, command: String): String {
        val out = shq(jobOutLog(id))
        val err = shq(jobErrLog(id))
        val pid = shq(jobPidFile(id))
        val exit = shq(jobExitFile(id))
        return "JOB_DIR=${shq(JOBS_DIR)}; mkdir -p \"\$JOB_DIR\"; " +
            "OUT=$out; ERR=$err; PIDF=$pid; EXITF=$exit; " +
            "rm -f \"\$EXITF\" \"\$OUT\" \"\$ERR\" \"\$PIDF\"; " +
            "SETSID=${shq(SETSID_BIN)}; [ -x \"\$SETSID\" ] || SETSID=setsid; " +
            "\"\$SETSID\" --wait bash -c 'echo \$\$ > \"\$0\"; exec bash -c \"\$1\"' \"\$PIDF\" ${shq(command)} >\"\$OUT\" 2>\"\$ERR\" & " +
            "CHILD=\$!; wait \"\$CHILD\"; CODE=\$?; echo \"\$CODE\" > \"\$EXITF\"; rm -f \"\$PIDF\"; cat \"\$OUT\"; cat \"\$ERR\" >&2; exit \$CODE"
    }

    private var registryLoaded = false

    private fun ensureLoaded(ctx: Context) {
        if (registryLoaded) return
        registryLoaded = true
        loadRegistry(ctx)
    }

    private fun parsedFromEntry(e: JSONObject): JSONObject {
        val id = e.optInt("id", 0)
        val kind = e.optString("kind", "run")
        val out = JSONObject()
            .put("ok", e.optBoolean("ok", false))
            .put("completed", true)
            .put("job_id", id)
            .put("kind", kind)
        val result = e.optString("result", "")
        val error = e.optString("error", "")
        if (result.isNotEmpty()) out.put("result", result)
        if (error.isNotEmpty()) out.put("error", error)
        if (e.optBoolean("stopped", false)) out.put("stopped", true)
        if (kind == "build") {
            for (k in listOf("apk_path", "version_name", "version_code", "build_status", "apk_size_bytes", "apk_sha256", "log_path")) {
                if (e.has(k)) out.put(k, e.opt(k))
            }
        }
        return out
    }

    private fun loadRegistry(ctx: Context) {
        val raw = try {
            Prefs.get(ctx).getString(Prefs.KEY_TERMUX_JOBS, "[]")
        } catch (_: Throwable) {
            "[]"
        }
        val arr = try {
            JSONArray(raw ?: "[]")
        } catch (_: Throwable) {
            JSONArray()
        }
        val restored = ArrayList<Job>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val id = e.optInt("id", 0)
            if (id <= 0 || jobs.containsKey(id)) continue
            val kind = e.optString("kind", "run")
            val job = Job(
                id,
                kind,
                e.optString("label", ""),
                e.optString("shown", ""),
                e.optLong("startedAt", 0L),
                e.optString("command", ""),
                e.optString("workdir", TERMUX_HOME).ifBlank { TERMUX_HOME },
                true
            )
            job.latch.countDown()
            job.finishedAt = e.optLong("finishedAt", 0L).takeIf { it > 0L }
            job.stopped = e.optBoolean("stopped", false)
            val parsed = parsedFromEntry(e)
            val wasRunning = e.optString("status", "finished") == "running" || job.finishedAt == null
            if (wasRunning) {
                parsed.put("ok", false)
                parsed.put("stale", true)
                parsed.put(
                    "error",
                    "Nova restart ho gaya tha; job #$id ka result link toot gaya. Logs ke liye termux_job action=logs job_id=$id, " +
                        "band karne ke liye action=stop, dobara chalane ke liye action=restart use karo."
                )
            }
            job.parsed = parsed
            jobs[id] = job
            restored.add(job)
            while (true) {
                val cur = nextId.get()
                if (id <= cur || nextId.compareAndSet(cur, id)) break
            }
        }
        if (restored.isNotEmpty()) {
            synchronized(order) {
                for (job in restored.sortedBy { it.startedAt }) {
                    if (!order.contains(job.id)) order.addLast(job.id)
                }
            }
        }
    }

    private fun persistJob(ctx: Context, job: Job) {
        if (!job.tracked) return
        try {
            val sp = Prefs.get(ctx)
            val arr = try {
                JSONArray(sp.getString(Prefs.KEY_TERMUX_JOBS, "[]") ?: "[]")
            } catch (_: Throwable) {
                JSONArray()
            }
            val entry = JSONObject()
                .put("id", job.id)
                .put("kind", job.kind)
                .put("label", job.label)
                .put("command", job.command.take(4000))
                .put("workdir", job.workdir)
                .put("shown", job.shownCommand)
                .put("startedAt", job.startedAt)
                .put("finishedAt", job.finishedAt ?: 0L)
                .put("status", if (job.latch.count == 0L) "finished" else "running")
                .put("stopped", job.stopped)
            job.parsed?.let { p ->
                entry.put("ok", p.optBoolean("ok", false))
                entry.put("result", p.optString("result", "").take(8000))
                entry.put("error", p.optString("error", "").take(4000))
                for (k in listOf("apk_path", "version_name", "version_code", "build_status", "apk_size_bytes", "apk_sha256", "log_path")) {
                    if (p.has(k)) entry.put(k, p.opt(k))
                }
            }
            val out = JSONArray()
            out.put(entry)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optInt("id", 0) == job.id) continue
                out.put(o)
                if (out.length() >= MAX_JOBS_KEPT) break
            }
            sp.edit().putString(Prefs.KEY_TERMUX_JOBS, out.toString()).apply()
        } catch (_: Throwable) {
        }
    }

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
    fun deliver(ctx: Context?, jobId: Int, resultBundle: Bundle?) {
        val job = jobs[jobId] ?: return
        if (job.latch.count == 0L) return
        val raw = parseBundle(resultBundle)
        val parsed = when (job.kind) {
            "build" -> normalizeBuild(job, raw)
            "check" -> normalizeCheck(job, raw)
            "opencode" -> normalizeOpencode(job, raw)
            else -> normalizeRun(job, raw)
        }
        job.parsed = if (job.stopped) {
            JSONObject()
                .put("ok", false)
                .put("stopped", true)
                .put("completed", true)
                .put("job_id", job.id)
                .put("kind", job.kind)
                .put("error", "Job #${job.id} ko stop kar diya gaya.")
        } else {
            parsed
        }
        job.finishedAt = System.currentTimeMillis()
        job.latch.countDown()
        if (ctx != null) persistJob(ctx, job)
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
            val sid = ev.optString("sessionID").ifEmpty { part?.optString("sessionID").orEmpty() }
            if (sid.isNotEmpty()) sessionId = sid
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
        shownCommand: String,
        track: Boolean = true,
        wrap: Boolean = true
    ): Pair<Job?, JSONObject?> {
        val app = ctx.applicationContext
        ensureLoaded(app)
        if (!isInstalled(app)) return null to notInstalledError()
        if (!hasPermission(app)) return null to permissionError()

        val id = nextId.incrementAndGet()
        val job = Job(id, kind, label.take(120), shownCommand.take(300), System.currentTimeMillis(), command, workdir, track)
        jobs[id] = job
        if (track) {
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
        }

        val launchCommand = if (wrap) wrapCommand(id, command) else command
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
            putExtra(EXTRA_ARGUMENTS, arrayOf("-c", launchCommand))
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
            if (track) persistJob(app, job)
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
        val models = OpenCodeLiveCore.fallbackModels(model, Prefs.OPENCODE_FREE_MODELS)
            .ifEmpty { listOf(Prefs.DEFAULT_OPENCODE_MODEL) }
        val primaryModel = models.first()
        val command = buildString {
            append("export HOME=").append(shq(TERMUX_HOME))
            append(" PREFIX=").append(shq(TERMUX_PREFIX))
            append(" TMPDIR=").append(shq(TERMUX_PREFIX + "/tmp"))
            append(" PATH=").append(shq(TERMUX_BIN)).append(":\$PATH; ")
            append("if [ ! -x ").append(shq(OPENCODE_BIN)).append(" ]; then echo ").append(shq("opencode CLI nahi mila: " + OPENCODE_BIN)).append(" >&2; exit 10; fi; ")
            append("if [ ! -d ").append(shq(workdir)).append(" ]; then echo ").append(shq("workdir not found: " + workdir)).append(" >&2; exit 11; fi; ")
            append("mkdir -p ").append(shq(TERMUX_HOME + "/.nova")).append("; cat > ").append(shq(OPENCODE_LIVE_SCRIPT)).append(" <<'NOVA_LIVE_PY_EOF'\n")
            append(OPENCODE_LIVE_PY)
            if (!OPENCODE_LIVE_PY.endsWith("\n")) append("\n")
            append("NOVA_LIVE_PY_EOF\n")
            append("cat > ").append(shq(OPENCODE_RUN_SCRIPT)).append(" <<'NOVA_RUN_PY_EOF'\n")
            append(OPENCODE_RUN_PY)
            if (!OPENCODE_RUN_PY.endsWith("\n")) append("\n")
            append("NOVA_RUN_PY_EOF\n")
            append("cd ").append(shq(workdir)).append(" && exec python3 ").append(shq(OPENCODE_RUN_SCRIPT))
            append(" ").append(shq(primaryModel)).append(" ").append(shq(sessionId)).append(" ").append(shq(task))
            for (m in models) append(" ").append(shq(m))
        }
        val label = "OpenCode: " + task.replace(Regex("\\s+"), " ").take(70)
        val (job, err) = start(app, "opencode", label, command, workdir, "opencode run -m $primaryModel")
        if (job == null) return err ?: fail("OpenCode start nahi ho saka")
        OpenCodeLive.start(job.id, task, primaryModel, workdir)
        startOpenCodeLivePoller(app, job)
        val finished = await(job, OPENCODE_WAIT_MS)
        if (finished != null) return finished
        return JSONObject()
            .put("ok", true)
            .put("pending", true)
            .put("completed", false)
            .put("job_id", job.id)
            .put("model", primaryModel)
            .put(
                "result",
                "OpenCode abhi kaam kar raha hai (job_id=${job.id}; 8 min me finish nahi hua). Abhi success mat bolo. " +
                    "termux_job action=status job_id=${job.id} wait_seconds=60 se poll karo; opencode long coding tasks me 10-20 min le sakta hai. " +
                    "Finish hone par real output aur session_id milega; us session_id se follow-up kar sakte ho."
            )
    }

    private fun startOpenCodeLivePoller(ctx: Context, job: Job) {
        val app = ctx.applicationContext
        Thread({
            var lastSnap: OpenCodeLiveCore.Snapshot? = null
            try {
                while (true) {
                    val finished = job.latch.count == 0L
                    val snap = pollOpenCodeLive(app, job)
                    if (snap != null) {
                        lastSnap = snap
                        OpenCodeLive.ingest(job.id, snap)
                    }
                    if (finished) break
                    if (!OpenCodeLive.isCurrent(job.id)) break
                    Thread.sleep(OPENCODE_POLL_MS)
                }
            } catch (_: InterruptedException) {
            } catch (_: Throwable) {
            }
            finishOpenCodeLive(job, lastSnap)
        }, "OpenCodeLive-${job.id}").start()
    }

    private fun pollOpenCodeLive(ctx: Context, job: Job): OpenCodeLiveCore.Snapshot? {
        val command = buildString {
            append("export HOME=").append(shq(TERMUX_HOME))
            append(" PREFIX=").append(shq(TERMUX_PREFIX))
            append(" TMPDIR=").append(shq(TERMUX_PREFIX + "/tmp"))
            append(" PATH=").append(shq(TERMUX_BIN)).append(":\$PATH; ")
            append("if [ ! -f ").append(shq(OPENCODE_LIVE_SCRIPT)).append(" ]; then exit 0; fi; ")
            append("python3 ").append(shq(OPENCODE_LIVE_SCRIPT))
            append(" ").append(shq(jobOutLog(job.id)))
            append(" ").append(shq(jobErrLog(job.id)))
            append(" ").append(shq(jobLiveState(job.id)))
        }
        val res = execQuick(ctx, command, 15_000L) ?: return null
        if (!res.optBoolean("ok", false)) return null
        return OpenCodeLiveCore.parseSnapshot(res.optString("stdout", ""))
    }

    private fun finishOpenCodeLive(job: Job, lastSnap: OpenCodeLiveCore.Snapshot?) {
        val parsed = job.parsed
        val stopped = job.stopped || parsed?.optBoolean("stopped", false) == true
        val ok = parsed?.optBoolean("ok", false) == true && !stopped
        val session = parsed?.optString("session_id", "").orEmpty().ifBlank {
            lastSnap?.sessionId.orEmpty()
        }
        val error = if (stopped) "" else parsed?.optString("error", "").orEmpty()
        val result = parsed?.optString("result", "").orEmpty()
        val answer = OpenCodeLiveCore.answerFromResult(result).ifBlank {
            lastSnap?.answer.orEmpty()
        }
        val snap = lastSnap ?: OpenCodeLiveCore.Snapshot(
            steps = parsed?.optInt("steps", 0) ?: 0,
            tools = parsed?.optInt("tool_events", 0) ?: 0,
            errors = 0,
            tokens = parsed?.optLong("tokens", 0L) ?: 0L,
            costUsd = parsed?.optDouble("cost_usd", 0.0) ?: 0.0
        )
        OpenCodeLive.finish(
            jobId = job.id,
            ok = ok,
            stopped = stopped,
            result = result,
            error = error,
            sessionId = session,
            snap = snap,
            answer = answer
        )
    }

    private fun execQuick(ctx: Context, command: String, timeoutMs: Long = QUICK_WAIT_MS): JSONObject? {
        val (job, err) = start(
            ctx,
            "quick",
            "Internal Termux job",
            command,
            TERMUX_HOME,
            "internal",
            track = false,
            wrap = false
        )
        if (job == null) return err ?: fail("Termux quick command start nahi ho saka")
        val result = await(job, timeoutMs)
        jobs.remove(job.id)
        return result ?: JSONObject().put("ok", false).put("error", "Termux ne ${timeoutMs / 1000}s me jawab nahi diya.")
    }

    private fun findJob(args: JSONObject): Pair<Job?, JSONObject?> {
        var id = args.optInt("job_id", 0)
        if (id <= 0) id = synchronized(order) { order.lastOrNull() ?: 0 }
        if (id <= 0) return null to fail("Abhi koi Termux job nahi hai. termux_job action=list se jobs dekho.")
        val job = jobs[id]
            ?: return null to fail("Job $id nahi mila. termux_job action=list se jobs dekho.")
        return job to null
    }

    private fun jobLogs(ctx: Context, job: Job, lines: Int): JSONObject {
        val tailLines = lines.coerceIn(10, 1000)
        val tail = shq(TAIL_BIN)
        val outPath = shq(jobOutLog(job.id))
        val errPath = shq(jobErrLog(job.id))
        val pidPath = shq(jobPidFile(job.id))
        val exitPath = shq(jobExitFile(job.id))
        val command = "OUT=$outPath; ERR=$errPath; PIDF=$pidPath; EXITF=$exitPath; " +
            "if [ ! -f \"\$OUT\" ] && [ ! -f \"\$ERR\" ]; then echo NOVA_JOB_NO_LOG; exit 0; fi; " +
            "echo '--- status ---'; " +
            "if [ -f \"\$PIDF\" ]; then echo \"running (pid=\$(cat \"\$PIDF\"))\"; " +
            "elif [ -f \"\$EXITF\" ]; then echo \"finished (exit=\$(cat \"\$EXITF\"))\"; " +
            "else echo 'unknown (pid/exit file nahi mila)'; fi; " +
            "echo '--- stdout (last $tailLines lines) ---'; [ -f \"\$OUT\" ] && $tail -n $tailLines \"\$OUT\"; " +
            "echo '--- stderr (last $tailLines lines) ---'; [ -f \"\$ERR\" ] && $tail -n $tailLines \"\$ERR\"; exit 0"
        val res = execQuick(ctx, command, 25_000L)
        val stdout = res?.optString("stdout", "").orEmpty()
        if (stdout.contains("NOVA_JOB_NO_LOG")) {
            val p = job.parsed
            if (p != null && !p.optBoolean("stale", false)) {
                val saved = p.optString("result", "").ifEmpty { p.optString("error", "") }
                return JSONObject()
                    .put("ok", true)
                    .put("job_id", job.id)
                    .put("kind", job.kind)
                    .put("log_path", jobOutLog(job.id))
                    .put("result", "Log file nahi mila (job purane version ka ho sakta hai). Saved result:\n" + saved.take(6000))
            }
            return fail("Job #${job.id} ka log file nahi mila (Termux me $JOBS_DIR check karo).")
        }
        if (res == null || !res.optBoolean("ok", false)) {
            val e = res?.optString("error", "").orEmpty().ifBlank { "Termux logs read nahi kar saka." }
            return fail(e)
        }
        return JSONObject()
            .put("ok", true)
            .put("job_id", job.id)
            .put("kind", job.kind)
            .put("label", job.label)
            .put("log_path", jobOutLog(job.id))
            .put("err_log_path", jobErrLog(job.id))
            .put("result", stdout.trim().take(12000))
    }

    private fun stopJob(ctx: Context, job: Job): JSONObject {
        val stale = job.parsed?.optBoolean("stale", false) == true
        val running = job.latch.count > 0L
        if (!running && !stale) {
            return ok("Job #${job.id} (${job.kind}) already finished hai; kuch chal nahi raha tha.")
        }
        val pidPath = shq(jobPidFile(job.id))
        val command = "PIDF=$pidPath; " +
            "if [ ! -f \"\$PIDF\" ]; then echo NOVA_JOB_NO_PID; exit 0; fi; " +
            "PID=\$(cat \"\$PIDF\" 2>/dev/null); " +
            "if [ -z \"\$PID\" ]; then echo NOVA_JOB_NO_PID; exit 0; fi; " +
            "kill -TERM -- -\$PID 2>/dev/null || kill -TERM \"\$PID\" 2>/dev/null; sleep 1; " +
            "kill -KILL -- -\$PID 2>/dev/null || kill -KILL \"\$PID\" 2>/dev/null; echo \"NOVA_JOB_STOPPED:\$PID\""
        val res = execQuick(ctx, command, 25_000L)
        val stdout = res?.optString("stdout", "").orEmpty()
        val noPid = stdout.contains("NOVA_JOB_NO_PID")
        if (running) {
            job.stopped = true
            job.parsed = JSONObject()
                .put("ok", false)
                .put("stopped", true)
                .put("completed", true)
                .put("job_id", job.id)
                .put("kind", job.kind)
                .put("error", "Job #${job.id} ko stop kar diya gaya.")
            job.finishedAt = System.currentTimeMillis()
            job.latch.countDown()
        } else if (stale && !noPid) {
            job.stopped = true
            job.parsed = JSONObject()
                .put("ok", false)
                .put("stopped", true)
                .put("completed", true)
                .put("job_id", job.id)
                .put("kind", job.kind)
                .put("error", "Purana job #${job.id} stop kar diya gaya.")
            job.finishedAt = System.currentTimeMillis()
        }
        persistJob(ctx, job)
        val message = if (noPid) {
            "Job #${job.id} ke liye koi running process nahi mila (already finish ho chuka hai)."
        } else {
            "Job #${job.id} stop kar diya gaya."
        }
        return JSONObject()
            .put("ok", true)
            .put("job_id", job.id)
            .put("kind", job.kind)
            .put("stopped", !noPid)
            .put("result", message)
    }

    private fun restartJob(ctx: Context, args: JSONObject, job: Job): JSONObject {
        if (job.command.isBlank()) {
            return fail("Job #${job.id} ka command saved nahi hai (purana job ho sakta hai); restart nahi ho sakta.")
        }
        val stale = job.parsed?.optBoolean("stale", false) == true
        if (job.latch.count > 0L || stale) stopJob(ctx, job)
        val (newJob, err) = start(
            ctx,
            job.kind,
            job.label,
            job.command,
            job.workdir.ifBlank { TERMUX_HOME },
            job.shownCommand
        )
        if (newJob == null) return err ?: fail("Job #${job.id} restart nahi ho saka")
        val waitSec = args.optInt("wait_seconds", 0).coerceIn(0, 120)
        if (waitSec > 0) await(newJob, waitSec * 1000L)
        if (newJob.latch.count == 0L) {
            val parsed = newJob.parsed
            val out = if (parsed != null) {
                JSONObject(parsed.toString())
            } else {
                JSONObject().put("ok", false).put("error", "Job finished without result")
            }
            out.put("job_id", newJob.id)
            out.put("kind", newJob.kind)
            out.put("completed", true)
            out.put("restarted_from", job.id)
            return out
        }
        return JSONObject()
            .put("ok", true)
            .put("pending", true)
            .put("completed", false)
            .put("job_id", newJob.id)
            .put("kind", newJob.kind)
            .put("label", newJob.label)
            .put("restarted_from", job.id)
            .put("result", "Job #${job.id} restart ho gaya (naya job_id=${newJob.id}). Status ke liye termux_job action=status job_id=${newJob.id}, logs ke liye action=logs use karo.")
    }

    fun jobStatus(ctx: Context, args: JSONObject): JSONObject {
        ensureLoaded(ctx)
        val action = args.optString("action").trim().lowercase().ifEmpty { "status" }
        if (action == "list") {
            val snapshot = synchronized(order) { order.toList() }
            if (snapshot.isEmpty()) return ok("Abhi koi Termux job nahi hai.")
            val list = JSONArray()
            val sb = StringBuilder("Termux jobs (newest first):")
            for (jid in snapshot.asReversed().take(15)) {
                val job = jobs[jid] ?: continue
                val done = job.latch.count == 0L
                val stale = job.parsed?.optBoolean("stale", false) == true
                val status = when {
                    !done -> "running"
                    stale -> "stale"
                    else -> "finished"
                }
                val item = JSONObject()
                    .put("job_id", job.id)
                    .put("kind", job.kind)
                    .put("label", job.label)
                    .put("status", status)
                    .put("log_path", jobOutLog(job.id))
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
                    .append(status).append("): ")
                    .append(job.label.take(70))
            }
            return JSONObject()
                .put("ok", true)
                .put("result", sb.toString())
                .put("jobs", list)
        }
        val (job, jobErr) = findJob(args)
        if (job == null) return jobErr ?: fail("Job nahi mila")
        when (action) {
            "logs", "log" -> return jobLogs(ctx, job, args.optInt("lines", LOG_TAIL_DEFAULT))
            "stop", "cancel", "kill" -> return stopJob(ctx, job)
            "restart", "rerun", "retry" -> return restartJob(ctx, args, job)
            "status" -> {
            }
            else -> return fail("Unknown termux_job action: $action. Use status, list, logs, stop or restart.")
        }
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
                .put("log_path", jobOutLog(job.id))
                .put("result", "Job #${job.id} (${job.kind}) abhi bhi chal raha hai (${elapsed / 1000}s). Abhi success mat bolo; thodi der baad phir poochho. Logs ke liye termux_job action=logs job_id=${job.id}, rokne ke liye action=stop use karo.")
        }
        val parsed = job.parsed
        val out = if (parsed != null) {
            JSONObject(parsed.toString())
        } else {
            JSONObject().put("ok", false).put("error", "Job finished without result")
        }
        out.put("job_id", job.id)
        out.put("kind", job.kind)
        out.put("completed", true)
        out.put("log_path", jobOutLog(job.id))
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
        TermuxTool.deliver(context.applicationContext, jobId, bundle)
    }
}
