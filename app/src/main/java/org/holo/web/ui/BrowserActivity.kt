/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package org.holo.web.ui

import android.annotation.TargetApi
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.BuildConfig
import org.holo.web.HoloApplication
import org.holo.web.R
import org.holo.web.engine.CommandPalette
import org.holo.web.engine.HoloRenderSurfaceView
import org.holo.web.engine.HoloTtsManager
import org.holo.web.engine.HtmlParser
import org.holo.web.engine.MarkdownRenderer
import org.holo.web.engine.PageDiffEngine
import org.holo.web.engine.PrettyCodeFormatter
import org.holo.web.i18n.HoloTypefaceCache
import org.holo.web.i18n.LocaleManager
import android.net.Uri
import android.widget.Button
import android.widget.ScrollView
import org.holo.web.inspector.DnsWhoisDialog
import org.holo.web.inspector.HarRecorder
import org.holo.web.inspector.HashBase64Dialog
import org.holo.web.inspector.HeaderRulesDialog
import org.holo.web.inspector.IntegrityAuditDialog
import org.holo.web.inspector.LatencyProbeDialog
import org.holo.web.inspector.LiveDomInspectorDialog
import org.holo.web.inspector.NetworkInspectorDialog
import org.holo.web.inspector.PassiveReconDialog
import org.holo.web.inspector.RedirectChainDialog
import org.holo.web.inspector.RequestLogDialog
import org.holo.web.inspector.RequestLogEntry
import org.holo.web.inspector.RequestRepeaterDialog
import org.holo.web.inspector.StorageInspectorDialog
import org.holo.web.inspector.TechStackDialog
import org.holo.web.inspector.TechStackFingerprinter
import org.holo.web.inspector.TlsDumpDialog
import org.holo.web.inspector.TofuPinsDialog
import org.holo.web.inspector.WsMonitorDialog
import org.holo.web.js.SandboxedJsEngine
import org.holo.web.net.LanBridgeServer
import org.holo.web.net.Socks5SocketFactory
import org.holo.web.net.TlsCompat
import org.holo.web.net.TlsNetworkClient
import org.holo.web.net.TorDaemonManager
import org.holo.web.security.FingerprintShield
import org.holo.web.security.FirstPartyIsolation
import org.holo.web.security.HomographDetector
import org.holo.web.security.IntegrityAuditAnalyzer
import org.holo.web.security.IntentSanitizer
import org.holo.web.security.SecurityPolicy
import org.holo.web.security.TrackingParamStripper
import org.holo.web.storage.DownloadStorage
import org.holo.web.storage.HoloDatabaseHelper
import org.holo.web.storage.HoloFileProvider
import org.holo.web.storage.MhtArchiver
import org.holo.web.storage.WarcArchiver
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.Collections
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.RejectedExecutionException

class BrowserActivity : Activity() {

    private data class TabState(
        val tabId: String,
        var url: String,
        var title: String,
        var scrollY: Int = 0,
        var isIncognito: Boolean = false,
        var isBurner: Boolean = false,
        var isHibernated: Boolean = false,
        var lastActiveMs: Long = System.currentTimeMillis(),
        var isReaderMode: Boolean = false,
        var isDesktopMode: Boolean = false,
        var renderMode: Int = 0,
        val backStack: ArrayList<String> = ArrayList(),
        val forwardStack: ArrayList<String> = ArrayList(),
        var lastResponse: TlsNetworkClient.HttpResponse? = null,
        var lastDoc: HtmlParser.ParsedDocument? = null,
        var lastHtml: String = "",
        var lastRawText: String = "",
        var lastContentType: String = "text/html",
        var techStack: TechStackFingerprinter.FingerprintReport? = null,
        var integrityAudit: IntegrityAuditAnalyzer.AuditReport? = null,
        var blockedCount: Int = 0,
        val requestLog: MutableList<RequestLogEntry> = Collections.synchronizedList(ArrayList()),
        val visitedHosts: MutableSet<String> = Collections.synchronizedSet(HashSet()),
        val visitedUrls: MutableSet<String> = Collections.synchronizedSet(HashSet()),
        val detectedStreams: MutableList<String> = Collections.synchronizedList(ArrayList()),
        val formDrafts: MutableMap<String, String> = Collections.synchronizedMap(HashMap())
    )

    private data class ClosedTabRecord(
        val url: String,
        val title: String
    )

    private lateinit var app: HoloApplication
    private val netPool = Executors.newFixedThreadPool(6)
    private val imgPool = Executors.newFixedThreadPool(
        maxOf(4, if (Runtime.getRuntime().maxMemory() >= 128 * 1024 * 1024) 6 else 4)
    )
    private val downloadPool = Executors.newFixedThreadPool(2)
    private val cancelledDownloads = Collections.synchronizedSet(HashSet<Long>())
    private val pausedDownloads = Collections.synchronizedSet(HashSet<Long>())
    private val mainHandler = Handler(Looper.getMainLooper())
    private val htmlParser = HtmlParser()
    private val harRecorder = HarRecorder()
    private lateinit var jsEngine: SandboxedJsEngine
    private var ttsManager: HoloTtsManager? = null
    private val internalActionToken: String = UUID.randomUUID().toString().replace("-", "").take(12)

    private var darkTheme = true
    private var ecoHighContrast = false
    private var toolbarBottom = false
    private var langTag = "en"

    private val tabs = ArrayList<TabState>()
    private val recentlyClosedTabs = ArrayList<ClosedTabRecord>()
    private var activeTabId: String = ""
    private var activeLoadTask: Future<*>? = null
    private var activeLoadGeneration = 0L
    private var isLoading = false

    private lateinit var rootContainer: FrameLayout
    private lateinit var rootLayout: LinearLayout

    private lateinit var tabStrip: HoloTabStripView
    private lateinit var urlBarLayout: LinearLayout
    private lateinit var findBarLayout: LinearLayout
    private lateinit var findEdit: EditText
    private lateinit var findRegexBtn: TextView
    private lateinit var findCountTv: TextView
    private lateinit var backNavBtn: ImageView
    private lateinit var fwdNavBtn: ImageView
    private lateinit var lockBtn: ImageView
    private lateinit var urlEdit: EditText
    private lateinit var urlDrawable: HoloEditTextDrawable
    private var onionBtn: ImageView? = null
    private var onionDrawable: HoloOnionDrawable? = null
    private var readerBtn: ImageView? = null
    private var readerDrawable: HoloReaderDrawable? = null
    private var rssBtn: ImageView? = null
    private var rssDrawable: HoloRssDrawable? = null
    private var bookmarkBtn: ImageView? = null
    private lateinit var bookmarkStarDrawable: HoloStarDrawable
    private lateinit var goReloadBtn: ImageView
    private lateinit var menuBtn: ImageView
    private lateinit var backChevronDrawable: HoloChevronDrawable
    private lateinit var fwdChevronDrawable: HoloChevronDrawable
    private lateinit var lockBadgeDrawable: HoloLockBadgeDrawable
    private lateinit var reloadStopDrawable: HoloReloadStopDrawable
    private lateinit var overflowMenuDrawable: HoloOverflowMenuDrawable
    private lateinit var progressView: HoloProgressView
    private lateinit var renderSurface: HoloRenderSurfaceView
    private var contentSplitContainer: LinearLayout? = null
    private var secondaryDivider: View? = null
    private var secondarySurface: HoloRenderSurfaceView? = null
    private var isSplitPane = false
    private var notePanelLayout: LinearLayout? = null
    private var noteHeaderTv: TextView? = null
    private var noteEdit: EditText? = null
    private var currentNoteHost: String = ""
    private var suppressNoteWatcher = false
    private lateinit var statusBarLayout: LinearLayout
    private lateinit var profileChip: TextView
    private lateinit var darkWebChip: TextView
    private lateinit var secChip: TextView
    private lateinit var onionChip: TextView
    private lateinit var readerChip: TextView
    private lateinit var jsChip: TextView
    private lateinit var trackerChip: TextView
    private lateinit var statusStrip: TextView
    private var lastKeyDownGMs = 0L
    private var pendingSafBytes: ByteArray? = null
    private var pendingSafFile: File? = null
    private var trimMemoryHookRef: ((Int) -> Unit)? = null
    private var clearCachesHookRef: (() -> Unit)? = null
    private var torStatusListener: ((TorDaemonManager.TorStatus) -> Unit)? = null

    companion object {
        private const val MENU_NEW_TAB = 1
        private const val MENU_NEW_INCOGNITO = 2
        private const val MENU_REOPEN_TAB = 3
        private const val MENU_HOME = 4
        private const val MENU_BACK = 5
        private const val MENU_FORWARD = 6
        private const val MENU_DOWNLOADS = 7
        private const val MENU_FIND_IN_PAGE = 8
        private const val MENU_READER = 9
        private const val MENU_DESKTOP_MODE = 10
        private const val MENU_LITE_MODE = 11
        private const val MENU_VIEW_SOURCE = 12
        private const val MENU_SHARE_URL = 13
        private const val MENU_COPY_URL = 14
        private const val MENU_ADD_BOOKMARK = 15
        private const val MENU_BOOKMARKS = 16
        private const val MENU_HISTORY = 17
        private const val MENU_SAVE_MHT = 18
        private const val MENU_OFFLINE_VAULT = 19
        private const val MENU_SETTINGS = 20
        private const val MENU_ABOUT = 21
        private const val MENU_QR_SCANNER = 22
        private const val MENU_REQUEST_LOG = 23
        private const val MENU_USERSCRIPTS = 24
        private const val MENU_VIMIUM_HINTS = 25
        private const val MENU_VIMIUM_HELP = 26
        private const val MENU_EXPORT_HAR = 27
        private const val MENU_RSS_READER = 28
        private const val MENU_PAGE_DIFF = 29
        private const val MENU_HEADER_RULES = 30
        private const val MENU_TOFU_PINS = 31
        private const val MENU_LAN_BRIDGE = 32
        private const val MENU_WHOIS = 33
        private const val MENU_NEW_BURNER = 34
        private const val MENU_SAVE_WARC = 35
        private const val MENU_TLS_DUMP = 36
        private const val MENU_DNS_WHOIS = 37
        private const val MENU_LINKS_MAP = 38
        private const val MENU_STORAGE_INSPECTOR = 39
        private const val MENU_TOC_SUMMARY = 40
        private const val MENU_LIVE_INSPECT = 41
        private const val MENU_WS_MONITOR = 42
        private const val MENU_HASH_B64 = 43
        private const val MENU_PAGINATED_MODE = 44
        private const val MENU_SPLIT_PANE = 45
        private const val MENU_MEDIA_EXTRACTOR = 46
        private const val MENU_TECH_STACK = 47
        private const val MENU_SRI_AUDIT = 48
        private const val MENU_PING_LATENCY = 49
        private const val MENU_TABLE_CSV = 50
        private const val MENU_CODE_BLOCKS = 51
        private const val MENU_CLIP_DIFF = 52
        private const val MENU_SCREENSHOT_PNG = 53
        private const val MENU_SITE_NOTES = 54
        private const val MENU_ECO_MODE = 55
        private const val MENU_REPLAY = 56
        private const val MENU_REDIRECTS = 57
        private const val MENU_PRETTY_TREE = 58
        private const val MENU_OPEN_MD = 59
        private const val MENU_SNAPSHOTS = 60
        private const val MENU_TTS_READ = 61
        private const val MENU_TLS_POLICY = 62
        private const val MENU_FP_SHIELD = 63
        private const val MENU_TOGGLE_JS = 64
        private const val MENU_DARK_WEB_MODE = 65
        private const val MENU_TOR_BRIDGES = 66
        private const val MENU_SECURITY_ENHANCEMENT = 67

        private const val REQ_SAF_EXPORT_HAR = 4201
        private const val REQ_SAF_EXPORT_MHT = 4202
        private const val REQ_SAF_EXPORT_WARC = 4203
        private const val REQ_SAF_HASH_FILE = 4204
        private const val REQ_SAF_EXPORT_CSV = 4205
        private const val REQ_SAF_EXPORT_JSON = 4206
        private const val REQ_SAF_EXPORT_PNG = 4207
        private const val REQ_SAF_OPEN_MD = 4208
    }

    override fun attachBaseContext(newBase: Context) {
        val lang = LocaleManager.getSavedLanguage(newBase)
        super.attachBaseContext(LocaleManager.applyLocale(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        darkTheme = BrowserPreferences.isDarkTheme(this)
        ecoHighContrast = shouldEnableEcoMode()
        HoloColors.isEcoHighContrast = ecoHighContrast
        setTheme(if (darkTheme || ecoHighContrast) R.style.HoloWebTheme_Dark else R.style.HoloWebTheme_Light)
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        app = application as HoloApplication
        jsEngine = SandboxedJsEngine(this)
        toolbarBottom = BrowserPreferences.isToolbarBottom(this)
        langTag = LocaleManager.getSavedLanguage(this)
        applySystemBars()

        restoreTabsOrCreateHome()
        if (BrowserPreferences.isDarkWebModeEnabled(this) || BrowserPreferences.isSecurityEnhancementEnabled(this)) {
            LanBridgeServer.stop()
        }
        applyPrivacyWindowFlags()
        buildLayout()

        val trimHook: (Int) -> Unit = { level ->
            mainHandler.post {
                if (!isActivityAlive()) return@post
                renderSurface.clearBitmapCache()
                secondarySurface?.clearBitmapCache()
                var hibernatedAny = false
                for (t in tabs) {
                    if (t.tabId != activeTabId) {
                        clearTabHeavyState(t)
                        t.isHibernated = true
                        hibernatedAny = true
                    }
                }
                if (hibernatedAny) refreshTabStrip()
                if (level >= 15) {
                    persistTabs()
                }
            }
        }
        val clearHook: () -> Unit = {
            mainHandler.post {
                if (!isActivityAlive()) return@post
                renderSurface.clearBitmapCache()
                secondarySurface?.clearBitmapCache()
                for (t in tabs) {
                    if (t.tabId != activeTabId) {
                        clearTabHeavyState(t)
                    }
                }
            }
        }
        trimMemoryHookRef = trimHook
        clearCachesHookRef = clearHook
        app.onTrimMemoryHook = trimHook
        app.onClearCachesHook = clearHook

        val torListener: (TorDaemonManager.TorStatus) -> Unit = {
            mainHandler.post {
                if (isActivityAlive()) {
                    updateStatusStrip(activeTab())
                }
            }
        }
        torStatusListener = torListener
        TorDaemonManager.addListener(torListener)
        if (BrowserPreferences.isTorProxyEnabled(this) &&
            TorDaemonManager.resolveEffectiveMode(this) == TorDaemonManager.MODE_BUILT_IN
        ) {
            TorDaemonManager.startInBackground(this)
        }

        if (Build.VERSION.SDK_INT >= 33) {
            backInvokedCallback = Api33BackHelper.register(this) {
                if (!handleBackAction()) finish()
            }
        }

        val incomingUrl = IntentSanitizer.extractSafeViewUrl(intent)
        if (incomingUrl != null) {
            openNewTab(incomingUrl, incognito = false)
        } else {
            loadTabIntoSurface(activeTab())
        }
    }

    private fun isActivityAlive(): Boolean {
        return !isFinishing && (Build.VERSION.SDK_INT < 17 || !isDestroyed)
    }

    private fun isEphemeralPrivacyActive(tab: TabState): Boolean {
        return tab.isIncognito ||
            tab.isBurner ||
            BrowserPreferences.isDarkWebModeEnabled(this) ||
            BrowserPreferences.isSecurityEnhancementEnabled(this)
    }

    private fun applyPrivacyWindowFlags() {
        val needsSecure = BrowserPreferences.isDarkWebModeEnabled(this) ||
            BrowserPreferences.isSecurityEnhancementEnabled(this) ||
            tabs.any { it.isIncognito || it.isBurner }
        if (needsSecure) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    private var backInvokedCallback: Any? = null

    @TargetApi(11)
    private object Api11KeyHelper {
        fun isCtrlPressed(event: KeyEvent): Boolean = event.isCtrlPressed
    }

    private fun isCtrlModifier(event: KeyEvent): Boolean {
        return Build.VERSION.SDK_INT >= 11 && Api11KeyHelper.isCtrlPressed(event)
    }

    @TargetApi(33)
    private object Api33BackHelper {
        fun register(activity: Activity, onBack: () -> Unit): Any {
            val cb = android.window.OnBackInvokedCallback { onBack() }
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                cb
            )
            return cb
        }

        fun unregister(activity: Activity, cb: Any?) {
            val typed = cb as? android.window.OnBackInvokedCallback ?: return
            try {
                activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(typed)
            } catch (_: Throwable) {
            }
        }
    }

    @TargetApi(26)
    private object Api26ImeHelper {
        fun setNoPersonalizedLearning(edit: EditText, enabled: Boolean) {
            val cur = edit.imeOptions
            edit.imeOptions = if (enabled) {
                cur or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            } else {
                cur and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING.inv()
            }
        }
    }

    private fun applyPrivateInputFlags(edit: EditText, isUriField: Boolean) {
        val isPrivate = BrowserPreferences.isDarkWebModeEnabled(this) ||
            BrowserPreferences.isSecurityEnhancementEnabled(this) ||
            (tabs.isNotEmpty() && (activeTab().isIncognito || activeTab().isBurner))
        val baseInput = if (isUriField) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        } else {
            InputType.TYPE_CLASS_TEXT
        }
        edit.inputType = if (isPrivate) {
            baseInput or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        } else {
            baseInput
        }
        if (Build.VERSION.SDK_INT >= 26) {
            Api26ImeHelper.setNoPersonalizedLearning(edit, isPrivate)
        }
    }

    private fun wipePrivacySessionTraces() {
        harRecorder.clear()
        app.dnsResolver.clearCache()
        app.networkClient.clearConnectionPool()
        if (::renderSurface.isInitialized) renderSurface.clearBitmapCache()
        secondarySurface?.clearBitmapCache()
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

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        val incomingUrl = IntentSanitizer.extractSafeViewUrl(intent)
        if (incomingUrl != null) {
            openNewTab(incomingUrl, incognito = false)
        }
    }

    override fun onResume() {
        super.onResume()
        val newDark = BrowserPreferences.isDarkTheme(this)
        val newEco = shouldEnableEcoMode()
        val newBottom = BrowserPreferences.isToolbarBottom(this)
        val newLang = LocaleManager.getSavedLanguage(this)
        if (::renderSurface.isInitialized) {
            renderSurface.setTextZoom(BrowserPreferences.getTextZoom(this))
            renderSurface.setOnDemandImages(BrowserPreferences.isOnDemandImagesEnabled(this))
            renderSurface.setDataSaverCompression(BrowserPreferences.isDataSaverCompressionEnabled(this))
            renderSurface.setPaginatedMode(BrowserPreferences.isPaginatedModeEnabled(this))
            renderSurface.setEcoHighContrastMode(newEco)
            renderSurface.setReadingTypography(
                BrowserPreferences.getReadingFontFamily(this),
                BrowserPreferences.getLineSpacingMultiplier(this),
                BrowserPreferences.getMaxLineChars(this)
            )
            secondarySurface?.let { sec ->
                sec.setTextZoom(BrowserPreferences.getTextZoom(this))
                sec.setOnDemandImages(BrowserPreferences.isOnDemandImagesEnabled(this))
                sec.setDataSaverCompression(BrowserPreferences.isDataSaverCompressionEnabled(this))
                sec.setEcoHighContrastMode(newEco)
                sec.setReadingTypography(
                    BrowserPreferences.getReadingFontFamily(this),
                    BrowserPreferences.getLineSpacingMultiplier(this),
                    BrowserPreferences.getMaxLineChars(this)
                )
            }
        }
        app.adBlocker.enabled = BrowserPreferences.isAdblockEnabled(this)
        FingerprintShield.regenerate(BrowserPreferences.getFingerprintNoiseMode(this))
        if (BrowserPreferences.isDarkWebModeEnabled(this) || BrowserPreferences.isSecurityEnhancementEnabled(this)) {
            LanBridgeServer.stop()
        }
        applyPrivacyWindowFlags()
        if (newDark != darkTheme || newEco != ecoHighContrast || newBottom != toolbarBottom || newLang != langTag) {
            darkTheme = newDark
            ecoHighContrast = newEco
            HoloColors.isEcoHighContrast = newEco
            toolbarBottom = newBottom
            langTag = newLang
            setTheme(if (darkTheme || ecoHighContrast) R.style.HoloWebTheme_Dark else R.style.HoloWebTheme_Light)
            applySystemBars()
            LocaleManager.applyLocale(this, langTag)
            buildLayout()
            loadTabIntoSurface(activeTab())
        } else {
            val cur = activeTab()
            updateBookmarkStar(cur)
            updateStatusStrip(cur)
        }
    }

    override fun onPause() {
        super.onPause()
        persistTabs()
    }

    private fun restoreTabsOrCreateHome() {
        tabs.clear()
        val saved = app.mainDb.loadSavedTabs()
        if (saved.isNotEmpty()) {
            for (r in saved) {
                tabs.add(
                    TabState(
                        tabId = r.tabId,
                        url = r.url,
                        title = r.title,
                        scrollY = r.scrollY,
                        isIncognito = r.isIncognito,
                        isReaderMode = r.isReaderMode,
                        renderMode = r.renderMode
                    )
                )
            }
            val savedActive = BrowserPreferences.getActiveTabId(this)
            activeTabId = if (savedActive.isNotEmpty() && tabs.any { it.tabId == savedActive }) {
                savedActive
            } else {
                tabs.first().tabId
            }
        } else {
            val home = TabState(UUID.randomUUID().toString(), "holoweb://home", "HoloWeb")
            tabs.add(home)
            activeTabId = home.tabId
        }
    }

    private fun buildLayout() {
        if (::renderSurface.isInitialized) {
            renderSurface.releaseForDestroy()
        }
        secondarySurface?.releaseForDestroy()
        val dp = resources.displayMetrics.density
        rootContainer = FrameLayout(this).apply {
            setBackgroundColor(HoloColors.bg(darkTheme))
            if (Build.VERSION.SDK_INT >= 21) fitsSystemWindows = true
        }
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(HoloColors.bg(darkTheme))
        }

        tabStrip = HoloTabStripView(this).apply {
            listener = object : HoloTabStripView.Listener {
                override fun onTabSelected(tabId: String) {
                    if (::renderSurface.isInitialized) {
                        activeTab().scrollY = renderSurface.scrollY
                    }
                    cancelActiveLoad()
                    activeTabId = tabId
                    refreshTabStrip()
                    loadTabIntoSurface(activeTab())
                }

                override fun onTabClosed(tabId: String) {
                    closeTab(tabId)
                }

                override fun onNewTabRequested() {
                    openNewTab("holoweb://home", incognito = false)
                }

                override fun onTabLongPressed(tabId: String) {
                    showTabActionsDialog(tabId)
                }
            }
        }

        urlDrawable = HoloEditTextDrawable(dp, darkTheme)
        urlBarLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBgCompat(HoloToolbarBgDrawable(dp, darkTheme))
            minimumHeight = (48 * dp).toInt()
        }

        val screenWidthDp = resources.displayMetrics.widthPixels / dp
        val navBtnW = when {
            screenWidthDp < 360f -> (30 * dp).toInt()
            screenWidthDp < 420f -> (34 * dp).toInt()
            else -> (40 * dp).toInt()
        }
        val actionBtnW = when {
            screenWidthDp < 360f -> (34 * dp).toInt()
            screenWidthDp < 420f -> (38 * dp).toInt()
            else -> (42 * dp).toInt()
        }
        val lockBtnW = when {
            screenWidthDp < 360f -> (30 * dp).toInt()
            screenWidthDp < 420f -> (34 * dp).toInt()
            else -> (38 * dp).toInt()
        }

