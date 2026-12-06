/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.inspector

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.security.SecurityPolicy
import org.holo.web.storage.HoloDatabaseHelper
import org.holo.web.ui.HoloColors
import org.holo.web.ui.HoloDialogHelper
import org.holo.web.ui.HoloEditTextDrawable
import org.holo.web.ui.setBgCompat

/**
 * Live Cookie & LocalStorage Inspector (:storage).
 * Supports editing, deleting, adding, and locking (read-only) cookies and localStorage entries.
 */
object StorageInspectorDialog {

    fun getLockPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences("holo_storage_locks", Context.MODE_PRIVATE)

    fun isLocalStorageLocked(context: Context, host: String, key: String): Boolean {
        val safeHost = SecurityPolicy.sanitizePrefsSuffix(host.ifEmpty { "local" })
        return getLockPrefs(context).getBoolean("ls::$safeHost::$key", false) ||
            getLockPrefs(context).getBoolean("ls::$host::$key", false)
    }

    fun setLocalStorageLocked(context: Context, host: String, key: String, locked: Boolean) {
        val safeHost = SecurityPolicy.sanitizePrefsSuffix(host.ifEmpty { "local" })
        getLockPrefs(context).edit().putBoolean("ls::$safeHost::$key", locked).apply()
    }

    fun isCookieLocked(context: Context, scopeTopSite: String, host: String, name: String): Boolean {
        val safeScope = SecurityPolicy.sanitizePrefsSuffix(scopeTopSite)
        val safeHost = SecurityPolicy.sanitizePrefsSuffix(host)
        return getLockPrefs(context).getBoolean("ck::$safeScope::$safeHost::$name", false) ||
            getLockPrefs(context).getBoolean("ck::$scopeTopSite::$host::$name", false)
    }

    fun setCookieLocked(context: Context, scopeTopSite: String, host: String, name: String, locked: Boolean) {
        val safeScope = SecurityPolicy.sanitizePrefsSuffix(scopeTopSite)
        val safeHost = SecurityPolicy.sanitizePrefsSuffix(host)
        getLockPrefs(context).edit().putBoolean("ck::$safeScope::$safeHost::$name", locked).apply()
    }

