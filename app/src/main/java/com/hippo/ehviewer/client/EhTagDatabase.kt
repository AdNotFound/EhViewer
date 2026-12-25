/*
 * Copyright 2019 Hippo Seven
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

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import android.util.MalformedJsonException
import com.hippo.ehviewer.AppConfig
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.EhApplication.Companion.nonCacheOkHttpClient
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.unifile.UniFile
import com.hippo.unifile.sha1
import com.hippo.yorozuya.FileUtils
import com.hippo.yorozuya.copyToFile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import okhttp3.coroutines.executeAsync
import okio.BufferedSource
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

private typealias TagGroup = Map<String, String>
private typealias TagGroups = Map<String, TagGroup>

object EhTagDatabase {
    private const val NAMESPACE_PREFIX = "n"
    private const val UPDATE_INTERVAL = 3 * 24 * 3600 * 1000
    const val TYPE_EQUAL = 0
    const val TYPE_START = 1
    const val TYPE_CONTAIN = 2
    private lateinit var tagGroups: TagGroups

    @Volatile
    private var tagIndex: EhTagIndex = EhTagIndex.EMPTY
    private val dir = AppConfig.getFilesDir("tag-translations")
    private val urls = getMetadata(EhApplication.application)
    private val sha1Name = urls?.get(0)!!
    private val sha1Url = urls?.get(1)!!
    private val dataName = urls?.get(2)!!
    private val dataUrl = urls?.get(3)!!
    private val updateLock = Mutex()

    fun isInitialized(): Boolean = this::tagGroups.isInitialized

    private fun parseTagGroups(reader: JsonReader): TagGroups {
        val groups = LinkedHashMap<String, TagGroup>(16)
        reader.beginObject()
        while (reader.hasNext()) {
            val groupName = reader.nextName()
            if (reader.peek() != JsonToken.BEGIN_OBJECT) {
                reader.skipValue()
                continue
            }
            val entries = LinkedHashMap<String, String>()
            reader.beginObject()
            while (reader.hasNext()) {
                val tag = reader.nextName()
                entries[tag] = reader.nextString()
            }
            reader.endObject()
            groups[groupName] = entries
        }
        reader.endObject()
        return groups
    }

    private fun updateData(source: BufferedSource) {
        try {
            val parsed = JsonReader(InputStreamReader(source.inputStream(), StandardCharsets.UTF_8)).use {
                parseTagGroups(it)
            }
            tagGroups = parsed
            tagIndex = EhTagIndex.fromTagGroups(parsed)
        } catch (e: MalformedJsonException) {
            e.printStackTrace()
        } catch (e: IllegalStateException) {
            e.printStackTrace()
        }
    }

    fun getTranslation(prefix: String? = NAMESPACE_PREFIX, tag: String?): String? = tagGroups[prefix]?.get(tag)?.trim()?.takeIf { it.isNotEmpty() }

    fun suggestTags(
        keyword: String,
        translate: Boolean,
        limit: Int = 40,
        contiguousOnly: Boolean = false,
    ): List<TagSuggestionResult> = tagIndex.suggest(keyword, translate, limit, contiguousOnly)

    fun getNamespaceLabel(prefix: String, translate: Boolean): String? = tagIndex.getNamespaceLabel(prefix, translate)

    /* Construct a cold flow for tag database suggestions */
    fun suggestFlow(
        keyword: String,
        translate: Boolean,
        type: Int,
    ): Flow<Pair<String?, String>> = flow {
        if (type == TYPE_EQUAL) {
            tagIndex.suggest(keyword, translate).forEach { result ->
                if (!result.isNamespace) {
                    emit(Pair(result.translation, result.fullKeyword))
                }
            }
        }
    }

    fun namespaceToPrefix(namespace: String): String? = EhTagIndex.namespaceToPrefix(namespace)

    private fun getMetadata(context: Context): Array<String>? = context.resources.getStringArray(R.array.tag_translation_metadata)
        .takeIf { it.size == 4 }

    fun isTranslatable(context: Context): Boolean = context.resources.getBoolean(R.bool.tag_translatable)

    private fun getFileContent(file: File): String? = runCatching {
        file.source().buffer().use { it.readString(StandardCharsets.UTF_8) }
    }.getOrNull()

    private fun checkData(sha1: String?, data: File): Boolean = sha1 != null && sha1 == UniFile.fromFile(data)?.sha1()

    private suspend fun save(url: String, file: File): Boolean {
        val request: Request = Request.Builder().url(url).build()
        val call = nonCacheOkHttpClient.newCall(request)
        runCatching {
            call.executeAsync().use { response ->
                if (!response.isSuccessful) {
                    return false
                }
                response.body.use {
                    it.copyToFile(file)
                }
                return true
            }
        }.onFailure {
            file.delete()
            it.printStackTrace()
        }
        return false
    }

    suspend fun read() {
        if (urls != null && !isInitialized()) {
            runCatching {
                checkNotNull(dir)
                val sha1File = File(dir, sha1Name)
                val dataFile = File(dir, dataName)

                // Check current sha1 and current data
                val sha1 = getFileContent(sha1File)
                if (!checkData(sha1, dataFile)) {
                    FileUtils.delete(sha1File)
                    FileUtils.delete(dataFile)
                    Settings.putTranslationsLastUpdate(-1)
                }

                // Read current EhTagDatabase
                if (dataFile.exists()) {
                    try {
                        dataFile.source().buffer().use { updateData(it) }
                    } catch (_: IOException) {
                        FileUtils.delete(sha1File)
                        FileUtils.delete(dataFile)
                        Settings.putTranslationsLastUpdate(-1)
                    }
                }
            }.onFailure {
                it.printStackTrace()
            }
            update()
        }
    }

    suspend fun update(force: Boolean = false) {
        val time = System.currentTimeMillis()
        if (urls != null && (force || time - Settings.translationsLastUpdate > UPDATE_INTERVAL)) {
            updateLock.withLock {
                runCatching {
                    checkNotNull(dir)
                    val sha1File = File(dir, sha1Name)
                    val dataFile = File(dir, dataName)

                    // Save new sha1
                    val tempSha1File = File(dir, "$sha1Name.tmp")
                    check(save(sha1Url, tempSha1File))
                    val tempSha1 = getFileContent(tempSha1File)

                    // Check new sha1 and current sha1
                    if (tempSha1 == getFileContent(sha1File)) {
                        // The data is the same
                        FileUtils.delete(tempSha1File)
                        return@runCatching
                    }

                    // Save new data
                    val tempDataFile = File(dir, "$dataName.tmp")
                    check(save(dataUrl, tempDataFile))

                    // Check new sha1 and new data
                    if (!checkData(tempSha1, tempDataFile)) {
                        FileUtils.delete(tempSha1File)
                        FileUtils.delete(tempDataFile)
                        return@runCatching
                    }

                    // Replace current sha1 and current data with new sha1 and new data
                    FileUtils.delete(sha1File)
                    FileUtils.delete(dataFile)
                    tempSha1File.renameTo(sha1File)
                    tempDataFile.renameTo(dataFile)

                    // Read new EhTagDatabase
                    try {
                        dataFile.source().buffer().use { updateData(it) }
                        Settings.putTranslationsLastUpdate(time)
                    } catch (_: IOException) {
                    }
                }.onFailure {
                    it.printStackTrace()
                }
            }
        }
    }
}
