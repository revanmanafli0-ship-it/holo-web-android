/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.net

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.Charset

/**
 * RFC 1928 SOCKS5 client with remote hostname tunneling (ATYP = 0x03)
 * to eliminate DNS leaks when routing through Orbot / Tor (127.0.0.1:9050).
 */
object Socks5SocketFactory {

    class Socks5ProxyException(
        val proxyHost: String,
        val proxyPort: Int,
        cause: Throwable
    ) : IOException(
        "SOCKS5 proxy unreachable at $proxyHost:$proxyPort (${cause.message ?: cause.javaClass.simpleName})",
        cause
    )

    class Socks5TargetException(
        val targetHost: String,
        val replyCode: Int,
        detail: String
    ) : IOException("Tor/SOCKS5 target failed for $targetHost ($detail, code=0x${replyCode.toString(16)})")

    private val ASCII: Charset = Charset.forName("US-ASCII")

    fun isProxyReachable(proxyHost: String, proxyPort: Int, timeoutMs: Int = 700): Boolean {
        val sock = Socket()
        return try {
            sock.soTimeout = timeoutMs
            sock.connect(InetSocketAddress(proxyHost, proxyPort), timeoutMs)
            true
        } catch (_: Throwable) {
            false
        } finally {
            try { sock.close() } catch (_: Throwable) {}
        }
    }

    fun connectThroughSocks5(
        proxyHost: String,
        proxyPort: Int,
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int
    ): Socket {
        val cleanProxyHost = proxyHost.trim().trimStart('[').trimEnd(']')
        val socket = Socket()
        var proxyHandshakeDone = false
        try {
            val connectTimeout = minOf(timeoutMs, 15_000)
            socket.soTimeout = timeoutMs
            socket.connect(InetSocketAddress(cleanProxyHost, proxyPort), connectTimeout)
            val out = socket.getOutputStream()
            val inp = socket.getInputStream()

            // Greeting: VER=5, NMETHODS=1, METHOD=0x00 (No Auth)
            out.write(byteArrayOf(0x05, 0x01, 0x00))
            out.flush()

            val greetResp = readFully(inp, 2)
            if (greetResp[0] != 0x05.toByte() || greetResp[1] != 0x00.toByte()) {
                throw IOException("SOCKS5 authentication negotiation failed")
            }
            proxyHandshakeDone = true

            val hostBytes = targetHost.toByteArray(ASCII)
            if (hostBytes.size > 255) {
                throw Socks5TargetException(targetHost, 0x01, "Hostname exceeds SOCKS5 255-byte limit")
            }

            val req = ByteArray(7 + hostBytes.size)
            req[0] = 0x05 // VER
            req[1] = 0x01 // CMD = CONNECT
            req[2] = 0x00 // RSV
            req[3] = 0x03 // ATYP = DOMAINNAME (zero DNS leak)
            req[4] = hostBytes.size.toByte()
            System.arraycopy(hostBytes, 0, req, 5, hostBytes.size)
            req[5 + hostBytes.size] = ((targetPort ushr 8) and 0xFF).toByte()
            req[6 + hostBytes.size] = (targetPort and 0xFF).toByte()
            out.write(req)
            out.flush()

            val replyHead = readFully(inp, 4)
            if (replyHead[0] != 0x05.toByte()) {
                throw Socks5TargetException(targetHost, 0x01, "Invalid SOCKS5 reply version")
            }
            val rep = replyHead[1].toInt() and 0xFF
            if (rep != 0x00) {
                val desc = when (rep) {
                    0x01 -> "General SOCKS/Tor failure (onion unreachable or timed out)"
                    0x02 -> "Connection not allowed by ruleset"
                    0x03 -> "Network unreachable"
                    0x04 -> "Host unreachable"
                    0x05 -> "Connection refused"
                    0x06 -> "TTL expired / Onion circuit timeout"
                    0x07 -> "Command not supported"
                    0x08 -> "Address type not supported"
                    else -> "SOCKS5 reply 0x${rep.toString(16)}"
                }
                throw Socks5TargetException(targetHost, rep, desc)
            }
            when (replyHead[3].toInt() and 0xFF) {
                0x01 -> readFully(inp, 6)  // IPv4 + port
                0x04 -> readFully(inp, 18) // IPv6 + port
                0x03 -> {
                    val len = inp.read()
                    if (len < 0) throw EOFException("Unexpected EOF reading SOCKS5 bound domain")
                    readFully(inp, len + 2)
                }
                else -> throw Socks5TargetException(targetHost, 0x08, "Unsupported SOCKS5 bound address type")
            }
            return socket
        } catch (e: Socks5ProxyException) {
            try { socket.close() } catch (_: Throwable) {}
            throw e
        } catch (e: Socks5TargetException) {
            try { socket.close() } catch (_: Throwable) {}
            throw e
        } catch (e: IOException) {
            try { socket.close() } catch (_: Throwable) {}
            if (proxyHandshakeDone) {
                throw Socks5TargetException(
                    targetHost,
                    0x06,
                    "Tor circuit timed out or closed (${e.message ?: e.javaClass.simpleName})"
                )
            }
            throw Socks5ProxyException(cleanProxyHost, proxyPort, e)
        }
    }

    private fun readFully(inp: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val r = inp.read(buf, off, count - off)
            if (r < 0) throw EOFException("SOCKS5 stream closed prematurely")
            off += r
        }
        return buf
    }
}