    fun show(
        context: Context,
        host: String,
        scopeTopSite: String,
        db: HoloDatabaseHelper
    ) {
        val cleanHost = host.ifEmpty { "local" }
        val safeHostSuffix = SecurityPolicy.sanitizePrefsSuffix(cleanHost)
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density
        val lsPrefs = context.getSharedPreferences("holo_js_ls_$safeHostSuffix", Context.MODE_PRIVATE)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.surface(dark))
        }

        val addRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val newKeyEdit = EditText(context).apply {
            hint = "Key / Cookie"
            setSingleLine(true)
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }
        val newValEdit = EditText(context).apply {
            hint = "Value"
            setSingleLine(true)
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }
        val addLsBtn = Button(context).apply {
            text = "+LS"
            setTextColor(HoloColors.HOLO_BLUE)
        }
        addRow.addView(newKeyEdit, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addRow.addView(newValEdit, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addRow.addView(addLsBtn)
        root.addView(addRow)

        val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(context).apply { addView(listCol) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (310 * dp).toInt()))

        fun refreshList() {
            listCol.removeAllViews()
            val cookies = db.getCookiesForHost(cleanHost, scopeTopSite)
            val ckHdr = TextView(context).apply {
                text = "COOKIES (${cookies.size}) — $cleanHost"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(HoloColors.HOLO_BLUE)
                setPadding(0, (8 * dp).toInt(), 0, (4 * dp).toInt())
            }
            listCol.addView(ckHdr)

            for (ck in cookies) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
                    setBackgroundColor(HoloColors.cardBg(dark))
                }
                val title = TextView(context).apply {
                    text = "${ck.name} = ${ck.value}"
                    textSize = 12f
                    typeface = Typeface.MONOSPACE
                    setTextColor(HoloColors.textPrimary(dark))
                }
                val ctrl = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                val lockBox = CheckBox(context).apply {
                    text = "Lock"
                    isChecked = isCookieLocked(context, scopeTopSite, ck.hostDomain, ck.name)
                    setTextColor(HoloColors.textSecondary(dark))
                    setOnCheckedChangeListener { _, chk ->
                        setCookieLocked(context, scopeTopSite, ck.hostDomain, ck.name, chk)
                    }
                }
                val editBtn = Button(context).apply {
                    text = "Edit"
                    setTextColor(HoloColors.HOLO_BLUE)
                    setOnClickListener {
                        if (isCookieLocked(context, scopeTopSite, ck.hostDomain, ck.name)) {
                            Toast.makeText(context, "Locked (read-only)", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        promptEditValue(context, dark, ck.name, ck.value) { newVal ->
                            db.upsertCookieValue(ck.hostDomain, ck.path, ck.name, newVal, scopeTopSite)
                            refreshList()
                        }
                    }
                }
                val delBtn = Button(context).apply {
                    text = "Del"
                    setTextColor(HoloColors.HOLO_RED)
                    setOnClickListener {
                        if (isCookieLocked(context, scopeTopSite, ck.hostDomain, ck.name)) {
                            Toast.makeText(context, "Unlock before deleting", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        db.deleteCookieEntry(ck.hostDomain, ck.path, ck.name, scopeTopSite)
                        refreshList()
                    }
                }
                ctrl.addView(lockBox)
                ctrl.addView(editBtn)
                ctrl.addView(delBtn)
                row.addView(title)
                row.addView(ctrl)
                listCol.addView(row)
            }

            val allLs = lsPrefs.all
            val lsHdr = TextView(context).apply {
                text = "LOCALSTORAGE (${allLs.size}) — $cleanHost"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(HoloColors.HOLO_GREEN)
                setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
            }
            listCol.addView(lsHdr)

            for ((k, v) in allLs) {
                val valStr = v?.toString() ?: ""
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
                    setBackgroundColor(HoloColors.cardBg(dark))
                }
                val title = TextView(context).apply {
                    text = "$k = $valStr"
                    textSize = 12f
                    typeface = Typeface.MONOSPACE
                    setTextColor(HoloColors.textPrimary(dark))
                }
                val ctrl = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                val lockBox = CheckBox(context).apply {
                    text = "Lock"
                    isChecked = isLocalStorageLocked(context, cleanHost, k)
                    setTextColor(HoloColors.textSecondary(dark))
                    setOnCheckedChangeListener { _, chk ->
                        setLocalStorageLocked(context, cleanHost, k, chk)
                    }
                }
                val editBtn = Button(context).apply {
                    text = "Edit"
                    setTextColor(HoloColors.HOLO_BLUE)
                    setOnClickListener {
                        if (isLocalStorageLocked(context, cleanHost, k)) {
                            Toast.makeText(context, "Locked (read-only)", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        promptEditValue(context, dark, k, valStr) { newVal ->
                            lsPrefs.edit().putString(k, newVal).apply()
                            refreshList()
                        }
                    }
                }
                val delBtn = Button(context).apply {
                    text = "Del"
                    setTextColor(HoloColors.HOLO_RED)
                    setOnClickListener {
                        if (isLocalStorageLocked(context, cleanHost, k)) {
                            Toast.makeText(context, "Unlock before deleting", Toast.LENGTH_SHORT).show()
                            return@setOnClickListener
                        }
                        lsPrefs.edit().remove(k).apply()
                        refreshList()
                    }
                }
                ctrl.addView(lockBox)
                ctrl.addView(editBtn)
                ctrl.addView(delBtn)
                row.addView(title)
                row.addView(ctrl)
                listCol.addView(row)
            }
        }

        addLsBtn.setOnClickListener {
            val k = newKeyEdit.text.toString().trim()
            val v = newValEdit.text.toString()
            if (k.isNotEmpty()) {
                lsPrefs.edit().putString(k, v).apply()
                newKeyEdit.setText("")
                newValEdit.setText("")
                refreshList()
            }
        }

        refreshList()

        HoloDialogHelper.builder(context, dark)
            .setTitle("Cookie & Storage Inspector (:storage)")
            .setView(root)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun promptEditValue(
        context: Context,
        dark: Boolean,
        key: String,
        currentValue: String,
        onSave: (String) -> Unit
    ) {
        val dp = context.resources.displayMetrics.density
        val edit = EditText(context).apply {
            setText(currentValue)
            setTextColor(HoloColors.textPrimary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }
        HoloDialogHelper.builder(context, dark)
            .setTitle("Edit: $key")
            .setView(edit)
            .setPositiveButton(R.string.save) { _, _ -> onSave(edit.text.toString()) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
