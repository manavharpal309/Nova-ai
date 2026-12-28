package com.nova.live

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import org.json.JSONObject
import java.io.File
import java.io.InputStream

object QrScanTool {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun scan(context: Context, args: JSONObject, callback: (JSONObject) -> Unit) {
        val source = args.optString("source").trim().lowercase().ifEmpty { "camera" }
        when (source) {
            "camera", "cam" -> {
                if (!CameraCapture.hasPermission(context)) {
                    callback(
                        JSONObject()
                            .put("ok", false)
                            .put(
                                "error",
                                "Camera permission not granted. Ask the user to allow camera permission, then try again."
                            )
                            .put("needs_camera_permission", true)
                    )
                    return
                }
                val front = args.optString("camera").trim().lowercase() == "front"
                CameraCapture.capture(context, front) { result ->
                    if (!result.optBoolean("ok")) {
                        callback(result)
                        return@capture
                    }
                    callback(decodeFromPath(context, result.optString("path")))
                }
            }
            "latest_photo", "photo", "gallery" -> callback(decodeFromMedia(context, screenshotsOnly = false))
            "latest_screenshot", "screenshot" -> callback(decodeFromMedia(context, screenshotsOnly = true))
            "path", "file" -> {
                val path = args.optString("path").trim()
                if (path.isEmpty()) {
                    callback(fail("path is required for source=path"))
                    return
                }
                callback(decodeFromPath(context, path))
            }
            else -> callback(
                fail("Unknown source: $source. Use camera, latest_photo, latest_screenshot or path.")
            )
        }
    }

    private fun decodeFromPath(context: Context, path: String): JSONObject {
        return try {
            val bmp = if (path.startsWith("content://")) {
                context.contentResolver.openInputStream(Uri.parse(path))?.use { decodeSampled(it) }
            } else {
                val f = File(path)
                if (!f.exists()) return fail("Image file not found: $path")
                f.inputStream().use { decodeSampled(it) }
            }
            if (bmp == null) return fail("Could not decode image: $path")
            try {
                decodeBitmap(bmp)
            } finally {
                try {
                    bmp.recycle()
                } catch (_: Throwable) {
                }
            }
        } catch (t: Throwable) {
            fail("QR scan failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun decodeFromMedia(context: Context, screenshotsOnly: Boolean): JSONObject {
        return try {
            val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(MediaStore.Images.Media._ID)
            val selection = if (screenshotsOnly) "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?" else null
            val selectionArgs = if (screenshotsOnly) arrayOf("Screenshot%") else null
            var id = -1L
            context.contentResolver.query(
                uri,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Images.Media.DATE_ADDED} DESC"
            )?.use { c ->
                if (c.moveToFirst()) id = c.getLong(0)
            }
            if (id < 0) {
                return fail(if (screenshotsOnly) "No screenshot found in gallery" else "No photo found in gallery")
            }
            val itemUri = ContentUris.withAppendedId(uri, id)
            val bmp = context.contentResolver.openInputStream(itemUri)?.use { decodeSampled(it) }
                ?: return fail("Could not open image")
            try {
                decodeBitmap(bmp)
            } finally {
                try {
                    bmp.recycle()
                } catch (_: Throwable) {
                }
            }
        } catch (t: Throwable) {
            fail("QR scan failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun decodeSampled(input: InputStream): Bitmap? {
        val bytes = input.readBytes()
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        var sample = 1
        val maxDim = maxOf(opts.outWidth, opts.outHeight)
        while (maxDim / sample > 1600) sample *= 2
        val opts2 = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts2)
    }

    private fun decodeBitmap(bitmap: Bitmap): JSONObject {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val hints = mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.POSSIBLE_FORMATS to listOf(
                BarcodeFormat.QR_CODE,
                BarcodeFormat.AZTEC,
                BarcodeFormat.DATA_MATRIX,
                BarcodeFormat.PDF_417,
                BarcodeFormat.CODE_128,
                BarcodeFormat.CODE_39,
                BarcodeFormat.EAN_13,
                BarcodeFormat.EAN_8,
                BarcodeFormat.UPC_A,
                BarcodeFormat.UPC_E,
                BarcodeFormat.ITF,
                BarcodeFormat.CODABAR
            )
        )
        val reader = MultiFormatReader()
        reader.setHints(hints)
        val attempts = listOf(
            BinaryBitmap(HybridBinarizer(source)),
            BinaryBitmap(GlobalHistogramBinarizer(source))
        )
        for (bb in attempts) {
            try {
                val result = reader.decodeWithState(bb)
                val text = result.text?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    return ok("QR/barcode (${result.barcodeFormat}) detected: $text")
                }
            } catch (_: NotFoundException) {
            } catch (_: Throwable) {
            } finally {
                reader.reset()
            }
        }
        return fail("No QR code or barcode found in the image")
    }
}
