package com.example.util

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/**
 * Chat export/share used to just be a toast that said "Sharing feature
 * initialized..." and did nothing after that. This is the real thing.
 */
object ShareUtils {

    fun shareText(context: Context, text: String, chooserTitle: String = "Share") {
        try {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            val chooser = Intent.createChooser(sendIntent, chooserTitle)
            if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Couldn't open the share sheet.", Toast.LENGTH_SHORT).show()
        }
    }

    fun shareImageFile(context: Context, file: File, chooserTitle: String = "Share image") {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, chooserTitle)
            if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Couldn't share this image.", Toast.LENGTH_SHORT).show()
        }
    }

    /** Saves a copy into the public Pictures/Surge gallery via MediaStore (real "Save"). */    fun saveImageToGallery(context: Context, file: File): Boolean {
        return try {
            val resolver = context.contentResolver
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, file.name)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Surge")
                } else {
                    // RELATIVE_PATH / scoped storage insert doesn't exist before
                    // API 29, and this app's minSdk is 24 \u2014 need the legacy
                    // DATA-column path instead, which also needs
                    // WRITE_EXTERNAL_STORAGE granted at runtime on those OS
                    // versions (requested from the UI before calling this).
                    val picturesDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES)
                    val surgeDir = File(picturesDir, "Surge").apply { if (!exists()) mkdirs() }
                    @Suppress("DEPRECATION")
                    put(android.provider.MediaStore.Images.Media.DATA, File(surgeDir, file.name).absolutePath)
                }
            }
            val uri = resolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            } ?: return false
            true
        } catch (e: Exception) {
            false
        }
    }

    fun shareVideoFile(context: Context, file: File, chooserTitle: String = "Share video") {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(sendIntent, chooserTitle)
            if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Couldn't share this video.", Toast.LENGTH_SHORT).show()
        }
    }

    /** Saves a copy into the public Movies/Surge gallery via MediaStore (real "Save"). */
    fun saveVideoToGallery(context: Context, file: File): Boolean {
        return try {
            val resolver = context.contentResolver
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, "Movies/Surge")
                } else {
                    val moviesDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MOVIES)
                    val surgeDir = File(moviesDir, "Surge").apply { if (!exists()) mkdirs() }
                    @Suppress("DEPRECATION")
                    put(android.provider.MediaStore.Video.Media.DATA, File(surgeDir, file.name).absolutePath)
                }
            }
            val uri = resolver.insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            } ?: return false
            true
        } catch (e: Exception) {
            false
        }
    }
}
