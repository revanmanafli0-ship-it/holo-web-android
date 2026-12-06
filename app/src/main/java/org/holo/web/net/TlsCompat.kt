/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
@file:Suppress("DEPRECATION")

package org.holo.web.net

import android.annotation.TargetApi
import android.os.Build
import java.io.IOException
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

object TlsCompat {

    enum class TlsPolicy(val id: String) {
        AUTO("auto"),
        TLS_1_3_ONLY("tls13_only"),
        TLS_1_2_COMPAT("tls12_compat"),
        STRONG_AEAD("strong_aead");

        companion object {
            fun fromId(id: String?): TlsPolicy =
                values().firstOrNull { it.id == id } ?: AUTO
        }
    }

    /**
     * Scoped SSLSocketFactory ONLY for authenticated Tor v3 .onion hosts where Tor's
     * Ed25519 onion service key already cryptographically authenticates the endpoint
     * and HTTPS certificates are frequently self-signed or use roots absent on legacy Android.
     * Combined with TlsNetworkClient TOFU SPKI pinning. NEVER use for clearnet hosts.
     */
    fun createOnionTofuSocketFactory(): SSLSocketFactory {
        val onionTm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (chain == null || chain.isEmpty()) {
                    throw CertificateException("Empty server certificate chain for .onion service")
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = try {
            SSLContext.getInstance("TLS")
        } catch (_: Throwable) {
            SSLContext.getInstance("TLSv1.2")
        }
        ctx.init(null, arrayOf(onionTm), SecureRandom())
        return ctx.socketFactory
    }

    internal fun isIpLiteral(host: String): Boolean {
        val h = host.trim().trimStart('[').trimEnd(']')
        if (h.isEmpty()) return true
        if (h.contains(':')) return true // IPv6 literal
        val parts = h.split('.')
        return parts.size == 4 && parts.all { p ->
            val v = p.toIntOrNull()
            v != null && v in 0..255
        }
    }

    @TargetApi(24)
    private object Api24Helper {
        fun applySniAndHttpsVerification(ssl: SSLSocket, sniHost: String, verifyHostname: Boolean) {
            val params: SSLParameters = ssl.sslParameters
            params.endpointIdentificationAlgorithm = if (verifyHostname) "HTTPS" else ""
            if (!isIpLiteral(sniHost)) {
                params.serverNames = listOf(SNIHostName(sniHost))
            }
            ssl.sslParameters = params
        }
    }

    fun configureAndHandshake(
        ssl: SSLSocket,
        sniHost: String,
        policy: TlsPolicy = TlsPolicy.AUTO,
        verifyHostname: Boolean = true,
    ) {
        val supported = ssl.supportedProtocols ?: emptyArray()
        val chosen: List<String> = when (policy) {
            TlsPolicy.TLS_1_3_ONLY -> {
                val tls13 = supported.filter { it == "TLSv1.3" }
                if (tls13.isEmpty()) {
                    try { ssl.close() } catch (_: Throwable) {}
                    throw IOException("TLS 1.3 Only policy active, but TLSv1.3 is not supported on this device")
                }
                tls13
            }
            TlsPolicy.TLS_1_2_COMPAT -> {
                val compat = supported.filter { it == "TLSv1.2" || it == "TLSv1.1" || it == "TLSv1.0" }
                if (compat.isNotEmpty()) compat else supported.filter { it.startsWith("TLS", ignoreCase = true) }
            }
            TlsPolicy.STRONG_AEAD, TlsPolicy.AUTO -> {
                val modern = supported.filter { it == "TLSv1.3" || it == "TLSv1.2" }
                if (modern.isNotEmpty()) modern else supported.filter { it.startsWith("TLS", ignoreCase = true) }
            }
        }
        if (chosen.isNotEmpty()) {
            ssl.enabledProtocols = chosen.toTypedArray()
        }

        if (policy == TlsPolicy.STRONG_AEAD) {
            val allSuites = ssl.supportedCipherSuites ?: emptyArray()
            val aeadSuites = allSuites.filter { suite ->
                suite.contains("_GCM_") ||
                    suite.contains("_CHACHA20_") ||
                    suite.startsWith("TLS_AES_") ||
                    suite.startsWith("TLS_CHACHA20_")
            }
            if (aeadSuites.isNotEmpty()) {
                ssl.enabledCipherSuites = aeadSuites.toTypedArray()
            }
        }

        if (Build.VERSION.SDK_INT >= 24) {
            Api24Helper.applySniAndHttpsVerification(ssl, sniHost, verifyHostname)
        } else {
            if (!isIpLiteral(sniHost)) {
                try {
                    ssl.javaClass.getMethod("setHostname", String::class.java).invoke(ssl, sniHost)
                } catch (_: Throwable) {
                }
            }
            try {
                ssl.javaClass.getMethod("setUseSessionTickets", Boolean::class.javaPrimitiveType)
                    .invoke(ssl, true)
            } catch (_: Throwable) {
            }
        }

        ssl.startHandshake()

        if (verifyHostname && Build.VERSION.SDK_INT < 24) {
            val verifier = HttpsURLConnection.getDefaultHostnameVerifier()
            if (!verifier.verify(sniHost, ssl.session)) {
                try { ssl.close() } catch (_: Throwable) {}
                throw SSLPeerUnverifiedException("TLS hostname verification failed for $sniHost")
            }
        }
    }
}
