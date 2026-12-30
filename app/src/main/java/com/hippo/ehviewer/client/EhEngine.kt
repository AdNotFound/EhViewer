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
import com.hippo.ehviewer.AppConfig
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.EhApplication.Companion.application
import com.hippo.ehviewer.GetText
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.data.GalleryCommentList
import com.hippo.ehviewer.client.data.GalleryDetail
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.client.data.GalleryTagGroup
import com.hippo.ehviewer.client.data.MyTagsPageResult
import com.hippo.ehviewer.client.data.PreviewSet
import com.hippo.ehviewer.client.data.cacheGalleryDetailPreviewSet
import com.hippo.ehviewer.client.exception.AddFavoritesRangeException
import com.hippo.ehviewer.client.exception.EhException
import com.hippo.ehviewer.client.exception.InsufficientFundsException
import com.hippo.ehviewer.client.exception.NotLoggedInException
import com.hippo.ehviewer.client.exception.ParseException
import com.hippo.ehviewer.client.exception.QuotaExceededException
import com.hippo.ehviewer.client.parser.ArchiveParser
import com.hippo.ehviewer.client.parser.EventPaneParser
import com.hippo.ehviewer.client.parser.FavoritesParser
import com.hippo.ehviewer.client.parser.ForumsParser
import com.hippo.ehviewer.client.parser.GalleryApiParser
import com.hippo.ehviewer.client.parser.GalleryDetailParser
import com.hippo.ehviewer.client.parser.GalleryDetailUrlParser
import com.hippo.ehviewer.client.parser.GalleryListParser
import com.hippo.ehviewer.client.parser.GalleryMultiPageViewerParser
import com.hippo.ehviewer.client.parser.GalleryNotAvailableParser
import com.hippo.ehviewer.client.parser.GalleryPageApiParser
import com.hippo.ehviewer.client.parser.GalleryPageParser
import com.hippo.ehviewer.client.parser.GalleryTokenApiParser
import com.hippo.ehviewer.client.parser.HomeParser
import com.hippo.ehviewer.client.parser.MyTagsParser
import com.hippo.ehviewer.client.parser.ProfileParser
import com.hippo.ehviewer.client.parser.RateGalleryParser
import com.hippo.ehviewer.client.parser.SignInParser
import com.hippo.ehviewer.client.parser.TorrentParser
import com.hippo.ehviewer.client.parser.UserConfigParser
import com.hippo.ehviewer.client.parser.VoteCommentParser
import com.hippo.ehviewer.client.parser.VoteTagParser
import com.hippo.ehviewer.store.LocalFavoriteNoteStore
import com.hippo.network.StatusCodeException
import com.hippo.okhttp.UAPresets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.coroutines.executeAsync
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.File
import java.io.IOException
import kotlin.math.ceil

private val okHttpClient
    get() = EhApplication.okHttpClient
private val MEDIA_TYPE_JSON: MediaType = "application/json; charset=utf-8".toMediaType()
private const val TAG = "EhEngine"
private val URL_509_PATH_PATTERN = Regex("/509s?\\.gif(?:[?#]|$)")
private val URL_KOKOMADE_PATH_PATTERN = Regex("/img/kokomade\\.jpg(?:[?#]|$)")
private const val MAX_REQUEST_SIZE = 25
private val MEDIA_TYPE_JPEG: MediaType = "image/jpeg".toMediaType()
private var sEhFilter = EhFilter

