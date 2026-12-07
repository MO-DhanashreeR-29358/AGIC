package com.mosl.mobile.coredata.util.interceptors

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Appends text to a daily log file in the device's public Download folder:
 *
 *     Download/AGIC_Client_logs/API_Log_dd-MM-yyyy.txt
 *
 * - Android 10+ (API 29+): written through MediaStore, no storage permission needed.
 * - Android 9 and below: written directly, needs WRITE_EXTERNAL_STORAGE granted at runtime.
 *   If it is not granted, falls back to the app's own folder:
 *   Android/data/<package>/files/Download/AGIC_Client_logs/
 *
 * All writes run on one background thread, so API calls are never blocked and
 * entries from parallel calls never interleave.
 */
@Singleton
class ApiFileLogger @Inject constructor(context: Context) {

    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()

    // Cached MediaStore entry for today's file (Android 10+), reset when the date changes.
    private var cachedFileName: String? = null
    private var cachedUri: Uri? = null

    fun log(text: String) {
        if (!enabled) return
        executor.execute {
            try {
                val fileName = "API_Log_" + SimpleDateFormat(FILE_DATE_FORMAT, Locale.US).format(Date()) + ".txt"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    writeWithMediaStore(fileName, text)
                } else {
                    writeWithFile(fileName, text)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to write API log", e)
            }
        }
    }

    private fun writeWithMediaStore(fileName: String, text: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val resolver = appContext.contentResolver

        var uri = if (cachedFileName == fileName) cachedUri else null
        if (uri == null) {
            uri = findExistingFile(fileName) ?: resolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
                }
            ) ?: return
            cachedFileName = fileName
            cachedUri = uri
        }

        try {
            resolver.openOutputStream(uri, "wa")?.use { it.writeText(text) }
        } catch (e: Exception) {
            // The file may have been deleted by the user; drop the cache and recreate next time.
            cachedFileName = null
            cachedUri = null
            throw e
        }
    }

    private fun findExistingFile(fileName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        appContext.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
            arrayOf(fileName, RELATIVE_PATH),
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                return Uri.withAppendedPath(collection, cursor.getLong(0).toString())
            }
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun writeWithFile(fileName: String, text: String) {
        val hasPermission = appContext.checkCallingOrSelfPermission(
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED

        val baseDir = if (hasPermission) {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        } else {
            appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.filesDir
        }
        val dir = File(baseDir, FOLDER_NAME)
        if (!dir.exists()) dir.mkdirs()
        FileOutputStream(File(dir, fileName), true).use { it.writeText(text) }
    }

    private fun OutputStream.writeText(text: String) {
        write(text.toByteArray(Charsets.UTF_8))
        flush()
    }

    companion object {
        private const val TAG = "ApiFileLogger"
        const val FOLDER_NAME = "AGIC_Client_logs"
        private val RELATIVE_PATH = Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER_NAME + "/"
        private const val FILE_DATE_FORMAT = "dd-MM-yyyy"

        /** Set to false to stop writing API logs to the Download folder. */
        @JvmStatic
        var enabled: Boolean = true
    }
}
