/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
@file:Suppress("DEPRECATION")

package org.holo.web.storage

import android.annotation.TargetApi
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Locale

/**
 * Permission-free download storage across Android 2.x–16:
 * - API 29+: writes directly to public MediaStore.Downloads (IS_PENDING lifecycle)
 * - API < 29: writes to app-specific downloads dir or internal filesDir/downloads and serves via HoloFileProvider
 */
object DownloadStorage {

    data class PendingTarget(
        val outputStream: OutputStream,
        val contentUri: String,
        val filePath: String,
        val resolvedFilename: String
    )

    data class ResumableTarget(
        val partFile: File,
        val existingBytes: Long,
        val outputStream: FileOutputStream,
        val resolvedFilename: String,
        val mimeType: String
    )

    data class FinalizedDownload(
        val contentUri: String,
        val filePath: String,
        val resolvedFilename: String
    )

    @TargetApi(29)
    private object Api29MediaStore {
        fun openPending(context: Context, filename: String, mimeType: String): PendingTarget {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Failed to create MediaStore download entry")
            val os = resolver.openOutputStream(uri)
                ?: run {
                    try { resolver.delete(uri, null, null) } catch (_: Throwable) {}
                    throw IOException("Failed to open MediaStore output stream")
                }
            return PendingTarget(os, uri.toString(), "", filename)
        }

        fun finalizePending(context: Context, contentUri: String) {
            val uri = Uri.parse(contentUri)
            val cv = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            context.contentResolver.update(uri, cv, null, null)
        }

        fun abortPending(context: Context, contentUri: String) {
            try {
                context.contentResolver.delete(Uri.parse(contentUri), null, null)
            } catch (_: Throwable) {
            }
        }
    }

