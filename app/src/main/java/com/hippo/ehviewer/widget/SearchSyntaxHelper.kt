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
package com.hippo.ehviewer.widget

import android.content.Context
import androidx.annotation.StringRes
import com.hippo.ehviewer.R
import com.hippo.ehviewer.client.EhTagDatabase
import com.hippo.ehviewer.client.EhTagIndex
import com.hippo.ehviewer.client.TagSuggestionResult
import java.util.Locale

enum class SearchSyntaxMode {
    NONE,
    GALLERY,
    FAVORITES,
}

enum class InsertBehavior {
    PREFIX,
    SURROUND_QUOTES,
    SUFFIX_ON_WORD,
}

data class TagSuggestionMatch(
    val replaceStart: Int,
    val operatorPrefix: String,
    val results: List<TagSuggestionResult>,
)

data class ActiveToken(
    val start: Int,
    val rawToken: String,
)

data class SearchQualifier(
    val token: String,
    @param:StringRes val chipLabelRes: Int,
    @param:StringRes val descriptionRes: Int,
    @param:StringRes val valueHintRes: Int? = null,
    val behavior: InsertBehavior = InsertBehavior.PREFIX,
    val quoteValue: Boolean = false,
    val scopes: Set<SearchSyntaxMode>,
    val matchKeywords: List<String> = emptyList(),
)

object SearchSyntaxHelper {
    private val QUALIFIERS = listOf(
        SearchQualifier(
            token = "favnote:",
            quoteValue = true,
            chipLabelRes = R.string.search_syntax_chip_favnote,
            descriptionRes = R.string.search_syntax_desc_favnote,
            valueHintRes = R.string.search_syntax_hint_favnote,
            behavior = InsertBehavior.PREFIX,
            scopes = setOf(SearchSyntaxMode.FAVORITES),
            matchKeywords = listOf("note"),
        ),
        SearchQualifier(
            token = "-",
            chipLabelRes = R.string.search_syntax_chip_exclude,
            descriptionRes = R.string.search_syntax_desc_exclude,
            behavior = InsertBehavior.PREFIX,
            scopes = setOf(SearchSyntaxMode.GALLERY, SearchSyntaxMode.FAVORITES),
        ),
        SearchQualifier(
            token = "~",
            chipLabelRes = R.string.search_syntax_chip_or,
            descriptionRes = R.string.search_syntax_desc_or,
            behavior = InsertBehavior.PREFIX,
            scopes = setOf(SearchSyntaxMode.GALLERY, SearchSyntaxMode.FAVORITES),
        ),
        SearchQualifier(
            token = "uploader:",
            quoteValue = true,
            chipLabelRes = R.string.search_syntax_chip_uploader,
            descriptionRes = R.string.search_syntax_desc_uploader,
            valueHintRes = R.string.search_syntax_hint_uploader,
            behavior = InsertBehavior.PREFIX,
            scopes = setOf(SearchSyntaxMode.GALLERY, SearchSyntaxMode.FAVORITES),
            matchKeywords = listOf("user"),
        ),
        SearchQualifier(
            token = "title:",
            quoteValue = true,
            chipLabelRes = R.string.search_syntax_chip_title,
            descriptionRes = R.string.search_syntax_desc_title,
            valueHintRes = R.string.search_syntax_hint_title,
            behavior = InsertBehavior.PREFIX,
            scopes = setOf(SearchSyntaxMode.GALLERY),
        ),
        SearchQualifier(
            token = "weak:",
            chipLabelRes = R.string.search_syntax_chip_weak,
            descriptionRes = R.string.search_syntax_desc_weak,
            valueHintRes = R.string.search_syntax_hint_weak,
            behavior = InsertBehavior.PREFIX,
            scopes = setOf(SearchSyntaxMode.GALLERY),
        ),
        SearchQualifier(
            token = "\"\"",
            chipLabelRes = R.string.search_syntax_chip_phrase,
            descriptionRes = R.string.search_syntax_desc_phrase,
            behavior = InsertBehavior.SURROUND_QUOTES,
            scopes = setOf(SearchSyntaxMode.GALLERY, SearchSyntaxMode.FAVORITES),
        ),
        SearchQualifier(
            token = "tag:",
            chipLabelRes = R.string.search_syntax_chip_tag,
            descriptionRes = R.string.search_syntax_desc_tag,
            valueHintRes = R.string.search_syntax_hint_tag,
            behavior = InsertBehavior.PREFIX,
            scopes = setOf(SearchSyntaxMode.GALLERY),
        ),
        SearchQualifier(
            token = "comment:",
            quoteValue = true,
            chipLabelRes = R.string.search_syntax_chip_comment,
            descriptionRes = R.string.search_syntax_desc_comment,
            valueHintRes = R.string.search_syntax_hint_comment,
            behavior = InsertBehavior.PREFIX,
            scopes = setOf(SearchSyntaxMode.GALLERY),
        ),
        SearchQualifier(
            token = "gid:",
            chipLabelRes = R.string.search_syntax_chip_gid,
            descriptionRes = R.string.search_syntax_desc_gid,
            valueHintRes = R.string.search_syntax_hint_gid,
            behavior = InsertBehavior.PREFIX,
            scopes = setOf(SearchSyntaxMode.GALLERY),
        ),
        SearchQualifier(
            token = "$",
            chipLabelRes = R.string.search_syntax_chip_exact_end,
            descriptionRes = R.string.search_syntax_desc_exact_end,
            behavior = InsertBehavior.SUFFIX_ON_WORD,
            scopes = setOf(SearchSyntaxMode.GALLERY, SearchSyntaxMode.FAVORITES),
        ),
    )

