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
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.engine.PrettyCodeFormatter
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
import java.nio.charset.Charset
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Live HTTP Request Repeater & Payload Editor (:replay).
 * Lets the user modify Method, URL, Headers, and Body payload of any captured request
 * and replay it directly through HoloWeb's TLS/DNS/Tor stack off the UI thread.
 */
object RequestRepeaterDialog {

    private val METHODS = arrayOf("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS")

    fun parseCustomHeaders(raw: String): Map<String, String> {
        val parsedHeaders = LinkedHashMap<String, String>()
        for (line in raw.split('\n')) {
            val clean = line.trim()
            val colon = clean.indexOf(':')
            if (colon > 0) {
                val k = clean.substring(0, colon).trim().replace(Regex("[\\r\\n\\u0000:]"), "")
                val v = clean.substring(colon + 1).trim().replace(Regex("[\\r\\n\\u0000]"), "")
                if (k.isNotEmpty()) parsedHeaders[k] = v
            }
        }
        return parsedHeaders
    }

    fun show(
        context: Context,
        darkTheme: Boolean,
        initialMethod: String = "GET",
        initialUrl: String = "",
        initialHeaders: String = "",
        initialBody: String = "",
        networkClient: TlsNetworkClient,
        db: HoloDatabaseHelper,
        netPool: ExecutorService,
        onLoadResponseInTab: ((String, TlsNetworkClient.HttpResponse) -> Unit)? = null,
        onOpenPrettyTree: ((String, String, PrettyCodeFormatter.Format) -> Unit)? = null
    ) {
        val dp = context.resources.displayMetrics.density
        val handler = Handler(Looper.getMainLooper())
        val cancelled = AtomicBoolean(false)
        val utf8 = Charset.forName("UTF-8")

        var methodIdx = METHODS.indexOfFirst { it.equals(initialMethod.trim(), ignoreCase = true) }
        if (methodIdx < 0) methodIdx = 0

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.bg(darkTheme))
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val methodBtn = Button(context).apply {
            text = METHODS[methodIdx]
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(HoloColors.HOLO_BLUE)
            setBgCompat(HoloButtonDrawable())
            minimumWidth = (64 * dp).toInt()
            minimumHeight = (44 * dp).toInt()
            setOnClickListener {
                methodIdx = (methodIdx + 1) % METHODS.size
                text = METHODS[methodIdx]
            }
        }

        val urlEdit = EditText(context).apply {
            hint = context.getString(R.string.url_hint)
            setText(initialUrl)
            setSingleLine(true)
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
        }

