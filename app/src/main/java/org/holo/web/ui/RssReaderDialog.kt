/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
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
import org.holo.web.engine.HtmlParser
import org.holo.web.engine.RssAtomParser
import org.holo.web.i18n.HoloTypefaceCache
import org.holo.web.i18n.LocaleManager
import org.holo.web.net.TlsCompat
import org.holo.web.net.TlsNetworkClient
import org.holo.web.net.TorDaemonManager
import org.holo.web.security.HstsPolicyManager
import org.holo.web.security.SecurityPolicy
import org.holo.web.storage.HoloDatabaseHelper
import java.io.IOException
import java.util.concurrent.ExecutorService

object RssReaderDialog {

    private sealed class Row {
        data class Header(val title: String) : Row()
        data class Discovered(val feed: HtmlParser.DiscoveredFeed) : Row()
        data class Subscribed(val entry: HoloDatabaseHelper.RssFeedEntry) : Row()
    }

    fun show(
        context: Context,
        db: HoloDatabaseHelper,
        discoveredOnPage: List<HtmlParser.DiscoveredFeed>,
        networkClient: TlsNetworkClient,
        executor: ExecutorService,
        onOpenArticleUrl: (String) -> Unit
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val langTag = LocaleManager.getSavedLanguage(context)
        val uiFont = HoloTypefaceCache.getUiTypeface(langTag)
        val dp = context.resources.displayMetrics.density

        val rows = ArrayList<Row>()

        fun reloadRows() {
            rows.clear()
            if (discoveredOnPage.isNotEmpty()) {
                rows.add(Row.Header(context.getString(R.string.rss_discovered_section)))
                for (d in discoveredOnPage) rows.add(Row.Discovered(d))
            }
            val subs = db.getRssFeeds()
            if (subs.isNotEmpty()) {
                rows.add(Row.Header(context.getString(R.string.rss_subscribed_section)))
                for (s in subs) rows.add(Row.Subscribed(s))
            }
        }
        reloadRows()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (10 * dp).toInt()
            setPadding(p, p, p, p)
        }
        val emptyTv = TextView(context).apply {
            text = context.getString(R.string.rss_empty)
            gravity = Gravity.CENTER
            textSize = 13.5f
            typeface = uiFont
            setTextColor(HoloColors.textSecondary(dark))
            setPadding((10 * dp).toInt(), (20 * dp).toInt(), (10 * dp).toInt(), (20 * dp).toInt())
        }
        val listView = ListView(context).apply {
            divider = android.graphics.drawable.ColorDrawable(HoloColors.divider(dark))
            dividerHeight = maxOf(1, dp.toInt())
        }

        lateinit var adapter: BaseAdapter
        fun syncVisibility() {
            emptyTv.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        }

