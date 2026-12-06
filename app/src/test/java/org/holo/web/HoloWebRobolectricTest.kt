/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.holo.web.engine.CssEngine
import org.holo.web.engine.HoloRenderSurfaceView
import org.holo.web.engine.HtmlParser
import org.holo.web.i18n.LocaleManager
import org.holo.web.storage.HoloDatabaseHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HoloWebRobolectricTest {

    @Test
    fun `app name and 16 languages auto-configure from system locale or fallback to en`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("HoloWeb", context.getString(R.string.app_name))
        assertEquals(16, LocaleManager.SUPPORTED_LANGUAGES.size)
        assertTrue(LocaleManager.isAutoMode(context))

        // Supported device locales resolve directly
        assertEquals("az", LocaleManager.resolveFromSystemLocale(Locale("az", "AZ")))
        assertEquals("tr", LocaleManager.resolveFromSystemLocale(Locale("tr", "TR")))
        assertEquals("zh-CN", LocaleManager.resolveFromSystemLocale(Locale.SIMPLIFIED_CHINESE))
        assertEquals("ar", LocaleManager.resolveFromSystemLocale(Locale("ar", "EG")))

        // Unsupported device locales fall back automatically to English
        assertEquals("en", LocaleManager.resolveFromSystemLocale(Locale("fi", "FI")))
        assertEquals("en", LocaleManager.resolveFromSystemLocale(Locale("sw", "KE")))

        assertTrue(LocaleManager.isRtl("ar"))
        assertTrue(LocaleManager.isRtl("fa"))
    }

    @Test
    fun `sqlite databases initialize bookmarks and rewrite rules`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val mainDb = HoloDatabaseHelper(context)
        val bookmarks = mainDb.getBookmarks()
        assertTrue(bookmarks.isNotEmpty())
        assertTrue(bookmarks.any { it.title == "Wikipedia" && it.url == "https://www.wikipedia.org/" })
        assertFalse(bookmarks.any { it.title == "Wikipedia (AZ)" || it.url.contains("az.m.wikipedia.org") })
        assertTrue(mainDb.getEnabledRewriteRules().isNotEmpty())
    }

    @Test
    fun `css engine ignores nested media blocks keeps noscript visible and lifts dark text`() {
        val css = CssEngine("@media print { .nav { color: red; } body { display: none; } } p { color: #202124; }")
        val bodyNode = HtmlParser.ElementNode("body")
        val bodyStyle = css.compute(bodyNode, darkTheme = true)
        assertFalse(bodyStyle.displayNone)

        val noscriptStyle = css.compute(HtmlParser.ElementNode("noscript"), darkTheme = true)
        assertFalse(noscriptStyle.displayNone)

        val pStyle = css.compute(HtmlParser.ElementNode("p"), darkTheme = true)
        val pColor = pStyle.textColor!!
        assertTrue(android.graphics.Color.red(pColor) > 180)
    }

    @Test
    fun `render surface renders google js shell fallback and html pages cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val surface = HoloRenderSurfaceView(context, 2 * 1024 * 1024)
        surface.layout(0, 0, 1080, 1920)

        val parser = HtmlParser()
        val googleJsShell = """
            <html><head><title>Google Search</title>
            <style>@media (max-width:600px){ body{display:none} }</style></head>
            <body>
            <script>window.location='/httpservice/retry/enablejs';</script>
            <noscript><meta http-equiv="refresh" content="0;url=/httpservice/retry/enablejs">
            <div>Please click <a href="/httpservice/retry/enablejs">here</a></div></noscript>
            </body></html>
        """.trimIndent()
        val doc = parser.parse(googleJsShell, "https://www.google.com/search?udm=14&q=android")
        surface.renderDocument(doc, "https://www.google.com/search?udm=14&q=android", 0)
        assertTrue(surface.getDrawItemCount() >= 4)
    }

    @Test
    fun `downloads table crud and history recordVisit work on legacy sqlite`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = HoloDatabaseHelper(context)

        db.recordVisit("F-Droid", "https://f-droid.org/")
        db.recordVisit("F-Droid Store", "https://f-droid.org/")
        val hist = db.getHistory(10).first { it.url == "https://f-droid.org/" }
        assertEquals("F-Droid Store", hist.title)
        assertEquals(2, hist.visitCount)

        val id = db.insertDownload(
            "https://f-droid.org/F-Droid.apk",
            "F-Droid.apk",
            "application/vnd.android.package-archive",
            10_485_760L
        )
        assertTrue(id > 0L)
        db.updateDownloadProgress(id, 5_242_880L, 10_485_760L)
        db.completeDownload(id, "content://org.holo.web.files/downloads/F-Droid.apk", "/tmp/F-Droid.apk", 10_485_760L)

        val dls = db.getDownloads()
        assertEquals(1, dls.size)
        assertEquals("F-Droid.apk", dls.first().filename)
        assertEquals(HoloDatabaseHelper.DL_COMPLETED, dls.first().status)
        assertEquals(10_485_760L, dls.first().bytesDownloaded)

        db.clearFinishedDownloads()
        assertTrue(db.getDownloads().isEmpty())
    }

    @Test
    fun `render surface findInPage locates and cycles matches`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val surface = HoloRenderSurfaceView(context, 2 * 1024 * 1024)
        surface.layout(0, 0, 1080, 1920)

        val doc = HtmlParser().parse(
            "<html><body><h1>HoloWeb Browser</h1><p>Open source browser for Android</p><p>Another paragraph</p></body></html>",
            "holoweb://home"
        )
        surface.renderDocument(doc, "holoweb://home", 0)
        val (first, total) = surface.findInPage("browser")
        assertEquals(1, first)
        assertEquals(2, total)
        val (second, total2) = surface.findNext(true)
        assertEquals(2, second)
        assertEquals(2, total2)
        surface.clearFindInPage()
    }

    @Test
    fun `custom holo drawables and text zoom render safely without unicode dependency`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dp = context.resources.displayMetrics.density

        val chevron = org.holo.web.ui.HoloChevronDrawable(
            org.holo.web.ui.ChevronDirection.LEFT,
            dp,
            org.holo.web.ui.HoloColors.HOLO_BLUE,
            org.holo.web.ui.HoloColors.textDisabled(true)
        )
        chevron.setBounds(0, 0, 100, 100)
        val bmp = android.graphics.Bitmap.createBitmap(100, 100, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        chevron.draw(canvas)

        val lock = org.holo.web.ui.HoloLockBadgeDrawable(dp)
        lock.setBounds(0, 0, 100, 100)
        lock.setLevel(org.holo.web.ui.HoloLockBadgeDrawable.SecurityLevel.SECURE)
        lock.draw(canvas)
        lock.setLevel(org.holo.web.ui.HoloLockBadgeDrawable.SecurityLevel.WARNING)
        lock.draw(canvas)
        lock.setLevel(org.holo.web.ui.HoloLockBadgeDrawable.SecurityLevel.NEUTRAL)
        lock.draw(canvas)

        val reloadStop = org.holo.web.ui.HoloReloadStopDrawable(dp, org.holo.web.ui.HoloColors.HOLO_BLUE)
        reloadStop.setBounds(0, 0, 100, 100)
        reloadStop.setLoading(false)
        reloadStop.draw(canvas)
        reloadStop.setLoading(true)
        reloadStop.draw(canvas)

        val overflow = org.holo.web.ui.HoloOverflowMenuDrawable(dp, org.holo.web.ui.HoloColors.HOLO_BLUE)
        overflow.setBounds(0, 0, 100, 100)
        overflow.draw(canvas)

        val badge = org.holo.web.ui.HoloBadgeDrawable("APK", 0x3399CC00.toInt(), org.holo.web.ui.HoloColors.HOLO_GREEN, dp)
        badge.setBounds(0, 0, 80, 40)
        badge.draw(canvas)

        val progress = org.holo.web.ui.HoloProgressBarDrawable(dp, 50, org.holo.web.ui.HoloColors.HOLO_BLUE)
        progress.setBounds(0, 0, 200, 10)
        progress.draw(canvas)

        val surface = HoloRenderSurfaceView(context, 2 * 1024 * 1024)
        surface.layout(0, 0, 1080, 1920)
        val doc = HtmlParser().parse("<html><body><h1>Test Page</h1><p>Zoomable paragraph</p></body></html>", "https://example.org")
        surface.renderDocument(doc, "https://example.org", 0)
        surface.setTextZoom(1.5f)
        assertEquals(1.5f, surface.getTextZoom(), 0.01f)

        chevron.setBounds(0, 0, 100, 100)
        val upChevron = org.holo.web.ui.HoloChevronDrawable(
            org.holo.web.ui.ChevronDirection.UP, dp, org.holo.web.ui.HoloColors.HOLO_BLUE, org.holo.web.ui.HoloColors.textDisabled(true)
        )
        upChevron.setBounds(0, 0, 100, 100)
        upChevron.draw(canvas)
        val downChevron = org.holo.web.ui.HoloChevronDrawable(
            org.holo.web.ui.ChevronDirection.DOWN, dp, org.holo.web.ui.HoloColors.HOLO_BLUE, org.holo.web.ui.HoloColors.textDisabled(true)
        )
        downChevron.setBounds(0, 0, 100, 100)
        downChevron.draw(canvas)
    }

    @Test
    fun `wikipedia inline hlist items never overlap horizontally or vertically`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val surface = HoloRenderSurfaceView(context, 2 * 1024 * 1024)
        // Narrow 320px low-res Android 4.x viewport
        surface.layout(0, 0, 320, 480)

        val wikiHtml = """
            <html><head><style>.hlist li { display: inline; }</style></head>
            <body>
              <h2>1,000,000+ articles</h2>
              <div class="hlist">
                <ul>
                  <li><a href="https://ar.wikipedia.org/">العربية</a></li>
                  <li><a href="https://de.wikipedia.org/">Deutsch</a></li>
                  <li><a href="https://en.wikipedia.org/">English</a></li>
                  <li><a href="https://es.wikipedia.org/">Español</a></li>
                  <li><a href="https://fr.wikipedia.org/">Français</a></li>
                  <li><a href="https://ceb.wikipedia.org/">Sinugboanong Binisaya</a></li>
                </ul>
              </div>
              <h2>100,000+ articles</h2>
              <ul>
                <li><a href="https://tr.wikipedia.org/">Türkçe</a></li>
                <li><a href="https://az.wikipedia.org/">Azərbaycanca</a></li>
              </ul>
            </body></html>
        """.trimIndent()

        val doc = HtmlParser().parse(wikiHtml, "https://www.wikipedia.org/")
        surface.renderDocument(doc, "https://www.wikipedia.org/", 0)

        val textRuns = surface.getDrawItems().filterIsInstance<HoloRenderSurfaceView.DrawItem.TextRunItem>()
        assertTrue(textRuns.size >= 8)

        // Verify no two distinct text runs occupy overlapping vertical AND horizontal boxes
        val measurePaint = android.graphics.Paint()
        for (i in 0 until textRuns.size) {
            val a = textRuns[i]
            measurePaint.textSize = a.textSizePx
            measurePaint.typeface = a.typeface
            val aRight = a.x + measurePaint.measureText(a.text)
            for (j in i + 1 until textRuns.size) {
                val b = textRuns[j]
                measurePaint.textSize = b.textSizePx
                measurePaint.typeface = b.typeface
                val bRight = b.x + measurePaint.measureText(b.text)
                val verticalOverlap = a.top < b.bottom && b.top < a.bottom
                val horizontalOverlap = a.x < bRight && b.x < aRight
                assertFalse(
                    "Text runs '${a.text}' [${a.x}..$aRight, y=${a.top}..${a.bottom}] and '${b.text}' [${b.x}..$bRight, y=${b.top}..${b.bottom}] overlap!",
                    verticalOverlap && horizontalOverlap
                )
            }
        }
        // Also verify block <ul> outside .hlist still gets '▪' bullets on separate lines
        val trRun = textRuns.first { it.text.contains("Türkçe") }
        val azRun = textRuns.first { it.text.contains("Azərbaycanca") }
        assertTrue("Block list items outside .hlist must be on different Y lines", azRun.top >= trRun.bottom)
    }

    @Test
    fun `cookies clearing mht roundtrip and fts3 special queries behave safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = HoloDatabaseHelper(context)

        db.storeCookiesFromHeaders("example.org", "example.org", listOf("sid=abc123; Secure; HttpOnly; SameSite=Lax"))
        assertEquals(1, db.getCookiesForHost("example.org", "example.org").size)
        db.clearCookies()
        assertTrue(db.getCookiesForHost("example.org", "example.org").isEmpty())

        val html = "<html><body><h1>Offline Test</h1><p>Archive body text</p></body></html>"
        val file = org.holo.web.storage.MhtArchiver.saveAsMht(
            context, db, "https://example.org/page", "Offline Test", html, "Offline Test Archive body text"
        )
        assertTrue(file.exists())
        val extracted = org.holo.web.storage.MhtArchiver.extractHtmlFromMht(file)
        assertEquals(html, extracted)

        // Special punctuation and FTS operators in query must never throw SQLiteException and should still match
        val results = db.searchOfflineArchives("Offline-Test (Arch) AND \"bod\"")
        assertTrue(results.isNotEmpty())
        db.deleteOfflineArchive(results.first().id)
        file.delete()
    }

    @Test
    fun `holo star drawable and holo dialog helper render safely across states`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dp = context.resources.displayMetrics.density
        val bmp = android.graphics.Bitmap.createBitmap(100, 100, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)

        val star = org.holo.web.ui.HoloStarDrawable(
            dp,
            outlineColor = org.holo.web.ui.HoloColors.HOLO_BLUE,
            filledColor = org.holo.web.ui.HoloColors.HOLO_ORANGE
        )
        star.setBounds(0, 0, 96, 96)
        assertFalse(star.isStarred())
        star.draw(canvas)

        star.setStarred(true)
        assertTrue(star.isStarred())
        star.draw(canvas)

        // HoloDialogHelper constructs themed builders without throwing on modern or legacy APIs
        assertTrue(org.holo.web.ui.HoloDialogHelper.builder(context, darkTheme = true) != null)
        assertTrue(org.holo.web.ui.HoloDialogHelper.builder(context, darkTheme = false) != null)
    }

    @Test
    @Config(qualifiers = "w320dp-h480dp-mdpi")
    fun `browser settings and about activities launch cleanly on 320dp screen`() {
        val browserCtrl = org.robolectric.Robolectric.buildActivity(org.holo.web.ui.BrowserActivity::class.java).setup()
        val browser = browserCtrl.get()
        assertFalse(browser.isFinishing)

        val root = browser.findViewById<android.view.View>(android.R.id.content)
        val starViews = ArrayList<android.view.View>()
        root.findViewsWithText(starViews, browser.getString(R.string.bookmark_toggle_desc), android.view.View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        assertTrue("Bookmark toggle star must be visible on 320dp toolbar", starViews.any { it.visibility == android.view.View.VISIBLE })

        val settings = org.robolectric.Robolectric.buildActivity(org.holo.web.ui.SettingsActivity::class.java).setup().get()
        assertFalse(settings.isFinishing)

        val about = org.robolectric.Robolectric.buildActivity(org.holo.web.ui.AboutActivity::class.java).setup().get()
        assertFalse(about.isFinishing)
        val aboutRoot = about.findViewById<android.view.View>(android.R.id.content)
        val authorViews = ArrayList<android.view.View>()
        aboutRoot.findViewsWithText(authorViews, "Revan Manaflı", android.view.View.FIND_VIEWS_WITH_TEXT)
        assertTrue("AboutActivity must display Revan Manaflı attribution", authorViews.isNotEmpty())
    }

    @Test
    @Config(qualifiers = "w240dp-h320dp-ldpi")
    fun `browser popup menu and toolbar adapt cleanly on 240dp ldpi screen`() {
        val browser = org.robolectric.Robolectric.buildActivity(org.holo.web.ui.BrowserActivity::class.java).setup().get()
        val content = browser.findViewById<android.widget.FrameLayout>(android.R.id.content)
        val wSpec = android.view.View.MeasureSpec.makeMeasureSpec(180, android.view.View.MeasureSpec.EXACTLY)
        val hSpec = android.view.View.MeasureSpec.makeMeasureSpec(240, android.view.View.MeasureSpec.EXACTLY)
        content.measure(wSpec, hSpec)
        content.layout(0, 0, 180, 240)
        assertFalse(browser.isFinishing)

        val popup = org.holo.web.ui.HoloPopupMenu.show(
            browser,
            content,
            darkTheme = true,
            langTag = "en",
            items = listOf(org.holo.web.ui.HoloPopupMenu.MenuItem(1, "Settings"))
        ) {}
        assertTrue(popup.width <= 180)
        popup.dismiss()
    }

    @Test
    fun `bookmark database supports full CRUD search collision handling and per-host cookies`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = HoloDatabaseHelper(context)

        // Invalid and internal URLs are rejected
        assertFalse(db.addBookmark("", ""))
        assertFalse(db.addBookmark("   ", "   "))
        assertFalse(db.addBookmark("Home", "holoweb://home"))
        assertFalse(db.addBookmark("Bookmarks", "holoweb://bookmarks"))
        assertFalse(db.addBookmark("About", "about:blank"))

        val testUrl = "https://example.com/articles/tls13"
        val otherUrl = "https://example.com/articles/http3"
        assertFalse(db.isBookmarked(testUrl))

        assertTrue(db.addBookmark("TLS 1.3 Overview", testUrl))
        assertTrue(db.addBookmark("HTTP/3 Guide", otherUrl))
        assertTrue(db.isBookmarked(testUrl))

        val matched = db.searchBookmarks("TLS 1.3")
        assertTrue(matched.any { it.url == testUrl })

        val entry = db.getBookmarks().firstOrNull { it.url == testUrl }
        assertTrue("Bookmark entry must exist", entry != null)
        assertEquals("TLS 1.3 Overview", entry!!.title)

        // Duplicate URL collision on update must return false gracefully instead of throwing
        assertFalse(db.updateBookmark(entry.id, "Collision", otherUrl))

        // Valid update
        val updatedUrl = "https://example.com/articles/tls13-v2"
        assertTrue(db.updateBookmark(entry.id, "TLS 1.3 Guide V2", updatedUrl))
        assertTrue(db.isBookmarked(updatedUrl))
        assertFalse(db.isBookmarked(testUrl))

        // Rejection on invalid update
        assertFalse(db.updateBookmark(entry.id, "Invalid", "holoweb://vault"))

        // Delete by URL and by ID
        assertTrue(db.deleteBookmarkByUrl(updatedUrl))
        assertFalse(db.isBookmarked(updatedUrl))
        val otherEntry = db.getBookmarks().first { it.url == otherUrl }
        db.deleteBookmark(otherEntry.id)
        assertFalse(db.isBookmarked(otherUrl))

        // History search + per-host cookie clearing
        db.recordVisit("Wikipedia", "https://www.wikipedia.org/")
        assertTrue(db.searchHistory("wikipedia").any { it.url == "https://www.wikipedia.org/" })
        db.storeCookiesFromHeaders("alpha.example", "alpha.example", listOf("a=1; Secure"))
        db.storeCookiesFromHeaders("beta.example", "beta.example", listOf("b=2; Secure"))
        db.clearCookiesForHost("alpha.example")
        assertTrue(db.getCookiesForHost("alpha.example", "alpha.example").isEmpty())
        assertEquals(1, db.getCookiesForHost("beta.example", "beta.example").size)
        db.clearCookies()
    }

    @Test
    fun `about screen programmatically reads project metadata version Altair and builds copy summary`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val screen = org.holo.web.ui.AboutScreen(context)
        val meta = screen.readAppMetadata()

        assertEquals("HoloWeb", meta.appName)
        assertEquals("1.0", meta.versionName)
        assertEquals("Altair", meta.versionCodename)
        assertEquals("org.holo.web", meta.packageName)
        assertTrue(meta.licenseName.contains("GPL"))

        val summary = screen.buildBuildInfoSummary(meta)
        assertTrue(summary.contains("1.0"))
        assertTrue(summary.contains("Altair"))
        assertTrue(summary.contains("Revan Manaflı"))
        assertFalse(summary.contains("FOSSbot", ignoreCase = true))

        val view = screen.buildView {}
        val found = ArrayList<android.view.View>()
        view.findViewsWithText(found, "Altair", android.view.View.FIND_VIEWS_WITH_TEXT)
        assertTrue("AboutScreen must display Altair version codename", found.isNotEmpty())
    }

    @Test
    fun `render surface handles inline base64 data images and detaches safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val surface = HoloRenderSurfaceView(context, 2 * 1024 * 1024)
        surface.layout(0, 0, 800, 1200)

        // Minimal 1x1 red PNG as base64 data URI
        val pngBase64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        val doc = HtmlParser().parse(
            "<html><body><h1>Logo</h1><img src=\"data:image/png;base64,$pngBase64\" alt=\"Pixel\"/></body></html>",
            "https://example.org/"
        )
        surface.renderDocument(doc, "https://example.org/", 0)
        assertTrue(surface.getDrawItemCount() >= 2)

        val bmp = android.graphics.Bitmap.createBitmap(400, 300, android.graphics.Bitmap.Config.ARGB_8888)
        surface.draw(android.graphics.Canvas(bmp))
        assertTrue(surface.getDrawItems().isNotEmpty())
    }

    @Test
    fun `database v6 userscripts and classic rewrite rules behave accurately`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = HoloDatabaseHelper(context)

        val rules = db.getAllRewriteRules()
        assertTrue(rules.any { it.replacementPattern.contains("mbasic.facebook.com") })

        val engine = org.holo.web.engine.UrlRewriteEngine(db)
        val redditRewritten = engine.rewrite("https://www.reddit.com/r/android/", classicWebMode = true)
        assertEquals("https://old.reddit.com/r/android/", redditRewritten.url)
        val redditBypassed = engine.rewrite("https://www.reddit.com/r/android/", classicWebMode = false)
        assertEquals("https://www.reddit.com/r/android/", redditBypassed.url)

        val sid = db.addUserscript(
            "Video Speedup",
            "https://*.example.org/*",
            "GM_addStyle('.ad { display: none; }'); document.querySelector('video').playbackRate = 2.0;",
            true
        )
        assertTrue(sid > 0L)
        assertTrue(db.getUserscripts().any { it.id == sid && it.enabled })
        db.setUserscriptEnabled(sid, false)
        assertFalse(db.getUserscripts(onlyEnabled = true).any { it.id == sid })
        db.deleteUserscript(sid)
    }

    @Test
    fun `sandboxed js engine executes tampermonkey userscripts and injects css`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val js = org.holo.web.js.SandboxedJsEngine(context)
        val doc = HtmlParser().parse(
            "<html><body><div class=\"ads\">Ad</div><video src=\"clip.mp4\"></video></body></html>",
            "https://video.example.org/watch"
        )
        val script = HoloDatabaseHelper.UserscriptEntry(
            id = 99L,
            name = "Clean & 2x",
            matchPattern = "https://*.example.org/*",
            scriptCode = "GM_addStyle('aside { display: none; }'); document.querySelectorAll('.ads').remove(); document.querySelector('video').playbackRate = 2.0;",
            enabled = true,
            createdAt = 1L
        )
        val report = js.executeAll("https://video.example.org/watch", doc.root, emptyList(), listOf(script))
        assertEquals(1, report.userscriptsMatched)
        assertTrue(report.mutationsApplied >= 3)
        assertTrue(report.injectedCss.any { it.contains("display: none") })
        val readable = HtmlParser().extractReadableText(doc.root)
        assertFalse(readable.contains("Ad"))
        assertTrue(readable.contains("2.0x"))
    }

    @Test
    fun `mht package archiver preserves embedded images and encrypted backup roundtrips safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = HoloDatabaseHelper(context)
        db.addBookmark("HoloTest", "https://holotest.example.org/")

        val dummyAsset = byteArrayOf(1, 2, 3, 4, 5, 6)
        val html = "<html><body><h1>Packaged</h1><img src=\"https://holotest.example.org/logo.jpg\"/></body></html>"
        val mhtFile = org.holo.web.storage.MhtArchiver.saveAsMht(
            context = context,
            db = db,
            url = "https://holotest.example.org/",
            title = "Packaged",
            htmlContent = html,
            plainText = "Packaged",
            inlineAssets = mapOf("https://holotest.example.org/logo.jpg" to ("image/jpeg" to dummyAsset))
        )
        val pkg = org.holo.web.storage.MhtArchiver.extractMhtPackage(mhtFile)
        assertTrue(pkg != null)
        assertEquals(html, pkg!!.htmlContent)
        assertTrue(pkg.assets.containsKey("https://holotest.example.org/logo.jpg"))
        assertEquals(dummyAsset.toList(), pkg.assets["https://holotest.example.org/logo.jpg"]!!.toList())
        mhtFile.delete()

        BrowserPreferences.setSocksProxyHost(context, "127.0.0.1")
        BrowserPreferences.setSocksProxyPort(context, 9150)
        BrowserPreferences.setClickSoundsEnabled(context, true)

        val plain = org.holo.web.storage.LocalBackupManager.exportToJsonString(context, db)
        val encrypted = org.holo.web.storage.LocalBackupManager.encryptBackup(plain, "secret-holo-pass")
        assertTrue(encrypted.contains("\"encrypted\": true"))

        var wrongPassFailed = false
        try {
            org.holo.web.storage.LocalBackupManager.decryptBackup(encrypted, "wrong-pass")
        } catch (_: SecurityException) {
            wrongPassFailed = true
        }
        assertTrue("Tampered or wrong passphrase must throw SecurityException", wrongPassFailed)

        BrowserPreferences.setSocksProxyPort(context, 9050)
        BrowserPreferences.setClickSoundsEnabled(context, false)
        val summary = org.holo.web.storage.LocalBackupManager.restoreFromPayload(context, db, encrypted, "secret-holo-pass")
        assertEquals(9150, BrowserPreferences.getSocksProxyPort(context))
        assertTrue(BrowserPreferences.isClickSoundsEnabled(context))
        assertTrue(summary.bookmarksRestored >= 0)
    }

    @Test
    fun `onion reader drawables and vimium link hints keyboard controls work cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dp = context.resources.displayMetrics.density
        val bmp = android.graphics.Bitmap.createBitmap(80, 80, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)

        val onion = org.holo.web.ui.HoloOnionDrawable(dp, org.holo.web.ui.HoloColors.HOLO_BLUE)
        onion.setBounds(0, 0, 80, 80)
        onion.setActive(false)
        onion.draw(canvas)
        onion.setActive(true)
        assertTrue(onion.isActive())
        onion.draw(canvas)

        val reader = org.holo.web.ui.HoloReaderDrawable(dp, org.holo.web.ui.HoloColors.HOLO_BLUE)
        reader.setBounds(0, 0, 80, 80)
        reader.setActive(false)
        reader.draw(canvas)
        reader.setActive(true)
        reader.draw(canvas)

        val surface = HoloRenderSurfaceView(context, 2 * 1024 * 1024)
        surface.layout(0, 0, 800, 1200)
        val doc = HtmlParser().parse(
            "<html><body><a href=\"https://f-droid.org/\">F-Droid</a><p><a href=\"https://wikipedia.org/\">Wikipedia</a></p></body></html>",
            "https://example.org/"
        )
        surface.renderDocument(doc, "https://example.org/", 0)
        val hintCount = surface.activateLinkHints()
        assertEquals(2, hintCount)
        assertTrue(surface.isLinkHintsActive())
        surface.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(800, 1200, android.graphics.Bitmap.Config.ARGB_8888)))
        val res = surface.handleHintChar('A')
        assertTrue(res is HoloRenderSurfaceView.HintKeyResult.TriggeredLink)
        assertEquals("https://f-droid.org/", (res as HoloRenderSurfaceView.HintKeyResult.TriggeredLink).url)
        assertFalse(surface.isLinkHintsActive())

        val browser = org.robolectric.Robolectric.buildActivity(org.holo.web.ui.BrowserActivity::class.java).setup().get()
        assertTrue(browser.onKeyDown(android.view.KeyEvent.KEYCODE_VOLUME_DOWN, android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_DOWN)))
    }

    @Test
    fun `rss and atom parser extracts feed metadata and items cleanly`() {
        val rssXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <title>HoloNews &amp; Updates</title>
              <item>
                <title>Release 1.2</title>
                <link>/posts/1-2</link>
                <pubDate>Mon, 01 Dec 2026 10:00:00 GMT</pubDate>
                <description>&lt;p&gt;Added &lt;b&gt;TOFU&lt;/b&gt; &amp;amp; RSS reader.&lt;/p&gt;</description>
              </item>
            </channel></rss>
        """.trimIndent()
        val rssDoc = org.holo.web.engine.RssAtomParser.parse(rssXml, "https://news.example.org/rss.xml")
        assertEquals("HoloNews & Updates", rssDoc.feedTitle)
        assertEquals(1, rssDoc.items.size)
        assertEquals("Release 1.2", rssDoc.items[0].title)
        assertEquals("https://news.example.org/posts/1-2", rssDoc.items[0].link)
        assertTrue(rssDoc.items[0].summary.contains("TOFU & RSS reader"))

        val atomXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <title>Atom Feed</title>
              <entry>
                <title>Atom Entry One</title>
                <link rel="alternate" href="https://atom.example.org/entry-1"/>
                <updated>2026-12-01T12:00:00Z</updated>
                <summary>Summary body</summary>
              </entry>
            </feed>
        """.trimIndent()
        val atomDoc = org.holo.web.engine.RssAtomParser.parse(atomXml, "https://atom.example.org/feed.atom")
        assertEquals("Atom Feed", atomDoc.feedTitle)
        assertEquals(1, atomDoc.items.size)
        assertEquals("https://atom.example.org/entry-1", atomDoc.items[0].link)
        assertEquals("Summary body", atomDoc.items[0].summary)
    }

    @Test
    fun `har recorder exports valid har 1_2 json and saves file`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val recorder = org.holo.web.inspector.HarRecorder()
        val telemetry = org.holo.web.net.TlsNetworkClient.TlsTelemetry(
            isHttps = true,
            protocolVersion = "TLSv1.3",
            cipherSuite = "TLS_AES_128_GCM_SHA256",
            resolvedIp = "93.184.216.34",
            dnsSource = "DOH_CLOUDFLARE",
            usedTorProxy = false,
            certificates = emptyList(),
            dnsLatencyMs = 12L,
            tlsHandshakeMs = 28L,
            totalFetchMs = 80L
        )
        val resp = org.holo.web.net.TlsNetworkClient.HttpResponse(
            finalUrl = "https://example.org/index.html",
            statusCode = 200,
            statusLine = "HTTP/1.1 200 OK",
            headers = mapOf("Content-Type" to listOf("text/html; charset=utf-8")),
            requestHeadersSummary = "GET /index.html HTTP/1.1\nHost: example.org\nUser-Agent: HoloWeb",
            bodyBytes = "<html></html>".toByteArray(),
            contentType = "text/html; charset=utf-8",
            telemetry = telemetry
        )
        recorder.recordResponse("GET", resp, 1764580000000L)
        recorder.recordFailure("GET", "https://ads.example.org/px.js", "Blocked by Radix AdBlocker", blocked = true)
        assertEquals(2, recorder.size())

        val jsonText = recorder.exportHarJson("1.2")
        val root = org.json.JSONObject(jsonText)
        val log = root.getJSONObject("log")
        assertEquals("1.2", log.getString("version"))
        val entries = log.getJSONArray("entries")
        assertEquals(2, entries.length())
        assertEquals("93.184.216.34", entries.getJSONObject(0).getString("serverIPAddress"))
        assertEquals(200, entries.getJSONObject(0).getJSONObject("response").getInt("status"))

        val savedFile = recorder.saveHarFile(context)
        assertTrue(savedFile.exists() && savedFile.name.endsWith(".har"))
        savedFile.delete()
    }

    @Test
    fun `database v7 supports tofu pins header rules dns overrides rss feeds and workspace profile isolation`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = HoloDatabaseHelper(context)

        // TOFU pinning
        db.upsertTofuPin("f-droid.org", "SPKI_ABC", "CERT_123", "CN=f-droid.org")
        assertEquals("SPKI_ABC", db.getTofuPin("F-DROID.ORG")?.spkiSha256)
        assertEquals("SPKI_ABC", db.getAllTofuSpkiMap()["f-droid.org"])
        db.deleteTofuPin("f-droid.org")
        assertEquals(null, db.getTofuPin("f-droid.org"))

        // Header rules wildcard matching & CRLF sanitization
        val h1 = db.addHeaderRule("*.example.org", "Referer\r\n:", "https://clean.example/\n", enabled = true)
        val h2 = db.addHeaderRule("*", "Accept-Language", "tr-TR,tr;q=0.9", enabled = true)
        assertTrue(h1 > 0 && h2 > 0)
        val matched = db.getMatchingHeadersForHost("sub.example.org")
        assertEquals("https://clean.example/", matched["Referer"])
        assertEquals("tr-TR,tr;q=0.9", matched["Accept-Language"])
        assertFalse(db.getMatchingHeadersForHost("other.net").containsKey("Referer"))
        db.deleteHeaderRule(h1)
        db.deleteHeaderRule(h2)

        // DNS overrides
        db.upsertDnsOverride("lan.box", "192.168.1.50", enabled = true)
        assertEquals("192.168.1.50", db.getEnabledDnsOverrideMap()["lan.box"])
        db.deleteDnsOverride("lan.box")
        assertFalse(db.getEnabledDnsOverrideMap().containsKey("lan.box"))

        // RSS feeds
        val feedId = db.addRssFeed("F-Droid News", "https://f-droid.org/feed.xml")
        assertTrue(feedId > 0)
        assertTrue(db.getRssFeeds().any { it.url == "https://f-droid.org/feed.xml" })
        db.deleteRssFeed(feedId)
        assertFalse(db.getRssFeeds().any { it.url == "https://f-droid.org/feed.xml" })

        // Workspace profile cookie isolation & preferences
        db.storeCookiesFromHeaders("forum.org", "daily::forum.org", listOf("session=daily123; Path=/"))
        db.storeCookiesFromHeaders("forum.org", "tor::forum.org", listOf("session=tor999; Path=/"))
        assertEquals("daily123", db.getCookiesForHost("forum.org", "daily::forum.org").first().value)
        assertEquals("tor999", db.getCookiesForHost("forum.org", "tor::forum.org").first().value)
        db.clearCookies()

        BrowserPreferences.setActiveProfile(context, BrowserPreferences.WorkspaceProfile.TOR_ISOLATED)
        assertEquals(BrowserPreferences.WorkspaceProfile.TOR_ISOLATED, BrowserPreferences.getActiveProfile(context))
        BrowserPreferences.setActiveProfile(context, BrowserPreferences.WorkspaceProfile.DAILY)
        BrowserPreferences.setTofuPinningEnabled(context, true)
        assertTrue(BrowserPreferences.isTofuPinningEnabled(context))
        BrowserPreferences.setOnDemandImagesEnabled(context, true)
        assertTrue(BrowserPreferences.isOnDemandImagesEnabled(context))
        BrowserPreferences.setOnDemandImagesEnabled(context, false)
    }

    @Test
    fun `sandboxed js engine supports extended dom methods and on demand image placeholders wait for tap`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val js = org.holo.web.js.SandboxedJsEngine(context)
        val doc = HtmlParser().parse(
            "<html><body><div class=\"cookie-banner\">Accept Cookies</div><div id=\"article\"><p>Real Story</p></div></body></html>",
            "https://news.example.org/read"
        )
        val script = HoloDatabaseHelper.UserscriptEntry(
            id = 55L,
            name = "Extended DOM",
            matchPattern = "*://news.example.org/*",
            scriptCode = """
                document.querySelectorAll('.cookie-banner').style.display = 'none';
                document.querySelector('#article').classList.add('verified');
                document.querySelector('#article').setAttribute('data-clean', 'yes');
            """.trimIndent(),
            enabled = true,
            createdAt = 1L
        )
        val report = js.executeAll("https://news.example.org/read", doc.root, emptyList(), listOf(script))
        assertTrue(report.mutationsApplied >= 3)
        val text = HtmlParser().extractReadableText(doc.root)
        assertFalse(text.contains("Accept Cookies"))
        assertTrue(text.contains("Real Story"))

        // Verify On-Demand Images skips auto-fetch until tapped, and HoloRssDrawable draws cleanly
        val surface = HoloRenderSurfaceView(context, 2 * 1024 * 1024)
        surface.layout(0, 0, 800, 1200)
        surface.setOnDemandImages(true)
        val requested = ArrayList<String>()
        surface.listener = object : HoloRenderSurfaceView.InteractionListener {
            override fun onLinkClicked(url: String) {}
            override fun onLinkLongClicked(url: String) {}
            override fun onFormInputClicked(actionUrl: String, fieldName: String, placeholder: String) {}
            override fun onImageNeeded(imageUrl: String) { requested.add(imageUrl) }
            override fun onScrollChanged(scrollX: Int, scrollY: Int) {}
        }

        val imgDoc = HtmlParser().parse(
            "<html><body><h1>Gallery</h1><img src=\"https://example.org/photo.jpg\" width=\"240\" height=\"120\" alt=\"Photo\"/></body></html>",
            "https://example.org/"
        )
        surface.renderDocument(imgDoc, "https://example.org/", 0)
        assertTrue("On-demand mode must not auto-request images during render", requested.isEmpty())

        val imgItem = surface.getDrawItems().filterIsInstance<HoloRenderSurfaceView.DrawItem.ImageBoxItem>().first()
        val cx = (imgItem.left + imgItem.right) / 2f
        val cy = (imgItem.top + imgItem.bottom) / 2f
        val down = android.view.MotionEvent.obtain(0L, 0L, android.view.MotionEvent.ACTION_DOWN, cx, cy, 0)
        val up = android.view.MotionEvent.obtain(0L, 40L, android.view.MotionEvent.ACTION_UP, cx, cy, 0)
        surface.onTouchEvent(down)
        surface.onTouchEvent(up)
        down.recycle()
        up.recycle()
        assertEquals(listOf("https://example.org/photo.jpg"), requested)

        val dp = context.resources.displayMetrics.density
        val rssDrawable = org.holo.web.ui.HoloRssDrawable(dp)
        rssDrawable.setBounds(0, 0, 64, 64)
        val bmp = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        rssDrawable.setColor(org.holo.web.ui.HoloColors.textDisabled(true))
        rssDrawable.draw(canvas)
        rssDrawable.setColor(org.holo.web.ui.HoloColors.HOLO_ORANGE)
        rssDrawable.draw(canvas)
    }

    @Test
    fun `lan bridge server accepts json beam requests cleanly`() {
        val tmpRoot = java.io.File(System.getProperty("java.io.tmpdir"), "holoweb_lan_robo_${System.nanoTime()}")
        val dlDir = java.io.File(tmpRoot, "downloads").apply { mkdirs() }
        val vaultDir = java.io.File(tmpRoot, "vault").apply { mkdirs() }

        org.holo.web.net.LanBridgeServer.stop()
        val port = org.holo.web.net.LanBridgeServer.startForDirectories(dlDir, vaultDir, 0)
        assertTrue(port > 0)
        val tok = org.holo.web.net.LanBridgeServer.getSessionToken()
        try {
            val unauthConn = (java.net.URL("http://127.0.0.1:$port/beam").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            unauthConn.outputStream.use { it.write("""{"text":"https://f-droid.org/packages","source":"NoToken"}""".toByteArray()) }
            assertEquals(401, unauthConn.responseCode)
            unauthConn.disconnect()

            val conn = (java.net.URL("http://127.0.0.1:$port/beam").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("X-Holo-Token", tok)
            }
            conn.outputStream.use { it.write("""{"text":"https://f-droid.org/packages","source":"DesktopJSON"}""".toByteArray()) }
            assertEquals(200, conn.responseCode)
            val respJson = org.json.JSONObject(conn.inputStream.bufferedReader().readText())
            assertEquals("ok", respJson.getString("status"))
            assertEquals("https://f-droid.org/packages", respJson.getString("text"))
            conn.disconnect()
        } finally {
            org.holo.web.net.LanBridgeServer.stop()
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun `home screen omits duplicate in-page search input and preserves top address bar`() {
        val browserCtrl = org.robolectric.Robolectric.buildActivity(org.holo.web.ui.BrowserActivity::class.java).setup()
        val browser = browserCtrl.get()
        val surfaceField = org.holo.web.ui.BrowserActivity::class.java.getDeclaredField("renderSurface").apply { isAccessible = true }
        val urlEditField = org.holo.web.ui.BrowserActivity::class.java.getDeclaredField("urlEdit").apply { isAccessible = true }
        val surface = surfaceField.get(browser) as org.holo.web.engine.HoloRenderSurfaceView
        val urlEdit = urlEditField.get(browser) as android.widget.EditText

        assertEquals(browser.getString(R.string.url_hint), urlEdit.hint.toString())
        val inputBoxes = surface.getDrawItems().filterIsInstance<org.holo.web.engine.HoloRenderSurfaceView.DrawItem.InputBoxItem>()
        assertTrue("Home page must omit in-page search input box to save vertical screen space", inputBoxes.isEmpty())
    }

    @Test
    fun `database cookie lock warc vault and radix export work cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = HoloDatabaseHelper(context)

        db.storeCookiesFromHeaders("lock.example", "daily::lock.example", listOf("token=initial; Path=/"))
        org.holo.web.inspector.StorageInspectorDialog.setCookieLocked(context, "daily::lock.example", "lock.example", "token", true)
        db.storeCookiesFromHeaders("lock.example", "daily::lock.example", listOf("token=overwritten; Path=/")) { scope, host, name ->
            org.holo.web.inspector.StorageInspectorDialog.isCookieLocked(context, scope, host, name)
        }
        assertEquals("initial", db.getCookiesForHost("lock.example", "daily::lock.example").first().value)
        org.holo.web.inspector.StorageInspectorDialog.setCookieLocked(context, "daily::lock.example", "lock.example", "token", false)
        db.clearCookiesForHost("lock.example")

        val html = "<html><body><h1>WARC Vault</h1><p>Preserved text</p></body></html>"
        val warcFile = org.holo.web.storage.WarcArchiver.saveAsWarc(
            context, db, "https://warc.example.org/", "WARC Vault", html, "WARC Vault Preserved text"
        )
        assertTrue(warcFile.exists() && warcFile.name.endsWith(".warc"))
        val extracted = org.holo.web.storage.WarcArchiver.extractHtmlFromWarc(warcFile)
        assertEquals(html, extracted?.htmlContent)
        val matches = db.searchOfflineArchives("WARC Vault")
        assertTrue(matches.isNotEmpty())
        db.deleteOfflineArchive(matches.first().id)
        warcFile.delete()

        val blocker = org.holo.web.adblock.DomainRadixBlocker()
        assertTrue(blocker.exportRulesText().contains("doubleclick.net"))
    }

    @Test
    fun `render surface supports regex find paginated reading typography and danger lock`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val surface = HoloRenderSurfaceView(context, 2 * 1024 * 1024)
        surface.layout(0, 0, 600, 400)

        val paragraphs = (1..30).joinToString("") { "<p>Paragraph #$it server 192.168.1.$it is ready.</p>" }
        val doc = HtmlParser().parse("<html><body><h1>Guide</h1>$paragraphs</body></html>", "https://example.org")
        surface.setReadingTypography("serif", 1.5f, 55)
        surface.renderDocument(doc, "https://example.org", 0)

        val (cur, total) = surface.findInPage("\\b192\\.168\\.1\\.1[0-9]\\b", isRegex = true)
        assertEquals(1, cur)
        assertEquals(10, total)

        surface.clearFindInPage()
        surface.renderDocument(doc, "https://example.org", 0)
        surface.setPaginatedMode(true)
        assertTrue(surface.isPaginatedMode())
        assertTrue(surface.getTotalPages() > 1)
        assertEquals("1/${surface.getTotalPages()}", surface.getPageIndicator())
        assertTrue(surface.turnPage(1))
        assertEquals("2/${surface.getTotalPages()}", surface.getPageIndicator())
        assertTrue(surface.estimateMemoryBytes() > 0L)

        val dp = context.resources.displayMetrics.density
        val lock = org.holo.web.ui.HoloLockBadgeDrawable(dp)
        lock.setBounds(0, 0, 64, 64)
        lock.setLevel(org.holo.web.ui.HoloLockBadgeDrawable.SecurityLevel.DANGER)
        val bmp = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        lock.draw(android.graphics.Canvas(bmp))

        val hashSummary = org.holo.web.inspector.HashBase64Dialog.computeDigestSummary("HoloWeb".toByteArray(), "Test")
        assertTrue(hashSummary.contains("SHA-256") && hashSummary.contains("Base64 Encode"))

        val dump = org.holo.web.inspector.TlsDumpDialog.buildDumpText(
            "https://github.com",
            null,
            org.holo.web.security.HstsPolicyManager(),
            zeroRttAllowed = false
        )
        assertTrue(dump.contains("SNI Server Name: github.com"))
    }

    @Test
    fun `browser activity handles ctrl keyboard shortcuts and burner tab commands`() {
        val ctrl = org.robolectric.Robolectric.buildActivity(org.holo.web.ui.BrowserActivity::class.java).setup()
        val browser = ctrl.get()

        val ctrlEventT = android.view.KeyEvent(
            0L, 0L, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_T, 0,
            android.view.KeyEvent.META_CTRL_ON
        )
        assertTrue(browser.onKeyDown(android.view.KeyEvent.KEYCODE_T, ctrlEventT))

        val ctrlEventW = android.view.KeyEvent(
            0L, 0L, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_W, 0,
            android.view.KeyEvent.META_CTRL_ON
        )
        assertTrue(browser.onKeyDown(android.view.KeyEvent.KEYCODE_W, ctrlEventW))

        val f5 = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_F5)
        assertTrue(browser.onKeyDown(android.view.KeyEvent.KEYCODE_F5, f5))

        val navMethod = org.holo.web.ui.BrowserActivity::class.java.getDeclaredMethod("navigateUserInput", String::class.java).apply {
            isAccessible = true
        }
        navMethod.invoke(browser, ":burner")
        navMethod.invoke(browser, ":page")
        navMethod.invoke(browser, ":split")
        navMethod.invoke(browser, ":note")
        navMethod.invoke(browser, ":eco")
        navMethod.invoke(browser, ":eco")
        navMethod.invoke(browser, ":stack")
        navMethod.invoke(browser, ":sri")
        assertFalse(browser.isFinishing)
    }

    @Test
    fun `vault search index and database v8 site notes persist and query accurately`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = HoloDatabaseHelper(context)

        // Site notes CRUD
        db.upsertSiteNote("github.com", "Check release checksums before installing")
        assertEquals("Check release checksums before installing", db.getSiteNote("GITHUB.COM")?.noteText)
        assertTrue(db.getAllSiteNotes().any { it.host == "github.com" })
        db.deleteSiteNote("github.com")
        assertEquals(null, db.getSiteNote("github.com"))

        // VaultSearchIndex persistence and TF/title ranking
        val idx = org.holo.web.storage.VaultSearchIndex(context)
        idx.indexDocument(101L, "TLS 1.3 Cipher Notes", "https://crypto.example.org/tls13", "Modern handshake forward secrecy and ALPN negotiation.")
        idx.indexDocument(102L, "Cooking Recipes", "https://food.example.org/soup", "Tomato soup with fresh basil and olive oil.")
        assertEquals(2, idx.getIndexedCount())

        val reloaded = org.holo.web.storage.VaultSearchIndex(context)
        reloaded.ensureLoaded()
        assertEquals(2, reloaded.getIndexedCount())

        val hits = reloaded.search("handshake alpn")
        assertEquals(1, hits.size)
        assertEquals(101L, hits.first().archiveId)
        assertTrue(hits.first().snippet.contains("handshake", ignoreCase = true))

        reloaded.removeDocument(101L)
        reloaded.removeDocument(102L)
        assertEquals(0, reloaded.getIndexedCount())
    }

    @Test
    fun `render surface supports eco high contrast mode full page bitmap export and non link word selection`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val surface = HoloRenderSurfaceView(context, 2 * 1024 * 1024)
        surface.layout(0, 0, 480, 640)
        surface.setEcoHighContrastMode(true)
        assertTrue(surface.isEcoHighContrastMode())

        var selectedWord = ""
        var selectedLine = ""
        surface.listener = object : HoloRenderSurfaceView.InteractionListener {
            override fun onLinkClicked(url: String) {}
            override fun onLinkLongClicked(url: String) {}
            override fun onTextSelected(word: String, lineText: String) {
                selectedWord = word
                selectedLine = lineText
            }
            override fun onFormInputClicked(actionUrl: String, fieldName: String, placeholder: String) {}
            override fun onImageNeeded(imageUrl: String) {}
            override fun onScrollChanged(scrollX: Int, scrollY: Int) {}
        }

        val doc = HtmlParser().parse(
            "<html><body><h1>Title</h1><p>Encryption verification succeeded today.</p></body></html>",
            "https://example.org/"
        )
        surface.renderDocument(doc, "https://example.org/", 0)

        val bmp = surface.exportFullPageBitmap()
        assertTrue(bmp != null && bmp.width > 0 && bmp.height > 0)
        bmp?.recycle()

        val textRun = surface.getDrawItems().filterIsInstance<HoloRenderSurfaceView.DrawItem.TextRunItem>()
            .first { it.text.contains("verification") }
        val textPaintField = HoloRenderSurfaceView::class.java.getDeclaredField("textPaint").apply { isAccessible = true }
        val surfacePaint = textPaintField.get(surface) as android.graphics.Paint
        surfacePaint.textSize = textRun.textSizePx
        surfacePaint.typeface = textRun.typeface
        val measuredW = surfacePaint.measureText(textRun.text)
        val longPressField = HoloRenderSurfaceView::class.java.getDeclaredField("longPressRunnable").apply { isAccessible = true }
        val downXField = HoloRenderSurfaceView::class.java.getDeclaredField("downX").apply { isAccessible = true }
        val downYField = HoloRenderSurfaceView::class.java.getDeclaredField("downY").apply { isAccessible = true }
        val isDraggingField = HoloRenderSurfaceView::class.java.getDeclaredField("isDragging").apply { isAccessible = true }
        downXField.setFloat(surface, textRun.x + (measuredW * 0.4f).coerceAtLeast(2f))
        downYField.setFloat(surface, (textRun.top + textRun.bottom) / 2f)
        isDraggingField.setBoolean(surface, false)
        (longPressField.get(surface) as Runnable).run()

        assertTrue("Expected selected word to be non-empty", selectedWord.isNotEmpty())
        assertTrue(selectedLine.contains("verification"))
        assertEquals(selectedWord, surface.getSelectedText())
        surface.clearTextSelection()
        assertEquals("", surface.getSelectedText())
        surface.setEcoHighContrastMode(false)
    }

    @Test
    fun `memory stress 192mb budget hibernates inactive tabs exports mht and png and clears hooks on destroy`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context.applicationContext as HoloApplication
        BrowserPreferences.setRamBudgetMb(context, 12)

        val ctrl = org.robolectric.Robolectric.buildActivity(org.holo.web.ui.BrowserActivity::class.java).setup()
        val browser = ctrl.get()
        assertTrue("Activity must register trim memory hook", app.onTrimMemoryHook != null)
        assertTrue("Activity must register clear cache hook", app.onClearCachesHook != null)

        val openNewTabMethod = org.holo.web.ui.BrowserActivity::class.java.getDeclaredMethod(
            "openNewTab", String::class.java, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }
        val closeTabMethod = org.holo.web.ui.BrowserActivity::class.java.getDeclaredMethod(
            "closeTab", String::class.java
        ).apply { isAccessible = true }
        val enforceBudgetMethod = org.holo.web.ui.BrowserActivity::class.java.getDeclaredMethod(
            "enforceRamBudget"
        ).apply { isAccessible = true }
        val tabsField = org.holo.web.ui.BrowserActivity::class.java.getDeclaredField("tabs").apply { isAccessible = true }
        val surfaceField = org.holo.web.ui.BrowserActivity::class.java.getDeclaredField("renderSurface").apply { isAccessible = true }
        val surface = surfaceField.get(browser) as HoloRenderSurfaceView
        surface.layout(0, 0, 720, 1280)

        val parser = HtmlParser()
        val largeBody = (1..120).joinToString("") { "<p>Telemetry paragraph $it verifying Holo Canvas memory pooling and clean hibernation.</p>" }
        val heavyHtml = "<html><head><title>StressPage</title></head><body><h1>Stress Test</h1>$largeBody</body></html>"
        val pngBase64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
        val decodedPng = android.util.Base64.decode(pngBase64, android.util.Base64.DEFAULT)

        val openerTabs = tabsField.get(browser) as List<*>
        assertTrue(openerTabs.isNotEmpty())
        val firstTab = openerTabs[0]!!
        val lastHtmlField = firstTab.javaClass.getDeclaredField("lastHtml").apply { isAccessible = true }
        val lastDocField = firstTab.javaClass.getDeclaredField("lastDoc").apply { isAccessible = true }
        val tabIdField = firstTab.javaClass.getDeclaredField("tabId").apply { isAccessible = true }
        val isHibernatedField = firstTab.javaClass.getDeclaredField("isHibernated").apply { isAccessible = true }

        val createdTabIds = ArrayList<String>()
        for (i in 1..10) {
            openNewTabMethod.invoke(browser, "https://stress$i.example.org/doc", false, false)
            @Suppress("UNCHECKED_CAST")
            val currentTabs = tabsField.get(browser) as List<Any>
            val newest = currentTabs.last()
            val parsedDoc = parser.parse(heavyHtml, "https://stress$i.example.org/doc")
            lastHtmlField.set(newest, heavyHtml)
            lastDocField.set(newest, parsedDoc)
            surface.putDecodedImage("https://stress$i.example.org/img.png", decodedPng, preferRgb565 = true)
            surface.renderDocument(parsedDoc, "https://stress$i.example.org/doc", 0)
            createdTabIds.add(tabIdField.get(newest) as String)
        }

        // Export full-page screenshot under constrained memory budget
        val exported = surface.exportFullPageBitmap(maxBytesBudget = 12 * 1024 * 1024)
        assertTrue(exported != null && exported.width > 0 && exported.height > 0)
        exported?.recycle()

        // Streaming MHT write with inline binary asset
        val mhtFile = org.holo.web.storage.MhtArchiver.saveAsMht(
            context = context,
            db = app.mainDb,
            url = "https://stress.example.org/archive",
            title = "Stress Archive",
            htmlContent = heavyHtml,
            plainText = "Stress Archive",
            inlineAssets = mapOf("https://stress.example.org/px.png" to ("image/png" to decodedPng))
        )
        assertTrue(mhtFile.exists())
        mhtFile.delete()

        enforceBudgetMethod.invoke(browser)
        app.onTrimMemory(15)
        app.onLowMemory()

        @Suppress("UNCHECKED_CAST")
        val remainingTabs = tabsField.get(browser) as List<Any>
        val hibernatedInactiveCount = remainingTabs.dropLast(1).count { t ->
            isHibernatedField.getBoolean(t) && lastDocField.get(t) == null && (lastHtmlField.get(t) as String).isEmpty()
        }
        assertTrue("Background tabs must hibernate under 192MB/12MB budget", hibernatedInactiveCount >= 8)

        for (id in createdTabIds) {
            closeTabMethod.invoke(browser, id)
        }

        ctrl.pause().stop().destroy()
        assertEquals(null, app.onTrimMemoryHook)
        assertEquals(null, app.onClearCachesHook)
        BrowserPreferences.setRamBudgetMb(context, 0)
    }

    @Test
    fun `quick access home tab renders localized headings and engine summary across languages`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val originalLang = LocaleManager.getSavedLanguage(context)
        val buildHomeMethod = org.holo.web.ui.BrowserActivity::class.java
            .getDeclaredMethod("buildHomeHtml").apply { isAccessible = true }
        try {
            val expectedByLang = mapOf(
                "tr" to Pair("Hızlı Erişim", "Motor: Native Holo Canvas"),
                "az" to Pair("Sürətli Keçid", "Mühərrik: Native Holo Canvas"),
                "ar" to Pair("الوصول السريع", "المحرك: Native Holo Canvas"),
                "ja" to Pair("クイックアクセス", "エンジン: Native Holo Canvas"),
                "zh-CN" to Pair("快速访问", "引擎：Native Holo Canvas")
            )
            for ((tag, expected) in expectedByLang) {
                LocaleManager.setLanguage(context, tag)
                val ctrl = org.robolectric.Robolectric.buildActivity(org.holo.web.ui.BrowserActivity::class.java).setup()
                val html = buildHomeMethod.invoke(ctrl.get()) as String
                assertTrue("Expected ${expected.first} in home HTML for $tag", html.contains(expected.first))
                assertTrue("Expected ${expected.second} in home HTML for $tag", html.contains(expected.second))
                assertFalse("Hardcoded Quick Access must not remain for $tag", html.contains("<h3>Quick Access</h3>"))
                ctrl.pause().stop().destroy()
            }
        } finally {
            LocaleManager.setLanguage(context, originalLang)
        }
    }

    @Test
    fun `database v9 stores custom radix block rules tab snapshots and paused resumable downloads`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = HoloDatabaseHelper(context)

        // Custom Radix URL & CSS block rules
        val urlRuleId = db.addCustomBlockRule("*", "url", "telemetry.evil.example", enabled = true)
        val cssRuleId = db.addCustomBlockRule("*.example.org", "css", ".promo-banner", enabled = true)
        assertTrue(urlRuleId > 0 && cssRuleId > 0)
        assertTrue(db.getEnabledUrlBlockDomains().contains("telemetry.evil.example"))
        assertTrue(db.getMatchingCssBlockRules("news.example.org").contains(".promo-banner"))
        assertTrue(db.getMatchingCssBlockRules("other.net").isEmpty())

        val blocker = org.holo.web.adblock.DomainRadixBlocker()
        blocker.setCustomDomains(db.getEnabledUrlBlockDomains())
        assertTrue(blocker.isBlocked("sub.telemetry.evil.example"))
        assertFalse(blocker.isBlocked("f-droid.org"))

        db.setCustomBlockRuleEnabled(cssRuleId, false)
        assertTrue(db.getMatchingCssBlockRules("news.example.org").isEmpty())
        db.deleteCustomBlockRule(urlRuleId)
        db.deleteCustomBlockRule(cssRuleId)

        // Workspace Tab Snapshots save, upsert by name, and delete
        val tabsJson = "[{\"url\":\"https://f-droid.org/\",\"title\":\"F-Droid\",\"isReaderMode\":false}]"
        val snapId = db.saveTabSnapshot("Linux Research", tabsJson, 1)
        assertTrue(snapId > 0)
        val snap = db.getTabSnapshots().firstOrNull { it.name == "Linux Research" }
        assertTrue(snap != null && snap.tabCount == 1)
        val updatedTabsJson = "[{\"url\":\"https://f-droid.org/\",\"title\":\"F-Droid\",\"isReaderMode\":false},{\"url\":\"https://wikipedia.org/\",\"title\":\"Wiki\",\"isReaderMode\":true}]"
        db.saveTabSnapshot("Linux Research", updatedTabsJson, 2)
        assertEquals(2, db.getTabSnapshots().first { it.name == "Linux Research" }.tabCount)
        db.deleteTabSnapshot(snapId)
        assertFalse(db.getTabSnapshots().any { it.name == "Linux Research" })

        // Paused Resumable Downloads
        val dlId = db.insertDownload("https://example.org/ubuntu.iso", "ubuntu.iso", "application/octet-stream", 1_000_000L)
        db.pauseDownload(dlId, 250_000L, 1_000_000L, "/tmp/ubuntu.iso.part")
        val pausedEntry = db.getDownloads().first { it.id == dlId }
        assertEquals(HoloDatabaseHelper.DL_PAUSED, pausedEntry.status)
        assertEquals(250_000L, pausedEntry.bytesDownloaded)
        assertTrue(pausedEntry.filePath.endsWith(".part"))
        db.deleteDownload(dlId)
    }

    @Test
    fun `fingerprint shield tls policy bandwidth cap and tts manager work cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Preferences persistence
        BrowserPreferences.setTlsPolicy(context, org.holo.web.net.TlsCompat.TlsPolicy.TLS_1_3_ONLY.id)
        assertEquals(
            org.holo.web.net.TlsCompat.TlsPolicy.TLS_1_3_ONLY,
            org.holo.web.net.TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(context))
        )
        BrowserPreferences.setTlsPolicy(context, org.holo.web.net.TlsCompat.TlsPolicy.AUTO.id)

        BrowserPreferences.setDownloadSpeedLimitKbps(context, 500)
        assertEquals(500, BrowserPreferences.getDownloadSpeedLimitKbps(context))
        BrowserPreferences.setDownloadSpeedLimitKbps(context, 0)

        // Fingerprint noise masking + deterministic Canvas LSB perturbation
        val stdProfile = org.holo.web.security.FingerprintShield.getOrCreateSessionProfile(org.holo.web.security.FingerprintShield.MODE_STANDARD)
        assertTrue(stdProfile.isActive)
        val scriptHits = org.holo.web.security.FingerprintShield.inspectAndMaskScriptProbes(
            "var c = canvas.toDataURL(); var n = navigator.hardwareConcurrency + screen.width + new Date().getTimezoneOffset();",
            stdProfile
        )
        assertEquals(4, scriptHits.size)

        val pixelsA = IntArray(128) { 0xFF406080.toInt() }
        val pixelsB = pixelsA.copyOf()
        org.holo.web.security.FingerprintShield.applyDeterministicCanvasNoise(pixelsA, 16, 8, stdProfile.canvasNoiseSeed)
        org.holo.web.security.FingerprintShield.applyDeterministicCanvasNoise(pixelsB, 16, 8, stdProfile.canvasNoiseSeed)
        assertEquals(pixelsA.toList(), pixelsB.toList())
        assertFalse("Noise must modify at least one sparse pixel", pixelsA.all { it == 0xFF406080.toInt() })

        // HoloTtsManager chunking and lifecycle
        val longText = (1..20).joinToString(" ") { "Paragraph sentence $it explains native Holo Canvas efficiency." }
        val chunks = org.holo.web.engine.HoloTtsManager.splitIntoChunks(longText, 180)
        assertTrue(chunks.size >= 3)
        val tts = org.holo.web.engine.HoloTtsManager(context)
        tts.setSpeechRate(1.25f)
        assertEquals(1.25f, tts.getSpeechRate(), 0.01f)
        tts.speakDocument("Sample Article", longText, "en")
        assertTrue(tts.getTotalChunks() >= 1)
        tts.stop()
        tts.shutdown()
    }

    @Test
    fun `tor engine preferences js toggle chip command and empty tab recovery work safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        BrowserPreferences.setTorEngineMode(context, org.holo.web.net.TorDaemonManager.MODE_EXTERNAL)
        assertEquals(org.holo.web.net.TorDaemonManager.MODE_EXTERNAL, BrowserPreferences.getTorEngineMode(context))
        BrowserPreferences.setTorEngineMode(context, org.holo.web.net.TorDaemonManager.MODE_BUILT_IN)
        assertEquals(org.holo.web.net.TorDaemonManager.MODE_BUILT_IN, BrowserPreferences.getTorEngineMode(context))

        BrowserPreferences.setAutoOnionTorEnabled(context, false)
        assertFalse(BrowserPreferences.isAutoOnionTorEnabled(context))
        BrowserPreferences.setAutoOnionTorEnabled(context, true)
        assertTrue(BrowserPreferences.isAutoOnionTorEnabled(context))

        BrowserPreferences.setJsSandboxEnabled(context, true)
        val ctrl = org.robolectric.Robolectric.buildActivity(org.holo.web.ui.BrowserActivity::class.java).setup()
        val browser = ctrl.get()

        val jsChipField = org.holo.web.ui.BrowserActivity::class.java.getDeclaredField("jsChip").apply { isAccessible = true }
        val jsChip = jsChipField.get(browser) as android.widget.TextView
        assertEquals(browser.getString(R.string.js_chip_on), jsChip.text.toString())

        val navMethod = org.holo.web.ui.BrowserActivity::class.java.getDeclaredMethod("navigateUserInput", String::class.java).apply {
            isAccessible = true
        }
        navMethod.invoke(browser, ":js off")
        assertFalse(BrowserPreferences.isJsSandboxEnabled(context))
        assertEquals(browser.getString(R.string.js_chip_off), jsChip.text.toString())

        navMethod.invoke(browser, ":js on")
        assertTrue(BrowserPreferences.isJsSandboxEnabled(context))
        assertEquals(browser.getString(R.string.js_chip_on), jsChip.text.toString())

        // Verify activeTab() recovers cleanly even if internal tabs list becomes empty
        val tabsField = org.holo.web.ui.BrowserActivity::class.java.getDeclaredField("tabs").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val tabsList = tabsField.get(browser) as MutableList<Any>
        tabsList.clear()
        val activeTabMethod = org.holo.web.ui.BrowserActivity::class.java.getDeclaredMethod("activeTab").apply { isAccessible = true }
        val recovered = activeTabMethod.invoke(browser)
        assertTrue(recovered != null)
        assertEquals(1, tabsList.size)

        ctrl.pause().stop().destroy()

        // Verify streaming SHA-256 digest helper works cleanly on >4KB streams without OOM
        val largePayload = ByteArray(10_000) { (it % 251).toByte() }
        val streamSummary = org.holo.web.inspector.HashBase64Dialog.computeDigestSummaryFromStream(
            java.io.ByteArrayInputStream(largePayload),
            "LargeFile.bin"
        )
        assertTrue(streamSummary.contains("LargeFile.bin (10000 bytes)"))
        assertTrue(streamSummary.contains("SHA-256:"))
    }

    @Test
    fun `dark web mode snapshots enforces hardened defaults and restores prior settings`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        BrowserPreferences.setDarkWebModeEnabled(context, false)
        BrowserPreferences.setTorProxyEnabled(context, false)
        BrowserPreferences.setJsSandboxEnabled(context, true)
        BrowserPreferences.setDarkTheme(context, false)
        BrowserPreferences.setUserAgentProfile(context, "holo_mobile")
        BrowserPreferences.setTlsPolicy(context, "auto")
        BrowserPreferences.setFingerprintNoiseMode(context, "standard")

        BrowserPreferences.setDarkWebModeEnabled(context, true)
        assertTrue(BrowserPreferences.isDarkWebModeEnabled(context))
        assertTrue(BrowserPreferences.isTorProxyEnabled(context))
        assertTrue(BrowserPreferences.isAutoOnionTorEnabled(context))
        assertFalse(BrowserPreferences.isJsSandboxEnabled(context))
        assertTrue(BrowserPreferences.isAdblockEnabled(context))
        assertTrue(BrowserPreferences.isQueryStripperEnabled(context))
        assertTrue(BrowserPreferences.isFirstPartyIsolationEnabled(context))
        assertEquals("random", BrowserPreferences.getFingerprintNoiseMode(context))
        assertEquals("strong_aead", BrowserPreferences.getTlsPolicy(context))
        assertEquals("classic_desktop", BrowserPreferences.getUserAgentProfile(context))
        assertTrue(BrowserPreferences.isDarkTheme(context))

        BrowserPreferences.setDarkWebModeEnabled(context, false)
        assertFalse(BrowserPreferences.isDarkWebModeEnabled(context))
        assertFalse(BrowserPreferences.isTorProxyEnabled(context))
        assertTrue(BrowserPreferences.isJsSandboxEnabled(context))
        assertFalse(BrowserPreferences.isDarkTheme(context))
        assertEquals("holo_mobile", BrowserPreferences.getUserAgentProfile(context))
        assertEquals("auto", BrowserPreferences.getTlsPolicy(context))
        assertEquals("standard", BrowserPreferences.getFingerprintNoiseMode(context))
    }

    @Test
    fun `tor transport shim relays socks5 tunnel traffic over loopback`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        org.holo.web.net.TorTransportShim.stop()
        val echoServer = java.net.ServerSocket(0, 2, java.net.InetAddress.getByName("127.0.0.1"))
        val echoThread = Thread {
            try {
                echoServer.accept().use { s ->
                    val inp = s.getInputStream()
                    val out = s.getOutputStream()
                    val buf = ByteArray(16)
                    val n = inp.read(buf)
                    if (n > 0) {
                        out.write(buf, 0, n)
                        out.flush()
                    }
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; start() }

        try {
            val shimPort = org.holo.web.net.TorTransportShim.start(
                context,
                listOf("obfs4 127.0.0.1:${echoServer.localPort} AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA cert=test iat-mode=0")
            )
            assertTrue(shimPort in 1..65535)
            org.holo.web.net.Socks5SocketFactory.connectThroughSocks5(
                "127.0.0.1",
                shimPort,
                "127.0.0.1",
                echoServer.localPort,
                3000
            ).use { sock ->
                sock.getOutputStream().write("PING".toByteArray())
                sock.getOutputStream().flush()
                val reply = ByteArray(4)
                val r = sock.getInputStream().read(reply)
                assertEquals(4, r)
                assertEquals("PING", String(reply))
            }
        } finally {
            org.holo.web.net.TorTransportShim.stop()
            try { echoServer.close() } catch (_: Throwable) {}
            echoThread.interrupt()
        }
    }

    @Test
    fun `cookies enforce secure scheme and path scoping and js sandbox blocks unsafe urls`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = HoloDatabaseHelper(context)
        db.clearCookies()
        db.storeCookiesFromHeaders("app.example", "app.example", listOf("sec=1; Path=/admin; Secure", "pub=2; Path=/public"))

        // Secure cookie must not be sent over plain HTTP even on matching path
        val httpAdminCookies = db.getCookiesForHost("app.example", "app.example", isHttps = false, requestPath = "/admin/panel")
        assertFalse(httpAdminCookies.any { it.name == "sec" })

        // Secure cookie sent over HTTPS on matching /admin path, omitted on /other
        val httpsAdminCookies = db.getCookiesForHost("app.example", "app.example", isHttps = true, requestPath = "/admin/panel")
        assertEquals("1", httpsAdminCookies.firstOrNull { it.name == "sec" }?.value)
        val httpsOtherCookies = db.getCookiesForHost("app.example", "app.example", isHttps = true, requestPath = "/other")
        assertFalse(httpsOtherCookies.any { it.name == "sec" })
        db.clearCookies()

        val jsEngine = org.holo.web.js.SandboxedJsEngine(context)
        val doc = HtmlParser().parse(
            "<html><body><a id='lnk' href='https://safe.example'>Link</a><script>document.getElementById('lnk').setAttribute('href', 'javascript:alert(1)'); localStorage.setItem('ephemeralKey', 'secret');</script></body></html>",
            "https://safe.example/"
        )
        jsEngine.executeAll(
            originUrl = "https://safe.example/",
            root = doc.root,
            pageScripts = doc.scripts,
            userscripts = emptyList(),
            isEphemeral = true
        )
        fun findById(node: HtmlParser.ElementNode, id: String): HtmlParser.ElementNode? {
            if (node.id == id) return node
            for (c in node.children) {
                if (c is HtmlParser.ElementNode) {
                    val found = findById(c, id)
                    if (found != null) return found
                }
            }
            return null
        }
        val linkEl = findById(doc.root, "lnk")!!
        assertEquals("https://safe.example", linkEl.attrs["href"])
        val lsPrefs = context.getSharedPreferences(
            "holo_js_ls_${org.holo.web.security.SecurityPolicy.sanitizePrefsSuffix("safe.example")}",
            Context.MODE_PRIVATE
        )
        assertEquals("", lsPrefs.getString("ephemeralKey", ""))
    }

    @Test
    fun `security enhancement mode snapshots restores enforces zero-leak settings and blocks lan bridge`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        BrowserPreferences.setSecurityEnhancementEnabled(context, false)
        BrowserPreferences.setDarkWebModeEnabled(context, false)
        BrowserPreferences.setTorProxyEnabled(context, false)
        BrowserPreferences.setJsSandboxEnabled(context, true)
        BrowserPreferences.setAdblockEnabled(context, false)
        BrowserPreferences.setQueryStripperEnabled(context, false)
        BrowserPreferences.setFirstPartyIsolationEnabled(context, false)
        BrowserPreferences.setHstsStrictEnabled(context, false)
        BrowserPreferences.setTofuPinningEnabled(context, false)
        BrowserPreferences.setZeroRttAllowed(context, true)
        BrowserPreferences.setTlsPolicy(context, "auto")
        BrowserPreferences.setFingerprintNoiseMode(context, "off")
        BrowserPreferences.setDnsMode(context, BrowserPreferences.DnsMode.SYSTEM)

        BrowserPreferences.setSecurityEnhancementEnabled(context, true)
        assertTrue(BrowserPreferences.isSecurityEnhancementEnabled(context))
        // Security Enhancement Mode hardens clearnet without forcing Tor
        assertFalse(BrowserPreferences.isTorProxyEnabled(context))
        assertFalse(BrowserPreferences.isJsSandboxEnabled(context))
        assertTrue(BrowserPreferences.isAdblockEnabled(context))
        assertTrue(BrowserPreferences.isQueryStripperEnabled(context))
        assertTrue(BrowserPreferences.isFirstPartyIsolationEnabled(context))
        assertTrue(BrowserPreferences.isHstsStrictEnabled(context))
        assertTrue(BrowserPreferences.isTofuPinningEnabled(context))
        assertFalse(BrowserPreferences.isZeroRttAllowed(context))
        assertEquals("strong_aead", BrowserPreferences.getTlsPolicy(context))
        assertEquals("random", BrowserPreferences.getFingerprintNoiseMode(context))
        assertEquals(BrowserPreferences.DnsMode.DOH_CLOUDFLARE, BrowserPreferences.getDnsMode(context))

        // LAN Bridge must refuse to start while Security Enhancement Mode is active
        val port = org.holo.web.net.LanBridgeServer.start(context, 0)
        assertEquals(-1, port)
        assertFalse(org.holo.web.net.LanBridgeServer.isRunning())

        // Disabling restores the prior baseline snapshot cleanly
        BrowserPreferences.setSecurityEnhancementEnabled(context, false)
        assertFalse(BrowserPreferences.isSecurityEnhancementEnabled(context))
        assertTrue(BrowserPreferences.isJsSandboxEnabled(context))
        assertFalse(BrowserPreferences.isAdblockEnabled(context))
        assertFalse(BrowserPreferences.isQueryStripperEnabled(context))
        assertFalse(BrowserPreferences.isFirstPartyIsolationEnabled(context))
        assertFalse(BrowserPreferences.isHstsStrictEnabled(context))
        assertFalse(BrowserPreferences.isTofuPinningEnabled(context))
        assertTrue(BrowserPreferences.isZeroRttAllowed(context))
        assertEquals("auto", BrowserPreferences.getTlsPolicy(context))
        assertEquals("off", BrowserPreferences.getFingerprintNoiseMode(context))
        assertEquals(BrowserPreferences.DnsMode.SYSTEM, BrowserPreferences.getDnsMode(context))
    }

    @Test
    fun `storage inspector localStorage lock matches sandboxed js engine sanitized host prefs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val host = "sub.example.com"
        val safeSuffix = org.holo.web.security.SecurityPolicy.sanitizePrefsSuffix(host)
        val lsPrefs = context.getSharedPreferences("holo_js_ls_$safeSuffix", Context.MODE_PRIVATE)
        lsPrefs.edit().clear().putString("tokenKey", "initial_val").apply()

        org.holo.web.inspector.StorageInspectorDialog.setLocalStorageLocked(context, host, "tokenKey", true)
        assertTrue(org.holo.web.inspector.StorageInspectorDialog.isLocalStorageLocked(context, host, "tokenKey"))

        val jsEngine = org.holo.web.js.SandboxedJsEngine(context)
        val doc = HtmlParser().parse(
            "<html><body><script>localStorage.setItem('tokenKey', 'overwritten'); localStorage.setItem('freeKey', 'allowed');</script></body></html>",
            "https://$host/app"
        )
        jsEngine.executeAll(
            originUrl = "https://$host/app",
            root = doc.root,
            pageScripts = doc.scripts,
            userscripts = emptyList(),
            isEphemeral = false
        )

        assertEquals("initial_val", lsPrefs.getString("tokenKey", ""))
        assertEquals("allowed", lsPrefs.getString("freeKey", ""))
        org.holo.web.inspector.StorageInspectorDialog.setLocalStorageLocked(context, host, "tokenKey", false)
        lsPrefs.edit().clear().apply()
    }

    @Test
    fun `tor daemon manager probes external orbot and tor browser socks endpoints cleanly on legacy api 19`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val origSdk = android.os.Build.VERSION.SDK_INT
        try {
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build.VERSION::class.java, "SDK_INT", 19)
            assertFalse(org.holo.web.net.TorDaemonManager.isBuiltInSupported())
            assertEquals(
                org.holo.web.net.TorDaemonManager.MODE_EXTERNAL,
                org.holo.web.net.TorDaemonManager.resolveEffectiveMode(context)
            )

            BrowserPreferences.setSocksProxyHost(context, "127.0.0.1")
            BrowserPreferences.setSocksProxyPort(context, 9050)
            val endpoint = org.holo.web.net.TorDaemonManager.ensureTorReady(context, timeoutMs = 1500L)
            assertEquals("127.0.0.1", endpoint?.first)
            assertTrue(endpoint?.second == 9050 || endpoint?.second == 9150)

            // Custom SOCKS5 port should be preserved untouched
            BrowserPreferences.setSocksProxyPort(context, 9155)
            val custom = org.holo.web.net.TorDaemonManager.getEffectiveSocksEndpoint(context)
            assertEquals("127.0.0.1", custom.first)
            assertEquals(9155, custom.second)
            BrowserPreferences.setSocksProxyPort(context, 9050)
        } finally {
            org.robolectric.util.ReflectionHelpers.setStaticField(android.os.Build.VERSION::class.java, "SDK_INT", origSdk)
        }
    }

    @Test
    fun `har recorder redacts sensitive credentials and url userinfo`() {
        val recorder = org.holo.web.inspector.HarRecorder()
        val resp = org.holo.web.net.TlsNetworkClient.HttpResponse(
            finalUrl = "https://alice:supersecret@example.org/private?ok=1",
            statusCode = 200,
            statusLine = "HTTP/1.1 200 OK",
            headers = mapOf(
                "set-cookie" to listOf("sid=topsecret123; HttpOnly"),
                "authorization" to listOf("Bearer secret-jwt-token"),
                "x-api-key" to listOf("key-999"),
                "content-type" to listOf("text/html")
            ),
            requestHeadersSummary = "Authorization: Bearer secret-jwt-token\nX-Api-Key: key-999",
            bodyBytes = "hello".toByteArray(),
            contentType = "text/html",
            telemetry = org.holo.web.net.TlsNetworkClient.TlsTelemetry(
                isHttps = true,
                protocolVersion = "TLSv1.3",
                cipherSuite = "TLS_AES_128_GCM_SHA256",
                resolvedIp = "1.2.3.4",
                dnsSource = "DoH",
                usedTorProxy = false,
                certificates = emptyList()
            )
        )
        recorder.recordResponse("GET", resp)
        val json = recorder.exportHarJson("1.0")
        assertFalse("Secret password leaked into HAR URL", json.contains("supersecret"))
        assertFalse("Cookie secret leaked into HAR", json.contains("topsecret123"))
        assertFalse("Bearer token leaked into HAR", json.contains("secret-jwt-token"))
        assertFalse("API key leaked into HAR", json.contains("key-999"))
        assertTrue("Expected [REDACTED] marker in HAR", json.contains("[REDACTED]"))
        recorder.clear()
        assertEquals(0, recorder.size())
    }

    @Test
    fun `about screen shows full feature inventory and all 16 locales include security and feature strings`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val aboutView = org.holo.web.ui.AboutScreen(context).buildView { }
        val texts = ArrayList<String>()
        fun collectTexts(v: android.view.View) {
            if (v is android.widget.TextView) {
                texts.add(v.text?.toString() ?: "")
            } else if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) {
                    collectTexts(v.getChildAt(i))
                }
            }
        }
        collectTexts(aboutView)
        val combined = texts.joinToString("\n")
        assertTrue(combined.contains("Security Enhancement Mode"))
        assertTrue(combined.contains("Dark Web Mode"))
        assertTrue(combined.contains("Pluggable Transports"))
        assertTrue(combined.contains("Zero-Leak"))
        assertTrue(combined.contains("API 10–36"))

        val prevTag = LocaleManager.getSavedLanguage(context)
        try {
            for (lang in LocaleManager.SUPPORTED_LANGUAGES) {
                val localized = LocaleManager.applyLocale(context, lang.tag)
                assertFalse(localized.getString(R.string.sec_chip_label).isBlank())
                assertFalse(localized.getString(R.string.security_enhancement_mode).isBlank())
                assertFalse(localized.getString(R.string.security_enhancement_desc).isBlank())
                assertFalse(localized.getString(R.string.about_section_features).isBlank())
                val featuresBody = localized.getString(R.string.about_features_body)
                assertTrue("Features body too short for ${lang.tag}", featuresBody.length > 150)
                assertTrue("Features body missing Tor for ${lang.tag}", featuresBody.contains("Tor"))
            }
        } finally {
            LocaleManager.applyLocale(context, prevTag)
        }
    }

    @Test
    fun `tor bootstrap exception bridge action link and proguard startup rules are intact`() {
        val ex = org.holo.web.net.TorDaemonManager.TorBootstrapException(35, "Directory authority timeout")
        assertEquals(35, ex.bootstrapPercent)
        assertTrue(ex.message!!.contains("35%"))
        assertTrue(ex.message!!.contains("Directory authority timeout"))

        val ctrl = org.robolectric.Robolectric.buildActivity(org.holo.web.ui.BrowserActivity::class.java).setup()
        val browser = ctrl.get()
        val tokenField = org.holo.web.ui.BrowserActivity::class.java
            .getDeclaredField("internalActionToken").apply { isAccessible = true }
        val tok = tokenField.get(browser) as String
        val authMethod = org.holo.web.ui.BrowserActivity::class.java
            .getDeclaredMethod("isAuthorizedInternalRecoveryLink", String::class.java)
            .apply { isAccessible = true }
        assertTrue(authMethod.invoke(browser, "holoweb://bridges?nonce=$tok") as Boolean)
        assertFalse(authMethod.invoke(browser, "holoweb://bridges?nonce=bad-token") as Boolean)
        ctrl.pause().stop().destroy()

        val proguardCandidates = listOf(
            java.io.File("app/proguard-rules.pro"),
            java.io.File("proguard-rules.pro"),
            java.io.File("../app/proguard-rules.pro")
        )
        val pgFile = proguardCandidates.firstOrNull { it.exists() }
            ?: throw AssertionError("Could not locate proguard-rules.pro")
        val pgText = pgFile.readText()
        assertTrue(pgText.contains("androidx.startup.**"))
        assertTrue(pgText.contains("androidx.startup.Initializer"))
    }

    @Test
    fun `https onion accepts self-signed tofu cert while enforcing spki pins and strict clearnet pki`() {
        val onionHost = "duckduckgogg42xjoc72x3sjasowoarfbgcmvfimaftt6twagswzczad.onion"
        val ksFile = java.io.File.createTempFile("holo_onion_tls_", ".p12")
        ksFile.delete()
        val keytool = ProcessBuilder(
            "keytool", "-genkeypair",
            "-alias", "onion",
            "-keyalg", "RSA", "-keysize", "2048",
            "-validity", "30",
            "-dname", "CN=localhost,O=HoloTest",
            "-storetype", "PKCS12",
            "-keystore", ksFile.absolutePath,
            "-storepass", "testpass",
            "-keypass", "testpass"
        ).redirectErrorStream(true).start()
        assertEquals("keytool must generate test keystore", 0, keytool.waitFor())

        val ks = java.security.KeyStore.getInstance("PKCS12")
        ksFile.inputStream().use { ks.load(it, "testpass".toCharArray()) }
        val kmf = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(ks, "testpass".toCharArray())
        val srvCtx = javax.net.ssl.SSLContext.getInstance("TLS")
        srvCtx.init(kmf.keyManagers, null, java.security.SecureRandom())

        val tlsBackend = srvCtx.serverSocketFactory.createServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1")) as javax.net.ssl.SSLServerSocket
        val serverErrors = java.util.Collections.synchronizedList(mutableListOf<String>())
        val tTls = Thread {
            while (!tlsBackend.isClosed) {
                try {
                    tlsBackend.accept().use { s ->
                        val ssl = s as javax.net.ssl.SSLSocket
                        ssl.startHandshake()
                        val r = ssl.getInputStream().bufferedReader()
                        while (true) {
                            val line = r.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val out = ssl.getOutputStream()
                        val body = "HttpsOnionOK".toByteArray()
                        out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        out.write(body)
                        out.flush()
                    }
                } catch (t: Throwable) {
                    if (!tlsBackend.isClosed) serverErrors.add("tlsBackend: ${t.javaClass.name}: ${t.message}")
                }
            }
        }.apply { isDaemon = true; start() }

        val socksForward = java.net.ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))
        val tFwd = Thread {
            try {
                while (!socksForward.isClosed) {
                    val c = socksForward.accept()
                    Thread {
                        try {
                            c.use { clientSock ->
                                val inp = clientSock.getInputStream()
                                val din = java.io.DataInputStream(inp)
                                val out = clientSock.getOutputStream()
                                din.readFully(ByteArray(3))
                                out.write(byteArrayOf(0x05, 0x00))
                                out.flush()
                                val head = ByteArray(5)
                                din.readFully(head)
                                val hostLen = head[4].toInt() and 0xFF
                                val hb = ByteArray(hostLen)
                                din.readFully(hb)
                                din.readFully(ByteArray(2))
                                java.net.Socket("127.0.0.1", tlsBackend.localPort).use { upstream ->
                                    out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0x01, 0xBB.toByte()))
                                    out.flush()
                                    val pump1 = Thread {
                                        try { inp.copyTo(upstream.getOutputStream()); upstream.shutdownOutput() } catch (_: Throwable) {}
                                    }.apply { isDaemon = true; start() }
                                    try { upstream.getInputStream().copyTo(out); out.flush() } catch (_: Throwable) {}
                                    pump1.join(1000)
                                }
                            }
                        } catch (t: Throwable) {
                            if (!socksForward.isClosed) serverErrors.add("socksFwd: ${t.javaClass.name}: ${t.message}")
                        }
                    }.apply { isDaemon = true; start() }
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; start() }

        try {
            val client = org.holo.web.net.TlsNetworkClient(
                org.holo.web.net.EncryptedDnsResolver(),
                org.holo.web.adblock.DomainRadixBlocker()
            )
            val onionHttps = try {
                client.execute(
                    "https://$onionHost/",
                    org.holo.web.net.TlsNetworkClient.RequestOptions(
                        useTorProxy = true,
                        proxyHost = "127.0.0.1",
                        proxyPort = socksForward.localPort,
                        timeoutMs = 5000
                    )
                )
            } catch (t: Throwable) {
                throw AssertionError("Onion HTTPS failed; serverErrors=$serverErrors", t)
            }
            assertEquals("HttpsOnionOK", String(onionHttps.bodyBytes))
            assertTrue(onionHttps.telemetry.isHttps)
            assertTrue("Expected captured certificate telemetry for .onion HTTPS", onionHttps.telemetry.certificates.isNotEmpty())

            var tofuMismatch = false
            try {
                client.execute(
                    "https://$onionHost/",
                    org.holo.web.net.TlsNetworkClient.RequestOptions(
                        useTorProxy = true,
                        proxyHost = "127.0.0.1",
                        proxyPort = socksForward.localPort,
                        spkiPins = mapOf(onionHost to "INVALID_SPKI_PIN_HASH"),
                        timeoutMs = 5000
                    )
                )
            } catch (_: org.holo.web.net.TlsNetworkClient.TofuPinMismatchException) {
                tofuMismatch = true
            }
            assertTrue(".onion HTTPS must still enforce SPKI TOFU pin verification", tofuMismatch)

            var clearnetRejected = false
            try {
                client.execute(
                    "https://127.0.0.1:${tlsBackend.localPort}/",
                    org.holo.web.net.TlsNetworkClient.RequestOptions(
                        dnsMode = BrowserPreferences.DnsMode.SYSTEM,
                        timeoutMs = 5000
                    )
                )
            } catch (_: javax.net.ssl.SSLException) {
                clearnetRejected = true
            }
            assertTrue("Clearnet HTTPS must keep strict PKI verification and reject self-signed certs", clearnetRejected)
        } finally {
            try { tlsBackend.close() } catch (_: Throwable) {}
            try { socksForward.close() } catch (_: Throwable) {}
            ksFile.delete()
            tTls.interrupt()
            tFwd.interrupt()
        }
    }
}



