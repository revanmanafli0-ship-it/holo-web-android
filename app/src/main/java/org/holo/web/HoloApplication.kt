/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web

import android.app.Application
import android.content.Context
import androidx.multidex.MultiDex
import org.holo.web.adblock.DomainRadixBlocker
import org.holo.web.engine.HoloRelayClient
import org.holo.web.engine.UrlRewriteEngine
import org.holo.web.i18n.HoloTypefaceCache
import org.holo.web.i18n.LocaleManager
import org.holo.web.net.AltProtocolClient
import org.holo.web.net.EncryptedDnsResolver
import org.holo.web.net.TlsNetworkClient
import org.holo.web.net.WebSocketSseMonitor
import org.holo.web.security.HstsPolicyManager
import org.holo.web.storage.HoloDatabaseHelper
import org.holo.web.storage.VaultSearchIndex

class HoloApplication : Application() {

    lateinit var deviceProfile: DeviceProfile
        private set
    lateinit var mainDb: HoloDatabaseHelper
        private set
    lateinit var adBlocker: DomainRadixBlocker
        private set
    lateinit var dnsResolver: EncryptedDnsResolver
        private set
    lateinit var networkClient: TlsNetworkClient
        private set
    lateinit var altProtocolClient: AltProtocolClient
        private set
    lateinit var hstsManager: HstsPolicyManager
        private set
    lateinit var wsMonitor: WebSocketSseMonitor
        private set
    lateinit var relayClient: HoloRelayClient
        private set
    lateinit var rewriteEngine: UrlRewriteEngine
        private set
    lateinit var vaultSearchIndex: VaultSearchIndex
        private set

    var onTrimMemoryHook: ((Int) -> Unit)? = null
    var onClearCachesHook: (() -> Unit)? = null

    override fun attachBaseContext(base: Context) {
        val lang = LocaleManager.getSavedLanguage(base)
        super.attachBaseContext(LocaleManager.applyLocale(base, lang))
        MultiDex.install(this)
    }

    override fun onCreate() {
        super.onCreate()
        HoloTypefaceCache.init(this)
        deviceProfile = DeviceProfile.detect(this)
        mainDb = HoloDatabaseHelper(this)
        adBlocker = DomainRadixBlocker().apply {
            enabled = BrowserPreferences.isAdblockEnabled(this@HoloApplication)
            setCustomDomains(mainDb.getEnabledUrlBlockDomains())
        }
        dnsResolver = EncryptedDnsResolver()
        hstsManager = HstsPolicyManager()
        networkClient = TlsNetworkClient(dnsResolver, adBlocker)
        altProtocolClient = AltProtocolClient(dnsResolver)
        wsMonitor = WebSocketSseMonitor(dnsResolver)
        relayClient = HoloRelayClient(networkClient)
        rewriteEngine = UrlRewriteEngine(mainDb)
        vaultSearchIndex = VaultSearchIndex(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= 10) {
            onTrimMemoryHook?.invoke(level)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        onTrimMemoryHook?.invoke(15)
    }
}
