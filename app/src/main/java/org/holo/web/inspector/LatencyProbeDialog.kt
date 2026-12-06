/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.inspector

import android.content.ClipData
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.net.EncryptedDnsResolver
import org.holo.web.net.TlsNetworkClient
import org.holo.web.security.SecurityPolicy
import org.holo.web.ui.HoloColors
import org.holo.web.ui.HoloDialogHelper
import org.holo.web.ui.HoloEditTextDrawable
import org.holo.web.ui.setBgCompat
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.util.Locale
import java.util.concurrent.ExecutorService
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.math.max

/**
 * Live TCP Ping, DNS, TLS Handshake & HTTP TTFB Latency Meter (:ping / :trace).
 * Draws crisp horizontal timing bars alongside multi-probe RTT and redirect hops.
 */
object LatencyProbeDialog {

    data class TimingSample(
        val dnsMs: Long,
        val tcpMs: Long,
        val tlsMs: Long,
        val ttfbMs: Long,
        val totalMs: Long
    )

    private class LatencyChartView(
        context: Context,
        private val dark: Boolean
    ) : View(context) {

        private val dp = resources.displayMetrics.density
        private var sample: TimingSample? = null

        private val barPaint = Paint().apply { style = Paint.Style.FILL }
        private val trackPaint = Paint().apply {
            style = Paint.Style.FILL
            color = if (dark) 0xFF262626.toInt() else 0xFFDCDCDC.toInt()
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 11f * dp
            typeface = Typeface.MONOSPACE
            color = HoloColors.textPrimary(dark)
        }
        private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 11f * dp
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.RIGHT
            color = HoloColors.HOLO_BLUE
        }

        fun setSample(s: TimingSample?) {
            sample = s
            invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val h = (116 * dp).toInt()
            setMeasuredDimension(w, h)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = sample ?: return
            val maxVal = max(1L, maxOf(s.totalMs, s.dnsMs + s.tcpMs + s.tlsMs + s.ttfbMs, 10L)).toFloat()

            val rows = listOf(
                Triple("DNS", s.dnsMs, HoloColors.HOLO_BLUE),
                Triple("TCP", s.tcpMs, HoloColors.HOLO_GREEN),
                Triple("TLS", s.tlsMs, HoloColors.HOLO_PURPLE),
                Triple("TTFB", s.ttfbMs, HoloColors.HOLO_ORANGE),
                Triple("TOTAL", s.totalMs, HoloColors.HOLO_BLUE_DARK)
            )

            val labelW = 46f * dp
            val valW = 58f * dp
            val barLeft = labelW
            val barRight = max(barLeft + 40f * dp, width - valW - 4f * dp)
            val barSpan = barRight - barLeft
            val rowH = 21f * dp
            val barH = 11f * dp

            rows.forEachIndexed { idx, (label, ms, color) ->
                val yTop = 6f * dp + idx * rowH
                val textY = yTop + barH
                canvas.drawText(label, 2f * dp, textY, labelPaint)
                canvas.drawRect(barLeft, yTop + 1f * dp, barRight, yTop + barH, trackPaint)
                if (ms >= 0L) {
                    val fillW = max(3f * dp, barSpan * (ms.toFloat() / maxVal)).coerceAtMost(barSpan)
                    barPaint.color = color
                    canvas.drawRect(barLeft, yTop + 1f * dp, barLeft + fillW, yTop + barH, barPaint)
                    canvas.drawText("${ms}ms", width - 2f * dp, textY, valuePaint)
                } else {
                    canvas.drawText("N/A", width - 2f * dp, textY, valuePaint)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    fun show(
        context: Context,
        initialTarget: String,
        dnsResolver: EncryptedDnsResolver,
        networkClient: TlsNetworkClient,
        executor: ExecutorService
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density
        val handler = Handler(Looper.getMainLooper())

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.surface(dark))
        }

        val inputRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val targetEdit = EditText(context).apply {
            hint = "https://example.org or host:port"
            setText(initialTarget)
            setSingleLine(true)
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }
        val probeBtn = Button(context).apply {
            text = context.getString(R.string.ping_probe_btn)
            setTextColor(HoloColors.HOLO_BLUE)
        }
        inputRow.addView(targetEdit, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        inputRow.addView(probeBtn)
        root.addView(inputRow)

        val chartView = LatencyChartView(context, dark)
        root.addView(chartView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(context)
        val outTv = TextView(context).apply {
            val pad = (6 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            text = "Enter a URL or host[:port] to measure DNS, TCP RTT, TLS Handshake, and HTTP TTFB."
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(dark))
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }
        scroll.addView(outTv)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (220 * dp).toInt()))

        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)

        fun isContextAlive(): Boolean {
            val act = context as? android.app.Activity ?: return true
            return !act.isFinishing && (Build.VERSION.SDK_INT < 17 || !act.isDestroyed)
        }

        fun normalizeTarget(raw: String): Triple<String, String, Int> {
            val clean = raw.trim()
            if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) {
                val uri = try { URI(clean) } catch (_: Throwable) { null }
                val scheme = uri?.scheme?.lowercase(Locale.US) ?: "https"
                val host = uri?.host ?: SecurityPolicy.extractHost(clean)
                val port = if ((uri?.port ?: -1) > 0) uri!!.port else if (scheme == "https") 443 else 80
                return Triple(clean, host, port)
            }
            val hostPort = clean.substringBefore('/')
            val host = hostPort.substringBefore(':').lowercase(Locale.US)
            val port = hostPort.substringAfter(':', "").toIntOrNull() ?: 443
            val url = if (port == 80) "http://$hostPort/" else "https://$hostPort/"
            return Triple(url, host, port)
        }

