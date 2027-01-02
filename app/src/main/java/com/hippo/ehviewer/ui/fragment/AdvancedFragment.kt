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
package com.hippo.ehviewer.ui.fragment

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.net.toUri
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.coroutineScope
import androidx.lifecycle.lifecycleScope
import androidx.preference.ListPreference
import androidx.preference.Preference
import com.hippo.ehviewer.AppConfig
import com.hippo.ehviewer.BuildConfig
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.GetText
import com.hippo.ehviewer.R
import com.hippo.ehviewer.adblock.AdBlockManager
import com.hippo.ehviewer.client.EhClient
import com.hippo.ehviewer.client.EhRequest
import com.hippo.ehviewer.client.RemoteHosts
import com.hippo.ehviewer.client.data.FavListUrlBuilder
import com.hippo.ehviewer.client.parser.FavoritesParser
import com.hippo.ehviewer.memory.MemoryGovernor
import com.hippo.ehviewer.spider.SpiderQueen
import com.hippo.ehviewer.spider.ThumbnailAdScanner
import com.hippo.ehviewer.store.LocalFavoritesStore
import com.hippo.ehviewer.ui.scene.BaseScene
import com.hippo.util.ExceptionUtils
import com.hippo.util.LogCat
import com.hippo.util.ReadableTime
import com.hippo.util.isAtLeastS
import com.hippo.util.isAtLeastU
import com.hippo.util.launchIO
import com.hippo.util.withUIContext
import com.hippo.yorozuya.IOUtils
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.ceil
import com.hippo.ehviewer.Settings as AppSettings

