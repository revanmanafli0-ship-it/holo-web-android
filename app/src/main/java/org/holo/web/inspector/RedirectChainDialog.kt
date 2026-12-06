/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
@file:Suppress("DEPRECATION")

package org.holo.web.inspector

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.net.TlsCompat
import org.holo.web.net.TlsNetworkClient
import org.holo.web.net.TorDaemonManager
import org.holo.web.security.SecurityPolicy
import org.holo.web.storage.HoloDatabaseHelper
import org.holo.web.ui.HoloButtonDrawable
import org.holo.web.ui.HoloColors
import org.holo.web.ui.HoloDialogHelper
import org.holo.web.ui.HoloEditTextDrawable
import org.holo.web.ui.setBgCompat
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Live Redirect Chain Inspector (:redirects).
 * Visualizes every 301/302/303/307/308 hop, target Location header, per-hop latency,
 * and Set-Cookie tracking drops along the chain.
 */
object RedirectChainDialog {

    fun show(
        context: Context,
        darkTheme: Boolean,
        initialUrl: String,
        existingHops: List<TlsNetworkClient.RedirectHop>,
        db: HoloDatabaseHelper,
        networkClient: TlsNetworkClient,
        netPool: ExecutorService,
        onOpenUrl: (String) -> Unit
    ) {
        val dp = context.resources.displayMetrics.density
        val handler = Handler(Looper.getMainLooper())
        val cancelled = AtomicBoolean(false)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.bg(darkTheme))
        }

        val inputRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val urlEdit = EditText(context).apply {
            hint = context.getString(R.string.url_hint)
            setText(if (initialUrl.startsWith("holoweb://")) "" else initialUrl)
            setSingleLine(true)
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
        }
        val traceBtn = Button(context).apply {
            text = context.getString(R.string.redirects_trace_btn)
            textSize = 12f
            setTextColor(HoloColors.HOLO_BLUE)
            setBgCompat(HoloButtonDrawable())
        }
        inputRow.addView(urlEdit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        inputRow.addView(traceBtn)
        root.addView(inputRow)

        val scroll = ScrollView(context)
        val outTv = TextView(context).apply {
            val pad = (8 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(darkTheme))
            setBackgroundColor(HoloColors.surface(darkTheme))
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }
        scroll.addView(outTv)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (260 * dp).toInt()))

        var lastFinalUrl: String = initialUrl

        fun formatHops(hops: List<TlsNetworkClient.RedirectHop>): String {
            if (hops.isEmpty()) return context.getString(R.string.redirects_empty)
            return buildString {
                append("=== REDIRECT HOPS (${hops.size}) ===\n\n")
                for (h in hops) {
                    append("#").append(h.hopIndex)
                        .append(" [HTTP ").append(h.statusCode).append("] ")
                        .append(h.latencyMs).append(" ms\n")
                    append("  URL: ").append(h.url).append('\n')
                    if (h.location.isNotEmpty()) {
                        append("  Location -> ").append(h.location).append('\n')
                    }
                    if (h.setCookies.isEmpty()) {
                        append("  Set-Cookie: (none)\n")
                    } else {
                        for (ck in h.setCookies) {
                            append("  Set-Cookie: ").append(ck).append('\n')
                        }
                    }
                    append('\n')
                }
                append("Final Destination: ").append(lastFinalUrl)
            }
        }

        if (existingHops.isNotEmpty()) {
            val last = existingHops.last()
            lastFinalUrl = last.location.ifEmpty { last.url }
            outTv.text = formatHops(existingHops)
        } else {
            outTv.text = context.getString(R.string.redirects_empty)
        }

        fun isContextAlive(): Boolean {
            val act = context as? Activity ?: return true
            return !act.isFinishing && (Build.VERSION.SDK_INT < 17 || !act.isDestroyed)
        }

        traceBtn.setOnClickListener {
            val raw = urlEdit.text.toString().trim()
            if (raw.isEmpty()) return@setOnClickListener
            val targetUrl = when {
                raw.startsWith("http://", true) || raw.startsWith("https://", true) -> raw
                SecurityPolicy.isOnionUrl(raw) -> "http://$raw"
                else -> "https://$raw"
            }
            if (!SecurityPolicy.canNavigate("https://localhost/", targetUrl)) {
                outTv.text = "Blocked unsafe URI scheme"
                return@setOnClickListener
            }
            traceBtn.isEnabled = false
            outTv.text = "Tracing redirects for $targetUrl..."

            val dnsMode = BrowserPreferences.getDnsMode(context)
            val isDarkWeb = BrowserPreferences.isDarkWebModeEnabled(context)
            val isSec = BrowserPreferences.isSecurityEnhancementEnabled(context)
            val host = SecurityPolicy.extractHost(targetUrl)
            val isOnion = SecurityPolicy.isPrivacyOverlayTld(host) || SecurityPolicy.isOnionUrl(targetUrl)
            val useTor = isDarkWeb || BrowserPreferences.isTorProxyEnabled(context) ||
                (isOnion && BrowserPreferences.isAutoOnionTorEnabled(context))
            val hstsStrict = BrowserPreferences.isHstsStrictEnabled(context) || isSec
            val tlsPolicy = TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(context))
            val spkiPins = if (BrowserPreferences.isTofuPinningEnabled(context) || isSec) db.getAllTofuSpkiMap() else emptyMap()
            val poolTag = when {
                isDarkWeb -> "dw"
                isSec -> "sec"
                else -> ""
            }

            if (netPool.isShutdown) {
                traceBtn.isEnabled = true
                return@setOnClickListener
            }
            try {
                netPool.submit {
                    try {
                        if (SecurityPolicy.isPrivacyOverlayTld(host) && !useTor) {
                            throw IOException("Privacy overlay domain ($host) requires Tor routing")
                        }
                        val endpoint = if (useTor) {
                            TorDaemonManager.ensureTorReady(context, 60_000L)
                                ?: throw IOException("Built-in Tor daemon is not ready")
                        } else {
                            TorDaemonManager.getEffectiveSocksEndpoint(context)
                        }
                        val hops = networkClient.traceRedirects(
                            urlStr = targetUrl,
                            options = TlsNetworkClient.RequestOptions(
                                dnsMode = dnsMode,
                                useTorProxy = useTor,
                                proxyHost = endpoint.first,
                                proxyPort = endpoint.second,
                                spkiPins = spkiPins,
                                customDnsMap = db.getEnabledDnsOverrideMap(),
                                hstsManager = org.holo.web.security.HstsPolicyManager(),
                                hstsStrict = hstsStrict,
                                tlsPolicy = tlsPolicy,
                                httpsOnlyClearnet = isSec,
                                stripReferer = isSec || isDarkWeb,
                                allowDnsFallback = !(isSec || isDarkWeb || useTor),
                                isolatedPoolTag = poolTag,
                                timeoutMs = if (useTor || isOnion) 45_000 else 8_000
                            ),
                            isCancelled = { cancelled.get() }
                        )
                        val finalUrl = hops.lastOrNull()?.let { it.location.ifEmpty { it.url } } ?: targetUrl
                        val text = formatHops(hops)
                        handler.post {
                            if (cancelled.get() || !isContextAlive()) return@post
                            traceBtn.isEnabled = true
                            lastFinalUrl = finalUrl
                            outTv.text = text
                        }
                    } catch (t: Throwable) {
                        val msg = "Trace failed: ${t.message ?: t.javaClass.simpleName}"
                        handler.post {
                            if (cancelled.get() || !isContextAlive()) return@post
                            traceBtn.isEnabled = true
                            outTv.text = msg
                        }
                    }
                }
            } catch (_: RejectedExecutionException) {
                traceBtn.isEnabled = true
            }
        }

        val dialog = HoloDialogHelper.builder(context, darkTheme)
            .setTitle(R.string.redirects_title)
            .setView(root)
            .setNeutralButton(R.string.copy_report) { _, _ ->
                val txt = outTv.text.toString()
                if (Build.VERSION.SDK_INT >= 11) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb Redirect Chain", txt))
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                    cm?.text = txt
                }
                Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.go) { _, _ ->
                if (lastFinalUrl.startsWith("http://", true) || lastFinalUrl.startsWith("https://", true)) {
                    onOpenUrl(lastFinalUrl)
                }
            }
            .setPositiveButton(R.string.close, null)
            .create()
        dialog.setOnDismissListener { cancelled.set(true) }
        dialog.show()
    }
}