        fun runProbe(rawTarget: String) {
            if (rawTarget.isBlank() || cancelled.get()) return
            val (probeUrl, host, port) = normalizeTarget(rawTarget)
            if (host.isBlank()) {
                outTv.text = "Invalid host or URL."
                return
            }
            outTv.text = "Probing $host:$port..."
            chartView.setSample(null)

            val dnsMode = BrowserPreferences.getDnsMode(context)
            val secMode = BrowserPreferences.isSecurityEnhancementEnabled(context)
            val isOnion = SecurityPolicy.isPrivacyOverlayTld(host)
            val useTor = BrowserPreferences.isTorProxyEnabled(context) ||
                BrowserPreferences.isDarkWebModeEnabled(context) ||
                (isOnion && BrowserPreferences.isAutoOnionTorEnabled(context))
            val tlsPolicy = org.holo.web.net.TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(context))

            executor.submit {
                if (cancelled.get()) return@submit
                if (isOnion && !useTor) {
                    handler.post {
                        if (!cancelled.get() && isContextAlive()) {
                            outTv.text = "Blocked clearnet probe of $host: enable Tor or Auto-Onion Tor first."
                        }
                    }
                    return@submit
                }
                val torEp = if (useTor) org.holo.web.net.TorDaemonManager.ensureTorReady(context, 45_000L) else null
                if (useTor && torEp == null) {
                    handler.post {
                        if (!cancelled.get() && isContextAlive()) {
                            outTv.text = "Tor daemon is not ready. Probe aborted to prevent clearnet leak."
                        }
                    }
                    return@submit
                }
                val proxyHost = torEp?.first ?: BrowserPreferences.getSocksProxyHost(context)
                val proxyPort = torEp?.second ?: BrowserPreferences.getSocksProxyPort(context)
                val poolTag = if (secMode) "sec" else if (BrowserPreferences.isDarkWebModeEnabled(context)) "dw" else ""

                val deadlineNs = System.nanoTime() + (if (useTor) 45_000L else 12_000L) * 1_000_000L
                val sb = StringBuilder()
                sb.append("=== LATENCY & TRACE PROBE ===\n")
                sb.append("Target: ").append(probeUrl).append('\n')
                sb.append("Host: ").append(host).append(" | Port: ").append(port).append('\n')

                // 1. DNS Resolution (strictly skipped under Tor / .onion)
                val dnsStart = System.nanoTime()
                val dnsRes = if (useTor || isOnion) {
                    EncryptedDnsResolver.DnsResult("$proxyHost:$proxyPort", "SOCKS5 Remote DNS", 0L)
                } else {
                    try {
                        dnsResolver.resolve(host, dnsMode, allowSystemFallback = !secMode)
                    } catch (t: Throwable) {
                        EncryptedDnsResolver.DnsResult("", "FAILED (${t.message})", 0L)
                    }
                }
                val dnsMs = if (useTor || isOnion) 0L else max(0L, (System.nanoTime() - dnsStart) / 1_000_000L)
                val resolvedIp = dnsRes.ipAddress
                sb.append("DNS (").append(dnsRes.sourceLabel).append("): ")
                    .append(if (useTor || isOnion) "Tor Circuit ($proxyHost:$proxyPort)" else if (resolvedIp.isNotEmpty()) "$resolvedIp in ${dnsMs} ms" else "FAILED (${dnsMs} ms)")
                    .append('\n')

                if (cancelled.get()) return@submit

                // 2. TCP Connect RTT
                val tcpSamples = ArrayList<Long>()
                if (resolvedIp.isNotEmpty() && !useTor) {
                    for (p in 1..3) {
                        if (cancelled.get() || System.nanoTime() > deadlineNs) break
                        val remMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).toInt().coerceIn(400, 2500)
                        val t0 = System.nanoTime()
                        val sock = Socket()
                        try {
                            sock.connect(InetSocketAddress(resolvedIp, port), remMs)
                            val ms = max(1L, (System.nanoTime() - t0) / 1_000_000L)
                            tcpSamples.add(ms)
                        } catch (t: Throwable) {
                            sb.append("TCP Probe #").append(p).append(": error (").append(t.message).append(")\n")
                            if (p == 1) break
                        } finally {
                            try { sock.close() } catch (_: Throwable) {}
                        }
                    }
                } else if (useTor) {
                    val t0 = System.nanoTime()
                    var torSock: Socket? = null
                    try {
                        val remMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).toInt().coerceIn(1000, 30_000)
                        torSock = org.holo.web.net.Socks5SocketFactory.connectThroughSocks5(proxyHost, proxyPort, host, port, remMs)
                        val ms = max(1L, (System.nanoTime() - t0) / 1_000_000L)
                        tcpSamples.add(ms)
                    } catch (t: Throwable) {
                        sb.append("Tor Circuit Probe: error (").append(t.message).append(")\n")
                    } finally {
                        try { torSock?.close() } catch (_: Throwable) {}
                    }
                }

                val tcpMin = tcpSamples.minOrNull() ?: -1L
                val tcpAvg = if (tcpSamples.isNotEmpty()) tcpSamples.sum() / tcpSamples.size else -1L
                if (tcpSamples.isNotEmpty()) {
                    sb.append(if (useTor) "Tor Circuit RTT: " else "TCP RTT: ")
                        .append("min=").append(tcpMin).append(" ms, avg=").append(tcpAvg)
                        .append(" ms [").append(tcpSamples.joinToString(", ") { "${it}ms" }).append("]\n")
                }

                if (cancelled.get()) return@submit

                // 3. TLS Handshake + HTTP TTFB via TlsNetworkClient
                var tlsMs = -1L
                var ttfbMs = 0L
                var totalMs = 0L
                if (System.nanoTime() > deadlineNs) {
                    sb.append("\nHTTP/TLS Probe aborted: deadline reached\n")
                } else {
                    try {
                        val isHttps = probeUrl.startsWith("https://", true) || port == 443
                        if (isHttps && resolvedIp.isNotEmpty() && !useTor && tcpSamples.isNotEmpty()) {
                            val remMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).toInt().coerceIn(500, 4000)
                            val t0 = System.nanoTime()
                            val rawSock = Socket()
                            var sslSock: SSLSocket? = null
                            try {
                                rawSock.connect(InetSocketAddress(resolvedIp, port), remMs)
                                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                                sslSock = factory.createSocket(rawSock, host, port, true) as SSLSocket
                                sslSock.soTimeout = remMs
                                val tlsStart = System.nanoTime()
                                org.holo.web.net.TlsCompat.configureAndHandshake(sslSock, host, tlsPolicy)
                                tlsMs = max(1L, (System.nanoTime() - tlsStart) / 1_000_000L)
                                sb.append("TLS Handshake: ").append(tlsMs).append(" ms (")
                                    .append(sslSock.session.protocol).append(" / ").append(sslSock.session.cipherSuite).append(")\n")
                            } catch (t: Throwable) {
                                sb.append("TLS Probe error: ").append(t.message).append('\n')
                            } finally {
                                try { sslSock?.close() } catch (_: Throwable) {}
                                try { rawSock.close() } catch (_: Throwable) {}
                            }
                            if (tlsMs < 0L) {
                                tlsMs = max(0L, (System.nanoTime() - t0) / 1_000_000L)
                            }
                        }

                        if (!cancelled.get() && System.nanoTime() < deadlineNs) {
                            val remHttpMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).toInt().coerceIn(800, 30_000)
                            val httpStart = System.nanoTime()
                            val resp = networkClient.execute(
                                probeUrl,
                                TlsNetworkClient.RequestOptions(
                                    method = "GET",
                                    dnsMode = dnsMode,
                                    useTorProxy = useTor,
                                    proxyHost = proxyHost,
                                    proxyPort = proxyPort,
                                    tlsPolicy = tlsPolicy,
                                    httpsOnlyClearnet = secMode,
                                    stripReferer = secMode,
                                    allowDnsFallback = !secMode && !useTor,
                                    isolatedPoolTag = poolTag,
                                    timeoutMs = remHttpMs
                                )
                            )
                            totalMs = max(1L, (System.nanoTime() - httpStart) / 1_000_000L)
                            if (tlsMs < 0L && resp.telemetry.tlsHandshakeMs > 0L) {
                                tlsMs = resp.telemetry.tlsHandshakeMs
                            }
                            ttfbMs = max(1L, resp.telemetry.totalFetchMs - resp.telemetry.dnsLatencyMs - max(0L, tlsMs))
                            sb.append("\n=== HTTP TRACE ===\n")
                            sb.append("Status: ").append(resp.statusLine).append('\n')
                            sb.append("Final URL: ").append(resp.finalUrl).append('\n')
                            sb.append("TTFB (est): ").append(ttfbMs).append(" ms | Body: ").append(resp.bodyBytes.size).append(" bytes\n")
                            sb.append("Total Pipeline: ").append(totalMs).append(" ms\n")
                        }
                    } catch (t: Throwable) {
                        sb.append("\nHTTP Probe failed: ").append(t.message).append('\n')
                    }
                }

                val sample = TimingSample(
                    dnsMs = dnsMs,
                    tcpMs = tcpAvg,
                    tlsMs = tlsMs,
                    ttfbMs = ttfbMs,
                    totalMs = max(totalMs, dnsMs + max(0L, tcpAvg) + max(0L, tlsMs) + ttfbMs)
                )
                val finalText = sb.toString()
                handler.post {
                    if (!cancelled.get() && isContextAlive()) {
                        chartView.setSample(sample)
                        outTv.text = finalText
                    }
                }
            }
        }

        probeBtn.setOnClickListener { runProbe(targetEdit.text.toString()) }
        if (initialTarget.isNotBlank()) runProbe(initialTarget)

        val dialog = HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.ping_probe_title)
            .setView(root)
            .setNeutralButton(R.string.copy_report) { _, _ ->
                val txt = outTv.text.toString()
                if (Build.VERSION.SDK_INT >= 11) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb Latency Probe", txt))
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                    cm?.text = txt
                }
                Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton(R.string.close, null)
            .create()
        dialog.setOnDismissListener { cancelled.set(true) }
        dialog.show()
    }
}
