/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.inspector

import android.content.ClipData
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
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
import org.holo.web.ui.HoloColors
import org.holo.web.ui.HoloDialogHelper
import org.holo.web.ui.HoloEditTextDrawable
import org.holo.web.ui.setBgCompat
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ExecutorService

/**
 * Built-in DNS (A, AAAA, MX, TXT, NS), RDAP/WHOIS, and ASN terminal lookup (:dns / :whois).
 */
object DnsWhoisDialog {

    @Suppress("DEPRECATION")
    fun show(
        context: Context,
        initialHost: String,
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
        val hostEdit = EditText(context).apply {
            hint = "example.com"
            setText(initialHost)
            setSingleLine(true)
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }
        val queryBtn = Button(context).apply {
            text = "Lookup"
            setTextColor(HoloColors.HOLO_BLUE)
        }
        inputRow.addView(hostEdit, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        inputRow.addView(queryBtn)
        root.addView(inputRow)

        val scroll = ScrollView(context)
        val outTv = TextView(context).apply {
            val pad = (8 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            text = "Enter a domain and press Lookup to query DoH/DoT records + RDAP/ASN."
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(dark))
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }
        scroll.addView(outTv)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (300 * dp).toInt()))

        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)

        fun isContextAlive(): Boolean {
            val act = context as? android.app.Activity ?: return true
            return !act.isFinishing && (Build.VERSION.SDK_INT < 17 || !act.isDestroyed)
        }

        fun runQuery(domainRaw: String) {
            val host = domainRaw.trim().lowercase()
            if (host.isEmpty() || cancelled.get()) return
            if (org.holo.web.security.SecurityPolicy.isPrivacyOverlayTld(host)) {
                outTv.text = "=== PRIVACY OVERLAY DOMAIN ($host) ===\n" +
                    "Blocked clearnet DNS and public RDAP/WHOIS lookups to prevent .onion/.i2p/.loki metadata leaks.\n" +
                    "Hidden services resolve privately inside Tor circuits."
                return
            }
            val secMode = BrowserPreferences.isSecurityEnhancementEnabled(context)
            val dnsMode = BrowserPreferences.getDnsMode(context)
            val useTor = BrowserPreferences.isTorProxyEnabled(context) || BrowserPreferences.isDarkWebModeEnabled(context)
            val tlsPolicy = org.holo.web.net.TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(context))
            outTv.text = "Querying $host via ${if (useTor) "Tor -> DoH" else dnsMode.name}..."

            executor.submit {
                if (cancelled.get()) return@submit
                val torEp = if (useTor) org.holo.web.net.TorDaemonManager.ensureTorReady(context, 45_000L) else null
                if (useTor && torEp == null) {
                    handler.post {
                        if (!cancelled.get() && isContextAlive()) {
                            outTv.text = "Tor daemon is not ready. Aborted DNS/RDAP query to avoid clearnet leak."
                        }
                    }
                    return@submit
                }
                val pHost = torEp?.first ?: BrowserPreferences.getSocksProxyHost(context)
                val pPort = torEp?.second ?: BrowserPreferences.getSocksProxyPort(context)
                val poolTag = if (secMode) "sec" else if (BrowserPreferences.isDarkWebModeEnabled(context)) "dw" else ""

                val deadlineNs = System.nanoTime() + (if (useTor) 30_000L else 14_000L) * 1_000_000L
                val sb = StringBuilder()
                sb.append("=== DNS RECORDS ($host) ===\n")
                sb.append("Resolver: ").append(if (useTor) "Tor DoH JSON (1.1.1.1)" else dnsMode.name).append("\n\n")
                val types = listOf("A", "AAAA", "MX", "TXT", "NS")
                var primaryIp = ""
                for (rtype in types) {
                    if (cancelled.get()) return@submit
                    if (System.nanoTime() > deadlineNs) {
                        sb.append(String.format("%-5s: (timed out)\n", rtype))
                        continue
                    }
                    val recs = if (useTor) {
                        try {
                            val dohResp = networkClient.execute(
                                "https://1.1.1.1/dns-query?name=${URLEncoder.encode(host, "UTF-8")}&type=$rtype",
                                TlsNetworkClient.RequestOptions(
                                    extraHeaders = mapOf("Accept" to "application/dns-json"),
                                    dnsMode = dnsMode,
                                    useTorProxy = true,
                                    proxyHost = pHost,
                                    proxyPort = pPort,
                                    tlsPolicy = tlsPolicy,
                                    httpsOnlyClearnet = true,
                                    stripReferer = true,
                                    allowDnsFallback = false,
                                    isolatedPoolTag = poolTag,
                                    timeoutMs = 12_000
                                )
                            )
                            val obj = JSONObject(String(dohResp.bodyBytes, Charsets.UTF_8))
                            val ans = obj.optJSONArray("Answer")
                            val list = ArrayList<String>()
                            if (ans != null) {
                                for (i in 0 until ans.length()) {
                                    val data = ans.optJSONObject(i)?.optString("data")?.trim().orEmpty()
                                    if (data.isNotEmpty()) list.add(data)
                                }
                            }
                            list
                        } catch (_: Throwable) {
                            emptyList()
                        }
                    } else {
                        dnsResolver.queryRecords(host, rtype, dnsMode, allowSystemFallback = !secMode)
                    }
                    sb.append(String.format("%-5s: ", rtype))
                    if (recs.isEmpty()) {
                        sb.append("(none)\n")
                    } else {
                        sb.append(recs.joinToString("\n       ")).append('\n')
                        if (rtype == "A" && primaryIp.isEmpty()) {
                            primaryIp = recs.first()
                        }
                    }
                }
                sb.append("\n=== ASN / IP PREFIX ===\n")
                if (primaryIp.isNotEmpty() && !cancelled.get() && System.nanoTime() < deadlineNs) {
                    try {
                        val remIpMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).toInt().coerceIn(500, 12_000)
                        val ipResp = networkClient.execute(
                            "https://rdap.arin.net/registry/ip/${URLEncoder.encode(primaryIp, "UTF-8")}",
                            TlsNetworkClient.RequestOptions(
                                dnsMode = dnsMode,
                                useTorProxy = useTor,
                                proxyHost = pHost,
                                proxyPort = pPort,
                                tlsPolicy = tlsPolicy,
                                httpsOnlyClearnet = secMode,
                                stripReferer = secMode,
                                allowDnsFallback = !secMode,
                                isolatedPoolTag = poolTag,
                                timeoutMs = remIpMs
                            )
                        )
                        val json = JSONObject(String(ipResp.bodyBytes, Charsets.UTF_8))
                        sb.append("IP       : ").append(primaryIp).append('\n')
                        sb.append("Net Name : ").append(json.optString("name", "-")).append('\n')
                        sb.append("Handle   : ").append(json.optString("handle", "-")).append('\n')
                        sb.append("Country  : ").append(json.optString("country", "-")).append('\n')
                    } catch (_: Throwable) {
                        sb.append("IP: ").append(primaryIp).append(" (RDAP IP lookup unavailable)\n")
                    }
                } else if (primaryIp.isEmpty()) {
                    sb.append("(No A record resolved)\n")
                } else {
                    sb.append("(Skipped: lookup deadline reached)\n")
                }

                if (cancelled.get()) return@submit

                sb.append("\n=== WHOIS / RDAP DOMAIN ===\n")
                if (System.nanoTime() < deadlineNs) {
                    try {
                        val remRdapMs = ((deadlineNs - System.nanoTime()) / 1_000_000L).toInt().coerceIn(500, 12_000)
                        val rdap = networkClient.execute(
                            "https://rdap.org/domain/${URLEncoder.encode(host, "UTF-8")}",
                            TlsNetworkClient.RequestOptions(
                                dnsMode = dnsMode,
                                useTorProxy = useTor,
                                proxyHost = pHost,
                                proxyPort = pPort,
                                tlsPolicy = tlsPolicy,
                                httpsOnlyClearnet = secMode,
                                stripReferer = secMode,
                                allowDnsFallback = !secMode,
                                isolatedPoolTag = poolTag,
                                timeoutMs = remRdapMs
                            )
                        )
                        val raw = String(rdap.bodyBytes, Charsets.UTF_8)
                        val obj = try { JSONObject(raw) } catch (_: Throwable) { null }
                        if (obj != null) {
                            sb.append("Domain   : ").append(obj.optString("ldhName", host)).append('\n')
                            sb.append("Status   : ").append(obj.optJSONArray("status")?.toString() ?: "-").append('\n')
                            val events = obj.optJSONArray("events")
                            if (events != null) {
                                for (i in 0 until minOf(events.length(), 6)) {
                                    val ev = events.optJSONObject(i) ?: continue
                                    sb.append("  ").append(ev.optString("eventAction")).append(": ")
                                        .append(ev.optString("eventDate")).append('\n')
                                }
                            }
                        } else {
                            sb.append(raw.take(1500))
                        }
                    } catch (t: Throwable) {
                        sb.append("RDAP lookup error: ").append(t.message)
                    }
                } else {
                    sb.append("(Skipped: lookup deadline reached)")
                }

                val finalReport = sb.toString()
                handler.post {
                    if (!cancelled.get() && isContextAlive()) {
                        outTv.text = finalReport
                    }
                }
            }
        }

        queryBtn.setOnClickListener { runQuery(hostEdit.text.toString()) }
        if (initialHost.isNotBlank()) runQuery(initialHost)

        val dialog = HoloDialogHelper.builder(context, dark)
            .setTitle("DNS / WHOIS / ASN (:dns)")
            .setView(root)
            .setNeutralButton(R.string.copy_report) { _, _ ->
                val txt = outTv.text.toString()
                if (Build.VERSION.SDK_INT >= 11) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb DNS/WHOIS", txt))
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
