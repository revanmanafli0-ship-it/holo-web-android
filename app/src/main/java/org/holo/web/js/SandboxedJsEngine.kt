/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.js

import android.content.Context
import org.holo.web.engine.HtmlParser
import org.holo.web.security.FingerprintShield
import org.holo.web.security.SecurityPolicy
import org.holo.web.storage.HoloDatabaseHelper
import java.util.Locale

/**
 * Sandboxed DOM script & Tampermonkey-compatible userscript evaluator with:
 * - 500ms execution watchdog & step budget limit (prevents main/device freeze)
 * - Origin-isolated localStorage
 * - @match globbing for userscripts
 * - Whitelisted DOM mutations (getElementById, querySelector, querySelectorAll, GM_addStyle, remove, document.title)
 * - Optional FingerprintShield probe detection & spoofing telemetry
 */
class SandboxedJsEngine(private val context: Context) {

    data class ExecutionReport(
        val scriptsExecuted: Int,
        val mutationsApplied: Int,
        val abortedByWatchdog: Boolean,
        val userscriptsMatched: Int = 0,
        val injectedCss: List<String> = emptyList(),
        val redirectUrl: String? = null,
        val detectedStreams: List<String> = emptyList(),
        val fingerprintProbesSpoofed: Int = 0,
        val spoofedApiDetails: List<String> = emptyList()
    )

