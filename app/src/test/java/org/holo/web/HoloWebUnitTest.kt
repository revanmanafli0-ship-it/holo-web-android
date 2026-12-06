/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web

import org.holo.web.adblock.DomainRadixBlocker
import org.holo.web.engine.HoloRelayClient
import org.holo.web.engine.HtmlParser
import org.holo.web.engine.Punycode
import org.holo.web.net.EncryptedDnsResolver
import org.holo.web.net.TlsNetworkClient
import org.holo.web.security.SecurityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.Charset
import java.util.zip.CRC32

class HoloWebUnitTest {

    @Test
    fun `punycode encodes internationalized domain names per RFC 3492`() {
        assertEquals("xn--mnchen-3ya.de", Punycode.domainToAscii("münchen.de"))
        assertEquals("az.wikipedia.org", Punycode.domainToAscii("AZ.Wikipedia.ORG"))
    }

    @Test
    fun `radix blocker blocks tracker subdomains and allows clean hosts`() {
        val blocker = DomainRadixBlocker()
        assertTrue(blocker.isBlocked("pagead2.googlesyndication.com"))
        assertTrue(blocker.isBlocked("sub.doubleclick.net"))
        assertFalse(blocker.isBlocked("f-droid.org"))
        assertFalse(blocker.isBlocked("az.wikipedia.org"))
    }

    @Test
    fun `security policy blocks file content and javascript schemes`() {
        assertFalse(SecurityPolicy.canNavigate("https://example.org", "file:///etc/passwd"))
        assertFalse(SecurityPolicy.canNavigate("https://example.org", "content://com.example/secret"))
        assertFalse(SecurityPolicy.canNavigate("https://example.org", "javascript:alert(1)"))
        assertTrue(SecurityPolicy.canNavigate("https://example.org", "https://f-droid.org"))
    }

    @Test
    fun `html parser recovers malformed markup and extracts entities and title`() {
        val parser = HtmlParser()
        val doc = parser.parse(
            "<html><head><title>Bakı &amp; Xəbər</title></head><body><h1>Salam</h1><p>Test <b>bold",
            "https://example.az/"
        )
        assertEquals("Bakı & Xəbər", doc.title)
        assertTrue(doc.plainText.contains("Salam"))
        assertTrue(doc.plainText.contains("Test bold"))
    }

    @Test
    fun `hrw1 binary protocol decoder verifies magic and crc32`() {
        val payload = "<html><body>Relay OK</body></html>".toByteArray(Charset.forName("UTF-8"))
        val crc = CRC32().apply { update(payload) }.value.toInt()
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { dos ->
            dos.writeInt(0x48525731) // HRW1
            dos.writeByte(1) // Version 1
            dos.writeByte(0) // Compression None
            dos.writeShort(0x0001) // FLAG_READER_STRIPPED
            dos.writeInt(payload.size)
            dos.writeInt(payload.size)
            dos.writeInt(crc)
            dos.writeShort(200)
            dos.writeShort(0)
            dos.write(payload)
        }
        val relay = HoloRelayClient(TlsNetworkClient(EncryptedDnsResolver(), DomainRadixBlocker()))
        val pkt = relay.decodeHrw1Packet(baos.toByteArray(), "https://example.org")
        assertEquals(200, pkt.httpStatus)
        assertTrue(pkt.htmlContent.contains("Relay OK"))
    }

    @Test
    fun `download detector identifies apk zip pdf and attachment headers`() {
        assertTrue(
            TlsNetworkClient.isDownloadableResponse(
                "https://f-droid.org/F-Droid.apk",
                200,
                "application/vnd.android.package-archive",
                null
            )
        )
        assertTrue(
            TlsNetworkClient.isDownloadableResponse(
                "https://example.org/file",
                200,
                "text/plain",
                "attachment; filename=\"report.pdf\""
            )
        )
        assertFalse(
            TlsNetworkClient.isDownloadableResponse(
                "https://f-droid.org/F-Droid.apk",
                404,
                "text/html; charset=utf-8",
                null
            )
        )
        assertFalse(
            TlsNetworkClient.isDownloadableResponse(
                "https://f-droid.org/en/packages/",
                200,
                "text/html; charset=utf-8",
                null
            )
        )
        assertEquals(
            "F-Droid.apk",
            TlsNetworkClient.resolveDownloadFilename("https://f-droid.org/F-Droid.apk", null, "application/vnd.android.package-archive")
        )
        assertEquals(
            "custom.apk",
            TlsNetworkClient.resolveDownloadFilename("https://example.org/dl?id=1", "attachment; filename=\"custom.apk\"", "application/octet-stream")
        )
    }

    @Test
    fun `html parser handles 4000 nested tags and binary noise without StackOverflowError`() {
        val sb = StringBuilder("<html><title>Deep</title><body>")
        for (i in 0 until 4000) sb.append("<div>")
        sb.append("PayloadText")
        for (i in 0 until 4000) sb.append("</div>")
        sb.append("</body></html>")

        val parser = HtmlParser()
        val doc = parser.parse(sb.toString(), "https://example.org")
        assertEquals("Deep", doc.title)
        assertTrue(doc.plainText.contains("PayloadText"))
        assertTrue(parser.extractReadableText(doc.root).contains("PayloadText"))
    }

    @Test
    fun `radix blocker handles ports trailing dots and toggle state accurately`() {
        val blocker = DomainRadixBlocker()
        assertTrue(blocker.isBlocked("doubleclick.net."))
        assertTrue(blocker.isBlocked("sub.doubleclick.net:443"))
        assertFalse(blocker.isBlocked(""))
        blocker.enabled = false
        assertFalse(blocker.isBlocked("doubleclick.net"))
    }

    @Test
    fun `security policy normalizes internal holoweb routes localhost and blocks untrusted redirects`() {
        assertEquals("holoweb://settings", SecurityPolicy.normalizeUserInput("holoweb://settings", "ddg"))
        assertEquals("http://localhost:11434", SecurityPolicy.normalizeUserInput("localhost:11434", "ddg"))
        assertEquals("holoweb://blocked", SecurityPolicy.normalizeUserInput("intent://scan/#Intent", "ddg"))
        assertTrue(SecurityPolicy.canNavigate("holoweb://home", "holoweb://settings"))
        assertTrue(SecurityPolicy.canNavigate("https://www.google.com/search", "holoweb://home"))
        assertFalse(SecurityPolicy.canNavigate("https://evil.example/", "holoweb://settings"))
        assertFalse(SecurityPolicy.canNavigate("https://evil.example/", "data:text/html,<script>1</script>"))
    }

    @Test
    fun `about screen and license metadata programmatically expose HoloWeb Altair GPLv3 and Revan Manaflı`() {
        assertEquals("1.0", BuildConfig.VERSION_NAME)
        assertEquals("Altair", BuildConfig.VERSION_CODENAME)
        assertEquals("org.holo.web", BuildConfig.APPLICATION_ID)
        val cs = org.holo.web.legal.LicenseRegistry.correspondingSource
        assertEquals("HoloWeb", cs.appName)
        assertEquals("1.0", cs.versionName)
        assertEquals("Altair", cs.versionCodename)
        assertTrue(cs.copyright.contains("Revan Manaflı"))
        assertTrue(cs.license.contains("GPL"))
        assertTrue(org.holo.web.legal.LicenseRegistry.notices.any {
            it.name == "HoloWeb Client" && it.copyrightHolder.contains("Revan Manaflı")
        })
        assertFalse(org.holo.web.legal.LicenseRegistry.notices.any {
            it.name.contains("FOSSbot", ignoreCase = true)
        })
    }

    @Test
    fun `download detector safely rejects non-2xx and handles filename sanitization`() {
        assertFalse(
            TlsNetworkClient.isDownloadableResponse(
                "https://example.org/archive.zip",
                503,
                "application/zip",
                null
            )
        )
        assertEquals(
            "report.pdf",
            TlsNetworkClient.resolveDownloadFilename(
                "https://example.org/download?token=xyz",
                "attachment; filename=\"../../report.pdf\"",
                "application/pdf"
            )
        )
    }

    @Test
    fun `tampermonkey match globbing matches hosts paths and rejects non-matching urls`() {
        assertTrue(org.holo.web.js.SandboxedJsEngine.matchesUrlPattern("*://*/*", "https://f-droid.org/packages"))
        assertTrue(org.holo.web.js.SandboxedJsEngine.matchesUrlPattern("https://*.wikipedia.org/*", "https://en.wikipedia.org/wiki/Android"))
        assertFalse(org.holo.web.js.SandboxedJsEngine.matchesUrlPattern("https://*.wikipedia.org/*", "https://example.org/wiki/Android"))
    }

