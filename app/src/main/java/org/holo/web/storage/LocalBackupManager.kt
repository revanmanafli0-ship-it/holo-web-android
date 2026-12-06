/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.storage

import android.content.Context
import android.util.Base64
import org.holo.web.BrowserPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.Charset
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Offline, zero-server JSON and AES-256 + HMAC-SHA256 encrypted local backup & restore
 * compatible with Android API 10 through API 36 without external dependencies.
 */
object LocalBackupManager {

    private val UTF8: Charset = Charset.forName("UTF-8")
    private const val KDF_ITERATIONS = 65536
    private const val FORMAT_TAG = "holoweb_backup_v1"

    data class RestoreSummary(
        val bookmarksRestored: Int,
        val rulesRestored: Int,
        val userscriptsRestored: Int
    )

    fun exportToJsonString(context: Context, db: HoloDatabaseHelper): String {
        val root = JSONObject()
        root.put("format", FORMAT_TAG)
        root.put("exportedAt", System.currentTimeMillis())

        val prefs = JSONObject().apply {
            put("dark_theme", BrowserPreferences.isDarkTheme(context))
            put("toolbar_bottom", BrowserPreferences.isToolbarBottom(context))
            put("adblock_enabled", BrowserPreferences.isAdblockEnabled(context))
            put("js_sandbox_enabled", BrowserPreferences.isJsSandboxEnabled(context))
            put("tor_proxy_enabled", BrowserPreferences.isTorProxyEnabled(context))
            put("socks_proxy_host", BrowserPreferences.getSocksProxyHost(context))
            put("socks_proxy_port", BrowserPreferences.getSocksProxyPort(context))
            put("dns_mode", BrowserPreferences.getDnsMode(context).id)
            put("holorelay_url", BrowserPreferences.getHoloRelayUrl(context))
            put("search_engine", BrowserPreferences.getSearchEngine(context))
            put("text_zoom", BrowserPreferences.getTextZoom(context).toDouble())
            put("click_sounds", BrowserPreferences.isClickSoundsEnabled(context))
            put("volume_key_scroll", BrowserPreferences.isVolumeKeyScrollEnabled(context))
            put("auto_reader_heavy", BrowserPreferences.isAutoReaderHeavyEnabled(context))
            put("classic_web_mode", BrowserPreferences.isClassicWebModeEnabled(context))
            put("ua_profile", BrowserPreferences.getUserAgentProfile(context))
        }
        root.put("preferences", prefs)

        val bms = JSONArray()
        for (b in db.getBookmarks()) {
            bms.put(JSONObject().apply {
                put("title", b.title)
                put("url", b.url)
            })
        }
        root.put("bookmarks", bms)

        val rules = JSONArray()
        for (r in db.getAllRewriteRules()) {
            rules.put(JSONObject().apply {
                put("ruleName", r.ruleName)
                put("urlRegex", r.urlRegex)
                put("replacementPattern", r.replacementPattern)
                put("customUserAgent", r.customUserAgent ?: "")
                put("enabled", r.enabled)
                put("priority", r.priority)
            })
        }
        root.put("rewriteRules", rules)

        val scripts = JSONArray()
        for (s in db.getUserscripts(onlyEnabled = false)) {
            scripts.put(JSONObject().apply {
                put("name", s.name)
                put("matchPattern", s.matchPattern)
                put("scriptCode", s.scriptCode)
                put("enabled", s.enabled)
            })
        }
        root.put("userscripts", scripts)

        return root.toString(2)
    }