    /**
     * Extract the currently-edited space-delimited token at the end of [text],
     * keeping spaces inside an unclosed `"..."` quote span together.
     */
    fun extractActiveToken(text: String): ActiveToken {
        if (text.isEmpty()) return ActiveToken(0, "")
        var inQuotes = false
        var lastUnquotedSpace = -1
        for (i in text.indices) {
            when (text[i]) {
                '"' -> inQuotes = !inQuotes
                ' ' -> if (!inQuotes) lastUnquotedSpace = i
            }
        }
        val start = lastUnquotedSpace + 1
        return ActiveToken(start, text.substring(start))
    }

    fun replaceActiveToken(text: String, replacement: String): String {
        val active = extractActiveToken(text)
        return text.substring(0, active.start) + replacement
    }

    /**
     * When the user types an unquoted multi-word tag after a namespace prefix
     * (e.g. `f:sole female` or `-weak:f:big bre`), return the full span starting
     * at the namespace token so suggestions and replacement cover the whole tag.
     */
    fun extractUnclosedNamespaceToken(text: String): ActiveToken? {
        val segments = splitUnquotedSegments(text)
        if (segments.size < 2) return null
        var idx = segments.lastIndex
        while (idx >= 1) {
            val seg = segments[idx].rawToken
            if (!isPlainContinuationWord(seg)) break
            idx--
        }
        if (idx == segments.lastIndex) return null
        val head = segments[idx]
        if (!isUnclosedNamespaceHead(head.rawToken)) return null
        return ActiveToken(head.start, text.substring(head.start))
    }

    /**
     * Candidate multi-word trailing tag spans (up to 3 words, e.g. `sole female`
     * or `-sole female`) when no namespace prefix was typed.
     */
    fun extractTrailingPhraseCandidates(text: String, maxWords: Int = 3): List<ActiveToken> {
        val segments = splitUnquotedSegments(text)
        if (segments.size < 2) return emptyList()
        val endIdx = segments.lastIndex
        if (!isPlainContinuationWord(segments[endIdx].rawToken)) return emptyList()
        var startIdx = endIdx - 1
        while (startIdx >= 0 && endIdx - startIdx + 1 <= maxWords) {
            val seg = segments[startIdx].rawToken
            if (isPlainContinuationWord(seg)) {
                startIdx--
            } else if (isPlainOperatorHead(seg)) {
                startIdx--
                break
            } else {
                break
            }
        }
        val firstValid = startIdx + 1
        if (firstValid >= endIdx) return emptyList()
        val candidates = ArrayList<ActiveToken>(endIdx - firstValid)
        for (i in firstValid until endIdx) {
            val start = segments[i].start
            candidates.add(ActiveToken(start, text.substring(start)))
        }
        return candidates
    }