        backChevronDrawable = HoloChevronDrawable(ChevronDirection.LEFT, dp, HoloColors.textPrimary(darkTheme), HoloColors.textDisabled(darkTheme))
        backNavBtn = ImageView(this).apply {
            setImageDrawable(backChevronDrawable)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            minimumWidth = navBtnW
            minimumHeight = (48 * dp).toInt()
            contentDescription = getString(R.string.back)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                playClickIfEnabled(it)
                navigateBackInTab()
            }
        }

        fwdChevronDrawable = HoloChevronDrawable(ChevronDirection.RIGHT, dp, HoloColors.textPrimary(darkTheme), HoloColors.textDisabled(darkTheme))
        fwdNavBtn = ImageView(this).apply {
            setImageDrawable(fwdChevronDrawable)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            minimumWidth = navBtnW
            minimumHeight = (48 * dp).toInt()
            contentDescription = getString(R.string.forward)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                playClickIfEnabled(it)
                navigateForwardInTab()
            }
        }

        lockBadgeDrawable = HoloLockBadgeDrawable(dp)
        lockBtn = ImageView(this).apply {
            setImageDrawable(lockBadgeDrawable)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            minimumWidth = lockBtnW
            minimumHeight = (48 * dp).toInt()
            contentDescription = getString(R.string.lock_button_desc)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                playClickIfEnabled(it)
                openInspector()
            }
        }

        urlEdit = EditText(this).apply {
            hint = getString(R.string.url_hint)
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setTextColor(HoloColors.textPrimary(darkTheme))
            textSize = if (screenWidthDp < 360f) 13f else 14f
            typeface = HoloTypefaceCache.getUiTypeface(langTag)
            setBgCompat(urlDrawable)
            setSingleLine(true)
            setPadding((6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            applyPrivateInputFlags(this, isUriField = true)
            setSelectAllOnFocus(true)
            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_GO ||
                    (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                    navigateUserInput(text.toString())
                    true
                } else {
                    false
                }
            }
        }

        reloadStopDrawable = HoloReloadStopDrawable(dp, HoloColors.textPrimary(darkTheme))
        goReloadBtn = ImageView(this).apply {
            setImageDrawable(reloadStopDrawable)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            minimumWidth = actionBtnW
            minimumHeight = (48 * dp).toInt()
            contentDescription = getString(R.string.reload)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                playClickIfEnabled(it)
                if (isLoading) {
                    activeLoadGeneration++
                    activeLoadTask?.cancel(true)
                    setLoadingState(false, 0)
                } else {
                    val typed = urlEdit.text.toString().trim()
                    if (typed.isNotEmpty() && typed != activeTab().url) {
                        navigateUserInput(typed)
                    } else {
                        loadTabIntoSurface(activeTab(), forceReload = true)
                    }
                }
            }
        }

        if (screenWidthDp >= 360f) {
            onionDrawable = HoloOnionDrawable(dp, HoloColors.textSecondary(darkTheme))
            onionBtn = ImageView(this).apply {
                setImageDrawable(onionDrawable)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                minimumWidth = actionBtnW
                minimumHeight = (48 * dp).toInt()
                contentDescription = getString(R.string.tor_toggle_desc)
                setBgCompat(HoloButtonDrawable())
                setOnClickListener {
                    playClickIfEnabled(it)
                    toggleTorProxy()
                }
                setOnLongClickListener {
                    showTorControlDialog()
                    true
                }
            }
        } else {
            onionDrawable = null
            onionBtn = null
        }

        if (screenWidthDp >= 420f) {
            readerDrawable = HoloReaderDrawable(dp, HoloColors.textSecondary(darkTheme))
            readerBtn = ImageView(this).apply {
                setImageDrawable(readerDrawable)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                minimumWidth = actionBtnW
                minimumHeight = (48 * dp).toInt()
                contentDescription = getString(R.string.reader_toggle_desc)
                setBgCompat(HoloButtonDrawable())
                setOnClickListener {
                    playClickIfEnabled(it)
                    toggleReaderModeForActiveTab()
                }
            }
        } else {
            readerDrawable = null
            readerBtn = null
        }

        rssDrawable = HoloRssDrawable(dp, HoloColors.HOLO_ORANGE)
        rssBtn = ImageView(this).apply {
            setImageDrawable(rssDrawable)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            minimumWidth = actionBtnW
            minimumHeight = (48 * dp).toInt()
            contentDescription = getString(R.string.rss_reader_title)
            setBgCompat(HoloButtonDrawable())
            visibility = View.GONE
            setOnClickListener {
                playClickIfEnabled(it)
                openRssReader(activeTab())
            }
        }

        bookmarkStarDrawable = HoloStarDrawable(dp, HoloColors.textSecondary(darkTheme), HoloColors.HOLO_ORANGE)
        bookmarkBtn = if (screenWidthDp >= 280f) {
            ImageView(this).apply {
                setImageDrawable(bookmarkStarDrawable)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                minimumWidth = actionBtnW
                minimumHeight = (48 * dp).toInt()
                contentDescription = getString(R.string.bookmark_toggle_desc)
                setBgCompat(HoloButtonDrawable())
                setOnClickListener {
                    playClickIfEnabled(it)
                    toggleCurrentBookmark()
                }
            }
        } else {
            null
        }

        overflowMenuDrawable = HoloOverflowMenuDrawable(dp, HoloColors.textPrimary(darkTheme))
        menuBtn = ImageView(this).apply {
            setImageDrawable(overflowMenuDrawable)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            minimumWidth = actionBtnW
            minimumHeight = (48 * dp).toInt()
            contentDescription = getString(R.string.menu_button_desc)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                playClickIfEnabled(it)
                showHoloMenu()
            }
        }

        urlBarLayout.addView(backNavBtn, LinearLayout.LayoutParams(navBtnW, (48 * dp).toInt()))
        urlBarLayout.addView(fwdNavBtn, LinearLayout.LayoutParams(navBtnW, (48 * dp).toInt()))
        urlBarLayout.addView(makeVerticalHoloDivider(dp))
        urlBarLayout.addView(lockBtn, LinearLayout.LayoutParams(lockBtnW, (48 * dp).toInt()))
        urlBarLayout.addView(urlEdit, LinearLayout.LayoutParams(0, (42 * dp).toInt(), 1f))
        onionBtn?.let { urlBarLayout.addView(it, LinearLayout.LayoutParams(actionBtnW, (48 * dp).toInt())) }
        readerBtn?.let { urlBarLayout.addView(it, LinearLayout.LayoutParams(actionBtnW, (48 * dp).toInt())) }
        rssBtn?.let { urlBarLayout.addView(it, LinearLayout.LayoutParams(actionBtnW, (48 * dp).toInt())) }
        bookmarkBtn?.let { urlBarLayout.addView(it, LinearLayout.LayoutParams(actionBtnW, (48 * dp).toInt())) }
        urlBarLayout.addView(goReloadBtn, LinearLayout.LayoutParams(actionBtnW, (48 * dp).toInt()))
        urlBarLayout.addView(makeVerticalHoloDivider(dp))
        urlBarLayout.addView(menuBtn, LinearLayout.LayoutParams(actionBtnW, (48 * dp).toInt()))

        findBarLayout = buildFindInPageBar(dp)

        progressView = HoloProgressView(this).apply {
            visibility = View.GONE
        }

        renderSurface = HoloRenderSurfaceView(this, app.deviceProfile.bitmapCacheBudgetBytes).apply {
            setThemeDark(darkTheme)
            setEcoHighContrastMode(ecoHighContrast)
            setTextZoom(BrowserPreferences.getTextZoom(this@BrowserActivity))
            setOnDemandImages(BrowserPreferences.isOnDemandImagesEnabled(this@BrowserActivity))
            setDataSaverCompression(BrowserPreferences.isDataSaverCompressionEnabled(this@BrowserActivity))
            setPaginatedMode(BrowserPreferences.isPaginatedModeEnabled(this@BrowserActivity))
            setReadingTypography(
                BrowserPreferences.getReadingFontFamily(this@BrowserActivity),
                BrowserPreferences.getLineSpacingMultiplier(this@BrowserActivity),
                BrowserPreferences.getMaxLineChars(this@BrowserActivity)
            )
            listener = object : HoloRenderSurfaceView.InteractionListener {
                override fun onLinkClicked(url: String) {
                    playClickIfEnabled(renderSurface)
                    if (SecurityPolicy.canNavigate(activeTab().url, url) || isAuthorizedInternalRecoveryLink(url)) {
                        navigateToUrl(url)
                    } else {
                        Toast.makeText(this@BrowserActivity, "Blocked unsafe URI scheme", Toast.LENGTH_SHORT).show()
                    }
                }

                override fun onLinkLongClicked(url: String) {
                    showLinkContextMenu(url)
                }

                override fun onImageLongClicked(imageUrl: String, altText: String) {
                    showImageContextMenu(imageUrl, altText)
                }

                override fun onTextSelected(word: String, lineText: String) {
                    showTextSelectionDialog(word, lineText)
                }

                override fun onFormInputClicked(actionUrl: String, fieldName: String, placeholder: String) {
                    playClickIfEnabled(renderSurface)
                    promptFormInput(actionUrl, fieldName, placeholder)
                }

                override fun onImageNeeded(imageUrl: String) {
                    fetchImageAsync(imageUrl)
                }

                override fun onScrollChanged(scrollX: Int, scrollY: Int) {
                    activeTab().scrollY = scrollY
                }
            }
        }

        val isWideSplit = screenWidthDp >= 600f
        contentSplitContainer = LinearLayout(this).apply {
            orientation = if (isWideSplit) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        val primaryLp = if (isWideSplit) {
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        } else {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        contentSplitContainer?.addView(renderSurface, primaryLp)

        secondaryDivider = View(this).apply {
            setBackgroundColor(HoloColors.HOLO_BLUE)
            visibility = if (isSplitPane) View.VISIBLE else View.GONE
        }
        val divLp = if (isWideSplit) {
            LinearLayout.LayoutParams(maxOf(2, (2 * dp).toInt()), ViewGroup.LayoutParams.MATCH_PARENT)
        } else {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(2, (2 * dp).toInt()))
        }
        contentSplitContainer?.addView(secondaryDivider, divLp)

        secondarySurface = HoloRenderSurfaceView(this, maxOf(512 * 1024, app.deviceProfile.bitmapCacheBudgetBytes / 3)).apply {
            setThemeDark(darkTheme)
            setEcoHighContrastMode(ecoHighContrast)
            setTextZoom(BrowserPreferences.getTextZoom(this@BrowserActivity))
            setOnDemandImages(BrowserPreferences.isOnDemandImagesEnabled(this@BrowserActivity))
            setDataSaverCompression(BrowserPreferences.isDataSaverCompressionEnabled(this@BrowserActivity))
            setReadingTypography(
                BrowserPreferences.getReadingFontFamily(this@BrowserActivity),
                BrowserPreferences.getLineSpacingMultiplier(this@BrowserActivity),
                BrowserPreferences.getMaxLineChars(this@BrowserActivity)
            )
            visibility = if (isSplitPane) View.VISIBLE else View.GONE
            listener = object : HoloRenderSurfaceView.InteractionListener {
                override fun onLinkClicked(url: String) {
                    if (SecurityPolicy.canNavigate(activeTab().url, url) || isAuthorizedInternalRecoveryLink(url)) {
                        navigateToUrl(url)
                    }
                }
                override fun onLinkLongClicked(url: String) {
                    showLinkContextMenu(url)
                }
                override fun onImageLongClicked(imageUrl: String, altText: String) {
                    showImageContextMenu(imageUrl, altText)
                }
                override fun onTextSelected(word: String, lineText: String) {
                    showTextSelectionDialog(word, lineText)
                }
                override fun onFormInputClicked(actionUrl: String, fieldName: String, placeholder: String) {}
                override fun onImageNeeded(imageUrl: String) {}
                override fun onScrollChanged(scrollX: Int, scrollY: Int) {}
            }
        }
        val secLp = if (isWideSplit) {
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        } else {
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        contentSplitContainer?.addView(secondarySurface, secLp)

        val chipFontSize = if (screenWidthDp < 360f) 10f else 10.5f
        val chipPadH = (6 * dp).toInt()
        val chipPadV = (4 * dp).toInt()

        profileChip = TextView(this).apply {
            text = "DAILY"
            textSize = chipFontSize
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBgCompat(HoloButtonDrawable())
            setPadding(chipPadH, chipPadV, chipPadH, chipPadV)
            contentDescription = getString(R.string.workspace_profile)
            setOnClickListener {
                playClickIfEnabled(it)
                showWorkspacePickerDialog()
            }
        }

        onionChip = TextView(this).apply {
            text = getString(R.string.onion_chip_label)
            textSize = chipFontSize
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBgCompat(HoloButtonDrawable())
            setPadding(chipPadH, chipPadV, chipPadH, chipPadV)
            contentDescription = getString(R.string.tor_toggle_desc)
            setOnClickListener {
                playClickIfEnabled(it)
                toggleTorProxy()
            }
            setOnLongClickListener {
                showTorControlDialog()
                true
            }
        }

        readerChip = TextView(this).apply {
            text = getString(R.string.reader_chip_label)
            textSize = chipFontSize
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBgCompat(HoloButtonDrawable())
            setPadding(chipPadH, chipPadV, chipPadH, chipPadV)
            contentDescription = getString(R.string.reader_toggle_desc)
            setOnClickListener {
                playClickIfEnabled(it)
                toggleReaderModeForActiveTab()
            }
        }

        jsChip = TextView(this).apply {
            text = getString(R.string.js_chip_on)
            textSize = chipFontSize
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBgCompat(HoloButtonDrawable())
            setPadding(chipPadH, chipPadV, chipPadH, chipPadV)
            contentDescription = getString(R.string.js_toggle_desc)
            setOnClickListener {
                playClickIfEnabled(it)
                toggleJsSandbox()
            }
        }

        trackerChip = TextView(this).apply {
            text = "Log:0"
            textSize = chipFontSize
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBgCompat(HoloButtonDrawable())
            setPadding(chipPadH, chipPadV, chipPadH, chipPadV)
            contentDescription = getString(R.string.request_log)
            setOnClickListener {
                playClickIfEnabled(it)
                openRequestLog(activeTab())
            }
        }

        statusStrip = TextView(this).apply {
            textSize = if (screenWidthDp < 360f) 10.5f else 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(HoloColors.textSecondary(darkTheme))
            setPadding((6 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
            typeface = HoloTypefaceCache.getUiTypeface(langTag)
            setOnClickListener {
                playClickIfEnabled(it)
                openInspector()
            }
        }

        darkWebChip = TextView(this).apply {
            text = getString(R.string.dw_chip_label)
            textSize = chipFontSize
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBgCompat(HoloButtonDrawable())
            setPadding(chipPadH, chipPadV, chipPadH, chipPadV)
            contentDescription = getString(R.string.dark_web_mode)
            setOnClickListener {
                playClickIfEnabled(it)
                toggleDarkWebMode()
            }
            setOnLongClickListener {
                showTorControlDialog()
                true
            }
        }

        secChip = TextView(this).apply {
            text = getString(R.string.sec_chip_label)
            textSize = chipFontSize
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setBgCompat(HoloButtonDrawable())
            setPadding(chipPadH, chipPadV, chipPadH, chipPadV)
            contentDescription = getString(R.string.security_enhancement_mode)
            setOnClickListener {
                playClickIfEnabled(it)
                toggleSecurityEnhancementMode()
            }
        }

        statusBarLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(HoloColors.surface(darkTheme))
            addView(profileChip)
            addView(darkWebChip)
            addView(secChip)
            addView(onionChip)
            addView(readerChip)
            addView(jsChip)
            addView(trackerChip)
            addView(statusStrip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }

        notePanelLayout = buildSiteNotesDockPanel(dp)

        val divider1 = View(this).apply { setBackgroundColor(HoloColors.divider(darkTheme)) }
        val divider2 = View(this).apply { setBackgroundColor(HoloColors.divider(darkTheme)) }

        if (toolbarBottom) {
            rootLayout.addView(contentSplitContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            rootLayout.addView(notePanelLayout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            rootLayout.addView(findBarLayout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            rootLayout.addView(divider1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp.toInt())))
            rootLayout.addView(statusBarLayout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            rootLayout.addView(progressView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (2.5f * dp).toInt()))
            rootLayout.addView(urlBarLayout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (48 * dp).toInt()))
            rootLayout.addView(divider2, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp.toInt())))
            rootLayout.addView(tabStrip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (40 * dp).toInt()))
        } else {
            rootLayout.addView(tabStrip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (40 * dp).toInt()))
            rootLayout.addView(urlBarLayout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (48 * dp).toInt()))
            rootLayout.addView(findBarLayout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            rootLayout.addView(progressView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (2.5f * dp).toInt()))
            rootLayout.addView(contentSplitContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            rootLayout.addView(notePanelLayout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            rootLayout.addView(divider2, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(1, dp.toInt())))
            rootLayout.addView(statusBarLayout, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        rootContainer.addView(
            rootLayout,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        setContentView(rootContainer)
        refreshTabStrip()
        updateNavButtons(activeTab())
        updateBookmarkStar(activeTab())
        updateStatusStrip(activeTab())
        syncNotePanelForTab(activeTab())
        LocaleManager.applyRtlMirrorIfNeeded(rootContainer, langTag)
    }

    private fun buildFindInPageBar(dp: Float): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(HoloColors.surface(darkTheme))
            setPadding((8 * dp).toInt(), (2 * dp).toInt(), (4 * dp).toInt(), (2 * dp).toInt())
            visibility = View.GONE
        }
        findEdit = EditText(this).apply {
            hint = getString(R.string.find_in_page_hint)
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setTextColor(HoloColors.textPrimary(darkTheme))
            textSize = 13.5f
            setSingleLine(true)
            applyPrivateInputFlags(this, isUriField = false)
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    val (cur, total) = renderSurface.findInPage(s?.toString() ?: "", renderSurface.isFindRegexMode())
                    findCountTv.text = "$cur/$total"
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        findRegexBtn = TextView(this).apply {
            text = ".*"
            textSize = 13f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            minimumWidth = (38 * dp).toInt()
            minimumHeight = (44 * dp).toInt()
            setTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloButtonDrawable())
            contentDescription = "RegEx Search"
            setOnClickListener {
                val next = !renderSurface.isFindRegexMode()
                renderSurface.setFindRegexMode(next)
                setTextColor(if (next) HoloColors.HOLO_BLUE else HoloColors.textSecondary(darkTheme))
                val (cur, total) = renderSurface.findInPage(findEdit.text.toString(), next)
                findCountTv.text = "$cur/$total"
            }
            setOnLongClickListener {
                val presetLabels = arrayOf("Email Addresses", "IPv4 Addresses", "HTTP/HTTPS URLs")
                val presetPatterns = arrayOf(
                    "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}",
                    "\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b",
                    "https?://[^\\s\"'<>]+"
                )
                HoloDialogHelper.builder(this@BrowserActivity, darkTheme)
                    .setTitle(R.string.regex_presets)
                    .setItems(presetLabels) { _, which ->
                        renderSurface.setFindRegexMode(true)
                        setTextColor(HoloColors.HOLO_BLUE)
                        findEdit.setText(presetPatterns[which])
                        val (cur, total) = renderSurface.findInPage(presetPatterns[which], true)
                        findCountTv.text = "$cur/$total"
                    }
                    .show()
                true
            }
        }
        findCountTv = TextView(this).apply {
            text = "0/0"
            textSize = 12f
            setTextColor(HoloColors.textSecondary(darkTheme))
            setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
        }
        val prevBtn = ImageView(this).apply {
            setImageDrawable(HoloChevronDrawable(ChevronDirection.UP, dp, HoloColors.textPrimary(darkTheme), HoloColors.textDisabled(darkTheme)))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            minimumWidth = (42 * dp).toInt()
            minimumHeight = (48 * dp).toInt()
            contentDescription = getString(R.string.find_prev)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                val (cur, total) = renderSurface.findNext(false)
                findCountTv.text = "$cur/$total"
            }
        }
        val nextBtn = ImageView(this).apply {
            setImageDrawable(HoloChevronDrawable(ChevronDirection.DOWN, dp, HoloColors.textPrimary(darkTheme), HoloColors.textDisabled(darkTheme)))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            minimumWidth = (42 * dp).toInt()
            minimumHeight = (48 * dp).toInt()
            contentDescription = getString(R.string.find_next)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                val (cur, total) = renderSurface.findNext(true)
                findCountTv.text = "$cur/$total"
            }
        }
        val closeDrawable = HoloReloadStopDrawable(dp, HoloColors.HOLO_BLUE).apply { setLoading(true) }
        val closeFindBtn = ImageView(this).apply {
            setImageDrawable(closeDrawable)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            minimumWidth = (42 * dp).toInt()
            minimumHeight = (48 * dp).toInt()
            contentDescription = getString(R.string.close)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener { closeFindBar() }
        }
        bar.addView(findEdit, LinearLayout.LayoutParams(0, (40 * dp).toInt(), 1f))
        bar.addView(findRegexBtn, LinearLayout.LayoutParams((38 * dp).toInt(), (44 * dp).toInt()))
        bar.addView(findCountTv)
        bar.addView(prevBtn, LinearLayout.LayoutParams((42 * dp).toInt(), (48 * dp).toInt()))
        bar.addView(nextBtn, LinearLayout.LayoutParams((42 * dp).toInt(), (48 * dp).toInt()))
        bar.addView(closeFindBtn, LinearLayout.LayoutParams((42 * dp).toInt(), (48 * dp).toInt()))
        return bar
    }

    private fun openFindBar() {
        findBarLayout.visibility = View.VISIBLE
        findEdit.requestFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(findEdit, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun closeFindBar() {
        findBarLayout.visibility = View.GONE
        findEdit.setText("")
        findCountTv.text = "0/0"
        renderSurface.clearFindInPage()
        hideKeyboard()
    }

    private fun makeVerticalHoloDivider(dp: Float): View {
        return View(this).apply {
            setBackgroundColor(HoloColors.divider(darkTheme))
            layoutParams = LinearLayout.LayoutParams(maxOf(1, dp.toInt()), (26 * dp).toInt()).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
        }
    }

    private fun activeTab(): TabState {
        tabs.firstOrNull { it.tabId == activeTabId }?.let { return it }
        if (tabs.isEmpty()) {
            val fallback = TabState(
                tabId = UUID.randomUUID().toString(),
                url = "holoweb://home",
                title = "HoloWeb"
            )
            tabs.add(fallback)
            activeTabId = fallback.tabId
            return fallback
        }
        val first = tabs.first()
        activeTabId = first.tabId
        return first
    }

    private fun safeSubmit(pool: ExecutorService, block: () -> Unit): Future<*>? {
        if (pool.isShutdown) return null
        return try {
            pool.submit(Runnable { block() })
        } catch (_: RejectedExecutionException) {
            null
        }
    }

    private fun isTorOrOnionActive(url: String): Boolean {
        if (BrowserPreferences.isTorProxyEnabled(this)) return true
        return SecurityPolicy.isOnionUrl(url) && BrowserPreferences.isAutoOnionTorEnabled(this)
    }

    private fun requireTorEndpointOrThrow(fallbackHost: String, fallbackPort: Int): Pair<String, Int> {
        val ep = TorDaemonManager.ensureTorReady(this, 90_000L)
        if (ep != null) return ep
        if (TorDaemonManager.resolveEffectiveMode(this) == TorDaemonManager.MODE_BUILT_IN && TorDaemonManager.isBuiltInSupported()) {
            val st = TorDaemonManager.getStatus(this)
            throw TorDaemonManager.TorBootstrapException(st.bootstrapPercent, st.lastError)
        }
        throw Socks5SocketFactory.Socks5ProxyException(
            fallbackHost,
            fallbackPort,
            IOException("External SOCKS5 proxy unreachable at $fallbackHost:$fallbackPort")
        )
    }

    private fun refreshTabStrip() {
        val summaries = tabs.map {
            HoloTabStripView.TabSummary(
                tabId = it.tabId,
                title = it.title,
                isIncognito = it.isIncognito,
                isBurner = it.isBurner,
                isHibernated = it.isHibernated
            )
        }
        tabStrip.setTabs(summaries, activeTabId, darkTheme, langTag)
    }

    private fun updateNavButtons(tab: TabState) {
        val canBack = tab.backStack.isNotEmpty()
        val canFwd = tab.forwardStack.isNotEmpty()
        backNavBtn.isEnabled = canBack
        fwdNavBtn.isEnabled = canFwd
        backChevronDrawable.setEnabled(canBack)
        fwdChevronDrawable.setEnabled(canFwd)
    }

    private fun cancelActiveLoad() {
        activeLoadGeneration++
        activeLoadTask?.cancel(true)
        if (::progressView.isInitialized && ::reloadStopDrawable.isInitialized) {
            setLoadingState(false, 0)
        }
    }

    private fun openNewTab(url: String, incognito: Boolean, burner: Boolean = false) {
        if (::renderSurface.isInitialized) {
            activeTab().scrollY = renderSurface.scrollY
        }
        cancelActiveLoad()
        enforceRamBudget()
        val tab = TabState(
            tabId = UUID.randomUUID().toString(),
            url = url,
            title = "HoloWeb",
            isIncognito = incognito || burner,
            isBurner = burner,
            lastActiveMs = System.currentTimeMillis()
        )
        tabs.add(tab)
        activeTabId = tab.tabId
        refreshTabStrip()
        loadTabIntoSurface(tab)
    }

    private fun wipeBurnerTabArtifacts(target: TabState) {
        val hostsSnap = synchronized(target.visitedHosts) { target.visitedHosts.toList() }
        val urlsSnap = synchronized(target.visitedUrls) { target.visitedUrls.toList() }
        for (h in hostsSnap) {
            app.mainDb.clearCookiesForHost(h)
            app.mainDb.clearCookiesForHost(getCookieScopeHost(h))
            getSharedPreferences("holo_js_ls_${SecurityPolicy.sanitizePrefsSuffix(h)}", MODE_PRIVATE).edit().clear().apply()
            app.dnsResolver.evictHost(h)
        }
        for (u in urlsSnap) {
            app.mainDb.deleteHistoryByUrl(u)
        }
        target.visitedHosts.clear()
        target.visitedUrls.clear()
        target.formDrafts.clear()
        target.requestLog.clear()
        target.detectedStreams.clear()
        clearTabHeavyState(target)
        if (::renderSurface.isInitialized) renderSurface.clearBitmapCache()
        secondarySurface?.clearBitmapCache()
        Toast.makeText(this, R.string.burner_wiped_toast, Toast.LENGTH_SHORT).show()
    }

    private fun clearTabHeavyState(target: TabState) {
        target.lastDoc = null
        target.lastHtml = ""
        target.lastRawText = ""
        target.lastContentType = "text/html"
        target.lastResponse = null
        target.techStack = null
        target.integrityAudit = null
    }

    private fun estimateTabMemoryBytes(target: TabState): Long {
        var total = 0L
        if (target.lastDoc != null) total += 524_288L
        total += target.lastHtml.length.toLong() * 2L
        total += target.lastResponse?.bodyBytes?.size?.toLong() ?: 0L
        if (target.techStack != null) total += 8192L
        if (target.integrityAudit != null) total += 8192L
        return total
    }

    private fun closeTab(tabId: String) {
        val idx = tabs.indexOfFirst { it.tabId == tabId }
        if (idx < 0) return
        val target = tabs[idx]
        if (target.isBurner) {
            wipeBurnerTabArtifacts(target)
        } else if (!target.isIncognito && target.url != "holoweb://home" && !target.url.startsWith("holoweb://")) {
            recentlyClosedTabs.add(ClosedTabRecord(target.url, target.title))
            if (recentlyClosedTabs.size > 10) recentlyClosedTabs.removeAt(0)
        }
        if (tabs.size <= 1) {
            cancelActiveLoad()
            target.url = "holoweb://home"
            target.title = "HoloWeb"
            target.scrollY = 0
            target.isIncognito = false
            target.isBurner = false
            target.isHibernated = false
            target.backStack.clear()
            target.forwardStack.clear()
            clearTabHeavyState(target)
            target.requestLog.clear()
            loadTabIntoSurface(target)
            refreshTabStrip()
            return
        }
        if (activeTabId == tabId) {
            cancelActiveLoad()
        }
        clearTabHeavyState(target)
        target.requestLog.clear()
        target.formDrafts.clear()
        target.detectedStreams.clear()
        tabs.removeAt(idx)
        if (activeTabId == tabId) {
            activeTabId = tabs[minOf(idx, tabs.size - 1)].tabId
            loadTabIntoSurface(activeTab())
        }
        refreshTabStrip()
        enforceRamBudget()
    }

    private fun showTabActionsDialog(tabId: String) {
        val target = tabs.firstOrNull { it.tabId == tabId } ?: return
        val opts = ArrayList<Pair<String, () -> Unit>>()
        opts.add(getString(R.string.duplicate_tab) to {
            openNewTab(target.url, incognito = target.isIncognito, burner = target.isBurner)
        })
        if (tabs.size > 1) {
            opts.add(getString(R.string.close_other_tabs) to {
                cancelActiveLoad()
                for (other in tabs) {
                    if (other.tabId != target.tabId && other.isBurner) {
                        wipeBurnerTabArtifacts(other)
                    }
                }
                tabs.retainAll { it.tabId == target.tabId }
                activeTabId = target.tabId
                refreshTabStrip()
                loadTabIntoSurface(target)
            })
        }
        opts.add(getString(R.string.close_tab) to { closeTab(target.tabId) })

        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(target.title.ifEmpty { "HoloWeb" })
            .setItems(opts.map { it.first }.toTypedArray()) { _, which ->
                opts[which].second.invoke()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun navigateUserInput(raw: String) {
        hideKeyboard()
        val cmd = CommandPalette.parse(raw)
        if (cmd != null) {
            executePaletteCommand(cmd)
            return
        }
        val normalized = SecurityPolicy.normalizeUserInput(raw, BrowserPreferences.getSearchEngine(this))
        navigateToUrl(normalized)
    }

    private fun navigateToUrl(targetUrl: String, bypassHomographCheck: Boolean = false) {
        val cleanedUrl = if (BrowserPreferences.isQueryStripperEnabled(this)) {
            TrackingParamStripper.strip(targetUrl).cleanUrl
        } else {
            targetUrl
        }
        val lower = cleanedUrl.lowercase().trim()
        when {
            lower == "holoweb://downloads" -> {
                openDownloadsDialog()
                return
            }
            lower == "holoweb://bookmarks" -> {
                BookmarksHistoryDialog.showBookmarks(
                    context = this,
                    db = app.mainDb,
                    onOpenInNewTab = { openNewTab(it, incognito = false) },
                    onBookmarksChanged = { updateBookmarkStar(activeTab()) },
                    onOpenUrl = { navigateToUrl(it) }
                )
                return
            }
            lower == "holoweb://history" -> {
                BookmarksHistoryDialog.showHistory(
                    context = this,
                    db = app.mainDb,
                    onOpenInNewTab = { openNewTab(it, incognito = false) },
                    onOpenUrl = { navigateToUrl(it) }
                )
                return
            }
            lower == "holoweb://vault" -> {
                OfflineVaultDialog.show(
                    context = this,
                    db = app.mainDb,
                    searchIndex = app.vaultSearchIndex,
                    onShareArchive = { entry -> shareOfflineArchiveEntry(entry) },
                    onDiffArchive = { entry -> compareTabWithArchive(activeTab(), entry) },
                    onOpenArchive = { entry -> openOfflineArchiveEntry(entry) }
                )
                return
            }
            lower == "holoweb://userscripts" -> {
                UserscriptsDialog.show(this, app.mainDb) {
                    loadTabIntoSurface(activeTab(), forceReload = true)
                }
                return
            }
            lower == "holoweb://requests" -> {
                openRequestLog(activeTab())
                return
            }
            lower == "holoweb://rss" -> {
                openRssReader(activeTab())
                return
            }
            lower == "holoweb://lan" -> {
                LanBridgeDialog.show(this, activeTab().url, app.networkClient, netPool) { url -> navigateToUrl(url) }
                return
            }
            lower == "holoweb://headers" -> {
                val h = SecurityPolicy.extractHost(activeTab().url).ifEmpty { "*" }
                HeaderRulesDialog.show(this, app.mainDb, h)
                return
            }
            lower == "holoweb://pins" || lower.startsWith("holoweb://pins?") -> {
                TofuPinsDialog.show(this, app.mainDb)
                return
            }
            lower.startsWith("holoweb://wayback?") -> {
                val orig = try {
                    Uri.parse(cleanedUrl).getQueryParameter("url")
                        ?.takeIf { it.isNotBlank() }
                        ?: URLDecoder.decode(targetUrl.substringAfter("holoweb://wayback?url="), "UTF-8")
                } catch (_: Throwable) {
                    activeTab().url
                }
                openWaybackSnapshot(orig)
                return
            }
            lower.startsWith("holoweb://recover-mht?") -> {
                val orig = try {
                    Uri.parse(cleanedUrl).getQueryParameter("url")
                        ?.takeIf { it.isNotBlank() }
                        ?: URLDecoder.decode(targetUrl.substringAfter("holoweb://recover-mht?url="), "UTF-8")
                } catch (_: Throwable) {
                    activeTab().url
                }
                val entry = app.mainDb.findLatestOfflineArchiveByUrl(orig)
                if (entry != null) {
                    openOfflineArchiveEntry(entry)
                } else {
                    Toast.makeText(this, R.string.archive_missing, Toast.LENGTH_SHORT).show()
                }
                return
            }
            lower.startsWith("holoweb://disable-tor-reload") -> {
                BrowserPreferences.setTorProxyEnabled(this, false)
                TorDaemonManager.stopBuiltIn()
                if (BrowserPreferences.getActiveProfile(this) == BrowserPreferences.WorkspaceProfile.TOR_ISOLATED) {
                    BrowserPreferences.setActiveProfile(this, BrowserPreferences.WorkspaceProfile.DAILY)
                }
                Toast.makeText(this, R.string.tor_disabled_toast, Toast.LENGTH_SHORT).show()
                val reloadUrl = try {
                    Uri.parse(cleanedUrl).getQueryParameter("url")?.trim()
                } catch (_: Throwable) {
                    null
                }
                val tab = activeTab()
                updateStatusStrip(tab)
                val finalTarget = if (!reloadUrl.isNullOrEmpty() && !reloadUrl.startsWith("holoweb://", ignoreCase = true)) {
                    reloadUrl
                } else {
                    tab.url
                }
                if (!finalTarget.startsWith("holoweb://", ignoreCase = true)) {
                    tab.url = finalTarget
                    loadTabIntoSurface(tab, forceReload = true)
                }
                return
            }
            lower.startsWith("holoweb://new-tor-circuit") -> {
                val ok = TorDaemonManager.requestNewIdentity(this)
                Toast.makeText(
                    this,
                    if (ok) R.string.tor_new_circuit_ok else R.string.tor_new_circuit_fail,
                    Toast.LENGTH_SHORT
                ).show()
                val reloadUrl = try {
                    Uri.parse(cleanedUrl).getQueryParameter("url")?.trim()
                } catch (_: Throwable) {
                    null
                }
                val tab = activeTab()
                val finalTarget = if (!reloadUrl.isNullOrEmpty() && !reloadUrl.startsWith("holoweb://", ignoreCase = true)) {
                    reloadUrl
                } else {
                    tab.url
                }
                if (!finalTarget.startsWith("holoweb://", ignoreCase = true)) {
                    tab.url = finalTarget
                    loadTabIntoSurface(tab, forceReload = true)
                }
                return
            }
            lower.startsWith("holoweb://switch-tor-external") -> {
                BrowserPreferences.setTorEngineMode(this, TorDaemonManager.MODE_EXTERNAL)
                TorDaemonManager.stopBuiltIn()
                showQuickSocksDialog(enableOnSave = true)
                return
            }
            lower.startsWith("holoweb://bridges") -> {
                showBridgeConfigDialog()
                return
            }
            lower.startsWith("holoweb://socks-config") -> {
                showQuickSocksDialog(enableOnSave = true)
                return
            }
            lower == "holoweb://blocked" -> {
                Toast.makeText(this, "Blocked unsafe URI scheme", Toast.LENGTH_SHORT).show()
                return
            }
            lower == "holoweb://settings" -> {
                startActivity(Intent(this, SettingsActivity::class.java))
                return
            }
            lower == "holoweb://about" -> {
                startActivity(Intent(this, AboutActivity::class.java))
                return
            }
        }
        if (!bypassHomographCheck &&
            (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("gemini://"))
        ) {
            val homo = HomographDetector.inspectUrl(cleanedUrl)
            if (homo.isSuspicious) {
                HoloDialogHelper.builder(this, darkTheme)
                    .setTitle(R.string.homograph_warning_title)
                    .setMessage(getString(R.string.homograph_warning_msg_fmt, homo.originalHost, homo.punycodeHost, homo.reason))
                    .setPositiveButton(R.string.homograph_proceed) { _, _ ->
                        navigateToUrl(cleanedUrl, bypassHomographCheck = true)
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
                return
            }
        }
        cancelActiveLoad()
        val tab = activeTab()
        val prevDoc = tab.lastDoc
        if (tab.url.isNotEmpty() && tab.url != cleanedUrl) {
            tab.backStack.add(tab.url)
            tab.forwardStack.clear()
        }
        tab.url = cleanedUrl
        tab.scrollY = 0
        tab.lastDoc = null
        loadTabIntoSurface(tab, forceReload = true, fallbackDocOnDownload = prevDoc)
    }

    private fun openOfflineArchiveEntry(entry: HoloDatabaseHelper.OfflineArchiveEntry) {
        val file = File(entry.filePath)
        val html: String
        val assets: Map<String, ByteArray>
        if (entry.filePath.endsWith(".warc", ignoreCase = true)) {
            val warcPkg = WarcArchiver.extractHtmlFromWarc(file)
            if (warcPkg == null) {
                Toast.makeText(this, R.string.archive_missing, Toast.LENGTH_SHORT).show()
                return
            }
            html = warcPkg.htmlContent
            assets = emptyMap()
        } else {
            val pkg = MhtArchiver.extractMhtPackage(file)
            if (pkg == null) {
                Toast.makeText(this, R.string.archive_missing, Toast.LENGTH_SHORT).show()
                return
            }
            html = pkg.htmlContent
            assets = pkg.assets
        }
        cancelActiveLoad()
        val tab = activeTab()
        val doc = htmlParser.parse(html, entry.url)
        tab.url = entry.url
        tab.title = entry.title
        tab.lastHtml = html
        tab.lastDoc = doc
        tab.lastResponse = null
        tab.scrollY = 0
        urlEdit.setText(entry.url)
        updateSecurityBadge(tab)
        updateBookmarkStar(tab)
        updateNavButtons(tab)
        val preferRgb565 = app.deviceProfile.preferRgb565
        for ((assetUrl, assetBytes) in assets) {
            renderSurface.putDecodedImage(assetUrl, assetBytes, preferRgb565)
        }
        renderSurface.renderDocument(doc, entry.url, 0)
        refreshTabStrip()
        updateStatusStrip(tab)
    }

    private fun shareOfflineArchiveEntry(entry: HoloDatabaseHelper.OfflineArchiveEntry) {
        val src = File(entry.filePath)
        if (!src.exists()) {
            Toast.makeText(this, R.string.archive_missing, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val isWarc = entry.filePath.endsWith(".warc", ignoreCase = true)
            val ext = if (isWarc) "warc" else "mht"
            val exportDir = File(DownloadStorage.getLegacyDownloadDir(this), "vault_exports")
            if (!exportDir.exists()) exportDir.mkdirs()
            val cleanName = DownloadStorage.sanitizeFilename("${entry.title.ifBlank { "archive" }}.$ext")
            val dest = File(exportDir, cleanName)
            src.copyTo(dest, overwrite = true)
            val uri = HoloFileProvider.buildUriForFile(this, dest)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = if (isWarc) "application/warc" else "message/rfc822"
                putExtra(Intent.EXTRA_SUBJECT, entry.title)
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, getString(if (isWarc) R.string.export_warc_saf else R.string.export_mht)))
        } catch (_: Throwable) {
            Toast.makeText(this, R.string.share_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showLinkContextMenu(url: String) {
        val dp = resources.displayMetrics.density
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.surface(darkTheme))
        }
        val peekTv = TextView(this).apply {
            text = if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
                "Peeking headers (HEAD)..."
            } else {
                url
            }
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textSecondary(darkTheme))
            setBackgroundColor(HoloColors.cardBg(darkTheme))
            val p = (8 * dp).toInt()
            setPadding(p, p, p, p)
        }
        wrap.addView(peekTv)

        val linkHost = SecurityPolicy.extractHost(url)
        val curPageHost = SecurityPolicy.extractHost(activeTab().url).ifEmpty { "*" }
        val dlgHolder = arrayOfNulls<android.app.AlertDialog>(1)
        val actions = listOf(
            getString(R.string.open_in_new_tab) to { openNewTab(url, incognito = false) },
            getString(R.string.open_in_incognito) to { openNewTab(url, incognito = true) },
            getString(R.string.new_burner_tab) to { openNewTab(url, incognito = true, burner = true) },
            getString(R.string.split_pane_view) to { toggleSplitPane(url) },
            getString(R.string.add_bookmark) to {
                val added = app.mainDb.addBookmark(url.substringAfter("://").take(48), url)
                Toast.makeText(this, if (added) R.string.bookmark_added else R.string.bookmark_invalid_url, Toast.LENGTH_SHORT).show()
                updateBookmarkStar(activeTab())
            },
            getString(R.string.subscribe_rss_action) to {
                app.mainDb.addRssFeed(linkHost.ifEmpty { url }, url)
                Toast.makeText(this, R.string.rss_subscribe, Toast.LENGTH_SHORT).show()
            },
            getString(R.string.inspect_redirects_action) to {
                RedirectChainDialog.show(
                    context = this,
                    darkTheme = darkTheme,
                    initialUrl = url,
                    existingHops = emptyList(),
                    db = app.mainDb,
                    networkClient = app.networkClient,
                    netPool = netPool,
                    onOpenUrl = { dest -> navigateToUrl(dest) }
                )
            },
            getString(R.string.radix_block_rule_add) to {
                promptAddRadixRuleForTarget(
                    hostPattern = curPageHost,
                    cssSelector = "a[href*='${linkHost.ifEmpty { url.take(40) }}']",
                    domainCandidate = linkHost
                )
            },
            "Show QR Code (:qr)" to { QrDialog.show(this, url) { navigateUserInput(it) } },
            getString(R.string.copy_url) to { copyToClipboard(url) },
            getString(R.string.download_link) to {
                val filename = url.substringAfterLast('/').substringBefore('?').ifEmpty { "download.bin" }
                startDownload(url, filename, "application/octet-stream", -1L)
            },
            getString(R.string.share_link) to {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, url)
                }
                try {
                    startActivity(Intent.createChooser(shareIntent, getString(R.string.share_url)))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(this, R.string.share_unavailable, Toast.LENGTH_SHORT).show()
                }
            }
        )
        for ((label, handler) in actions) {
            val row = TextView(this).apply {
                text = label
                textSize = 14.5f
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = (48 * dp).toInt()
                setTextColor(HoloColors.textPrimary(darkTheme))
                setBgCompat(HoloButtonDrawable())
                setPadding((8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt(), (8 * dp).toInt())
                setOnClickListener {
                    dlgHolder[0]?.dismiss()
                    handler()
                }
            }
            wrap.addView(row)
        }
        val scroll = ScrollView(this).apply { addView(wrap) }
        val dlg = HoloDialogHelper.builder(this, darkTheme)
            .setTitle(url.take(72))
            .setView(scroll)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dlgHolder[0] = dlg
        dlg.show()

        if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
            val dnsMode = BrowserPreferences.getDnsMode(this)
            val useTor = isTorOrOnionActive(url)
            val proxyHost = BrowserPreferences.getSocksProxyHost(this)
            val proxyPort = BrowserPreferences.getSocksProxyPort(this)
            val tlsPolicy = TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(this))
            val dwMode = BrowserPreferences.isDarkWebModeEnabled(this)
            val secMode = BrowserPreferences.isSecurityEnhancementEnabled(this)
            val activeTabSnap = activeTab()
            val poolTag = when {
                dwMode -> "dw"
                secMode -> "sec"
                activeTabSnap.isIncognito || activeTabSnap.isBurner -> "incog"
                else -> ""
            }
            safeSubmit(netPool) {
                val peekText = try {
                    val ep = if (useTor) {
                        requireTorEndpointOrThrow(proxyHost, proxyPort)
                    } else {
                        null
                    }
                    val effHost = ep?.first ?: proxyHost
                    val effPort = ep?.second ?: proxyPort
                    val peek = app.networkClient.peekLink(
                        url,
                        TlsNetworkClient.RequestOptions(
                            dnsMode = dnsMode,
                            useTorProxy = useTor,
                            proxyHost = effHost,
                            proxyPort = effPort,
                            customDnsMap = app.mainDb.getEnabledDnsOverrideMap(),
                            timeoutMs = if (useTor || SecurityPolicy.isOnionUrl(url)) 75_000 else 10_000,
                            tlsPolicy = tlsPolicy,
                            httpsOnlyClearnet = secMode,
                            stripReferer = secMode || dwMode,
                            allowDnsFallback = !(secMode || dwMode),
                            isolatedPoolTag = poolTag,
                            onTorRequired = {
                                if (BrowserPreferences.isAutoOnionTorEnabled(this@BrowserActivity)) {
                                    TorDaemonManager.ensureTorReady(this@BrowserActivity, 90_000L)
                                } else {
                                    null
                                }
                            }
                        )
                    )
                    val lenStr = if (peek.contentLength >= 0) DownloadsDialog.formatBytes(peek.contentLength) else "unknown"
                    "HTTP ${peek.statusCode} · ${peek.contentType} · $lenStr\n" +
                        "Final: ${peek.finalUrl}\n" +
                        "Hops: ${peek.redirectChain.size}"
                } catch (t: Throwable) {
                    "Peek unavailable: ${t.message ?: t.javaClass.simpleName}"
                }
                mainHandler.post {
                    if (isActivityAlive() && dlg.isShowing) {
                        peekTv.text = peekText
                    }
                }
            }
        }
    }

    private fun loadTabIntoSurface(
        tab: TabState,
        forceReload: Boolean = false,
        fallbackDocOnDownload: HtmlParser.ParsedDocument? = null
    ) {
        val lower = tab.url.lowercase().trim()
        when {
            lower == "holoweb://downloads" -> {
                tab.url = "holoweb://home"
                openDownloadsDialog()
            }
            lower == "holoweb://bookmarks" -> {
                tab.url = "holoweb://home"
                BookmarksHistoryDialog.showBookmarks(this, app.mainDb) { navigateToUrl(it) }
            }
            lower == "holoweb://history" -> {
                tab.url = "holoweb://home"
                BookmarksHistoryDialog.showHistory(this, app.mainDb) { navigateToUrl(it) }
            }
            lower == "holoweb://vault" -> {
                tab.url = "holoweb://home"
                OfflineVaultDialog.show(
                    context = this,
                    db = app.mainDb,
                    searchIndex = app.vaultSearchIndex,
                    onShareArchive = { entry -> shareOfflineArchiveEntry(entry) },
                    onDiffArchive = { entry -> compareTabWithArchive(tab, entry) },
                    onOpenArchive = { entry -> openOfflineArchiveEntry(entry) }
                )
            }
            lower == "holoweb://userscripts" -> {
                tab.url = "holoweb://home"
                UserscriptsDialog.show(this, app.mainDb)
            }
            lower == "holoweb://requests" -> {
                tab.url = "holoweb://home"
                openRequestLog(tab)
            }
        }

        tab.isHibernated = false
        tab.lastActiveMs = System.currentTimeMillis()
        urlEdit.setText(if (tab.url == "holoweb://home") "" else tab.url)
        renderSurface.setReaderMode(tab.isReaderMode)
        updateSecurityBadge(tab)
        updateBookmarkStar(tab)
        updateNavButtons(tab)

        if (tab.url == "holoweb://home") {
            val homeHtml = buildHomeHtml()
            val doc = htmlParser.parse(homeHtml, "holoweb://home")
            tab.title = "HoloWeb"
            tab.lastDoc = doc
            tab.lastHtml = homeHtml
            tab.lastResponse = null
            tab.techStack = null
            tab.integrityAudit = null
            renderSurface.renderDocument(doc, "holoweb://home", tab.scrollY)
            refreshTabStrip()
            updateStatusStrip(tab)
            syncNotePanelForTab(tab)
            return
        }

        if (!forceReload && tab.lastDoc != null) {
            renderSurface.renderDocument(tab.lastDoc!!, tab.url, tab.scrollY)
            refreshTabStrip()
            updateStatusStrip(tab)
            syncNotePanelForTab(tab)
            return
        }

        if (forceReload) {
            tab.requestLog.clear()
        }

        activeLoadTask?.cancel(true)
        val loadGen = ++activeLoadGeneration
        setLoadingState(true, 20)

        val acceptLang = LocaleManager.buildAcceptLanguageHeader(langTag)
        val dnsMode = BrowserPreferences.getDnsMode(this)
        val useTorInitial = isTorOrOnionActive(tab.url)
        var effectiveUseTor = useTorInitial
        val fallbackProxyHost = BrowserPreferences.getSocksProxyHost(this)
        val fallbackProxyPort = BrowserPreferences.getSocksProxyPort(this)
        var effProxyHost = fallbackProxyHost
        var effProxyPort = fallbackProxyPort
        val jsEnabled = BrowserPreferences.isJsSandboxEnabled(this)
        val relayUrl = BrowserPreferences.getHoloRelayUrl(this)
        val classicWeb = BrowserPreferences.isClassicWebModeEnabled(this)
        val autoReaderHeavy = BrowserPreferences.isAutoReaderHeavyEnabled(this)
        val hstsStrict = BrowserPreferences.isHstsStrictEnabled(this)
        val tlsPolicy = TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(this))
        val fpMode = BrowserPreferences.getFingerprintNoiseMode(this)
        val defaultUa = resolveEffectiveDefaultUa()
        val dwMode = BrowserPreferences.isDarkWebModeEnabled(this)
        val secMode = BrowserPreferences.isSecurityEnhancementEnabled(this)
        val httpsOnlyClearnet = secMode
        val stripReferer = secMode || dwMode
        val allowDnsFallback = !(secMode || dwMode)
        val isolatedPoolTag = when {
            dwMode -> "dw"
            secMode -> "sec"
            tab.isIncognito || tab.isBurner -> "incog"
            else -> ""
        }

        activeLoadTask = safeSubmit(netPool) {
            try {
                if (effectiveUseTor) {
                    val ep = requireTorEndpointOrThrow(fallbackProxyHost, fallbackProxyPort)
                    effProxyHost = ep.first
                    effProxyPort = ep.second
                }
                val lowerUrl = tab.url.lowercase(Locale.US)
                if (lowerUrl.startsWith("gemini://") ||
                    lowerUrl.startsWith("gopher://") ||
                    lowerUrl.startsWith("finger://")
                ) {
                    val customDnsMap = app.mainDb.getEnabledDnsOverrideMap()
                    val altResp = app.altProtocolClient.execute(
                        url = tab.url,
                        dnsMode = dnsMode,
                        useTorProxy = effectiveUseTor,
                        proxyHost = effProxyHost,
                        proxyPort = effProxyPort,
                        customDnsMap = customDnsMap,
                        tlsPolicy = tlsPolicy,
                        allowDnsFallback = allowDnsFallback
                    )
                    val altHost = SecurityPolicy.extractHost(altResp.finalUrl)
                    if (altHost.isNotEmpty()) tab.visitedHosts.add(altHost)
                    tab.visitedUrls.add(altResp.finalUrl)
                    appendRequestLog(
                        tab,
                        altHost.ifEmpty { "alt" },
                        altResp.finalUrl,
                        altResp.protocolLabel,
                        false,
                        "${altResp.resolvedIp} (${altResp.latencyMs} ms)"
                    )
                    val parsedAlt = htmlParser.parse(altResp.htmlBody, altResp.finalUrl)
                    if (!isEphemeralPrivacyActive(tab)) {
                        app.mainDb.recordVisit(altResp.title, altResp.finalUrl)
                    }
                    mainHandler.post {
                        if (!isActivityAlive() || loadGen != activeLoadGeneration) return@post
                        tab.url = altResp.finalUrl
                        tab.title = altResp.title
                        tab.lastHtml = altResp.htmlBody
                        tab.lastRawText = altResp.htmlBody
                        tab.lastContentType = "text/html"
                        tab.lastDoc = parsedAlt
                        tab.lastResponse = null
                        tab.blockedCount = 0
                        refreshTabStrip()
                        if (tab.tabId == activeTabId) {
                            urlEdit.setText(altResp.finalUrl)
                            updateSecurityBadge(tab)
                            updateBookmarkStar(tab)
                            updateNavButtons(tab)
                            renderSurface.setReaderMode(tab.isReaderMode)
                            renderSurface.renderDocument(parsedAlt, altResp.finalUrl, tab.scrollY)
                            updateStatusStrip(tab)
                            setLoadingState(false, 100)
                        }
                        enforceRamBudget()
                    }
                    return@safeSubmit
                }

                val rewritten = app.rewriteEngine.rewrite(tab.url, classicWeb, defaultUa)
                val targetUrl = rewritten.url
                if (!effectiveUseTor && isTorOrOnionActive(targetUrl)) {
                    effectiveUseTor = true
                    val ep = requireTorEndpointOrThrow(fallbackProxyHost, fallbackProxyPort)
                    effProxyHost = ep.first
                    effProxyPort = ep.second
                }
                val effectiveUa = if (tab.isDesktopMode && rewritten.userAgent == defaultUa) {
                    TlsNetworkClient.DESKTOP_USER_AGENT
                } else {
                    rewritten.userAgent
                }
                if (rewritten.appliedRuleName != null && targetUrl != tab.url) {
                    appendRequestLog(
                        tab,
                        SecurityPolicy.extractHost(targetUrl),
                        targetUrl,
                        "REWRITE",
                        false,
                        rewritten.appliedRuleName
                    )
                }
                mainHandler.post {
                    if (loadGen == activeLoadGeneration && tab.tabId == activeTabId) {
                        progressView.setProgress(45)
                    }
                }

                val finalHtml: String
                val finalUrl: String
                var rawBodyText = ""
                var respContentType = "text/html"
                var httpResp: TlsNetworkClient.HttpResponse? = null

                if (tab.renderMode == 1 && relayUrl.isNotBlank()) {
                    val pkt = app.relayClient.fetchTranscodedPage(
                        relayServerUrl = relayUrl,
                        targetUrl = targetUrl,
                        acceptLanguage = acceptLang,
                        dnsMode = dnsMode,
                        useTorProxy = effectiveUseTor,
                        proxyHost = effProxyHost,
                        proxyPort = effProxyPort,
                        tlsPolicy = tlsPolicy,
                        httpsOnlyClearnet = httpsOnlyClearnet,
                        stripReferer = stripReferer,
                        allowDnsFallback = allowDnsFallback,
                        isolatedPoolTag = isolatedPoolTag
                    )
                    finalHtml = pkt.htmlContent
                    rawBodyText = pkt.htmlContent
                    finalUrl = pkt.finalUrl
                } else {
                    val host = SecurityPolicy.extractHost(targetUrl)
                    if (host.isNotEmpty()) tab.visitedHosts.add(host)
                    tab.visitedUrls.add(targetUrl)
                    val scopeHost = getCookieScopeHost(host, targetUrl)
                    val isEphemeralReq = isEphemeralPrivacyActive(tab)
                    val targetPath = try { java.net.URI(targetUrl).rawPath ?: "/" } catch (_: Throwable) { "/" }
                    val cookieStr = if (!isEphemeralReq) {
                        app.mainDb.getCookiesForHost(
                            host = host,
                            topSite = scopeHost,
                            isHttps = targetUrl.startsWith("https://", ignoreCase = true),
                            requestPath = targetPath
                        ).joinToString("; ") { "${it.name}=${it.value}" }
                    } else {
                        null
                    }
                    val customHeaders = app.mainDb.getMatchingHeadersForHost(host)
                    val customDnsMap = app.mainDb.getEnabledDnsOverrideMap()
                    val tofuEnabled = BrowserPreferences.isTofuPinningEnabled(this)
                    val spkiPins = if (tofuEnabled) app.mainDb.getAllTofuSpkiMap() else emptyMap()

                    val fetchResult = app.networkClient.executePageOrInspectDownload(
                        targetUrl,
                        TlsNetworkClient.RequestOptions(
                            method = "GET",
                            acceptLanguage = acceptLang,
                            userAgent = effectiveUa,
                            extraHeaders = customHeaders,
                            dnsMode = dnsMode,
                            useTorProxy = effectiveUseTor,
                            proxyHost = effProxyHost,
                            proxyPort = effProxyPort,
                            cookieHeader = cookieStr,
                            spkiPins = spkiPins,
                            customDnsMap = customDnsMap,
                            hstsManager = app.hstsManager,
                            hstsStrict = hstsStrict,
                            tlsPolicy = tlsPolicy,
                            httpsOnlyClearnet = httpsOnlyClearnet,
                            stripReferer = stripReferer,
                            allowDnsFallback = allowDnsFallback,
                            isolatedPoolTag = isolatedPoolTag,
                            onNetworkEvent = { reqUrl, reqHost, wasBlocked, status ->
                                appendRequestLog(tab, reqHost, reqUrl, "HTTP", wasBlocked, status)
                            },
                            onTorRequired = {
                                if (BrowserPreferences.isAutoOnionTorEnabled(this@BrowserActivity)) {
                                    TorDaemonManager.ensureTorReady(this@BrowserActivity, 90_000L)
                                } else {
                                    null
                                }
                            }
                        )
                    )
                    when (fetchResult) {
                        is TlsNetworkClient.FetchResult.DownloadReady -> {
                            mainHandler.post {
                                if (!isActivityAlive()) return@post
                                setLoadingState(false, 100)
                                // Restore previous page URL in the active tab so the user remains on the source page
                                if (tab.backStack.isNotEmpty()) {
                                    tab.url = tab.backStack.removeAt(tab.backStack.size - 1)
                                    tab.lastDoc = fallbackDocOnDownload
                                    urlEdit.setText(if (tab.url == "holoweb://home") "" else tab.url)
                                    updateSecurityBadge(tab)
                                    updateBookmarkStar(tab)
                                    updateNavButtons(tab)
                                    refreshTabStrip()
                                    if (fallbackDocOnDownload != null && tab.tabId == activeTabId) {
                                        renderSurface.renderDocument(fallbackDocOnDownload, tab.url, tab.scrollY)
                                    }
                                }
                                promptAndStartDownload(fetchResult)
                            }
                            return@safeSubmit
                        }
                        is TlsNetworkClient.FetchResult.PageResponse -> {
                            val resp = fetchResult.response
                            httpResp = resp
                            if (!isEphemeralPrivacyActive(tab)) {
                                harRecorder.recordResponse("GET", resp)
                            }
                            finalUrl = resp.finalUrl
                            val finalHost = SecurityPolicy.extractHost(finalUrl)
                            if (finalHost.isNotEmpty()) tab.visitedHosts.add(finalHost)
                            tab.visitedUrls.add(finalUrl)
                            if (tofuEnabled && resp.telemetry.isHttps && resp.telemetry.certificates.isNotEmpty() && finalHost.isNotEmpty()) {
                                val leaf = resp.telemetry.certificates.first()
                                app.mainDb.upsertTofuPin(finalHost, leaf.spkiSha256, leaf.certSha256, leaf.subject)
                            }
                            val charset = extractCharset(resp.contentType)
                            val rawHtml = String(resp.bodyBytes, charset)
                            rawBodyText = rawHtml
                            respContentType = resp.contentType
                            val onionLoc = resp.headers["onion-location"]?.firstOrNull()?.trim()
                            val onionBanner = if (!onionLoc.isNullOrEmpty() &&
                                !SecurityPolicy.isOnionUrl(finalUrl) &&
                                SecurityPolicy.isOnionUrl(onionLoc) &&
                                (onionLoc.startsWith("http://", true) || onionLoc.startsWith("https://", true))
                            ) {
                                "<div style=\"background-color:#1E1433;padding:8px;margin-bottom:8px;\">" +
                                    "<b>.onion:</b> <a href=\"${escapeHtml(onionLoc)}\">${escapeHtml(onionLoc)}</a></div>"
                            } else {
                                ""
                            }
                            finalHtml = if (resp.statusCode == 404 || resp.statusCode == 410 || resp.statusCode >= 500) {
                                val recoveryBanner = buildRecoveryBannerHtml(finalUrl, resp.statusCode)
                                if (rawHtml.isBlank()) {
                                    "<html><head><title>HTTP ${resp.statusCode}</title></head><body>" +
                                        "<h1>HTTP ${resp.statusCode}</h1><p>${escapeHtml(resp.statusLine)}</p>" +
                                        recoveryBanner +
                                        "<p><a href=\"${escapeHtml(finalUrl)}\">${escapeHtml(getString(R.string.retry_url_fmt, finalUrl))}</a></p></body></html>"
                                } else {
                                    recoveryBanner + rawHtml
                                }
                            } else if (resp.statusCode >= 400 && rawHtml.isBlank()) {
                                "<html><head><title>HTTP ${resp.statusCode}</title></head><body>" +
                                    "<h1>HTTP ${resp.statusCode}</h1><p>${escapeHtml(resp.statusLine)}</p>" +
                                    "<p><a href=\"${escapeHtml(finalUrl)}\">${escapeHtml(getString(R.string.retry_url_fmt, finalUrl))}</a></p></body></html>"
                            } else if (PrettyCodeFormatter.isStructuredApiResponse(finalUrl, resp.contentType, rawHtml)) {
                                val fmt = PrettyCodeFormatter.detectFormat(finalUrl, resp.contentType, rawHtml)
                                PrettyCodeFormatter.prettyHtmlPage(finalUrl, rawHtml, fmt)
                            } else if (MarkdownRenderer.isMarkdownUrlOrMime(finalUrl, resp.contentType)) {
                                MarkdownRenderer.markdownToHtml(finalUrl.substringAfterLast('/'), rawHtml, finalUrl)
                            } else if (MarkdownRenderer.isPlainTextUrlOrMime(finalUrl, resp.contentType)) {
                                MarkdownRenderer.plainTextToHtml(finalUrl.substringAfterLast('/'), rawHtml)
                            } else {
                                onionBanner + rawHtml
                            }

                            if (!isEphemeralPrivacyActive(tab) && finalHost.isNotEmpty()) {
                                val setCookies = resp.headers["set-cookie"] ?: emptyList()
                                app.mainDb.storeCookiesFromHeaders(
                                    finalHost,
                                    getCookieScopeHost(finalHost, finalUrl),
                                    setCookies
                                ) { sHost, ckHost, name ->
                                    StorageInspectorDialog.isCookieLocked(this@BrowserActivity, sHost, ckHost, name)
                                }
                            }
                        }
                    }
                }

                mainHandler.post {
                    if (loadGen == activeLoadGeneration && tab.tabId == activeTabId) {
                        progressView.setProgress(75)
                    }
                }
                var activeFinalUrl = finalUrl
                var activeFinalHtml = finalHtml
                var parsed = htmlParser.parse(activeFinalHtml, activeFinalUrl)

                val refreshUrl = parsed.metaRefreshUrl
                if (refreshUrl != null &&
                    !refreshUrl.contains("enablejs", ignoreCase = true) &&
                    refreshUrl != activeFinalUrl &&
                    parsed.plainText.length < 180 &&
                    tab.renderMode == 0 &&
                    SecurityPolicy.canNavigate(activeFinalUrl, refreshUrl)) {
                    try {
                        val refreshUseTor = effectiveUseTor || isTorOrOnionActive(refreshUrl)
                        if (refreshUseTor && !effectiveUseTor) {
                            val ep2 = TorDaemonManager.ensureTorReady(this, 90_000L)
                            if (ep2 != null) {
                                effProxyHost = ep2.first
                                effProxyPort = ep2.second
                            }
                        }
                        val refreshHost = SecurityPolicy.extractHost(refreshUrl)
                        val refreshScope = getCookieScopeHost(refreshHost, refreshUrl)
                        val isEphemeralRefresh = isEphemeralPrivacyActive(tab)
                        val refreshPath = try { java.net.URI(refreshUrl).rawPath ?: "/" } catch (_: Throwable) { "/" }
                        val refreshCookie = if (!isEphemeralRefresh && refreshHost.isNotEmpty()) {
                            app.mainDb.getCookiesForHost(
                                host = refreshHost,
                                topSite = refreshScope,
                                isHttps = refreshUrl.startsWith("https://", ignoreCase = true),
                                requestPath = refreshPath
                            )
                                .joinToString("; ") { "${it.name}=${it.value}" }
                                .ifEmpty { null }
                        } else {
                            null
                        }
                        val tofuEnabled2 = BrowserPreferences.isTofuPinningEnabled(this)
                        val res2 = app.networkClient.executePageOrInspectDownload(
                            refreshUrl,
                            TlsNetworkClient.RequestOptions(
                                method = "GET",
                                acceptLanguage = acceptLang,
                                userAgent = effectiveUa,
                                extraHeaders = app.mainDb.getMatchingHeadersForHost(refreshHost),
                                dnsMode = dnsMode,
                                useTorProxy = refreshUseTor,
                                proxyHost = effProxyHost,
                                proxyPort = effProxyPort,
                                cookieHeader = refreshCookie,
                                spkiPins = if (tofuEnabled2) app.mainDb.getAllTofuSpkiMap() else emptyMap(),
                                customDnsMap = app.mainDb.getEnabledDnsOverrideMap(),
                                hstsManager = app.hstsManager,
                                hstsStrict = hstsStrict,
                                tlsPolicy = tlsPolicy,
                                httpsOnlyClearnet = httpsOnlyClearnet,
                                stripReferer = stripReferer,
                                allowDnsFallback = allowDnsFallback,
                                isolatedPoolTag = isolatedPoolTag,
                                onNetworkEvent = { reqUrl, reqHost, wasBlocked, status ->
                                    appendRequestLog(tab, reqHost, reqUrl, "HTTP", wasBlocked, status)
                                },
                                onTorRequired = {
                                    if (BrowserPreferences.isAutoOnionTorEnabled(this@BrowserActivity)) {
                                        TorDaemonManager.ensureTorReady(this@BrowserActivity, 90_000L)
                                    } else {
                                        null
                                    }
                                }
                            )
                        )
                        if (res2 is TlsNetworkClient.FetchResult.PageResponse) {
                            httpResp = res2.response
                            if (!isEphemeralPrivacyActive(tab)) {
                                harRecorder.recordResponse("GET", res2.response)
                            }
                            activeFinalUrl = res2.response.finalUrl
                            val finalHost2 = SecurityPolicy.extractHost(activeFinalUrl)
                            if (finalHost2.isNotEmpty()) tab.visitedHosts.add(finalHost2)
                            tab.visitedUrls.add(activeFinalUrl)
                            if (tofuEnabled2 && res2.response.telemetry.isHttps && res2.response.telemetry.certificates.isNotEmpty() && finalHost2.isNotEmpty()) {
                                val leaf2 = res2.response.telemetry.certificates.first()
                                app.mainDb.upsertTofuPin(finalHost2, leaf2.spkiSha256, leaf2.certSha256, leaf2.subject)
                            }
                            val raw2 = String(res2.response.bodyBytes, extractCharset(res2.response.contentType))
                            rawBodyText = raw2
                            respContentType = res2.response.contentType
                            activeFinalHtml = when {
                                PrettyCodeFormatter.isStructuredApiResponse(activeFinalUrl, respContentType, raw2) -> {
                                    val fmt2 = PrettyCodeFormatter.detectFormat(activeFinalUrl, respContentType, raw2)
                                    PrettyCodeFormatter.prettyHtmlPage(activeFinalUrl, raw2, fmt2)
                                }
                                MarkdownRenderer.isMarkdownUrlOrMime(activeFinalUrl, respContentType) -> {
                                    MarkdownRenderer.markdownToHtml(activeFinalUrl.substringAfterLast('/'), raw2, activeFinalUrl)
                                }
                                MarkdownRenderer.isPlainTextUrlOrMime(activeFinalUrl, respContentType) -> {
                                    MarkdownRenderer.plainTextToHtml(activeFinalUrl.substringAfterLast('/'), raw2)
                                }
                                else -> raw2
                            }
                            parsed = htmlParser.parse(activeFinalHtml, activeFinalUrl)
                            if (!isEphemeralPrivacyActive(tab) && finalHost2.isNotEmpty()) {
                                val setCookies2 = res2.response.headers["set-cookie"] ?: emptyList()
                                app.mainDb.storeCookiesFromHeaders(finalHost2, getCookieScopeHost(finalHost2, activeFinalUrl), setCookies2) { sHost, ckHost, name ->
                                    StorageInspectorDialog.isCookieLocked(this@BrowserActivity, sHost, ckHost, name)
                                }
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }

                val activeFinalHost = SecurityPolicy.extractHost(activeFinalUrl)
                val customCssSelectors = if (activeFinalHost.isNotEmpty()) {
                    app.mainDb.getMatchingCssBlockRules(activeFinalHost)
                } else {
                    emptyList()
                }
                if (customCssSelectors.isNotEmpty()) {
                    val customBlockCss = customCssSelectors.joinToString("\n") { "$it { display: none !important; }" }
                    parsed = parsed.copy(stylesCss = parsed.stylesCss + "\n" + customBlockCss)
                }

                var blocked = 0
                for (h in parsed.externalHosts) {
                    val isBlocked = app.adBlocker.isBlocked(h)
                    if (isBlocked) blocked++
                    appendRequestLog(
                        tab,
                        h,
                        "https://$h/",
                        "3P",
                        isBlocked,
                        if (isBlocked) "Blocked by Radix Shield" else "External host reference"
                    )
                }

                val userscripts = app.mainDb.getUserscripts()
                val pageScriptsToRun = if (jsEnabled) parsed.scripts else emptyList()
                val fpProfile = FingerprintShield.getOrCreateSessionProfile(fpMode)
                tab.detectedStreams.clear()
                val isEphemeralJs = isEphemeralPrivacyActive(tab)
                if (jsEnabled && tab.renderMode == 0 && (pageScriptsToRun.isNotEmpty() || userscripts.any { it.enabled })) {
                    val report = jsEngine.executeAll(
                        originUrl = activeFinalUrl,
                        root = parsed.root,
                        pageScripts = pageScriptsToRun,
                        userscripts = userscripts,
                        timeoutMs = 500L,
                        fingerprintProfile = fpProfile,
                        isEphemeral = isEphemeralJs
                    )
                    if (report.detectedStreams.isNotEmpty()) {
                        tab.detectedStreams.addAll(report.detectedStreams)
                    }
                    if (report.injectedCss.isNotEmpty()) {
                        parsed = parsed.copy(stylesCss = parsed.stylesCss + "\n" + report.injectedCss.joinToString("\n"))
                    }
                    if (report.userscriptsMatched > 0) {
                        appendRequestLog(
                            tab,
                            activeFinalHost,
                            activeFinalUrl,
                            "SCRIPT",
                            false,
                            "Userscripts matched: ${report.userscriptsMatched} (${report.mutationsApplied} mutations)"
                        )
                    }
                    if (report.fingerprintProbesSpoofed > 0) {
                        appendRequestLog(
                            tab,
                            activeFinalHost,
                            activeFinalUrl,
                            "FP",
                            false,
                            "Masked ${report.fingerprintProbesSpoofed} probe(s): ${report.spoofedApiDetails.take(3).joinToString("; ")}"
                        )
                    }
                }

                var autoReaderTriggered = false
                if (autoReaderHeavy &&
                    !tab.isReaderMode &&
                    !activeFinalUrl.startsWith("holoweb://") &&
                    (activeFinalHtml.length > 512 * 1024 || (jsEnabled && parsed.scripts.size >= 10)) &&
                    parsed.plainText.length >= 120) {
                    tab.isReaderMode = true
                    autoReaderTriggered = true
                }

                val techReport = TechStackFingerprinter.analyze(activeFinalUrl, httpResp, activeFinalHtml, parsed)
                val sriReport = IntegrityAuditAnalyzer.analyze(activeFinalUrl, parsed)
                for (mixed in sriReport.activeMixedContent) {
                    appendRequestLog(tab, SecurityPolicy.extractHost(mixed.url), mixed.url, "MIXED", false, "Active HTTP on HTTPS (${mixed.tag})")
                }
                for (missingSri in sriReport.missingSriResources.take(10)) {
                    appendRequestLog(tab, SecurityPolicy.extractHost(missingSri.url), missingSri.url, "SRI", false, "Missing integrity attribute (${missingSri.tag})")
                }

                val title = parsed.title.ifEmpty { activeFinalHost.ifEmpty { activeFinalUrl } }
                if (!isEphemeralPrivacyActive(tab)) {
                    app.mainDb.recordVisit(title, activeFinalUrl)
                }

                mainHandler.post {
                    if (!isActivityAlive() || loadGen != activeLoadGeneration) return@post
                    tab.url = activeFinalUrl
                    tab.title = title
                    tab.lastHtml = activeFinalHtml
                    tab.lastRawText = rawBodyText.ifEmpty { activeFinalHtml }
                    tab.lastContentType = respContentType
                    tab.lastDoc = parsed
                    tab.lastResponse = httpResp
                    tab.techStack = techReport
                    tab.integrityAudit = sriReport
                    tab.blockedCount = blocked
                    refreshTabStrip()
                    if (tab.tabId == activeTabId) {
                        urlEdit.setText(activeFinalUrl)
                        updateSecurityBadge(tab)
                        updateBookmarkStar(tab)
                        updateNavButtons(tab)
                        renderSurface.setReaderMode(tab.isReaderMode)
                        renderSurface.renderDocument(parsed, activeFinalUrl, tab.scrollY)
                        updateStatusStrip(tab)
                        syncNotePanelForTab(tab)
                        setLoadingState(false, 100)
                        if (autoReaderTriggered) {
                            Toast.makeText(this, R.string.heavy_page_reader_hint, Toast.LENGTH_SHORT).show()
                        }
                    }
                    enforceRamBudget()
                }
            } catch (tofuEx: TlsNetworkClient.TofuPinMismatchException) {
                if (!isEphemeralPrivacyActive(tab)) {
                    harRecorder.recordFailure("GET", tab.url, "TOFU Pin Mismatch for ${tofuEx.host}")
                }
                appendRequestLog(tab, tofuEx.host, tab.url, "TLS", true, "TOFU MITM Pin Mismatch!")
                mainHandler.post {
                    if (!isActivityAlive() || loadGen != activeLoadGeneration) return@post
                    val alertHtml = "<html><body><h1>TLS Certificate Pin Mismatch (TOFU Warning)</h1>" +
                        "<p>Host <b>${escapeHtml(tofuEx.host)}</b> presented a different public key than previously pinned.</p>" +
                        "<p>Expected SPKI SHA-256: <code>${escapeHtml(tofuEx.expectedSpkiSha256)}</code></p>" +
                        "<p>Actual SPKI SHA-256: <code>${escapeHtml(tofuEx.actualSpkiSha256)}</code></p>" +
                        "<p><a href=\"holoweb://pins?nonce=$internalActionToken\">Inspect TOFU Pins</a> · <a href=\"holoweb://home\">Home</a></p></body></html>"
                    val doc = htmlParser.parse(alertHtml, tab.url)
                    tab.lastDoc = doc
                    if (tab.tabId == activeTabId) {
                        renderSurface.renderDocument(doc, tab.url, 0)
                        updateStatusStrip(tab)
                        setLoadingState(false, 100)
                        showTofuMismatchDialog(tab, tofuEx)
                    }
                }
            } catch (blockedEx: TlsNetworkClient.BlockedDomainException) {
                if (!isEphemeralPrivacyActive(tab)) {
                    harRecorder.recordFailure("GET", tab.url, "Radix Shield sinkhole", blocked = true)
                }
                appendRequestLog(tab, blockedEx.host, tab.url, "DOC", true, "Radix Shield sinkhole")
                mainHandler.post {
                    if (!isActivityAlive() || loadGen != activeLoadGeneration) return@post
                    tab.blockedCount++
                    val blockedHtml = "<html><body><h1>Blocked by HoloWeb Radix Shield</h1>" +
                        "<p>Domain <b>${blockedEx.host}</b> was sinkholed (0.0.0.0) before DNS/TCP.</p></body></html>"
                    val doc = htmlParser.parse(blockedHtml, tab.url)
                    tab.lastDoc = doc
                    if (tab.tabId == activeTabId) {
                        renderSurface.renderDocument(doc, tab.url, 0)
                        updateStatusStrip(tab)
                        setLoadingState(false, 100)
                    }
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: Throwable) {
                if (Thread.currentThread().isInterrupted || loadGen != activeLoadGeneration) {
                    return@safeSubmit
                }
                if (e is java.io.InterruptedIOException && e !is java.net.SocketTimeoutException) {
                    return@safeSubmit
                }
                val torBootEx = findCause(e, TorDaemonManager.TorBootstrapException::class.java)
                val socksTargetEx = findCause(e, Socks5SocketFactory.Socks5TargetException::class.java)
                val socksEx = findCause(e, Socks5SocketFactory.Socks5ProxyException::class.java)
                val isSocksConnectError = torBootEx == null && socksTargetEx == null && (socksEx != null || (
                    effectiveUseTor && (
                        (e.message?.contains(effProxyHost) == true && e.message?.contains(effProxyPort.toString()) == true) ||
                            e.message?.contains("SOCKS5 proxy unreachable", ignoreCase = true) == true
                        )
                    ))
                if (!isEphemeralPrivacyActive(tab)) {
                    harRecorder.recordFailure("GET", tab.url, e.message ?: e.javaClass.simpleName)
                }
                mainHandler.post {
                    if (!isActivityAlive() || loadGen != activeLoadGeneration) return@post
                    val recoveryBanner = buildRecoveryBannerHtml(tab.url, 0)
                    val encodedTarget = try { URLEncoder.encode(tab.url, "UTF-8") } catch (_: Throwable) { tab.url }
                    val errHtml = if (torBootEx != null) {
                        val stMsg = escapeHtml(torBootEx.message ?: "Tor bootstrap timed out")
                        "<html><body><h2>${escapeHtml(getString(R.string.tor_bootstrap_failed_title))}</h2>" +
                            "<p>$stMsg</p>" +
                            "<p><a href=\"${escapeHtml(tab.url)}\"><b>${escapeHtml(getString(R.string.retry_url_fmt, tab.url))}</b></a></p>" +
                            "<p><a href=\"holoweb://bridges?nonce=$internalActionToken\">${escapeHtml(getString(R.string.tor_bridges_title))}</a></p>" +
                            "<p><a href=\"holoweb://switch-tor-external?nonce=$internalActionToken\">${escapeHtml(getString(R.string.tor_switch_external))}</a></p>" +
                            recoveryBanner +
                            "</body></html>"
                    } else if (socksTargetEx != null) {
                        val circuitLink = if (TorDaemonManager.resolveEffectiveMode(this@BrowserActivity) == TorDaemonManager.MODE_BUILT_IN) {
                            "<p><a href=\"holoweb://new-tor-circuit?nonce=$internalActionToken&amp;url=$encodedTarget\"><b>${escapeHtml(getString(R.string.tor_new_circuit))}</b></a></p>"
                        } else ""
                        "<html><body><h2>${escapeHtml(getString(R.string.connection_error_title))}</h2>" +
                            "<p>${escapeHtml(socksTargetEx.message ?: "Onion / Tor target unreachable")}</p>" +
                            circuitLink +
                            recoveryBanner +
                            "<p><a href=\"${escapeHtml(tab.url)}\">${escapeHtml(getString(R.string.retry_url_fmt, tab.url))}</a></p></body></html>"
                    } else if (isSocksConnectError) {
                        val endpoint = socksEx?.let { "${it.proxyHost}:${it.proxyPort}" } ?: "$effProxyHost:$effProxyPort"
                        val switchExternal = if (TorDaemonManager.resolveEffectiveMode(this@BrowserActivity) == TorDaemonManager.MODE_BUILT_IN) {
                            "<p><a href=\"holoweb://switch-tor-external?nonce=$internalActionToken\">${escapeHtml(getString(R.string.tor_switch_external))}</a></p>"
                        } else {
                            "<p><a href=\"holoweb://socks-config?nonce=$internalActionToken\">${escapeHtml(getString(R.string.socks_proxy_config))} (${escapeHtml(endpoint)})</a></p>"
                        }
                        "<html><body><h2>${escapeHtml(getString(R.string.socks_error_title))}</h2>" +
                            "<p>${escapeHtml(getString(R.string.socks_error_msg_fmt, endpoint))}</p>" +
                            "<p><a href=\"holoweb://disable-tor-reload?nonce=$internalActionToken&amp;url=$encodedTarget\"><b>${escapeHtml(getString(R.string.disable_tor_and_reload))}</b></a></p>" +
                            switchExternal +
                            "<p><small><code>${escapeHtml(e.message ?: e.javaClass.simpleName)}</code></small></p>" +
                            recoveryBanner +
                            "<p><a href=\"${escapeHtml(tab.url)}\">${escapeHtml(getString(R.string.retry_url_fmt, tab.url))}</a></p></body></html>"
                    } else {
                        "<html><body><h2>${escapeHtml(getString(R.string.connection_error_title))}</h2>" +
                            "<p>${escapeHtml(e.message ?: e.javaClass.simpleName)}</p>" +
                            recoveryBanner +
                            "<p><a href=\"${escapeHtml(tab.url)}\">${escapeHtml(getString(R.string.retry_url_fmt, tab.url))}</a></p></body></html>"
                    }
                    val doc = htmlParser.parse(errHtml, tab.url)
                    tab.lastDoc = doc
                    if (tab.tabId == activeTabId) {
                        renderSurface.renderDocument(doc, tab.url, 0)
                        setLoadingState(false, 100)
                    }
                }
            }
        }
    }

    private fun promptAndStartDownload(dl: TlsNetworkClient.FetchResult.DownloadReady) {
        if (!isActivityAlive()) return
        val sizeText = if (dl.contentLength > 0L) DownloadsDialog.formatBytes(dl.contentLength) else "?"
        val host = SecurityPolicy.extractHost(dl.finalUrl).ifEmpty { dl.finalUrl }
        val msg = "${dl.suggestedFilename}\n$sizeText · $host"
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.download_prompt_title)
            .setMessage(msg)
            .setPositiveButton(R.string.download_action) { _, _ ->
                startDownload(
                    url = dl.finalUrl,
                    filename = dl.suggestedFilename,
                    mimeType = dl.contentType.substringBefore(';').trim(),
                    expectedBytes = dl.contentLength
                )
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun startDownload(url: String, filename: String, mimeType: String, expectedBytes: Long) {
        val dlId = app.mainDb.insertDownload(url, filename, mimeType, expectedBytes, HoloDatabaseHelper.DL_RUNNING)
        cancelledDownloads.remove(dlId)
        pausedDownloads.remove(dlId)
        Toast.makeText(this, getString(R.string.download_started_fmt, filename), Toast.LENGTH_SHORT).show()
        runResumableDownloadTask(
            dlId = dlId,
            url = url,
            filename = filename,
            mimeType = mimeType,
            existingPartPath = null,
            expectedBytes = expectedBytes,
            isResume = false
        )
    }

    private fun resumeDownload(entry: HoloDatabaseHelper.DownloadEntry) {
        cancelledDownloads.remove(entry.id)
        pausedDownloads.remove(entry.id)
        app.mainDb.resumeDownloadRunning(entry.id)
        Toast.makeText(this, getString(R.string.download_started_fmt, entry.filename), Toast.LENGTH_SHORT).show()
        runResumableDownloadTask(
            dlId = entry.id,
            url = entry.url,
            filename = entry.filename,
            mimeType = entry.mimeType,
            existingPartPath = entry.filePath,
            expectedBytes = entry.totalBytes,
            isResume = true
        )
    }

    private fun runResumableDownloadTask(
        dlId: Long,
        url: String,
        filename: String,
        mimeType: String,
        existingPartPath: String?,
        expectedBytes: Long,
        isResume: Boolean
    ) {
        val acceptLang = LocaleManager.buildAcceptLanguageHeader(langTag)
        val dnsMode = BrowserPreferences.getDnsMode(this)
        val useTor = isTorOrOnionActive(url)
        val fallbackProxyHost = BrowserPreferences.getSocksProxyHost(this)
        val fallbackProxyPort = BrowserPreferences.getSocksProxyPort(this)
        val tlsPolicy = TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(this))
        val maxBytesPerSec = BrowserPreferences.getDownloadSpeedLimitKbps(this) * 1024
        val dwMode = BrowserPreferences.isDarkWebModeEnabled(this)
        val secMode = BrowserPreferences.isSecurityEnhancementEnabled(this)
        val hstsStrict = BrowserPreferences.isHstsStrictEnabled(this)
        val spkiPins = if (BrowserPreferences.isTofuPinningEnabled(this)) app.mainDb.getAllTofuSpkiMap() else emptyMap()
        val curTab = activeTab()
        val poolTag = when {
            dwMode -> "dw"
            secMode -> "sec"
            curTab.isIncognito || curTab.isBurner -> "incog"
            else -> ""
        }

        safeSubmit(downloadPool) {
            var target: DownloadStorage.ResumableTarget? = null
            try {
                var effProxyHost = fallbackProxyHost
                var effProxyPort = fallbackProxyPort
                if (useTor) {
                    val ep = requireTorEndpointOrThrow(fallbackProxyHost, fallbackProxyPort)
                    effProxyHost = ep.first
                    effProxyPort = ep.second
                }
                target = DownloadStorage.openResumableTarget(this, existingPartPath, filename, mimeType, isResume)
                try { target.outputStream.close() } catch (_: Throwable) {}
                app.mainDb.updateDownloadPartPath(dlId, target.partFile.absolutePath)

                var lastUiUpdateMs = 0L
                val result = app.networkClient.streamResumableDownload(
                    urlStr = url,
                    options = TlsNetworkClient.RequestOptions(
                        method = "GET",
                        acceptLanguage = acceptLang,
                        userAgent = resolveEffectiveDefaultUa(),
                        dnsMode = dnsMode,
                        useTorProxy = useTor,
                        proxyHost = effProxyHost,
                        proxyPort = effProxyPort,
                        spkiPins = spkiPins,
                        customDnsMap = app.mainDb.getEnabledDnsOverrideMap(),
                        hstsManager = app.hstsManager,
                        hstsStrict = hstsStrict,
                        tlsPolicy = tlsPolicy,
                        httpsOnlyClearnet = secMode,
                        stripReferer = secMode || dwMode,
                        allowDnsFallback = !(secMode || dwMode),
                        isolatedPoolTag = poolTag,
                        timeoutMs = if (useTor || SecurityPolicy.isOnionUrl(url)) 75_000 else 30_000,
                        onTorRequired = {
                            if (BrowserPreferences.isAutoOnionTorEnabled(this@BrowserActivity)) {
                                TorDaemonManager.ensureTorReady(this@BrowserActivity, 90_000L)
                            } else {
                                null
                            }
                        }
                    ),
                    partFile = target.partFile,
                    startOffsetBytes = target.existingBytes,
                    maxBytesPerSec = maxBytesPerSec,
                    isCancelled = { cancelledDownloads.contains(dlId) || pausedDownloads.contains(dlId) },
                    onProgress = { bytesRead, totalBytes ->
                        val now = System.currentTimeMillis()
                        if (now - lastUiUpdateMs >= 400L) {
                            lastUiUpdateMs = now
                            app.mainDb.updateDownloadProgress(dlId, bytesRead, totalBytes)
                            val pctText = if (totalBytes > 0L) {
                                "${((bytesRead * 100L) / totalBytes).coerceIn(0L, 100L)}%"
                            } else {
                                DownloadsDialog.formatBytes(bytesRead)
                            }
                            mainHandler.post {
                                if (isActivityAlive()) {
                                    statusStrip.text = "${getString(R.string.downloads)}: ${target.resolvedFilename} ($pctText)"
                                }
                            }
                        }
                    }
                )

                if (pausedDownloads.contains(dlId)) {
                    val partialLen = if (target.partFile.exists()) target.partFile.length() else result.bytesWritten
                    app.mainDb.pauseDownload(dlId, partialLen, expectedBytes, target.partFile.absolutePath)
                    mainHandler.post {
                        if (isActivityAlive()) {
                            updateStatusStrip(activeTab())
                            Toast.makeText(this, R.string.download_paused, Toast.LENGTH_SHORT).show()
                        }
                    }
                    return@safeSubmit
                }

                if (cancelledDownloads.contains(dlId)) {
                    try { target.partFile.delete() } catch (_: Throwable) {}
                    app.mainDb.failDownload(dlId, HoloDatabaseHelper.DL_CANCELLED, "")
                    return@safeSubmit
                }

                val finalized = DownloadStorage.finalizeResumableTarget(this, target)
                app.mainDb.completeDownload(dlId, finalized.contentUri, finalized.filePath, result.bytesWritten)

                mainHandler.post {
                    if (!isActivityAlive()) return@post
                    updateStatusStrip(activeTab())
                    Toast.makeText(
                        this,
                        getString(R.string.download_complete_fmt, finalized.resolvedFilename),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (_: InterruptedException) {
                val partFile = target?.partFile
                if (pausedDownloads.contains(dlId) && partFile != null) {
                    val partialLen = if (partFile.exists()) partFile.length() else 0L
                    app.mainDb.pauseDownload(dlId, partialLen, expectedBytes, partFile.absolutePath)
                    mainHandler.post {
                        if (isActivityAlive()) updateStatusStrip(activeTab())
                    }
                } else {
                    try { partFile?.delete() } catch (_: Throwable) {}
                    app.mainDb.failDownload(dlId, HoloDatabaseHelper.DL_CANCELLED, "")
                    mainHandler.post {
                        if (isActivityAlive()) updateStatusStrip(activeTab())
                    }
                }
            } catch (e: Throwable) {
                val partFile = target?.partFile
                val partialLen = if (partFile != null && partFile.exists()) partFile.length() else 0L
                if (partialLen > 0L && partFile != null) {
                    app.mainDb.updateDownloadProgress(dlId, partialLen, expectedBytes)
                    app.mainDb.updateDownloadPartPath(dlId, partFile.absolutePath)
                } else {
                    try { partFile?.delete() } catch (_: Throwable) {}
                }
                val errMsg = e.message ?: e.javaClass.simpleName
                app.mainDb.failDownload(dlId, HoloDatabaseHelper.DL_FAILED, errMsg)
                mainHandler.post {
                    if (!isActivityAlive()) return@post
                    updateStatusStrip(activeTab())
                    Toast.makeText(
                        this,
                        getString(R.string.download_failed_fmt, filename),
                        Toast.LENGTH_LONG
                    ).show()
                }
            } finally {
                cancelledDownloads.remove(dlId)
                pausedDownloads.remove(dlId)
            }
        }
    }

    private fun openDownloadsDialog() {
        DownloadsDialog.show(
            context = this,
            db = app.mainDb,
            darkTheme = darkTheme,
            langTag = langTag,
            actions = object : DownloadsDialog.Actions {
                override fun onPauseDownload(downloadId: Long) {
                    pausedDownloads.add(downloadId)
                }

                override fun onResumeDownload(entry: HoloDatabaseHelper.DownloadEntry) {
                    resumeDownload(entry)
                }

                override fun onSpeedLimitChanged(kbps: Int) {
                    updateStatusStrip(activeTab())
                }

                override fun onCancelDownload(downloadId: Long) {
                    cancelledDownloads.add(downloadId)
                    app.mainDb.failDownload(downloadId, HoloDatabaseHelper.DL_CANCELLED, "")
                }

                override fun onRetryDownload(entry: HoloDatabaseHelper.DownloadEntry) {
                    app.mainDb.deleteDownload(entry.id)
                    startDownload(entry.url, entry.filename, entry.mimeType, entry.totalBytes)
                }

                override fun onCopyUrl(url: String) {
                    copyToClipboard(url)
                }
            }
        )
    }

    @Suppress("DEPRECATION")
    private fun copyToClipboard(text: String) {
        if (Build.VERSION.SDK_INT >= 11) {
            val cm = getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("URL", text))
        } else {
            val cm = getSystemService(CLIPBOARD_SERVICE) as? android.text.ClipboardManager
            cm?.text = text
        }
        Toast.makeText(this, R.string.url_copied, Toast.LENGTH_SHORT).show()
    }

    private fun shareCurrentUrl() {
        val tab = activeTab()
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, tab.title)
            putExtra(Intent.EXTRA_TEXT, tab.url)
        }
        try {
            startActivity(Intent.createChooser(sendIntent, getString(R.string.share_url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.share_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun fetchImageAsync(imageUrl: String) {
        val tab = activeTab()
        if (!SecurityPolicy.canNavigate(tab.url, imageUrl)) return
        val dnsMode = BrowserPreferences.getDnsMode(this)
        val useTor = isTorOrOnionActive(imageUrl) || isTorOrOnionActive(tab.url)
        val preferRgb565 = app.deviceProfile.preferRgb565
        val tlsPolicy = TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(this))
        val tofuEnabled = BrowserPreferences.isTofuPinningEnabled(this)
        val cachedCustomDns = app.mainDb.getEnabledDnsOverrideMap()
        val cachedSpkiPins = if (tofuEnabled) app.mainDb.getAllTofuSpkiMap() else emptyMap()
        val dwMode = BrowserPreferences.isDarkWebModeEnabled(this)
        val secMode = BrowserPreferences.isSecurityEnhancementEnabled(this)
        val hstsStrict = BrowserPreferences.isHstsStrictEnabled(this)
        val poolTag = when {
            dwMode -> "dw"
            secMode -> "sec"
            tab.isIncognito || tab.isBurner -> "incog"
            else -> ""
        }

        safeSubmit(imgPool) {
            try {
                val ep = if (useTor) {
                    TorDaemonManager.ensureTorReady(this, 90_000L) ?: return@safeSubmit
                } else {
                    TorDaemonManager.getEffectiveSocksEndpoint(this)
                }
                val imgHost = SecurityPolicy.extractHost(imageUrl)
                val resp = app.networkClient.execute(
                    imageUrl,
                    TlsNetworkClient.RequestOptions(
                        dnsMode = dnsMode,
                        useTorProxy = useTor,
                        proxyHost = ep.first,
                        proxyPort = ep.second,
                        extraHeaders = app.mainDb.getMatchingHeadersForHost(imgHost),
                        customDnsMap = cachedCustomDns,
                        spkiPins = cachedSpkiPins,
                        hstsManager = app.hstsManager,
                        hstsStrict = hstsStrict,
                        timeoutMs = if (useTor || SecurityPolicy.isOnionUrl(imageUrl)) 75_000 else 8000,
                        tlsPolicy = tlsPolicy,
                        httpsOnlyClearnet = secMode,
                        stripReferer = secMode || dwMode,
                        allowDnsFallback = !(secMode || dwMode),
                        isolatedPoolTag = poolTag,
                        onNetworkEvent = { reqUrl, reqHost, wasBlocked, status ->
                            appendRequestLog(tab, reqHost, reqUrl, "IMG", wasBlocked, status)
                        },
                        onTorRequired = {
                            if (BrowserPreferences.isAutoOnionTorEnabled(this@BrowserActivity)) {
                                TorDaemonManager.ensureTorReady(this@BrowserActivity, 90_000L)
                            } else {
                                null
                            }
                        }
                    )
                )
                if (!isEphemeralPrivacyActive(tab)) {
                    harRecorder.recordResponse("GET", resp)
                }
                if (resp.statusCode in 200..299 && resp.bodyBytes.isNotEmpty()) {
                    renderSurface.putDecodedImage(imageUrl, resp.bodyBytes, preferRgb565)
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun promptFormInput(actionUrl: String, fieldName: String, placeholder: String) {
        val tab = activeTab()
        val draftKey = "$actionUrl::$fieldName"
        val dp = resources.displayMetrics.density
        val input = EditText(this).apply {
            hint = placeholder
            setText(tab.formDrafts[draftKey] ?: "")
            setSingleLine(true)
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    tab.formDrafts[draftKey] = s?.toString() ?: ""
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(placeholder)
            .setView(input)
            .setPositiveButton(R.string.go) { _, _ ->
                tab.formDrafts.remove(draftKey)
                val cleanAction = actionUrl.substringBefore('#')
                val encoded = java.net.URLEncoder.encode(input.text.toString(), "UTF-8")
                val sep = if (cleanAction.contains('?')) '&' else '?'
                navigateToUrl("$cleanAction$sep$fieldName=$encoded")
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun setLoadingState(loading: Boolean, progress: Int) {
        isLoading = loading
        progressView.setProgress(progress)
        reloadStopDrawable.setLoading(loading)
        goReloadBtn.contentDescription = getString(if (loading) R.string.stop else R.string.reload)
    }

    private fun updateSecurityBadge(tab: TabState) {
        if (HomographDetector.inspectUrl(tab.url).isSuspicious) {
            lockBadgeDrawable.setLevel(HoloLockBadgeDrawable.SecurityLevel.DANGER)
            return
        }
        when {
            tab.url.startsWith("https://", true) || tab.url.startsWith("gemini://", true) -> {
                val hasActiveMixed = tab.integrityAudit?.activeMixedContent?.isNotEmpty() == true
                lockBadgeDrawable.setLevel(
                    if (hasActiveMixed) HoloLockBadgeDrawable.SecurityLevel.WARNING
                    else HoloLockBadgeDrawable.SecurityLevel.SECURE
                )
            }
            tab.url.startsWith("http://", true) -> {
                lockBadgeDrawable.setLevel(HoloLockBadgeDrawable.SecurityLevel.WARNING)
            }
            else -> {
                lockBadgeDrawable.setLevel(HoloLockBadgeDrawable.SecurityLevel.NEUTRAL)
            }
        }
    }

    private fun updateBookmarkStar(tab: TabState) {
        if (!::bookmarkStarDrawable.isInitialized) return
        val canBookmark = !tab.url.startsWith("holoweb://") && !tab.url.startsWith("about:") && tab.url.isNotBlank()
        bookmarkStarDrawable.setStarred(canBookmark && app.mainDb.isBookmarked(tab.url))
    }

    private fun toggleCurrentBookmark() {
        val tab = activeTab()
        if (tab.url.startsWith("holoweb://") || tab.url.startsWith("about:") || tab.url.isBlank()) {
            BookmarksHistoryDialog.showBookmarks(
                context = this,
                db = app.mainDb,
                onOpenInNewTab = { openNewTab(it, incognito = false) },
                onBookmarksChanged = { updateBookmarkStar(activeTab()) },
                onOpenUrl = { navigateToUrl(it) }
            )
            return
        }
        if (app.mainDb.isBookmarked(tab.url)) {
            app.mainDb.deleteBookmarkByUrl(tab.url)
            Toast.makeText(this, R.string.bookmark_removed, Toast.LENGTH_SHORT).show()
        } else {
            val added = app.mainDb.addBookmark(tab.title, tab.url)
            Toast.makeText(this, if (added) R.string.bookmark_added else R.string.bookmark_invalid_url, Toast.LENGTH_SHORT).show()
        }
        updateBookmarkStar(tab)
    }

    private fun updateStatusStrip(tab: TabState) {
        val useTor = isTorOrOnionActive(tab.url)
        val torStatus = TorDaemonManager.getStatus(this)
        val torBootstrapping = (useTor || torStatus.isRunning) &&
            torStatus.mode == TorDaemonManager.MODE_BUILT_IN &&
            !torStatus.isBootstrapped &&
            torStatus.isRunning
        val jsEnabled = BrowserPreferences.isJsSandboxEnabled(this)
        val profile = BrowserPreferences.getActiveProfile(this)
        onionDrawable?.setActive(useTor)
        readerDrawable?.setActive(tab.isReaderMode)
        rssBtn?.visibility = if (tab.lastDoc?.discoveredFeeds?.isNotEmpty() == true) View.VISIBLE else View.GONE
        if (::profileChip.isInitialized) {
            profileChip.text = when (profile) {
                BrowserPreferences.WorkspaceProfile.TOR_ISOLATED -> "TOR"
                BrowserPreferences.WorkspaceProfile.RETRO -> "RETRO"
                BrowserPreferences.WorkspaceProfile.DAILY -> "DAILY"
            }
            profileChip.setTextColor(
                when (profile) {
                    BrowserPreferences.WorkspaceProfile.TOR_ISOLATED -> HoloColors.HOLO_PURPLE
                    BrowserPreferences.WorkspaceProfile.RETRO -> HoloColors.HOLO_ORANGE
                    BrowserPreferences.WorkspaceProfile.DAILY -> HoloColors.HOLO_BLUE
                }
            )
        }
        if (::darkWebChip.isInitialized) {
            val dwActive = BrowserPreferences.isDarkWebModeEnabled(this)
            darkWebChip.text = getString(R.string.dw_chip_label)
            darkWebChip.setTextColor(if (dwActive) 0xFFBB66EE.toInt() else HoloColors.textSecondary(darkTheme))
        }
        if (::secChip.isInitialized) {
            val secActive = BrowserPreferences.isSecurityEnhancementEnabled(this)
            secChip.text = getString(R.string.sec_chip_label)
            secChip.setTextColor(if (secActive) HoloColors.HOLO_GREEN else HoloColors.textSecondary(darkTheme))
        }
        applyPrivacyWindowFlags()
        if (::urlEdit.isInitialized) applyPrivateInputFlags(urlEdit, isUriField = true)
        if (::findEdit.isInitialized) applyPrivateInputFlags(findEdit, isUriField = false)
        if (::onionChip.isInitialized) {
            onionChip.text = when {
                torBootstrapping -> getString(R.string.tor_bootstrapping_chip_fmt, torStatus.bootstrapPercent)
                useTor -> "${getString(R.string.onion_chip_label)}:ON"
                else -> getString(R.string.onion_chip_label)
            }
            onionChip.setTextColor(
                when {
                    torBootstrapping -> HoloColors.HOLO_ORANGE
                    useTor -> 0xFFAA66CC.toInt()
                    else -> HoloColors.textSecondary(darkTheme)
                }
            )
        }
        if (::readerChip.isInitialized) {
            readerChip.setTextColor(if (tab.isReaderMode) HoloColors.HOLO_BLUE else HoloColors.textSecondary(darkTheme))
        }
        if (::jsChip.isInitialized) {
            jsChip.text = getString(if (jsEnabled) R.string.js_chip_on else R.string.js_chip_off)
            jsChip.setTextColor(if (jsEnabled) HoloColors.HOLO_BLUE else HoloColors.HOLO_ORANGE)
        }
        if (::trackerChip.isInitialized) {
            trackerChip.text = "Log:${tab.requestLog.size}"
            trackerChip.setTextColor(if (tab.blockedCount > 0) HoloColors.HOLO_GREEN else HoloColors.textSecondary(darkTheme))
        }
        val mode = if (tab.renderMode == 1) "HoloRelay" else if (tab.isDesktopMode) "Desktop" else "Native"
        val tls = tab.lastResponse?.telemetry?.protocolVersion ?: when {
            tab.url.startsWith("gemini://", true) -> "Gemini"
            tab.url.startsWith("gopher://", true) -> "Gopher"
            tab.url.startsWith("finger://", true) -> "Finger"
            else -> "Local"
        }
        val blockedText = getString(R.string.blocked_trackers_fmt, tab.blockedCount)
        val dns = BrowserPreferences.getDnsMode(this).name
        val zoomPct = (BrowserPreferences.getTextZoom(this) * 100f).toInt()
        val zoomPart = if (zoomPct != 100) " · $zoomPct%" else ""
        val pagePart = if (::renderSurface.isInitialized && renderSurface.isPaginatedMode()) {
            " · P ${renderSurface.getPageIndicator()}"
        } else {
            ""
        }
        val burnerPart = if (tab.isBurner) " · BURNER" else ""
        val dwPart = if (BrowserPreferences.isDarkWebModeEnabled(this)) " · DarkWeb" else ""
        val secPart = if (BrowserPreferences.isSecurityEnhancementEnabled(this)) " · SecMode" else ""
        val bridgePart = if (BrowserPreferences.isTorBridgesEnabled(this)) "+Br" else ""
        val torPart = when {
            torBootstrapping -> " · Tor$bridgePart ${torStatus.bootstrapPercent}%"
            useTor -> " · Tor$bridgePart"
            else -> ""
        }
        val jsPart = if (!jsEnabled) " · NoJS" else ""
        statusStrip.text = "$mode · $tls · $dns$dwPart$secPart$torPart$jsPart · $blockedText$zoomPart$pagePart$burnerPart · ${LocaleManager.getNativeName(langTag)}"
    }

    private fun openInspector() {
        val tab = activeTab()
        val host = SecurityPolicy.extractHost(tab.url)
        val scope = if (host.isNotEmpty()) getCookieScopeHost(host, tab.url) else ""
        val cookies = if (host.isNotEmpty()) app.mainDb.getCookiesForHost(host, scope) else emptyList()
        val audit = tab.integrityAudit ?: IntegrityAuditAnalyzer.analyze(tab.url, tab.lastDoc)
        val sriSummary = getString(
            R.string.sri_summary_fmt,
            audit.activeMixedContent.size,
            audit.passiveMixedContent.size,
            audit.missingSriResources.size
        )
        val fpMode = BrowserPreferences.getFingerprintNoiseMode(this)
        val fpProfile = FingerprintShield.getOrCreateSessionProfile(fpMode)
        val fpSummary = if (!fpProfile.isActive) {
            getString(R.string.fp_mode_off)
        } else {
            "${fpProfile.mode.uppercase()} · ${fpProfile.screenWidth}x${fpProfile.screenHeight} · " +
                "${fpProfile.hardwareConcurrency}c · ${fpProfile.deviceMemoryGb}GB · tz=${fpProfile.timezoneOffsetMinutes}m"
        }
        NetworkInspectorDialog.show(
            context = this,
            darkTheme = darkTheme,
            pageUrl = tab.url,
            response = tab.lastResponse,
            externalHosts = tab.lastDoc?.externalHosts ?: emptySet(),
            blockedCount = tab.blockedCount,
            cookies = cookies,
            db = app.mainDb,
            fpiScope = scope,
            integritySummary = sriSummary,
            fingerprintSummary = fpSummary,
            onOpenRequestLog = { openRequestLog(tab) },
            onExportHar = { exportHarSession() },
            onOpenHeaderRules = { HeaderRulesDialog.show(this, app.mainDb, host.ifEmpty { "*" }) },
            onOpenTofuPins = { TofuPinsDialog.show(this, app.mainDb) },
            onOpenTechStack = { TechStackDialog.show(this, tab.url, tab.lastResponse, tab.lastHtml, tab.lastDoc) },
            onOpenIntegrityAudit = { IntegrityAuditDialog.show(this, tab.url, tab.lastDoc) },
            onOpenLatencyProbe = { LatencyProbeDialog.show(this, host.ifEmpty { tab.url }, app.dnsResolver, app.networkClient, netPool) },
            onOpenRepeater = { openRequestRepeater("GET", tab.url) },
            onOpenRedirects = { openRedirectInspector(tab) },
            onOpenTlsPolicy = { showTlsPolicyPickerDialog() }
        )
    }

    private fun openRequestLog(tab: TabState) {
        val snapshot = synchronized(tab.requestLog) { ArrayList(tab.requestLog) }
        RequestLogDialog.show(
            context = this,
            darkTheme = darkTheme,
            entries = snapshot,
            onClear = {
                tab.requestLog.clear()
                updateStatusStrip(tab)
            },
            onReplayEntry = { entry -> openRequestRepeater("GET", entry.url) },
            onBlockHost = { host -> blockHostInRadix(host) }
        )
    }

    private fun showHoloMenu() {
        val tab = activeTab()
        val host = SecurityPolicy.extractHost(tab.url).ifEmpty { "*" }
        val items = ArrayList<HoloPopupMenu.MenuItem>()
        items.add(HoloPopupMenu.MenuItem(MENU_NEW_TAB, getString(R.string.new_tab)))
        items.add(HoloPopupMenu.MenuItem(MENU_NEW_INCOGNITO, getString(R.string.new_incognito_tab)))
        items.add(HoloPopupMenu.MenuItem(MENU_NEW_BURNER, getString(R.string.new_burner_tab)))
        if (recentlyClosedTabs.isNotEmpty()) {
            items.add(HoloPopupMenu.MenuItem(MENU_REOPEN_TAB, getString(R.string.reopen_closed_tab)))
        }
        items.add(HoloPopupMenu.MenuItem(MENU_HOME, getString(R.string.home_page)))
        items.add(HoloPopupMenu.MenuItem(MENU_DOWNLOADS, getString(R.string.downloads)))
        items.add(HoloPopupMenu.MenuItem(MENU_FIND_IN_PAGE, getString(R.string.find_in_page)))
        items.add(HoloPopupMenu.MenuItem(
            MENU_READER,
            (if (tab.isReaderMode) "✓ " else "") + getString(R.string.reader_mode)
        ))
        items.add(HoloPopupMenu.MenuItem(
            MENU_PAGINATED_MODE,
            (if (BrowserPreferences.isPaginatedModeEnabled(this)) "✓ " else "") + getString(R.string.paginated_mode)
        ))
        items.add(HoloPopupMenu.MenuItem(
            MENU_SPLIT_PANE,
            (if (isSplitPane) "✓ " else "") + getString(R.string.split_pane_view)
        ))
        items.add(HoloPopupMenu.MenuItem(
            MENU_DESKTOP_MODE,
            (if (tab.isDesktopMode) "✓ " else "") + getString(R.string.desktop_mode)
        ))
        items.add(HoloPopupMenu.MenuItem(
            MENU_TOGGLE_JS,
            (if (BrowserPreferences.isJsSandboxEnabled(this)) "✓ " else "") + getString(R.string.js_toggle_menu)
        ))
        items.add(HoloPopupMenu.MenuItem(
            MENU_DARK_WEB_MODE,
            (if (BrowserPreferences.isDarkWebModeEnabled(this)) "✓ " else "") + getString(R.string.dark_web_mode)
        ))
        items.add(HoloPopupMenu.MenuItem(
            MENU_SECURITY_ENHANCEMENT,
            (if (BrowserPreferences.isSecurityEnhancementEnabled(this)) "✓ " else "") + getString(R.string.security_enhancement_mode)
        ))
        items.add(HoloPopupMenu.MenuItem(
            MENU_TOR_BRIDGES,
            (if (BrowserPreferences.isTorBridgesEnabled(this)) "✓ " else "") + getString(R.string.tor_bridges_title)
        ))
        items.add(HoloPopupMenu.MenuItem(
            MENU_LITE_MODE,
            if (tab.renderMode == 1) getString(R.string.native_mode) else getString(R.string.lite_mode)
        ))
        items.add(HoloPopupMenu.MenuItem(MENU_TOC_SUMMARY, getString(R.string.toc_summary_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_TLS_DUMP, getString(R.string.tls_dump_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_DNS_WHOIS, getString(R.string.dns_whois_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_TECH_STACK, getString(R.string.tech_stack_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_SRI_AUDIT, getString(R.string.sri_audit_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_PING_LATENCY, getString(R.string.ping_probe_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_LINKS_MAP, getString(R.string.links_map_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_STORAGE_INSPECTOR, getString(R.string.storage_inspector_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_LIVE_INSPECT, getString(R.string.live_inspect_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_WS_MONITOR, getString(R.string.ws_monitor_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_MEDIA_EXTRACTOR, getString(R.string.media_extractor_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_TABLE_CSV, getString(R.string.table_export_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_CODE_BLOCKS, getString(R.string.code_blocks_title_fmt, tab.lastDoc?.let { org.holo.web.engine.CodeBlockExtractor.extract(it).size } ?: 0)))
        items.add(HoloPopupMenu.MenuItem(MENU_CLIP_DIFF, getString(R.string.clipdiff_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_HASH_B64, getString(R.string.hash_b64_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_SCREENSHOT_PNG, getString(R.string.screenshot_menu)))
        items.add(HoloPopupMenu.MenuItem(MENU_SITE_NOTES, getString(R.string.site_notes_menu)))
        items.add(HoloPopupMenu.MenuItem(MENU_REPLAY, getString(R.string.replay_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_REDIRECTS, getString(R.string.redirects_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_PRETTY_TREE, getString(R.string.pretty_tree_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_OPEN_MD, getString(R.string.md_reader_menu)))
        items.add(HoloPopupMenu.MenuItem(MENU_SNAPSHOTS, getString(R.string.snapshots_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_TTS_READ, getString(R.string.tts_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_TLS_POLICY, getString(R.string.tls_policy_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_FP_SHIELD, getString(R.string.fp_shield_title)))
        items.add(HoloPopupMenu.MenuItem(
            MENU_ECO_MODE,
            (if (ecoHighContrast) "✓ " else "") + getString(R.string.eco_mode_pref)
        ))
        items.add(HoloPopupMenu.MenuItem(MENU_REQUEST_LOG, getString(R.string.request_log)))
        items.add(HoloPopupMenu.MenuItem(MENU_EXPORT_HAR, getString(R.string.export_har)))
        items.add(HoloPopupMenu.MenuItem(MENU_HEADER_RULES, getString(R.string.header_dns_rules)))
        items.add(HoloPopupMenu.MenuItem(MENU_TOFU_PINS, getString(R.string.tofu_pins_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_RSS_READER, getString(R.string.rss_reader_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_PAGE_DIFF, getString(R.string.page_diff_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_LAN_BRIDGE, getString(R.string.lan_bridge_title)))
        items.add(HoloPopupMenu.MenuItem(MENU_USERSCRIPTS, getString(R.string.userscripts)))
        items.add(HoloPopupMenu.MenuItem(MENU_VIMIUM_HINTS, getString(R.string.vimium_links)))
        items.add(HoloPopupMenu.MenuItem(MENU_VIMIUM_HELP, getString(R.string.vimium_shortcuts)))
        items.add(HoloPopupMenu.MenuItem(MENU_VIEW_SOURCE, getString(R.string.view_source)))
        items.add(HoloPopupMenu.MenuItem(MENU_SHARE_URL, getString(R.string.share_url)))
        items.add(HoloPopupMenu.MenuItem(MENU_COPY_URL, getString(R.string.copy_url)))
        items.add(HoloPopupMenu.MenuItem(MENU_ADD_BOOKMARK, getString(R.string.add_bookmark)))
        items.add(HoloPopupMenu.MenuItem(MENU_BOOKMARKS, getString(R.string.bookmarks)))
        items.add(HoloPopupMenu.MenuItem(MENU_HISTORY, getString(R.string.history)))
        items.add(HoloPopupMenu.MenuItem(MENU_SAVE_MHT, getString(R.string.save_offline)))
        items.add(HoloPopupMenu.MenuItem(MENU_SAVE_WARC, getString(R.string.save_warc)))
        items.add(HoloPopupMenu.MenuItem(MENU_OFFLINE_VAULT, getString(R.string.offline_vault)))
        items.add(HoloPopupMenu.MenuItem(MENU_QR_SCANNER, getString(R.string.qr_scanner)))
        items.add(HoloPopupMenu.MenuItem(MENU_BACK, getString(R.string.back)))
        items.add(HoloPopupMenu.MenuItem(MENU_FORWARD, getString(R.string.forward)))
        items.add(HoloPopupMenu.MenuItem(MENU_SETTINGS, getString(R.string.settings)))
        items.add(HoloPopupMenu.MenuItem(MENU_ABOUT, getString(R.string.about_licenses)))

        HoloPopupMenu.show(this, menuBtn, darkTheme, langTag, items) { id ->
            playClickIfEnabled(menuBtn)
            when (id) {
                MENU_NEW_TAB -> openNewTab("holoweb://home", incognito = false)
                MENU_NEW_INCOGNITO -> openNewTab("holoweb://home", incognito = true)
                MENU_NEW_BURNER -> openNewTab("holoweb://home", incognito = true, burner = true)
                MENU_REOPEN_TAB -> {
                    if (recentlyClosedTabs.isNotEmpty()) {
                        val lastClosed = recentlyClosedTabs.removeAt(recentlyClosedTabs.size - 1)
                        openNewTab(lastClosed.url, incognito = false)
                    }
                }
                MENU_HOME -> navigateToUrl("holoweb://home")
                MENU_DOWNLOADS -> openDownloadsDialog()
                MENU_FIND_IN_PAGE -> openFindBar()
                MENU_BACK -> navigateBackInTab()
                MENU_FORWARD -> navigateForwardInTab()
                MENU_READER -> toggleReaderModeForActiveTab()
                MENU_PAGINATED_MODE -> togglePaginatedModeForActiveTab()
                MENU_SPLIT_PANE -> toggleSplitPane(null)
                MENU_DESKTOP_MODE -> {
                    tab.isDesktopMode = !tab.isDesktopMode
                    loadTabIntoSurface(tab, forceReload = true)
                }
                MENU_TOGGLE_JS -> toggleJsSandbox()
                MENU_DARK_WEB_MODE -> toggleDarkWebMode()
                MENU_SECURITY_ENHANCEMENT -> toggleSecurityEnhancementMode()
                MENU_TOR_BRIDGES -> showBridgeConfigDialog()
                MENU_LITE_MODE -> {
                    tab.renderMode = if (tab.renderMode == 0) 1 else 0
                    if (tab.renderMode == 1 && BrowserPreferences.getHoloRelayUrl(this).isBlank()) {
                        Toast.makeText(this, "Set HoloRelay URL in Settings first", Toast.LENGTH_SHORT).show()
                        tab.renderMode = 0
                    } else {
                        loadTabIntoSurface(tab, forceReload = true)
                    }
                }
                MENU_TOC_SUMMARY -> openTocForTab(tab)
                MENU_TLS_DUMP -> TlsDumpDialog.show(
                    this,
                    darkTheme,
                    tab.url,
                    tab.lastResponse,
                    app.hstsManager,
                    BrowserPreferences.isZeroRttAllowed(this)
                )
                MENU_DNS_WHOIS -> DnsWhoisDialog.show(
                    this,
                    SecurityPolicy.extractHost(tab.url),
                    app.dnsResolver,
                    app.networkClient,
                    netPool
                )
                MENU_TECH_STACK -> TechStackDialog.show(this, tab.url, tab.lastResponse, tab.lastHtml, tab.lastDoc)
                MENU_SRI_AUDIT -> IntegrityAuditDialog.show(this, tab.url, tab.lastDoc)
                MENU_PING_LATENCY -> LatencyProbeDialog.show(
                    this,
                    SecurityPolicy.extractHost(tab.url).ifEmpty { tab.url },
                    app.dnsResolver,
                    app.networkClient,
                    netPool
                )
                MENU_LINKS_MAP -> PassiveReconDialog.showLinksAndMap(this, tab.lastHtml, tab.lastDoc, tab.url) {
                    navigateToUrl(it)
                }
                MENU_STORAGE_INSPECTOR -> {
                    val h = SecurityPolicy.extractHost(tab.url).ifEmpty { "local" }
                    StorageInspectorDialog.show(this, h, getCookieScopeHost(h, tab.url), app.mainDb)
                }
                MENU_LIVE_INSPECT -> openLiveDomInspector(tab)
                MENU_WS_MONITOR -> {
                    val streamsSnap = synchronized(tab.detectedStreams) { ArrayList(tab.detectedStreams) }
                    WsMonitorDialog.show(this, app.wsMonitor, streamsSnap, app.mainDb, netPool)
                }
                MENU_MEDIA_EXTRACTOR -> PassiveReconDialog.showMediaExtractor(this, tab.lastHtml, tab.lastDoc, tab.url) { mediaUrl, name ->
                    startDownload(mediaUrl, name, "application/octet-stream", -1L)
                }
                MENU_TABLE_CSV -> openTableExportDialog(tab, initialJson = false)
                MENU_CODE_BLOCKS -> openCodeBlocksDialog(tab)
                MENU_CLIP_DIFF -> openClipDiffDialog(tab)
                MENU_SCREENSHOT_PNG -> captureFullPagePng()
                MENU_SITE_NOTES -> toggleNotePanel()
                MENU_REPLAY -> openRequestRepeater("GET", tab.url)
                MENU_REDIRECTS -> openRedirectInspector(tab)
                MENU_PRETTY_TREE -> openPrettyTreeViewer(tab)
                MENU_OPEN_MD -> openMarkdownOrTextSource("")
                MENU_SNAPSHOTS -> openWorkspaceSnapshotsDialog()
                MENU_TTS_READ -> openTtsReaderForTab(tab)
                MENU_TLS_POLICY -> showTlsPolicyPickerDialog()
                MENU_FP_SHIELD -> showFingerprintShieldDialog()
                MENU_ECO_MODE -> toggleEcoMode()
                MENU_HASH_B64 -> HashBase64Dialog.show(this, "") { openSafFilePickerForHash() }
                MENU_REQUEST_LOG -> openRequestLog(tab)
                MENU_EXPORT_HAR -> exportHarSession()
                MENU_HEADER_RULES -> HeaderRulesDialog.show(this, app.mainDb, host)
                MENU_TOFU_PINS -> TofuPinsDialog.show(this, app.mainDb)
                MENU_RSS_READER -> openRssReader(tab)
                MENU_PAGE_DIFF -> compareCurrentTabWithArchive()
                MENU_LAN_BRIDGE -> LanBridgeDialog.show(this, tab.url, app.networkClient, netPool) { url -> navigateToUrl(url) }
                MENU_WHOIS -> DnsWhoisDialog.show(this, SecurityPolicy.extractHost(tab.url), app.dnsResolver, app.networkClient, netPool)
                MENU_USERSCRIPTS -> UserscriptsDialog.show(this, app.mainDb) {
                    loadTabIntoSurface(activeTab(), forceReload = true)
                }
                MENU_VIMIUM_HINTS -> activateVimiumHints()
                MENU_VIMIUM_HELP -> showVimiumHelpDialog()
                MENU_VIEW_SOURCE -> showPageSourceDialog(tab)
                MENU_SHARE_URL -> shareCurrentUrl()
                MENU_COPY_URL -> copyToClipboard(tab.url)
                MENU_ADD_BOOKMARK -> {
                    if (tab.url.startsWith("holoweb://") || tab.url.startsWith("about:") || tab.url.isBlank()) {
                        Toast.makeText(this, R.string.bookmark_invalid_url, Toast.LENGTH_SHORT).show()
                    } else if (app.mainDb.isBookmarked(tab.url)) {
                        Toast.makeText(this, R.string.bookmark_already_exists, Toast.LENGTH_SHORT).show()
                    } else {
                        val added = app.mainDb.addBookmark(tab.title, tab.url)
                        Toast.makeText(this, if (added) R.string.bookmark_added else R.string.bookmark_invalid_url, Toast.LENGTH_SHORT).show()
                        updateBookmarkStar(tab)
                    }
                }
                MENU_BOOKMARKS -> BookmarksHistoryDialog.showBookmarks(
                    context = this,
                    db = app.mainDb,
                    onOpenInNewTab = { url -> openNewTab(url, incognito = false) },
                    onBookmarksChanged = { updateBookmarkStar(activeTab()) },
                    onOpenUrl = { url -> navigateToUrl(url) }
                )
                MENU_HISTORY -> BookmarksHistoryDialog.showHistory(
                    context = this,
                    db = app.mainDb,
                    onOpenInNewTab = { url -> openNewTab(url, incognito = false) },
                    onOpenUrl = { url -> navigateToUrl(url) }
                )
                MENU_SAVE_MHT -> saveCurrentTabAsMht()
                MENU_SAVE_WARC -> saveCurrentTabAsWarc()
                MENU_OFFLINE_VAULT -> OfflineVaultDialog.show(
                    context = this,
                    db = app.mainDb,
                    searchIndex = app.vaultSearchIndex,
                    onShareArchive = { entry -> shareOfflineArchiveEntry(entry) },
                    onDiffArchive = { entry -> compareTabWithArchive(tab, entry) },
                    onOpenArchive = { entry -> openOfflineArchiveEntry(entry) }
                )
                MENU_SETTINGS -> startActivity(Intent(this, SettingsActivity::class.java))
                MENU_ABOUT -> startActivity(Intent(this, AboutActivity::class.java))
                MENU_QR_SCANNER -> QrDialog.show(this, tab.url) { navigateUserInput(it) }
            }
        }
    }

    private fun showPageSourceDialog(tab: TabState) {
        val source = tab.lastHtml.ifBlank { tab.lastDoc?.plainText ?: "" }
        if (source.isBlank()) {
            Toast.makeText(this, R.string.nothing_to_save, Toast.LENGTH_SHORT).show()
            return
        }
        val dp = resources.displayMetrics.density
        val scroll = android.widget.ScrollView(this)
        val tv = TextView(this).apply {
            val pad = (12 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(darkTheme))
            setBackgroundColor(HoloColors.surface(darkTheme))
            text = source.take(65536)
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }
        scroll.addView(tv)
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle("${getString(R.string.view_source)} — ${tab.title.ifEmpty { tab.url }}")
            .setView(scroll)
            .setNeutralButton(R.string.copy_report) { _, _ ->
                copyToClipboard(source.take(65536))
            }
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun navigateBackInTab(): Boolean {
        val tab = activeTab()
        if (tab.backStack.isEmpty()) return false
        cancelActiveLoad()
        tab.forwardStack.add(tab.url)
        tab.url = tab.backStack.removeAt(tab.backStack.size - 1)
        tab.scrollY = 0
        loadTabIntoSurface(tab, forceReload = true)
        return true
    }

    private fun navigateForwardInTab(): Boolean {
        val tab = activeTab()
        if (tab.forwardStack.isEmpty()) return false
        cancelActiveLoad()
        tab.backStack.add(tab.url)
        tab.url = tab.forwardStack.removeAt(tab.forwardStack.size - 1)
        tab.scrollY = 0
        loadTabIntoSurface(tab, forceReload = true)
        return true
    }

    private fun playClickIfEnabled(view: View? = null) {
        if (BrowserPreferences.isClickSoundsEnabled(this)) {
            (view ?: rootContainer).playSoundEffect(SoundEffectConstants.CLICK)
        }
    }

    private fun resolveEffectiveDefaultUa(): String {
        return when (BrowserPreferences.getUserAgentProfile(this)) {
            "classic_desktop" -> TlsNetworkClient.DESKTOP_USER_AGENT
            "retro_android4" -> TlsNetworkClient.RETRO_ANDROID4_USER_AGENT
            "text_lite" -> TlsNetworkClient.TEXT_LITE_USER_AGENT
            else -> TlsNetworkClient.DEFAULT_USER_AGENT
        }
    }

    private fun appendRequestLog(
        tab: TabState,
        host: String,
        url: String,
        resourceType: String,
        blocked: Boolean,
        detail: String
    ) {
        synchronized(tab.requestLog) {
            if (tab.requestLog.size >= 300) {
                tab.requestLog.removeAt(0)
            }
            tab.requestLog.add(
                RequestLogEntry(
                    timestampMs = System.currentTimeMillis(),
                    host = host.ifEmpty { "local" },
                    url = url,
                    resourceType = resourceType,
                    blocked = blocked,
                    detail = detail
                )
            )
        }
    }

    private fun isAuthorizedInternalRecoveryLink(url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("holoweb://", ignoreCase = true)) return false
        return try {
            val uri = Uri.parse(trimmed)
            val host = (uri.host ?: "").lowercase(Locale.US)
            val nonce = uri.getQueryParameter("nonce")
            nonce == internalActionToken && (
                host == "wayback" ||
                host == "recover-mht" ||
                host == "pins" ||
                host == "disable-tor-reload" ||
                host == "new-tor-circuit" ||
                host == "switch-tor-external" ||
                host == "bridges" ||
                host == "socks-config"
            )
        } catch (_: Throwable) {
            false
        }
    }

    private fun <T : Throwable> findCause(t: Throwable?, cls: Class<T>): T? {
        var cur = t
        var depth = 0
        while (cur != null && depth < 8) {
            if (cls.isInstance(cur)) return cls.cast(cur)
            cur = cur.cause
            depth++
        }
        return null
    }

    private fun toggleJsSandbox(explicit: Boolean? = null) {
        val next = explicit ?: !BrowserPreferences.isJsSandboxEnabled(this)
        BrowserPreferences.setJsSandboxEnabled(this, next)
        Toast.makeText(
            this,
            if (next) R.string.js_enabled_toast else R.string.js_disabled_toast,
            Toast.LENGTH_SHORT
        ).show()
        val tab = activeTab()
        updateStatusStrip(tab)
        if (!tab.url.startsWith("holoweb://")) {
            loadTabIntoSurface(tab, forceReload = true)
        }
    }

    private fun toggleTorProxy() {
        val next = !BrowserPreferences.isTorProxyEnabled(this)
        if (!next) {
            BrowserPreferences.setTorProxyEnabled(this, false)
            TorDaemonManager.stopBuiltIn()
            if (BrowserPreferences.getActiveProfile(this) == BrowserPreferences.WorkspaceProfile.TOR_ISOLATED) {
                BrowserPreferences.setActiveProfile(this, BrowserPreferences.WorkspaceProfile.DAILY)
            }
            Toast.makeText(this, R.string.tor_disabled_toast, Toast.LENGTH_SHORT).show()
            val tab = activeTab()
            updateStatusStrip(tab)
            if (!tab.url.startsWith("holoweb://")) {
                loadTabIntoSurface(tab, forceReload = true)
            }
            return
        }
        enableTorProxyWithProbe(fromProfile = false)
    }

    private fun enableTorProxyWithProbe(fromProfile: Boolean) {
        if (TorDaemonManager.resolveEffectiveMode(this) == TorDaemonManager.MODE_BUILT_IN) {
            BrowserPreferences.setTorProxyEnabled(this, true)
            Toast.makeText(this, R.string.tor_bootstrapping_toast, Toast.LENGTH_SHORT).show()
            updateStatusStrip(activeTab())
            TorDaemonManager.startInBackground(this, 90_000L) { ready ->
                mainHandler.post {
                    if (!isActivityAlive()) return@post
                    if (ready) {
                        Toast.makeText(this, R.string.tor_enabled_toast, Toast.LENGTH_SHORT).show()
                        val tab = activeTab()
                        updateStatusStrip(tab)
                        if (!tab.url.startsWith("holoweb://")) {
                            loadTabIntoSurface(tab, forceReload = true)
                        }
                    } else {
                        updateStatusStrip(activeTab())
                        showBuiltInTorErrorDialog(fromProfile)
                    }
                }
            }
            return
        }
        val proxyHost = BrowserPreferences.getSocksProxyHost(this)
        val proxyPort = BrowserPreferences.getSocksProxyPort(this)
        safeSubmit(netPool) {
            val reachable = Socks5SocketFactory.isProxyReachable(proxyHost, proxyPort, 700)
            mainHandler.post {
                if (!isActivityAlive()) return@post
                if (reachable) {
                    BrowserPreferences.setTorProxyEnabled(this, true)
                    Toast.makeText(this, R.string.tor_enabled_toast, Toast.LENGTH_SHORT).show()
                    val tab = activeTab()
                    updateStatusStrip(tab)
                    if (!tab.url.startsWith("holoweb://")) {
                        loadTabIntoSurface(tab, forceReload = true)
                    }
                } else {
                    BrowserPreferences.setTorProxyEnabled(this, false)
                    if (fromProfile) {
                        BrowserPreferences.setActiveProfile(this, BrowserPreferences.WorkspaceProfile.DAILY)
                    }
                    updateStatusStrip(activeTab())
                    showTorProxyUnreachableDialog(proxyHost, proxyPort, fromProfile)
                }
            }
        }
    }

    private fun showBuiltInTorErrorDialog(fromProfile: Boolean) {
        val status = TorDaemonManager.getStatus(this)
        val err = status.lastError ?: "Timed out waiting for Tor circuit"
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.tor_bootstrap_failed_title)
            .setMessage(err)
            .setPositiveButton(R.string.retry_download) { _, _ ->
                enableTorProxyWithProbe(fromProfile)
            }
            .setNeutralButton(R.string.tor_switch_external) { _, _ ->
                BrowserPreferences.setTorEngineMode(this, TorDaemonManager.MODE_EXTERNAL)
                TorDaemonManager.stopBuiltIn()
                showQuickSocksDialog(enableOnSave = true)
            }
            .setNegativeButton(R.string.use_direct_connection) { _, _ ->
                BrowserPreferences.setTorProxyEnabled(this, false)
                if (fromProfile) {
                    BrowserPreferences.setActiveProfile(this, BrowserPreferences.WorkspaceProfile.DAILY)
                }
                updateStatusStrip(activeTab())
            }
            .show()
    }

    private fun showTorControlDialog() {
        val enabled = BrowserPreferences.isTorProxyEnabled(this)
        val builtInSupported = TorDaemonManager.isBuiltInSupported()
        val effectiveMode = TorDaemonManager.resolveEffectiveMode(this)
        val autoOnion = BrowserPreferences.isAutoOnionTorEnabled(this)
        val status = TorDaemonManager.getStatus(this)

        val options = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()

        options.add(
            (if (enabled) "✓ " else "") + getString(R.string.tor_toggle_desc)
        )
        actions.add { toggleTorProxy() }

        if (builtInSupported) {
            options.add(
                getString(R.string.tor_engine_title) + ": " +
                    getString(if (effectiveMode == TorDaemonManager.MODE_BUILT_IN) R.string.tor_engine_builtin else R.string.tor_engine_external)
            )
            actions.add {
                val nextMode = if (effectiveMode == TorDaemonManager.MODE_BUILT_IN) {
                    TorDaemonManager.MODE_EXTERNAL
                } else {
                    TorDaemonManager.MODE_BUILT_IN
                }
                BrowserPreferences.setTorEngineMode(this, nextMode)
                if (nextMode == TorDaemonManager.MODE_EXTERNAL) {
                    TorDaemonManager.stopBuiltIn()
                } else if (BrowserPreferences.isTorProxyEnabled(this)) {
                    TorDaemonManager.startInBackground(this)
                }
                updateStatusStrip(activeTab())
            }
            if (effectiveMode == TorDaemonManager.MODE_BUILT_IN) {
                options.add(getString(R.string.tor_new_circuit))
                actions.add {
                    val ok = TorDaemonManager.requestNewIdentity(this)
                    Toast.makeText(
                        this,
                        if (ok) R.string.tor_new_circuit_ok else R.string.tor_new_circuit_fail,
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }

        options.add((if (autoOnion) "✓ " else "") + getString(R.string.tor_auto_onion_pref))
        actions.add {
            BrowserPreferences.setAutoOnionTorEnabled(this, !autoOnion)
            updateStatusStrip(activeTab())
        }

        options.add(
            getString(R.string.tor_bridges_title) +
                ": " + if (BrowserPreferences.isTorBridgesEnabled(this)) BrowserPreferences.getTorBridgeTransport(this).uppercase(Locale.US) else "OFF"
        )
        actions.add { showBridgeConfigDialog() }

        options.add(
            getString(R.string.socks_proxy_config) +
                " (${BrowserPreferences.getSocksProxyHost(this)}:${BrowserPreferences.getSocksProxyPort(this)})"
        )
        actions.add { showQuickSocksDialog() }

        val titleStatus = if (effectiveMode == TorDaemonManager.MODE_BUILT_IN) {
            if (status.isBootstrapped) "Tor 100% (${status.socksHost}:${status.socksPort})"
            else if (status.isRunning) "Tor ${status.bootstrapPercent}%"
            else "Tor Standby"
        } else {
            "SOCKS5"
        }

        HoloDialogHelper.builder(this, darkTheme)
            .setTitle("${getString(R.string.onion_chip_label)} · $titleStatus")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showTorProxyUnreachableDialog(proxyHost: String, proxyPort: Int, fromProfile: Boolean) {
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.tor_proxy_unreachable_title)
            .setMessage(getString(R.string.tor_proxy_unreachable_msg_fmt, "$proxyHost:$proxyPort"))
            .setPositiveButton(R.string.use_direct_connection) { _, _ ->
                BrowserPreferences.setTorProxyEnabled(this, false)
                if (fromProfile) {
                    BrowserPreferences.setActiveProfile(this, BrowserPreferences.WorkspaceProfile.DAILY)
                }
                val tab = activeTab()
                updateStatusStrip(tab)
                if (!tab.url.startsWith("holoweb://")) {
                    loadTabIntoSurface(tab, forceReload = true)
                }
            }
            .setNeutralButton(R.string.socks_proxy_config) { _, _ ->
                showQuickSocksDialog(enableOnSave = true)
            }
            .setNegativeButton(R.string.keep_enabled) { _, _ ->
                BrowserPreferences.setTorProxyEnabled(this, true)
                if (fromProfile) {
                    BrowserPreferences.setActiveProfile(this, BrowserPreferences.WorkspaceProfile.TOR_ISOLATED)
                }
                Toast.makeText(this, R.string.tor_enabled_toast, Toast.LENGTH_SHORT).show()
                val tab = activeTab()
                updateStatusStrip(tab)
                if (!tab.url.startsWith("holoweb://")) {
                    loadTabIntoSurface(tab, forceReload = true)
                }
            }
            .show()
    }

    private fun toggleReaderModeForActiveTab() {
        val tab = activeTab()
        tab.isReaderMode = !tab.isReaderMode
        renderSurface.setReaderMode(tab.isReaderMode)
        updateStatusStrip(tab)
    }

    private fun showQuickSocksDialog(enableOnSave: Boolean = false) {
        val dp = resources.displayMetrics.density
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (12 * dp).toInt()
            setPadding(pad, pad, pad, pad)
        }
        val hostEdit = EditText(this).apply {
            hint = getString(R.string.socks_host_hint)
            setText(BrowserPreferences.getSocksProxyHost(this@BrowserActivity))
            setSingleLine(true)
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
        }
        val portEdit = EditText(this).apply {
            hint = getString(R.string.socks_port_hint)
            setText(BrowserPreferences.getSocksProxyPort(this@BrowserActivity).toString())
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
        }
        wrap.addView(hostEdit)
        wrap.addView(portEdit)

        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.socks_proxy_config)
            .setView(wrap)
            .setPositiveButton(R.string.save) { _, _ ->
                val h = hostEdit.text.toString().trim()
                val p = portEdit.text.toString().trim().toIntOrNull()
                if (h.isEmpty() || p == null || p !in 1..65535) {
                    Toast.makeText(this, R.string.socks_invalid, Toast.LENGTH_SHORT).show()
                } else {
                    BrowserPreferences.setSocksProxyHost(this, h)
                    BrowserPreferences.setSocksProxyPort(this, p)
                    if (enableOnSave) {
                        BrowserPreferences.setTorProxyEnabled(this, true)
                    }
                    if (BrowserPreferences.isTorProxyEnabled(this) && !activeTab().url.startsWith("holoweb://")) {
                        loadTabIntoSurface(activeTab(), forceReload = true)
                    }
                    updateStatusStrip(activeTab())
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun activateVimiumHints() {
        if (!::renderSurface.isInitialized) return
        val count = renderSurface.activateLinkHints()
        if (count > 0) {
            Toast.makeText(this, getString(R.string.vimium_hint_active_fmt, count), Toast.LENGTH_SHORT).show()
        }
    }

    private fun showVimiumHelpDialog() {
        val text = """
            Vimium Keyboard Shortcuts:
            • j / k        Scroll down / up
            • d / u        Half-page down / up
            • gg / G       Top / Bottom of page
            • f            Link Hints (type badge letters)
            • H / L / [ / ]  Back / Forward
            • r            Reload active tab
            • o            Focus URL bar
            • /            Find in page
            • t / x / X    New / Close / Reopen tab
            • J / K        Previous / Next tab
            • p            Toggle Reader / Lite mode
            • y            Copy current URL
            • Vol+ / Vol-  Hardware page scroll
            • ?            Show this shortcuts card
        """.trimIndent()
        val dp = resources.displayMetrics.density
        val tv = TextView(this).apply {
            val pad = (14 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            this.text = text
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(darkTheme))
            setBackgroundColor(HoloColors.surface(darkTheme))
        }
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.vimium_shortcuts)
            .setView(tv)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun focusUrlBar() {
        urlEdit.requestFocus()
        urlEdit.selectAll()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(urlEdit, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun handleBackAction(): Boolean {
        if (notePanelLayout?.visibility == View.VISIBLE) {
            notePanelLayout?.visibility = View.GONE
            hideKeyboard()
            return true
        }
        if (::renderSurface.isInitialized && renderSurface.isLinkHintsActive()) {
            renderSurface.clearLinkHints()
            return true
        }
        if (findBarLayout.visibility == View.VISIBLE) {
            closeFindBar()
            return true
        }
        return navigateBackInTab()
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        if (!handleBackAction()) {
            super.onBackPressed()
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_F5 -> {
                    loadTabIntoSurface(activeTab(), forceReload = true)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> if (event.isAltPressed) {
                    navigateBackInTab()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (event.isAltPressed) {
                    navigateForwardInTab()
                    return true
                }
            }
            if (isCtrlModifier(event)) {
                when (keyCode) {
                    KeyEvent.KEYCODE_T -> {
                        if (event.isShiftPressed) {
                            if (recentlyClosedTabs.isNotEmpty()) {
                                val lastClosed = recentlyClosedTabs.removeAt(recentlyClosedTabs.size - 1)
                                openNewTab(lastClosed.url, incognito = false)
                            }
                        } else {
                            openNewTab("holoweb://home", incognito = false)
                        }
                        return true
                    }
                    KeyEvent.KEYCODE_W -> {
                        closeTab(activeTab().tabId)
                        return true
                    }
                    KeyEvent.KEYCODE_L -> {
                        focusUrlBar()
                        return true
                    }
                    KeyEvent.KEYCODE_R -> {
                        loadTabIntoSurface(activeTab(), forceReload = true)
                        return true
                    }
                    KeyEvent.KEYCODE_F -> {
                        openFindBar()
                        return true
                    }
                    KeyEvent.KEYCODE_D -> {
                        toggleCurrentBookmark()
                        return true
                    }
                    KeyEvent.KEYCODE_TAB -> {
                        if (tabs.size > 1) {
                            val idx = tabs.indexOfFirst { it.tabId == activeTabId }
                            val delta = if (event.isShiftPressed) -1 else 1
                            val targetTab = tabs[(idx + delta + tabs.size) % tabs.size]
                            if (::renderSurface.isInitialized) activeTab().scrollY = renderSurface.scrollY
                            cancelActiveLoad()
                            activeTabId = targetTab.tabId
                            refreshTabStrip()
                            loadTabIntoSurface(activeTab())
                        }
                        return true
                    }
                }
            }
        }

        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (BrowserPreferences.isVolumeKeyScrollEnabled(this) && ::renderSurface.isInitialized) {
                    if (renderSurface.isPaginatedMode()) {
                        renderSurface.turnPage(if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) -1 else 1)
                        updateStatusStrip(activeTab())
                    } else {
                        val step = maxOf(120, (renderSurface.height * 0.65f).toInt())
                        renderSurface.smoothScrollBy(if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) -step else step)
                    }
                    return true
                }
            }
            KeyEvent.KEYCODE_MENU -> {
                showHoloMenu()
                return true
            }
            KeyEvent.KEYCODE_SEARCH -> {
                focusUrlBar()
                return true
            }
            KeyEvent.KEYCODE_ESCAPE -> {
                if (handleBackAction()) return true
            }
        }

        if (::renderSurface.isInitialized &&
            !urlEdit.hasFocus() &&
            !findEdit.hasFocus() &&
            findBarLayout.visibility != View.VISIBLE &&
            event != null) {
            if (renderSurface.isLinkHintsActive()) {
                if (keyCode == KeyEvent.KEYCODE_DEL) {
                    renderSurface.popHintChar()
                    return true
                }
                val ch = event.unicodeChar.toChar()
                if (ch.isLetter()) {
                    when (val res = renderSurface.handleHintChar(ch)) {
                        is HoloRenderSurfaceView.HintKeyResult.TriggeredLink -> {
                            updateStatusStrip(activeTab())
                            if (SecurityPolicy.canNavigate(activeTab().url, res.url)) {
                                navigateToUrl(res.url)
                            }
                        }
                        is HoloRenderSurfaceView.HintKeyResult.TriggeredInput -> {
                            updateStatusStrip(activeTab())
                            promptFormInput(res.input.actionUrl, res.input.fieldName, res.input.placeholder)
                        }
                        is HoloRenderSurfaceView.HintKeyResult.Prefix -> {
                            statusStrip.text = getString(R.string.vimium_hint_active_fmt, res.remaining)
                        }
                        is HoloRenderSurfaceView.HintKeyResult.Dismissed -> {
                            updateStatusStrip(activeTab())
                        }
                    }
                    return true
                }
            }

            val dp = resources.displayMetrics.density
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    renderSurface.smoothScrollBy((72 * dp).toInt())
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    renderSurface.smoothScrollBy(-(72 * dp).toInt())
                    return true
                }
                KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_SPACE -> {
                    if (renderSurface.isPaginatedMode()) {
                        renderSurface.turnPage(if (event.isShiftPressed) -1 else 1)
                        updateStatusStrip(activeTab())
                    } else {
                        val delta = if (event.isShiftPressed) -(renderSurface.height * 0.8f).toInt() else (renderSurface.height * 0.8f).toInt()
                        renderSurface.smoothScrollBy(maxOf(120, kotlin.math.abs(delta)) * if (delta < 0) -1 else 1)
                    }
                    return true
                }
                KeyEvent.KEYCODE_PAGE_UP -> {
                    if (renderSurface.isPaginatedMode()) {
                        renderSurface.turnPage(-1)
                        updateStatusStrip(activeTab())
                    } else {
                        renderSurface.smoothScrollBy(-maxOf(120, (renderSurface.height * 0.8f).toInt()))
                    }
                    return true
                }
            }

            val ch = event.unicodeChar.toChar()
            if (!isCtrlModifier(event) && !event.isAltPressed && ch != '\u0000') {
                when (ch) {
                    'j' -> {
                        renderSurface.smoothScrollBy((96 * dp).toInt())
                        return true
                    }
                    'k' -> {
                        renderSurface.smoothScrollBy(-(96 * dp).toInt())
                        return true
                    }
                    'd' -> {
                        renderSurface.smoothScrollBy(maxOf(160, renderSurface.height / 2))
                        return true
                    }
                    'u' -> {
                        renderSurface.smoothScrollBy(-maxOf(160, renderSurface.height / 2))
                        return true
                    }
                    'g' -> {
                        val now = System.currentTimeMillis()
                        if (now - lastKeyDownGMs < 550L) {
                            lastKeyDownGMs = 0L
                            renderSurface.scrollToTop()
                        } else {
                            lastKeyDownGMs = now
                        }
                        return true
                    }
                    'G' -> {
                        renderSurface.scrollToBottom()
                        return true
                    }
                    'f' -> {
                        activateVimiumHints()
                        return true
                    }
                    'H', '[' -> {
                        navigateBackInTab()
                        return true
                    }
                    'L', ']' -> {
                        navigateForwardInTab()
                        return true
                    }
                    'r' -> {
                        loadTabIntoSurface(activeTab(), forceReload = true)
                        return true
                    }
                    'o' -> {
                        focusUrlBar()
                        return true
                    }
                    '/' -> {
                        openFindBar()
                        return true
                    }
                    't' -> {
                        openNewTab("holoweb://home", incognito = false)
                        return true
                    }
                    'x' -> {
                        closeTab(activeTab().tabId)
                        return true
                    }
                    'X' -> {
                        if (recentlyClosedTabs.isNotEmpty()) {
                            val lastClosed = recentlyClosedTabs.removeAt(recentlyClosedTabs.size - 1)
                            openNewTab(lastClosed.url, incognito = false)
                        }
                        return true
                    }
                    'J' -> {
                        if (tabs.size > 1) {
                            val idx = tabs.indexOfFirst { it.tabId == activeTabId }
                            val prev = tabs[(idx - 1 + tabs.size) % tabs.size]
                            activeTab().scrollY = renderSurface.scrollY
                            cancelActiveLoad()
                            activeTabId = prev.tabId
                            refreshTabStrip()
                            loadTabIntoSurface(activeTab())
                        }
                        return true
                    }
                    'K' -> {
                        if (tabs.size > 1) {
                            val idx = tabs.indexOfFirst { it.tabId == activeTabId }
                            val next = tabs[(idx + 1) % tabs.size]
                            activeTab().scrollY = renderSurface.scrollY
                            cancelActiveLoad()
                            activeTabId = next.tabId
                            refreshTabStrip()
                            loadTabIntoSurface(activeTab())
                        }
                        return true
                    }
                    'p' -> {
                        toggleReaderModeForActiveTab()
                        return true
                    }
                    'y' -> {
                        copyToClipboard(activeTab().url)
                        return true
                    }
                    '?' -> {
                        showVimiumHelpDialog()
                        return true
                    }
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(urlEdit.windowToken, 0)
    }

    private fun persistTabs() {
        if (BrowserPreferences.isDarkWebModeEnabled(this) || BrowserPreferences.isSecurityEnhancementEnabled(this)) return
        if (::renderSurface.isInitialized && tabs.isNotEmpty()) {
            activeTab().scrollY = renderSurface.scrollY
        }
        BrowserPreferences.setActiveTabId(this, activeTabId)
        val records = tabs.mapIndexed { idx, t ->
            HoloDatabaseHelper.TabRecord(
                tabId = t.tabId,
                positionIndex = idx,
                url = t.url,
                title = t.title,
                scrollX = 0,
                scrollY = t.scrollY,
                isIncognito = t.isIncognito,
                isReaderMode = t.isReaderMode,
                renderMode = t.renderMode
            )
        }
        app.mainDb.saveTabs(records)
    }

    private fun extractCharset(contentType: String): Charset {
        val m = Regex("charset=([A-Za-z0-9_\\-]+)", RegexOption.IGNORE_CASE).find(contentType)
        val name = m?.groupValues?.get(1) ?: "UTF-8"
        return try { Charset.forName(name) } catch (_: Throwable) { Charset.forName("UTF-8") }
    }

    private fun buildHomeHtml(): String {
        val bookmarks = app.mainDb.getBookmarks()
        val recentHistory = app.mainDb.getHistory(5)
        val dlCount = app.mainDb.getDownloads().size
        val vaultCount = app.mainDb.searchOfflineArchives("").size
        val historyCount = app.mainDb.getHistory(100).size
        val subtitle = getString(R.string.empty_home_subtitle)
        val sb = StringBuilder()
        sb.append("<html><head><title>HoloWeb</title></head><body>")
        sb.append("<h1>HoloWeb ").append(BuildConfig.VERSION_NAME).append(" “").append(BuildConfig.VERSION_CODENAME).append("”</h1>")
        sb.append("<p>").append(subtitle).append("</p>")

        sb.append("<h3>").append(escapeHtml(getString(R.string.quick_access))).append("</h3>")
        sb.append("<p>")
        sb.append("<a href=\"holoweb://downloads\">▪ ").append(getString(R.string.downloads)).append(" (").append(dlCount).append(")</a> &nbsp;&nbsp; ")
        sb.append("<a href=\"holoweb://bookmarks\">▪ ").append(getString(R.string.bookmarks)).append(" (").append(bookmarks.size).append(")</a> &nbsp;&nbsp; ")
        sb.append("<a href=\"holoweb://history\">▪ ").append(getString(R.string.history)).append(" (").append(historyCount).append(")</a> &nbsp;&nbsp; ")
        sb.append("<a href=\"holoweb://vault\">▪ ").append(getString(R.string.offline_vault)).append(" (").append(vaultCount).append(")</a> &nbsp;&nbsp; ")
        sb.append("<a href=\"holoweb://rss\">▪ ").append(getString(R.string.rss_reader_title)).append("</a> &nbsp;&nbsp; ")
        sb.append("<a href=\"holoweb://lan\">▪ ").append(getString(R.string.lan_bridge_title)).append("</a>")
        sb.append("</p><hr/>")

        if (bookmarks.isNotEmpty()) {
            sb.append("<h3>").append(getString(R.string.bookmarks)).append("</h3><ul>")
            for (bm in bookmarks.take(8)) {
                val safeUrl = escapeHtml(bm.url)
                val safeTitle = escapeHtml(bm.title.ifEmpty { bm.url })
                sb.append("<li><a href=\"").append(safeUrl).append("\">").append(safeTitle).append("</a></li>")
            }
            sb.append("</ul><hr/>")
        }

        if (recentHistory.isNotEmpty()) {
            sb.append("<h3>").append(getString(R.string.recent_history)).append("</h3><ul>")
            for (h in recentHistory) {
                val safeUrl = escapeHtml(h.url)
                val safeTitle = escapeHtml(h.title.ifEmpty { h.url })
                sb.append("<li><a href=\"").append(safeUrl).append("\">").append(safeTitle).append("</a></li>")
            }
            sb.append("</ul><hr/>")
        }

        sb.append("<blockquote>")
        sb.append(
            escapeHtml(
                getString(
                    R.string.home_engine_summary_fmt,
                    app.deviceProfile.memoryClassMb,
                    app.adBlocker.getRuleCount(),
                    BrowserPreferences.getDnsMode(this).name
                )
            )
        ).append("<br/>")
        sb.append(getString(R.string.command_palette_hint)).append("<br/>")
        sb.append("<a href=\"holoweb://settings\">").append(getString(R.string.settings)).append("</a> · ")
        sb.append("<a href=\"holoweb://about\">").append(getString(R.string.about_licenses)).append("</a>")
        sb.append("</blockquote>")
        sb.append("</body></html>")
        return sb.toString()
    }

    private fun getCookieScopeHost(host: String, topUrl: String = activeTab().url): String {
        val profile = BrowserPreferences.getActiveProfile(this)
        val fpi = BrowserPreferences.isFirstPartyIsolationEnabled(this)
        return FirstPartyIsolation.buildCookieScope(profile.id, topUrl, host, fpi)
    }

    private fun saveCurrentTabAsMht(exportViaSaf: Boolean = false) {
        val tab = activeTab()
        val doc = tab.lastDoc
        val html = tab.lastHtml
        if (doc == null || (html.isBlank() && doc.plainText.isBlank())) {
            Toast.makeText(this, R.string.nothing_to_save, Toast.LENGTH_SHORT).show()
            return
        }
        val urlSnap = tab.url
        val titleSnap = tab.title
        val plainSnap = doc.plainText
        val bitmapSnap = renderSurface.snapshotImageBitmaps()
        safeSubmit(downloadPool) {
            try {
                val assetsSnap = HoloRenderSurfaceView.encodeImageAssets(bitmapSnap)
                val outFile = MhtArchiver.saveAsMht(
                    context = this,
                    db = app.mainDb,
                    url = urlSnap,
                    title = titleSnap,
                    htmlContent = html,
                    plainText = plainSnap,
                    inlineAssets = assetsSnap
                )
                app.mainDb.findLatestOfflineArchiveByUrl(urlSnap)?.let { saved ->
                    app.vaultSearchIndex.indexDocument(saved.id, saved.title, saved.url, plainSnap)
                }
                mainHandler.post {
                    if (!isActivityAlive()) return@post
                    Toast.makeText(this, R.string.saved_offline_msg, Toast.LENGTH_SHORT).show()
                    if (exportViaSaf) {
                        val name = DownloadStorage.sanitizeFilename("${titleSnap.ifBlank { "page" }}.mht")
                        launchSafCreateDocumentFromFile(name, "message/rfc822", REQ_SAF_EXPORT_MHT, outFile)
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun saveCurrentTabAsWarc(exportViaSaf: Boolean = false) {
        val tab = activeTab()
        val doc = tab.lastDoc
        val html = tab.lastHtml
        if (doc == null || (html.isBlank() && doc.plainText.isBlank())) {
            Toast.makeText(this, R.string.nothing_to_save, Toast.LENGTH_SHORT).show()
            return
        }
        val urlSnap = tab.url
        val titleSnap = tab.title
        val plainSnap = doc.plainText
        val hdrs = tab.lastResponse?.headers ?: emptyMap()
        val statusLine = tab.lastResponse?.statusLine ?: "HTTP/1.1 200 OK"
        safeSubmit(downloadPool) {
            try {
                val outFile = WarcArchiver.saveAsWarc(
                    context = this,
                    db = app.mainDb,
                    url = urlSnap,
                    title = titleSnap,
                    htmlContent = html,
                    plainText = plainSnap,
                    responseHeaders = hdrs,
                    statusLine = statusLine
                )
                app.mainDb.findLatestOfflineArchiveByUrl(urlSnap)?.let { saved ->
                    app.vaultSearchIndex.indexDocument(saved.id, saved.title, saved.url, plainSnap)
                }
                mainHandler.post {
                    if (!isActivityAlive()) return@post
                    Toast.makeText(this, "${getString(R.string.saved_offline_msg)} (.warc)", Toast.LENGTH_SHORT).show()
                    if (exportViaSaf) {
                        val name = DownloadStorage.sanitizeFilename("${titleSnap.ifBlank { "page" }}.warc")
                        launchSafCreateDocumentFromFile(name, "application/warc", REQ_SAF_EXPORT_WARC, outFile)
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun exportHarSession(exportViaSaf: Boolean = false) {
        if (harRecorder.size() == 0) {
            Toast.makeText(this, R.string.har_empty, Toast.LENGTH_SHORT).show()
            return
        }
        safeSubmit(downloadPool) {
            try {
                val outFile = harRecorder.saveHarFile(this)
                mainHandler.post {
                    if (!isActivityAlive()) return@post
                    Toast.makeText(this, getString(R.string.har_saved_fmt, outFile.name), Toast.LENGTH_LONG).show()
                    if (exportViaSaf) {
                        launchSafCreateDocumentFromFile(outFile.name, "application/json", REQ_SAF_EXPORT_HAR, outFile)
                        return@post
                    }
                    try {
                        val uri = HoloFileProvider.buildUriForFile(this, outFile)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(share, outFile.name))
                    } catch (_: ActivityNotFoundException) {
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun launchSafCreateDocument(filename: String, mimeType: String, reqCode: Int, bytes: ByteArray) {
        if (Build.VERSION.SDK_INT >= 19) {
            pendingSafFile = null
            pendingSafBytes = bytes
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = mimeType
                putExtra(Intent.EXTRA_TITLE, filename)
            }
            try {
                startActivityForResult(intent, reqCode)
                return
            } catch (_: Throwable) {
                pendingSafBytes = null
            }
        }
        Toast.makeText(this, "SAF unavailable on API < 19; saved to HoloWeb folder", Toast.LENGTH_SHORT).show()
    }

    private fun launchSafCreateDocumentFromFile(filename: String, mimeType: String, reqCode: Int, sourceFile: File) {
        if (Build.VERSION.SDK_INT >= 19) {
            pendingSafBytes = null
            pendingSafFile = sourceFile
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = mimeType
                putExtra(Intent.EXTRA_TITLE, filename)
            }
            try {
                startActivityForResult(intent, reqCode)
                return
            } catch (_: Throwable) {
                pendingSafFile = null
            }
        }
        Toast.makeText(this, "SAF unavailable on API < 19; saved to HoloWeb folder", Toast.LENGTH_SHORT).show()
    }

    private fun openSafFilePickerForHash() {
        if (Build.VERSION.SDK_INT >= 19) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            try {
                startActivityForResult(intent, REQ_SAF_HASH_FILE)
                return
            } catch (_: Throwable) {
            }
        }
        Toast.makeText(this, "File picker requires Android 4.4+ (API 19)", Toast.LENGTH_SHORT).show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) {
            pendingSafBytes = null
            pendingSafFile = null
            return
        }
        val uri = data.data!!
        when (requestCode) {
            REQ_SAF_EXPORT_HAR, REQ_SAF_EXPORT_MHT, REQ_SAF_EXPORT_WARC,
            REQ_SAF_EXPORT_CSV, REQ_SAF_EXPORT_JSON, REQ_SAF_EXPORT_PNG -> {
                val payload = pendingSafBytes
                val sourceFile = pendingSafFile
                pendingSafBytes = null
                pendingSafFile = null
                if (payload != null || (sourceFile != null && sourceFile.exists())) {
                    safeSubmit(downloadPool) {
                        try {
                            contentResolver.openOutputStream(uri)?.use { out ->
                                if (sourceFile != null && sourceFile.exists()) {
                                    sourceFile.inputStream().use { it.copyTo(out) }
                                } else if (payload != null) {
                                    out.write(payload)
                                }
                            }
                            mainHandler.post {
                                if (isActivityAlive()) {
                                    Toast.makeText(this, "Exported via Android Files (SAF)", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
            REQ_SAF_HASH_FILE -> {
                safeSubmit(downloadPool) {
                    try {
                        val summary = contentResolver.openInputStream(uri)?.use { inp ->
                            HashBase64Dialog.computeDigestSummaryFromStream(inp, uri.lastPathSegment ?: "File")
                        } ?: return@safeSubmit
                        mainHandler.post {
                            if (isActivityAlive()) {
                                HashBase64Dialog.show(this, "") { openSafFilePickerForHash() }
                                val tv = TextView(this).apply {
                                    val pad = (12 * resources.displayMetrics.density).toInt()
                                    setPadding(pad, pad, pad, pad)
                                    text = summary
                                    textSize = 11.5f
                                    typeface = Typeface.MONOSPACE
                                    setTextColor(HoloColors.textPrimary(darkTheme))
                                    setBackgroundColor(HoloColors.surface(darkTheme))
                                    if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
                                }
                                HoloDialogHelper.builder(this, darkTheme)
                                    .setTitle("File Digest (:hash)")
                                    .setView(ScrollView(this).apply { addView(tv) })
                                    .setPositiveButton(R.string.close, null)
                                    .show()
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            REQ_SAF_OPEN_MD -> {
                safeSubmit(downloadPool) {
                    try {
                        val maxRead = 2 * 1024 * 1024
                        val rawBytes = contentResolver.openInputStream(uri)?.use { inp ->
                            val buf = ByteArray(8192)
                            val baos = java.io.ByteArrayOutputStream()
                            while (baos.size() < maxRead) {
                                val r = inp.read(buf)
                                if (r < 0) break
                                val take = minOf(r, maxRead - baos.size())
                                baos.write(buf, 0, take)
                            }
                            baos.toByteArray()
                        } ?: return@safeSubmit
                        val seg = uri.lastPathSegment ?: "document.md"
                        val displayName = seg.substringAfterLast('/')
                        val rawText = String(rawBytes, Charset.forName("UTF-8"))
                        val isMd = displayName.endsWith(".md", ignoreCase = true) ||
                            displayName.endsWith(".markdown", ignoreCase = true) ||
                            (!displayName.endsWith(".txt", ignoreCase = true) && rawText.contains("# "))
                        mainHandler.post {
                            if (isActivityAlive()) {
                                loadMarkdownTextInTab(displayName, rawText, uri.toString(), isMd)
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun openRssReader(tab: TabState) {
        val discovered = tab.lastDoc?.discoveredFeeds ?: emptyList()
        RssReaderDialog.show(
            context = this,
            db = app.mainDb,
            discoveredOnPage = discovered,
            networkClient = app.networkClient,
            executor = netPool,
            onOpenArticleUrl = { link -> navigateToUrl(link) }
        )
    }

    private fun compareCurrentTabWithArchive() {
        val tab = activeTab()
        val entry = app.mainDb.findLatestOfflineArchiveByUrl(tab.url)
        if (entry == null) {
            Toast.makeText(this, R.string.page_diff_missing, Toast.LENGTH_SHORT).show()
            return
        }
        compareTabWithArchive(tab, entry)
    }

    private fun compareTabWithArchive(tab: TabState, entry: HoloDatabaseHelper.OfflineArchiveEntry) {
        val htmlContent = if (entry.filePath.endsWith(".warc", ignoreCase = true)) {
            WarcArchiver.extractHtmlFromWarc(File(entry.filePath))?.htmlContent
        } else {
            MhtArchiver.extractMhtPackage(File(entry.filePath))?.htmlContent
        }
        if (htmlContent == null) {
            Toast.makeText(this, R.string.archive_missing, Toast.LENGTH_SHORT).show()
            return
        }
        val oldDoc = htmlParser.parse(htmlContent, entry.url)
        val newText = tab.lastDoc?.plainText ?: htmlParser.parse(tab.lastHtml, tab.url).plainText
        val diff = PageDiffEngine.computeDiff(oldDoc.plainText, newText)
        val diffHtml = PageDiffEngine.renderDiffHtml(
            pageTitle = tab.title.ifEmpty { entry.title },
            url = entry.url,
            snapshotLabel = entry.title,
            diff = diff
        )
        val doc = htmlParser.parse(diffHtml, "holoweb://diff")
        tab.url = entry.url
        tab.lastHtml = diffHtml
        tab.lastDoc = doc
        renderSurface.setReaderMode(false)
        renderSurface.renderDocument(doc, "holoweb://diff", 0)
        updateStatusStrip(tab)
    }

    private fun buildRecoveryBannerHtml(url: String, statusCode: Int): String {
        val encoded = try { URLEncoder.encode(url, "UTF-8") } catch (_: Throwable) { url }
        val localArchive = app.mainDb.findLatestOfflineArchiveByUrl(url)
        val sb = StringBuilder()
        sb.append("<div style=\"background-color:#2A1F0D;padding:8px;margin-bottom:10px;\">")
        if (statusCode > 0) {
            sb.append("<b>").append(escapeHtml(getString(R.string.http_recovery_label_fmt, statusCode))).append("</b> ")
        } else {
            sb.append("<b>").append(escapeHtml(getString(R.string.offline_recovery_label))).append("</b> ")
        }
        sb.append("<a href=\"holoweb://wayback?nonce=").append(internalActionToken).append("&amp;url=").append(encoded).append("\">")
            .append(escapeHtml(getString(R.string.wayback_open))).append("</a>")
        if (localArchive != null) {
            sb.append(" &nbsp;·&nbsp; <a href=\"holoweb://recover-mht?nonce=").append(internalActionToken).append("&amp;url=").append(encoded).append("\">")
                .append(escapeHtml(getString(R.string.offline_recover))).append("</a>")
        }
        sb.append("</div>")
        return sb.toString()
    }

    private fun openWaybackSnapshot(originalUrl: String) {
        val clean = originalUrl.trim()
        if (clean.isEmpty() || clean.startsWith("holoweb://")) return
        setLoadingState(true, 30)
        val useTor = BrowserPreferences.isTorProxyEnabled(this)
        val dwMode = BrowserPreferences.isDarkWebModeEnabled(this)
        val secMode = BrowserPreferences.isSecurityEnhancementEnabled(this)
        val poolTag = when {
            dwMode -> "dw"
            secMode -> "sec"
            else -> ""
        }
        safeSubmit(netPool) {
            val encoded = try { URLEncoder.encode(clean, "UTF-8") } catch (_: Throwable) { clean }
            var resolved = "https://web.archive.org/web/*/$clean"
            try {
                val ep = if (useTor) {
                    TorDaemonManager.ensureTorReady(this, 90_000L)
                        ?: throw IOException("Tor not ready")
                } else {
                    null
                }
                val apiUrl = "https://archive.org/wayback/available?url=$encoded"
                val resp = app.networkClient.execute(
                    apiUrl,
                    TlsNetworkClient.RequestOptions(
                        dnsMode = BrowserPreferences.getDnsMode(this),
                        useTorProxy = useTor,
                        proxyHost = ep?.first ?: BrowserPreferences.getSocksProxyHost(this),
                        proxyPort = ep?.second ?: BrowserPreferences.getSocksProxyPort(this),
                        tlsPolicy = TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(this)),
                        httpsOnlyClearnet = secMode,
                        stripReferer = secMode || dwMode,
                        allowDnsFallback = !(secMode || dwMode),
                        isolatedPoolTag = poolTag,
                        timeoutMs = if (useTor) 75_000 else 8000
                    )
                )
                if (resp.statusCode in 200..299) {
                    val obj = JSONObject(String(resp.bodyBytes, Charsets.UTF_8))
                    val closest = obj.optJSONObject("archived_snapshots")?.optJSONObject("closest")
                    val snapUrl = closest?.optString("url")?.trim()
                    if (!snapUrl.isNullOrEmpty() && closest.optBoolean("available", false)) {
                        resolved = if (snapUrl.startsWith("http://")) {
                            "https://" + snapUrl.removePrefix("http://")
                        } else {
                            snapUrl
                        }
                    }
                }
            } catch (_: Throwable) {
            }
            mainHandler.post {
                if (isActivityAlive()) {
                    setLoadingState(false, 100)
                    navigateToUrl(resolved)
                }
            }
        }
    }

    private fun performWhoisLookup(host: String) {
        val target = host.trim().ifEmpty { SecurityPolicy.extractHost(activeTab().url) }
        if (target.isEmpty()) {
            Toast.makeText(this, R.string.nothing_to_save, Toast.LENGTH_SHORT).show()
            return
        }
        setLoadingState(true, 35)
        val useTor = BrowserPreferences.isTorProxyEnabled(this)
        val dwMode = BrowserPreferences.isDarkWebModeEnabled(this)
        val secMode = BrowserPreferences.isSecurityEnhancementEnabled(this)
        val poolTag = when {
            dwMode -> "dw"
            secMode -> "sec"
            else -> ""
        }
        safeSubmit(netPool) {
            val body = try {
                val ep = if (useTor) {
                    TorDaemonManager.ensureTorReady(this, 90_000L)
                        ?: throw IOException("Tor not ready")
                } else {
                    null
                }
                val resp = app.networkClient.execute(
                    "https://rdap.org/domain/${URLEncoder.encode(target, "UTF-8")}",
                    TlsNetworkClient.RequestOptions(
                        dnsMode = BrowserPreferences.getDnsMode(this),
                        useTorProxy = useTor,
                        proxyHost = ep?.first ?: BrowserPreferences.getSocksProxyHost(this),
                        proxyPort = ep?.second ?: BrowserPreferences.getSocksProxyPort(this),
                        tlsPolicy = TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(this)),
                        httpsOnlyClearnet = secMode,
                        stripReferer = secMode || dwMode,
                        allowDnsFallback = !(secMode || dwMode),
                        isolatedPoolTag = poolTag,
                        timeoutMs = if (useTor) 75_000 else 8000
                    )
                )
                String(resp.bodyBytes, Charsets.UTF_8)
            } catch (t: Throwable) {
                "RDAP lookup failed: ${t.message}"
            }
            mainHandler.post {
                if (!isActivityAlive()) return@post
                setLoadingState(false, 100)
                val html = "<html><head><title>WHOIS · ${escapeHtml(target)}</title></head><body>" +
                    "<h1>WHOIS / RDAP · ${escapeHtml(target)}</h1>" +
                    "<pre>${escapeHtml(body.take(16384))}</pre></body></html>"
                val tab = activeTab()
                val doc = htmlParser.parse(html, "holoweb://whois")
                tab.lastHtml = html
                tab.lastDoc = doc
                renderSurface.renderDocument(doc, "holoweb://whois", 0)
            }
        }
    }

    private fun showTofuMismatchDialog(tab: TabState, ex: TlsNetworkClient.TofuPinMismatchException) {
        val msg = "Host: ${ex.host}\nSubject: ${ex.subject}\n\n" +
            "Expected SPKI SHA-256:\n${ex.expectedSpkiSha256}\n\n" +
            "Actual SPKI SHA-256:\n${ex.actualSpkiSha256}\n\n" +
            "Accepting replaces the pinned certificate key for this domain."
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle("TOFU Certificate Mismatch")
            .setMessage(msg)
            .setPositiveButton("Trust New Pin") { _, _ ->
                app.mainDb.upsertTofuPin(ex.host, ex.actualSpkiSha256, ex.actualCertSha256, ex.subject)
                Toast.makeText(this, R.string.tofu_pin_trusted, Toast.LENGTH_SHORT).show()
                loadTabIntoSurface(tab, forceReload = true)
            }
            .setNeutralButton(R.string.tofu_pins_title) { _, _ ->
                TofuPinsDialog.show(this, app.mainDb)
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showWorkspacePickerDialog() {
        val profiles = BrowserPreferences.WorkspaceProfile.values()
        val labels = arrayOf(
            getString(R.string.profile_daily),
            getString(R.string.profile_tor),
            getString(R.string.profile_retro)
        )
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.workspace_profile)
            .setItems(labels) { _, which ->
                applyWorkspaceProfile(profiles[which])
            }
            .show()
    }

    private fun applyWorkspaceProfile(profile: BrowserPreferences.WorkspaceProfile) {
        BrowserPreferences.setActiveProfile(this, profile)
        when (profile) {
            BrowserPreferences.WorkspaceProfile.TOR_ISOLATED -> {
                updateStatusStrip(activeTab())
                enableTorProxyWithProbe(fromProfile = true)
                return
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
        val tab = activeTab()
        updateStatusStrip(tab)
        if (!tab.url.startsWith("holoweb://")) {
            loadTabIntoSurface(tab, forceReload = true)
        }
    }

    private fun enforceRamBudget() {
        val prefMb = BrowserPreferences.getRamBudgetMb(this)
        val runtimeCapBytes = maxOf(8L * 1024L * 1024L, Runtime.getRuntime().maxMemory() / 4L)
        val rawBudget = if (prefMb > 0) {
            prefMb * 1024L * 1024L
        } else {
            app.deviceProfile.bitmapCacheBudgetBytes.toLong() +
                app.deviceProfile.maxLiveTabsInMemory * 2L * 1024L * 1024L
        }
        val budgetBytes = minOf(rawBudget, runtimeCapBytes)
        val maxLiveTabs = if (prefMb > 0) maxOf(1, prefMb / 12) else app.deviceProfile.maxLiveTabsInMemory

        var estBytes = renderSurface.estimateMemoryBytes() +
            (secondarySurface?.estimateMemoryBytes() ?: 0L) +
            tabs.sumOf { estimateTabMemoryBytes(it) }
        var liveInactiveTabs = tabs.count { it.tabId != activeTabId && (it.lastDoc != null || !it.isHibernated) }
        if (estBytes <= budgetBytes && (liveInactiveTabs + 1) <= maxLiveTabs) return

        val candidates = tabs.filter { it.tabId != activeTabId && (it.lastDoc != null || !it.isHibernated) }
            .sortedBy { it.lastActiveMs }
        var changed = false
        for (t in candidates) {
            if (estBytes <= budgetBytes && (liveInactiveTabs + 1) <= maxLiveTabs) break
            estBytes -= estimateTabMemoryBytes(t)
            clearTabHeavyState(t)
            t.isHibernated = true
            liveInactiveTabs--
            changed = true
        }
        if (estBytes > budgetBytes) {
            renderSurface.clearBitmapCache()
            secondarySurface?.clearBitmapCache()
        }
        if (changed) {
            refreshTabStrip()
        }
    }

    private fun togglePaginatedModeForActiveTab() {
        val next = !BrowserPreferences.isPaginatedModeEnabled(this)
        BrowserPreferences.setPaginatedModeEnabled(this, next)
        renderSurface.setPaginatedMode(next)
        updateStatusStrip(activeTab())
    }

    private fun toggleSplitPane(secondaryUrl: String?) {
        isSplitPane = if (secondaryUrl != null) true else !isSplitPane
        secondaryDivider?.visibility = if (isSplitPane) View.VISIBLE else View.GONE
        secondarySurface?.visibility = if (isSplitPane) View.VISIBLE else View.GONE
        if (!isSplitPane) return

        val sec = secondarySurface ?: return
        if (secondaryUrl != null && (secondaryUrl.startsWith("http://", true) || secondaryUrl.startsWith("https://", true))) {
            val dnsMode = BrowserPreferences.getDnsMode(this)
            val useTor = isTorOrOnionActive(secondaryUrl)
            val proxyHost = BrowserPreferences.getSocksProxyHost(this)
            val proxyPort = BrowserPreferences.getSocksProxyPort(this)
            val dwMode = BrowserPreferences.isDarkWebModeEnabled(this)
            val secMode = BrowserPreferences.isSecurityEnhancementEnabled(this)
            val poolTag = when {
                dwMode -> "dw"
                secMode -> "sec"
                activeTab().isIncognito || activeTab().isBurner -> "incog"
                else -> ""
            }
            safeSubmit(netPool) {
                try {
                    val ep = if (useTor) {
                        TorDaemonManager.ensureTorReady(this, 90_000L)
                            ?: throw IOException("Tor not ready")
                    } else {
                        null
                    }
                    val resp = app.networkClient.execute(
                        secondaryUrl,
                        TlsNetworkClient.RequestOptions(
                            dnsMode = dnsMode,
                            useTorProxy = useTor,
                            proxyHost = ep?.first ?: proxyHost,
                            proxyPort = ep?.second ?: proxyPort,
                            customDnsMap = app.mainDb.getEnabledDnsOverrideMap(),
                            tlsPolicy = TlsCompat.TlsPolicy.fromId(BrowserPreferences.getTlsPolicy(this)),
                            httpsOnlyClearnet = secMode,
                            stripReferer = secMode || dwMode,
                            allowDnsFallback = !(secMode || dwMode),
                            isolatedPoolTag = poolTag,
                            timeoutMs = if (useTor || SecurityPolicy.isOnionUrl(secondaryUrl)) 75_000 else 12_000,
                            onTorRequired = {
                                if (BrowserPreferences.isAutoOnionTorEnabled(this@BrowserActivity)) {
                                    TorDaemonManager.ensureTorReady(this@BrowserActivity, 90_000L)
                                } else {
                                    null
                                }
                            }
                        )
                    )
                    val html = String(resp.bodyBytes, extractCharset(resp.contentType))
                    val secDoc = htmlParser.parse(html, resp.finalUrl)
                    mainHandler.post {
                        if (isActivityAlive() && isSplitPane) {
                            sec.renderDocument(secDoc, resp.finalUrl, 0)
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        } else {
            val fallbackDoc = activeTab().lastDoc ?: htmlParser.parse(buildHomeHtml(), "holoweb://home")
            sec.renderDocument(fallbackDoc, activeTab().url, 0)
        }
    }

    private fun openTocForTab(tab: TabState) {
        val doc = tab.lastDoc
        if (doc == null) {
            Toast.makeText(this, R.string.nothing_to_save, Toast.LENGTH_SHORT).show()
            return
        }
        PassiveReconDialog.showTocAndSummary(this, doc) { heading ->
            renderSurface.jumpToText(heading)
        }
    }

    private fun openLiveDomInspector(tab: TabState) {
        val doc = tab.lastDoc
        if (doc == null) {
            Toast.makeText(this, R.string.nothing_to_save, Toast.LENGTH_SHORT).show()
            return
        }
        LiveDomInspectorDialog.show(
            context = this,
            doc = doc,
            onCssInjected = { css ->
                val cur = tab.lastDoc ?: doc
                val updated = cur.copy(stylesCss = cur.stylesCss + "\n" + css)
                tab.lastDoc = updated
                renderSurface.renderDocument(updated, tab.url, renderSurface.scrollY)
            },
            onDomMutated = {
                val cur = tab.lastDoc ?: doc
                renderSurface.renderDocument(cur, tab.url, renderSurface.scrollY)
            }
        )
    }

    private fun executePaletteCommand(cmd: CommandPalette.ParsedCommand) {
        val tab = activeTab()
        when (cmd.command) {
            ":har" -> exportHarSession(cmd.argument.equals("saf", true))
            ":mht" -> saveCurrentTabAsMht(cmd.argument.equals("saf", true))
            ":warc" -> saveCurrentTabAsWarc(cmd.argument.equals("saf", true))
            ":tls", ":pcap-lite" -> TlsDumpDialog.show(
                this,
                darkTheme,
                tab.url,
                tab.lastResponse,
                app.hstsManager,
                BrowserPreferences.isZeroRttAllowed(this)
            )
            ":dns", ":whois" -> DnsWhoisDialog.show(
                this,
                cmd.argument.ifEmpty { SecurityPolicy.extractHost(tab.url) },
                app.dnsResolver,
                app.networkClient,
                netPool
            )
            ":links", ":map" -> PassiveReconDialog.showLinksAndMap(this, tab.lastHtml, tab.lastDoc, tab.url) {
                navigateToUrl(it)
            }
            ":storage" -> {
                val h = cmd.argument.ifEmpty { SecurityPolicy.extractHost(tab.url) }.ifEmpty { "local" }
                StorageInspectorDialog.show(this, h, getCookieScopeHost(h, tab.url), app.mainDb)
            }
            ":toc" -> openTocForTab(tab)
            ":qr" -> QrDialog.show(this, cmd.argument.ifEmpty { tab.url }) { navigateUserInput(it) }
            ":inspect" -> openLiveDomInspector(tab)
            ":ws" -> {
                val streamsSnap = synchronized(tab.detectedStreams) { ArrayList(tab.detectedStreams) }
                WsMonitorDialog.show(this, app.wsMonitor, streamsSnap, app.mainDb, netPool)
            }
            ":hosts", ":headers" -> HeaderRulesDialog.show(
                this,
                app.mainDb,
                SecurityPolicy.extractHost(tab.url).ifEmpty { "*" }
            )
            ":page" -> togglePaginatedModeForActiveTab()
            ":find" -> {
                openFindBar()
                if (cmd.argument.isNotEmpty()) {
                    findEdit.setText(cmd.argument)
                }
            }
            ":split" -> toggleSplitPane(cmd.argument.ifEmpty { null })
            ":hash", ":b64", ":hex" -> HashBase64Dialog.show(this, cmd.argument) { openSafFilePickerForHash() }
            ":burner" -> openNewTab(
                cmd.argument.ifEmpty { "holoweb://home" },
                incognito = true,
                burner = true
            )
            ":media" -> PassiveReconDialog.showMediaExtractor(this, tab.lastHtml, tab.lastDoc, tab.url) { mediaUrl, name ->
                startDownload(mediaUrl, name, "application/octet-stream", -1L)
            }
            ":tor" -> toggleTorProxy()
            ":js" -> {
                val argJs = cmd.argument.lowercase(Locale.US)
                val explicit = when (argJs) {
                    "on", "true", "1", "enable" -> true
                    "off", "false", "0", "disable" -> false
                    else -> null
                }
                toggleJsSandbox(explicit)
            }
            ":source" -> showPageSourceDialog(tab)
            ":diff" -> compareCurrentTabWithArchive()
            ":rss" -> openRssReader(tab)
            ":pins" -> TofuPinsDialog.show(this, app.mainDb)
            ":lan" -> LanBridgeDialog.show(this, tab.url, app.networkClient, netPool) { url -> navigateToUrl(url) }
            ":wayback" -> openWaybackSnapshot(cmd.argument.ifEmpty { tab.url })
            ":scripts" -> UserscriptsDialog.show(this, app.mainDb) { loadTabIntoSurface(activeTab(), forceReload = true) }
            ":log" -> openRequestLog(tab)
            ":profile" -> {
                when (cmd.argument.lowercase(Locale.US)) {
                    "daily" -> applyWorkspaceProfile(BrowserPreferences.WorkspaceProfile.DAILY)
                    "tor" -> applyWorkspaceProfile(BrowserPreferences.WorkspaceProfile.TOR_ISOLATED)
                    "retro" -> applyWorkspaceProfile(BrowserPreferences.WorkspaceProfile.RETRO)
                    else -> showWorkspacePickerDialog()
                }
            }
            ":stack", ":tech" -> TechStackDialog.show(this, tab.url, tab.lastResponse, tab.lastHtml, tab.lastDoc)
            ":sri", ":mixed" -> IntegrityAuditDialog.show(this, tab.url, tab.lastDoc)
            ":ping", ":trace" -> LatencyProbeDialog.show(
                this,
                cmd.argument.ifEmpty { SecurityPolicy.extractHost(tab.url).ifEmpty { tab.url } },
                app.dnsResolver,
                app.networkClient,
                netPool
            )
            ":csv" -> openTableExportDialog(tab, initialJson = false)
            ":json" -> openTableExportDialog(tab, initialJson = true)
            ":code" -> openCodeBlocksDialog(tab)
            ":clipdiff" -> openClipDiffDialog(tab)
            ":screenshot", ":png", ":capture" -> captureFullPagePng()
            ":note" -> toggleNotePanel(forceOpen = true)
            ":eco", ":eink", ":contrast" -> toggleEcoMode()
            ":replay" -> openRequestRepeater("GET", cmd.argument.ifEmpty { tab.url })
            ":redirects" -> {
                if (cmd.argument.isNotEmpty()) {
                    RedirectChainDialog.show(
                        context = this,
                        darkTheme = darkTheme,
                        initialUrl = cmd.argument,
                        existingHops = emptyList(),
                        db = app.mainDb,
                        networkClient = app.networkClient,
                        netPool = netPool,
                        onOpenUrl = { dest -> navigateToUrl(dest) }
                    )
                } else {
                    openRedirectInspector(tab)
                }
            }
            ":pretty", ":tree" -> openPrettyTreeViewer(tab)
            ":md" -> openMarkdownOrTextSource(cmd.argument)
            ":snapshots", ":sessions" -> openWorkspaceSnapshotsDialog()
            ":tts", ":speak" -> openTtsReaderForTab(tab)
            ":tlspolicy" -> {
                val argPolicy = cmd.argument.lowercase(Locale.US)
                val matched = TlsCompat.TlsPolicy.values().firstOrNull { it.id == argPolicy }
                if (matched != null) {
                    BrowserPreferences.setTlsPolicy(this, matched.id)
                    updateStatusStrip(tab)
                    if (!tab.url.startsWith("holoweb://")) loadTabIntoSurface(tab, forceReload = true)
                } else {
                    showTlsPolicyPickerDialog()
                }
            }
            ":fp" -> showFingerprintShieldDialog()
            ":darkweb" -> {
                val argDw = cmd.argument.lowercase(Locale.US)
                val explicit = when (argDw) {
                    "on", "true", "1", "enable" -> true
                    "off", "false", "0", "disable" -> false
                    else -> null
                }
                toggleDarkWebMode(explicit)
            }
            ":security", ":sec", ":harden" -> {
                val argSec = cmd.argument.lowercase(Locale.US)
                val explicit = when (argSec) {
                    "on", "true", "1", "enable" -> true
                    "off", "false", "0", "disable" -> false
                    else -> null
                }
                toggleSecurityEnhancementMode(explicit)
            }
            ":bridges" -> showBridgeConfigDialog()
            else -> {
                val helpHtml = CommandPalette.buildHelpHtml()
                val doc = htmlParser.parse(helpHtml, "holoweb://commands")
                tab.lastHtml = helpHtml
                tab.lastDoc = doc
                renderSurface.renderDocument(doc, "holoweb://commands", 0)
            }
        }
        urlEdit.setText(if (tab.url == "holoweb://home") "" else tab.url)
    }

    private fun openTableExportDialog(tab: TabState, initialJson: Boolean) {
        TableExportDialog.show(this, tab.lastDoc, initialJson) { filename, mimeType, content, isJson ->
            val bytes = content.toByteArray(Charset.forName("UTF-8"))
            if (Build.VERSION.SDK_INT >= 19) {
                launchSafCreateDocument(
                    filename,
                    mimeType,
                    if (isJson) REQ_SAF_EXPORT_JSON else REQ_SAF_EXPORT_CSV,
                    bytes
                )
            } else {
                try {
                    val outDir = File(DownloadStorage.getLegacyDownloadDir(this), "exports").apply { mkdirs() }
                    val file = File(outDir, DownloadStorage.sanitizeFilename(filename))
                    file.writeBytes(bytes)
                    Toast.makeText(this, getString(R.string.backup_saved_fmt, file.name), Toast.LENGTH_LONG).show()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun openCodeBlocksDialog(tab: TabState) {
        CodeBlocksDialog.show(this, tab.lastDoc) { label, codeText ->
            ClipDiffDialog.show(this, label, codeText, tab.lastDoc?.plainText ?: renderSurface.getPlainPageText())
        }
    }

    private fun openClipDiffDialog(tab: TabState) {
        val selected = if (::renderSurface.isInitialized) renderSurface.getSelectedText() else ""
        val pageText = tab.lastDoc?.plainText ?: if (::renderSurface.isInitialized) renderSurface.getPlainPageText() else ""
        val primaryLabel = if (selected.isNotBlank()) "Selected Text" else "Page Text"
        val primaryText = if (selected.isNotBlank()) selected else pageText
        ClipDiffDialog.show(this, primaryLabel, primaryText, pageText)
    }

    private fun captureFullPagePng() {
        if (!::renderSurface.isInitialized) return
        val tab = activeTab()
        val host = SecurityPolicy.extractHost(tab.url).ifEmpty { "holoweb" }
        val maxShotBytes = if (app.deviceProfile.memoryClassMb <= 192) 12 * 1024 * 1024 else 24 * 1024 * 1024
        val bmp = renderSurface.exportFullPageBitmap(maxBytesBudget = maxShotBytes)
        if (bmp == null) {
            Toast.makeText(this, R.string.screenshot_failed, Toast.LENGTH_SHORT).show()
            return
        }
        safeSubmit(downloadPool) {
            var file: File? = null
            var fileBytesLen = 0L
            try {
                val outDir = File(DownloadStorage.getLegacyDownloadDir(this), "screenshots").apply { mkdirs() }
                val name = DownloadStorage.sanitizeFilename("holoweb_${host}_${System.currentTimeMillis()}.png")
                val target = File(outDir, name)
                val ok = java.io.BufferedOutputStream(java.io.FileOutputStream(target), 16384).use { bos ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, bos)
                }
                if (ok && target.exists() && target.length() > 0L) {
                    file = target
                    fileBytesLen = target.length()
                } else {
                    try { target.delete() } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {
            } finally {
                try { bmp.recycle() } catch (_: Throwable) {}
            }
            mainHandler.post {
                if (!isActivityAlive()) return@post
                val savedFile = file
                if (savedFile == null) {
                    Toast.makeText(this, R.string.screenshot_failed, Toast.LENGTH_SHORT).show()
                    return@post
                }
                Toast.makeText(this, getString(R.string.screenshot_saved_fmt, savedFile.name), Toast.LENGTH_LONG).show()
                val dialog = HoloDialogHelper.builder(this, darkTheme)
                    .setTitle(R.string.screenshot_menu)
                    .setMessage("${savedFile.name} (${fileBytesLen / 1024L} KB)")
                    .setPositiveButton(R.string.share_file) { _, _ ->
                        try {
                            val uri = HoloFileProvider.buildUriForFile(this, savedFile)
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "image/png"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(Intent.createChooser(share, savedFile.name))
                        } catch (_: ActivityNotFoundException) {
                            Toast.makeText(this, R.string.share_unavailable, Toast.LENGTH_SHORT).show()
                        }
                    }
                    .setNegativeButton(R.string.close, null)
                if (Build.VERSION.SDK_INT >= 19) {
                    dialog.setNeutralButton(R.string.export_file_btn) { _, _ ->
                        launchSafCreateDocumentFromFile(savedFile.name, "image/png", REQ_SAF_EXPORT_PNG, savedFile)
                    }
                }
                dialog.show()
            }
        }
    }

    private fun buildSiteNotesDockPanel(dp: Float): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(HoloColors.surface(darkTheme))
            visibility = View.GONE
        }
        panel.addView(View(this).apply {
            setBackgroundColor(HoloColors.HOLO_BLUE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxOf(2, (2 * dp).toInt()))
        })

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((8 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (2 * dp).toInt())
        }
        val titleTv = TextView(this).apply {
            text = getString(R.string.site_notes_header_fmt, "global")
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(HoloColors.HOLO_BLUE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        noteHeaderTv = titleTv

        fun makeActionBtn(label: String, color: Int, onClick: () -> Unit): Button {
            return Button(this).apply {
                text = label
                textSize = 10.5f
                setTextColor(color)
                minimumWidth = (44 * dp).toInt()
                minimumHeight = (36 * dp).toInt()
                setOnClickListener { onClick() }
            }
        }

        val copyBtn = makeActionBtn(getString(R.string.copy_code_btn), HoloColors.textPrimary(darkTheme)) {
            val txt = noteEdit?.text?.toString() ?: ""
            if (txt.isNotEmpty()) copyToClipboard(txt)
        }
        val exportBtn = makeActionBtn(".TXT", HoloColors.HOLO_GREEN) {
            val txt = noteEdit?.text?.toString() ?: ""
            if (txt.isBlank()) {
                Toast.makeText(this, R.string.nothing_to_save, Toast.LENGTH_SHORT).show()
            } else {
                try {
                    val dir = File(DownloadStorage.getLegacyDownloadDir(this), "notes").apply { mkdirs() }
                    val file = File(dir, DownloadStorage.sanitizeFilename("note_${currentNoteHost.ifBlank { "global" }}.txt"))
                    file.writeText(txt, Charset.forName("UTF-8"))
                    Toast.makeText(this, getString(R.string.site_notes_exported_fmt, file.name), Toast.LENGTH_LONG).show()
                } catch (_: Throwable) {
                }
            }
        }
        val clearBtn = makeActionBtn(getString(R.string.delete_item), HoloColors.HOLO_ORANGE) {
            suppressNoteWatcher = true
            noteEdit?.setText("")
            suppressNoteWatcher = false
            if (currentNoteHost.isNotEmpty()) {
                app.mainDb.deleteSiteNote(currentNoteHost)
            }
            Toast.makeText(this, R.string.site_notes_cleared, Toast.LENGTH_SHORT).show()
        }
        val closeBtn = makeActionBtn("×", HoloColors.HOLO_BLUE) {
            notePanelLayout?.visibility = View.GONE
            hideKeyboard()
        }

        header.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(copyBtn)
        header.addView(exportBtn)
        header.addView(clearBtn)
        header.addView(closeBtn)
        panel.addView(header)

        val edit = EditText(this).apply {
            hint = getString(R.string.site_notes_hint)
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            textSize = 13f
            minLines = 3
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
            setPadding((8 * dp).toInt(), (6 * dp).toInt(), (8 * dp).toInt(), (6 * dp).toInt())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (suppressNoteWatcher || currentNoteHost.isEmpty()) return
                    app.mainDb.upsertSiteNote(currentNoteHost, s?.toString() ?: "")
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        noteEdit = edit
        val editLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            val m = (6 * dp).toInt()
            setMargins(m, 0, m, m)
        }
        panel.addView(edit, editLp)
        return panel
    }

    private fun syncNotePanelForTab(tab: TabState) {
        val host = SecurityPolicy.extractHost(tab.url).ifEmpty { "global" }
        currentNoteHost = host
        noteHeaderTv?.text = getString(R.string.site_notes_header_fmt, host)
        val saved = app.mainDb.getSiteNote(host)?.noteText ?: ""
        suppressNoteWatcher = true
        noteEdit?.setText(saved)
        suppressNoteWatcher = false
    }

    private fun toggleNotePanel(forceOpen: Boolean = false) {
        val panel = notePanelLayout ?: return
        syncNotePanelForTab(activeTab())
        val show = if (forceOpen) true else panel.visibility != View.VISIBLE
        panel.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            noteEdit?.requestFocus()
        } else {
            hideKeyboard()
        }
    }

    private fun showTextSelectionDialog(word: String, lineText: String) {
        if (!isActivityAlive()) return
        val tab = activeTab()
        val pageHost = SecurityPolicy.extractHost(tab.url).ifEmpty { "*" }
        val options = arrayOf(
            getString(R.string.selection_copy_word),
            getString(R.string.selection_copy_line),
            getString(R.string.selection_find_in_page),
            getString(R.string.selection_compare_clip),
            getString(R.string.selection_lookup_app),
            getString(R.string.selection_create_radix_rule),
            getString(R.string.add_bookmark)
        )
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle("${getString(R.string.selection_dialog_title)}: “${word.take(36)}”")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        copyToClipboard(word)
                        renderSurface.clearTextSelection()
                    }
                    1 -> {
                        copyToClipboard(lineText.ifBlank { word })
                        renderSurface.clearTextSelection()
                    }
                    2 -> {
                        openFindBar()
                        findEdit.setText(word)
                    }
                    3 -> {
                        ClipDiffDialog.show(
                            this,
                            "Selected Text",
                            lineText.ifBlank { word },
                            tab.lastDoc?.plainText ?: renderSurface.getPlainPageText()
                        )
                    }
                    4 -> launchProcessTextLookup(word)
                    5 -> {
                        renderSurface.clearTextSelection()
                        val cleanWord = word.trim()
                        val domainLike = if (cleanWord.contains('.') && !cleanWord.contains(' ')) cleanWord else pageHost
                        val cssGuess = if (cleanWord.isNotEmpty()) "[title*='${cleanWord.take(24).replace("'", "")}']" else ".ad"
                        promptAddRadixRuleForTarget(
                            hostPattern = pageHost,
                            cssSelector = cssGuess,
                            domainCandidate = domainLike
                        )
                    }
                    6 -> {
                        val added = app.mainDb.addBookmark(tab.title.ifEmpty { word }, tab.url)
                        Toast.makeText(this, if (added) R.string.bookmark_added else R.string.bookmark_invalid_url, Toast.LENGTH_SHORT).show()
                        updateBookmarkStar(tab)
                        renderSurface.clearTextSelection()
                    }
                }
            }
            .setNegativeButton(R.string.close) { _, _ ->
                renderSurface.clearTextSelection()
            }
            .show()
    }

    private fun launchProcessTextLookup(word: String) {
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                val processIntent = Intent("android.intent.action.PROCESS_TEXT").apply {
                    type = "text/plain"
                    putExtra("android.intent.extra.PROCESS_TEXT", word)
                    putExtra("android.intent.extra.PROCESS_TEXT_READONLY", true)
                }
                val receivers = packageManager.queryIntentActivities(processIntent, 0)
                if (receivers.isNotEmpty()) {
                    startActivity(Intent.createChooser(processIntent, getString(R.string.selection_lookup_app)))
                    return
                }
            } catch (_: Throwable) {
            }
        }
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, word)
        }
        try {
            startActivity(Intent.createChooser(sendIntent, getString(R.string.selection_lookup_app)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.share_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun shouldEnableEcoMode(): Boolean {
        if (BrowserPreferences.isUltraPowerSaverEnabled(this)) return true
        if (!BrowserPreferences.isAutoLowBatteryEcoEnabled(this)) return false
        return try {
            val batteryStatus = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (batteryStatus != null) {
                val level = batteryStatus.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = batteryStatus.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                val status = batteryStatus.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                val pct = if (scale > 0 && level >= 0) (level * 100) / scale else 100
                !charging && pct <= 15
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun toggleEcoMode(explicit: Boolean? = null) {
        val next = explicit ?: !ecoHighContrast
        BrowserPreferences.setUltraPowerSaverEnabled(this, next)
        ecoHighContrast = next
        HoloColors.isEcoHighContrast = next
        setTheme(if (darkTheme || ecoHighContrast) R.style.HoloWebTheme_Dark else R.style.HoloWebTheme_Light)
        applySystemBars()
        buildLayout()
        loadTabIntoSurface(activeTab())
        Toast.makeText(
            this,
            if (next) R.string.eco_mode_enabled_toast else R.string.eco_mode_disabled_toast,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun toggleDarkWebMode(explicit: Boolean? = null) {
        val next = explicit ?: !BrowserPreferences.isDarkWebModeEnabled(this)
        BrowserPreferences.setDarkWebModeEnabled(this, next)
        app.adBlocker.enabled = BrowserPreferences.isAdblockEnabled(this)
        FingerprintShield.regenerate(BrowserPreferences.getFingerprintNoiseMode(this))

        if (next) {
            LanBridgeServer.stop()
            wipePrivacySessionTraces()
        }
        applyPrivacyWindowFlags()

        val newDark = BrowserPreferences.isDarkTheme(this)
        if (newDark != darkTheme) {
            darkTheme = newDark
            setTheme(if (darkTheme || ecoHighContrast) R.style.HoloWebTheme_Dark else R.style.HoloWebTheme_Light)
            applySystemBars()
            buildLayout()
        }

        if (BrowserPreferences.isTorProxyEnabled(this)) {
            if (TorDaemonManager.resolveEffectiveMode(this) == TorDaemonManager.MODE_BUILT_IN) {
                TorDaemonManager.startInBackground(this)
            }
        } else {
            TorDaemonManager.stopBuiltIn()
        }

        val tab = activeTab()
        updateStatusStrip(tab)
        if (!tab.url.startsWith("holoweb://")) {
            loadTabIntoSurface(tab, forceReload = true)
        }
        Toast.makeText(
            this,
            if (next) R.string.dark_web_enabled_toast else R.string.dark_web_disabled_toast,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun toggleSecurityEnhancementMode(explicit: Boolean? = null) {
        val next = explicit ?: !BrowserPreferences.isSecurityEnhancementEnabled(this)
        BrowserPreferences.setSecurityEnhancementEnabled(this, next)
        app.adBlocker.enabled = BrowserPreferences.isAdblockEnabled(this)
        FingerprintShield.regenerate(BrowserPreferences.getFingerprintNoiseMode(this))

        if (next) {
            LanBridgeServer.stop()
            wipePrivacySessionTraces()
        }
        applyPrivacyWindowFlags()

        val tab = activeTab()
        updateStatusStrip(tab)
        if (!tab.url.startsWith("holoweb://")) {
            loadTabIntoSurface(tab, forceReload = true)
        }
        Toast.makeText(
            this,
            if (next) R.string.security_enhancement_enabled_toast else R.string.security_enhancement_disabled_toast,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showBridgeConfigDialog() {
        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val enableBox = android.widget.CheckBox(this).apply {
            text = getString(R.string.tor_bridges_title)
            isChecked = BrowserPreferences.isTorBridgesEnabled(this@BrowserActivity)
            setTextColor(HoloColors.textPrimary(darkTheme))
        }
        container.addView(enableBox)

        val transportNames = arrayOf(
            "Auto (WebTunnel + obfs4)",
            "obfs4 (Random traffic)",
            "WebTunnel (HTTPS mimic)",
            "Snowflake (WebRTC proxy)",
            "meek (Domain fronting)",
            "conjure (Station relay)"
        )
        val transportIds = org.holo.web.net.TorBridgeConfig.SUPPORTED_TRANSPORTS.toTypedArray()
        val currentTransport = BrowserPreferences.getTorBridgeTransport(this)
        var selectedIdx = transportIds.indexOf(currentTransport).coerceAtLeast(0)

        val spinner = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@BrowserActivity, android.R.layout.simple_spinner_dropdown_item, transportNames)
            setSelection(selectedIdx)
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                    selectedIdx = pos
                }
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            }
        }
        container.addView(spinner)

        val customLabel = TextView(this).apply {
            text = getString(R.string.tor_bridge_lines_title)
            setTextColor(HoloColors.textSecondary(darkTheme))
            setPadding(0, (10 * dp).toInt(), 0, (4 * dp).toInt())
        }
        container.addView(customLabel)

        val linesEdit = EditText(this).apply {
            setText(BrowserPreferences.getTorBridgeLines(this@BrowserActivity))
            hint = getString(R.string.tor_bridge_lines_hint)
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            textSize = 12f
            typeface = Typeface.MONOSPACE
        }
        container.addView(linesEdit)

        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.tor_bridges_title)
            .setView(container)
            .setPositiveButton(R.string.save) { _, _ ->
                val enabled = enableBox.isChecked
                val tr = transportIds[selectedIdx]
                val sanitized = org.holo.web.net.TorBridgeConfig.sanitizeBridgeLines(linesEdit.text.toString()).joinToString("\n")
                BrowserPreferences.setTorBridgesEnabled(this, enabled)
                BrowserPreferences.setTorBridgeTransport(this, tr)
                BrowserPreferences.setTorBridgeLines(this, sanitized)
                TorDaemonManager.restartIfRunning(this)
                updateStatusStrip(activeTab())
                Toast.makeText(
                    this,
                    if (enabled) R.string.tor_bridges_enabled_toast else R.string.tor_bridges_disabled_toast,
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun escapeHtml(raw: String): String {
        return raw.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")
    }

    private fun openRequestRepeater(method: String, initialUrl: String, headers: String = "") {
        val tab = activeTab()
        RequestRepeaterDialog.show(
            context = this,
            darkTheme = darkTheme,
            initialMethod = method,
            initialUrl = if (initialUrl.startsWith("holoweb://")) "" else initialUrl,
            initialHeaders = headers,
            initialBody = "",
            networkClient = app.networkClient,
            db = app.mainDb,
            netPool = netPool,
            onLoadResponseInTab = { url, resp ->
                val raw = String(resp.bodyBytes, extractCharset(resp.contentType))
                val html = if (PrettyCodeFormatter.isStructuredApiResponse(url, resp.contentType, raw)) {
                    PrettyCodeFormatter.prettyHtmlPage(url, raw, PrettyCodeFormatter.detectFormat(url, resp.contentType, raw))
                } else {
                    raw
                }
                val doc = htmlParser.parse(html, url)
                tab.url = url
                tab.title = doc.title.ifEmpty { SecurityPolicy.extractHost(url).ifEmpty { url } }
                tab.lastHtml = html
                tab.lastRawText = raw
                tab.lastContentType = resp.contentType
                tab.lastDoc = doc
                tab.lastResponse = resp
                tab.scrollY = 0
                urlEdit.setText(url)
                renderSurface.renderDocument(doc, url, 0)
                refreshTabStrip()
                updateStatusStrip(tab)
            },
            onOpenPrettyTree = { title, bodyStr, _ ->
                StructuredTreeDialog.show(this, darkTheme, title, "", bodyStr)
            }
        )
    }

    private fun openRedirectInspector(tab: TabState) {
        val existingHops = tab.lastResponse?.redirectHops ?: emptyList()
        RedirectChainDialog.show(
            context = this,
            darkTheme = darkTheme,
            initialUrl = tab.url,
            existingHops = existingHops,
            db = app.mainDb,
            networkClient = app.networkClient,
            netPool = netPool,
            onOpenUrl = { dest -> navigateToUrl(dest) }
        )
    }

    private fun openPrettyTreeViewer(tab: TabState) {
        val raw = tab.lastRawText.ifBlank { tab.lastHtml }
        StructuredTreeDialog.show(
            context = this,
            darkTheme = darkTheme,
            title = tab.url,
            contentType = tab.lastContentType,
            rawText = raw
        )
    }

    private fun openMarkdownOrTextSource(arg: String) {
        val clean = arg.trim()
        if (clean.isNotEmpty()) {
            navigateUserInput(clean)
            return
        }
        val opts = arrayOf(
            getString(R.string.md_reader_open),
            getString(R.string.go)
        )
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.md_reader_menu)
            .setItems(opts) { _, which ->
                if (which == 0) {
                    if (Build.VERSION.SDK_INT >= 19) {
                        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "*/*"
                        }
                        try {
                            startActivityForResult(intent, REQ_SAF_OPEN_MD)
                            return@setItems
                        } catch (_: Throwable) {
                        }
                    }
                    // Fallback for API 10..18: list local .md / .txt files in HoloWeb's internal folders
                    val dir = DownloadStorage.getLegacyDownloadDir(this)
                    val notesDir = File(dir, "notes")
                    val files = (dir.listFiles()?.toList().orEmpty() + notesDir.listFiles()?.toList().orEmpty())
                        .filter { it.isFile && (it.name.endsWith(".md", true) || it.name.endsWith(".txt", true)) }
                    if (files.isEmpty()) {
                        Toast.makeText(this, R.string.nothing_to_save, Toast.LENGTH_SHORT).show()
                    } else {
                        HoloDialogHelper.builder(this, darkTheme)
                            .setTitle(R.string.md_reader_open)
                            .setItems(files.map { it.name }.toTypedArray()) { _, fIdx ->
                                val f = files[fIdx]
                                val txt = try { f.readText(Charset.forName("UTF-8")) } catch (_: Throwable) { "" }
                                val isMd = f.name.endsWith(".md", true)
                                loadMarkdownTextInTab(f.name, txt, "file://${f.absolutePath}", isMd)
                            }
                            .show()
                    }
                } else {
                    focusUrlBar()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun loadMarkdownTextInTab(title: String, rawText: String, sourceUrl: String, isMarkdown: Boolean) {
        val html = if (isMarkdown) {
            MarkdownRenderer.markdownToHtml(title, rawText, sourceUrl)
        } else {
            MarkdownRenderer.plainTextToHtml(title, rawText)
        }
        val tab = activeTab()
        val doc = htmlParser.parse(html, sourceUrl)
        tab.url = sourceUrl
        tab.title = title.ifEmpty { "Document" }
        tab.lastHtml = html
        tab.lastRawText = rawText
        tab.lastContentType = if (isMarkdown) "text/markdown" else "text/plain"
        tab.lastDoc = doc
        tab.scrollY = 0
        urlEdit.setText(sourceUrl)
        renderSurface.setReaderMode(false)
        renderSurface.renderDocument(doc, sourceUrl, 0)
        refreshTabStrip()
        updateStatusStrip(tab)
    }

    private fun openWorkspaceSnapshotsDialog() {
        val payloadObj = JSONObject().apply {
            val idx = tabs.indexOfFirst { it.tabId == activeTabId }.coerceAtLeast(0)
            put("activeIndex", idx)
            val arr = JSONArray()
            for (t in tabs) {
                arr.put(JSONObject().apply {
                    put("url", t.url)
                    put("title", t.title)
                    put("scrollY", t.scrollY)
                    put("isIncognito", t.isIncognito)
                    put("isReaderMode", t.isReaderMode)
                    put("renderMode", t.renderMode)
                })
            }
            put("tabs", arr)
        }
        WorkspaceSnapshotsDialog.show(
            context = this,
            darkTheme = darkTheme,
            db = app.mainDb,
            currentTabsJson = payloadObj.toString(),
            currentTabCount = tabs.size,
            onRestoreSnapshot = { snap ->
                restoreTabsFromSnapshot(snap)
            }
        )
    }

    private fun restoreTabsFromSnapshot(snap: HoloDatabaseHelper.TabSnapshotEntry) {
        try {
            val root = JSONObject(snap.tabsJson)
            val arr = root.optJSONArray("tabs") ?: return
            if (arr.length() == 0) return
            cancelActiveLoad()
            tabs.clear()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                tabs.add(
                    TabState(
                        tabId = UUID.randomUUID().toString(),
                        url = o.optString("url", "holoweb://home"),
                        title = o.optString("title", "HoloWeb"),
                        scrollY = o.optInt("scrollY", 0),
                        isIncognito = o.optBoolean("isIncognito", false),
                        isReaderMode = o.optBoolean("isReaderMode", false),
                        renderMode = o.optInt("renderMode", 0)
                    )
                )
            }
            if (tabs.isEmpty()) {
                tabs.add(TabState(UUID.randomUUID().toString(), "holoweb://home", "HoloWeb"))
            }
            val activeIdx = root.optInt("activeIndex", 0).coerceIn(0, tabs.size - 1)
            activeTabId = tabs[activeIdx].tabId
            persistTabs()
            refreshTabStrip()
            loadTabIntoSurface(activeTab(), forceReload = true)
            Toast.makeText(this, getString(R.string.snapshots_restored_fmt, snap.name), Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }

    private fun openTtsReaderForTab(tab: TabState) {
        val manager = ttsManager ?: HoloTtsManager(this).also { ttsManager = it }
        val text = tab.lastDoc?.plainText?.ifBlank { null }
            ?: if (::renderSurface.isInitialized) renderSurface.getPlainPageText() else ""
        TtsPlayerDialog.show(
            context = this,
            darkTheme = darkTheme,
            ttsManager = manager,
            articleTitle = tab.title.ifEmpty { tab.url },
            readableText = text,
            langTag = langTag
        )
    }

    private fun showTlsPolicyPickerDialog() {
        val policies = TlsCompat.TlsPolicy.values()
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
                val tab = activeTab()
                updateStatusStrip(tab)
                if (!tab.url.startsWith("holoweb://")) {
                    loadTabIntoSurface(tab, forceReload = true)
                }
            }
            .show()
    }

    private fun showFingerprintShieldDialog() {
        val modes = arrayOf(
            FingerprintShield.MODE_OFF,
            FingerprintShield.MODE_STANDARD,
            FingerprintShield.MODE_RANDOM
        )
        val labels = arrayOf(
            getString(R.string.fp_mode_off),
            getString(R.string.fp_mode_standard),
            getString(R.string.fp_mode_random)
        )
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.fp_shield_title)
            .setItems(labels) { _, which ->
                BrowserPreferences.setFingerprintNoiseMode(this, modes[which])
                val profile = FingerprintShield.regenerate(modes[which])
                Toast.makeText(
                    this,
                    "${getString(R.string.fp_regen_toast)} (${profile.screenWidth}x${profile.screenHeight})",
                    Toast.LENGTH_SHORT
                ).show()
                updateStatusStrip(activeTab())
            }
            .show()
    }

    private fun showImageContextMenu(imageUrl: String, altText: String) {
        val imgHost = SecurityPolicy.extractHost(imageUrl)
        val pageHost = SecurityPolicy.extractHost(activeTab().url).ifEmpty { "*" }
        val choices = arrayOf(
            getString(R.string.open_in_new_tab),
            getString(R.string.copy_url),
            getString(R.string.download_link),
            getString(R.string.radix_block_rule_add)
        )
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(altText.ifBlank { imgHost.ifBlank { imageUrl.take(48) } })
            .setItems(choices) { _, which ->
                when (which) {
                    0 -> openNewTab(imageUrl, incognito = false)
                    1 -> copyToClipboard(imageUrl)
                    2 -> {
                        val name = imageUrl.substringAfterLast('/').substringBefore('?').ifEmpty { "image.png" }
                        startDownload(imageUrl, name, "image/*", -1L)
                    }
                    3 -> promptAddRadixRuleForTarget(
                        hostPattern = pageHost,
                        cssSelector = "img[src*='${imgHost.ifEmpty { imageUrl.substringAfterLast('/').take(32) }}']",
                        domainCandidate = imgHost
                    )
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun promptAddRadixRuleForTarget(
        hostPattern: String,
        cssSelector: String,
        domainCandidate: String
    ) {
        val opts = ArrayList<Pair<String, () -> Unit>>()
        if (cssSelector.isNotBlank()) {
            opts.add("${getString(R.string.block_element_css_choice)}: $cssSelector" to {
                addCustomCssBlockRule(hostPattern, cssSelector)
            })
        }
        if (domainCandidate.isNotBlank() && domainCandidate != "*") {
            opts.add("${getString(R.string.block_host_url_choice)}: $domainCandidate" to {
                blockHostInRadix(domainCandidate)
            })
        }
        if (opts.isEmpty()) return
        HoloDialogHelper.builder(this, darkTheme)
            .setTitle(R.string.radix_block_rule_add)
            .setItems(opts.map { it.first }.toTypedArray()) { _, which ->
                opts[which].second.invoke()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun blockHostInRadix(host: String) {
        val clean = host.trim().lowercase(Locale.US)
        if (clean.isEmpty()) return
        app.mainDb.addCustomBlockRule("*", "url", clean, true)
        app.adBlocker.addCustomDomain(clean)
        Toast.makeText(this, getString(R.string.radix_rule_added_fmt, clean), Toast.LENGTH_SHORT).show()
        updateStatusStrip(activeTab())
    }

    private fun addCustomCssBlockRule(hostPattern: String, selector: String) {
        val cleanSel = selector.trim()
        if (cleanSel.isEmpty()) return
        app.mainDb.addCustomBlockRule(hostPattern, "css", cleanSel, true)
        val tab = activeTab()
        val curDoc = tab.lastDoc
        if (curDoc != null) {
            val updated = curDoc.copy(stylesCss = curDoc.stylesCss + "\n$cleanSel { display: none !important; }")
            tab.lastDoc = updated
            renderSurface.renderDocument(updated, tab.url, renderSurface.scrollY)
        }
        Toast.makeText(this, getString(R.string.radix_rule_added_fmt, cleanSel), Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) {
            Api33BackHelper.unregister(this, backInvokedCallback)
        }
        backInvokedCallback = null
        cancelActiveLoad()
        torStatusListener?.let { TorDaemonManager.removeListener(it) }
        torStatusListener = null
        ttsManager?.shutdown()
        ttsManager = null
        if (::app.isInitialized) {
            if (app.onTrimMemoryHook === trimMemoryHookRef) app.onTrimMemoryHook = null
            if (app.onClearCachesHook === clearCachesHookRef) app.onClearCachesHook = null
        }
        trimMemoryHookRef = null
        clearCachesHookRef = null
        pendingSafBytes = null
        pendingSafFile = null
        mainHandler.removeCallbacksAndMessages(null)
        if (::renderSurface.isInitialized) {
            renderSurface.releaseForDestroy()
        }
        secondarySurface?.releaseForDestroy()
        for (t in tabs) {
            clearTabHeavyState(t)
        }
        netPool.shutdownNow()
        imgPool.shutdownNow()
        downloadPool.shutdownNow()
        super.onDestroy()
    }
}
