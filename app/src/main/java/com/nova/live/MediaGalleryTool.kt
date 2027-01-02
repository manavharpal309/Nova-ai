package com.nova.live

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object MediaGalleryTool {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun hasPermission(context: Context, permission: String): Boolean = try {
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private data class Item(
        val uri: Uri,
        val name: String,
        val dateMs: Long,
        val size: Long,
        val mime: String,
        val durationMs: Long,
        val isVideo: Boolean
    )

    fun hasMediaPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasPermission(context, Manifest.permission.READ_MEDIA_IMAGES) ||
                hasPermission(context, Manifest.permission.READ_MEDIA_VIDEO) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    hasPermission(context, "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"))
        } else {
            hasPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun latest(context: Context, type: String = "image"): Pair<Uri, String>? {
        if (!hasMediaPermission(context)) return null
        val item = collect(context, type, "").firstOrNull() ?: return null
        return item.uri to item.name
    }

    fun run(context: Context, args: JSONObject): JSONObject {
        if (!hasMediaPermission(context)) {
            return JSONObject()
                .put("ok", false)
                .put(
                    "error",
                    "Photo/media permission is off. Ask the user to allow Photos/Media permission on the prompt that just opened, then try again."
                )
                .put("needs_media_permission", true)
        }
        val action = args.optString("action").trim().lowercase().ifEmpty { "latest" }
        val count = args.optInt("count", 5).let { if (it <= 0) 5 else it.coerceIn(1, 20) }
        val type = args.optString("type").trim().lowercase().ifEmpty { "image" }
        val query = args.optString("query").trim()
        val items = collect(context, type, query).take(count)
        if (items.isEmpty()) {
            return ok(if (query.isEmpty()) "No photos or videos found" else "No media matched \"$query\"")
        }
        if (action == "open" || action == "view") {
            val wantedUri = args.optString("uri").trim()
            val target = if (wantedUri.isNotEmpty()) {
                items.firstOrNull { it.uri.toString() == wantedUri }
            } else {
                null
            } ?: items.first()
            return open(context, target)
        }
        val fmt = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault())
        val lines = items.mapIndexed { idx, item ->
            val kind = if (item.isVideo) "Video" else "Photo"
            val dur = if (item.isVideo && item.durationMs > 0) " — ${formatDuration(item.durationMs)}" else ""
            val size = if (item.size > 0) " — ${formatSize(item.size)}" else ""
            "${idx + 1}. $kind: ${item.name} — ${fmt.format(Date(item.dateMs))}$size$dur"
        }
        val header = if (action == "search") {
            "Media matching \"$query\" (${items.size}):"
        } else {
            "Latest media (${items.size}):"
        }
        return ok(header + "\n" + lines.joinToString("\n"))
    }

    private fun collect(context: Context, type: String, query: String): List<Item> {
        val out = mutableListOf<Item>()
        val wantImages = type == "image" || type == "images" || type == "photo" ||
            type == "photos" || type == "all"
        val wantVideos = type == "video" || type == "videos" || type == "all"
        if (wantImages) {
            out.addAll(queryCollection(context, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, query))
        }
        if (wantVideos) {
            out.addAll(queryCollection(context, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, query))
        }
        return out.sortedByDescending { it.dateMs }
    }

    private fun queryCollection(
        context: Context,
        collection: Uri,
        isVideo: Boolean,
        query: String
    ): List<Item> {
        val out = mutableListOf<Item>()
        val projection = mutableListOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE
        )
        if (isVideo) projection.add(MediaStore.Video.VideoColumns.DURATION)
        val selection = if (query.isNotEmpty()) "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?" else null
        val selectionArgs = if (query.isNotEmpty()) arrayOf("%$query%") else null
        try {
            context.contentResolver.query(
                collection,
                projection.toTypedArray(),
                selection,
                selectionArgs,
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val iDate = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val iMime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val iDur = if (isVideo) c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION) else -1
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val name = c.getString(iName)?.trim().orEmpty().ifEmpty { "media_$id" }
                    val dateMs = c.getLong(iDate) * 1000L
                    val size = c.getLong(iSize)
                    val mime = c.getString(iMime)?.trim().orEmpty()
                        .ifEmpty { if (isVideo) "video/*" else "image/*" }
                    val dur = if (iDur >= 0) c.getLong(iDur) else 0L
                    out.add(
                        Item(
                            ContentUris.withAppendedId(collection, id),
                            name,
                            dateMs,
                            size,
                            mime,
                            dur,
                            isVideo
                        )
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun open(context: Context, item: Item): JSONObject {
        return try {
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(item.uri, item.mime)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(intent)
            ok("Opened ${if (item.isVideo) "video" else "photo"}: ${item.name}")
        } catch (t: Throwable) {
            fail("Could not open media: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun formatSize(bytes: Long): String {
        val kb = bytes / 1024.0
        return when {
            kb >= 1024 * 1024 -> String.format(Locale.US, "%.1f GB", kb / (1024.0 * 1024.0))
            kb >= 1024 -> String.format(Locale.US, "%.1f MB", kb / 1024.0)
            else -> String.format(Locale.US, "%.0f KB", kb)
        }
    }

    private fun formatDuration(ms: Long): String {
        val totalSec = ms / 1000
        val m = totalSec / 60
        val s = totalSec % 60
        return if (m > 0) "${m}m ${s}s" else "${s}s"
    }
}
