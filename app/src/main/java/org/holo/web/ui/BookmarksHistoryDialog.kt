/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.i18n.HoloTypefaceCache
import org.holo.web.i18n.LocaleManager
import org.holo.web.storage.HoloDatabaseHelper
import java.text.DateFormat
import java.util.Date

object BookmarksHistoryDialog {

    private fun copyUrl(context: Context, url: String) {
        if (Build.VERSION.SDK_INT >= 11) {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("URL", url))
        } else {
            @Suppress("DEPRECATION")
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
            cm?.text = url
        }
        Toast.makeText(context, R.string.url_copied, Toast.LENGTH_SHORT).show()
    }

    private fun shareUrl(context: Context, title: String, url: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, url)
        }
        try {
            context.startActivity(Intent.createChooser(sendIntent, context.getString(R.string.share_url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.share_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    fun showBookmarks(
        context: Context,
        db: HoloDatabaseHelper,
        onOpenInNewTab: ((String) -> Unit)? = null,
        onBookmarksChanged: (() -> Unit)? = null,
        onOpenUrl: (String) -> Unit
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val langTag = LocaleManager.getSavedLanguage(context)
        val dp = context.resources.displayMetrics.density
        val uiTypeface = HoloTypefaceCache.getUiTypeface(langTag)

        val items = ArrayList<HoloDatabaseHelper.BookmarkEntry>()
        items.addAll(db.searchBookmarks(""))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (8 * dp).toInt()
            setPadding(p, p, p, 0)
        }

        val searchBox = EditText(context).apply {
            hint = context.getString(R.string.search_bookmarks_hint)
            setHintTextColor(HoloColors.textSecondary(dark))
            setTextColor(HoloColors.textPrimary(dark))
            textSize = 14f
            typeface = uiTypeface
            setSingleLine(true)
            setBgCompat(HoloEditTextDrawable(dp, dark))
            setPadding((6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
        }

        val container = FrameLayout(context)
        val listView = ListView(context).apply {
            divider = android.graphics.drawable.ColorDrawable(HoloColors.divider(dark))
            dividerHeight = maxOf(1, dp.toInt())
        }

        val emptyTv = TextView(context).apply {
            text = context.getString(R.string.bookmarks_empty)
            textSize = 14f
            typeface = uiTypeface
            setTextColor(HoloColors.textSecondary(dark))
            gravity = Gravity.CENTER
            setPadding((16 * dp).toInt(), (32 * dp).toInt(), (16 * dp).toInt(), (32 * dp).toInt())
            visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        }

        class BookmarkAdapter : BaseAdapter() {
            override fun getCount(): Int = items.size
            override fun getItem(position: Int): Any = items[position]
            override fun getItemId(position: Int): Long = items[position].id

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setBgCompat(HoloButtonDrawable())
                    val padH = (12 * dp).toInt()
                    val padV = (10 * dp).toInt()
                    setPadding(padH, padV, padH, padV)
                    minimumHeight = (52 * dp).toInt()
                    addView(TextView(context).apply {
                        tag = "title"
                        textSize = 14.5f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(TextView(context).apply {
                        tag = "url"
                        textSize = 12f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, (2 * dp).toInt(), 0, 0)
                    })
                }

                val item = items[position]
                val titleTv = row.findViewWithTag<TextView>("title")
                val urlTv = row.findViewWithTag<TextView>("url")

                titleTv.text = item.title.ifEmpty { item.url }
                titleTv.typeface = Typeface.create(uiTypeface, Typeface.BOLD)
                titleTv.setTextColor(HoloColors.textPrimary(dark))

                urlTv.text = item.url
                urlTv.typeface = uiTypeface
                urlTv.setTextColor(HoloColors.HOLO_BLUE)
                return row
            }
        }

        val adapter = BookmarkAdapter()
        listView.adapter = adapter
        container.addView(listView)
        container.addView(emptyTv)

        val maxListH = minOf((280 * dp).toInt(), (context.resources.displayMetrics.heightPixels * 0.45f).toInt().coerceAtLeast((120 * dp).toInt()))
        root.addView(searchBox)
        root.addView(container, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH))

        var dialog: AlertDialog? = null

        fun refreshList() {
            items.clear()
            items.addAll(db.searchBookmarks(searchBox.text?.toString() ?: ""))
            adapter.notifyDataSetChanged()
            emptyTv.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
            onBookmarksChanged?.invoke()
        }

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                items.clear()
                items.addAll(db.searchBookmarks(s?.toString() ?: ""))
                adapter.notifyDataSetChanged()
                emptyTv.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                listView.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in items.indices) {
                dialog?.dismiss()
                onOpenUrl(items[position].url)
            }
        }

        listView.setOnItemLongClickListener { _, _, position, _ ->
            if (position in items.indices) {
                val target = items[position]
                val options = if (onOpenInNewTab != null) {
                    arrayOf(
                        context.getString(R.string.open_file),
                        context.getString(R.string.open_in_new_tab),
                        context.getString(R.string.edit_bookmark),
                        context.getString(R.string.copy_url),
                        context.getString(R.string.share_url),
                        context.getString(R.string.delete_item)
                    )
                } else {
                    arrayOf(
                        context.getString(R.string.open_file),
                        context.getString(R.string.edit_bookmark),
                        context.getString(R.string.copy_url),
                        context.getString(R.string.share_url),
                        context.getString(R.string.delete_item)
                    )
                }

                HoloDialogHelper.builder(context, dark)
                    .setTitle(target.title.ifEmpty { target.url })
                    .setItems(options) { _, which ->
                        val optText = options[which]
                        when (optText) {
                            context.getString(R.string.open_file) -> {
                                dialog?.dismiss()
                                onOpenUrl(target.url)
                            }
                            context.getString(R.string.open_in_new_tab) -> {
                                dialog?.dismiss()
                                onOpenInNewTab?.invoke(target.url)
                            }
                            context.getString(R.string.edit_bookmark) -> {
                                showAddOrEditBookmarkDialog(context, db, target) { refreshList() }
                            }
                            context.getString(R.string.copy_url) -> copyUrl(context, target.url)
                            context.getString(R.string.share_url) -> shareUrl(context, target.title, target.url)
                            context.getString(R.string.delete_item) -> {
                                db.deleteBookmark(target.id)
                                Toast.makeText(context, R.string.bookmark_removed, Toast.LENGTH_SHORT).show()
                                refreshList()
                            }
                        }
                    }
                    .show()
            }
            true
        }

        dialog = HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.bookmarks)
            .setView(root)
            .setPositiveButton(R.string.add_bookmark, null)
            .setNegativeButton(R.string.close, null)
            .create()

        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            showAddOrEditBookmarkDialog(context, db, null) { refreshList() }
        }
    }

    fun showAddOrEditBookmarkDialog(
        context: Context,
        db: HoloDatabaseHelper,
        existing: HoloDatabaseHelper.BookmarkEntry?,
        onSaved: () -> Unit
    ) {
        val dp = context.resources.displayMetrics.density
        val dark = BrowserPreferences.isDarkTheme(context)
        val langTag = LocaleManager.getSavedLanguage(context)
        val uiTypeface = HoloTypefaceCache.getUiTypeface(langTag)

        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * dp).toInt()
            setPadding(p, (10 * dp).toInt(), p, (10 * dp).toInt())
        }

        val titleTv = TextView(context).apply {
            text = context.getString(R.string.bookmark_title)
            textSize = 12f
            typeface = Typeface.create(uiTypeface, Typeface.BOLD)
            setTextColor(HoloColors.HOLO_BLUE)
        }

        val titleInput = EditText(context).apply {
            setText(existing?.title.orEmpty())
            setSingleLine(true)
            textSize = 14f
            typeface = uiTypeface
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textDisabled(dark))
            hint = "e.g. HoloWeb"
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }

        val urlTv = TextView(context).apply {
            text = context.getString(R.string.bookmark_url)
            textSize = 12f
            typeface = Typeface.create(uiTypeface, Typeface.BOLD)
            setTextColor(HoloColors.HOLO_BLUE)
            setPadding(0, (12 * dp).toInt(), 0, 0)
        }

        val urlInput = EditText(context).apply {
            setText(existing?.url.orEmpty())
            setSingleLine(true)
            textSize = 14f
            typeface = uiTypeface
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textDisabled(dark))
            hint = "https://example.com"
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }

        layout.addView(titleTv)
        layout.addView(titleInput)
        layout.addView(urlTv)
        layout.addView(urlInput)

        val dialogTitle = if (existing != null) R.string.edit_bookmark else R.string.add_bookmark
        HoloDialogHelper.builder(context, dark)
            .setTitle(dialogTitle)
            .setView(layout)
            .setPositiveButton(R.string.save) { _, _ ->
                val enteredTitle = titleInput.text.toString().trim()
                var enteredUrl = urlInput.text.toString().trim()
                if (enteredUrl.isNotEmpty() && !enteredUrl.contains("://")) {
                    enteredUrl = "https://$enteredUrl"
                }

                if (enteredUrl.isEmpty() || enteredUrl.startsWith("holoweb://") || enteredUrl.startsWith("about:")) {
                    Toast.makeText(context, R.string.bookmark_invalid_url, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

                if (existing != null) {
                    val updated = db.updateBookmark(existing.id, enteredTitle, enteredUrl)
                    if (updated) {
                        Toast.makeText(context, R.string.bookmark_updated, Toast.LENGTH_SHORT).show()
                        onSaved()
                    } else {
                        val msgId = if (db.isBookmarked(enteredUrl) && enteredUrl != existing.url) {
                            R.string.bookmark_duplicate_url
                        } else {
                            R.string.bookmark_invalid_url
                        }
                        Toast.makeText(context, msgId, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val added = db.addBookmark(enteredTitle, enteredUrl)
                    if (added) {
                        Toast.makeText(context, R.string.bookmark_added, Toast.LENGTH_SHORT).show()
                        onSaved()
                    } else {
                        Toast.makeText(context, R.string.bookmark_invalid_url, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    fun showHistory(
        context: Context,
        db: HoloDatabaseHelper,
        onOpenInNewTab: ((String) -> Unit)? = null,
        onOpenUrl: (String) -> Unit
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val langTag = LocaleManager.getSavedLanguage(context)
        val dp = context.resources.displayMetrics.density
        val uiTypeface = HoloTypefaceCache.getUiTypeface(langTag)
        val dateFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)

        val items = ArrayList<HoloDatabaseHelper.HistoryEntry>()
        items.addAll(db.searchHistory(""))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (8 * dp).toInt()
            setPadding(p, p, p, 0)
        }

        val searchBox = EditText(context).apply {
            hint = context.getString(R.string.search_history_hint)
            setHintTextColor(HoloColors.textSecondary(dark))
            setTextColor(HoloColors.textPrimary(dark))
            textSize = 14f
            typeface = uiTypeface
            setSingleLine(true)
            setBgCompat(HoloEditTextDrawable(dp, dark))
            setPadding((6 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
        }

        val container = FrameLayout(context)
        val listView = ListView(context).apply {
            divider = android.graphics.drawable.ColorDrawable(HoloColors.divider(dark))
            dividerHeight = maxOf(1, dp.toInt())
        }

        val emptyTv = TextView(context).apply {
            text = context.getString(R.string.history_empty)
            textSize = 14f
            typeface = uiTypeface
            setTextColor(HoloColors.textSecondary(dark))
            gravity = Gravity.CENTER
            setPadding((16 * dp).toInt(), (32 * dp).toInt(), (16 * dp).toInt(), (32 * dp).toInt())
            visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        }

        class HistoryAdapter : BaseAdapter() {
            override fun getCount(): Int = items.size
            override fun getItem(position: Int): Any = items[position]
            override fun getItemId(position: Int): Long = items[position].id

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setBgCompat(HoloButtonDrawable())
                    val padH = (12 * dp).toInt()
                    val padV = (10 * dp).toInt()
                    setPadding(padH, padV, padH, padV)
                    minimumHeight = (54 * dp).toInt()
                    addView(TextView(context).apply {
                        tag = "title"
                        textSize = 14f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(TextView(context).apply {
                        tag = "url"
                        textSize = 12f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, (2 * dp).toInt(), 0, 0)
                    })
                    addView(TextView(context).apply {
                        tag = "meta"
                        textSize = 11f
                        setPadding(0, (2 * dp).toInt(), 0, 0)
                    })
                }

                val item = items[position]
                val titleTv = row.findViewWithTag<TextView>("title")
                val urlTv = row.findViewWithTag<TextView>("url")
                val metaTv = row.findViewWithTag<TextView>("meta")

                titleTv.text = item.title.ifEmpty { item.url }
                titleTv.typeface = Typeface.create(uiTypeface, Typeface.BOLD)
                titleTv.setTextColor(HoloColors.textPrimary(dark))

                urlTv.text = item.url
                urlTv.typeface = uiTypeface
                urlTv.setTextColor(HoloColors.HOLO_BLUE)

                val dateStr = try {
                    dateFormat.format(Date(item.lastVisitedAt))
                } catch (_: Throwable) {
                    ""
                }
                metaTv.text = if (dateStr.isNotEmpty()) "Visits: ${item.visitCount} · $dateStr" else "Visits: ${item.visitCount}"
                metaTv.typeface = uiTypeface
                metaTv.setTextColor(HoloColors.textSecondary(dark))
                return row
            }
        }

        val adapter = HistoryAdapter()
        listView.adapter = adapter
        container.addView(listView)
        container.addView(emptyTv)

        val maxListH = minOf((280 * dp).toInt(), (context.resources.displayMetrics.heightPixels * 0.45f).toInt().coerceAtLeast((120 * dp).toInt()))
        root.addView(searchBox)
        root.addView(container, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH))

        var dialog: AlertDialog? = null

        fun refreshList() {
            items.clear()
            items.addAll(db.searchHistory(searchBox.text?.toString() ?: ""))
            adapter.notifyDataSetChanged()
            emptyTv.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        }

        searchBox.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                items.clear()
                items.addAll(db.searchHistory(s?.toString() ?: ""))
                adapter.notifyDataSetChanged()
                emptyTv.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                listView.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in items.indices) {
                dialog?.dismiss()
                onOpenUrl(items[position].url)
            }
        }

        listView.setOnItemLongClickListener { _, _, position, _ ->
            if (position in items.indices) {
                val target = items[position]
                val options = if (onOpenInNewTab != null) {
                    arrayOf(
                        context.getString(R.string.open_file),
                        context.getString(R.string.open_in_new_tab),
                        context.getString(R.string.copy_url),
                        context.getString(R.string.share_url),
                        context.getString(R.string.delete_item)
                    )
                } else {
                    arrayOf(
                        context.getString(R.string.open_file),
                        context.getString(R.string.copy_url),
                        context.getString(R.string.share_url),
                        context.getString(R.string.delete_item)
                    )
                }

                HoloDialogHelper.builder(context, dark)
                    .setTitle(target.title.ifEmpty { target.url })
                    .setItems(options) { _, which ->
                        val optText = options[which]
                        when (optText) {
                            context.getString(R.string.open_file) -> {
                                dialog?.dismiss()
                                onOpenUrl(target.url)
                            }
                            context.getString(R.string.open_in_new_tab) -> {
                                dialog?.dismiss()
                                onOpenInNewTab?.invoke(target.url)
                            }
                            context.getString(R.string.copy_url) -> copyUrl(context, target.url)
                            context.getString(R.string.share_url) -> shareUrl(context, target.title, target.url)
                            context.getString(R.string.delete_item) -> {
                                db.deleteHistoryItem(target.id)
                                refreshList()
                            }
                        }
                    }
                    .show()
            }
            true
        }

        dialog = HoloDialogHelper.builder(context, dark)
            .setTitle(R.string.history)
            .setView(root)
            .setNeutralButton(R.string.clear_history, null)
            .setNegativeButton(R.string.close, null)
            .create()

        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            HoloDialogHelper.builder(context, dark)
                .setTitle(R.string.clear_history)
                .setMessage(R.string.confirm_clear_history)
                .setPositiveButton(R.string.delete_item) { _, _ ->
                    db.clearHistory()
                    refreshList()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }
}
