/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.inspector

import android.content.Context
import org.holo.web.net.TlsNetworkClient
import org.holo.web.storage.DownloadStorage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Thread-safe embedded HAR (HTTP Archive 1.2) session recorder.
 * Captures request/response headers, status codes, DNS/TLS/total timings,
 * resolved server IPs, MIME types, and byte sizes for offline forensics export.
 */
class HarRecorder {

    data class HarEntry(
        val startedIso: String,
        val method: String,
        val url: String,
        val status: Int,
        val statusText: String,
        val reqHeaders: List<Pair<String, String>>,
        val respHeaders: List<Pair<String, String>>,
        val mimeType: String,
        val bodySize: Long,
        val dnsMs: Long,
        val tlsMs: Long,
        val totalMs: Long,
        val serverIp: String,
        val blocked: Boolean = false
    )

    private val entries = ArrayList<HarEntry>()
    private val maxEntries = 250

    companion object {
        private val SENSITIVE_HEADERS = setOf(
            "cookie", "set-cookie", "authorization", "proxy-authorization",
            "x-api-key", "x-auth-token", "x-csrf-token", "x-xsrf-token",
            "x-session-token", "www-authenticate", "proxy-authenticate"
        )

        fun redactHeaderValue(name: String, value: String): String {
            return if (SENSITIVE_HEADERS.contains(name.trim().lowercase(Locale.US))) {
                "[REDACTED]"
            } else {
                value
            }
        }

        fun isoNow(timeMs: Long = System.currentTimeMillis()): String {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            return sdf.format(Date(timeMs))
        }
    }

    @Synchronized
    fun recordResponse(
        method: String,
        response: TlsNetworkClient.HttpResponse,
        startedAtMs: Long = System.currentTimeMillis() - maxOf(0L, response.telemetry.totalFetchMs)
    ) {
        val reqPairs = ArrayList<Pair<String, String>>()
        for (line in response.requestHeadersSummary.split('\n')) {
            val colon = line.indexOf(':')
            if (colon > 0) {
                val k = line.substring(0, colon).trim()
                val v = redactHeaderValue(k, line.substring(colon + 1).trim())
                if (k.isNotEmpty()) reqPairs.add(k to v)
            }
        }
        val respPairs = ArrayList<Pair<String, String>>()
        for ((k, vals) in response.headers) {
            for (v in vals) {
                respPairs.add(k to redactHeaderValue(k, v))
            }
        }
        val t = response.telemetry
        val safeUrl = org.holo.web.security.SecurityPolicy.stripUrlUserInfo(response.finalUrl)
        val entry = HarEntry(
            startedIso = isoNow(startedAtMs),
            method = method.uppercase(Locale.US),
            url = safeUrl,
            status = response.statusCode,
            statusText = response.statusLine.substringAfter(' ', "").substringAfter(' ', response.statusCode.toString()),
            reqHeaders = reqPairs,
            respHeaders = respPairs,
            mimeType = response.contentType.ifEmpty { "application/octet-stream" },
            bodySize = response.bodyBytes.size.toLong(),
            dnsMs = maxOf(0L, t.dnsLatencyMs),
            tlsMs = if (t.isHttps) maxOf(0L, t.tlsHandshakeMs) else -1L,
            totalMs = maxOf(1L, t.totalFetchMs),
            serverIp = t.resolvedIp
        )
        appendEntry(entry)
    }

    @Synchronized
    fun recordFailure(method: String, url: String, errorNote: String, blocked: Boolean = false) {
        val safeUrl = org.holo.web.security.SecurityPolicy.stripUrlUserInfo(url)
        appendEntry(
            HarEntry(
                startedIso = isoNow(),
                method = method.uppercase(Locale.US),
                url = safeUrl,
                status = if (blocked) 0 else 599,
                statusText = errorNote.take(80),
                reqHeaders = emptyList(),
                respHeaders = listOf("X-HoloWeb-Status" to errorNote),
                mimeType = "text/plain",
                bodySize = 0L,
                dnsMs = -1L,
                tlsMs = -1L,
                totalMs = 1L,
                serverIp = "",
                blocked = blocked
            )
        )
    }

    private fun appendEntry(entry: HarEntry) {
        if (entries.size >= maxEntries) {
            entries.removeAt(0)
        }
        entries.add(entry)
    }

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun clear() {
        entries.clear()
    }

    @Synchronized
    fun exportHarJson(browserVersion: String = "1.0"): String {
        val root = JSONObject()
        val log = JSONObject()
        log.put("version", "1.2")
        log.put(
            "creator",
            JSONObject().apply {
                put("name", "HoloWeb Forensics Recorder")
                put("version", browserVersion)
            }
        )
        val harEntries = JSONArray()
        for (e in entries) {
            val reqHeadersArr = JSONArray()
            for ((k, v) in e.reqHeaders) {
                reqHeadersArr.put(JSONObject().apply {
                    put("name", k)
                    put("value", v)
                })
            }
            val respHeadersArr = JSONArray()
            for ((k, v) in e.respHeaders) {
                respHeadersArr.put(JSONObject().apply {
                    put("name", k)
                    put("value", v)
                })
            }
            val reqObj = JSONObject().apply {
                put("method", e.method)
                put("url", e.url)
                put("httpVersion", "HTTP/1.1")
                put("cookies", JSONArray())
                put("headers", reqHeadersArr)
                put("queryString", JSONArray())
                put("headersSize", -1)
                put("bodySize", 0)
            }
            val contentObj = JSONObject().apply {
                put("size", e.bodySize)
                put("mimeType", e.mimeType)
            }
            val respObj = JSONObject().apply {
                put("status", e.status)
                put("statusText", e.statusText)
                put("httpVersion", "HTTP/1.1")
                put("cookies", JSONArray())
                put("headers", respHeadersArr)
                put("content", contentObj)
                put("redirectURL", "")
                put("headersSize", -1)
                put("bodySize", e.bodySize)
            }
            val waitMs = maxOf(0L, e.totalMs - maxOf(0L, e.dnsMs) - maxOf(0L, e.tlsMs))
            val timingsObj = JSONObject().apply {
                put("blocked", if (e.blocked) 0 else -1)
                put("dns", e.dnsMs)
                put("connect", maxOf(0L, e.tlsMs))
                put("ssl", e.tlsMs)
                put("send", 0)
                put("wait", waitMs)
                put("receive", 0)
            }
            harEntries.put(JSONObject().apply {
                put("startedDateTime", e.startedIso)
                put("time", e.totalMs)
                put("request", reqObj)
                put("response", respObj)
                put("cache", JSONObject())
                put("timings", timingsObj)
                if (e.serverIp.isNotEmpty()) {
                    put("serverIPAddress", e.serverIp)
                }
            })
        }
        log.put("entries", harEntries)
        root.put("log", log)
        return root.toString(2)
    }

    fun saveHarFile(context: Context): File {
        val dir = File(DownloadStorage.getLegacyDownloadDir(context), "har_exports")
        if (!dir.exists()) dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(dir, "holoweb_trace_$stamp.har")
        outFile.writeText(exportHarJson(), Charsets.UTF_8)
        return outFile
    }
}