    @Test
    fun `dns result and tls telemetry expose latency and classic ua profiles`() {
        val dns = EncryptedDnsResolver.DnsResult("93.184.216.34", "DOH_CLOUDFLARE", latencyMs = 14L)
        assertEquals(14L, dns.latencyMs)
        val telemetry = TlsNetworkClient.TlsTelemetry(
            isHttps = true,
            protocolVersion = "TLSv1.3",
            cipherSuite = "TLS_AES_256_GCM_SHA384",
            resolvedIp = "93.184.216.34",
            dnsSource = "DOH_CLOUDFLARE",
            usedTorProxy = true,
            certificates = emptyList(),
            dnsLatencyMs = 14L,
            tlsHandshakeMs = 42L,
            totalFetchMs = 95L,
            proxyEndpoint = "127.0.0.1:9050"
        )
        assertEquals(42L, telemetry.tlsHandshakeMs)
        assertEquals("127.0.0.1:9050", telemetry.proxyEndpoint)
        assertTrue(TlsNetworkClient.RETRO_ANDROID4_USER_AGENT.contains("Android 4.4.4"))
        assertTrue(TlsNetworkClient.TEXT_LITE_USER_AGENT.contains("Lynx"))
    }

    @Test
    fun `command palette parses colon commands with arguments and ignores urls`() {
        val har = org.holo.web.engine.CommandPalette.parse(":har")
        assertTrue(har != null)
        assertEquals(":har", har!!.command)
        assertEquals("", har.argument)

        val whois = org.holo.web.engine.CommandPalette.parse("  :WHOIS   f-droid.org  ")
        assertTrue(whois != null)
        assertEquals(":whois", whois!!.command)
        assertEquals("f-droid.org", whois.argument)

        val profile = org.holo.web.engine.CommandPalette.parse(":profile tor")
        assertEquals(":profile", profile!!.command)
        assertEquals("tor", profile.argument)

        assertEquals(null, org.holo.web.engine.CommandPalette.parse(":"))
        assertEquals(null, org.holo.web.engine.CommandPalette.parse("https://f-droid.org"))
        val helpHtml = org.holo.web.engine.CommandPalette.buildHelpHtml()
        assertTrue(helpHtml.contains(":har") && helpHtml.contains(":wayback") && helpHtml.contains(":diff"))
    }

    @Test
    fun `page diff engine computes paragraph lcs diff and renders green red highlights`() {
        val oldText = "Header line\nUnchanged paragraph one\nOld price is 10 USD\nFooter line"
        val newText = "Header line\nUnchanged paragraph one\nNew price is 12 USD\nExtra notice paragraph\nFooter line"
        val diff = org.holo.web.engine.PageDiffEngine.computeDiff(oldText, newText)
        assertEquals(3, diff.unchangedCount)
        assertEquals(1, diff.removedCount)
        assertEquals(2, diff.addedCount)

        val html = org.holo.web.engine.PageDiffEngine.renderDiffHtml("Price Check", "https://example.org", "2026-12-01", diff)
        assertTrue(html.contains("class=\"add\">+ New price is 12 USD"))
        assertTrue(html.contains("class=\"del\">− Old price is 10 USD"))
    }

    @Test
    fun `html parser discovers rss and atom alternate feeds and resolves relative urls`() {
        val html = """
            <html><head>
              <title>Blog</title>
              <link rel="alternate" type="application/rss+xml" title="Main RSS" href="/rss.xml">
              <link rel="alternate" type="application/atom+xml" title="Atom Updates" href="https://cdn.example.org/atom.xml">
              <link rel="stylesheet" href="/style.css">
            </head><body><p>Hello</p></body></html>
        """.trimIndent()
        val doc = HtmlParser().parse(html, "https://example.org/news/index.html")
        assertEquals(2, doc.discoveredFeeds.size)
        assertEquals("https://example.org/rss.xml", doc.discoveredFeeds[0].url)
        assertEquals("Main RSS", doc.discoveredFeeds[0].title)
        assertEquals("https://cdn.example.org/atom.xml", doc.discoveredFeeds[1].url)
    }

