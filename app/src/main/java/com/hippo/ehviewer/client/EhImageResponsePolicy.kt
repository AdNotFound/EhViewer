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
package com.hippo.ehviewer.client

import com.hippo.ehviewer.client.exception.EhException
import com.hippo.ehviewer.client.exception.InsufficientFundsException
import com.hippo.ehviewer.client.exception.NotLoggedInException
import com.hippo.ehviewer.client.exception.QuotaExceededException

internal object EhImageResponsePolicy {
    private val URL_509_PATH_PATTERN = Regex("/509s?\\.gif(?:[?#]|$)")
    private val URL_KOKOMADE_PATH_PATTERN = Regex("/img/kokomade\\.jpg(?:[?#]|$)")

    fun classifyUrlError(url: String): EhException? = when {
        url.contains("bounce_login") || URL_KOKOMADE_PATH_PATTERN in url -> NotLoggedInException()
        URL_509_PATH_PATTERN in url -> QuotaExceededException()
        else -> null
    }

    fun classifyTextError(snippet: String): EhException? = when {
        snippet.contains("temporarily banned", ignoreCase = true) -> EhException(snippet.trim())
        snippet.contains("image viewing limits", ignoreCase = true) ||
            snippet.contains("reached the image limit", ignoreCase = true) -> QuotaExceededException()
        snippet.contains("requires GP", ignoreCase = true) -> InsufficientFundsException()
        else -> null
    }
}