        topRow.addView(methodBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        topRow.addView(urlEdit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(topRow)

        val headersEdit = EditText(context).apply {
            hint = context.getString(R.string.replay_headers_hint)
            setText(initialHeaders)
            minLines = 2
            maxLines = 4
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.TOP or Gravity.START
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
        }
        root.addView(headersEdit)

        val bodyEdit = EditText(context).apply {
            hint = context.getString(R.string.replay_body_hint)
            setText(initialBody)
            minLines = 2
            maxLines = 4
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.TOP or Gravity.START
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
        }
        root.addView(bodyEdit)

        val btnBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }

        var lastResponse: TlsNetworkClient.HttpResponse? = null
        var lastBodyString = ""
        var lastReportText = ""

        val sendBtn = Button(context).apply {
            text = context.getString(R.string.replay_send)
            textSize = 12f
            setTextColor(HoloColors.HOLO_GREEN)
            setBgCompat(HoloButtonDrawable())
        }
        val prettyBtn = Button(context).apply {
            text = context.getString(R.string.replay_pretty_btn)
            textSize = 11.5f
            setTextColor(HoloColors.HOLO_BLUE)
            setBgCompat(HoloButtonDrawable())
            isEnabled = false
        }
        val loadTabBtn = Button(context).apply {
            text = context.getString(R.string.replay_open_tab_btn)
            textSize = 11.5f
            setTextColor(HoloColors.HOLO_ORANGE)
            setBgCompat(HoloButtonDrawable())
            isEnabled = false
        }
        btnBar.addView(sendBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        btnBar.addView(prettyBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (onLoadResponseInTab != null) {
            btnBar.addView(loadTabBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(btnBar)

        val statusTv = TextView(context).apply {
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.HOLO_BLUE)
            text = "Ready"
            setPadding(0, (2 * dp).toInt(), 0, (4 * dp).toInt())
        }
        root.addView(statusTv)

        val respScroll = ScrollView(context)
        val respTv = TextView(context).apply {
            val pad = (8 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(darkTheme))
            setBackgroundColor(HoloColors.surface(darkTheme))
            text = ""
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }
        respScroll.addView(respTv)
        root.addView(respScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (190 * dp).toInt()))

        fun isContextAlive(): Boolean {
            val act = context as? Activity ?: return true
            return !act.isFinishing && (Build.VERSION.SDK_INT < 17 || !act.isDestroyed)
        }

        sendBtn.setOnClickListener {
            val rawUrl = urlEdit.text.toString().trim()
            if (rawUrl.isEmpty()) return@setOnClickListener
            val targetUrl = if (rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true)) {
                rawUrl
            } else if (SecurityPolicy.isOnionUrl(rawUrl)) {
                "http://$rawUrl"
            } else {
                "https://$rawUrl"
            }
            if (!SecurityPolicy.canNavigate("https://localhost/", targetUrl)) {
                statusTv.text = "Blocked unsafe URI scheme"
                return@setOnClickListener
            }

            val method = METHODS[methodIdx]
            val parsedHeaders = parseCustomHeaders(headersEdit.text.toString())
            val rawBody = bodyEdit.text.toString()
            val bodyBytes = if (rawBody.isEmpty() || method == "GET" || method == "HEAD") null else rawBody.toByteArray(utf8)

            sendBtn.isEnabled = false
            statusTv.text = "$method $targetUrl ..."

            val dnsMode = BrowserPreferences.getDnsMode(context)
            val isDarkWeb = BrowserPreferences.isDarkWebModeEnabled(context)
            val isSec = BrowserPreferences.isSecurityEnhancementEnabled(context)
            val host = SecurityPolicy.extractHost(targetUrl)
            val isOnion = SecurityPolicy.isPrivacyOverlayTld(host) || SecurityPolicy.isOnionUrl(targetUrl)
            val useTor = isDarkWeb || BrowserPreferences.isTorProxyEnabled(context) ||
                (isOnion && BrowserPreferences.isAutoOnionTorEnabled(context))
            val tlsPolicy = TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(context))
            val hstsStrict = BrowserPreferences.isHstsStrictEnabled(context) || isSec
            val spkiPins = if (BrowserPreferences.isTofuPinningEnabled(context) || isSec) db.getAllTofuSpkiMap() else emptyMap()
            val poolTag = when {
                isDarkWeb -> "dw"
                isSec -> "sec"
                else -> ""
            }

            if (netPool.isShutdown) {
                sendBtn.isEnabled = true
                return@setOnClickListener
            }
            try {
                netPool.submit {
                    if (cancelled.get()) return@submit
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
                        val mergedHeaders = LinkedHashMap<String, String>(db.getMatchingHeadersForHost(host))
                        mergedHeaders.putAll(parsedHeaders)
                        val resp = networkClient.execute(
                            targetUrl,
                            TlsNetworkClient.RequestOptions(
                                method = method,
                                extraHeaders = mergedHeaders,
                                body = bodyBytes,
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
                                timeoutMs = if (useTor || isOnion) 45_000 else 12_000
                            )
                        )
                    val bodyStr = String(resp.bodyBytes, utf8)
                    val preview = bodyStr.take(40_000)
                    val report = buildString {
                        append("=== RESPONSE ===\n")
                        append(resp.statusLine).append('\n')
                        append("Final URL: ").append(resp.finalUrl).append('\n')
                        append("TLS: ").append(resp.telemetry.protocolVersion)
                            .append(" / ").append(resp.telemetry.cipherSuite).append('\n')
                        append("Latency: ").append(resp.telemetry.totalFetchMs)
                            .append(" ms · Bytes: ").append(resp.bodyBytes.size).append("\n\n")
                        append("=== HEADERS ===\n")
                        for ((k, vals) in resp.headers) {
                            for (v in vals) {
                                append(k).append(": ").append(v).append('\n')
                            }
                        }
                        append("\n=== BODY ===\n")
                        append(preview)
                    }
                    handler.post {
                        if (cancelled.get() || !isContextAlive()) return@post
                        sendBtn.isEnabled = true
                        lastResponse = resp
                        lastBodyString = bodyStr
                        lastReportText = report
                        statusTv.text = "${resp.statusLine} · ${resp.telemetry.totalFetchMs} ms · ${resp.bodyBytes.size} B"
                        respTv.text = report
                        prettyBtn.isEnabled = bodyStr.isNotBlank()
                        loadTabBtn.isEnabled = true
                    }
                } catch (t: Throwable) {
                    val msg = t.message ?: t.javaClass.simpleName
                    handler.post {
                        if (cancelled.get() || !isContextAlive()) return@post
                        sendBtn.isEnabled = true
                        statusTv.text = "Error: $msg"
                        respTv.text = msg
                    }
                }
            }
            } catch (_: RejectedExecutionException) {
                sendBtn.isEnabled = true
            }
        }

        prettyBtn.setOnClickListener {
            val resp = lastResponse ?: return@setOnClickListener
            if (lastBodyString.isBlank()) return@setOnClickListener
            val fmt = PrettyCodeFormatter.detectFormat(resp.finalUrl, resp.contentType, lastBodyString)
            val resolvedFmt = if (fmt == PrettyCodeFormatter.Format.NONE) PrettyCodeFormatter.Format.JSON else fmt
            onOpenPrettyTree?.invoke(resp.finalUrl, lastBodyString, resolvedFmt)
        }

        loadTabBtn.setOnClickListener {
            val resp = lastResponse ?: return@setOnClickListener
            onLoadResponseInTab?.invoke(resp.finalUrl, resp)
        }

        val dialog = HoloDialogHelper.builder(context, darkTheme)
            .setTitle(R.string.replay_title)
            .setView(root)
            .setNeutralButton(R.string.copy_report) { _, _ ->
                val txt = lastReportText.ifEmpty { respTv.text.toString() }
                if (txt.isNotEmpty()) {
                    if (Build.VERSION.SDK_INT >= 11) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb Replay", txt))
                    } else {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                        cm?.text = txt
                    }
                    Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
                }
            }
            .setPositiveButton(R.string.close, null)
            .create()
        dialog.setOnDismissListener { cancelled.set(true) }
        dialog.show()
    }
}
