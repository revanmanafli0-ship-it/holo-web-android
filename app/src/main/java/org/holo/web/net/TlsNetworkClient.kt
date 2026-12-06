/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
@file:Suppress("DEPRECATION")

package org.holo.web.net

import android.util.Base64
import org.holo.web.BrowserPreferences.DnsMode
import org.holo.web.adblock.DomainRadixBlocker
import org.holo.web.engine.Punycode
import org.holo.web.security.SecurityPolicy
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Locale
import java.util.zip.GZIPInputStream
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Independent HTTP/1.1 + TLS 1.3/1.2 (with legacy TLS fallback) client bypassing Android WebView.
 * Captures complete X.509 certificate chains, SPKI SHA-256 hashes, headers, supports DoH/DoT,
 * SOCKS5 Orbot/Tor tunneling, pre-connect Radix adblocking, and streaming binary downloads.
 */
class TlsNetworkClient(
    private val dnsResolver: EncryptedDnsResolver,
    private val adBlocker: DomainRadixBlocker
) {

    data class CertChainEntry(
        val subject: String,
        val issuer: String,
        val notBefore: String,
        val notAfter: String,
        val spkiSha256: String,
        val certSha256: String
    )

    data class TlsTelemetry(
        val isHttps: Boolean,
        val protocolVersion: String,
        val cipherSuite: String,
        val resolvedIp: String,
        val dnsSource: String,
        val usedTorProxy: Boolean,
        val certificates: List<CertChainEntry>,
        val dnsLatencyMs: Long = 0L,
        val tlsHandshakeMs: Long = 0L,
        val totalFetchMs: Long = 0L,
        val proxyEndpoint: String = "",
        val alpnProtocol: String = "",
        val sessionIdHex: String = ""
    )

    data class RedirectHop(
        val hopIndex: Int,
        val url: String,
        val statusCode: Int,
        val statusLine: String,
        val location: String,
        val setCookies: List<String>,
        val latencyMs: Long
    )

    data class PeekResult(
        val finalUrl: String,
        val statusCode: Int,
        val statusLine: String,
        val contentType: String,
        val contentLength: Long,
        val redirectChain: List<String>
    )

    data class HttpResponse(
        val finalUrl: String,
        val statusCode: Int,
        val statusLine: String,
        val headers: Map<String, List<String>>,
        val requestHeadersSummary: String,
        val bodyBytes: ByteArray,
        val contentType: String,
        val telemetry: TlsTelemetry,
        val redirectHops: List<RedirectHop> = emptyList()
    )

    sealed class FetchResult {
        data class PageResponse(val response: HttpResponse) : FetchResult()
        data class DownloadReady(
            val finalUrl: String,
            val statusCode: Int,
            val statusLine: String,
            val headers: Map<String, List<String>>,
            val contentType: String,
            val contentDisposition: String?,
            val contentLength: Long,
            val suggestedFilename: String,
            val telemetry: TlsTelemetry
        ) : FetchResult()
    }

    data class DownloadResult(
        val finalUrl: String,
        val bytesWritten: Long,
        val totalBytes: Long,
        val contentType: String,
        val resumed: Boolean = false
    )

    data class RequestOptions(
        val method: String = "GET",
        val acceptLanguage: String = "en-US,en;q=0.9",
        val userAgent: String = DEFAULT_USER_AGENT,
        val extraHeaders: Map<String, String> = emptyMap(),
        val body: ByteArray? = null,
        val dnsMode: DnsMode = DnsMode.DOH_CLOUDFLARE,
        val useTorProxy: Boolean = false,
        val proxyHost: String = "127.0.0.1",
        val proxyPort: Int = 9050,
        val cookieHeader: String? = null,
        val spkiPins: Map<String, String> = emptyMap(),
        val customDnsMap: Map<String, String> = emptyMap(),
        val hstsManager: org.holo.web.security.HstsPolicyManager? = null,
        val hstsStrict: Boolean = false,
        val timeoutMs: Int = 12_000,
        val tlsPolicy: TlsCompat.TlsPolicy = TlsCompat.TlsPolicy.AUTO,
        val httpsOnlyClearnet: Boolean = false,
        val stripReferer: Boolean = false,
        val allowDnsFallback: Boolean = true,
        val isolatedPoolTag: String = "",
        val onNetworkEvent: ((url: String, host: String, blocked: Boolean, status: String) -> Unit)? = null,
        val onTorRequired: (() -> Pair<String, Int>?)? = null
    )

    class TofuPinMismatchException(
        val host: String,
        val expectedSpkiSha256: String,
        val actualSpkiSha256: String,
        val actualCertSha256: String,
        val subject: String
    ) : IOException("TOFU certificate pin mismatch for $host")

    companion object {
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 4.4.4; HoloWeb/1.0) AppleWebKit/537.36 (KHTML, like Gecko) HoloWeb/1.0 Mobile Safari/537.36"
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64; rv:128.0) Gecko/20100101 Firefox/128.0"
        const val RETRO_ANDROID4_USER_AGENT =
            "Mozilla/5.0 (Linux; U; Android 4.4.4; en-us; Galaxy Nexus Build/KTU84P) AppleWebKit/534.30 (KHTML, like Gecko) Version/4.0 Mobile Safari/534.30"
        const val TEXT_LITE_USER_AGENT =
            "Lynx/2.9.0 libwww-FM/2.14 SSL-MM/1.4.1"
        private const val MAX_REDIRECTS = 6
        private const val MAX_BODY_BYTES = 12 * 1024 * 1024
        private val UTF8: Charset = Charset.forName("UTF-8")

        private val DOWNLOAD_EXTENSIONS = hashSetOf(
            "apk", "aab", "xapk", "apks", "zip", "tar", "gz", "tgz", "xz", "bz2",
            "7z", "rar", "pdf", "epub", "mobi", "djvu", "mp3", "ogg", "flac", "wav",
            "m4a", "mp4", "mkv", "webm", "avi", "iso", "img", "deb", "rpm", "jar",
            "exe", "msi", "dmg", "bin", "torrent", "asc", "sig"
        )

        private val RENDERABLE_MIMES = hashSetOf(
            "text/html", "application/xhtml+xml", "text/plain", "text/xml",
            "application/xml", "application/rss+xml", "application/atom+xml",
            "application/json", "text/css", "application/javascript",
            "text/javascript", "application/x-javascript"
        )

        fun isDownloadableResponse(
            url: String,
            statusCode: Int,
            contentType: String,
            contentDisposition: String?
        ): Boolean {
            if (statusCode !in 200..299) return false
            val disp = contentDisposition?.lowercase(Locale.US) ?: ""
            if (disp.contains("attachment")) return true

            val mime = contentType.substringBefore(';').trim().lowercase(Locale.US)
            if (mime == "application/vnd.android.package-archive") return true
            if (mime == "application/octet-stream" || mime == "application/x-msdownload") return true
            if (mime.startsWith("audio/") || mime.startsWith("video/")) return true
            if (mime == "application/pdf" || mime == "application/zip" ||
                mime == "application/x-zip-compressed" || mime == "application/gzip" ||
                mime == "application/x-gzip" || mime == "application/x-tar" ||
                mime == "application/x-xz" || mime == "application/x-7z-compressed" ||
                mime == "application/x-rar-compressed" || mime == "application/epub+zip"
            ) {
                return true
            }

            if (RENDERABLE_MIMES.contains(mime) || mime.startsWith("text/") || mime.startsWith("image/")) {
                return false
            }

            val ext = extractUrlExtension(url)
            if (ext in DOWNLOAD_EXTENSIONS) return true

            return mime.isNotEmpty() && !mime.contains("html") && !mime.contains("xml")
        }

        fun resolveDownloadFilename(
            url: String,
            contentDisposition: String?,
            contentType: String
        ): String {
            if (!contentDisposition.isNullOrBlank()) {
                val utf8Match = Regex("filename\\*\\s*=\\s*UTF-8''([^;\\r\\n]+)", RegexOption.IGNORE_CASE)
                    .find(contentDisposition)
                if (utf8Match != null) {
                    val decoded = tryDecode(utf8Match.groupValues[1].trim().trim('"'))
                    if (decoded.isNotBlank()) return cleanName(decoded)
                }
                val stdMatch = Regex("filename\\s*=\\s*\"?([^\";\\r\\n]+)\"?", RegexOption.IGNORE_CASE)
                    .find(contentDisposition)
                if (stdMatch != null) {
                    val decoded = tryDecode(stdMatch.groupValues[1].trim())
                    if (decoded.isNotBlank()) return cleanName(decoded)
                }
            }

            val pathSeg = try {
                val p = URI(url).rawPath ?: ""
                val seg = p.substringAfterLast('/')
                tryDecode(seg)
            } catch (_: Throwable) {
                ""
            }
            if (pathSeg.isNotBlank()) {
                return cleanName(pathSeg)
            }

            val mime = contentType.substringBefore(';').trim().lowercase(Locale.US)
            val ext = when (mime) {
                "application/vnd.android.package-archive" -> ".apk"
                "application/pdf" -> ".pdf"
                "application/zip", "application/x-zip-compressed" -> ".zip"
                "application/gzip", "application/x-gzip" -> ".gz"
                else -> ".bin"
            }
            return "download_${System.currentTimeMillis()}$ext"
        }

        private fun extractUrlExtension(url: String): String {
            return try {
                val path = URI(url).path ?: ""
                val name = path.substringAfterLast('/')
                name.substringAfterLast('.', "").lowercase(Locale.US)
            } catch (_: Throwable) {
                ""
            }
        }

        private fun tryDecode(raw: String): String {
            return try {
                URLDecoder.decode(raw, "UTF-8")
            } catch (_: Throwable) {
                raw
            }
        }

        private fun cleanName(raw: String): String {
            val cleaned = raw.substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[\\r\\n\\t\\u0000/:*?\"<>|]"), "_")
                .trim('.', ' ')
            return if (cleaned.isEmpty()) "download_${System.currentTimeMillis()}.bin" else cleaned.take(120)
        }
    }

    private data class PoolKey(
        val scheme: String,
        val host: String,
        val port: Int,
        val useTor: Boolean,
        val proxyHost: String,
        val proxyPort: Int,
        val tlsPolicy: String,
        val spkiPin: String,
        val isolatedPoolTag: String = ""
    )

    private fun isSameOrigin(u1: URI, u2: URI): Boolean {
        val s1 = (u1.scheme ?: "").lowercase(Locale.US)
        val s2 = (u2.scheme ?: "").lowercase(Locale.US)
        if (s1 != s2) return false
        val h1 = (u1.host ?: "").lowercase(Locale.US)
        val h2 = (u2.host ?: "").lowercase(Locale.US)
        if (h1 != h2) return false
        val p1 = if (u1.port > 0) u1.port else if (s1 == "https") 443 else 80
        val p2 = if (u2.port > 0) u2.port else if (s2 == "https") 443 else 80
        return p1 == p2
    }

    private fun prepareTargetUrl(urlStr: String, options: RequestOptions): String {
        var result = urlStr
        if (options.hstsStrict && options.hstsManager != null && !SecurityPolicy.isOnionUrl(result)) {
            result = options.hstsManager.upgradeIfProtected(result).first
        }
        if (options.httpsOnlyClearnet && result.startsWith("http://", ignoreCase = true)) {
            val host = SecurityPolicy.extractHost(result)
            if (!SecurityPolicy.isPrivacyOverlayTld(host) && !SecurityPolicy.isLoopbackHost(host)) {
                result = "https://" + result.substring(7)
            }
        }
        return result
    }

    private fun sanitizeRedirectOptions(
        currentOptions: RequestOptions,
        prevUri: URI,
        nextUrl: String
    ): RequestOptions {
        val nextUri = safeParseUri(nextUrl)
        val crossOrigin = !isSameOrigin(prevUri, nextUri)
        val filteredHeaders = if (crossOrigin || currentOptions.stripReferer) {
            val out = LinkedHashMap<String, String>()
            for ((k, v) in currentOptions.extraHeaders) {
                val lk = k.trim().lowercase(Locale.US)
                if (currentOptions.stripReferer && lk == "referer") continue
                if (crossOrigin && (lk == "cookie" || lk == "authorization" ||
                        lk == "proxy-authorization" || lk == "referer" ||
                        lk == "x-api-key" || lk == "x-auth-token")) {
                    continue
                }
                out[k] = v
            }
            out
        } else {
            currentOptions.extraHeaders
        }
        return currentOptions.copy(
            cookieHeader = if (crossOrigin) null else currentOptions.cookieHeader,
            extraHeaders = filteredHeaders
        )
    }

    private fun upgradeOptionsForOnionRedirectIfNeeded(
        nextUrl: String,
        currentOptions: RequestOptions
    ): RequestOptions {
        val nextHost = SecurityPolicy.extractHost(nextUrl)
        if (!SecurityPolicy.isPrivacyOverlayTld(nextHost) || currentOptions.useTorProxy) {
            return currentOptions
        }
        val endpoint = currentOptions.onTorRequired?.invoke() ?: return currentOptions
        return currentOptions.copy(
            useTorProxy = true,
            proxyHost = endpoint.first,
            proxyPort = endpoint.second,
            timeoutMs = maxOf(currentOptions.timeoutMs, 75_000)
        )
    }

    private class PooledSocket(
        val socket: Socket,
        val inputStream: BufferedInputStream,
        val outputStream: BufferedOutputStream,
        val telemetry: TlsTelemetry,
        var lastUsedNs: Long = System.nanoTime()
    ) {
        fun isExpired(maxIdleNs: Long): Boolean {
            return (System.nanoTime() - lastUsedNs) > maxIdleNs || socket.isClosed || !socket.isConnected
        }
    }

    private class ConnectionPool(
        private val maxIdlePerHost: Int = 8,
        private val maxTotalIdle: Int = 32,
        private val maxIdleNs: Long = 15_000_000_000L
    ) {
        private val pool = HashMap<PoolKey, ArrayList<PooledSocket>>()

        @Synchronized
        fun acquire(key: PoolKey): PooledSocket? {
            val list = pool[key] ?: return null
            val it = list.iterator()
            while (it.hasNext()) {
                val conn = it.next()
                it.remove()
                if (conn.isExpired(maxIdleNs)) {
                    try { conn.socket.close() } catch (_: Throwable) {}
                } else {
                    return conn
                }
            }
            return null
        }

        @Synchronized
        fun release(key: PoolKey, conn: PooledSocket) {
            if (conn.socket.isClosed || !conn.socket.isConnected) {
                try { conn.socket.close() } catch (_: Throwable) {}
                return
            }
            evictExpired()
            var totalCount = 0
            for (l in pool.values) totalCount += l.size
            if (totalCount >= maxTotalIdle) {
                try { conn.socket.close() } catch (_: Throwable) {}
                return
            }
            val list = pool.getOrPut(key) { ArrayList() }
            if (list.size >= maxIdlePerHost) {
                try { conn.socket.close() } catch (_: Throwable) {}
                return
            }
            conn.lastUsedNs = System.nanoTime()
            list.add(conn)
        }

        @Synchronized
        fun evictExpired() {
            val toRemove = ArrayList<PoolKey>()
            for ((k, list) in pool) {
                val it = list.iterator()
                while (it.hasNext()) {
                    val conn = it.next()
                    if (conn.isExpired(maxIdleNs)) {
                        it.remove()
                        try { conn.socket.close() } catch (_: Throwable) {}
                    }
                }
                if (list.isEmpty()) toRemove.add(k)
            }
            for (k in toRemove) pool.remove(k)
        }

        @Synchronized
        fun clear() {
            for (list in pool.values) {
                for (conn in list) {
                    try { conn.socket.close() } catch (_: Throwable) {}
                }
            }
            pool.clear()
        }
    }

    private val connectionPool = ConnectionPool()

    fun clearConnectionPool() {
        connectionPool.clear()
    }

    private data class OpenConnection(
        val socket: Socket,
        val inputStream: BufferedInputStream,
        val outputStream: BufferedOutputStream,
        val scheme: String,
        val uri: URI,
        val reqHeaders: String,
        val telemetry: TlsTelemetry,
        val poolKey: PoolKey,
        val fromPool: Boolean = false
    )

    fun execute(urlStr: String, options: RequestOptions): HttpResponse {
        return when (val res = executeInternal(urlStr, options, detectDownloads = false)) {
            is FetchResult.PageResponse -> res.response
            is FetchResult.DownloadReady -> throw IOException("Unexpected download result")
        }
    }

    fun executePageOrInspectDownload(urlStr: String, options: RequestOptions): FetchResult {
        return executeInternal(urlStr, options, detectDownloads = true)
    }

    private fun safeParseUri(rawUrl: String): URI {
        return try {
            URI(rawUrl)
        } catch (_: Throwable) {
            val sanitized = rawUrl.trim()
                .replace(" ", "%20")
                .replace("[", "%5B")
                .replace("]", "%5D")
                .replace("{", "%7B")
                .replace("}", "%7D")
                .replace("|", "%7C")
                .replace("\\", "%5C")
                .replace("^", "%5E")
                .replace("`", "%60")
            try {
                URI(sanitized)
            } catch (e: Throwable) {
                throw IOException("Invalid URL: $rawUrl", e)
            }
        }
    }

    internal fun resolveRedirectUrl(baseUri: URI, rawLocation: String): String {
        val loc = rawLocation.trim()
        if (loc.isEmpty()) throw IOException("Empty redirect location")
        return try {
            baseUri.resolve(loc).toString()
        } catch (_: Throwable) {
            val sanitizedLoc = loc
                .replace(" ", "%20")
                .replace("[", "%5B")
                .replace("]", "%5D")
                .replace("{", "%7B")
                .replace("}", "%7D")
                .replace("|", "%7C")
                .replace("\\", "%5C")
                .replace("^", "%5E")
                .replace("`", "%60")
            try {
                baseUri.resolve(sanitizedLoc).toString()
            } catch (e: Throwable) {
                throw IOException("Malformed redirect location: $loc", e)
            }
        }
    }

    fun peekLink(urlStr: String, options: RequestOptions): PeekResult {
        var currentUrl = prepareTargetUrl(urlStr, options)
        val chain = ArrayList<String>()
        var redirects = 0
        val effectiveTimeout = if (options.useTorProxy || SecurityPolicy.isOnionUrl(urlStr)) {
            maxOf(options.timeoutMs, 75_000)
        } else {
            minOf(options.timeoutMs, 8000)
        }
        var headOpts = options.copy(method = "HEAD", body = null, timeoutMs = effectiveTimeout)
        while (true) {
            val conn = connectAndSendRequest(currentUrl, headOpts, acceptEncoding = "identity")
            try {
                val hdrs = readStatusAndHeaders(conn.socket.getInputStream())
                val status = hdrs.statusCode
                chain.add("HTTP $status -> $currentUrl")
                if ((status == 301 || status == 302 || status == 303 || status == 307 || status == 308) && redirects < 5) {
                    val loc = hdrs.headers["location"]?.firstOrNull()?.trim()
                    if (!loc.isNullOrEmpty()) {
                        var nextUrl = resolveRedirectUrl(conn.uri, loc)
                        val nextLower = nextUrl.lowercase(Locale.US)
                        if (!nextLower.startsWith("http://") && !nextLower.startsWith("https://")) {
                            throw IOException("Blocked unsafe redirect scheme")
                        }
                        if (headOpts.hstsStrict && headOpts.hstsManager != null && !SecurityPolicy.isOnionUrl(nextUrl)) {
                            nextUrl = headOpts.hstsManager!!.upgradeIfProtected(nextUrl).first
                        }
                        if (headOpts.httpsOnlyClearnet && nextUrl.startsWith("http://", ignoreCase = true)) {
                            val nextHost = SecurityPolicy.extractHost(nextUrl)
                            if (!SecurityPolicy.isPrivacyOverlayTld(nextHost) && !SecurityPolicy.isLoopbackHost(nextHost)) {
                                throw IOException("Blocked plaintext HTTP redirect in Security Enhancement Mode")
                            }
                        }
                        headOpts = upgradeOptionsForOnionRedirectIfNeeded(
                            nextUrl,
                            sanitizeRedirectOptions(headOpts, conn.uri, nextUrl)
                        )
                        currentUrl = nextUrl
                        redirects++
                        continue
                    }
                }
                val ctype = hdrs.headers["content-type"]?.firstOrNull() ?: "unknown"
                val clen = hdrs.headers["content-length"]?.firstOrNull()?.toLongOrNull() ?: -1L
                return PeekResult(currentUrl, status, hdrs.statusLine, ctype, clen, chain)
            } finally {
                try { conn.socket.close() } catch (_: Throwable) {}
            }
        }
    }

    fun traceRedirects(
        urlStr: String,
        options: RequestOptions,
        isCancelled: () -> Boolean = { false }
    ): List<RedirectHop> {
        var currentUrl = prepareTargetUrl(urlStr, options)
        val hops = ArrayList<RedirectHop>()
        val effectiveTimeout = if (options.useTorProxy || SecurityPolicy.isOnionUrl(currentUrl)) {
            maxOf(options.timeoutMs, 75_000)
        } else {
            minOf(options.timeoutMs, 8000)
        }
        var probeOpts = options.copy(method = "GET", body = null, timeoutMs = effectiveTimeout)
        for (hopIndex in 0..MAX_REDIRECTS + 2) {
            if (isCancelled()) throw InterruptedException("Cancelled")
            val hopStartNs = System.nanoTime()
            val conn = connectAndSendRequest(currentUrl, probeOpts, acceptEncoding = "identity")
            try {
                val hdrs = readStatusAndHeaders(conn.socket.getInputStream())
                val status = hdrs.statusCode
                val loc = hdrs.headers["location"]?.firstOrNull()?.trim() ?: ""
                val cookies = hdrs.headers["set-cookie"] ?: emptyList()
                val latency = maxOf(0L, (System.nanoTime() - hopStartNs) / 1_000_000L)
                hops.add(
                    RedirectHop(
                        hopIndex = hopIndex + 1,
                        url = currentUrl,
                        statusCode = status,
                        statusLine = hdrs.statusLine,
                        location = loc,
                        setCookies = cookies,
                        latencyMs = latency
                    )
                )
                if ((status == 301 || status == 302 || status == 303 || status == 307 || status == 308) &&
                    loc.isNotEmpty() && hopIndex < MAX_REDIRECTS + 2
                ) {
                    var nextUrl = resolveRedirectUrl(conn.uri, loc)
                    val nextLower = nextUrl.lowercase(Locale.US)
                    if (!nextLower.startsWith("http://") && !nextLower.startsWith("https://")) {
                        break
                    }
                    if (probeOpts.hstsStrict && probeOpts.hstsManager != null && !SecurityPolicy.isOnionUrl(nextUrl)) {
                        val (upgraded, didUpgrade) = probeOpts.hstsManager!!.upgradeIfProtected(nextUrl)
                        if (didUpgrade) nextUrl = upgraded
                    }
                    if (probeOpts.httpsOnlyClearnet && nextUrl.startsWith("http://", ignoreCase = true)) {
                        val nextHost = SecurityPolicy.extractHost(nextUrl)
                        if (!SecurityPolicy.isPrivacyOverlayTld(nextHost) && !SecurityPolicy.isLoopbackHost(nextHost)) {
                            throw IOException("Blocked plaintext HTTP redirect in Security Enhancement Mode")
                        }
                    }
                    probeOpts = upgradeOptionsForOnionRedirectIfNeeded(
                        nextUrl,
                        sanitizeRedirectOptions(probeOpts, conn.uri, nextUrl)
                    )
                    currentUrl = nextUrl
                } else {
                    break
                }
            } finally {
                try { conn.socket.close() } catch (_: Throwable) {}
            }
        }
        return hops
    }

    fun streamDownload(
        urlStr: String,
        options: RequestOptions,
        outputStream: OutputStream,
        isCancelled: () -> Boolean,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit,
        maxBytesPerSec: Int = 0
    ): DownloadResult {
        return streamDownloadInternal(
            urlStr = urlStr,
            options = options,
            startOffsetBytes = 0L,
            maxBytesPerSec = maxBytesPerSec,
            openStreamForResponse = { _, _, _ -> outputStream },
            closeStreamAfterAttempt = false,
            isCancelled = isCancelled,
            onProgress = onProgress
        )
    }

    fun streamResumableDownload(
        urlStr: String,
        options: RequestOptions,
        partFile: java.io.File,
        startOffsetBytes: Long,
        maxBytesPerSec: Int,
        isCancelled: () -> Boolean,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): DownloadResult {
        return streamDownloadInternal(
            urlStr = urlStr,
            options = options,
            startOffsetBytes = maxOf(0L, startOffsetBytes),
            maxBytesPerSec = maxBytesPerSec,
            openStreamForResponse = { _, _, resumed ->
                java.io.FileOutputStream(partFile, resumed)
            },
            closeStreamAfterAttempt = true,
            isCancelled = isCancelled,
            onProgress = onProgress
        )
    }

    private fun streamDownloadInternal(
        urlStr: String,
        options: RequestOptions,
        startOffsetBytes: Long,
        maxBytesPerSec: Int,
        openStreamForResponse: (statusCode: Int, totalBytes: Long, resumed: Boolean) -> OutputStream,
        closeStreamAfterAttempt: Boolean,
        isCancelled: () -> Boolean,
        onProgress: (bytesRead: Long, totalBytes: Long) -> Unit
    ): DownloadResult {
        var currentUrl = prepareTargetUrl(urlStr, options)
        var redirects = 0
        val extraWithRange = LinkedHashMap<String, String>(options.extraHeaders)
        if (startOffsetBytes > 0L) {
            extraWithRange["Range"] = "bytes=$startOffsetBytes-"
        }
        var dlOptions = options.copy(
            extraHeaders = extraWithRange,
            timeoutMs = if (options.useTorProxy || SecurityPolicy.isOnionUrl(currentUrl)) {
                maxOf(options.timeoutMs, 75_000)
            } else {
                maxOf(options.timeoutMs, 30_000)
            }
        )
        while (true) {
            if (isCancelled()) throw InterruptedException("Cancelled")
            val conn = connectAndSendRequest(currentUrl, dlOptions, acceptEncoding = "identity", allowReuse = false)
            try {
                val inp = conn.inputStream
                val headerBlock = readStatusAndHeaders(inp)
                val status = headerBlock.statusCode
                if ((status == 301 || status == 302 || status == 303 || status == 307 || status == 308) &&
                    redirects < MAX_REDIRECTS
                ) {
                    val loc = headerBlock.headers["location"]?.firstOrNull()?.trim()
                    if (!loc.isNullOrEmpty()) {
                        var nextUrl = resolveRedirectUrl(conn.uri, loc)
                        val nextLower = nextUrl.lowercase(Locale.US)
                        if (!nextLower.startsWith("http://") && !nextLower.startsWith("https://")) {
                            throw IOException("Blocked unsafe redirect scheme")
                        }
                        if (dlOptions.hstsStrict && dlOptions.hstsManager != null && !SecurityPolicy.isOnionUrl(nextUrl)) {
                            nextUrl = dlOptions.hstsManager!!.upgradeIfProtected(nextUrl).first
                        }
                        if (dlOptions.httpsOnlyClearnet && nextUrl.startsWith("http://", ignoreCase = true)) {
                            val nextHost = SecurityPolicy.extractHost(nextUrl)
                            if (!SecurityPolicy.isPrivacyOverlayTld(nextHost) && !SecurityPolicy.isLoopbackHost(nextHost)) {
                                throw IOException("Blocked plaintext HTTP redirect in Security Enhancement Mode")
                            }
                        }
                        dlOptions = upgradeOptionsForOnionRedirectIfNeeded(
                            nextUrl,
                            sanitizeRedirectOptions(dlOptions, conn.uri, nextUrl)
                        )
                        currentUrl = nextUrl
                        redirects++
                        continue
                    }
                }
                if (status !in 200..299) {
                    throw IOException("HTTP ${headerBlock.statusLine}")
                }

                val transferEnc = headerBlock.headers["transfer-encoding"]?.firstOrNull()?.lowercase(Locale.US) ?: ""
                val contentLen = headerBlock.headers["content-length"]?.firstOrNull()?.toLongOrNull() ?: -1L
                val ctype = headerBlock.headers["content-type"]?.firstOrNull() ?: "application/octet-stream"
                val contentEncoding = headerBlock.headers["content-encoding"]?.firstOrNull()?.lowercase(Locale.US) ?: ""
                val contentRange = headerBlock.headers["content-range"]?.firstOrNull()

                val isResumed = (status == 206 && startOffsetBytes > 0L)
                val baseOffset = if (isResumed) startOffsetBytes else 0L
                val resolvedTotal = if (isResumed) {
                    parseContentRangeTotal(contentRange)
                        ?: if (contentLen >= 0L) baseOffset + contentLen else -1L
                } else {
                    contentLen
                }

                val targetOut = openStreamForResponse(status, resolvedTotal, isResumed)
                try {
                    val newlyWritten = when {
                        transferEnc.contains("chunked") -> {
                            if (contentEncoding.contains("gzip")) {
                                val compressed = readChunkedBody(inp, Int.MAX_VALUE)
                                var total = 0L
                                GZIPInputStream(compressed.inputStream()).use { gis ->
                                    total = copyStream(gis, targetOut, resolvedTotal, baseOffset, maxBytesPerSec, isCancelled, onProgress)
                                }
                                total
                            } else {
                                streamChunkedBody(inp, targetOut, baseOffset, maxBytesPerSec, isCancelled, onProgress)
                            }
                        }
                        contentLen >= 0L -> streamFixedLength(inp, contentLen, resolvedTotal, targetOut, baseOffset, maxBytesPerSec, isCancelled, onProgress)
                        else -> streamUntilEof(inp, targetOut, baseOffset, maxBytesPerSec, isCancelled, onProgress)
                    }
                    targetOut.flush()
                    val totalDownloaded = baseOffset + newlyWritten
                    return DownloadResult(
                        finalUrl = currentUrl,
                        bytesWritten = totalDownloaded,
                        totalBytes = if (resolvedTotal >= 0L) resolvedTotal else totalDownloaded,
                        contentType = ctype,
                        resumed = isResumed
                    )
                } finally {
                    if (closeStreamAfterAttempt) {
                        try { targetOut.close() } catch (_: Throwable) {}
                    }
                }
            } finally {
                try { conn.socket.close() } catch (_: Throwable) {}
            }
        }
    }

    private fun parseContentRangeTotal(headerVal: String?): Long? {
        if (headerVal.isNullOrBlank()) return null
        val slash = headerVal.lastIndexOf('/')
        if (slash < 0 || slash + 1 >= headerVal.length) return null
        val totalPart = headerVal.substring(slash + 1).trim()
        if (totalPart == "*") return null
        return totalPart.toLongOrNull()
    }

    private fun executeInternal(
        urlStr: String,
        options: RequestOptions,
        detectDownloads: Boolean
    ): FetchResult {
        val fetchStartNs = System.nanoTime()
        val isTorOrOnion = options.useTorProxy || SecurityPolicy.isOnionUrl(urlStr)
        var hopTimeoutMs = if (isTorOrOnion) maxOf(options.timeoutMs, 75_000) else maxOf(500, options.timeoutMs)
        var overallBudgetMs = maxOf(hopTimeoutMs.toLong() * 2L, hopTimeoutMs.toLong() + 4_000L)
        var deadlineNs = fetchStartNs + overallBudgetMs * 1_000_000L
        var currentUrl = prepareTargetUrl(urlStr, options)
        var activeOptions = options
        var redirects = 0
        val hops = ArrayList<RedirectHop>()
        while (true) {
            val remainingMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).toInt()
            if (remainingMs <= 0) {
                throw java.net.SocketTimeoutException("Request exceeded ${overallBudgetMs}ms deadline")
            }
            val hopStartNs = System.nanoTime()
            val hopOptions = activeOptions.copy(timeoutMs = minOf(hopTimeoutMs, remainingMs))
            var conn = connectAndSendRequest(currentUrl, hopOptions, acceptEncoding = "gzip", allowReuse = !detectDownloads)
            var connectionReleasedOrClosed = false
            try {
                var headerBlock: ParsedHeaders
                try {
                    headerBlock = readStatusAndHeaders(conn.inputStream, deadlineNs)
                } catch (t: Throwable) {
                    if (conn.fromPool && (t is EOFException || t is SocketException || t is IOException) &&
                        (options.method == "GET" || options.method == "HEAD")
                    ) {
                        try { conn.socket.close() } catch (_: Throwable) {}
                        conn = connectAndSendRequest(currentUrl, hopOptions, acceptEncoding = "gzip", allowReuse = false)
                        headerBlock = readStatusAndHeaders(conn.inputStream, deadlineNs)
                    } else {
                        throw t
                    }
                }

                val status = headerBlock.statusCode
                if (conn.scheme == "https") {
                    options.hstsManager?.recordFromHeader(conn.uri.host ?: "", headerBlock.headers["strict-transport-security"])
                }
                val hopLoc = headerBlock.headers["location"]?.firstOrNull()?.trim() ?: ""
                val hopCookies = headerBlock.headers["set-cookie"] ?: emptyList()
                val hopLatency = maxOf(0L, (System.nanoTime() - hopStartNs) / 1_000_000L)
                hops.add(
                    RedirectHop(
                        hopIndex = hops.size + 1,
                        url = currentUrl,
                        statusCode = status,
                        statusLine = headerBlock.statusLine,
                        location = hopLoc,
                        setCookies = hopCookies,
                        latencyMs = hopLatency
                    )
                )
                activeOptions.onNetworkEvent?.invoke(
                    currentUrl,
                    conn.uri.host ?: "",
                    false,
                    headerBlock.statusLine
                )
                if ((status == 301 || status == 302 || status == 303 || status == 307 || status == 308) &&
                    redirects < MAX_REDIRECTS
                ) {
                    if (hopLoc.isNotEmpty()) {
                        var nextUrl = resolveRedirectUrl(conn.uri, hopLoc)
                        val nextLower = nextUrl.lowercase(Locale.US)
                        if (!nextLower.startsWith("http://") && !nextLower.startsWith("https://")) {
                            throw IOException("Blocked unsafe redirect scheme")
                        }
                        if (options.hstsStrict && options.hstsManager != null && !SecurityPolicy.isOnionUrl(nextUrl)) {
                            val (upgraded, didUpgrade) = options.hstsManager.upgradeIfProtected(nextUrl)
                            if (didUpgrade) nextUrl = upgraded
                        }
                        if (activeOptions.httpsOnlyClearnet && nextUrl.startsWith("http://", ignoreCase = true)) {
                            val nextHost = SecurityPolicy.extractHost(nextUrl)
                            if (!SecurityPolicy.isPrivacyOverlayTld(nextHost) && !SecurityPolicy.isLoopbackHost(nextHost)) {
                                throw IOException("Blocked plaintext HTTP redirect in Security Enhancement Mode")
                            }
                        }
                        val wasTor = activeOptions.useTorProxy
                        activeOptions = upgradeOptionsForOnionRedirectIfNeeded(
                            nextUrl,
                            sanitizeRedirectOptions(activeOptions, conn.uri, nextUrl)
                        )
                        if (!wasTor && activeOptions.useTorProxy) {
                            hopTimeoutMs = maxOf(hopTimeoutMs, 75_000)
                            overallBudgetMs = maxOf(overallBudgetMs, hopTimeoutMs.toLong() * 2L)
                            deadlineNs = maxOf(deadlineNs, System.nanoTime() + hopTimeoutMs.toLong() * 1_500_000L)
                        }
                        if (status == 301 || status == 302 || status == 303) {
                            activeOptions = activeOptions.copy(method = "GET", body = null)
                        }
                        currentUrl = nextUrl
                        redirects++
                        try { conn.socket.close() } catch (_: Throwable) {}
                        connectionReleasedOrClosed = true
                        continue
                    }
                }

                val ctype = headerBlock.headers["content-type"]?.firstOrNull() ?: "text/html; charset=utf-8"
                val cdisp = headerBlock.headers["content-disposition"]?.firstOrNull()
                val contentLen = headerBlock.headers["content-length"]?.firstOrNull()?.toLongOrNull() ?: -1L
                val totalMs = maxOf(0L, (System.nanoTime() - fetchStartNs) / 1_000_000L)
                val finalTelemetry = conn.telemetry.copy(totalFetchMs = totalMs)

                if (detectDownloads && isDownloadableResponse(currentUrl, status, ctype, cdisp)) {
                    val filename = resolveDownloadFilename(currentUrl, cdisp, ctype)
                    connectionReleasedOrClosed = true
                    return FetchResult.DownloadReady(
                        finalUrl = currentUrl,
                        statusCode = status,
                        statusLine = headerBlock.statusLine,
                        headers = headerBlock.headers,
                        contentType = ctype,
                        contentDisposition = cdisp,
                        contentLength = contentLen,
                        suggestedFilename = filename,
                        telemetry = finalTelemetry
                    )
                }

                val rawBody = if (options.method.equals("HEAD", ignoreCase = true) || status == 204 || status == 304) {
                    ByteArray(0)
                } else {
                    val transferEnc = headerBlock.headers["transfer-encoding"]?.firstOrNull()?.lowercase(Locale.US) ?: ""
                    val cappedLen = if (contentLen >= 0L) minOf(contentLen, MAX_BODY_BYTES.toLong()).toInt() else -1
                    when {
                        transferEnc.contains("chunked") -> readChunkedBody(conn.inputStream, MAX_BODY_BYTES, deadlineNs)
                        cappedLen >= 0 -> readFixedLength(conn.inputStream, cappedLen, deadlineNs)
                        else -> readUntilEof(conn.inputStream, deadlineNs)
                    }
                }

                val canReuse = (!detectDownloads && status != 101 &&
                    headerBlock.headers["connection"]?.firstOrNull()?.contains("close", ignoreCase = true) != true &&
                    headerBlock.headers["proxy-connection"]?.firstOrNull()?.contains("close", ignoreCase = true) != true &&
                    (contentLen >= 0L || headerBlock.headers["transfer-encoding"]?.firstOrNull()?.contains("chunked", ignoreCase = true) == true))

                if (canReuse) {
                    connectionPool.release(
                        conn.poolKey,
                        PooledSocket(conn.socket, conn.inputStream, conn.outputStream, conn.telemetry)
                    )
                } else {
                    try { conn.socket.close() } catch (_: Throwable) {}
                }
                connectionReleasedOrClosed = true

                val contentEncoding = headerBlock.headers["content-encoding"]?.firstOrNull()?.lowercase(Locale.US) ?: ""
                val decodedBytes = when {
                    rawBody.isEmpty() -> rawBody
                    contentEncoding.contains("gzip") -> decompressGzip(rawBody)
                    contentEncoding.contains("deflate") -> decompressDeflate(rawBody)
                    else -> rawBody
                }

                val finalMs = maxOf(0L, (System.nanoTime() - fetchStartNs) / 1_000_000L)
                return FetchResult.PageResponse(
                    HttpResponse(
                        finalUrl = currentUrl,
                        statusCode = status,
                        statusLine = headerBlock.statusLine,
                        headers = headerBlock.headers,
                        requestHeadersSummary = conn.reqHeaders,
                        bodyBytes = decodedBytes,
                        contentType = ctype,
                        telemetry = finalTelemetry.copy(totalFetchMs = finalMs),
                        redirectHops = hops
                    )
                )
            } finally {
                if (!connectionReleasedOrClosed) {
                    try { conn.socket.close() } catch (_: Throwable) {}
                }
            }
        }
    }

    private fun connectAndSendRequest(
        currentUrl: String,
        options: RequestOptions,
        acceptEncoding: String,
        allowReuse: Boolean = true
    ): OpenConnection {
        val uri = safeParseUri(currentUrl)
        val scheme = (uri.scheme ?: "https").lowercase(Locale.US)
        val rawHost = uri.host ?: throw IOException("Missing host in URL: $currentUrl")
        val asciiHost = Punycode.domainToAscii(rawHost)
        if (SecurityPolicy.isPrivacyOverlayTld(asciiHost) && !options.useTorProxy) {
            throw IOException("Privacy overlay domain ($asciiHost) requires active Tor SOCKS5 proxy")
        }
        if (options.httpsOnlyClearnet && scheme == "http" &&
            !SecurityPolicy.isPrivacyOverlayTld(asciiHost) &&
            !SecurityPolicy.isLoopbackHost(asciiHost)
        ) {
            throw IOException("Blocked plaintext HTTP in Security Enhancement Mode: $asciiHost")
        }
        if (adBlocker.isBlocked(asciiHost)) {
            options.onNetworkEvent?.invoke(currentUrl, asciiHost, true, "Blocked by Radix AdBlocker")
            throw BlockedDomainException(asciiHost)
        }
        val uriPort = if (uri.port > 0) uri.port else if (scheme == "https") 443 else 80
        val path = buildString {
            append(if (uri.rawPath.isNullOrEmpty()) "/" else uri.rawPath)
            if (!uri.rawQuery.isNullOrEmpty()) append('?').append(uri.rawQuery)
        }

        val poolKey = PoolKey(
            scheme = scheme,
            host = asciiHost,
            port = uriPort,
            useTor = options.useTorProxy,
            proxyHost = if (options.useTorProxy) options.proxyHost else "",
            proxyPort = if (options.useTorProxy) options.proxyPort else 0,
            tlsPolicy = options.tlsPolicy.name,
            spkiPin = options.spkiPins[asciiHost] ?: "",
            isolatedPoolTag = options.isolatedPoolTag
        )

        val headerMap = LinkedHashMap<String, Pair<String, String>>()
        fun putHeader(name: String, value: String) {
            val cleanName = name.replace(Regex("[\\r\\n\\u0000:]"), "").trim()
            val cleanVal = value.replace(Regex("[\\r\\n\\u0000]"), "").trim()
            if (cleanName.isNotEmpty()) {
                headerMap[cleanName.lowercase(Locale.US)] = cleanName to cleanVal
            }
        }
        val hostVal = if ((scheme == "https" && uriPort != 443) || (scheme == "http" && uriPort != 80)) {
            "$asciiHost:$uriPort"
        } else {
            asciiHost
        }
        putHeader("Host", hostVal)
        putHeader("User-Agent", options.userAgent)
        putHeader("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8")
        putHeader("Accept-Language", options.acceptLanguage)
        putHeader("Accept-Encoding", acceptEncoding)
        if (allowReuse) {
            putHeader("Connection", "keep-alive")
            putHeader("Keep-Alive", "timeout=15, max=100")
        } else {
            putHeader("Connection", "close")
        }
        if (!options.cookieHeader.isNullOrEmpty()) {
            putHeader("Cookie", options.cookieHeader)
        }
        for ((k, v) in options.extraHeaders) {
            if (options.stripReferer && k.trim().equals("referer", ignoreCase = true)) continue
            putHeader(k, v)
        }
        if (options.body != null) {
            putHeader("Content-Length", options.body.size.toString())
        }

        val reqBuilder = StringBuilder()
        reqBuilder.append(options.method).append(' ').append(path).append(" HTTP/1.1\r\n")
        for ((_, pair) in headerMap) {
            reqBuilder.append(pair.first).append(": ").append(pair.second).append("\r\n")
        }
        reqBuilder.append("\r\n")
        val reqHeaderStr = reqBuilder.toString()
        val reqHeaderBytes = reqHeaderStr.toByteArray(UTF8)

        // Try pooled connection first if allowed
        if (allowReuse) {
            val pooled = connectionPool.acquire(poolKey)
            if (pooled != null) {
                try {
                    pooled.socket.soTimeout = options.timeoutMs
                    pooled.outputStream.write(reqHeaderBytes)
                    if (options.body != null) {
                        pooled.outputStream.write(options.body)
                    }
                    pooled.outputStream.flush()
                    return OpenConnection(
                        socket = pooled.socket,
                        inputStream = pooled.inputStream,
                        outputStream = pooled.outputStream,
                        scheme = scheme,
                        uri = uri,
                        reqHeaders = reqHeaderStr,
                        telemetry = pooled.telemetry.copy(dnsLatencyMs = 0L, tlsHandshakeMs = 0L),
                        poolKey = poolKey,
                        fromPool = true
                    )
                } catch (t: Throwable) {
                    try { pooled.socket.close() } catch (_: Throwable) {}
                    if (options.method != "GET" && options.method != "HEAD") {
                        throw t
                    }
                }
            }
        }

        val proxyEp = "${options.proxyHost}:${options.proxyPort}"
        val customRaw = options.customDnsMap[asciiHost.lowercase(Locale.US)]
        var targetPort = uriPort
        val dns = if (!customRaw.isNullOrBlank()) {
            val (ip, overridePort) = dnsResolver.parseOverrideTarget(customRaw)
            if (overridePort != null) targetPort = overridePort
            EncryptedDnsResolver.DnsResult(ip, "Custom Hosts Override", 0L)
        } else if (options.useTorProxy) {
            EncryptedDnsResolver.DnsResult(proxyEp, "SOCKS5 Remote DNS", 0L)
        } else {
            dnsResolver.resolve(asciiHost, options.dnsMode, options.customDnsMap, allowSystemFallback = options.allowDnsFallback)
        }

        if (dns.ipAddress == "0.0.0.0" || dns.ipAddress == "::") {
            options.onNetworkEvent?.invoke(currentUrl, asciiHost, true, "Sinkholed by Local Hosts (0.0.0.0)")
            throw BlockedDomainException(asciiHost)
        }

        val socket: Socket = if (options.useTorProxy) {
            Socks5SocketFactory.connectThroughSocks5(
                options.proxyHost, options.proxyPort, asciiHost, targetPort, options.timeoutMs
            )
        } else {
            Socket().apply {
                tcpNoDelay = true
                soTimeout = options.timeoutMs
                connect(InetSocketAddress(dns.ipAddress, targetPort), options.timeoutMs)
            }
        }
        socket.tcpNoDelay = true

        var tlsProtocol = "Plaintext HTTP"
        var cipherSuite = "None"
        var alpnProto = ""
        var sessionIdHex = ""
        var tlsHandshakeMs = 0L
        var certEntries: List<CertChainEntry> = emptyList()
        val activeSocket: Socket

        if (scheme == "https") {
            val isOnion = SecurityPolicy.isOnionHost(asciiHost)
            val factory = if (isOnion) {
                TlsCompat.createOnionTofuSocketFactory()
            } else {
                SSLSocketFactory.getDefault() as SSLSocketFactory
            }
            val ssl = factory.createSocket(socket, asciiHost, targetPort, true) as SSLSocket
            ssl.tcpNoDelay = true
            ssl.soTimeout = options.timeoutMs
            val hs0 = System.nanoTime()
            TlsCompat.configureAndHandshake(ssl, asciiHost, options.tlsPolicy, verifyHostname = !isOnion)
            tlsHandshakeMs = maxOf(0L, (System.nanoTime() - hs0) / 1_000_000L)

            tlsProtocol = ssl.session.protocol ?: "TLS"
            cipherSuite = ssl.session.cipherSuite ?: "Unknown"
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                alpnProto = Api29AlpnHelper.getAlpn(ssl)
            }
            sessionIdHex = try {
                ssl.session.id?.take(16)?.joinToString("") { "%02X".format(it) } ?: ""
            } catch (_: Throwable) { "" }
            val certs = ssl.session.peerCertificates.filterIsInstance<X509Certificate>()
            certEntries = certs.map { toCertEntry(it) }

            val expectedPin = options.spkiPins[asciiHost]
            if (!expectedPin.isNullOrEmpty() && certEntries.none { it.spkiSha256 == expectedPin }) {
                val leaf = certEntries.firstOrNull()
                try { ssl.close() } catch (_: Throwable) {}
                throw TofuPinMismatchException(
                    host = asciiHost,
                    expectedSpkiSha256 = expectedPin,
                    actualSpkiSha256 = leaf?.spkiSha256 ?: "unknown",
                    actualCertSha256 = leaf?.certSha256 ?: "unknown",
                    subject = leaf?.subject ?: asciiHost
                )
            }
            activeSocket = ssl
        } else {
            activeSocket = socket
        }

        try {
            val out = BufferedOutputStream(activeSocket.getOutputStream(), 16384)
            val inp = BufferedInputStream(activeSocket.getInputStream(), 16384)
            out.write(reqHeaderBytes)
            if (options.body != null) {
                out.write(options.body)
            }
            out.flush()

            val telemetry = TlsTelemetry(
                isHttps = (scheme == "https"),
                protocolVersion = tlsProtocol,
                cipherSuite = cipherSuite,
                resolvedIp = dns.ipAddress,
                dnsSource = dns.sourceLabel,
                usedTorProxy = options.useTorProxy,
                certificates = certEntries,
                dnsLatencyMs = dns.latencyMs,
                tlsHandshakeMs = tlsHandshakeMs,
                totalFetchMs = 0L,
                proxyEndpoint = if (options.useTorProxy) proxyEp else "",
                alpnProtocol = alpnProto,
                sessionIdHex = sessionIdHex
            )
            return OpenConnection(
                socket = activeSocket,
                inputStream = inp,
                outputStream = out,
                scheme = scheme,
                uri = uri,
                reqHeaders = reqHeaderStr,
                telemetry = telemetry,
                poolKey = poolKey,
                fromPool = false
            )
        } catch (t: Throwable) {
            try { activeSocket.close() } catch (_: Throwable) {}
            throw t
        }
    }

    private data class ParsedHeaders(
        val statusCode: Int,
        val statusLine: String,
        val headers: Map<String, List<String>>
    )

    private fun checkDeadline(deadlineNs: Long) {
        if (deadlineNs > 0L && System.nanoTime() > deadlineNs) {
            throw java.net.SocketTimeoutException("HTTP read deadline exceeded")
        }
    }

    private fun readStatusAndHeaders(inp: InputStream, deadlineNs: Long = -1L): ParsedHeaders {
        checkDeadline(deadlineNs)
        val statusLine = readAsciiLineOrNull(inp, deadlineNs) ?: throw EOFException("Empty HTTP response")
        val parts = statusLine.split(' ', limit = 3)
        val statusCode = if (parts.size >= 2) parts[1].toIntOrNull() ?: 200 else 200

        val headers = LinkedHashMap<String, MutableList<String>>()
        var lineCount = 0
        while (lineCount < 256) {
            checkDeadline(deadlineNs)
            val line = readAsciiLineOrNull(inp, deadlineNs) ?: break
            if (line.isEmpty()) break
            lineCount++
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase(Locale.US)
                val valStr = line.substring(colon + 1).trim()
                headers.getOrPut(key) { ArrayList(1) }.add(valStr)
            }
        }
        return ParsedHeaders(statusCode, statusLine, headers)
    }

    private fun readAsciiLineOrNull(inp: InputStream, deadlineNs: Long = -1L): String? {
        val baos = ByteArrayOutputStream(128)
        var readAny = false
        while (true) {
            checkDeadline(deadlineNs)
            val b = inp.read()
            if (b < 0) {
                return if (!readAny) null else String(baos.toByteArray(), UTF8)
            }
            readAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) {
                if (baos.size() >= 16384) throw IOException("HTTP header line too long")
                baos.write(b)
            }
        }
        return String(baos.toByteArray(), UTF8)
    }

    private fun readChunkedBody(inp: InputStream, maxBytes: Int, deadlineNs: Long = -1L): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            checkDeadline(deadlineNs)
            val sizeLine = readAsciiLineOrNull(inp, deadlineNs)?.trim() ?: break
            val semi = sizeLine.indexOf(';')
            val hex = if (semi >= 0) sizeLine.substring(0, semi).trim() else sizeLine
            if (hex.isEmpty()) continue
            val chunkSize = hex.toIntOrNull(16) ?: break
            if (chunkSize <= 0) break
            val toRead = minOf(chunkSize, maxBytes - out.size())
            if (toRead <= 0) break
            val chunk = readFixedLength(inp, toRead, deadlineNs)
            out.write(chunk)
            readAsciiLineOrNull(inp, deadlineNs) // trailing CRLF
            if (out.size() >= maxBytes || chunk.size < toRead) break
        }
        return out.toByteArray()
    }

    private fun throttleBandwidth(
        bytesSinceAnchor: Long,
        anchorNs: Long,
        maxBytesPerSec: Int,
        isCancelled: () -> Boolean
    ): Long {
        if (maxBytesPerSec <= 0 || bytesSinceAnchor <= 0L) return anchorNs
        val expectedMs = (bytesSinceAnchor * 1000L) / maxBytesPerSec
        val elapsedMs = maxOf(0L, (System.nanoTime() - anchorNs) / 1_000_000L)
        val sleepMs = expectedMs - elapsedMs
        if (sleepMs > 0L) {
            var remaining = sleepMs
            while (remaining > 0L) {
                if (isCancelled()) throw InterruptedException("Cancelled")
                val slice = minOf(remaining, 40L)
                Thread.sleep(slice)
                remaining -= slice
            }
        }
        return if (elapsedMs > 2_000L) System.nanoTime() else anchorNs
    }

    private fun streamChunkedBody(
        inp: InputStream,
        out: OutputStream,
        baseOffset: Long,
        maxBytesPerSec: Int,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long) -> Unit
    ): Long {
        val buf = ByteArray(16384)
        var totalWritten = 0L
        var anchorNs = System.nanoTime()
        var windowBytes = 0L
        while (true) {
            if (isCancelled()) throw InterruptedException("Cancelled")
            val sizeLine = readAsciiLineOrNull(inp)?.trim() ?: break
            val semi = sizeLine.indexOf(';')
            val hex = if (semi >= 0) sizeLine.substring(0, semi).trim() else sizeLine
            if (hex.isEmpty()) continue
            val chunkSize = hex.toLongOrNull(16) ?: break
            if (chunkSize <= 0L) break

            var remaining = chunkSize
            while (remaining > 0L) {
                if (isCancelled()) throw InterruptedException("Cancelled")
                val want = minOf(buf.size.toLong(), remaining).toInt()
                val r = inp.read(buf, 0, want)
                if (r < 0) return totalWritten
                out.write(buf, 0, r)
                totalWritten += r
                windowBytes += r
                remaining -= r
                onProgress(baseOffset + totalWritten, -1L)
                val nextAnchor = throttleBandwidth(windowBytes, anchorNs, maxBytesPerSec, isCancelled)
                if (nextAnchor != anchorNs) {
                    anchorNs = nextAnchor
                    windowBytes = 0L
                }
            }
            readAsciiLineOrNull(inp) // trailing CRLF
        }
        return totalWritten
    }

    private fun streamFixedLength(
        inp: InputStream,
        bodyBytes: Long,
        totalBytes: Long,
        out: OutputStream,
        baseOffset: Long,
        maxBytesPerSec: Int,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long) -> Unit
    ): Long {
        val buf = ByteArray(16384)
        var written = 0L
        var anchorNs = System.nanoTime()
        var windowBytes = 0L
        while (written < bodyBytes) {
            if (isCancelled()) throw InterruptedException("Cancelled")
            val want = minOf(buf.size.toLong(), bodyBytes - written).toInt()
            val r = inp.read(buf, 0, want)
            if (r < 0) break
            out.write(buf, 0, r)
            written += r
            windowBytes += r
            onProgress(baseOffset + written, totalBytes)
            val nextAnchor = throttleBandwidth(windowBytes, anchorNs, maxBytesPerSec, isCancelled)
            if (nextAnchor != anchorNs) {
                anchorNs = nextAnchor
                windowBytes = 0L
            }
        }
        return written
    }

    private fun streamUntilEof(
        inp: InputStream,
        out: OutputStream,
        baseOffset: Long,
        maxBytesPerSec: Int,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long) -> Unit
    ): Long {
        val buf = ByteArray(16384)
        var written = 0L
        var anchorNs = System.nanoTime()
        var windowBytes = 0L
        while (true) {
            if (isCancelled()) throw InterruptedException("Cancelled")
            val r = inp.read(buf)
            if (r < 0) break
            out.write(buf, 0, r)
            written += r
            windowBytes += r
            onProgress(baseOffset + written, -1L)
            val nextAnchor = throttleBandwidth(windowBytes, anchorNs, maxBytesPerSec, isCancelled)
            if (nextAnchor != anchorNs) {
                anchorNs = nextAnchor
                windowBytes = 0L
            }
        }
        return written
    }

    private fun copyStream(
        inp: InputStream,
        out: OutputStream,
        totalBytes: Long,
        baseOffset: Long,
        maxBytesPerSec: Int,
        isCancelled: () -> Boolean,
        onProgress: (Long, Long) -> Unit
    ): Long {
        val buf = ByteArray(16384)
        var written = 0L
        var anchorNs = System.nanoTime()
        var windowBytes = 0L
        while (true) {
            if (isCancelled()) throw InterruptedException("Cancelled")
            val r = inp.read(buf)
            if (r < 0) break
            out.write(buf, 0, r)
            written += r
            windowBytes += r
            onProgress(baseOffset + written, totalBytes)
            val nextAnchor = throttleBandwidth(windowBytes, anchorNs, maxBytesPerSec, isCancelled)
            if (nextAnchor != anchorNs) {
                anchorNs = nextAnchor
                windowBytes = 0L
            }
        }
        return written
    }

    private fun readFixedLength(inp: InputStream, count: Int, deadlineNs: Long = -1L): ByteArray {
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            checkDeadline(deadlineNs)
            val r = inp.read(buf, off, count - off)
            if (r < 0) break
            off += r
        }
        return if (off == count) buf else buf.copyOf(off)
    }

    private fun readUntilEof(inp: InputStream, deadlineNs: Long = -1L): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < MAX_BODY_BYTES) {
            checkDeadline(deadlineNs)
            val r = inp.read(buf)
            if (r < 0) break
            out.write(buf, 0, r)
        }
        return out.toByteArray()
    }

    private fun decompressGzip(compressed: ByteArray): ByteArray {
        return GZIPInputStream(compressed.inputStream()).use { gis ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (out.size() < MAX_BODY_BYTES) {
                val r = gis.read(buf)
                if (r < 0) break
                out.write(buf, 0, r)
            }
            out.toByteArray()
        }
    }

    private fun decompressDeflate(compressed: ByteArray): ByteArray {
        return try {
            readInflaterStream(java.util.zip.Inflater(false), compressed)
        } catch (_: java.util.zip.ZipException) {
            readInflaterStream(java.util.zip.Inflater(true), compressed)
        }
    }

    private fun readInflaterStream(inflater: java.util.zip.Inflater, compressed: ByteArray): ByteArray {
        return try {
            java.util.zip.InflaterInputStream(compressed.inputStream(), inflater).use { iis ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                while (out.size() < MAX_BODY_BYTES) {
                    val r = iis.read(buf)
                    if (r < 0) break
                    out.write(buf, 0, r)
                }
                out.toByteArray()
            }
        } finally {
            inflater.end()
        }
    }

    private fun toCertEntry(cert: X509Certificate): CertChainEntry {
        val sha256 = MessageDigest.getInstance("SHA-256")
        val spkiHash = Base64.encodeToString(sha256.digest(cert.publicKey.encoded), Base64.NO_WRAP)
        sha256.reset()
        val certHash = sha256.digest(cert.encoded).joinToString(":") { "%02X".format(it) }
        return CertChainEntry(
            subject = cert.subjectX500Principal.name,
            issuer = cert.issuerX500Principal.name,
            notBefore = cert.notBefore.toString(),
            notAfter = cert.notAfter.toString(),
            spkiSha256 = spkiHash,
            certSha256 = certHash
        )
    }

    class BlockedDomainException(val host: String) : IOException("Blocked by Radix AdBlocker: $host")

    @android.annotation.TargetApi(29)
    private object Api29AlpnHelper {
        fun getAlpn(ssl: SSLSocket): String = try { ssl.applicationProtocol ?: "" } catch (_: Throwable) { "" }
    }
}