    fun getLegacyDownloadDir(context: Context): File {
        val ext = try {
            if (Build.VERSION.SDK_INT >= 19) {
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
        val dir = if (ext != null && (ext.exists() || ext.mkdirs()) && ext.canWrite()) {
            ext
        } else {
            File(context.filesDir, "downloads")
        }
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun openResumableTarget(
        context: Context,
        existingPartPath: String?,
        filename: String,
        mimeType: String,
        resume: Boolean
    ): ResumableTarget {
        val cleanName = sanitizeFilename(filename)
        val normalizedMime = mimeType.substringBefore(';').trim().ifEmpty { guessMimeType(cleanName) }
        val dir = getLegacyDownloadDir(context)
        val partFile: File = if (resume && !existingPartPath.isNullOrBlank()) {
            val prev = File(existingPartPath)
            if (prev.exists() && prev.isFile) prev else uniqueFile(dir, "$cleanName.part")
        } else {
            uniqueFile(dir, "$cleanName.part")
        }
        val existingBytes = if (resume && partFile.exists()) partFile.length() else 0L
        val fos = FileOutputStream(partFile, existingBytes > 0L)
        val finalName = if (cleanName.endsWith(".part")) cleanName.removeSuffix(".part") else cleanName
        return ResumableTarget(partFile, existingBytes, fos, finalName, normalizedMime)
    }

    fun openPartForTruncate(partFile: File): FileOutputStream {
        return FileOutputStream(partFile, false)
    }

    fun finalizeResumableTarget(context: Context, target: ResumableTarget): FinalizedDownload {
        val part = target.partFile
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val pending = Api29MediaStore.openPending(context, target.resolvedFilename, target.mimeType)
                part.inputStream().use { inp ->
                    pending.outputStream.use { os ->
                        val buf = ByteArray(16384)
                        while (true) {
                            val r = inp.read(buf)
                            if (r < 0) break
                            os.write(buf, 0, r)
                        }
                        os.flush()
                    }
                }
                Api29MediaStore.finalizePending(context, pending.contentUri)
                try { part.delete() } catch (_: Throwable) {}
                return FinalizedDownload(pending.contentUri, "", pending.resolvedFilename)
            } catch (_: Throwable) {
                // Fall back to app-private directory if MediaStore fails
            }
        }
        val dir = getLegacyDownloadDir(context)
        val finalFile = uniqueFile(dir, target.resolvedFilename)
        if (!part.renameTo(finalFile)) {
            part.inputStream().use { inp ->
                FileOutputStream(finalFile).use { out ->
                    val buf = ByteArray(16384)
                    while (true) {
                        val r = inp.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                    }
                    out.flush()
                }
            }
            try { part.delete() } catch (_: Throwable) {}
        }
        val uri = HoloFileProvider.buildUriForFile(context, finalFile).toString()
        return FinalizedDownload(uri, finalFile.absolutePath, finalFile.name)
    }

    fun openDownloadTarget(context: Context, filename: String, mimeType: String): PendingTarget {
        val cleanName = sanitizeFilename(filename)
        val normalizedMime = mimeType.substringBefore(';').trim().ifEmpty { guessMimeType(cleanName) }
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                return Api29MediaStore.openPending(context, cleanName, normalizedMime)
            } catch (_: Throwable) {
                // Fall back to app-private files dir if MediaStore rejects a test/custom environment
            }
        }
        val dir = getLegacyDownloadDir(context)
        val outFile = uniqueFile(dir, cleanName)
        val fos = FileOutputStream(outFile)
        val providerUri = HoloFileProvider.buildUriForFile(context, outFile).toString()
        return PendingTarget(fos, providerUri, outFile.absolutePath, outFile.name)
    }

    fun finalizeTarget(context: Context, target: PendingTarget) {
        if (Build.VERSION.SDK_INT >= 29 && target.filePath.isEmpty() && target.contentUri.isNotEmpty()) {
            Api29MediaStore.finalizePending(context, target.contentUri)
        }
    }

    fun abortTarget(context: Context, target: PendingTarget) {
        if (Build.VERSION.SDK_INT >= 29 && target.filePath.isEmpty() && target.contentUri.isNotEmpty()) {
            Api29MediaStore.abortPending(context, target.contentUri)
        } else if (target.filePath.isNotEmpty()) {
            try { File(target.filePath).delete() } catch (_: Throwable) {}
        }
    }

    fun deleteStoredDownload(context: Context, entry: HoloDatabaseHelper.DownloadEntry) {
        if (entry.filePath.isNotEmpty()) {
            try { File(entry.filePath).delete() } catch (_: Throwable) {}
        } else if (entry.contentUri.isNotEmpty()) {
            try { context.contentResolver.delete(Uri.parse(entry.contentUri), null, null) } catch (_: Throwable) {}
        }
    }

    fun resolveViewUri(context: Context, entry: HoloDatabaseHelper.DownloadEntry): Uri? {
        if (entry.contentUri.isNotEmpty()) {
            return Uri.parse(entry.contentUri)
        }
        if (entry.filePath.isNotEmpty()) {
            val f = File(entry.filePath)
            if (f.exists()) {
                return HoloFileProvider.buildUriForFile(context, f)
            }
        }
        return null
    }

    fun openDownload(context: Context, entry: HoloDatabaseHelper.DownloadEntry): Boolean {
        val uri = resolveViewUri(context, entry) ?: return false
        val mime = entry.mimeType.substringBefore(';').trim().ifEmpty { guessMimeType(entry.filename) }
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(viewIntent)
            true
        } catch (_: ActivityNotFoundException) {
            shareDownload(context, entry)
        } catch (_: Throwable) {
            false
        }
    }

    fun shareDownload(context: Context, entry: HoloDatabaseHelper.DownloadEntry): Boolean {
        val uri = resolveViewUri(context, entry) ?: return false
        val mime = entry.mimeType.substringBefore(';').trim().ifEmpty { "*/*" }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, entry.filename)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            val chooser = Intent.createChooser(sendIntent, entry.filename).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun guessMimeType(filename: String): String {
        val ext = filename.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "apk" -> "application/vnd.android.package-archive"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            "gz", "tgz" -> "application/gzip"
            "tar" -> "application/x-tar"
            "txt", "log", "md" -> "text/plain"
            "json" -> "application/json"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            "mp4" -> "video/mp4"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "application/octet-stream"
        }
    }

    fun sanitizeFilename(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\r\\n\\t\\u0000/:*?\"<>|]"), "_")
            .trim('.', ' ')
        return if (base.isEmpty()) "download_${System.currentTimeMillis()}.bin" else base.take(120)
    }

    private fun uniqueFile(dir: File, filename: String): File {
        var candidate = File(dir, filename)
        if (!candidate.exists()) return candidate
        val dot = filename.lastIndexOf('.')
        val stem = if (dot > 0) filename.substring(0, dot) else filename
        val ext = if (dot > 0) filename.substring(dot) else ""
        var counter = 1
        while (candidate.exists() && counter < 999) {
            candidate = File(dir, "${stem}_($counter)$ext")
            counter++
        }
        return candidate
    }
}
