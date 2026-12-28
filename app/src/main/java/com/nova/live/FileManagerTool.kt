package com.nova.live

import android.content.Context
import android.os.Environment
import android.os.StatFs
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object FileManagerTool {
    private const val MAX_RESULTS = 80
    private const val MAX_SEARCH_VISITS = 12000
    private const val MAX_ZIP_ENTRIES = 3000
    private const val MAX_UNZIP_BYTES = 500L * 1024L * 1024L
    private const val MAX_CONTENT_READ = 256L * 1024L

    private val TEXT_EXTS = setOf(
        "txt", "md", "csv", "tsv", "json", "xml", "html", "htm", "log", "kt", "java",
        "py", "js", "ts", "css", "yml", "yaml", "ini", "conf", "sh", "srt", "vtt", "sql"
    )

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needsFilesPermission(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", "Files access permission is off. Ask the user to allow Nova 'All files access' in the settings screen that just opened, then try again.")
            .put("needs_files_permission", true)

    private fun pretty(ts: Long): String =
        SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date(ts))

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
        bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun externalRoot(): File = try {
        Environment.getExternalStorageDirectory().canonicalFile
    } catch (_: Throwable) {
        Environment.getExternalStorageDirectory()
    }

    private fun appRoots(ctx: Context): List<File> = try {
        listOfNotNull(
            ctx.filesDir,
            ctx.cacheDir,
            ctx.getExternalFilesDir(null),
            ctx.getExternalCacheDir(),
            ctx.externalCacheDir
        ).map { it.canonicalFile }.distinct()
    } catch (_: Throwable) {
        listOfNotNull(ctx.filesDir, ctx.cacheDir)
    }

    private fun allowedRoots(ctx: Context): List<File> =
        (listOf(externalRoot()) + appRoots(ctx)).distinctBy { it.absolutePath }

    private fun resolve(ctx: Context, raw: String): File? {
        var p = raw.trim()
        if (p.startsWith("file://")) {
            p = p.removePrefix("file://")
            try {
                p = java.net.URLDecoder.decode(p, "UTF-8")
            } catch (_: Throwable) {
            }
        }
        if (p.startsWith("content://")) return null
        if (p.isEmpty()) return externalRoot()
        if (p == "~" || p.startsWith("~/")) {
            p = p.removePrefix("~").removePrefix("/")
            return File(ctx.filesDir, p).let { safeCanonical(it) }?.let { f ->
                if (isAllowed(ctx, f)) f else null
            }
        }
        val candidate = when {
            p.startsWith("/") -> File(p)
            p.startsWith("sdcard/", ignoreCase = true) -> File("/$p")
            p.startsWith("storage/", ignoreCase = true) -> File("/$p")
            else -> File(externalRoot(), p)
        }
        val canonical = safeCanonical(candidate) ?: return null
        return if (isAllowed(ctx, canonical)) canonical else null
    }

    private fun safeCanonical(file: File): File? = try {
        file.canonicalFile
    } catch (_: Throwable) {
        null
    }

    private fun isAllowed(ctx: Context, file: File): Boolean {
        val f = safeCanonical(file)?.absolutePath ?: return false
        return allowedRoots(ctx).any { root ->
            f == root.absolutePath || f.startsWith(root.absolutePath + File.separator)
        }
    }

    private fun isSharedStorage(ctx: Context, file: File): Boolean {
        val f = safeCanonical(file) ?: return true
        val ext = externalRoot().absolutePath
        val inShared = f.absolutePath == ext || f.absolutePath.startsWith(ext + File.separator)
        if (!inShared) return false
        return appRoots(ctx).none { root ->
            f.absolutePath == root.absolutePath || f.absolutePath.startsWith(root.absolutePath + File.separator)
        }
    }

    private fun needsAccess(ctx: Context, vararg files: File): Boolean =
        files.any { isSharedStorage(ctx, it) } && !FileDocTool.hasFilesAccess(ctx)

    private fun lineFor(f: File): String {
        return if (f.isDirectory) {
            "[DIR]  ${f.name}/\n       ${f.absolutePath}"
        } else {
            "[FILE] ${f.name} — ${formatSize(f.length())} · ${pretty(f.lastModified())}\n       ${f.absolutePath}"
        }
    }

    private fun listFiles(ctx: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path").trim()
        val dir = resolve(ctx, raw) ?: return fail("Invalid or restricted folder path: $raw")
        if (!dir.exists()) return fail("Folder not found: ${dir.absolutePath}")
        if (!dir.isDirectory) return fail("Not a folder: ${dir.absolutePath}")
        if (needsAccess(ctx, dir)) return needsFilesPermission()
        val children = try {
            dir.listFiles()
        } catch (_: Throwable) {
            null
        } ?: return if (!FileDocTool.hasFilesAccess(ctx) && isSharedStorage(ctx, dir)) {
            needsFilesPermission()
        } else {
            fail("Folder read nahi hua: ${dir.absolutePath}")
        }
        val query = args.optString("query").trim().lowercase(Locale.ROOT)
        val showHidden = args.optBoolean("show_hidden", false)
        val limit = args.optInt("limit", 40).coerceIn(1, MAX_RESULTS)
        val filtered = children.filter { f ->
            if (!showHidden && f.name.startsWith(".")) return@filter false
            query.isEmpty() || f.name.lowercase(Locale.ROOT).contains(query)
        }.sortedWith(
            compareBy<File> { if (it.isDirectory) 0 else 1 }
                .thenBy { it.name.lowercase(Locale.ROOT) }
        )
        if (filtered.isEmpty()) {
            return ok("Folder khali hai ya \"$query\" se kuch match nahi hua: ${dir.absolutePath}")
        }
        val shown = filtered.take(limit)
        val sb = StringBuilder()
        sb.append("Files in ${dir.absolutePath} (${shown.size}/${filtered.size}):\n\n")
        for (f in shown) sb.append(lineFor(f)).append("\n\n")
        if (filtered.size > shown.size) sb.append("… ${filtered.size - shown.size} more. path + query se filter karo.\n")
        return ok(sb.toString().trim())
    }

    private fun searchFiles(ctx: Context, args: JSONObject): JSONObject {
        val query = args.optString("query").trim()
        if (query.isEmpty()) return fail("search ke liye query chahiye")
        val root = resolve(ctx, args.optString("path").trim()) ?: return fail("Invalid or restricted search path")
        if (!root.exists()) return fail("Search path nahi mila: ${root.absolutePath}")
        if (needsAccess(ctx, root)) return needsFilesPermission()
        val ext = args.optString("ext").trim().lowercase(Locale.ROOT).removePrefix(".")
        val limit = args.optInt("limit", 30).coerceIn(1, MAX_RESULTS)
        val maxDepth = args.optInt("max_depth", 8).coerceIn(1, 20)
        val searchContent = args.optBoolean("content", false)
        val qLower = query.lowercase(Locale.ROOT)
        val results = mutableListOf<File>()
        val queue = ArrayDeque<Pair<File, Int>>()
        queue.add(root to 0)
        var visited = 0
        var contentReads = 0
        var truncated = false
        while (queue.isNotEmpty() && results.size < limit && visited < MAX_SEARCH_VISITS) {
            val (dir, depth) = queue.removeFirst()
            val children = try {
                dir.listFiles()
            } catch (_: Throwable) {
                null
            } ?: continue
            for (f in children) {
                if (visited >= MAX_SEARCH_VISITS || results.size >= limit) {
                    truncated = true
                    break
                }
                if (f.name.startsWith(".")) continue
                visited++
                if (f.isDirectory) {
                    if (depth < maxDepth && f.name != "Android" && f.name != "node_modules") {
                        queue.add(f to depth + 1)
                    }
                    if (f.name.lowercase(Locale.ROOT).contains(qLower)) results.add(f)
                } else {
                    val extOk = ext.isEmpty() || f.extension.equals(ext, ignoreCase = true)
                    var matched = f.name.lowercase(Locale.ROOT).contains(qLower)
                    if (!matched && searchContent && extOk && f.length() <= MAX_CONTENT_READ &&
                        f.extension.lowercase(Locale.ROOT) in TEXT_EXTS && contentReads < 200
                    ) {
                        contentReads++
                        try {
                            matched = f.readText(Charsets.UTF_8).lowercase(Locale.ROOT).contains(qLower)
                        } catch (_: Throwable) {
                        }
                    }
                    if (matched && extOk) results.add(f)
                }
            }
        }
        if (results.isEmpty()) {
            return ok("No files matching \"$query\" in ${root.absolutePath} ($visited items checked).")
        }
        val sb = StringBuilder("Search \"$query\" in ${root.absolutePath}: ${results.size} result(s) ($visited checked")
        if (truncated) sb.append(", limit reached")
        sb.append("):\n\n")
        for (f in results) sb.append(lineFor(f)).append("\n\n")
        return ok(sb.toString().trim())
    }

    private fun countEntries(f: File): Int {
        if (!f.isDirectory) return 1
        var n = 1
        try {
            val children = f.listFiles() ?: return n
            for (c in children) n += countEntries(c)
        } catch (_: Throwable) {
        }
        return n
    }

    private fun isProtectedTarget(ctx: Context, file: File): Boolean {
        val f = safeCanonical(file) ?: return true
        val protected = mutableListOf<File>()
        protected.addAll(allowedRoots(ctx))
        val ext = externalRoot()
        listOf("Download", "Documents", "DCIM", "Pictures", "Movies", "Music", "Alarms", "Ringtones", "Notifications", "Podcasts").forEach {
            protected.add(File(ext, it))
        }
        protected.add(File(ext, "Android"))
        return protected.any { safeCanonical(it)?.absolutePath == f.absolutePath }
    }

    private fun copyRecursive(src: File, dst: File): Boolean {
        if (src.isDirectory) {
            if (!dst.exists() && !dst.mkdirs()) return false
            if (!dst.isDirectory) return false
            val children = src.listFiles() ?: return true
            for (child in children) {
                if (!copyRecursive(child, File(dst, child.name))) return false
            }
            return true
        }
        val parent = dst.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) return false
        FileInputStream(src).use { input ->
            FileOutputStream(dst).use { output -> input.copyTo(output) }
        }
        try {
            dst.setLastModified(src.lastModified())
        } catch (_: Throwable) {
        }
        return true
    }

    private fun deleteRecursive(f: File): Boolean {
        if (f.isDirectory) {
            val children = try {
                f.listFiles()
            } catch (_: Throwable) {
                null
            } ?: return false
            for (c in children) if (!deleteRecursive(c)) return false
        }
        return try {
            f.delete()
        } catch (_: Throwable) {
            false
        }
    }

    private fun targetFile(src: File, toRaw: String, ctx: Context): File? {
        val to = toRaw.trim()
        if (to.isEmpty()) return null
        val dest = resolve(ctx, to) ?: return null
        return if (to.endsWith("/") || dest.isDirectory) File(dest, src.name) else dest
    }

    private fun doCopy(ctx: Context, args: JSONObject, move: Boolean, actionName: String): JSONObject {
        val src = resolve(ctx, args.optString("from").ifBlank { args.optString("path") })
            ?: return fail("Invalid source path")
        if (!src.exists()) return fail("Source nahi mila: ${src.absolutePath}")
        val toRaw = args.optString("to").ifBlank { args.optString("dest") }
        val dst = targetFile(src, toRaw, ctx) ?: return fail("Valid destination (to) chahiye")
        if (needsAccess(ctx, src, dst)) return needsFilesPermission()
        val srcPath = safeCanonical(src)?.absolutePath ?: return fail("Invalid source path")
        val dstPath = safeCanonical(dst)?.absolutePath ?: return fail("Invalid destination path")
        if (srcPath == dstPath) return fail("Source aur destination same hain")
        if (src.isDirectory && dstPath.startsWith(srcPath + File.separator)) {
            return fail("Folder ko uske andar copy/move nahi kar sakte")
        }
        val overwrite = args.optBoolean("overwrite", false)
        if (dst.exists()) {
            if (!overwrite) return fail("Destination already exists: ${dst.absolutePath} (overwrite=true do)")
            if (!deleteRecursive(dst)) return fail("Existing destination delete nahi hua")
        }
        val count = countEntries(src)
        val done = if (move) {
            val renamed = try {
                src.renameTo(dst)
            } catch (_: Throwable) {
                false
            }
            renamed || (copyRecursive(src, dst) && deleteRecursive(src))
        } else {
            copyRecursive(src, dst)
        }
        if (!done) return fail("$actionName failed: ${src.absolutePath} -> ${dst.absolutePath}")
        val size = if (dst.isDirectory) "folder" else formatSize(dst.length())
        return ok("$actionName ho gaya: ${src.absolutePath} -> ${dst.absolutePath} ($size, $count item(s))")
    }

    private fun zip(ctx: Context, args: JSONObject): JSONObject {
        val src = resolve(ctx, args.optString("path").ifBlank { args.optString("from") })
            ?: return fail("Valid source path chahiye")
        if (!src.exists()) return fail("Zip source nahi mila: ${src.absolutePath}")
        val defaultName = (if (src.isDirectory) src.name else src.nameWithoutExtension) + ".zip"
        val dest = if (args.optString("to").isNotBlank()) {
            resolve(ctx, args.optString("to"))
        } else {
            safeCanonical(File(src.parentFile ?: externalRoot(), defaultName))
        } ?: return fail("Invalid zip output path")
        if (needsAccess(ctx, src, dest)) return needsFilesPermission()
        if (dest.exists() && !args.optBoolean("overwrite", false)) {
            return fail("Zip output already exists: ${dest.absolutePath}")
        }
        val srcPath = safeCanonical(src)?.absolutePath.orEmpty()
        val destPath = safeCanonical(dest)?.absolutePath.orEmpty()
        if (src.isDirectory && destPath.startsWith(srcPath + File.separator)) {
            return fail("Zip ko source folder ke andar save nahi kar sakte")
        }
        val parent = dest.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) return fail("Zip folder create nahi hua")
        var entries = 0
        try {
            ZipOutputStream(FileOutputStream(dest)).use { zos ->
                fun add(f: File, name: String) {
                    if (entries >= MAX_ZIP_ENTRIES) return
                    if (f.isDirectory) {
                        if (name.isNotEmpty()) {
                            zos.putNextEntry(ZipEntry("$name/"))
                            zos.closeEntry()
                            entries++
                        }
                        val children = f.listFiles() ?: return
                        for (c in children) {
                            if (c.name == dest.name) continue
                            add(c, if (name.isEmpty()) c.name else "$name/${c.name}")
                        }
                    } else {
                        zos.putNextEntry(ZipEntry(name))
                        FileInputStream(f).use { it.copyTo(zos) }
                        zos.closeEntry()
                        entries++
                    }
                }
                if (src.isDirectory) {
                    add(src, "")
                } else {
                    add(src, src.name)
                }
            }
        } catch (t: Throwable) {
            try {
                dest.delete()
            } catch (_: Throwable) {
            }
            return fail("Zip failed: ${t.message ?: t.javaClass.simpleName}")
        }
        return ok("Zip ban gayi: ${dest.absolutePath} (${entries} entries, ${formatSize(dest.length())})")
    }

    private fun unzip(ctx: Context, args: JSONObject): JSONObject {
        val src = resolve(ctx, args.optString("path").ifBlank { args.optString("from") })
            ?: return fail("Zip path chahiye")
        if (!src.exists() || !src.isFile) return fail("Zip file nahi mili: ${src.absolutePath}")
        val dest = if (args.optString("to").isNotBlank()) {
            resolve(ctx, args.optString("to"))
        } else {
            safeCanonical(File(src.parentFile ?: externalRoot(), src.nameWithoutExtension))
        } ?: return fail("Invalid unzip destination")
        if (needsAccess(ctx, src, dest)) return needsFilesPermission()
        if (!dest.exists() && !dest.mkdirs()) return fail("Destination folder create nahi hua: ${dest.absolutePath}")
        val destPath = safeCanonical(dest)?.absolutePath ?: return fail("Invalid destination")
        var count = 0
        var total = 0L
        try {
            ZipInputStream(FileInputStream(src)).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    if (count >= MAX_ZIP_ENTRIES) return fail("Zip me bahut zyada entries hain (max $MAX_ZIP_ENTRIES)")
                    val name = entry.name.replace('\\', '/')
                    if (name.startsWith("/") || name.contains("..")) {
                        return fail("Unsafe zip entry path: ${entry.name}")
                    }
                    val out = File(dest, name)
                    val outPath = safeCanonical(out)?.absolutePath
                        ?: return fail("Invalid zip entry path: $name")
                    if (outPath != destPath && !outPath.startsWith(destPath + File.separator)) {
                        return fail("Zip entry destination ke bahar ja raha hai: $name")
                    }
                    if (entry.isDirectory) {
                        if (!out.exists() && !out.mkdirs()) return fail("Folder create nahi hua: $outPath")
                    } else {
                        out.parentFile?.let { if (!it.exists()) it.mkdirs() }
                        FileOutputStream(out).use { fos ->
                            val buf = ByteArray(8192)
                            var n: Int
                            while (true) {
                                n = zis.read(buf)
                                if (n <= 0) break
                                total += n
                                if (total > MAX_UNZIP_BYTES) {
                                    return fail("Zip bahut bada hai (max ${formatSize(MAX_UNZIP_BYTES)})")
                                }
                                fos.write(buf, 0, n)
                            }
                        }
                        count++
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } catch (t: Throwable) {
            return fail("Unzip failed: ${t.message ?: t.javaClass.simpleName}")
        }
        return ok("Unzip ho gaya: ${dest.absolutePath} ($count files, ${formatSize(total)})")
    }

    private fun recent(ctx: Context, args: JSONObject): JSONObject {
        if (!FileDocTool.hasFilesAccess(ctx)) return needsFilesPermission()
        val limit = args.optInt("limit", 25).coerceIn(1, MAX_RESULTS)
        val ext = args.optString("ext").trim().lowercase(Locale.ROOT).removePrefix(".")
        val roots = listOf("Download", "Documents", "DCIM", "Pictures", "Movies", "Music").map { File(externalRoot(), it) }
        val out = mutableListOf<File>()
        val queue = ArrayDeque<Pair<File, Int>>()
        for (r in roots) if (r.exists()) queue.add(r to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited < 4000) {
            val (dir, depth) = queue.removeFirst()
            val children = try {
                dir.listFiles()
            } catch (_: Throwable) {
                null
            } ?: continue
            for (f in children) {
                if (f.name.startsWith(".")) continue
                visited++
                if (f.isDirectory) {
                    if (depth < 2) queue.add(f to depth + 1)
                } else {
                    if (ext.isEmpty() || f.extension.equals(ext, ignoreCase = true)) out.add(f)
                }
            }
        }
        val sorted = out.sortedByDescending { it.lastModified() }.take(limit)
        if (sorted.isEmpty()) return ok("Recent files nahi mile.")
        return ok("Recent files:\n\n" + sorted.joinToString("\n\n") { lineFor(it) })
    }

    private fun storage(ctx: Context): JSONObject {
        return try {
            val stat = StatFs(externalRoot().path)
            val total = stat.blockCountLong * stat.blockSizeLong
            val free = stat.availableBlocksLong * stat.blockSizeLong
            val used = total - free
            val msg = "Storage: ${formatSize(used)} used of ${formatSize(total)} · ${formatSize(free)} free" +
                "\nPath: ${externalRoot().absolutePath}" +
                "\nFiles access: ${if (FileDocTool.hasFilesAccess(ctx)) "allowed" else "not allowed"}"
            ok(msg)
        } catch (t: Throwable) {
            fail("Storage read nahi hua: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "list" }
        return try {
            when (action) {
                "list", "ls" -> listFiles(ctx, args)
                "search", "find" -> searchFiles(ctx, args)
                "recent" -> recent(ctx, args)
                "storage", "space" -> storage(ctx)
                "info", "stat" -> {
                    val f = resolve(ctx, args.optString("path")) ?: return fail("Valid path chahiye")
                    if (!f.exists()) return fail("Path nahi mila: ${f.absolutePath}")
                    if (needsAccess(ctx, f)) return needsFilesPermission()
                    val kind = if (f.isDirectory) "Folder" else "File"
                    val extra = if (f.isDirectory) "\nEntries: ${(f.listFiles()?.size ?: 0)}" else "\nSize: ${formatSize(f.length())}"
                    ok("$kind: ${f.absolutePath}\nModified: ${pretty(f.lastModified())}\nReadable: ${f.canRead()} · Writable: ${f.canWrite()}$extra")
                }
                "mkdir", "create_folder" -> {
                    val f = resolve(ctx, args.optString("path")) ?: return fail("Valid folder path chahiye")
                    if (needsAccess(ctx, f)) return needsFilesPermission()
                    if (f.exists() && f.isDirectory) return ok("Folder already hai: ${f.absolutePath}")
                    if (f.exists()) return fail("Us path par file already hai")
                    if (f.mkdirs()) ok("Folder ban gaya: ${f.absolutePath}") else fail("Folder create nahi hua: ${f.absolutePath}")
                }
                "rename" -> {
                    val src = resolve(ctx, args.optString("path")) ?: return fail("Valid path chahiye")
                    if (!src.exists()) return fail("Path nahi mila: ${src.absolutePath}")
                    val destRaw = args.optString("to").ifBlank { args.optString("new_name") }
                    if (destRaw.isBlank()) return fail("to ya new_name chahiye")
                    val dst = if (destRaw.contains("/")) {
                        resolve(ctx, destRaw)
                    } else {
                        safeCanonical(File(src.parentFile ?: externalRoot(), destRaw.trim()))
                    } ?: return fail("Invalid new name/path")
                    if (needsAccess(ctx, src, dst)) return needsFilesPermission()
                    if (!isAllowed(ctx, dst)) return fail("Destination restricted hai")
                    if (dst.exists()) return fail("Destination already exists: ${dst.absolutePath}")
                    if (src.renameTo(dst)) ok("Rename ho gaya: ${dst.absolutePath}") else fail("Rename nahi hua")
                }
                "copy" -> doCopy(ctx, args, move = false, actionName = "Copy")
                "move" -> doCopy(ctx, args, move = true, actionName = "Move")
                "delete", "remove" -> {
                    val f = resolve(ctx, args.optString("path")) ?: return fail("Valid path chahiye")
                    if (!f.exists()) return fail("Path nahi mila: ${f.absolutePath}")
                    if (needsAccess(ctx, f)) return needsFilesPermission()
                    if (isProtectedTarget(ctx, f)) return fail("Ye root/standard folder protect hai — ise delete nahi kar sakte.")
                    if (!args.optBoolean("confirm", false)) {
                        return fail("Delete ke liye confirm=true do. Path: ${f.absolutePath}")
                    }
                    val n = countEntries(f)
                    if (deleteRecursive(f)) ok("Delete ho gaya: ${f.absolutePath} ($n item(s))") else fail("Delete nahi hua: ${f.absolutePath}")
                }
                "zip", "compress" -> zip(ctx, args)
                "unzip", "extract" -> unzip(ctx, args)
                else -> fail("Unknown file_manager action: $action. Use list, search, recent, storage, info, mkdir, rename, copy, move, delete, zip or unzip.")
            }
        } catch (se: SecurityException) {
            if (!FileDocTool.hasFilesAccess(ctx)) needsFilesPermission()
            else fail("Access denied: ${se.message ?: "permission"}")
        } catch (t: Throwable) {
            fail("File manager error: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
