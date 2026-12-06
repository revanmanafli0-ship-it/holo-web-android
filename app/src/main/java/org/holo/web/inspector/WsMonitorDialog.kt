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
import org.holo.web.net.WebSocketSseMonitor
import org.holo.web.storage.HoloDatabaseHelper
import org.holo.web.ui.HoloColors
import org.holo.web.ui.HoloDialogHelper
import org.holo.web.ui.HoloEditTextDrawable
import org.holo.web.ui.setBgCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService

/**
 * UI Dialog for live WebSocket & Server-Sent Events inspection (:ws).
 */
object WsMonitorDialog {

    @Suppress("DEPRECATION")
    fun show(
        context: Context,
        monitor: WebSocketSseMonitor,
        detectedEndpoints: List<String>,
        db: HoloDatabaseHelper,
        executor: ExecutorService
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density
        val handler = Handler(Looper.getMainLooper())
        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.surface(dark))
        }

        val urlEdit = EditText(context).apply {
            hint = "wss://echo.websocket.events or https://.../sse"
            setText(monitor.connectedUrl.ifEmpty { detectedEndpoints.firstOrNull() ?: "" })
            setSingleLine(true)
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }

        val ctrlRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val connectBtn = Button(context).apply {
            text = if (monitor.isConnected) "Disconnect" else "Connect"
            setTextColor(HoloColors.HOLO_BLUE)
        }
        val clearBtn = Button(context).apply {
            text = "Clear"
            setTextColor(HoloColors.textSecondary(dark))
            setOnClickListener { monitor.clearEvents() }
        }
        ctrlRow.addView(connectBtn)
        ctrlRow.addView(clearBtn)

        val sendRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val msgEdit = EditText(context).apply {
            hint = "Send WebSocket message..."
            setSingleLine(true)
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }
        val sendBtn = Button(context).apply {
            text = "Send"
            setTextColor(HoloColors.HOLO_GREEN)
            setOnClickListener {
                val msg = msgEdit.text.toString()
                if (msg.isNotEmpty()) {
                    executor.submit {
                        try {
                            monitor.sendWebSocketText(msg)
                            handler.post { msgEdit.setText("") }
                        } catch (t: Throwable) {
                            handler.post {
                                Toast.makeText(context, t.message ?: "Send failed", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }
        }
        sendRow.addView(msgEdit, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        sendRow.addView(sendBtn)

        val logTv = TextView(context).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(dark))
            setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }
        val scroll = ScrollView(context).apply { addView(logTv) }

        fun renderEvents() {
            val evs = monitor.getEvents()
            val text = buildString {
                if (detectedEndpoints.isNotEmpty()) {
                    append("Detected endpoints:\n")
                    for (ep in detectedEndpoints) append("  • ").append(ep).append('\n')
                    append('\n')
                }
                if (evs.isEmpty()) {
                    append("No WebSocket / SSE frames recorded yet.")
                } else {
                    for (ev in evs) {
                        append('[').append(timeFmt.format(Date(ev.timestampMs))).append("] ")
                            .append(ev.direction).append(": ").append(ev.detail).append('\n')
                    }
                }
            }
            logTv.text = text
            connectBtn.text = if (monitor.isConnected) "Disconnect" else "Connect"
        }

        monitor.onUpdate = {
            handler.post { renderEvents() }
        }
        renderEvents()

        connectBtn.setOnClickListener {
            if (monitor.isConnected) {
                monitor.disconnect()
                renderEvents()
            } else {
                val u = urlEdit.text.toString().trim()
                if (u.isEmpty()) return@setOnClickListener
                val dnsMode = BrowserPreferences.getDnsMode(context)
                val secMode = BrowserPreferences.isSecurityEnhancementEnabled(context)
                val isOnion = org.holo.web.security.SecurityPolicy.isOnionUrl(u)
                val useTor = BrowserPreferences.isTorProxyEnabled(context) ||
                    BrowserPreferences.isDarkWebModeEnabled(context) ||
                    (isOnion && BrowserPreferences.isAutoOnionTorEnabled(context))
                val tlsPolicy = org.holo.web.net.TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(context))
                val customDns = db.getEnabledDnsOverrideMap()
                executor.submit {
                    try {
                        val endpoint = if (useTor) {
                            org.holo.web.net.TorDaemonManager.ensureTorReady(context, 60_000L)
                                ?: throw java.io.IOException("Built-in Tor daemon is not ready")
                        } else {
                            org.holo.web.net.TorDaemonManager.getEffectiveSocksEndpoint(context)
                        }
                        monitor.connectAndListenBlocking(
                            rawUrl = u,
                            dnsMode = dnsMode,
                            useTor = useTor,
                            proxyHost = endpoint.first,
                            proxyPort = endpoint.second,
                            customDns = customDns,
                            tlsPolicy = tlsPolicy,
                            httpsOnlyClearnet = secMode,
                            allowDnsFallback = !secMode && !useTor
                        )
                    } catch (t: Throwable) {
                        handler.post {
                            Toast.makeText(context, t.message ?: "Stream error", Toast.LENGTH_SHORT).show()
                            renderEvents()
                        }
                    }
                }
            }
        }

        root.addView(urlEdit)
        root.addView(ctrlRow)
        root.addView(sendRow)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (260 * dp).toInt()))

        HoloDialogHelper.builder(context, dark)
            .setTitle("WebSocket & SSE Monitor (:ws)")
            .setView(root)
            .setNeutralButton(R.string.copy_report) { _, _ ->
                val txt = logTv.text.toString()
                if (Build.VERSION.SDK_INT >= 11) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb WS/SSE", txt))
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                    cm?.text = txt
                }
                Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton(R.string.close) { _, _ ->
                monitor.onUpdate = null
            }
            .show()
    }
}