    private fun splitUnquotedSegments(text: String): List<ActiveToken> {
        if (text.isEmpty()) return emptyList()
        val result = mutableListOf<ActiveToken>()
        var inQuotes = false
        var segStart = -1
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '"') {
                if (segStart < 0) segStart = i
                inQuotes = !inQuotes
            } else if (ch == ' ' && !inQuotes) {
                if (segStart >= 0) {
                    result.add(ActiveToken(segStart, text.substring(segStart, i)))
                    segStart = -1
                }
            } else if (segStart < 0) {
                segStart = i
            }
        }
        if (segStart >= 0) {
            result.add(ActiveToken(segStart, text.substring(segStart)))
        } else {
            // Trailing unquoted space: no active trailing segment
            return emptyList()
        }
        return result
    }

    private fun isPlainContinuationWord(token: String): Boolean =
        token.isNotEmpty() &&
            !token.startsWith("-") &&
            !token.startsWith("~") &&
            !token.contains(':') &&
            !token.contains('"') &&
            !token.contains('$')

    private fun isPlainOperatorHead(token: String): Boolean {
        val (op, bare) = splitTagSearchPrefix(token)
        return op.isNotEmpty() && bare.isNotEmpty() && isPlainContinuationWord(bare)
    }

    private fun isUnclosedNamespaceHead(token: String): Boolean {
        if (token.endsWith("$") || token.endsWith("\"") || token.endsWith(":")) return false
        val (_, bare) = splitTagSearchPrefix(token)
        if (bare.isEmpty() || isNonTagQualifierToken(bare)) return false
        val colonIdx = bare.indexOf(':')
        if (colonIdx <= 0) return false
        val ns = bare.substring(0, colonIdx).lowercase(Locale.ROOT)
        return EhTagIndex.isKnownNamespaceOrPrefix(ns)
    }

    fun qualifiersForMode(mode: SearchSyntaxMode): List<SearchQualifier> =
        if (mode == SearchSyntaxMode.NONE) emptyList() else QUALIFIERS.filter { mode in it.scopes }

    fun splitOperatorPrefix(token: String): Pair<String, String> =
        if (token.startsWith("-") || token.startsWith("~")) {
            token.substring(0, 1) to token.substring(1)
        } else {
            "" to token
        }

    /**
     * Like [splitOperatorPrefix], but also strips a following `tag:` / `weak:`
     * qualifier, so tag suggestions keep working after them
     * (e.g. `-weak:female:big` -> `-weak:` + `female:big`).
     */
    fun splitTagSearchPrefix(token: String): Pair<String, String> {
        val (operator, rest) = splitOperatorPrefix(token)
        val qualifier = TAG_QUALIFIERS.firstOrNull { rest.startsWith(it, ignoreCase = true) }
            ?: return operator to rest
        return operator + rest.substring(0, qualifier.length) to rest.substring(qualifier.length)
    }

    private val TAG_QUALIFIERS = listOf("tag:", "weak:")
    private val NON_TAG_QUALIFIERS = listOf("favnote:", "uploader:", "title:", "comment:", "gid:")

    /** True when [token] starts with a qualifier whose value is not a tag. */
    fun isNonTagQualifierToken(token: String): Boolean =
        NON_TAG_QUALIFIERS.any { token.startsWith(it, ignoreCase = true) }

    /**
     * Wrap a chosen tag suggestion for insertion: append `$` for exact match,
     * quote multi-word tags after the namespace colon, and keep any operator /
     * `tag:` / `weak:` prefix outside the quotes
     * (e.g. `weak:female:big breasts` -> `weak:female:"big breasts$"`).
     */
    fun wrapTagKeyword(keyword: String): String {
        if (keyword.endsWith(':')) return keyword
        val (prefix, bare) = splitTagSearchPrefix(keyword)
        if (!bare.contains(' ')) return "$keyword$ "
        val colon = bare.indexOf(':')
        return if (colon >= 0) {
            "$prefix${bare.substring(0, colon + 1)}\"${bare.substring(colon + 1)}$\" "
        } else {
            "$prefix\"$bare$\" "
        }
    }

    fun matchQualifiers(mode: SearchSyntaxMode, rawToken: String): List<SearchQualifier> {
        if (mode == SearchSyntaxMode.NONE || rawToken.isEmpty()) return emptyList()
        val (_, clean) = splitOperatorPrefix(rawToken)
        val lower = clean.lowercase(Locale.ROOT)
        if (lower.isEmpty()) {
            // User just typed "-" or "~"
            return emptyList()
        }
        if (lower.endsWith(":")) {
            return emptyList()
        }
        return qualifiersForMode(mode).filter { q ->
            q.token.endsWith(":") && (
                (lower.length >= 2 && q.token.startsWith(lower)) ||
                    q.matchKeywords.any { kw -> kw != q.token && lower == kw }
                )
        }.take(3)
    }

    fun exactPrefixHint(mode: SearchSyntaxMode, rawToken: String): SearchQualifier? {
        if (mode == SearchSyntaxMode.NONE || rawToken.isEmpty()) return null
        val (_, clean) = splitOperatorPrefix(rawToken)
        val lower = clean.lowercase(Locale.ROOT)
        if (!lower.endsWith(":")) return null
        return qualifiersForMode(mode).firstOrNull { it.token == lower && it.valueHintRes != null }
    }

    fun queryTagSuggestions(
        text: String,
        translate: Boolean,
        maxSuggestions: Int,
    ): TagSuggestionMatch? {
        if (!EhTagDatabase.isInitialized()) return null
        val activeToken = extractActiveToken(text)
        if (activeToken.rawToken.isEmpty()) return null

        var replaceStart = activeToken.start
        var (operatorPrefix, bareToken) = splitTagSearchPrefix(activeToken.rawToken)
        var results: List<TagSuggestionResult> = emptyList()

        val unclosedNsToken = extractUnclosedNamespaceToken(text)
        if (unclosedNsToken != null) {
            val (nsOp, nsBare) = splitTagSearchPrefix(unclosedNsToken.rawToken)
            if (nsBare.isNotEmpty() && !isNonTagQualifierToken(nsBare)) {
                val nsHits = EhTagDatabase.suggestTags(nsBare, translate, maxSuggestions, contiguousOnly = true)
                if (nsHits.isNotEmpty()) {
                    replaceStart = unclosedNsToken.start
                    operatorPrefix = nsOp
                    results = nsHits
                }
            }
        }

        if (results.isEmpty()) {
            val phraseMatch = findPhraseTagSuggestions(text, translate, maxSuggestions)
            if (phraseMatch != null) {
                replaceStart = phraseMatch.replaceStart
                operatorPrefix = phraseMatch.operatorPrefix
                results = phraseMatch.results
            } else if (bareToken.isNotEmpty() && !isNonTagQualifierToken(bareToken)) {
                results = EhTagDatabase.suggestTags(bareToken, translate, maxSuggestions)
            }
        }

        return results.takeIf { it.isNotEmpty() }?.let {
            TagSuggestionMatch(replaceStart, operatorPrefix, it)
        }
    }

    private fun findPhraseTagSuggestions(
        text: String,
        translate: Boolean,
        maxSuggestions: Int,
    ): TagSuggestionMatch? {
        for (candidate in extractTrailingPhraseCandidates(text)) {
            val (op, bare) = splitTagSearchPrefix(candidate.rawToken)
            if (bare.isEmpty() || isNonTagQualifierToken(bare)) continue
            val hits = EhTagDatabase.suggestTags(bare, translate, maxSuggestions, contiguousOnly = true)
            if (hits.any { !it.isNamespace }) {
                return TagSuggestionMatch(candidate.start, op, hits)
            }
        }
        return null
    }

    fun formatOperatorLabel(context: Context, operatorPrefix: String): String? {
        if (operatorPrefix.isEmpty()) return null
        val parts = mutableListOf<String>()
        if (operatorPrefix.startsWith("-")) {
            parts.add(context.getString(R.string.search_syntax_op_exclude))
        } else if (operatorPrefix.startsWith("~")) {
            parts.add(context.getString(R.string.search_syntax_op_or))
        }
        if (operatorPrefix.endsWith("weak:", ignoreCase = true)) {
            parts.add(context.getString(R.string.search_syntax_op_weak))
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}
