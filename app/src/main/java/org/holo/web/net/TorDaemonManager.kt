/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.net

import android.content.Context
import android.os.Build
import org.holo.web.BrowserPreferences
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Coordinates built-in embedded Tor (API 21+) vs external SOCKS5 proxy (Orbot / SSH tunnel).
 * Safely avoids loading any API 21+ Tor classes on Android 2.3-4.4 (API 10-20).
 */
object TorDaemonManager {

    const val MODE_BUILT_IN = "built_in"
    const val MODE_EXTERNAL = "external"

    class TorBootstrapException(
        val bootstrapPercent: Int,
        val detail: String?,
    ) : java.io.IOException(
        if (!detail.isNullOrBlank()) {
            "Built-in Tor failed at $bootstrapPercent%: $detail"
        } else {
            "Built-in Tor bootstrap timed out at $bootstrapPercent%"
        }
    )

    data class TorStatus(
        val isBuiltInSupported: Boolean,
        val mode: String,
        val isRunning: Boolean,
        val isBootstrapped: Boolean,
        val bootstrapPercent: Int,
        val socksHost: String?,
        val socksPort: Int,
        val lastError: String?,
    )

    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<(TorStatus) -> Unit>()

    @Volatile
    private var engine: EmbeddedTorEngine? = null

    @Volatile
    private var status = TorStatus(
        isBuiltInSupported = isBuiltInSupported(),
        mode = MODE_BUILT_IN,
        isRunning = false,
        isBootstrapped = false,
        bootstrapPercent = 0,
        socksHost = null,
        socksPort = -1,
        lastError = null,
    )

    fun isBuiltInSupported(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return false
        // Avoid extracting native binaries during JVM/Robolectric unit tests unless real Android runtime.
        val fingerprint = Build.FINGERPRINT ?: ""
        if (fingerprint.equals("robolectric", ignoreCase = true)) return false
        return true
    }

    fun getStatus(context: Context? = null): TorStatus {
        val current = status
        val effectiveMode = if (context != null) {
            resolveEffectiveMode(context)
        } else {
            current.mode
        }
        return current.copy(
            isBuiltInSupported = isBuiltInSupported(),
            mode = effectiveMode,
        )
    }

    fun resolveEffectiveMode(context: Context): String {
        val saved = BrowserPreferences.getTorEngineMode(context)
        return if (saved == MODE_BUILT_IN && isBuiltInSupported()) MODE_BUILT_IN else MODE_EXTERNAL
    }

    fun addListener(listener: (TorStatus) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: (TorStatus) -> Unit) {
        listeners.remove(listener)
    }

    private fun publish(newStatus: TorStatus) {
        status = newStatus
        for (l in listeners) {
            try {
                l(newStatus)
            } catch (_: Throwable) {
            }
        }
    }

    private fun getOrCreateEngine(context: Context): EmbeddedTorEngine? {
        if (!isBuiltInSupported()) return null
        engine?.let { return it }
        synchronized(lock) {
            engine?.let { return it }
            return try {
                val created = EmbeddedTorEngine(context) { pct, bootstrapped, running, host, port, err ->
                    publish(
                        TorStatus(
                            isBuiltInSupported = true,
                            mode = resolveEffectiveMode(context),
                            isRunning = running,
                            isBootstrapped = bootstrapped,
                            bootstrapPercent = pct,
                            socksHost = host,
                            socksPort = port,
                            lastError = err,
                        )
                    )
                }
                engine = created
                created
            } catch (t: Throwable) {
                publish(
                    status.copy(
                        isBuiltInSupported = false,
                        mode = MODE_EXTERNAL,
                        lastError = t.message ?: t::class.java.simpleName,
                    )
                )
                null
            }
        }
    }

    private fun isLocalPortReachable(host: String, port: Int, timeoutMs: Int = 250): Boolean {
        val sock = java.net.Socket()
        return try {
            sock.connect(java.net.InetSocketAddress(host, port), timeoutMs)
            true
        } catch (_: Throwable) {
            false
        } finally {
            try { sock.close() } catch (_: Throwable) {}
        }
    }

    internal fun resolveExternalSocksEndpoint(context: Context): Pair<String, Int> {
        val host = BrowserPreferences.getSocksProxyHost(context)
        val port = BrowserPreferences.getSocksProxyPort(context)
        if ((host == "127.0.0.1" || host.equals("localhost", ignoreCase = true)) && port == 9050) {
            if (!isLocalPortReachable(host, 9050) && isLocalPortReachable(host, 9150)) {
                return host to 9150
            }
        }
        return host to port
    }

    /**
     * Ensures Tor SOCKS5 proxy is ready and returns (host, port).
     * If built-in mode is active and supported (API 21+), starts and awaits bootstrap.
     * Otherwise returns active external SOCKS5 host/port (probing Orbot 9050 and Tor Browser 9150 on API 10-20).
     */
    fun ensureTorReady(context: Context, timeoutMs: Long = 90_000L): Pair<String, Int>? {
        if (resolveEffectiveMode(context) == MODE_BUILT_IN && isBuiltInSupported()) {
            val eng = getOrCreateEngine(context)
            if (eng != null) {
                val ready = eng.startAndAwaitReady(timeoutMs)
                if (ready != null) return ready
                // Built-in failed or timed out; do not silently misreport ready
                return null
            }
        }
        return resolveExternalSocksEndpoint(context)
    }

    /**
     * Returns active SOCKS5 endpoint immediately if built-in daemon is already up,
     * or falls back to configured external SOCKS5 host/port.
     */
    fun getEffectiveSocksEndpoint(context: Context): Pair<String, Int> {
        if (resolveEffectiveMode(context) == MODE_BUILT_IN && isBuiltInSupported()) {
            val current = status
            val host = current.socksHost
            if (current.isBootstrapped && !host.isNullOrBlank() && current.socksPort in 1..65535) {
                return host to current.socksPort
            }
        }
        return resolveExternalSocksEndpoint(context)
    }

    fun startInBackground(context: Context, timeoutMs: Long = 90_000L, onComplete: ((Boolean) -> Unit)? = null) {
        if (resolveEffectiveMode(context) != MODE_BUILT_IN || !isBuiltInSupported()) {
            onComplete?.invoke(true)
            return
        }
        val t = Thread({
            val ready = ensureTorReady(context, timeoutMs)
            onComplete?.invoke(ready != null)
        }, "HoloTorBootstrap")
        t.isDaemon = true
        t.start()
    }

    fun requestNewIdentity(context: Context): Boolean {
        if (resolveEffectiveMode(context) != MODE_BUILT_IN || !isBuiltInSupported()) return false
        return getOrCreateEngine(context)?.requestNewIdentity() ?: false
    }

    fun restartIfRunning(context: Context, timeoutMs: Long = 90_000L, onComplete: ((Boolean) -> Unit)? = null) {
        if (resolveEffectiveMode(context) != MODE_BUILT_IN || !isBuiltInSupported()) {
            onComplete?.invoke(true)
            return
        }
        val t = Thread({
            val eng = engine
            if (eng != null && status.isRunning) {
                eng.restartWithNewConfig()
                val ready = eng.startAndAwaitReady(timeoutMs)
                onComplete?.invoke(ready != null)
            } else {
                onComplete?.invoke(true)
            }
        }, "HoloTorRestart")
        t.isDaemon = true
        t.start()
    }

    fun stopBuiltIn() {
        val eng = engine ?: return
        try {
            eng.stop()
        } catch (_: Throwable) {
        }
    }
}
