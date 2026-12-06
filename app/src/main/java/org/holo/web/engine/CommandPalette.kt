/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.engine

import java.util.Locale

/**
 * Address bar quick command palette (prefixed with ':').
 * Allows triggering forensics, archives, Tor, profiles, LAN bridge, and tools directly.
 */
object CommandPalette {

    data class CommandDef(
        val name: String,
        val summary: String
    )

    data class ParsedCommand(
        val command: String,
        val argument: String
    )

    val COMMANDS = listOf(
        CommandDef(":har", "Export session network trace (.har)"),
        CommandDef(":mht", "Save page as offline archive (.mht)"),
        CommandDef(":warc", "Save page as standard Web ARChive (.warc)"),
        CommandDef(":tls", "Live TLS handshake & socket transcript (:pcap-lite)"),
        CommandDef(":pcap-lite", "Alias for :tls socket handshake hex dump"),
        CommandDef(":dns", "Query DoH/DoT DNS (A/AAAA/MX/TXT/NS) & ASN"),
        CommandDef(":whois", "Inspect domain WHOIS / RDAP registration"),
        CommandDef(":links", "Passive recon: links, subdomains, APIs, forms"),
        CommandDef(":map", "Alias for :links passive recon"),
        CommandDef(":storage", "Cookie & localStorage editor with read-only locks"),
        CommandDef(":toc", "Extract article headings & summary outline"),
        CommandDef(":qr", "Generate Canvas QR code & scan URL"),
        CommandDef(":inspect", "Live CSS/HTML DOM inspector & injector"),
        CommandDef(":ws", "Live WebSocket & SSE stream monitor"),
        CommandDef(":hosts", "Edit local hosts / DNS overrides (e.g. dev.local -> 127.0.0.1:8080)"),
        CommandDef(":page", "Toggle paginated E-Book reading mode"),
        CommandDef(":find", "Open RegEx / text Find-in-Page"),
        CommandDef(":split", "Toggle Split-Pane dual view"),
        CommandDef(":hash", "MD5 / SHA-1 / SHA-256 / Base64 / Hex tool"),
        CommandDef(":b64", "Alias for Base64 / Hex / Hash tool"),
        CommandDef(":hex", "Alias for Base64 / Hex / Hash tool"),
        CommandDef(":burner", "Open disposable Burner Tab (wipes on close)"),
        CommandDef(":media", "Extract embedded video/audio/image streams"),
        CommandDef(":tor", "Toggle Onion / SOCKS5 proxy"),
        CommandDef(":js", "Toggle sandboxed JavaScript execution (on / off)"),
        CommandDef(":source", "View current page HTML source"),
        CommandDef(":diff", "Compare current page with saved .mht archive"),
        CommandDef(":rss", "Open RSS / Atom feed discovery & reader"),
        CommandDef(":headers", "Edit live HTTP header & custom DNS rules"),
        CommandDef(":pins", "Manage TOFU pinned TLS certificates"),
        CommandDef(":lan", "Open LAN Bridge & Wi-Fi file server"),
        CommandDef(":wayback", "Open Wayback Machine snapshot for current URL"),
        CommandDef(":scripts", "Manage Tampermonkey userscripts"),
        CommandDef(":log", "Show third-party request & tracker log"),
        CommandDef(":profile", "Switch workspace profile (daily / tor / retro)"),
        CommandDef(":stack", "Passive technology stack fingerprinter (:tech)"),
        CommandDef(":tech", "Alias for :stack technology fingerprinter"),
        CommandDef(":sri", "Subresource Integrity (SRI) & Mixed Content auditor (:mixed)"),
        CommandDef(":mixed", "Alias for :sri Mixed Content security audit"),
        CommandDef(":ping", "Live DNS / TCP RTT / TLS / TTFB latency meter (:trace)"),
        CommandDef(":trace", "Alias for :ping network latency waterfall"),
        CommandDef(":csv", "Export HTML tables & lists to RFC 4180 CSV"),
        CommandDef(":json", "Export HTML tables & lists to structured JSON"),
        CommandDef(":code", "Extract <pre>/<code> blocks with 1-tap copy"),
        CommandDef(":clipdiff", "Compare page/selected text against system clipboard"),
        CommandDef(":screenshot", "Capture full-page Canvas PNG screenshot (:png / :capture)"),
        CommandDef(":png", "Alias for :screenshot full-page capture"),
        CommandDef(":capture", "Alias for :screenshot full-page capture"),
        CommandDef(":note", "Toggle docked per-site scratchpad notes"),
        CommandDef(":eco", "Toggle E-Ink / OLED ultra-low-battery high-contrast mode (:eink)"),
        CommandDef(":eink", "Alias for :eco high-contrast low-battery mode"),
        CommandDef(":contrast", "Alias for :eco high-contrast mode"),
        CommandDef(":replay", "Live HTTP Request Repeater & payload editor"),
        CommandDef(":redirects", "Inspect full 301/302 redirect hop chain & Set-Cookie drops"),
        CommandDef(":pretty", "Pretty-print & inspect JSON / XML / HTML as collapsible tree (:tree)"),
        CommandDef(":tree", "Alias for :pretty structured JSON / XML / HTML tree viewer"),
        CommandDef(":md", "Render local or remote Markdown (.md) / plain text on Holo Canvas"),
        CommandDef(":snapshots", "Save & restore multi-tab workspace session snapshots (:sessions)"),
        CommandDef(":sessions", "Alias for :snapshots workspace session manager"),
        CommandDef(":tts", "Read current article/page aloud via system TextToSpeech (:speak)"),
        CommandDef(":speak", "Alias for :tts background voice reader"),
        CommandDef(":tlspolicy", "Switch SSL/TLS version & cipher policy (TLS 1.3 / 1.2 / AEAD)"),
        CommandDef(":fp", "Configure Canvas / screen / timezone fingerprint noise shield"),
        CommandDef(":darkweb", "Toggle hardened Dark Web Mode (Tor + NoJS + Zero-Trace + AEAD)"),
        CommandDef(":security", "Toggle Security Enhancement Mode (HTTPS-only clearnet, NoJS, zero-leak privacy hardening)"),
        CommandDef(":sec", "Alias for :security Security Enhancement Mode"),
        CommandDef(":harden", "Alias for :security Security Enhancement Mode"),
        CommandDef(":bridges", "Configure Tor Pluggable Transports (WebTunnel / obfs4 / Snowflake / meek / conjure)"),
        CommandDef(":help", "Show all address bar commands")
    )

    fun parse(rawInput: String): ParsedCommand? {
        val trimmed = rawInput.trim()
        if (!trimmed.startsWith(":")) return null
        val parts = trimmed.split(Regex("\\s+"), limit = 2)
        val cmd = parts[0].lowercase(Locale.US)
        if (cmd.length < 2) return null
        val arg = if (parts.size > 1) parts[1].trim() else ""
        return ParsedCommand(cmd, arg)
    }

    fun buildHelpHtml(): String {
        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset=\"utf-8\"><title>HoloWeb Command Palette</title></head><body>")
        sb.append("<h1>Command Palette (:commands)</h1>")
        sb.append("<p>Type any command directly in the address bar to jump straight to tools:</p><ul>")
        for (c in COMMANDS) {
            sb.append("<li><b>").append(c.name).append("</b> — ").append(c.summary).append("</li>")
        }
        sb.append("</ul></body></html>")
        return sb.toString()
    }
}
