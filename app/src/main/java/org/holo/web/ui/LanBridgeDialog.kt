/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.i18n.HoloTypefaceCache
import org.holo.web.i18n.LocaleManager
import org.holo.web.net.LanBridgeServer
import org.holo.web.net.TlsCompat
import org.holo.web.net.TlsNetworkClient
import org.holo.web.net.TorDaemonManager
import org.holo.web.security.SecurityPolicy
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService

object LanBridgeDialog {

    @Suppress("DEPRECATION")
    fun show(
        context: Context,
        currentUrl: String,
        networkClient: TlsNetworkClient,
        executor: ExecutorService,
        onOpenUrl: (String) -> Unit
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val langTag = LocaleManager.getSavedLanguage(context)
        val uiFont = HoloTypefaceCache.getUiTypeface(langTag)
        val dp = context.resources.displayMetrics.density
        val df = SimpleDateFormat("HH:mm:ss", Locale.US)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (10 * dp).toInt()
            setPadding(p, p, p, p)
        }

        val statusTv = TextView(context).apply {
            textSize = 13.5f
            typeface = Typeface.create(uiFont, Typeface.BOLD)
            setPadding((4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt())
        }

        val serverToggleBtn = Button(context).apply {
            textSize = 13f
            typeface = Typeface.create(uiFont, Typeface.BOLD)
            setTextColor(HoloColors.HOLO_BLUE)
            setBgCompat(HoloButtonDrawable())
        }

        val beamRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (4 * dp).toInt(), 0, (8 * dp).toInt())
        }
        val beamTabBtn = Button(context).apply {
            text = context.getString(R.string.lan_beam_tab)
            textSize = 12f
            typeface = uiFont
            setTextColor(HoloColors.HOLO_GREEN)
            setBgCompat(HoloButtonDrawable())
        }
        val pullRelayBtn = Button(context).apply {
            text = context.getString(R.string.lan_pull_relay)
            textSize = 12f
            typeface = uiFont
            setTextColor(HoloColors.HOLO_ORANGE)
            setBgCompat(HoloButtonDrawable())
        }
        beamRow.addView(beamTabBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        beamRow.addView(pullRelayBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val emptyTv = TextView(context).apply {
            text = context.getString(R.string.lan_beams_empty)
            gravity = Gravity.CENTER
            textSize = 13f
            typeface = uiFont
            setTextColor(HoloColors.textSecondary(dark))
            setPadding((8 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt())
        }
        val listView = ListView(context).apply {
            divider = android.graphics.drawable.ColorDrawable(HoloColors.divider(dark))
            dividerHeight = maxOf(1, dp.toInt())
        }

        var items = LanBridgeServer.getBeamedItems()
        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = items.size
            override fun getItem(position: Int): Any = items[position]
            override fun getItemId(position: Int): Long = items[position].id

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setBgCompat(HoloButtonDrawable())
                    val ph = (8 * dp).toInt()
                    val pv = (6 * dp).toInt()
                    setPadding(ph, pv, ph, pv)
                    addView(TextView(context).apply {
                        tag = "text"
                        textSize = 13.5f
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(TextView(context).apply {
                        tag = "meta"
                        textSize = 11.5f
                    })
                }
                val item = items[position]
                row.findViewWithTag<TextView>("text").apply {
                    text = item.textOrUrl
                    typeface = uiFont
                    setTextColor(
                        if (item.textOrUrl.startsWith("http://", true) || item.textOrUrl.startsWith("https://", true)) {
                            HoloColors.HOLO_BLUE
                        } else {
                            HoloColors.textPrimary(dark)
                        }
                    )
                }
                row.findViewWithTag<TextView>("meta").apply {
                    text = "${item.source} · ${df.format(Date(item.receivedAt))}"
                    typeface = uiFont
                    setTextColor(HoloColors.textSecondary(dark))
                }
                return row
            }
        }
        listView.adapter = adapter

        fun refreshUi() {
            val running = LanBridgeServer.isRunning()
            if (running) {
                val url = LanBridgeServer.getServerUrlWithToken()
                statusTv.text = context.getString(R.string.lan_server_running_fmt, url)
                statusTv.setTextColor(HoloColors.HOLO_GREEN)
                serverToggleBtn.text = context.getString(R.string.lan_server_stop)
            } else {
                statusTv.text = context.getString(R.string.lan_server_stopped)
                statusTv.setTextColor(HoloColors.textSecondary(dark))
                serverToggleBtn.text = context.getString(R.string.lan_server_start)
            }
            items = LanBridgeServer.getBeamedItems()
            adapter.notifyDataSetChanged()
            emptyTv.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        }
        refreshUi()

        serverToggleBtn.setOnClickListener {
            if (LanBridgeServer.isRunning()) {
                LanBridgeServer.stop()
            } else {
                if (BrowserPreferences.isSecurityEnhancementEnabled(context) ||
                    BrowserPreferences.isDarkWebModeEnabled(context)
                ) {
                    Toast.makeText(
                        context,
                        "LAN Bridge is disabled while Dark Web or Security Enhancement Mode is active",
                        Toast.LENGTH_SHORT
                    ).show()
                    refreshUi()
                    return@setOnClickListener
                }
                val port = LanBridgeServer.start(context, 8080)
                if (port > 0) {
                    val url = LanBridgeServer.getServerUrlWithToken()
                    if (Build.VERSION.SDK_INT >= 11) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb LAN Server", url))
                    } else {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                        cm?.text = url
                    }
                    Toast.makeText(context, url, Toast.LENGTH_SHORT).show()
                }
            }
            refreshUi()
        }

        beamTabBtn.setOnClickListener {
            if (currentUrl.isNotBlank() && !currentUrl.startsWith("holoweb://")) {
                LanBridgeServer.addBeamedItem(currentUrl, "This Device")
                val relay = BrowserPreferences.getHoloRelayUrl(context)
                val isDarkWeb = BrowserPreferences.isDarkWebModeEnabled(context)
                val isSec = BrowserPreferences.isSecurityEnhancementEnabled(context)
                val useTor = isDarkWeb || BrowserPreferences.isTorProxyEnabled(context)
                val tlsPolicy = TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(context))
                val dnsMode = BrowserPreferences.getDnsMode(context)
                val poolTag = if (isDarkWeb) "dw" else if (isSec) "sec" else ""
                executor.execute {
                    try {
                        val ep = if (useTor) {
                            TorDaemonManager.ensureTorReady(context, 45_000L)
                                ?: return@execute
                        } else {
                            TorDaemonManager.getEffectiveSocksEndpoint(context)
                        }
                        LanBridgeServer.beamToRelay(
                            networkClient,
                            relay,
                            currentUrl,
                            "HoloWeb Android",
                            dnsMode,
                            useTorProxy = useTor,
                            proxyHost = ep.first,
                            proxyPort = ep.second,
                            tlsPolicy = tlsPolicy,
                            httpsOnlyClearnet = isSec,
                            allowDnsFallback = !(isSec || isDarkWeb || useTor),
                            isolatedPoolTag = poolTag
                        )
                    } catch (_: Throwable) {
                    }
                }
                refreshUi()
            }
        }

        pullRelayBtn.setOnClickListener {
            val relay = BrowserPreferences.getHoloRelayUrl(context)
            val isDarkWeb = BrowserPreferences.isDarkWebModeEnabled(context)
            val isSec = BrowserPreferences.isSecurityEnhancementEnabled(context)
            val useTor = isDarkWeb || BrowserPreferences.isTorProxyEnabled(context)
            val tlsPolicy = TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(context))
            val dnsMode = BrowserPreferences.getDnsMode(context)
            val poolTag = if (isDarkWeb) "dw" else if (isSec) "sec" else ""
            executor.execute {
                val pulled = try {
                    val ep = if (useTor) {
                        TorDaemonManager.ensureTorReady(context, 45_000L)
                            ?: throw java.io.IOException("Built-in Tor daemon is not ready")
                    } else {
                        TorDaemonManager.getEffectiveSocksEndpoint(context)
                    }
                    LanBridgeServer.pullFromRelay(
                        networkClient,
                        relay,
                        dnsMode,
                        useTorProxy = useTor,
                        proxyHost = ep.first,
                        proxyPort = ep.second,
                        tlsPolicy = tlsPolicy,
                        httpsOnlyClearnet = isSec,
                        allowDnsFallback = !(isSec || isDarkWeb || useTor),
                        isolatedPoolTag = poolTag
                    )
                } catch (_: Throwable) {
                    emptyList()
                }
                (context as? Activity)?.runOnUiThread {
                    refreshUi()
                    if (pulled.isEmpty()) {
                        Toast.makeText(context, R.string.lan_beams_empty, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        val dialog = HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.lan_bridge_title)
            .setView(root)
            .setNegativeButton(R.string.close, null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in items.indices) {
                val value = items[position].textOrUrl
                if (SecurityPolicy.canNavigate("https://localhost/", value) &&
                    (value.startsWith("http://", true) || value.startsWith("https://", true))
                ) {
                    dialog.dismiss()
                    onOpenUrl(value)
                } else {
                    if (Build.VERSION.SDK_INT >= 11) {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Beamed Text", value))
                    } else {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                        cm?.text = value
                    }
                    Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
                }
            }
        }

        val maxListH = minOf((200 * dp).toInt(), (context.resources.displayMetrics.heightPixels * 0.38f).toInt().coerceAtLeast((100 * dp).toInt()))
        root.addView(statusTv)
        root.addView(serverToggleBtn)
        root.addView(beamRow)
        root.addView(emptyTv)
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH))
        dialog.show()
    }
}
