/*
 * Copyright 2027 AdNotFound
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

import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhCookieStore
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.data.MyTagsCache
import com.hippo.util.launchIO
import com.hippo.util.withUIContext
import kotlinx.coroutines.CoroutineScope
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun prefetchMyTagsIfNeeded(
    scope: CoroutineScope,
    onUpdated: () -> Unit,
) {
    val site = Settings.gallerySite
    scope.launchIO {
        val memberId = EhUrl.HOST_E.toHttpUrlOrNull()
            ?.let { EhCookieStore.getCookieValue(it, EhCookieStore.KEY_IPB_MEMBER_ID) }
        if (MyTagsCache.tryAcquirePrefetchSlot(memberId, site)) {
            MyTagsCache.fetchAndCacheAll(memberId, site, EhEngine::getMyTags) {
                withUIContext {
                    onUpdated()
                }
            }
        }
    }
}
