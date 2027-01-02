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
package com.hippo.ehviewer.ui.scene

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.app.DownloadManager
import android.app.ForegroundServiceStartNotAllowedException
import android.app.assist.AssistContent
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.View.OnLongClickListener
import android.view.ViewAnimationUtils
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import androidx.activity.BackEventCompat
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.MultiAutoCompleteTextView
import android.widget.RatingBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.IntDef
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.content.res.AppCompatResources
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.graphics.ColorUtils
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentTransaction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.transition.TransitionInflater
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputLayout
import com.hippo.app.CheckBoxDialogBuilder
import com.hippo.ehviewer.AnimationConstants
import com.hippo.ehviewer.BuildConfig
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.EhApplication.Companion.galleryDetailCache
import com.hippo.ehviewer.EhApplication.Companion.imageCache
import com.hippo.ehviewer.EhApplication.Companion.nonCacheOkHttpClient
import com.hippo.ehviewer.EhApplication.Companion.okHttpClient
import com.hippo.ehviewer.EhApplication.Companion.thumbCache
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.UrlOpener
import com.hippo.ehviewer.client.EhClient
import com.hippo.ehviewer.client.EhCookieStore
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhFilter
import com.hippo.ehviewer.client.EhRequest
import com.hippo.ehviewer.client.EhRequestBuilder
import com.hippo.ehviewer.client.EhTagDatabase
import com.hippo.ehviewer.client.EhTagDatabase.isTranslatable
import com.hippo.ehviewer.client.EhTagDatabase.namespaceToPrefix
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.EhUtils
import com.hippo.ehviewer.client.data.CachedMyTagMatch
import com.hippo.ehviewer.client.data.GalleryComment
import com.hippo.ehviewer.client.data.GalleryCommentList
import com.hippo.ehviewer.client.data.GalleryDetail
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.client.data.GalleryPreview
import com.hippo.ehviewer.client.data.GalleryTagGroup
import com.hippo.ehviewer.client.data.ListUrlBuilder
import com.hippo.ehviewer.client.data.MyTagsCache
import com.hippo.ehviewer.client.data.MyTagsStateLogic
import com.hippo.ehviewer.client.data.PreviewSet
import com.hippo.ehviewer.client.data.galleryDetailPreviewUpdates
import com.hippo.ehviewer.client.data.hasAds
import com.hippo.ehviewer.client.data.isWebtoon
import com.hippo.ehviewer.client.exception.EhException
import com.hippo.ehviewer.client.getImageKey
import com.hippo.ehviewer.client.getThumbKey
import com.hippo.ehviewer.client.parser.ArchiveParser
import com.hippo.ehviewer.client.parser.GalleryDetailParser
import com.hippo.ehviewer.client.parser.HomeParser
import com.hippo.ehviewer.client.parser.MyTagsParser
import com.hippo.ehviewer.client.parser.RateGalleryParser
import com.hippo.ehviewer.client.parser.TorrentParser
import com.hippo.ehviewer.client.thumbUrl
import com.hippo.ehviewer.dao.DownloadInfo
import com.hippo.ehviewer.dao.Filter
import com.hippo.ehviewer.debug.DevDiagnostics
import com.hippo.ehviewer.download.DownloadManager.DownloadInfoListener
import com.hippo.ehviewer.download.DownloadService
import com.hippo.ehviewer.spider.AdPageStateStore
import com.hippo.ehviewer.spider.DownloadInfoMagics.encodeMagicRequest
import com.hippo.ehviewer.spider.LocalGalleryPreviews
import com.hippo.ehviewer.spider.SpiderDen
import com.hippo.ehviewer.spider.SpiderInfo
import com.hippo.ehviewer.spider.SpiderQueen
import com.hippo.ehviewer.spider.SpiderQueen.Companion.GET_FULL_HASH
import com.hippo.ehviewer.spider.SpiderQueen.Companion.SPIDER_INFO_FILENAME
import com.hippo.ehviewer.spider.ThumbnailAdScanner
import com.hippo.ehviewer.spider.saveToUniFile
import com.hippo.ehviewer.store.HistoryStore
import com.hippo.ehviewer.store.LocalFavoritesStore
import com.hippo.ehviewer.ui.CommonOperations
import com.hippo.ehviewer.ui.GalleryActivity
import com.hippo.ehviewer.ui.fragment.MyTagDialogHelper
import com.hippo.ehviewer.util.SidebarWidthUtils
import com.hippo.ehviewer.util.WindowSizeUtils
import com.hippo.ehviewer.widget.GalleryRatingBar
import com.hippo.ehviewer.widget.GalleryRatingBar.OnUserRateListener
import com.hippo.ehviewer.widget.SidebarResizeHandle
import com.hippo.ehviewer.widget.TagSuggestionAdapter
import com.hippo.scene.Announcer
import com.hippo.scene.LocalBackPreview
import com.hippo.scene.SceneFragment
import com.hippo.scene.TransitionHelper
import com.hippo.util.AppHelper
import com.hippo.util.ExceptionUtils
import com.hippo.util.ReadableTime
import com.hippo.util.addTextToClipboard
import com.hippo.util.getParcelableCompat
import com.hippo.util.isAtLeastQ
import com.hippo.util.isAtLeastS
import com.hippo.util.launchIO
import com.hippo.util.launchNonCancellable
import com.hippo.util.loadHtml
import com.hippo.util.runSuspendCatching
import com.hippo.util.withIOContext
import com.hippo.util.withUIContext
import com.hippo.view.ViewTransition
import com.hippo.widget.AutoWrapLayout
import com.hippo.widget.LoadImageView
import com.hippo.widget.ObservedTextView
import com.hippo.widget.SimpleGridAutoSpanLayout
import com.hippo.yorozuya.FileUtils
import com.hippo.yorozuya.SimpleHandler
import com.hippo.yorozuya.ViewUtils
import com.hippo.yorozuya.collect.IntList
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.coroutines.executeAsync
import rikka.core.res.resolveBoolean
import rikka.core.res.resolveColor
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import com.hippo.ehviewer.download.DownloadManager as EhDownloadManager

