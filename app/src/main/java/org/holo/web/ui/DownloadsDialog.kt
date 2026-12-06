/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.R
import org.holo.web.i18n.HoloTypefaceCache
import org.holo.web.storage.DownloadStorage
import org.holo.web.storage.HoloDatabaseHelper

object DownloadsDialog {

    interface Actions {
        fun onPauseDownload(downloadId: Long) {}
        fun onResumeDownload(entry: HoloDatabaseHelper.DownloadEntry) {}
        fun onSpeedLimitChanged(kbps: Int) {}
        fun onCancelDownload(downloadId: Long)
        fun onRetryDownload(entry: HoloDatabaseHelper.DownloadEntry)
        fun onCopyUrl(url: String)
    }

    private val SPEED_LIMITS_KBPS = intArrayOf(0, 128, 500, 1024, 2048)

    fun show(
        context: Context,
        db: HoloDatabaseHelper,
        darkTheme: Boolean,
        langTag: String,
        actions: Actions
    ) {
        val dp = context.resources.displayMetrics.density
        val handler = Handler(Looper.getMainLooper())
        var entries = db.getDownloads()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = (8 * dp).toInt()
            setPadding(p, p, p, p)
        }

        val speedRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((4 * dp).toInt(), (2 * dp).toInt(), (4 * dp).toInt(), (6 * dp).toInt())
        }
        val curLimit = org.holo.web.BrowserPreferences.getDownloadSpeedLimitKbps(context)
        fun formatSpeedCap(kbps: Int): String = when {
            kbps <= 0 -> context.getString(R.string.download_speed_unlimited)
            kbps >= 1024 -> "${kbps / 1024} MB/s"
            else -> "$kbps KB/s"
        }
        val speedBtn = android.widget.Button(context).apply {
            text = "${context.getString(R.string.download_speed_limit)}: ${formatSpeedCap(curLimit)}"
            textSize = 11.5f
            setTextColor(HoloColors.HOLO_BLUE)
            setBgCompat(HoloButtonDrawable())
            setOnClickListener {
                val labels = SPEED_LIMITS_KBPS.map { formatSpeedCap(it) }.toTypedArray()
                HoloDialogHelper.builder(context, darkTheme)
                    .setTitle(R.string.download_speed_limit)
                    .setItems(labels) { _, which ->
                        val chosen = SPEED_LIMITS_KBPS[which]
                        org.holo.web.BrowserPreferences.setDownloadSpeedLimitKbps(context, chosen)
                        text = "${context.getString(R.string.download_speed_limit)}: ${formatSpeedCap(chosen)}"
                        actions.onSpeedLimitChanged(chosen)
                    }
                    .show()
            }
        }
        speedRow.addView(speedBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(speedRow)

        val emptyTv = TextView(context).apply {
            text = context.getString(R.string.downloads_empty)
            textSize = 14f
            gravity = Gravity.CENTER
            typeface = HoloTypefaceCache.getUiTypeface(langTag)
            setTextColor(HoloColors.textSecondary(darkTheme))
            setPadding((12 * dp).toInt(), (24 * dp).toInt(), (12 * dp).toInt(), (24 * dp).toInt())
        }
        val listView = ListView(context)

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = entries.size
            override fun getItem(position: Int): HoloDatabaseHelper.DownloadEntry = entries[position]
            override fun getItemId(position: Int): Long = entries[position].id

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val item = entries[position]
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    val pad = (10 * dp).toInt()
                    setPadding(pad, pad, pad, pad)

                    val topRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        tag = "top_row"
                    }
                    val badgeIv = android.widget.ImageView(context).apply {
                        tag = "badge"
                    }
                    val titleTv = TextView(context).apply {
                        tag = "title"
                        textSize = 14f
                        setPadding((6 * dp).toInt(), 0, 0, 0)
                    }
                    topRow.addView(badgeIv, LinearLayout.LayoutParams((38 * dp).toInt(), (20 * dp).toInt()))
                    topRow.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    addView(topRow)

                    addView(TextView(context).apply {
                        tag = "meta"
                        textSize = 12f
                        setPadding(0, (3 * dp).toInt(), 0, 0)
                    })
                    addView(View(context).apply {
                        tag = "progress"
                        visibility = View.GONE
                    })
                    addView(TextView(context).apply {
                        tag = "url"
                        textSize = 11f
                        setPadding(0, (2 * dp).toInt(), 0, 0)
                    })
                }
                val badgeIv = row.findViewWithTag<android.widget.ImageView>("badge")
                val titleTv = row.findViewWithTag<TextView>("title")
                val metaTv = row.findViewWithTag<TextView>("meta")
                val progressView = row.findViewWithTag<View>("progress")
                val urlTv = row.findViewWithTag<TextView>("url")

                badgeIv.setImageDrawable(getFileBadge(item.filename, dp))
                titleTv.text = item.filename
                titleTv.typeface = HoloTypefaceCache.getUiTypeface(langTag)
                titleTv.setTextColor(HoloColors.textPrimary(darkTheme))

                val pctInt = if (item.totalBytes > 0L) {
                    ((item.bytesDownloaded * 100L) / item.totalBytes).toInt().coerceIn(0, 100)
                } else {
                    0
                }

                val statusLabel = when (item.status) {
                    HoloDatabaseHelper.DL_RUNNING -> {
                        val pct = if (item.totalBytes > 0L) " $pctInt%" else ""
                        val sizeStr = if (item.totalBytes > 0L) {
                            "${formatBytes(item.bytesDownloaded)} / ${formatBytes(item.totalBytes)}"
                        } else {
                            formatBytes(item.bytesDownloaded)
                        }
                        "${context.getString(R.string.download_running)}$pct · $sizeStr"
                    }
                    HoloDatabaseHelper.DL_PAUSED -> {
                        val pct = if (item.totalBytes > 0L) " $pctInt%" else ""
                        val sizeStr = if (item.totalBytes > 0L) {
                            "${formatBytes(item.bytesDownloaded)} / ${formatBytes(item.totalBytes)}"
                        } else {
                            formatBytes(item.bytesDownloaded)
                        }
                        "${context.getString(R.string.download_paused)}$pct · $sizeStr"
                    }
                    HoloDatabaseHelper.DL_COMPLETED ->
                        "${context.getString(R.string.download_completed)} · ${formatBytes(item.bytesDownloaded)}"
                    HoloDatabaseHelper.DL_CANCELLED ->
                        context.getString(R.string.download_cancelled)
                    else -> {
                        val err = if (item.errorMessage.isNotBlank()) " (${item.errorMessage})" else ""
                        "${context.getString(R.string.download_failed)}$err"
                    }
                }
                metaTv.text = statusLabel
                metaTv.setTextColor(
                    when (item.status) {
                        HoloDatabaseHelper.DL_COMPLETED -> HoloColors.HOLO_GREEN
                        HoloDatabaseHelper.DL_RUNNING -> HoloColors.HOLO_BLUE
                        HoloDatabaseHelper.DL_PAUSED -> HoloColors.HOLO_ORANGE
                        HoloDatabaseHelper.DL_CANCELLED -> HoloColors.HOLO_ORANGE
                        else -> HoloColors.HOLO_RED
                    }
                )

                if (item.status == HoloDatabaseHelper.DL_RUNNING || item.status == HoloDatabaseHelper.DL_PAUSED) {
                    progressView.visibility = View.VISIBLE
                    progressView.layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (4 * dp).toInt()
                    ).apply {
                        topMargin = (4 * dp).toInt()
                        bottomMargin = (2 * dp).toInt()
                    }
                    val barColor = if (item.status == HoloDatabaseHelper.DL_PAUSED) HoloColors.HOLO_ORANGE else HoloColors.HOLO_BLUE
                    progressView.setBgCompat(HoloProgressBarDrawable(dp, pctInt, barColor))
                } else {
                    progressView.visibility = View.GONE
                }

                urlTv.text = item.url
                urlTv.setTextColor(HoloColors.textSecondary(darkTheme))
                urlTv.maxLines = 1
                return row
            }
        }

        listView.adapter = adapter
        fun refreshList() {
            entries = db.getDownloads()
            emptyTv.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
            adapter.notifyDataSetChanged()
        }
        refreshList()

        val maxListH = minOf((280 * dp).toInt(), (context.resources.displayMetrics.heightPixels * 0.45f).toInt().coerceAtLeast((120 * dp).toInt()))
        root.addView(emptyTv)
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH))

        val dialog = HoloDialogHelper.builder(context, darkTheme)
            .setTitle(R.string.downloads)
            .setView(root)
            .setNeutralButton(R.string.clear_finished, null)
            .setNegativeButton(R.string.close, null)
            .create()

        var alive = true
        val refreshTick = object : Runnable {
            override fun run() {
                val act = context as? Activity
                val actAlive = act == null || (!act.isFinishing && (Build.VERSION.SDK_INT < 17 || !act.isDestroyed))
                if (!alive || !actAlive || !dialog.isShowing) return
                refreshList()
                if (entries.any { it.status == HoloDatabaseHelper.DL_RUNNING }) {
                    handler.postDelayed(this, 600L)
                }
            }
        }

        dialog.setOnDismissListener {
            alive = false
            handler.removeCallbacks(refreshTick)
        }

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position !in entries.indices) return@setOnItemClickListener
            val item = entries[position]
            if (item.status == HoloDatabaseHelper.DL_COMPLETED) {
                if (!DownloadStorage.openDownload(context, item)) {
                    Toast.makeText(context, R.string.open_file_failed, Toast.LENGTH_SHORT).show()
                }
            } else {
                showEntryActions(context, db, darkTheme, item, actions) {
                    refreshList()
                }
            }
        }

        listView.setOnItemLongClickListener { _, _, position, _ ->
            if (position !in entries.indices) return@setOnItemLongClickListener false
            showEntryActions(context, db, darkTheme, entries[position], actions) {
                refreshList()
            }
            true
        }

        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            db.clearFinishedDownloads()
            refreshList()
        }
        if (entries.any { it.status == HoloDatabaseHelper.DL_RUNNING }) {
            handler.postDelayed(refreshTick, 600L)
        }
    }

    private fun getFileBadge(filename: String, dp: Float): HoloBadgeDrawable {
        val ext = filename.substringAfterLast('.', "").lowercase()
        val (tag, color) = when (ext) {
            "apk" -> "APK" to HoloColors.HOLO_GREEN
            "pdf" -> "PDF" to HoloColors.HOLO_RED
            "zip", "gz", "tar", "7z", "rar" -> "ZIP" to HoloColors.HOLO_ORANGE
            "png", "jpg", "jpeg", "webp", "gif" -> "IMG" to HoloColors.HOLO_PURPLE
            "mp3", "ogg", "wav", "flac" -> "AUDIO" to HoloColors.HOLO_BLUE
            "mp4", "mkv", "webm" -> "VIDEO" to HoloColors.HOLO_BLUE_DARK
            "mht", "html", "htm" -> "WEB" to HoloColors.HOLO_BLUE
            else -> "FILE" to 0xFF888888.toInt()
        }
        return HoloBadgeDrawable(tag, color and 0x22FFFFFF, color, dp)
    }

    private fun showEntryActions(
        context: Context,
        db: HoloDatabaseHelper,
        darkTheme: Boolean,
        item: HoloDatabaseHelper.DownloadEntry,
        actions: Actions,
        onMutated: () -> Unit
    ) {
        val opts = ArrayList<Pair<String, () -> Unit>>()
        when (item.status) {
            HoloDatabaseHelper.DL_COMPLETED -> {
                opts.add(context.getString(R.string.open_file) to {
                    if (!DownloadStorage.openDownload(context, item)) {
                        Toast.makeText(context, R.string.open_file_failed, Toast.LENGTH_SHORT).show()
                    }
                })
                opts.add(context.getString(R.string.share_file) to {
                    DownloadStorage.shareDownload(context, item)
                })
            }
            HoloDatabaseHelper.DL_RUNNING -> {
                opts.add(context.getString(R.string.download_pause) to {
                    actions.onPauseDownload(item.id)
                    onMutated()
                })
                opts.add(context.getString(R.string.cancel) to {
                    actions.onCancelDownload(item.id)
                    onMutated()
                })
            }
            HoloDatabaseHelper.DL_PAUSED -> {
                opts.add(context.getString(R.string.download_resume) to {
                    actions.onResumeDownload(item)
                    onMutated()
                })
                opts.add(context.getString(R.string.retry_download) to {
                    actions.onRetryDownload(item)
                    onMutated()
                })
            }
            else -> {
                if (item.filePath.endsWith(".part") && item.bytesDownloaded > 0L) {
                    opts.add(context.getString(R.string.download_resume) to {
                        actions.onResumeDownload(item)
                        onMutated()
                    })
                }
                opts.add(context.getString(R.string.retry_download) to {
                    actions.onRetryDownload(item)
                    onMutated()
                })
            }
        }
        opts.add(context.getString(R.string.copy_url) to {
            actions.onCopyUrl(item.url)
        })
        if (item.status != HoloDatabaseHelper.DL_RUNNING) {
            opts.add(context.getString(R.string.delete_item) to {
                DownloadStorage.deleteStoredDownload(context, item)
                db.deleteDownload(item.id)
                onMutated()
            })
        }

        val labels = opts.map { it.first }.toTypedArray()
        HoloDialogHelper.builder(context, darkTheme)
            .setTitle(item.filename)
            .setItems(labels) { _, which ->
                opts[which].second.invoke()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "?"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(java.util.Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(java.util.Locale.US, "%.2f GB", gb)
    }
}
