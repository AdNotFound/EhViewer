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
package com.hippo.ehviewer.client.data

import android.os.Parcelable
import java.util.regex.Pattern

interface GalleryInfo :
    AbstractGalleryInfo,
    Parcelable {
    fun generateSLang() {
        simpleLanguage = simpleTags?.let { generateSLangFromTags(it) }
            ?: title?.let { generateSLangFromTitle(it) }
    }

    private fun generateSLangFromTags(simpleTags: Array<String>): String? {
        for (tag in simpleTags) {
            for (i in S_LANGS.indices) {
                if (S_LANG_TAGS[i] == tag) {
                    return S_LANGS[i]
                }
            }
        }
        return null
    }

    private fun generateSLangFromTitle(title: String): String? {
        for (i in S_LANGS.indices) {
            if (S_LANG_PATTERNS[i].matcher(title).find()) {
                return S_LANGS[i]
            }
        }
        return null
    }

    companion object {
        /**
         * ISO 639-1
         */
        private const val S_LANG_JA = "JA"
        private const val S_LANG_EN = "EN"
        private const val S_LANG_ZH = "ZH"
        private const val S_LANG_NL = "NL"
        private const val S_LANG_FR = "FR"
        private const val S_LANG_DE = "DE"
        private const val S_LANG_HU = "HU"
        private const val S_LANG_IT = "IT"
        private const val S_LANG_KO = "KO"
        private const val S_LANG_PL = "PL"
        private const val S_LANG_PT = "PT"
        private const val S_LANG_RU = "RU"
        private const val S_LANG_ES = "ES"
        private const val S_LANG_TH = "TH"
        private const val S_LANG_VI = "VI"
        val S_LANGS = arrayOf(
            S_LANG_EN,
            S_LANG_ZH,
            S_LANG_ES,
            S_LANG_KO,
            S_LANG_RU,
            S_LANG_FR,
            S_LANG_PT,
            S_LANG_TH,
            S_LANG_DE,
            S_LANG_IT,
            S_LANG_VI,
            S_LANG_PL,
            S_LANG_HU,
            S_LANG_NL,
        )
        val S_LANG_PATTERNS = arrayOf(
            Pattern.compile(
                "[(\\[]eng(?:lish)?[)\\]]|英訳",
                Pattern.CASE_INSENSITIVE,
            ),
            // [(（\[]ch(?:inese)?[)）\]]|[汉漢]化|中[国國][语語]|中文|中国翻訳
            Pattern.compile(
                "[(\uFF08\\[]ch(?:inese)?[)\uFF09\\]]|[汉漢]化|中[国國][语語]|中文|中国翻訳",
                Pattern.CASE_INSENSITIVE,
            ),
            Pattern.compile(
                "[(\\[]spanish[)\\]]|[(\\[]Español[)\\]]|スペイン翻訳",
                Pattern.CASE_INSENSITIVE,
            ),
            Pattern.compile("[(\\[]korean?[)\\]]|韓国翻訳", Pattern.CASE_INSENSITIVE),
            Pattern.compile("[(\\[]rus(?:sian)?[)\\]]|ロシア翻訳", Pattern.CASE_INSENSITIVE),
            Pattern.compile("[(\\[]fr(?:ench)?[)\\]]|フランス翻訳", Pattern.CASE_INSENSITIVE),
            Pattern.compile("[(\\[]portuguese|ポルトガル翻訳", Pattern.CASE_INSENSITIVE),
            Pattern.compile(
                "[(\\[]thai(?: ภาษาไทย)?[)\\]]|แปลไทย|タイ翻訳",
                Pattern.CASE_INSENSITIVE,
            ),
            Pattern.compile("[(\\[]german[)\\]]|ドイツ翻訳", Pattern.CASE_INSENSITIVE),
            Pattern.compile("[(\\[]italiano?[)\\]]|イタリア翻訳", Pattern.CASE_INSENSITIVE),
            Pattern.compile(
                "[(\\[]vietnamese(?: Tiếng Việt)?[)\\]]|ベトナム翻訳",
                Pattern.CASE_INSENSITIVE,
            ),
            Pattern.compile("[(\\[]polish[)\\]]|ポーランド翻訳", Pattern.CASE_INSENSITIVE),
            Pattern.compile("[(\\[]hun(?:garian)?[)\\]]|ハンガリー翻訳", Pattern.CASE_INSENSITIVE),
            Pattern.compile("[(\\[]dutch[)\\]]|オランダ翻訳", Pattern.CASE_INSENSITIVE),
        )
        val S_LANG_TAGS = arrayOf(
            "language:english",
            "language:chinese",
            "language:spanish",
            "language:korean",
            "language:russian",
            "language:french",
            "language:portuguese",
            "language:thai",
            "language:german",
            "language:italian",
            "language:vietnamese",
            "language:polish",
            "language:hungarian",
            "language:dutch",
        )
    }
}
private fun stripKnownTagPrefixes(
    tag: String,
    allowedNamespaces: Array<String>,
): String {
    var s = tag.trim()
    var changed = true
    while (changed) {
        val prev = s
        for (namespace in allowedNamespaces) {
            val prefix = "$namespace:"
            if (s.startsWith(prefix, ignoreCase = true)) {
                s = s.substring(prefix.length).trim()
            }
        }
        while (s.startsWith("_") && s.length >= 2) {
            s = s.substring(2).trim()
        }
        changed = (s != prev)
    }
    return s
}

private fun hasTagInGroups(
    groups: Array<GalleryTagGroup>?,
    allowedNamespaces: Array<String>,
    tagPredicate: (String) -> Boolean,
): Boolean = groups?.any { group ->
    val groupName = group.groupName?.trim().orEmpty()
    val matchesNamespace = groupName.isEmpty() ||
        allowedNamespaces.any { groupName.equals(it, ignoreCase = true) }
    matchesNamespace && group.any(tagPredicate)
} == true

private fun GalleryInfo.hasMatchingTag(
    simpleTagPredicate: (String) -> Boolean,
    groupsPredicate: (Array<GalleryTagGroup>?) -> Boolean,
): Boolean {
    if (simpleTags?.any(simpleTagPredicate) == true) {
        return true
    }
    val detail = (this as? GalleryDetail)
        ?: runCatching { com.hippo.ehviewer.EhApplication.galleryDetailCache[gid] }.getOrNull()
    return groupsPredicate(detail?.tags)
}

fun isExtraneousAdsTag(tag: String): Boolean {
    val s = stripKnownTagPrefixes(tag, arrayOf("other"))
    return s.equals("extraneous ads", ignoreCase = true) || s.equals("extraneous_ads", ignoreCase = true)
}

fun isWebtoonTag(tag: String): Boolean {
    val s = stripKnownTagPrefixes(tag, arrayOf("other", "misc"))
    return s.equals("webtoon", ignoreCase = true)
}

fun hasWebtoonTag(groups: Array<GalleryTagGroup>?): Boolean = hasTagInGroups(groups, arrayOf("other", "misc"), ::isWebtoonTag)

val GalleryInfo.hasAds: Boolean
    get() {
        if (simpleTags?.any { isExtraneousAdsTag(it) } == true) {
            return true
        }
        val detail = (this as? GalleryDetail)
            ?: runCatching { com.hippo.ehviewer.EhApplication.galleryDetailCache[gid] }.getOrNull()
        if (detail?.tags?.any { group -> group.any { isExtraneousAdsTag(it) } } == true) {
            return true
        }
        return false
    }

val GalleryInfo.isWebtoon: Boolean
    get() = hasMatchingTag(::isWebtoonTag, ::hasWebtoonTag)
