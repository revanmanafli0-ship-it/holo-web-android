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

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.Window
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.i18n.LocaleManager

class AboutActivity : Activity() {

    override fun attachBaseContext(newBase: Context) {
        val lang = LocaleManager.getSavedLanguage(newBase)
        super.attachBaseContext(LocaleManager.applyLocale(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val darkTheme = BrowserPreferences.isDarkTheme(this)
        setTheme(if (darkTheme) R.style.HoloWebTheme_Dark else R.style.HoloWebTheme_Light)
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)

        val langTag = LocaleManager.getSavedLanguage(this)
        applySystemBars(darkTheme)

        val screen = AboutScreen(this)
        val view = screen.buildView { finish() }
        setContentView(view)
        LocaleManager.applyRtlMirrorIfNeeded(view, langTag)
    }

    @Suppress("DEPRECATION")
    private fun applySystemBars(darkTheme: Boolean) {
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
}
