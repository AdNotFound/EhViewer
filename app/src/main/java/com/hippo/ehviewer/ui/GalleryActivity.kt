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
package com.hippo.ehviewer.ui

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.assist.AssistContent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.MessageQueue
import android.os.ParcelFileDescriptor
import android.os.ParcelFileDescriptor.MODE_READ_ONLY
import android.provider.MediaStore
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.webkit.MimeTypeMap
import android.widget.AdapterView
import android.widget.CompoundButton
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.SeekBar.OnSeekBarChangeListener
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import com.hippo.app.EditTextDialogBuilder
import com.hippo.ehviewer.AnimationConstants
import com.hippo.ehviewer.AppConfig
import com.hippo.ehviewer.BuildConfig
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.adblock.AdPageAction
import com.hippo.ehviewer.client.EhEngine
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.data.GalleryDetail
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.client.data.GalleryPreview
import com.hippo.ehviewer.client.data.isWebtoon
import com.hippo.ehviewer.coil.loadReaderPreviewCache
import com.hippo.ehviewer.coil.saveReaderPreviewCache
import com.hippo.ehviewer.debug.DevDiagnostics
import com.hippo.ehviewer.gallery.ArchiveGalleryProvider
import com.hippo.ehviewer.gallery.EhGalleryProvider
import com.hippo.ehviewer.gallery.GalleryProvider2
import com.hippo.ehviewer.reader.GalleryReaderConfigStore
import com.hippo.ehviewer.reader.ReaderConfigResolver
import com.hippo.ehviewer.reader.ReaderContext
import com.hippo.ehviewer.reader.ReaderControlsConfig
import com.hippo.ehviewer.reader.ReaderDisplayConfig
import com.hippo.ehviewer.reader.ReaderLayoutConfig
import com.hippo.ehviewer.reader.ReaderMenuCommit
import com.hippo.ehviewer.reader.ReaderSnapshot
import com.hippo.ehviewer.reader.ReaderTransition
import com.hippo.ehviewer.reader.ReaderWriteScope
import com.hippo.ehviewer.spider.LocalGalleryPreviews
import com.hippo.ehviewer.ui.debug.DevHudOverlayView
import com.hippo.ehviewer.ui.reader.ReaderSidebarAdapter
import com.hippo.ehviewer.ui.reader.ReaderSidebarDock
import com.hippo.ehviewer.ui.reader.ReaderSidebarToggleController
import com.hippo.ehviewer.util.SidebarWidthUtils
import com.hippo.ehviewer.widget.GalleryGuideView
import com.hippo.ehviewer.widget.GalleryHeader
import com.hippo.ehviewer.widget.ReaderSidebarScrollIndicator
import com.hippo.ehviewer.widget.ReversibleSeekBar
import com.hippo.ehviewer.widget.SidebarResizeHandle
import com.hippo.glgallery.GalleryProvider
import com.hippo.glgallery.GalleryView
import com.hippo.glgallery.SimpleAdapter
import com.hippo.glview.view.GLRootView
import com.hippo.unifile.UniFile
import com.hippo.util.ExceptionUtils
import com.hippo.util.getParcelableCompat
import com.hippo.util.getParcelableExtraCompat
import com.hippo.util.isAtLeastP
import com.hippo.util.isAtLeastQ
import com.hippo.util.isAtLeastU
import com.hippo.util.launchIO
import com.hippo.util.runSuspendCatching
import com.hippo.util.sendTo
import com.hippo.util.withUIContext
import com.hippo.widget.BatteryView
import com.hippo.widget.ColorView
import com.hippo.widget.MaxHeightFrameLayout
import com.hippo.yorozuya.AnimationUtils
import com.hippo.yorozuya.ConcurrentPool
import com.hippo.yorozuya.FileUtils
import com.hippo.yorozuya.LayoutUtils
import com.hippo.yorozuya.MathUtils
import com.hippo.yorozuya.ResourcesUtils
import com.hippo.yorozuya.SimpleAnimatorListener
import com.hippo.yorozuya.SimpleHandler
import com.hippo.yorozuya.ViewUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.suspendCancellableCoroutine
import rikka.core.res.isNight
import rikka.core.res.resolveColor
import java.io.File
import java.io.IOException
import java.util.BitSet
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume

