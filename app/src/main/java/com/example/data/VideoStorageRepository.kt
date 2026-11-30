package com.example.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.model.RecordedVideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class OutputMediaTarget(
    val uri: Uri,
    val displayName: String,
    val pfd: ParcelFileDescriptor?,
    val legacyFile: File?
)

class VideoStorageRepository(private val context: Context) {

    private val resolver = context.contentResolver
    private val folderName = "StretchCast"

    fun createOutputTarget(width: Int, height: Int): OutputMediaTarget? {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "StretchCast_${width}x${height}_${timestamp}.mp4"

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MOVIES}/$folderName"
                )
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values) ?: return null
            val pfd = runCatching { resolver.openFileDescriptor(uri, "rw") }.getOrNull()
            if (pfd == null) {
                runCatching { resolver.delete(uri, null, null) }
                return null
            }
            OutputMediaTarget(uri = uri, displayName = fileName, pfd = pfd, legacyFile = null)
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), folderName)
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, fileName)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                outFile
            )
            OutputMediaTarget(uri = uri, displayName = fileName, pfd = null, legacyFile = outFile)
        }
    }

    fun finalizeOutputTarget(target: OutputMediaTarget, discard: Boolean = false) {
        runCatching { target.pfd?.close() }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (discard) {
                runCatching { resolver.delete(target.uri, null, null) }
            } else {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                runCatching { resolver.update(target.uri, values, null, null) }
            }
        } else if (discard) {
            runCatching { target.legacyFile?.delete() }
        }
    }

    suspend fun listRecordings(): List<RecordedVideoItem> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryMediaStoreRecordings()
        } else {
            queryLegacyRecordings()
        }
    }

    private fun queryMediaStoreRecordings(): List<RecordedVideoItem> {
        val items = mutableListOf<RecordedVideoItem>()
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.RELATIVE_PATH
        )
        val selection = "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Video.Media.IS_PENDING} = 0"
        val selectionArgs = arrayOf("%$folderName%")
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        runCatching {
            resolver.query(collection, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val widthCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val heightCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val name = cursor.getString(nameCol) ?: "StretchCast.mp4"
                    var dur = cursor.getLong(durCol)
                    val size = cursor.getLong(sizeCol)
                    var w = cursor.getInt(widthCol)
                    var h = cursor.getInt(heightCol)
                    val dateAdded = cursor.getLong(dateCol)

                    if (size <= 0L) continue
                    if (w <= 0 || h <= 0 || dur <= 0L) {
                        val meta = readFallbackMetadata(uri)
                        if (w <= 0) w = meta.first
                        if (h <= 0) h = meta.second
                        if (dur <= 0L) dur = meta.third
                    }

                    items += RecordedVideoItem(
                        id = id,
                        uri = uri,
                        displayName = name,
                        durationMs = dur,
                        sizeBytes = size,
                        width = w,
                        height = h,
                        dateAddedSec = dateAdded
                    )
                }
            }
        }
        return items
    }

    private fun queryLegacyRecordings(): List<RecordedVideoItem> {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), folderName)
        if (!dir.exists()) return emptyList()
        val files = dir.listFiles { f -> f.isFile && f.extension.equals("mp4", true) && f.length() > 0 }
            ?.sortedByDescending { it.lastModified() }
            ?: return emptyList()

        return files.mapIndexed { idx, file ->
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val meta = readFallbackMetadata(uri)
            RecordedVideoItem(
                id = file.lastModified() + idx,
                uri = uri,
                displayName = file.name,
                durationMs = meta.third,
                sizeBytes = file.length(),
                width = meta.first,
                height = meta.second,
                dateAddedSec = file.lastModified() / 1000L,
                localFilePath = file.absolutePath
            )
        }
    }

    private fun readFallbackMetadata(uri: Uri): Triple<Int, Int, Long> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val d = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            Triple(w, h, d)
        } catch (_: Exception) {
            Triple(0, 0, 0L)
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun loadThumbnail(uri: Uri): Bitmap? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun deleteRecording(item: RecordedVideoItem): Boolean = withContext(Dispatchers.IO) {
        try {
            if (item.localFilePath != null) {
                File(item.localFilePath).delete()
            } else {
                resolver.delete(item.uri, null, null) > 0
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun renameRecording(item: RecordedVideoItem, newBaseName: String): Boolean = withContext(Dispatchers.IO) {
        val sanitized = newBaseName.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_")
        if (sanitized.isEmpty()) return@withContext false
        val finalName = if (sanitized.endsWith(".mp4", ignoreCase = true)) sanitized else "$sanitized.mp4"
        try {
            if (item.localFilePath != null) {
                val oldFile = File(item.localFilePath)
                val targetFile = File(oldFile.parentFile, finalName)
                oldFile.renameTo(targetFile)
            } else {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, finalName)
                }
                resolver.update(item.uri, values, null, null) > 0
            }
        } catch (_: Exception) {
            false
        }
    }

    fun buildShareIntent(item: RecordedVideoItem): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, item.uri)
            putExtra(Intent.EXTRA_TITLE, item.displayName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
