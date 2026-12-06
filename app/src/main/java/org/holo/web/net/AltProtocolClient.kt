/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.net

import org.holo.web.BrowserPreferences.DnsMode
import org.holo.web.security.SecurityPolicy
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.charset.Charset
import java.security.cert.X509Certificate
import java.util.Locale
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Zero-dependency lightweight clients for Gemini (gemini://), Gopher (gopher://),
 * and Finger (finger://) protocols, translating capsules & menus into Holo Canvas HTML.
 */
class AltProtocolClient(private val dnsResolver: EncryptedDnsResolver) {

    data class AltResponse(
        val finalUrl: String,
        val title: String,
        val htmlBody: String,
        val protocolLabel: String,
        val resolvedIp: String,
        val latencyMs: Long,
        val certFingerprint: String = ""
    )

    companion object {
        private val UTF8: Charset = Charset.forName("UTF-8")
        private const val MAX_BYTES = 1024 * 1024

        fun gemtextToHtml(gemtext: String, baseUrl: String): Pair<String, String> {
            val sb = StringBuilder()
            var title = baseUrl
            var inPre = false
            var inList = false
            for (rawLine in gemtext.split('\n')) {
                val line = rawLine.trimEnd('\r')
                if (line.startsWith("```")) {
                    if (inList) {
                        sb.append("</ul>")
                        inList = false
                    }
                    if (!inPre) {
                        sb.append("<pre>")
                        inPre = true
                    } else {
                        sb.append("</pre>")
                        inPre = false
                    }
                    continue
                }
                if (inPre) {
                    sb.append(escapeHtml(line)).append('\n')
                    continue
                }
                if (!line.startsWith("* ") && inList) {
                    sb.append("</ul>")
                    inList = false
                }
                when {
                    line.startsWith("### ") -> {
                        val t = line.substring(4).trim()
                        sb.append("<h3>").append(escapeHtml(t)).append("</h3>")
                    }
                    line.startsWith("## ") -> {
                        val t = line.substring(3).trim()
                        sb.append("<h2>").append(escapeHtml(t)).append("</h2>")
                    }
                    line.startsWith("# ") -> {
                        val t = line.substring(2).trim()
                        if (title == baseUrl && t.isNotEmpty()) title = t
                        sb.append("<h1>").append(escapeHtml(t)).append("</h1>")
                    }
                    line.startsWith("=>") -> {
                        val rest = line.substring(2).trim()
                        if (rest.isNotEmpty()) {
                            val parts = rest.split(Regex("\\s+"), limit = 2)
                            val target = resolveRel(baseUrl, parts[0])
                            val label = if (parts.size > 1 && parts[1].isNotBlank()) parts[1].trim() else target
                            if (SecurityPolicy.canNavigate("gemini://safe/", target)) {
                                sb.append("<p><a href=\"").append(escapeHtml(target)).append("\">")
                                    .append("⇒ ").append(escapeHtml(label)).append("</a></p>")
                            } else {
                                sb.append("<p>⇒ ").append(escapeHtml(label)).append("</p>")
                            }
                        }
                    }
                    line.startsWith("* ") -> {
                        if (!inList) {
                            sb.append("<ul>")
                            inList = true
                        }
                        sb.append("<li>").append(escapeHtml(line.substring(2))).append("</li>")
                    }
                    line.startsWith(">") -> {
                        sb.append("<blockquote>").append(escapeHtml(line.substring(1).trim())).append("</blockquote>")
                    }
                    line.isBlank() -> {
                        sb.append("<br/>")
                    }
                    else -> {
                        sb.append("<p>").append(escapeHtml(line)).append("</p>")
                    }
                }
            }
            if (inList) sb.append("</ul>")
            if (inPre) sb.append("</pre>")
            val doc = "<!doctype html><html><head><meta charset=\"utf-8\"><title>${escapeHtml(title)}</title></head><body>$sb</body></html>"
            return title to doc
        }

        fun gopherMenuToHtml(menu: String, baseUrl: String): String {
            val sb = StringBuilder()
            sb.append("<!doctype html><html><head><meta charset=\"utf-8\"><title>")
                .append(escapeHtml(baseUrl)).append("</title></head><body>")
            sb.append("<h2>Gopher · ").append(escapeHtml(baseUrl)).append("</h2>")
            for (rawLine in menu.split('\n')) {
                val line = rawLine.trimEnd('\r')
                if (line == "." || line.isEmpty()) continue
                val typeChar = line[0]
                val body = line.substring(1)
                val cols = body.split('\t')
                val display = cols.getOrNull(0) ?: ""
                val selector = cols.getOrNull(1) ?: ""
                val host = cols.getOrNull(2) ?: ""
                val port = cols.getOrNull(3)?.toIntOrNull() ?: 70
                when (typeChar) {
                    'i' -> sb.append("<p>").append(escapeHtml(display)).append("</p>")
                    '3' -> sb.append("<p><b>[ERROR] ").append(escapeHtml(display)).append("</b></p>")
                    'h' -> {
                        val url = if (selector.startsWith("URL:")) selector.removePrefix("URL:") else buildGopherUri(host, port, typeChar, selector)
                        if (SecurityPolicy.canNavigate("gopher://safe/", url)) {
                            sb.append("<p><a href=\"").append(escapeHtml(url)).append("\">[HTML] ").append(escapeHtml(display)).append("</a></p>")
                        } else {
                            sb.append("<p>[HTML] ").append(escapeHtml(display)).append("</p>")
                        }
                    }
                    '0', '1', '7', 'g', 'I', 'p', '9', 's' -> {
                        val target = buildGopherUri(host, port, typeChar, selector)
                        val tag = when (typeChar) {
                            '1' -> "[DIR]"
                            '0' -> "[TXT]"
                            '7' -> "[SEARCH]"
                            'g', 'I', 'p' -> "[IMG]"
                            else -> "[BIN]"
                        }
                        if (SecurityPolicy.canNavigate("gopher://safe/", target)) {
                            sb.append("<p><a href=\"").append(escapeHtml(target)).append("\">")
                                .append(tag).append(" ").append(escapeHtml(display.ifEmpty { selector }))
                                .append("</a></p>")
                        } else {
                            sb.append("<p>").append(tag).append(" ").append(escapeHtml(display.ifEmpty { selector })).append("</p>")
                        }
                    }
                    else -> sb.append("<p>").append(escapeHtml(display)).append("</p>")
                }
            }
            sb.append("</body></html>")
            return sb.toString()
        }

        private fun buildGopherUri(host: String, port: Int, typeChar: Char, selector: String): String {
            val portPart = if (port == 70) "" else ":$port"
            val sel = if (selector.startsWith("/")) selector else "/$selector"
            return "gopher://$host$portPart/$typeChar$sel"
        }

        private fun resolveRel(baseUrl: String, ref: String): String {
            return try {
                URI(baseUrl).resolve(ref).toString()
            } catch (_: Throwable) {
                ref
            }
        }

        private fun escapeHtml(raw: String): String {
            return raw.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
        }
    }

    fun execute(
        url: String,
        dnsMode: DnsMode,
        useTorProxy: Boolean,
        proxyHost: String,
        proxyPort: Int,
        customDnsMap: Map<String, String> = emptyMap(),
        timeoutMs: Int = 10_000,
        tlsPolicy: TlsCompat.TlsPolicy = TlsCompat.TlsPolicy.AUTO,
        allowDnsFallback: Boolean = true
    ): AltResponse {
        val cleanUrl = url.replace("\r", "").replace("\n", "").replace("\u0000", "").trim()
        val uri = URI(cleanUrl)
        val scheme = (uri.scheme ?: "").lowercase(Locale.US)
        val host = uri.host ?: throw IOException("Missing host in $cleanUrl")
        if (SecurityPolicy.isPrivacyOverlayTld(host) && !useTorProxy) {
            throw IOException("Privacy overlay host requires Tor routing: $host")
        }
        val effectiveTimeoutMs = if (useTorProxy || SecurityPolicy.isPrivacyOverlayTld(host)) maxOf(timeoutMs, 45_000) else timeoutMs
        val t0 = System.nanoTime()
        val dns = if (useTorProxy && customDnsMap[host.lowercase(Locale.US)].isNullOrBlank()) {
            EncryptedDnsResolver.DnsResult("$proxyHost:$proxyPort", "SOCKS5 Remote DNS", 0L)
        } else {
            dnsResolver.resolve(host, dnsMode, customDnsMap, allowSystemFallback = allowDnsFallback)
        }
        if (dns.ipAddress == "0.0.0.0" || dns.ipAddress == "::") {
            throw IOException("Host blocked by local hosts rule: $host -> ${dns.ipAddress}")
        }

        return when (scheme) {
            "gemini" -> fetchGemini(
                cleanUrl, uri, dns.ipAddress, useTorProxy, proxyHost, proxyPort,
                effectiveTimeoutMs, t0, dnsMode, customDnsMap, 4, tlsPolicy, allowDnsFallback
            )
            "gopher" -> fetchGopher(cleanUrl, uri, dns.ipAddress, useTorProxy, proxyHost, proxyPort, effectiveTimeoutMs, t0)
            "finger" -> fetchFinger(cleanUrl, uri, dns.ipAddress, useTorProxy, proxyHost, proxyPort, effectiveTimeoutMs, t0)
            else -> throw IOException("Unsupported alt protocol: $scheme")
        }
    }

    private fun openTcp(
        host: String,
        resolvedIp: String,
        port: Int,
        useTor: Boolean,
        proxyHost: String,
        proxyPort: Int,
        timeoutMs: Int
    ): Socket {
        return if (useTor) {
            Socks5SocketFactory.connectThroughSocks5(proxyHost, proxyPort, host, port, timeoutMs)
        } else {
            Socket().apply {
                soTimeout = timeoutMs
                connect(InetSocketAddress(resolvedIp, port), timeoutMs)
            }
        }
    }

    private fun fetchGemini(
        url: String,
        uri: URI,
        resolvedIp: String,
        useTor: Boolean,
        proxyHost: String,
        proxyPort: Int,
        timeoutMs: Int,
        t0: Long,
        dnsMode: DnsMode = DnsMode.SYSTEM,
        customDnsMap: Map<String, String> = emptyMap(),
        redirectsLeft: Int = 4,
        tlsPolicy: TlsCompat.TlsPolicy = TlsCompat.TlsPolicy.AUTO,
        allowDnsFallback: Boolean = true
    ): AltResponse {
        val host = uri.host ?: ""
        val port = if (uri.port > 0) uri.port else 1965
        val raw = openTcp(host, resolvedIp, port, useTor, proxyHost, proxyPort, timeoutMs)
        // Gemini relies on TOFU self-signed certs; accept TLS certificate and compute SHA-256 fingerprint
        var certHex = ""
        val tofuTrust = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                if (leaf != null) {
                    val dig = java.security.MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                    certHex = dig.joinToString(":") { "%02X".format(it) }
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, tofuTrust, null)
        val ssl = ctx.socketFactory.createSocket(raw, host, port, true) as SSLSocket
        try {
            ssl.soTimeout = timeoutMs
            TlsCompat.configureAndHandshake(ssl, host, tlsPolicy)
            val safeWireUrl = url.replace("\r", "").replace("\n", "").replace("\u0000", "")
            val out = ssl.getOutputStream()
            out.write("$safeWireUrl\r\n".toByteArray(UTF8))
            out.flush()

            val inp = ssl.getInputStream()
            val headerLine = readCrLfLine(inp)
            val parts = headerLine.split(Regex("\\s+"), limit = 2)
            val status = parts.getOrNull(0)?.toIntOrNull() ?: 50
            val meta = parts.getOrNull(1) ?: ""

            if (status in 30..39 && redirectsLeft > 0 && meta.isNotBlank()) {
                val nextUrl = resolveRel(url, meta).replace("\r", "").replace("\n", "").replace("\u0000", "")
                val nextUri = try { URI(nextUrl) } catch (_: Throwable) { throw IOException("Invalid Gemini redirect URI: $meta") }
                val nextScheme = (nextUri.scheme ?: "").lowercase(Locale.US)
                if (nextScheme != "gemini") {
                    throw IOException("Blocked unsafe redirect scheme from gemini: $nextScheme")
                }
                val nextHost = nextUri.host ?: throw IOException("Missing host in redirect: $nextUrl")
                if (SecurityPolicy.isPrivacyOverlayTld(nextHost) && !useTor) {
                    throw IOException("Blocked privacy overlay redirect without Tor: $nextHost")
                }
                val nextDns = if (useTor && customDnsMap[nextHost.lowercase(Locale.US)].isNullOrBlank()) {
                    EncryptedDnsResolver.DnsResult("$proxyHost:$proxyPort", "SOCKS5 Remote DNS", 0L)
                } else {
                    dnsResolver.resolve(nextHost, dnsMode, customDnsMap, allowSystemFallback = allowDnsFallback)
                }
                if (nextDns.ipAddress == "0.0.0.0" || nextDns.ipAddress == "::") {
                    throw IOException("Redirect host blocked by local rules: $nextHost")
                }
                return fetchGemini(
                    nextUrl, nextUri, nextDns.ipAddress, useTor, proxyHost, proxyPort,
                    timeoutMs, t0, dnsMode, customDnsMap, redirectsLeft - 1, tlsPolicy, allowDnsFallback
                )
            }
            if (status in 10..19) {
                val safePrompt = escapeHtml(meta)
                val safeUrl = escapeHtml(url)
                val promptHtml = "<!doctype html><html><head><title>Gemini Input</title></head><body>" +
                    "<h2>Gemini Input Required (Status $status)</h2>" +
                    "<p>$safePrompt</p>" +
                    "<form action=\"$safeUrl\"><input type=\"text\" name=\"_gemini_query\" placeholder=\"Enter input...\">" +
                    "<input type=\"submit\" value=\"Send\"></form></body></html>"
                val elapsed = (System.nanoTime() - t0) / 1_000_000L
                return AltResponse(url, "Gemini Input", promptHtml, "Gemini TLS ($status)", resolvedIp, elapsed, certHex)
            }
            if (status !in 20..29) {
                val safeErr = escapeHtml(meta)
                val errHtml = "<!doctype html><html><head><title>Gemini $status</title></head><body>" +
                    "<h1>Gemini Status $status</h1><p>$safeErr</p></body></html>"
                val elapsed = (System.nanoTime() - t0) / 1_000_000L
                return AltResponse(url, "Gemini $status", errHtml, "Gemini TLS ($status)", resolvedIp, elapsed, certHex)
            }

            val body = String(readCapped(inp, MAX_BYTES), UTF8)
            val (title, html) = if (meta.startsWith("text/gemini") || meta.isBlank()) {
                gemtextToHtml(body, url)
            } else {
                url to "<!doctype html><html><head><title>${escapeHtml(url)}</title></head><body><pre>${escapeHtml(body)}</pre></body></html>"
            }
            val elapsed = (System.nanoTime() - t0) / 1_000_000L
            return AltResponse(url, title, html, "Gemini TLS", resolvedIp, elapsed, certHex)
        } finally {
            try { ssl.close() } catch (_: Throwable) {}
        }
    }

    private fun fetchGopher(
        url: String,
        uri: URI,
        resolvedIp: String,
        useTor: Boolean,
        proxyHost: String,
        proxyPort: Int,
        timeoutMs: Int,
        t0: Long
    ): AltResponse {
        val host = uri.host ?: ""
        val port = if (uri.port > 0) uri.port else 70
        val rawPath = uri.rawPath ?: ""
        val typeChar = if (rawPath.length >= 2 && rawPath[0] == '/') rawPath[1] else '1'
        val selector = if (rawPath.length > 2) rawPath.substring(2) else if (rawPath.length == 2) "" else rawPath
        val query = uri.rawQuery?.let { "\t$it" } ?: ""

        val sock = openTcp(host, resolvedIp, port, useTor, proxyHost, proxyPort, timeoutMs)
        try {
            val out = sock.getOutputStream()
            out.write("$selector$query\r\n".toByteArray(UTF8))
            out.flush()
            val body = String(readCapped(sock.getInputStream(), MAX_BYTES), UTF8)
            val html = if (typeChar == '1' || typeChar == '7') {
                gopherMenuToHtml(body, url)
            } else {
                "<!doctype html><html><head><title>${escapeHtml(url)}</title></head><body><pre>${escapeHtml(body)}</pre></body></html>"
            }
            val elapsed = (System.nanoTime() - t0) / 1_000_000L
            return AltResponse(url, "Gopher · $host", html, "Gopher TCP", resolvedIp, elapsed)
        } finally {
            try { sock.close() } catch (_: Throwable) {}
        }
    }

    private fun fetchFinger(
        url: String,
        uri: URI,
        resolvedIp: String,
        useTor: Boolean,
        proxyHost: String,
        proxyPort: Int,
        timeoutMs: Int,
        t0: Long
    ): AltResponse {
        val host = uri.host ?: ""
        val port = if (uri.port > 0) uri.port else 79
        val user = (uri.userInfo ?: uri.rawPath?.trimStart('/') ?: "").trim()
        val sock = openTcp(host, resolvedIp, port, useTor, proxyHost, proxyPort, timeoutMs)
        try {
            val out = sock.getOutputStream()
            out.write("$user\r\n".toByteArray(UTF8))
            out.flush()
            val body = String(readCapped(sock.getInputStream(), MAX_BYTES), UTF8)
            val html = "<!doctype html><html><head><title>Finger · ${escapeHtml(host)}</title></head><body>" +
                "<h2>Finger: ${escapeHtml(user.ifEmpty { "(all)" })}@${escapeHtml(host)}</h2>" +
                "<pre>${escapeHtml(body)}</pre></body></html>"
            val elapsed = (System.nanoTime() - t0) / 1_000_000L
            return AltResponse(url, "Finger · $host", html, "Finger TCP", resolvedIp, elapsed)
        } finally {
            try { sock.close() } catch (_: Throwable) {}
        }
    }

    private fun readCrLfLine(inp: java.io.InputStream): String {
        val out = ByteArrayOutputStream()
        while (out.size() < 2048) {
            val b = inp.read()
            if (b < 0 || b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return String(out.toByteArray(), UTF8)
    }

    private fun readCapped(inp: java.io.InputStream, cap: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (total < cap) {
            val r = inp.read(buf)
            if (r < 0) break
            out.write(buf, 0, r)
            total += r
        }
        return out.toByteArray()
    }
}