    fun encryptBackup(plainJson: String, passphrase: String): String {
        require(passphrase.isNotEmpty()) { "Passphrase required" }
        val rng = SecureRandom()
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val iv = ByteArray(16).also { rng.nextBytes(it) }
        val (encKey, macKey) = deriveKeys(passphrase, salt)

        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(iv))
        val ciphertext = cipher.doFinal(plainJson.toByteArray(UTF8))

        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(macKey, "HmacSHA256"))
        mac.update(salt)
        mac.update(iv)
        mac.update(ciphertext)
        val tag = mac.doFinal()

        return JSONObject().apply {
            put("format", FORMAT_TAG)
            put("encrypted", true)
            put("kdf", "PBKDF2WithHmacSHA1")
            put("iter", KDF_ITERATIONS)
            put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            put("mac", Base64.encodeToString(tag, Base64.NO_WRAP))
            put("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
        }.toString(2)
    }

    fun decryptBackup(rawText: String, passphrase: String?): String {
        val obj = JSONObject(rawText)
        if (!obj.optBoolean("encrypted", false)) {
            return rawText
        }
        require(!passphrase.isNullOrEmpty()) { "Passphrase required" }
        val salt = Base64.decode(obj.getString("salt"), Base64.NO_WRAP)
        val iv = Base64.decode(obj.getString("iv"), Base64.NO_WRAP)
        val expectedMac = Base64.decode(obj.getString("mac"), Base64.NO_WRAP)
        val ciphertext = Base64.decode(obj.getString("ciphertext"), Base64.NO_WRAP)

        val (encKey, macKey) = deriveKeys(passphrase, salt, obj.optInt("iter", KDF_ITERATIONS))
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(macKey, "HmacSHA256"))
        mac.update(salt)
        mac.update(iv)
        mac.update(ciphertext)
        val actualMac = mac.doFinal()
        if (!MessageDigest.isEqual(expectedMac, actualMac)) {
            throw SecurityException("Invalid passphrase or tampered backup")
        }

        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(iv))
        val plainBytes = cipher.doFinal(ciphertext)
        return String(plainBytes, UTF8)
    }

    fun restoreFromPayload(
        context: Context,
        db: HoloDatabaseHelper,
        rawText: String,
        passphrase: String? = null
    ): RestoreSummary {
        val plainJson = decryptBackup(rawText, passphrase)
        val obj = JSONObject(plainJson)
        if (obj.optString("format") != FORMAT_TAG) {
            throw IllegalArgumentException("Unsupported backup format")
        }

        obj.optJSONObject("preferences")?.let { p ->
            if (p.has("dark_theme")) BrowserPreferences.setDarkTheme(context, p.getBoolean("dark_theme"))
            if (p.has("toolbar_bottom")) BrowserPreferences.setToolbarBottom(context, p.getBoolean("toolbar_bottom"))
            if (p.has("adblock_enabled")) BrowserPreferences.setAdblockEnabled(context, p.getBoolean("adblock_enabled"))
            if (p.has("js_sandbox_enabled")) BrowserPreferences.setJsSandboxEnabled(context, p.getBoolean("js_sandbox_enabled"))
            if (p.has("tor_proxy_enabled")) BrowserPreferences.setTorProxyEnabled(context, p.getBoolean("tor_proxy_enabled"))
            if (p.has("socks_proxy_host")) BrowserPreferences.setSocksProxyHost(context, p.getString("socks_proxy_host"))
            if (p.has("socks_proxy_port")) BrowserPreferences.setSocksProxyPort(context, p.getInt("socks_proxy_port"))
            if (p.has("dns_mode")) BrowserPreferences.setDnsMode(context, BrowserPreferences.DnsMode.fromId(p.getString("dns_mode")))
            if (p.has("holorelay_url")) BrowserPreferences.setHoloRelayUrl(context, p.getString("holorelay_url"))
            if (p.has("search_engine")) BrowserPreferences.setSearchEngine(context, p.getString("search_engine"))
            if (p.has("text_zoom")) BrowserPreferences.setTextZoom(context, p.getDouble("text_zoom").toFloat())
            if (p.has("click_sounds")) BrowserPreferences.setClickSoundsEnabled(context, p.getBoolean("click_sounds"))
            if (p.has("volume_key_scroll")) BrowserPreferences.setVolumeKeyScrollEnabled(context, p.getBoolean("volume_key_scroll"))
            if (p.has("auto_reader_heavy")) BrowserPreferences.setAutoReaderHeavyEnabled(context, p.getBoolean("auto_reader_heavy"))
            if (p.has("classic_web_mode")) BrowserPreferences.setClassicWebModeEnabled(context, p.getBoolean("classic_web_mode"))
            if (p.has("ua_profile")) BrowserPreferences.setUserAgentProfile(context, p.getString("ua_profile"))
        }

        var bmCount = 0
        obj.optJSONArray("bookmarks")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                if (db.addBookmark(item.optString("title"), item.optString("url"))) {
                    bmCount++
                }
            }
        }

        var ruleCount = 0
        val existingRules = db.getAllRewriteRules().map { it.ruleName to it.urlRegex }.toSet()
        obj.optJSONArray("rewriteRules")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                val name = item.optString("ruleName").take(100)
                val regex = item.optString("urlRegex")
                val isValidRegex = regex.length in 1..1000 && try { Regex(regex); true } catch (_: Throwable) { false }
                if (name.isNotBlank() && isValidRegex && !existingRules.contains(name to regex)) {
                    val ua = item.optString("customUserAgent").ifEmpty { null }
                    if (db.addRewriteRule(name, regex, item.optString("replacementPattern"), ua, item.optBoolean("enabled", true), item.optInt("priority", 100)) > 0) {
                        ruleCount++
                    }
                }
            }
        }

        var scriptCount = 0
        val existingScripts = db.getUserscripts().map { it.name }.toSet()
        obj.optJSONArray("userscripts")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                val name = item.optString("name").take(100)
                val code = item.optString("scriptCode")
                if (name.isNotBlank() && code.isNotBlank() && code.length <= 100_000 && !existingScripts.contains(name)) {
                    if (db.addUserscript(name, item.optString("matchPattern", "*://*/*"), code, item.optBoolean("enabled", true)) > 0) {
                        scriptCount++
                    }
                }
            }
        }

        return RestoreSummary(bmCount, ruleCount, scriptCount)
    }

    fun getBackupDir(context: Context): File {
        val dir = File(DownloadStorage.getLegacyDownloadDir(context), "backups")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun saveBackupToFile(context: Context, db: HoloDatabaseHelper, passphrase: String?): File {
        val json = exportToJsonString(context, db)
        val encrypted = !passphrase.isNullOrEmpty()
        val payload = if (encrypted) encryptBackup(json, passphrase!!) else json
        val ext = if (encrypted) "holobackup" else "json"
        val file = File(getBackupDir(context), "holoweb_backup_${System.currentTimeMillis()}.$ext")
        file.writeText(payload, UTF8)
        return file
    }

    private fun deriveKeys(
        passphrase: String,
        salt: ByteArray,
        iterations: Int = KDF_ITERATIONS
    ): Pair<ByteArray, ByteArray> {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations.coerceIn(10_000, 500_000), 512)
        val full = factory.generateSecret(spec).encoded
        return full.copyOfRange(0, 32) to full.copyOfRange(32, 64)
    }
}
