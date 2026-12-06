/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.inspector

import android.content.ClipData
import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.util.Base64
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.holo.web.BrowserPreferences
import org.holo.web.R
import org.holo.web.ui.HoloColors
import org.holo.web.ui.HoloDialogHelper
import org.holo.web.ui.HoloEditTextDrawable
import org.holo.web.ui.setBgCompat
import java.nio.charset.Charset
import java.security.MessageDigest

/**
 * Built-in Base64 / Hex / Hash (MD5, SHA-1, SHA-256) converter (:hash / :b64 / :hex).
 */
object HashBase64Dialog {

    private val UTF8: Charset = Charset.forName("UTF-8")

    fun computeDigestSummary(bytes: ByteArray, label: String = "Input"): String {
        val md5 = digestHex("MD5", bytes)
        val sha1 = digestHex("SHA-1", bytes)
        val sha256 = digestHex("SHA-256", bytes)
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val hex = bytes.take(128).joinToString("") { "%02x".format(it) } +
            if (bytes.size > 128) "... (${bytes.size} bytes total)" else ""

        val decodedB64 = try {
            val raw = String(bytes, UTF8).trim()
            if (raw.isNotEmpty() && raw.length % 4 == 0 && raw.matches(Regex("^[A-Za-z0-9+/=_-]+$"))) {
                String(Base64.decode(raw, Base64.DEFAULT), UTF8)
            } else null
        } catch (_: Throwable) {
            null
        }

        val decodedHex = try {
            val raw = String(bytes, UTF8).trim().replace(" ", "")
            if (raw.length >= 2 && raw.length % 2 == 0 && raw.matches(Regex("^[0-9a-fA-F]+$"))) {
                val out = ByteArray(raw.length / 2)
                for (i in out.indices) {
                    out[i] = raw.substring(i * 2, i * 2 + 2).toInt(16).toByte()
                }
                String(out, UTF8)
            } else null
        } catch (_: Throwable) {
            null
        }

        return buildString {
            append("=== ").append(label).append(" (").append(bytes.size).append(" bytes) ===\n")
            append("MD5    : ").append(md5).append('\n')
            append("SHA-1  : ").append(sha1).append('\n')
            append("SHA-256: ").append(sha256).append("\n\n")
            append("Base64 Encode:\n").append(b64).append("\n\n")
            if (decodedB64 != null) {
                append("Base64 Decode:\n").append(decodedB64).append("\n\n")
            }
            append("Hex Encode:\n").append(hex).append("\n")
            if (decodedHex != null) {
                append("\nHex Decode:\n").append(decodedHex).append("\n")
            }
        }
    }

    fun digestHex(algo: String, bytes: ByteArray): String {
        val dig = MessageDigest.getInstance(algo).digest(bytes)
        return dig.joinToString("") { "%02x".format(it) }
    }

    fun computeDigestSummaryFromStream(inp: java.io.InputStream, label: String = "File"): String {
        val md5 = MessageDigest.getInstance("MD5")
        val sha1 = MessageDigest.getInstance("SHA-1")
        val sha256 = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(8192)
        val preview = java.io.ByteArrayOutputStream()
        var totalBytes = 0L
        while (true) {
            val r = inp.read(buf)
            if (r < 0) break
            if (r == 0) continue
            md5.update(buf, 0, r)
            sha1.update(buf, 0, r)
            sha256.update(buf, 0, r)
            if (preview.size() < 4096) {
                preview.write(buf, 0, minOf(r, 4096 - preview.size()))
            }
            totalBytes += r
        }
        if (totalBytes <= 4096L) {
            return computeDigestSummary(preview.toByteArray(), label)
        }
        val md5Hex = md5.digest().joinToString("") { "%02x".format(it) }
        val sha1Hex = sha1.digest().joinToString("") { "%02x".format(it) }
        val sha256Hex = sha256.digest().joinToString("") { "%02x".format(it) }
        val headBytes = preview.toByteArray()
        val hexHead = headBytes.take(128).joinToString("") { "%02x".format(it) }
        return buildString {
            append("=== ").append(label).append(" (").append(totalBytes).append(" bytes) ===\n")
            append("MD5    : ").append(md5Hex).append('\n')
            append("SHA-1  : ").append(sha1Hex).append('\n')
            append("SHA-256: ").append(sha256Hex).append("\n\n")
            append("Hex Preview (first ").append(minOf(128, headBytes.size)).append(" bytes):\n")
            append(hexHead).append("...\n")
        }
    }

    @Suppress("DEPRECATION")
    fun show(
        context: Context,
        initialInput: String = "",
        onPickFileForHash: (() -> Unit)? = null
    ) {
        val dark = BrowserPreferences.isDarkTheme(context)
        val dp = context.resources.displayMetrics.density
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (10 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(HoloColors.surface(dark))
        }

        val inputEdit = EditText(context).apply {
            hint = "Enter text, Base64, or Hex..."
            setText(initialInput)
            minLines = 2
            maxLines = 4
            setTextColor(HoloColors.textPrimary(dark))
            setHintTextColor(HoloColors.textSecondary(dark))
            setBgCompat(HoloEditTextDrawable(dp, dark))
        }

        val btnRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val computeBtn = Button(context).apply {
            text = "Compute"
            setTextColor(HoloColors.HOLO_BLUE)
        }
        btnRow.addView(computeBtn)
        if (onPickFileForHash != null) {
            val fileBtn = Button(context).apply {
                text = "Hash File (SAF)"
                setTextColor(HoloColors.HOLO_GREEN)
                setOnClickListener { onPickFileForHash() }
            }
            btnRow.addView(fileBtn)
        }

        val outTv = TextView(context).apply {
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(HoloColors.textPrimary(dark))
            setPadding((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
            if (Build.VERSION.SDK_INT >= 11) setTextIsSelectable(true)
        }
        val scroll = ScrollView(context).apply { addView(outTv) }

        fun refresh() {
            val txt = inputEdit.text.toString()
            outTv.text = computeDigestSummary(txt.toByteArray(UTF8), "Text")
        }
        computeBtn.setOnClickListener { refresh() }
        if (initialInput.isNotEmpty()) refresh()

        root.addView(inputEdit)
        root.addView(btnRow)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (260 * dp).toInt()))

        HoloDialogHelper.builder(context, dark)
            .setTitle("Base64 / Hex / Hash (:hash)")
            .setView(root)
            .setNeutralButton(R.string.copy_report) { _, _ ->
                val res = outTv.text.toString()
                if (Build.VERSION.SDK_INT >= 11) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("HoloWeb Hash", res))
                } else {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.text.ClipboardManager
                    cm?.text = res
                }
                Toast.makeText(context, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
            }
            .setPositiveButton(R.string.close, null)
            .show()
    }
}