private fun rethrowExactly(code: Int, body: String, e: Throwable) {
    // Check sad panda (without panda)
    if (body.isEmpty()) {
        if (EhUtils.isExHentai) {
            throw EhException("Sad Panda\n(without panda)")
        } else {
            throw EhException("No data received\nMaybe your IP address has been banned")
        }
    }

    // Check 503
    if (body.contains("Backend fetch failed")) {
        throw EhException("Error 503\nBackend fetch failed")
    }

    // Check Gallery Not Available
    if (body.contains("Gallery Not Available - ")) {
        val error = GalleryNotAvailableParser.parse(body)
        if (!error.isNullOrBlank()) {
            throw EhException(error)
        }
    }

    // Check bad response code
    if (code >= 400) {
        if (Settings.saveParseErrorBody && e is ParseException && body.isNotEmpty()) {
            AppConfig.saveParseErrorBody(e, body)
        }
        throw StatusCodeException(code)
    }

    if (e is ParseException) {
        if (!body.contains("<")) {
            throw EhException(body)
        } else {
            if (Settings.saveParseErrorBody) {
                AppConfig.saveParseErrorBody(e, body)
            }
            throw EhException(GetText.getString(R.string.error_parse_error), e)
        }
    }

    // We can't translate it, rethrow it anyway
    throw e
}

private suspend inline fun <T> Request.Builder.executeAndParsingWith(block: String.() -> T): T = okHttpClient.newCall(this.build()).executeAsync().use { response ->
    val body = response.body.string()
    runCatching {
        block(body)
    }.onFailure {
        rethrowExactly(response.code, body, it)
    }.getOrThrow()
}

