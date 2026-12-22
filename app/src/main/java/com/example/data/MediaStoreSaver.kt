package com.example.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.model.DownloadProgress
import com.example.model.MediaType
import com.example.model.MediaVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedMediaResult(
    val contentUri: Uri,
    val fileName: String,
    val fileSizeBytes: Long,
    val mimeType: String,
)

class MediaStoreSaver(
    private val context: Context,
    private val client: OkHttpClient = PinterestExtractor.defaultClient(),
) {
    suspend fun downloadAndSave(
        variant: MediaVariant,
        mediaType: MediaType,
        pinTitle: String,
        onProgress: (DownloadProgress) -> Unit,
    ): Result<SavedMediaResult> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val isVideo = mediaType == MediaType.VIDEO || variant.mimeType.startsWith("video/")
        val extension = resolveExtension(variant.mimeType, variant.downloadUrl, isVideo)
        val mimeType = resolveMimeType(extension, variant.mimeType, isVideo)
        val fileName = buildFileName(pinTitle, extension)

        val collectionUri = if (isVideo) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            }
        } else {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val baseFolder = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$baseFolder/PinDrop")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        }

        val itemUri = resolver.insert(collectionUri, values)
            ?: return@withContext Result.failure(IOException("Unable to create gallery entry for this file."))

        try {
            val request = Request.Builder()
                .url(variant.downloadUrl)
                .header("User-Agent", "Mozilla/5.0 (Android) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                .build()

            var totalBytesRead = 0L
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Media download failed (HTTP ${response.code}).")
                }
                val body = response.body ?: throw IOException("Empty media response.")
                val contentLength = body.contentLength()
                val inputStream = body.byteStream()

                val outputStream: OutputStream = resolver.openOutputStream(itemUri)
                    ?: throw IOException("Could not open gallery output stream.")

                outputStream.use { out ->
                    val buffer = ByteArray(16 * 1024)
                    var lastEmit = 0L
                    while (true) {
                        val read = inputStream.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        totalBytesRead += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 80L) {
                            onProgress(DownloadProgress(totalBytesRead, contentLength))
                            lastEmit = now
                        }
                    }
                    out.flush()
                    onProgress(DownloadProgress(totalBytesRead, if (contentLength > 0) contentLength else totalBytesRead))
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val finalizeValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(itemUri, finalizeValues, null, null)
            }

            Result.success(
                SavedMediaResult(
                    contentUri = itemUri,
                    fileName = fileName,
                    fileSizeBytes = totalBytesRead,
                    mimeType = mimeType,
                ),
            )
        } catch (e: Exception) {
            runCatching { resolver.delete(itemUri, null, null) }
            Result.failure(e)
        }
    }

    private fun resolveExtension(mimeType: String, url: String, isVideo: Boolean): String {
        val cleanUrl = url.substringBefore('?').lowercase()
        return when {
            isVideo || mimeType.contains("mp4") || cleanUrl.endsWith(".mp4") -> "mp4"
            mimeType.contains("gif") || cleanUrl.endsWith(".gif") -> "gif"
            mimeType.contains("png") || cleanUrl.endsWith(".png") -> "png"
            mimeType.contains("webp") || cleanUrl.endsWith(".webp") -> "webp"
            else -> "jpg"
        }
    }

    private fun resolveMimeType(extension: String, fallback: String, isVideo: Boolean): String {
        return when (extension) {
            "mp4" -> "video/mp4"
            "gif" -> "image/gif"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "jpg" -> "image/jpeg"
            else -> if (isVideo) "video/mp4" else fallback
        }
    }

    private fun buildFileName(title: String, extension: String): String {
        val slug = title
            .replace(Regex("[^a-zA-Z0-9]+"), "_")
            .trim('_')
            .take(28)
            .ifBlank { "pin" }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "PinDrop_${slug}_$stamp.$extension"
    }
}