    companion object {
        fun matchesUrlPattern(pattern: String, url: String): Boolean {
            val clean = pattern.trim()
            if (clean.isEmpty() || clean == "*" || clean == "*://*/*") return true
            return try {
                val regexStr = buildString {
                    append('^')
                    for (ch in clean) {
                        when (ch) {
                            '*' -> append(".*")
                            '?' -> append('.')
                            '.', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|', '\\' -> append('\\').append(ch)
                            else -> append(ch)
                        }
                    }
                    append('$')
                }
                Regex(regexStr, RegexOption.IGNORE_CASE).matches(url)
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun executeScripts(
        originUrl: String,
        root: HtmlParser.ElementNode,
        scripts: List<String>,
        timeoutMs: Long = 500L,
        fingerprintProfile: FingerprintShield.Profile? = null,
        isEphemeral: Boolean = false
    ): ExecutionReport {
        return executeAll(originUrl, root, scripts, emptyList(), timeoutMs, fingerprintProfile, isEphemeral)
    }

    fun executeAll(
        originUrl: String,
        root: HtmlParser.ElementNode,
        pageScripts: List<String>,
        userscripts: List<HoloDatabaseHelper.UserscriptEntry>,
        timeoutMs: Long = 500L,
        fingerprintProfile: FingerprintShield.Profile? = null,
        isEphemeral: Boolean = false
    ): ExecutionReport {
        val originHost = SecurityPolicy.extractHost(originUrl).ifEmpty { "local" }
        val storagePrefs = context.getSharedPreferences(
            "holo_js_ls_${SecurityPolicy.sanitizePrefsSuffix(originHost)}",
            Context.MODE_PRIVATE
        )
        val deadline = System.currentTimeMillis() + timeoutMs
        var executed = 0
        var matchedUserscripts = 0
        var mutations = 0
        var aborted = false
        val injectedCss = ArrayList<String>()
        val detectedStreams = LinkedHashSet<String>()
        val spoofedDetails = LinkedHashSet<String>()
        var fpProbes = 0
        var redirectUrl: String? = null

        val combined = ArrayList<Pair<String, Boolean>>(pageScripts.size + userscripts.size)
        for (s in pageScripts) {
            if (!s.startsWith("// external-src:")) combined.add(s to false)
        }
        for (u in userscripts) {
            if (u.enabled && matchesUrlPattern(u.matchPattern, originUrl)) {
                matchedUserscripts++
                combined.add(u.scriptCode to true)
            }
        }

        val streamRegex = Regex("""new\s+(?:WebSocket|EventSource)\(\s*['"]([^'"]+)['"]""")
        for ((script, _) in combined) {
            if (System.currentTimeMillis() > deadline) {
                aborted = true
                break
            }
            if (fingerprintProfile != null && fingerprintProfile.isActive) {
                val hits = FingerprintShield.inspectAndMaskScriptProbes(script, fingerprintProfile)
                if (hits.isNotEmpty()) {
                    fpProbes += hits.size
                    spoofedDetails.addAll(hits)
                }
            }
            for (sm in streamRegex.findAll(script)) {
                detectedStreams.add(sm.groupValues[1])
            }
            executed++
            val statements = splitStatements(script)
            var steps = 0
            for (rawStmt in statements) {
                if (++steps > 600 || System.currentTimeMillis() > deadline) {
                    aborted = true
                    break
                }
                val stmt = rawStmt.trim()
                if (stmt.isEmpty() || stmt.startsWith("//") || stmt.startsWith("/*")) continue

                // GM_addStyle('css...')
                val gmCss = Regex("""GM_addStyle\(\s*['"]([\s\S]*?)['"]\s*\)""").find(stmt)
                if (gmCss != null) {
                    val rawCss = gmCss.groupValues[1]
                    val cleanCss = sanitizeCss(rawCss)
                    if (cleanCss.isNotBlank()) {
                        injectedCss.add(cleanCss)
                        mutations++
                    }
                    continue
                }

                // localStorage.setItem('k', 'v')
                val lsSet = Regex("""localStorage\.setItem\(\s*['"]([^'"]+)['"]\s*,\s*['"]([^'"]*)['"]\s*\)""")
                    .find(stmt)
                if (lsSet != null) {
                    val key = lsSet.groupValues[1]
                    if (!isEphemeral && !org.holo.web.inspector.StorageInspectorDialog.isLocalStorageLocked(context, originHost, key)) {
                        storagePrefs.edit().putString(key, lsSet.groupValues[2]).apply()
                    }
                    continue
                }

                // window.location.href = '...'
                val locMatch = Regex("""(?:window\.)?location(?:\.href)?\s*=\s*['"]([^'"]+)['"]""").find(stmt)
                if (locMatch != null) {
                    val candidate = locMatch.groupValues[1].trim()
                    if (SecurityPolicy.canNavigate(originUrl, candidate)) {
                        redirectUrl = candidate
                        mutations++
                    }
                    continue
                }

                // document.getElementById('id').textContent = '...'
                val byIdText = Regex("""document\.getElementById\(\s*['"]([^'"]+)['"]\s*\)\.(textContent|innerText)\s*=\s*['"]([^'"]*)['"]""")
                    .find(stmt)
                if (byIdText != null) {
                    val target = findElementById(root, byIdText.groupValues[1])
                    if (target != null) {
                        target.children.clear()
                        target.children.add(HtmlParser.TextNode(byIdText.groupValues[3]))
                        mutations++
                    }
                    continue
                }

                // document.getElementById('id').style.display = 'none'|'block'
                val byIdDisplay = Regex("""document\.getElementById\(\s*['"]([^'"]+)['"]\s*\)\.style\.display\s*=\s*['"]([^'"]+)['"]""")
                    .find(stmt)
                if (byIdDisplay != null) {
                    val target = findElementById(root, byIdDisplay.groupValues[1])
                    if (target != null) {
                        val existing = target.attrs["style"] ?: ""
                        target.attrs["style"] = "$existing;display:${byIdDisplay.groupValues[2]}"
                        mutations++
                    }
                    continue
                }

                // document.querySelector('sel').style.display = '...' or querySelectorAll('sel').style.display = '...'
                val qsDisplay = Regex("""document\.querySelector(All)?\(\s*['"]([^'"]+)['"]\s*\)\.style\.display\s*=\s*['"]([^'"]+)['"]""")
                    .find(stmt)
                if (qsDisplay != null) {
                    val all = qsDisplay.groupValues[1] == "All"
                    val targets = findBySimpleSelector(root, qsDisplay.groupValues[2], firstOnly = !all)
                    for (target in targets) {
                        val existing = target.attrs["style"] ?: ""
                        target.attrs["style"] = "$existing;display:${qsDisplay.groupValues[3]}"
                        mutations++
                    }
                    continue
                }

                // document.querySelectorAll('sel').forEach(el => el.remove() | el.style.display = 'none')
                val qsaForEach = Regex("""document\.querySelectorAll\(\s*['"]([^'"]+)['"]\s*\)\.forEach\((.+)\)""")
                    .find(stmt)
                if (qsaForEach != null) {
                    val targets = findBySimpleSelector(root, qsaForEach.groupValues[1], firstOnly = false)
                    val body = qsaForEach.groupValues[2]
                    val displayMatch = Regex("""\.style\.display\s*=\s*['"]([^'"]+)['"]""").find(body)
                    val isRemove = body.contains(".remove()")
                    for (target in targets) {
                        if (isRemove) {
                            val existing = target.attrs["style"] ?: ""
                            target.attrs["style"] = "$existing;display:none"
                            target.children.clear()
                            mutations++
                        } else if (displayMatch != null) {
                            val existing = target.attrs["style"] ?: ""
                            target.attrs["style"] = "$existing;display:${displayMatch.groupValues[1]}"
                            mutations++
                        }
                    }
                    continue
                }

                // document.querySelectorAll('sel') display or remove()
                val qsaRemove = Regex("""document\.querySelector(All)?\(\s*['"]([^'"]+)['"]\s*\)\.remove\(\)""")
                    .find(stmt)
                if (qsaRemove != null) {
                    val all = qsaRemove.groupValues[1] == "All"
                    val targets = findBySimpleSelector(root, qsaRemove.groupValues[2], firstOnly = !all)
                    for (target in targets) {
                        val existing = target.attrs["style"] ?: ""
                        target.attrs["style"] = "$existing;display:none"
                        target.children.clear()
                        mutations++
                    }
                    continue
                }

                // classList.add('cls') / classList.remove('cls')
                val classListMatch = Regex("""document\.(getElementById|querySelector|querySelectorAll)\(\s*['"]([^'"]+)['"]\s*\)\.classList\.(add|remove)\(\s*['"]([^'"]+)['"]\s*\)""")
                    .find(stmt)
                if (classListMatch != null) {
                    val method = classListMatch.groupValues[1]
                    val selector = if (method == "getElementById") "#${classListMatch.groupValues[2]}" else classListMatch.groupValues[2]
                    val targets = findBySimpleSelector(root, selector, firstOnly = method != "querySelectorAll")
                    val op = classListMatch.groupValues[3]
                    val cls = classListMatch.groupValues[4].trim()
                    if (cls.isNotEmpty()) {
                        for (target in targets) {
                            val cur = target.classes.toMutableList()
                            if (op == "add" && cls !in cur) cur.add(cls)
                            if (op == "remove") cur.remove(cls)
                            target.attrs["class"] = cur.joinToString(" ")
                            mutations++
                        }
                    }
                    continue
                }

                // setAttribute('k', 'v')
                val setAttrMatch = Regex("""document\.(getElementById|querySelector|querySelectorAll)\(\s*['"]([^'"]+)['"]\s*\)\.setAttribute\(\s*['"]([^'"]+)['"]\s*,\s*['"]([^'"]*)['"]\s*\)""")
                    .find(stmt)
                if (setAttrMatch != null) {
                    val method = setAttrMatch.groupValues[1]
                    val selector = if (method == "getElementById") "#${setAttrMatch.groupValues[2]}" else setAttrMatch.groupValues[2]
                    val targets = findBySimpleSelector(root, selector, firstOnly = method != "querySelectorAll")
                    val attrName = setAttrMatch.groupValues[3].trim().lowercase(Locale.US)
                    val attrVal = setAttrMatch.groupValues[4]
                    val isSafeAttr = attrName.isNotEmpty() && !attrName.startsWith("on") && attrName != "srcdoc"
                    val isSafeVal = when (attrName) {
                        "href", "src", "action", "data" -> {
                            val lowerVal = attrVal.trim().lowercase(Locale.US)
                            !lowerVal.startsWith("javascript:") &&
                            !lowerVal.startsWith("data:") &&
                            !lowerVal.startsWith("file:") &&
                            !lowerVal.startsWith("intent:") &&
                            !lowerVal.startsWith("content:") &&
                            !attrVal.contains('\r') && !attrVal.contains('\n') && !attrVal.contains('\u0000')
                        }
                        else -> true
                    }
                    if (isSafeAttr && isSafeVal) {
                        for (target in targets) {
                            target.attrs[attrName] = attrVal
                            mutations++
                        }
                    }
                    continue
                }

                // removeAttribute('k')
                val remAttrMatch = Regex("""document\.(getElementById|querySelector|querySelectorAll)\(\s*['"]([^'"]+)['"]\s*\)\.removeAttribute\(\s*['"]([^'"]+)['"]\s*\)""")
                    .find(stmt)
                if (remAttrMatch != null) {
                    val method = remAttrMatch.groupValues[1]
                    val selector = if (method == "getElementById") "#${remAttrMatch.groupValues[2]}" else remAttrMatch.groupValues[2]
                    val targets = findBySimpleSelector(root, selector, firstOnly = method != "querySelectorAll")
                    val attrName = remAttrMatch.groupValues[3].trim().lowercase()
                    for (target in targets) {
                        if (target.attrs.remove(attrName) != null) mutations++
                    }
                    continue
                }

                // document.querySelector('sel').textContent = '...'
                val qsText = Regex("""document\.querySelector\(\s*['"]([^'"]+)['"]\s*\)\.(textContent|innerText)\s*=\s*['"]([^'"]*)['"]""")
                    .find(stmt)
                if (qsText != null) {
                    val targets = findBySimpleSelector(root, qsText.groupValues[1], firstOnly = true)
                    for (target in targets) {
                        target.children.clear()
                        target.children.add(HtmlParser.TextNode(qsText.groupValues[3]))
                        mutations++
                    }
                    continue
                }

                // document.querySelector('video').playbackRate = 1.5
                val playback = Regex("""playbackRate\s*=\s*([0-9]+(?:\.[0-9]+)?)""").find(stmt)
                if (playback != null) {
                    val rate = playback.groupValues[1]
                    val videos = findBySimpleSelector(root, "video", firstOnly = false)
                    for (v in videos) {
                        v.children.clear()
                        v.children.add(HtmlParser.TextNode("[Video · ${rate}x]"))
                        mutations++
                    }
                }
            }
            if (aborted) break
        }
        return ExecutionReport(
            scriptsExecuted = executed,
            mutationsApplied = mutations,
            abortedByWatchdog = aborted,
            userscriptsMatched = matchedUserscripts,
            injectedCss = injectedCss,
            redirectUrl = redirectUrl,
            detectedStreams = detectedStreams.toList(),
            fingerprintProbesSpoofed = fpProbes,
            spoofedApiDetails = spoofedDetails.toList()
        )
    }

    private fun findBySimpleSelector(
        root: HtmlParser.ElementNode,
        selector: String,
        firstOnly: Boolean
    ): List<HtmlParser.ElementNode> {
        val sel = selector.trim()
        val result = ArrayList<HtmlParser.ElementNode>()
        if (sel.isEmpty()) return result
        val stack = ArrayList<HtmlParser.ElementNode>(32)
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeAt(stack.size - 1)
            val matched = when {
                sel.startsWith("#") -> node.id == sel.substring(1)
                sel.startsWith(".") -> sel.substring(1) in node.classes
                else -> node.tag.equals(sel, ignoreCase = true)
            }
            if (matched) {
                result.add(node)
                if (firstOnly) return result
            }
            for (idx in node.children.size - 1 downTo 0) {
                val child = node.children[idx]
                if (child is HtmlParser.ElementNode) {
                    stack.add(child)
                }
            }
        }
        return result
    }

    private fun splitStatements(script: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var quote: Char = '\u0000'
        var escaped = false
        for (ch in script) {
            if (escaped) {
                cur.append(ch)
                escaped = false
                continue
            }
            if (ch == '\\' && quote != '\u0000') {
                cur.append(ch)
                escaped = true
                continue
            }
            if (quote != '\u0000') {
                cur.append(ch)
                if (ch == quote) quote = '\u0000'
                continue
            }
            if (ch == '\'' || ch == '"' || ch == '`') {
                quote = ch
                cur.append(ch)
            } else if (ch == ';' || ch == '\n') {
                val stmt = cur.toString().trim()
                if (stmt.isNotEmpty()) out.add(stmt)
                cur.setLength(0)
            } else {
                cur.append(ch)
            }
        }
        val tail = cur.toString().trim()
        if (tail.isNotEmpty()) out.add(tail)
        return out
    }

    private fun findElementById(
        root: HtmlParser.ElementNode,
        id: String
    ): HtmlParser.ElementNode? = findBySimpleSelector(root, "#$id", firstOnly = true).firstOrNull()

    private fun sanitizeCss(css: String): String {
        return css.replace(Regex("""expression\s*\(|behavior\s*:|url\s*\(\s*['"]?javascript:|</style>""", RegexOption.IGNORE_CASE), "")
    }
}