class GalleryActivity :
    EhActivity(),
    OnSeekBarChangeListener,
    GalleryView.Listener {
    private val requestStoragePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { result ->
        if (result && mSavingPage != -1) {
            saveImage(mSavingPage)
        } else {
            Toast.makeText(this, R.string.error_cant_save_image, Toast.LENGTH_SHORT).show()
        }
        mSavingPage = -1
    }
    private val saveImageToLauncher = registerForActivityResult(
        CreateDocument("todo/todo"),
    ) { uri ->
        if (uri != null) {
            val filepath = AppConfig.getExternalTempDir().toString() + File.separator + mCacheFileName
            val cacheFile = File(filepath)
            lifecycleScope.launchIO {
                try {
                    ParcelFileDescriptor.open(cacheFile, MODE_READ_ONLY).use { from ->
                        contentResolver.openFileDescriptor(uri, "w")!!.use {
                            from sendTo it
                        }
                    }
                } catch (e: IOException) {
                    e.printStackTrace()
                } finally {
                    runOnUiThread {
                        Toast.makeText(
                            this@GalleryActivity,
                            getString(R.string.image_saved, uri.path),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
                cacheFile.delete()
            }
        }
    }
    private val mHideSliderRunnable = Runnable {
        mSeekBarPanel?.let { hideSlider(it) }
    }
    private val mHideSliderListener: SimpleAnimatorListener = object : SimpleAnimatorListener() {
        override fun onAnimationEnd(animation: Animator) {
            mSeekBarPanelAnimator = null
            mSeekBarPanel?.visibility = View.INVISIBLE
        }
    }
    private val mShowSliderListener: SimpleAnimatorListener = object : SimpleAnimatorListener() {
        override fun onAnimationEnd(animation: Animator) {
            mSeekBarPanelAnimator = null
        }
    }
    private val mNotifyTaskPool = ConcurrentPool<NotifyTask>(3)
    private var mAction: String? = null
    private var mFilename: String? = null
    private var mUri: Uri? = null
    private var mGalleryInfo: GalleryInfo? = null
    private var mPage = 0
    private var mCacheFileName: String? = null
    private var mGLRootView: GLRootView? = null
    private var mGalleryView: GalleryView? = null
    private var mGalleryProvider: GalleryProvider2? = null
    private var mGalleryAdapter: GalleryAdapter? = null
    private var insetsController: WindowInsetsControllerCompat? = null
    private var mMaskView: ColorView? = null
    private var mWarmMaskView: ColorView? = null
    private var mGalleryHeader: GalleryHeader? = null
    private var mClock: View? = null
    private var mProgress: TextView? = null
    private var mBattery: View? = null
    private var mDevHudOverlay: DevHudOverlayView? = null
    private var mShowDevHud = false
    private val mHudColors = IntArray(HUD_SLOT_COUNT)

    @Volatile
    private var mPendingHudLights: Array<Boolean?>? = null
    private val mApplyHudColorsRunnable = Runnable { applyPendingHudColors() }
    private val mTopStripLightListener = GLRootView.TopStripLightListener { lights ->
        mPendingHudLights = lights
        SimpleHandler.getInstance().post(mApplyHudColorsRunnable)
    }
    private var mSeekBarPanel: View? = null
    private var mGLLoading: View? = null
    private var mLeftText: TextView? = null
    private var mRightText: TextView? = null
    private var mSeekBar: ReversibleSeekBar? = null
    private var mAutoTransfer: ImageView? = null
    private var mReaderSidebarRecyclerView: RecyclerView? = null
    private var mReaderSidebarContainer: View? = null
    private var mReaderSidebarDivider: View? = null
    private var mReaderSidebarToggle: View? = null
    private var mReaderSidebarToggleController: ReaderSidebarToggleController? = null
    private var mReaderSidebarScrubBadge: TextView? = null
    private var mReaderSidebarScrollIndicator: ReaderSidebarScrollIndicator? = null
    private var mReaderContentContainer: View? = null
    private var mReaderSidebarAdapter: ReaderSidebarAdapter? = null
    private var mReaderSidebarPreviewMap = linkedMapOf<Int, GalleryPreview>()
    private var mInitialReaderPreviews: ArrayList<GalleryPreview>? = null
    private val mSpreadPages = BitSet()
    private var mReaderPreviewMetadataRequested = false
    private var mReaderSidebarPageStarts: List<Int> = emptyList()
    private var mReaderSidebarWidthPreview: Int? = null
    private var mReaderSidebarVisible = true
    private var mReaderSidebarDock = ReaderSidebarDock.RIGHT
    private var mReaderSidebarBottomInset = 0
    private var mSeekBarPanelShown = false
    private var mReaderSidebarResizeHandle: SidebarResizeHandle? = null
    private var mReaderSidebarPreviewJob: Job? = null
    private val mSidebarScrollHandler = Handler(Looper.getMainLooper())
    private var mSidebarScrollRunnable: Runnable? = null
    private var mSidebarUserScrolling = false
    private var mSidebarUserHasScrolled = false
    private var mSidebarDataPending = false
    private var mSidebarPendingPageStarts: List<Int>? = null
    private var mSidebarAnimator: ValueAnimator? = null
    private var mSidebarAnimGeneration = 0
    private var mSidebarProgrammaticScroll = false
    private var mSeekBarPanelAnimator: ObjectAnimator? = null
    private var mLayoutMode = 0
    private var mUserLayoutMode: Int? = null
    private var mRestoredDevHud: Boolean? = null
    private var mSize = 0
    private var mCurrentIndex = 0
    private var mSavingPage = -1
    private lateinit var builder: EditTextDialogBuilder
    private lateinit var dialog: AlertDialog
    private var dialogShown = false
    private var mAutoTransferJob: Job? = null
    private var mTurnPageIntervalVal = Settings.turnPageInterval
    private val mReaderConfigStore by lazy { GalleryReaderConfigStore.create(this) }
    private val mReaderConfigResolver by lazy {
        ReaderConfigResolver(
            store = mReaderConfigStore,
            dpToPx = { dp -> LayoutUtils.dp2pix(this, dp.toFloat()) },
            pagerIntervalDimenPx = { resources.getDimensionPixelOffset(R.dimen.gallery_pager_interval) },
            scrollIntervalDimenPx = { resources.getDimensionPixelOffset(R.dimen.gallery_scroll_interval) },
        )
    }
    private var mCurrentReaderSnapshot: ReaderSnapshot? = null

    private val isDoublePageMode: Boolean
        get() = mCurrentReaderSnapshot?.effectiveDoublePageMode
            ?: if (Settings.doublePageModeLandscape) {
                Settings.doublePageMode && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            } else {
                Settings.doublePageMode
            }

    private fun buildReaderContext(
        orientation: Int = resources.configuration.orientation,
    ): ReaderContext = ReaderContext(
        gid = mGalleryInfo?.gid ?: -1L,
        isWebtoon = isWebtoonGallery,
        isLandscape = orientation == Configuration.ORIENTATION_LANDSCAPE,
        sessionLayoutMode = mUserLayoutMode,
    )

    private fun applyScreenRotation(screenRotation: Int) {
        requestedOrientation = when (screenRotation) {
            0 -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            3 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    private fun syncReaderConfig(orientation: Int = resources.configuration.orientation) {
        val prev = mCurrentReaderSnapshot ?: return
        val transition = mReaderConfigResolver.sync(
            context = buildReaderContext(orientation),
            showDevHud = mShowDevHud,
            previous = prev,
        )
        applyReaderTransition(transition)
    }

    private fun applyReaderTransition(transition: ReaderTransition, deferRecreate: Boolean = false) {
        val next = transition.snapshot
        mCurrentReaderSnapshot = next
        mUserLayoutMode = next.sessionLayoutMode
        if (transition.recreateRequired && !deferRecreate) {
            recreate()
            return
        }
        mTurnPageIntervalVal = next.controls.turnPageInterval
        mLayoutMode = next.layout.readingDirection
        if (transition.windowChanged) {
            applyScreenRotation(next.layout.screenRotation)
            if (next.display.keepScreenOn) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            setScreenLightness(next.display.customScreenLightness, next.display.screenLightness)
            setWarmTint(next.display.warmTint, next.display.warmTintStrength)
        }
        if (transition.hudChanged) {
            mClock?.visibility = if (next.display.showClock) View.VISIBLE else View.GONE
            mProgress?.visibility = if (next.display.showProgress) View.VISIBLE else View.GONE
            mBattery?.visibility = if (next.display.showBattery) View.VISIBLE else View.GONE
            updateHudSampleRegions()
        }
        if (transition.renderChanged) {
            mGalleryView?.applyReaderConfig(next.toRenderConfig())
        }
        if (transition.doublePageChanged) {
            ensureReaderPreviewMetadata()
        }
        if (transition.renderChanged || transition.hudChanged) {
            updateSlider()
            updateProgress()
            updateReaderSidebarData(forceCenter = !mSidebarUserHasScrolled)
        }
    }

    private val useReaderThumbnailSidebarLayout: Boolean
        get() = Settings.layoutReaderThumbnailSidebar

    private val isWebtoonGallery: Boolean
        get() = mGalleryInfo?.isWebtoon == true || mGalleryProvider?.isWebtoon == true

    private fun AlertDialog.applyAmoledBlack() {
        if (Settings.blackDarkTheme && (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) {
            window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
        }
        show()
    }

    private val galleryDetailUrl: String?
        get() {
            val gid: Long
            val token: String
            if (mGalleryInfo != null) {
                gid = mGalleryInfo!!.gid
                token = mGalleryInfo!!.token!!
            } else {
                return null
            }
            return EhUrl.getGalleryDetailUrl(gid, token, 0, false)
        }

    private fun buildProvider(replace: Boolean = false) {
        if (mGalleryProvider != null) {
            if (replace) mGalleryProvider!!.stop() else return
        }
        if (ACTION_EH == mAction) {
            mGalleryInfo?.let { mGalleryProvider = EhGalleryProvider(it) }
        } else if (Intent.ACTION_VIEW == mAction) {
            val uri = mUri
            if (uri != null) {
                if (ContentResolver.SCHEME_CONTENT == uri.scheme) {
                    try {
                        grantUriPermission(
                            BuildConfig.APPLICATION_ID,
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION,
                        )
                    } catch (_: Exception) {
                        Toast.makeText(this, R.string.error_reading_failed, Toast.LENGTH_SHORT).show()
                    }
                }
                val continuation: AtomicReference<Continuation<String>?> = AtomicReference(null)
                mGalleryProvider = ArchiveGalleryProvider(
                    this,
                    mUri!!,
                    flow {
                        if (!dialogShown) {
                            withUIContext {
                                dialogShown = true
                                dialog.run {
                                    applyAmoledBlack()
                                    getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                                        val passwd = builder.text
                                        if (passwd.isEmpty()) {
                                            builder.setError(getString(R.string.passwd_cannot_be_empty))
                                        } else {
                                            continuation.getAndSet(null)?.resume(passwd)
                                        }
                                    }
                                    setOnCancelListener {
                                        finish()
                                    }
                                }
                            }
                        }
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val r = suspendCancellableCoroutine {
                                continuation.set(it)
                                it.invokeOnCancellation { dialog.dismiss() }
                            }
                            emit(r)
                            withUIContext {
                                builder.setError(getString(R.string.passwd_wrong))
                            }
                        }
                    },
                )
            }
        }
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        mAction = intent.action
        mFilename = intent.getStringExtra(KEY_FILENAME)
        mUri = intent.data
        mGalleryInfo = intent.getParcelableExtraCompat(KEY_GALLERY_INFO)
        mInitialReaderPreviews = intent.getGalleryPreviewArrayListExtra(KEY_INITIAL_READER_PREVIEWS)
        mPage = intent.getIntExtra(KEY_PAGE, -1)
        mUserLayoutMode = null
    }

    private fun onInit() {
        handleIntent(intent)
        buildProvider()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
        buildProvider(true)
        mGalleryProvider?.let {
            lifecycleScope.launchIO {
                it.start()
                if (it.awaitReady()) {
                    val startPage = if (mPage < 0) it.awaitStartPage() else 0
                    withUIContext {
                        if (mGalleryProvider === it) {
                            mCurrentIndex = if (mPage >= 0) mPage else startPage
                            setGallery()
                        }
                    }
                }
            }
        }
    }

    private fun onRestore(savedInstanceState: Bundle) {
        mAction = savedInstanceState.getString(KEY_ACTION)
        mFilename = savedInstanceState.getString(KEY_FILENAME)
        mUri = savedInstanceState.getParcelableCompat(KEY_URI)
        mGalleryInfo = savedInstanceState.getParcelableCompat(KEY_GALLERY_INFO)
        mInitialReaderPreviews = savedInstanceState.getGalleryPreviewArrayList(KEY_INITIAL_READER_PREVIEWS)
        mPage = savedInstanceState.getInt(KEY_PAGE, -1)
        mCurrentIndex = savedInstanceState.getInt(KEY_CURRENT_INDEX)
        mUserLayoutMode = if (savedInstanceState.containsKey(KEY_USER_LAYOUT_MODE)) {
            GalleryView.sanitizeLayoutMode(savedInstanceState.getInt(KEY_USER_LAYOUT_MODE))
        } else {
            null
        }
        mRestoredDevHud = if (savedInstanceState.containsKey(KEY_SHOW_DEV_HUD)) {
            savedInstanceState.getBoolean(KEY_SHOW_DEV_HUD)
        } else {
            null
        }
        buildProvider()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_ACTION, mAction)
        outState.putString(KEY_FILENAME, mFilename)
        outState.putParcelable(KEY_URI, mUri)
        if (mGalleryInfo != null) {
            val info = mGalleryInfo
            if (info is GalleryDetail) {
                outState.putParcelable(KEY_GALLERY_INFO, info.galleryInfo)
            } else {
                outState.putParcelable(KEY_GALLERY_INFO, info)
            }
        }
        outState.putInt(KEY_PAGE, mPage)
        outState.putInt(KEY_CURRENT_INDEX, mCurrentIndex)
        mUserLayoutMode?.let { outState.putInt(KEY_USER_LAYOUT_MODE, it) }
        outState.putBoolean(KEY_SHOW_DEV_HUD, mShowDevHud)
    }

    override fun attachBaseContext(newBase: Context) {
        delegate.localNightMode = when (Settings.readTheme) {
            1 -> AppCompatDelegate.MODE_NIGHT_YES
            2 -> AppCompatDelegate.MODE_NIGHT_NO
            else -> Settings.theme
        }
        super.attachBaseContext(newBase)
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        if (Settings.readingFullscreen) {
            window.addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
        }
        super.onCreate(savedInstanceState)
        if (isAtLeastU) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.activity_open_enter, R.anim.activity_open_exit)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.activity_open_enter, R.anim.activity_open_exit)
        }
        if (savedInstanceState == null) {
            onInit()
        } else {
            onRestore(savedInstanceState)
        }
        builder = EditTextDialogBuilder(this, null, getString(R.string.archive_passwd))
        builder.setTitle(getString(R.string.archive_need_passwd))
        builder.setPositiveButton(getString(android.R.string.ok), null)
        dialog = builder.create()
        dialog.setCanceledOnTouchOutside(false)

        mGalleryProvider.let {
            if (it == null) {
                finish()
                return
            }
            initializeGallery()
            lifecycleScope.launchIO {
                it.start()
                if (it.awaitReady()) {
                    val startPage = if (mCurrentIndex == 0 && mPage < 0) it.awaitStartPage() else 0
                    withUIContext {
                        if (mGalleryProvider === it) {
                            if (mCurrentIndex == 0) {
                                mCurrentIndex = if (mPage >= 0) mPage else startPage
                            }
                            setGallery()
                        }
                    }
                }
            }
        }
    }

    private fun initializeGallery() {
        setContentView(if (useReaderThumbnailSidebarLayout) R.layout.activity_gallery_large else R.layout.activity_gallery)
        mGLRootView = ViewUtils.`$$`(this, R.id.gl_root_view) as GLRootView
        mMaskView = ViewUtils.`$$`(this, R.id.mask) as ColorView
        mWarmMaskView = ViewUtils.`$$`(this, R.id.warm_mask) as ColorView
        mClock = ViewUtils.`$$`(this, R.id.clock)
        mProgress = ViewUtils.`$$`(this, R.id.progress) as TextView
        mBattery = ViewUtils.`$$`(this, R.id.battery)
        mSeekBarPanel = ViewUtils.`$$`(this, R.id.seek_bar_panel)
        mGLLoading = ViewUtils.`$$`(this, R.id.gl_loading)
        mLeftText = ViewUtils.`$$`(mSeekBarPanel, R.id.left) as TextView
        mRightText = ViewUtils.`$$`(mSeekBarPanel, R.id.right) as TextView
        mSeekBar = ViewUtils.`$$`(mSeekBarPanel, R.id.seek_bar) as ReversibleSeekBar
        mAutoTransfer = ViewUtils.`$$`(mSeekBarPanel, R.id.auto_transfer) as ImageView
        mClock!!.visibility = if (Settings.showClock) View.VISIBLE else View.GONE
        mProgress!!.visibility = if (Settings.showProgress) View.VISIBLE else View.GONE
        mProgress!!.setOnClickListener { view ->
            if (mReaderSidebarVisible) {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                recenterReaderSidebarToCurrentPage()
            }
        }
        mBattery!!.visibility = if (Settings.showBattery) View.VISIBLE else View.GONE
        mMaskView!!.setOnGenericMotionListener { _: View?, event: MotionEvent ->
            if (mGalleryView == null) {
                return@setOnGenericMotionListener false
            }
            if (event.action == MotionEvent.ACTION_SCROLL) {
                val scroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL) * 300
                val isNext = scroll < 0.0f

                when (mLayoutMode) {
                    GalleryView.LAYOUT_RIGHT_TO_LEFT -> {
                        mGalleryView?.run { if (isNext) pageLeft() else pageRight() }
                    }

                    GalleryView.LAYOUT_LEFT_TO_RIGHT -> {
                        mGalleryView?.run { if (isNext) pageRight() else pageLeft() }
                    }

                    GalleryView.LAYOUT_TOP_TO_BOTTOM -> {
                        mGalleryView?.onScroll(0f, -scroll, 0f, -scroll, 0f, -scroll)
                    }
                }
            }
            false
        }
        mSeekBar!!.setOnSeekBarChangeListener(this)
        mAutoTransfer!!.setOnClickListener { autoTransfer() }
        mReaderContentContainer = findViewById(R.id.reader_content_container)
        mReaderSidebarDivider = findViewById(R.id.reader_sidebar_divider)
        mReaderSidebarContainer = findViewById(R.id.reader_sidebar_container)
        mReaderSidebarToggle = findViewById(R.id.reader_sidebar_toggle)
        val sidebarToggleVisual: View? = findViewById(R.id.reader_sidebar_toggle_visual)
        val sidebarToggleIcon: ImageView? = findViewById(R.id.reader_sidebar_toggle_icon)
        mReaderSidebarScrubBadge = findViewById(R.id.reader_sidebar_scrub_badge)
        mReaderSidebarScrollIndicator = findViewById(R.id.reader_sidebar_scroll_indicator)
        mReaderSidebarRecyclerView = findViewById(R.id.reader_sidebar_list)
        if (mReaderSidebarRecyclerView != null) {
            mReaderSidebarAdapter = ReaderSidebarAdapter(
                this,
                object : ReaderSidebarAdapter.Callbacks {
                    override val galleryView: GalleryView? get() = mGalleryView
                    override val isDoublePageMode: Boolean get() = this@GalleryActivity.isDoublePageMode
                    override val isRTL: Boolean get() = mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT
                    override fun isAdBlocked(index: Int): Boolean = mGalleryProvider?.isAdBlocked(index) == true
                    override fun onPageLongClick(pageIndex: Int) = showPageDialog(pageIndex)
                },
            )
            mReaderSidebarRecyclerView!!.layoutManager = LinearLayoutManager(this)
            mReaderSidebarRecyclerView!!.adapter = mReaderSidebarAdapter
            mReaderSidebarScrollIndicator?.apply {
                bind(mReaderSidebarRecyclerView!!)
                onDragStateChanged = { dragging ->
                    if (dragging) {
                        mSidebarUserHasScrolled = true
                        mSidebarProgrammaticScroll = false
                        mSidebarScrollRunnable?.let {
                            mSidebarScrollHandler.removeCallbacks(it)
                            mReaderSidebarRecyclerView?.removeCallbacks(it)
                        }
                        mSidebarScrollRunnable = null
                    } else {
                        hideReaderSidebarScrubBadge()
                    }
                }
                onScrubPositionChanged = { position, thumbCenterY ->
                    showReaderSidebarScrubBadge(position, thumbCenterY)
                }
            }
            mReaderSidebarVisible = Settings.layoutReaderThumbnailSidebarVisible
            mReaderSidebarDock = ReaderSidebarDock.fromInt(Settings.layoutReaderThumbnailSidebarPosition)
            mReaderSidebarAdapter?.isHorizontalStrip = mReaderSidebarDock.isHorizontalBar
            mReaderSidebarRecyclerView!!.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
                override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                        // User touched sidebar — mark as user scrolled and cancel any pending auto-center
                        mSidebarUserHasScrolled = true
                        mSidebarProgrammaticScroll = false
                        mSidebarScrollRunnable?.let {
                            mSidebarScrollHandler.removeCallbacks(it)
                            rv.removeCallbacks(it)
                        }
                        mSidebarScrollRunnable = null
                    }
                    return false
                }
            })
            mReaderSidebarRecyclerView!!.addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                        // User-initiated scroll gesture
                        mSidebarUserHasScrolled = true
                        mSidebarProgrammaticScroll = false
                        mSidebarUserScrolling = true
                        mSidebarScrollRunnable?.let {
                            mSidebarScrollHandler.removeCallbacks(it)
                            recyclerView.removeCallbacks(it)
                        }
                        mSidebarScrollRunnable = null
                    } else if (newState != RecyclerView.SCROLL_STATE_IDLE) {
                        if (!mSidebarProgrammaticScroll) {
                            mSidebarUserHasScrolled = true
                            mSidebarUserScrolling = true
                            mSidebarScrollRunnable?.let {
                                mSidebarScrollHandler.removeCallbacks(it)
                                recyclerView.removeCallbacks(it)
                            }
                            mSidebarScrollRunnable = null
                        }
                    }
                    if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                        mSidebarUserScrolling = false
                        mSidebarProgrammaticScroll = false
                        mSidebarScrollRunnable?.let {
                            mSidebarScrollHandler.removeCallbacks(it)
                            recyclerView.removeCallbacks(it)
                        }
                        mSidebarScrollRunnable = null
                        if (mSidebarDataPending) {
                            mSidebarDataPending = false
                            val pending = mSidebarPendingPageStarts
                            mSidebarPendingPageStarts = null
                            if (pending != null) {
                                mReaderSidebarPageStarts = pending
                            }
                            mReaderSidebarAdapter?.flushPendingData(pending, mCurrentIndex)
                        } else if (mReaderSidebarAdapter?.hasPendingPreviewUpdate() == true) {
                            mReaderSidebarAdapter?.flushPendingData(null, mCurrentIndex)
                        }
                        // Don't forceCenter on idle — respect user scroll position and avoid jumping to page 1
                        updateReaderSidebarSelection(forceCenter = false)
                        mReaderSidebarAdapter?.restoreVisiblePreviews(recyclerView)
                    }
                }
            })
            mReaderSidebarResizeHandle = findViewById<SidebarResizeHandle>(R.id.reader_sidebar_resize_handle)?.apply {
                subtleIdleHandle = true
                openDialogOnLongClick = true
                isHorizontalDivider = mReaderSidebarDock.isHorizontalBar
                bind(
                    title = R.string.settings_layout_reader_thumbnail_sidebar_width,
                    range = SidebarWidthUtils.READER_MIN_PERCENT..SidebarWidthUtils.READER_MAX_PERCENT,
                    percent = { Settings.layoutReaderThumbnailSidebarWidth + SidebarWidthUtils.READER_MIN_PERCENT },
                    paneWidth = { getReaderSidebarPaneSize() },
                    availableWidth = { getReaderSidebarAvailableAxisSize() },
                    direction = {
                        if (mReaderSidebarDock.isHorizontalBar) {
                            -1
                        } else {
                            val rtl = mReaderSidebarDivider?.layoutDirection == View.LAYOUT_DIRECTION_RTL
                            if ((mReaderSidebarDock == ReaderSidebarDock.RIGHT) != rtl) -1 else 1
                        }
                    },
                    onPreview = { percent ->
                        mReaderSidebarWidthPreview = percent
                        updateReaderSidebarVisibility(animated = false, resizing = true)
                    },
                    onCommit = { percent ->
                        Settings.putLayoutReaderThumbnailSidebarWidth(percent - SidebarWidthUtils.READER_MIN_PERCENT)
                        mReaderSidebarWidthPreview = null
                        updateReaderSidebarVisibility(animated = false, resizing = true)
                        mReaderSidebarRecyclerView?.post {
                            mReaderSidebarRecyclerView?.let { rv -> mReaderSidebarAdapter?.restoreVisiblePreviews(rv) }
                        }
                    },
                )
            }
            mReaderSidebarToggle?.let { toggleView ->
                mReaderSidebarToggleController = ReaderSidebarToggleController(
                    callbacks = object : ReaderSidebarToggleController.Callbacks {
                        override fun getBarSize(): Int = getReaderSidebarPaneSize()
                        override fun getDividerSize(): Int = getReaderSidebarDividerSize()
                        override fun isBarVisible(): Boolean = mReaderSidebarVisible
                        override fun getDock(): ReaderSidebarDock = mReaderSidebarDock
                        override fun getClosedBottomInset(): Int = mReaderSidebarBottomInset
                        override fun getRestAlpha(visible: Boolean): Float = getReaderSidebarToggleRestAlpha(visible)
                        override fun onDragProgress(openProgress: Float) = onReaderSidebarDragProgress(openProgress)
                        override fun onCommitToggle(targetVisible: Boolean) = setReaderSidebarVisible(targetVisible)
                        override fun onCancelDrag() = cancelReaderSidebarDrag()
                        override fun onCommitDockChange(targetDock: ReaderSidebarDock) = switchReaderSidebarDock(targetDock)
                        override fun onRecenterCurrentPage() = recenterReaderSidebarToCurrentPage()
                    },
                ).apply {
                    attach(toggleView, sidebarToggleVisual, sidebarToggleIcon)
                }
            }
            updateReaderSidebarVisibility(animated = false, showHiddenIndicator = !mReaderSidebarVisible)
            updateReaderSidebarData(forceCenter = true)
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        insetsController = WindowCompat.getInsetsController(window, window.decorView)
        if (Settings.readingFullscreen) {
            insetsController!!.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insetsController!!.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            insetsController!!.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            insetsController!!.show(WindowInsetsCompat.Type.systemBars())
        }
        val night = resources.configuration.isNight()
        insetsController!!.isAppearanceLightStatusBars = !night

        // Cutout
        if (isAtLeastP) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val galleryHeader = findViewById<GalleryHeader>(R.id.gallery_header)
        mGalleryHeader = galleryHeader
        ViewCompat.setOnApplyWindowInsetsListener(galleryHeader) { _: View?, insets: WindowInsetsCompat ->
            if (!Settings.readingFullscreen) {
                galleryHeader.setTopInsets(insets.getInsets(WindowInsetsCompat.Type.statusBars()).top)
            } else {
                galleryHeader.setDisplayCutout(insets.displayCutout)
            }
            insets
        }
        // Adapt each HUD widget's foreground to whatever is rendered directly
        // underneath it, sampled live from the GL surface on the render thread.
        val hudLayoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateHudSampleRegions()
        }
        galleryHeader.addOnLayoutChangeListener(hudLayoutListener)
        mGLRootView?.addOnLayoutChangeListener(hudLayoutListener)
        mReaderSidebarContainer?.let { container ->
            val basePaddingLeft = container.paddingLeft
            val basePaddingRight = container.paddingRight
            val listView = mReaderSidebarRecyclerView
            val baseListLeft = listView?.paddingLeft ?: 0
            val baseListRight = listView?.paddingRight ?: 0
            val baseListTop = listView?.paddingTop ?: 0
            val baseListBottom = listView?.paddingBottom ?: 0
            val indicator = mReaderSidebarScrollIndicator
            val baseIndicatorMargin = (12f * resources.displayMetrics.density).toInt()
            ViewCompat.setOnApplyWindowInsetsListener(container) { v, insets ->
                val statusAndCutout = insets.getInsets(
                    WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout(),
                )
                val navAndGestures = insets.getInsets(
                    WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.mandatorySystemGestures(),
                )
                val bottomInset = navAndGestures.bottom
                val barBottomInset = if (Settings.readingFullscreen) {
                    0
                } else {
                    insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                }
                val bottomInsetChanged = mReaderSidebarBottomInset != barBottomInset
                mReaderSidebarBottomInset = barBottomInset
                if (mReaderSidebarDock.isHorizontalBar) {
                    v.updatePadding(
                        left = basePaddingLeft,
                        right = basePaddingRight,
                        bottom = barBottomInset,
                    )
                    val horizontalPad = (8f * resources.displayMetrics.density).toInt()
                    listView?.updatePadding(
                        left = horizontalPad + statusAndCutout.left,
                        right = horizontalPad + statusAndCutout.right,
                        top = baseListTop,
                        bottom = baseListTop,
                    )
                    (indicator?.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                        val newStart = baseIndicatorMargin + statusAndCutout.left
                        val newEnd = baseIndicatorMargin + statusAndCutout.right
                        if (lp.marginStart != newStart || lp.marginEnd != newEnd || lp.topMargin != 0 || lp.bottomMargin != 0) {
                            lp.marginStart = newStart
                            lp.marginEnd = newEnd
                            lp.topMargin = 0
                            lp.bottomMargin = 0
                            indicator.layoutParams = lp
                        }
                    }
                    if (bottomInsetChanged) {
                        updateReaderSidebarVisibility(animated = false)
                    }
                } else {
                    val topInset = if (Settings.readingFullscreen) {
                        computeSidebarCutoutTop(insets.displayCutout)
                    } else {
                        statusAndCutout.top
                    }
                    val onRight = mReaderSidebarDock == ReaderSidebarDock.RIGHT
                    v.updatePadding(
                        left = basePaddingLeft + if (!onRight) statusAndCutout.left else 0,
                        right = basePaddingRight + if (onRight) statusAndCutout.right else 0,
                        bottom = 0,
                    )
                    listView?.updatePadding(
                        left = baseListLeft,
                        right = baseListRight,
                        top = baseListTop + topInset,
                        bottom = baseListBottom + bottomInset,
                    )
                    (indicator?.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                        val newTop = baseIndicatorMargin + topInset
                        val newBottom = baseIndicatorMargin + bottomInset
                        if (lp.topMargin != newTop || lp.bottomMargin != newBottom || lp.marginStart != 0 || lp.marginEnd != 0) {
                            lp.marginStart = 0
                            lp.marginEnd = 0
                            lp.topMargin = newTop
                            lp.bottomMargin = newBottom
                            indicator.layoutParams = lp
                        }
                    }
                }
                insets
            }
        }

        // Screen lightness
        setScreenLightness(Settings.customScreenLightness, Settings.screenLightness)
        setWarmTint(Settings.warmTint, Settings.warmTintStrength)

        // Update keep screen on
        if (Settings.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        // Orientation
        requestedOrientation = when (Settings.screenRotation) {
            0 -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            3 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }

        // Guide
        if (Settings.guideGallery) {
            val mainLayout = ViewUtils.`$$`(this, R.id.main) as FrameLayout
            mainLayout.addView(GalleryGuideView(this))
        }
    }

    private fun setGallery() {
        if (mGalleryProvider?.isReady != true) return

        // TODO: Not well place to call it
        dialog.dismiss()

        mGLLoading?.visibility = View.GONE
        mGLRootView?.visibility = View.VISIBLE
        // Get start page
        if (mCurrentIndex == 0 && mPage >= 0) mCurrentIndex = mPage
        mGalleryAdapter = GalleryAdapter(mGLRootView!!, mGalleryProvider!!)
        resetReaderPreviewState()
        val resources = resources
        mShowDevHud = mRestoredDevHud ?: Settings.developerMode
        mRestoredDevHud = null
        val initialSnapshot = mReaderConfigResolver.sync(
            context = buildReaderContext(),
            showDevHud = mShowDevHud,
            previous = null,
        ).snapshot
        mCurrentReaderSnapshot = initialSnapshot
        mUserLayoutMode = initialSnapshot.sessionLayoutMode
        applyScreenRotation(initialSnapshot.layout.screenRotation)
        mTurnPageIntervalVal = initialSnapshot.controls.turnPageInterval
        mGalleryView = GalleryView.Builder(this, mGalleryAdapter!!)
            .setListener(this)
            .setLayoutMode(initialSnapshot.layout.readingDirection)
            .setScaleMode(initialSnapshot.layout.pageScaling)
            .setStartPosition(initialSnapshot.layout.startPosition)
            .setStartPage(mCurrentIndex)
            .setDoublePageMode(initialSnapshot.effectiveDoublePageMode)
            .setDoublePageOffset(initialSnapshot.layout.doublePageOffset)
            .setDoublePageGap(initialSnapshot.doublePageGapPx)
            .setSpreadPages(mSpreadPages)
            .setBackgroundColor(theme.resolveColor(android.R.attr.colorBackground))
            .setPagerInterval(initialSnapshot.pagerIntervalPx)
            .setColorFilterMode(initialSnapshot.display.colorFilter)
            .setDisablePageAnimation(initialSnapshot.controls.disablePageAnimation)
            .setScrollInterval(initialSnapshot.scrollIntervalPx)
            .setPageMinHeight(resources.getDimensionPixelOffset(R.dimen.gallery_page_min_height))
            .setPageInfoInterval(resources.getDimensionPixelOffset(R.dimen.gallery_page_info_interval))
            .setProgressColor(ResourcesUtils.getAttrColor(this, androidx.appcompat.R.attr.colorPrimary))
            .setProgressSize(resources.getDimensionPixelOffset(R.dimen.gallery_progress_size))
            .setPageTextColor(theme.resolveColor(android.R.attr.textColorSecondary))
            .setPageTextSize(resources.getDimensionPixelOffset(R.dimen.gallery_page_text_size))
            .setPageTextTypeface(Typeface.DEFAULT)
            .setErrorTextColor(this@GalleryActivity.getColor(R.color.red_500))
            .setErrorTextSize(resources.getDimensionPixelOffset(R.dimen.gallery_error_text_size))
            .setEmptyString(resources.getString(R.string.error_empty))
            .build()
        setupDevHudOverlay()
        mGLRootView!!.setContentPane(mGalleryView)
        mGalleryProvider!!.setListener(mGalleryAdapter)
        mGalleryProvider!!.setGLRoot(mGLRootView!!)
        if (mGalleryView != null) {
            mLayoutMode = mGalleryView!!.layoutMode
        }
        mSize = mGalleryProvider!!.size
        mGalleryView?.setSpreadPages(mSpreadPages)
        updateSlider()
        updateProgress()
        updateReaderSidebarData(forceCenter = true)
        ensureReaderPreviewMetadata()
    }

    private fun shouldLoadReaderPreviewMetadata(): Boolean = mAction == ACTION_EH && (mReaderSidebarRecyclerView != null || isDoublePageMode)

    private fun ensureReaderPreviewMetadata() {
        if (!shouldLoadReaderPreviewMetadata() || mReaderPreviewMetadataRequested) {
            return
        }
        mReaderPreviewMetadataRequested = true
        loadReaderPreviewMetadata()
    }

    private fun pageTurn(isPrevious: Boolean) {
        val isRTL = mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT
        if (isPrevious xor isRTL) {
            mGalleryView?.pageLeft()
        } else {
            mGalleryView?.pageRight()
        }
    }

    private fun autoTransfer() {
        if (mAutoTransferJob == null && mCurrentIndex + 1 != mSize) {
            startAutoTransfer()
        } else {
            stopAutoTransfer()
        }
    }

    private fun startAutoTransfer() {
        mAutoTransfer?.setImageResource(R.drawable.v_pause_x24)
        mAutoTransferJob = lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(mTurnPageIntervalVal.coerceAtLeast(1) * 1000L)
                    if (mCurrentIndex + 1 >= mSize) {
                        stopAutoTransfer()
                        break
                    }
                    pageTurn(false)
                }
            }
        }
    }

    private fun stopAutoTransfer() {
        mAutoTransfer?.setImageResource(R.drawable.v_play_x24)
        mAutoTransferJob?.cancel()
        mAutoTransferJob = null
    }

    override fun finish() {
        super.finish()
        if (!isAtLeastU) {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.activity_close_enter, R.anim.activity_close_exit)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mAutoTransferJob?.cancel()
        mPendingHudLights = null
        SimpleHandler.getInstance().removeCallbacks(mApplyHudColorsRunnable)
        mGLRootView?.setTopStripLightListener(null, null)
        mGLRootView?.setContentPane(null)
        mGLRootView = null
        mGalleryHeader = null
        mGalleryView = null
        if (mGalleryAdapter != null) {
            mGalleryAdapter!!.clearUploader()
            mGalleryAdapter = null
        }
        if (mGalleryProvider != null) {
            mGalleryProvider!!.setListener(null)
            mGalleryProvider!!.stop()
            mGalleryProvider = null
        }
        mDevHudOverlay?.stop()
        mDevHudOverlay = null
        mMaskView = null
        mClock = null
        mProgress = null
        mBattery = null
        mSeekBarPanel = null
        mGLLoading = null
        mReaderSidebarPreviewJob?.cancel()
        mReaderSidebarPreviewJob = null
        mSidebarScrollRunnable?.let { mSidebarScrollHandler.removeCallbacks(it) }
        mSidebarScrollHandler.removeCallbacksAndMessages(null)
        mSidebarAnimator?.cancel()
        mSidebarAnimator = null
        mSeekBarPanelAnimator?.cancel()
        mSeekBarPanelAnimator = null
        if (::dialog.isInitialized && dialog.isShowing) {
            dialog.dismiss()
        }
        mReaderSidebarToggleController?.release()
        mReaderSidebarToggleController = null
        mReaderSidebarResizeHandle = null
        mReaderSidebarScrubBadge?.animate()?.cancel()
        mReaderSidebarContainer?.animate()?.cancel()
        mReaderSidebarDivider?.animate()?.cancel()
        mReaderSidebarContainer = null
        mReaderSidebarDivider = null
        mReaderSidebarToggle = null
        mReaderSidebarScrubBadge = null
        mReaderSidebarScrollIndicator = null
        mReaderSidebarRecyclerView?.adapter = null
        mReaderSidebarRecyclerView?.recycledViewPool?.clear()
        mReaderSidebarRecyclerView = null
        mReaderSidebarAdapter = null
        mReaderSidebarPreviewMap.clear()
        mLeftText = null
        mRightText = null
        mSeekBar = null
        mAutoTransfer = null
        mAutoTransferJob = null
        SimpleHandler.getInstance().removeCallbacks(mHideSliderRunnable)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        mGalleryProvider?.onTrimMemory(level)
    }

    override fun onPause() {
        super.onPause()
        mDevHudOverlay?.stop()
        mGLRootView?.onPause()
    }

    override fun onResume() {
        super.onResume()
        mGLRootView?.onResume()
        if (Settings.developerMode && mShowDevHud) {
            mDevHudOverlay?.start()
        }
        mReaderSidebarRecyclerView?.let { rv ->
            rv.post { mReaderSidebarAdapter?.restoreVisiblePreviews(rv) }
        }
        syncReaderConfig()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (mReaderSidebarContainer != null) {
            updateReaderSidebarVisibility(animated = false)
        }
        syncReaderConfig(newConfig.orientation)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        mGalleryView ?: return super.onKeyDown(keyCode, event)

        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (!Settings.volumePage) {
                    false
                } else {
                    val isPrevious = Settings.reverseVolumePage.xor(keyCode == KeyEvent.KEYCODE_VOLUME_UP)
                    val shouldTurn = event.repeatCount % (Settings.volumePageInterval + 1) == 0

                    if (shouldTurn) pageTurn(isPrevious)
                    true
                }
            }

            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_UP -> pageTurn(true).let { true }

            KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_DOWN -> pageTurn(false).let { true }

            KeyEvent.KEYCODE_DPAD_LEFT -> mGalleryView!!.pageLeft().let { true }

            KeyEvent.KEYCODE_DPAD_RIGHT -> mGalleryView!!.pageRight().let { true }

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MENU -> {
                onTapMenuArea()
                true
            }

            else -> false
        } ||
            super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        // Check volume
        if (Settings.volumePage) {
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                keyCode == KeyEvent.KEYCODE_VOLUME_UP
            ) {
                return true
            }
        }

        // Check keyboard and Dpad
        return if (keyCode == KeyEvent.KEYCODE_PAGE_UP ||
            keyCode == KeyEvent.KEYCODE_PAGE_DOWN ||
            keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
            keyCode == KeyEvent.KEYCODE_DPAD_UP ||
            keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
            keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
            keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_SPACE ||
            keyCode == KeyEvent.KEYCODE_MENU
        ) {
            true
        } else {
            super.onKeyUp(keyCode, event)
        }
    }

    /**
     * Updates the GL sampling regions to match the currently visible HUD
     * widgets inside [mGalleryHeader], skipping sampling altogether when
     * the GL surface or all HUD widgets are hidden.
     */
    private fun updateHudSampleRegions() {
        val glRootView = mGLRootView ?: return
        val header = mGalleryHeader ?: return
        if (!glRootView.isVisible || glRootView.width <= 0 || glRootView.height <= 0) {
            glRootView.setTopStripLightListener(null, null)
            return
        }
        val offsetX = header.left - glRootView.left
        val offsetY = header.top - glRootView.top
        val regions = arrayOf(
            hudChildSampleRect(mClock, offsetX, offsetY),
            hudChildSampleRect(mProgress, offsetX, offsetY),
            hudChildSampleRect(mBattery, offsetX, offsetY),
        )
        if (regions.all { it == null }) {
            glRootView.setTopStripLightListener(null, null)
            return
        }
        glRootView.setTopStripLightListener(mTopStripLightListener, regions)
    }

    private fun hudChildSampleRect(view: View?, offsetX: Int, offsetY: Int): Rect? {
        if (view == null || !view.isVisible || view.width <= 0 || view.height <= 0) {
            return null
        }
        val top = view.top + offsetY
        val bottom = view.bottom + offsetY
        val height = bottom - top
        val bandTop: Int
        val bandBottom: Int
        if (height > HUD_SAMPLE_BAND_MAX_HEIGHT) {
            val center = (top + bottom) / 2
            bandTop = center - HUD_SAMPLE_BAND_MAX_HEIGHT / 2
            bandBottom = bandTop + HUD_SAMPLE_BAND_MAX_HEIGHT
        } else {
            bandTop = top
            bandBottom = bottom
        }
        return Rect(
            view.left + offsetX,
            bandTop,
            view.right + offsetX,
            bandBottom,
        )
    }

    /**
     * Applies the HUD foreground for a light or dark strip underneath each
     * header widget, as reported by the render thread's live sampling of
     * the rendered pixels (see GLRootView.setTopStripLightListener): dark
     * foreground over light content, white over dark content, like the
     * system status bar adapting to the wallpaper. Nothing is drawn
     * behind the text.
     */
    private fun applyPendingHudColors() {
        if (isFinishing || isDestroyed) return
        val lights = mPendingHudLights ?: return
        applyHudSlotColor(HUD_SLOT_CLOCK, lights.getOrNull(HUD_SLOT_CLOCK)) {
            (mClock as? TextView)?.setTextColor(it)
        }
        applyHudSlotColor(HUD_SLOT_PROGRESS, lights.getOrNull(HUD_SLOT_PROGRESS)) {
            mProgress?.setTextColor(it)
        }
        applyHudSlotColor(HUD_SLOT_BATTERY, lights.getOrNull(HUD_SLOT_BATTERY)) {
            (mBattery as? BatteryView)?.setColor(it)
        }
    }

    private inline fun applyHudSlotColor(slot: Int, light: Boolean?, apply: (Int) -> Unit) {
        light ?: return
        val color = if (light) HUD_COLOR_ON_LIGHT else HUD_COLOR_ON_DARK
        if (color != mHudColors[slot]) {
            mHudColors[slot] = color
            apply(color)
        }
    }

    @SuppressLint("SetTextI18n")
    private fun updateProgress() {
        if (mCurrentIndex + 1 == mSize) autoTransfer()
        if (mSize <= 0 || mCurrentIndex < 0) {
            mProgress?.text = null
            return
        }
        val range = getPageRange(mCurrentIndex)
        mProgress?.text = "$range/$mSize"
    }

    private fun getPageRange(index: Int): String {
        val alignedIndex = mGalleryView?.getPagePairStart(index) ?: index
        val count = getStablePagePairSize(alignedIndex)
        return if (count > 1) {
            "${alignedIndex + 1}-${alignedIndex + 2}"
        } else {
            (alignedIndex + 1).toString()
        }
    }

    @SuppressLint("SetTextI18n")
    private fun updateSlider() {
        if (mSeekBar == null || mRightText == null || mLeftText == null || mSize <= 0 || mCurrentIndex < 0) {
            return
        }
        val start: TextView
        val end: TextView
        if (mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT) {
            start = mRightText!!
            end = mLeftText!!
            mSeekBar!!.setReverse(true)
        } else {
            start = mLeftText!!
            end = mRightText!!
            mSeekBar!!.setReverse(false)
        }
        start.text = getPageRange(mCurrentIndex)
        end.text = mSize.toString()
        mSeekBar!!.max = mSize - 1
        mSeekBar!!.progress = mCurrentIndex
    }

    private fun buildReaderSidebarPageStarts(): List<Int> {
        if (mSize <= 0) {
            return emptyList()
        }
        val result = ArrayList<Int>()
        var index = 0
        while (index < mSize) {
            result.add(index)
            val pairSize = getStablePagePairSize(index).coerceAtLeast(1)
            index += pairSize
        }
        return result
    }

    private fun resetReaderPreviewState() {
        mReaderSidebarPreviewMap.clear()
        mSpreadPages.clear()
        mReaderPreviewMetadataRequested = false
        mReaderSidebarPageStarts = emptyList()
        mergeInitialReaderPreviews()
    }

    private fun mergeInitialReaderPreviews() {
        val previews = mInitialReaderPreviews ?: return
        previews.forEach { preview ->
            if (preview.position >= 0) {
                mReaderSidebarPreviewMap[preview.position] = preview
                updateSpreadPage(preview)
            }
        }
    }

    private fun getStablePagePairSize(index: Int): Int {
        val galleryView = mGalleryView ?: return 1
        val pairSize = galleryView.getPagePairSize(index)
        if (!isDoublePageMode || pairSize <= 1) {
            return 1
        }
        // When preview metadata is not yet loaded, trust GalleryView's slot-based
        // pairing (all pages assumed paired unless doublePageOffset applies).
        // Once metadata arrives, downgrade to single if either page is a spread.
        val currentPreview = mReaderSidebarPreviewMap[index]
        val secondIndex = index + 1
        if (secondIndex >= mSize) {
            return 1
        }
        if (currentPreview?.hasPreviewAspect() == true && currentPreview.previewWidth > currentPreview.previewHeight) {
            return 1
        }
        val secondPreview = mReaderSidebarPreviewMap[secondIndex]
        if (secondPreview?.hasPreviewAspect() == true && secondPreview.previewWidth > secondPreview.previewHeight) {
            return 1
        }
        return pairSize
    }

    @Suppress("DEPRECATION")
    private fun Intent.getGalleryPreviewArrayListExtra(key: String): ArrayList<GalleryPreview>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        getParcelableArrayListExtra(key, GalleryPreview::class.java)
    } else {
        getParcelableArrayListExtra(key)
    }

    @Suppress("DEPRECATION")
    private fun Bundle.getGalleryPreviewArrayList(key: String): ArrayList<GalleryPreview>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        getParcelableArrayList(key, GalleryPreview::class.java)
    } else {
        getParcelableArrayList(key)
    }

    private fun updateReaderSidebarData(forceCenter: Boolean = false) {
        syncReaderSidebarLayoutDirection()
        val pageStarts = buildReaderSidebarPageStarts()
        val deferred = mReaderSidebarAdapter?.updateData(mSize, mReaderSidebarPreviewMap, pageStarts, mSidebarUserScrolling, mCurrentIndex) ?: false
        if (deferred) {
            mSidebarDataPending = true
            mSidebarPendingPageStarts = pageStarts
        } else {
            mSidebarDataPending = false
            mSidebarPendingPageStarts = null
            mReaderSidebarPageStarts = pageStarts
        }
        updateReaderSidebarSelection(forceCenter)
    }

    private fun refreshReaderSidebarStructure(forceCenter: Boolean = false) {
        val pageStarts = buildReaderSidebarPageStarts()
        if (pageStarts != mReaderSidebarPageStarts) {
            val deferred = mReaderSidebarAdapter?.updateData(mSize, mReaderSidebarPreviewMap, pageStarts, mSidebarUserScrolling, mCurrentIndex) ?: false
            if (deferred) {
                mSidebarDataPending = true
                mSidebarPendingPageStarts = pageStarts
            } else {
                mSidebarDataPending = false
                mSidebarPendingPageStarts = null
                mReaderSidebarPageStarts = pageStarts
            }
        }
        updateReaderSidebarSelection(forceCenter)
    }

    private fun updateReaderSidebarSelection(forceCenter: Boolean = true) {
        val adapter = mReaderSidebarAdapter ?: return
        val galleryView = mGalleryView
        val alignedIndex = galleryView?.getPagePairStart(mCurrentIndex) ?: mCurrentIndex
        adapter.updateCurrentIndex(alignedIndex)
        if (!mReaderSidebarVisible || !forceCenter || mSidebarUserScrolling || mSidebarUserHasScrolled) {
            return
        }
        val targetPosition = adapter.getCurrentAdapterPosition()
        if (targetPosition < 0) {
            return
        }
        val recyclerView = mReaderSidebarRecyclerView ?: return
        val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return

        // If the target page is already visible, don't auto-scroll — respect user's scroll position
        val firstVisible = layoutManager.findFirstVisibleItemPosition()
        val lastVisible = layoutManager.findLastVisibleItemPosition()
        if (firstVisible != RecyclerView.NO_POSITION && lastVisible != RecyclerView.NO_POSITION &&
            targetPosition in firstVisible..lastVisible
        ) {
            return
        }

        // RecyclerView hasn't laid out yet — pre-scroll to position and schedule centered alignment after layout
        if (firstVisible == RecyclerView.NO_POSITION) {
            layoutManager.scrollToPosition(targetPosition)
            mSidebarScrollRunnable?.let {
                mSidebarScrollHandler.removeCallbacks(it)
                recyclerView.removeCallbacks(it)
            }
            val initRunnable = Runnable {
                if (mReaderSidebarVisible && !mSidebarUserScrolling && !mSidebarUserHasScrolled) {
                    updateReaderSidebarSelection(forceCenter = true)
                }
            }
            mSidebarScrollRunnable = initRunnable
            recyclerView.post(initRunnable)
            return
        }

        val distance = if (targetPosition < firstVisible) {
            firstVisible - targetPosition
        } else {
            targetPosition - lastVisible
        }

        // When the distance is large, smooth scrolling through hundreds of items takes seconds
        // and floods layout/binding. Jump directly to the centered position instead.
        if (distance > 8) {
            mSidebarScrollRunnable?.let { mSidebarScrollHandler.removeCallbacks(it) }
            recyclerView.stopScroll()
            mSidebarProgrammaticScroll = false
            val child = layoutManager.getChildAt(0)
            val horizontal = layoutManager.orientation == RecyclerView.HORIZONTAL
            val itemExtent = (if (horizontal) child?.width else child?.height)?.takeIf { it > 0 } ?: 0
            val containerExtent = if (horizontal) recyclerView.width else recyclerView.height
            val targetOffset = if (itemExtent > 0) {
                (containerExtent - itemExtent) / 2
            } else {
                0
            }
            layoutManager.scrollToPositionWithOffset(targetPosition, targetOffset.coerceAtLeast(0))
            return
        }

        // Debounce: cancel pending scroll
        mSidebarScrollRunnable?.let { mSidebarScrollHandler.removeCallbacks(it) }

        val scrollRunnable = Runnable {
            mSidebarProgrammaticScroll = true
            val smoothScroller = object : LinearSmoothScroller(recyclerView.context) {
                override fun getVerticalSnapPreference() = SNAP_TO_START
                override fun getHorizontalSnapPreference() = SNAP_TO_START
                override fun calculateDtToFit(
                    viewStart: Int,
                    viewEnd: Int,
                    boxStart: Int,
                    boxEnd: Int,
                    snapPreference: Int,
                ): Int {
                    val viewMid = (viewStart + viewEnd) / 2
                    val boxMid = (boxStart + boxEnd) / 2
                    return boxMid - viewMid
                }
            }
            smoothScroller.targetPosition = targetPosition
            layoutManager.startSmoothScroll(smoothScroller)
        }

        mSidebarScrollRunnable = scrollRunnable
        mSidebarScrollHandler.postDelayed(scrollRunnable, SIDEBAR_SCROLL_DEBOUNCE_MS)
    }

    private fun loadReaderPreviewMetadata() {
        if (mAction != ACTION_EH) {
            return
        }
        val galleryInfo = mGalleryInfo ?: return
        val token = galleryInfo.token ?: return
        // Always fetch fresh preview metadata from API, even if disk cache was loaded.
        // Disk cache URLs have timed tokens that expire, causing stale URL failures.
        // Capture on UI thread to avoid reading mutable fields from IO
        val snapshotCurrentIndex = mCurrentIndex
        val snapshotSize = mSize
        mReaderSidebarPreviewJob?.cancel()
        mReaderSidebarPreviewJob = lifecycleScope.launchIO {
            // Load disk cache first asynchronously to display immediately without blocking UI thread
            val cached = loadReaderPreviewCache(galleryInfo.gid, token)
            if (!cached.isNullOrEmpty()) {
                withUIContext {
                    var cachedChanged = false
                    cached.forEach { (_, preview) ->
                        if (preview.position >= 0 && preview.position !in mReaderSidebarPreviewMap) {
                            mReaderSidebarPreviewMap[preview.position] = preview
                            if (updateSpreadPage(preview)) {
                                cachedChanged = true
                            }
                        }
                    }
                    if (cachedChanged) {
                        applySpreadPages()
                    }
                    updateReaderSidebarData()
                }
            }

            runSuspendCatching {
                val first = EhEngine.getPreviewSet(EhUrl.getGalleryDetailUrl(galleryInfo.gid, token, 0, false))
                val totalPreviewPages = first.second
                val previewPerPage = first.first.size()
                withUIContext {
                    val firstChanged = mergeReaderPreviewSet(first.first)
                    if (firstChanged) {
                        applySpreadPages()
                    }
                    updateReaderSidebarData()
                }
                // Load pages near current index first, then expand outward
                val currentPage = snapshotCurrentIndex.coerceIn(0, (snapshotSize - 1).coerceAtLeast(0))
                val currentPagePreviewPage = if (previewPerPage > 0) {
                    (currentPage / previewPerPage).coerceIn(0, totalPreviewPages - 1)
                } else {
                    0
                }
                val priorityPages = mutableListOf<Int>()
                if (currentPagePreviewPage > 0) {
                    priorityPages.add(currentPagePreviewPage)
                }
                for (offset in 1 until totalPreviewPages) {
                    val after = currentPagePreviewPage + offset
                    val before = currentPagePreviewPage - offset
                    if (after < totalPreviewPages) priorityPages.add(after)
                    if (before >= 1) priorityPages.add(before)
                    if (after >= totalPreviewPages && before < 1) break
                }
                for (page in 1 until totalPreviewPages) {
                    if (page !in priorityPages) priorityPages.add(page)
                }
                // Fetch pages in parallel batches to speed up fresh URL delivery
                supervisorScope {
                    priorityPages.chunked(3).forEach { batch ->
                        val deferreds = batch.map { page ->
                            async {
                                page to runSuspendCatching {
                                    EhEngine.getPreviewSet(EhUrl.getGalleryDetailUrl(galleryInfo.gid, token, page, false))
                                }.getOrNull()
                            }
                        }
                        deferreds.forEach { deferred ->
                            val (page, result) = deferred.await()
                            if (result != null) {
                                withUIContext {
                                    currentCoroutineContext().ensureActive()
                                    val changed = mergeReaderPreviewSet(result.first)
                                    if (changed) {
                                        applySpreadPages()
                                    }
                                    updateReaderSidebarData()
                                }
                            }
                        }
                        delay(100L)
                    }
                }
                val snapshot = withUIContext { mReaderSidebarPreviewMap.toMap() }
                saveReaderPreviewCache(galleryInfo.gid, token, snapshot)
            }.onFailure {
                it.printStackTrace()
                val local = LocalGalleryPreviews.loadPage(
                    gid = galleryInfo.gid,
                    page = 0,
                    pageSize = snapshotSize.coerceAtLeast(1),
                )
                if (local != null) {
                    withUIContext {
                        currentCoroutineContext().ensureActive()
                        var localChanged = false
                        local.previews.forEach { preview ->
                            if (preview.position !in mReaderSidebarPreviewMap) {
                                mReaderSidebarPreviewMap[preview.position] = preview
                                localChanged = true
                            }
                        }
                        if (localChanged) {
                            updateReaderSidebarData()
                        }
                    }
                }
            }
        }
    }

    private fun mergeReaderPreviewSet(previewSet: com.hippo.ehviewer.client.data.PreviewSet): Boolean {
        val galleryInfo = mGalleryInfo ?: return false
        var spreadChanged = false
        for (i in 0 until previewSet.size()) {
            val preview = previewSet.getGalleryPreview(galleryInfo.gid, i)
            mReaderSidebarPreviewMap[preview.position] = preview
            if (updateSpreadPage(preview)) {
                spreadChanged = true
            }
        }
        return spreadChanged
    }

    private fun updateSpreadPage(preview: GalleryPreview): Boolean {
        if (!preview.hasPreviewAspect() || preview.position < 0) {
            return false
        }
        val isSpread = preview.previewWidth > preview.previewHeight
        val oldValue = mSpreadPages.get(preview.position)
        if (oldValue == isSpread) {
            return false
        }
        mSpreadPages.set(preview.position, isSpread)
        return true
    }

    private fun applySpreadPages() {
        mGalleryView?.setSpreadPages(mSpreadPages)
    }

    private fun getReaderSidebarDividerSize(): Int = (12f * resources.displayMetrics.density).toInt()

    private fun getReaderSidebarPaneSize(): Int {
        val percent = mReaderSidebarWidthPreview ?: (Settings.layoutReaderThumbnailSidebarWidth + SidebarWidthUtils.READER_MIN_PERCENT)
        val dividerSize = getReaderSidebarDividerSize()
        if (mReaderSidebarDock.isHorizontalBar) {
            val baseHeight = getReaderSidebarAvailableHeight()
            val minHeightPx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                READER_SIDEBAR_MIN_BOTTOM_HEIGHT_DP.toFloat(),
                resources.displayMetrics,
            ).toInt()
            val minContentHeightPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 200f, resources.displayMetrics).toInt()
            val usableHeight = (baseHeight - mReaderSidebarBottomInset).coerceAtLeast(minHeightPx)
            return SidebarWidthUtils.paneWidth(usableHeight, percent, minHeightPx, minContentHeightPx, dividerSize) + mReaderSidebarBottomInset
        }
        val baseWidth = getReaderSidebarAvailableWidth()
        val minWidthPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            READER_SIDEBAR_MIN_WIDTH_DP.toFloat(),
            resources.displayMetrics,
        ).toInt()
        val minContentWidthPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 160f, resources.displayMetrics).toInt()
        return SidebarWidthUtils.paneWidth(baseWidth, percent, minWidthPx, minContentWidthPx, dividerSize)
    }

    private fun getReaderSidebarAvailableAxisSize(): Int = if (mReaderSidebarDock.isHorizontalBar) getReaderSidebarAvailableHeight() else getReaderSidebarAvailableWidth()

    private fun getReaderSidebarAvailableWidth(): Int {
        val rootWidth = findViewById<View>(R.id.main)?.width ?: 0
        if (rootWidth > 0) return rootWidth
        val parentWidth = (mReaderContentContainer?.parent as? View)?.width ?: 0
        if (parentWidth > 0) return parentWidth
        val windowWidth = window.decorView.width
        if (windowWidth > 0) return windowWidth
        return resources.displayMetrics.widthPixels
    }

    private fun getReaderSidebarAvailableHeight(): Int {
        val rootHeight = findViewById<View>(R.id.main)?.height ?: 0
        if (rootHeight > 0) return rootHeight
        val parentHeight = (mReaderContentContainer?.parent as? View)?.height ?: 0
        if (parentHeight > 0) return parentHeight
        val windowHeight = window.decorView.height
        if (windowHeight > 0) return windowHeight
        return resources.displayMetrics.heightPixels
    }

    private fun setReaderSidebarVisible(visible: Boolean) {
        if (mReaderSidebarRecyclerView == null || mReaderSidebarVisible == visible) {
            return
        }
        if (visible && mReaderSidebarDock == ReaderSidebarDock.BOTTOM &&
            (mSeekBarPanelShown || mSeekBarPanel?.isVisible == true)
        ) {
            SimpleHandler.getInstance().removeCallbacks(mHideSliderRunnable)
            mSeekBarPanel?.let { hideSlider(it) }
        }
        mReaderSidebarVisible = visible
        Settings.putLayoutReaderThumbnailSidebarVisible(mReaderSidebarVisible)
        updateReaderSidebarVisibility(showHiddenIndicator = !mReaderSidebarVisible)
        if (BuildConfig.DEBUG) {
            Log.d(TAG_EH_TEST, "reader_sidebar visible=$mReaderSidebarVisible")
        }
    }

    private fun onReaderSidebarDragProgress(openProgress: Float) {
        val sidebarContainer = mReaderSidebarContainer ?: return
        val barSize = getReaderSidebarPaneSize()
        val clamped = openProgress.coerceIn(0f, 1f)
        if (clamped > 0f && !sidebarContainer.isVisible) {
            sidebarContainer.isVisible = true
            mReaderSidebarDivider?.isVisible = true
        }
        if (mReaderSidebarDock.isHorizontalBar) {
            sidebarContainer.translationX = 0f
            sidebarContainer.translationY = barSize.toFloat() * (1f - clamped)
        } else {
            sidebarContainer.translationY = 0f
            val slideOffset = if (mReaderSidebarDock == ReaderSidebarDock.RIGHT) barSize.toFloat() else -barSize.toFloat()
            sidebarContainer.translationX = slideOffset * (1f - clamped)
        }
        mReaderSidebarDivider?.alpha = clamped
    }

    private fun cancelReaderSidebarDrag() {
        val sidebarContainer = mReaderSidebarContainer ?: return
        val barSize = getReaderSidebarPaneSize()
        mSidebarAnimator?.cancel()
        mSidebarAnimator = null
        val animGen = ++mSidebarAnimGeneration
        if (mReaderSidebarVisible) {
            sidebarContainer.animate()
                .translationX(0f)
                .translationY(0f)
                .setDuration(ReaderSidebarToggleController.CLOSE_DURATION_MS)
                .setInterpolator(ReaderSidebarToggleController.OPEN_INTERPOLATOR)
                .start()
            mReaderSidebarDivider?.animate()
                ?.alpha(1f)
                ?.setDuration(ReaderSidebarToggleController.CLOSE_DURATION_MS)
                ?.start()
        } else {
            val targetTx = when (mReaderSidebarDock) {
                ReaderSidebarDock.RIGHT -> barSize.toFloat()
                ReaderSidebarDock.LEFT -> -barSize.toFloat()
                ReaderSidebarDock.BOTTOM -> 0f
            }
            val targetTy = if (mReaderSidebarDock.isHorizontalBar) barSize.toFloat() else 0f
            sidebarContainer.animate()
                .translationX(targetTx)
                .translationY(targetTy)
                .setDuration(ReaderSidebarToggleController.CLOSE_DURATION_MS)
                .setInterpolator(ReaderSidebarToggleController.CLOSE_INTERPOLATOR)
                .withEndAction {
                    if (mSidebarAnimGeneration == animGen && !mReaderSidebarVisible) {
                        sidebarContainer.isVisible = false
                        mReaderSidebarDivider?.isVisible = false
                        sidebarContainer.translationX = 0f
                        sidebarContainer.translationY = 0f
                    }
                }
                .start()
            mReaderSidebarDivider?.animate()
                ?.alpha(0f)
                ?.setDuration(ReaderSidebarToggleController.CLOSE_DURATION_MS)
                ?.start()
        }
    }

    private fun syncReaderSidebarLayoutDirection() {
        val horizontal = mReaderSidebarDock.isHorizontalBar
        val reversedHorizontal = horizontal && mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT
        mReaderSidebarRecyclerView?.let { rv ->
            (rv.layoutManager as? LinearLayoutManager)?.let { lm ->
                val desiredOrientation = if (horizontal) RecyclerView.HORIZONTAL else RecyclerView.VERTICAL
                if (lm.orientation != desiredOrientation) {
                    lm.orientation = desiredOrientation
                }
                if (lm.reverseLayout != reversedHorizontal) {
                    lm.reverseLayout = reversedHorizontal
                }
            }
            if (rv.isHorizontalFadingEdgeEnabled != horizontal) {
                rv.isHorizontalFadingEdgeEnabled = horizontal
            }
            if (rv.isVerticalFadingEdgeEnabled != !horizontal) {
                rv.isVerticalFadingEdgeEnabled = !horizontal
            }
            val fadingLen = (16f * resources.displayMetrics.density).toInt()
            if (rv.horizontalFadingEdgeLength != fadingLen) {
                rv.setFadingEdgeLength(fadingLen)
            }
        }
        mReaderSidebarScrollIndicator?.let { indicator ->
            indicator.isHorizontal = horizontal
            indicator.isReversedHorizontal = reversedHorizontal
        }
    }

    private fun recenterReaderSidebarToCurrentPage() {
        if (!mReaderSidebarVisible) return
        mSidebarUserHasScrolled = false
        mSidebarUserScrolling = false
        updateReaderSidebarSelection(forceCenter = true)
    }

    private fun switchReaderSidebarDock(targetDock: ReaderSidebarDock) {
        if (targetDock == mReaderSidebarDock) {
            return
        }
        val orientationChanged = targetDock.isHorizontalBar != mReaderSidebarDock.isHorizontalBar
        mReaderSidebarDock = targetDock
        Settings.putLayoutReaderThumbnailSidebarPosition(targetDock.value)
        mReaderSidebarAdapter?.isHorizontalStrip = targetDock.isHorizontalBar
        if (orientationChanged) {
            (mReaderSidebarRecyclerView?.layoutManager as? LinearLayoutManager)?.orientation =
                if (targetDock.isHorizontalBar) RecyclerView.HORIZONTAL else RecyclerView.VERTICAL
            mReaderSidebarRecyclerView?.recycledViewPool?.clear()
            mReaderSidebarAdapter?.notifyDataSetChanged()
        }
        if (targetDock == ReaderSidebarDock.BOTTOM && mReaderSidebarVisible &&
            (mSeekBarPanelShown || mSeekBarPanel?.isVisible == true)
        ) {
            SimpleHandler.getInstance().removeCallbacks(mHideSliderRunnable)
            mSeekBarPanel?.let { hideSlider(it) }
        }
        mReaderSidebarToggleController?.setSuppressed(
            targetDock == ReaderSidebarDock.BOTTOM && mSeekBarPanelShown,
            animated = false,
        )
        mReaderSidebarContainer?.let { ViewCompat.requestApplyInsets(it) }
        updateReaderSidebarVisibility(animated = false, showHiddenIndicator = !mReaderSidebarVisible)
    }

    private fun computeSidebarCutoutTop(cutout: androidx.core.view.DisplayCutoutCompat?): Int {
        if (cutout == null || mReaderSidebarDock.isHorizontalBar) return 0
        val totalWidth = getReaderSidebarAvailableWidth()
        val sidebarWidth = getReaderSidebarPaneSize()
        val onRight = mReaderSidebarDock == ReaderSidebarDock.RIGHT
        val sidebarLeft = if (onRight) totalWidth - sidebarWidth else 0
        val sidebarRight = if (onRight) totalWidth else sidebarWidth
        var top = 0
        for (rect in cutout.boundingRects) {
            if (rect.top <= 0 && rect.right > sidebarLeft && rect.left < sidebarRight) {
                top = maxOf(top, rect.bottom)
            }
        }
        return top
    }

    private fun updateReaderSidebarVisibility(
        animated: Boolean = true,
        showHiddenIndicator: Boolean = false,
        resizing: Boolean = false,
    ) {
        val contentContainer = mReaderContentContainer ?: return
        val sidebarContainer = mReaderSidebarContainer ?: return
        val toggleView = mReaderSidebarToggle ?: return
        val contentLayoutParams = contentContainer.layoutParams as? FrameLayout.LayoutParams ?: return
        val dividerSize = getReaderSidebarDividerSize()
        val barSize = getReaderSidebarPaneSize()
        val dock = mReaderSidebarDock
        val horizontal = dock.isHorizontalBar

        // Keep RecyclerView orientation, RTL direction, fading edges, and adapter strip mode synced with dock mode
        mReaderSidebarAdapter?.isHorizontalStrip = horizontal
        syncReaderSidebarLayoutDirection()

        // Cancel any running sidebar animation (stale onAnimationEnd is guarded by generation)
        sidebarContainer.animate().cancel()
        mReaderSidebarDivider?.animate()?.cancel()
        mSidebarAnimator?.cancel()
        mSidebarAnimator = null
        val generation = ++mSidebarAnimGeneration

        // Update sidebar container layout params
        sidebarContainer.layoutParams = (sidebarContainer.layoutParams as? FrameLayout.LayoutParams)?.apply {
            width = if (horizontal) ViewGroup.LayoutParams.MATCH_PARENT else barSize
            height = if (horizontal) barSize else ViewGroup.LayoutParams.MATCH_PARENT
            gravity = when (dock) {
                ReaderSidebarDock.LEFT -> Gravity.START
                ReaderSidebarDock.RIGHT -> Gravity.END
                ReaderSidebarDock.BOTTOM -> Gravity.BOTTOM
            }
        }

        // Update divider layout params & handle orientation
        mReaderSidebarResizeHandle?.isHorizontalDivider = horizontal
        mReaderSidebarDivider?.layoutParams = (mReaderSidebarDivider?.layoutParams as? FrameLayout.LayoutParams)?.apply {
            width = if (horizontal) ViewGroup.LayoutParams.MATCH_PARENT else dividerSize
            height = if (horizontal) dividerSize else ViewGroup.LayoutParams.MATCH_PARENT
            gravity = when (dock) {
                ReaderSidebarDock.LEFT -> Gravity.START
                ReaderSidebarDock.RIGHT -> Gravity.END
                ReaderSidebarDock.BOTTOM -> Gravity.BOTTOM
            }
            marginStart = if (dock == ReaderSidebarDock.LEFT) barSize else 0
            marginEnd = if (dock == ReaderSidebarDock.RIGHT) barSize else 0
            bottomMargin = if (dock == ReaderSidebarDock.BOTTOM) barSize else 0
        }

        // Update scroll indicator orientation & placement inside sidebar container
        mReaderSidebarScrollIndicator?.let { indicator ->
            indicator.isHorizontal = horizontal
            indicator.layoutParams = (indicator.layoutParams as FrameLayout.LayoutParams).apply {
                width = if (horizontal) ViewGroup.LayoutParams.MATCH_PARENT else dividerSize
                height = if (horizontal) dividerSize else ViewGroup.LayoutParams.MATCH_PARENT
                gravity = when (dock) {
                    ReaderSidebarDock.LEFT -> Gravity.END
                    ReaderSidebarDock.RIGHT -> Gravity.START
                    ReaderSidebarDock.BOTTOM -> Gravity.TOP
                }
            }
        }
        if (!mReaderSidebarVisible) {
            hideReaderSidebarScrubBadge(immediate = true)
        }

        val toggleLayoutParams = toggleView.layoutParams as? FrameLayout.LayoutParams ?: return
        val expectedGravity = when (dock) {
            ReaderSidebarDock.LEFT -> Gravity.START or Gravity.CENTER_VERTICAL
            ReaderSidebarDock.RIGHT -> Gravity.END or Gravity.CENTER_VERTICAL
            ReaderSidebarDock.BOTTOM -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        }
        val dockChanged = toggleLayoutParams.gravity != expectedGravity
        val insetMargin = if (mReaderSidebarVisible) barSize + dividerSize else 0
        val toggleInsetMargin = if (mReaderSidebarVisible) barSize + dividerSize / 2 else 0
        val startToggleInset = if (dockChanged) {
            toggleInsetMargin
        } else {
            when (dock) {
                ReaderSidebarDock.LEFT -> toggleLayoutParams.marginStart
                ReaderSidebarDock.RIGHT -> toggleLayoutParams.marginEnd
                ReaderSidebarDock.BOTTOM -> toggleLayoutParams.bottomMargin
            }
        }
        val targetToggleInset = if (dock == ReaderSidebarDock.BOTTOM && !mReaderSidebarVisible) {
            mReaderSidebarBottomInset
        } else {
            toggleInsetMargin
        }
        mReaderSidebarToggleController?.syncState(
            visible = mReaderSidebarVisible,
            dock = dock,
            insetPx = toggleInsetMargin,
            animated = animated,
            showHiddenIndicator = showHiddenIndicator,
            dockChanged = dockChanged,
        )

        val targetStartMargin = if (dock == ReaderSidebarDock.LEFT) insetMargin else 0
        val targetEndMargin = if (dock == ReaderSidebarDock.RIGHT) insetMargin else 0
        val targetBottomMargin = if (dock == ReaderSidebarDock.BOTTOM) insetMargin else 0

        if (!animated) {
            sidebarContainer.isVisible = mReaderSidebarVisible
            mReaderSidebarDivider?.isVisible = mReaderSidebarVisible
            sidebarContainer.translationX = 0f
            sidebarContainer.translationY = 0f
            mReaderSidebarDivider?.alpha = if (mReaderSidebarVisible) 1f else 0f
            if (contentLayoutParams.marginStart != targetStartMargin ||
                contentLayoutParams.marginEnd != targetEndMargin ||
                contentLayoutParams.bottomMargin != targetBottomMargin
            ) {
                contentLayoutParams.marginStart = targetStartMargin
                contentLayoutParams.marginEnd = targetEndMargin
                contentLayoutParams.bottomMargin = targetBottomMargin
                contentContainer.layoutParams = contentLayoutParams
            }
            contentContainer.post {
                mGLRootView?.requestLayout()
                mGLRootView?.requestLayoutContentPane()
                mGalleryView?.requestLayout()
                if (mReaderSidebarVisible && !resizing) {
                    mReaderSidebarRecyclerView?.let { rv ->
                        mReaderSidebarAdapter?.restoreVisiblePreviews(rv)
                    }
                    updateReaderSidebarSelection(forceCenter = !mSidebarUserHasScrolled)
                }
            }
            return
        }

        val startStartMargin = contentLayoutParams.marginStart
        val startEndMargin = contentLayoutParams.marginEnd
        val startBottomMargin = contentLayoutParams.bottomMargin
        val slideOffset = when (dock) {
            ReaderSidebarDock.RIGHT -> barSize.toFloat()
            ReaderSidebarDock.LEFT -> -barSize.toFloat()
            ReaderSidebarDock.BOTTOM -> barSize.toFloat()
        }
        val curTranslation = if (horizontal) sidebarContainer.translationY else sidebarContainer.translationX
        val curDividerAlpha = mReaderSidebarDivider?.alpha ?: 1f
        val startTranslation: Float
        val endTranslation: Float
        val startAlpha: Float
        val endAlpha: Float

        if (mReaderSidebarVisible) {
            sidebarContainer.isVisible = true
            mReaderSidebarDivider?.isVisible = true
            startTranslation = if (curTranslation == 0f) slideOffset else curTranslation
            endTranslation = 0f
            startAlpha = if (curDividerAlpha >= 1f) 0f else curDividerAlpha
            endAlpha = 1f
        } else {
            startTranslation = curTranslation
            endTranslation = slideOffset
            startAlpha = curDividerAlpha
            endAlpha = 0f
        }

        var cancelled = false
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (mReaderSidebarVisible) {
                ReaderSidebarToggleController.OPEN_DURATION_MS
            } else {
                ReaderSidebarToggleController.CLOSE_DURATION_MS
            }
            interpolator = if (mReaderSidebarVisible) {
                ReaderSidebarToggleController.OPEN_INTERPOLATOR
            } else {
                ReaderSidebarToggleController.CLOSE_INTERPOLATOR
            }
            addUpdateListener { anim ->
                val fraction = anim.animatedValue as Float
                val newStart = startStartMargin + ((targetStartMargin - startStartMargin) * fraction).toInt()
                val newEnd = startEndMargin + ((targetEndMargin - startEndMargin) * fraction).toInt()
                val newBottom = startBottomMargin + ((targetBottomMargin - startBottomMargin) * fraction).toInt()
                if (contentLayoutParams.marginStart != newStart ||
                    contentLayoutParams.marginEnd != newEnd ||
                    contentLayoutParams.bottomMargin != newBottom
                ) {
                    contentLayoutParams.marginStart = newStart
                    contentLayoutParams.marginEnd = newEnd
                    contentLayoutParams.bottomMargin = newBottom
                    contentContainer.layoutParams = contentLayoutParams
                }
                val currentToggleInset = startToggleInset + ((targetToggleInset - startToggleInset) * fraction).toInt()
                val openProgress = if (mReaderSidebarVisible) fraction else 1f - fraction
                mReaderSidebarToggleController?.onBarSlideProgress(openProgress, currentToggleInset)
                val trans = startTranslation + (endTranslation - startTranslation) * fraction
                if (horizontal) {
                    sidebarContainer.translationX = 0f
                    sidebarContainer.translationY = trans
                } else {
                    sidebarContainer.translationY = 0f
                    sidebarContainer.translationX = trans
                }
                mReaderSidebarDivider?.alpha = startAlpha + (endAlpha - startAlpha) * fraction
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (generation != mSidebarAnimGeneration) return
                    if (cancelled) {
                        mSidebarAnimator = null
                        return
                    }
                    if (mReaderSidebarVisible) {
                        sidebarContainer.translationX = 0f
                        sidebarContainer.translationY = 0f
                        mReaderSidebarDivider?.alpha = 1f
                        contentContainer.post {
                            mGLRootView?.requestLayout()
                            mGLRootView?.requestLayoutContentPane()
                            mGalleryView?.requestLayout()
                            mReaderSidebarRecyclerView?.let { rv ->
                                mReaderSidebarAdapter?.restoreVisiblePreviews(rv)
                            }
                            updateReaderSidebarSelection(forceCenter = !mSidebarUserHasScrolled)
                        }
                    } else {
                        sidebarContainer.isVisible = false
                        mReaderSidebarDivider?.isVisible = false
                        sidebarContainer.translationX = 0f
                        sidebarContainer.translationY = 0f
                        mReaderSidebarDivider?.alpha = 1f
                        contentContainer.post {
                            mGLRootView?.requestLayout()
                            mGLRootView?.requestLayoutContentPane()
                            mGalleryView?.requestLayout()
                        }
                    }
                    mSidebarAnimator = null
                }
            })
        }
        mSidebarAnimator = animator
        animator.start()
    }

    @SuppressLint("SetTextI18n")
    override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
        val alignedProgress = mGalleryView?.getPagePairStart(progress) ?: progress
        val start = if (mLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT) {
            mRightText
        } else {
            mLeftText
        }
        if (fromUser && null != start) {
            start.text = getPageRange(alignedProgress)
        }
        if (fromUser && null != mGalleryView) {
            mGalleryView!!.setCurrentPage(alignedProgress)
        }
    }

    override fun onStartTrackingTouch(seekBar: SeekBar) {
        SimpleHandler.getInstance().removeCallbacks(mHideSliderRunnable)
    }

    override fun onStopTrackingTouch(seekBar: SeekBar) {
        SimpleHandler.getInstance().postDelayed(mHideSliderRunnable, AnimationConstants.SLIDER_HIDE_DELAY)
    }

    override fun onUpdateCurrentIndex(index: Int) {
        mGalleryProvider?.putStartPage(index)
        val task = mNotifyTaskPool.pop() ?: NotifyTask()
        task.setData(NOTIFY_KEY_CURRENT_INDEX, index)
        SimpleHandler.getInstance().post(task)
    }

    override fun onTapSliderArea() {
        val task = mNotifyTaskPool.pop() ?: NotifyTask()
        task.setData(NOTIFY_KEY_TAP_SLIDER_AREA, 0)
        SimpleHandler.getInstance().post(task)
    }

    override fun onTapMenuArea() {
        val task = mNotifyTaskPool.pop() ?: NotifyTask()
        task.setData(NOTIFY_KEY_TAP_MENU_AREA, 0)
        SimpleHandler.getInstance().post(task)
    }

    override fun onTapErrorText(index: Int) {
        val task = mNotifyTaskPool.pop() ?: NotifyTask()
        task.setData(NOTIFY_KEY_TAP_ERROR_TEXT, index)
        SimpleHandler.getInstance().post(task)
    }

    override fun onLongPressPage(index: Int) {
        val task = mNotifyTaskPool.pop() ?: NotifyTask()
        task.setData(NOTIFY_KEY_LONG_PRESS_PAGE, index)
        SimpleHandler.getInstance().post(task)
    }

    private fun showSlider(sliderPanel: View) {
        mSeekBarPanelShown = true
        if (BuildConfig.DEBUG) {
            Log.d(TAG_EH_TEST, "reader_slider visible=true page=$mCurrentIndex size=$mSize")
        }
        if (mReaderSidebarDock == ReaderSidebarDock.BOTTOM) {
            mReaderSidebarToggleController?.setSuppressed(true, animated = true)
            if (mReaderSidebarVisible) {
                mReaderSidebarVisible = false
                Settings.putLayoutReaderThumbnailSidebarVisible(false)
                updateReaderSidebarVisibility(animated = true, showHiddenIndicator = false)
                if (BuildConfig.DEBUG) {
                    Log.d(TAG_EH_TEST, "reader_sidebar visible=false")
                }
            }
        }
        if (null != mSeekBarPanelAnimator) {
            mSeekBarPanelAnimator!!.cancel()
            mSeekBarPanelAnimator = null
        }
        if (sliderPanel.visibility != View.VISIBLE) {
            // Fresh show starts below; interrupting the hide animation
            // continues from the current translation instead of jumping down.
            sliderPanel.translationY = sliderPanel.height.toFloat()
            sliderPanel.visibility = View.VISIBLE
        }
        mDevHudOverlay?.setBottomObstruction(sliderPanel.height)
        mSeekBarPanelAnimator = ObjectAnimator.ofFloat(sliderPanel, "translationY", 0.0f)
        mSeekBarPanelAnimator!!.duration = AnimationConstants.SLIDER_ANIM_DURATION
        mSeekBarPanelAnimator!!.interpolator = AnimationUtils.FAST_SLOW_INTERPOLATOR
        mSeekBarPanelAnimator!!.addListener(mShowSliderListener)
        mSeekBarPanelAnimator!!.start()
        if (Settings.readingFullscreen) insetsController?.show(WindowInsetsCompat.Type.systemBars())
    }

    private fun hideSlider(sliderPanel: View) {
        mSeekBarPanelShown = false
        if (BuildConfig.DEBUG) {
            Log.d(TAG_EH_TEST, "reader_slider visible=false")
        }
        if (mReaderSidebarDock == ReaderSidebarDock.BOTTOM) {
            mReaderSidebarToggleController?.setSuppressed(false, animated = true)
        }
        if (null != mSeekBarPanelAnimator) {
            mSeekBarPanelAnimator!!.cancel()
            mSeekBarPanelAnimator = null
        }
        mSeekBarPanelAnimator =
            ObjectAnimator.ofFloat(sliderPanel, "translationY", sliderPanel.height.toFloat())
        mSeekBarPanelAnimator!!.duration = AnimationConstants.SLIDER_ANIM_DURATION
        mSeekBarPanelAnimator!!.interpolator = AnimationUtils.SLOW_FAST_INTERPOLATOR
        mDevHudOverlay?.setBottomObstruction(0)
        mSeekBarPanelAnimator!!.addListener(mHideSliderListener)
        mSeekBarPanelAnimator!!.start()
        if (Settings.readingFullscreen) insetsController?.hide(WindowInsetsCompat.Type.systemBars())
    }

    /**
     * @param lightness 0 - 200
     */
    private fun setWarmTint(enable: Boolean, strength: Int) {
        val warmMask = mWarmMaskView ?: return
        if (enable) {
            val clamped = MathUtils.clamp(strength, 0, 100)
            val alpha = clamped * 0x66 / 100
            warmMask.setColor(Color.argb(alpha, 255, 158, 64))
        } else {
            warmMask.setColor(0)
        }
    }

    private fun setScreenLightness(enable: Boolean, lightness: Int) {
        var mLightness = lightness
        if (null == mMaskView) {
            return
        }
        val w = window
        val lp = w.attributes
        if (enable) {
            mLightness = MathUtils.clamp(mLightness, 0, 200)
            if (mLightness > 100) {
                mMaskView!!.setColor(0)
                // Avoid BRIGHTNESS_OVERRIDE_OFF,
                // screen may be off when lp.screenBrightness is 0.0f
                lp.screenBrightness = ((mLightness - 100) / 100.0f).coerceAtLeast(0.01f)
            } else {
                mMaskView!!.setColor(MathUtils.lerp(0xde, 0x00, mLightness / 100.0f) shl 24)
                lp.screenBrightness = 0.01f
            }
        } else {
            mMaskView!!.setColor(0)
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        w.attributes = lp
    }

    private sealed interface TempExportResult {
        class Success(val file: File) : TempExportResult
        class Failure(val messageRes: Int) : TempExportResult
    }

    private fun savePageToTemp(provider: GalleryProvider2, page: Int, dir: File?): TempExportResult {
        if (dir == null) {
            return TempExportResult.Failure(R.string.error_cant_create_temp_file)
        }
        val file = provider.save(
            page,
            UniFile.fromFile(dir)!!,
            provider.getImageFilename(page),
        )
        val filename = file?.name ?: return TempExportResult.Failure(R.string.error_cant_save_image)
        return TempExportResult.Success(File(dir, filename))
    }

    private fun mimeTypeFor(filename: String): String {
        val ext = FileUtils.getExtensionFromFilename(filename)?.lowercase(Locale.ROOT)
        val mimeType = if (ext != null) MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) else null
        return if (TextUtils.isEmpty(mimeType)) "image/jpeg" else mimeType!!
    }

    private suspend fun showToast(messageRes: Int) {
        withUIContext {
            Toast.makeText(this@GalleryActivity, messageRes, Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareImage(page: Int) {
        val provider = mGalleryProvider ?: return
        val galleryInfo = mGalleryInfo
        lifecycleScope.launchIO {
            val exported = when (val result = savePageToTemp(provider, page, AppConfig.getExternalTempDir())) {
                is TempExportResult.Success -> result.file
                is TempExportResult.Failure -> {
                    showToast(result.messageRes)
                    return@launchIO
                }
            }
            val uri = FileProvider.getUriForFile(
                this@GalleryActivity,
                BuildConfig.APPLICATION_ID + ".fileprovider",
                exported,
            )
            val intent = Intent().apply {
                action = Intent.ACTION_SEND
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_STREAM, uri)
                if (galleryInfo != null) {
                    putExtra(
                        Intent.EXTRA_TEXT,
                        EhUrl.getGalleryDetailUrl(galleryInfo.gid, galleryInfo.token),
                    )
                }
                setDataAndType(uri, mimeTypeFor(exported.name))
            }
            withUIContext {
                try {
                    startActivity(Intent.createChooser(intent, getString(R.string.share_image)))
                } catch (e: Throwable) {
                    ExceptionUtils.throwIfFatal(e)
                    Toast.makeText(
                        this@GalleryActivity,
                        R.string.error_cant_find_activity,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    private fun copyImage(page: Int) {
        val provider = mGalleryProvider ?: return
        lifecycleScope.launchIO {
            val exported = when (val result = savePageToTemp(provider, page, AppConfig.getExternalCopyTempDir())) {
                is TempExportResult.Success -> result.file
                is TempExportResult.Failure -> {
                    showToast(result.messageRes)
                    return@launchIO
                }
            }
            val uri = FileProvider.getUriForFile(
                this@GalleryActivity,
                BuildConfig.APPLICATION_ID + ".fileprovider",
                exported,
            )
            withUIContext {
                val clipboardManager = getSystemService(ClipboardManager::class.java)
                if (clipboardManager != null) {
                    val clipData = ClipData.newUri(contentResolver, "ehviewer", uri)
                    clipboardManager.setPrimaryClip(clipData)
                    Toast.makeText(
                        this@GalleryActivity,
                        getString(R.string.copied_to_clipboard),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    private fun setupDevHudOverlay() {
        if (!Settings.developerMode) {
            mGalleryView?.setCollectHudStats(false)
            return
        }
        val host = (mReaderContentContainer ?: findViewById<View>(R.id.main)) as? ViewGroup ?: return
        mDevHudOverlay?.let { existing ->
            existing.stop()
            (existing.parent as? ViewGroup)?.removeView(existing)
        }
        val overlay = DevHudOverlayView(
            context = this,
            gidProvider = { mGalleryInfo?.gid ?: -1L },
            totalPagesProvider = { mSize },
            statsProvider = { mGalleryView?.readerStats },
            onCopyReport = { copyPageDiagnostics(mCurrentIndex) },
            onHideRequested = { updateDevHudVisibility(false) },
        )
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START,
        )
        host.addView(overlay, lp)
        mDevHudOverlay = overlay
        mGalleryView?.setCollectHudStats(mShowDevHud)
        overlay.setHudVisible(mShowDevHud)
        if (mShowDevHud) {
            overlay.start()
        }
    }

    private fun updateDevHudVisibility(show: Boolean) {
        mShowDevHud = show && Settings.developerMode
        mGalleryView?.setCollectHudStats(mShowDevHud)
        if (mShowDevHud && mDevHudOverlay == null) {
            setupDevHudOverlay()
        } else {
            mDevHudOverlay?.setHudVisible(mShowDevHud)
            if (mShowDevHud) {
                mDevHudOverlay?.start()
            } else {
                mDevHudOverlay?.stop()
            }
        }
    }

    private fun copyPageDiagnostics(page: Int) {
        val report = DevDiagnostics.formatPageReport(
            gid = mGalleryInfo?.gid ?: -1L,
            pageIndex = page,
            readerStats = mGalleryView?.readerStats,
            imageUrl = if (page >= 0) mGalleryProvider?.getImageUrl(page) else null,
        )
        val clipboardManager = getSystemService(ClipboardManager::class.java)
        if (clipboardManager != null) {
            clipboardManager.setPrimaryClip(ClipData.newPlainText("ehviewer_diagnostics", report))
            Toast.makeText(this, getString(R.string.dev_diagnostics_copied), Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyImageLink(page: Int) {
        val url = mGalleryProvider?.getImageUrl(page)
        if (url != null) {
            val clipboardManager = getSystemService(ClipboardManager::class.java)
            if (clipboardManager != null) {
                val clipData = ClipData.newPlainText("ehviewer", url)
                clipboardManager.setPrimaryClip(clipData)
                Toast.makeText(this, getString(R.string.copied_to_clipboard), Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(this, getString(R.string.url_not_found), Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveImage(page: Int) {
        val provider = mGalleryProvider ?: return
        if (!isAtLeastQ &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            mSavingPage = page
            requestStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        lifecycleScope.launchIO {
            val filename = provider.getImageFilenameWithExtension(page)
            val mimeType = mimeTypeFor(filename)
            val realPath: String
            val resolver = contentResolver
            val values = ContentValues()
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
            values.put(MediaStore.Images.Media.DATE_ADDED, System.currentTimeMillis())
            values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            if (isAtLeastQ) {
                values.put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + File.separator + AppConfig.APP_DIRNAME,
                )
                values.put(MediaStore.MediaColumns.IS_PENDING, 1)
                realPath = Environment.DIRECTORY_PICTURES + File.separator + AppConfig.APP_DIRNAME
            } else {
                val path = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    AppConfig.APP_DIRNAME,
                )
                realPath = path.toString()
                if (!FileUtils.ensureDirectory(path)) {
                    showToast(R.string.error_cant_save_image)
                    return@launchIO
                }
                values.put(MediaStore.MediaColumns.DATA, path.toString() + File.separator + filename)
            }
            val imageUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (imageUri == null) {
                showToast(R.string.error_cant_save_image)
                return@launchIO
            }
            if (!provider.save(page, UniFile.fromMediaUri(this@GalleryActivity, imageUri))) {
                try {
                    resolver.delete(imageUri, null, null)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
                showToast(R.string.error_cant_save_image)
                return@launchIO
            } else if (isAtLeastQ) {
                val contentValues = ContentValues()
                contentValues.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(imageUri, contentValues, null, null)
            }
            withUIContext {
                Toast.makeText(
                    this@GalleryActivity,
                    getString(R.string.image_saved, realPath + File.separator + filename),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun saveImageTo(page: Int, original: Boolean = false) {
        lifecycleScope.launchIO {
            if (null == mGalleryProvider) {
                return@launchIO
            }
            val dir = AppConfig.getExternalTempDir()
            if (null == dir) {
                withUIContext {
                    Toast.makeText(
                        this@GalleryActivity,
                        R.string.error_cant_create_temp_file,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                return@launchIO
            }
            val file = if (original) {
                withUIContext {
                    Toast.makeText(
                        this@GalleryActivity,
                        R.string.start_download_original,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                mGalleryProvider!!.downloadOriginal(
                    page,
                    UniFile.fromFile(dir)!!,
                    mGalleryProvider!!.getImageFilename(page),
                )
            } else {
                mGalleryProvider!!.save(
                    page,
                    UniFile.fromFile(dir)!!,
                    mGalleryProvider!!.getImageFilename(page),
                )
            }
            if (file == null) {
                withUIContext {
                    Toast.makeText(
                        this@GalleryActivity,
                        R.string.error_cant_save_image,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                return@launchIO
            }
            val filename = file.name
            if (filename == null) {
                withUIContext {
                    Toast.makeText(
                        this@GalleryActivity,
                        R.string.error_cant_save_image,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                return@launchIO
            }
            mCacheFileName = filename
            try {
                saveImageToLauncher.launch(filename)
            } catch (e: Throwable) {
                ExceptionUtils.throwIfFatal(e)
                withUIContext {
                    Toast.makeText(
                        this@GalleryActivity,
                        R.string.error_cant_find_activity,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    private fun showPageDialog(page: Int) {
        val provider = mGalleryProvider ?: return
        val menuItems = buildList<Pair<CharSequence, () -> Unit>> {
            add(
                getString(R.string.page_menu_refresh) to {
                    provider.removeCache(page)
                    provider.forceRequest(page)
                },
            )
            if (provider is EhGalleryProvider) {
                provider.adMenuActions(page).forEach { action ->
                    val labelRes = when (action) {
                        AdPageAction.SHOW_PAGE -> R.string.show_image
                        AdPageAction.RESTORE_BLOCKING -> R.string.restore_ad_blocking
                        AdPageAction.MARK_AS_AD -> R.string.mark_as_ad
                    }
                    add(
                        getString(labelRes) to {
                            provider.applyAdAction(page, action) { undo ->
                                if (isDestroyed || mGalleryProvider == null) return@applyAdAction
                                mReaderSidebarAdapter?.notifyPageChanged(mReaderSidebarRecyclerView, page)
                                if (undo != null) {
                                    val anchor = mGLRootView ?: findViewById<View>(android.R.id.content)
                                    Snackbar.make(anchor, R.string.ad_page_marked, Snackbar.LENGTH_LONG)
                                        .setAction(R.string.ui_undo) {
                                            provider.undoAdMark(undo) {
                                                mReaderSidebarAdapter?.notifyPageChanged(mReaderSidebarRecyclerView, page)
                                            }
                                        }
                                        .show()
                                }
                            }
                        },
                    )
                }
            }
            add(getString(R.string.page_menu_share) to { shareImage(page) })
            add(getString(android.R.string.copy) to { copyImage(page) })
            add(getString(R.string.page_menu_save) to { saveImage(page) })
            add(getString(R.string.page_menu_save_to) to { saveImageTo(page) })
            if (ACTION_EH == mAction && !Settings.getDownloadOriginImage(false)) {
                add(getString(R.string.page_menu_download_original) to { saveImageTo(page, true) })
            }
            if (Settings.developerMode) {
                add(getString(R.string.page_menu_copy_link) to { copyImageLink(page) })
                add(getString(R.string.page_menu_copy_diagnostics) to { copyPageDiagnostics(page) })
            }
        }
        AlertDialog.Builder(this@GalleryActivity)
            .setTitle(resources.getString(R.string.page_menu_title, page + 1))
            .setItems(menuItems.map { it.first }.toTypedArray()) { _, which ->
                if (mGalleryProvider != null) {
                    menuItems[which].second()
                }
            }
            .create()
            .applyAmoledBlack()
    }

    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        galleryDetailUrl?.let {
            outContent.webUri = it.toUri()
        }
    }

    @SuppressLint("InflateParams")
    private inner class GalleryMenuHelper(context: Context?) {
        val view: View = LayoutInflater.from(context).inflate(R.layout.dialog_gallery_menu, null)
        private val mTabButtons: List<View> = listOf(
            view.findViewById(R.id.gallery_menu_tab_layout),
            view.findViewById(R.id.gallery_menu_tab_display),
            view.findViewById(R.id.gallery_menu_tab_controls),
        )
        private val mTabTexts: List<TextView> = listOf(
            view.findViewById(R.id.gallery_menu_tab_layout_text),
            view.findViewById(R.id.gallery_menu_tab_display_text),
            view.findViewById(R.id.gallery_menu_tab_controls_text),
        )
        private val mTabIndicators: List<View> = listOf(
            view.findViewById(R.id.gallery_menu_tab_layout_indicator),
            view.findViewById(R.id.gallery_menu_tab_display_indicator),
            view.findViewById(R.id.gallery_menu_tab_controls_indicator),
        )
        private val mContent: MaxHeightFrameLayout = view.findViewById(R.id.gallery_menu_content)
        private val mLayoutPage: View = view.findViewById(R.id.tab_layout_page)
        private val mDisplayStub: ViewStub = view.findViewById(R.id.tab_display_stub)
        private val mControlsStub: ViewStub = view.findViewById(R.id.tab_controls_stub)
        private var mDisplayViews: DisplayTabViews? = null
        private var mControlsViews: ControlsTabViews? = null
        private val mTabSelectedColors = mTabTexts[0].textColors
        private val mTabUnselectedColors = mTabTexts[1].textColors

        private val mPerGalleryContainer: View = view.findViewById(R.id.per_gallery_scope_container)
        private val mPerGallerySwitch: SwitchCompat = view.findViewById(R.id.per_gallery_override_switch)
        private val mPerGallerySubrow: View = view.findViewById(R.id.per_gallery_scope_subrow)
        private val mPerGallerySummary: TextView = view.findViewById(R.id.per_gallery_scope_summary)
        private val mPerGalleryReset: TextView = view.findViewById(R.id.per_gallery_reset_button)

        private val mScreenRotation: Spinner = view.findViewById(R.id.screen_rotation)
        private val mReadingDirection: Spinner = view.findViewById(R.id.reading_direction)
        private val mScaleMode: Spinner = view.findViewById(R.id.page_scaling)
        private val mStartPosition: Spinner = view.findViewById(R.id.start_position)
        private val mDoublePageMode: SwitchCompat = view.findViewById(R.id.double_page_mode)
        private val mDoublePageSubGroup: View = view.findViewById(R.id.double_page_sub_group)
        private val mDoublePageModeLandscape: SwitchCompat = view.findViewById(R.id.double_page_mode_landscape)
        private val mDoublePageOffset: SwitchCompat = view.findViewById(R.id.double_page_offset)
        private val mDoublePageGap: SeekBar = view.findViewById(R.id.double_page_gap)
        private val mDoublePageGapValue: TextView = view.findViewById(R.id.double_page_gap_value)

        private val mInitialSnapshot: ReaderSnapshot = mReaderConfigResolver.sync(
            context = buildReaderContext(),
            showDevHud = mShowDevHud,
            previous = mCurrentReaderSnapshot,
        ).snapshot
        private val mInitialReadTheme: Int = mInitialSnapshot.display.readTheme
        private val mInitialReadingFullscreen: Boolean = mInitialSnapshot.display.readingFullscreen
        private var mHasGalleryOverride: Boolean = mInitialSnapshot.hasGalleryOverride
        private var mCurrentTab: Int = 0
        private var mBinding: Boolean = false
        private var mDismissed: Boolean = false
        private val mPrewarmIdleHandler = MessageQueue.IdleHandler {
            if (mDismissed || !mContent.isAttachedToWindow || isFinishing || isDestroyed) {
                return@IdleHandler false
            }
            if (mDisplayViews == null) {
                ensureDisplayViews().root.visibility = View.GONE
                return@IdleHandler mControlsViews == null
            }
            if (mControlsViews == null) {
                ensureControlsViews().root.visibility = View.GONE
            }
            false
        }

        fun release() {
            mDismissed = true
            Looper.myQueue().removeIdleHandler(mPrewarmIdleHandler)
        }

        init {
            mTabButtons.forEachIndexed { index, tab ->
                tab.setOnClickListener { selectTab(index, animate = true) }
            }
            mContent.canSwipeInDirection = { step ->
                (mCurrentTab + step) in 0..mTabButtons.lastIndex
            }
            mContent.onHorizontalSwipe = { step ->
                val next = (mCurrentTab + step).coerceIn(0, mTabButtons.lastIndex)
                if (next != mCurrentTab) {
                    selectTab(next, animate = true)
                    true
                } else {
                    false
                }
            }
            selectTab(0, animate = false)
            // Pre-warm lazy tab ViewStubs only when the main thread is truly idle
            // so the dialog open animation is never delayed.
            mContent.post {
                if (mDismissed || !mContent.isAttachedToWindow || isFinishing || isDestroyed) return@post
                if (mDisplayViews == null || mControlsViews == null) {
                    Looper.myQueue().addIdleHandler(mPrewarmIdleHandler)
                }
            }

            mBinding = true
            if (mInitialSnapshot.context.canScopePerGallery) {
                mPerGalleryContainer.visibility = View.VISIBLE
                mPerGallerySwitch.isChecked = mHasGalleryOverride
                updateScopeUi(mHasGalleryOverride)
            } else {
                mPerGalleryContainer.visibility = View.GONE
            }
            bindLayout(mInitialSnapshot.layout)

            mBinding = false

            if (mInitialSnapshot.context.canScopePerGallery) {
                mPerGallerySwitch.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
                    if (mBinding) return@setOnCheckedChangeListener
                    if (isChecked) {
                        updateScopeUi(true)
                    } else {
                        resetToGlobalLayout()
                    }
                }
                mPerGalleryReset.setOnClickListener {
                    resetToGlobalLayout()
                }
            }

            mScreenRotation.onUserItemSelected(
                currentValue = { activeSnapshot().layout.screenRotation },
                onCommit = { commitNow() },
            )
            mReadingDirection.onUserItemSelected(
                currentValue = { activeSnapshot().layout.readingDirection },
                transform = { GalleryView.sanitizeLayoutMode(it) },
                onCommit = { commitNow() },
            )
            mScaleMode.onUserItemSelected(
                currentValue = { activeSnapshot().layout.pageScaling },
                transform = { GalleryView.sanitizeScaleMode(it) },
                onCommit = { commitNow() },
            )
            mStartPosition.onUserItemSelected(
                currentValue = { activeSnapshot().layout.startPosition },
                transform = { GalleryView.sanitizeStartPosition(it) },
                onCommit = { commitNow() },
            )
            mDoublePageMode.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
                mDoublePageSubGroup.visibility = if (isChecked) View.VISIBLE else View.GONE
                if (!mBinding) commitNow()
            }
            mDoublePageModeLandscape.setOnCheckedChangeListener { _: CompoundButton?, _: Boolean ->
                if (!mBinding) commitNow()
            }
            mDoublePageOffset.setOnCheckedChangeListener { _: CompoundButton?, _: Boolean ->
                if (!mBinding) commitNow()
            }
            mDoublePageGap.setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    updateDoublePageGapLabel(progress)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (!mBinding) commitNow()
                }
            })
        }

        private inner class DisplayTabViews(val root: View) {
            private val readTheme: Spinner = root.findViewById(R.id.read_theme)
            private val colorFilter: Spinner = root.findViewById(R.id.color_filter)
            private val warmTint: SwitchCompat = root.findViewById(R.id.warm_tint)
            private val warmTintStrengthLayout: View = root.findViewById(R.id.warm_tint_strength_layout)
            private val warmTintStrength: SeekBar = root.findViewById(R.id.warm_tint_strength)
            private val warmTintStrengthValue: TextView = root.findViewById(R.id.warm_tint_strength_value)
            private val customScreenLightness: SwitchCompat = root.findViewById(R.id.custom_screen_lightness)
            private val screenLightnessLayout: View = root.findViewById(R.id.screen_lightness_layout)
            private val screenLightness: SeekBar = root.findViewById(R.id.screen_lightness)
            private val screenLightnessValue: TextView = root.findViewById(R.id.screen_lightness_value)
            private val showClock: SwitchCompat = root.findViewById(R.id.show_clock)
            private val showProgress: SwitchCompat = root.findViewById(R.id.show_progress)
            private val showBattery: SwitchCompat = root.findViewById(R.id.show_battery)
            private val showPageInterval: SwitchCompat = root.findViewById(R.id.show_page_interval)
            private val showDevHudSwitch: SwitchCompat = root.findViewById(R.id.show_dev_hud)

            init {
                val d = activeSnapshot().display
                mBinding = true
                readTheme.setSelection(d.readTheme, false)
                colorFilter.setSelection(d.colorFilter, false)
                warmTint.isChecked = d.warmTint
                warmTintStrength.progress = d.warmTintStrength
                updateWarmTintStrengthLabel(d.warmTintStrength)
                warmTintStrengthLayout.visibility = if (d.warmTint) View.VISIBLE else View.GONE
                customScreenLightness.isChecked = d.customScreenLightness
                screenLightness.progress = d.screenLightness
                updateScreenLightnessLabel(d.screenLightness)
                screenLightnessLayout.visibility = if (d.customScreenLightness) View.VISIBLE else View.GONE
                showClock.isChecked = d.showClock
                showProgress.isChecked = d.showProgress
                showBattery.isChecked = d.showBattery
                showPageInterval.isChecked = d.showPageInterval
                if (Settings.developerMode) {
                    showDevHudSwitch.visibility = View.VISIBLE
                    showDevHudSwitch.isChecked = mShowDevHud
                }
                mBinding = false

                readTheme.onUserItemSelected(
                    currentValue = { activeSnapshot().display.readTheme },
                    onCommit = { commitNow() },
                )
                colorFilter.onUserItemSelected(
                    currentValue = { activeSnapshot().display.colorFilter },
                    transform = { GalleryView.sanitizeColorFilterMode(it) },
                    onCommit = { commitNow() },
                )
                warmTint.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
                    warmTintStrengthLayout.visibility = if (isChecked) View.VISIBLE else View.GONE
                    if (!mBinding) commitNow()
                }
                warmTintStrength.setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        updateWarmTintStrengthLabel(progress)
                        if (fromUser && !mBinding) {
                            setWarmTint(warmTint.isChecked, progress)
                        }
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        if (!mBinding) commitNow()
                    }
                })
                customScreenLightness.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
                    screenLightnessLayout.visibility = if (isChecked) View.VISIBLE else View.GONE
                    if (!mBinding) commitNow()
                }
                screenLightness.setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        updateScreenLightnessLabel(progress)
                        if (fromUser && !mBinding) {
                            setScreenLightness(customScreenLightness.isChecked, progress)
                        }
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        if (!mBinding) commitNow()
                    }
                })
                showClock.setOnCheckedChangeListener { _: CompoundButton?, _: Boolean ->
                    if (!mBinding) commitNow()
                }
                showProgress.setOnCheckedChangeListener { _: CompoundButton?, _: Boolean ->
                    if (!mBinding) commitNow()
                }
                showBattery.setOnCheckedChangeListener { _: CompoundButton?, _: Boolean ->
                    if (!mBinding) commitNow()
                }
                showPageInterval.setOnCheckedChangeListener { _: CompoundButton?, _: Boolean ->
                    if (!mBinding) commitNow()
                }
                showDevHudSwitch.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
                    if (mBinding) return@setOnCheckedChangeListener
                    if (Settings.developerMode) {
                        updateDevHudVisibility(isChecked)
                    }
                    commitNow()
                }
            }

            fun readInto(base: ReaderDisplayConfig): ReaderDisplayConfig = base.copy(
                readTheme = readTheme.selectedItemPosition,
                colorFilter = GalleryView.sanitizeColorFilterMode(colorFilter.selectedItemPosition),
                warmTint = warmTint.isChecked,
                warmTintStrength = warmTintStrength.progress,
                customScreenLightness = customScreenLightness.isChecked,
                screenLightness = screenLightness.progress,
                showClock = showClock.isChecked,
                showProgress = showProgress.isChecked,
                showBattery = showBattery.isChecked,
                showPageInterval = showPageInterval.isChecked,
                showDevHud = if (Settings.developerMode) showDevHudSwitch.isChecked else mShowDevHud,
            )

            private fun updateWarmTintStrengthLabel(progress: Int) {
                warmTintStrengthValue.text = "$progress%"
            }

            private fun updateScreenLightnessLabel(progress: Int) {
                val delta = progress - 100
                screenLightnessValue.text = if (delta > 0) "+$delta%" else "$delta%"
            }
        }

        private inner class ControlsTabViews(val root: View) {
            private val turnPageInterval: SeekBar = root.findViewById(R.id.turn_page_interval)
            private val turnPageIntervalValue: TextView = root.findViewById(R.id.turn_page_interval_value)
            private val volumePage: SwitchCompat = root.findViewById(R.id.volume_page)
            private val volumePageSubGroup: View = root.findViewById(R.id.volume_page_sub_group)
            private val volumePageInterval: SeekBar = root.findViewById(R.id.volume_page_interval)
            private val volumePageIntervalValue: TextView = root.findViewById(R.id.volume_page_interval_value)
            private val reverseVolumePage: SwitchCompat = root.findViewById(R.id.reverse_volume_page)
            private val pageAnimation: SwitchCompat = root.findViewById(R.id.page_animation)
            private val keepScreenOn: SwitchCompat = root.findViewById(R.id.keep_screen_on)
            private val readingFullscreen: SwitchCompat = root.findViewById(R.id.reading_fullscreen)

            init {
                val snap = activeSnapshot()
                val d = snap.display
                val c = snap.controls
                mBinding = true
                turnPageInterval.progress = (c.turnPageInterval - 1).coerceIn(0, turnPageInterval.max)
                updateTurnPageIntervalLabel(turnPageInterval.progress)
                volumePage.isChecked = c.volumePage
                volumePageInterval.progress = c.volumePageInterval.coerceIn(0, volumePageInterval.max)
                updateVolumePageIntervalLabel(volumePageInterval.progress)
                reverseVolumePage.isChecked = c.reverseVolumePage
                volumePageSubGroup.visibility = if (c.volumePage) View.VISIBLE else View.GONE
                pageAnimation.isChecked = !c.disablePageAnimation
                keepScreenOn.isChecked = d.keepScreenOn
                readingFullscreen.isChecked = d.readingFullscreen
                mBinding = false

                turnPageInterval.setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        updateTurnPageIntervalLabel(progress)
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        if (!mBinding) commitNow()
                    }
                })
                volumePage.setOnCheckedChangeListener { _: CompoundButton?, isChecked: Boolean ->
                    volumePageSubGroup.visibility = if (isChecked) View.VISIBLE else View.GONE
                    if (!mBinding) commitNow()
                }
                volumePageInterval.setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        updateVolumePageIntervalLabel(progress)
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        if (!mBinding) commitNow()
                    }
                })
                reverseVolumePage.setOnCheckedChangeListener { _: CompoundButton?, _: Boolean ->
                    if (!mBinding) commitNow()
                }
                pageAnimation.setOnCheckedChangeListener { _: CompoundButton?, _: Boolean ->
                    if (!mBinding) commitNow()
                }
                keepScreenOn.setOnCheckedChangeListener { _: CompoundButton?, _: Boolean ->
                    if (!mBinding) commitNow()
                }
                readingFullscreen.setOnCheckedChangeListener { _: CompoundButton?, _: Boolean ->
                    if (!mBinding) commitNow()
                }
            }

            fun readControls(): ReaderControlsConfig = ReaderControlsConfig(
                turnPageInterval = turnPageInterval.progress + 1,
                volumePage = volumePage.isChecked,
                volumePageInterval = volumePageInterval.progress,
                reverseVolumePage = reverseVolumePage.isChecked,
                disablePageAnimation = !pageAnimation.isChecked,
            )

            fun readDisplayFieldsInto(base: ReaderDisplayConfig): ReaderDisplayConfig = base.copy(
                keepScreenOn = keepScreenOn.isChecked,
                readingFullscreen = readingFullscreen.isChecked,
            )

            private fun updateTurnPageIntervalLabel(progress: Int) {
                turnPageIntervalValue.text = "${progress + 1}s"
            }

            private fun updateVolumePageIntervalLabel(progress: Int) {
                volumePageIntervalValue.text = "${progress + 1}×"
            }
        }

        fun needsRecreate(): Boolean = Settings.readTheme != mInitialReadTheme || Settings.readingFullscreen != mInitialReadingFullscreen

        private fun activeSnapshot(): ReaderSnapshot = mCurrentReaderSnapshot ?: mInitialSnapshot

        private fun ensureDisplayViews(): DisplayTabViews {
            mDisplayViews?.let { return it }
            return DisplayTabViews(mDisplayStub.inflate()).also { mDisplayViews = it }
        }

        private fun ensureControlsViews(): ControlsTabViews {
            mControlsViews?.let { return it }
            return ControlsTabViews(mControlsStub.inflate()).also { mControlsViews = it }
        }

        private fun selectTab(index: Int, animate: Boolean = false) {
            val previousTab = mCurrentTab
            if (animate && index == previousTab) return
            mCurrentTab = index
            if (index == 1) ensureDisplayViews()
            if (index == 2) ensureControlsViews()

            val pages = arrayOf(mLayoutPage, mDisplayViews?.root, mControlsViews?.root)
            for (i in pages.indices) {
                val page = pages[i] ?: continue
                page.animate().cancel()
                page.translationX = 0f
                page.alpha = 1f
                page.visibility = if (i == index) View.VISIBLE else View.GONE
            }

            if (animate) {
                pages[index]?.let { target ->
                    val isRtl = mContent.layoutDirection == View.LAYOUT_DIRECTION_RTL
                    val forward = index > previousTab
                    val direction = if (forward != isRtl) 1f else -1f
                    target.translationX = (24f * resources.displayMetrics.density) * direction
                    target.alpha = 0.25f
                    target.animate()
                        .translationX(0f)
                        .alpha(1f)
                        .setDuration(170L)
                        .setInterpolator(DecelerateInterpolator(1.6f))
                        .withLayer()
                        .start()
                }
            }

            for (i in mTabButtons.indices) {
                val active = i == index
                mTabButtons[i].isSelected = active
                mTabIndicators[i].visibility = if (active) View.VISIBLE else View.INVISIBLE
                mTabTexts[i].setTextColor(if (active) mTabSelectedColors else mTabUnselectedColors)
                mTabTexts[i].setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            if (animate && BuildConfig.DEBUG) {
                Log.d(TAG_EH_TEST, "reader_menu_tab index=$index")
            }
        }

        private fun updateScopeUi(perGallery: Boolean) {
            val showSubrow = perGallery || mHasGalleryOverride
            mPerGallerySubrow.visibility = if (showSubrow) View.VISIBLE else View.GONE
            if (showSubrow) {
                mPerGallerySummary.setText(
                    if (perGallery) {
                        R.string.gallery_menu_per_gallery_summary_on
                    } else {
                        R.string.gallery_menu_per_gallery_summary_off
                    },
                )
                mPerGalleryReset.visibility = if (mHasGalleryOverride) View.VISIBLE else View.GONE
            }
        }

        private fun updateDoublePageGapLabel(progress: Int) {
            mDoublePageGapValue.text = "$progress dp"
        }

        private fun resetToGlobalLayout() {
            val globalLayout = mReaderConfigResolver.sync(
                context = buildReaderContext(),
                showDevHud = mShowDevHud,
                previous = null,
                includeOverride = false,
            ).snapshot.layout
            mBinding = true
            mPerGallerySwitch.isChecked = false
            bindLayout(globalLayout)
            mBinding = false
            commitNow(
                scopeOverride = ReaderWriteScope.GLOBAL,
                clearOverride = true,
                layoutOverride = globalLayout,
            )
            updateScopeUi(false)
        }

        private fun bindLayout(layout: ReaderLayoutConfig) {
            mScreenRotation.setSelection(layout.screenRotation, false)
            mReadingDirection.setSelection(layout.readingDirection, false)
            mScaleMode.setSelection(layout.pageScaling, false)
            mStartPosition.setSelection(layout.startPosition, false)
            mDoublePageMode.isChecked = layout.doublePageMode
            mDoublePageModeLandscape.isChecked = layout.doublePageModeLandscape
            mDoublePageOffset.isChecked = layout.doublePageOffset
            mDoublePageGap.progress = layout.doublePageGapDp.coerceIn(0, mDoublePageGap.max)
            updateDoublePageGapLabel(mDoublePageGap.progress)
            mDoublePageSubGroup.visibility = if (layout.doublePageMode) View.VISIBLE else View.GONE
        }

        private fun commitNow(
            scopeOverride: ReaderWriteScope? = null,
            clearOverride: Boolean = false,
            layoutOverride: ReaderLayoutConfig? = null,
        ) {
            if (mGalleryView == null) return
            val layout = layoutOverride ?: ReaderLayoutConfig(
                screenRotation = mScreenRotation.selectedItemPosition,
                readingDirection = GalleryView.sanitizeLayoutMode(mReadingDirection.selectedItemPosition),
                pageScaling = GalleryView.sanitizeScaleMode(mScaleMode.selectedItemPosition),
                startPosition = GalleryView.sanitizeStartPosition(mStartPosition.selectedItemPosition),
                doublePageMode = mDoublePageMode.isChecked,
                doublePageModeLandscape = mDoublePageModeLandscape.isChecked,
                doublePageOffset = mDoublePageOffset.isChecked,
                doublePageGapDp = mDoublePageGap.progress,
            )
            val baseSnapshot = activeSnapshot()
            var display = baseSnapshot.display
            mDisplayViews?.let { display = it.readInto(display) }
            mControlsViews?.let { display = it.readDisplayFieldsInto(display) }
            val controls = mControlsViews?.readControls() ?: baseSnapshot.controls
            val context = buildReaderContext()
            val scope = scopeOverride ?: if (context.canScopePerGallery && mPerGallerySwitch.isChecked) {
                ReaderWriteScope.PER_GALLERY
            } else {
                ReaderWriteScope.GLOBAL
            }
            val transition = mReaderConfigResolver.commit(
                context = context,
                commit = ReaderMenuCommit(
                    scope = scope,
                    clearGalleryOverride = clearOverride,
                    layout = layout,
                    display = display,
                    controls = controls,
                ),
                previous = activeSnapshot(),
            )
            applyReaderTransition(transition, deferRecreate = true)
            mHasGalleryOverride = transition.snapshot.hasGalleryOverride
            if (context.canScopePerGallery) {
                updateScopeUi(mPerGallerySwitch.isChecked)
            }
        }

        private fun Spinner.onUserItemSelected(
            currentValue: () -> Int,
            transform: (Int) -> Int = { it },
            onCommit: (Int) -> Unit,
        ) {
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (mBinding) return
                    val normalized = transform(position)
                    if (normalized != currentValue()) {
                        onCommit(normalized)
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        }
    }

    private inner class NotifyTask : Runnable {
        private var mKey = 0
        private var mValue = 0

        fun setData(key: Int, value: Int) {
            mKey = key
            mValue = value
        }

        private fun onTapMenuArea() {
            val builder = AlertDialog.Builder(this@GalleryActivity)
            val helper = GalleryMenuHelper(builder.context)
            builder.setView(helper.view)
                .setNeutralButton(R.string.gallery_menu_more_settings) { _, _ ->
                    startActivity(SettingsActivity.createReadIntent(this@GalleryActivity))
                }
                .setPositiveButton(R.string.gallery_menu_done, null)
                .setOnDismissListener {
                    helper.release()
                    val needsRecreate = helper.needsRecreate()
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG_EH_TEST, "reader_menu_dismiss recreate=$needsRecreate")
                    }
                    if (needsRecreate) {
                        if (!isFinishing && !isDestroyed) {
                            recreate()
                        }
                    } else if (Settings.readingFullscreen && !isFinishing && !isDestroyed) {
                        insetsController?.hide(WindowInsetsCompat.Type.systemBars())
                    }
                }
            builder.create().applyAmoledBlack()
            if (BuildConfig.DEBUG) {
                Log.d(TAG_EH_TEST, "reader_menu_open tab=0")
            }
        }

        private fun onTapSliderArea() {
            if (mSeekBarPanel == null || mSize <= 0 || mCurrentIndex < 0) {
                return
            }
            SimpleHandler.getInstance().removeCallbacks(mHideSliderRunnable)
            if (mSeekBarPanel!!.isVisible) {
                hideSlider(mSeekBarPanel!!)
            } else {
                showSlider(mSeekBarPanel!!)
                SimpleHandler.getInstance().postDelayed(mHideSliderRunnable, AnimationConstants.SLIDER_HIDE_DELAY)
            }
        }

        private fun onTapErrorText(index: Int) {
            if (mGalleryProvider != null) {
                mGalleryProvider!!.forceRequest(index)
            }
        }

        private fun onLongPressPage(index: Int) {
            if (BuildConfig.DEBUG) {
                Log.d(TAG_EH_TEST, "reader_page_dialog page=$index")
            }
            showPageDialog(index)
        }

        override fun run() {
            if (isFinishing) return
            when (mKey) {
                NOTIFY_KEY_LAYOUT_MODE -> {
                    mLayoutMode = mValue
                    updateSlider()
                    updateReaderSidebarData(forceCenter = !mSidebarUserHasScrolled)
                }

                NOTIFY_KEY_SIZE -> {
                    mSize = mValue
                    updateSlider()
                    updateProgress()
                    updateReaderSidebarData(forceCenter = false)
                    if (BuildConfig.DEBUG && mSize > 0) {
                        Log.d(TAG_EH_TEST, "reader_ready size=$mSize page=$mCurrentIndex")
                    }
                }

                NOTIFY_KEY_CURRENT_INDEX -> {
                    val indexChanged = mCurrentIndex != mValue
                    mCurrentIndex = mValue
                    updateSlider()
                    updateProgress()
                    if (indexChanged) {
                        mSidebarUserHasScrolled = false
                        refreshReaderSidebarStructure(forceCenter = true)
                        if (BuildConfig.DEBUG) {
                            Log.d(TAG_EH_TEST, "reader_page page=$mCurrentIndex size=$mSize")
                        }
                    } else {
                        refreshReaderSidebarStructure(forceCenter = false)
                    }
                }

                NOTIFY_KEY_TAP_MENU_AREA -> onTapMenuArea()

                NOTIFY_KEY_TAP_SLIDER_AREA -> onTapSliderArea()

                NOTIFY_KEY_TAP_ERROR_TEXT -> onTapErrorText(mValue)

                NOTIFY_KEY_LONG_PRESS_PAGE -> onLongPressPage(mValue)
            }
            mNotifyTaskPool.push(this)
        }
    }

    private fun showReaderSidebarScrubBadge(position: Int, thumbCenterCoord: Float) {
        val badge = mReaderSidebarScrubBadge ?: return
        val indicator = mReaderSidebarScrollIndicator ?: return
        val label = mReaderSidebarAdapter?.getPageLabelForPosition(position) ?: return
        badge.text = label
        val barSize = getReaderSidebarPaneSize()
        val dividerSize = getReaderSidebarDividerSize()
        val gapPx = (10f * resources.displayMetrics.density).toInt()
        val offset = barSize + dividerSize + gapPx
        val lp = badge.layoutParams as? FrameLayout.LayoutParams ?: return
        if (mReaderSidebarDock.isHorizontalBar) {
            val desiredGravity = Gravity.START or Gravity.BOTTOM
            if (lp.gravity != desiredGravity || lp.marginStart != 0 || lp.marginEnd != 0 || lp.bottomMargin != offset) {
                lp.gravity = desiredGravity
                lp.marginStart = 0
                lp.marginEnd = 0
                lp.bottomMargin = offset
                badge.layoutParams = lp
            }
            val parentWidth = (badge.parent as? View)?.width ?: resources.displayMetrics.widthPixels
            val badgeWidth = badge.width.takeIf { it > 0 } ?: (56f * resources.displayMetrics.density).toInt()
            val edgeMargin = 16f * resources.displayMetrics.density
            val targetX = (indicator.left + thumbCenterCoord - badgeWidth / 2f).coerceIn(
                edgeMargin,
                (parentWidth - badgeWidth - edgeMargin).coerceAtLeast(edgeMargin),
            )
            badge.translationX = targetX
            badge.translationY = 0f
        } else {
            val onRight = mReaderSidebarDock == ReaderSidebarDock.RIGHT
            val desiredGravity = (if (onRight) Gravity.END else Gravity.START) or Gravity.TOP
            val desiredStart = if (onRight) 0 else offset
            val desiredEnd = if (onRight) offset else 0
            if (lp.gravity != desiredGravity || lp.marginStart != desiredStart || lp.marginEnd != desiredEnd || lp.bottomMargin != 0) {
                lp.gravity = desiredGravity
                lp.marginStart = desiredStart
                lp.marginEnd = desiredEnd
                lp.bottomMargin = 0
                badge.layoutParams = lp
            }
            val parentHeight = (badge.parent as? View)?.height ?: resources.displayMetrics.heightPixels
            val badgeHeight = badge.height.takeIf { it > 0 } ?: (28f * resources.displayMetrics.density).toInt()
            val verticalMargin = 16f * resources.displayMetrics.density
            val targetY = (indicator.top + thumbCenterCoord - badgeHeight / 2f).coerceIn(
                verticalMargin,
                (parentHeight - badgeHeight - verticalMargin).coerceAtLeast(verticalMargin),
            )
            badge.translationX = 0f
            badge.translationY = targetY
        }
        badge.bringToFront()
        if (!badge.isVisible) {
            badge.alpha = 0f
            badge.isVisible = true
        }
        if (badge.alpha < 1f) {
            badge.animate().cancel()
            badge.animate().alpha(1f).setDuration(100L).start()
        }
    }

    private fun hideReaderSidebarScrubBadge(immediate: Boolean = false) {
        val badge = mReaderSidebarScrubBadge ?: return
        badge.animate().cancel()
        if (immediate) {
            badge.alpha = 0f
            badge.isVisible = false
        } else if (badge.isVisible) {
            badge.animate()
                .alpha(0f)
                .setDuration(180L)
                .withEndAction { badge.isVisible = false }
                .start()
        }
    }

    private fun getReaderSidebarToggleRestAlpha(visible: Boolean = mReaderSidebarVisible): Float = when {
        visible -> READER_SIDEBAR_TOGGLE_OPEN_REST_ALPHA
        Settings.layoutReaderThumbnailSidebarToggleAutoHide -> READER_SIDEBAR_TOGGLE_HIDDEN_ALPHA
        else -> READER_SIDEBAR_TOGGLE_REST_ALPHA
    }

    private inner class GalleryAdapter(glRootView: GLRootView, provider: GalleryProvider) : SimpleAdapter(glRootView, provider) {
        override fun onDataChanged() {
            super.onDataChanged()
            if (mGalleryProvider != null) {
                val size = mGalleryProvider!!.size
                val task = mNotifyTaskPool.pop() ?: NotifyTask()
                task.setData(NOTIFY_KEY_SIZE, size)
                SimpleHandler.getInstance().post(task)
            }
        }

        override fun onPageFailed(index: Int, error: String?) {
            super.onPageFailed(index, error)
            mReaderSidebarAdapter?.notifyPageChanged(mReaderSidebarRecyclerView, index)
        }
    }

    companion object {
        private const val HUD_SLOT_CLOCK = 0
        private const val HUD_SLOT_PROGRESS = 1
        private const val HUD_SLOT_BATTERY = 2
        private const val HUD_SLOT_COUNT = 3
        private const val HUD_SAMPLE_BAND_MAX_HEIGHT = 12
        private val HUD_COLOR_ON_LIGHT = Color.rgb(66, 66, 66)
        private val HUD_COLOR_ON_DARK = Color.WHITE
        private const val SIDEBAR_SCROLL_DEBOUNCE_MS = 80L
        const val ACTION_EH = "eh"
        const val KEY_ACTION = "action"
        const val KEY_FILENAME = "filename"
        const val KEY_URI = "uri"
        const val KEY_GALLERY_INFO = "gallery_info"
        const val KEY_INITIAL_READER_PREVIEWS = "initial_reader_previews"
        const val KEY_PAGE = "page"
        const val KEY_CURRENT_INDEX = "current_index"
        private const val KEY_USER_LAYOUT_MODE = "user_layout_mode"
        private const val KEY_SHOW_DEV_HUD = "show_dev_hud"
        private const val READER_SIDEBAR_TOGGLE_OPEN_REST_ALPHA = 0.62f
        private const val READER_SIDEBAR_TOGGLE_REST_ALPHA = 0.45f
        private const val READER_SIDEBAR_TOGGLE_HIDDEN_ALPHA = 0f
        private const val NOTIFY_KEY_LAYOUT_MODE = 0
        private const val NOTIFY_KEY_SIZE = 1
        private const val NOTIFY_KEY_CURRENT_INDEX = 2
        private const val NOTIFY_KEY_TAP_SLIDER_AREA = 3
        private const val NOTIFY_KEY_TAP_MENU_AREA = 4
        private const val NOTIFY_KEY_TAP_ERROR_TEXT = 5
        private const val NOTIFY_KEY_LONG_PRESS_PAGE = 6
        private const val READER_SIDEBAR_MIN_WIDTH_DP = 56
        private const val READER_SIDEBAR_MIN_BOTTOM_HEIGHT_DP = 112
        private const val TAG_EH_TEST = "EhTest"
    }
}