object EhEngine {
    suspend fun getOriginalImageUrl(url: String, referer: String?): String {
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer).build().executeNoRedirect {
            header("Location")?.apply {
                if (contains("bounce_login") || URL_KOKOMADE_PATH_PATTERN in this) {
                    throw NotLoggedInException()
                }
                if (URL_509_PATH_PATTERN in this) {
                    throw QuotaExceededException()
                }
            } ?: run {
                if (code >= 400) {
                    throw StatusCodeException(code)
                }
                val snippet = try {
                    peekBody(8192).string()
                } catch (_: IOException) {
                    ""
                }
                if (snippet.contains("temporarily banned", ignoreCase = true)) {
                    throw EhException(snippet.trim().ifEmpty { "Your IP address has been temporarily banned" })
                }
                if (snippet.contains("image viewing limits", ignoreCase = true) ||
                    snippet.contains("reached the image limit", ignoreCase = true)
                ) {
                    throw QuotaExceededException()
                }
                if (snippet.isBlank()) {
                    if (EhUtils.isExHentai) {
                        throw EhException("Sad Panda\n(without panda)")
                    }
                    throw EhException("No data received\nMaybe your IP address has been banned")
                }
                throw InsufficientFundsException()
            }
        }
    }

    suspend fun signIn(username: String, password: String): String {
        val referer = "https://forums.e-hentai.org/index.php?act=Login&CODE=00"
        val builder = FormBody.Builder()
            .add("referer", referer)
            .add("b", "")
            .add("bt", "")
            .add("UserName", username)
            .add("PassWord", password)
            .add("CookieDate", "1")
        val url = EhUrl.API_SIGN_IN
        val origin = "https://forums.e-hentai.org"
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin, UAPresets.WEBVIEW_ANDROID)
            .post(builder.build())
            .executeAndParsingWith(SignInParser::parse)
    }

    private suspend fun fillGalleryList(
        list: MutableList<GalleryInfo>,
        url: String,
        filter: Boolean,
    ): Int {
        val beforeFilterSize = list.size
        // Filter title and uploader
        if (filter) {
            list.removeAll { !sEhFilter.filterTitle(it) || !sEhFilter.filterUploader(it) }
        }
        var hasTags = false
        var hasPages = false
        var hasRated = false
        for (gi in list) {
            if (gi.simpleTags != null) {
                hasTags = true
            }
            if (gi.pages != 0) {
                hasPages = true
            }
            if (gi.rated) {
                hasRated = true
            }
        }
        val needApi = (filter && sEhFilter.needTags() && !hasTags) || (Settings.showGalleryPages && !hasPages) || hasRated
        if (needApi) {
            fillGalleryListByApi(list, url)
        }

        // Filter tag
        if (filter) {
            // Thumbnail mode need filter uploader again
            list.removeAll {
                !sEhFilter.filterUploader(it) || !sEhFilter.filterTag(it) || !sEhFilter.filterTagNamespace(it)
            }
        }
        return if (filter) (beforeFilterSize - list.size).coerceAtLeast(0) else 0
    }

    suspend fun getGalleryList(url: String, filter: Boolean = true): GalleryListParser.Result {
        val referer = EhUrl.referer
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer).executeAndParsingWith(GalleryListParser::parse)
            .apply { filteredCount = fillGalleryList(galleryInfoList, url, filter) }
    }

    suspend fun fillGalleryListByApi(
        galleryInfoList: List<GalleryInfo>,
        referer: String,
    ): List<GalleryInfo> {
        val requestItems: MutableList<GalleryInfo> = ArrayList(MAX_REQUEST_SIZE)
        var i = 0
        val size = galleryInfoList.size
        while (i < size) {
            requestItems.add(galleryInfoList[i])
            if (requestItems.size == MAX_REQUEST_SIZE || i == size - 1) {
                doFillGalleryListByApi(requestItems, referer)
                requestItems.clear()
            }
            i++
        }
        return galleryInfoList
    }

    private suspend fun doFillGalleryListByApi(
        galleryInfoList: List<GalleryInfo>,
        referer: String,
    ) {
        val json = JSONObject()
        json.put("method", "gdata")
        val ja = JSONArray()
        var i = 0
        val size = galleryInfoList.size
        while (i < size) {
            val gi = galleryInfoList[i]
            val g = JSONArray()
            g.put(gi.gid)
            g.put(gi.token)
            ja.put(g)
            i++
        }
        json.put("gidlist", ja)
        json.put("namespace", 1)
        val url = EhUrl.apiUrl
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin)
            .post(json.toString().toRequestBody(MEDIA_TYPE_JSON))
            .executeAndParsingWith {
                GalleryApiParser.parse(this, galleryInfoList)
            }
    }

    suspend fun getGalleryDetail(url: String): GalleryDetail {
        val referer = EhUrl.referer
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer).executeAndParsingWith {
            EventPaneParser.parse(this)?.let {
                application.showEventPane(it)
            }
            GalleryDetailParser.parse(this)
        }
    }

    suspend fun getPreviewSet(url: String): Pair<PreviewSet, Int> {
        val referer = EhUrl.referer
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer).executeAndParsingWith {
            val previewSet = GalleryDetailParser.parsePreviewSet(this)
            val previewPages = GalleryDetailParser.parsePreviewPages(this)
            GalleryDetailUrlParser.parse(url)?.let {
                cacheGalleryDetailPreviewSet(it.gid, previewSet, previewPages)
            }
            previewSet to previewPages
        }
    }

    @Throws(Throwable::class)
    suspend fun rateGallery(
        apiUid: Long,
        apiKey: String?,
        gid: Long,
        token: String?,
        rating: Float,
    ): RateGalleryParser.Result {
        val json = JSONObject()
        json.put("method", "rategallery")
        json.put("apiuid", apiUid)
        json.put("apikey", apiKey)
        json.put("gid", gid)
        json.put("token", token)
        json.put("rating", ceil((rating * 2).toDouble()).toInt())
        val requestBody: RequestBody = json.toString().toRequestBody(MEDIA_TYPE_JSON)
        val url = EhUrl.apiUrl
        val referer = EhUrl.getGalleryDetailUrl(gid, token)
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin)
            .post(requestBody)
            .executeAndParsingWith(RateGalleryParser::parse)
    }

    suspend fun commentGallery(
        url: String?,
        comment: String,
        id: String?,
    ): GalleryCommentList {
        val builder = FormBody.Builder()
        if (id == null) {
            builder.add("commenttext_new", comment)
        } else {
            builder.add("commenttext_edit", comment)
            builder.add("edit_comment", id)
        }
        val origin = EhUrl.origin
        Log.d(TAG, url!!)
        return EhRequestBuilder(url, url, origin)
            .post(builder.build())
            .executeAndParsingWith {
                val document = Jsoup.parse(this)
                val elements = document.select("#chd + p")
                if (elements.isNotEmpty()) {
                    throw EhException(elements[0].text())
                }
                GalleryDetailParser.parseComments(document)
            }
    }

    suspend fun getGalleryToken(
        gid: Long,
        gtoken: String?,
        page: Int,
    ): String {
        val json = JSONObject()
            .put("method", "gtoken")
            .put(
                "pagelist",
                JSONArray().put(
                    JSONArray().put(gid).put(gtoken).put(page + 1),
                ),
            )
        val requestBody: RequestBody = json.toString().toRequestBody(MEDIA_TYPE_JSON)
        val url = EhUrl.apiUrl
        val referer = EhUrl.referer
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin)
            .post(requestBody)
            .executeAndParsingWith(GalleryTokenApiParser::parse)
    }

    suspend fun getFavorites(
        url: String,
    ): FavoritesParser.Result {
        val referer = EhUrl.referer
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer).executeAndParsingWith(FavoritesParser::parse)
            .apply { fillGalleryList(galleryInfoList, url, false) }
    }

    /**
     * @param dstCat -1 for delete, 0 - 9 for cloud favorite, others throw Exception
     * @param note   max 250 characters
     */
    suspend fun addFavorites(
        gid: Long,
        token: String?,
        dstCat: Int,
        note: String?,
    ) {
        val catStr: String = when (dstCat) {
            -1 -> {
                "favdel"
            }

            in 0..9 -> {
                dstCat.toString()
            }

            else -> {
                throw EhException("Invalid dstCat: $dstCat")
            }
        }
        val builder = FormBody.Builder()
        builder.add("favcat", catStr)
        builder.add("favnote", note ?: "")
        // submit=Add+to+Favorites is not necessary, just use submit=Apply+Changes all the time
        builder.add("submit", "Apply Changes")
        builder.add("update", "1")
        val url = EhUrl.getAddFavorites(gid, token)
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, url, origin)
            .post(builder.build())
            .executeAndParsingWith { }
    }

    suspend fun getFavoriteNote(gid: Long, token: String?): String {
        val url = EhUrl.getAddFavorites(gid, token)
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, url, origin)
            .executeAndParsingWith {
                Jsoup.parse(this).select("textarea[name=favnote]").first()?.text()?.trim().orEmpty()
            }
    }

    @Throws(Throwable::class)
    suspend fun addFavoritesRange(
        gidArray: LongArray,
        tokenArray: Array<String?>,
        dstCat: Int,
    ): Void? {
        check(gidArray.size == tokenArray.size)
        var i = 0
        val n = gidArray.size
        while (i < n) {
            try {
                val localNote = if (dstCat in 0..9) LocalFavoriteNoteStore.get(gidArray[i]) else null
                addFavorites(gidArray[i], tokenArray[i], dstCat, localNote)
                if (localNote != null) {
                    LocalFavoriteNoteStore.remove(gidArray[i])
                }
                i++
            } catch (e: Exception) {
                if (e is CancellationException) {
                    throw e
                }
                throw AddFavoritesRangeException(i, e)
            }
        }
        return null
    }

    suspend fun modifyFavorites(
        url: String,
        gidArray: LongArray,
        dstCat: Int,
    ): FavoritesParser.Result {
        val catStr: String = when (dstCat) {
            -1 -> {
                "delete"
            }

            in 0..9 -> {
                "fav$dstCat"
            }

            else -> {
                throw EhException("Invalid dstCat: $dstCat")
            }
        }
        val builder = FormBody.Builder()
        builder.add("ddact", catStr)
        for (gid in gidArray) {
            builder.add("modifygids[]", gid.toString())
        }
        builder.add("apply", "Apply")
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, url, origin)
            .post(builder.build())
            .executeAndParsingWith(FavoritesParser::parse)
            .apply { fillGalleryList(galleryInfoList, url, false) }
    }

    suspend fun getTorrentList(
        url: String,
        gid: Long,
        token: String?,
    ): List<TorrentParser.Result> {
        val referer = EhUrl.getGalleryDetailUrl(gid, token)
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer).executeAndParsingWith(TorrentParser::parse)
    }

    suspend fun getArchiveList(
        url: String,
        gid: Long,
        token: String?,
    ): ArchiveParser.Result {
        val referer = EhUrl.getGalleryDetailUrl(gid, token)
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer).executeAndParsingWith(ArchiveParser::parse)
            .apply { funds = funds ?: getFunds() }
    }

    suspend fun downloadArchive(
        gid: Long,
        token: String?,
        res: String?,
        isHAtH: Boolean,
    ): String? {
        if (res.isNullOrEmpty()) {
            throw EhException("Invalid res: $res")
        }
        val builder = FormBody.Builder()
        if (isHAtH) {
            builder.add("hathdl_xres", res)
        } else {
            builder.add("dltype", res)
            if (res == "org") {
                builder.add("dlcheck", "Download Original Archive")
            } else {
                builder.add("dlcheck", "Download Resample Archive")
            }
        }
        val url = EhUrl.getDownloadArchive(gid, token)
        val referer = EhUrl.getGalleryDetailUrl(gid, token)
        val origin = EhUrl.origin
        Log.d(TAG, url)
        val request = EhRequestBuilder(url, referer, origin)
            .post(builder.build())
        var result = request.executeAndParsingWith(ArchiveParser::parseArchiveUrl)
        if (!isHAtH) {
            if (result == null) {
                // Wait for the server to prepare archives
                delay(1000)
                result = request.executeAndParsingWith(ArchiveParser::parseArchiveUrl)
                if (result == null) {
                    throw EhException("Archive unavailable")
                }
            }
            return result
        }
        return null
    }

    private suspend fun getFunds(): HomeParser.Funds {
        val url = EhUrl.URL_FUNDS
        Log.d(TAG, url)
        return EhRequestBuilder(url).executeAndParsingWith(HomeParser::parseFunds)
    }

    private suspend fun getImageLimitsInternal(): HomeParser.Limits {
        val url = EhUrl.URL_HOME
        Log.d(TAG, url)
        return EhRequestBuilder(url).executeAndParsingWith(HomeParser::parse)
    }

    suspend fun getImageLimits(): HomeParser.Result = coroutineScope {
        val limitsDeferred = async {
            getImageLimitsInternal()
        }
        val fundsDeferred = async {
            getFunds()
        }
        HomeParser.Result(limitsDeferred.await(), fundsDeferred.await())
    }

    suspend fun resetImageLimits(unlock: Boolean = false): HomeParser.Limits {
        val builder = FormBody.Builder()
            .add("reset_imagelimit", if (unlock) "Unlock Quota" else "Reset Quota")
        val url = EhUrl.URL_HOME
        Log.d(TAG, url)
        return EhRequestBuilder(url)
            .post(builder.build())
            .executeAndParsingWith(HomeParser::parseResetLimits)
    }

    suspend fun getNews(parse: Boolean): String? {
        val url = EhUrl.URL_NEWS
        val referer = EhUrl.REFERER_E
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, ua = UAPresets.WEBVIEW_ANDROID).executeAndParsingWith {
            if (parse) EventPaneParser.parse(this) else null
        }
    }

    private suspend fun getProfileInternal(
        url: String,
        referer: String,
    ): ProfileParser.Result {
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, ua = UAPresets.WEBVIEW_ANDROID).executeAndParsingWith(ProfileParser::parse)
    }

    suspend fun getProfile(): ProfileParser.Result {
        val url = EhUrl.URL_FORUMS
        val memberId = EhCookieStore.getCookieValue(EhUrl.HOST_E.toHttpUrl(), EhCookieStore.KEY_IPB_MEMBER_ID)
        if (!memberId.isNullOrEmpty()) {
            try {
                return getProfileInternal("${url}index.php?showuser=$memberId", url)
            } catch (e: ParseException) {
                Log.d(TAG, "Failed to parse direct profile page, falling back", e)
            }
        }
        Log.d(TAG, url)
        return getProfileInternal(
            EhRequestBuilder(url, ua = UAPresets.WEBVIEW_ANDROID).executeAndParsingWith(ForumsParser::parse),
            url,
        )
    }

    private suspend fun getUConfigInternal(url: String) {
        Log.d(TAG, url)
        EhRequestBuilder(url, ua = UAPresets.WEBVIEW_ANDROID).executeAndParsingWith(UserConfigParser::parse)
    }

    suspend fun getUConfig(url: String = EhUrl.uConfigUrl) {
        runCatching {
            getUConfigInternal(url)
        }.onFailure {
            // It may get redirected when accessing ex for the first time
            if (EhUtils.isExHentai) {
                it.printStackTrace()
                getUConfigInternal(url)
            } else {
                throw it
            }
        }
    }

    suspend fun voteComment(
        apiUid: Long,
        apiKey: String?,
        gid: Long,
        token: String?,
        commentId: Long,
        commentVote: Int,
    ): VoteCommentParser.Result {
        val json = JSONObject()
        json.put("method", "votecomment")
        json.put("apiuid", apiUid)
        json.put("apikey", apiKey)
        json.put("gid", gid)
        json.put("token", token)
        json.put("comment_id", commentId)
        json.put("comment_vote", commentVote)
        val requestBody: RequestBody = json.toString().toRequestBody(MEDIA_TYPE_JSON)
        val url = EhUrl.apiUrl
        val referer = EhUrl.referer
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin)
            .post(requestBody)
            .executeAndParsingWith {
                VoteCommentParser.parse(this, commentVote)
            }
    }

    suspend fun voteTag(
        apiUid: Long,
        apiKey: String?,
        gid: Long,
        token: String?,
        tags: String?,
        vote: Int,
    ): Pair<String, Array<GalleryTagGroup>?> {
        val json = JSONObject()
        json.put("method", "taggallery")
        json.put("apiuid", apiUid)
        json.put("apikey", apiKey)
        json.put("gid", gid)
        json.put("token", token)
        json.put("tags", tags)
        json.put("vote", vote)
        val requestBody: RequestBody = json.toString().toRequestBody(MEDIA_TYPE_JSON)
        val url = EhUrl.apiUrl
        val referer = EhUrl.referer
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin)
            .post(requestBody)
            .executeAndParsingWith(VoteTagParser::parse)
    }

    /**
     * @param image Must be jpeg
     */
    suspend fun imageSearch(
        image: File,
        uss: Boolean,
        osc: Boolean,
        se: Boolean,
    ): GalleryListParser.Result {
        val builder = MultipartBody.Builder()
        builder.setType(MultipartBody.FORM)
        builder.addPart(
            Headers.headersOf(
                "Content-Disposition",
                "form-data; name=\"sfile\"; filename=\"a.jpg\"",
            ),
            image.asRequestBody(MEDIA_TYPE_JPEG),
        )
        if (uss) {
            builder.addPart(
                Headers.headersOf("Content-Disposition", "form-data; name=\"fs_similar\""),
                "on".toRequestBody(),
            )
        }
        if (osc) {
            builder.addPart(
                Headers.headersOf("Content-Disposition", "form-data; name=\"fs_covers\""),
                "on".toRequestBody(),
            )
        }
        if (se) {
            builder.addPart(
                Headers.headersOf("Content-Disposition", "form-data; name=\"fs_exp\""),
                "on".toRequestBody(),
            )
        }
        builder.addPart(
            Headers.headersOf("Content-Disposition", "form-data; name=\"f_sfile\""),
            "File Search".toRequestBody(),
        )
        val url = EhUrl.imageSearchUrl
        val referer = EhUrl.referer
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin)
            .post(builder.build())
            .executeAndParsingWith(GalleryListParser::parse)
            .apply { filteredCount = fillGalleryList(galleryInfoList, url, true) }
    }

    suspend fun getGalleryPage(
        url: String?,
        gid: Long,
        token: String?,
    ): GalleryPageParser.Result {
        val url = url ?: throw EhException("Invalid URL")
        val referer = EhUrl.getGalleryDetailUrl(gid, token)
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer).executeAndParsingWith(GalleryPageParser::parse)
    }

    suspend fun getGalleryPageApi(
        gid: Long,
        index: Int,
        pToken: String?,
        showKey: String?,
        previousPToken: String?,
    ): GalleryPageApiParser.Result {
        val json = JSONObject()
        json.put("method", "showpage")
        json.put("gid", gid)
        json.put("page", index + 1)
        json.put("imgkey", pToken)
        json.put("showkey", showKey)
        val requestBody: RequestBody = json.toString().toRequestBody(MEDIA_TYPE_JSON)
        val url = EhUrl.apiUrl
        var referer: String? = null
        if (index > 0 && previousPToken != null) {
            referer = EhUrl.getPageUrl(gid, index - 1, previousPToken)
        }
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin)
            .post(requestBody)
            .executeAndParsingWith(GalleryPageApiParser::parse)
    }

    suspend fun getPTokenFromMultiPageViewer(
        gid: Long,
        token: String?,
        sha1: Boolean = false,
    ): List<String> {
        val token = token ?: throw EhException("Invalid token")
        val url = EhUrl.getGalleryMultiPageViewerUrl(gid, token, sha1)
        val referer = EhUrl.getGalleryDetailUrl(gid, token)
        val parser = if (sha1) GalleryMultiPageViewerParser::parseSha1 else GalleryMultiPageViewerParser::parsePToken
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer).executeAndParsingWith(parser)
    }

    suspend fun getMyTags(tagSet: Int = 1): MyTagsPageResult {
        require(tagSet > 0) { "Invalid tagSet: $tagSet" }
        val url = EhUrl.getMyTagsUrl(tagSet)
        val referer = EhUrl.myTagsUrl
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer).executeAndParsingWith {
            MyTagsParser.parse(this, tagSet)
        }
    }

    suspend fun addMyTag(
        tag: String,
        watch: Boolean,
        hidden: Boolean,
        weight: Int = 10,
        color: String = "",
        tagSet: Int = 1,
    ): MyTagsPageResult {
        val normalizedTag = tag.trim()
        require(normalizedTag.isNotEmpty()) { "Tag cannot be blank" }
        require(!(watch && hidden)) { "Tag cannot be both watched and hidden" }
        require(tagSet > 0) { "Invalid tagSet: $tagSet" }
        val normalizedColor = MyTagsParser.normalizeColor(color)
        val clampedWeight = weight.coerceIn(-99, 99)
        val builder = FormBody.Builder()
            .add("usertag_action", "add")
            .add("tagname_new", normalizedTag)
            .add("tagcolor_new", normalizedColor)
            .add("usertag_target", "0")
            .add("tagweight_new", clampedWeight.toString())
        if (watch) {
            builder.add("tagwatch_new", "on")
        }
        if (hidden) {
            builder.add("taghide_new", "on")
        }
        val url = EhUrl.getMyTagsUrl(tagSet)
        val referer = url
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin)
            .post(builder.build())
            .executeAndParsingWith {
                MyTagsParser.parseMutationResult(this, tagSet)
            }
    }

    suspend fun deleteMyTags(
        tagIds: Collection<Int>,
        tagSet: Int = 1,
    ): MyTagsPageResult {
        require(tagIds.isNotEmpty()) { "tagIds cannot be empty" }
        require(tagIds.all { it > 0 }) { "All tagIds must be positive" }
        require(tagSet > 0) { "Invalid tagSet: $tagSet" }
        val builder = FormBody.Builder()
            .add("usertag_action", "mass")
            .add("tagname_new", "")
            .add("tagcolor_new", "")
            .add("usertag_target", "0")
            .add("tagweight_new", "10")
        for (tagId in tagIds) {
            builder.add("modify_usertags[]", tagId.toString())
        }
        val url = EhUrl.getMyTagsUrl(tagSet)
        val referer = url
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin)
            .post(builder.build())
            .executeAndParsingWith {
                MyTagsParser.parseMutationResult(this, tagSet)
            }
    }

    suspend fun moveMyTags(
        tagIds: Collection<Int>,
        targetTagSet: Int,
        currentTagSet: Int = 1,
    ): MyTagsPageResult {
        require(tagIds.isNotEmpty()) { "tagIds cannot be empty" }
        require(tagIds.all { it > 0 }) { "All tagIds must be positive" }
        require(targetTagSet > 0) { "Invalid targetTagSet: $targetTagSet" }
        require(currentTagSet > 0) { "Invalid currentTagSet: $currentTagSet" }
        require(targetTagSet != currentTagSet) { "targetTagSet must differ from currentTagSet" }
        val builder = FormBody.Builder()
            .add("usertag_action", "mass")
            .add("tagname_new", "")
            .add("tagcolor_new", "")
            .add("usertag_target", targetTagSet.toString())
            .add("tagweight_new", "10")
        for (tagId in tagIds) {
            builder.add("modify_usertags[]", tagId.toString())
        }
        val url = EhUrl.getMyTagsUrl(currentTagSet)
        val referer = url
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin)
            .post(builder.build())
            .executeAndParsingWith {
                MyTagsParser.parseMutationResult(this, currentTagSet)
            }
    }

    suspend fun renameMyTagSet(
        tagSet: Int,
        name: String,
        enable: Boolean = true,
        color: String = "",
    ): MyTagsPageResult {
        val trimmedName = name.trim()
        require(tagSet > 0) { "Invalid tagSet: $tagSet" }
        require(trimmedName.isNotEmpty()) { "Tagset name cannot be blank" }
        val builder = FormBody.Builder()
            .add("tagset_action", "rename")
            .add("tagset_name", trimmedName)
            .add("tagset_color", MyTagsParser.normalizeColor(color))
        if (enable) {
            builder.add("tagset_enable", "on")
        }
        val url = EhUrl.getMyTagsUrl(tagSet)
        val referer = url
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin)
            .post(builder.build())
            .executeAndParsingWith {
                MyTagsParser.parseMutationResult(this, tagSet)
            }
    }

    suspend fun updateMyTagSet(
        tagSet: Int,
        enable: Boolean,
        color: String = "",
        name: String = "",
    ): MyTagsPageResult {
        require(tagSet > 0) { "Invalid tagSet: $tagSet" }
        val builder = FormBody.Builder()
            .add("tagset_action", "update")
            .add("tagset_name", name)
            .add("tagset_color", MyTagsParser.normalizeColor(color))
        if (enable) {
            builder.add("tagset_enable", "on")
        }
        val url = EhUrl.getMyTagsUrl(tagSet)
        val referer = url
        val origin = EhUrl.origin
        Log.d(TAG, url)
        return EhRequestBuilder(url, referer, origin)
            .post(builder.build())
            .executeAndParsingWith {
                MyTagsParser.parseMutationResult(this, tagSet)
            }
    }

    suspend fun updateMyTag(
        apiUid: Long,
        apiKey: String,
        tagId: Int,
        watch: Boolean,
        hidden: Boolean,
        weight: Int,
        color: String = "",
    ) {
        require(apiUid > 0L) { "Invalid apiUid: $apiUid" }
        require(apiKey.isNotBlank()) { "apiKey cannot be blank" }
        require(tagId > 0) { "Invalid tagId: $tagId" }
        require(!(watch && hidden)) { "Tag cannot be both watched and hidden" }
        val json = JSONObject().apply {
            put("method", "setusertag")
            put("apiuid", apiUid)
            put("apikey", apiKey)
            put("tagid", tagId)
            put("tagwatch", if (watch) 1 else 0)
            put("taghide", if (hidden) 1 else 0)
            put("tagcolor", MyTagsParser.normalizeColor(color))
            put("tagweight", weight.coerceIn(-99, 99).toString())
        }
        val requestBody: RequestBody = json.toString().toRequestBody(MEDIA_TYPE_JSON)
        val url = EhUrl.apiUrl
        val referer = EhUrl.myTagsUrl
        val origin = EhUrl.origin
        Log.d(TAG, url)
        EhRequestBuilder(url, referer, origin)
            .post(requestBody)
            .executeAndParsingWith(MyTagsParser::parseSetUserTagResponse)
    }
}
