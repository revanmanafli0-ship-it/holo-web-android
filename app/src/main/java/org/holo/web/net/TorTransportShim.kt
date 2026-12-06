/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.net

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.charset.Charset
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Built-in pure-Kotlin SOCKS5 Pluggable Transport (PT) Shim for Tor.
 * Bridges local Tor daemon connections to:
 * - WebTunnel (HTTPS WebSocket / Upgrade relay)
 * - meek / meek_lite (HTTPS domain fronting relay)
 * - Companion/External SOCKS5 PT proxies (obfs4, snowflake, conjure)
 */
object TorTransportShim {

    private val UTF8: Charset = Charset.forName("UTF-8")
    private val isRunning = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var boundPort: Int = -1
    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "HoloTorPtShim").apply { isDaemon = true }
    }
    @Volatile
    private var externalPtProxyPort: Int = 0
    private val openSockets = Collections.synchronizedSet(HashSet<Socket>())
    private val bridgeUrlMap = ConcurrentHashMap<String, TorBridgeConfig.ParsedBridge>()

    fun start(context: Context, bridgeLines: List<String>): Int {
        externalPtProxyPort = try {
            org.holo.web.BrowserPreferences.getTorPtProxyPort(context)
        } catch (_: Throwable) {
            0
        }
        if (isRunning.get() && boundPort in 1..65535) {
            updateBridges(bridgeLines)
            return boundPort
        }
        synchronized(this) {
            if (isRunning.get() && boundPort in 1..65535) {
                updateBridges(bridgeLines)
                return boundPort
            }
            updateBridges(bridgeLines)
            val ss = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
            serverSocket = ss
            boundPort = ss.localPort
            isRunning.set(true)

            pool.execute {
                while (isRunning.get() && !ss.isClosed) {
                    try {
                        val client = ss.accept()
                        client.tcpNoDelay = true
                        client.soTimeout = 45_000
                        openSockets.add(client)
                        pool.execute { handleSocksClient(client) }
                    } catch (_: Throwable) {
                        break
                    }
                }
            }
            return boundPort
        }
    }

    fun updateBridges(bridgeLines: List<String>) {
        bridgeUrlMap.clear()
        for (line in bridgeLines) {
            val parsed = TorBridgeConfig.parseBridge(line) ?: continue
            bridgeUrlMap[parsed.endpoint.lowercase()] = parsed
        }
    }

    fun getPort(): Int = boundPort

    fun stop() {
        isRunning.set(false)
        boundPort = -1
        externalPtProxyPort = 0
        try { serverSocket?.close() } catch (_: Throwable) {}
        serverSocket = null
        synchronized(openSockets) {
            for (s in openSockets) {
                try { s.close() } catch (_: Throwable) {}
            }
            openSockets.clear()
        }
        bridgeUrlMap.clear()
    }

    private fun handleSocksClient(client: Socket) {
        var remoteSocket: Socket? = null
        try {
            val cin = BufferedInputStream(client.getInputStream(), 16384)
            val cout = BufferedOutputStream(client.getOutputStream(), 16384)

            // 1. SOCKS5 Handshake Greeting: [0x05, NMETHODS, METHODS...]
            val ver = cin.read()
            if (ver != 0x05) throw IOException("Invalid SOCKS version: $ver")
            val nMethods = cin.read()
            if (nMethods <= 0) throw IOException("Missing SOCKS methods")
            val methods = ByteArray(nMethods)
            readExact(cin, methods)
            // Respond with NO AUTHENTICATION REQUIRED (0x00)
            cout.write(byteArrayOf(0x05, 0x00))
            cout.flush()

            // 2. SOCKS5 Request: [0x05, CMD=0x01, RSV=0x00, ATYP, DST.ADDR, DST.PORT]
            val rVer = cin.read()
            val cmd = cin.read()
            cin.read() // RSV
            val atyp = cin.read()
            if (rVer != 0x05 || cmd != 0x01) {
                cout.write(byteArrayOf(0x05, 0x07, 0x00, 0x01, 0, 0, 0, 0, 0, 0)) // Command not supported
                cout.flush()
                return
            }

            val targetHost = when (atyp) {
                0x01 -> { // IPv4
                    val ipBytes = ByteArray(4)
                    readExact(cin, ipBytes)
                    InetAddress.getByAddress(ipBytes).hostAddress ?: "127.0.0.1"
                }
                0x03 -> { // Domain name
                    val len = cin.read()
                    val domainBytes = ByteArray(len)
                    readExact(cin, domainBytes)
                    String(domainBytes, UTF8)
                }
                0x04 -> { // IPv6
                    val ip6Bytes = ByteArray(16)
                    readExact(cin, ip6Bytes)
                    InetAddress.getByAddress(ip6Bytes).hostAddress ?: "::1"
                }
                else -> throw IOException("Unsupported SOCKS address type: $atyp")
            }
            val portHi = cin.read()
            val portLo = cin.read()
            if (portHi < 0 || portLo < 0) throw EOFException("Truncated SOCKS port")
            val targetPort = (portHi shl 8) or portLo
            val targetKey = "$targetHost:$targetPort".lowercase()
            val bridgeMeta = bridgeUrlMap[targetKey]

            // 3. Connect to upstream transport tunnel
            val tunnel = connectTransport(targetHost, targetPort, bridgeMeta)
            remoteSocket = tunnel.socket
            remoteSocket.tcpNoDelay = true
            openSockets.add(remoteSocket)

            // 4. Send SOCKS5 Success Response
            cout.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, portHi.toByte(), portLo.toByte()))
            cout.flush()

            // 5. Bidirectional Stream Pipe (RFC 6455 binary framing when WebTunnel)
            val rin = tunnel.preBufferedIn ?: BufferedInputStream(remoteSocket.getInputStream(), 16384)
            val rout = BufferedOutputStream(remoteSocket.getOutputStream(), 16384)

            if (tunnel.isWebSocketFramed) {
                val t = Thread({
                    try {
                        pipeRawToWebSocket(cin, rout)
                    } catch (_: Throwable) {
                    } finally {
                        try { remoteSocket.shutdownOutput() } catch (_: Throwable) {}
                    }
                }, "HoloPtWsOut")
                t.isDaemon = true
                t.start()

                pipeWebSocketToRaw(rin, cout)
            } else {
                val t = Thread({
                    try {
                        pipeStream(cin, rout)
                    } catch (_: Throwable) {
                    } finally {
                        try { remoteSocket.shutdownOutput() } catch (_: Throwable) {}
                    }
                }, "HoloPtPipeOut")
                t.isDaemon = true
                t.start()

                pipeStream(rin, cout)
            }
        } catch (_: Throwable) {
        } finally {
            openSockets.remove(client)
            if (remoteSocket != null) openSockets.remove(remoteSocket)
            try { client.close() } catch (_: Throwable) {}
            try { remoteSocket?.close() } catch (_: Throwable) {}
        }
    }

    private data class TunnelConnection(
        val socket: Socket,
        val isWebSocketFramed: Boolean,
        val preBufferedIn: BufferedInputStream? = null
    )

    private fun connectTransport(targetHost: String, targetPort: Int, bridge: TorBridgeConfig.ParsedBridge?): TunnelConnection {
        val transport = bridge?.transport?.lowercase() ?: "auto"
        val webTunnelUrl = bridge?.params?.get("url")
        val frontHost = bridge?.params?.get("front")
        val ptPort = externalPtProxyPort

        return when {
            // WebTunnel Pure-Kotlin HTTPS WebSocket / Upgrade Bridge (RFC 6455 binary framed)
            transport == "webtunnel" && !webTunnelUrl.isNullOrBlank() -> {
                openWebTunnel(webTunnelUrl, targetHost, targetPort)
            }
            // meek Domain Fronted HTTPS Tunnel
            (transport == "meek" || transport == "meek_lite") && !webTunnelUrl.isNullOrBlank() -> {
                TunnelConnection(openMeekTunnel(webTunnelUrl, frontHost ?: "", targetHost, targetPort), false)
            }
            // Chain to companion external PT SOCKS5 proxy (e.g. obfs4proxy / snowflake / conjure) if configured
            ptPort in 1..65535 -> {
                TunnelConnection(
                    Socks5SocketFactory.connectThroughSocks5("127.0.0.1", ptPort, targetHost, targetPort, 25_000),
                    false
                )
            }
            // Direct or Fallback TCP Socket
            else -> {
                val sock = Socket()
                sock.soTimeout = 45_000
                sock.connect(InetSocketAddress(targetHost, targetPort), 25_000)
                TunnelConnection(sock, false)
            }
        }
    }

    private fun sanitizeHeaderToken(raw: String): String =
        raw.replace("\r", "").replace("\n", "").replace("\u0000", "")

    private fun randomWebSocketKey(): String {
        val nonce = ByteArray(16)
        java.security.SecureRandom().nextBytes(nonce)
        return encodeBase64(nonce)
    }

    private fun encodeBase64(data: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val sb = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val has1 = i + 1 < data.size
            val has2 = i + 2 < data.size
            val b1 = if (has1) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (has2) data[i + 2].toInt() and 0xFF else 0
            val triplet = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(alphabet[(triplet ushr 18) and 0x3F])
            sb.append(alphabet[(triplet ushr 12) and 0x3F])
            sb.append(if (has1) alphabet[(triplet ushr 6) and 0x3F] else '=')
            sb.append(if (has2) alphabet[triplet and 0x3F] else '=')
            i += 3
        }
        return sb.toString()
    }

    private fun openWebTunnel(endpointUrl: String, targetHost: String, targetPort: Int): TunnelConnection {
        val uri = URI(sanitizeHeaderToken(endpointUrl))
        val scheme = uri.scheme ?: "https"
        val host = sanitizeHeaderToken(uri.host ?: targetHost)
        val port = if (uri.port > 0) uri.port else if (scheme == "https") 443 else 80
        val rawPath = if (uri.rawPath.isNullOrEmpty()) "/tunnel" else uri.rawPath
        val rawQuery = if (uri.rawQuery.isNullOrEmpty()) "" else "?${uri.rawQuery}"
        val path = sanitizeHeaderToken("$rawPath$rawQuery")

        val rawSocket = Socket()
        rawSocket.soTimeout = 45_000
        rawSocket.connect(InetSocketAddress(host, port), 25_000)

        val tlsSocket = if (scheme == "https") {
            val sf = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = sf.createSocket(rawSocket, host, port, true) as SSLSocket
            TlsCompat.configureAndHandshake(ssl, host, TlsCompat.TlsPolicy.STRONG_AEAD)
            ssl
        } else {
            rawSocket
        }

        val out = BufferedOutputStream(tlsSocket.getOutputStream(), 4096)
        val inp = BufferedInputStream(tlsSocket.getInputStream(), 16384)
        val wsKey = randomWebSocketKey()
        val req = buildString {
            append("GET ").append(path).append(" HTTP/1.1\r\n")
            append("Host: ").append(host).append("\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
            append("Sec-WebSocket-Version: 13\r\n\r\n")
        }
        out.write(req.toByteArray(UTF8))
        out.flush()

        // Read HTTP 101 Switching Protocols
        val line = readLine(inp) ?: throw IOException("WebTunnel connection closed")
        if (!line.contains("101") && !line.contains("200")) {
            throw IOException("WebTunnel server rejected upgrade: $line")
        }
        // Drain response headers until empty line
        while (true) {
            val h = readLine(inp) ?: break
            if (h.isEmpty()) break
        }
        return TunnelConnection(tlsSocket, isWebSocketFramed = true, preBufferedIn = inp)
    }

    private fun pipeRawToWebSocket(cin: InputStream, wsOut: OutputStream) {
        val rng = java.security.SecureRandom()
        val buf = ByteArray(16384)
        val mask = ByteArray(4)
        while (true) {
            val r = cin.read(buf)
            if (r <= 0) break
            rng.nextBytes(mask)
            // RFC 6455 FIN=1, opcode=2 (binary) = 0x82
            wsOut.write(0x82)
            when {
                r <= 125 -> wsOut.write(0x80 or r)
                else -> {
                    wsOut.write(0x80 or 126)
                    wsOut.write((r ushr 8) and 0xFF)
                    wsOut.write(r and 0xFF)
                }
            }
            wsOut.write(mask)
            for (i in 0 until r) {
                buf[i] = (buf[i].toInt() xor mask[i and 3].toInt()).toByte()
            }
            wsOut.write(buf, 0, r)
            wsOut.flush()
        }
    }

    private fun pipeWebSocketToRaw(wsIn: InputStream, cout: OutputStream) {
        while (true) {
            val b0 = wsIn.read()
            if (b0 < 0) break
            val b1 = wsIn.read()
            if (b1 < 0) break
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            val lenCode = b1 and 0x7F
            val payloadLen: Long = when {
                lenCode <= 125 -> lenCode.toLong()
                lenCode == 126 -> {
                    val hi = wsIn.read()
                    val lo = wsIn.read()
                    if (hi < 0 || lo < 0) break
                    ((hi shl 8) or lo).toLong()
                }
                else -> {
                    val lenBytes = ByteArray(8)
                    readExact(wsIn, lenBytes)
                    var v = 0L
                    for (lb in lenBytes) v = (v shl 8) or (lb.toLong() and 0xFFL)
                    v
                }
            }
            if (payloadLen < 0 || payloadLen > 4 * 1024 * 1024) break
            val mask = if (masked) {
                ByteArray(4).also { readExact(wsIn, it) }
            } else {
                null
            }
            val payload = ByteArray(payloadLen.toInt())
            if (payload.isNotEmpty()) {
                readExact(wsIn, payload)
                if (mask != null) {
                    for (i in payload.indices) {
                        payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
                    }
                }
            }
            if (opcode == 0x08) break // Close frame
            if (opcode == 0x09) continue // Ping
            if (opcode == 0x0A) continue // Pong
            if (payload.isNotEmpty()) {
                cout.write(payload)
                cout.flush()
            }
        }
    }

    private fun openMeekTunnel(endpointUrl: String, frontHost: String, targetHost: String, targetPort: Int): Socket {
        val uri = URI(sanitizeHeaderToken(endpointUrl))
        val sniHost = sanitizeHeaderToken(if (frontHost.isNotBlank()) frontHost else (uri.host ?: targetHost))
        val port = if (uri.port > 0) uri.port else 443
        val rawSocket = Socket()
        rawSocket.soTimeout = 45_000
        rawSocket.connect(InetSocketAddress(sniHost, port), 25_000)

        val sf = SSLSocketFactory.getDefault() as SSLSocketFactory
        val ssl = sf.createSocket(rawSocket, sniHost, port, true) as SSLSocket
        TlsCompat.configureAndHandshake(ssl, sniHost, TlsCompat.TlsPolicy.AUTO)
        return ssl
    }

    private fun pipeStream(inp: InputStream, out: OutputStream) {
        val buf = ByteArray(16384)
        while (true) {
            val r = inp.read(buf)
            if (r <= 0) break
            out.write(buf, 0, r)
            out.flush()
        }
    }

    private fun readExact(inp: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val r = inp.read(buf, off, buf.size - off)
            if (r < 0) throw EOFException("Unexpected EOF")
            off += r
        }
    }

    private fun readLine(inp: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = inp.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 4096) break
        }
        return sb.toString()
    }
}
