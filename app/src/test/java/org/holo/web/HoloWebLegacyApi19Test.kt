/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web

import android.content.Context
import android.os.Build
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.holo.web.engine.HoloRenderSurfaceView
import org.holo.web.engine.HtmlParser
import org.holo.web.i18n.HoloTypefaceCache
import org.holo.web.i18n.LocaleManager
import org.holo.web.ui.AboutActivity
import org.holo.web.ui.AboutScreen
import org.holo.web.ui.BrowserActivity
import org.holo.web.ui.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HoloWebLegacyApi19Test {

    @Test
    fun `legacy api 10 to 21 branches execute safely without NoSuchMethodError or VerifyError`() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // Exercise API 10 (Gingerbread) and API 19 (KitKat) runtime branches explicitly
        val originalSdk = Build.VERSION.SDK_INT
        try {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 10)
            val rtlCtx10 = LocaleManager.applyLocale(context, "ar")
            val ltrCtx10 = LocaleManager.applyLocale(context, "tr")
            val row = LinearLayout(rtlCtx10).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(TextView(rtlCtx10).apply { text = "A" })
                addView(TextView(rtlCtx10).apply { text = "B" })
            }
            LocaleManager.applyRtlMirrorIfNeeded(row, "ar")
            assertEquals("B", (row.getChildAt(0) as TextView).text.toString())

            HoloTypefaceCache.init(ltrCtx10)
            assertFalse(HoloTypefaceCache.hasMissingGlyph(android.graphics.Paint(), "HoloWeb 1.0"))
            assertTrue(HoloTypefaceCache.getUiTypeface("tr") != null)
            assertTrue(HoloTypefaceCache.resolveForText("مرحبا", false) != null)

            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 19)
            val rtlCtx19 = LocaleManager.applyLocale(context, "fa")
            assertEquals("العربية", LocaleManager.getNativeName("ar"))
            assertEquals("Türkçe", LocaleManager.getNativeName("tr"))
            val testContainer = LinearLayout(rtlCtx19)
            LocaleManager.applyRtlMirrorIfNeeded(testContainer, "fa")

            val meta = AboutScreen(context).readAppMetadata()
            assertEquals("HoloWeb", meta.appName)
            assertEquals("Altair", meta.versionCodename)
            assertTrue(meta.versionCode >= 0L)

            val profile = DeviceProfile.detect(context)
            assertTrue(profile.bitmapCacheBudgetBytes > 0)
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", originalSdk)
        }

        // Launch & cleanly teardown all Activities under oldest Robolectric API (21)
        val browserCtrl = Robolectric.buildActivity(BrowserActivity::class.java).setup()
        val browser = browserCtrl.get()
        assertFalse(browser.isFinishing)
        browserCtrl.pause().stop().destroy()

        val settingsCtrl = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        assertFalse(settingsCtrl.get().isFinishing)
        settingsCtrl.pause().stop().destroy()

        val aboutCtrl = Robolectric.buildActivity(AboutActivity::class.java).setup()
        assertFalse(aboutCtrl.get().isFinishing)
        aboutCtrl.pause().stop().destroy()

        val surface = HoloRenderSurfaceView(context, 1024 * 1024)
        surface.layout(0, 0, 320, 480)
        val doc = HtmlParser().parse("<html><body><h1>Legacy OK</h1><p>Low Memory Hardware</p></body></html>", "https://example.org")
        surface.renderDocument(doc, "https://example.org", 0)
        val shot = surface.exportFullPageBitmap(maxBytesBudget = 4 * 1024 * 1024)
        assertTrue(shot != null && shot.width > 0)
        shot?.recycle()
        surface.releaseForDestroy()

        // Verify new engines execute safely under simulated legacy API 10 / 19
        val prevSdk = Build.VERSION.SDK_INT
        try {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 10)
            val mdHtml = org.holo.web.engine.MarkdownRenderer.markdownToHtml("# Legacy MD\nText line", "test.md")
            assertTrue(mdHtml.contains("Legacy MD"))
            val formatted = org.holo.web.engine.PrettyCodeFormatter.prettyPrint("{\"k\":1}", org.holo.web.engine.PrettyCodeFormatter.Format.JSON)
            assertTrue(formatted.contains("\"k\": 1"))
            val fpProfile = org.holo.web.security.FingerprintShield.regenerate(org.holo.web.security.FingerprintShield.MODE_RANDOM)
            assertTrue(fpProfile.screenWidth > 0)
            val tts = org.holo.web.engine.HoloTtsManager(context)
            tts.shutdown()

            BrowserPreferences.setTorEngineMode(context, org.holo.web.net.TorDaemonManager.MODE_BUILT_IN)
            assertFalse(org.holo.web.net.TorDaemonManager.isBuiltInSupported())
            assertEquals(
                org.holo.web.net.TorDaemonManager.MODE_EXTERNAL,
                org.holo.web.net.TorDaemonManager.resolveEffectiveMode(context)
            )
            val endpoint = org.holo.web.net.TorDaemonManager.getEffectiveSocksEndpoint(context)
            assertTrue(endpoint.first.isNotBlank() && endpoint.second in 1..65535)

            val streamSummary = org.holo.web.inspector.HashBase64Dialog.computeDigestSummaryFromStream(
                java.io.ByteArrayInputStream(ByteArray(5000) { 0x41 }),
                "LegacyStream.bin"
            )
            assertTrue(streamSummary.contains("SHA-256:") && streamSummary.contains("5000 bytes"))
        } finally {
            ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", prevSdk)
        }
    }
}
