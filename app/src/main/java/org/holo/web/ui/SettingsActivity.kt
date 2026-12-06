/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.BuildConfig
import org.holo.web.HoloApplication
import org.holo.web.R
import org.holo.web.i18n.HoloTypefaceCache
import org.holo.web.i18n.LocaleManager
import org.holo.web.inspector.HeaderRulesDialog
import org.holo.web.inspector.TofuPinsDialog
import org.holo.web.storage.HoloFileProvider
import org.holo.web.storage.LocalBackupManager
import java.io.File
import java.nio.charset.Charset
import java.util.concurrent.Executors

class SettingsActivity : Activity() {

    companion object {
        private const val REQ_CREATE_PLAIN_BACKUP = 4101
        private const val REQ_CREATE_ENC_BACKUP = 4102
        private const val REQ_OPEN_BACKUP = 4103
        private const val REQ_EXPORT_BOOKMARKS_SAF = 4104
        private const val REQ_EXPORT_RADIX_SAF = 4105
    }

    private var darkTheme = true
    private var langTag = "en"
    private var pendingBackupPassphrase: String? = null
    private val bgPool = Executors.newSingleThreadExecutor()

    override fun attachBaseContext(newBase: Context) {
        val lang = LocaleManager.getSavedLanguage(newBase)
        super.attachBaseContext(LocaleManager.applyLocale(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        darkTheme = BrowserPreferences.isDarkTheme(this)
        HoloColors.isEcoHighContrast = BrowserPreferences.isUltraPowerSaverEnabled(this)
        setTheme(if (darkTheme || HoloColors.isEcoHighContrast) R.style.HoloWebTheme_Dark else R.style.HoloWebTheme_Light)
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        langTag = LocaleManager.getSavedLanguage(this)
        applySystemBars()
        applyPrivacyWindowFlags()
        buildUi()
        LocaleManager.applyRtlMirrorIfNeeded(window.decorView, langTag)
    }

    override fun onResume() {
        super.onResume()
        applyPrivacyWindowFlags()
    }

    private fun applyPrivacyWindowFlags() {
        if (BrowserPreferences.isDarkWebModeEnabled(this) ||
            BrowserPreferences.isSecurityEnhancementEnabled(this)
        ) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    @Suppress("DEPRECATION")
    private fun applySystemBars() {
        if (Build.VERSION.SDK_INT >= 21) {
            window.statusBarColor = HoloColors.bg(darkTheme)
            window.navigationBarColor = HoloColors.bg(darkTheme)
            var vis = window.decorView.systemUiVisibility
            if (Build.VERSION.SDK_INT >= 23) {
                vis = if (!darkTheme) {
                    vis or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                } else {
                    vis and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
                }
            }
            if (Build.VERSION.SDK_INT >= 26) {
                vis = if (!darkTheme) {
                    vis or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                } else {
                    vis and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
                }
            }
            window.decorView.systemUiVisibility = vis
        }
    }

    private fun buildUi() {
        val dp = resources.displayMetrics.density
        val app = application as HoloApplication

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(HoloColors.bg(darkTheme))
            if (Build.VERSION.SDK_INT >= 21) fitsSystemWindows = true
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBgCompat(HoloToolbarBgDrawable(dp, darkTheme))
            minimumHeight = (48 * dp).toInt()
        }
        val backBtn = android.widget.ImageView(this).apply {
            setImageDrawable(HoloChevronDrawable(ChevronDirection.LEFT, dp, HoloColors.HOLO_BLUE, HoloColors.textDisabled(darkTheme)))
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            minimumWidth = (48 * dp).toInt()
            minimumHeight = (48 * dp).toInt()
            contentDescription = getString(R.string.back)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                playSoundIfEnabled(it)
                finish()
            }
        }
        val titleTv = TextView(this).apply {
            text = getString(R.string.settings)
            textSize = 17f
            typeface = HoloTypefaceCache.getUiTypeface(langTag)
            setTextColor(HoloColors.textPrimary(darkTheme))
            setPadding((6 * dp).toInt(), 0, 0, 0)
        }
        header.addView(backBtn, LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt()))
        header.addView(View(this).apply {
            setBackgroundColor(HoloColors.divider(darkTheme))
            layoutParams = LinearLayout.LayoutParams(maxOf(1, dp.toInt()), (26 * dp).toInt())
        })
        header.addView(titleTv)
        root.addView(header)

        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * dp).toInt()
            setPadding(p, p, p, p)
        }

        // Category 1: INTERFACE & CONTROLS
        list.addView(sectionHeader(dp, getString(R.string.theme_mode).uppercase()))

        val langSummary = if (LocaleManager.isAutoMode(this)) {
            "Auto -> ${LocaleManager.getNativeName(langTag)}"
        } else {
            LocaleManager.getNativeName(langTag)
        }
        list.addView(actionRow(dp, getString(R.string.language), langSummary) {
            val entries = ArrayList<String>(LocaleManager.SUPPORTED_LANGUAGES.size + 1)
            val resolvedSystem = LocaleManager.resolveFromSystemLocale(LocaleManager.getSystemLocale())
            entries.add("Auto (${LocaleManager.getNativeName(resolvedSystem)})")
            for (opt in LocaleManager.SUPPORTED_LANGUAGES) {
                entries.add("${opt.nativeName} (${opt.tag})")
            }
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.language)
                .setItems(entries.toTypedArray()) { _, idx ->
                    val chosen = if (idx == 0) {
                        LocaleManager.MODE_AUTO
                    } else {
                        LocaleManager.SUPPORTED_LANGUAGES[idx - 1].tag
                    }
                    LocaleManager.setLanguage(this, chosen)
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        list.addView(actionRow(
            dp,
            getString(R.string.theme_mode),
            if (darkTheme) getString(R.string.theme_dark) else getString(R.string.theme_light)
        ) {
            BrowserPreferences.setDarkTheme(this, !darkTheme)
            safeRecreate()
        })
        list.addView(divider(dp))

        val isBottom = BrowserPreferences.isToolbarBottom(this)
        list.addView(actionRow(
            dp,
            getString(R.string.toolbar_position),
            if (isBottom) getString(R.string.toolbar_bottom) else getString(R.string.toolbar_top)
        ) {
            BrowserPreferences.setToolbarBottom(this, !isBottom)
            safeRecreate()
        })
        list.addView(divider(dp))

        val zoom = BrowserPreferences.getTextZoom(this)
        val zoomLabel = "${(zoom * 100).toInt()}%"
        list.addView(actionRow(dp, getString(R.string.text_zoom), zoomLabel) {
            val factors = floatArrayOf(0.8f, 1.0f, 1.25f, 1.5f)
            val labels = arrayOf("80%", "100%", "125%", "150%")
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.text_zoom)
                .setItems(labels) { _, idx ->
                    BrowserPreferences.setTextZoom(this, factors[idx])
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.click_sounds), BrowserPreferences.isClickSoundsEnabled(this)) { checked ->
            BrowserPreferences.setClickSoundsEnabled(this, checked)
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.volume_key_scroll), BrowserPreferences.isVolumeKeyScrollEnabled(this)) { checked ->
            BrowserPreferences.setVolumeKeyScrollEnabled(this, checked)
        })
        list.addView(divider(dp))

        val curFont = BrowserPreferences.getReadingFontFamily(this)
        val fontLabel = when (curFont) {
            "serif" -> "Serif"
            "mono" -> "Monospace"
            else -> "Sans-Serif"
        }
        list.addView(actionRow(dp, getString(R.string.reading_font), fontLabel) {
            val ids = arrayOf("sans", "serif", "mono")
            val labels = arrayOf("Sans-Serif", "Serif", "Monospace")
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.reading_font)
                .setItems(labels) { _, which ->
                    BrowserPreferences.setReadingFontFamily(this, ids[which])
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        val curSpacing = BrowserPreferences.getLineSpacingMultiplier(this)
        list.addView(actionRow(dp, getString(R.string.line_spacing), "${curSpacing}x") {
            val vals = floatArrayOf(1.15f, 1.25f, 1.45f, 1.7f)
            val labels = arrayOf("1.15x", "1.25x (Default)", "1.45x", "1.70x")
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.line_spacing)
                .setItems(labels) { _, which ->
                    BrowserPreferences.setLineSpacingMultiplier(this, vals[which])
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        val curChars = BrowserPreferences.getMaxLineChars(this)
        list.addView(actionRow(dp, getString(R.string.max_line_width), if (curChars == 0) "Full" else "$curChars ch") {
            val vals = intArrayOf(0, 65, 80)
            val labels = arrayOf("Full Width", "65 characters", "80 characters")
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.max_line_width)
                .setItems(labels) { _, which ->
                    BrowserPreferences.setMaxLineChars(this, vals[which])
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.paginated_mode), BrowserPreferences.isPaginatedModeEnabled(this)) { checked ->
            BrowserPreferences.setPaginatedModeEnabled(this, checked)
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.eco_mode_pref), BrowserPreferences.isUltraPowerSaverEnabled(this)) { checked ->
            BrowserPreferences.setUltraPowerSaverEnabled(this, checked)
            HoloColors.isEcoHighContrast = checked
            safeRecreate()
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.auto_eco_battery_pref), BrowserPreferences.isAutoLowBatteryEcoEnabled(this)) { checked ->
            BrowserPreferences.setAutoLowBatteryEcoEnabled(this, checked)
        })

        // Category 2: ENGINE, READER & USERSCRIPTS
        list.addView(sectionHeader(dp, "ENGINE & CLASSIC WEB"))

        list.addView(toggleRow(dp, getString(R.string.auto_reader_heavy), BrowserPreferences.isAutoReaderHeavyEnabled(this)) { checked ->
            BrowserPreferences.setAutoReaderHeavyEnabled(this, checked)
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.classic_web_mode), BrowserPreferences.isClassicWebModeEnabled(this)) { checked ->
            BrowserPreferences.setClassicWebModeEnabled(this, checked)
        })
        list.addView(divider(dp))

        val uaProfile = BrowserPreferences.getUserAgentProfile(this)
        val uaLabel = when (uaProfile) {
            "classic_desktop" -> getString(R.string.ua_classic_desktop)
            "retro_android4" -> getString(R.string.ua_retro_android4)
            "text_lite" -> getString(R.string.ua_text_lite)
            else -> getString(R.string.ua_holo_mobile)
        }
        list.addView(actionRow(dp, getString(R.string.ua_profile), uaLabel) {
            val ids = arrayOf("holo_mobile", "classic_desktop", "retro_android4", "text_lite")
            val labels = arrayOf(
                getString(R.string.ua_holo_mobile),
                getString(R.string.ua_classic_desktop),
                getString(R.string.ua_retro_android4),
                getString(R.string.ua_text_lite)
            )
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.ua_profile)
                .setItems(labels) { _, which ->
                    BrowserPreferences.setUserAgentProfile(this, ids[which])
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        val enabledScripts = app.mainDb.getUserscripts(onlyEnabled = true).size
        list.addView(actionRow(dp, getString(R.string.userscripts), "$enabledScripts enabled") {
            UserscriptsDialog.show(this, app.mainDb) {
                safeRecreate()
            }
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.on_demand_images), BrowserPreferences.isOnDemandImagesEnabled(this)) { checked ->
            BrowserPreferences.setOnDemandImagesEnabled(this, checked)
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.data_saver_images), BrowserPreferences.isDataSaverCompressionEnabled(this)) { checked ->
            BrowserPreferences.setDataSaverCompressionEnabled(this, checked)
        })
        list.addView(divider(dp))

        val curWorkspace = BrowserPreferences.getActiveProfile(this)
        val curWorkspaceLabel = when (curWorkspace) {
            BrowserPreferences.WorkspaceProfile.TOR_ISOLATED -> getString(R.string.profile_tor)
            BrowserPreferences.WorkspaceProfile.RETRO -> getString(R.string.profile_retro)
            BrowserPreferences.WorkspaceProfile.DAILY -> getString(R.string.profile_daily)
        }
        list.addView(actionRow(dp, getString(R.string.workspace_profile), curWorkspaceLabel) {
            val profiles = BrowserPreferences.WorkspaceProfile.values()
            val labels = arrayOf(
                getString(R.string.profile_daily),
                getString(R.string.profile_tor),
                getString(R.string.profile_retro)
            )
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.workspace_profile)
                .setItems(labels) { _, which ->
                    val chosen = profiles[which]
                    BrowserPreferences.setActiveProfile(this, chosen)
                    when (chosen) {
                        BrowserPreferences.WorkspaceProfile.TOR_ISOLATED -> {
                            BrowserPreferences.setTorProxyEnabled(this, true)
                        }
                        BrowserPreferences.WorkspaceProfile.RETRO -> {
                            BrowserPreferences.setTorProxyEnabled(this, false)
                            BrowserPreferences.setClassicWebModeEnabled(this, true)
                            BrowserPreferences.setUserAgentProfile(this, "retro_android4")
                        }
                        BrowserPreferences.WorkspaceProfile.DAILY -> {
                            BrowserPreferences.setTorProxyEnabled(this, false)
                            BrowserPreferences.setUserAgentProfile(this, "holo_mobile")
                        }
                    }
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        val ruleCount = app.mainDb.getHeaderRules().size + app.mainDb.getDnsOverrides().size
        list.addView(actionRow(dp, getString(R.string.header_dns_rules), "$ruleCount rules") {
            HeaderRulesDialog.show(this, app.mainDb)
        })
        list.addView(divider(dp))

        val curRamMb = BrowserPreferences.getRamBudgetMb(this)
        list.addView(actionRow(dp, getString(R.string.ram_budget), if (curRamMb == 0) "Auto" else "$curRamMb MB") {
            val vals = intArrayOf(0, 16, 32, 64, 128)
            val labels = arrayOf("Auto (Device Profile)", "16 MB", "32 MB", "64 MB", "128 MB")
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.ram_budget)
                .setItems(labels) { _, which ->
                    BrowserPreferences.setRamBudgetMb(this, vals[which])
                    safeRecreate()
                }
                .show()
        })

        // Category 3: NETWORK & PRIVACY
        list.addView(sectionHeader(dp, getString(R.string.dns_mode).uppercase()))

        val dnsMode = BrowserPreferences.getDnsMode(this)
        list.addView(actionRow(dp, getString(R.string.dns_mode), dnsMode.name) {
            val modes = BrowserPreferences.DnsMode.values()
            val labels = modes.map { it.name }.toTypedArray()
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.dns_mode)
                .setItems(labels) { _, which ->
                    BrowserPreferences.setDnsMode(this, modes[which])
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        val curEngine = BrowserPreferences.getSearchEngine(this)
        val engineLabel = when (curEngine) {
            "google_udm14" -> "Google (udm=14)"
            "wikipedia" -> "Wikipedia"
            else -> "DuckDuckGo HTML"
        }
        list.addView(actionRow(dp, "Search Engine", engineLabel) {
            val ids = arrayOf("ddg", "wikipedia", "google_udm14")
            val labels = arrayOf("DuckDuckGo HTML", "Wikipedia", "Google (udm=14)")
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle("Search Engine")
                .setItems(labels) { _, which ->
                    BrowserPreferences.setSearchEngine(this, ids[which])
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.adblock_enabled), BrowserPreferences.isAdblockEnabled(this)) { checked ->
            BrowserPreferences.setAdblockEnabled(this, checked)
            app.adBlocker.enabled = checked
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.js_sandbox), BrowserPreferences.isJsSandboxEnabled(this)) { checked ->
            BrowserPreferences.setJsSandboxEnabled(this, checked)
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.dark_web_mode), BrowserPreferences.isDarkWebModeEnabled(this)) { checked ->
            BrowserPreferences.setDarkWebModeEnabled(this, checked)
            app.adBlocker.enabled = BrowserPreferences.isAdblockEnabled(this)
            org.holo.web.security.FingerprintShield.regenerate(BrowserPreferences.getFingerprintNoiseMode(this))
            if (checked) {
                org.holo.web.net.LanBridgeServer.stop()
                app.dnsResolver.clearCache()
                app.networkClient.clearConnectionPool()
            }
            if (BrowserPreferences.isTorProxyEnabled(this)) {
                org.holo.web.net.TorDaemonManager.startInBackground(this)
            } else {
                org.holo.web.net.TorDaemonManager.stopBuiltIn()
            }
            Toast.makeText(
                this,
                if (checked) R.string.dark_web_enabled_toast else R.string.dark_web_disabled_toast,
                Toast.LENGTH_SHORT
            ).show()
            safeRecreate()
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.security_enhancement_mode), BrowserPreferences.isSecurityEnhancementEnabled(this)) { checked ->
            BrowserPreferences.setSecurityEnhancementEnabled(this, checked)
            app.adBlocker.enabled = BrowserPreferences.isAdblockEnabled(this)
            org.holo.web.security.FingerprintShield.regenerate(BrowserPreferences.getFingerprintNoiseMode(this))
            if (checked) {
                org.holo.web.net.LanBridgeServer.stop()
                app.dnsResolver.clearCache()
                app.networkClient.clearConnectionPool()
            }
            Toast.makeText(
                this,
                if (checked) R.string.security_enhancement_enabled_toast else R.string.security_enhancement_disabled_toast,
                Toast.LENGTH_SHORT
            ).show()
            safeRecreate()
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.tor_proxy), BrowserPreferences.isTorProxyEnabled(this)) { checked ->
            BrowserPreferences.setTorProxyEnabled(this, checked)
            if (checked) {
                org.holo.web.net.TorDaemonManager.startInBackground(this)
            } else {
                org.holo.web.net.TorDaemonManager.stopBuiltIn()
            }
        })
        list.addView(divider(dp))

        val effectiveTorMode = org.holo.web.net.TorDaemonManager.resolveEffectiveMode(this)
        val builtInSupported = org.holo.web.net.TorDaemonManager.isBuiltInSupported()
        val torModeLabel = when {
            effectiveTorMode == org.holo.web.net.TorDaemonManager.MODE_BUILT_IN -> getString(R.string.tor_engine_builtin)
            !builtInSupported -> "${getString(R.string.tor_engine_external)} (API < 21)"
            else -> getString(R.string.tor_engine_external)
        }
        list.addView(actionRow(dp, getString(R.string.tor_engine_title), torModeLabel) {
            val labels = if (builtInSupported) {
                arrayOf(getString(R.string.tor_engine_builtin), getString(R.string.tor_engine_external))
            } else {
                arrayOf(getString(R.string.tor_engine_external))
            }
            val ids = if (builtInSupported) {
                arrayOf(org.holo.web.net.TorDaemonManager.MODE_BUILT_IN, org.holo.web.net.TorDaemonManager.MODE_EXTERNAL)
            } else {
                arrayOf(org.holo.web.net.TorDaemonManager.MODE_EXTERNAL)
            }
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.tor_engine_title)
                .setItems(labels) { _, which ->
                    val chosen = ids[which]
                    BrowserPreferences.setTorEngineMode(this, chosen)
                    if (chosen == org.holo.web.net.TorDaemonManager.MODE_EXTERNAL) {
                        org.holo.web.net.TorDaemonManager.stopBuiltIn()
                    } else if (BrowserPreferences.isTorProxyEnabled(this)) {
                        org.holo.web.net.TorDaemonManager.startInBackground(this)
                    }
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.tor_bridges_title), BrowserPreferences.isTorBridgesEnabled(this)) { checked ->
            BrowserPreferences.setTorBridgesEnabled(this, checked)
            org.holo.web.net.TorDaemonManager.restartIfRunning(this)
            Toast.makeText(
                this,
                if (checked) R.string.tor_bridges_enabled_toast else R.string.tor_bridges_disabled_toast,
                Toast.LENGTH_SHORT
            ).show()
        })
        list.addView(divider(dp))

        val curBridgeTransport = BrowserPreferences.getTorBridgeTransport(this)
        val bridgeTransportLabel = when (curBridgeTransport) {
            org.holo.web.net.TorBridgeConfig.TRANSPORT_OBFS4 -> "obfs4"
            org.holo.web.net.TorBridgeConfig.TRANSPORT_WEBTUNNEL -> "WebTunnel (HTTPS)"
            org.holo.web.net.TorBridgeConfig.TRANSPORT_SNOWFLAKE -> "Snowflake"
            org.holo.web.net.TorBridgeConfig.TRANSPORT_MEEK -> "meek"
            org.holo.web.net.TorBridgeConfig.TRANSPORT_CONJURE -> "conjure"
            else -> "Auto (WebTunnel + obfs4)"
        }
        list.addView(actionRow(dp, getString(R.string.tor_bridge_transport), bridgeTransportLabel) {
            val ids = org.holo.web.net.TorBridgeConfig.SUPPORTED_TRANSPORTS.toTypedArray()
            val labels = arrayOf(
                "Auto (WebTunnel + obfs4)",
                "obfs4",
                "WebTunnel (HTTPS)",
                "Snowflake",
                "meek",
                "conjure"
            )
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.tor_bridge_transport)
                .setItems(labels) { _, which ->
                    BrowserPreferences.setTorBridgeTransport(this, ids[which])
                    org.holo.web.net.TorDaemonManager.restartIfRunning(this)
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        val customLinesCount = org.holo.web.net.TorBridgeConfig.sanitizeBridgeLines(
            BrowserPreferences.getTorBridgeLines(this)
        ).size
        val customLinesSummary = if (customLinesCount == 0) {
            "Built-in presets (${curBridgeTransport.uppercase()})"
        } else {
            "$customLinesCount custom bridge line(s)"
        }
        list.addView(actionRow(dp, getString(R.string.tor_bridge_lines_title), customLinesSummary) {
            showBridgeLinesDialog(dp) { safeRecreate() }
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.tor_auto_onion_pref), BrowserPreferences.isAutoOnionTorEnabled(this)) { checked ->
            BrowserPreferences.setAutoOnionTorEnabled(this, checked)
        })
        list.addView(divider(dp))

        val curProxyHost = BrowserPreferences.getSocksProxyHost(this)
        val curProxyPort = BrowserPreferences.getSocksProxyPort(this)
        list.addView(actionRow(dp, getString(R.string.socks_proxy_config), "$curProxyHost:$curProxyPort") {
            showSocksConfigDialog(dp) { safeRecreate() }
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.tofu_pinning_pref), BrowserPreferences.isTofuPinningEnabled(this)) { checked ->
            BrowserPreferences.setTofuPinningEnabled(this, checked)
        })
        list.addView(divider(dp))

        val pinCount = app.mainDb.getAllTofuPins().size
        list.addView(actionRow(dp, getString(R.string.tofu_pins_title), "$pinCount pinned") {
            TofuPinsDialog.show(this, app.mainDb)
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.strip_tracking_params), BrowserPreferences.isQueryStripperEnabled(this)) { checked ->
            BrowserPreferences.setQueryStripperEnabled(this, checked)
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.first_party_isolation), BrowserPreferences.isFirstPartyIsolationEnabled(this)) { checked ->
            BrowserPreferences.setFirstPartyIsolationEnabled(this, checked)
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.hsts_strict_mode), BrowserPreferences.isHstsStrictEnabled(this)) { checked ->
            BrowserPreferences.setHstsStrictEnabled(this, checked)
        })
        list.addView(divider(dp))

        list.addView(toggleRow(dp, getString(R.string.zero_rtt_early_data), BrowserPreferences.isZeroRttAllowed(this)) { checked ->
            BrowserPreferences.setZeroRttAllowed(this, checked)
            if (checked) {
                Toast.makeText(this, R.string.zero_rtt_warning, Toast.LENGTH_LONG).show()
            }
        })
        list.addView(divider(dp))

        val curTlsPolicy = org.holo.web.net.TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(this))
        val curTlsLabel = when (curTlsPolicy) {
            org.holo.web.net.TlsCompat.TlsPolicy.TLS_1_3_ONLY -> getString(R.string.tls_policy_tls13_only)
            org.holo.web.net.TlsCompat.TlsPolicy.TLS_1_2_COMPAT -> getString(R.string.tls_policy_tls12_compat)
            org.holo.web.net.TlsCompat.TlsPolicy.STRONG_AEAD -> getString(R.string.tls_policy_strong_aead)
            org.holo.web.net.TlsCompat.TlsPolicy.AUTO -> getString(R.string.tls_policy_auto)
        }
        list.addView(actionRow(dp, getString(R.string.tls_policy_title), curTlsLabel) {
            val policies = org.holo.web.net.TlsCompat.TlsPolicy.values()
            val labels = arrayOf(
                getString(R.string.tls_policy_auto),
                getString(R.string.tls_policy_tls13_only),
                getString(R.string.tls_policy_tls12_compat),
                getString(R.string.tls_policy_strong_aead)
            )
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.tls_policy_title)
                .setItems(labels) { _, which ->
                    BrowserPreferences.setTlsPolicy(this, policies[which].id)
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        val curFpMode = BrowserPreferences.getFingerprintNoiseMode(this)
        val curFpLabel = when (curFpMode) {
            org.holo.web.security.FingerprintShield.MODE_OFF -> getString(R.string.fp_mode_off)
            org.holo.web.security.FingerprintShield.MODE_RANDOM -> getString(R.string.fp_mode_random)
            else -> getString(R.string.fp_mode_standard)
        }
        list.addView(actionRow(dp, getString(R.string.fp_shield_title), curFpLabel) {
            val ids = arrayOf(
                org.holo.web.security.FingerprintShield.MODE_OFF,
                org.holo.web.security.FingerprintShield.MODE_STANDARD,
                org.holo.web.security.FingerprintShield.MODE_RANDOM
            )
            val labels = arrayOf(
                getString(R.string.fp_mode_off),
                getString(R.string.fp_mode_standard),
                getString(R.string.fp_mode_random)
            )
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.fp_shield_title)
                .setItems(labels) { _, which ->
                    BrowserPreferences.setFingerprintNoiseMode(this, ids[which])
                    org.holo.web.security.FingerprintShield.regenerate(ids[which])
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        val curLimitKbps = BrowserPreferences.getDownloadSpeedLimitKbps(this)
        val curLimitLabel = when {
            curLimitKbps <= 0 -> getString(R.string.download_speed_unlimited)
            curLimitKbps >= 1024 -> "${curLimitKbps / 1024} MB/s"
            else -> "$curLimitKbps KB/s"
        }
        list.addView(actionRow(dp, getString(R.string.download_speed_limit), curLimitLabel) {
            val vals = intArrayOf(0, 128, 500, 1024, 2048)
            val labels = arrayOf(
                getString(R.string.download_speed_unlimited),
                "128 KB/s",
                "500 KB/s",
                "1 MB/s",
                "2 MB/s"
            )
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.download_speed_limit)
                .setItems(labels) { _, which ->
                    BrowserPreferences.setDownloadSpeedLimitKbps(this, vals[which])
                    safeRecreate()
                }
                .show()
        })
        list.addView(divider(dp))

        val customRules = app.mainDb.getCustomBlockRules()
        list.addView(actionRow(dp, getString(R.string.custom_radix_rules_title), "${customRules.size} rules") {
            showCustomRadixRulesDialog(app)
        })
        list.addView(divider(dp))

        list.addView(actionRow(dp, getString(R.string.clear_cache), getString(R.string.delete_item)) {
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.clear_cache)
                .setMessage(R.string.confirm_clear_cache)
                .setPositiveButton(R.string.delete_item) { _, _ ->
                    try {
                        cacheDir.deleteRecursively()
                        externalCacheDir?.deleteRecursively()
                    } catch (_: Throwable) {}
                    try {
                        app.mainDb.clearCookies()
                        app.onClearCachesHook?.invoke()
                    } catch (_: Throwable) {}
                    Toast.makeText(this, R.string.clear_cache_done, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        })

        // Category 4: BACKUP & RESTORE
        list.addView(sectionHeader(dp, getString(R.string.backup_restore).uppercase()))

        list.addView(actionRow(dp, getString(R.string.export_json_backup), "Offline JSON (bookmarks, rules, scripts, settings)") {
            exportLocalBackup(app, encrypted = false)
        })
        list.addView(divider(dp))

        list.addView(actionRow(dp, getString(R.string.export_encrypted_backup), "AES-256-CBC + HMAC-SHA256 (.holobackup)") {
            promptPassphraseAndExport(dp, app)
        })
        list.addView(divider(dp))

        list.addView(actionRow(dp, getString(R.string.import_backup), "Restore local JSON or encrypted .holobackup") {
            showImportBackupDialog(dp, app)
        })
        list.addView(divider(dp))

        list.addView(actionRow(dp, getString(R.string.export_bookmarks_saf), "${app.mainDb.getBookmarks().size} bookmarks") {
            exportBookmarksViaSaf(app)
        })
        list.addView(divider(dp))

        list.addView(actionRow(dp, getString(R.string.export_radix_saf), "${app.adBlocker.getRuleCount()} blocked domains") {
            exportRadixRulesViaSaf(app)
        })

        // Category 5: HOLORELAY BRIDGE
        list.addView(sectionHeader(dp, "HOLORELAY"))

        val currentRelay = BrowserPreferences.getHoloRelayUrl(this)
        list.addView(actionRow(dp, getString(R.string.holorelay_url), currentRelay.ifEmpty { "(Not configured)" }) {
            val input = EditText(this).apply {
                setText(currentRelay)
                hint = "https://relay.example.org"
                setSingleLine(true)
                setTextColor(HoloColors.textPrimary(darkTheme))
                setHintTextColor(HoloColors.textDisabled(darkTheme))
                setBgCompat(HoloEditTextDrawable(dp, darkTheme))
            }
            HoloDialogHelper.builder(this, darkTheme)
                .setTitle(R.string.holorelay_url)
                .setView(input)
                .setPositiveButton(R.string.save) { _, _ ->
                    BrowserPreferences.setHoloRelayUrl(this, input.text.toString().trim())
                    safeRecreate()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        })
        list.addView(divider(dp))

        list.addView(actionRow(
            dp,
            getString(R.string.lan_bridge_title),
            if (org.holo.web.net.LanBridgeServer.isRunning()) org.holo.web.net.LanBridgeServer.getServerUrl() else getString(R.string.lan_server_stopped)
        ) {
            LanBridgeDialog.show(this, "", app.networkClient, bgPool) {}
        })

        // Category 6: ABOUT
        list.addView(sectionHeader(dp, "ABOUT"))
        list.addView(actionRow(
            dp,
            getString(R.string.about_licenses),
            "${getString(R.string.app_name)} ${BuildConfig.VERSION_NAME} “${BuildConfig.VERSION_CODENAME}”"
        ) {
            startActivity(Intent(this, AboutActivity::class.java))
        })

        scroll.addView(list)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun showSocksConfigDialog(dp: Float, onSaved: () -> Unit) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * dp).toInt()
            setPadding(p, p, p, p)
        }
        val hostEdit = EditText(this).apply {
            hint = getString(R.string.socks_host_hint)
            setText(BrowserPreferences.getSocksProxyHost(this@SettingsActivity))
            setSingleLine(true)
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
        }
        val portEdit = EditText(this).apply {
            hint = getString(R.string.socks_port_hint)
            setText(BrowserPreferences.getSocksProxyPort(this@SettingsActivity).toString())
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
        }
        form.addView(hostEdit)
        form.addView(portEdit)

        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.socks_proxy_config)
            .setView(form)
            .setPositiveButton(R.string.save) { _, _ ->
                val h = hostEdit.text.toString().trim()
                val p = portEdit.text.toString().trim().toIntOrNull()
                if (h.isEmpty() || p == null || p !in 1..65535) {
                    Toast.makeText(this, R.string.socks_invalid, Toast.LENGTH_SHORT).show()
                } else {
                    BrowserPreferences.setSocksProxyHost(this, h)
                    BrowserPreferences.setSocksProxyPort(this, p)
                    onSaved()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showBridgeLinesDialog(dp: Float, onSaved: () -> Unit) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (12 * dp).toInt()
            setPadding(p, p, p, p)
        }
        val linesEdit = EditText(this).apply {
            hint = getString(R.string.tor_bridge_lines_hint)
            setText(BrowserPreferences.getTorBridgeLines(this@SettingsActivity))
            minLines = 4
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
        }
        form.addView(linesEdit)

        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.tor_bridge_lines_title)
            .setView(form)
            .setPositiveButton(R.string.save) { _, _ ->
                val sanitized = org.holo.web.net.TorBridgeConfig
                    .sanitizeBridgeLines(linesEdit.text.toString())
                    .joinToString("\n")
                BrowserPreferences.setTorBridgeLines(this, sanitized)
                org.holo.web.net.TorDaemonManager.restartIfRunning(this)
                onSaved()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun promptPassphraseAndExport(dp: Float, app: HoloApplication) {
        val input = EditText(this).apply {
            hint = getString(R.string.backup_passphrase_hint)
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
        }
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.export_encrypted_backup)
            .setView(input)
            .setPositiveButton(R.string.save) { _, _ ->
                val pass = input.text.toString()
                if (pass.isEmpty()) {
                    Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_SHORT).show()
                } else {
                    pendingBackupPassphrase = pass
                    exportLocalBackup(app, encrypted = true, passphrase = pass)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun exportLocalBackup(app: HoloApplication, encrypted: Boolean, passphrase: String? = null) {
        if (Build.VERSION.SDK_INT >= 19) {
            try {
                pendingBackupPassphrase = passphrase
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = if (encrypted) "application/octet-stream" else "application/json"
                    putExtra(
                        Intent.EXTRA_TITLE,
                        "holoweb_backup_${System.currentTimeMillis()}.${if (encrypted) "holobackup" else "json"}"
                    )
                }
                startActivityForResult(intent, if (encrypted) REQ_CREATE_ENC_BACKUP else REQ_CREATE_PLAIN_BACKUP)
                return
            } catch (_: Throwable) {
            }
        }
        saveBackupToInternalAndShare(app, passphrase)
    }

    private fun saveBackupToInternalAndShare(app: HoloApplication, passphrase: String?) {
        try {
            val file = LocalBackupManager.saveBackupToFile(this, app.mainDb, passphrase)
            Toast.makeText(this, getString(R.string.backup_saved_fmt, file.name), Toast.LENGTH_LONG).show()
            try {
                val uri = HoloFileProvider.buildUriForFile(this, file)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "application/octet-stream"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(share, file.name))
            } catch (_: ActivityNotFoundException) {
            }
        } catch (_: Throwable) {
            Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showImportBackupDialog(dp: Float, app: HoloApplication) {
        val dir = LocalBackupManager.getBackupDir(this)
        val files = dir.listFiles { f ->
            f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".holobackup"))
        }?.sortedByDescending { it.lastModified() } ?: emptyList()

        val labels = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 19) {
            labels.add("Pick Backup File…")
        }
        for (f in files) {
            labels.add("${f.name} (${maxOf(1L, f.length() / 1024)} KB)")
        }
        if (labels.isEmpty()) {
            Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_SHORT).show()
            return
        }

        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.import_backup)
            .setItems(labels.toTypedArray()) { _, which ->
                if (Build.VERSION.SDK_INT >= 19 && which == 0) {
                    try {
                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "*/*"
                        }
                        startActivityForResult(intent, REQ_OPEN_BACKUP)
                    } catch (_: Throwable) {
                        Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val idx = if (Build.VERSION.SDK_INT >= 19) which - 1 else which
                    val targetFile = files.getOrNull(idx) ?: return@setItems
                    try {
                        val raw = targetFile.readText(Charset.forName("UTF-8"))
                        restorePayloadWithOptionalPassphrase(dp, app, raw)
                    } catch (_: Throwable) {
                        Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun restorePayloadWithOptionalPassphrase(dp: Float, app: HoloApplication, rawText: String) {
        val isEncrypted = try {
            org.json.JSONObject(rawText).optBoolean("encrypted", false)
        } catch (_: Throwable) {
            false
        }
        if (!isEncrypted) {
            try {
                val res = LocalBackupManager.restoreFromPayload(this, app.mainDb, rawText, null)
                Toast.makeText(
                    this,
                    getString(R.string.backup_restored_fmt, res.bookmarksRestored, res.rulesRestored, res.userscriptsRestored),
                    Toast.LENGTH_LONG
                ).show()
                safeRecreate()
            } catch (_: Throwable) {
                Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_SHORT).show()
            }
            return
        }

        val input = EditText(this).apply {
            hint = getString(R.string.backup_passphrase_hint)
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
        }
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.import_backup)
            .setView(input)
            .setPositiveButton(R.string.go) { _, _ ->
                try {
                    val res = LocalBackupManager.restoreFromPayload(this, app.mainDb, rawText, input.text.toString())
                    Toast.makeText(
                        this,
                        getString(R.string.backup_restored_fmt, res.bookmarksRestored, res.rulesRestored, res.userscriptsRestored),
                        Toast.LENGTH_LONG
                    ).show()
                    safeRecreate()
                } catch (_: Throwable) {
                    Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        val uri: Uri = data.data ?: return
        val app = application as HoloApplication
        val dp = resources.displayMetrics.density

        when (requestCode) {
            REQ_CREATE_PLAIN_BACKUP, REQ_CREATE_ENC_BACKUP -> {
                val pass = if (requestCode == REQ_CREATE_ENC_BACKUP) pendingBackupPassphrase else null
                pendingBackupPassphrase = null
                try {
                    val json = LocalBackupManager.exportToJsonString(this, app.mainDb)
                    val outText = if (!pass.isNullOrEmpty()) LocalBackupManager.encryptBackup(json, pass) else json
                    contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(outText.toByteArray(Charset.forName("UTF-8")))
                        os.flush()
                    }
                    Toast.makeText(this, getString(R.string.backup_saved_fmt, "SAF"), Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {
                    saveBackupToInternalAndShare(app, pass)
                }
            }
            REQ_OPEN_BACKUP -> {
                try {
                    val maxBytes = 8 * 1024 * 1024
                    val raw = contentResolver.openInputStream(uri)?.use { inp ->
                        val buf = ByteArray(8192)
                        val baos = java.io.ByteArrayOutputStream()
                        while (baos.size() < maxBytes) {
                            val r = inp.read(buf)
                            if (r < 0) break
                            baos.write(buf, 0, minOf(r, maxBytes - baos.size()))
                        }
                        baos.toString("UTF-8")
                    } ?: ""
                    restorePayloadWithOptionalPassphrase(dp, app, raw)
                } catch (_: Throwable) {
                    Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_SHORT).show()
                }
            }
            REQ_EXPORT_BOOKMARKS_SAF -> {
                try {
                    val payload = buildBookmarksExportJson(app)
                    contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(payload.toByteArray(Charset.forName("UTF-8")))
                        os.flush()
                    }
                    Toast.makeText(this, getString(R.string.backup_saved_fmt, "Bookmarks JSON"), Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {
                    Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_SHORT).show()
                }
            }
            REQ_EXPORT_RADIX_SAF -> {
                try {
                    val payload = app.adBlocker.exportRulesText()
                    contentResolver.openOutputStream(uri)?.use { os ->
                        os.write(payload.toByteArray(Charset.forName("UTF-8")))
                        os.flush()
                    }
                    Toast.makeText(this, getString(R.string.backup_saved_fmt, "Radix Rules"), Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {
                    Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun buildBookmarksExportJson(app: HoloApplication): String {
        val arr = org.json.JSONArray()
        for (bm in app.mainDb.getBookmarks()) {
            arr.put(
                org.json.JSONObject().apply {
                    put("title", bm.title)
                    put("url", bm.url)
                    put("createdAt", bm.createdAt)
                }
            )
        }
        return arr.toString(2)
    }

    private fun exportBookmarksViaSaf(app: HoloApplication) {
        if (Build.VERSION.SDK_INT >= 19) {
            try {
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, "holoweb_bookmarks_${System.currentTimeMillis()}.json")
                }
                startActivityForResult(intent, REQ_EXPORT_BOOKMARKS_SAF)
                return
            } catch (_: Throwable) {
            }
        }
        saveTextAndShare(app, "holoweb_bookmarks.json", "application/json", buildBookmarksExportJson(app))
    }

    private fun exportRadixRulesViaSaf(app: HoloApplication) {
        if (Build.VERSION.SDK_INT >= 19) {
            try {
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TITLE, "holoweb_radix_rules_${System.currentTimeMillis()}.txt")
                }
                startActivityForResult(intent, REQ_EXPORT_RADIX_SAF)
                return
            } catch (_: Throwable) {
            }
        }
        saveTextAndShare(app, "holoweb_radix_rules.txt", "text/plain", app.adBlocker.exportRulesText())
    }

    private fun saveTextAndShare(app: HoloApplication, filename: String, mime: String, content: String) {
        try {
            val dir = LocalBackupManager.getBackupDir(this)
            val file = File(dir, filename)
            file.writeText(content, Charset.forName("UTF-8"))
            Toast.makeText(this, getString(R.string.backup_saved_fmt, file.name), Toast.LENGTH_LONG).show()
            try {
                val uri = HoloFileProvider.buildUriForFile(this, file)
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(share, file.name))
            } catch (_: ActivityNotFoundException) {
            }
        } catch (_: Throwable) {
            Toast.makeText(this, R.string.backup_invalid, Toast.LENGTH_SHORT).show()
        }
    }

    private fun playSoundIfEnabled(v: View) {
        if (BrowserPreferences.isClickSoundsEnabled(this)) {
            v.playSoundEffect(SoundEffectConstants.CLICK)
        }
    }

    private fun sectionHeader(dp: Float, label: String): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Typeface.create(HoloTypefaceCache.getUiTypeface(langTag), Typeface.BOLD)
            setTextColor(HoloColors.HOLO_BLUE)
            setBgCompat(HoloSectionHeaderDrawable(dp))
            setPadding((6 * dp).toInt(), (14 * dp).toInt(), (6 * dp).toInt(), (5 * dp).toInt())
        }
    }

    private fun actionRow(dp: Float, title: String, subtitle: String, onClick: () -> Unit): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = (54 * dp).toInt()
            gravity = Gravity.CENTER_VERTICAL
            setPadding((6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt())
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                playSoundIfEnabled(it)
                onClick()
            }

            addView(TextView(this@SettingsActivity).apply {
                text = title
                textSize = 15f
                typeface = HoloTypefaceCache.getUiTypeface(langTag)
                setTextColor(HoloColors.textPrimary(darkTheme))
            })
            addView(TextView(this@SettingsActivity).apply {
                text = subtitle
                textSize = 12.5f
                setTextColor(HoloColors.HOLO_BLUE)
            })
        }
    }

    private fun toggleRow(dp: Float, title: String, initial: Boolean, onChanged: (Boolean) -> Unit): View {
        val cb = CheckBox(this).apply {
            isChecked = initial
            setOnCheckedChangeListener { buttonView, isChecked ->
                playSoundIfEnabled(buttonView)
                onChanged(isChecked)
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            minimumHeight = (52 * dp).toInt()
            gravity = Gravity.CENTER_VERTICAL
            setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                playSoundIfEnabled(it)
                cb.toggle()
            }
        }
        val tv = TextView(this).apply {
            text = title
            textSize = 14.5f
            typeface = HoloTypefaceCache.getUiTypeface(langTag)
            setTextColor(HoloColors.textPrimary(darkTheme))
        }
        row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(cb)
        return row
    }

    private fun divider(dp: Float): View {
        return View(this).apply {
            setBackgroundColor(HoloColors.divider(darkTheme))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp.toInt()))
        }
    }

    private fun safeRecreate() {
        if (Build.VERSION.SDK_INT >= 11) {
            recreate()
        } else {
            startActivity(intent)
            finish()
        }
    }

    private fun showCustomRadixRulesDialog(app: HoloApplication) {
        val rules = app.mainDb.getCustomBlockRules()
        if (rules.isEmpty()) {
            Toast.makeText(this, R.string.custom_radix_rules_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val labels = rules.map { r ->
            "[${r.ruleType.uppercase()}] ${r.hostPattern}: ${r.pattern}"
        }.toTypedArray()
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.custom_radix_rules_title)
            .setItems(labels) { _, which ->
                val chosen = rules[which]
                app.mainDb.deleteCustomBlockRule(chosen.id)
                app.adBlocker.setCustomDomains(app.mainDb.getEnabledUrlBlockDomains())
                Toast.makeText(this, R.string.delete_item, Toast.LENGTH_SHORT).show()
                safeRecreate()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        bgPool.shutdownNow()
    }
}
