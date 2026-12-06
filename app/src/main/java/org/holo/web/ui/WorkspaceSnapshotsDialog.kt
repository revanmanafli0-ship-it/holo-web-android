/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
@file:Suppress("DEPRECATION")

package org.holo.web.ui

import android.content.Context
import android.graphics.Typeface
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
import org.holo.web.R
import org.holo.web.storage.HoloDatabaseHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Multi-tab Workspace Session Snapshot Manager (:snapshots / :sessions).
 * Lets the user save all open tabs under a named workspace and restore them in one tap.
 */
object WorkspaceSnapshotsDialog {

    fun show(
        context: Context,
        darkTheme: Boolean,
        db: HoloDatabaseHelper,
        currentTabsJson: String,
        currentTabCount: Int,
        onRestoreSnapshot: (HoloDatabaseHelper.TabSnapshotEntry) -> Unit
    ) {
        val dp = context.resources.displayMetrics.density
        var snapshots = db.getTabSnapshots()
        val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.bg(darkTheme))
        }

        val saveRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (8 * dp).toInt())
        }

        val defaultName = "Workspace ${SimpleDateFormat("MMdd-HHmm", Locale.US).format(Date())}"
        val nameEdit = EditText(context).apply {
            hint = context.getString(R.string.snapshots_name_hint)
            setText(defaultName)
            setSingleLine(true)
            textSize = 13f
            setTextColor(HoloColors.textPrimary(darkTheme))
            setHintTextColor(HoloColors.textSecondary(darkTheme))
            setBgCompat(HoloEditTextDrawable(dp, darkTheme))
        }
        val saveBtn = Button(context).apply {
            text = context.getString(R.string.snapshots_save_btn)
            textSize = 12f
            setTextColor(HoloColors.HOLO_GREEN)
            setBgCompat(HoloButtonDrawable())
        }
        saveRow.addView(nameEdit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        saveRow.addView(saveBtn)
        root.addView(saveRow)

        val emptyTv = TextView(context).apply {
            text = context.getString(R.string.snapshots_empty)
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(HoloColors.textSecondary(darkTheme))
            setPadding(0, (18 * dp).toInt(), 0, (18 * dp).toInt())
        }
        val listView = ListView(context).apply {
            dividerHeight = maxOf(1, dp.toInt())
        }

        val adapter = object : BaseAdapter() {
            override fun getCount(): Int = snapshots.size
            override fun getItem(pos: Int): HoloDatabaseHelper.TabSnapshotEntry = snapshots[pos]
            override fun getItemId(pos: Int): Long = snapshots[pos].id
            override fun getView(pos: Int, convertView: View?, parent: ViewGroup?): View {
                val item = snapshots[pos]
                val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    val p = (8 * dp).toInt()
                    setPadding(p, p, p, p)
                    setBackgroundColor(HoloColors.surface(darkTheme))
                    addView(TextView(context).apply {
                        tag = "name"
                        textSize = 14f
                        typeface = Typeface.DEFAULT_BOLD
                    })
                    addView(TextView(context).apply {
                        tag = "meta"
                        textSize = 11.5f
                    })
                }
                val nameTv = row.findViewWithTag<TextView>("name")
                val metaTv = row.findViewWithTag<TextView>("meta")
                nameTv.text = item.name
                nameTv.setTextColor(HoloColors.textPrimary(darkTheme))
                metaTv.text = "${item.tabCount} tabs · ${timeFmt.format(Date(item.updatedAt))}"
                metaTv.setTextColor(HoloColors.HOLO_BLUE)
                return row
            }
        }
        listView.adapter = adapter

        fun refresh() {
            snapshots = db.getTabSnapshots()
            emptyTv.visibility = if (snapshots.isEmpty()) View.VISIBLE else View.GONE
            listView.visibility = if (snapshots.isEmpty()) View.GONE else View.VISIBLE
            adapter.notifyDataSetChanged()
        }
        refresh()

        saveBtn.setOnClickListener {
            val snapName = nameEdit.text.toString().trim().ifEmpty { defaultName }
            val id = db.saveTabSnapshot(snapName, currentTabsJson, currentTabCount)
            if (id >= 0L) {
                Toast.makeText(
                    context,
                    context.getString(R.string.snapshots_saved_fmt, currentTabCount, snapName),
                    Toast.LENGTH_SHORT
                ).show()
                refresh()
            }
        }

        root.addView(emptyTv)
        root.addView(listView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (230 * dp).toInt()))

        val dlg = HoloDialogHelper.builder(context, darkTheme)
            .setTitle(R.string.snapshots_title)
            .setView(root)
            .setPositiveButton(R.string.close, null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position !in snapshots.indices) return@setOnItemClickListener
            val item = snapshots[position]
            val choices = arrayOf(
                context.getString(R.string.snapshots_restore_btn),
                context.getString(R.string.delete_item)
            )
            HoloDialogHelper.builder(context, darkTheme)
                .setTitle(item.name)
                .setItems(choices) { _, which ->
                    if (which == 0) {
                        dlg.dismiss()
                        onRestoreSnapshot(item)
                    } else {
                        db.deleteTabSnapshot(item.id)
                        refresh()
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }

        dlg.show()
    }
}
