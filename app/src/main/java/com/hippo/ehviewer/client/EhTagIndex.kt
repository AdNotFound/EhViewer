/*
 * Copyright 2026 AdNotFound
 *
 * This file is part of EhViewer
 *
 * EhViewer is free software: you can redistribute it and/or
 * modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * EhViewer is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with EhViewer.
 * If not, see <https://www.gnu.org/licenses/>.
 */
package com.hippo.ehviewer.client

import java.util.Locale
import java.util.PriorityQueue

data class TagSuggestionResult(
    val prefix: String,
    val tag: String,
    val translation: String?,
    val fullKeyword: String,
    val isNamespace: Boolean = false,
)

class EhTagIndex private constructor(
    private val namespaceLabels: Map<String, String>,
    private val buckets: Map<String, List<TagEntry>>,
    private val allEntries: List<TagEntry>,
    private val prefixRanges: Map<String, IntRange>,
) {
    private val charIndex = CharBitIndex(allEntries)
    private data class TagEntry(
        val prefix: String,
        val tag: String,
        val translation: String,
        val normalizedTag: String,
        val normalizedTranslation: String,
        val wordStarts: List<String>,
        val aliases: List<String>,
        val namespaceWeight: Int,
        val curatedBoost: Int,
    )

    private data class ScoredEntry(
        val entry: TagEntry,
        val score: Int,
    ) : Comparable<ScoredEntry> {
        override fun compareTo(other: ScoredEntry): Int {
            // Min-heap order: lowest score / longest tag / alphabetically last comes out first
            val scoreCmp = score.compareTo(other.score)
            if (scoreCmp != 0) return scoreCmp
            val lenCmp = other.entry.tag.length.compareTo(entry.tag.length)
            if (lenCmp != 0) return lenCmp
            return other.entry.tag.compareTo(entry.tag)
        }
    }

    fun getNamespaceLabel(prefix: String, translate: Boolean): String? {
        val info = PREFIX_TO_NAMESPACE[prefix] ?: return prefix
        return if (translate) {
            namespaceLabels[info.fullName] ?: info.fullName
        } else {
            info.fullName
        }
    }

    fun suggest(
        keyword: String,
        translate: Boolean,
        limit: Int = DEFAULT_LIMIT,
        contiguousOnly: Boolean = false,
    ): List<TagSuggestionResult> {
        if (limit <= 0 || keyword.isEmpty()) return emptyList()

        val colonIdx = keyword.indexOf(':')
        if (colonIdx >= 0) {
            val rawNs = keyword.substring(0, colonIdx).trim().lowercase(Locale.ROOT)
            val resolvedPrefix = NAMESPACE_TO_PREFIX[rawNs] ?: rawNs.takeIf { it in buckets }
            if (resolvedPrefix != null) {
                val rawTagQuery = stripQuotes(keyword.substring(colonIdx + 1)).trim()
                val bucket = buckets[resolvedPrefix].orEmpty()
                return if (rawTagQuery.isEmpty()) {
                    suggestNamespaceBrowse(bucket, translate, limit)
                } else {
                    suggestScored(resolvedPrefix, rawTagQuery, translate, limit, contiguousOnly)
                }
            }
        }

        val cleanQuery = stripQuotes(keyword).trim()
        if (cleanQuery.isEmpty()) return emptyList()

        val results = ArrayList<TagSuggestionResult>(limit)
        if (colonIdx < 0 && !contiguousOnly) {
            matchNamespaces(cleanQuery, translate, MAX_NAMESPACE_SUGGESTIONS, results)
        }
        val remaining = limit - results.size
        if (remaining > 0) {
            results.addAll(suggestScored(null, cleanQuery, translate, remaining, contiguousOnly))
        }
        return results
    }

    private fun matchNamespaces(
        query: String,
        translate: Boolean,
        maxCount: Int,
        out: MutableList<TagSuggestionResult>,
    ) {
        val qLower = query.lowercase(Locale.ROOT)
        for (ns in NAMESPACES) {
            if (out.size >= maxCount) break
            val localized = if (translate) namespaceLabels[ns.fullName] else null
            val matchesEnglish = (qLower.length >= 2 && ns.fullName.startsWith(qLower)) || ns.prefix == qLower
            val matchesLocalized = localized != null && localized.contains(query, ignoreCase = true)
            if (matchesEnglish || matchesLocalized) {
                out.add(
                    TagSuggestionResult(
                        prefix = ns.prefix,
                        tag = ns.fullName,
                        translation = localized,
                        fullKeyword = "${ns.fullName}:",
                        isNamespace = true,
                    ),
                )
            }
        }
    }

    private fun suggestNamespaceBrowse(
        bucket: List<TagEntry>,
        translate: Boolean,
        limit: Int,
    ): List<TagSuggestionResult> {
        val heap = PriorityQueue<ScoredEntry>(limit + 1)
        for (entry in bucket) {
            val score = entry.curatedBoost - entry.tag.length * 4
            offerTopK(heap, ScoredEntry(entry, score), limit)
        }
        return drainTopK(heap, translate)
    }

    private fun suggestScored(
        prefix: String?,
        query: String,
        translate: Boolean,
        limit: Int,
        contiguousOnly: Boolean,
    ): List<TagSuggestionResult> {
        val qLower = query.lowercase(Locale.ROOT)
        val qNorm = normalize(qLower)
        if (qNorm.isEmpty()) return emptyList()

        val terms = qLower.split(' ', '_').filter { it.isNotEmpty() }
        val multiTerm = terms.size > 1
        val termNorms = if (multiTerm) terms.map(::normalize).filter { it.isNotEmpty() } else emptyList()

        val heap = PriorityQueue<ScoredEntry>(limit + 1)
        fun consider(entry: TagEntry) {
            val matchScore = when {
                contiguousOnly -> scoreContiguous(entry, qLower, qNorm, translate)
                multiTerm -> scoreMultiTerm(entry, terms, termNorms, qNorm, translate)
                else -> scoreSingleTerm(entry, qLower, qNorm, translate)
            }
            if (matchScore <= 0) return
            val totalScore = matchScore + entry.namespaceWeight + entry.curatedBoost - entry.tag.length * 4
            offerTopK(heap, ScoredEntry(entry, totalScore), limit)
        }
        // Every scoring path implies the entry contains all query characters in
        // its normalized tag, translation, or aliases, so the bitset only
        // prunes entries that would score 0. Scoring itself is unchanged.
        // Small namespaces keep the original bucket scan; larger ones AND
        // only the words covering their contiguous range in allEntries.
        val bucket = prefix?.let { buckets[it].orEmpty() }
        if (bucket != null && bucket.size <= SMALL_BUCKET_LIMIT) {
            bucket.forEach(::consider)
        } else {
            val range = prefix?.let { prefixRanges[it] }
            if (prefix == null || range != null) {
                charIndex.forEachCandidate(qNorm, range) { consider(allEntries[it]) }
            }
        }
        return drainTopK(heap, translate)
    }

    private fun scoreContiguous(
        entry: TagEntry,
        qLower: String,
        qNorm: String,
        translate: Boolean,
    ): Int {
        if (entry.normalizedTag == qNorm ||
            (translate && entry.normalizedTranslation.isNotEmpty() && entry.normalizedTranslation == qNorm)
        ) {
            return SCORE_EXACT
        }
        if (entry.normalizedTag.startsWith(qNorm) ||
            (translate && entry.normalizedTranslation.isNotEmpty() && entry.normalizedTranslation.startsWith(qNorm))
        ) {
            return SCORE_PREFIX
        }
        if (entry.tag.contains(qLower, ignoreCase = true) ||
            (translate && entry.translation.isNotEmpty() && entry.translation.contains(qLower, ignoreCase = true))
        ) {
            return SCORE_CONTAIN
        }
        return 0
    }

    private fun scoreSingleTerm(
        entry: TagEntry,
        qLower: String,
        qNorm: String,
        translate: Boolean,
    ): Int {
        if (entry.normalizedTag == qNorm ||
            (translate && entry.normalizedTranslation.isNotEmpty() && entry.normalizedTranslation == qNorm) ||
            (translate && entry.aliases.any { it == qLower })
        ) {
            return SCORE_EXACT
        }
        if (entry.normalizedTag.startsWith(qNorm) ||
            (translate && entry.normalizedTranslation.isNotEmpty() && entry.normalizedTranslation.startsWith(qNorm)) ||
            (translate && entry.aliases.any { it.startsWith(qLower) })
        ) {
            return SCORE_PREFIX
        }
        if (entry.wordStarts.any { it.startsWith(qLower) }) {
            return SCORE_WORD_BOUNDARY
        }
        if (entry.normalizedTag.contains(qNorm) ||
            (translate && entry.normalizedTranslation.isNotEmpty() && entry.normalizedTranslation.contains(qNorm)) ||
            (translate && entry.aliases.any { it.contains(qLower) })
        ) {
            return SCORE_CONTAIN
        }
        return 0
    }

    private fun scoreMultiTerm(
        entry: TagEntry,
        terms: List<String>,
        termNorms: List<String>,
        qNorm: String,
        translate: Boolean,
    ): Int {
        if (entry.normalizedTag == qNorm ||
            (translate && entry.normalizedTranslation.isNotEmpty() && entry.normalizedTranslation == qNorm)
        ) {
            return SCORE_EXACT
        }
        val allInTag = termNorms.all { term -> entry.normalizedTag.contains(term) }
        val allInTrans = translate &&
            entry.normalizedTranslation.isNotEmpty() &&
            termNorms.all { term -> entry.normalizedTranslation.contains(term) }
        if (!allInTag && !allInTrans) return 0

        val allWordStarts = allInTag && terms.all { term -> entry.wordStarts.any { it.startsWith(term) } }
        return if (allWordStarts || entry.normalizedTag.startsWith(qNorm)) {
            SCORE_PREFIX
        } else {
            SCORE_WORD_BOUNDARY
        }
    }

    private fun offerTopK(
        heap: PriorityQueue<ScoredEntry>,
        candidate: ScoredEntry,
        limit: Int,
    ) {
        if (heap.size < limit) {
            heap.offer(candidate)
        } else {
            val weakest = heap.peek()
            if (weakest != null && candidate > weakest) {
                heap.poll()
                heap.offer(candidate)
            }
        }
    }

    private fun drainTopK(
        heap: PriorityQueue<ScoredEntry>,
        translate: Boolean,
    ): List<TagSuggestionResult> {
        if (heap.isEmpty()) return emptyList()
        val sorted = ArrayList<ScoredEntry>(heap.size)
        while (heap.isNotEmpty()) {
            sorted.add(heap.poll()!!)
        }
        sorted.reverse()
        return sorted.map { (entry, _) ->
            TagSuggestionResult(
                prefix = entry.prefix,
                tag = entry.tag,
                translation = entry.translation.takeIf { translate && it.isNotEmpty() },
                fullKeyword = "${entry.prefix}:${entry.tag}",
            )
        }
    }

    // One bit per entry, grouped by the low byte of each character in the
    // normalized tag, translation, and aliases. Low-byte collisions only add
    // candidates; scoring still checks the complete fields. Adapted from the
    // upstream search-suggestion refactor.
    private class CharBitIndex(entries: List<TagEntry>) {
        private val blocks = (entries.size + 63) / 64
        private val index = LongArray(256 * blocks)

        init {
            entries.forEachIndexed { i, entry ->
                indexKey(i, entry.normalizedTag)
                indexKey(i, entry.normalizedTranslation)
                entry.aliases.forEach { indexKey(i, it) }
            }
        }

        private fun indexKey(i: Int, key: String) {
            for (char in key) {
                val offset = (char.code and 255) * blocks + i / 64
                index[offset] = index[offset] or (1L shl (i % 64))
            }
        }

        inline fun forEachCandidate(key: String, range: IntRange?, action: (Int) -> Unit) {
            if (blocks == 0 || range?.isEmpty() == true) return
            // AND every distinct low byte: discriminating characters late in
            // a long query prune most, and a zero word breaks out early.
            val buckets = IntArray(minOf(key.length, 256))
            var bucketCount = 0
            val seen = BooleanArray(256)
            for (char in key) {
                val bucket = char.code and 255
                if (!seen[bucket]) {
                    seen[bucket] = true
                    buckets[bucketCount++] = bucket
                    if (bucketCount == 256) break
                }
            }
            if (bucketCount == 0) return
            val firstBlock = (range?.first ?: 0) / 64
            val lastBlock = (range?.last ?: (blocks * 64 - 1)) / 64
            for (block in firstBlock..lastBlock) {
                var bits = -1L
                if (range != null) {
                    if (block == firstBlock) bits = bits and (-1L shl (range.first % 64))
                    if (block == lastBlock && range.last % 64 != 63) {
                        bits = bits and ((1L shl (range.last % 64 + 1)) - 1)
                    }
                }
                for (j in 0 until bucketCount) {
                    bits = bits and index[buckets[j] * blocks + block]
                    if (bits == 0L) break
                }
                while (bits != 0L) {
                    action(block * 64 + bits.countTrailingZeroBits())
                    bits = bits and (bits - 1)
                }
            }
        }
    }

    data class NamespaceSpec(
        val prefix: String,
        val fullName: String,
        val weight: Int,
    )

    companion object {
        const val NAMESPACE_META_PREFIX = "n"
        private const val DEFAULT_LIMIT = 40
        private const val MAX_NAMESPACE_SUGGESTIONS = 3
        private const val SMALL_BUCKET_LIMIT = 1024
        private const val SCORE_EXACT = 10_000
        private const val SCORE_PREFIX = 5_000
        private const val SCORE_WORD_BOUNDARY = 3_200
        private const val SCORE_CONTAIN = 1_200

        val EMPTY = EhTagIndex(emptyMap(), emptyMap(), emptyList(), emptyMap())

        val NAMESPACES = listOf(
            NamespaceSpec("f", "female", 60),
            NamespaceSpec("m", "male", 55),
            NamespaceSpec("p", "parody", 50),
            NamespaceSpec("c", "character", 48),
            NamespaceSpec("a", "artist", 46),
            NamespaceSpec("g", "group", 42),
            NamespaceSpec("l", "language", 40),
            NamespaceSpec("x", "mixed", 35),
            NamespaceSpec("o", "other", 32),
            NamespaceSpec("cos", "cosplayer", 28),
            NamespaceSpec("loc", "location", 24),
            NamespaceSpec("r", "reclass", 20),
        )

        private val NAMESPACE_TO_PREFIX = NAMESPACES.associate { it.fullName to it.prefix }
        private val PREFIX_TO_NAMESPACE = NAMESPACES.associateBy { it.prefix }

        private val LANGUAGE_ALIASES = mapOf(
            "chinese" to listOf("中文", "汉化", "zh", "cn"),
            "translated" to listOf("汉化", "翻译"),
            "english" to listOf("英文", "英语", "en"),
            "japanese" to listOf("日语", "日文", "jp", "ja"),
            "korean" to listOf("韩语", "韩文", "kr", "ko"),
            "textless" to listOf("无字"),
        )

        private val CURATED_BOOSTS = mapOf(
            "l:chinese" to 1000,
            "l:translated" to 900,
            "l:english" to 800,
            "l:japanese" to 700,
            "l:korean" to 600,
            "l:rewrite" to 500,
            "l:textless" to 400,
        )

        fun namespaceToPrefix(namespace: String): String? = NAMESPACE_TO_PREFIX[namespace]

        fun isKnownNamespaceOrPrefix(value: String): Boolean =
            value in NAMESPACE_TO_PREFIX || value in PREFIX_TO_NAMESPACE

        fun fromTagGroups(tagGroups: Map<String, Map<String, String>>): EhTagIndex {
            val nsLabels = HashMap<String, String>()
            tagGroups[NAMESPACE_META_PREFIX]?.forEach { (k, v) ->
                val trimmed = v.trim()
                if (trimmed.isNotEmpty()) {
                    nsLabels[k] = trimmed
                }
            }

            val buckets = HashMap<String, MutableList<TagEntry>>()
            val allEntries = ArrayList<TagEntry>(65_536)
            val prefixRanges = HashMap<String, IntRange>()

            for ((prefix, group) in tagGroups) {
                if (prefix == NAMESPACE_META_PREFIX) continue
                val weight = PREFIX_TO_NAMESPACE[prefix]?.weight ?: 10
                val bucket = buckets.getOrPut(prefix) { ArrayList(group.size) }
                val rangeStart = allEntries.size
                for ((tag, rawHint) in group) {
                    val translation = rawHint.trim()
                    val lowerTag = tag.lowercase(Locale.ROOT)
                    val entry = TagEntry(
                        prefix = prefix,
                        tag = tag,
                        translation = translation,
                        normalizedTag = normalize(lowerTag),
                        normalizedTranslation = normalize(translation.lowercase(Locale.ROOT)),
                        wordStarts = lowerTag.split(' ', '-', '_').filter { it.isNotEmpty() },
                        aliases = if (prefix == "l") LANGUAGE_ALIASES[lowerTag].orEmpty() else emptyList(),
                        namespaceWeight = weight,
                        curatedBoost = CURATED_BOOSTS["$prefix:$lowerTag"] ?: 0,
                    )
                    bucket.add(entry)
                    allEntries.add(entry)
                }
                // Entries are appended per prefix, so each namespace occupies
                // one contiguous range the bitset query can restrict to.
                if (allEntries.size > rangeStart) {
                    prefixRanges[prefix] = rangeStart until allEntries.size
                }
            }
            return EhTagIndex(nsLabels, buckets, allEntries, prefixRanges)
        }

        private fun normalize(text: String): String {
            if (text.indexOf(' ') < 0 && text.indexOf('_') < 0) return text
            val sb = StringBuilder(text.length)
            for (ch in text) {
                if (ch != ' ' && ch != '_') {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }

        private fun stripQuotes(text: String): String = text.removePrefix("\"").removeSuffix("\"")
    }
}
