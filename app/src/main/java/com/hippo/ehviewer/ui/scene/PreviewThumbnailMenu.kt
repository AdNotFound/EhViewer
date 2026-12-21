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
package com.hippo.ehviewer.ui.scene

import android.content.Context
import android.view.View
import androidx.appcompat.app.AlertDialog
import com.google.android.material.snackbar.Snackbar
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.adblock.AdPageAction
import com.hippo.ehviewer.spider.AdPageStateStore
import com.hippo.util.addTextToClipboard
import com.hippo.widget.LoadImageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun showPreviewThumbnailMenu(
    context: Context,
    pageIndex: Int,
    pageUrl: String?,
    onReload: () -> Unit,
    extraActions: List<Pair<CharSequence, () -> Unit>> = emptyList(),
) {
    val menuItems = buildList<Pair<CharSequence, () -> Unit>> {
        add(context.getString(R.string.page_menu_refresh) to onReload)
        addAll(extraActions)
        if (!pageUrl.isNullOrEmpty()) {
            add(
                context.getString(R.string.preview_menu_copy_page_link) to {
                    context.addTextToClipboard(pageUrl, false)
                },
            )
        }
    }
    AlertDialog.Builder(context)
        .setTitle(context.getString(R.string.page_menu_title, pageIndex + 1))
        .setItems(menuItems.map { it.first }.toTypedArray()) { _, which ->
            menuItems[which].second()
        }
        .show()
}

internal fun buildPreviewAdActions(
    context: Context,
    scope: CoroutineScope,
    gid: Long,
    token: String?,
    totalPages: Int,
    hasAds: Boolean,
    pageIndex: Int,
    image: LoadImageView,
    anchorView: View?,
    onAdStateChanged: () -> Unit,
): List<Pair<CharSequence, () -> Unit>> {
    if (!hasAds || !Settings.stripExtraneousAds || token.isNullOrEmpty()) return emptyList()
    return AdPageStateStore.modeFor(gid, pageIndex).availableActions().map { action ->
        val labelRes = when (action) {
            AdPageAction.SHOW_PAGE -> R.string.show_image
            AdPageAction.RESTORE_BLOCKING -> R.string.restore_ad_blocking
            AdPageAction.MARK_AS_AD -> R.string.mark_as_ad
        }
        context.getString(labelRes) to {
            val bitmap = if (action == AdPageAction.MARK_AS_AD) image.extractDisplayedBitmap() else null
            scope.launch(Dispatchers.IO) {
                val undo = AdPageStateStore.applyPreviewAction(gid, token, totalPages, pageIndex, action, bitmap)
                withContext(Dispatchers.Main) {
                    onAdStateChanged()
                    if (undo != null && anchorView != null) {
                        Snackbar.make(anchorView, R.string.ad_page_marked, Snackbar.LENGTH_LONG)
                            .setAction(R.string.ui_undo) {
                                scope.launch(Dispatchers.IO) {
                                    AdPageStateStore.undoPreviewAdMark(gid, undo)
                                    withContext(Dispatchers.Main) { onAdStateChanged() }
                                }
                            }
                            .show()
                    }
                }
            }
        }
    }
}
