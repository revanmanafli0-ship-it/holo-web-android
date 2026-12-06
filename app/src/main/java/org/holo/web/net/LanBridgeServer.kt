/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.net

import android.content.Context
import org.holo.web.BrowserPreferences
import org.holo.web.security.SecurityPolicy
import org.holo.web.storage.DownloadStorage
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure AOSP ServerSocket local HTTP/1.1 bridge & read-only LAN file server:
 * - Exposes HoloWeb's Downloads and Offline Vault (.mht) read-only over Wi-Fi (default :8080)
 * - Accepts instant LAN tab/clipboard beams (POST /beam) protected by per-session token & origin checks
 * - Supports optional HoloRelay /v1/beam push/pull synchronization
 * - Zero broad storage permissions required
 */
object LanBridgeServer {

    data class BeamedItem(
        val id: Long,
        val textOrUrl: String,
        val source: String,
        val receivedAt: Long
    )

    private val running = AtomicBoolean(false)
    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var activePort: Int = -1
    @Volatile
    private var sessionToken: String = ""
    @Volatile
    private var downloadsDirRef: File? = null
    @Volatile
    private var vaultDirRef: File? = null
    @Volatile
    var onItemBeamedListener: ((BeamedItem) -> Unit)? = null

    private val beamedItems = ArrayList<BeamedItem>()
    private val workerPool = Executors.newCachedThreadPool()
    private val UTF8: Charset = Charset.forName("UTF-8")
    private val rng = SecureRandom()

    fun isRunning(): Boolean = running.get()

    fun getPort(): Int = activePort

    fun getSessionToken(): String = sessionToken

    fun getServerUrl(): String {
        val ip = getLocalWifiIp()
        val p = if (activePort > 0) activePort else 8080
        return "http://$ip:$p"
    }

    fun getServerUrlWithToken(): String {
        val base = getServerUrl()
        val tok = sessionToken
        return if (tok.isNotEmpty()) "$base/?token=$tok" else base
    }

    @Synchronized
    fun getBeamedItems(): List<BeamedItem> = beamedItems.toList()

    @Synchronized
    fun addBeamedItem(textOrUrl: String, source: String = "Local"): BeamedItem {
        val clean = textOrUrl.trim().take(4096)
        val item = BeamedItem(
            id = System.currentTimeMillis() + beamedItems.size,
            textOrUrl = clean,
            source = source.ifBlank { "LAN" },
            receivedAt = System.currentTimeMillis()
        )
        beamedItems.add(0, item)
        if (beamedItems.size > 50) {
            beamedItems.removeAt(beamedItems.size - 1)
        }
        onItemBeamedListener?.invoke(item)
        return item
    }

    fun start(context: Context, preferredPort: Int = 8080): Int {
        if (BrowserPreferences.isSecurityEnhancementEnabled(context) ||
            BrowserPreferences.isDarkWebModeEnabled(context)
        ) {
            stop()
            return -1
        }
        val dlDir = DownloadStorage.getLegacyDownloadDir(context)
        val vaultDir = File(context.filesDir, "offline_vault")
        if (!dlDir.exists()) dlDir.mkdirs()
        if (!vaultDir.exists()) vaultDir.mkdirs()
        return startForDirectories(dlDir, vaultDir, preferredPort)
    }

    @Synchronized
    fun startForDirectories(downloadsDir: File, vaultDir: File, preferredPort: Int = 8080): Int {
        if (running.get() && activePort > 0) return activePort
        downloadsDirRef = downloadsDir
        vaultDirRef = vaultDir

        val ss = try {
            ServerSocket(preferredPort)
        } catch (_: Throwable) {
            try {
                ServerSocket(0)
            } catch (_: Throwable) {
                return -1
            }
        }
        val tokenBytes = ByteArray(16)
        rng.nextBytes(tokenBytes)
        sessionToken = tokenBytes.joinToString("") { "%02x".format(it) }
        serverSocket = ss
        activePort = ss.localPort
        running.set(true)

        val acceptThread = Thread {
            while (running.get()) {
                try {
                    val client = ss.accept()
                    workerPool.execute { handleClient(client) }
                } catch (_: Throwable) {
                    if (!running.get()) break
                }
            }
        }
        acceptThread.isDaemon = true
        acceptThread.name = "HoloLanBridge-$activePort"
        acceptThread.start()
        return activePort
    }

