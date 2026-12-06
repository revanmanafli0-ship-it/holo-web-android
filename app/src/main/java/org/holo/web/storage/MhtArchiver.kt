/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.storage

import android.content.Context
import android.util.Base64
import java.io.File
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * RFC 2557 MHTML (.mht) offline archiver with FTS3 plain-text indexing.
 */
object MhtArchiver {

    private val UTF8: Charset = Charset.forName("UTF-8")
    private val seq = AtomicInteger(0)

    fun saveAsMht(
        context: Context,
        db: HoloDatabaseHelper,
        url: String,
        title: String,
        htmlContent: String,
        plainText: String,
        inlineAssets: Map<String, Pair<String, ByteArray>> = emptyMap()
    ): File {
        val dir = File(context.filesDir, "offline_vault")
        if (!dir.exists()) dir.mkdirs()

        val safeName = "page_${System.currentTimeMillis()}_${seq.incrementAndGet()}.mht"
        val outFile = File(dir, safeName)
        val boundary = "----=_HoloWeb_MHT_${System.currentTimeMillis()}_${seq.get()}"
        val dateStr = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).format(Date())

        val maxInlineAssetBytes = 8 * 1024 * 1024L
        var accumulatedAssetBytes = 0L

        java.io.BufferedWriter(
            java.io.OutputStreamWriter(java.io.FileOutputStream(outFile), UTF8),
            16384
        ).use { w ->
            w.write("From: <Saved by HoloWeb 1.0>\r\n")
            w.write("Subject: ")
            w.write(title.replace("\r", "").replace("\n", " "))
            w.write("\r\nDate: ")
            w.write(dateStr)
            w.write("\r\nMIME-Version: 1.0\r\n")
            w.write("Content-Type: multipart/related; type=\"text/html\"; boundary=\"")
            w.write(boundary)
            w.write("\"\r\n\r\n")

            w.write("--")
            w.write(boundary)
            w.write("\r\nContent-Type: text/html; charset=\"utf-8\"\r\n")
            w.write("Content-Transfer-Encoding: base64\r\n")
            w.write("Content-Location: ")
            w.write(url)
            w.write("\r\n\r\n")
            writeBase64Wrapped(w, htmlContent.toByteArray(UTF8))
            w.write("\r\n")

            for ((assetUrl, mimeAndBytes) in inlineAssets) {
                accumulatedAssetBytes += mimeAndBytes.second.size
                if (accumulatedAssetBytes > maxInlineAssetBytes) break
                w.write("--")
                w.write(boundary)
                w.write("\r\nContent-Type: ")
                w.write(mimeAndBytes.first)
                w.write("\r\nContent-Transfer-Encoding: base64\r\n")
                w.write("Content-Location: ")
                w.write(assetUrl)
                w.write("\r\n\r\n")
                writeBase64Wrapped(w, mimeAndBytes.second)
                w.write("\r\n")
            }

            w.write("--")
            w.write(boundary)
            w.write("--\r\n")
        }

        db.insertOfflineArchive(url, title, outFile.absolutePath, outFile.length(), plainText)
        return outFile
    }

    private fun writeBase64Wrapped(writer: java.io.BufferedWriter, bytes: ByteArray) {
        val chunkSize = 57 * 64 // multiple of 3 bytes -> exact 76-char Base64 lines without padding in middle
        var offset = 0
        while (offset < bytes.size) {
            val len = minOf(chunkSize, bytes.size - offset)
            writer.write(Base64.encodeToString(bytes, offset, len, Base64.DEFAULT))
            offset += len
        }
    }

    data class MhtPackage(
        val baseUrl: String,
        val htmlContent: String,
        val assets: Map<String, ByteArray>
    )

    fun extractHtmlFromMht(file: File): String? {
        return extractMhtPackage(file)?.htmlContent
    }

    fun extractMhtPackage(file: File): MhtPackage? {
        if (!file.exists() || file.length() > 25 * 1024 * 1024L) return null
        val raw = try {
            file.readText(UTF8)
        } catch (_: Throwable) {
            return null
        }
        val boundaryMatch = Regex("boundary\\s*=\\s*\"?([^\"\\r\\n;]+)\"?", RegexOption.IGNORE_CASE).find(raw)
        if (boundaryMatch == null) {
            return MhtPackage("", raw, emptyMap())
        }
        val boundary = "--" + boundaryMatch.groupValues[1].trim()
        val parts = raw.split(boundary)
        var mainHtml: String? = null
        var mainUrl = ""
        val assets = LinkedHashMap<String, ByteArray>()

        for (part in parts) {
            val trimmed = part.trim()
            if (trimmed.isEmpty() || trimmed == "--") continue
            val crlfSplit = part.indexOf("\r\n\r\n")
            val lfSplit = part.indexOf("\n\n")
            val (hdrEnd, sepLen) = when {
                crlfSplit >= 0 && (lfSplit < 0 || crlfSplit < lfSplit) -> crlfSplit to 4
                lfSplit >= 0 -> lfSplit to 2
                else -> continue
            }
            val headerBlock = part.substring(0, hdrEnd)
            val lowerHdr = headerBlock.lowercase(Locale.US)
            val bodyRaw = part.substring(hdrEnd + sepLen).trim()
            if (bodyRaw.isEmpty()) continue

            val ctype = Regex("content-type:\\s*([^;\\r\\n]+)", RegexOption.IGNORE_CASE)
                .find(headerBlock)?.groupValues?.get(1)?.trim()?.lowercase(Locale.US) ?: ""
            val loc = Regex("content-location:\\s*([^\\r\\n]+)", RegexOption.IGNORE_CASE)
                .find(headerBlock)?.groupValues?.get(1)?.trim() ?: ""
            val isBase64 = lowerHdr.contains("content-transfer-encoding: base64") || lowerHdr.contains("base64")

            val decodedBytes: ByteArray = if (isBase64) {
                try {
                    Base64.decode(bodyRaw, Base64.DEFAULT)
                } catch (_: Throwable) {
                    continue
                }
            } else {
                bodyRaw.toByteArray(UTF8)
            }

            if (ctype.contains("text/html") && mainHtml == null) {
                mainHtml = String(decodedBytes, UTF8)
                mainUrl = loc
            } else if (loc.isNotEmpty() && decodedBytes.isNotEmpty()) {
                assets[loc] = decodedBytes
            }
        }

        if (mainHtml == null) {
            return MhtPackage("", raw, emptyMap())
        }
        return MhtPackage(mainUrl, mainHtml, assets)
    }
}
