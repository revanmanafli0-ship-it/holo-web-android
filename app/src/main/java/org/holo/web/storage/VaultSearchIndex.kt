/*
 * HoloWeb - Independent Open-Source Web Browser for Legacy and Modern Android
 * Copyright (C) 2026 Revan Manaflı
 * Licensed under GNU GPLv3.
 */
package org.holo.web.storage

import android.content.Context
import org.holo.web.engine.HtmlParser
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin local full-text inverted index for Offline Vault (.mht and .warc).
 * Persists posting lists and normalized plain-text cache in `offline_vault/vault_index.dat`
 * so multi-keyword queries run instantaneously with relevance scoring and match snippets.
 */
class VaultSearchIndex(context: Context) {

    data class SearchHit(
        val archiveId: Long,
        val score: Int,
        val matchedTerms: List<String>,
        val snippet: String
    )

    private data class IndexedDoc(
        val archiveId: Long,
        val title: String,
        val url: String,
        val plainText: String,
        val wordCount: Int
    )

    private val vaultDir = File(context.applicationContext.filesDir, "offline_vault")
    private val indexFile = File(vaultDir, "vault_index.dat")

    // term -> (archiveId -> termFrequency)
    private val postings = HashMap<String, HashMap<Long, Int>>(512)
    private val docs = LinkedHashMap<Long, IndexedDoc>()
    private var loaded = false

    companion object {
        private const val MAGIC = 0x48564958 // "HVIX"
        private const val VERSION = 1
        private const val MAX_BODY_CHARS = 128 * 1024
        private val TOKEN_REGEX = Regex("[\\p{L}\\p{N}_]{2,}")

        fun tokenize(raw: String): List<String> {
            if (raw.isBlank()) return emptyList()
            val out = ArrayList<String>(64)
            for (m in TOKEN_REGEX.findAll(raw.lowercase(Locale.US))) {
                val t = m.value
                if (t.length in 2..48) {
                    out.add(t)
                }
            }
            return out
        }

        fun buildSnippet(plainText: String, queryTokens: List<String>, maxLen: Int = 150): String {
            val clean = plainText.replace(Regex("\\s+"), " ").trim()
            if (clean.isEmpty()) return ""
            if (queryTokens.isEmpty()) return clean.take(maxLen)

            val lower = clean.lowercase(Locale.US)
            var bestIdx = -1
            for (tok in queryTokens) {
                val idx = lower.indexOf(tok)
                if (idx >= 0 && (bestIdx < 0 || idx < bestIdx)) {
                    bestIdx = idx
                }
            }
            if (bestIdx < 0) {
                return clean.take(maxLen)
            }

            val start = max(0, bestIdx - 38)
            val end = min(clean.length, start + maxLen)
            val prefix = if (start > 0) "…" else ""
            val suffix = if (end < clean.length) "…" else ""
            return prefix + clean.substring(start, end).trim() + suffix
        }
    }

    @Synchronized
    fun ensureLoaded() {
        if (loaded) return
        loaded = true
        loadFromDisk()
    }

    @Synchronized
    fun getIndexedCount(): Int {
        ensureLoaded()
        return docs.size
    }

    @Synchronized
    fun getTermCount(): Int {
        ensureLoaded()
        return postings.size
    }

    @Synchronized
    fun indexDocument(
        archiveId: Long,
        title: String,
        url: String,
        plainText: String,
        persist: Boolean = true
    ) {
        ensureLoaded()
        if (archiveId <= 0L) return
        removePostingForDoc(archiveId)

        val cappedText = plainText.take(MAX_BODY_CHARS)
        val termFreqs = HashMap<String, Int>(64)

        // Title and URL tokens get higher TF weight directly at index time
        for (tok in tokenize(title)) {
            termFreqs[tok] = (termFreqs[tok] ?: 0) + 5
        }
        for (tok in tokenize(url)) {
            termFreqs[tok] = (termFreqs[tok] ?: 0) + 2
        }
        val bodyTokens = tokenize(cappedText)
        for (tok in bodyTokens) {
            termFreqs[tok] = (termFreqs[tok] ?: 0) + 1
        }

        for ((term, tf) in termFreqs) {
            val map = postings.getOrPut(term) { HashMap(4) }
            map[archiveId] = tf
        }

        docs[archiveId] = IndexedDoc(
            archiveId = archiveId,
            title = title.take(300),
            url = url.take(600),
            plainText = cappedText,
            wordCount = bodyTokens.size
        )

        if (persist) {
            saveToDisk()
        }
    }

    @Synchronized
    fun removeDocument(archiveId: Long, persist: Boolean = true) {
        ensureLoaded()
        val existed = removePostingForDoc(archiveId)
        if (existed && persist) {
            saveToDisk()
        }
    }