        val listDialog = HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.rss_reader_title)
            .setView(root)
            .setNegativeButton(R.string.close, null)
            .create()

        adapter = object : BaseAdapter() {
            override fun getCount(): Int = rows.size
            override fun getItem(position: Int): Any = rows[position]
            override fun getItemId(position: Int): Long = position.toLong()
            override fun isEnabled(position: Int): Boolean = rows[position] !is Row.Header

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val r = rows[position]
                if (r is Row.Header) {
                    return TextView(context).apply {
                        text = r.title
                        textSize = 12f
                        typeface = Typeface.create(uiFont, Typeface.BOLD)
                        setTextColor(HoloColors.HOLO_ORANGE)
                        setPadding((6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt(), (4 * dp).toInt())
                    }
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBgCompat(HoloButtonDrawable())
                    val ph = (8 * dp).toInt()
                    val pv = (8 * dp).toInt()
                    setPadding(ph, pv, ph, pv)
                    minimumHeight = (48 * dp).toInt()
                }
                val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
                val titleTv = TextView(context).apply {
                    textSize = 14f
                    typeface = Typeface.create(uiFont, Typeface.BOLD)
                    setTextColor(HoloColors.textPrimary(dark))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                val urlTv = TextView(context).apply {
                    textSize = 11.5f
                    typeface = uiFont
                    setTextColor(HoloColors.HOLO_BLUE)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                col.addView(titleTv)
                col.addView(urlTv)
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                when (r) {
                    is Row.Discovered -> {
                        titleTv.text = r.feed.title
                        urlTv.text = r.feed.url
                        val followBtn = Button(context).apply {
                            text = context.getString(R.string.rss_subscribe)
                            textSize = 11.5f
                            setTextColor(HoloColors.HOLO_ORANGE)
                            setBgCompat(HoloButtonDrawable())
                            setOnClickListener {
                                db.addRssFeed(r.feed.title, r.feed.url)
                                reloadRows()
                                adapter.notifyDataSetChanged()
                                syncVisibility()
                            }
                        }
                        row.addView(followBtn)
                    }
                    is Row.Subscribed -> {
                        titleTv.text = r.entry.title
                        urlTv.text = r.entry.url
                    }
                    is Row.Header -> {}
                }
                return row
            }
        }
        listView.adapter = adapter
        syncVisibility()

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position !in rows.indices) return@setOnItemClickListener
            val targetUrl = when (val r = rows[position]) {
                is Row.Discovered -> r.feed.url
                is Row.Subscribed -> r.entry.url
                is Row.Header -> return@setOnItemClickListener
            }
            fetchAndShowFeedArticles(context, dark, uiFont, dp, targetUrl, db, networkClient, executor) { link ->
                listDialog.dismiss()
                onOpenArticleUrl(link)
            }
        }

        listView.setOnItemLongClickListener { _, _, position, _ ->
            if (position in rows.indices) {
                val r = rows[position]
                if (r is Row.Subscribed) {
                    HoloDialogHelper.builder(context, dark)
                        .setTitle(r.entry.title)
                        .setPositiveButton(R.string.delete_item) { _, _ ->
                            db.deleteRssFeed(r.entry.id)
                            reloadRows()
                            adapter.notifyDataSetChanged()
                            syncVisibility()
                        }
                        .setNegativeButton(R.string.cancel, null)
                        .show()
                }
            }
            true
        }

        val maxListH = minOf((250 * dp).toInt(), (context.resources.displayMetrics.heightPixels * 0.45f).toInt().coerceAtLeast((120 * dp).toInt()))
        root.addView(emptyTv)
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH))
        listDialog.show()
    }

    private fun fetchAndShowFeedArticles(
        context: Context,
        dark: Boolean,
        uiFont: Typeface,
        dp: Float,
        feedUrl: String,
        db: HoloDatabaseHelper,
        client: TlsNetworkClient,
        executor: ExecutorService,
        onOpenArticleUrl: (String) -> Unit
    ) {
        if (!SecurityPolicy.canNavigate("https://localhost/", feedUrl)) {
            Toast.makeText(context, R.string.rss_load_failed, Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(context, R.string.rss_loading, Toast.LENGTH_SHORT).show()
        val isDarkWeb = BrowserPreferences.isDarkWebModeEnabled(context)
        val isSec = BrowserPreferences.isSecurityEnhancementEnabled(context)
        val isOnion = SecurityPolicy.isOnionUrl(feedUrl)
        val useTor = isDarkWeb || BrowserPreferences.isTorProxyEnabled(context) ||
            (isOnion && BrowserPreferences.isAutoOnionTorEnabled(context))
        val dnsMode = BrowserPreferences.getDnsMode(context)
        val tlsPolicy = TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(context))
        val hstsStrict = BrowserPreferences.isHstsStrictEnabled(context) || isSec
        val spkiPins = if (BrowserPreferences.isTofuPinningEnabled(context) || isSec) db.getAllTofuSpkiMap() else emptyMap()
        val customDns = db.getEnabledDnsOverrideMap()
        val hstsManager = HstsPolicyManager()
        val poolTag = when {
            isDarkWeb -> "dw"
            isSec -> "sec"
            else -> ""
        }
        executor.execute {
            val doc = try {
                val endpoint = if (useTor) {
                    TorDaemonManager.ensureTorReady(context, 60_000L)
                        ?: throw IOException("Built-in Tor daemon is not ready")
                } else {
                    TorDaemonManager.getEffectiveSocksEndpoint(context)
                }
                val resp = client.execute(
                    feedUrl,
                    TlsNetworkClient.RequestOptions(
                        dnsMode = dnsMode,
                        useTorProxy = useTor,
                        proxyHost = endpoint.first,
                        proxyPort = endpoint.second,
                        customDnsMap = customDns,
                        spkiPins = spkiPins,
                        hstsManager = hstsManager,
                        hstsStrict = hstsStrict,
                        tlsPolicy = tlsPolicy,
                        httpsOnlyClearnet = isSec,
                        stripReferer = isSec || isDarkWeb,
                        allowDnsFallback = !(isSec || isDarkWeb || useTor),
                        isolatedPoolTag = poolTag,
                        timeoutMs = if (useTor || isOnion) 45_000 else 12_000,
                        extraHeaders = mapOf("Accept" to "application/rss+xml, application/atom+xml, text/xml, */*")
                    )
                )
                val xml = String(resp.bodyBytes, Charsets.UTF_8)
                RssAtomParser.parse(xml, feedUrl)
            } catch (_: Throwable) {
                null
            }
            val act = context as? Activity ?: return@execute
            act.runOnUiThread {
                if (act.isFinishing) return@runOnUiThread
                if (doc == null || doc.items.isEmpty()) {
                    Toast.makeText(context, R.string.rss_load_failed, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val lv = ListView(context).apply {
                    divider = android.graphics.drawable.ColorDrawable(HoloColors.divider(dark))
                    dividerHeight = maxOf(1, dp.toInt())
                }
                val articlesDialog = HoloDialogHelper.builder(context, dark)
                    .setTitle(doc.feedTitle)
                    .setView(lv)
                    .setNegativeButton(R.string.close, null)
                    .create()

                lv.adapter = object : BaseAdapter() {
                    override fun getCount(): Int = doc.items.size
                    override fun getItem(position: Int): Any = doc.items[position]
                    override fun getItemId(position: Int): Long = position.toLong()
                    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                        val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                            orientation = LinearLayout.VERTICAL
                            setBgCompat(HoloButtonDrawable())
                            val ph = (10 * dp).toInt()
                            val pv = (8 * dp).toInt()
                            setPadding(ph, pv, ph, pv)
                            addView(TextView(context).apply {
                                tag = "title"
                                textSize = 14f
                            })
                            addView(TextView(context).apply {
                                tag = "summary"
                                textSize = 12f
                                maxLines = 2
                                ellipsize = TextUtils.TruncateAt.END
                            })
                        }
                        val item = doc.items[position]
                        val titleTv = row.findViewWithTag<TextView>("title")
                        val sumTv = row.findViewWithTag<TextView>("summary")
                        titleTv.text = item.title
                        titleTv.typeface = Typeface.create(uiFont, Typeface.BOLD)
                        titleTv.setTextColor(HoloColors.textPrimary(dark))
                        val metaPrefix = if (item.pubDate.isNotEmpty()) "${item.pubDate} · " else ""
                        sumTv.text = "$metaPrefix${item.summary}"
                        sumTv.typeface = uiFont
                        sumTv.setTextColor(HoloColors.textSecondary(dark))
                        return row
                    }
                }
                lv.setOnItemClickListener { _, _, position, _ ->
                    if (position in doc.items.indices) {
                        val link = doc.items[position].link
                        if (link.isNotEmpty()) {
                            articlesDialog.dismiss()
                            onOpenArticleUrl(link)
                        }
                    }
                }
                articlesDialog.show()
            }
        }
    }
}
