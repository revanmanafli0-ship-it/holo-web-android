/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.URI
import java.util.Locale

/**
 * Zero-dependency native RSS 2.0 / Atom 1.0 XML parser built on AOSP XmlPullParser.
 */
object RssAtomParser {

    data class FeedItem(
        val title: String,
        val link: String,
        val pubDate: String,
        val summary: String
    )

    data class FeedDocument(
        val feedTitle: String,
        val feedUrl: String,
        val items: List<FeedItem>
    )

    fun parse(xml: String, feedUrl: String): FeedDocument {
        val items = ArrayList<FeedItem>()
        var feedTitle = ""

        val cleaned = xml.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        if (cleaned.isEmpty()) return FeedDocument(feedUrl, feedUrl, emptyList())

        val parser = Xml.newPullParser()
        try {
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(cleaned))

            var eventType = parser.eventType
            var insideItem = false
            var insideChannel = false
            var insideFeed = false

            var curTitle = ""
            var curLink = ""
            var curDate = ""
            var curSummary = ""
            var currentTag = ""

            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.name?.lowercase(Locale.US)?.substringAfter(':') ?: ""
                        currentTag = name
                        when (name) {
                            "channel" -> insideChannel = true
                            "feed" -> insideFeed = true
                            "item", "entry" -> {
                                insideItem = true
                                curTitle = ""
                                curLink = ""
                                curDate = ""
                                curSummary = ""
                            }
                            "link" -> {
                                val href = parser.getAttributeValue(null, "href")?.trim()
                                val rel = parser.getAttributeValue(null, "rel")?.lowercase(Locale.US) ?: "alternate"
                                if (!href.isNullOrEmpty() && insideItem && (rel == "alternate" || curLink.isEmpty())) {
                                    curLink = resolveLink(feedUrl, href)
                                }
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val txt = parser.text ?: ""
                        if (txt.isNotEmpty()) {
                            if (insideItem) {
                                when (currentTag) {
                                    "title" -> curTitle += txt
                                    "link" -> if (curLink.isEmpty() || !curLink.startsWith("http")) curLink += txt
                                    "pubdate", "published", "updated", "date" -> curDate += txt
                                    "description", "summary", "content", "encoded" -> {
                                        if (curSummary.length < 2000) curSummary += txt
                                    }
                                }
                            } else if ((insideChannel || insideFeed) && currentTag == "title") {
                                feedTitle += txt
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val name = parser.name?.lowercase(Locale.US)?.substringAfter(':') ?: ""
                        if (name == "item" || name == "entry") {
                            insideItem = false
                            val resolved = resolveLink(feedUrl, curLink.trim())
                            val cleanTitle = stripHtml(curTitle).trim().ifEmpty { resolved.ifEmpty { "Untitled" } }
                            val cleanSummary = stripHtml(curSummary).trim().take(280)
                            if (resolved.isNotEmpty() || cleanTitle.isNotEmpty()) {
                                items.add(
                                    FeedItem(
                                        title = cleanTitle,
                                        link = resolved,
                                        pubDate = curDate.trim(),
                                        summary = cleanSummary
                                    )
                                )
                            }
                            if (items.size >= 100) break
                        }
                        currentTag = ""
                    }
                }
                eventType = parser.next()
            }
        } catch (_: Throwable) {
        }

        val resolvedFeedTitle = stripHtml(feedTitle).trim().ifEmpty { feedUrl }
        return FeedDocument(resolvedFeedTitle, feedUrl, items)
    }

    private fun resolveLink(base: String, ref: String): String {
        val t = ref.trim()
        if (t.isEmpty()) return ""
        return try {
            URI(base).resolve(t).toString()
        } catch (_: Throwable) {
            t
        }
    }

    private fun stripHtml(raw: String): String {
        if (!raw.contains('<') && !raw.contains('&')) return raw
        return raw.replace(Regex("<[^>]+>"), " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ")
    }
}
