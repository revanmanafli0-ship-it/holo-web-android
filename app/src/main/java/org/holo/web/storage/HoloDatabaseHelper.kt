/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build

class HoloDatabaseHelper(context: Context) :
    SQLiteOpenHelper(context, "holoweb_main.db", null, 9) {

    data class BookmarkEntry(val id: Long, val title: String, val url: String, val createdAt: Long)
    data class HistoryEntry(val id: Long, val title: String, val url: String, val visitCount: Int, val lastVisitedAt: Long)
    data class TabRecord(
        val tabId: String,
        val positionIndex: Int,
        val url: String,
        val title: String,
        val scrollX: Int,
        val scrollY: Int,
        val isIncognito: Boolean,
        val isReaderMode: Boolean,
        val renderMode: Int
    )
    data class RewriteRule(
        val id: Long,
        val ruleName: String,
        val urlRegex: String,
        val replacementPattern: String,
        val customUserAgent: String?,
        val enabled: Boolean,
        val priority: Int
    )
    data class OfflineArchiveEntry(
        val id: Long,
        val url: String,
        val title: String,
        val filePath: String,
        val byteSize: Long,
        val savedAt: Long
    )
    data class CookieEntry(
        val hostDomain: String,
        val path: String,
        val name: String,
        val value: String,
        val isSecure: Boolean,
        val isHttpOnly: Boolean,
        val sameSite: String,
        val firstPartyTopSite: String
    )
    data class DownloadEntry(
        val id: Long,
        val url: String,
        val filename: String,
        val mimeType: String,
        val contentUri: String,
        val filePath: String,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val status: String,
        val errorMessage: String,
        val createdAt: Long
    )
    data class UserscriptEntry(
        val id: Long,
        val name: String,
        val matchPattern: String,
        val scriptCode: String,
        val enabled: Boolean,
        val createdAt: Long
    )
    data class TofuPinEntry(
        val host: String,
        val spkiSha256: String,
        val certSha256: String,
        val subject: String,
        val firstSeenAt: Long,
        val lastSeenAt: Long
    )
    data class HeaderRuleEntry(
        val id: Long,
        val hostPattern: String,
        val headerName: String,
        val headerValue: String,
        val enabled: Boolean,
        val createdAt: Long
    )
    data class DnsOverrideEntry(
        val host: String,
        val ipAddress: String,
        val enabled: Boolean,
        val createdAt: Long
    )
    data class RssFeedEntry(
        val id: Long,
        val title: String,
        val url: String,
        val addedAt: Long
    )
    data class SiteNoteEntry(
        val host: String,
        val noteText: String,
        val updatedAt: Long
    )
    data class CustomBlockRuleEntry(
        val id: Long,
        val hostPattern: String,
        val ruleType: String, // "url" or "css"
        val pattern: String,
        val enabled: Boolean,
        val createdAt: Long
    )
    data class TabSnapshotEntry(
        val id: Long,
        val name: String,
        val tabsJson: String,
        val tabCount: Int,
        val createdAt: Long,
        val updatedAt: Long
    )

    companion object {
        const val DL_RUNNING = "RUNNING"
        const val DL_PAUSED = "PAUSED"
        const val DL_COMPLETED = "COMPLETED"
        const val DL_FAILED = "FAILED"
        const val DL_CANCELLED = "CANCELLED"
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        if (Build.VERSION.SDK_INT >= 16) {
            db.setForeignKeyConstraintsEnabled(true)
            db.enableWriteAheadLogging()
        }
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        if (Build.VERSION.SDK_INT < 16) {
            db.execSQL("PRAGMA foreign_keys = ON;")
            db.execSQL("PRAGMA journal_mode = TRUNCATE;")
        }
        db.execSQL("PRAGMA temp_store = MEMORY;")
        db.execSQL("PRAGMA cache_size = -2048;")
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS bookmarks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                folder_name TEXT NOT NULL DEFAULT 'Root',
                title TEXT NOT NULL,
                url TEXT NOT NULL UNIQUE,
                favicon_hash TEXT,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_bookmarks_folder ON bookmarks(folder_name, created_at DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                url TEXT NOT NULL,
                visit_count INTEGER NOT NULL DEFAULT 1,
                last_visited_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_history_url ON history(url)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_history_time ON history(last_visited_at DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS tabs (
                tab_id TEXT PRIMARY KEY,
                position_index INTEGER NOT NULL,
                url TEXT NOT NULL,
                title TEXT NOT NULL,
                scroll_x INTEGER NOT NULL DEFAULT 0,
                scroll_y INTEGER NOT NULL DEFAULT 0,
                is_incognito INTEGER NOT NULL DEFAULT 0,
                is_reader_mode INTEGER NOT NULL DEFAULT 0,
                render_mode INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tabs_pos ON tabs(position_index ASC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cookies (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                host_domain TEXT NOT NULL,
                path TEXT NOT NULL DEFAULT '/',
                name TEXT NOT NULL,
                value TEXT NOT NULL,
                expires_at INTEGER NOT NULL,
                is_secure INTEGER NOT NULL DEFAULT 0,
                is_http_only INTEGER NOT NULL DEFAULT 0,
                same_site TEXT NOT NULL DEFAULT 'Lax',
                first_party_top_site TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_cookies_unique ON cookies(host_domain, path, name, first_party_top_site)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_cookies_expiry ON cookies(expires_at)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS rewrite_rules (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                rule_name TEXT NOT NULL,
                url_regex TEXT NOT NULL,
                replacement_pattern TEXT NOT NULL,
                custom_user_agent TEXT,
                enabled INTEGER NOT NULL DEFAULT 1,
                priority INTEGER NOT NULL DEFAULT 100
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_rewrite_enabled ON rewrite_rules(enabled, priority ASC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS offline_archives (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL,
                title TEXT NOT NULL,
                file_path TEXT NOT NULL,
                byte_size INTEGER NOT NULL,
                saved_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS offline_archives_fts USING fts3(archive_id INTEGER, title TEXT, plain_text TEXT)")

        createDownloadsTable(db)
        createUserscriptsTable(db)
        createForensicsAndFeedsTables(db)
        createSiteNotesTable(db)
        createCustomRulesAndSnapshotsTables(db)
        seedDefaultRewriteRules(db)
        seedDefaultUserscripts(db)
        seedDefaultBookmarks(db)
    }

    private fun createForensicsAndFeedsTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS tofu_pins (
                host TEXT PRIMARY KEY,
                spki_sha256 TEXT NOT NULL,
                cert_sha256 TEXT NOT NULL,
                subject TEXT NOT NULL,
                first_seen_at INTEGER NOT NULL,
                last_seen_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS header_rules (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                host_pattern TEXT NOT NULL,
                header_name TEXT NOT NULL,
                header_value TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS dns_overrides (
                host TEXT PRIMARY KEY,
                ip_address TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS rss_feeds (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                url TEXT NOT NULL UNIQUE,
                added_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createSiteNotesTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS site_notes (
                host TEXT PRIMARY KEY,
                note_text TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createCustomRulesAndSnapshotsTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS custom_block_rules (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                host_pattern TEXT NOT NULL,
                rule_type TEXT NOT NULL DEFAULT 'url',
                pattern TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_custom_block_enabled ON custom_block_rules(enabled, rule_type)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS tab_snapshots (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                tabs_json TEXT NOT NULL,
                tab_count INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tab_snapshots_time ON tab_snapshots(updated_at DESC)")
    }

    private fun createUserscriptsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS userscripts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                match_pattern TEXT NOT NULL,
                script_code TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun seedDefaultUserscripts(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        val presets = listOf(
            Triple(
                "Cookie & Consent Banner Hider",
                "*://*/*",
                "GM_addStyle('.cookie-banner, .consent-banner, #cookie-notice, #onetrust-consent-sdk { display: none; }');"
            ),
            Triple(
                "Clean Article Focus (Wikipedia)",
                "*://*.wikipedia.org/*",
                "document.querySelector('#siteNotice').style.display = 'none';"
            )
        )
        for ((name, match, code) in presets) {
            val cv = ContentValues().apply {
                put("name", name)
                put("match_pattern", match)
                put("script_code", code)
                put("enabled", 0)
                put("created_at", now)
            }
            db.insert("userscripts", null, cv)
        }
    }

    private fun createDownloadsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS downloads (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL,
                filename TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                content_uri TEXT NOT NULL DEFAULT '',
                file_path TEXT NOT NULL DEFAULT '',
                bytes_downloaded INTEGER NOT NULL DEFAULT 0,
                total_bytes INTEGER NOT NULL DEFAULT -1,
                status TEXT NOT NULL,
                error_message TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_downloads_time ON downloads(created_at DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL(
                "UPDATE bookmarks SET title = 'Wikipedia', url = 'https://www.wikipedia.org/' " +
                    "WHERE url = 'https://az.m.wikipedia.org/' OR title = 'Wikipedia (AZ)'"
            )
        }
        if (oldVersion < 3) {
            createDownloadsTable(db)
        }
        if (oldVersion < 5) {
            db.execSQL("DROP TABLE IF EXISTS fossbot_messages")
        }
        if (oldVersion < 6) {
            createUserscriptsTable(db)
            seedDefaultUserscripts(db)
            val c = db.rawQuery("SELECT id FROM rewrite_rules WHERE rule_name = ? LIMIT 1", arrayOf("Facebook MBasic Light"))
            val hasMbasic = try { c.moveToFirst() } finally { c.close() }
            if (!hasMbasic) {
                val cv = ContentValues().apply {
                    put("rule_name", "Facebook MBasic Light")
                    put("url_regex", "^https://(www\\.|m\\.)?facebook\\.com/(.*)$")
                    put("replacement_pattern", "https://mbasic.facebook.com/$2")
                    put("custom_user_agent", "Opera/9.80 (Android; Opera Mini/36.2.2254/119.132; U; en) Presto/2.12.423 Version/12.16")
                    put("enabled", 1)
                    put("priority", 25)
                }
                db.insert("rewrite_rules", null, cv)
            }
        }
        if (oldVersion < 7) {
            createForensicsAndFeedsTables(db)
        }
        if (oldVersion < 8) {
            createSiteNotesTable(db)
        }
        if (oldVersion < 9) {
            createCustomRulesAndSnapshotsTables(db)
        }
    }

    private fun seedDefaultRewriteRules(db: SQLiteDatabase) {
        data class RuleSeed(
            val name: String,
            val regex: String,
            val pattern: String,
            val ua: String?,
            val enabled: Int,
            val priority: Int
        )
        val rules = listOf(
            RuleSeed("Google Clean Web (udm=14)", "^https://(www\\.)?google\\.com/search\\?(.*)$", "https://www.google.com/search?udm=14&$2", null, 1, 10),
            RuleSeed("Reddit Old HTML", "^https://(www\\.)?reddit\\.com/(.*)$", "https://old.reddit.com/$2", null, 1, 20),
            RuleSeed("Facebook MBasic Light", "^https://(www\\.|m\\.)?facebook\\.com/(.*)$", "https://mbasic.facebook.com/$2", "Opera/9.80 (Android; Opera Mini/36.2.2254/119.132; U; en) Presto/2.12.423 Version/12.16", 1, 25),
            RuleSeed("Wikipedia Mobile Light", "^https://([a-z-]+)\\.wikipedia\\.org/wiki/(.*)$", "https://$1.m.wikipedia.org/wiki/$2", null, 0, 30)
        )
        for (r in rules) {
            val cv = ContentValues().apply {
                put("rule_name", r.name)
                put("url_regex", r.regex)
                put("replacement_pattern", r.pattern)
                put("custom_user_agent", r.ua)
                put("enabled", r.enabled)
                put("priority", r.priority)
            }
            db.insert("rewrite_rules", null, cv)
        }
    }

    private fun seedDefaultBookmarks(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        val defaults = listOf(
            "Wikipedia" to "https://www.wikipedia.org/",
            "Hacker News" to "https://news.ycombinator.com/",
            "DuckDuckGo HTML" to "https://html.duckduckgo.com/html/",
            "F-Droid" to "https://f-droid.org/",
            "NPR Text" to "https://text.npr.org/"
        )
        for ((title, url) in defaults) {
            val cv = ContentValues().apply {
                put("folder_name", "Root")
                put("title", title)
                put("url", url)
                put("created_at", now)
            }
            db.insertWithOnConflict("bookmarks", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    fun isBookmarked(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val c = readableDatabase.rawQuery(
            "SELECT id FROM bookmarks WHERE url = ? LIMIT 1",
            arrayOf(trimmed)
        )
        return try {
            c.moveToFirst()
        } finally {
            c.close()
        }
    }

    fun addBookmark(title: String, url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("holoweb://") || trimmed.startsWith("about:")) {
            return false
        }
        val cleanTitle = title.trim().ifEmpty { trimmed }
        val cv = ContentValues().apply {
            put("folder_name", "Root")
            put("title", cleanTitle)
            put("url", trimmed)
            put("created_at", System.currentTimeMillis())
        }
        val rowId = writableDatabase.insertWithOnConflict("bookmarks", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        return rowId >= 0
    }

    fun updateBookmark(id: Long, title: String, url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("holoweb://") || trimmed.startsWith("about:")) {
            return false
        }
        val cleanTitle = title.trim().ifEmpty { trimmed }
        val cv = ContentValues().apply {
            put("title", cleanTitle)
            put("url", trimmed)
        }
        return try {
            val count = writableDatabase.update("bookmarks", cv, "id = ?", arrayOf(id.toString()))
            count > 0
        } catch (_: android.database.sqlite.SQLiteConstraintException) {
            false
        }
    }

    fun deleteBookmarkByUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        return writableDatabase.delete("bookmarks", "url = ?", arrayOf(trimmed)) > 0
    }

    fun getBookmark(id: Long): BookmarkEntry? {
        val c = readableDatabase.rawQuery(
            "SELECT id, title, url, created_at FROM bookmarks WHERE id = ?",
            arrayOf(id.toString())
        )
        return try {
            if (c.moveToFirst()) {
                BookmarkEntry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3))
            } else {
                null
            }
        } finally {
            c.close()
        }
    }

    fun deleteBookmark(id: Long) {
        writableDatabase.delete("bookmarks", "id = ?", arrayOf(id.toString()))
    }

    fun getBookmarks(): List<BookmarkEntry> = searchBookmarks("")

    fun searchBookmarks(query: String): List<BookmarkEntry> {
        val list = ArrayList<BookmarkEntry>()
        val trimmed = query.trim()
        val c = if (trimmed.isEmpty()) {
            readableDatabase.rawQuery(
                "SELECT id, title, url, created_at FROM bookmarks ORDER BY created_at DESC",
                null
            )
        } else {
            val like = "%$trimmed%"
            readableDatabase.rawQuery(
                "SELECT id, title, url, created_at FROM bookmarks WHERE title LIKE ? OR url LIKE ? ORDER BY created_at DESC",
                arrayOf(like, like)
            )
        }
        try {
            while (c.moveToNext()) {
                list.add(BookmarkEntry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)))
            }
        } finally {
            c.close()
        }
        return list
    }

    fun recordVisit(title: String, url: String) {
        if (url.startsWith("holoweb://") || url.startsWith("about:")) return
        val now = System.currentTimeMillis()
        val db = writableDatabase
        db.beginTransaction()
        try {
            val c = db.rawQuery("SELECT id, visit_count FROM history WHERE url = ?", arrayOf(url))
            var existingId = -1L
            var count = 0
            try {
                if (c.moveToFirst()) {
                    existingId = c.getLong(0)
                    count = c.getInt(1)
                }
            } finally {
                c.close()
            }
            val cv = ContentValues().apply {
                put("title", title.ifEmpty { url })
                put("url", url)
                put("visit_count", count + 1)
                put("last_visited_at", now)
            }
            if (existingId >= 0L) {
                db.update("history", cv, "id = ?", arrayOf(existingId.toString()))
            } else {
                db.insert("history", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getHistory(limit: Int = 100): List<HistoryEntry> = searchHistory("", limit)

    fun searchHistory(query: String, limit: Int = 100): List<HistoryEntry> {
        val list = ArrayList<HistoryEntry>()
        val trimmed = query.trim()
        val c = if (trimmed.isEmpty()) {
            readableDatabase.rawQuery(
                "SELECT id, title, url, visit_count, last_visited_at FROM history ORDER BY last_visited_at DESC LIMIT ?",
                arrayOf(limit.toString())
            )
        } else {
            val like = "%$trimmed%"
            readableDatabase.rawQuery(
                "SELECT id, title, url, visit_count, last_visited_at FROM history WHERE title LIKE ? OR url LIKE ? ORDER BY last_visited_at DESC LIMIT ?",
                arrayOf(like, like, limit.toString())
            )
        }
        try {
            while (c.moveToNext()) {
                list.add(HistoryEntry(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), c.getLong(4)))
            }
        } finally {
            c.close()
        }
        return list
    }

    fun clearHistory() {
        writableDatabase.delete("history", null, null)
    }

    fun deleteHistoryItem(id: Long) {
        writableDatabase.delete("history", "id = ?", arrayOf(id.toString()))
    }

    fun saveTabs(tabs: List<TabRecord>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("tabs", null, null)
            val now = System.currentTimeMillis()
            for (t in tabs) {
                if (t.isIncognito) continue
                val cv = ContentValues().apply {
                    put("tab_id", t.tabId)
                    put("position_index", t.positionIndex)
                    put("url", t.url)
                    put("title", t.title)
                    put("scroll_x", t.scrollX)
                    put("scroll_y", t.scrollY)
                    put("is_incognito", 0)
                    put("is_reader_mode", if (t.isReaderMode) 1 else 0)
                    put("render_mode", t.renderMode)
                    put("updated_at", now)
                }
                db.insert("tabs", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadSavedTabs(): List<TabRecord> {
        val list = ArrayList<TabRecord>()
        val c = readableDatabase.rawQuery(
            "SELECT tab_id, position_index, url, title, scroll_x, scroll_y, is_incognito, is_reader_mode, render_mode FROM tabs ORDER BY position_index ASC",
            null
        )
        try {
            while (c.moveToNext()) {
                list.add(
                    TabRecord(
                        tabId = c.getString(0),
                        positionIndex = c.getInt(1),
                        url = c.getString(2),
                        title = c.getString(3),
                        scrollX = c.getInt(4),
                        scrollY = c.getInt(5),
                        isIncognito = c.getInt(6) == 1,
                        isReaderMode = c.getInt(7) == 1,
                        renderMode = c.getInt(8)
                    )
                )
            }
        } finally {
            c.close()
        }
        return list
    }

    fun getEnabledRewriteRules(): List<RewriteRule> {
        val list = ArrayList<RewriteRule>()
        val c = readableDatabase.rawQuery(
            "SELECT id, rule_name, url_regex, replacement_pattern, custom_user_agent, enabled, priority FROM rewrite_rules WHERE enabled = 1 ORDER BY priority ASC",
            null
        )
        try {
            while (c.moveToNext()) {
                list.add(
                    RewriteRule(
                        id = c.getLong(0),
                        ruleName = c.getString(1),
                        urlRegex = c.getString(2),
                        replacementPattern = c.getString(3),
                        customUserAgent = c.getString(4),
                        enabled = c.getInt(5) == 1,
                        priority = c.getInt(6)
                    )
                )
            }
        } finally {
            c.close()
        }
        return list
    }

    fun storeCookiesFromHeaders(
        host: String,
        topSite: String,
        setCookieHeaders: List<String>,
        isLockedCheck: ((scopeTopSite: String, host: String, name: String) -> Boolean)? = null
    ) {
        if (setCookieHeaders.isEmpty()) return
        val db = writableDatabase
        for (raw in setCookieHeaders) {
            val segments = raw.split(';')
            if (segments.isEmpty()) continue
            val nv = segments[0].split('=', limit = 2)
            if (nv.size != 2) continue
            val name = nv[0].trim()
            val value = nv[1].trim()
            if (isLockedCheck != null && isLockedCheck(topSite, host, name)) continue
            var path = "/"
            var isSecure = false
            var isHttpOnly = false
            var sameSite = "Lax"
            for (i in 1 until segments.size) {
                val attr = segments[i].trim()
                val lower = attr.lowercase()
                when {
                    lower.startsWith("path=") -> path = attr.substring(5).trim()
                    lower == "secure" -> isSecure = true
                    lower == "httponly" -> isHttpOnly = true
                    lower.startsWith("samesite=") -> sameSite = attr.substring(9).trim()
                }
            }
            val cv = ContentValues().apply {
                put("host_domain", host)
                put("path", path)
                put("name", name)
                put("value", value)
                put("expires_at", 0L)
                put("is_secure", if (isSecure) 1 else 0)
                put("is_http_only", if (isHttpOnly) 1 else 0)
                put("same_site", sameSite)
                put("first_party_top_site", topSite)
            }
            db.insertWithOnConflict("cookies", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    fun upsertCookieValue(host: String, path: String, name: String, value: String, topSite: String) {
        val cv = ContentValues().apply {
            put("host_domain", host)
            put("path", path)
            put("name", name)
            put("value", value)
            put("expires_at", 0L)
            put("is_secure", 0)
            put("is_http_only", 0)
            put("same_site", "Lax")
            put("first_party_top_site", topSite)
        }
        writableDatabase.insertWithOnConflict("cookies", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteCookieEntry(host: String, path: String, name: String, topSite: String): Int {
        return writableDatabase.delete(
            "cookies",
            "host_domain = ? AND path = ? AND name = ? AND first_party_top_site = ?",
            arrayOf(host, path, name, topSite)
        )
    }

    fun getCookiesForHost(
        host: String,
        topSite: String,
        isHttps: Boolean = true,
        requestPath: String = "/"
    ): List<CookieEntry> {
        val list = ArrayList<CookieEntry>()
        val c = readableDatabase.rawQuery(
            "SELECT host_domain, path, name, value, is_secure, is_http_only, same_site, first_party_top_site FROM cookies WHERE host_domain = ? AND first_party_top_site = ?",
            arrayOf(host, topSite)
        )
        try {
            val reqP = if (requestPath.startsWith("/")) requestPath else "/$requestPath"
            while (c.moveToNext()) {
                val cookiePath = c.getString(1) ?: "/"
                val isSecure = c.getInt(4) == 1
                if (isSecure && !isHttps) continue
                val p = if (cookiePath.startsWith("/")) cookiePath else "/$cookiePath"
                if (!reqP.startsWith(p) && p != "/") continue

                list.add(
                    CookieEntry(
                        hostDomain = c.getString(0),
                        path = cookiePath,
                        name = c.getString(2),
                        value = c.getString(3),
                        isSecure = isSecure,
                        isHttpOnly = c.getInt(5) == 1,
                        sameSite = c.getString(6),
                        firstPartyTopSite = c.getString(7)
                    )
                )
            }
        } finally {
            c.close()
        }
        return list
    }

    fun clearCookies() {
        writableDatabase.delete("cookies", null, null)
    }

    fun clearCookiesForHost(host: String): Int {
        val clean = host.trim()
        if (clean.isEmpty()) return 0
        return writableDatabase.delete(
            "cookies",
            "host_domain = ? OR first_party_top_site = ?",
            arrayOf(clean, clean)
        )
    }

    fun deleteHistoryByUrl(url: String): Int {
        val clean = url.trim()
        if (clean.isEmpty()) return 0
        return writableDatabase.delete("history", "url = ?", arrayOf(clean))
    }

    fun insertOfflineArchive(url: String, title: String, filePath: String, byteSize: Long, plainText: String): Long {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("url", url)
            put("title", title)
            put("file_path", filePath)
            put("byte_size", byteSize)
            put("saved_at", System.currentTimeMillis())
        }
        val id = db.insert("offline_archives", null, cv)
        if (id > 0) {
            val fts = ContentValues().apply {
                put("archive_id", id)
                put("title", title)
                put("plain_text", plainText.take(32768))
            }
            db.insert("offline_archives_fts", null, fts)
        }
        return id
    }

    fun deleteOfflineArchive(id: Long) {
        val db = writableDatabase
        db.delete("offline_archives_fts", "archive_id = ?", arrayOf(id.toString()))
        db.delete("offline_archives", "id = ?", arrayOf(id.toString()))
    }

    fun searchOfflineArchives(query: String): List<OfflineArchiveEntry> {
        val list = ArrayList<OfflineArchiveEntry>()
        val sanitized = sanitizeFtsQuery(query)
        val sql = if (sanitized.isEmpty()) {
            "SELECT id, url, title, file_path, byte_size, saved_at FROM offline_archives ORDER BY saved_at DESC LIMIT 50"
        } else {
            "SELECT a.id, a.url, a.title, a.file_path, a.byte_size, a.saved_at " +
                "FROM offline_archives a INNER JOIN offline_archives_fts f ON a.id = f.archive_id " +
                "WHERE offline_archives_fts MATCH ? ORDER BY a.saved_at DESC LIMIT 50"
        }
        val args = if (sanitized.isEmpty()) null else arrayOf(sanitized)
        val c = readableDatabase.rawQuery(sql, args)
        try {
            while (c.moveToNext()) {
                list.add(OfflineArchiveEntry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5)))
            }
        } finally {
            c.close()
        }
        return list
    }

    fun getAllOfflineArchives(limit: Int = 200): List<OfflineArchiveEntry> {
        val list = ArrayList<OfflineArchiveEntry>()
        val c = readableDatabase.rawQuery(
            "SELECT id, url, title, file_path, byte_size, saved_at FROM offline_archives ORDER BY saved_at DESC LIMIT ?",
            arrayOf(limit.toString())
        )
        try {
            while (c.moveToNext()) {
                list.add(OfflineArchiveEntry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5)))
            }
        } finally {
            c.close()
        }
        return list
    }

    fun getOfflineArchiveById(id: Long): OfflineArchiveEntry? {
        val c = readableDatabase.rawQuery(
            "SELECT id, url, title, file_path, byte_size, saved_at FROM offline_archives WHERE id = ? LIMIT 1",
            arrayOf(id.toString())
        )
        return try {
            if (c.moveToFirst()) {
                OfflineArchiveEntry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5))
            } else {
                null
            }
        } finally {
            c.close()
        }
    }

    private fun sanitizeFtsQuery(raw: String): String {
        val tokens = raw.trim()
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() && it != "AND" && it != "OR" && it != "NOT" && it != "NEAR" }
        return tokens.joinToString(" ") { "$it*" }
    }

    fun insertDownload(url: String, filename: String, mimeType: String, totalBytes: Long, status: String = DL_RUNNING): Long {
        val cv = ContentValues().apply {
            put("url", url)
            put("filename", filename)
            put("mime_type", mimeType)
            put("content_uri", "")
            put("file_path", "")
            put("bytes_downloaded", 0L)
            put("total_bytes", totalBytes)
            put("status", status)
            put("error_message", "")
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("downloads", null, cv)
    }

    fun updateDownloadProgress(id: Long, bytesDownloaded: Long, totalBytes: Long) {
        val cv = ContentValues().apply {
            put("bytes_downloaded", bytesDownloaded)
            if (totalBytes >= 0L) put("total_bytes", totalBytes)
        }
        writableDatabase.update("downloads", cv, "id = ?", arrayOf(id.toString()))
    }

    fun updateDownloadPartPath(id: Long, filePath: String) {
        val cv = ContentValues().apply {
            put("file_path", filePath)
        }
        writableDatabase.update("downloads", cv, "id = ?", arrayOf(id.toString()))
    }

    fun pauseDownload(id: Long, bytesDownloaded: Long, totalBytes: Long, filePath: String) {
        val cv = ContentValues().apply {
            put("bytes_downloaded", bytesDownloaded)
            if (totalBytes >= 0L) put("total_bytes", totalBytes)
            if (filePath.isNotEmpty()) put("file_path", filePath)
            put("status", DL_PAUSED)
            put("error_message", "")
        }
        writableDatabase.update("downloads", cv, "id = ?", arrayOf(id.toString()))
    }

    fun resumeDownloadRunning(id: Long) {
        val cv = ContentValues().apply {
            put("status", DL_RUNNING)
            put("error_message", "")
        }
        writableDatabase.update("downloads", cv, "id = ?", arrayOf(id.toString()))
    }

    fun completeDownload(id: Long, contentUri: String, filePath: String, finalBytes: Long) {
        val cv = ContentValues().apply {
            put("content_uri", contentUri)
            put("file_path", filePath)
            put("bytes_downloaded", finalBytes)
            put("total_bytes", finalBytes)
            put("status", DL_COMPLETED)
            put("error_message", "")
        }
        writableDatabase.update("downloads", cv, "id = ?", arrayOf(id.toString()))
    }

    fun failDownload(id: Long, status: String, errorMessage: String) {
        val cv = ContentValues().apply {
            put("status", status)
            put("error_message", errorMessage.take(300))
        }
        writableDatabase.update("downloads", cv, "id = ?", arrayOf(id.toString()))
    }

    fun getDownloads(limit: Int = 100): List<DownloadEntry> {
        val list = ArrayList<DownloadEntry>()
        val c = readableDatabase.rawQuery(
            "SELECT id, url, filename, mime_type, content_uri, file_path, bytes_downloaded, total_bytes, status, error_message, created_at " +
                "FROM downloads ORDER BY created_at DESC LIMIT ?",
            arrayOf(limit.toString())
        )
        try {
            while (c.moveToNext()) {
                list.add(
                    DownloadEntry(
                        id = c.getLong(0),
                        url = c.getString(1),
                        filename = c.getString(2),
                        mimeType = c.getString(3),
                        contentUri = c.getString(4),
                        filePath = c.getString(5),
                        bytesDownloaded = c.getLong(6),
                        totalBytes = c.getLong(7),
                        status = c.getString(8),
                        errorMessage = c.getString(9),
                        createdAt = c.getLong(10)
                    )
                )
            }
        } finally {
            c.close()
        }
        return list
    }

    fun deleteDownload(id: Long) {
        writableDatabase.delete("downloads", "id = ?", arrayOf(id.toString()))
    }

    fun clearFinishedDownloads() {
        writableDatabase.delete(
            "downloads",
            "status != ? AND status != ?",
            arrayOf(DL_RUNNING, DL_PAUSED)
        )
    }

    fun getAllRewriteRules(): List<RewriteRule> {
        val list = ArrayList<RewriteRule>()
        val c = readableDatabase.rawQuery(
            "SELECT id, rule_name, url_regex, replacement_pattern, custom_user_agent, enabled, priority FROM rewrite_rules ORDER BY priority ASC, id ASC",
            null
        )
        try {
            while (c.moveToNext()) {
                list.add(
                    RewriteRule(
                        id = c.getLong(0),
                        ruleName = c.getString(1),
                        urlRegex = c.getString(2),
                        replacementPattern = c.getString(3),
                        customUserAgent = c.getString(4),
                        enabled = c.getInt(5) == 1,
                        priority = c.getInt(6)
                    )
                )
            }
        } finally {
            c.close()
        }
        return list
    }

    fun addRewriteRule(
        ruleName: String,
        urlRegex: String,
        replacementPattern: String,
        customUserAgent: String? = null,
        enabled: Boolean = true,
        priority: Int = 100
    ): Long {
        if (ruleName.isBlank() || urlRegex.isBlank()) return -1L
        val cv = ContentValues().apply {
            put("rule_name", ruleName.trim())
            put("url_regex", urlRegex.trim())
            put("replacement_pattern", replacementPattern.trim())
            put("custom_user_agent", customUserAgent)
            put("enabled", if (enabled) 1 else 0)
            put("priority", priority)
        }
        return writableDatabase.insert("rewrite_rules", null, cv)
    }

    fun setRewriteRuleEnabled(id: Long, enabled: Boolean) {
        val cv = ContentValues().apply { put("enabled", if (enabled) 1 else 0) }
        writableDatabase.update("rewrite_rules", cv, "id = ?", arrayOf(id.toString()))
    }

    fun deleteRewriteRule(id: Long) {
        writableDatabase.delete("rewrite_rules", "id = ?", arrayOf(id.toString()))
    }

    fun getUserscripts(onlyEnabled: Boolean = false): List<UserscriptEntry> {
        val list = ArrayList<UserscriptEntry>()
        val sql = if (onlyEnabled) {
            "SELECT id, name, match_pattern, script_code, enabled, created_at FROM userscripts WHERE enabled = 1 ORDER BY id ASC"
        } else {
            "SELECT id, name, match_pattern, script_code, enabled, created_at FROM userscripts ORDER BY id ASC"
        }
        val c = readableDatabase.rawQuery(sql, null)
        try {
            while (c.moveToNext()) {
                list.add(
                    UserscriptEntry(
                        id = c.getLong(0),
                        name = c.getString(1),
                        matchPattern = c.getString(2),
                        scriptCode = c.getString(3),
                        enabled = c.getInt(4) == 1,
                        createdAt = c.getLong(5)
                    )
                )
            }
        } finally {
            c.close()
        }
        return list
    }

    fun addUserscript(name: String, matchPattern: String, scriptCode: String, enabled: Boolean = true): Long {
        if (name.isBlank() || scriptCode.isBlank()) return -1L
        val cv = ContentValues().apply {
            put("name", name.trim())
            put("match_pattern", matchPattern.trim().ifEmpty { "*://*/*" })
            put("script_code", scriptCode)
            put("enabled", if (enabled) 1 else 0)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("userscripts", null, cv)
    }

    fun updateUserscript(id: Long, name: String, matchPattern: String, scriptCode: String, enabled: Boolean): Boolean {
        if (name.isBlank() || scriptCode.isBlank()) return false
        val cv = ContentValues().apply {
            put("name", name.trim())
            put("match_pattern", matchPattern.trim().ifEmpty { "*://*/*" })
            put("script_code", scriptCode)
            put("enabled", if (enabled) 1 else 0)
        }
        return writableDatabase.update("userscripts", cv, "id = ?", arrayOf(id.toString())) > 0
    }

    fun setUserscriptEnabled(id: Long, enabled: Boolean) {
        val cv = ContentValues().apply { put("enabled", if (enabled) 1 else 0) }
        writableDatabase.update("userscripts", cv, "id = ?", arrayOf(id.toString()))
    }

    fun deleteUserscript(id: Long) {
        writableDatabase.delete("userscripts", "id = ?", arrayOf(id.toString()))
    }

    fun findLatestOfflineArchiveByUrl(url: String): OfflineArchiveEntry? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val c = readableDatabase.rawQuery(
            "SELECT id, url, title, file_path, byte_size, saved_at FROM offline_archives WHERE url = ? ORDER BY saved_at DESC LIMIT 1",
            arrayOf(trimmed)
        )
        return try {
            if (c.moveToFirst()) {
                OfflineArchiveEntry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5))
            } else {
                null
            }
        } finally {
            c.close()
        }
    }

    // ---- TOFU Certificate Pinning ----

    fun getTofuPin(host: String): TofuPinEntry? {
        val clean = host.trim().lowercase()
        if (clean.isEmpty()) return null
        val c = readableDatabase.rawQuery(
            "SELECT host, spki_sha256, cert_sha256, subject, first_seen_at, last_seen_at FROM tofu_pins WHERE host = ? LIMIT 1",
            arrayOf(clean)
        )
        return try {
            if (c.moveToFirst()) {
                TofuPinEntry(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5))
            } else {
                null
            }
        } finally {
            c.close()
        }
    }

    fun getAllTofuPins(): List<TofuPinEntry> {
        val list = ArrayList<TofuPinEntry>()
        val c = readableDatabase.rawQuery(
            "SELECT host, spki_sha256, cert_sha256, subject, first_seen_at, last_seen_at FROM tofu_pins ORDER BY last_seen_at DESC",
            null
        )
        try {
            while (c.moveToNext()) {
                list.add(TofuPinEntry(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4), c.getLong(5)))
            }
        } finally {
            c.close()
        }
        return list
    }

    fun getAllTofuSpkiMap(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val c = readableDatabase.rawQuery("SELECT host, spki_sha256 FROM tofu_pins", null)
        try {
            while (c.moveToNext()) {
                out[c.getString(0)] = c.getString(1)
            }
        } finally {
            c.close()
        }
        return out
    }

    fun upsertTofuPin(host: String, spkiSha256: String, certSha256: String, subject: String) {
        val clean = host.trim().lowercase()
        if (clean.isEmpty() || spkiSha256.isBlank()) return
        val existing = getTofuPin(clean)
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("host", clean)
            put("spki_sha256", spkiSha256)
            put("cert_sha256", certSha256)
            put("subject", subject.take(240))
            put("first_seen_at", existing?.firstSeenAt ?: now)
            put("last_seen_at", now)
        }
        writableDatabase.insertWithOnConflict("tofu_pins", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteTofuPin(host: String) {
        writableDatabase.delete("tofu_pins", "host = ?", arrayOf(host.trim().lowercase()))
    }

    fun clearAllTofuPins() {
        writableDatabase.delete("tofu_pins", null, null)
    }

    // ---- Custom HTTP Header Rules ----

    fun getHeaderRules(onlyEnabled: Boolean = false): List<HeaderRuleEntry> {
        val list = ArrayList<HeaderRuleEntry>()
        val sql = if (onlyEnabled) {
            "SELECT id, host_pattern, header_name, header_value, enabled, created_at FROM header_rules WHERE enabled = 1 ORDER BY id ASC"
        } else {
            "SELECT id, host_pattern, header_name, header_value, enabled, created_at FROM header_rules ORDER BY id ASC"
        }
        val c = readableDatabase.rawQuery(sql, null)
        try {
            while (c.moveToNext()) {
                list.add(HeaderRuleEntry(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4) == 1, c.getLong(5)))
            }
        } finally {
            c.close()
        }
        return list
    }

    fun getMatchingHeadersForHost(host: String): Map<String, String> {
        val cleanHost = host.trim().lowercase()
        val out = LinkedHashMap<String, String>()
        for (r in getHeaderRules(onlyEnabled = true)) {
            val pat = r.hostPattern.trim().lowercase()
            val matches = pat == "*" || pat == cleanHost ||
                (pat.startsWith("*.") && (cleanHost == pat.substring(2) || cleanHost.endsWith("." + pat.substring(2))))
            if (matches) {
                out[r.headerName.trim()] = r.headerValue
            }
        }
        return out
    }

    fun addHeaderRule(hostPattern: String, headerName: String, headerValue: String, enabled: Boolean = true): Long {
        val cleanName = headerName.replace(Regex("[\\r\\n:]"), "").trim()
        val cleanVal = headerValue.replace(Regex("[\\r\\n]"), "").trim()
        if (cleanName.isEmpty()) return -1L
        val cv = ContentValues().apply {
            put("host_pattern", hostPattern.trim().ifEmpty { "*" })
            put("header_name", cleanName)
            put("header_value", cleanVal)
            put("enabled", if (enabled) 1 else 0)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("header_rules", null, cv)
    }

    fun setHeaderRuleEnabled(id: Long, enabled: Boolean) {
        val cv = ContentValues().apply { put("enabled", if (enabled) 1 else 0) }
        writableDatabase.update("header_rules", cv, "id = ?", arrayOf(id.toString()))
    }

    fun deleteHeaderRule(id: Long) {
        writableDatabase.delete("header_rules", "id = ?", arrayOf(id.toString()))
    }

    // ---- Custom Local DNS Overrides ----

    fun getDnsOverrides(onlyEnabled: Boolean = false): List<DnsOverrideEntry> {
        val list = ArrayList<DnsOverrideEntry>()
        val sql = if (onlyEnabled) {
            "SELECT host, ip_address, enabled, created_at FROM dns_overrides WHERE enabled = 1 ORDER BY host ASC"
        } else {
            "SELECT host, ip_address, enabled, created_at FROM dns_overrides ORDER BY host ASC"
        }
        val c = readableDatabase.rawQuery(sql, null)
        try {
            while (c.moveToNext()) {
                list.add(DnsOverrideEntry(c.getString(0), c.getString(1), c.getInt(2) == 1, c.getLong(3)))
            }
        } finally {
            c.close()
        }
        return list
    }

    fun getEnabledDnsOverrideMap(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (d in getDnsOverrides(onlyEnabled = true)) {
            out[d.host.lowercase()] = d.ipAddress
        }
        return out
    }

    fun upsertDnsOverride(host: String, ipAddress: String, enabled: Boolean = true) {
        val h = host.trim().lowercase()
        val ip = ipAddress.trim()
        if (h.isEmpty() || ip.isEmpty()) return
        val cv = ContentValues().apply {
            put("host", h)
            put("ip_address", ip)
            put("enabled", if (enabled) 1 else 0)
            put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("dns_overrides", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteDnsOverride(host: String) {
        writableDatabase.delete("dns_overrides", "host = ?", arrayOf(host.trim().lowercase()))
    }

    // ---- RSS / Atom Subscriptions ----

    fun getRssFeeds(): List<RssFeedEntry> {
        val list = ArrayList<RssFeedEntry>()
        val c = readableDatabase.rawQuery("SELECT id, title, url, added_at FROM rss_feeds ORDER BY added_at DESC", null)
        try {
            while (c.moveToNext()) {
                list.add(RssFeedEntry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)))
            }
        } finally {
            c.close()
        }
        return list
    }

    fun addRssFeed(title: String, url: String): Long {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return -1L
        val cv = ContentValues().apply {
            put("title", title.trim().ifEmpty { cleanUrl })
            put("url", cleanUrl)
            put("added_at", System.currentTimeMillis())
        }
        return writableDatabase.insertWithOnConflict("rss_feeds", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteRssFeed(id: Long) {
        writableDatabase.delete("rss_feeds", "id = ?", arrayOf(id.toString()))
    }

    // ---- Per-Site Scratchpad Notes ----

    fun getSiteNote(host: String): SiteNoteEntry? {
        val clean = host.trim().lowercase()
        if (clean.isEmpty()) return null
        val c = readableDatabase.rawQuery(
            "SELECT host, note_text, updated_at FROM site_notes WHERE host = ? LIMIT 1",
            arrayOf(clean)
        )
        return try {
            if (c.moveToFirst()) {
                SiteNoteEntry(c.getString(0), c.getString(1), c.getLong(2))
            } else {
                null
            }
        } finally {
            c.close()
        }
    }

    fun upsertSiteNote(host: String, noteText: String) {
        val clean = host.trim().lowercase()
        if (clean.isEmpty()) return
        if (noteText.isBlank()) {
            deleteSiteNote(clean)
            return
        }
        val cv = ContentValues().apply {
            put("host", clean)
            put("note_text", noteText)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("site_notes", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteSiteNote(host: String) {
        val clean = host.trim().lowercase()
        if (clean.isEmpty()) return
        writableDatabase.delete("site_notes", "host = ?", arrayOf(clean))
    }

    fun getAllSiteNotes(): List<SiteNoteEntry> {
        val list = ArrayList<SiteNoteEntry>()
        val c = readableDatabase.rawQuery(
            "SELECT host, note_text, updated_at FROM site_notes ORDER BY updated_at DESC",
            null
        )
        try {
            while (c.moveToNext()) {
                list.add(SiteNoteEntry(c.getString(0), c.getString(1), c.getLong(2)))
            }
        } finally {
            c.close()
        }
        return list
    }

    // ---- Custom Radix Block Rules (URL / CSS) ----

    fun addCustomBlockRule(
        hostPattern: String,
        ruleType: String,
        pattern: String,
        enabled: Boolean = true
    ): Long {
        val cleanPat = pattern.trim()
        if (cleanPat.isEmpty()) return -1L
        val cleanHost = hostPattern.trim().lowercase().ifEmpty { "*" }
        val cleanType = if (ruleType.equals("css", ignoreCase = true)) "css" else "url"
        val cv = ContentValues().apply {
            put("host_pattern", cleanHost)
            put("rule_type", cleanType)
            put("pattern", cleanPat)
            put("enabled", if (enabled) 1 else 0)
            put("created_at", System.currentTimeMillis())
        }
        return writableDatabase.insert("custom_block_rules", null, cv)
    }

    fun getCustomBlockRules(onlyEnabled: Boolean = false): List<CustomBlockRuleEntry> {
        val list = ArrayList<CustomBlockRuleEntry>()
        val sql = if (onlyEnabled) {
            "SELECT id, host_pattern, rule_type, pattern, enabled, created_at FROM custom_block_rules WHERE enabled = 1 ORDER BY id DESC"
        } else {
            "SELECT id, host_pattern, rule_type, pattern, enabled, created_at FROM custom_block_rules ORDER BY id DESC"
        }
        val c = readableDatabase.rawQuery(sql, null)
        try {
            while (c.moveToNext()) {
                list.add(
                    CustomBlockRuleEntry(
                        id = c.getLong(0),
                        hostPattern = c.getString(1),
                        ruleType = c.getString(2),
                        pattern = c.getString(3),
                        enabled = c.getInt(4) == 1,
                        createdAt = c.getLong(5)
                    )
                )
            }
        } finally {
            c.close()
        }
        return list
    }

    fun getMatchingCssBlockRules(host: String): List<String> {
        val cleanHost = host.trim().lowercase()
        val selectors = ArrayList<String>()
        for (rule in getCustomBlockRules(onlyEnabled = true)) {
            if (rule.ruleType != "css") continue
            val pat = rule.hostPattern.trim().lowercase()
            val matches = pat == "*" || pat == cleanHost ||
                (pat.startsWith("*.") && (cleanHost == pat.substring(2) || cleanHost.endsWith("." + pat.substring(2)))) ||
                cleanHost.endsWith(".$pat")
            if (matches) {
                selectors.add(rule.pattern)
            }
        }
        return selectors
    }

    fun getEnabledUrlBlockDomains(): List<String> {
        return getCustomBlockRules(onlyEnabled = true)
            .filter { it.ruleType == "url" }
            .map { it.pattern }
    }

    fun setCustomBlockRuleEnabled(id: Long, enabled: Boolean) {
        val cv = ContentValues().apply { put("enabled", if (enabled) 1 else 0) }
        writableDatabase.update("custom_block_rules", cv, "id = ?", arrayOf(id.toString()))
    }

    fun deleteCustomBlockRule(id: Long) {
        writableDatabase.delete("custom_block_rules", "id = ?", arrayOf(id.toString()))
    }

    // ---- Workspace Tab Session Snapshots ----

    fun saveTabSnapshot(name: String, tabsJson: String, tabCount: Int): Long {
        val cleanName = name.trim()
        if (cleanName.isEmpty() || tabsJson.isBlank()) return -1L
        val now = System.currentTimeMillis()
        val cursor = readableDatabase.rawQuery(
            "SELECT id, created_at FROM tab_snapshots WHERE name = ? LIMIT 1",
            arrayOf(cleanName)
        )
        val existingId = try {
            if (cursor.moveToFirst()) cursor.getLong(0) to cursor.getLong(1) else null
        } finally {
            cursor.close()
        }
        val cv = ContentValues().apply {
            put("name", cleanName)
            put("tabs_json", tabsJson)
            put("tab_count", tabCount)
            put("created_at", existingId?.second ?: now)
            put("updated_at", now)
        }
        return if (existingId != null) {
            writableDatabase.update("tab_snapshots", cv, "id = ?", arrayOf(existingId.first.toString()))
            existingId.first
        } else {
            writableDatabase.insert("tab_snapshots", null, cv)
        }
    }

    fun getTabSnapshots(): List<TabSnapshotEntry> {
        val list = ArrayList<TabSnapshotEntry>()
        val c = readableDatabase.rawQuery(
            "SELECT id, name, tabs_json, tab_count, created_at, updated_at FROM tab_snapshots ORDER BY updated_at DESC",
            null
        )
        try {
            while (c.moveToNext()) {
                list.add(
                    TabSnapshotEntry(
                        id = c.getLong(0),
                        name = c.getString(1),
                        tabsJson = c.getString(2),
                        tabCount = c.getInt(3),
                        createdAt = c.getLong(4),
                        updatedAt = c.getLong(5)
                    )
                )
            }
        } finally {
            c.close()
        }
        return list
    }

    fun deleteTabSnapshot(id: Long) {
        writableDatabase.delete("tab_snapshots", "id = ?", arrayOf(id.toString()))
    }
}