    @Synchronized
    fun search(query: String, limit: Int = 50): List<SearchHit> {
        ensureLoaded()
        val tokens = tokenize(query).distinct()
        if (tokens.isEmpty()) return emptyList()

        val scores = HashMap<Long, Int>()
        val matchedByDoc = HashMap<Long, MutableSet<String>>()

        for (tok in tokens) {
            // Exact token match first
            postings[tok]?.forEach { (docId, tf) ->
                scores[docId] = (scores[docId] ?: 0) + tf * 10
                matchedByDoc.getOrPut(docId) { LinkedHashSet() }.add(tok)
            }
            // Prefix fallback for partial user typing (length >= 3)
            if (tok.length >= 3) {
                for ((term, map) in postings) {
                    if (term != tok && term.startsWith(tok)) {
                        for ((docId, tf) in map) {
                            scores[docId] = (scores[docId] ?: 0) + max(1, tf * 4)
                            matchedByDoc.getOrPut(docId) { LinkedHashSet() }.add(term)
                        }
                    }
                }
            }
        }

        if (scores.isEmpty()) return emptyList()

        // Boost multi-token coverage
        for ((docId, matched) in matchedByDoc) {
            if (matched.size > 1) {
                scores[docId] = (scores[docId] ?: 0) + matched.size * 25
            }
        }

        return scores.entries
            .sortedByDescending { it.value }
            .take(limit)
            .mapNotNull { (docId, score) ->
                val doc = docs[docId] ?: return@mapNotNull null
                val matchedList = matchedByDoc[docId]?.toList() ?: tokens
                SearchHit(
                    archiveId = docId,
                    score = score,
                    matchedTerms = matchedList,
                    snippet = buildSnippet(doc.plainText, matchedList)
                )
            }
    }

    @Synchronized
    fun rebuildFromDatabase(db: HoloDatabaseHelper): Int {
        ensureLoaded()
        postings.clear()
        docs.clear()
        val archives = db.getAllOfflineArchives(limit = 500)
        val parser = HtmlParser()
        for (entry in archives) {
            val file = File(entry.filePath)
            var extractedText = ""
            if (file.exists() && file.isFile) {
                extractedText = extractPlainTextFromArchive(file, entry.url, parser)
            }
            if (extractedText.isBlank()) {
                extractedText = "${entry.title} ${entry.url}"
            }
            indexDocument(entry.id, entry.title, entry.url, extractedText, persist = false)
        }
        saveToDisk()
        return docs.size
    }

    private fun extractPlainTextFromArchive(file: File, fallbackUrl: String, parser: HtmlParser): String {
        return try {
            val name = file.name.lowercase(Locale.US)
            val html = when {
                name.endsWith(".warc") -> WarcArchiver.extractHtmlFromWarc(file)?.htmlContent
                else -> MhtArchiver.extractHtmlFromMht(file)
            }
            if (!html.isNullOrBlank()) {
                val doc = parser.parse(html, fallbackUrl)
                val readable = parser.extractReadableText(doc.root)
                if (readable.isNotBlank()) readable else doc.plainText
            } else {
                ""
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun removePostingForDoc(archiveId: Long): Boolean {
        val removed = docs.remove(archiveId) != null
        val it = postings.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            entry.value.remove(archiveId)
            if (entry.value.isEmpty()) {
                it.remove()
            }
        }
        return removed
    }

    @Synchronized
    private fun saveToDisk() {
        try {
            if (!vaultDir.exists()) vaultDir.mkdirs()
            val tmpFile = File(vaultDir, "vault_index.dat.tmp")
            DataOutputStream(tmpFile.outputStream().buffered()).use { dos ->
                dos.writeInt(MAGIC)
                dos.writeInt(VERSION)
                dos.writeInt(docs.size)
                for (doc in docs.values) {
                    dos.writeLong(doc.archiveId)
                    dos.writeUTF(doc.title)
                    dos.writeUTF(doc.url)
                    // DataOutputStream.writeUTF has 65535 byte limit; write length-prefixed UTF-8 bytes
                    val bodyBytes = doc.plainText.toByteArray(Charsets.UTF_8)
                    dos.writeInt(bodyBytes.size)
                    dos.write(bodyBytes)
                    dos.writeInt(doc.wordCount)
                }
                dos.writeInt(postings.size)
                for ((term, map) in postings) {
                    dos.writeUTF(term)
                    dos.writeInt(map.size)
                    for ((docId, tf) in map) {
                        dos.writeLong(docId)
                        dos.writeInt(tf)
                    }
                }
            }
            if (indexFile.exists()) indexFile.delete()
            tmpFile.renameTo(indexFile)
        } catch (_: Throwable) {
        }
    }

    private fun loadFromDisk() {
        if (!indexFile.exists() || !indexFile.isFile) return
        try {
            DataInputStream(indexFile.inputStream().buffered()).use { dis ->
                val magic = dis.readInt()
                val version = dis.readInt()
                if (magic != MAGIC || version != VERSION) return
                val docCount = dis.readInt().coerceIn(0, 5000)
                for (i in 0 until docCount) {
                    val archiveId = dis.readLong()
                    val title = dis.readUTF()
                    val url = dis.readUTF()
                    val bodyLen = dis.readInt().coerceIn(0, MAX_BODY_CHARS * 4)
                    val bodyBytes = ByteArray(bodyLen)
                    dis.readFully(bodyBytes)
                    val plainText = String(bodyBytes, Charsets.UTF_8)
                    val wordCount = dis.readInt()
                    docs[archiveId] = IndexedDoc(archiveId, title, url, plainText, wordCount)
                }
                val termCount = dis.readInt().coerceIn(0, 500_000)
                for (i in 0 until termCount) {
                    val term = dis.readUTF()
                    val postingLen = dis.readInt().coerceIn(0, 10_000)
                    val map = HashMap<Long, Int>(postingLen)
                    for (j in 0 until postingLen) {
                        val docId = dis.readLong()
                        val tf = dis.readInt()
                        map[docId] = tf
                    }
                    postings[term] = map
                }
            }
        } catch (_: Throwable) {
            postings.clear()
            docs.clear()
        }
    }
}
