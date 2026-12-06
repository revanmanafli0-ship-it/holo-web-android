/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.inspector

import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.R
import org.holo.web.net.TlsNetworkClient
import org.holo.web.security.SecurityPolicy
import org.holo.web.storage.HoloDatabaseHelper
import org.holo.web.ui.HoloDialogHelper

object NetworkInspectorDialog {

    @Suppress("DEPRECATION")
    fun show(
        context: Context,
        darkTheme: Boolean,
        pageUrl: String,
        response: TlsNetworkClient.HttpResponse?,
        externalHosts: Set<String>,
        blockedCount: Int,
        cookies: List<HoloDatabaseHelper.CookieEntry>,
        db: HoloDatabaseHelper? = null,
        fpiScope: String = "",
        integritySummary: String = "",
        fingerprintSummary: String = "",
        onOpenRequestLog: (() -> Unit)? = null,
        onExportHar: (() -> Unit)? = null,
        onOpenHeaderRules: (() -> Unit)? = null,
        onOpenTofuPins: (() -> Unit)? = null,
        onOpenTechStack: (() -> Unit)? = null,
        onOpenIntegrityAudit: (() -> Unit)? = null,
        onOpenLatencyProbe: (() -> Unit)? = null,
        onOpenRepeater: (() -> Unit)? = null,
        onOpenRedirects: (() -> Unit)? = null,
        onOpenTlsPolicy: (() -> Unit)? = null
    ) {
        val dp = context.resources.displayMetrics.density
        val container = android.widget.LinearLayout(context).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(if (darkTheme) 0xFF1A1A1A.toInt() else 0xFFF3F3F3.toInt())
        }
        if (onOpenRequestLog != null || onExportHar != null || onOpenHeaderRules != null || onOpenTofuPins != null) {
            val topActions = android.widget.LinearLayout(context).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                val pad = (6 * dp).toInt()
                setPadding(pad, pad, pad, 0)
            }
            fun addActionBtn(label: String, color: Int, cb: (() -> Unit)?) {
                if (cb == null) return
                val btn = android.widget.Button(context).apply {
                    text = label
                    textSize = 11f
                    setTextColor(color)
                    setOnClickListener { cb() }
                }
                topActions.addView(btn, android.widget.LinearLayout.LayoutParams(
                    0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ))
            }
            addActionBtn(context.getString(R.string.request_log), org.holo.web.ui.HoloColors.HOLO_BLUE, onOpenRequestLog)
            addActionBtn(".HAR", org.holo.web.ui.HoloColors.HOLO_GREEN, onExportHar)
            addActionBtn("Headers", org.holo.web.ui.HoloColors.HOLO_ORANGE, onOpenHeaderRules)
            addActionBtn("TOFU", org.holo.web.ui.HoloColors.HOLO_PURPLE, onOpenTofuPins)
            container.addView(topActions)
        }
        if (onOpenTechStack != null || onOpenIntegrityAudit != null || onOpenLatencyProbe != null) {
            val secondActions = android.widget.LinearLayout(context).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                val pad = (6 * dp).toInt()
                setPadding(pad, 0, pad, 0)
            }
            fun addSecBtn(label: String, color: Int, cb: (() -> Unit)?) {
                if (cb == null) return
                val btn = android.widget.Button(context).apply {
                    text = label
                    textSize = 11f
                    setTextColor(color)
                    setOnClickListener { cb() }
                }
                secondActions.addView(btn, android.widget.LinearLayout.LayoutParams(
                    0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ))
            }
            addSecBtn(":stack", org.holo.web.ui.HoloColors.HOLO_BLUE, onOpenTechStack)
            addSecBtn(":sri", org.holo.web.ui.HoloColors.HOLO_ORANGE, onOpenIntegrityAudit)
            addSecBtn(":ping", org.holo.web.ui.HoloColors.HOLO_GREEN, onOpenLatencyProbe)
            addSecBtn(":replay", org.holo.web.ui.HoloColors.HOLO_PURPLE, onOpenRepeater)
            addSecBtn(":redirects", org.holo.web.ui.HoloColors.HOLO_BLUE, onOpenRedirects)
            addSecBtn("TLS", org.holo.web.ui.HoloColors.HOLO_ORANGE, onOpenTlsPolicy)
            container.addView(secondActions)
        }
        val scroll = ScrollView(context)
        val tv = TextView(context).apply {
            val pad = (14 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(if (darkTheme) 0xFFF3F3F3.toInt() else 0xFF222222.toInt())
            setBackgroundColor(if (darkTheme) 0xFF1A1A1A.toInt() else 0xFFF3F3F3.toInt())
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }

        val report = buildString {
            append("=== TARGET ===\n")
            append("URL: ").append(pageUrl).append('\n')
            append("Blocked Trackers: ").append(blockedCount).append('\n')
            if (fpiScope.isNotEmpty()) {
                append("FPI Cookie Scope: ").append(fpiScope).append('\n')
            }
            if (integritySummary.isNotEmpty()) {
                append("SRI / Mixed Audit: ").append(integritySummary).append('\n')
            }
            if (fingerprintSummary.isNotEmpty()) {
                append("Fingerprint Shield: ").append(fingerprintSummary).append('\n')
            }
            append('\n')

            if (response != null) {
                val t = response.telemetry
                append("=== TLS & NETWORK ===\n")
                append("HTTPS: ").append(t.isHttps).append('\n')
                append("Protocol: ").append(t.protocolVersion).append('\n')
                append("Cipher Suite: ").append(t.cipherSuite).append('\n')
                append("Resolved IP: ").append(t.resolvedIp).append(" [").append(t.dnsSource).append("]\n")
                append("DNS Latency: ").append(t.dnsLatencyMs).append(" ms\n")
                append("TLS Handshake: ").append(t.tlsHandshakeMs).append(" ms\n")
                append("Total Load Time: ").append(t.totalFetchMs).append(" ms\n")
                append("SOCKS5 Proxy: ").append(if (t.usedTorProxy) t.proxyEndpoint.ifEmpty { "127.0.0.1:9050" } else "Direct").append('\n')
                append("HTTP Status: ").append(response.statusLine).append("\n\n")

                append("=== X.509 CERTIFICATE CHAIN (${t.certificates.size}) ===\n")
                t.certificates.forEachIndexed { idx, cert ->
                    append("[$idx] Subject: ").append(cert.subject).append('\n')
                    append("    Issuer: ").append(cert.issuer).append('\n')
                    append("    Valid: ").append(cert.notBefore).append(" -> ").append(cert.notAfter).append('\n')
                    append("    SPKI SHA-256: ").append(cert.spkiSha256).append('\n')
                    append("    Cert SHA-256: ").append(cert.certSha256).append("\n\n")
                }

                append("=== RESPONSE HEADERS ===\n")
                for ((k, vals) in response.headers) {
                    for (v in vals) {
                        append(k).append(": ").append(v).append('\n')
                    }
                }
                append('\n')
            }

            append("=== EXTERNAL DOMAINS (${externalHosts.size}) ===\n")
            if (externalHosts.isEmpty()) {
                append("(none)\n")
            } else {
                for (h in externalHosts) {
                    append("• ").append(h).append('\n')
                }
            }
            append('\n')

            append("=== ISOLATED COOKIES (${cookies.size}) ===\n")
            if (cookies.isEmpty()) {
                append("(none)\n")
            } else {
                for (c in cookies) {
                    append("• ").append(c.name).append(" [SameSite=").append(c.sameSite)
                        .append(", Secure=").append(c.isSecure)
                        .append(", HttpOnly=").append(c.isHttpOnly)
                        .append(", TopSite=").append(c.firstPartyTopSite).append("]\n")
                }
            }
        }

        tv.text = report
        scroll.addView(tv)
        container.addView(scroll, android.widget.LinearLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        val host = SecurityPolicy.extractHost(pageUrl)
        val builder = HoloDialogHelper.builder(context, darkTheme)
            .setTitle(context.getString(R.string.inspector_title))
            .setView(container)
            .setPositiveButton(R.string.close, null)
            .setNeutralButton(R.string.copy_report) { _, _ ->
                if (Build.VERSION.SDK_INT >= 11) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb Forensics", report))
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                    cm?.text = report
                }
                Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
            }

        if (db != null && host.isNotEmpty() && cookies.isNotEmpty()) {
            builder.setNegativeButton(R.string.clear_site_cookies) { _, _ ->
                db.clearCookiesForHost(host)
                Toast.makeText(context, R.string.site_cookies_cleared, Toast.LENGTH_SHORT).show()
            }
        }

        builder.show()
    }
}
