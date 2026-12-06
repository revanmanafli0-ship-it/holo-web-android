/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.storage

import android.content.Context
import org.holo.web.BuildConfig
import java.io.File
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * ISO 28500 WARC/1.0 (Web ARChive) reader and writer alongside RFC 2557 MHT.
 */
object WarcArchiver {

    private val UTF8: Charset = Charset.forName("UTF-8")
    private val seq = AtomicInteger(0)

    data class WarcPackage(
        val targetUrl: String,
        val htmlContent: String,
        val recordCount: Int
    )

    fun saveAsWarc(
        context: Context,
        db: HoloDatabaseHelper,
        url: String,
        title: String,
        htmlContent: String,
        plainText: String,
        responseHeaders: Map<String, List<String>> = emptyMap(),
        statusLine: String = "HTTP/1.1 200 OK"
    ): File {
        val dir = File(context.filesDir, "offline_vault")
        if (!dir.exists()) dir.mkdirs()

        val safeName = "page_${System.currentTimeMillis()}_${seq.incrementAndGet()}.warc"
        val outFile = File(dir, safeName)
        val bytes = buildWarcBytes(url, htmlContent, responseHeaders, statusLine)
        outFile.writeBytes(bytes)
        db.insertOfflineArchive(url, "[WARC] $title", outFile.absolutePath, bytes.size.toLong(), plainText)
        return outFile
    }

    fun buildWarcBytes(
        url: String,
        htmlContent: String,
        responseHeaders: Map<String, List<String>> = emptyMap(),
        statusLine: String = "HTTP/1.1 200 OK"
    ): ByteArray {
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val warcDate = isoFmt.format(Date())

        val infoBody = (
            "software: HoloWeb/${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODENAME})\r\n" +
                "format: WARC File Format 1.0\r\n" +
                "conformsTo: https://iipc.github.io/warc-specifications/specifications/warc-format/warc-1.0/\r\n"
            ).toByteArray(UTF8)

        val httpHeaderStr = buildString {
            append(statusLine).append("\r\n")
            if (responseHeaders.isEmpty()) {
                append("Content-Type: text/html; charset=utf-8\r\n")
            } else {
                for ((k, vals) in responseHeaders) {
                    for (v in vals) {
                        append(k).append(": ").append(v).append("\r\n")
                    }
                }
            }
            append("\r\n")
        }
        val payloadBytes = (httpHeaderStr + htmlContent).toByteArray(UTF8)

        val sb = StringBuilder()
        // 1. warcinfo record
        sb.append("WARC/1.0\r\n")
        sb.append("WARC-Type: warcinfo\r\n")
        sb.append("WARC-Date: ").append(warcDate).append("\r\n")
        sb.append("WARC-Record-ID: <urn:uuid:").append(UUID.randomUUID()).append(">\r\n")
        sb.append("Content-Type: application/warc-fields\r\n")
        sb.append("Content-Length: ").append(infoBody.size).append("\r\n\r\n")
        sb.append(String(infoBody, UTF8))
        sb.append("\r\n\r\n")

        // 2. response record
        sb.append("WARC/1.0\r\n")
        sb.append("WARC-Type: response\r\n")
        sb.append("WARC-Target-URI: ").append(url).append("\r\n")
        sb.append("WARC-Date: ").append(warcDate).append("\r\n")
        sb.append("WARC-Record-ID: <urn:uuid:").append(UUID.randomUUID()).append(">\r\n")
        sb.append("Content-Type: application/http; msgtype=response\r\n")
        sb.append("Content-Length: ").append(payloadBytes.size).append("\r\n\r\n")
        sb.append(String(payloadBytes, UTF8))
        sb.append("\r\n\r\n")

        return sb.toString().toByteArray(UTF8)
    }

    fun extractHtmlFromWarc(file: File): WarcPackage? {
        if (!file.exists() || file.length() > 25 * 1024 * 1024L) return null
        return try {
            parseWarcBytes(file.readBytes())
        } catch (_: Throwable) {
            null
        }
    }

    fun parseWarcBytes(rawBytes: ByteArray): WarcPackage? {
        val text = String(rawBytes, UTF8)
        var pos = 0
        var records = 0
        var targetUrl = ""
        var htmlBody: String? = null

        while (pos < text.length) {
            val magicIdx = text.indexOf("WARC/1.", pos)
            if (magicIdx < 0) break
            val hdrEnd = text.indexOf("\r\n\r\n", magicIdx)
            val lfEnd = text.indexOf("\n\n", magicIdx)
            val (sepIdx, sepLen) = when {
                hdrEnd >= 0 && (lfEnd < 0 || hdrEnd < lfEnd) -> hdrEnd to 4
                lfEnd >= 0 -> lfEnd to 2
                else -> break
            }
            val headerBlock = text.substring(magicIdx, sepIdx)
            val contentLen = Regex("Content-Length:\\s*(\\d+)", RegexOption.IGNORE_CASE)
                .find(headerBlock)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            val warcType = Regex("WARC-Type:\\s*(\\S+)", RegexOption.IGNORE_CASE)
                .find(headerBlock)?.groupValues?.get(1)?.lowercase(Locale.US) ?: ""
            val uri = Regex("WARC-Target-URI:\\s*(\\S+)", RegexOption.IGNORE_CASE)
                .find(headerBlock)?.groupValues?.get(1)?.trim() ?: ""

            val bodyStart = sepIdx + sepLen
            val bodyEnd = minOf(text.length, bodyStart + contentLen)
            val blockBody = if (contentLen > 0) text.substring(bodyStart, bodyEnd) else ""
            records++

            if ((warcType == "response" || warcType == "resource") && htmlBody == null && blockBody.isNotEmpty()) {
                if (uri.isNotEmpty()) targetUrl = uri
                htmlBody = if (warcType == "response" && blockBody.startsWith("HTTP/")) {
                    val split = blockBody.indexOf("\r\n\r\n")
                    val splitLf = blockBody.indexOf("\n\n")
                    when {
                        split >= 0 && (splitLf < 0 || split < splitLf) -> blockBody.substring(split + 4)
                        splitLf >= 0 -> blockBody.substring(splitLf + 2)
                        else -> blockBody
                    }
                } else {
                    blockBody
                }
            }
            pos = maxOf(bodyEnd, bodyStart + 1)
        }

        if (htmlBody == null && records == 0) return null
        return WarcPackage(targetUrl, htmlBody ?: "", records)
    }
}