@Suppress("BlockingMethodInNonBlockingContext")
class AdvancedFragment : BasePreferenceFragment() {
    private var exportLauncher = registerForActivityResult<String, Uri>(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                // grantUriPermission might throw RemoteException on MIUI
                requireActivity().grantUriPermission(
                    BuildConfig.APPLICATION_ID,
                    uri,
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (e: Exception) {
                ExceptionUtils.throwIfFatal(e)
                e.printStackTrace()
            }
            try {
                val alertDialog = AlertDialog.Builder(requireActivity())
                    .setCancelable(false)
                    .setView(R.layout.preference_dialog_task)
                    .show()
                activeProgressDialog = alertDialog
                lifecycleScope.launchIO {
                    val success = EhDB.exportDB(requireActivity(), uri)
                    withUIContext {
                        if (alertDialog.isShowing) {
                            alertDialog.dismiss()
                        }
                        if (activeProgressDialog === alertDialog) {
                            activeProgressDialog = null
                        }
                        showTip(
                            if (success) {
                                GetText.getString(
                                    R.string.settings_advanced_export_data_to,
                                    uri.toString(),
                                )
                            } else {
                                GetText.getString(R.string.settings_advanced_export_data_failed)
                            },
                            BaseScene.LENGTH_SHORT,
                        )
                    }
                }
            } catch (_: Exception) {
                showTip(R.string.settings_advanced_export_data_failed, BaseScene.LENGTH_SHORT)
            }
        }
    }
    private var dumpLogcatLauncher = registerForActivityResult<String, Uri>(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                // grantUriPermission might throw RemoteException on MIUI
                requireActivity().grantUriPermission(
                    BuildConfig.APPLICATION_ID,
                    uri,
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (e: Exception) {
                ExceptionUtils.throwIfFatal(e)
                e.printStackTrace()
            }
            try {
                val zipFile = File(AppConfig.getExternalTempDir(), "logs.zip")
                if (zipFile.exists()) {
                    zipFile.delete()
                }
                val files = ArrayList<File>()
                AppConfig.getExternalParseErrorDir()?.listFiles()?.let { files.addAll(it) }
                AppConfig.getExternalCrashDir()?.listFiles()?.let { files.addAll(it) }
                var finished = false
                var origin: BufferedInputStream? = null
                var out: ZipOutputStream? = null
                try {
                    val dest = FileOutputStream(zipFile)
                    out = ZipOutputStream(BufferedOutputStream(dest))
                    val bytes = ByteArray(1024 * 64)
                    for (file in files) {
                        if (!file.isFile) {
                            continue
                        }
                        try {
                            val fi = FileInputStream(file)
                            origin = BufferedInputStream(fi, bytes.size)
                            val entry = ZipEntry(file.name)
                            out.putNextEntry(entry)
                            var count: Int
                            while (origin.read(bytes, 0, bytes.size).also { count = it } != -1) {
                                out.write(bytes, 0, count)
                            }
                            origin.close()
                            origin = null
                        } catch (e: Exception) {
                            e.printStackTrace()
                        }
                    }
                    val entry =
                        ZipEntry("logcat-" + ReadableTime.getFilenamableTime() + ".txt")
                    out.putNextEntry(entry)
                    LogCat.save(out)
                    out.closeEntry()
                    out.close()
                    IOUtils.copy(
                        FileInputStream(zipFile),
                        requireActivity().contentResolver.openOutputStream(uri),
                    )
                    finished = true
                } catch (e: Exception) {
                    e.printStackTrace()
                } finally {
                    origin?.close()
                    out?.close()
                }
                if (!finished) {
                    finished = LogCat.save(requireActivity().contentResolver.openOutputStream(uri))
                }
                showTip(
                    if (finished) {
                        getString(
                            R.string.settings_advanced_dump_logcat_to,
                            uri.toString(),
                        )
                    } else {
                        getString(R.string.settings_advanced_dump_logcat_failed)
                    },
                    BaseScene.LENGTH_SHORT,
                )
            } catch (_: Exception) {
                showTip(
                    getString(R.string.settings_advanced_dump_logcat_failed),
                    BaseScene.LENGTH_SHORT,
                )
            }
        }
    }
    private var importDataLauncher = registerForActivityResult<Array<String>, Uri>(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                // grantUriPermission might throw RemoteException on MIUI
                requireActivity().grantUriPermission(
                    BuildConfig.APPLICATION_ID,
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (e: Exception) {
                ExceptionUtils.throwIfFatal(e)
                e.printStackTrace()
            }
            try {
                val alertDialog = AlertDialog.Builder(requireActivity())
                    .setCancelable(false)
                    .setView(R.layout.preference_dialog_task)
                    .show()
                activeProgressDialog = alertDialog
                lifecycleScope.launchIO {
                    val error = EhDB.importDB(requireActivity(), uri)
                    withUIContext {
                        if (alertDialog.isShowing) {
                            alertDialog.dismiss()
                        }
                        if (activeProgressDialog === alertDialog) {
                            activeProgressDialog = null
                        }
                        if (null == error) {
                            showTip(
                                getString(R.string.settings_advanced_import_data_successfully),
                                BaseScene.LENGTH_SHORT,
                            )
                        } else {
                            showTip(error, BaseScene.LENGTH_SHORT)
                        }
                    }
                }
            } catch (e: Exception) {
                showTip(e.localizedMessage, BaseScene.LENGTH_SHORT)
            }
        }
    }
    private var activeProgressDialog: AlertDialog? = null
    private var favTotal = 0
    private var favIndex = 0
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.advanced_settings)
        val dumpLogcat = findPreference<Preference>(KEY_DUMP_LOGCAT)
        findPreference<ListPreference>(AppSettings.KEY_READ_MEMORY_CACHE_SIZE)?.let { pref ->
            val defaultMiB = MemoryGovernor.defaultImageBudgetMiB()
            val autoLabel = getString(R.string.settings_advanced_read_memory_cache_auto, defaultMiB)
            pref.entries = pref.entries.copyOf().also { entries ->
                if (entries.isNotEmpty()) entries[0] = autoLabel
            }
            pref.summaryProvider = Preference.SummaryProvider<ListPreference> { lp ->
                val selected = lp.value?.toIntOrNull() ?: 0
                if (selected <= 0) "$defaultMiB MB" else "$selected MB"
            }
            pref.setOnPreferenceChangeListener { _, newValue ->
                MemoryGovernor.setManualImageBudgetMiB((newValue as? String)?.toIntOrNull() ?: 0)
                true
            }
        }
        val appLanguage = findPreference<Preference>(AppSettings.KEY_APP_LANGUAGE)
        val importData = findPreference<Preference>(KEY_IMPORT_DATA)
        val exportData = findPreference<Preference>(KEY_EXPORT_DATA)
        val backupFavorite = findPreference<Preference>(KEY_BACKUP_FAVORITE)
        val openByDefault = findPreference<Preference>(KEY_OPEN_BY_DEFAULT)
        val domainFronting = findPreference<Preference>(AppSettings.KEY_DOMAIN_FRONTING)
        val bypassVpn = findPreference<Preference>(AppSettings.KEY_BYPASS_VPN)
        val clearAdBlock = findPreference<Preference>(KEY_CLEAR_AD_BLOCK)
        clearAdBlock?.onPreferenceClickListener = this
        val syncHosts = findPreference<Preference>(KEY_SYNC_HOSTS)
        syncHosts?.let { pref ->
            updateSyncHostsSummary(pref)
            pref.onPreferenceClickListener = this
        }
        if (isAtLeastS) {
            openByDefault!!.onPreferenceClickListener = this
        } else {
            openByDefault!!.isVisible = false
        }
        if (!isAtLeastU) {
            findPreference<Preference>(AppSettings.KEY_PREDICTIVE_BACK_GESTURE)?.isVisible = false
        }
        dumpLogcat!!.onPreferenceClickListener = this
        importData!!.onPreferenceClickListener = this
        exportData!!.onPreferenceClickListener = this
        backupFavorite!!.onPreferenceClickListener = this
        clearAdBlock!!.onPreferenceClickListener = this
        appLanguage!!.onPreferenceChangeListener = this
        bypassVpn!!.isVisible = AppSettings.dF
        domainFronting!!.setOnPreferenceChangeListener { _, newValue ->
            bypassVpn.isVisible = newValue as Boolean
            EhApplication.onNetworkConfigChanged()
            true
        }
    }

    override fun onPreferenceClick(preference: Preference): Boolean {
        val key = preference.key
        if (KEY_DUMP_LOGCAT == key) {
            try {
                dumpLogcatLauncher.launch("log-" + ReadableTime.getFilenamableTime() + ".zip")
            } catch (e: Throwable) {
                ExceptionUtils.throwIfFatal(e)
                showTip(R.string.error_cant_find_activity, BaseScene.LENGTH_SHORT)
            }
            return true
        } else if (KEY_IMPORT_DATA == key) {
            try {
                importDataLauncher.launch(arrayOf("*/*"))
            } catch (e: Throwable) {
                ExceptionUtils.throwIfFatal(e)
                showTip(R.string.error_cant_find_activity, BaseScene.LENGTH_SHORT)
            }
            return true
        } else if (KEY_EXPORT_DATA == key) {
            try {
                exportLauncher.launch(ReadableTime.getFilenamableTime() + ".db")
            } catch (e: Throwable) {
                ExceptionUtils.throwIfFatal(e)
                showTip(R.string.error_cant_find_activity, BaseScene.LENGTH_SHORT)
            }
            return true
        } else if (KEY_BACKUP_FAVORITE == key) {
            try {
                backupFavorite()
            } catch (e: Exception) {
                ExceptionUtils.throwIfFatal(e)
                showTip(R.string.settings_advanced_backup_favorite_failed, BaseScene.LENGTH_SHORT)
            }
            return true
        } else if (KEY_OPEN_BY_DEFAULT == key) {
            try {
                @SuppressLint("InlinedApi")
                val intent = Intent(
                    Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS,
                    "package:${requireContext().packageName}".toUri(),
                )
                startActivity(intent)
            } catch (_: Throwable) {
                val intent = Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    "package:${requireContext().packageName}".toUri(),
                )
                startActivity(intent)
            }
            return true
        } else if (KEY_CLEAR_AD_BLOCK == key) {
            lifecycleScope.launchIO {
                ThumbnailAdScanner.cancelAllScans()
                AdBlockManager.clear()
                AppSettings.incrementAdBlockEpoch()
                withUIContext {
                    SpiderQueen.clearAllAdBlocks()
                    showTip(R.string.settings_advanced_clear_ad_block_success, BaseScene.LENGTH_SHORT)
                }
            }
            return true
        } else if (KEY_SYNC_HOSTS == key) {
            preference.summary = getString(R.string.settings_advanced_sync_hosts_syncing)
            preference.isEnabled = false
            lifecycleScope.launchIO {
                val success = RemoteHosts.sync(force = true)
                withUIContext {
                    preference.isEnabled = true
                    updateSyncHostsSummary(preference)
                    showTip(
                        if (success) {
                            R.string.settings_advanced_sync_hosts_success
                        } else {
                            R.string.settings_advanced_sync_hosts_failed
                        },
                        BaseScene.LENGTH_SHORT,
                    )
                }
            }
            return true
        }
        return false
    }

    private fun updateSyncHostsSummary(preference: Preference) {
        val (version, updated) = RemoteHosts.getMetadata()
        if (version != null && updated != null) {
            preference.summary = getString(R.string.settings_advanced_sync_hosts_summary, version, updated)
        } else {
            preference.summary = getString(R.string.settings_advanced_sync_hosts_not_synced)
        }
    }

    private fun backupFavorite() {
        val mClient = EhClient
        val favListUrlBuilder = FavListUrlBuilder()
        favTotal = 0
        favIndex = 1
        val request = EhRequest()
        request.setMethod(EhClient.METHOD_GET_FAVORITES)
        request.setCallback(object : EhClient.Callback<FavoritesParser.Result> {
            override fun onSuccess(result: FavoritesParser.Result) {
                try {
                    if (result.galleryInfoList.isEmpty()) {
                        showTip(
                            R.string.settings_advanced_backup_favorite_nothing,
                            BaseScene.LENGTH_SHORT,
                        )
                    } else {
                        if (favTotal == 0) {
                            var totalFav = 0
                            for (i in 0..9) {
                                totalFav += result.countArray[i]
                            }
                            favTotal =
                                ceil(totalFav.toDouble() / result.galleryInfoList.size).toInt()
                        }
                        val status = "($favIndex/$favTotal)"
                        showTip(
                            GetText.getString(
                                R.string.settings_advanced_backup_favorite_start,
                                status,
                            ),
                            BaseScene.LENGTH_SHORT,
                        )
                        Log.d("LocalFavorites", "now backup page $status")
                        LocalFavoritesStore.putAsync(result.galleryInfoList)
                        if (result.next != null) {
                            favIndex++
                            favListUrlBuilder.setIndex(result.next, true)
                            request.setArgs(favListUrlBuilder.build())
                            viewLifecycleOwner.lifecycleScope.launch {
                                delay(AppSettings.downloadDelay.toLong().coerceAtLeast(100L))
                                request.enqueue(this@AdvancedFragment)
                            }
                        } else {
                            showTip(
                                R.string.settings_advanced_backup_favorite_success,
                                BaseScene.LENGTH_SHORT,
                            )
                        }
                    }
                } catch (_: Exception) {
                    showTip(
                        R.string.settings_advanced_backup_favorite_failed,
                        BaseScene.LENGTH_SHORT,
                    )
                }
            }

            override fun onFailure(e: Exception) {
                showTip(R.string.settings_advanced_backup_favorite_failed, BaseScene.LENGTH_SHORT)
            }

            override fun onCancel() {
                showTip(R.string.settings_advanced_backup_favorite_failed, BaseScene.LENGTH_SHORT)
            }
        })
        request.setArgs(favListUrlBuilder.build())
        mClient.enqueue(request, viewLifecycleOwner.lifecycle.coroutineScope)
    }

    override fun onPreferenceChange(preference: Preference, newValue: Any): Boolean {
        val key = preference.key
        if (AppSettings.KEY_APP_LANGUAGE == key) {
            if ("system" == newValue) {
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
            } else {
                AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(newValue as String))
            }
            return true
        }
        return false
    }

    override fun onDestroy() {
        activeProgressDialog?.let {
            if (it.isShowing) it.dismiss()
        }
        activeProgressDialog = null
        super.onDestroy()
    }

    override val fragmentTitle: Int
        get() = R.string.settings_advanced

    companion object {
        private const val KEY_DUMP_LOGCAT = "dump_logcat"
        private const val KEY_IMPORT_DATA = "import_data"
        private const val KEY_EXPORT_DATA = "export_data"
        private const val KEY_OPEN_BY_DEFAULT = "open_by_default"
        private const val KEY_BACKUP_FAVORITE = "backup_favorite"
        private const val KEY_CLEAR_AD_BLOCK = "clear_ad_block"
        private const val KEY_SYNC_HOSTS = "sync_hosts"
    }
}
