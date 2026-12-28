package com.aim.recorder.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Helper for capturing and compressing job-site / field photo evidence attachments into
 * clean JPEG bytes (< 1600px, quality 85) via scoped FileProvider URIs.
 */
object BookmarkPhotoHelper {

    private const val MAX_DIMENSION_PX = 1_600
    private const val JPEG_QUALITY = 85

    data class PendingCameraCapture(
        val file: File,
        val contentUri: Uri
    )

    fun createPendingCapture(context: Context): PendingCameraCapture {
        val dir = File(context.cacheDir, "evidence")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "evidence_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        return PendingCameraCapture(file = file, contentUri = uri)
    }

    fun compressUriToJpegBytes(context: Context, uri: Uri): ByteArray? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return null

            var sampleSize = 1
            while ((srcW / sampleSize) > MAX_DIMENSION_PX * 2 || (srcH / sampleSize) > MAX_DIMENSION_PX * 2) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return null

            try {
                val scaled = scaleDownIfNeeded(decoded, MAX_DIMENSION_PX)
                try {
                    ByteArrayOutputStream().use { out ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                        out.toByteArray()
                    }
                } finally {
                    if (scaled !== decoded) scaled.recycle()
                }
            } finally {
                decoded.recycle()
            }
        }.getOrNull()
    }

    fun compressFileInPlace(file: File): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return false

            var sampleSize = 1
            while ((srcW / sampleSize) > MAX_DIMENSION_PX * 2 || (srcH / sampleSize) > MAX_DIMENSION_PX * 2) {
                sampleSize *= 2
            }
            val decoded = BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sampleSize }
            ) ?: return false

            try {
                val scaled = scaleDownIfNeeded(decoded, MAX_DIMENSION_PX)
                try {
                    val tmp = File(file.parentFile ?: File("."), "${file.name}.tmp")
                    tmp.outputStream().use { out ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                    }
                    if (file.exists()) file.delete()
                    if (!tmp.renameTo(file)) {
                        tmp.copyTo(file, overwrite = true)
                        tmp.delete()
                    }
                    true
                } finally {
                    if (scaled !== decoded) scaled.recycle()
                }
            } finally {
                decoded.recycle()
            }
        }.getOrDefault(false)
    }

    private fun scaleDownIfNeeded(src: Bitmap, maxDim: Int): Bitmap {
        val maxSide = maxOf(src.width, src.height)
        if (maxSide <= maxDim) return src
        val ratio = maxDim.toFloat() / maxSide.toFloat()
        val newW = (src.width * ratio).toInt().coerceAtLeast(1)
        val newH = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, newW, newH, true)
    }
}
