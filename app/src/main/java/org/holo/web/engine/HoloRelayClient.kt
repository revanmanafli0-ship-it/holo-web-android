/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

import org.holo.web.BrowserPreferences.DnsMode
import org.holo.web.net.TlsCompat
import org.holo.web.net.TlsNetworkClient
import org.holo.web.security.SecurityPolicy
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.CRC32
import java.util.zip.InflaterInputStream

/**
 * HoloRelay Wire Protocol v1 (HRW1) binary client for Mode B (Lite Mode).
 * Header layout (24 bytes, Big-Endian):
 *   0..3   Magic "HRW1" (0x48525731)
 *   4      Protocol Version (1)
 *   5      Compression (0=None, 1=Zstd, 2=Deflate/Zlib)
 *   6..7   Flags
 *   8..11  Payload Length
 *   12..15 Uncompressed Length
 *   16..19 CRC32 Checksum
 *   20..21 HTTP Status
 *   22..23 Asset Count
 */
class HoloRelayClient(private val networkClient: TlsNetworkClient) {

    data class RelayPagePacket(
        val title: String,
        val finalUrl: String,
        val htmlContent: String,
        val httpStatus: Int,
        val compressedBytes: Int,
        val uncompressedBytes: Int
    )

    companion object {
        private const val MAGIC_HRW1 = 0x48525731
        private val UTF8: Charset = Charset.forName("UTF-8")
    }

    fun fetchTranscodedPage(
        relayServerUrl: String,
        targetUrl: String,
        acceptLanguage: String,
        dnsMode: DnsMode,
        useTorProxy: Boolean,
        proxyHost: String = "127.0.0.1",
        proxyPort: Int = 9050,
        tlsPolicy: TlsCompat.TlsPolicy = TlsCompat.TlsPolicy.AUTO,
        httpsOnlyClearnet: Boolean = false,
        stripReferer: Boolean = false,
        allowDnsFallback: Boolean = true,
        isolatedPoolTag: String = ""
    ): RelayPagePacket {
        val relayHost = SecurityPolicy.extractHost(relayServerUrl)
        val targetHost = SecurityPolicy.extractHost(targetUrl)
        if (SecurityPolicy.isPrivacyOverlayTld(targetHost) && !SecurityPolicy.isLoopbackHost(relayHost)) {
            throw IOException("Refusing to send privacy overlay URL ($targetHost) to external HoloRelay server")
        }
        val cleanTarget = SecurityPolicy.stripUrlUserInfo(targetUrl)
        val encodedTarget = java.net.URLEncoder.encode(cleanTarget, "UTF-8")
        val endpoint = relayServerUrl.trimEnd('/') + "/v1/relay?url=$encodedTarget&fmt=hrw1"
        val effectiveTor = useTorProxy || SecurityPolicy.isPrivacyOverlayTld(relayHost)
        val resp = networkClient.execute(
            endpoint,
            TlsNetworkClient.RequestOptions(
                method = "GET",
                acceptLanguage = acceptLanguage,
                dnsMode = dnsMode,
                useTorProxy = effectiveTor,
                proxyHost = proxyHost,
                proxyPort = proxyPort,
                tlsPolicy = tlsPolicy,
                httpsOnlyClearnet = httpsOnlyClearnet,
                stripReferer = stripReferer,
                allowDnsFallback = allowDnsFallback,
                isolatedPoolTag = isolatedPoolTag,
                timeoutMs = if (effectiveTor) 45_000 else 12_000
            )
        )
        val raw = resp.bodyBytes
        // If server responded with HRW1 binary frame, decode wire header; otherwise wrap plain HTML response
        if (raw.size >= 24 && isHrw1Magic(raw)) {
            return decodeHrw1Packet(raw, cleanTarget)
        }
        val html = String(raw, UTF8)
        return RelayPagePacket(
            title = "HoloRelay: $cleanTarget",
            finalUrl = cleanTarget,
            htmlContent = html,
            httpStatus = resp.statusCode,
            compressedBytes = raw.size,
            uncompressedBytes = raw.size
        )
    }

    fun decodeHrw1Packet(raw: ByteArray, fallbackUrl: String): RelayPagePacket {
        if (raw.size < 24) throw IOException("HRW1 packet shorter than 24-byte header")
        val dis = DataInputStream(ByteArrayInputStream(raw))
        val magic = dis.readInt()
        if (magic != MAGIC_HRW1) throw IOException("Invalid HRW1 magic header")
        val version = dis.readUnsignedByte()
        if (version != 1) throw IOException("Unsupported HRW1 version: $version")
        val compression = dis.readUnsignedByte()
        val flags = dis.readUnsignedShort()
        val payloadLen = dis.readInt()
        val uncompressedLen = dis.readInt()
        val expectedCrc = dis.readInt().toLong() and 0xFFFFFFFFL
        val httpStatus = dis.readUnsignedShort()
        val assetCount = dis.readUnsignedShort()

        if (payloadLen < 0 || 24 + payloadLen > raw.size) {
            throw IOException("Corrupt HRW1 payload length: $payloadLen")
        }
        val payload = raw.copyOfRange(24, 24 + payloadLen)
        val crc = CRC32()
        crc.update(payload)
        if (expectedCrc != 0L && crc.value != expectedCrc) {
            throw IOException("HRW1 payload CRC32 mismatch")
        }

        val plainBytes = when (compression) {
            0 -> payload
            2 -> InflaterInputStream(ByteArrayInputStream(payload)).use { it.readBytes() }
            else -> payload // Zstd/raw fallback if plain UTF-8 or uncompressed
        }
        val htmlText = String(plainBytes, UTF8)
        val modeNote = if ((flags and 0x0001) != 0) " [Reader]" else ""
        return RelayPagePacket(
            title = "HoloRelay$modeNote (assets=$assetCount)",
            finalUrl = fallbackUrl,
            htmlContent = htmlText,
            httpStatus = httpStatus,
            compressedBytes = payloadLen,
            uncompressedBytes = maxOf(uncompressedLen, plainBytes.size)
        )
    }

    private fun isHrw1Magic(raw: ByteArray): Boolean {
        return raw[0] == 'H'.code.toByte() &&
            raw[1] == 'R'.code.toByte() &&
            raw[2] == 'W'.code.toByte() &&
            raw[3] == '1'.code.toByte()
    }
}