    @Synchronized
    fun stop() {
        running.set(false)
        activePort = -1
        sessionToken = ""
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
        }
        serverSocket = null
    }

    fun getLocalWifiIp(): String {
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
            var fallback: String? = null
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val host = addr.hostAddress ?: continue
                        if (iface.name.startsWith("wlan", true) || host.startsWith("192.168.")) {
                            return host
                        }
                        if (fallback == null) fallback = host
                    }
                }
            }
            if (fallback != null) return fallback
        } catch (_: Throwable) {
        }
        return "127.0.0.1"
    }

    fun beamToRelay(
        client: TlsNetworkClient,
        relayBaseUrl: String,
        textOrUrl: String,
        source: String,
        dnsMode: BrowserPreferences.DnsMode,
        useTorProxy: Boolean = false,
        proxyHost: String = "127.0.0.1",
        proxyPort: Int = 9050,
        tlsPolicy: TlsCompat.TlsPolicy = TlsCompat.TlsPolicy.AUTO,
        httpsOnlyClearnet: Boolean = false,
        allowDnsFallback: Boolean = true,
        isolatedPoolTag: String = ""
    ): Boolean {
        val base = relayBaseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return false
        val baseUri = try { URI(base) } catch (_: Throwable) { null }
        val scheme = baseUri?.scheme?.lowercase(Locale.US) ?: ""
        if (scheme != "http" && scheme != "https") return false
        val relayHost = baseUri?.host ?: ""
        val targetHost = SecurityPolicy.extractHost(textOrUrl)
        if (SecurityPolicy.isPrivacyOverlayTld(targetHost) && !SecurityPolicy.isLoopbackHost(relayHost)) {
            return false
        }
        val effectiveTor = useTorProxy || SecurityPolicy.isPrivacyOverlayTld(relayHost)
        val json = JSONObject().apply {
            put("text", textOrUrl)
            put("source", source)
            put("timestamp", System.currentTimeMillis())
        }.toString().toByteArray(UTF8)
        val resp = client.execute(
            "$base/v1/beam",
            TlsNetworkClient.RequestOptions(
                method = "POST",
                extraHeaders = mapOf("Content-Type" to "application/json; charset=utf-8"),
                body = json,
                dnsMode = dnsMode,
                useTorProxy = effectiveTor,
                proxyHost = proxyHost,
                proxyPort = proxyPort,
                tlsPolicy = tlsPolicy,
                httpsOnlyClearnet = httpsOnlyClearnet,
                stripReferer = true,
                allowDnsFallback = allowDnsFallback,
                isolatedPoolTag = isolatedPoolTag,
                timeoutMs = if (effectiveTor) 45_000 else 8_000
            )
        )
        return resp.statusCode in 200..299
    }

    fun pullFromRelay(
        client: TlsNetworkClient,
        relayBaseUrl: String,
        dnsMode: BrowserPreferences.DnsMode,
        useTorProxy: Boolean = false,
        proxyHost: String = "127.0.0.1",
        proxyPort: Int = 9050,
        tlsPolicy: TlsCompat.TlsPolicy = TlsCompat.TlsPolicy.AUTO,
        httpsOnlyClearnet: Boolean = false,
        allowDnsFallback: Boolean = true,
        isolatedPoolTag: String = ""
    ): List<BeamedItem> {
        val base = relayBaseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return emptyList()
        val baseUri = try { URI(base) } catch (_: Throwable) { null }
        val scheme = baseUri?.scheme?.lowercase(Locale.US) ?: ""
        if (scheme != "http" && scheme != "https") return emptyList()
        val relayHost = baseUri?.host ?: ""
        val effectiveTor = useTorProxy || SecurityPolicy.isPrivacyOverlayTld(relayHost)
        val resp = client.execute(
            "$base/v1/beam",
            TlsNetworkClient.RequestOptions(
                dnsMode = dnsMode,
                useTorProxy = effectiveTor,
                proxyHost = proxyHost,
                proxyPort = proxyPort,
                tlsPolicy = tlsPolicy,
                httpsOnlyClearnet = httpsOnlyClearnet,
                stripReferer = true,
                allowDnsFallback = allowDnsFallback,
                isolatedPoolTag = isolatedPoolTag,
                timeoutMs = if (effectiveTor) 45_000 else 8_000
            )
        )
        if (resp.statusCode !in 200..299) return emptyList()
        val body = String(resp.bodyBytes, UTF8).trim()
        val pulled = ArrayList<BeamedItem>()
        try {
            val obj = JSONObject(body)
            val arr = obj.optJSONArray("items")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val txt = item.optString("text").trim()
                    if (txt.isNotEmpty() && isSafeBeamedPayload(txt)) {
                        pulled.add(addBeamedItem(txt, item.optString("source", "HoloRelay")))
                    }
                }
            } else {
                val txt = obj.optString("text").trim()
                if (txt.isNotEmpty() && isSafeBeamedPayload(txt)) {
                    pulled.add(addBeamedItem(txt, obj.optString("source", "HoloRelay")))
                }
            }
        } catch (_: Throwable) {
        }
        return pulled
    }

    private fun isSafeBeamedPayload(text: String): Boolean {
        val lower = text.trim().lowercase(Locale.US)
        return !lower.startsWith("javascript:") &&
            !lower.startsWith("file://") &&
            !lower.startsWith("content://") &&
            !lower.startsWith("intent:") &&
            !lower.startsWith("vbscript:") &&
            !lower.startsWith("data:")
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        return MessageDigest.isEqual(a.toByteArray(UTF8), b.toByteArray(UTF8))
    }

    private fun isRequestAuthorized(
        headers: Map<String, String>,
        query: String,
        method: String,
        bodyBytes: ByteArray,
        contentType: String
    ): Boolean {
        val expected = sessionToken
        if (expected.isEmpty()) return false
        val headerToken = headers["x-holo-token"]
        if (headerToken != null && constantTimeEquals(headerToken, expected)) return true
        val authHdr = headers["authorization"]
        if (authHdr != null && authHdr.startsWith("Bearer ", ignoreCase = true)) {
            val bearer = authHdr.substring(7).trim()
            if (constantTimeEquals(bearer, expected)) return true
        }
        if (query.isNotEmpty()) {
            val qTok = parseQueryString(query)["token"]
            if (qTok != null && constantTimeEquals(qTok, expected)) return true
        }
        if (method == "POST" && !contentType.contains("application/json", ignoreCase = true) && bodyBytes.isNotEmpty()) {
            val formTok = parseQueryString(String(bodyBytes, UTF8))["token"]
            if (formTok != null && constantTimeEquals(formTok, expected)) return true
        }
        return false
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 8000
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.US)
            val rawTarget = parts[1]

            val headers = LinkedHashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase(Locale.US)] =
                        line.substring(colon + 1).trim()
                }
            }

            val qIdx = rawTarget.indexOf('?')
            val path = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
            val query = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""

            val contentLen = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 65536) ?: 0
            val bodyBytes = if (contentLen > 0) readExactBytes(input, contentLen) else ByteArray(0)
            val contentType = headers["content-type"] ?: ""

            if (!isRequestAuthorized(headers, query, method, bodyBytes, contentType)) {
                sendResponse(
                    output,
                    401,
                    "Unauthorized",
                    "text/plain; charset=utf-8",
                    "Missing or invalid HoloWeb LAN Bridge token".toByteArray(UTF8),
                    mapOf("WWW-Authenticate" to "Bearer realm=\"HoloBridge\"")
                )
                return
            }

            when {
                path == "/" && method == "GET" -> {
                    val html = buildPortalHtml()
                    sendResponse(output, 200, "OK", "text/html; charset=utf-8", html.toByteArray(UTF8))
                }
                path == "/beam" && method == "POST" -> {
                    val origin = headers["origin"] ?: ""
                    val referer = headers["referer"] ?: ""
                    val hostHdr = headers["host"] ?: ""
                    val expectedHost = hostHdr.substringBefore(':').lowercase(Locale.US)
                    val expectedPort = hostHdr.substringAfter(':', "").toIntOrNull()
                    fun matchesHost(rawUrl: String): Boolean {
                        if (rawUrl.isEmpty()) return true
                        return try {
                            val u = URI(rawUrl)
                            val h = u.host?.lowercase(Locale.US) ?: return false
                            val p = if (u.port > 0) u.port else if (u.scheme.equals("https", true)) 443 else 80
                            h == expectedHost && (expectedPort == null || p == expectedPort)
                        } catch (_: Throwable) {
                            false
                        }
                    }
                    val isSameOrigin = (expectedHost.isNotEmpty() && matchesHost(origin) && matchesHost(referer)) ||
                        (origin.isEmpty() && referer.isEmpty())
                    if (!isSameOrigin) {
                        sendResponse(output, 403, "Forbidden", "text/plain; charset=utf-8", "Cross-origin beam request forbidden".toByteArray(UTF8))
                    } else {
                        handleBeamEndpoint(method, query, contentType, bodyBytes, output)
                    }
                }
                path == "/beam" && method == "GET" -> {
                    sendResponse(output, 405, "Method Not Allowed", "text/plain; charset=utf-8", "GET /beam not allowed; use POST".toByteArray(UTF8))
                }
                path.startsWith("/downloads/") && method == "GET" -> {
                    serveDirectoryFile(downloadsDirRef, path.removePrefix("/downloads/"), output)
                }
                path.startsWith("/vault/") && method == "GET" -> {
                    serveDirectoryFile(vaultDirRef, path.removePrefix("/vault/"), output)
                }
                else -> {
                    sendResponse(output, 404, "Not Found", "text/plain; charset=utf-8", "Not Found".toByteArray(UTF8))
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { socket.close() } catch (_: Throwable) {}
        }
    }

    private fun handleBeamEndpoint(
        method: String,
        query: String,
        contentType: String,
        bodyBytes: ByteArray,
        output: OutputStream
    ) {
        val rawBody = String(bodyBytes, UTF8)
        var text = ""
        var source = "LAN Peer"

        if (contentType.contains("application/json", ignoreCase = true) && rawBody.isNotEmpty()) {
            try {
                val obj = JSONObject(rawBody)
                text = obj.optString("text", "")
                source = obj.optString("source", "LAN Peer")
            } catch (_: Throwable) {
            }
        }
        if (text.isEmpty() && method == "POST") {
            val form = parseQueryString(rawBody)
            text = form["text"] ?: ""
            source = form["source"] ?: "LAN Browser"
        }
        if (text.isEmpty() && query.isNotEmpty()) {
            val qMap = parseQueryString(query)
            text = qMap["text"] ?: ""
            source = qMap["source"] ?: "LAN Peer"
        }

        if (text.isBlank()) {
            sendResponse(output, 400, "Bad Request", "text/plain; charset=utf-8", "Missing 'text' payload".toByteArray(UTF8))
            return
        }
        val saved = addBeamedItem(text, source)
        if (contentType.contains("application/json", ignoreCase = true)) {
            val resp = JSONObject().apply {
                put("status", "ok")
                put("id", saved.id)
                put("text", saved.textOrUrl)
            }.toString()
            sendResponse(output, 200, "OK", "application/json; charset=utf-8", resp.toByteArray(UTF8))
        } else {
            val tokSuffix = if (sessionToken.isNotEmpty()) "?token=$sessionToken" else ""
            sendResponse(output, 303, "See Other", "text/html; charset=utf-8", ByteArray(0), mapOf("Location" to "/$tokSuffix"))
        }
    }

    private fun serveDirectoryFile(baseDir: File?, encodedRelPath: String, output: OutputStream) {
        if (baseDir == null || !baseDir.exists()) {
            sendResponse(output, 404, "Not Found", "text/plain; charset=utf-8", "Directory unavailable".toByteArray(UTF8))
            return
        }
        val rel = try {
            URLDecoder.decode(encodedRelPath, "UTF-8")
        } catch (_: Throwable) {
            encodedRelPath
        }
        if (rel.contains('\u0000') || rel.startsWith("/") || rel.startsWith("\\")) {
            sendResponse(output, 403, "Forbidden", "text/plain; charset=utf-8", "Forbidden".toByteArray(UTF8))
            return
        }
        val baseCanonical = baseDir.canonicalFile
        val target = File(baseCanonical, rel).canonicalFile
        if (target.path != baseCanonical.path && !target.path.startsWith(baseCanonical.path + File.separator)) {
            sendResponse(output, 403, "Forbidden", "text/plain; charset=utf-8", "Path traversal denied".toByteArray(UTF8))
            return
        }
        if (!target.exists() || !target.isFile) {
            sendResponse(output, 404, "Not Found", "text/plain; charset=utf-8", "File not found".toByteArray(UTF8))
            return
        }

        val mime = guessMime(target.name)
        val safeFilename = target.name.replace("\"", "\\\"").replace(Regex("[\\r\\n\\u0000]"), "_")
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: ").append(mime).append("\r\n")
            append("Content-Length: ").append(target.length()).append("\r\n")
            append("Content-Disposition: attachment; filename=\"").append(safeFilename).append("\"\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("X-Frame-Options: DENY\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(UTF8))
        FileInputStream(target).use { fis ->
            val buf = ByteArray(16384)
            while (true) {
                val r = fis.read(buf)
                if (r <= 0) break
                output.write(buf, 0, r)
            }
        }
        output.flush()
    }

    private fun buildPortalHtml(): String {
        val tok = escapeHtml(sessionToken)
        val tokQuery = if (tok.isNotEmpty()) "?token=$tok" else ""
        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<title>HoloWeb LAN Bridge</title>")
        sb.append("<style>")
        sb.append("body{background:#111;color:#F3F3F3;font-family:sans-serif;max-width:760px;margin:20px auto;padding:0 16px;}")
        sb.append("h1,h2{color:#33B5E5;border-bottom:2px solid #33B5E5;padding-bottom:4px;}")
        sb.append(".card{background:#1A1A1A;border:1px solid #333;padding:12px;margin:10px 0;}")
        sb.append("input[type=text]{width:70%;padding:8px;background:#222;color:#FFF;border:1px solid #444;}")
        sb.append("button{padding:8px 14px;background:#0099CC;color:#FFF;border:none;font-weight:bold;}")
        sb.append("a{color:#33B5E5;text-decoration:none;} a:hover{text-decoration:underline;}")
        sb.append("</style></head><body>")
        sb.append("<h1>HoloWeb LAN Bridge &amp; Local Server</h1>")
        sb.append("<div class=\"card\"><h3>Beam Link or Text to Phone</h3>")
        sb.append("<form method=\"POST\" action=\"/beam$tokQuery\">")
        sb.append("<input type=\"hidden\" name=\"token\" value=\"$tok\">")
        sb.append("<input type=\"text\" name=\"text\" placeholder=\"Paste URL or text…\" required> ")
        sb.append("<button type=\"submit\">Beam</button></form></div>")

        sb.append("<h2>Beamed Items</h2><div class=\"card\">")
        val beams = getBeamedItems()
        if (beams.isEmpty()) {
            sb.append("<p>No items beamed yet.</p>")
        } else {
            sb.append("<ul>")
            val df = SimpleDateFormat("HH:mm:ss", Locale.US)
            for (b in beams) {
                val escaped = escapeHtml(b.textOrUrl)
                sb.append("<li>[").append(df.format(Date(b.receivedAt))).append(" · ").append(escapeHtml(b.source)).append("] ")
                if (SecurityPolicy.canNavigate("https://localhost/", b.textOrUrl) &&
                    (b.textOrUrl.startsWith("http://", true) || b.textOrUrl.startsWith("https://", true))
                ) {
                    sb.append("<a href=\"").append(escaped).append("\">").append(escaped).append("</a>")
                } else {
                    sb.append(escaped)
                }
                sb.append("</li>")
            }
            sb.append("</ul>")
        }
        sb.append("</div>")

        sb.append("<h2>Downloads (Read-Only)</h2><div class=\"card\"><ul>")
        appendFileLinks(sb, downloadsDirRef, "/downloads/", tokQuery)
        sb.append("</ul></div>")

        sb.append("<h2>Offline Vault (.mht)</h2><div class=\"card\"><ul>")
        appendFileLinks(sb, vaultDirRef, "/vault/", tokQuery)
        sb.append("</ul></div></body></html>")
        return sb.toString()
    }

    private fun appendFileLinks(sb: StringBuilder, dir: File?, prefix: String, tokQuery: String) {
        if (dir == null || !dir.exists()) {
            sb.append("<li>(empty)</li>")
            return
        }
        val files = collectFiles(dir, dir)
        if (files.isEmpty()) {
            sb.append("<li>(empty)</li>")
            return
        }
        for (rel in files.take(120)) {
            val f = File(dir, rel)
            val kb = maxOf(1L, f.length() / 1024L)
            val enc = rel.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            sb.append("<li><a href=\"").append(prefix).append(enc).append(tokQuery).append("\">")
                .append(escapeHtml(rel)).append("</a> (").append(kb).append(" KB)</li>")
        }
    }

    private fun collectFiles(root: File, cur: File): List<String> {
        val out = ArrayList<String>()
        val list = cur.listFiles() ?: return out
        for (f in list.sortedByDescending { it.lastModified() }) {
            if (f.isDirectory) {
                out.addAll(collectFiles(root, f))
            } else {
                val rel = f.absolutePath.removePrefix(root.absolutePath).trimStart(File.separatorChar)
                    .replace(File.separatorChar, '/')
                out.add(rel)
            }
        }
        return out
    }

    private fun parseQueryString(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (pair in raw.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = try { URLDecoder.decode(pair.substring(0, eq), "UTF-8") } catch (_: Throwable) { pair.substring(0, eq) }
                val v = try { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") } catch (_: Throwable) { pair.substring(eq + 1) }
                out[k] = v
            }
        }
        return out
    }

    private fun readLine(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) {
                return if (baos.size() == 0) null else baos.toString("UTF-8")
            }
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
            if (baos.size() > 8192) break
        }
        return baos.toString("UTF-8")
    }

    private fun readExactBytes(input: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var off = 0
        while (off < count) {
            val r = input.read(out, off, count - off)
            if (r <= 0) break
            off += r
        }
        return if (off == count) out else out.copyOf(off)
    }

    private fun sendResponse(
        output: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("X-Frame-Options: DENY\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            for ((k, v) in extraHeaders) {
                append(k).append(": ").append(v).append("\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(UTF8))
        if (body.isNotEmpty()) output.write(body)
        output.flush()
    }

    private fun guessMime(filename: String): String {
        val ext = filename.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "html", "htm" -> "text/html; charset=utf-8"
            "mht", "mhtml" -> "message/rfc822"
            "json", "har", "holobackup" -> "application/json; charset=utf-8"
            "txt", "log" -> "text/plain; charset=utf-8"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "pdf" -> "application/pdf"
            else -> "application/octet-stream"
        }
    }

    private fun escapeHtml(s: String): String {
        return s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
