/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.net

import android.util.Base64
import org.holo.web.BrowserPreferences.DnsMode
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.nio.charset.Charset
import java.security.SecureRandom
import java.util.Collections
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Lightweight RFC 6455 WebSocket (ws/wss) and Server-Sent Events (SSE) live monitor (:ws).
 */
class WebSocketSseMonitor(private val dnsResolver: EncryptedDnsResolver) {

    data class StreamEvent(
        val timestampMs: Long,
        val direction: String, // SYS, IN, OUT, SSE, ERR
        val detail: String
    )

    private val events = Collections.synchronizedList(ArrayList<StreamEvent>())
    @Volatile private var activeSocket: Socket? = null
    @Volatile private var activeOut: OutputStream? = null
    @Volatile private var isWebSocket = false
    @Volatile var connectedUrl: String = ""
        private set
    @Volatile var isConnected: Boolean = false
        private set

    var onUpdate: (() -> Unit)? = null

    private val utf8 = Charset.forName("UTF-8")
    private val rng = SecureRandom()

    fun getEvents(): List<StreamEvent> = synchronized(events) { ArrayList(events) }

    fun clearEvents() {
        synchronized(events) { events.clear() }
        onUpdate?.invoke()
    }

    fun recordScriptDetectedEndpoint(url: String) {
        addEvent("SYS", "Detected in page script: $url")
    }

    private fun addEvent(dir: String, msg: String) {
        synchronized(events) {
            if (events.size >= 300) events.removeAt(0)
            events.add(StreamEvent(System.currentTimeMillis(), dir, msg))
        }
        onUpdate?.invoke()
    }

    fun disconnect() {
        isConnected = false
        try { activeSocket?.close() } catch (_: Throwable) {}
        activeSocket = null
        activeOut = null
    }

    fun sendWebSocketText(text: String) {
        val out = activeOut ?: throw IOException("No active WebSocket stream")
        if (!isWebSocket) throw IOException("SSE streams are read-only")
        val payload = text.toByteArray(utf8)
        val mask = ByteArray(4).also { rng.nextBytes(it) }
        val frame = ByteArrayOutputStream()
        frame.write(0x81) // FIN=1, opcode=1 (text)
        when {
            payload.size <= 125 -> frame.write(0x80 or payload.size)
            payload.size <= 65535 -> {
                frame.write(0x80 or 126)
                frame.write((payload.size ushr 8) and 0xFF)
                frame.write(payload.size and 0xFF)
            }
            else -> throw IOException("Frame too large")
        }
        frame.write(mask)
        for (i in payload.indices) {
            frame.write(payload[i].toInt() xor mask[i % 4].toInt())
        }
        synchronized(out) {
            out.write(frame.toByteArray())
            out.flush()
        }
        addEvent("OUT", text)
    }

