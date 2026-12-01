package com.davidilicht.nigun

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.TransformationException
import androidx.media3.transformer.Transformer
import java.io.File
import java.io.FileInputStream

/**
 * Exports a selected audio range to a new M4A file.
 * The source file is never modified.
 */
@OptIn(UnstableApi::class)
class AudioTrimmer(context: Context) {
    private val appContext = context.applicationContext

    fun export(
        source: Uri,
        startMs: Long,
        endMs: Long,
        title: String,
        onComplete: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        if (startMs < 0L || endMs <= startMs) {
            onError("טווח החיתוך אינו תקין")
            return
        }

        val tempFile = File(appContext.cacheDir, "trim_${System.currentTimeMillis()}.mp4")
        val clippedItem = MediaItem.Builder()
            .setUri(source)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs)
                    .setEndPositionMs(endMs)
                    .build()
            )
            .build()

        try {
            val transformer = Transformer.Builder(appContext)
                .addListener(object : Transformer.Listener {
                    override fun onTransformationCompleted(inputMediaItem: MediaItem) {
                        try {
                            val safeTitle = title.replace("/", "_").replace("\\", "_").replace(":", "_").replace("*", "_").replace("?", "_").replace("\"", "_").replace("<", "_").replace(">", "_").replace("|", "_")
                                .trim().take(70).ifBlank { "קטע שמע" }
                            if (Build.VERSION.SDK_INT >= 29) {
                                val values = ContentValues().apply {
                                    put(MediaStore.Audio.Media.DISPLAY_NAME, "$safeTitle.m4a")
                                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                                    put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/הטופ שבמוזיקה")
                                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                                }
                                val destination = appContext.contentResolver.insert(
                                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values
                                ) ?: throw IllegalStateException("לא ניתן ליצור קובץ יעד")
                                try {
                                    appContext.contentResolver.openOutputStream(destination, "w").use { output ->
                                        if (output == null) throw IllegalStateException("לא ניתן לכתוב לקובץ")
                                        FileInputStream(tempFile).use { input -> input.copyTo(output) }
                                    }
                                    val ready = ContentValues().apply {
                                        put(MediaStore.Audio.Media.IS_PENDING, 0)
                                    }
                                    appContext.contentResolver.update(destination, ready, null, null)
                                } catch (error: Exception) {
                                    appContext.contentResolver.delete(destination, null, null)
                                    throw error
                                }
                                onComplete("הקטע נשמר בתיקיית Music/הטופ שבמוזיקה")
                            } else {
                                val directory = appContext.getExternalFilesDir(Environment.DIRECTORY_MUSIC)
                                    ?: appContext.filesDir
                                if (!directory.exists()) directory.mkdirs()
                                val output = File(directory, "$safeTitle.m4a")
                                tempFile.copyTo(output, overwrite = true)
                                MediaScannerConnection.scanFile(appContext, arrayOf(output.absolutePath), arrayOf("audio/mp4"), null)
                                onComplete("הקטע נשמר בתיקיית המוזיקה של האפליקציה")
                            }
                        } catch (error: Exception) {
                            onError(error.message ?: "שמירת הקובץ נכשלה")
                        } finally {
                            tempFile.delete()
                        }
                    }

                    override fun onTransformationError(inputMediaItem: MediaItem, exception: TransformationException) {
                        tempFile.delete()
                        onError(exception.message ?: "לא ניתן לחתוך את הקובץ הזה במכשיר")
                    }
                })
                .build()
            transformer.start(clippedItem, tempFile.absolutePath)
        } catch (error: Exception) {
            tempFile.delete()
            onError(error.message ?: "לא ניתן להתחיל את החיתוך")
        }
    }
}
