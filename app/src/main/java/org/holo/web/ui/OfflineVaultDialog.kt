/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.i18n.HoloTypefaceCache
import org.holo.web.i18n.LocaleManager
import org.holo.web.storage.HoloDatabaseHelper
import org.holo.web.storage.VaultSearchIndex
import java.io.File

object OfflineVaultDialog {

    fun show(
        context: Context,
        db: HoloDatabaseHelper,
        searchIndex: VaultSearchIndex? = null,
        onShareArchive: ((HoloDatabaseHelper.OfflineArchiveEntry) -> Unit)? = null,
        onDiffArchive: ((HoloDatabaseHelper.OfflineArchiveEntry) -> Unit)? = null,
        onOpenArchive: (HoloDatabaseHelper.OfflineArchiveEntry) -> Unit
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val langTag = LocaleManager.getSavedLanguage(context)
        val uiFont = HoloTypefaceCache.getUiTypeface(langTag)
        val dp = context.resources.displayMetrics.density
        val activeIndex = searchIndex ?: VaultSearchIndex(context)
        activeIndex.ensureLoaded()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (10 * dp).toInt()
            setPadding(p, p, p, p)
        }

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val searchBox = EditText(context).apply {
            hint = context.getString(R.string.vault_search_hint)
            setHintTextColor(HoloColors.textSecondary(dark))
            setTextColor(HoloColors.textPrimary(dark))
            textSize = 14f
            typeface = uiFont
            setSingleLine(true)
            setBgCompat(HoloEditTextDrawable(dp, dark))
            setPadding((6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
        }
        val reindexBtn = Button(context).apply {
            text = context.getString(R.string.vault_reindex_btn)
            textSize = 11f
            setTextColor(HoloColors.HOLO_BLUE)
        }
        topBar.addView(searchBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(reindexBtn)

        val statsTv = TextView(context).apply {
            textSize = 11f
            typeface = uiFont
            setTextColor(HoloColors.textSecondary(dark))
            setPadding((2 * dp).toInt(), (4 * dp).toInt(), 0, (4 * dp).toInt())
        }

        val emptyTv = TextView(context).apply {
            text = context.getString(R.string.vault_empty)
            gravity = Gravity.CENTER
            textSize = 14f
            typeface = uiFont
            setTextColor(HoloColors.textSecondary(dark))
            setPadding((12 * dp).toInt(), (24 * dp).toInt(), (12 * dp).toInt(), (24 * dp).toInt())
        }
        val listView = ListView(context).apply {
            divider = android.graphics.drawable.ColorDrawable(HoloColors.divider(dark))
            dividerHeight = maxOf(1, dp.toInt())
        }
        var currentEntries: List<HoloDatabaseHelper.OfflineArchiveEntry> = emptyList()
        val snippetsById = HashMap<Long, String>()

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = currentEntries.size
            override fun getItem(position: Int): Any = currentEntries[position]
            override fun getItemId(position: Int): Long = currentEntries[position].id

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setBgCompat(HoloButtonDrawable())
                    val padH = (10 * dp).toInt()
                    val padV = (8 * dp).toInt()
                    setPadding(padH, padV, padH, padV)
                    minimumHeight = (50 * dp).toInt()
                    addView(TextView(context).apply {
                        tag = "title"
                        textSize = 14f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(TextView(context).apply {
                        tag = "meta"
                        textSize = 12f
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, (2 * dp).toInt(), 0, 0)
                    })
                }
                val entry = currentEntries[position]
                val titleTv = row.findViewWithTag<TextView>("title")
                val metaTv = row.findViewWithTag<TextView>("meta")
                titleTv.text = entry.title.ifEmpty { entry.url }
                titleTv.typeface = Typeface.create(uiFont, Typeface.BOLD)
                titleTv.setTextColor(HoloColors.textPrimary(dark))
                val fmtTag = if (entry.filePath.endsWith(".warc", ignoreCase = true)) "WARC" else "MHT"
                val snippet = snippetsById[entry.id]
                metaTv.text = if (!snippet.isNullOrBlank()) {
                    "[$fmtTag] ${maxOf(1L, entry.byteSize / 1024)} KB · $snippet"
                } else {
                    "[$fmtTag] ${maxOf(1L, entry.byteSize / 1024)} KB · ${entry.url}"
                }
                metaTv.typeface = uiFont
                metaTv.setTextColor(HoloColors.HOLO_BLUE)
                return row
            }
        }
        listView.adapter = adapter

        fun refresh(query: String) {
            snippetsById.clear()
            val trimmed = query.trim()
            if (trimmed.isEmpty()) {
                currentEntries = db.searchOfflineArchives("")
            } else {
                val merged = LinkedHashMap<Long, HoloDatabaseHelper.OfflineArchiveEntry>()
                val hits = activeIndex.search(trimmed, limit = 50)
                for (hit in hits) {
                    val entry = db.getOfflineArchiveById(hit.archiveId)
                    if (entry != null) {
                        merged[entry.id] = entry
                        if (hit.snippet.isNotBlank()) {
                            snippetsById[entry.id] = "[#${hit.score}] ${hit.snippet}"
                        }
                    }
                }
                for (ftsEntry in db.searchOfflineArchives(trimmed)) {
                    if (!merged.containsKey(ftsEntry.id)) {
                        merged[ftsEntry.id] = ftsEntry
                    }
                }
                currentEntries = merged.values.toList()
            }
            statsTv.text = context.getString(
                R.string.vault_index_stats_fmt,
                activeIndex.getIndexedCount(),
                activeIndex.getTermCount()
            )
            adapter.notifyDataSetChanged()
            emptyTv.visibility = if (currentEntries.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (currentEntries.isEmpty()) View.GONE else View.VISIBLE
        }
        refresh("")

        reindexBtn.setOnClickListener {
            val count = activeIndex.rebuildFromDatabase(db)
            refresh(searchBox.text?.toString() ?: "")
            Toast.makeText(context, context.getString(R.string.vault_reindexed_fmt, count), Toast.LENGTH_SHORT).show()
        }

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refresh(s?.toString() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        val maxListH = minOf((240 * dp).toInt(), (context.resources.displayMetrics.heightPixels * 0.42f).toInt().coerceAtLeast((110 * dp).toInt()))
        root.addView(topBar)
        root.addView(statsTv)
        root.addView(emptyTv)
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH))

        val dialog = HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.offline_vault)
            .setView(root)
            .setNegativeButton(R.string.close, null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in currentEntries.indices) {
                dialog.dismiss()
                onOpenArchive(currentEntries[position])
            }
        }
        listView.setOnItemLongClickListener { _, _, position, _ ->
            if (position in currentEntries.indices) {
                val target = currentEntries[position]
                val actionLabels = ArrayList<String>()
                val actionRunners = ArrayList<() -> Unit>()
                actionLabels.add(context.getString(R.string.open_file))
                actionRunners.add {
                    dialog.dismiss()
                    onOpenArchive(target)
                }
                if (onDiffArchive != null) {
                    actionLabels.add(context.getString(R.string.page_diff_title))
                    actionRunners.add {
                        dialog.dismiss()
                        onDiffArchive(target)
                    }
                }
                if (onShareArchive != null) {
                    actionLabels.add(context.getString(R.string.export_mht))
                    actionRunners.add {
                        dialog.dismiss()
                        onShareArchive(target)
                    }
                }
                actionLabels.add(context.getString(R.string.delete_item))
                actionRunners.add {
                    try { File(target.filePath).delete() } catch (_: Throwable) {}
                    db.deleteOfflineArchive(target.id)
                    activeIndex.removeDocument(target.id)
                    refresh(searchBox.text?.toString() ?: "")
                }

                HoloDialogHelper.builder(context, dark)
                    .setTitle(target.title.ifEmpty { target.url })
                    .setItems(actionLabels.toTypedArray()) { _, which ->
                        if (which in actionRunners.indices) actionRunners[which]()
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
            true
        }
        dialog.show()
    }
}