    fun connectAndListenBlocking(
        rawUrl: String,
        dnsMode: DnsMode,
        useTor: Boolean,
        proxyHost: String,
        proxyPort: Int,
        customDns: Map<String, String> = emptyMap(),
        tlsPolicy: TlsCompat.TlsPolicy = TlsCompat.TlsPolicy.AUTO,
        httpsOnlyClearnet: Boolean = false,
        allowDnsFallback: Boolean = true
    ) {
        disconnect()
        connectedUrl = rawUrl.trim()
        val uri = URI(connectedUrl)
        val scheme = (uri.scheme ?: "wss").lowercase()
        val isTls = scheme == "wss" || scheme == "https"
        val isSse = scheme == "http" || scheme == "https"
        isWebSocket = !isSse
        val host = uri.host ?: throw IOException("Missing host")
        if (org.holo.web.security.SecurityPolicy.isPrivacyOverlayTld(host) && !useTor) {
            throw IOException("Privacy overlay domain ($host) requires active Tor SOCKS5 proxy")
        }
        if (httpsOnlyClearnet && !isTls &&
            !org.holo.web.security.SecurityPolicy.isPrivacyOverlayTld(host) &&
            !org.holo.web.security.SecurityPolicy.isLoopbackHost(host)
        ) {
            throw IOException("Blocked plaintext WebSocket/SSE stream in Security Enhancement Mode")
        }
        val port = if (uri.port > 0) uri.port else if (isTls) 443 else 80
        val path = buildString {
            append(uri.rawPath?.ifEmpty { "/" } ?: "/")
            if (!uri.rawQuery.isNullOrEmpty()) append('?').append(uri.rawQuery)
        }

        val customRaw = customDns[host.lowercase()]
        val dns = if (!customRaw.isNullOrBlank()) {
            dnsResolver.resolve(host, dnsMode, customDns, allowSystemFallback = allowDnsFallback)
        } else if (useTor) {
            EncryptedDnsResolver.DnsResult("$proxyHost:$proxyPort", "SOCKS5 Remote DNS", 0L)
        } else {
            dnsResolver.resolve(host, dnsMode, customDns, allowSystemFallback = allowDnsFallback)
        }
        if (dns.ipAddress == "0.0.0.0" || dns.ipAddress == "::") throw IOException("Blocked by local hosts rule")
        addEvent("SYS", "Connecting $scheme://$host:$port (${dns.ipAddress})...")

        val baseSock = if (useTor) {
            Socks5SocketFactory.connectThroughSocks5(proxyHost, proxyPort, host, port, 45_000)
        } else {
            Socket().apply {
                soTimeout = 30_000
                connect(InetSocketAddress(dns.ipAddress, port), 10_000)
            }
        }
        val sock: Socket = if (isTls) {
            val f = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = f.createSocket(baseSock, host, port, true) as SSLSocket
            ssl.soTimeout = 30_000
            TlsCompat.configureAndHandshake(ssl, host, tlsPolicy)
            ssl
        } else {
            baseSock
        }
        activeSocket = sock
        val out = sock.getOutputStream()
        activeOut = out
        val inp = BufferedInputStream(sock.getInputStream())

        if (isSse) {
            val req = "GET $path HTTP/1.1\r\nHost: $host\r\nAccept: text/event-stream\r\nCache-Control: no-cache\r\nConnection: keep-alive\r\n\r\n"
            out.write(req.toByteArray(utf8))
            out.flush()
            val status = readHttpHeaders(inp)
            addEvent("SYS", "SSE connected: $status")
            isConnected = true
            while (isConnected) {
                val line = readLine(inp) ?: break
                if (line.isNotEmpty()) {
                    addEvent("SSE", line)
                }
            }
        } else {
            val keyBytes = ByteArray(16).also { rng.nextBytes(it) }
            val secKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
            val req = "GET $path HTTP/1.1\r\n" +
                "Host: $host\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $secKey\r\n" +
                "Sec-WebSocket-Version: 13\r\n\r\n"
            out.write(req.toByteArray(utf8))
            out.flush()
            val status = readHttpHeaders(inp)
            addEvent("SYS", "WebSocket handshake: $status")
            if (!status.contains("101")) {
                throw IOException("WebSocket upgrade failed: $status")
            }
            isConnected = true
            while (isConnected) {
                val b0 = inp.read()
                if (b0 < 0) break
                val b1 = inp.read()
                if (b1 < 0) break
                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) {
                    val h = inp.read(); val l = inp.read()
                    if (h < 0 || l < 0) break
                    len = ((h shl 8) or l).toLong()
                } else if (len == 127L) {
                    var v = 0L
                    for (i in 0 until 8) {
                        val b = inp.read()
                        if (b < 0) throw EOFException()
                        v = (v shl 8) or b.toLong()
                    }
                    len = v
                }
                val maskKey = if (masked) readExact(inp, 4) else null
                val cappedLen = minOf(len, 65536L).toInt()
                val payload = readExact(inp, cappedLen)
                if (len > cappedLen) {
                    var rem = len - cappedLen
                    while (rem > 0) {
                        val skipped = inp.skip(rem)
                        if (skipped <= 0) break
                        rem -= skipped
                    }
                }
                if (maskKey != null) {
                    for (i in payload.indices) {
                        payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
                    }
                }
                when (opcode) {
                    0x8 -> {
                        addEvent("SYS", "Server closed WebSocket (opcode 8)")
                        break
                    }
                    0x9 -> { // Ping -> Pong
                        val pong = byteArrayOf(0x8A.toByte(), 0x80.toByte(), 0, 0, 0, 0)
                        synchronized(out) { out.write(pong); out.flush() }
                        addEvent("SYS", "PING -> PONG")
                    }
                    0x1, 0x0 -> addEvent("IN", String(payload, utf8))
                    0x2 -> addEvent("IN", "[Binary ${payload.size} bytes]")
                }
            }
        }
        isConnected = false
        addEvent("SYS", "Disconnected")
    }

    private fun readHttpHeaders(inp: InputStream): String {
        val status = readLine(inp) ?: throw EOFException("No HTTP status line")
        while (true) {
            val line = readLine(inp) ?: break
            if (line.isEmpty()) break
        }
        return status
    }

    private fun readLine(inp: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (out.size() < 8192) {
            val b = inp.read()
            if (b < 0) return if (out.size() == 0) null else String(out.toByteArray(), utf8)
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return String(out.toByteArray(), utf8)
    }

    private fun readExact(inp: InputStream, n: Int): ByteArray {
        val buf = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = inp.read(buf, off, n - off)
            if (r < 0) throw EOFException("Unexpected EOF")
            off += r
        }
        return buf
    }
}
