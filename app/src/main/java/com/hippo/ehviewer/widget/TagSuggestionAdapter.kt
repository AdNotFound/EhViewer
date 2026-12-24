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
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Filter
import android.widget.TextView
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhTagDatabase

data class TagSuggestionItem(
    val rawTag: String,
    val prefix: String,
    val badgeText: String?,
    val primaryText: String,
    val secondaryText: String?,
) {
    override fun toString(): String = rawTag
}

class TagSuggestionAdapter(
    context: Context,
    private val translate: Boolean = Settings.showTagTranslations && EhTagDatabase.isTranslatable(context),
    initialMode: Mode = Mode.TAGS,
) : ArrayAdapter<TagSuggestionItem>(context, R.layout.item_search_suggestion) {

    enum class Mode {
        TAGS,
        NAMESPACES,
        DISABLED,
    }

    @Volatile
    var mode: Mode = initialMode

    private val inflater = LayoutInflater.from(context)
    private val items = mutableListOf<TagSuggestionItem>()

    override fun getCount(): Int = items.size

    override fun getItem(position: Int): TagSuggestionItem? = items.getOrNull(position)

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: inflater.inflate(R.layout.item_search_suggestion, parent, false)
        val item = getItem(position) ?: return view
        val badge = view.findViewById<TextView>(R.id.suggestion_badge)
        val text1 = view.findViewById<TextView>(android.R.id.text1)
        val text2 = view.findViewById<TextView>(android.R.id.text2)

        if (!item.badgeText.isNullOrEmpty()) {
            badge.text = item.badgeText
            val badgeColor = SearchBar.NAMESPACE_BADGE_COLORS[item.prefix] ?: SearchBar.DEFAULT_BADGE_COLOR
            badge.backgroundTintList = ColorStateList.valueOf(badgeColor)
            badge.visibility = View.VISIBLE
        } else {
            badge.visibility = View.GONE
        }

        text1.text = item.primaryText
        if (item.secondaryText != null) {
            text2.text = item.secondaryText
            text2.visibility = View.VISIBLE
        } else {
            text2.text = ""
            text2.visibility = View.GONE
        }
        return view
    }

    override fun getFilter(): Filter = object : Filter() {
        override fun performFiltering(constraint: CharSequence?): FilterResults {
            val currentMode = mode
            val query = constraint?.toString()?.trim().orEmpty()
            val results = FilterResults()
            if (currentMode == Mode.DISABLED || query.isEmpty() || !EhTagDatabase.isInitialized()) {
                results.values = emptyList<TagSuggestionItem>()
                results.count = 0
                return results
            }
            val hits = EhTagDatabase.suggestTags(query, translate, limit = SUGGESTION_LIMIT)
            val suggestions = when (currentMode) {
                Mode.TAGS -> hits.filter { !it.isNamespace }.map { hit ->
                    val fullNs = EhTagDatabase.getNamespaceLabel(hit.prefix, translate = false)
                    val rawTag = if (fullNs != null && fullNs != hit.prefix) {
                        "$fullNs:${hit.tag}"
                    } else {
                        hit.fullKeyword.removeSuffix("$").replace("\"", "")
                    }
                    val badgeLabel = EhTagDatabase.getNamespaceLabel(hit.prefix, translate) ?: hit.prefix
                    val translated = hit.translation?.takeIf { translate && it.isNotEmpty() }
                    TagSuggestionItem(
                        rawTag = rawTag,
                        prefix = hit.prefix,
                        badgeText = badgeLabel,
                        primaryText = translated ?: rawTag,
                        secondaryText = if (translated != null) rawTag else null,
                    )
                }

                Mode.NAMESPACES -> hits.filter { it.isNamespace }.map { hit ->
                    val rawNs = hit.tag
                    val badgeLabel = EhTagDatabase.getNamespaceLabel(hit.prefix, translate) ?: hit.prefix
                    val translated = hit.translation?.takeIf { translate && it.isNotEmpty() }
                    TagSuggestionItem(
                        rawTag = rawNs,
                        prefix = hit.prefix,
                        badgeText = badgeLabel,
                        primaryText = translated ?: rawNs,
                        secondaryText = if (translated != null) rawNs else null,
                    )
                }

                Mode.DISABLED -> emptyList()
            }
            results.values = currentMode to suggestions
            results.count = suggestions.size
            return results
        }

        @Suppress("UNCHECKED_CAST")
        override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
            items.clear()
            val (resultMode, suggestions) = results?.values as? Pair<Mode, List<TagSuggestionItem>>
                ?: (null to emptyList())
            if (resultMode == mode) {
                items.addAll(suggestions)
            }
            if (items.isNotEmpty()) {
                notifyDataSetChanged()
            } else {
                notifyDataSetInvalidated()
            }
        }
    }

    companion object {
        private const val SUGGESTION_LIMIT = 20
    }
}
