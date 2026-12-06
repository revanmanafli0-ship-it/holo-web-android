/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
@file:Suppress("DEPRECATION")

package org.holo.web.storage

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale

/**
 * Zero-dependency pure-AOSP ContentProvider for sharing and opening downloaded
 * files from HoloWeb's download directory without requiring broad storage permissions.
 */
class HoloFileProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "org.holo.web.files"

        fun buildUriForFile(context: android.content.Context, file: File): Uri {
            val baseDir = DownloadStorage.getLegacyDownloadDir(context).canonicalFile
            val target = file.canonicalFile
            val relPath = if (target.path.startsWith(baseDir.path)) {
                target.path.removePrefix(baseDir.path).trimStart(File.separatorChar)
            } else {
                target.name
            }
            return Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("downloads")
                .appendEncodedPath(Uri.encode(relPath, "/"))
                .build()
        }
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val file = resolveSafeFile(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { idx ->
            when (cols[idx]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun getType(uri: Uri): String {
        val file = resolveSafeFile(uri) ?: return "application/octet-stream"
        val ext = file.name.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext == "apk") return "application/vnd.android.package-archive"
        val mapped = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        return mapped ?: "application/octet-stream"
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (mode.contains('w') || mode.contains('t') || mode.contains('a')) {
            throw SecurityException("Read-only provider")
        }
        val file = resolveSafeFile(uri) ?: throw FileNotFoundException("Not found: $uri")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private fun resolveSafeFile(uri: Uri): File? {
        val ctx = context ?: return null
        val segments = uri.pathSegments ?: return null
        if (segments.size < 2 || segments[0] != "downloads") return null
        for (seg in segments.subList(1, segments.size)) {
            if (seg == ".." || seg == "." || seg.contains('/') || seg.contains('\\') ||
                seg.contains('\u0000') || seg.contains('\r') || seg.contains('\n')
            ) {
                return null
            }
        }
        val rel = segments.subList(1, segments.size).joinToString(File.separator)
        val baseDir = DownloadStorage.getLegacyDownloadDir(ctx).canonicalFile
        val candidate = File(baseDir, rel).canonicalFile
        if (!candidate.path.startsWith(baseDir.path + File.separator)) {
            return null
        }
        return if (candidate.exists() && candidate.isFile) candidate else null
    }
}
