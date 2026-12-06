/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.net

import org.holo.web.BrowserPreferences.DnsMode
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.charset.Charset
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Independent Encrypted DNS resolver supporting:
 * - DNS-over-HTTPS (RFC 8484) using wire-format application/dns-message
 * - DNS-over-TLS (RFC 7858) over port 853
 * - System fallback
 */
class EncryptedDnsResolver {

    data class DnsResult(
        val ipAddress: String,
        val sourceLabel: String,
        val latencyMs: Long = 0L
    )

    private data class CacheEntry(
        val ip: String,
        val sourceLabel: String,
        val expiresAtMs: Long
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val ascii = Charset.forName("US-ASCII")

    fun parseOverrideTarget(raw: String): Pair<String, Int?> {
        val clean = raw.trim()
        val colon = clean.lastIndexOf(':')
        if (colon > 0 && !clean.startsWith("[") && clean.indexOf(':') == colon) {
            val hostPart = clean.substring(0, colon).trim()
            val portPart = clean.substring(colon + 1).trim().toIntOrNull()
            if (hostPart.isNotEmpty() && portPart != null && portPart in 1..65535) {
                return hostPart to portPart
            }
        }
        return clean to null
    }

    fun evictHost(host: String) {
        val clean = host.trim().lowercase()
        if (clean.isEmpty()) return
        val it = cache.keys.iterator()
        while (it.hasNext()) {
            val k = it.next()
            if (k.endsWith(":$clean")) it.remove()
        }
    }

    fun clearCache() {
        cache.clear()
        closeDohSocket()
    }

    fun resolve(
        host: String,
        mode: DnsMode,
        customOverrides: Map<String, String> = emptyMap(),
        allowSystemFallback: Boolean = true
    ): DnsResult {
        val t0 = System.nanoTime()
        val cleanHost = host.trim()
        // Check user-defined DNS host overrides first (supports ip or ip:port)
        val overrideRaw = customOverrides[cleanHost.lowercase(Locale.US)]
        if (!overrideRaw.isNullOrBlank()) {
            val (ip, _) = parseOverrideTarget(overrideRaw)
            return DnsResult(ip, "Custom DNS Override", 0L)
        }
        // Hard-block clearnet DNS lookup for .onion / .i2p / .loki overlay domains
        if (org.holo.web.security.SecurityPolicy.isPrivacyOverlayTld(cleanHost)) {
            throw IOException("Blocked clearnet DNS lookup for privacy domain: $cleanHost")
        }
        // Direct IP literals do not require DNS
        if (isIpLiteral(cleanHost)) {
            return DnsResult(cleanHost, "Direct IP", 0L)
        }
        if (mode == DnsMode.SYSTEM && !allowSystemFallback) {
            throw IOException("Unencrypted System DNS disabled in strict no-leak mode")
        }
        val cacheKey = "${mode.id}:$cleanHost"
        val now = System.currentTimeMillis()
        cache[cacheKey]?.let {
            if (it.expiresAtMs > now) {
                val ms = maxOf(0L, (System.nanoTime() - t0) / 1_000_000L)
                return DnsResult(it.ip, it.sourceLabel + " (Cached)", ms)
            }
        }

        val result = try {
            when (mode) {
                DnsMode.DOH_CLOUDFLARE -> resolveViaDoH(cleanHost, "1.1.1.1", "cloudflare-dns.com", "DoH (1.1.1.1)")
                DnsMode.DOH_QUAD9 -> resolveViaDoH(cleanHost, "9.9.9.9", "dns.quad9.net", "DoH (9.9.9.9)")
                DnsMode.DOT_CLOUDFLARE -> resolveViaDoT(cleanHost, "1.1.1.1", "cloudflare-dns.com", "DoT (1.1.1.1:853)")
                DnsMode.SYSTEM -> resolveViaSystem(cleanHost)
            }
        } catch (t: Throwable) {
            if (!allowSystemFallback) {
                if (t is IOException) throw t
                throw IOException("Encrypted DNS lookup failed for $cleanHost: ${t.message}", t)
            }
            resolveViaSystem(cleanHost)
        }

        val elapsedMs = maxOf(0L, (System.nanoTime() - t0) / 1_000_000L)
        if (cache.size > 512) {
            cache.clear()
        }
        cache[cacheKey] = CacheEntry(result.ipAddress, result.sourceLabel, now + 300_000L)
        return result.copy(latencyMs = elapsedMs)
    }

    fun queryRecords(
        host: String,
        recordType: String,
        mode: DnsMode,
        allowSystemFallback: Boolean = true
    ): List<String> {
        val cleanHost = host.trim()
        if (org.holo.web.security.SecurityPolicy.isPrivacyOverlayTld(cleanHost)) {
            return emptyList()
        }
        val qtype = when (recordType.uppercase(Locale.US)) {
            "A" -> 1
            "NS" -> 2
            "CNAME" -> 5
            "MX" -> 15
            "TXT" -> 16
            "AAAA" -> 28
            else -> 1
        }
        return try {
            val wireResp = when (mode) {
                DnsMode.DOH_QUAD9 -> fetchRawDoH(cleanHost, qtype, "9.9.9.9", "dns.quad9.net")
                DnsMode.DOT_CLOUDFLARE -> fetchRawDoT(cleanHost, qtype, "1.1.1.1", "cloudflare-dns.com")
                else -> fetchRawDoH(cleanHost, qtype, "1.1.1.1", "cloudflare-dns.com")
            }
            parseRecords(wireResp, qtype)
        } catch (_: Throwable) {
            if (allowSystemFallback && qtype == 1) {
                try {
                    InetAddress.getAllByName(cleanHost).filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
                } catch (_: Throwable) {
                    emptyList()
                }
            } else emptyList()
        }
    }

    private val sysDnsExecutor = java.util.concurrent.Executors.newCachedThreadPool { r ->
        Thread(r, "HoloSysDns").apply { isDaemon = true }
    }

    private fun resolveViaSystem(host: String, timeoutMs: Long = 5000L): DnsResult {
        val future = sysDnsExecutor.submit<Array<InetAddress>> { InetAddress.getAllByName(host) }
        val all = try {
            future.get(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (t: java.util.concurrent.TimeoutException) {
            future.cancel(true)
            throw IOException("System DNS timed out after ${timeoutMs}ms for $host", t)
        } catch (e: java.util.concurrent.ExecutionException) {
            throw (e.cause ?: e)
        }
        val ipv4 = all.firstOrNull { it is Inet4Address } ?: all.first()
        return DnsResult(ipv4.hostAddress ?: host, "System DNS")
    }

    private fun resolveViaDoT(host: String, serverIp: String, sniHost: String, label: String): DnsResult {
        val resp = fetchRawDoT(host, 1, serverIp, sniHost)
        val ip = parseFirstARecord(resp) ?: throw IOException("No A record in DoT response")
        return DnsResult(ip, label)
    }

    private fun fetchRawDoT(host: String, qtype: Int, serverIp: String, sniHost: String): ByteArray {
        val query = buildDnsQueryPacket(host, qtype)
        val socket = openTlsBootstrapSocket(serverIp, 853, sniHost, 5000)
        try {
            val out = socket.getOutputStream()
            out.write((query.size ushr 8) and 0xFF)
            out.write(query.size and 0xFF)
            out.write(query)
            out.flush()

            val inp = socket.getInputStream()
            val lenHi = inp.read()
            val lenLo = inp.read()
            if (lenHi < 0 || lenLo < 0) throw EOFException("DoT closed")
            val respLen = (lenHi shl 8) or lenLo
            return readExact(inp, respLen)
        } finally {
            try { socket.close() } catch (_: Throwable) {}
        }
    }

    private fun resolveViaDoH(host: String, serverIp: String, sniHost: String, label: String): DnsResult {
        val body = fetchRawDoH(host, 1, serverIp, sniHost)
        val ip = parseFirstARecord(body) ?: throw IOException("No A record in DoH response")
        return DnsResult(ip, label)
    }

    private var dohSocket: SSLSocket? = null
    private var dohServerKey: String? = null
    private var dohBis: BufferedInputStream? = null
    private var dohBos: BufferedOutputStream? = null

    @Synchronized
    private fun getOrCreateDohSocket(serverIp: String, sniHost: String, timeoutMs: Int): Triple<SSLSocket, BufferedInputStream, BufferedOutputStream> {
        val key = "$serverIp:443:$sniHost"
        val existing = dohSocket
        val bis = dohBis
        val bos = dohBos
        if (existing != null && bis != null && bos != null && dohServerKey == key && !existing.isClosed && existing.isConnected) {
            return Triple(existing, bis, bos)
        }
        try { existing?.close() } catch (_: Throwable) {}
        val s = openTlsBootstrapSocket(serverIp, 443, sniHost, timeoutMs)
        val bIn = BufferedInputStream(s.getInputStream(), 8192)
        val bOut = BufferedOutputStream(s.getOutputStream(), 8192)
        dohSocket = s
        dohBis = bIn
        dohBos = bOut
        dohServerKey = key
        return Triple(s, bIn, bOut)
    }

    @Synchronized
    private fun closeDohSocket() {
        try { dohSocket?.close() } catch (_: Throwable) {}
        dohSocket = null
        dohBis = null
        dohBos = null
        dohServerKey = null
    }

    private fun fetchRawDoH(host: String, qtype: Int, serverIp: String, sniHost: String): ByteArray {
        val query = buildDnsQueryPacket(host, qtype)
        val reqHeaders = StringBuilder()
            .append("POST /dns-query HTTP/1.1\r\n")
            .append("Host: ").append(sniHost).append("\r\n")
            .append("Accept: application/dns-message\r\n")
            .append("Content-Type: application/dns-message\r\n")
            .append("Content-Length: ").append(query.size).append("\r\n")
            .append("Connection: keep-alive\r\n\r\n")
            .toString()
            .toByteArray(ascii)

        for (attempt in 0..1) {
            val (socket, inp, out) = synchronized(this) { getOrCreateDohSocket(serverIp, sniHost, 5000) }
            try {
                socket.soTimeout = 5000
                out.write(reqHeaders)
                out.write(query)
                out.flush()

                val statusLine = readAsciiLineOrNull(inp) ?: throw EOFException("Empty DoH response")
                var contentLen = -1
                var connectionClose = false
                while (true) {
                    val line = readAsciiLineOrNull(inp) ?: break
                    if (line.isEmpty()) break
                    val lower = line.lowercase(Locale.US)
                    if (lower.startsWith("content-length:")) {
                        contentLen = lower.substringAfter(':').trim().toIntOrNull() ?: -1
                    } else if (lower.startsWith("connection:") && lower.contains("close")) {
                        connectionClose = true
                    }
                }
                if (contentLen < 0) {
                    throw IOException("Missing Content-Length in DoH response: $statusLine")
                }
                val body = readExact(inp, contentLen)
                if (connectionClose) {
                    synchronized(this) { closeDohSocket() }
                }
                return body
            } catch (t: Throwable) {
                synchronized(this) { closeDohSocket() }
                if (attempt == 1) throw t
            }
        }
        throw IOException("Failed to query DoH for $host")
    }

    private fun readAsciiLineOrNull(inp: InputStream): String? {
        val baos = ByteArrayOutputStream(128)
        var readAny = false
        while (true) {
            val b = inp.read()
            if (b < 0) return if (!readAny) null else String(baos.toByteArray(), ascii)
            readAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
            if (baos.size() > 4096) break
        }
        return String(baos.toByteArray(), ascii)
    }

    private fun openTlsBootstrapSocket(ip: String, port: Int, sniHost: String, timeoutMs: Int): SSLSocket {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val ssl = factory.createSocket() as SSLSocket
        ssl.tcpNoDelay = true
        ssl.soTimeout = timeoutMs
        ssl.connect(InetSocketAddress(ip, port), timeoutMs)
        TlsCompat.configureAndHandshake(ssl, sniHost)
        return ssl
    }

    private fun buildDnsQueryPacket(host: String, qtype: Int = 1): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x48, 0x57, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
        for (label in host.trimEnd('.').split('.')) {
            if (label.isEmpty()) continue
            val bytes = label.toByteArray(ascii)
            out.write(bytes.size and 0x3F)
            out.write(bytes)
        }
        out.write(0x00)
        out.write((qtype ushr 8) and 0xFF)
        out.write(qtype and 0xFF)
        out.write(0x00)
        out.write(0x01)
        return out.toByteArray()
    }

    private fun parseFirstARecord(packet: ByteArray): String? {
        return parseRecords(packet, 1).firstOrNull()
    }

    private fun parseRecords(packet: ByteArray, targetType: Int): List<String> {
        val out = ArrayList<String>()
        if (packet.size < 12) return out
        val qdCount = ((packet[4].toInt() and 0xFF) shl 8) or (packet[5].toInt() and 0xFF)
        val anCount = ((packet[6].toInt() and 0xFF) shl 8) or (packet[7].toInt() and 0xFF)
        var pos = 12
        for (q in 0 until qdCount) {
            pos = skipDnsName(packet, pos)
            if (pos < 0 || pos + 4 > packet.size) return out
            pos += 4
        }
        for (a in 0 until anCount) {
            pos = skipDnsName(packet, pos)
            if (pos < 0 || pos + 10 > packet.size) return out
            val type = ((packet[pos].toInt() and 0xFF) shl 8) or (packet[pos + 1].toInt() and 0xFF)
            val rdLength = ((packet[pos + 8].toInt() and 0xFF) shl 8) or (packet[pos + 9].toInt() and 0xFF)
            pos += 10
            if (pos + rdLength > packet.size) return out
            if (type == targetType) {
                when (type) {
                    1 -> if (rdLength == 4) {
                        out.add(
                            "${packet[pos].toInt() and 0xFF}.${packet[pos + 1].toInt() and 0xFF}." +
                                "${packet[pos + 2].toInt() and 0xFF}.${packet[pos + 3].toInt() and 0xFF}"
                        )
                    }
                    28 -> if (rdLength == 16) {
                        val groups = ArrayList<String>(8)
                        for (g in 0 until 8) {
                            val hi = packet[pos + g * 2].toInt() and 0xFF
                            val lo = packet[pos + g * 2 + 1].toInt() and 0xFF
                            groups.add(String.format("%x", (hi shl 8) or lo))
                        }
                        out.add(groups.joinToString(":"))
                    }
                    2, 5 -> out.add(readDnsName(packet, pos))
                    15 -> if (rdLength >= 3) {
                        val pref = ((packet[pos].toInt() and 0xFF) shl 8) or (packet[pos + 1].toInt() and 0xFF)
                        out.add("$pref ${readDnsName(packet, pos + 2)}")
                    }
                    16 -> {
                        var p = pos
                        val txt = StringBuilder()
                        while (p < pos + rdLength) {
                            val sLen = packet[p].toInt() and 0xFF
                            p++
                            val take = minOf(sLen, pos + rdLength - p)
                            if (take > 0) {
                                txt.append(String(packet, p, take, ascii))
                                p += take
                            }
                        }
                        if (txt.isNotEmpty()) out.add(txt.toString())
                    }
                }
            }
            pos += rdLength
        }
        return out
    }

    private fun readDnsName(packet: ByteArray, start: Int): String {
        val parts = ArrayList<String>()
        var pos = start
        var steps = 0
        while (pos in packet.indices && steps < 64) {
            steps++
            val len = packet[pos].toInt() and 0xFF
            if (len == 0) break
            if ((len and 0xC0) == 0xC0) {
                if (pos + 1 >= packet.size) break
                val ptr = ((len and 0x3F) shl 8) or (packet[pos + 1].toInt() and 0xFF)
                pos = ptr
                continue
            }
            if (pos + 1 + len > packet.size) break
            parts.add(String(packet, pos + 1, len, ascii))
            pos += 1 + len
        }
        return parts.joinToString(".")
    }

    private fun skipDnsName(packet: ByteArray, start: Int): Int {
        var pos = start
        var steps = 0
        while (pos in packet.indices && steps < 128) {
            steps++
            val len = packet[pos].toInt() and 0xFF
            if (len == 0) return pos + 1
            if ((len and 0xC0) == 0xC0) {
                return if (pos + 2 <= packet.size) pos + 2 else -1
            }
            if ((len and 0xC0) != 0) return -1
            pos += 1 + len
        }
        return -1
    }

    private fun readExact(inp: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val r = inp.read(buf, off, count - off)
            if (r < 0) throw EOFException("Unexpected EOF")
            off += r
        }
        return buf
    }

    private fun readAllBytesCapped(inp: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        var total = 0
        while (total < maxBytes) {
            val r = inp.read(buf)
            if (r < 0) break
            out.write(buf, 0, r)
            total += r
        }
        return out.toByteArray()
    }

    private fun findHeaderBodySplit(data: ByteArray): Int {
        for (i in 0 until data.size - 3) {
            if (data[i] == '\r'.code.toByte() &&
                data[i + 1] == '\n'.code.toByte() &&
                data[i + 2] == '\r'.code.toByte() &&
                data[i + 3] == '\n'.code.toByte()) {
                return i + 4
            }
        }
        return -1
    }

    private fun isIpLiteral(host: String): Boolean {
        return host.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")) || host.contains(':')
    }
}
