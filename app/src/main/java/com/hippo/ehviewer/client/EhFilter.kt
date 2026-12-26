/*
 * Copyright 2016 Hippo Seven
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.hippo.ehviewer.client

import android.util.Log
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.dao.Filter
import com.hippo.ehviewer.store.SerialDbWriteQueue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

internal data class CompiledTagFilter(
    val namespace: String?,
    val name: String,
)

internal class FilterSnapshot(
    val titleFilters: List<Filter>,
    val uploaderFilters: List<Filter>,
    val tagFilters: List<Filter>,
    val tagNamespaceFilters: List<Filter>,
    val commenterFilters: List<Filter>,
    val commentFilters: List<Filter>,
    val enabledTitles: List<String>,
    val enabledUploaders: Set<String>,
    val enabledTags: List<CompiledTagFilter>,
    val enabledTagNamespaces: Set<String>,
    val enabledCommenters: Set<String>,
    val enabledCommentPatterns: List<Pattern>,
) {
    companion object {
        val EMPTY = FilterSnapshot(
            titleFilters = emptyList(),
            uploaderFilters = emptyList(),
            tagFilters = emptyList(),
            tagNamespaceFilters = emptyList(),
            commenterFilters = emptyList(),
            commentFilters = emptyList(),
            enabledTitles = emptyList(),
            enabledUploaders = emptySet(),
            enabledTags = emptyList(),
            enabledTagNamespaces = emptySet(),
            enabledCommenters = emptySet(),
            enabledCommentPatterns = emptyList(),
        )
    }
}

object EhFilter {
    private const val MODE_TITLE = 0
    const val MODE_UPLOADER = 1
    const val MODE_TAG = 2
    const val MODE_TAG_NAMESPACE = 3
    const val MODE_COMMENTER = 4
    private const val MODE_COMMENT = 5
    private const val MODE_COUNT = 6
    private const val TAG = "EhFilter"

    private data class FilterKey(val mode: Int, val text: String)

    private sealed class PendingOp(val seq: Long) {
        class Upsert(seq: Long, val filter: Filter) : PendingOp(seq)
        class Delete(seq: Long) : PendingOp(seq)
    }

    private val queue = SerialDbWriteQueue(TAG)
    private val stateLock = Any()
    private val buckets = Array(MODE_COUNT) { ArrayList<Filter>() }
    private val pendingOps = HashMap<FilterKey, PendingOp>()
    private val opSeq = AtomicLong(0L)
    private val warmStarted = AtomicBoolean(false)

    @Volatile
    private var hydrated = false

    @Volatile
    private var snapshot: FilterSnapshot = FilterSnapshot.EMPTY

    private val mutableSnapshotFlow = MutableStateFlow(FilterSnapshot.EMPTY)
    internal val snapshotFlow: StateFlow<FilterSnapshot> = mutableSnapshotFlow.asStateFlow()

    val titleFilterList: List<Filter>
        get() = currentSnapshot().titleFilters
    val uploaderFilterList: List<Filter>
        get() = currentSnapshot().uploaderFilters
    val tagFilterList: List<Filter>
        get() = currentSnapshot().tagFilters
    val tagNamespaceFilterList: List<Filter>
        get() = currentSnapshot().tagNamespaceFilters
    val commenterFilterList: List<Filter>
        get() = currentSnapshot().commenterFilters
    val commentFilterList: List<Filter>
        get() = currentSnapshot().commentFilters

    fun warmAsync() {
        if (!warmStarted.compareAndSet(false, true)) return
        queue.enqueue("warm") { reloadFromDb() }
    }

    fun invalidateAndReload() {
        warmStarted.set(true)
        queue.enqueue("reload") { reloadFromDb() }
    }

    fun flushBlocking(timeoutMs: Long = SerialDbWriteQueue.DEFAULT_FLUSH_TIMEOUT_MS): Boolean = queue.flushBlocking(timeoutMs)

    internal fun currentSnapshot(): FilterSnapshot {
        if (!hydrated) {
            warmAsync()
        }
        return snapshot
    }

    fun applyTranslation(filter: Filter): String? {
        var text = filter.text ?: return null
        if (EhTagDatabase.isInitialized()) {
            when (filter.mode) {
                MODE_TAG_NAMESPACE -> {
                    EhTagDatabase.getTranslation(tag = text)?.let {
                        text = "$text ($it)"
                    }
                }

                MODE_TAG -> {
                    val index = text.indexOf(':')
                    if (index > 0) {
                        EhTagDatabase.getTranslation(
                            EhTagDatabase.namespaceToPrefix(text.substring(0, index)),
                            text.substring(index + 1),
                        )?.let {
                            text = "$text ($it)"
                        }
                    }
                }
            }
        }
        return text
    }

    fun addFilter(filter: Filter): Boolean {
        val rawText = filter.text ?: return false
        val mode = filter.mode
        if (mode !in 0 until MODE_COUNT) {
            Log.d(TAG, "Unknown mode: $mode")
            return false
        }
        val normalizedText = normalizeText(mode, rawText)
        filter.text = normalizedText
        filter.enable = true

        val key = FilterKey(mode, normalizedText)
        val seq: Long
        synchronized(stateLock) {
            val bucket = buckets[mode]
            if (bucket.any { it.text == normalizedText }) {
                return false
            }
            val entry = filter.copy(id = null, text = normalizedText, enable = true)
            bucket.add(entry)
            seq = opSeq.incrementAndGet()
            pendingOps[key] = PendingOp.Upsert(seq, entry)
            publishSnapshotLocked()
        }

        val dbCopy = Filter(mode = mode, text = normalizedText, enable = true, id = null)
        queue.enqueue("addFilter") {
            try {
                if (EhDB.addFilter(dbCopy) && dbCopy.id != null) {
                    synchronized(stateLock) {
                        val bucket = buckets[mode]
                        val idx = bucket.indexOfFirst { it.text == normalizedText }
                        if (idx >= 0 && bucket[idx].id == null) {
                            bucket[idx] = bucket[idx].copy(id = dbCopy.id)
                            publishSnapshotLocked()
                        }
                    }
                }
            } finally {
                clearPendingIfMatches(key, seq)
            }
        }
        return true
    }

    fun triggerFilter(filter: Filter) {
        val rawText = filter.text ?: return
        val mode = filter.mode
        if (mode !in 0 until MODE_COUNT) {
            Log.d(TAG, "Unknown mode: $mode")
            return
        }
        val normalizedText = normalizeText(mode, rawText)
        val key = FilterKey(mode, normalizedText)
        val targetId: Long?
        val newEnable: Boolean
        val seq: Long
        synchronized(stateLock) {
            val bucket = buckets[mode]
            val idx = findIndex(bucket, filter.id, normalizedText)
            if (idx < 0) return
            val existing = bucket[idx]
            newEnable = !(existing.enable ?: false)
            val updated = existing.copy(enable = newEnable)
            bucket[idx] = updated
            filter.enable = newEnable
            targetId = updated.id
            seq = opSeq.incrementAndGet()
            pendingOps[key] = PendingOp.Upsert(seq, updated)
            publishSnapshotLocked()
        }

        queue.enqueue("triggerFilter") {
            try {
                EhDB.updateFilterEnable(targetId, mode, normalizedText, newEnable)
            } finally {
                clearPendingIfMatches(key, seq)
            }
        }
    }

    fun deleteFilter(filter: Filter) {
        val rawText = filter.text ?: return
        val mode = filter.mode
        if (mode !in 0 until MODE_COUNT) {
            Log.d(TAG, "Unknown mode: $mode")
            return
        }
        val normalizedText = normalizeText(mode, rawText)
        val key = FilterKey(mode, normalizedText)
        val dbTarget: Filter
        val seq: Long
        synchronized(stateLock) {
            val bucket = buckets[mode]
            val idx = findIndex(bucket, filter.id, normalizedText)
            val removed = if (idx >= 0) bucket.removeAt(idx) else null
            dbTarget = removed ?: filter.copy(text = normalizedText)
            seq = opSeq.incrementAndGet()
            pendingOps[key] = PendingOp.Delete(seq)
            publishSnapshotLocked()
        }

        queue.enqueue("deleteFilter") {
            try {
                EhDB.deleteFilter(dbTarget)
            } finally {
                clearPendingIfMatches(key, seq)
            }
        }
    }

    fun needTags(): Boolean {
        val current = currentSnapshot()
        return current.enabledTags.isNotEmpty() || current.enabledTagNamespaces.isNotEmpty()
    }

    fun filterTitle(info: GalleryInfo?): Boolean {
        if (info == null) return false
        val title = info.title ?: return true
        val titles = currentSnapshot().enabledTitles
        if (titles.isEmpty()) return true
        val lowerTitle = title.lowercase(Locale.getDefault())
        return titles.none { lowerTitle.contains(it) }
    }

    fun filterUploader(info: GalleryInfo?): Boolean {
        if (info == null) return false
        val uploader = info.uploader ?: return true
        return uploader !in currentSnapshot().enabledUploaders
    }

    fun filterTag(info: GalleryInfo?): Boolean {
        if (info == null) return false
        val tags = info.simpleTags ?: return true
        val compiled = currentSnapshot().enabledTags
        if (compiled.isEmpty()) return true
        for (tag in tags) {
            val colon = tag.indexOf(':')
            val tagNamespace = if (colon < 0) null else tag.substring(0, colon)
            val tagName = if (colon < 0) tag else tag.substring(colon + 1)
            for (filter in compiled) {
                if (tagName == filter.name &&
                    (tagNamespace == null || filter.namespace == null || tagNamespace == filter.namespace)
                ) {
                    return false
                }
            }
        }
        return true
    }

    fun filterTagNamespace(info: GalleryInfo?): Boolean {
        if (info == null) return false
        val tags = info.simpleTags ?: return true
        val namespaces = currentSnapshot().enabledTagNamespaces
        if (namespaces.isEmpty()) return true
        for (tag in tags) {
            val colon = tag.indexOf(':')
            if (colon >= 0 && tag.substring(0, colon) in namespaces) {
                return false
            }
        }
        return true
    }

    fun filterCommenter(commenter: String?): Boolean {
        if (commenter == null) return false
        return commenter !in currentSnapshot().enabledCommenters
    }

    fun filterComment(comment: String?): Boolean {
        if (comment == null) return false
        return currentSnapshot().enabledCommentPatterns.none { it.matcher(comment).find() }
    }

    private fun reloadFromDb() {
        val dbList = EhDB.allFilter
        synchronized(stateLock) {
            buckets.forEach { it.clear() }
            for (raw in dbList) {
                val rawText = raw.text ?: continue
                val mode = raw.mode
                if (mode !in 0 until MODE_COUNT) {
                    Log.d(TAG, "Unknown mode: $mode")
                    continue
                }
                val normalizedText = normalizeText(mode, rawText)
                buckets[mode].add(raw.copy(text = normalizedText))
            }
            for ((key, op) in pendingOps) {
                val bucket = buckets[key.mode]
                val idx = bucket.indexOfFirst { it.text == key.text }
                when (op) {
                    is PendingOp.Upsert -> {
                        if (idx >= 0) {
                            val existingId = bucket[idx].id
                            bucket[idx] = op.filter.copy(id = op.filter.id ?: existingId)
                        } else {
                            bucket.add(op.filter.copy())
                        }
                    }

                    is PendingOp.Delete -> {
                        if (idx >= 0) {
                            bucket.removeAt(idx)
                        }
                    }
                }
            }
            hydrated = true
            publishSnapshotLocked()
        }
    }

    private fun publishSnapshotLocked() {
        val next = buildSnapshotLocked()
        snapshot = next
        mutableSnapshotFlow.value = next
    }

    private fun buildSnapshotLocked(): FilterSnapshot {
        val titleList = buckets[MODE_TITLE].map { it.copy() }
        val uploaderList = buckets[MODE_UPLOADER].map { it.copy() }
        val tagList = buckets[MODE_TAG].map { it.copy() }
        val tagNsList = buckets[MODE_TAG_NAMESPACE].map { it.copy() }
        val commenterList = buckets[MODE_COMMENTER].map { it.copy() }
        val commentList = buckets[MODE_COMMENT].map { it.copy() }

        val enabledTitles = titleList.mapNotNull { f -> f.text?.takeIf { f.enable == true } }
        val enabledUploaders = uploaderList.mapNotNullTo(HashSet()) { f -> f.text?.takeIf { f.enable == true } }
        val enabledTags = tagList.mapNotNull { f ->
            val text = f.text?.takeIf { f.enable == true } ?: return@mapNotNull null
            val colon = text.indexOf(':')
            if (colon < 0) {
                CompiledTagFilter(namespace = null, name = text)
            } else {
                CompiledTagFilter(namespace = text.substring(0, colon), name = text.substring(colon + 1))
            }
        }
        val enabledTagNamespaces = tagNsList.mapNotNullTo(HashSet()) { f -> f.text?.takeIf { f.enable == true } }
        val enabledCommenters = commenterList.mapNotNullTo(HashSet()) { f -> f.text?.takeIf { f.enable == true } }
        val enabledCommentPatterns = commentList.mapNotNull { f ->
            val text = f.text?.takeIf { f.enable == true } ?: return@mapNotNull null
            try {
                Pattern.compile(text)
            } catch (e: PatternSyntaxException) {
                Log.w(TAG, "Ignoring invalid comment filter regex: $text", e)
                null
            }
        }

        return FilterSnapshot(
            titleFilters = titleList,
            uploaderFilters = uploaderList,
            tagFilters = tagList,
            tagNamespaceFilters = tagNsList,
            commenterFilters = commenterList,
            commentFilters = commentList,
            enabledTitles = enabledTitles,
            enabledUploaders = enabledUploaders,
            enabledTags = enabledTags,
            enabledTagNamespaces = enabledTagNamespaces,
            enabledCommenters = enabledCommenters,
            enabledCommentPatterns = enabledCommentPatterns,
        )
    }

    private fun normalizeText(mode: Int, text: String): String = when (mode) {
        MODE_TITLE, MODE_TAG, MODE_TAG_NAMESPACE -> text.lowercase(Locale.getDefault())
        else -> text
    }

    private fun findIndex(bucket: List<Filter>, id: Long?, normalizedText: String): Int {
        if (id != null) {
            val byId = bucket.indexOfFirst { it.id == id }
            if (byId >= 0) return byId
        }
        return bucket.indexOfFirst { it.text == normalizedText }
    }

    private fun clearPendingIfMatches(key: FilterKey, seq: Long) {
        synchronized(stateLock) {
            if (pendingOps[key]?.seq == seq) {
                pendingOps.remove(key)
            }
        }
    }
}
