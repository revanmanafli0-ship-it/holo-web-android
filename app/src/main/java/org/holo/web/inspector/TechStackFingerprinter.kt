/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.inspector

import org.holo.web.engine.HtmlParser
import org.holo.web.net.TlsNetworkClient
import java.util.Locale

/**
 * Passive Technology Stack Fingerprinter (:stack / :tech).
 * Inspects HTTP response headers, Set-Cookie names, HTML meta generators,
 * DOM markers, and script globals/URLs using a local Wappalyzer-style ruleset.
 */
object TechStackFingerprinter {

    data class TechMatch(
        val name: String,
        val category: String,
        val evidence: List<String>
    )

    data class FingerprintReport(
        val pageUrl: String,
        val detections: List<TechMatch>,
        val generatorMeta: String?
    )

    fun analyze(
        pageUrl: String,
        response: TlsNetworkClient.HttpResponse?,
        html: String,
        doc: HtmlParser.ParsedDocument?
    ): FingerprintReport {
        val found = LinkedHashMap<String, Pair<String, LinkedHashSet<String>>>()
        fun hit(name: String, category: String, ev: String) {
            val entry = found.getOrPut(name) { category to LinkedHashSet() }
            entry.second.add(ev)
        }

        val headers = response?.headers ?: emptyMap()
        val serverHdr = headers["server"]?.joinToString(", ") ?: ""
        val poweredHdr = headers["x-powered-by"]?.joinToString(", ") ?: ""
        val viaHdr = headers["via"]?.joinToString(", ") ?: ""
        val setCookies = headers["set-cookie"]?.joinToString("; ") ?: ""
        val allHdrKeys = headers.keys.map { it.lowercase(Locale.US) }.toSet()

        // 1. Web Server rules
        val srvLower = serverHdr.lowercase(Locale.US)
        when {
            srvLower.contains("cloudflare") -> hit("Cloudflare", "CDN / WAF", "Server: $serverHdr")
            srvLower.contains("openresty") -> hit("OpenResty / Nginx", "Web Server", "Server: $serverHdr")
            srvLower.contains("nginx") -> hit("Nginx", "Web Server", "Server: $serverHdr")
            srvLower.contains("apache") -> hit("Apache HTTP Server", "Web Server", "Server: $serverHdr")
            srvLower.contains("litespeed") -> hit("LiteSpeed", "Web Server", "Server: $serverHdr")
            srvLower.contains("caddy") -> hit("Caddy", "Web Server", "Server: $serverHdr")
            srvLower.contains("microsoft-iis") -> hit("Microsoft IIS", "Web Server", "Server: $serverHdr")
            srvLower.contains("gunicorn") -> hit("Gunicorn", "Web Server", "Server: $serverHdr")
            srvLower.contains("envoy") -> hit("Envoy Proxy", "Web Server", "Server: $serverHdr")
            srvLower.contains("amazons3") -> hit("Amazon S3", "Storage / Host", "Server: $serverHdr")
            srvLower.contains("github.com") -> hit("GitHub Pages", "Hosting", "Server: $serverHdr")
        }

        // 2. CDN / WAF / PaaS header fingerprints
        if ("cf-ray" in allHdrKeys || "cf-cache-status" in allHdrKeys) {
            hit("Cloudflare", "CDN / WAF", "Header: cf-ray / cf-cache-status")
        }
        if ("x-vercel-id" in allHdrKeys || "x-vercel-cache" in allHdrKeys) {
            hit("Vercel", "PaaS / Edge CDN", "Header: x-vercel-id")
        }
        if ("x-nf-request-id" in allHdrKeys) {
            hit("Netlify", "PaaS / Edge CDN", "Header: x-nf-request-id")
        }
        if ("x-amz-cf-id" in allHdrKeys || "x-amz-cf-pop" in allHdrKeys || viaHdr.contains("CloudFront", true)) {
            hit("Amazon CloudFront", "CDN / WAF", "Header: x-amz-cf-id / Via")
        }
        if ("x-fastly-request-id" in allHdrKeys || headers["x-served-by"]?.any { it.contains("cache-", true) } == true) {
            hit("Fastly", "CDN / WAF", "Header: x-fastly-request-id / x-served-by")
        }
        if ("x-akamai-transformed" in allHdrKeys || "akamai-grn" in allHdrKeys) {
            hit("Akamai", "CDN / WAF", "Header: akamai")
        }
        if ("x-github-request-id" in allHdrKeys) {
            hit("GitHub Pages", "Hosting", "Header: x-github-request-id")
        }

        // 3. Backend Languages & Frameworks from X-Powered-By / Headers / Cookies
        val pwLower = poweredHdr.lowercase(Locale.US)
        if (pwLower.contains("php")) hit("PHP", "Language", "X-Powered-By: $poweredHdr")
        if (pwLower.contains("express")) hit("Express (Node.js)", "Backend Framework", "X-Powered-By: $poweredHdr")
        if (pwLower.contains("next.js")) hit("Next.js", "Web Framework", "X-Powered-By: $poweredHdr")
        if (pwLower.contains("nuxt")) hit("Nuxt.js", "Web Framework", "X-Powered-By: $poweredHdr")
        if (pwLower.contains("asp.net")) hit("ASP.NET", "Backend Framework", "X-Powered-By: $poweredHdr")
        if ("x-aspnet-version" in allHdrKeys) hit("ASP.NET", "Backend Framework", "Header: x-aspnet-version")
        if ("x-drupal-cache" in allHdrKeys || "x-drupal-dynamic-cache" in allHdrKeys) {
            hit("Drupal", "CMS", "Header: x-drupal-cache")
        }
        if ("x-shopify-stage" in allHdrKeys || "x-shopid" in allHdrKeys) {
            hit("Shopify", "E-Commerce", "Header: x-shopify-stage")
        }
        if ("x-rack-cache" in allHdrKeys || "x-runtime" in allHdrKeys) {
            hit("Ruby on Rails / Rack", "Backend Framework", "Header: x-rack-cache / x-runtime")
        }

        val ckLower = setCookies.lowercase(Locale.US)
        if (ckLower.contains("phpsessid")) hit("PHP", "Language", "Cookie: PHPSESSID")
        if (ckLower.contains("jsessionid")) hit("Java / Servlet", "Language", "Cookie: JSESSIONID")
        if (ckLower.contains("asp.net_sessionid")) hit("ASP.NET", "Backend Framework", "Cookie: ASP.NET_SessionId")
        if (ckLower.contains("csrftoken")) hit("Django", "Backend Framework", "Cookie: csrftoken")
        if (ckLower.contains("laravel_session") || ckLower.contains("xsrf-token")) hit("Laravel (PHP)", "Backend Framework", "Cookie: laravel_session")
        if (ckLower.contains("wordpress_") || ckLower.contains("wp-settings-")) hit("WordPress", "CMS", "Cookie: wp-settings / wordpress_")

        // 4. Meta generator + HTML / DOM / JS global heuristics
        var generatorMeta: String? = null
        val scriptRefs = ArrayList<String>()
        val scriptInline = StringBuilder()

        if (doc != null) {
            val stack = ArrayList<HtmlParser.ElementNode>(64)
            stack.add(doc.root)
            while (stack.isNotEmpty()) {
                val el = stack.removeAt(stack.size - 1)
                for (i in el.children.size - 1 downTo 0) {
                    val c = el.children[i]
                    if (c is HtmlParser.ElementNode) stack.add(c)
                }
                if (el.tag == "meta" && el.attrs["name"]?.equals("generator", true) == true) {
                    val content = el.attrs["content"]?.trim().orEmpty()
                    if (content.isNotEmpty()) {
                        generatorMeta = content
                        val gLow = content.lowercase(Locale.US)
                        when {
                            gLow.contains("wordpress") -> hit("WordPress", "CMS", "Meta generator: $content")
                            gLow.contains("drupal") -> hit("Drupal", "CMS", "Meta generator: $content")
                            gLow.contains("joomla") -> hit("Joomla", "CMS", "Meta generator: $content")
                            gLow.contains("hugo") -> hit("Hugo", "Static Site Generator", "Meta generator: $content")
                            gLow.contains("jekyll") -> hit("Jekyll", "Static Site Generator", "Meta generator: $content")
                            gLow.contains("ghost") -> hit("Ghost", "CMS", "Meta generator: $content")
                            gLow.contains("mediawiki") -> hit("MediaWiki", "Wiki / CMS", "Meta generator: $content")
                            gLow.contains("discourse") -> hit("Discourse", "Forum", "Meta generator: $content")
                            else -> hit(content.take(40), "Generator", "Meta generator: $content")
                        }
                    }
                }
                if (el.tag == "script") {
                    el.attrs["src"]?.let { scriptRefs.add(it) }
                    if (el.id == "__NEXT_DATA__") hit("Next.js", "Web Framework", "DOM: <script id=\"__NEXT_DATA__\">")
                    if (el.id == "__NUXT_DATA__") hit("Nuxt.js", "Web Framework", "DOM: <script id=\"__NUXT_DATA__\">")
                }
                if (el.attrs.containsKey("data-reactroot") || el.attrs.containsKey("data-reactid")) {
                    hit("React", "Frontend Library", "DOM attribute: data-reactroot")
                }
                if (el.attrs.containsKey("ng-version") || el.attrs.containsKey("ng-app")) {
                    hit("Angular", "Frontend Framework", "DOM attribute: ng-version / ng-app")
                }
                if (el.attrs.keys.any { it.startsWith("data-v-") }) {
                    hit("Vue.js", "Frontend Framework", "DOM attribute: data-v-*")
                }
                if (el.attrs.keys.any { it == "x-data" || it == "x-init" }) {
                    hit("Alpine.js", "Frontend Library", "DOM attribute: x-data")
                }
                if (el.attrs.keys.any { it.startsWith("hx-") }) {
                    hit("htmx", "Frontend Library", "DOM attribute: hx-*")
                }
            }
            for (s in doc.scripts) {
                scriptInline.append(s).append('\n')
            }
        }

        val sampleHtml = html.take(256 * 1024)
        val htmlLow = sampleHtml.lowercase(Locale.US)
        val scriptsLow = (scriptRefs.joinToString("\n") + "\n" + scriptInline.toString()).lowercase(Locale.US)

        if (htmlLow.contains("/wp-content/") || htmlLow.contains("/wp-includes/")) {
            hit("WordPress", "CMS", "HTML path: /wp-content/ or /wp-includes/")
        }
        if (htmlLow.contains("csrfmiddlewaretoken")) {
            hit("Django", "Backend Framework", "Form token: csrfmiddlewaretoken")
        }
        if (scriptsLow.contains("__next_data__") || htmlLow.contains("/_next/static/")) {
            hit("Next.js", "Web Framework", "Asset path: /_next/static/")
        }
        if (scriptsLow.contains("window.__nuxt__") || htmlLow.contains("/_nuxt/")) {
            hit("Nuxt.js", "Web Framework", "Asset path: /_nuxt/")
        }
        if (scriptsLow.contains("react.") || scriptsLow.contains("react-dom") || scriptsLow.contains("react.createelement")) {
            hit("React", "Frontend Library", "Script reference: react / react-dom")
        }
        if (scriptsLow.contains("vue.js") || scriptsLow.contains("vue.min.js") || scriptsLow.contains("vue.global") || scriptsLow.contains("createapp(")) {
            hit("Vue.js", "Frontend Framework", "Script reference: vue")
        }
        if (scriptsLow.contains("jquery") || scriptsLow.contains("window.jquery")) {
            hit("jQuery", "JS Library", "Script reference: jquery")
        }
        if (scriptsLow.contains("svelte") || htmlLow.contains("svelte-")) {
            hit("Svelte", "Frontend Framework", "DOM/Script marker: svelte")
        }
        if (htmlLow.contains("bootstrap.min.css") || htmlLow.contains("bootstrap.css") || htmlLow.contains("class=\"container") && htmlLow.contains("btn-primary")) {
            hit("Bootstrap", "CSS Framework", "Asset / classes: bootstrap")
        }
        if (htmlLow.contains("tailwind") || Regex("class=\"[^\"]*\\b(flex|grid|px-\\d|py-\\d|bg-slate|text-gray)\\b").containsMatchIn(sampleHtml)) {
            hit("Tailwind CSS", "CSS Framework", "Utility classes / tailwind marker")
        }
        if (htmlLow.contains("cdn.shopify.com")) {
            hit("Shopify", "E-Commerce", "CDN asset: cdn.shopify.com")
        }

        val list = found.entries.map { (name, pair) ->
            TechMatch(name = name, category = pair.first, evidence = pair.second.toList())
        }.sortedWith(compareBy({ it.category }, { it.name }))

        return FingerprintReport(pageUrl = pageUrl, detections = list, generatorMeta = generatorMeta)
    }

    fun formatReport(report: FingerprintReport): String = buildString {
        append("=== PASSIVE TECH FINGERPRINT (:stack) ===\n")
        append("Target: ").append(report.pageUrl).append('\n')
        if (!report.generatorMeta.isNullOrBlank()) {
            append("Meta Generator: ").append(report.generatorMeta).append('\n')
        }
        append("Detected Technologies: ").append(report.detections.size).append("\n\n")
        if (report.detections.isEmpty()) {
            append("No server, framework, or CMS signatures detected in headers/DOM.\n")
        } else {
            for (d in report.detections) {
                append("[").append(d.category).append("] ").append(d.name).append('\n')
                for (ev in d.evidence) {
                    append("   └ ").append(ev).append('\n')
                }
            }
        }
    }
}
