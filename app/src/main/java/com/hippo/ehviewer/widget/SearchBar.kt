/*
 * Copyright 2015 Hippo Seven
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
package com.hippo.ehviewer.widget

import android.animation.Animator
import android.animation.ObjectAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Bundle
import android.os.Parcelable
import android.text.Editable
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.Keep
import androidx.core.graphics.withSave
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.hippo.easyrecyclerview.EasyRecyclerView
import com.hippo.easyrecyclerview.LinearDividerItemDecoration
import com.hippo.ehviewer.EhApplication.Companion.searchDatabase
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhTagDatabase
import com.hippo.ehviewer.client.TagSuggestionResult
import com.hippo.util.getParcelableCompat
import com.hippo.util.launchIO
import com.hippo.util.withUIContext
import com.hippo.view.ViewTransition
import com.hippo.yorozuya.AnimationUtils
import com.hippo.yorozuya.LayoutUtils
import com.hippo.yorozuya.MathUtils
import com.hippo.yorozuya.SimpleAnimatorListener
import com.hippo.yorozuya.ViewUtils
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import rikka.core.res.resolveColor
import kotlin.math.roundToLong

class SearchBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : MaterialCardView(context, attrs),
    View.OnClickListener,
    TextView.OnEditorActionListener,
    TextWatcher,
    SearchEditText.SearchEditTextListener {
    private val mRect = Rect()
    private var mState = STATE_NORMAL
    private var mWidth = 0
    private var mHeight = 0
    private var mBaseHeight = 0
    private var mProgress = 0f
    private var mMenuButton: ImageView
    private var mTitleTextView: TextView
    private var mActionButton: ImageView
    private var mEditText: SearchEditText
    private var mListContainer: View
    private var mListView: EasyRecyclerView
    private var mListHeader: View
    private var mSyntaxMode = SearchSyntaxMode.NONE
    private var mSyntaxExpanded = false
    private var mViewTransition: ViewTransition
    private var mSuggestionAdapter: SuggestionAdapter
    private var mSuggestionList = listOf<Suggestion>()
    private var suggestionJob: Job? = null
    private var rightActionClearsText = true
    private var mAllowEmptySearch = true
    private var mInAnimation = false
    private var mProgressAnimator: ObjectAnimator? = null
    private var mBackPreviewActive = false
    private var mBackPreviewStartProgress = 1f
    private var mHelper: Helper? = null
    private var mSuggestionProvider: SuggestionProvider? = null
    private var mOnStateChangeListener: OnStateChangeListener? = null

    init {
        val inflater = LayoutInflater.from(context)
        inflater.inflate(R.layout.widget_search_bar, this)
        mMenuButton = ViewUtils.`$$`(this, R.id.search_menu) as ImageView
        mTitleTextView = ViewUtils.`$$`(this, R.id.search_title) as TextView
        mActionButton = ViewUtils.`$$`(this, R.id.search_action) as ImageView
        mEditText = ViewUtils.`$$`(this, R.id.search_edit_text) as SearchEditText
        mListContainer = ViewUtils.`$$`(this, R.id.list_container)
        mListView = ViewUtils.`$$`(mListContainer, R.id.search_bar_list) as EasyRecyclerView
        mListHeader = ViewUtils.`$$`(mListContainer, R.id.list_header)
        mViewTransition = ViewTransition(mTitleTextView, mEditText)

        mMenuButton.setOnClickListener(this)
        mTitleTextView.setOnClickListener(this)
        mActionButton.setOnClickListener(this)
        mEditText.setSearchEditTextListener(this)
        mEditText.setOnEditorActionListener(this)
        mEditText.addTextChangedListener(this)

        // Get base height (top bar only, list container still gone)
        ViewUtils.measureView(
            this,
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
        )
        mBaseHeight = measuredHeight

        mSuggestionAdapter = SuggestionAdapter(inflater)
        mListView.adapter = mSuggestionAdapter
        val decoration = LinearDividerItemDecoration(
            LinearDividerItemDecoration.VERTICAL,
            context.theme.resolveColor(R.attr.dividerColor),
            LayoutUtils.dp2pix(context, 1f),
        )
        decoration.setShowLastDivider(false)
        mListView.addItemDecoration(decoration)
        mListView.layoutManager = LinearLayoutManager(context)
    }

    private fun addListHeader() {
        mListHeader.visibility = VISIBLE
    }

    private fun removeListHeader() {
        mListHeader.visibility = GONE
    }

    @SuppressLint("NotifyDataSetChanged")
    @OptIn(DelicateCoroutinesApi::class)
    private fun updateSuggestions(scrollToTop: Boolean = true) {
        val query = mEditText.text.toString()
        suggestionJob?.cancel()
        suggestionJob = launchIO {
            val suggestions = mergedSuggestionFlow(query).toList()
            withUIContext {
                if (!isAttachedToWindow || query != mEditText.text.toString()) return@withUIContext
                mSuggestionList = suggestions
                if (mSuggestionList.isEmpty()) {
                    removeListHeader()
                } else {
                    addListHeader()
                }
                mSuggestionAdapter.notifyDataSetChanged()
                if (scrollToTop) {
                    mListView.scrollToPosition(0)
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        suggestionJob?.cancel()
        mBackPreviewActive = false
        cancelProgressAnimator()
        super.onDetachedFromWindow()
    }

    fun setRightActionClearsText(clearsText: Boolean) {
        rightActionClearsText = clearsText
        updateActionDescriptions()
    }

    private fun updateActionDescriptions() {
        mMenuButton.contentDescription = context.getString(
            if (mState == STATE_NORMAL) R.string.ui_open_navigation else R.string.ui_back,
        )
        mActionButton.contentDescription = context.getString(
            when {
                mState == STATE_NORMAL -> R.string.search
                mEditText.length() == 0 -> R.string.ui_close_search
                rightActionClearsText -> R.string.ui_clear_search
                else -> R.string.search
            },
        )
    }

    private fun mergedSuggestionFlow(text: String): Flow<Suggestion> = flow {
        mSuggestionProvider?.run { providerSuggestions(text)?.forEach { emit(it) } }
        if (text.isEmpty()) {
            if (mSyntaxMode != SearchSyntaxMode.NONE) {
                emit(SyntaxToggleSuggestion(mSyntaxExpanded))
                if (mSyntaxExpanded) {
                    SearchSyntaxHelper.qualifiersForMode(mSyntaxMode)
                        .filter { it.behavior != InsertBehavior.SUFFIX_ON_WORD }
                        .forEach { emit(QualifierSuggestion(it)) }
                }
            }
            searchDatabase.getSuggestions("", MAX_EMPTY_HISTORY_SUGGESTIONS).forEach {
                emit(KeywordSuggestion(it))
            }
            return@flow
        }

        val activeToken = SearchSyntaxHelper.extractActiveToken(text)
        if (mSyntaxMode != SearchSyntaxMode.NONE && activeToken.rawToken.isNotEmpty()) {
            SearchSyntaxHelper.exactPrefixHint(mSyntaxMode, activeToken.rawToken)?.let {
                emit(SyntaxHintSuggestion(it))
            }
            SearchSyntaxHelper.matchQualifiers(mSyntaxMode, activeToken.rawToken).forEach {
                emit(QualifierSuggestion(it))
            }
        }
        searchDatabase.getSuggestions(text, MAX_TYPING_HISTORY_SUGGESTIONS).forEach {
            emit(KeywordSuggestion(it))
        }
        if (EhTagDatabase.isInitialized()) {
            val translate = Settings.showTagTranslations && EhTagDatabase.isTranslatable(context)
            val match = SearchSyntaxHelper.queryTagSuggestions(text, translate, MAX_TAG_SUGGESTIONS)
            match?.results?.forEach { result ->
                emit(TagSuggestion(result, match.operatorPrefix, translate, match.replaceStart))
            }
        }
    }

    fun setSyntaxMode(mode: SearchSyntaxMode) {
        if (mSyntaxMode != mode) {
            mSyntaxMode = mode
            mSyntaxExpanded = false
        }
    }

    private fun insertSyntaxToken(qualifier: SearchQualifier, replacePartialToken: Boolean) {
        val editable = mEditText.text ?: return
        val rawStart = mEditText.selectionStart
        val rawEnd = mEditText.selectionEnd
        val selStart = (if (rawStart >= 0) rawStart else editable.length).coerceIn(0, editable.length)
        val selEnd = (if (rawEnd >= 0) rawEnd else selStart).coerceIn(selStart, editable.length)
        val beforeCursor = editable.substring(0, selStart)
        val afterCursor = editable.substring(selEnd)

        when (qualifier.behavior) {
            InsertBehavior.SUFFIX_ON_WORD -> {
                if (beforeCursor.isEmpty() || beforeCursor.endsWith(" ") || beforeCursor.endsWith("$")) {
                    return
                }
                val suffix = if (afterCursor.isEmpty() || afterCursor.startsWith(" ")) "$ " else "$"
                editable.replace(selStart, selEnd, suffix)
                mEditText.setSelection((selStart + suffix.length).coerceAtMost(editable.length))
            }

            InsertBehavior.SURROUND_QUOTES -> {
                if (selStart != selEnd) {
                    val selected = editable.substring(selStart, selEnd)
                    val trailing = if (afterCursor.isEmpty() || !afterCursor.startsWith(" ")) " " else ""
                    val wrapped = "\"$selected\"$trailing"
                    editable.replace(selStart, selEnd, wrapped)
                    mEditText.setSelection((selStart + wrapped.length).coerceAtMost(editable.length))
                } else {
                    val needLeadingSpace = beforeCursor.isNotEmpty() &&
                        !beforeCursor.endsWith(" ") &&
                        !beforeCursor.endsWith(":") &&
                        !beforeCursor.endsWith("-") &&
                        !beforeCursor.endsWith("~")
                    val needTrailingSpace = afterCursor.isNotEmpty() && !afterCursor.startsWith(" ")
                    val insert = buildString {
                        if (needLeadingSpace) append(' ')
                        append("\"\"")
                        if (needTrailingSpace) append(' ')
                    }
                    val cursorOffset = (if (needLeadingSpace) 1 else 0) + 1
                    editable.replace(selStart, selEnd, insert)
                    mEditText.setSelection((selStart + cursorOffset).coerceAtMost(editable.length))
                }
            }

            InsertBehavior.PREFIX -> {
                if (replacePartialToken) {
                    val lastSpaceIdx = beforeCursor.lastIndexOf(' ')
                    val tokenStart = if (lastSpaceIdx >= 0) lastSpaceIdx + 1 else 0
                    val currentToken = beforeCursor.substring(tokenStart)
                    val (opPrefix, _) = SearchSyntaxHelper.splitOperatorPrefix(currentToken)
                    val inserted = opPrefix + qualifier.token
                    editable.replace(tokenStart, selEnd, inserted)
                    mEditText.setSelection((tokenStart + inserted.length).coerceAtMost(editable.length))
                } else {
                    val afterOperator = beforeCursor.endsWith("-") || beforeCursor.endsWith("~")
                    val needLeadingSpace = beforeCursor.isNotEmpty() &&
                        !beforeCursor.endsWith(" ") &&
                        !(afterOperator && qualifier.token.endsWith(":"))
                    val inserted = if (needLeadingSpace) " ${qualifier.token}" else qualifier.token
                    editable.replace(selStart, selEnd, inserted)
                    mEditText.setSelection((selStart + inserted.length).coerceAtMost(editable.length))
                }
            }
        }
        mEditText.requestFocus()
    }

    fun setAllowEmptySearch(allowEmptySearch: Boolean) {
        mAllowEmptySearch = allowEmptySearch
    }

    fun setEditTextHint(hint: CharSequence) {
        mEditText.hint = hint
    }

    fun setHelper(helper: Helper) {
        mHelper = helper
    }

    fun setOnStateChangeListener(listener: OnStateChangeListener) {
        mOnStateChangeListener = listener
    }

    fun setSuggestionProvider(suggestionProvider: SuggestionProvider) {
        mSuggestionProvider = suggestionProvider
    }

    fun setText(text: String) {
        mEditText.setText(text)
    }

    fun cursorToEnd() {
        mEditText.setSelection(mEditText.length())
    }

    fun setTitle(title: String) {
        mTitleTextView.text = title
    }

    fun setLeftDrawable(drawable: Drawable) {
        mMenuButton.setImageDrawable(drawable)
    }

    fun setRightDrawable(drawable: Drawable) {
        mActionButton.setImageDrawable(drawable)
    }

    fun applySearch() {
        val query = mEditText.text.toString().trim { it <= ' ' }
        if (!mAllowEmptySearch && query.isEmpty()) {
            return
        }
        // Put it into db
        searchDatabase.addQuery(query)
        // Callback
        mHelper?.onApplySearch(query)
    }

    override fun onClick(v: View) {
        if (v === mTitleTextView) {
            mHelper?.onClickTitle()
        } else if (v === mMenuButton) {
            mHelper?.onClickLeftIcon()
        } else if (v === mActionButton) {
            mHelper?.onClickRightIcon()
        }
    }

    override fun onEditorAction(v: TextView, actionId: Int, event: KeyEvent?): Boolean {
        if (v === mEditText) {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_NULL) {
                applySearch()
                return true
            }
        }
        return false
    }

    fun getState(): Int = mState

    fun setState(state: Int, animation: Boolean = true) {
        if (mState != state) {
            val oldState = mState
            mState = state
            updateActionDescriptions()
            when (oldState) {
                STATE_NORMAL -> {
                    mViewTransition.showView(1, animation)
                    mEditText.requestFocus()
                    if (state == STATE_SEARCH_LIST) {
                        showImeAndSuggestionsList(animation)
                    }
                    mOnStateChangeListener?.onStateChange(this, state, oldState, animation)
                }

                STATE_SEARCH -> {
                    if (state == STATE_NORMAL) {
                        mEditText.clearFocus()
                        mViewTransition.showView(0, animation)
                    } else if (state == STATE_SEARCH_LIST) {
                        showImeAndSuggestionsList(animation)
                    }
                    mOnStateChangeListener?.onStateChange(this, state, oldState, animation)
                }

                STATE_SEARCH_LIST -> {
                    hideImeAndSuggestionsList(animation)
                    if (state == STATE_NORMAL) {
                        mEditText.clearFocus()
                        mViewTransition.showView(0, animation)
                    }
                    mOnStateChangeListener?.onStateChange(this, state, oldState, animation)
                }
            }
            mEditText.refreshBackCallback()
        }
    }

    @Keep
    private fun showImeAndSuggestionsList(animation: Boolean) {
        // Show ime
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(mEditText, 0)
        // update suggestion for show suggestions list
        updateSuggestions()
        // Show suggestions list
        if (animation) {
            val oa = ObjectAnimator.ofFloat(this, "progress", mProgress, 1f)
            oa.duration = ANIMATE_TIME
            oa.interpolator = AnimationUtils.FAST_SLOW_INTERPOLATOR
            oa.addListener(object : SimpleAnimatorListener() {
                override fun onAnimationStart(animation: Animator) {
                    mListContainer.visibility = VISIBLE
                    mEditText.refreshBackCallback()
                    mInAnimation = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (mProgressAnimator === animation) {
                        mProgressAnimator = null
                        mInAnimation = false
                    }
                }
            })
            oa.setAutoCancel(true)
            mProgressAnimator = oa
            oa.start()
        } else {
            cancelProgressAnimator()
            mListContainer.visibility = VISIBLE
            mEditText.refreshBackCallback()
            progress = 1f
        }
    }

    private fun cancelProgressAnimator() {
        // Cancel fires onAnimationEnd synchronously; clear the reference first
        // so the end callback does not touch visibility after we set it below.
        val animator = mProgressAnimator
        mProgressAnimator = null
        animator?.cancel()
        mInAnimation = false
    }

    fun startBackPreview(): Boolean {
        if (mState != STATE_SEARCH_LIST || !mListContainer.isVisible) {
            return false
        }
        mBackPreviewStartProgress = if (mProgress > 0f) mProgress else 1f
        cancelProgressAnimator()
        mBackPreviewActive = true
        mInAnimation = true
        return true
    }

    fun seekBackPreview(backProgress: Float) {
        if (!mBackPreviewActive || mState != STATE_SEARCH_LIST) {
            return
        }
        mInAnimation = true
        progress = (mBackPreviewStartProgress * (1f - backProgress.coerceIn(0f, 1f))).coerceIn(0f, 1f)
    }

    fun cancelBackPreview(animate: Boolean = true) {
        if (!mBackPreviewActive) {
            return
        }
        mBackPreviewActive = false
        if (mState != STATE_SEARCH_LIST) {
            mInAnimation = false
            clipBounds = null
            invalidate()
            return
        }
        if (animate && mProgress < 1f) {
            val oa = ObjectAnimator.ofFloat(this, "progress", mProgress, 1f)
            oa.duration = (ANIMATE_TIME * (1f - mProgress)).roundToLong().coerceAtLeast(0L)
            oa.interpolator = AnimationUtils.FAST_SLOW_INTERPOLATOR
            oa.addListener(object : SimpleAnimatorListener() {
                override fun onAnimationStart(animation: Animator) {
                    mInAnimation = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (mProgressAnimator === animation) {
                        mProgressAnimator = null
                        mInAnimation = false
                        clipBounds = null
                        invalidate()
                    }
                }
            })
            oa.setAutoCancel(true)
            mProgressAnimator = oa
            oa.start()
        } else {
            cancelProgressAnimator()
            progress = 1f
            clipBounds = null
            invalidate()
        }
    }

    fun finishBackPreviewOnCommit() {
        mBackPreviewActive = false
    }

    private fun hideImeAndSuggestionsList(animation: Boolean) {
        mBackPreviewActive = false
        mSyntaxExpanded = false
        // Hide ime
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(windowToken, 0)
        // Hide suggestions list
        if (animation && mProgress > 0.01f) {
            val oa = ObjectAnimator.ofFloat(this, "progress", mProgress, 0f)
            oa.duration = (ANIMATE_TIME * mProgress).roundToLong().coerceAtLeast(0L)
            oa.interpolator = AnimationUtils.SLOW_FAST_INTERPOLATOR
            oa.addListener(object : SimpleAnimatorListener() {
                override fun onAnimationStart(animation: Animator) {
                    mInAnimation = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (mProgressAnimator === animation) {
                        mListContainer.visibility = GONE
                        mProgressAnimator = null
                        mInAnimation = false
                        clipBounds = null
                        invalidate()
                    }
                }
            })
            oa.setAutoCancel(true)
            mProgressAnimator = oa
            oa.start()
        } else {
            cancelProgressAnimator()
            progress = 0f
            mListContainer.visibility = GONE
            clipBounds = null
            invalidate()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (mListContainer.isVisible) {
            mWidth = right - left
            mHeight = bottom - top
        }
    }

    @Keep
    override fun getProgress(): Float = mProgress

    @Keep
    override fun setProgress(progress: Float) {
        mProgress = progress
        invalidate()
    }

    fun getEditText(): SearchEditText = mEditText

    override fun draw(canvas: Canvas) {
        if (mInAnimation && mHeight != 0 && mBaseHeight != 0) {
            canvas.withSave {
                val bottom = MathUtils.lerp(mBaseHeight, mHeight, mProgress)
                mRect.set(0, 0, mWidth, bottom)
                canvas.clipRect(mRect)
                super.draw(canvas)
            }
        } else {
            if (clipBounds != null) {
                clipBounds = null
            }
            super.draw(canvas)
        }
    }

    override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {
        // Empty
    }

    override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {
        // Empty
    }

    override fun afterTextChanged(s: Editable) {
        if (s.isNotEmpty()) {
            mSyntaxExpanded = false
        }
        updateActionDescriptions()
        updateSuggestions()
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        // Empty
    }

    override fun onClick() {
        mHelper?.onSearchEditTextClick()
    }

    override fun shouldInterceptSearchBack(): Boolean =
        mState == STATE_SEARCH_LIST && mListContainer.isVisible && (mHelper?.canHandleSearchBack() == true)

    override fun onSearchBack() {
        finishBackPreviewOnCommit()
        mHelper?.onSearchEditTextBackPressed()
    }

    override fun onSearchBackStarted() {
        startBackPreview()
    }

    override fun onSearchBackProgressed(progress: Float) {
        seekBackPreview(progress)
    }

    override fun onSearchBackCancelled() {
        cancelBackPreview(animate = true)
    }

    override fun onReceiveContent(uri: Uri?) {
        mHelper?.onReceiveContent(uri)
    }

    override fun onSaveInstanceState(): Parcelable {
        val state = Bundle()
        state.putParcelable(STATE_KEY_SUPER, super.onSaveInstanceState())
        state.putInt(STATE_KEY_STATE, mState)
        return state
    }

    override fun onRestoreInstanceState(state: Parcelable) {
        if (state is Bundle) {
            super.onRestoreInstanceState(state.getParcelableCompat(STATE_KEY_SUPER))
            setState(state.getInt(STATE_KEY_STATE), false)
        }
    }

    private fun wrapTagKeyword(keyword: String): String =
        SearchSyntaxHelper.wrapTagKeyword(keyword)

    interface Helper {
        fun onClickTitle()
        fun onClickLeftIcon()
        fun onClickRightIcon()
        fun onSearchEditTextClick()
        fun onApplySearch(query: String)
        fun onSearchEditTextBackPressed()
        fun canHandleSearchBack(): Boolean = true
        fun onReceiveContent(uri: Uri?)
    }

    interface OnStateChangeListener {
        fun onStateChange(searchBar: SearchBar, newState: Int, oldState: Int, animation: Boolean)
    }

    interface SuggestionProvider {
        fun providerSuggestions(text: String): List<Suggestion>?
    }

    abstract class Suggestion {
        abstract fun getText(textView: TextView): CharSequence?
        abstract fun onClick()
        open fun onLongClick(): Boolean = false
        open fun getBadgeText(): CharSequence? = null
        open fun getBadgeColor(): Int? = null

        @DrawableRes
        open fun getIconRes(): Int? = null

        @DrawableRes
        open fun getTrailingIconRes(): Int? = null
        open fun getTrailingIconRotation(): Float = 0f
    }

    private class SuggestionHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val icon: ImageView = itemView.findViewById(R.id.suggestion_icon)
        val badge: TextView = itemView.findViewById(R.id.suggestion_badge)
        val text1: TextView = itemView.findViewById(android.R.id.text1)
        val text2: TextView = itemView.findViewById(android.R.id.text2)
        val trailingIcon: ImageView = itemView.findViewById(R.id.suggestion_trailing_icon)
    }

    private inner class SuggestionAdapter(
        private val mInflater: LayoutInflater,
    ) : RecyclerView.Adapter<SuggestionHolder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SuggestionHolder =
            SuggestionHolder(mInflater.inflate(R.layout.item_search_suggestion, parent, false))

        override fun onBindViewHolder(holder: SuggestionHolder, position: Int) {
            val suggestion = mSuggestionList[position]
            val iconRes = suggestion.getIconRes()
            if (iconRes != null) {
                holder.icon.setImageResource(iconRes)
                holder.icon.visibility = VISIBLE
            } else {
                holder.icon.setImageDrawable(null)
                holder.icon.visibility = GONE
            }

            val trailingRes = suggestion.getTrailingIconRes()
            if (trailingRes != null) {
                holder.trailingIcon.setImageResource(trailingRes)
                holder.trailingIcon.rotation = suggestion.getTrailingIconRotation()
                holder.trailingIcon.visibility = VISIBLE
            } else {
                holder.trailingIcon.setImageDrawable(null)
                holder.trailingIcon.visibility = GONE
            }

            val badgeText = suggestion.getBadgeText()
            if (badgeText != null) {
                holder.badge.text = badgeText
                val badgeColor = suggestion.getBadgeColor() ?: DEFAULT_BADGE_COLOR
                holder.badge.backgroundTintList = ColorStateList.valueOf(badgeColor)
                holder.badge.visibility = VISIBLE
            } else {
                holder.badge.text = ""
                holder.badge.visibility = GONE
            }

            val text1 = suggestion.getText(holder.text1)
            val text2 = suggestion.getText(holder.text2)
            holder.text1.text = text1
            if (text2 == null) {
                holder.text2.visibility = GONE
                holder.text2.text = ""
            } else {
                holder.text2.visibility = VISIBLE
                holder.text2.text = text2
            }

            holder.itemView.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos in mSuggestionList.indices) {
                    mSuggestionList[pos].onClick()
                }
            }
            holder.itemView.setOnLongClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos in mSuggestionList.indices) {
                    return@setOnLongClickListener mSuggestionList[pos].onLongClick()
                }
                false
            }
        }

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getItemCount(): Int = mSuggestionList.size
    }

    inner class SyntaxToggleSuggestion(
        private val expanded: Boolean,
    ) : Suggestion() {
        override fun getIconRes(): Int = R.drawable.v_filter_dark_x24

        override fun getTrailingIconRes(): Int = R.drawable.v_arrow_drop_down

        override fun getTrailingIconRotation(): Float = if (expanded) 180f else 0f

        override fun getText(textView: TextView): CharSequence? = if (textView.id == android.R.id.text1) {
            context.getString(
                if (expanded) R.string.search_syntax_toggle_collapse else R.string.search_syntax_toggle_expand,
            )
        } else if (expanded) {
            null
        } else {
            context.getString(
                if (mSyntaxMode == SearchSyntaxMode.FAVORITES) {
                    R.string.search_syntax_toggle_summary_favorites
                } else {
                    R.string.search_syntax_toggle_summary_gallery
                },
            )
        }

        override fun onClick() {
            mSyntaxExpanded = !mSyntaxExpanded
            updateSuggestions(scrollToTop = true)
        }
    }

    inner class QualifierSuggestion(
        private val qualifier: SearchQualifier,
    ) : Suggestion() {
        override fun getBadgeText(): CharSequence = qualifier.token

        override fun getBadgeColor(): Int = FILTER_BADGE_COLOR

        override fun getText(textView: TextView): CharSequence? = if (textView.id == android.R.id.text1) {
            context.getString(qualifier.chipLabelRes)
        } else {
            context.getString(qualifier.descriptionRes)
        }

        override fun onClick() {
            insertSyntaxToken(qualifier, replacePartialToken = mEditText.text?.isNotEmpty() == true)
        }
    }

    inner class SyntaxHintSuggestion(
        private val qualifier: SearchQualifier,
    ) : Suggestion() {
        override fun getBadgeText(): CharSequence = context.getString(R.string.search_syntax_badge_hint)

        override fun getBadgeColor(): Int = HINT_BADGE_COLOR

        override fun getText(textView: TextView): CharSequence? = if (textView.id == android.R.id.text1) {
            if (qualifier.quoteValue) "${qualifier.token}\"\"" else qualifier.token
        } else {
            qualifier.valueHintRes?.let { context.getString(it) }
        }

        override fun onClick() {
            val text = mEditText.text?.toString().orEmpty()
            if (qualifier.quoteValue && text.endsWith(":")) {
                insertSyntaxToken(
                    qualifier.copy(token = "\"\"", behavior = InsertBehavior.SURROUND_QUOTES),
                    replacePartialToken = false,
                )
            }
        }
    }

    inner class TagSuggestion(
        private val result: TagSuggestionResult,
        private val operatorPrefix: String,
        private val translate: Boolean,
        private val replaceStart: Int,
    ) : Suggestion() {
        override fun getBadgeText(): CharSequence? =
            EhTagDatabase.getNamespaceLabel(result.prefix, translate) ?: result.prefix

        override fun getBadgeColor(): Int = NAMESPACE_BADGE_COLORS[result.prefix] ?: DEFAULT_BADGE_COLOR

        override fun getText(textView: TextView): CharSequence? = if (textView.id == android.R.id.text1) {
            when {
                result.isNamespace -> result.fullKeyword
                result.translation != null -> result.translation
                else -> "$operatorPrefix${result.fullKeyword}"
            }
        } else {
            val opLabel = SearchSyntaxHelper.formatOperatorLabel(context, operatorPrefix)
            when {
                result.isNamespace -> context.getString(R.string.search_syntax_namespace_desc, result.fullKeyword)
                result.translation != null -> {
                    val syntax = "$operatorPrefix${result.fullKeyword}"
                    if (opLabel != null) "$syntax · $opLabel" else syntax
                }
                else -> opLabel
            }
        }

        override fun onClick() {
            val editable = mEditText.text as Editable
            val current = editable.toString()
            val keyword = wrapTagKeyword("$operatorPrefix${result.fullKeyword}")
            val safeStart = replaceStart.coerceIn(0, current.length)
            val newKeywords = current.substring(0, safeStart) + keyword
            mEditText.setText(newKeywords)
            mEditText.setSelection(newKeywords.length)
        }
    }

    inner class KeywordSuggestion(
        private val mKeyword: String,
    ) : Suggestion() {
        override fun getIconRes(): Int = R.drawable.v_history_black_x24

        override fun getText(textView: TextView): CharSequence? = if (textView.id == android.R.id.text1) {
            mKeyword
        } else {
            null
        }

        override fun onClick() {
            mEditText.setText(mKeyword)
            mEditText.setSelection(mEditText.length())
        }

        override fun onLongClick(): Boolean {
            searchDatabase.deleteQuery(mKeyword)
            updateSuggestions(false)
            return true
        }
    }

    companion object {
        const val STATE_NORMAL = 0
        const val STATE_SEARCH = 1
        const val STATE_SEARCH_LIST = 2
        private const val STATE_KEY_SUPER = "super"
        private const val STATE_KEY_STATE = "state"
        private const val ANIMATE_TIME = 300L
        private const val MAX_EMPTY_HISTORY_SUGGESTIONS = 128
        private const val MAX_TYPING_HISTORY_SUGGESTIONS = 3
        private const val MAX_TAG_SUGGESTIONS = 40
        internal const val DEFAULT_BADGE_COLOR = 0xFF546E7A.toInt()
        private const val FILTER_BADGE_COLOR = 0xFF455A64.toInt()
        private const val HINT_BADGE_COLOR = 0xFF5E35B1.toInt()
        internal val NAMESPACE_BADGE_COLORS = mapOf(
            "f" to 0xFFD81B60.toInt(),
            "m" to 0xFF1E88E5.toInt(),
            "p" to 0xFFEF6C00.toInt(),
            "c" to 0xFF2E7D32.toInt(),
            "a" to 0xFF8E24AA.toInt(),
            "g" to 0xFF5E35B1.toInt(),
            "l" to 0xFF00897B.toInt(),
            "x" to 0xFF6D4C41.toInt(),
            "cos" to 0xFF00838F.toInt(),
            "loc" to 0xFF558B2F.toInt(),
            "o" to 0xFF546E7A.toInt(),
            "r" to 0xFFE64A19.toInt(),
        )
    }
}
