/*
 * Copyright 2026 EhViewer Contributors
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
package com.hippo.ehviewer.client.parser

import com.hippo.ehviewer.client.data.MyTagItem
import com.hippo.ehviewer.client.data.MyTagSet
import com.hippo.ehviewer.client.data.MyTagsPageResult
import com.hippo.ehviewer.client.exception.EhException
import com.hippo.ehviewer.client.exception.NotLoggedInException
import com.hippo.ehviewer.client.exception.ParseException
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

object MyTagsParser {
    private val PATTERN_API_UID = Regex("""apiuid\s*=\s*(\d+)""")
    private val PATTERN_API_KEY = Regex("""apikey\s*=\s*["']([^"']+)["']""")
    private val PATTERN_HEX_COLOR = Regex("""^#[0-9a-fA-F]{6}$""")
    private val PATTERN_TAGSET_COUNT_SUFFIX = Regex("""\s*\(\d+\)$""")

    fun parse(body: String, requestedTagSet: Int = 1): MyTagsPageResult {
        checkLoginRequired(body)
        val doc = Jsoup.parse(body)
        return parseDocument(doc, body, requestedTagSet)
    }

    /**
     * Parses the HTML response of a `/mytags` POST mutation in a single DOM pass,
     * checking session expiry first, then mutation errors, before extracting tags.
     */
    fun parseMutationResult(body: String, requestedTagSet: Int = 1): MyTagsPageResult {
        checkLoginRequired(body)
        if (body.contains("No more tags can be added to this tagset")) {
            throw EhException("No more tags can be added to this tagset")
        }
        val doc = Jsoup.parse(body)
        val warn = doc.selectFirst(".searchwarn")?.text()?.trim()
        if (!warn.isNullOrEmpty()) {
            throw EhException(warn)
        }
        if (doc.getElementById("usertags_outer") == null) {
            val errorMsg = extractPageError(doc, body)
            if (errorMsg != null) {
                throw EhException(errorMsg)
            }
        }
        return parseDocument(doc, body, requestedTagSet)
    }

    private fun checkLoginRequired(body: String) {
        if (body.contains("You must be logged in") || body.contains("bounce_login")) {
            throw NotLoggedInException()
        }
    }

    private fun parseDocument(doc: Document, body: String, requestedTagSet: Int): MyTagsPageResult {
        val tagSetOuter = doc.getElementById("tagset_outer")
        val userTagsOuter = doc.getElementById("usertags_outer")
        if (tagSetOuter == null && userTagsOuter == null) {
            val errorMsg = extractPageError(doc, body)
            if (errorMsg != null) {
                throw EhException(errorMsg)
            }
            throw ParseException("Cannot parse mytags page")
        }

        val options = doc.select("#tagset_outer select option")
        val tagSets = mutableListOf<MyTagSet>()
        var selectedTagSet = requestedTagSet
        var selectedTagSetName = ""
        for (option in options) {
            val number = option.attr("value").trim().toIntOrNull() ?: continue
            val name = option.text().trim()
            tagSets.add(MyTagSet(number = number, name = name))
            if (option.hasAttr("selected")) {
                selectedTagSet = number
                selectedTagSetName = name
            }
        }
        if (selectedTagSetName.isEmpty()) {
            selectedTagSetName = tagSets.firstOrNull { it.number == selectedTagSet }?.name
                ?: tagSets.firstOrNull()?.name
                ?: "Tagset $selectedTagSet"
        }

        val tagSetNameInput = doc.selectFirst("input[name=tagset_name], #tagset_name")?.attr("value")?.trim()
        selectedTagSetName = if (!tagSetNameInput.isNullOrEmpty()) {
            tagSetNameInput
        } else {
            selectedTagSetName.replace(PATTERN_TAGSET_COUNT_SUFFIX, "").trim().ifEmpty { selectedTagSetName }
        }

        val tagSetEnabled = doc.selectFirst("#tagset_enable[checked]") != null
        val tagSetColor = normalizeColor(doc.getElementById("tagcolor")?.attr("value"))

        val tags = mutableListOf<MyTagItem>()
        val tagDivs = doc.select("#usertags_outer > div")
        for (div in tagDivs) {
            val rawId = div.id()
            if (!rawId.startsWith("usertag_")) continue
            val tagId = rawId.removePrefix("usertag_").toIntOrNull() ?: continue
            if (tagId <= 0) continue

            val previewEl = div.getElementById("tagpreview_$tagId")
            val title = previewEl?.attr("title")?.trim().takeUnless { it.isNullOrEmpty() }
                ?: previewEl?.text()?.trim()
                ?: continue
            val colonIndex = title.indexOf(':')
            val namespace: String
            val key: String
            if (colonIndex > 0) {
                namespace = title.substring(0, colonIndex).trim()
                key = title.substring(colonIndex + 1).trim()
            } else if (colonIndex == 0) {
                namespace = "temp"
                key = title.substring(1).trim()
            } else {
                namespace = "temp"
                key = title
            }
            if (key.isEmpty()) continue

            val watched = div.selectFirst("#tagwatch_$tagId[checked]") != null
            val hidden = !watched && div.selectFirst("#taghide_$tagId[checked]") != null
            val color = normalizeColor(div.getElementById("tagcolor_$tagId")?.attr("value"))
            val weight = div.getElementById("tagweight_$tagId")?.attr("value")?.trim()?.toIntOrNull() ?: 0

            tags.add(
                MyTagItem(
                    tagId = tagId,
                    namespace = namespace,
                    key = key,
                    watched = watched,
                    hidden = hidden,
                    color = color,
                    weight = weight,
                ),
            )
        }

        val apiUid = PATTERN_API_UID.find(body)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: -1L
        val apiKey = PATTERN_API_KEY.find(body)?.groupValues?.getOrNull(1).orEmpty()

        return MyTagsPageResult(
            tagSets = tagSets,
            currentTagSet = selectedTagSet,
            tagSetName = selectedTagSetName,
            tagSetEnabled = tagSetEnabled,
            tagSetColor = tagSetColor,
            tags = tags,
            apiUid = apiUid,
            apiKey = apiKey,
        )
    }

    fun parseSetUserTagResponse(body: String) {
        val json = runCatching { JSONObject(body) }.getOrElse {
            throw ParseException("Cannot parse setusertag response", it)
        }
        val error = json.optString("error", "").trim()
        if (error.isNotEmpty()) {
            throw EhException(error)
        }
    }

    fun normalizeColor(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val withHash = if (trimmed.startsWith("#")) trimmed else "#$trimmed"
        return if (PATTERN_HEX_COLOR.matches(withHash)) withHash.uppercase() else ""
    }

    private fun extractPageError(doc: Document, body: String): String? {
        val p = doc.selectFirst("#outer > p, div.d > p")
        val text = p?.text()?.trim()
        if (!text.isNullOrEmpty()) return text
        if (body.contains("You do not have access")) {
            return "You do not have access to this page"
        }
        return null
    }
}