class GalleryDetailScene :
    BaseScene(),
    View.OnClickListener,
    DownloadInfoListener,
    OnLongClickListener,
    GalleryDetailOverlayHost {
    private var mTip: TextView? = null
    private var mViewTransition: ViewTransition? = null

    // Header
    private var mHeader: FrameLayout? = null
    private var mColorBg: View? = null
    private var mCircularRevealAnimator: Animator? = null
    private var mThumb: LoadImageView? = null
    private var mTitle: TextView? = null
    private var mUploader: TextView? = null
    private var mCategory: TextView? = null
    private var mBackAction: ImageView? = null
    private var mOtherActions: ImageView? = null
    private var mActionGroup: ViewGroup? = null
    private var mDownload: TextView? = null
    private var mRead: TextView? = null

    // Below header
    private var mBelowHeader: View? = null
    private var mLeftDetailContent: View? = null
    private var mLeftProgress: View? = null
    private var mLeftViewTransition: ViewTransition? = null
    private var mRightScrollView: View? = null
    private var mRightOverlayContainer: ViewGroup? = null
    private var mRightStatusBarBg: View? = null

    // Info
    private var mInfo: View? = null
    private var mLanguage: TextView? = null
    private var mPages: TextView? = null
    private var mSize: TextView? = null
    private var mPosted: TextView? = null
    private var mFavoredTimes: TextView? = null
    private var mNewerVersion: TextView? = null

    // Actions
    private var mActions: View? = null
    private var mRatingText: TextView? = null
    private var mRating: RatingBar? = null
    private var mHeartGroup: View? = null
    private var mHeart: TextView? = null
    private var mHeartOutline: TextView? = null
    private var mTorrent: TextView? = null
    private var mArchive: TextView? = null
    private var mShare: TextView? = null
    private var mRate: View? = null
    private var mSimilar: TextView? = null

    // Tags
    private var mTags: LinearLayout? = null
    private var mNoTags: TextView? = null

    // Comments
    private var mComments: LinearLayout? = null
    private var mCommentsText: TextView? = null

    // Previews
    private var mPreviews: View? = null
    private var mGridLayout: SimpleGridAutoSpanLayout? = null
    private var mPreviewText: TextView? = null

    // Progress
    private var mProgress: View? = null
    private var mViewTransition2: ViewTransition? = null
    private var mPopupMenu: PopupMenu? = null
    private var mDownloadState = 0
    private var mAction: String? = null
    private var mGalleryInfo: GalleryInfo? = null
    private var mGid: Long = 0
    private var mToken: String? = null
    private var mPage = 0
    private var mGalleryDetail: GalleryDetail? = null
    private var mTorrentList: List<TorrentParser.Result>? = null
    private var requestStoragePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { result: Boolean ->
        if (result && mGalleryDetail != null) {
            val helper = TorrentListDialogHelper()
            val dialog = AlertDialog.Builder(requireActivity())
                .setTitle(R.string.torrents)
                .setView(R.layout.dialog_torrent_list)
                .setOnDismissListener(helper)
                .show()
            helper.setDialog(dialog, mGalleryDetail!!.torrentUrl)
        }
    }
    private var mArchiveList: List<ArchiveParser.Archive>? = null
    private var mCurrentFunds: HomeParser.Funds? = null

    @State
    private var mState = STATE_INIT
    private var mModifyingFavorites = false
    private var mBasicInfoOnly = false
    private var mBoundBlockedPages: Set<Int> = emptySet()
    private var mUseLargeTwoPaneLayout = false
    private var mDetailLeftWidthPreview: Int? = null
    private var mLastAdScanSetting = Settings.stripExtraneousAds
    private var mMyTagsCacheVersion: Long = -1L
    private var mLastHighlightMyTags = Settings.highlightMyTags
    private var mAdScanLaunchedForGid = -1L
    private var mDetailOverlayClosing = false
    private val mHideDetailOverlayRunnable = Runnable {
        mDetailOverlayClosing = false
        val container = mRightOverlayContainer ?: return@Runnable
        if (childFragmentManager.findFragmentById(R.id.right_overlay_container) == null) {
            container.visibility = View.GONE
            updateRightStatusBarBg()
            updateBackHandling()
        }
    }

    private val isDetailOverlayVisible: Boolean
        get() = mUseLargeTwoPaneLayout && mRightOverlayContainer?.visibility == View.VISIBLE

    private fun updateRightStatusBarBg(state: Int = mState) {
        val show = (state == STATE_NORMAL || state == STATE_REFRESH_HEADER) &&
            !isDetailOverlayVisible &&
            theme.resolveBoolean(androidx.appcompat.R.attr.isLightTheme, false)
        mRightStatusBarBg?.isVisible = show
    }

    @StringRes
    private fun getRatingText(rating: Float): Int = when ((rating * 2).roundToInt()) {
        0 -> R.string.rating0
        1 -> R.string.rating1
        2 -> R.string.rating2
        3 -> R.string.rating3
        4 -> R.string.rating4
        5 -> R.string.rating5
        6 -> R.string.rating6
        7 -> R.string.rating7
        8 -> R.string.rating8
        9 -> R.string.rating9
        10 -> R.string.rating10
        else -> R.string.rating_none
    }

    private fun handleArgs(args: Bundle?) {
        val action = args?.getString(KEY_ACTION) ?: return
        mAction = action
        if (ACTION_GALLERY_INFO == action) {
            mGalleryInfo = args.getParcelableCompat(KEY_GALLERY_INFO)
            // Add history
            mGalleryInfo?.let { HistoryStore.recordHistory(it) }
        } else if (ACTION_GID_TOKEN == action) {
            mGid = args.getLong(KEY_GID)
            mToken = args.getString(KEY_TOKEN)
            mPage = args.getInt(KEY_PAGE)
        }
    }

    private val galleryDetailUrl: String?
        get() {
            val gid: Long
            val token: String?
            if (mGalleryDetail != null) {
                gid = mGalleryDetail!!.gid
                token = mGalleryDetail!!.token
            } else if (mGalleryInfo != null) {
                gid = mGalleryInfo!!.gid
                token = mGalleryInfo!!.token
            } else if (ACTION_GID_TOKEN == mAction) {
                gid = mGid
                token = mToken
            } else {
                return null
            }
            return EhUrl.getGalleryDetailUrl(gid, token, 0, false)
        }

    // -1 for error
    private val gid: Long
        get() = if (mGalleryDetail != null) {
            mGalleryDetail!!.gid
        } else if (mGalleryInfo != null) {
            mGalleryInfo!!.gid
        } else if (ACTION_GID_TOKEN == mAction) {
            mGid
        } else {
            -1
        }

    private val uploader: String?
        get() = if (mGalleryDetail != null) {
            mGalleryDetail!!.uploader
        } else if (mGalleryInfo != null) {
            mGalleryInfo!!.uploader
        } else {
            null
        }

    // Judging by the uploader to exclude the cooldown period
    private val disowned: Boolean
        get() = uploader == "(Disowned)"

    // -1 for error
    private val category: Int
        get() = if (mGalleryDetail != null) {
            mGalleryDetail!!.category
        } else if (mGalleryInfo != null) {
            mGalleryInfo!!.category
        } else {
            -1
        }

    private val galleryInfo: GalleryInfo?
        get() = if (null != mGalleryDetail) {
            mGalleryDetail
        } else if (null != mGalleryInfo) {
            mGalleryInfo
        } else {
            null
        }

    override var needWhiteStatusBar = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            onInit()
        } else {
            onRestore(savedInstanceState)
        }
    }

    override fun onResume() {
        super.onResume()
        EhDownloadManager.addDownloadInfoListener(this)
        refreshPreviewSectionFromCache()
        val highlightMyTags = Settings.highlightMyTags
        if (mGalleryDetail != null && mTags != null &&
            (mLastHighlightMyTags != highlightMyTags || (highlightMyTags && mMyTagsCacheVersion != MyTagsCache.version))
        ) {
            bindTags(mGalleryDetail?.tags)
        }
        mLastHighlightMyTags = highlightMyTags
        val gd = mGalleryDetail
        if (gd != null && Settings.stripExtraneousAds && (!mLastAdScanSetting || mAdScanLaunchedForGid != gd.gid)) {
            launchThumbnailAdScanIfNeeded(gd)
        }
        mLastAdScanSetting = Settings.stripExtraneousAds
        mRead ?: return
        mGalleryInfo?.let {
            // Other Actions
            viewLifecycleOwner.lifecycleScope.launchIO {
                runSuspendCatching {
                    val startPage = EhDB.getReadProgress(it.gid)
                    withUIContext {
                        mRead?.text = if (startPage == 0) {
                            getString(R.string.read)
                        } else {
                            getString(R.string.read_from, startPage + 1)
                        }
                    }
                }.onFailure { e ->
                    e.printStackTrace()
                }
            }
        }
    }

    override fun onPause() {
        EhDownloadManager.removeDownloadInfoListener(this)
        mPopupMenu?.dismiss()
        mPopupMenu = null
        super.onPause()
    }

    private fun onInit() {
        handleArgs(arguments)
    }

    private fun onRestore(savedInstanceState: Bundle) {
        mAction = savedInstanceState.getString(KEY_ACTION)
        mGalleryInfo = savedInstanceState.getParcelableCompat(KEY_GALLERY_INFO)
        mGid = savedInstanceState.getLong(KEY_GID)
        mToken = savedInstanceState.getString(KEY_TOKEN)
        mGalleryDetail = savedInstanceState.getParcelableCompat(KEY_GALLERY_DETAIL)
        mBasicInfoOnly = savedInstanceState.getBoolean(KEY_BASIC_INFO_ONLY, false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (mAction != null) {
            outState.putString(KEY_ACTION, mAction)
        }
        if (mGalleryInfo != null) {
            val info = mGalleryInfo
            if (info is GalleryDetail) {
                outState.putParcelable(KEY_GALLERY_INFO, info.galleryInfo)
            } else {
                outState.putParcelable(KEY_GALLERY_INFO, info)
            }
        }
        outState.putLong(KEY_GID, mGid)
        if (mToken != null) {
            outState.putString(KEY_TOKEN, mToken)
        }
        outState.putBoolean(KEY_BASIC_INFO_ONLY, mBasicInfoOnly)
    }

    private fun showAdScanDiagnosticsDialog() {
        val ctx = context ?: return
        val targetGid = mGalleryDetail?.gid ?: gid
        val title = mGalleryDetail?.title ?: mGalleryInfo?.title
        val report = DevDiagnostics.formatGalleryReport(targetGid, title)
        val density = resources.displayMetrics.density
        val padH = (20 * density).toInt()
        val padV = (12 * density).toInt()
        val textView = TextView(ctx).apply {
            text = report
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            setPadding(padH, padV, padH, padV)
        }
        val scrollView = ScrollView(ctx).apply {
            addView(textView)
        }
        AlertDialog.Builder(ctx)
            .setTitle(R.string.dev_diagnostics_title)
            .setView(scrollView)
            .setPositiveButton(android.R.string.copy) { _, _ ->
                activity?.addTextToClipboard(report, false)
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    private fun ensurePopMenu() {
        if (mPopupMenu != null || mOtherActions == null) {
            return
        }
        val popup = PopupMenu(requireContext(), mOtherActions!! as View)
        mPopupMenu = popup
        popup.menuInflater.inflate(R.menu.scene_gallery_detail, popup.menu)
        popup.setOnMenuItemClickListener(
            object : PopupMenu.OnMenuItemClickListener {
                override fun onMenuItemClick(item: MenuItem): Boolean {
                    when (item.itemId) {
                        R.id.action_refresh -> {
                            if (mState != STATE_REFRESH && mState != STATE_REFRESH_HEADER) {
                                adjustViewVisibility(STATE_REFRESH, true)
                                request()
                            }
                            return true
                        }

                        R.id.action_add_tag -> {
                            if (mGalleryDetail == null) {
                                return false
                            }
                            if (mGalleryDetail!!.apiUid < 0) {
                                showTip(R.string.error_please_login_first, LENGTH_LONG)
                                return false
                            }
                            val ctx = requireContext()
                            val dialogView = LayoutInflater.from(ctx).inflate(R.layout.dialog_add_tag, null)
                            val tagInputLayout = dialogView.findViewById<TextInputLayout>(R.id.tag_input_layout)
                            val tagInput = dialogView.findViewById<MultiAutoCompleteTextView>(R.id.tag_auto_complete)
                            tagInput.setTokenizer(MultiAutoCompleteTextView.CommaTokenizer())
                            tagInput.setAdapter(TagSuggestionAdapter(ctx))
                            tagInput.setOnItemClickListener { _, _, _, _ ->
                                tagInputLayout.error = null
                            }
                            val dialog = AlertDialog.Builder(ctx)
                                .setTitle(R.string.action_add_tag)
                                .setView(dialogView)
                                .setPositiveButton(android.R.string.ok, null)
                                .setNegativeButton(android.R.string.cancel, null)
                                .show()
                            tagInput.setOnEditorActionListener { _, _, _ ->
                                dialog.getButton(DialogInterface.BUTTON_POSITIVE)?.performClick()
                                true
                            }
                            dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                                .setOnClickListener {
                                    val tags = tagInput.text?.toString()
                                        ?.trim()
                                        ?.trimEnd(',', ' ')
                                        .orEmpty()
                                    if (tags.isEmpty()) {
                                        tagInputLayout.error = getString(R.string.text_is_empty)
                                        return@setOnClickListener
                                    }
                                    tagInputLayout.error = null
                                    voteTag(tags, 1)
                                    dialog.dismiss()
                                }
                            return true
                        }

                        R.id.action_edit_favorite_note -> {
                            val detail = mGalleryDetail ?: return false
                            val activity = mainActivity ?: return false
                            CommonOperations.editFavoriteNote(
                                activity,
                                detail,
                                onSaved = {
                                    showTip(R.string.favorite_note_updated, LENGTH_SHORT)
                                },
                                onFailure = {
                                    showTip(R.string.favorite_note_update_failed, LENGTH_SHORT)
                                },
                            )
                            return true
                        }

                        R.id.action_clear_image_cache -> {
                            if (mGalleryDetail == null) {
                                return false
                            }
                            val gid = mGalleryDetail!!.gid
                            SpiderQueen.reset(gid)
                            thumbCache.remove(getThumbKey(gid))
                            (0..<mGalleryDetail!!.pages).forEach {
                                val key = getImageKey(gid, it)
                                imageCache.remove(key)
                                thumbCache.remove(key)
                            }
                            showTip(R.string.action_image_cache_cleared, LENGTH_LONG)
                            return true
                        }

                        R.id.action_open_in_other_app -> {
                            val url = galleryDetailUrl
                            val activity: Activity? = mainActivity
                            if (null != url && null != activity) {
                                UrlOpener.openUrl(activity, url, false)
                            }
                            return true
                        }

                        R.id.action_ad_scan_diagnostics -> {
                            showAdScanDiagnosticsDialog()
                            return true
                        }
                    }
                    return false
                }
            },
        )
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        // Get download state
        val gid = gid
        mDownloadState = if (gid != -1L) {
            EhDownloadManager.getDownloadState(gid)
        } else {
            DownloadInfo.STATE_INVALID
        }
        mUseLargeTwoPaneLayout = Settings.layoutEnabled && Settings.layoutDetailTwoPane && WindowSizeUtils.isLargeScreen(resources.configuration)
        val view = inflater.inflate(
            if (mUseLargeTwoPaneLayout) {
                R.layout.scene_gallery_detail_large
            } else {
                R.layout.scene_gallery_detail
            },
            container,
            false,
        )
        val main = ViewUtils.`$$`(view, R.id.main) as ViewGroup
        if (mUseLargeTwoPaneLayout) {
            mDetailLeftWidthPreview = null
            applyLargeDetailLeftWidth(view)
            view.findViewById<SidebarResizeHandle>(R.id.detail_resize_handle).bind(
                title = R.string.settings_layout_detail_left_width,
                range = SidebarWidthUtils.DETAIL_MIN_PERCENT..SidebarWidthUtils.DETAIL_MAX_PERCENT,
                percent = { Settings.layoutDetailLeftWidth + SidebarWidthUtils.DETAIL_MIN_PERCENT },
                paneWidth = { getLargeDetailLeftWidth(view) },
                availableWidth = { getLargeDetailAvailableWidth(view) },
                direction = { if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1 },
                onPreview = { percent ->
                    mDetailLeftWidthPreview = percent
                    applyLargeDetailLeftWidth(view)
                },
                onCommit = { percent ->
                    Settings.putLayoutDetailLeftWidth(percent - SidebarWidthUtils.DETAIL_MIN_PERCENT)
                    mDetailLeftWidthPreview = null
                    applyLargeDetailLeftWidth(view)
                },
            )
            view.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
                if (right - left != oldRight - oldLeft) applyLargeDetailLeftWidth(view)
            }
        }
        val mainView = ViewUtils.`$$`(main, R.id.scroll_view) as ScrollView
        mRightScrollView = mainView
        mRightOverlayContainer = view.findViewById(R.id.right_overlay_container)
        if (mUseLargeTwoPaneLayout) {
            mRightStatusBarBg = view.findViewById<View>(R.id.right_status_bar_bg)?.also { bar ->
                ViewCompat.setOnApplyWindowInsetsListener(bar) { v, insets ->
                    val statusTop = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
                    if (v.layoutParams.height != statusTop) {
                        v.layoutParams = v.layoutParams.apply { height = statusTop }
                    }
                    insets
                }
                ViewCompat.requestApplyInsets(bar)
            }
        }
        mainView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (!mUseLargeTwoPaneLayout && isResumed && !isHidden && !isBackPreview && mActionGroup != null && mHeader != null) {
                setLightStatusBar(
                    (
                        mActionGroup!!.y - mHeader!!.findViewById<View>(R.id.header_content)
                            .paddingTop / 2f
                        ).toInt() < scrollY,
                )
            }
        }
        val progressView = ViewUtils.`$$`(main, R.id.progress_view)
        mTip = ViewUtils.`$$`(main, R.id.tip) as TextView
        mViewTransition = ViewTransition(mainView, progressView, mTip)
        val drawable = AppCompatResources.getDrawable(requireContext(), R.drawable.big_sad_pandroid)
        drawable!!.setBounds(0, 0, drawable.intrinsicWidth, drawable.intrinsicHeight)
        mTip!!.setCompoundDrawables(null, drawable, null, null)
        mTip!!.setOnClickListener(this)
        mHeader = ViewUtils.`$$`(view, R.id.header) as FrameLayout
        mColorBg = ViewUtils.`$$`(mHeader, R.id.color_bg)
        mThumb = ViewUtils.`$$`(mHeader, R.id.thumb) as LoadImageView
        mTitle = ViewUtils.`$$`(mHeader, R.id.title) as TextView
        mUploader = ViewUtils.`$$`(mHeader, R.id.uploader) as TextView
        mCategory = ViewUtils.`$$`(mHeader, R.id.category) as TextView
        mBackAction = ViewUtils.`$$`(mHeader, R.id.back_action) as ImageView
        mOtherActions = ViewUtils.`$$`(mHeader, R.id.other_actions) as ImageView
        mActionGroup = ViewUtils.`$$`(mHeader, R.id.action_card) as ViewGroup
        mDownload = ViewUtils.`$$`(mActionGroup, R.id.download) as TextView
        mRead = ViewUtils.`$$`(mActionGroup, R.id.read) as TextView
        mUploader!!.setOnClickListener(this)
        mCategory!!.setOnClickListener(this)
        mBackAction!!.setOnClickListener(this)
        mOtherActions!!.setOnClickListener(this)
        mDownload!!.setOnClickListener(this)
        mDownload!!.setOnLongClickListener(this)
        mRead!!.setOnClickListener(this)
        mUploader!!.setOnLongClickListener(this)
        mBelowHeader = view.findViewById(R.id.below_header)
        mLeftDetailContent = view.findViewById(R.id.left_detail_content)
        mLeftProgress = view.findViewById(R.id.left_progress)
        if (mLeftDetailContent != null && mLeftProgress != null) {
            mLeftViewTransition = ViewTransition(mLeftDetailContent, mLeftProgress)
        }
        mInfo = ViewUtils.`$$`(view, R.id.info)
        mLanguage = ViewUtils.`$$`(mInfo, R.id.language) as TextView
        mPages = ViewUtils.`$$`(mInfo, R.id.pages) as TextView
        mSize = ViewUtils.`$$`(mInfo, R.id.size) as TextView
        mPosted = ViewUtils.`$$`(mInfo, R.id.posted) as TextView
        mFavoredTimes = ViewUtils.`$$`(mInfo, R.id.favoredTimes) as TextView
        mInfo!!.setOnClickListener(this)
        mActions = ViewUtils.`$$`(view, R.id.actions)
        mNewerVersion = ViewUtils.`$$`(mActions, R.id.newerVersion) as TextView
        mRatingText = ViewUtils.`$$`(mActions, R.id.rating_text) as TextView
        mRating = ViewUtils.`$$`(mActions, R.id.rating) as RatingBar
        mHeartGroup = ViewUtils.`$$`(mActions, R.id.heart_group)
        mHeart = ViewUtils.`$$`(mHeartGroup, R.id.heart) as TextView
        mHeartOutline = ViewUtils.`$$`(mHeartGroup, R.id.heart_outline) as TextView
        mTorrent = ViewUtils.`$$`(mActions, R.id.torrent) as TextView
        mArchive = ViewUtils.`$$`(mActions, R.id.archive) as TextView
        mShare = ViewUtils.`$$`(mActions, R.id.share) as TextView
        mRate = ViewUtils.`$$`(mActions, R.id.rate)
        mSimilar = ViewUtils.`$$`(mActions, R.id.similar) as TextView
        mNewerVersion!!.setOnClickListener(this)
        mHeartGroup!!.setOnClickListener(this)
        mHeartGroup!!.setOnLongClickListener(this)
        mTorrent!!.setOnClickListener(this)
        mArchive!!.setOnClickListener(this)
        mShare!!.setOnClickListener(this)
        mRate!!.setOnClickListener(this)
        mSimilar!!.setOnClickListener(this)
        ensureActionDrawable()
        mTags = ViewUtils.`$$`(view, R.id.tags) as LinearLayout
        mNoTags = ViewUtils.`$$`(mTags, R.id.no_tags) as TextView
        mComments = ViewUtils.`$$`(view, R.id.comments) as LinearLayout
        if (Settings.showComments) {
            mCommentsText = ViewUtils.`$$`(mComments, R.id.comments_text) as TextView
            mComments!!.setOnClickListener(this)
        } else {
            mComments!!.visibility = View.GONE
        }
        mPreviews = ViewUtils.`$$`(view, R.id.previews)
        mGridLayout = ViewUtils.`$$`(mPreviews, R.id.grid_layout) as SimpleGridAutoSpanLayout
        mPreviewText = ViewUtils.`$$`(mPreviews, R.id.preview_text) as TextView
        mPreviews!!.setOnClickListener(this)
        mProgress = ViewUtils.`$$`(view, R.id.progress)
        mViewTransition2 = ViewTransition(mBelowHeader, mProgress)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                LocalFavoritesStore.updates.collect {
                    updateFavoriteDrawable()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                galleryDetailPreviewUpdates.collect { updatedGid ->
                    if (updatedGid == gid) {
                        refreshPreviewSectionFromCache(force = true)
                    }
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                ThumbnailAdScanner.adBlockEvents.onSubscription {
                    // Reconcile after subscribing; events received during the disk
                    // read stay buffered until this snapshot has been applied.
                    syncPreviewAdBlockState()
                }.collect { event ->
                    if (event.gid == gid) {
                        val isBlocked = Settings.stripExtraneousAds && event.isBlocked
                        val grid = mGridLayout
                        val gd = mGalleryDetail
                        val previewSet = gd?.previewSet
                        if (grid != null && previewSet != null && grid.childCount > 0) {
                            for (i in 0 until minOf(grid.childCount, previewSet.size())) {
                                val child = grid.getChildAt(i)
                                val img = child.findViewById<LoadImageView>(R.id.image) ?: continue
                                val pos = previewSet.getPosition(i)
                                if (pos == event.pageIndex) {
                                    if (isBlocked) {
                                        mBoundBlockedPages = mBoundBlockedPages + event.pageIndex
                                        img.loadAdBlocked()
                                    } else {
                                        mBoundBlockedPages = mBoundBlockedPages - event.pageIndex
                                        previewSet.load(img, gd.gid, i)
                                    }
                                    break
                                }
                            }
                        } else {
                            refreshPreviewSectionFromCache(force = true)
                        }
                    }
                }
            }
        }
        if (prepareData()) {
            if (mGalleryDetail != null) {
                bindViewSecond()
                setTransitionName()
                adjustViewVisibility(STATE_NORMAL, false)
                launchThumbnailAdScanIfNeeded(mGalleryDetail!!)
            } else if (mGalleryInfo != null) {
                bindViewFirst()
                setTransitionName()
                adjustViewVisibility(STATE_REFRESH_HEADER, false)
            } else {
                adjustViewVisibility(STATE_REFRESH, false)
            }
        } else {
            mTip!!.setText(R.string.error_cannot_find_gallery)
            adjustViewVisibility(STATE_FAILED, false)
        }
        if (mUseLargeTwoPaneLayout && childFragmentManager.findFragmentById(R.id.right_overlay_container) != null) {
            mRightOverlayContainer?.visibility = View.VISIBLE
        }
        updateRightStatusBarBg()
        return view
    }

    override fun onDestroyView() {
        super.onDestroyView()
        endCircularReveal()
        mRightOverlayContainer?.removeCallbacks(mHideDetailOverlayRunnable)
        mDetailOverlayClosing = false
        EhDownloadManager.removeDownloadInfoListener(this)
        mTip = null
        mViewTransition = null
        mHeader = null
        mColorBg = null
        mThumb = null
        mTitle = null
        mUploader = null
        mCategory = null
        mBackAction = null
        mOtherActions = null
        mActionGroup = null
        mDownload = null
        mRead = null
        mBelowHeader = null
        mLeftDetailContent = null
        mLeftProgress = null
        mLeftViewTransition = null
        mInfo = null
        mLanguage = null
        mPages = null
        mSize = null
        mPosted = null
        mFavoredTimes = null
        mActions = null
        mNewerVersion = null
        mRatingText = null
        mRating = null
        mHeartGroup = null
        mHeart = null
        mHeartOutline = null
        mTorrent = null
        mArchive = null
        mShare = null
        mRate = null
        mSimilar = null
        mTags = null
        mNoTags = null
        mComments = null
        mCommentsText = null
        mPreviews = null
        mGridLayout = null
        mPreviewText = null
        mProgress = null
        mViewTransition2 = null
        mPopupMenu = null
        mUseLargeTwoPaneLayout = false
        mRightScrollView = null
        mRightOverlayContainer = null
        mRightStatusBarBg = null
    }

    private fun finishDetailScene() {
        mRightOverlayContainer?.removeCallbacks(mHideDetailOverlayRunnable)
        finish(backTransition())
    }

    private fun showDetailOverlay(fragment: Fragment, tag: String) {
        val container = mRightOverlayContainer ?: return
        mDetailOverlayClosing = false
        container.removeCallbacks(mHideDetailOverlayRunnable)
        container.translationX = 0f
        container.alpha = 1f
        container.visibility = View.VISIBLE
        updateRightStatusBarBg()
        childFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .setCustomAnimations(
                R.anim.scene_open_enter_horizontal,
                R.anim.scene_open_exit,
                0,
                0,
            )
            .replace(R.id.right_overlay_container, fragment, tag)
            .commitAllowingStateLoss()
        updateBackHandling()
    }

    override fun closeDetailOverlay() {
        val container = mRightOverlayContainer ?: return
        if (mDetailOverlayClosing) return
        mDetailOverlayClosing = true
        childFragmentManager.findFragmentById(R.id.right_overlay_container)?.let {
            childFragmentManager.beginTransaction()
                .setReorderingAllowed(true)
                .setCustomAnimations(
                    0,
                    R.anim.scene_close_exit_horizontal,
                    0,
                    0,
                )
                .remove(it)
                .commitAllowingStateLoss()
        }
        container.removeCallbacks(mHideDetailOverlayRunnable)
        container.postDelayed(mHideDetailOverlayRunnable, DETAIL_OVERLAY_CLOSE_DURATION)
        updateBackHandling()
    }

    private fun closeDetailOverlayImmediate() {
        val container = mRightOverlayContainer ?: return
        if (mDetailOverlayClosing) return
        container.removeCallbacks(mHideDetailOverlayRunnable)
        mDetailOverlayClosing = false
        childFragmentManager.findFragmentById(R.id.right_overlay_container)?.let {
            val tx = childFragmentManager.beginTransaction()
                .setReorderingAllowed(true)
                .remove(it)
            if (childFragmentManager.isStateSaved) {
                tx.commitAllowingStateLoss()
            } else {
                tx.commitNowAllowingStateLoss()
            }
        }
        container.translationX = 0f
        container.alpha = 1f
        container.visibility = View.GONE
        updateRightStatusBarBg()
        updateBackHandling()
    }

    override fun onDetailOverlayCommentsUpdated(comments: GalleryCommentList?) {
        if (mGalleryDetail == null || comments == null) {
            return
        }
        mGalleryDetail!!.comments = comments
        bindComments(comments.comments)
    }

    private fun prepareData(): Boolean {
        if (mGalleryDetail != null) {
            if (ensureGalleryDetailTransientState()) {
                return true
            }
            mGalleryDetail = null
        }
        val gid = gid
        if (gid == -1L) {
            return false
        }
        // Get from cache
        mGalleryDetail = galleryDetailCache[gid]
        if (mGalleryDetail != null) {
            if (ensureGalleryDetailTransientState()) {
                return true
            }
            mGalleryDetail = null
        }
        return request()
    }

    private fun ensureGalleryDetailTransientState(): Boolean {
        val galleryDetail = mGalleryDetail ?: return false
        if (mBasicInfoOnly || galleryDetail.previewSet != null) {
            return true
        }
        val cachedDetail = galleryDetailCache[galleryDetail.gid] ?: return false
        if (cachedDetail.previewSet == null) {
            return false
        }
        mGalleryDetail = cachedDetail
        return true
    }

    private suspend fun syncPreviewAdBlockState() {
        if (mBasicInfoOnly) return
        val gd = mGalleryDetail ?: return
        val grid = mGridLayout ?: return
        if (grid.childCount == 0) return
        val blockedPages = withIOContext { AdPageStateStore.loadEffectiveBlockedPages(gd.gid) }
        val currentGd = mGalleryDetail ?: return
        val currentGrid = mGridLayout ?: return
        val currentPreviewSet = currentGd.previewSet ?: return
        if (currentGd.gid != gd.gid) return
        mBoundBlockedPages = blockedPages
        for (i in 0 until minOf(currentGrid.childCount, currentPreviewSet.size())) {
            val child = currentGrid.getChildAt(i)
            val img = child.findViewById<LoadImageView>(R.id.image) ?: continue
            val pos = currentPreviewSet.getPosition(i)
            val shouldBlock = pos in blockedPages
            if (shouldBlock && !img.isAdBlocked) {
                img.loadAdBlocked()
            } else if (!shouldBlock && img.isAdBlocked) {
                currentPreviewSet.load(img, currentGd.gid, i)
            }
        }
    }

    private fun launchThumbnailAdScanIfNeeded(gd: GalleryDetail) {
        val ctx = context ?: return
        val token = gd.token
        if (Settings.stripExtraneousAds && gd.hasAds && gd.pages > 0 && !token.isNullOrEmpty()) {
            mAdScanLaunchedForGid = gd.gid
            val ppp = gd.previewSet?.size()?.takeIf { it > 0 } ?: if (gd.previewPages > 0) gd.pages / gd.previewPages else 40
            ThumbnailAdScanner.launchScan(
                ctx,
                gd.gid,
                token,
                gd.pages,
                ppp,
            )
        }
    }

    private fun refreshPreviewSectionFromCache(force: Boolean = false) {
        if (mBasicInfoOnly) {
            return
        }
        if (!force) {
            val galleryDetail = mGalleryDetail ?: return
            if (galleryDetail.previewSet != null) {
                // Ad-block results that landed while this scene was stopped are
                // never replayed (adBlockEvents is a replay-0 SharedFlow), so
                // rebind on UI thread only when the persisted blocked set differs.
                val targetGid = galleryDetail.gid
                viewLifecycleOwner.lifecycleScope.launchIO {
                    val loaded = AdPageStateStore.loadEffectiveBlockedPages(targetGid)
                    withUIContext {
                        if (!isAdded || mGalleryDetail?.gid != targetGid) {
                            return@withUIContext
                        }
                        if (loaded == mBoundBlockedPages) {
                            return@withUIContext
                        }
                        val cachedDetail = galleryDetailCache[gid] ?: mGalleryDetail ?: return@withUIContext
                        if (cachedDetail.previewSet == null) {
                            return@withUIContext
                        }
                        mGalleryDetail = cachedDetail
                        mPreviews?.visibility = View.VISIBLE
                        bindPreviews(cachedDetail, loaded)
                    }
                }
                return
            }
        }
        val cachedDetail = galleryDetailCache[gid] ?: mGalleryDetail ?: return
        if (cachedDetail.previewSet == null) {
            return
        }
        val targetGid = cachedDetail.gid
        mGalleryDetail = cachedDetail
        mPreviews?.visibility = View.VISIBLE
        viewLifecycleOwner.lifecycleScope.launchIO {
            val loaded = AdPageStateStore.loadEffectiveBlockedPages(targetGid)
            withUIContext {
                if (!isAdded || mGalleryDetail?.gid != targetGid) {
                    return@withUIContext
                }
                bindPreviews(cachedDetail, loaded)
            }
        }
    }

    private fun request(): Boolean {
        val context = context
        val activity = mainActivity
        val url = galleryDetailUrl
        if (null == context || null == activity || null == url) {
            return false
        }
        val callback: EhClient.Callback<*> = GetGalleryDetailListener(context)
        val request = EhRequest()
            .setMethod(EhClient.METHOD_GET_GALLERY_DETAIL)
            .setArgs(url)
            .setCallback(callback)
        request.enqueue(this)
        return true
    }

    private fun setActionDrawable(text: TextView?, @DrawableRes resId: Int) {
        text ?: return
        val drawable = AppCompatResources.getDrawable(text.context, resId) ?: return
        drawable.setBounds(0, 0, drawable.intrinsicWidth, drawable.intrinsicHeight)
        text.setCompoundDrawables(null, drawable, null, null)
    }

    private fun ensureActionDrawable() {
        setActionDrawable(mHeart, R.drawable.v_heart_primary_x48)
        setActionDrawable(mHeartOutline, R.drawable.v_heart_outline_primary_x48)
        setActionDrawable(mTorrent, R.drawable.v_utorrent_primary_x48)
        setActionDrawable(mArchive, R.drawable.v_archive_primary_x48)
        setActionDrawable(mShare, R.drawable.v_share_primary_x48)
        setActionDrawable(mSimilar, R.drawable.v_similar_primary_x48)
    }

    private fun createCircularReveal(): Boolean {
        val context = context
        if (null == context || null == mColorBg) {
            return false
        }
        val w = mColorBg!!.width
        val h = mColorBg!!.height
        return if (mColorBg!!.isAttachedToWindow && w != 0 && h != 0) {
            val resources = context.resources
            val keylineMargin = resources.getDimensionPixelSize(R.dimen.keyline_margin)
            val thumbWidth = resources.getDimensionPixelSize(R.dimen.gallery_detail_thumb_width)
            val thumbHeight = resources.getDimensionPixelSize(R.dimen.gallery_detail_thumb_height)
            val x = thumbWidth / 2 + keylineMargin
            val y = thumbHeight / 2 + keylineMargin
            val radiusX = max(abs(x), abs(w - x)).toDouble()
            val radiusY = max(abs(y), abs(h - y)).toDouble()
            val radius = hypot(radiusX, radiusY).toFloat()
            val animator = ViewAnimationUtils.createCircularReveal(mColorBg!!, x, y, 0f, radius)
                .setDuration(AnimationConstants.CIRCULAR_REVEAL_DURATION)
            mCircularRevealAnimator = animator
            animator.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (mCircularRevealAnimator === animation) {
                        mCircularRevealAnimator = null
                    }
                }
            })
            animator.start()
            true
        } else {
            false
        }
    }

    private fun endCircularReveal() {
        val animator = mCircularRevealAnimator ?: return
        mCircularRevealAnimator = null
        animator.end()
    }

    override fun onBackPreviewStarted() {
        endCircularReveal()
    }

    @Suppress("KotlinConstantConditions", "SimplifyBooleanWithConstants")
    private fun adjustViewVisibility(state: Int, animation: Boolean) {
        if (state == mState || mViewTransition == null || mViewTransition2 == null) {
            return
        }
        val oldState = mState
        mState = state
        val doAnimation = !TRANSITION_ANIMATION_DISABLED && animation
        updateRightStatusBarBg(state)
        when (state) {
            STATE_NORMAL -> {
                setLightStatusBar(false)
                // Show mMainView
                mViewTransition!!.showView(0, doAnimation)
                // Show mBelowHeader
                mViewTransition2!!.showView(0, doAnimation)
                mLeftViewTransition?.showView(0, doAnimation)
            }

            STATE_REFRESH -> {
                setLightStatusBar(true)
                // Show mProgressView
                mViewTransition!!.showView(1, doAnimation)
                mLeftViewTransition?.showView(1, doAnimation)
            }

            STATE_REFRESH_HEADER -> {
                setLightStatusBar(false)
                // Show mMainView
                mViewTransition!!.showView(0, doAnimation)
                // Show mProgress
                mViewTransition2!!.showView(1, doAnimation)
                mLeftViewTransition?.showView(1, doAnimation)
            }

            STATE_INIT, STATE_FAILED -> {
                setLightStatusBar(true)
                // Show mFailedView
                mViewTransition!!.showView(2, doAnimation)
                mLeftViewTransition?.showView(0, false)
            }
        }
        if ((oldState == STATE_INIT || oldState == STATE_FAILED || oldState == STATE_REFRESH) &&
            (state == STATE_NORMAL || state == STATE_REFRESH_HEADER) &&
            theme.resolveBoolean(androidx.appcompat.R.attr.isLightTheme, false)
        ) {
            if (!createCircularReveal()) {
                SimpleHandler.getInstance().post(this::createCircularReveal)
            }
        }
    }

    private fun bindViewFirst() {
        if (mGalleryDetail != null || mThumb == null || mTitle == null || mUploader == null || mCategory == null) {
            return
        }
        if (ACTION_GALLERY_INFO == mAction && mGalleryInfo != null) {
            val gi: GalleryInfo = mGalleryInfo!!
            val thumbRequest = encodeMagicRequest(gi)
            if (thumbRequest.isNotEmpty()) {
                mThumb!!.load(getThumbKey(gi.gid), thumbRequest, crossfade = false, hardware = false)
            } else {
                mThumb!!.load(R.drawable.image_failed)
            }
            mTitle!!.text = EhUtils.getSuitableTitle(gi)
            mUploader!!.text = gi.uploader
            mUploader!!.alpha = if (gi.disowned) .5f else 1f
            mCategory!!.text = EhUtils.getCategory(gi.category)
            mCategory!!.setTextColor(EhUtils.getCategoryColor(gi.category))
            updateDownloadText()
        }
    }

    private fun updateFavoriteDrawable() {
        val gd = mGalleryDetail ?: return
        if (mHeart == null || mHeartOutline == null) {
            return
        }
        if (gd.isFavorited || LocalFavoritesStore.contains(gd.gid)) {
            mHeart!!.visibility = View.VISIBLE
            if (gd.favoriteName == null) {
                mHeart!!.setText(R.string.local_favorites)
            } else {
                mHeart!!.text = gd.favoriteName
            }
            mHeartOutline!!.visibility = View.GONE
        } else {
            mHeart!!.visibility = View.GONE
            mHeartOutline!!.visibility = View.VISIBLE
        }
    }

    private fun bindViewSecond() {
        val gd = mGalleryDetail ?: return
        val basicInfoOnly = mBasicInfoOnly
        if (mPage != 0) {
            Snackbar.make(
                requireActivity().findViewById(R.id.snackbar),
                getString(R.string.read_from, mPage + 1),
                Snackbar.LENGTH_LONG,
            )
                .setAction(R.string.read) {
                    startActivity(buildReaderIntent(requireContext(), mGalleryDetail!!, mPage))
                }
                .show()
        }
        if (mThumb == null || mTitle == null || mUploader == null || mCategory == null || mLanguage == null || mPages == null || mSize == null || mPosted == null || mFavoredTimes == null || mRatingText == null || mRating == null || mTorrent == null || mNewerVersion == null) {
            return
        }
        updateActionGroupVisibility()
        mActions?.visibility = if (basicInfoOnly) View.GONE else View.VISIBLE
        mComments?.visibility = if (basicInfoOnly || !Settings.showComments) View.GONE else View.VISIBLE
        mPreviews?.visibility = if (basicInfoOnly) View.GONE else View.VISIBLE
        val resources = resources
        val thumbRequest = encodeMagicRequest(gd)
        if (thumbRequest.isNotEmpty()) {
            mThumb!!.load(getThumbKey(gd.gid), thumbRequest, false, hardware = false)
        } else {
            mThumb!!.load(R.drawable.image_failed)
        }
        mTitle!!.text = EhUtils.getSuitableTitle(gd)
        mUploader!!.text = gd.uploader
        mUploader!!.alpha = if (gd.disowned) .5f else 1f
        mCategory!!.text = EhUtils.getCategory(gd.category)
        mCategory!!.setTextColor(EhUtils.getCategoryColor(gd.category))
        updateDownloadText()
        mLanguage!!.text = gd.language
        mPages!!.text = resources.getQuantityString(
            R.plurals.page_count,
            gd.pages,
            gd.pages,
        )
        mSize!!.text = gd.size
        mPosted!!.text = gd.posted
        mFavoredTimes!!.text = resources.getString(R.string.favored_times, gd.favoriteCount)
        if (gd.newerVersions.isNotEmpty()) {
            mNewerVersion!!.visibility = View.VISIBLE
        }
        mRatingText!!.text = getAllRatingText(gd.rating, gd.ratingCount)
        mRating!!.rating = gd.rating
        updateFavoriteDrawable()
        mTorrent!!.text = resources.getString(R.string.torrent_count, gd.torrentCount)
        bindTags(gd.tags)
        if (!basicInfoOnly) {
            bindComments(gd.comments!!.comments)
            bindPreviews(gd)
        }
    }

    private fun bindTags(tagGroups: Array<GalleryTagGroup>?) {
        val context = context
        if (null == context || null == mTags || null == mNoTags) {
            return
        }
        mTags!!.removeViews(1, mTags!!.childCount - 1)
        if (tagGroups.isNullOrEmpty()) {
            mNoTags!!.visibility = View.VISIBLE
            return
        } else {
            mNoTags!!.visibility = View.GONE
        }
        val ehTags =
            if (Settings.showTagTranslations && isTranslatable(context)) EhTagDatabase else null
        val colorTag = theme.resolveColor(R.attr.tagBackgroundColor)
        val colorName = theme.resolveColor(R.attr.tagGroupBackgroundColor)
        val memberId = currentMemberId()
        val site = Settings.gallerySite
        val highlightMyTags = Settings.highlightMyTags
        mLastHighlightMyTags = highlightMyTags
        mMyTagsCacheVersion = MyTagsCache.version
        if (highlightMyTags && mGalleryDetail != null && mGalleryDetail!!.apiUid >= 0) {
            prefetchMyTagsIfNeeded(memberId, site)
        }
        for (tgs in tagGroups) {
            val ll = layoutInflater.inflate(R.layout.gallery_tag_group, mTags, false) as LinearLayout
            ll.orientation = LinearLayout.HORIZONTAL
            mTags!!.addView(ll)
            var readableTagName: String? = null
            if (ehTags != null && ehTags.isInitialized()) {
                readableTagName = ehTags.getTranslation(tag = tgs.groupName)
            }
            val tgName = layoutInflater.inflate(R.layout.item_gallery_tag, ll, false) as TextView
            ll.addView(tgName)
            tgName.text = readableTagName ?: tgs.groupName
            tgName.backgroundTintList = ColorStateList.valueOf(colorName)
            val prefix = namespaceToPrefix(tgs.groupName!!)
            tgName.setOnLongClickListener {
                val tagGroupString = tgs.joinToString(", ") { t ->
                    val filteredTag = t.replaceFirst(Regex("^(_+[WLUD])*"), "")
                    "${tgs.groupName}:$filteredTag"
                }
                requireActivity().addTextToClipboard(tagGroupString, false)
                true
            }
            val awl = AutoWrapLayout(context)
            ll.addView(
                awl,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            for (tg in tgs) {
                val tag = layoutInflater.inflate(R.layout.item_gallery_tag, awl, false) as TextView
                awl.addView(tag)
                var tagStr = tg
                var status: String? = null
                while (tagStr.startsWith("_")) {
                    when (tagStr.substring(1, 2)) {
                        "W" -> tag.alpha = 0.5f
                        "L" -> tag.alpha = 0.8f
                        "U" -> status = TAG_STATUS_UP
                        "D" -> status = TAG_STATUS_DN
                    }
                    tagStr = tagStr.substring(2)
                }
                var readableTag: String? = null
                if (ehTags != null && ehTags.isInitialized()) {
                    readableTag = ehTags.getTranslation(prefix, tagStr)
                }
                var tagText = readableTag ?: tagStr
                if (status != null) {
                    tagText += status
                } else if (tag.typeface.isItalic) {
                    tagText += " "
                }
                val rawTag = tgs.groupName + ":" + tagStr
                val cachedMatch = if (highlightMyTags) MyTagsCache.findTag(memberId, site, rawTag) else null
                val customColorInt = cachedMatch?.effectiveColor
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { runCatching { Color.parseColor(it) }.getOrNull() }
                tag.text = tagText
                if (customColorInt != null) {
                    tag.backgroundTintList = ColorStateList.valueOf(customColorInt)
                    val contrast = ColorUtils.calculateContrast(Color.WHITE, customColorInt)
                    tag.setTextColor(if (contrast >= 4.5) Color.WHITE else Color.parseColor("#121212"))
                } else {
                    tag.backgroundTintList = ColorStateList.valueOf(colorTag)
                }
                tag.setTag(R.id.tag, rawTag)
                tag.setOnClickListener(this)
                tag.setOnLongClickListener(this)
            }
        }
    }

    private fun bindComments(comments: Array<GalleryComment>?) {
        val context = context
        val inflater = layoutInflater
        if (null == context || null == mComments || null == mCommentsText) {
            return
        }
        mComments!!.removeViews(0, mComments!!.childCount - 1)
        val maxShowCount = 2
        if (comments.isNullOrEmpty()) {
            mCommentsText!!.setText(R.string.no_comments)
            return
        }
        val length = maxShowCount.coerceAtMost(comments.size)
        if (comments.size <= maxShowCount) {
            mCommentsText!!.setText(R.string.no_more_comments)
        } else {
            mCommentsText!!.setText(R.string.more_comment)
        }
        for (i in 0 until length) {
            val comment = comments[i]
            val v = inflater.inflate(R.layout.item_gallery_comment, mComments, false)
            mComments!!.addView(v, i)
            val user = v.findViewById<TextView>(R.id.user)
            user.text = comment.user
            user.setBackgroundColor(Color.TRANSPARENT)
            val time = v.findViewById<TextView>(R.id.time)
            time.text = ReadableTime.getTimeAgo(comment.time)
            val c = v.findViewById<ObservedTextView>(R.id.comment)
            c.maxLines = 5
            c.text = loadHtml(comment.comment, c)
            v.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    @SuppressLint("SetTextI18n")
    private fun getTargetPreviewCount(): Int {
        val previewNum = Settings.previewNum
        if (!mUseLargeTwoPaneLayout) {
            return previewNum
        }
        val rootView = view ?: mRightScrollView
        val totalWidth = if (rootView != null) getLargeDetailAvailableWidth(rootView) else 0
        val leftWidth = if (rootView != null) getLargeDetailLeftWidth(rootView) else 0
        val rightWidth = (totalWidth - leftWidth).coerceAtLeast(0)
        val columnSize = Settings.previewSize
        val spanCount = if (rightWidth > 0 && columnSize > 0) {
            SimpleGridAutoSpanLayout.getSpanCountForSuitableSize(rightWidth, columnSize)
        } else {
            3
        }
        val targetRows = 3
        val minPreviews = max(previewNum, spanCount * targetRows)
        val remainder = minPreviews % spanCount
        return if (remainder == 0) minPreviews else minPreviews + (spanCount - remainder)
    }

    private fun bindPreviews(gd: GalleryDetail, preloadedBlockedPages: Set<Int>? = null) {
        val inflater = layoutInflater
        val resources = resourcesOrNull
        if (null == resources || null == mGridLayout || null == mPreviewText) {
            return
        }
        val gridLayout = mGridLayout!!
        val previewSet = gd.previewSet
        val previewCount = getTargetPreviewCount()
        if (gd.previewPages <= 0 || previewSet == null || previewSet.size() == 0) {
            gridLayout.removeAllViews()
            if (EhDownloadManager.containDownloadInfo(gd.gid)) {
                mPreviewText!!.setText(R.string.no_previews)
                viewLifecycleOwner.lifecycleScope.launch {
                    val local = LocalGalleryPreviews.loadPage(gd.gid, page = 0, pageSize = previewCount) ?: return@launch
                    if (mGalleryDetail?.gid != gd.gid) return@launch
                    gd.previewSet = local.toPreviewSet()
                    gd.previewPages = local.totalPages
                    if (gd.pages <= 0) gd.pages = local.totalCount
                    mPreviews?.visibility = View.VISIBLE
                    bindPreviews(gd)
                }
            } else {
                mPreviewText!!.setText(R.string.no_previews)
            }
            return
        } else if (gd.previewPages == 1 && previewSet.size() <= previewCount) {
            mPreviewText!!.setText(R.string.no_more_previews)
        } else {
            mPreviewText!!.setText(R.string.more_previews)
        }
        gridLayout.setColumnSize(Settings.previewSize)
        gridLayout.setStrategy(SimpleGridAutoSpanLayout.STRATEGY_SUITABLE_SIZE)
        val previousBlockedPages = mBoundBlockedPages
        val blockedPages = preloadedBlockedPages ?: previousBlockedPages
        mBoundBlockedPages = blockedPages
        if (preloadedBlockedPages == null) {
            val targetGid = gd.gid
            viewLifecycleOwner.lifecycleScope.launchIO {
                val loaded = AdPageStateStore.loadEffectiveBlockedPages(targetGid)
                withUIContext {
                    val currentDetail = mGalleryDetail
                    val currentPreviewSet = currentDetail?.previewSet
                    if (!isAdded || currentDetail == null || currentPreviewSet == null ||
                        currentDetail.gid != targetGid || loaded == mBoundBlockedPages
                    ) {
                        return@withUIContext
                    }
                    if (currentPreviewSet !== previewSet) {
                        bindPreviews(currentDetail, loaded)
                    } else {
                        updatePreviewBlockedStates(currentDetail, currentPreviewSet, loaded)
                    }
                }
            }
        }
        val size = previewCount.coerceAtMost(previewSet.size())
        if (gridLayout.childCount > size) {
            gridLayout.removeViews(size, gridLayout.childCount - size)
        }
        for (i in 0 until size) {
            val view = if (i < gridLayout.childCount) {
                gridLayout.getChildAt(i)
            } else {
                inflater.inflate(R.layout.item_gallery_preview, gridLayout, false).also {
                    gridLayout.addView(it)
                }
            }
            val image = view.findViewById<LoadImageView>(R.id.image)
            image.setTag(R.id.index, i)
            image.setOnClickListener(this)
            image.setOnLongClickListener {
                showPreviewMenu(gd, previewSet, i, image)
                true
            }
            val text = view.findViewById<TextView>(R.id.text)
            val page = previewSet.getPosition(i)
            text.text = (page + 1).toString()
            if (page in blockedPages) {
                image.loadAdBlocked()
            } else {
                previewSet.load(image, gd.gid, i)
            }
        }
    }

    private fun updatePreviewBlockedStates(
        gd: GalleryDetail,
        previewSet: PreviewSet,
        newBlockedPages: Set<Int>,
    ) {
        val gridLayout = mGridLayout ?: return
        val oldBlockedPages = mBoundBlockedPages
        mBoundBlockedPages = newBlockedPages
        val count = gridLayout.childCount.coerceAtMost(previewSet.size())
        for (i in 0 until count) {
            val page = previewSet.getPosition(i)
            val wasBlocked = page in oldBlockedPages
            val isBlocked = page in newBlockedPages
            if (wasBlocked == isBlocked) continue
            val image = gridLayout.getChildAt(i).findViewById<LoadImageView>(R.id.image) ?: continue
            if (isBlocked) {
                image.loadAdBlocked()
            } else {
                previewSet.load(image, gd.gid, i)
            }
        }
    }

    private fun showPreviewMenu(
        gd: GalleryDetail,
        previewSet: PreviewSet,
        index: Int,
        image: LoadImageView,
    ) {
        val ctx = context ?: return
        val page = previewSet.getPosition(index)
        val extraActions = buildPreviewAdActions(
            context = ctx,
            scope = viewLifecycleOwner.lifecycleScope,
            gid = gd.gid,
            token = gd.token,
            totalPages = gd.pages,
            hasAds = gd.hasAds,
            pageIndex = page,
            image = image,
            anchorView = view,
            onAdStateChanged = {
                viewLifecycleOwner.lifecycleScope.launch { syncPreviewAdBlockState() }
            },
        )
        showPreviewThumbnailMenu(
            context = ctx,
            pageIndex = page,
            pageUrl = previewSet.getPageUrlAt(index),
            onReload = {
                if (page !in mBoundBlockedPages) {
                    previewSet.load(image, gd.gid, index)
                }
            },
            extraActions = extraActions,
        )
    }

    private fun getLargeDetailLeftWidth(root: View): Int {
        val percent = mDetailLeftWidthPreview ?: (Settings.layoutDetailLeftWidth + SidebarWidthUtils.DETAIL_MIN_PERCENT)
        val baseWidth = getLargeDetailAvailableWidth(root)
        val minLeftWidthPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 280f, root.resources.displayMetrics).toInt()
        val minRightWidthPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 300f, root.resources.displayMetrics).toInt()
        val dividerWidth = root.findViewById<View>(R.id.detail_resize_handle)?.layoutParams?.width ?: 0
        return SidebarWidthUtils.paneWidth(baseWidth, percent, minLeftWidthPx, minRightWidthPx, dividerWidth)
    }

    private fun getLargeDetailAvailableWidth(root: View): Int {
        val mainWidth = root.findViewById<View>(R.id.main)?.width ?: 0
        if (mainWidth > 0) {
            return mainWidth
        }
        val rootWidth = root.width
        if (rootWidth > 0) {
            return rootWidth
        }
        val windowWidth = activity?.window?.decorView?.width ?: 0
        if (windowWidth > 0) {
            return windowWidth
        }
        val configWidthDp = resources.configuration.screenWidthDp
        if (configWidthDp > 0) {
            return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                configWidthDp.toFloat(),
                resources.displayMetrics,
            ).toInt()
        }
        return resources.displayMetrics.widthPixels
    }

    private fun applyLargeDetailLeftWidth(root: View) {
        val leftPanel = root.findViewById<View>(R.id.left_panel) ?: return
        leftPanel.layoutParams = leftPanel.layoutParams.apply {
            width = getLargeDetailLeftWidth(root)
        }
    }

    private fun getAllRatingText(rating: Float, ratingCount: Int): String = getString(
        R.string.rating_text,
        getString(getRatingText(rating)),
        rating,
        ratingCount,
    )

    private fun setTransitionName() {
        val gid = gid
        if (gid != -1L &&
            mThumb != null &&
            mTitle != null &&
            mUploader != null &&
            mCategory != null
        ) {
            ViewCompat.setTransitionName(mThumb!!, TransitionNameFactory.getThumbTransitionName(gid))
            ViewCompat.setTransitionName(mTitle!!, TransitionNameFactory.getTitleTransitionName(gid))
            ViewCompat.setTransitionName(mUploader!!, TransitionNameFactory.getUploaderTransitionName(gid))
            ViewCompat.setTransitionName(mCategory!!, TransitionNameFactory.getCategoryTransitionName(gid))
        }
    }

    private fun showSimilarGalleryList() {
        val gd = mGalleryDetail ?: return
        val keyword = EhUtils.extractTitle(gd.title)
        if (null != keyword) {
            val lub = ListUrlBuilder()
            lub.mode = ListUrlBuilder.MODE_NORMAL
            lub.keyword = "\"" + keyword + "\""
            GalleryListScene.startScene(this, lub)
            return
        }
        val artist = getArtist(gd.tags)
        if (null != artist) {
            val lub = ListUrlBuilder()
            lub.mode = ListUrlBuilder.MODE_TAG
            lub.keyword = "artist:$artist"
            GalleryListScene.startScene(this, lub)
            return
        }
        if (null != gd.uploader) {
            val lub = ListUrlBuilder()
            lub.mode = ListUrlBuilder.MODE_UPLOADER
            lub.keyword = gd.uploader
            GalleryListScene.startScene(this, lub)
        }
    }

    override fun onClick(v: View) {
        val context = context
        val activity = mainActivity
        if (null == context || null == activity) {
            return
        }
        if (v == mTip && request()) {
            adjustViewVisibility(STATE_REFRESH, true)
        }
        val galleryDetail = mGalleryDetail ?: return
        when (v) {
            mBackAction -> {
                if (isDetailOverlayVisible) {
                    finishDetailScene()
                } else {
                    navigateBack()
                }
            }

            mOtherActions -> {
                ensurePopMenu()
                val detail = mGalleryDetail
                val isFavorited = detail != null && (detail.isFavorited || LocalFavoritesStore.contains(detail.gid))
                mPopupMenu?.menu?.findItem(R.id.action_edit_favorite_note)?.isVisible = isFavorited
                mPopupMenu?.menu?.findItem(R.id.action_ad_scan_diagnostics)?.isVisible = Settings.developerMode
                mPopupMenu?.show()
            }

            mUploader -> {
                if (uploader.isNullOrEmpty() || disowned) {
                    return
                }
                val lub = ListUrlBuilder()
                lub.mode = ListUrlBuilder.MODE_UPLOADER
                lub.keyword = uploader
                GalleryListScene.startScene(this, lub)
            }

            mCategory -> {
                val category = category
                if (category == EhUtils.NONE || category == EhUtils.PRIVATE || category == EhUtils.UNKNOWN) {
                    return
                }
                val lub = ListUrlBuilder()
                lub.category = category
                GalleryListScene.startScene(this, lub)
            }

            mDownload -> {
                val downloadState = EhDownloadManager.getDownloadState(galleryDetail.gid)
                when (downloadState) {
                    DownloadInfo.STATE_INVALID -> {
                        if (mBasicInfoOnly) {
                            showTip(R.string.error_cannot_find_gallery, LENGTH_SHORT)
                            return
                        }
                        // CommonOperations Actions
                        CommonOperations.startDownload(activity, galleryDetail, false)
                    }

                    DownloadInfo.STATE_FINISH if galleryDetail.newerVersions.isNotEmpty() -> {
                        showGalleryUpgradeDialog(galleryDetail)
                    }

                    else -> {
                        val builder = CheckBoxDialogBuilder(
                            context,
                            getString(R.string.download_remove_dialog_message, galleryDetail.title),
                            getString(R.string.download_remove_dialog_check_text),
                            false,
                        )
                        val helper = DeleteDialogHelper(galleryDetail, builder)
                        val dialog = builder.setTitle(R.string.download_remove_dialog_title)
                            .setPositiveButton(R.string.ui_remove_downloads, helper)
                            .setNegativeButton(android.R.string.cancel, null)
                            .show()
                        builder.setOnCheckedChangeListener { _, checked ->
                            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setText(
                                if (checked) R.string.ui_delete_download_images else R.string.ui_remove_downloads,
                            )
                        }
                    }
                }
            }

            mRead -> {
                startActivity(buildReaderIntent(activity, galleryDetail))
            }

            mNewerVersion -> {
                val titles = ArrayList<CharSequence>()
                for (newerVersion in galleryDetail.newerVersions) {
                    titles.add(
                        getString(
                            R.string.newer_version_title,
                            newerVersion.title,
                            newerVersion.posted,
                        ),
                    )
                }
                AlertDialog.Builder(requireContext())
                    .setItems(titles.toTypedArray()) { _: DialogInterface?, which: Int ->
                        val newerVersion = galleryDetail.newerVersions[which]
                        val args = Bundle()
                        args.putString(KEY_ACTION, ACTION_GID_TOKEN)
                        args.putLong(KEY_GID, newerVersion.gid)
                        args.putString(KEY_TOKEN, newerVersion.token)
                        startScene(Announcer(GalleryDetailScene::class.java).setArgs(args))
                    }
                    .show()
            }

            mInfo -> {
                val args = Bundle()
                galleryDetailCache.put(galleryDetail.gid, galleryDetail)
                args.putLong(GalleryInfoScene.KEY_GID, galleryDetail.gid)
                if (mUseLargeTwoPaneLayout) {
                    showDetailOverlay(GalleryInfoScene().apply { arguments = args }, "detail_overlay_info")
                } else {
                    startScene(Announcer(GalleryInfoScene::class.java).setArgs(args))
                }
            }

            mHeartGroup -> {
                // CommonOperations Actions
                if (!mModifyingFavorites) {
                    mModifyingFavorites = true
                    val isLocalFavorites = LocalFavoritesStore.contains(galleryDetail.gid)
                    val isOnlineFavorites = galleryDetail.isFavorited
                    if (isLocalFavorites || isOnlineFavorites) {
                        CommonOperations.removeFromFavorites(
                            activity,
                            galleryDetail,
                            ModifyFavoritesListener(context, true),
                            isLocalFavorites && !isOnlineFavorites,
                        )
                    } else {
                        CommonOperations.addToFavorites(
                            activity,
                            galleryDetail,
                            ModifyFavoritesListener(context, false),
                            false,
                        )
                    }
                }
            }

            mShare -> {
                galleryDetailUrl?.let {
                    AppHelper.share(activity, it)
                }
            }

            mTorrent -> {
                if (!isAtLeastQ &&
                    ContextCompat.checkSelfPermission(
                        activity,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    requestStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else {
                    val helper = TorrentListDialogHelper()
                    val dialog = AlertDialog.Builder(context)
                        .setTitle(R.string.torrents)
                        .setView(R.layout.dialog_torrent_list)
                        .setOnDismissListener(helper)
                        .show()
                    helper.setDialog(dialog, galleryDetail.torrentUrl)
                }
            }

            mArchive -> {
                if (!isAtLeastQ &&
                    ContextCompat.checkSelfPermission(
                        activity,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    requestStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else {
                    if (galleryDetail.apiUid < 0) {
                        showTip(R.string.error_please_login_first, LENGTH_LONG)
                        return
                    }
                    val helper = ArchiveListDialogHelper()
                    val dialog = AlertDialog.Builder(context)
                        .setTitle(R.string.settings_download)
                        .setView(R.layout.dialog_archive_list)
                        .setOnDismissListener(helper)
                        .show()
                    helper.setDialog(dialog, galleryDetail.archiveUrl)
                }
            }

            mRate -> {
                if (galleryDetail.apiUid < 0) {
                    showTip(R.string.error_please_login_first, LENGTH_LONG)
                    return
                }
                val helper = RateDialogHelper()
                val dialog = AlertDialog.Builder(context)
                    .setTitle(R.string.rate)
                    .setView(R.layout.dialog_rate)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok, helper)
                    .show()
                helper.setDialog(dialog, galleryDetail.rating)
            }

            mSimilar -> {
                showSimilarGalleryList()
            }

            mComments -> {
                val args = Bundle()
                galleryDetailCache.put(galleryDetail.gid, galleryDetail)
                args.putLong(GalleryCommentsScene.KEY_GID, galleryDetail.gid)
                args.putString(GalleryCommentsScene.KEY_TOKEN, galleryDetail.token)
                if (mUseLargeTwoPaneLayout) {
                    showDetailOverlay(GalleryCommentsScene().apply { arguments = args }, "detail_overlay_comments")
                } else {
                    startScene(
                        Announcer(GalleryCommentsScene::class.java)
                            .setArgs(args)
                            .setRequestCode(this, REQUEST_CODE_COMMENT_GALLERY),
                    )
                }
            }

            mPreviews -> {
                val previewNum = Settings.previewNum
                var scrollTo = 0
                if (previewNum < (galleryDetail.previewSet?.size() ?: 0)) {
                    scrollTo = previewNum
                } else if (galleryDetail.previewPages > 1) {
                    scrollTo = -1
                }
                val args = Bundle()
                galleryDetailCache.put(galleryDetail.gid, galleryDetail)
                args.putLong(GalleryPreviewsScene.KEY_GID, galleryDetail.gid)
                args.putString(GalleryPreviewsScene.KEY_TOKEN, galleryDetail.token)
                args.putInt(GalleryPreviewsScene.KEY_SCROLL_TO, scrollTo)
                if (mUseLargeTwoPaneLayout) {
                    showDetailOverlay(GalleryPreviewsScene().apply { arguments = args }, "detail_overlay_previews")
                } else {
                    startScene(Announcer(GalleryPreviewsScene::class.java).setArgs(args))
                }
            }

            else -> {
                var o = v.getTag(R.id.tag)
                if (o is String) {
                    val lub = ListUrlBuilder()
                    lub.mode = ListUrlBuilder.MODE_TAG
                    lub.keyword = o
                    GalleryListScene.startScene(this, lub)
                    return
                }
                o = v.getTag(R.id.index)
                if (o is Int) {
                    startActivity(buildReaderIntent(context, galleryDetail, o))
                }
            }
        }
    }

    private fun buildReaderIntent(context: Context, galleryDetail: GalleryDetail, page: Int? = null): Intent = Intent(context, GalleryActivity::class.java).apply {
        action = GalleryActivity.ACTION_EH
        putExtra(GalleryActivity.KEY_GALLERY_INFO, galleryDetail.galleryInfo)
        page?.let { putExtra(GalleryActivity.KEY_PAGE, it) }
        buildInitialReaderPreviews(galleryDetail)?.takeIf { it.isNotEmpty() }?.let {
            putParcelableArrayListExtra(GalleryActivity.KEY_INITIAL_READER_PREVIEWS, it)
        }
    }

    private fun buildInitialReaderPreviews(galleryDetail: GalleryDetail): ArrayList<GalleryPreview>? {
        val previewSet = galleryDetail.previewSet ?: return null
        val list = ArrayList<GalleryPreview>(previewSet.size())
        for (i in 0 until previewSet.size()) {
            list.add(previewSet.getGalleryPreview(galleryDetail.gid, i))
        }
        return list
    }

    private fun showGalleryUpgradeDialog(gd: GalleryDetail) {
        val context = context
        val activity = mainActivity
        if (null == context || null == activity) {
            return
        }
        val titles = ArrayList<CharSequence>()
        gd.newerVersions.forEach {
            titles.add(getString(R.string.newer_version_title, it.title, it.posted))
        }
        AlertDialog.Builder(requireContext())
            .setItems(titles.toTypedArray()) { _: DialogInterface?, which: Int ->
                val newerVersion = gd.newerVersions[which]
                if (EhDownloadManager.containDownloadInfo(newerVersion.gid)) {
                    showTip(R.string.download_upgrade_existed, LENGTH_SHORT)
                } else {
                    val dialog = AlertDialog.Builder(context)
                        .setTitle(null)
                        .setView(R.layout.preference_dialog_task)
                        .setCancelable(false)
                        .show()
                    lifecycleScope.launchIO {
                        var success = false
                        try {
                            val url = EhUrl.getGalleryDetailUrl(
                                newerVersion.gid,
                                newerVersion.token,
                                0,
                                false,
                                GET_FULL_HASH,
                            )
                            val request = EhRequestBuilder(url, EhUrl.referer).build()
                            runCatching {
                                okHttpClient.newCall(request).executeAsync().use { response ->
                                    val body = response.body.string()
                                    val result = GalleryDetailParser.parse(body)
                                    val spiderInfo = SpiderInfo(
                                        result.gid,
                                        result.token,
                                        result.pages,
                                        upgradeFrom = gd.gid,
                                        hasAds = result.hasAds,
                                        isWebtoon = result.isWebtoon,
                                    )
                                    SpiderQueen.readPreviews(body, 0, spiderInfo)
                                    val dirName = FileUtils.sanitizeFilename("${result.gid}-${EhUtils.getSuitableTitle(result)}")
                                    SpiderDen.perSafeDownloadDir(result.gid, dirName)!!.run {
                                        createFile(SPIDER_INFO_FILENAME)!!.also {
                                            spiderInfo.saveToUniFile(it)
                                        }
                                    }
                                    // Start download
                                    val label = EhDownloadManager.getDownloadInfo(gd.gid)?.label
                                    val intent = Intent(activity, DownloadService::class.java)
                                    intent.action = DownloadService.ACTION_START
                                    intent.putExtra(DownloadService.KEY_LABEL, label)
                                    intent.putExtra(DownloadService.KEY_GALLERY_INFO, result)
                                    runCatching {
                                        ContextCompat.startForegroundService(activity, intent)
                                        success = true
                                    }.onFailure {
                                        if (isAtLeastS && it is ForegroundServiceStartNotAllowedException) {
                                            // App not in a valid state to start foreground service
                                            withUIContext {
                                                dialog.dismiss()
                                                AlertDialog.Builder(context)
                                                    .setMessage(R.string.download_upgrade_service_failed)
                                                    .setPositiveButton(android.R.string.ok) { _: DialogInterface?, _: Int ->
                                                        ContextCompat.startForegroundService(activity, intent)
                                                        success = true
                                                    }
                                                    .show()
                                            }
                                        } else {
                                            it.printStackTrace()
                                        }
                                    }
                                }
                            }.onFailure {
                                it.printStackTrace()
                            }
                            withUIContext {
                                if (dialog.isShowing) {
                                    dialog.dismiss()
                                }
                                if (success) {
                                    showTip(R.string.added_to_download_list, LENGTH_SHORT)
                                } else {
                                    showTip(R.string.download_state_failed, LENGTH_SHORT)
                                }
                            }
                            if (!success) {
                                SpiderDen.getGalleryDownloadDir(newerVersion.gid)?.takeIf { it.exists() }?.delete()
                                EhDownloadManager.removeDownloadDirname(newerVersion.gid)
                            }
                        } finally {
                            withContext(Dispatchers.Main.immediate + NonCancellable) {
                                if (dialog.isShowing) {
                                    dialog.dismiss()
                                }
                            }
                        }
                    }
                }
            }
            .show()
    }

    private fun showFilterUploaderDialog() {
        val context = context
        val uploader = uploader
        if (context == null || uploader == null) {
            return
        }
        AlertDialog.Builder(context)
            .setMessage(getString(R.string.filter_the_uploader, uploader))
            .setPositiveButton(android.R.string.ok) { _: DialogInterface?, _: Int ->
                val filter = Filter()
                filter.mode = EhFilter.MODE_UPLOADER
                filter.text = uploader
                EhFilter.addFilter(filter)
                showTip(R.string.filter_added, LENGTH_SHORT)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showFilterTagDialog(tag: String) {
        val context = context ?: return
        AlertDialog.Builder(context)
            .setMessage(getString(R.string.filter_the_tag, tag))
            .setPositiveButton(android.R.string.ok) { _: DialogInterface?, _: Int ->
                val filter = Filter()
                filter.mode = EhFilter.MODE_TAG
                filter.text = tag
                EhFilter.addFilter(filter)
                showTip(R.string.filter_added, LENGTH_SHORT)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showTagDialog(tv: TextView, tag: String) {
        val context = context ?: return
        val temp: String
        val index = tag.indexOf(':')
        temp = if (index >= 0) {
            tag.substring(index + 1)
        } else {
            tag
        }
        val menu: MutableList<String> = ArrayList()
        val menuId = IntList()
        val resources = context.resources
        menu.add(resources.getString(android.R.string.copy))
        menuId.add(R.id.copy)
        if (temp != tv.text.toString()) {
            menu.add(resources.getString(R.string.copy_trans))
            menuId.add(R.id.copy_trans)
        }
        menu.add(resources.getString(R.string.show_definition))
        menuId.add(R.id.show_definition)
        menu.add(resources.getString(R.string.add_filter))
        menuId.add(R.id.add_filter)
        val existingMyTag = if (mGalleryDetail != null && mGalleryDetail!!.apiUid >= 0) {
            MyTagsCache.findTag(currentMemberId(), Settings.gallerySite, tag)
        } else {
            null
        }
        if (mGalleryDetail != null && mGalleryDetail!!.apiUid >= 0) {
            menu.add(
                resources.getString(
                    if (existingMyTag != null) R.string.my_tags_edit_tag else R.string.my_tags_add_to_my_tags,
                ),
            )
            menuId.add(R.id.edit_my_tag)
            val isUp = tv.text.endsWith(TAG_STATUS_UP)
            val isDn = tv.text.endsWith(TAG_STATUS_DN)
            if (!isUp) {
                menu.add(resources.getString(if (isDn) R.string.tag_vote_down_cancel else R.string.tag_vote_up))
                menuId.add(R.id.vote_up)
            }
            if (!isDn) {
                menu.add(resources.getString(if (isUp) R.string.tag_vote_up_cancel else R.string.tag_vote_down))
                menuId.add(R.id.vote_down)
            }
        }
        AlertDialog.Builder(context)
            .setTitle(tag)
            .setItems(menu.toTypedArray()) { _: DialogInterface?, which: Int ->
                if (which < 0 || which >= menuId.size) {
                    return@setItems
                }
                when (menuId[which]) {
                    R.id.vote_up -> {
                        voteTag(tag, 1)
                    }

                    R.id.vote_down -> {
                        voteTag(tag, -1)
                    }

                    R.id.show_definition -> {
                        UrlOpener.openUrl(context, EhUrl.getTagDefinitionUrl(temp), false)
                    }

                    R.id.add_filter -> {
                        showFilterTagDialog(tag)
                    }

                    R.id.edit_my_tag -> {
                        showMyTagDialog(tag, existingMyTag, tv.text?.toString())
                    }

                    R.id.copy -> {
                        requireActivity().addTextToClipboard(tag, false)
                    }

                    R.id.copy_trans -> {
                        var transText = tv.text.toString().trim()
                        if (transText.endsWith(TAG_STATUS_UP) || transText.endsWith(TAG_STATUS_DN)) {
                            transText = transText.substring(0, transText.length - 1)
                        }
                        requireActivity().addTextToClipboard(transText, false)
                    }
                }
            }.show()
    }

    private fun currentMemberId(): String? = EhUrl.HOST_E.toHttpUrlOrNull()?.let { EhCookieStore.getCookieValue(it, EhCookieStore.KEY_IPB_MEMBER_ID) }

    private fun prefetchMyTagsIfNeeded(memberId: String?, site: Int) {
        if (!MyTagsCache.tryAcquirePrefetchSlot(memberId, site)) return
        lifecycleScope.launchIO {
            MyTagsCache.fetchAndCacheAll(memberId, site, EhEngine::getMyTags) {
                withUIContext {
                    if (isAdded && mTags != null) {
                        bindTags(mGalleryDetail?.tags)
                    }
                }
            }
        }
    }

    private fun showMyTagDialog(
        tag: String,
        existing: CachedMyTagMatch?,
        displayTitle: String?,
    ) {
        val ctx = context ?: return
        val activity = activity ?: return
        if (existing != null && (existing.apiUid <= 0L || existing.apiKey.isEmpty())) {
            showTip(R.string.my_tags_missing_api_key, LENGTH_SHORT)
            return
        }
        val item = existing?.item
        val dialogView = layoutInflater.inflate(R.layout.dialog_my_tag_editor, null)
        val tagInputLayout = dialogView.findViewById<TextInputLayout>(R.id.tag_input_layout)
        val tagReadonlyRow = dialogView.findViewById<View>(R.id.tag_readonly_row)
        val tagReadonlyLabel = dialogView.findViewById<TextView>(R.id.tag_readonly_label)
        val btnSearchTag = dialogView.findViewById<View>(R.id.btn_search_tag)
        val modeChipGroup = dialogView.findViewById<ChipGroup>(R.id.mode_chip_group)
        val chipWatch = dialogView.findViewById<Chip>(R.id.chip_mode_watch)
        val chipHide = dialogView.findViewById<Chip>(R.id.chip_mode_hide)
        val chipNormal = dialogView.findViewById<Chip>(R.id.chip_mode_normal)
        val weightValueText = dialogView.findViewById<TextView>(R.id.weight_value_text)
        val weightSeekBar = dialogView.findViewById<SeekBar>(R.id.weight_seekbar)
        val colorSwatchesRow = dialogView.findViewById<LinearLayout>(R.id.color_swatches_row)
        val colorInputLayout = dialogView.findViewById<TextInputLayout>(R.id.color_input_layout)
        val colorEditText = dialogView.findViewById<EditText>(R.id.color_edit_text)

        tagInputLayout.visibility = View.GONE
        tagReadonlyRow.visibility = View.VISIBLE
        btnSearchTag.visibility = View.GONE
        val rawTag = item?.rawTag ?: tag
        val cleanTitle = displayTitle?.trim()
            ?.removeSuffix(TAG_STATUS_UP)
            ?.removeSuffix(TAG_STATUS_DN)
            ?.trim()
        tagReadonlyLabel.text = if (!cleanTitle.isNullOrBlank() && cleanTitle != rawTag) {
            "$cleanTitle ($rawTag)"
        } else {
            rawTag
        }

        if (item != null) {
            when {
                item.watched -> chipWatch.isChecked = true
                item.hidden -> chipHide.isChecked = true
                else -> chipNormal.isChecked = true
            }
        } else {
            chipWatch.isChecked = true
        }

        var selectedWeight = (item?.weight ?: 10).coerceIn(-99, 99)
        var userTouchedWeight = item != null
        fun applyWeight(w: Int, markTouched: Boolean) {
            selectedWeight = w.coerceIn(-99, 99)
            if (markTouched) userTouchedWeight = true
            weightSeekBar.progress = selectedWeight + 99
            weightValueText.text = MyTagsStateLogic.formatWeight(selectedWeight)
        }
        applyWeight(selectedWeight, markTouched = userTouchedWeight)

        val weightPresets = listOf(
            R.id.chip_weight_m50 to -50,
            R.id.chip_weight_m10 to -10,
            R.id.chip_weight_0 to 0,
            R.id.chip_weight_p10 to 10,
            R.id.chip_weight_p50 to 50,
        )
        for ((chipId, presetValue) in weightPresets) {
            dialogView.findViewById<Chip>(chipId)?.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                applyWeight(presetValue, markTouched = true)
            }
        }
        weightSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                selectedWeight = progress - 99
                if (fromUser) userTouchedWeight = true
                weightValueText.text = MyTagsStateLogic.formatWeight(selectedWeight)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        modeChipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            if (!userTouchedWeight && item == null) {
                val defaultWeight = when (checkedIds.firstOrNull()) {
                    R.id.chip_mode_hide -> -10
                    R.id.chip_mode_normal -> 0
                    else -> 10
                }
                applyWeight(defaultWeight, markTouched = false)
            }
        }

        colorEditText.setText(item?.color.orEmpty())
        val theme = activity.theme
        MyTagDialogHelper.setupColorSwatches(
            ctx = ctx,
            container = colorSwatchesRow,
            colorEditText = colorEditText,
            colorInputLayout = colorInputLayout,
            primaryColor = theme.resolveColor(androidx.appcompat.R.attr.colorPrimary),
            dividerColor = theme.resolveColor(R.attr.dividerColor),
            secondaryTextColor = theme.resolveColor(android.R.attr.textColorSecondary),
        )

        val builder = AlertDialog.Builder(activity)
            .setTitle(if (existing != null) R.string.my_tags_edit_tag else R.string.my_tags_add_to_my_tags)
            .setView(dialogView)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
        if (existing != null) {
            builder.setNeutralButton(R.string.my_tags_remove_action, null)
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            if (existing != null) {
                val removeButton = dialog.getButton(DialogInterface.BUTTON_NEUTRAL)
                val errorTv = TypedValue()
                val errorColor = if (theme.resolveAttribute(androidx.appcompat.R.attr.colorError, errorTv, true) && errorTv.data != 0) {
                    errorTv.data
                } else {
                    0xFFD32F2F.toInt()
                }
                removeButton.setTextColor(errorColor)
                removeButton.setOnClickListener {
                    dialog.dismiss()
                    removeTagFromMyTags(existing)
                }
            }
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val rawColor = colorEditText.text?.toString()?.trim().orEmpty()
                val normalizedColor = if (rawColor.isEmpty()) {
                    ""
                } else {
                    MyTagsParser.normalizeColor(rawColor).ifEmpty {
                        colorInputLayout.error = getString(R.string.my_tags_invalid_color)
                        return@setOnClickListener
                    }
                }
                val nextWatch = chipWatch.isChecked
                val nextHide = !nextWatch && chipHide.isChecked
                dialog.dismiss()
                if (existing != null) {
                    saveEditedMyTag(
                        match = existing,
                        watch = nextWatch,
                        hidden = nextHide,
                        weight = selectedWeight,
                        color = normalizedColor,
                    )
                } else {
                    addNewMyTag(
                        tag = tag,
                        watch = nextWatch,
                        hidden = nextHide,
                        weight = selectedWeight,
                        color = normalizedColor,
                    )
                }
            }
        }
        dialog.show()
    }

    private fun saveEditedMyTag(
        match: CachedMyTagMatch,
        watch: Boolean,
        hidden: Boolean,
        weight: Int,
        color: String,
    ) {
        val memberId = currentMemberId()
        val site = Settings.gallerySite
        lifecycleScope.launchIO {
            val result = runCatching {
                EhEngine.updateMyTag(
                    apiUid = match.apiUid,
                    apiKey = match.apiKey,
                    tagId = match.item.tagId,
                    watch = watch,
                    hidden = hidden,
                    weight = weight,
                    color = color,
                )
                MyTagsCache.updateTag(
                    memberId,
                    site,
                    match.tagSetNumber,
                    match.item.copy(watched = watch, hidden = hidden, weight = weight, color = color),
                )
            }
            withUIContext {
                result.onSuccess {
                    if (isAdded && mTags != null) {
                        bindTags(mGalleryDetail?.tags)
                    }
                    showTip(R.string.my_tags_tag_updated, LENGTH_SHORT)
                }.onFailure { error ->
                    showTip(ExceptionUtils.getReadableString(error), LENGTH_SHORT)
                }
            }
        }
    }

    private fun addNewMyTag(
        tag: String,
        watch: Boolean,
        hidden: Boolean,
        weight: Int,
        color: String,
    ) {
        val memberId = currentMemberId()
        val site = Settings.gallerySite
        lifecycleScope.launchIO {
            val result = runCatching {
                val page = EhEngine.addMyTag(
                    tag = tag,
                    watch = watch,
                    hidden = hidden,
                    weight = weight,
                    color = color,
                    tagSet = 1,
                )
                MyTagsCache.updateFromPage(memberId, site, page)
            }
            withUIContext {
                result.onSuccess {
                    if (isAdded && mTags != null) {
                        bindTags(mGalleryDetail?.tags)
                    }
                    showTip(R.string.my_tags_added, LENGTH_SHORT)
                }.onFailure { error ->
                    showTip(ExceptionUtils.getReadableString(error), LENGTH_SHORT)
                }
            }
        }
    }

    private fun removeTagFromMyTags(match: CachedMyTagMatch) {
        val memberId = currentMemberId()
        val site = Settings.gallerySite
        lifecycleScope.launchIO {
            val result = runCatching {
                val page = EhEngine.deleteMyTags(listOf(match.item.tagId), match.tagSetNumber)
                MyTagsCache.updateFromPage(memberId, site, page)
            }
            withUIContext {
                result.onSuccess {
                    if (isAdded && mTags != null) {
                        bindTags(mGalleryDetail?.tags)
                    }
                    showTip(R.string.my_tags_removed, LENGTH_SHORT)
                }.onFailure { error ->
                    showTip(ExceptionUtils.getReadableString(error), LENGTH_SHORT)
                }
            }
        }
    }

    private fun voteTag(tag: String, vote: Int) {
        val context = context
        val activity = mainActivity
        if (null == context || null == activity) {
            return
        }
        val request = EhRequest()
            .setMethod(EhClient.METHOD_VOTE_TAG)
            .setArgs(
                mGalleryDetail!!.apiUid,
                mGalleryDetail!!.apiKey!!,
                mGalleryDetail!!.gid,
                mGalleryDetail!!.token!!,
                tag,
                vote,
            )
            .setCallback(VoteTagListener(context, this))
        request.enqueue(activity)
    }

    override fun onLongClick(v: View): Boolean {
        val activity = mainActivity ?: return false
        if (mUploader === v) {
            if (uploader.isNullOrEmpty() || disowned) {
                return false
            }
            showFilterUploaderDialog()
        } else if (mDownload === v) {
            val galleryInfo = galleryInfo
            if (galleryInfo != null) {
                // CommonOperations Actions
                CommonOperations.startDownload(activity, galleryInfo, true)
            }
            return true
        } else if (mHeartGroup == v) {
            // CommonOperations Actions
            if (mGalleryDetail != null && !mModifyingFavorites) {
                mModifyingFavorites = true
                if (LocalFavoritesStore.contains(mGalleryDetail!!.gid)) {
                    CommonOperations.removeFromFavorites(
                        activity,
                        mGalleryDetail!!,
                        ModifyFavoritesListener(activity, true),
                        true,
                    )
                } else {
                    CommonOperations.addToFavorites(
                        activity,
                        mGalleryDetail!!,
                        ModifyFavoritesListener(activity, false),
                        true,
                    )
                }
            }
        } else {
            val tag = v.getTag(R.id.tag) as? String
            if (null != tag) {
                showTagDialog(v as TextView, tag)
                return true
            }
        }
        return false
    }

    override fun localBackAction(): (() -> Unit)? {
        if (!isDetailOverlayVisible || mDetailOverlayClosing) return null
        val overlayScene = childFragmentManager.findFragmentById(R.id.right_overlay_container) as? SceneFragment
        return overlayScene?.localBackAction() ?: ::closeDetailOverlay
    }

    override fun createLocalBackPreview(swipeEdge: Int): LocalBackPreview? {
        if (!isDetailOverlayVisible || mDetailOverlayClosing || childFragmentManager.isStateSaved) return null
        val overlayScene = childFragmentManager.findFragmentById(R.id.right_overlay_container) as? SceneFragment
        if (overlayScene?.localBackAction() != null) {
            return overlayScene.createLocalBackPreview(swipeEdge)
        }
        val container = mRightOverlayContainer ?: return null
        if (!container.isLaidOut || container.animation != null || overlayScene?.view?.animation != null) return null
        val slide = PathInterpolator(0.1f, 0.1f, 0f, 1f)
        return object : LocalBackPreview {
            override fun seek(progress: Float, swipeEdge: Int) {
                val direction = if (swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
                container.translationX = direction * container.width * 0.08f * slide.getInterpolation(progress)
                container.alpha = 1f - progress
            }

            override fun commit() {
                closeDetailOverlayImmediate()
            }

            override fun dispose(committed: Boolean) {
                container.translationX = 0f
                container.alpha = 1f
            }
        }
    }

    override fun backTransition(): TransitionHelper? {
        val thumb = mThumb
        if (mViewTransition?.shownViewIndex == 0 && thumb != null && thumb.isShown) {
            val location = IntArray(2)
            thumb.getLocationInWindow(location)
            // Only show transaction when thumb can be seen
            if (location[1] + thumb.height > 0) {
                setTransitionName()
                return ExitTransaction(thumb)
            }
        }
        return null
    }

    override fun onSceneResult(requestCode: Int, resultCode: Int, data: Bundle?) {
        if (requestCode == REQUEST_CODE_COMMENT_GALLERY) {
            if (resultCode != RESULT_OK || data == null) {
                return
            }
            val comments = data.getParcelableCompat<GalleryCommentList>(GalleryCommentsScene.KEY_COMMENT_LIST)
            if (mGalleryDetail == null && comments == null) {
                return
            }
            mGalleryDetail!!.comments = comments
            bindComments(comments!!.comments)
        } else {
            super.onSceneResult(requestCode, resultCode, data)
        }
    }

    private fun updateDownloadText() {
        mDownload?.run {
            when (mDownloadState) {
                DownloadInfo.STATE_INVALID -> setText(R.string.download)

                DownloadInfo.STATE_NONE -> setText(R.string.download_state_none)

                DownloadInfo.STATE_WAIT -> setText(R.string.download_state_wait)

                DownloadInfo.STATE_DOWNLOAD -> setText(R.string.download_state_downloading)

                DownloadInfo.STATE_FINISH -> setText(
                    if (mGalleryDetail != null && mGalleryDetail!!.newerVersions.isNotEmpty()) {
                        R.string.download_upgradeable
                    } else {
                        R.string.download_state_downloaded
                    },
                )

                DownloadInfo.STATE_FAILED -> setText(R.string.download_state_failed)
            }
        }
    }

    private fun updateActionGroupVisibility() {
        mActionGroup?.visibility = View.VISIBLE
        mDownload?.visibility = View.VISIBLE
        mRead?.visibility = View.VISIBLE
    }

    private fun updateDownloadState() {
        val context = context
        val gid = gid
        if (null == context || -1L == gid) {
            return
        }
        val downloadState = EhDownloadManager.getDownloadState(gid)
        if (downloadState == mDownloadState) {
            return
        }
        mDownloadState = downloadState
        updateDownloadText()
        updateActionGroupVisibility()
    }

    override fun onAdd(info: DownloadInfo, list: List<DownloadInfo>, position: Int) {
        updateDownloadState()
    }

    override fun onUpdate(info: DownloadInfo, list: List<DownloadInfo>) {
        updateDownloadState()
    }

    override fun onUpdateAll() {
        updateDownloadState()
    }

    override fun onReload() {
        updateDownloadState()
    }

    override fun onChange() {
        updateDownloadState()
    }

    override fun onRemove(info: DownloadInfo, list: List<DownloadInfo>, position: Int) {
        updateDownloadState()
    }

    override fun onRenameLabel(from: String, to: String) {}

    override fun onUpdateLabels() {}

    private fun onGetGalleryDetailSuccess(result: GalleryDetail) {
        mGalleryDetail = result
        mBasicInfoOnly = false
        if (BuildConfig.DEBUG) {
            Log.d("EhTest", "detail_ready ok=true gid=${result.gid}")
        }
        updateDownloadState()
        adjustViewVisibility(STATE_NORMAL, true)
        bindViewSecond()
        launchThumbnailAdScanIfNeeded(result)
    }

    private fun onGetGalleryDetailFailure(e: Exception) {
        e.printStackTrace()
        val error = ExceptionUtils.getReadableString(e)
        if (tryShowBasicInfoForUnavailableGallery(error)) {
            if (BuildConfig.DEBUG) {
                Log.d("EhTest", "detail_ready ok=true fallback=basic gid=${mGalleryInfo?.gid ?: -1}")
            }
            return
        }
        if (null != mTip) {
            mTip!!.text = error
            adjustViewVisibility(STATE_FAILED, true)
        }
        if (BuildConfig.DEBUG) {
            Log.d("EhTest", "detail_ready ok=false err=${e.javaClass.simpleName}")
        }
    }

    private fun tryShowBasicInfoForUnavailableGallery(error: String): Boolean {
        val galleryInfo = mGalleryInfo ?: return false
        val isDownloaded = EhDownloadManager.containDownloadInfo(galleryInfo.gid)
        if (!isGalleryUnavailable(error) && !isDownloaded) {
            return false
        }
        val fallbackDetail = GalleryDetail(galleryInfo).apply {
            comments = GalleryCommentList(arrayOf<GalleryComment>(), false)
        }
        mGalleryDetail = fallbackDetail
        mBasicInfoOnly = true
        updateDownloadState()
        adjustViewVisibility(STATE_NORMAL, true)
        bindViewSecond()
        if (isDownloaded) {
            bindPreviews(fallbackDetail)
        }
        showTip(error, LENGTH_LONG)
        return true
    }

    private fun isGalleryUnavailable(error: String?): Boolean = error?.let {
        it.contains("unavailable due to a copyright", ignoreCase = true) ||
            it.contains("has been removed", ignoreCase = true) ||
            it.contains("is unavailable", ignoreCase = true) ||
            it.contains("has been expelled", ignoreCase = true) ||
            it.contains("no longer available", ignoreCase = true)
    } == true

    private fun onRateGallerySuccess(result: RateGalleryParser.Result) {
        if (mGalleryDetail != null) {
            mGalleryDetail!!.rating = result.rating
            mGalleryDetail!!.ratingCount = result.ratingCount
        }
        // Update UI
        if (isAdded && mRatingText != null && mRating != null) {
            mRatingText!!.text = getAllRatingText(result.rating, result.ratingCount)
            mRating!!.rating = result.rating
        }
    }

    private fun onModifyFavoritesSuccess(addOrRemove: Boolean) {
        mModifyingFavorites = false
        if (mGalleryDetail != null) {
            mGalleryDetail!!.isFavorited = !addOrRemove && mGalleryDetail!!.favoriteName != null
            updateFavoriteDrawable()
        }
    }

    private fun onModifyFavoritesFailure() {
        mModifyingFavorites = false
    }

    private fun onModifyFavoritesCancel() {
        mModifyingFavorites = false
    }

    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        val url = galleryDetailUrl
        if (url != null) {
            outContent.webUri = url.toUri()
        }
    }

    @IntDef(STATE_INIT, STATE_NORMAL, STATE_REFRESH, STATE_REFRESH_HEADER, STATE_FAILED)
    @Retention(AnnotationRetention.SOURCE)
    private annotation class State

    private class ExitTransaction(
        private val mThumb: ImageView,
    ) : TransitionHelper {
        override fun sharedImage(enter: Fragment): ImageView? = when (enter) {
            is GalleryListScene, is DownloadsScene, is FavoritesScene, is HistoryScene -> mThumb
            else -> null
        }

        override fun onTransition(
            context: Context,
            transaction: FragmentTransaction,
            exit: Fragment,
            enter: Fragment,
        ): Boolean {
            if (!mThumb.isAttachedToWindow || sharedImage(enter) == null) {
                return false
            }
            val transitionName = ViewCompat.getTransitionName(mThumb) ?: return false
            exit.sharedElementReturnTransition =
                TransitionInflater.from(context).inflateTransition(R.transition.trans_move)
            exit.exitTransition =
                TransitionInflater.from(context).inflateTransition(R.transition.trans_fade)
            enter.sharedElementEnterTransition =
                TransitionInflater.from(context).inflateTransition(R.transition.trans_move)
            enter.enterTransition =
                TransitionInflater.from(context).inflateTransition(R.transition.trans_fade)
            transaction.addSharedElement(mThumb, transitionName)
            return true
        }
    }

    private class VoteTagListener(
        context: Context,
        scene: GalleryDetailScene,
    ) : EhCallback<GalleryDetailScene?, Pair<String, Array<GalleryTagGroup>?>>(context) {
        private val sceneRef = WeakReference(scene)

        override fun onSuccess(result: Pair<String, Array<GalleryTagGroup>?>) {
            if (result.first.isNotEmpty()) {
                showTip(result.first, BaseScene.LENGTH_SHORT)
            } else {
                sceneRef.get()?.let { scene ->
                    scene.mGalleryDetail?.tags = result.second
                    if (scene.isAdded) {
                        scene.bindTags(result.second)
                    }
                }
                showTip(R.string.tag_vote_successfully, BaseScene.LENGTH_SHORT)
            }
        }

        override fun onFailure(e: Exception) {
            showTip(R.string.vote_failed, BaseScene.LENGTH_LONG)
        }

        override fun onCancel() {}
    }

    private class DownloadArchiveListener(
        context: Context,
        private val info: GalleryInfo,
    ) : EhCallback<GalleryDetailScene?, String?>(context) {
        override fun onSuccess(result: String?) {
            result?.let {
                val uri = it.toUri()
                val intent = Intent().apply {
                    action = Intent.ACTION_VIEW
                    setDataAndType(uri, "application/zip")
                }
                val name = "${info.gid}-${EhUtils.getSuitableTitle(info)}.zip"
                try {
                    try {
                        val activity = application.topActivity
                            ?: throw ActivityNotFoundException()
                        activity.startActivity(intent)
                        activity.addTextToClipboard(name, false)
                    } catch (_: ActivityNotFoundException) {
                        val r = DownloadManager.Request(uri)
                        r.setDestinationInExternalPublicDir(
                            Environment.DIRECTORY_DOWNLOADS,
                            FileUtils.sanitizeFilename(name),
                        )
                        r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        r.addRequestHeader("User-Agent", Settings.userAgent)
                        uri.toString().toHttpUrlOrNull()?.let { httpUrl ->
                            val cookieHeader = EhCookieStore.getCookieHeader(httpUrl)
                            if (cookieHeader.isNotEmpty()) {
                                r.addRequestHeader("Cookie", cookieHeader)
                            }
                        }
                        application.getSystemService<DownloadManager>()!!.enqueue(r)
                    }
                    showTip(R.string.download_archive_started, LENGTH_SHORT)
                } catch (e: Throwable) {
                    e.printStackTrace()
                    ExceptionUtils.throwIfFatal(e)
                    showTip(R.string.download_archive_failure, LENGTH_LONG)
                }
            } ?: showTip(R.string.download_archive_started, LENGTH_SHORT)
        }

        override fun onFailure(e: Exception) {
            if (e is EhException) {
                showTip(ExceptionUtils.getReadableString(e), LENGTH_LONG)
            } else {
                showTip(R.string.download_archive_failure, LENGTH_LONG)
                e.printStackTrace()
            }
        }

        override fun onCancel() {}
    }

    private inner class DeleteDialogHelper(
        private val mGalleryInfo: GalleryInfo,
        private val mBuilder: CheckBoxDialogBuilder,
    ) : DialogInterface.OnClickListener {
        override fun onClick(dialog: DialogInterface, which: Int) {
            if (which != DialogInterface.BUTTON_POSITIVE) {
                return
            }
            // Delete
            // DownloadManager Actions
            EhDownloadManager.deleteDownload(mGalleryInfo.gid)
            // Delete image files
            val checked = mBuilder.isChecked
            if (checked) {
                val gid = mGalleryInfo.gid
                val dirname = EhDownloadManager.getDownloadDirname(gid)
                EhDownloadManager.removeDownloadDirname(gid)
                if (dirname != null) {
                    lifecycleScope.launchNonCancellable {
                        runCatching {
                            Settings.downloadLocation?.subFile(dirname)?.delete()
                        }
                    }
                }
            }
        }
    }

    private inner class GetGalleryDetailListener(context: Context) : EhCallback<GalleryDetailScene?, GalleryDetail>(context) {
        override fun onSuccess(result: GalleryDetail) {
            // Put gallery detail to cache
            galleryDetailCache.put(result.gid, result)
            // Add history
            HistoryStore.recordHistory(result)
            // Notify success
            val scene = this@GalleryDetailScene
            scene.onGetGalleryDetailSuccess(result)
        }

        override fun onFailure(e: Exception) {
            val scene = this@GalleryDetailScene
            scene.onGetGalleryDetailFailure(e)
        }

        override fun onCancel() {}
    }

    private class RateGalleryListener(
        context: Context,
        scene: GalleryDetailScene,
    ) : EhCallback<GalleryDetailScene?, RateGalleryParser.Result>(context) {
        private val sceneRef = WeakReference(scene)

        override fun onSuccess(result: RateGalleryParser.Result) {
            showTip(R.string.rate_successfully, BaseScene.LENGTH_SHORT)
            sceneRef.get()?.onRateGallerySuccess(result)
        }

        override fun onFailure(e: Exception) {
            e.printStackTrace()
            showTip(R.string.rate_failed, BaseScene.LENGTH_LONG)
        }

        override fun onCancel() {}
    }

    private inner class ModifyFavoritesListener(
        context: Context,
        private val mAddOrRemove: Boolean,
    ) : EhCallback<GalleryDetailScene?, Unit>(context) {
        override fun onSuccess(result: Unit) {
            showTip(
                if (mAddOrRemove) R.string.remove_from_favorite_success else R.string.add_to_favorite_success,
                LENGTH_SHORT,
            )
            val scene = this@GalleryDetailScene
            scene.onModifyFavoritesSuccess(mAddOrRemove)
        }

        override fun onFailure(e: Exception) {
            showTip(
                if (mAddOrRemove) R.string.remove_from_favorite_failure else R.string.add_to_favorite_failure,
                LENGTH_LONG,
            )
            val scene = this@GalleryDetailScene
            scene.onModifyFavoritesFailure()
        }

        override fun onCancel() {
            val scene = this@GalleryDetailScene
            scene.onModifyFavoritesCancel()
        }
    }

    private inner class ArchiveListDialogHelper :
        AdapterView.OnItemClickListener,
        DialogInterface.OnDismissListener,
        EhClient.Callback<ArchiveParser.Result> {
        private var mProgressView: CircularProgressIndicator? = null
        private var mErrorText: TextView? = null
        private var mListView: ListView? = null
        private var mRequest: EhRequest? = null
        private var mDialog: Dialog? = null
        fun setDialog(dialog: Dialog?, url: String?) {
            mDialog = dialog
            mProgressView = ViewUtils.`$$`(dialog, R.id.progress) as CircularProgressIndicator
            mErrorText = ViewUtils.`$$`(dialog, R.id.text) as TextView
            mListView = ViewUtils.`$$`(dialog, R.id.list_view) as ListView
            mListView!!.onItemClickListener = this
            val context = context
            if (context != null) {
                if (mArchiveList == null) {
                    mErrorText!!.visibility = View.GONE
                    mListView!!.visibility = View.GONE
                    mRequest = EhRequest().setMethod(EhClient.METHOD_ARCHIVE_LIST)
                        .setArgs(url!!, mGid, mToken)
                        .setCallback(this)
                    mRequest!!.enqueue(this@GalleryDetailScene)
                } else {
                    bind(mArchiveList, mCurrentFunds)
                }
            }
        }

        private fun bind(data: List<ArchiveParser.Archive>?, funds: HomeParser.Funds?) {
            if (null == mDialog || null == mProgressView || null == mErrorText || null == mListView) {
                return
            }
            if (data.isNullOrEmpty()) {
                mProgressView!!.visibility = View.GONE
                mErrorText!!.visibility = View.VISIBLE
                mListView!!.visibility = View.GONE
                mErrorText!!.setText(R.string.no_archives)
            } else {
                val nameArray = data.map {
                    it.run {
                        if (isHAtH) {
                            val costStr =
                                if (cost == "Free") resources.getString(R.string.archive_free) else cost
                            "[H@H] $name [$size] [$costStr]"
                        } else {
                            val nameStr =
                                resources.getString(if (res == "org") R.string.archive_original else R.string.archive_resample)
                            val costStr =
                                if (cost == "Free!") resources.getString(R.string.archive_free) else cost
                            "$nameStr [$size] [$costStr]"
                        }
                    }
                }.toTypedArray()
                mProgressView!!.visibility = View.GONE
                mErrorText!!.visibility = View.GONE
                mListView!!.visibility = View.VISIBLE
                mListView!!.adapter =
                    ArrayAdapter(mDialog!!.context, R.layout.item_select_dialog, nameArray)
                if (funds != null) {
                    var fundsGP = funds.fundsGP.toString()
                    // Ex GP numbers are rounded down to the nearest thousand
                    if (EhUtils.isExHentai) {
                        fundsGP += "+"
                    }
                    mDialog!!.setTitle(getString(R.string.current_funds, fundsGP, funds.fundsC))
                }
            }
        }

        override fun onItemClick(parent: AdapterView<*>?, view: View, position: Int, id: Long) {
            val context = context
            val activity = mainActivity
            if (null != context && null != activity && null != mArchiveList && position < mArchiveList!!.size) {
                val res = mArchiveList!![position].res
                val isHAtH = mArchiveList!![position].isHAtH
                val request = EhRequest()
                request.setMethod(EhClient.METHOD_DOWNLOAD_ARCHIVE)
                request.setArgs(
                    mGalleryDetail!!.gid,
                    mGalleryDetail!!.token!!,
                    res,
                    isHAtH,
                )
                request.setCallback(DownloadArchiveListener(context, mGalleryDetail!!))
                request.enqueue(activity)
            }
            if (mDialog != null) {
                mDialog!!.dismiss()
                mDialog = null
            }
        }

        override fun onDismiss(dialog: DialogInterface) {
            if (mRequest != null) {
                mRequest!!.cancel()
                mRequest = null
            }
            mDialog = null
            mProgressView = null
            mErrorText = null
            mListView = null
        }

        override fun onSuccess(result: ArchiveParser.Result) {
            if (mRequest != null) {
                mRequest = null
                mArchiveList = result.archiveList
                mCurrentFunds = result.funds
                bind(result.archiveList, result.funds)
            }
        }

        override fun onFailure(e: Exception) {
            mRequest = null
            val context = context
            if (null != context && null != mProgressView && null != mErrorText && null != mListView) {
                mProgressView!!.visibility = View.GONE
                mErrorText!!.visibility = View.VISIBLE
                mListView!!.visibility = View.GONE
                mErrorText!!.text = ExceptionUtils.getReadableString(e)
            }
        }

        override fun onCancel() {
            mRequest = null
        }
    }

    private inner class TorrentListDialogHelper :
        AdapterView.OnItemClickListener,
        DialogInterface.OnDismissListener,
        EhClient.Callback<List<TorrentParser.Result>> {
        private var mProgressView: CircularProgressIndicator? = null
        private var mErrorText: TextView? = null
        private var mListView: ListView? = null
        private var mRequest: EhRequest? = null
        private var mDialog: Dialog? = null
        fun setDialog(dialog: Dialog?, url: String?) {
            mDialog = dialog
            mProgressView = ViewUtils.`$$`(dialog, R.id.progress) as CircularProgressIndicator
            mErrorText = ViewUtils.`$$`(dialog, R.id.text) as TextView
            mListView = ViewUtils.`$$`(dialog, R.id.list_view) as ListView
            mListView!!.onItemClickListener = this
            val context = context
            if (context != null) {
                if (mTorrentList == null) {
                    mErrorText!!.visibility = View.GONE
                    mListView!!.visibility = View.GONE
                    mRequest = EhRequest().setMethod(EhClient.METHOD_GET_TORRENT_LIST)
                        .setArgs(url!!, mGid, mToken)
                        .setCallback(this)
                    mRequest!!.enqueue(this@GalleryDetailScene)
                } else {
                    bind(mTorrentList)
                }
            }
        }

        private fun bind(data: List<TorrentParser.Result>?) {
            if (null == mDialog || null == mProgressView || null == mErrorText || null == mListView) {
                return
            }
            if (data.isNullOrEmpty()) {
                mProgressView!!.visibility = View.GONE
                mErrorText!!.visibility = View.VISIBLE
                mListView!!.visibility = View.GONE
                mErrorText!!.setText(R.string.no_torrents)
            } else {
                val nameArray = data.map { it.format() }.toTypedArray()
                mProgressView!!.visibility = View.GONE
                mErrorText!!.visibility = View.GONE
                mListView!!.visibility = View.VISIBLE
                mListView!!.adapter =
                    ArrayAdapter(mDialog!!.context, R.layout.item_select_dialog, nameArray)
            }
        }

        override fun onItemClick(parent: AdapterView<*>?, view: View, position: Int, id: Long) {
            val context = context
            if (null != context && null != mTorrentList && position < mTorrentList!!.size) {
                val url = mTorrentList!![position].url
                val name = mTorrentList!![position].name
                downloadTorrent(context, url, name)
            }
            if (mDialog != null) {
                mDialog!!.dismiss()
                mDialog = null
            }
        }

        @OptIn(DelicateCoroutinesApi::class)
        private fun downloadTorrent(context: Context, url: String, name: String) {
            val appContext = context.applicationContext
            val downloadUrl = if (Settings.dF && url.contains("exhentai.org/torrent")) {
                url
            } else {
                url.replace("exhentai.org/torrent", "ehtracker.org/get")
            }
            val fileName = FileUtils.sanitizeFilename("$name.torrent")
            showTip(R.string.download_torrent_started, LENGTH_SHORT)
            launchIO {
                val ok = runSuspendCatching {
                    val referer = if ("e-hentai.org" in downloadUrl || "exhentai.org" in downloadUrl) {
                        EhUrl.referer
                    } else {
                        null
                    }
                    nonCacheOkHttpClient.newCall(EhRequestBuilder(downloadUrl, referer).build())
                        .executeAsync().use { response ->
                            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                            val body = response.body
                            if (body.contentType()?.let { it.type == "text" && it.subtype == "html" } == true) {
                                throw IOException("Unexpected HTML response")
                            }
                            saveTorrentToDownloads(appContext, fileName, body.byteStream())
                        }
                    true
                }.onFailure { e ->
                    e.printStackTrace()
                }.getOrDefault(false)
                if (!ok) {
                    withUIContext {
                        showTip(R.string.download_torrent_failure, LENGTH_SHORT)
                    }
                }
            }
        }

        private fun saveTorrentToDownloads(context: Context, fileName: String, input: InputStream) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/x-bittorrent")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("Failed to create Downloads entry")
                try {
                    resolver.openOutputStream(uri)?.use { input.copyTo(it) }
                        ?: throw IOException("Failed to open Downloads output stream")
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                dir.mkdirs()
                File(dir, fileName).outputStream().use { input.copyTo(it) }
            }
        }

        override fun onDismiss(dialog: DialogInterface) {
            if (mRequest != null) {
                mRequest!!.cancel()
                mRequest = null
            }
            mDialog = null
            mProgressView = null
            mErrorText = null
            mListView = null
        }

        override fun onSuccess(result: List<TorrentParser.Result>) {
            if (mRequest != null) {
                mRequest = null
                mTorrentList = result
                bind(result)
            }
        }

        override fun onFailure(e: Exception) {
            mRequest = null
            val context = context
            if (null != context && null != mProgressView && null != mErrorText && null != mListView) {
                mProgressView!!.visibility = View.GONE
                mErrorText!!.visibility = View.VISIBLE
                mListView!!.visibility = View.GONE
                mErrorText!!.text = ExceptionUtils.getReadableString(e)
            }
        }

        override fun onCancel() {
            mRequest = null
        }
    }

    private inner class RateDialogHelper :
        OnUserRateListener,
        DialogInterface.OnClickListener {
        private var mRatingBar: GalleryRatingBar? = null
        private var mRatingText: TextView? = null
        fun setDialog(dialog: Dialog?, rating: Float) {
            mRatingText = ViewUtils.`$$`(dialog, R.id.rating_text) as TextView
            mRatingBar = ViewUtils.`$$`(dialog, R.id.rating_view) as GalleryRatingBar
            mRatingText!!.setText(getRatingText(rating))
            mRatingBar!!.rating = rating
            mRatingBar!!.setOnUserRateListener(this)
        }

        override fun onUserRate(rating: Float) {
            if (null != mRatingText) {
                mRatingText!!.setText(getRatingText(rating))
            }
        }

        override fun onClick(dialog: DialogInterface, which: Int) {
            val context = context
            val activity = mainActivity
            if (null == context || null == activity || which != DialogInterface.BUTTON_POSITIVE || null == mGalleryDetail || null == mRatingBar) {
                return
            }
            val request = EhRequest()
                .setMethod(EhClient.METHOD_GET_RATE_GALLERY)
                .setArgs(
                    mGalleryDetail!!.apiUid,
                    mGalleryDetail!!.apiKey!!,
                    mGalleryDetail!!.gid,
                    mGalleryDetail!!.token!!,
                    mRatingBar!!.rating,
                )
                .setCallback(
                    RateGalleryListener(context, this@GalleryDetailScene),
                )
            request.enqueue(activity)
        }
    }

    companion object {
        const val KEY_ACTION = "action"
        const val ACTION_GALLERY_INFO = "action_gallery_info"
        const val ACTION_GID_TOKEN = "action_gid_token"
        const val KEY_GALLERY_INFO = "gallery_info"
        const val KEY_GID = "gid"
        const val KEY_TOKEN = "token"
        const val KEY_PAGE = "page"
        private const val REQUEST_CODE_COMMENT_GALLERY = 0
        private const val STATE_INIT = -1
        private const val STATE_NORMAL = 0
        private const val STATE_REFRESH = 1
        private const val STATE_REFRESH_HEADER = 2
        private const val STATE_FAILED = 3
        private const val TAG_STATUS_UP = "↑"
        private const val TAG_STATUS_DN = "↓"
        private const val KEY_GALLERY_DETAIL = "gallery_detail"
        private const val KEY_BASIC_INFO_ONLY = "basic_info_only"
        private const val DETAIL_OVERLAY_CLOSE_DURATION = 250L
        private const val TRANSITION_ANIMATION_DISABLED = true
        private fun getArtist(tagGroups: Array<GalleryTagGroup>?): String? {
            if (null == tagGroups) {
                return null
            }
            for (tagGroup in tagGroups) {
                if ("artist" == tagGroup.groupName && tagGroup.isNotEmpty()) {
                    var tagStr = tagGroup[0]
                    while (tagStr.startsWith("_")) {
                        tagStr = tagStr.substring(2)
                    }
                    return tagStr
                }
            }
            return null
        }
    }
}