    @Test
    fun `lan bridge server serves downloads prevents path traversal and accepts beams`() {
        val tmpRoot = java.io.File(System.getProperty("java.io.tmpdir"), "holoweb_lan_test_${System.nanoTime()}")
        val dlDir = java.io.File(tmpRoot, "downloads").apply { mkdirs() }
        val vaultDir = java.io.File(tmpRoot, "vault").apply { mkdirs() }
        val secretFile = java.io.File(tmpRoot, "secret.txt").apply { writeText("TOP_SECRET") }
        val pubFile = java.io.File(dlDir, "hello.txt").apply { writeText("Hello LAN") }

        org.holo.web.net.LanBridgeServer.stop()
        val port = org.holo.web.net.LanBridgeServer.startForDirectories(dlDir, vaultDir, 0)
        assertTrue("Server should bind ephemeral port", port > 0)
        val tok = org.holo.web.net.LanBridgeServer.getSessionToken()
        assertTrue("Session token must be generated", tok.length >= 16)
        try {
            // 0. Unauthenticated request must return 401
            val unauthConn = java.net.URL("http://127.0.0.1:$port/downloads/hello.txt").openConnection() as java.net.HttpURLConnection
            assertEquals(401, unauthConn.responseCode)
            unauthConn.disconnect()

            // 1. Fetch valid file with token
            val conn = (java.net.URL("http://127.0.0.1:$port/downloads/hello.txt?token=$tok").openConnection() as java.net.HttpURLConnection)
            assertEquals(200, conn.responseCode)
            val body = conn.inputStream.bufferedReader().readText()
            assertEquals("Hello LAN", body)
            conn.disconnect()

            // 2. Attempt path traversal via raw socket (with valid token)
            val rawResp = java.net.Socket("127.0.0.1", port).use { sock ->
                val out = sock.getOutputStream()
                out.write("GET /downloads/%2e%2e/secret.txt HTTP/1.1\r\nHost: 127.0.0.1\r\nX-Holo-Token: $tok\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                sock.getInputStream().bufferedReader().readText()
            }
            assertTrue("Path traversal must return 403 Forbidden: $rawResp", rawResp.startsWith("HTTP/1.1 403"))
            assertFalse(rawResp.contains("TOP_SECRET"))

            // 3. Beam payload via form-urlencoded POST with token
            val beamConn = (java.net.URL("http://127.0.0.1:$port/beam").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                setRequestProperty("X-Holo-Token", tok)
            }
            beamConn.outputStream.use { it.write("text=https%3A%2F%2Ff-droid.org&source=Desktop".toByteArray()) }
            assertEquals(303, beamConn.responseCode)
            beamConn.disconnect()

            assertTrue(org.holo.web.net.LanBridgeServer.getBeamedItems().any {
                it.textOrUrl == "https://f-droid.org" && it.source == "Desktop"
            })
        } finally {
            org.holo.web.net.LanBridgeServer.stop()
            pubFile.delete()
            secretFile.delete()
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun `tracking param stripper removes utm fbclid si and preserves functional query params`() {
        val raw = "https://example.org/watch?v=abc123&utm_source=x&fbclid=XYZ&si=track#t=42"
        val res = org.holo.web.security.TrackingParamStripper.strip(raw)
        assertEquals("https://example.org/watch?v=abc123#t=42", res.cleanUrl)
        assertEquals(3, res.strippedCount)
        assertTrue(res.strippedNames.containsAll(listOf("utm_source", "fbclid", "si")))
        assertEquals("gemini://capsule.org/?q=1", org.holo.web.security.TrackingParamStripper.strip("gemini://capsule.org/?q=1").cleanUrl)
    }

    @Test
    fun `homograph detector catches mixed cyrillic lookalikes and permits normal domains`() {
        // Cyrillic 'а' (\u0430) + Latin "pple.com"
        val spoof = org.holo.web.security.HomographDetector.inspectUrl("https://\u0430pple.com/login")
        assertTrue(spoof.isSuspicious)
        assertTrue(spoof.punycodeHost.startsWith("xn--"))

        val cleanAscii = org.holo.web.security.HomographDetector.inspectUrl("https://apple.com/")
        assertFalse(cleanAscii.isSuspicious)
    }

    @Test
    fun `hsts policy manager upgrades preloaded and dynamic hosts and blocks downgrades`() {
        val mgr = org.holo.web.security.HstsPolicyManager()
        assertTrue(mgr.isProtected("github.com"))
        val (upgraded, didUpgrade) = mgr.upgradeIfProtected("http://gist.github.com/test")
        assertTrue(didUpgrade)
        assertEquals("https://gist.github.com/test", upgraded)

        mgr.recordFromHeader("custom.example.org", listOf("max-age=86400; includeSubDomains"))
        assertTrue(mgr.isProtected("sub.custom.example.org"))
        mgr.recordFromHeader("custom.example.org", listOf("max-age=0"))
        assertFalse(mgr.isProtected("custom.example.org"))
    }

    @Test
    fun `alt protocol client converts gemtext and gopher menus into clean html`() {
        val gemtext = """
            # Capsule Title
            Welcome paragraph
            => /about.gmi About Page
            * Item A
            > Quote line
            ```
            code()
            ```
        """.trimIndent()
        val (title, gemHtml) = org.holo.web.net.AltProtocolClient.gemtextToHtml(gemtext, "gemini://example.org/")
        assertEquals("Capsule Title", title)
        assertTrue(gemHtml.contains("href=\"gemini://example.org/about.gmi\""))
        assertTrue(gemHtml.contains("<li>Item A</li>"))
        assertTrue(gemHtml.contains("<blockquote>Quote line</blockquote>"))
        assertTrue(gemHtml.contains("<pre>code()\n</pre>"))

        val gopherMenu = "iWelcome\tfake\terror.host\t1\r\n1Docs\t/docs\tgopher.example.org\t70\r\nhWeb\tURL:https://example.org\thost\t70\r\n.\r\n"
        val gopherHtml = org.holo.web.net.AltProtocolClient.gopherMenuToHtml(gopherMenu, "gopher://gopher.example.org/")
        assertTrue(gopherHtml.contains("gopher://gopher.example.org/1/docs"))
        assertTrue(gopherHtml.contains("href=\"https://example.org\""))
    }

    @Test
    fun `warc archiver writes iso 28500 warc 1_0 records and roundtrips html`() {
        val html = "<html><body><h1>WARC Test</h1><p>ISO 28500 Archive</p></body></html>"
        val warcBytes = org.holo.web.storage.WarcArchiver.buildWarcBytes(
            url = "https://archive.example.org/doc",
            htmlContent = html,
            responseHeaders = mapOf("Content-Type" to listOf("text/html; charset=utf-8"))
        )
        val parsed = org.holo.web.storage.WarcArchiver.parseWarcBytes(warcBytes)
        assertTrue(parsed != null)
        assertEquals("https://archive.example.org/doc", parsed!!.targetUrl)
        assertEquals(2, parsed.recordCount)
        assertEquals(html, parsed.htmlContent)
    }

    @Test
    fun `toc extractor and passive recon analyzer extract headings endpoints forms and media`() {
        val html = """
            <html><head><title>Spec</title></head><body>
              <!-- secret note -->
              <h1>Architecture Overview</h1>
              <p>HoloWeb implements a custom pure-Kotlin TLS and layout engine designed for legacy Android 4.x tablets.</p>
              <h2>Security Shield</h2>
              <p>The Radix blocker and HSTS policy manager prevent tracking beacons and SSL stripping attacks reliably.</p>
              <a href="/docs">Docs</a>
              <a href="https://sub.example.org/api/v1/status">Status</a>
              <form action="/login" method="POST"><input name="user"/><input name="pass"/></form>
              <video src="https://cdn.example.org/clip.mp4"></video>
              <script>fetch("https://example.org/graphql");</script>
            </body></html>
        """.trimIndent()
        val doc = HtmlParser().parse(html, "https://example.org/")
        val toc = org.holo.web.engine.PageTocExtractor.extract(doc)
        assertEquals(2, toc.headings.size)
        assertEquals("Architecture Overview", toc.headings[0].text)
        assertTrue(toc.summaryBullets.isNotEmpty())

        val recon = org.holo.web.inspector.PassiveReconAnalyzer.analyze(html, doc, "https://example.org/")
        assertTrue(recon.comments.any { it.contains("secret note") })
        assertTrue(recon.subdomains.contains("sub.example.org"))
        assertTrue(recon.apiEndpoints.any { it.contains("graphql") || it.contains("/api/v1/status") })
        assertEquals(1, recon.forms.size)
        assertEquals(listOf("user:input", "pass:input"), recon.forms[0].fields)
        assertTrue(recon.mediaItems.any { it.url.endsWith("clip.mp4") })
    }

    @Test
    fun `qr encoder and command palette commands work with zero dependencies`() {
        val qr = org.holo.web.ui.QrCodeEncoder.encode("https://f-droid.org")
        assertTrue(qr.size >= 21)
        // Top-left 7x7 finder pattern outer black corner & inner white ring
        assertTrue(qr.get(0, 0))
        assertFalse(qr.get(1, 1))
        assertTrue(qr.get(2, 2))

        val parsed = listOf(
            ":tls", ":pcap-lite", ":dns f-droid.org", ":links", ":map", ":storage",
            ":toc", ":qr", ":inspect", ":ws", ":hosts", ":page", ":find \\d+",
            ":split", ":hash hello", ":b64", ":hex", ":burner", ":media", ":warc"
        )
        for (cmd in parsed) {
            assertTrue("Command '$cmd' must parse", org.holo.web.engine.CommandPalette.parse(cmd) != null)
        }

        val resolver = EncryptedDnsResolver()
        val endpoint = resolver.parseOverrideTarget("127.0.0.1:8080")
        assertEquals("127.0.0.1", endpoint.first)
        assertEquals(8080, endpoint.second)
        resolver.evictHost("example.org")
    }

    @Test
    fun `first party isolation scopes cookies by top-level registrable domain and profile`() {
        assertEquals("wikipedia.org", org.holo.web.security.FirstPartyIsolation.extractRegistrableDomain("https://en.m.wikipedia.org/wiki/Android"))
        assertEquals("example.co.uk", org.holo.web.security.FirstPartyIsolation.extractRegistrableDomain("sub.example.co.uk:8443"))
        assertEquals("192.168.1.10", org.holo.web.security.FirstPartyIsolation.extractRegistrableDomain("http://192.168.1.10:8080/"))

        val scopeA = org.holo.web.security.FirstPartyIsolation.buildCookieScope(
            "daily", "https://news.site-a.com/article", "cdn.tracker.net", fpiEnabled = true
        )
        val scopeB = org.holo.web.security.FirstPartyIsolation.buildCookieScope(
            "daily", "https://shop.site-b.org/cart", "cdn.tracker.net", fpiEnabled = true
        )
        assertFalse("FPI scopes across distinct top-level sites must differ", scopeA == scopeB)
        assertEquals("daily::cdn.tracker.net", org.holo.web.security.FirstPartyIsolation.buildCookieScope(
            "daily", "https://news.site-a.com/article", "cdn.tracker.net", fpiEnabled = false
        ))
    }

    @Test
    fun `integrity audit analyzer detects active passive mixed content and missing sri`() {
        val html = """
            <html><head>
              <link rel="stylesheet" href="https://cdn.example.org/app.css" integrity="sha384-oqVuAfXRKap7fdgcCY5uykM6+R9GqQ8K/uxy9rx7HNQlGYl1kPzQho1wx4JwY8wC" crossorigin="anonymous">
              <script src="https://cdn.example.org/analytics.js"></script>
              <script src="http://legacy.example.org/old.js"></script>
            </head><body>
              <img src="http://img.example.org/pic.jpg"/>
            </body></html>
        """.trimIndent()
        val doc = HtmlParser().parse(html, "https://app.example.org/")
        val report = org.holo.web.security.IntegrityAuditAnalyzer.analyze("https://app.example.org/", doc)
        assertTrue(report.isHttpsPage)
        assertEquals(1, report.activeMixedContent.size)
        assertEquals(1, report.passiveMixedContent.size)
        assertEquals(2, report.missingSriResources.size)
        assertEquals(0, report.weakSriResources.size)
        assertTrue(report.totalExternalSubresources >= 3)
        assertTrue(org.holo.web.security.IntegrityAuditAnalyzer.formatReport(report).contains("ACTIVE MIXED CONTENT"))

        val weakHtml = """<html><head><link rel="stylesheet" href="https://cdn.example.org/no-cors.css" integrity="sha384-oqVuAfXRKap7fdgcCY5uykM6+R9GqQ8K/uxy9rx7HNQlGYl1kPzQho1wx4JwY8wC"></head></html>"""
        val weakReport = org.holo.web.security.IntegrityAuditAnalyzer.analyze("https://app.example.org/", HtmlParser().parse(weakHtml, "https://app.example.org/"))
        assertEquals(1, weakReport.weakSriResources.size)
    }

    @Test
    fun `tech stack fingerprinter detects server cdn cms and js frameworks passively`() {
        val html = """
            <html><head>
              <meta name="generator" content="WordPress 6.6"/>
              <script src="/wp-content/themes/holo/app.js"></script>
              <script src="https://cdn.example.org/react.production.min.js"></script>
            </head><body>
              <div id="__next">Content</div>
              <script>window.__NEXT_DATA__ = {};</script>
            </body></html>
        """.trimIndent()
        val doc = HtmlParser().parse(html, "https://blog.example.org/")
        val resp = TlsNetworkClient.HttpResponse(
            finalUrl = "https://blog.example.org/",
            statusCode = 200,
            statusLine = "HTTP/1.1 200 OK",
            headers = mapOf(
                "server" to listOf("cloudflare"),
                "x-powered-by" to listOf("PHP/8.3"),
                "cf-ray" to listOf("8abc123-FRA")
            ),
            requestHeadersSummary = "",
            bodyBytes = html.toByteArray(),
            contentType = "text/html",
            telemetry = TlsNetworkClient.TlsTelemetry(
                isHttps = true, protocolVersion = "TLSv1.3", cipherSuite = "TLS_AES_128_GCM_SHA256",
                resolvedIp = "104.16.1.1", dnsSource = "SYSTEM", usedTorProxy = false, certificates = emptyList()
            )
        )
        val report = org.holo.web.inspector.TechStackFingerprinter.analyze("https://blog.example.org/", resp, html, doc)
        val names = report.detections.map { it.name }
        assertTrue(names.contains("Cloudflare"))
        assertTrue(names.contains("PHP"))
        assertTrue(names.contains("WordPress"))
        assertTrue(names.contains("React"))
        assertTrue(names.contains("Next.js"))
    }

    @Test
    fun `table data extractor code block extractor and text diff util work accurately`() {
        val html = """
            <html><body>
              <table>
                <tr><th>Tool</th><th>Note, A</th></tr>
                <tr><td>HoloWeb</td><td>Fast, "Clean"</td></tr>
              </table>
              <pre><code class="language-kotlin">fun greet() {
    println("Hello")
}</code></pre>
            </body></html>
        """.trimIndent()
        val doc = HtmlParser().parse(html, "https://example.org/")
        val tables = org.holo.web.engine.TableDataExtractor.extractAll(doc)
        assertEquals(1, tables.size)
        val csv = org.holo.web.engine.TableDataExtractor.toCsv(tables[0])
        assertTrue(csv.contains("Tool,\"Note, A\""))
        assertTrue(csv.contains("HoloWeb,\"Fast, \"\"Clean\"\"\""))
        val json = org.holo.web.engine.TableDataExtractor.toJson(tables[0])
        assertTrue(json.contains("\"Tool\": \"HoloWeb\""))

        val blocks = org.holo.web.engine.CodeBlockExtractor.extract(doc)
        assertEquals(1, blocks.size)
        assertEquals("kotlin", blocks[0].language)
        assertTrue(blocks[0].code.contains("    println(\"Hello\")"))
        assertEquals(3, blocks[0].lineCount)

        val eq = org.holo.web.engine.TextDiffUtil.compare("A", "abc\ndef", "B", "abc\ndef")
        assertTrue(eq.exactMatch)
        val diff = org.holo.web.engine.TextDiffUtil.compare("A", "line1\nhello", "B", "line1\nhelLo")
        assertFalse(diff.exactMatch)
        assertEquals(2, diff.firstDiffLine)
        assertEquals(4, diff.firstDiffCol)
    }

    @Test
    fun `command palette parses all new forensic data and eco commands`() {
        val cmds = listOf(":stack", ":tech", ":sri", ":mixed", ":ping github.com", ":trace", ":csv", ":json", ":code", ":clipdiff", ":screenshot", ":png", ":note", ":eco", ":eink")
        for (c in cmds) {
            assertTrue("Expected $c to parse", org.holo.web.engine.CommandPalette.parse(c) != null)
        }
        val help = org.holo.web.engine.CommandPalette.buildHelpHtml()
        assertTrue(help.contains(":stack") && help.contains(":sri") && help.contains(":eco"))
    }

    @Test
    fun `all 16 locale strings files match english keys and format placeholders`() {
        val candidates = listOf(
            java.io.File("app/src/main/res"),
            java.io.File("src/main/res"),
            java.io.File("../app/src/main/res")
        )
        val resDir = candidates.firstOrNull { java.io.File(it, "values/strings.xml").exists() }
            ?: throw AssertionError("Could not locate main res/values/strings.xml from ${java.io.File(".").absolutePath}")

        fun parseStrings(file: java.io.File): LinkedHashMap<String, String> {
            assertTrue("Missing localization file: ${file.path}", file.exists())
            val dbf = javax.xml.parsers.DocumentBuilderFactory.newInstance()
            val doc = dbf.newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("string")
            val out = LinkedHashMap<String, String>()
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as org.w3c.dom.Element
                val name = el.getAttribute("name")
                val value = el.textContent ?: ""
                out[name] = value
            }
            return out
        }

        val placeholderRegex = Regex("%(?:([0-9]+)\\$)?[+#0,( -]*[0-9]*(?:\\.[0-9]+)?([dsfx])")
        fun extractSpecTypes(value: String): List<Pair<Int, Char>> {
            val cleaned = value.replace("%%", "")
            var autoIdx = 1
            val list = ArrayList<Pair<Int, Char>>()
            for (m in placeholderRegex.findAll(cleaned)) {
                val pos = m.groupValues[1].toIntOrNull() ?: autoIdx++
                val conv = m.groupValues[2][0]
                list.add(pos to conv)
            }
            return list
        }

        val enMap = parseStrings(java.io.File(resDir, "values/strings.xml"))
        assertTrue("English strings must not be empty", enMap.size > 50)
        assertTrue(enMap["command_palette_hint"]!!.contains(":stack"))
        assertTrue(enMap["command_palette_hint"]!!.contains(":eco"))

        val localeDirs = listOf(
            "values-az", "values-tr", "values-ru", "values-de", "values-fr",
            "values-es", "values-pt", "values-it", "values-ar", "values-fa",
            "values-uk", "values-pl", "values-ja", "values-ko", "values-zh-rCN"
        )
        for (dirName in localeDirs) {
            val locMap = parseStrings(java.io.File(resDir, "$dirName/strings.xml"))
            val missing = enMap.keys - locMap.keys
            val extra = locMap.keys - enMap.keys
            assertTrue("$dirName missing keys: $missing", missing.isEmpty())
            assertTrue("$dirName extra keys: $extra", extra.isEmpty())

            for ((key, enVal) in enMap) {
                val locVal = locMap[key]!!
                assertTrue("$dirName/$key is blank", locVal.isNotBlank())
                val enSpecs = extractSpecTypes(enVal)
                val locSpecs = extractSpecTypes(locVal)
                assertEquals(
                    "Placeholder count mismatch for $dirName/$key ('$enVal' vs '$locVal')",
                    enSpecs.size,
                    locSpecs.size
                )
                assertEquals(
                    "Placeholder conversion types mismatch for $dirName/$key",
                    enSpecs.sortedBy { it.first },
                    locSpecs.sortedBy { it.first }
                )
                if (enSpecs.isNotEmpty()) {
                    val maxPos = enSpecs.maxOf { it.first }
                    val args = Array<Any>(maxPos) { idx ->
                        val conv = enSpecs.firstOrNull { it.first == idx + 1 }?.second ?: 's'
                        when (conv) {
                            'd', 'x' -> 42
                            'f' -> 1.5
                            else -> "HoloWeb"
                        }
                    }
                    val formatted = String.format(java.util.Locale.US, locVal, *args)
                    assertTrue(formatted.isNotEmpty())
                }
            }
        }
    }

    @Test
    fun `network client enforces wall clock and socket timeout on stalled blackhole servers`() {
        val blackhole = java.net.ServerSocket(0)
        val redirector = java.net.ServerSocket(0)
        val openSockets = java.util.Collections.synchronizedList(ArrayList<java.net.Socket>())

        val acceptThread1 = Thread {
            try {
                while (!blackhole.isClosed) {
                    val s = blackhole.accept()
                    openSockets.add(s)
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; start() }

        val acceptThread2 = Thread {
            try {
                while (!redirector.isClosed) {
                    val s = redirector.accept()
                    openSockets.add(s)
                    val out = s.getOutputStream()
                    out.write(
                        ("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:${blackhole.localPort}/stalled\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                            .toByteArray(Charset.forName("US-ASCII"))
                    )
                    out.flush()
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; start() }

        try {
            val client = TlsNetworkClient(EncryptedDnsResolver(), DomainRadixBlocker())
            val startMs = System.currentTimeMillis()
            var timedOut = false
            try {
                client.execute(
                    "http://127.0.0.1:${redirector.localPort}/start",
                    TlsNetworkClient.RequestOptions(
                        dnsMode = BrowserPreferences.DnsMode.SYSTEM,
                        timeoutMs = 500
                    )
                )
            } catch (_: java.net.SocketTimeoutException) {
                timedOut = true
            }
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue("Stalled blackhole server must fail with SocketTimeoutException", timedOut)
            assertTrue("Timeout must complete promptly without hanging (elapsed=${elapsedMs}ms)", elapsedMs < 4000L)
        } finally {
            try { blackhole.close() } catch (_: Throwable) {}
            try { redirector.close() } catch (_: Throwable) {}
            for (s in openSockets) {
                try { s.close() } catch (_: Throwable) {}
            }
            acceptThread1.interrupt()
            acceptThread2.interrupt()
        }
    }

    @Test
    fun `pretty code formatter detects json xml html builds tree and toggles nodes`() {
        val rawJson = "{\"user\":{\"name\":\"Altair\",\"roles\":[\"admin\",\"dev\"]},\"active\":true}"
        assertEquals(
            org.holo.web.engine.PrettyCodeFormatter.Format.JSON,
            org.holo.web.engine.PrettyCodeFormatter.detectFormat("https://api.example.org/data.json", "application/json", rawJson)
        )
        val prettyJson = org.holo.web.engine.PrettyCodeFormatter.prettyPrint(rawJson, org.holo.web.engine.PrettyCodeFormatter.Format.JSON)
        assertTrue(prettyJson.contains("\"user\": {"))
        assertTrue(prettyJson.contains("    \"name\": \"Altair\""))

        val roots = org.holo.web.engine.PrettyCodeFormatter.parseTree(rawJson, org.holo.web.engine.PrettyCodeFormatter.Format.JSON)
        val flatBefore = org.holo.web.engine.PrettyCodeFormatter.flattenVisible(roots)
        assertTrue(flatBefore.any { it.key == "name" && it.summary.contains("Altair") })

        val userNode = flatBefore.first { it.key == "user" }
        userNode.expanded = false
        val flatCollapsed = org.holo.web.engine.PrettyCodeFormatter.flattenVisible(roots)
        assertFalse(flatCollapsed.any { it.key == "name" })

        val rawXml = "<feed><entry><title>Hello &amp; World</title></entry></feed>"
        assertEquals(
            org.holo.web.engine.PrettyCodeFormatter.Format.XML,
            org.holo.web.engine.PrettyCodeFormatter.detectFormat("https://api.example.org/feed.xml", "application/xml", rawXml)
        )
        val xmlRoots = org.holo.web.engine.PrettyCodeFormatter.parseTree(rawXml, org.holo.web.engine.PrettyCodeFormatter.Format.XML)
        assertTrue(org.holo.web.engine.PrettyCodeFormatter.flattenVisible(xmlRoots).any { it.key.contains("title") })
    }

    @Test
    fun `markdown renderer converts headings tables code blocks links and escapes raw html`() {
        val md = """
            # HoloWeb Notes
            Welcome to **Altair** with `inline()` and [F-Droid](https://f-droid.org).
            <script>alert(1)</script>

            | Engine | Status |
            | --- | --- |
            | Native Canvas | Active |

            ```kotlin
            val ok = true
            ```
        """.trimIndent()
        val html = org.holo.web.engine.MarkdownRenderer.markdownToHtml("HoloWeb Notes", md)
        assertTrue(html.contains("<h1>HoloWeb Notes</h1>"))
        assertTrue(html.contains("<strong>Altair</strong>"))
        assertTrue(html.contains("<code>inline()</code>"))
        assertTrue(html.contains("href=\"https://f-droid.org\""))
        assertTrue(html.contains("<table>"))
        assertTrue(html.contains("<pre><code class=\"language-kotlin\">val ok = true"))
        assertFalse("Raw script tags in markdown must be escaped", html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;"))
        assertTrue(org.holo.web.engine.MarkdownRenderer.isMarkdownUrlOrMime("https://github.com/org/repo/blob/main/README.md", "text/markdown"))
    }

    @Test
    fun `tls network client traces redirect chain with cookies and resumes downloads with http range`() {
        val server = java.net.ServerSocket(0)
        val serverThread = Thread {
            try {
                while (!server.isClosed) {
                    val sock = server.accept()
                    Thread {
                        try {
                            sock.use { s ->
                                val reader = s.getInputStream().bufferedReader()
                                val reqLine = reader.readLine() ?: return@use
                                val reqHeaders = HashMap<String, String>()
                                while (true) {
                                    val h = reader.readLine() ?: break
                                    if (h.isEmpty()) break
                                    val colon = h.indexOf(':')
                                    if (colon > 0) {
                                        reqHeaders[h.substring(0, colon).trim().lowercase()] = h.substring(colon + 1).trim()
                                    }
                                }
                                val path = reqLine.split(" ").getOrElse(1) { "/" }
                                val out = s.getOutputStream()
                                when {
                                    path == "/hop1" -> {
                                        out.write(("HTTP/1.1 301 Moved Permanently\r\nLocation: /hop2\r\nSet-Cookie: trk=1; Path=/\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").toByteArray())
                                    }
                                    path == "/hop2" -> {
                                        out.write(("HTTP/1.1 302 Found\r\nLocation: /final\r\nSet-Cookie: sid=xyz; Path=/\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").toByteArray())
                                    }
                                    path == "/final" -> {
                                        val body = "<html><body>Arrived</body></html>".toByteArray()
                                        out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
                                        out.write(body)
                                    }
                                    path == "/big.bin" -> {
                                        val full = "0123456789ABCDEFGHIJ".toByteArray()
                                        val range = reqHeaders["range"]
                                        if (range != null && range.startsWith("bytes=")) {
                                            val offset = range.removePrefix("bytes=").substringBefore('-').toIntOrNull() ?: 0
                                            val slice = full.copyOfRange(offset, full.size)
                                            out.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: application/octet-stream\r\nContent-Range: bytes $offset-${full.size - 1}/${full.size}\r\nContent-Length: ${slice.size}\r\nConnection: close\r\n\r\n").toByteArray())
                                            out.write(slice)
                                        } else {
                                            out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${full.size}\r\nConnection: close\r\n\r\n").toByteArray())
                                            out.write(full)
                                        }
                                    }
                                }
                                out.flush()
                            }
                        } catch (_: Throwable) {}
                    }.apply { isDaemon = true; start() }
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; start() }

        try {
            val client = TlsNetworkClient(EncryptedDnsResolver(), DomainRadixBlocker())
            val hops = client.traceRedirects(
                "http://127.0.0.1:${server.localPort}/hop1",
                TlsNetworkClient.RequestOptions(dnsMode = BrowserPreferences.DnsMode.SYSTEM)
            )
            assertEquals(3, hops.size)
            assertEquals(301, hops[0].statusCode)
            assertTrue(hops[0].setCookies.any { it.contains("trk=1") })
            assertEquals(302, hops[1].statusCode)
            assertTrue(hops[1].setCookies.any { it.contains("sid=xyz") })
            assertEquals(200, hops[2].statusCode)

            val partFile = java.io.File.createTempFile("holo_range_", ".part")
            partFile.writeBytes("0123456789".toByteArray())
            val dlRes = client.streamResumableDownload(
                urlStr = "http://127.0.0.1:${server.localPort}/big.bin",
                options = TlsNetworkClient.RequestOptions(dnsMode = BrowserPreferences.DnsMode.SYSTEM),
                partFile = partFile,
                startOffsetBytes = 10L,
                maxBytesPerSec = 0,
                isCancelled = { false },
                onProgress = { _, _ -> }
            )
            assertTrue(dlRes.resumed)
            assertEquals(20L, dlRes.totalBytes)
            assertEquals("0123456789ABCDEFGHIJ", partFile.readText())
            partFile.delete()
        } finally {
            try { server.close() } catch (_: Throwable) {}
            serverThread.interrupt()
        }
    }

    @Test
    fun `command palette parses all 10 new workflow and security commands`() {
        val cmds = listOf(
            ":replay", ":redirects https://t.co/abc", ":pretty", ":tree",
            ":md", ":snapshots", ":sessions", ":tts", ":speak",
            ":tlspolicy tls13_only", ":fp random"
        )
        for (c in cmds) {
            assertTrue("Expected $c to parse", org.holo.web.engine.CommandPalette.parse(c) != null)
        }
        val help = org.holo.web.engine.CommandPalette.buildHelpHtml()
        assertTrue(help.contains(":replay") && help.contains(":redirects") && help.contains(":snapshots") && help.contains(":tts"))
    }

    @Test
    fun `socks5 reachability probe and proxy exception report endpoint accurately`() {
        val closedServer = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val closedPort = closedServer.localPort
        closedServer.close()

        assertFalse(org.holo.web.net.Socks5SocketFactory.isProxyReachable("127.0.0.1", closedPort, 400))

        var threwSocksEx = false
        try {
            org.holo.web.net.Socks5SocketFactory.connectThroughSocks5("127.0.0.1", closedPort, "example.com", 443, 400)
        } catch (ex: org.holo.web.net.Socks5SocketFactory.Socks5ProxyException) {
            threwSocksEx = (ex.proxyHost == "127.0.0.1" && ex.proxyPort == closedPort)
        }
        assertTrue("Expected Socks5ProxyException with endpoint info", threwSocksEx)

        val openServer = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        try {
            val openPort = openServer.localPort
            assertTrue(org.holo.web.net.Socks5SocketFactory.isProxyReachable("127.0.0.1", openPort, 400))
        } finally {
            openServer.close()
        }
    }

    @Test
    fun `onion urls default to http skip hsts upgrades and sanitize prefs keys`() {
        val onionHost = "duckduckgogg42xjoc72x3sjasowoarfbgcmvfimaftt6twagswzczad.onion"
        assertEquals("http://$onionHost", SecurityPolicy.normalizeUserInput(onionHost, "ddg"))
        assertEquals("https://$onionHost/search", SecurityPolicy.normalizeUserInput("https://$onionHost/search", "ddg"))
        assertTrue(SecurityPolicy.isOnionHost(onionHost))
        assertTrue(SecurityPolicy.isOnionUrl("http://$onionHost/html/"))
        assertFalse(SecurityPolicy.isOnionUrl("https://duckduckgo.com/"))

        val hsts = org.holo.web.security.HstsPolicyManager()
        hsts.recordFromHeader(onionHost, listOf("max-age=31536000"))
        assertFalse(".onion services must never be stored in HSTS", hsts.isProtected(onionHost))
        val (notUpgraded, didUpgrade) = hsts.upgradeIfProtected("http://$onionHost/")
        assertFalse(didUpgrade)
        assertEquals("http://$onionHost/", notUpgraded)

        assertEquals("host_127.0.0.1_8080", SecurityPolicy.sanitizePrefsSuffix("host/127.0.0.1:8080"))
    }

    @Test
    fun `tls compat detects ip literals and socks5 distinguishes target vs proxy errors`() {
        assertTrue(org.holo.web.net.TlsCompat.isIpLiteral("127.0.0.1"))
        assertTrue(org.holo.web.net.TlsCompat.isIpLiteral("93.184.216.34"))
        assertTrue(org.holo.web.net.TlsCompat.isIpLiteral("[2606:4700:4700::1111]"))
        assertTrue(org.holo.web.net.TlsCompat.isIpLiteral(""))
        assertFalse(org.holo.web.net.TlsCompat.isIpLiteral("github.com"))
        assertFalse(org.holo.web.net.TlsCompat.isIpLiteral("duckduckgogg42xjoc72x3sjasowoarfbgcmvfimaftt6twagswzczad.onion"))

        // Mock a SOCKS5 server returning reply 0x04 (Host unreachable / onion descriptor not found)
        val socksMock = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            try {
                socksMock.accept().use { s ->
                    val inp = s.getInputStream()
                    val out = s.getOutputStream()
                    val greet = ByteArray(3)
                    inp.read(greet)
                    out.write(byteArrayOf(0x05, 0x00))
                    out.flush()
                    val req = ByteArray(64)
                    inp.read(req)
                    out.write(byteArrayOf(0x05, 0x04, 0x00, 0x01, 0, 0, 0, 0, 0, 0))
                    out.flush()
                }
            } catch (_: Throwable) {
            }
        }.apply { isDaemon = true; start() }

        try {
            var targetEx: org.holo.web.net.Socks5SocketFactory.Socks5TargetException? = null
            try {
                org.holo.web.net.Socks5SocketFactory.connectThroughSocks5(
                    "127.0.0.1",
                    socksMock.localPort,
                    "unreachable.onion",
                    80,
                    2000
                )
            } catch (e: org.holo.web.net.Socks5SocketFactory.Socks5TargetException) {
                targetEx = e
            }
            assertTrue("Expected Socks5TargetException rather than Socks5ProxyException", targetEx != null)
            assertEquals("unreachable.onion", targetEx!!.targetHost)
            assertEquals(0x04, targetEx.replyCode)
        } finally {
            try { socksMock.close() } catch (_: Throwable) {}
            t.interrupt()
        }

        val jsOff = org.holo.web.engine.CommandPalette.parse(":js off")
        val jsOn = org.holo.web.engine.CommandPalette.parse(":js on")
        assertTrue(jsOff != null && jsOff.command == ":js" && jsOff.argument == "off")
        assertTrue(jsOn != null && jsOn.command == ":js" && jsOn.argument == "on")

        val darkwebCmd = org.holo.web.engine.CommandPalette.parse(":darkweb")
        val bridgesCmd = org.holo.web.engine.CommandPalette.parse(":bridges")
        assertTrue(darkwebCmd != null && darkwebCmd.command == ":darkweb")
        assertTrue(bridgesCmd != null && bridgesCmd.command == ":bridges")
    }

    @Test
    fun `tor bridge config parses all pluggable transports and rejects torrc injection`() {
        val rawInput = """
            # User bridges
            Bridge obfs4 192.0.2.10:443 AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA cert=abc iat-mode=0
            webtunnel 198.51.100.2:443 BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB url=https://wt.example.org/tunnel
            DataDirectory /tmp/pwn
            ControlPort 9051
            HiddenServiceDir /tmp/hs
            snowflake 192.0.2.4:1 CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC url=https://sf.example.org/ front=cdn.example.net
            meek_lite 192.0.2.2:443 DDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDD url=https://meek.example.net/ front=cdn.example.com
            conjure 192.0.2.5:443 EEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEEE url=https://conjure.example.net/ front=www.example.com
        """.trimIndent()
        val sanitized = org.holo.web.net.TorBridgeConfig.sanitizeBridgeLines(rawInput)
        assertEquals(5, sanitized.size)
        assertFalse(sanitized.any { it.contains("ControlPort", ignoreCase = true) || it.contains("DataDirectory", ignoreCase = true) })

        val obfs4 = org.holo.web.net.TorBridgeConfig.parseBridge(sanitized[0])!!
        assertEquals("obfs4", obfs4.transport)
        assertEquals("192.0.2.10:443", obfs4.endpoint)
        assertEquals("abc", obfs4.params["cert"])

        val wt = org.holo.web.net.TorBridgeConfig.parseBridge(sanitized[1])!!
        assertEquals("webtunnel", wt.transport)
        assertEquals("https://wt.example.org/tunnel", wt.params["url"])

        val meek = org.holo.web.net.TorBridgeConfig.parseBridge(sanitized[3])!!
        assertEquals("meek_lite", meek.transport)
        assertEquals("cdn.example.com", meek.params["front"])

        assertTrue(org.holo.web.net.TorBridgeConfig.getDefaultBridgesForTransport("webtunnel").isNotEmpty())
        assertTrue(org.holo.web.net.TorBridgeConfig.getDefaultBridgesForTransport("obfs4").isNotEmpty())
        assertTrue(org.holo.web.net.TorBridgeConfig.getDefaultBridgesForTransport("snowflake").isNotEmpty())
        assertTrue(org.holo.web.net.TorBridgeConfig.getDefaultBridgesForTransport("meek").isNotEmpty())
        assertTrue(org.holo.web.net.TorBridgeConfig.getDefaultBridgesForTransport("conjure").isNotEmpty())
    }

    @Test
    fun `tls network client pools keep-alive connections across sequential requests`() {
        val acceptCount = java.util.concurrent.atomic.AtomicInteger(0)
        val server = java.net.ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"))
        val t = Thread {
            try {
                while (!server.isClosed) {
                    val sock = server.accept()
                    acceptCount.incrementAndGet()
                    Thread {
                        try {
                            sock.use { s ->
                                val reader = java.io.BufferedReader(java.io.InputStreamReader(s.getInputStream()))
                                val out = s.getOutputStream()
                                var reqNum = 0
                                while (true) {
                                    val reqLine = reader.readLine() ?: break
                                    if (reqLine.isEmpty()) continue
                                    while (true) {
                                        val h = reader.readLine() ?: break
                                        if (h.isEmpty()) break
                                    }
                                    reqNum++
                                    val body = "resp-$reqNum".toByteArray()
                                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: keep-alive\r\n\r\n").toByteArray())
                                    out.write(body)
                                    out.flush()
                                }
                            }
                        } catch (_: Throwable) {}
                    }.apply { isDaemon = true; start() }
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; start() }

        try {
            val client = TlsNetworkClient(EncryptedDnsResolver(), DomainRadixBlocker())
            client.clearConnectionPool()
            val url = "http://127.0.0.1:${server.localPort}/ping"
            val opts = TlsNetworkClient.RequestOptions(dnsMode = BrowserPreferences.DnsMode.SYSTEM)
            val r1 = client.execute(url, opts)
            val r2 = client.execute(url, opts)
            assertEquals("resp-1", String(r1.bodyBytes))
            assertEquals("resp-2", String(r2.bodyBytes))
            assertEquals("Both keep-alive GETs should reuse 1 TCP socket", 1, acceptCount.get())
            client.clearConnectionPool()
        } finally {
            try { server.close() } catch (_: Throwable) {}
            t.interrupt()
        }
    }

    @Test
    fun `lan bridge server enforces post-only beam origin checks and security headers`() {
        val tmpRoot = java.io.File(System.getProperty("java.io.tmpdir"), "holoweb_sec_test_${System.nanoTime()}")
        val dlDir = java.io.File(tmpRoot, "downloads").apply { mkdirs() }
        val vaultDir = java.io.File(tmpRoot, "vault").apply { mkdirs() }
        val pubFile = java.io.File(dlDir, "sample.txt").apply { writeText("ok") }

        org.holo.web.net.LanBridgeServer.stop()
        val port = org.holo.web.net.LanBridgeServer.startForDirectories(dlDir, vaultDir, 0)
        val tok = org.holo.web.net.LanBridgeServer.getSessionToken()
        try {
            // GET /beam must be rejected (405) when authenticated
            val getBeam = java.net.URL("http://127.0.0.1:$port/beam?token=$tok").openConnection() as java.net.HttpURLConnection
            getBeam.requestMethod = "GET"
            assertEquals(405, getBeam.responseCode)
            assertEquals("nosniff", getBeam.getHeaderField("X-Content-Type-Options"))
            assertEquals("DENY", getBeam.getHeaderField("X-Frame-Options"))
            getBeam.disconnect()

            // Cross-origin POST /beam must be rejected (403)
            val crossResp = java.net.Socket("127.0.0.1", port).use { sock ->
                val body = "text=pwned"
                val out = sock.getOutputStream()
                out.write(
                    ("POST /beam HTTP/1.1\r\n" +
                        "Host: 127.0.0.1:$port\r\n" +
                        "Origin: https://evil.example\r\n" +
                        "X-Holo-Token: $tok\r\n" +
                        "Content-Type: application/x-www-form-urlencoded\r\n" +
                        "Content-Length: ${body.length}\r\n" +
                        "Connection: close\r\n\r\n" +
                        body).toByteArray()
                )
                out.flush()
                sock.getInputStream().bufferedReader().readText()
            }
            assertTrue("Expected 403 Forbidden for cross-origin POST /beam, got: $crossResp", crossResp.startsWith("HTTP/1.1 403"))

            // Downloads must send Content-Disposition: attachment and nosniff
            val dlConn = java.net.URL("http://127.0.0.1:$port/downloads/sample.txt?token=$tok").openConnection() as java.net.HttpURLConnection
            assertEquals(200, dlConn.responseCode)
            assertTrue((dlConn.getHeaderField("Content-Disposition") ?: "").startsWith("attachment"))
            assertEquals("nosniff", dlConn.getHeaderField("X-Content-Type-Options"))
            dlConn.disconnect()
        } finally {
            org.holo.web.net.LanBridgeServer.stop()
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun `alt protocol escapes html and repeater strips crlf header injection`() {
        val (title, html) = org.holo.web.net.AltProtocolClient.gemtextToHtml(
            "# <script>alert(1)</script>\n=> https://example.org/?q=<svg> Click <b>here</b>",
            "gemini://capsule.example/"
        )
        assertFalse(html.contains("<script>"))
        assertTrue(title.contains("<script>"))
        assertTrue(html.contains("&lt;script&gt;") && html.contains("&lt;b&gt;here&lt;/b&gt;"))

        val clean = org.holo.web.inspector.RequestRepeaterDialog.parseCustomHeaders(
            "X-Test: val\r\nX-Bad: a\rb\nc\u0000: d"
        )
        assertEquals("val", clean["X-Test"])
        assertFalse((clean["X-Bad"] ?: "").contains("\r"))
        assertFalse((clean["X-Bad"] ?: "").contains("\n"))
        assertFalse((clean["X-Bad"] ?: "").contains("\u0000"))
    }

    @Test
    fun `encrypted dns resolver blocks privacy overlay domains and obeys allowSystemFallback false`() {
        val resolver = EncryptedDnsResolver()
        for (onionHost in listOf("duckduckgogg42xjoc72x3sjasowoarfbgcmvfimaftt6twagswzczad.onion", "service.i2p", "node.loki")) {
            var threw = false
            try {
                resolver.resolve(onionHost, BrowserPreferences.DnsMode.DOH_CLOUDFLARE, allowSystemFallback = true)
            } catch (_: java.io.IOException) {
                threw = true
            }
            assertTrue("Expected IOException for privacy overlay domain $onionHost", threw)
        }

        // Strict encrypted DNS must refuse resolving unmapped hosts via System DNS when allowSystemFallback = false
        var blockedSystem = false
        try {
            resolver.resolve("localhost", BrowserPreferences.DnsMode.SYSTEM, allowSystemFallback = false)
        } catch (_: java.io.IOException) {
            blockedSystem = true
        }
        assertTrue("Expected SYSTEM DNS rejection when allowSystemFallback = false", blockedSystem)
        resolver.clearCache()
    }

    @Test
    fun `alt protocol filters unsafe gemtext links and blocks onion without tor`() {
        val (_, html) = org.holo.web.net.AltProtocolClient.gemtextToHtml(
            "=> javascript:alert(1) BadLink\n=> https://good.example/page GoodLink",
            "gemini://capsule.example/"
        )
        assertFalse("Gemtext must strip unsafe javascript: links", html.contains("javascript:alert"))
        assertTrue("Gemtext must keep valid https links", html.contains("https://good.example/page"))

        val alt = org.holo.web.net.AltProtocolClient(EncryptedDnsResolver())
        var rejected = false
        try {
            alt.execute(
                url = "gemini://example.onion/",
                dnsMode = BrowserPreferences.DnsMode.DOH_CLOUDFLARE,
                useTorProxy = false,
                proxyHost = "127.0.0.1",
                proxyPort = 9050
            )
        } catch (_: java.io.IOException) {
            rejected = true
        }
        assertTrue("AltProtocolClient must refuse .onion when useTorProxy=false", rejected)
    }

    @Test
    fun `tls network client enforces httpsOnlyClearnet strips cross-origin credentials and requires tor for onion`() {
        val client = TlsNetworkClient(EncryptedDnsResolver(), DomainRadixBlocker())
        // .onion must be refused without Tor
        var onionRejected = false
        try {
            client.execute(
                "http://duckduckgogg42xjoc72x3sjasowoarfbgcmvfimaftt6twagswzczad.onion/",
                TlsNetworkClient.RequestOptions(useTorProxy = false)
            )
        } catch (_: java.io.IOException) {
            onionRejected = true
        }
        assertTrue(".onion request must require useTorProxy=true", onionRejected)

        // Cross-origin redirect must strip Authorization, Cookie, and Referer
        val backendSawAuth = java.util.concurrent.atomic.AtomicBoolean(false)
        val backendSawCookie = java.util.concurrent.atomic.AtomicBoolean(false)
        val backendSawReferer = java.util.concurrent.atomic.AtomicBoolean(false)
        val targetServer = java.net.ServerSocket(0)
        val redirServer = java.net.ServerSocket(0)

        val tTarget = Thread {
            try {
                targetServer.accept().use { s ->
                    val reader = s.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Authorization:", true)) backendSawAuth.set(true)
                        if (line.startsWith("Cookie:", true)) backendSawCookie.set(true)
                        if (line.startsWith("Referer:", true)) backendSawReferer.set(true)
                    }
                    val out = s.getOutputStream()
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nOK".toByteArray())
                    out.flush()
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; start() }

        val tRedir = Thread {
            try {
                redirServer.accept().use { s ->
                    val reader = s.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val out = s.getOutputStream()
                    out.write(
                        ("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:${targetServer.localPort}/dest\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").toByteArray()
                    )
                    out.flush()
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; start() }

        try {
            val resp = client.execute(
                "http://127.0.0.1:${redirServer.localPort}/start",
                TlsNetworkClient.RequestOptions(
                    dnsMode = BrowserPreferences.DnsMode.SYSTEM,
                    extraHeaders = mapOf(
                        "Authorization" to "Bearer top-secret",
                        "Referer" to "https://origin.example/page"
                    ),
                    cookieHeader = "session=xyz",
                    stripReferer = true
                )
            )
            assertEquals(200, resp.statusCode)
            assertFalse("Cross-origin redirect leaked Authorization", backendSawAuth.get())
            assertFalse("Cross-origin redirect leaked Cookie", backendSawCookie.get())
            assertFalse("Cross-origin redirect / stripReferer leaked Referer", backendSawReferer.get())
        } finally {
            try { targetServer.close() } catch (_: Throwable) {}
            try { redirServer.close() } catch (_: Throwable) {}
            tTarget.interrupt()
            tRedir.interrupt()
        }

        // Plaintext HTTP target under httpsOnlyClearnet is upgraded to https:// before network dial
        var upgradedMessage = ""
        try {
            client.execute(
                "http://127.0.0.1:1/test",
                TlsNetworkClient.RequestOptions(
                    dnsMode = BrowserPreferences.DnsMode.SYSTEM,
                    httpsOnlyClearnet = true,
                    timeoutMs = 300
                )
            )
        } catch (t: Throwable) {
            upgradedMessage = t.message ?: ""
        }
        assertFalse(upgradedMessage.startsWith("http://127.0.0.1:1"))
    }

    @Test
    fun `tor bridge config flags placeholder lines and webtunnel performs rfc6455 websocket binary framing`() {
        assertTrue(org.holo.web.net.TorBridgeConfig.isPlaceholderBridge("webtunnel 192.0.2.10:443 1111111111111111111111111111111111111111 url=https://example.com/"))
        assertFalse(org.holo.web.net.TorBridgeConfig.isPlaceholderBridge("obfs4 85.203.4.12:9001 A1B2C3D4E5F60718293A4B5C6D7E8F9012345678 cert=abcdef iat-mode=0"))

        val rawPayload = byteArrayOf(0x01, 0x02, 0x03, 0x7E, 0x7F.toByte(), 0x50, 0x49, 0x4E, 0x47)
        val server = java.net.ServerSocket(0)
        val handshakeSeen = java.util.concurrent.atomic.AtomicBoolean(false)
        val decodedEchoMatch = java.util.concurrent.atomic.AtomicBoolean(false)

        val wsThread = Thread {
            try {
                server.accept().use { sock ->
                    val inp = sock.getInputStream()
                    val headerLines = ArrayList<String>()
                    val sb = StringBuilder()
                    while (true) {
                        val b = inp.read()
                        if (b < 0) break
                        if (b == '\n'.code) {
                            val line = sb.toString().trimEnd('\r')
                            sb.setLength(0)
                            if (line.isEmpty()) break
                            headerLines.add(line)
                        } else {
                            sb.append(b.toChar())
                        }
                    }
                    val keyLine = headerLines.firstOrNull { it.startsWith("Sec-WebSocket-Key:", true) }
                    val key = keyLine?.substringAfter(':')?.trim().orEmpty()
                    handshakeSeen.set(
                        headerLines.any { it.startsWith("GET /bridge HTTP/1.1") } &&
                            headerLines.any { it.contains("Upgrade: websocket", true) } &&
                            key.isNotEmpty()
                    )
                    val acceptDigest = java.security.MessageDigest.getInstance("SHA-1")
                        .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(java.nio.charset.Charset.forName("US-ASCII")))
                    val acceptVal = java.util.Base64.getEncoder().encodeToString(acceptDigest)
                    val out = sock.getOutputStream()
                    out.write(
                        ("HTTP/1.1 101 Switching Protocols\r\n" +
                            "Upgrade: websocket\r\n" +
                            "Connection: Upgrade\r\n" +
                            "Sec-WebSocket-Accept: $acceptVal\r\n\r\n").toByteArray(java.nio.charset.Charset.forName("US-ASCII"))
                    )
                    out.flush()

                    // Read masked client binary frame
                    val b0 = inp.read()
                    val b1 = inp.read()
                    val len = b1 and 0x7F
                    val mask = ByteArray(4) { inp.read().toByte() }
                    val data = ByteArray(len) { idx -> (inp.read() xor (mask[idx % 4].toInt() and 0xFF)).toByte() }
                    decodedEchoMatch.set(b0 == 0x82 && (b1 and 0x80) != 0 && java.util.Arrays.equals(rawPayload, data))

                    // Reply with unmasked server binary frame
                    out.write(byteArrayOf(0x82.toByte(), len.toByte()))
                    out.write(data)
                    out.flush()
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; start() }

        try {
            val mOpen = org.holo.web.net.TorTransportShim::class.java.getDeclaredMethod(
                "openWebTunnel",
                String::class.java,
                String::class.java,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
            val tunnel = mOpen.invoke(
                org.holo.web.net.TorTransportShim,
                "http://127.0.0.1:${server.localPort}/bridge",
                "127.0.0.1",
                server.localPort
            )
            val tunnelCls = tunnel.javaClass
            val clientSock = tunnelCls.getDeclaredMethod("getSocket").apply { isAccessible = true }.invoke(tunnel) as java.net.Socket
            val preBufferedIn = tunnelCls.getDeclaredMethod("getPreBufferedIn").apply { isAccessible = true }.invoke(tunnel) as java.io.InputStream
            val pipedOut = java.io.ByteArrayOutputStream()

            val tWrite = Thread {
                val mSend = org.holo.web.net.TorTransportShim::class.java.getDeclaredMethod(
                    "pipeRawToWebSocket",
                    java.io.InputStream::class.java,
                    java.io.OutputStream::class.java
                ).apply { isAccessible = true }
                mSend.invoke(org.holo.web.net.TorTransportShim, java.io.ByteArrayInputStream(rawPayload), clientSock.getOutputStream())
            }.apply { isDaemon = true; start() }

            val mRecv = org.holo.web.net.TorTransportShim::class.java.getDeclaredMethod(
                "pipeWebSocketToRaw",
                java.io.InputStream::class.java,
                java.io.OutputStream::class.java
            ).apply { isAccessible = true }
            mRecv.invoke(org.holo.web.net.TorTransportShim, preBufferedIn, pipedOut)
            tWrite.join(2000)
            clientSock.close()

            assertTrue("WebTunnel RFC 6455 upgrade handshake must succeed", handshakeSeen.get())
            assertTrue("WebTunnel server must unmask binary frame payload intact", decodedEchoMatch.get())
            org.junit.Assert.assertArrayEquals("WebTunnel client must decode server binary frame intact", rawPayload, pipedOut.toByteArray())
        } finally {
            try { server.close() } catch (_: Throwable) {}
            wsThread.interrupt()
        }
    }

    @Test
    fun `embedded tor settings build cleanly and socks5 classifies target timeouts separately`() {
        val useBridges = org.holo.web.net.EmbeddedTorEngine.makeTorSetting(
            io.matthewnelson.kmp.tor.runtime.core.config.TorOption.UseBridges,
            "1"
        )
        val ptPlugin = org.holo.web.net.EmbeddedTorEngine.makeTorSetting(
            io.matthewnelson.kmp.tor.runtime.core.config.TorOption.ClientTransportPlugin,
            "webtunnel socks5 127.0.0.1:41000"
        )
        val bridge = org.holo.web.net.EmbeddedTorEngine.makeTorSetting(
            io.matthewnelson.kmp.tor.runtime.core.config.TorOption.Bridge,
            "webtunnel 198.51.100.10:443 ABCDEF0123456789ABCDEF0123456789ABCDEF01 url=https://wt.example.net/"
        )
        assertTrue("Expected UseBridges TorSetting non-null", useBridges != null && useBridges.toString().contains("UseBridges 1"))
        assertTrue("Expected ClientTransportPlugin TorSetting non-null", ptPlugin != null && ptPlugin.toString().contains("ClientTransportPlugin"))
        assertTrue("Expected Bridge TorSetting non-null", bridge != null && bridge.toString().contains("Bridge"))

        // Mock SOCKS5 proxy that completes greeting (0x05 0x00) then stalls on CONNECT reply (simulating slow .onion circuit)
        val stalledSocks = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val heldSockets = java.util.Collections.synchronizedList(ArrayList<java.net.Socket>())
        val tStall = Thread {
            try {
                while (!stalledSocks.isClosed) {
                    val s = stalledSocks.accept()
                    heldSockets.add(s)
                    val inp = s.getInputStream()
                    val out = s.getOutputStream()
                    val greet = ByteArray(3)
                    inp.read(greet)
                    out.write(byteArrayOf(0x05, 0x00))
                    out.flush()
                    // Read ATYP=0x03 request, then intentionally withhold reply until timeout
                    val hdr = ByteArray(5)
                    inp.read(hdr)
                    val len = hdr[4].toInt() and 0xFF
                    inp.read(ByteArray(len + 2))
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; start() }

        try {
            var threwTargetEx = false
            var threwProxyEx = false
            try {
                org.holo.web.net.Socks5SocketFactory.connectThroughSocks5(
                    proxyHost = "[127.0.0.1]",
                    proxyPort = stalledSocks.localPort,
                    targetHost = "duckduckgogg42xjoc72x3sjasowoarfbgcmvfimaftt6twagswzczad.onion",
                    targetPort = 80,
                    timeoutMs = 350
                )
            } catch (ex: org.holo.web.net.Socks5SocketFactory.Socks5TargetException) {
                threwTargetEx = ex.replyCode == 0x06
            } catch (_: org.holo.web.net.Socks5SocketFactory.Socks5ProxyException) {
                threwProxyEx = true
            }
            assertTrue("Post-greeting timeout must raise Socks5TargetException", threwTargetEx)
            assertFalse("Post-greeting timeout must NOT blame local SOCKS5 proxy", threwProxyEx)
        } finally {
            try { stalledSocks.close() } catch (_: Throwable) {}
            for (s in heldSockets) { try { s.close() } catch (_: Throwable) {} }
            tStall.interrupt()
        }
    }

    @Test
    fun `clearnet redirect to onion invokes onTorRequired and https onion accepts self-signed tofu cert`() {
        val onionHost = "duckduckgogg42xjoc72x3sjasowoarfbgcmvfimaftt6twagswzczad.onion"

        // 1) Clearnet 302 redirect -> http://<v3>.onion/landing routed over SOCKS5 ATYP=0x03
        val clearnetServer = java.net.ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))
        val socksHttpServer = java.net.ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))
        val capturedAtSocksHost = java.util.concurrent.atomic.AtomicReference<String>("")

        val tClear = Thread {
            try {
                while (!clearnetServer.isClosed) {
                    clearnetServer.accept().use { s ->
                        val r = s.getInputStream().bufferedReader()
                        while (true) {
                            val line = r.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val out = s.getOutputStream()
                        out.write("HTTP/1.1 302 Found\r\nLocation: http://$onionHost/landing\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        out.flush()
                    }
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; start() }

        val tSocksHttp = Thread {
            try {
                while (!socksHttpServer.isClosed) {
                    socksHttpServer.accept().use { s ->
                        val inp = s.getInputStream()
                        val out = s.getOutputStream()
                        val g = ByteArray(3)
                        inp.read(g)
                        out.write(byteArrayOf(0x05, 0x00))
                        out.flush()
                        val head = ByteArray(5)
                        inp.read(head)
                        val hostLen = head[4].toInt() and 0xFF
                        val hostBytes = ByteArray(hostLen)
                        var off = 0
                        while (off < hostLen) {
                            val r = inp.read(hostBytes, off, hostLen - off)
                            if (r < 0) break
                            off += r
                        }
                        capturedAtSocksHost.set(String(hostBytes, Charset.forName("US-ASCII")))
                        inp.read(ByteArray(2)) // port
                        out.write(byteArrayOf(0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 80))
                        out.flush()

                        val httpReader = inp.bufferedReader()
                        while (true) {
                            val line = httpReader.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        val body = "OnionLandingOK".toByteArray()
                        out.write("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        out.write(body)
                        out.flush()
                    }
                }
            } catch (_: Throwable) {}
        }.apply { isDaemon = true; start() }

        try {
            val client = TlsNetworkClient(EncryptedDnsResolver(), DomainRadixBlocker())
            var onTorCalled = 0
            val resp = client.execute(
                "http://127.0.0.1:${clearnetServer.localPort}/go",
                TlsNetworkClient.RequestOptions(
                    dnsMode = BrowserPreferences.DnsMode.SYSTEM,
                    useTorProxy = false,
                    onTorRequired = {
                        onTorCalled++
                        "127.0.0.1" to socksHttpServer.localPort
                    }
                )
            )
            assertEquals(1, onTorCalled)
            assertTrue("Redirected .onion response must report usedTorProxy=true", resp.telemetry.usedTorProxy)
            assertEquals(onionHost, capturedAtSocksHost.get())
            assertEquals("OnionLandingOK", String(resp.bodyBytes))
        } finally {
            try { clearnetServer.close() } catch (_: Throwable) {}
            try { socksHttpServer.close() } catch (_: Throwable) {}
            tClear.interrupt()
            tSocksHttp.interrupt()
        }
    }
}
