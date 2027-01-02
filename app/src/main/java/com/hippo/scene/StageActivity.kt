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
package com.hippo.scene

import android.app.assist.AssistContent
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.transition.TransitionManager
import com.hippo.ehviewer.BuildConfig
import com.hippo.ehviewer.R
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.ui.EhActivity
import com.hippo.scene.SceneFragment.LaunchMode
import com.hippo.yorozuya.AssertUtils
import com.hippo.yorozuya.IntIdGenerator
import java.util.concurrent.atomic.AtomicInteger

abstract class StageActivity : EhActivity() {
    private val mSceneTagList = ArrayList<String?>()
    private val mDelaySceneTagList = ArrayList<String?>()
    private val mIdGenerator = AtomicInteger()
    private val mSceneViewComparator = SceneViewComparator()
    private var stageId = IntIdGenerator.INVALID_ID
    abstract val containerViewId: Int

    /**
     * @return `true` for start scene
     */
    private fun startSceneFromIntent(intent: Intent): Boolean {
        val clazzStr = intent.getStringExtra(KEY_SCENE_NAME) ?: return false
        val clazz: Class<*> = try {
            Class.forName(clazzStr)
        } catch (e: ClassNotFoundException) {
            Log.e(TAG, "Can't find class $clazzStr", e)
            return false
        }
        val args = intent.getBundleExtra(KEY_SCENE_ARGS)
        val announcer = onStartSceneFromIntent(clazz, args) ?: return false
        startScene(announcer)
        return true
    }

    /**
     * Start scene from `Intent`, it might be not safe,
     * Correct it here.
     *
     * @return `null` for do not start scene
     */
    protected open fun onStartSceneFromIntent(clazz: Class<*>, args: Bundle?): Announcer? = Announcer(clazz).setArgs(args)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (ACTION_START_SCENE != intent.action || !startSceneFromIntent(intent)) {
            onUnrecognizedIntent(intent)
        }
    }

    protected abstract val launchAnnouncer: Announcer?

    /**
     * Can't recognize intent in first time `onCreate` and `onNewIntent`,
     * null included.
     */
    protected open fun onUnrecognizedIntent(intent: Intent?) {}

    /**
     * Call `setContentView` here. Do **NOT** call `startScene` here
     */
    protected abstract fun onCreate2(savedInstanceState: Bundle?)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            stageId = savedInstanceState.getInt(KEY_STAGE_ID, IntIdGenerator.INVALID_ID)
            val list = savedInstanceState.getStringArrayList(KEY_SCENE_TAG_LIST)
            if (list != null) {
                mSceneTagList.addAll(list)
                mDelaySceneTagList.addAll(list)
            }
            mIdGenerator.lazySet(savedInstanceState.getInt(KEY_NEXT_ID))
        }
        if (stageId == IntIdGenerator.INVALID_ID) {
            (applicationContext as SceneApplication).registerStageActivity(this)
        } else {
            (applicationContext as SceneApplication).registerStageActivity(this, stageId)
        }

        // Create layout
        onCreate2(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, sceneBack)
        updateBackHandling()
        val intent = intent
        if (savedInstanceState == null) {
            if (intent != null) {
                val action = intent.action
                if (Intent.ACTION_MAIN == action) {
                    val announcer = launchAnnouncer
                    if (announcer != null) {
                        startScene(announcer)
                        return
                    }
                } else if (ACTION_START_SCENE == action) {
                    if (startSceneFromIntent(intent)) {
                        return
                    }
                }
            }

            // Can't recognize intent
            onUnrecognizedIntent(intent)
        }
    }

    override fun onPause() {
        finishPreview()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        finishPreview()
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_STAGE_ID, stageId)
        outState.putStringArrayList(KEY_SCENE_TAG_LIST, mSceneTagList)
        outState.putInt(KEY_NEXT_ID, mIdGenerator.getAndIncrement())
    }

    override fun onDestroy() {
        finishPreview()
        super.onDestroy()
        (applicationContext as SceneApplication).unregisterStageActivity(stageId)
    }

    open fun onSceneViewCreated(scene: SceneFragment, savedInstanceState: Bundle?) {
        if (BuildConfig.DEBUG) {
            Log.d("EhTest", "scene_active name=${scene.javaClass.simpleName}")
        }
        updateBackHandling()
    }

    open fun onSceneViewDestroyed(scene: SceneFragment) {}

    fun onSceneDestroyed(scene: SceneFragment) {
        mDelaySceneTagList.remove(scene.tag)
    }

    internal fun onRegister(id: Int) {
        stageId = id
    }

    internal fun onUnregister() {}

    protected open fun onTransactScene() {
        updateBackHandling()
    }

    val sceneCount: Int
        get() = mSceneTagList.size

    private fun getSceneLaunchMode(clazz: Class<*>): Int {
        val integer = sLaunchModeMap[clazz]
        return integer ?: throw RuntimeException("Not register " + clazz.getName())
    }

    private fun newSceneInstance(clazz: Class<*>): SceneFragment = try {
        clazz.getDeclaredConstructor().newInstance() as SceneFragment
    } catch (e: InstantiationException) {
        throw IllegalStateException("Can't instance " + clazz.getName(), e)
    } catch (e: IllegalAccessException) {
        throw IllegalStateException(
            "The constructor of " +
                clazz.getName() + " is not visible",
            e,
        )
    } catch (e: ClassCastException) {
        throw IllegalStateException(clazz.getName() + " can not cast to scene", e)
    }

    fun navigateToFixedRoot(
        target: Announcer,
        root: Announcer,
        isRootTarget: Boolean,
        rootMatches: (SceneFragment) -> Boolean,
        targetMatches: (SceneFragment) -> Boolean = { it.javaClass == target.clazz },
        horizontal: Boolean = false,
    ) {
        finishPreview()
        val fragmentManager = supportFragmentManager
        val entries = mSceneTagList.mapNotNull { tag ->
            tag ?: return@mapNotNull null
            val fragment = fragmentManager.findFragmentByTag(tag)
            if (fragment !is SceneFragment) {
                if (fragment == null) {
                    Log.e(TAG, "Can't find fragment with tag: $tag")
                }
                FixedRootStackEntry(
                    tag = tag,
                    isRootClass = false,
                    matchesRoot = false,
                    matchesTarget = false,
                    isDetached = true,
                    isMissing = fragment == null,
                )
            } else {
                FixedRootStackEntry(
                    tag = tag,
                    isRootClass = root.clazz.isInstance(fragment),
                    matchesRoot = root.clazz.isInstance(fragment) && rootMatches(fragment),
                    matchesTarget = target.clazz.isInstance(fragment) && targetMatches(fragment),
                    isDetached = fragment.isDetached || fragment.isHidden,
                )
            }
        }

        val plan = FixedRootStackPlanner.plan(
            entries = entries,
            nextId = mIdGenerator.get(),
            isRootTarget = isRootTarget,
        )
        if (plan is FixedRootPlan.NoOp) {
            return
        }

        endContainerTransitions()
        val transaction = fragmentManager.beginTransaction()
        if (horizontal) {
            transaction.setCustomAnimations(
                R.anim.scene_open_enter_horizontal,
                R.anim.scene_open_exit,
            )
        } else {
            transaction.setCustomAnimations(
                R.anim.scene_open_enter,
                R.anim.scene_open_exit,
            )
        }

        fun removeTags(tags: List<String>) {
            for (tag in tags) {
                val fragment = fragmentManager.findFragmentByTag(tag)
                if (fragment == null) {
                    Log.e(TAG, "Can't find fragment with tag: $tag")
                    continue
                }
                fragment.clearTransitions()
                transaction.remove(fragment)
            }
        }

        var rootToReset: SceneFragment? = null
        when (plan) {
            is FixedRootPlan.PopToRoot -> {
                removeTags(plan.removeTags)
                val rootFragment = fragmentManager.findFragmentByTag(plan.rootTag) as? SceneFragment
                if (rootFragment != null) {
                    if (plan.attachRoot && (rootFragment.isDetached || rootFragment.isHidden)) {
                        rootFragment.clearTransitions()
                        showOrAttachScene(transaction, rootFragment)
                    }
                    if (plan.resetRootArgs) {
                        rootToReset = rootFragment
                    }
                }
                mSceneTagList.clear()
                mSceneTagList.addAll(plan.nextStackTags)
            }

            is FixedRootPlan.PopToExistingTarget -> {
                removeTags(plan.removeTags)
                val targetFragment = fragmentManager.findFragmentByTag(plan.targetTag) as? SceneFragment
                if (targetFragment != null && plan.attachTarget && (targetFragment.isDetached || targetFragment.isHidden)) {
                    targetFragment.clearTransitions()
                    showOrAttachScene(transaction, targetFragment)
                }
                mSceneTagList.clear()
                mSceneTagList.addAll(plan.nextStackTags)
            }

            is FixedRootPlan.ReplaceAboveRoot -> {
                if (plan.detachRoot) {
                    val rootFragment = fragmentManager.findFragmentByTag(plan.rootTag) as? SceneFragment
                    if (rootFragment != null && !rootFragment.isDetached) {
                        rootFragment.clearTransitions()
                        if (canKeepAliveScene(rootFragment)) {
                            if (!rootFragment.isHidden) {
                                transaction.hide(rootFragment)
                            }
                            transaction.setMaxLifecycle(rootFragment, Lifecycle.State.STARTED)
                        } else {
                            transaction.detach(rootFragment)
                        }
                    }
                }
                removeTags(plan.removeTags)
                val newTarget = newSceneInstance(target.clazz).apply {
                    arguments = target.args
                    clearTransitions()
                }
                mSceneTagList.clear()
                mSceneTagList.addAll(plan.nextStackTags)
                mDelaySceneTagList.add(plan.newTargetTag)
                mIdGenerator.set(plan.nextId)
                transaction.add(containerViewId, newTarget, plan.newTargetTag)
            }

            is FixedRootPlan.RebuildRoot -> {
                removeTags(plan.removeTags)
                val newRoot = newSceneInstance(root.clazz).apply {
                    arguments = root.args
                    clearTransitions()
                }
                transaction.add(containerViewId, newRoot, plan.newRootTag)
                mDelaySceneTagList.add(plan.newRootTag)
                if (plan.newTargetTag != null) {
                    transaction.detach(newRoot)
                    val newTarget = newSceneInstance(target.clazz).apply {
                        arguments = target.args
                        clearTransitions()
                    }
                    transaction.add(containerViewId, newTarget, plan.newTargetTag)
                    mDelaySceneTagList.add(plan.newTargetTag)
                }
                mSceneTagList.clear()
                mSceneTagList.addAll(plan.nextStackTags)
                mIdGenerator.set(plan.nextId)
            }
        }

        transaction.commitAllowingStateLoss()
        onTransactScene()
        if (rootToReset != null && root.args != null) {
            rootToReset.onNewArguments(root.args!!)
        }
    }

    fun startScene(announcer: Announcer, horizontal: Boolean = false) {
        finishPreview()
        endContainerTransitions()
        val clazz = announcer.clazz
        val args = announcer.args
        val tranHelper = announcer.tranHelper
        val fragmentManager = supportFragmentManager
        val launchMode = getSceneLaunchMode(clazz)

        // Check LAUNCH_MODE_SINGLE_TASK
        if (launchMode == SceneFragment.LAUNCH_MODE_SINGLE_TASK) {
            var i = 0
            val n = mSceneTagList.size
            while (i < n) {
                val tag = mSceneTagList[i]
                val fragment = fragmentManager.findFragmentByTag(tag)
                if (fragment == null) {
                    Log.e(TAG, "Can't find fragment with tag: $tag")
                    i++
                    continue
                }
                if (fragment is SceneFragment && clazz.isInstance(fragment)) { // Get it
                    val transaction = fragmentManager.beginTransaction()

                    // Use default animation
                    if (horizontal) {
                        transaction.setCustomAnimations(
                            R.anim.scene_open_enter_horizontal,
                            R.anim.scene_open_exit,
                        )
                    } else {
                        transaction.setCustomAnimations(
                            R.anim.scene_open_enter,
                            R.anim.scene_open_exit,
                        )
                    }

                    // Remove top fragments
                    for (j in i + 1 until n) {
                        val topTag = mSceneTagList[j]
                        val topFragment = fragmentManager.findFragmentByTag(topTag)
                        if (null == topFragment) {
                            Log.e(TAG, "Can't find fragment with tag: $topTag")
                            continue
                        }
                        topFragment.clearTransitions()
                        // Remove it
                        transaction.remove(topFragment)
                    }

                    // Remove tag from index i+1
                    mSceneTagList.subList(i + 1, mSceneTagList.size).clear()

                    // Attach or show fragment
                    if (fragment.isDetached || fragment.isHidden) {
                        fragment.clearTransitions()
                        showOrAttachScene(transaction, fragment)
                    }

                    // Commit
                    transaction.commitAllowingStateLoss()
                    onTransactScene()

                    // New arguments
                    if (args != null) {
                        // TODO Call onNewArguments when view created ?
                        fragment.onNewArguments(args)
                    }
                    return
                }
                i++
            }
        }

        // Get current fragment
        var currentScene: SceneFragment? = null
        if (mSceneTagList.isNotEmpty()) {
            // Get last tag
            val tag = mSceneTagList[mSceneTagList.size - 1]
            val fragment = fragmentManager.findFragmentByTag(tag)
            if (fragment != null) {
                AssertUtils.assertTrue(fragment is SceneFragment)
                currentScene = fragment as SceneFragment?
            }
        }

        if (clazz.isInstance(currentScene) && launchMode == SceneFragment.LAUNCH_MODE_SINGLE_TOP) {
            if (args != null) {
                currentScene!!.onNewArguments(args)
            }
            return
        }

        // Create new scene
        val newScene = newSceneInstance(clazz)
        newScene.setArguments(args)

        // Create new scene tag
        val newTag = mIdGenerator.getAndIncrement().toString()

        // Add new tag to list
        mSceneTagList.add(newTag)
        mDelaySceneTagList.add(newTag)
        val transaction = fragmentManager.beginTransaction()
        // Animation
        if (currentScene != null) {
            if (tranHelper != null &&
                tranHelper.onTransition(
                    this,
                    transaction,
                    currentScene,
                    newScene,
                )
            ) {
                transaction.setReorderingAllowed(true)
            } else {
                currentScene.clearTransitions()
                newScene.clearTransitions()
                // Set default animation
                if (horizontal) {
                    transaction.setCustomAnimations(
                        R.anim.scene_open_enter_horizontal,
                        R.anim.scene_open_exit,
                    )
                } else {
                    transaction.setCustomAnimations(R.anim.scene_open_enter, R.anim.scene_open_exit)
                }
            }
            // Keep only top-minus-1 view alive (hidden at STARTED); detach deeper scenes.
            // Note: newTag has already been appended to mSceneTagList, so currentScene is at lastIndex - 1.
            if (mSceneTagList.size >= 3) {
                val oldPrev = findSceneByTag(mSceneTagList[mSceneTagList.lastIndex - 2])
                if (oldPrev != null && oldPrev !== currentScene && !oldPrev.isDetached) {
                    transaction.detach(oldPrev)
                }
            }
            // Hide current scene (or detach SolidScene / already detached)
            if (!currentScene.isDetached) {
                if (canKeepAliveScene(currentScene)) {
                    if (!currentScene.isHidden) {
                        transaction.hide(currentScene)
                    }
                    transaction.setMaxLifecycle(currentScene, Lifecycle.State.STARTED)
                } else {
                    transaction.detach(currentScene)
                }
            } else {
                Log.e(TAG, "Current scene is detached")
            }
        }

        // Add new scene
        transaction.add(containerViewId, newScene, newTag)

        // Commit
        transaction.commitAllowingStateLoss()
        onTransactScene()

        // Check request
        if (announcer.requestFrom != null && announcer.requestFrom!!.tag != null) {
            newScene.addRequest(announcer.requestFrom!!.tag!!, announcer.requestCode)
        }
    }

    fun getSceneIndex(scene: SceneFragment): Int = getTagIndex(scene.tag)

    private fun getTagIndex(tag: String?): Int = mSceneTagList.indexOf(tag)

    fun sortSceneViews(views: ArrayList<View>) {
        views.sortWith(mSceneViewComparator)
    }

    fun finishScene(scene: SceneFragment, transitionHelper: TransitionHelper? = null) {
        finishScene(scene.tag, transitionHelper)
    }

    private fun finishScene(tag: String?, transitionHelper: TransitionHelper?) {
        finishPreview()
        endContainerTransitions()
        val fragmentManager = supportFragmentManager

        // Get scene
        val scene = fragmentManager.findFragmentByTag(tag)
        if (scene == null) {
            Log.e(TAG, "finishScene: Can't find scene by tag: $tag")
            return
        }

        // Get scene index
        val index = mSceneTagList.indexOf(tag)
        if (index < 0) {
            Log.e(TAG, "finishScene: Can't find the tag in tag list: $tag")
            return
        }
        if (mSceneTagList.size == 1) {
            // It is the last fragment, finish Activity now
            Log.i(TAG, "finishScene: It is the last scene, finish activity now")
            finish()
            return
        }
        var next: Fragment? = null
        if (index == mSceneTagList.size - 1) {
            // It is first fragment, show the next one
            next = fragmentManager.findFragmentByTag(mSceneTagList[index - 1])
        }
        val transaction = fragmentManager.beginTransaction()
        if (next != null) {
            if (transitionHelper != null &&
                transitionHelper.onTransition(
                    this,
                    transaction,
                    scene,
                    next,
                )
            ) {
                transaction.setReorderingAllowed(true)
            } else {
                scene.clearTransitions()
                next.clearTransitions()
                // Do not show animate if it is not the first fragment
                transaction.setCustomAnimations(0, R.anim.scene_close_exit)
            }
            // Attach or show fragment
            showOrAttachScene(transaction, next)
        }
        transaction.remove(scene)
        transaction.commitAllowingStateLoss()
        mSceneTagList.removeAt(index)
        onTransactScene()

        // Return result
        if (scene is SceneFragment) {
            scene.returnResult(this)
        }
    }

    fun refreshTopScene() {
        finishPreview()
        val index = mSceneTagList.size - 1
        if (index < 0) {
            return
        }
        val tag = mSceneTagList[index]
        val fragmentManager = supportFragmentManager
        val fragment = fragmentManager.findFragmentByTag(tag) ?: return
        endContainerTransitions()
        fragmentManager.beginTransaction().detach(fragment).commitAllowingStateLoss()
        fragmentManager.beginTransaction().attach(fragment).commitAllowingStateLoss()
    }

    protected val topScene: SceneFragment?
        get() = mSceneTagList.lastOrNull()?.let(::findSceneByTag)
            ?: supportFragmentManager.fragments.lastOrNull {
                it is SceneFragment && !it.isDetached && !it.isHidden && it.isAdded && !it.isBackPreview
            } as? SceneFragment

    private fun canKeepAliveScene(scene: SceneFragment): Boolean = scene.isAdded && !scene.isDetached && scene.canKeepAlive()

    private fun showOrAttachScene(transaction: androidx.fragment.app.FragmentTransaction, scene: Fragment) {
        if (scene.isDetached) {
            transaction.attach(scene)
        }
        if (scene.isHidden) {
            transaction.show(scene)
        }
        transaction.setMaxLifecycle(scene, Lifecycle.State.RESUMED)
    }

    protected open fun localBackAction(): (() -> Unit)? = topScene?.localBackAction()

    protected open fun createLocalBackPreview(swipeEdge: Int): LocalBackPreview? = topScene?.createLocalBackPreview(swipeEdge)

    protected fun finishBackPreview() {
        finishPreview()
    }

    internal fun updateBackHandling() {
        sceneBack.isEnabled = sceneCount > 1 || localBackAction() != null
    }

    private var preview: SceneBackPreview? = null
    private var localPreview: LocalBackPreviewSession? = null
    private var gestureScene: SceneFragment? = null
    private var startedLocally = false
    private val sceneBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackStarted(backEvent: BackEventCompat) {
            if (!Settings.predictiveBackGesture) {
                finishPreview()
                return
            }
            val currentTop = topScene
            val activeLocal = localPreview
            if (activeLocal != null && activeLocal.isSettling && !activeLocal.committed && activeLocal.current === currentTop && localBackAction() != null) {
                activeLocal.cancelSettle()
                gestureScene = currentTop
                startedLocally = true
                activeLocal.seekGesture(backEvent.progress, backEvent.swipeEdge)
                return
            }
            val activePreview = preview
            if (activePreview != null && activePreview.isSettling && !activePreview.committed && activePreview.current === currentTop) {
                activePreview.cancelSettle()
                gestureScene = currentTop
                startedLocally = false
                activePreview.seekGesture(backEvent.progress, backEvent.swipeEdge)
                return
            }
            finishPreview()
            if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return
            gestureScene = topScene
            val current = gestureScene ?: return
            startedLocally = localBackAction() != null
            if (startedLocally) {
                val created = createLocalBackPreview(backEvent.swipeEdge) ?: return
                localPreview = LocalBackPreviewSession(current, created, backEvent.swipeEdge, ::finishPreview).also {
                    it.seek(backEvent.progress, backEvent.swipeEdge)
                }
                return
            }
            if (sceneCount < 2) return
            val previous = findSceneByTag(mSceneTagList[mSceneTagList.lastIndex - 1]) ?: return
            val view = current.view ?: return
            if ((!previous.isDetached && !previous.isHidden) || !view.isLaidOut || view.animation != null) return

            // Keep the stack and the foreground scene intact until the gesture commits.
            endContainerTransitions()
            // ChangeBounds / ChangeImageTransform end while GhostViewPort still holds the
            // shared ImageView INVISIBLE (skipInvalidate drops their invalidations), and
            // GhostViewPort.onDetachedFromWindow only invalidates the parent. Re-invalidate
            // the shared ImageView now that it is visible so its RenderNode updates.
            current.backTransition()?.sharedImage(previous)?.invalidate()
            current.onBackPreviewStarted()
            previous.isBackPreview = true
            previous.clearTransitions()
            supportFragmentManager.beginTransaction()
                .setReorderingAllowed(true)
                .apply {
                    if (previous.isDetached) {
                        attach(previous)
                    }
                    if (previous.isHidden) {
                        show(previous)
                    }
                }
                .setMaxLifecycle(previous, Lifecycle.State.STARTED)
                .commitNow()
            view.bringToFront()
            preview = SceneBackPreview(current, previous, backEvent.swipeEdge, ::finishPreview).also {
                it.seek(backEvent.progress, backEvent.swipeEdge)
            }
        }

        override fun handleOnBackProgressed(backEvent: BackEventCompat) {
            (localPreview ?: preview)?.let { active ->
                when (active) {
                    is LocalBackPreviewSession -> active.seekGesture(backEvent.progress, backEvent.swipeEdge)
                    is SceneBackPreview -> active.seekGesture(backEvent.progress, backEvent.swipeEdge)
                }
            }
        }

        override fun handleOnBackCancelled() {
            gestureScene = null
            startedLocally = false
            localPreview?.settle(false)
            preview?.settle(false)
        }

        override fun handleOnBackPressed() {
            if (localPreview?.let { it.isSettling && it.committed } == true ||
                preview?.let { it.isSettling && it.committed } == true
            ) {
                return
            }
            val started = gestureScene
            val wasStartedLocally = startedLocally
            gestureScene = null
            startedLocally = false
            if (localPreview?.isSettling == true || preview?.isSettling == true) finishPreview()
            val current = topScene ?: return
            if (started != null && started !== current) {
                finishPreview()
                return
            }
            val action = localBackAction()
            when {
                action != null -> {
                    val activeLocal = localPreview
                    if (activeLocal != null && wasStartedLocally && started === current) {
                        activeLocal.settle(true)
                    } else {
                        finishPreview()
                        action()
                    }
                }
                started != null && wasStartedLocally -> {
                    finishPreview()
                    return
                }
                preview != null -> preview?.settle(true)
                else -> current.finish(current.backTransition())
            }
        }
    }

    private fun finishPreview() {
        gestureScene = null
        startedLocally = false
        val activeLocal = localPreview
        if (activeLocal != null) {
            localPreview = null
            val shouldCommit = activeLocal.committed && !isFinishing && !isDestroyed && !supportFragmentManager.isStateSaved
            if (shouldCommit) {
                activeLocal.commit()
            }
            activeLocal.dispose(shouldCommit)
        }
        val active = preview ?: return
        preview = null
        active.dispose()
        val previous = active.previous
        if (supportFragmentManager.isDestroyed) {
            previous.isBackPreview = false
            return
        }
        val transaction = supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
        if (active.committed) {
            if (mSceneTagList.lastOrNull() == active.current.tag) {
                mSceneTagList.removeAt(mSceneTagList.lastIndex)
            }
            active.current.clearTransitions()
            previous.isBackPreview = false
            showOrAttachScene(transaction, previous)
            transaction.remove(active.current).commitNowAllowingStateLoss()
            previous.onPreviewCommitted()
            onTransactScene()
            active.current.returnResult(this)
        } else {
            if (canKeepAliveScene(previous)) {
                transaction.setMaxLifecycle(previous, Lifecycle.State.STARTED)
                    .hide(previous)
                    .commitNowAllowingStateLoss()
            } else {
                transaction.detach(previous).commitNowAllowingStateLoss()
            }
            previous.isBackPreview = false
        }
    }

    private fun endContainerTransitions() {
        findViewById<ViewGroup>(containerViewId)?.let(TransitionManager::endTransitions)
    }

    private fun Fragment.clearTransitions() {
        sharedElementEnterTransition = null
        sharedElementReturnTransition = null
        enterTransition = null
        exitTransition = null
    }

    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        val size = mSceneTagList.size
        if (size == 0) return
        val tag = mSceneTagList[size - 1]
        val fragment = supportFragmentManager.findFragmentByTag(tag)
        if (fragment == null) {
            Log.e(TAG, "onProvideAssistContent: Can't find scene by tag: $tag")
            return
        }
        (fragment as? SceneFragment)?.onProvideAssistContent(outContent)
            ?: Log.e(
                TAG,
                "onProvideAssistContent: The fragment is not SceneFragment",
            )
    }

    fun findSceneByTag(tag: String?): SceneFragment? {
        val fragmentManager = supportFragmentManager
        val fragment = fragmentManager.findFragmentByTag(tag)
        return if (fragment != null) {
            fragment as SceneFragment?
        } else {
            null
        }
    }

    val topSceneClass: Class<*>?
        get() {
            val index = mSceneTagList.size - 1
            if (index < 0) {
                return null
            }
            val tag = mSceneTagList[index]
            val fragment = supportFragmentManager.findFragmentByTag(tag) ?: return null
            return fragment.javaClass
        }

    private inner class SceneViewComparator : Comparator<View> {
        private fun getIndex(view: View): Int {
            val o = view.getTag(R.id.fragment_tag)
            return if (o is String) {
                mDelaySceneTagList.indexOf(o)
            } else {
                -1
            }
        }

        override fun compare(lhs: View, rhs: View): Int = getIndex(lhs) - getIndex(rhs)
    }

    companion object {
        const val ACTION_START_SCENE = "start_scene"
        const val KEY_SCENE_NAME = "stage_activity_scene_name"
        const val KEY_SCENE_ARGS = "stage_activity_scene_args"
        private val TAG = StageActivity::class.java.getSimpleName()
        private const val KEY_STAGE_ID = "stage_activity_stage_id"
        private const val KEY_SCENE_TAG_LIST = "stage_activity_scene_tag_list"
        private const val KEY_NEXT_ID = "stage_activity_next_id"
        private val sLaunchModeMap: MutableMap<Class<*>, Int> = HashMap()
        fun registerLaunchMode(clazz: Class<*>, @LaunchMode launchMode: Int) {
            check(!(launchMode != SceneFragment.LAUNCH_MODE_STANDARD && launchMode != SceneFragment.LAUNCH_MODE_SINGLE_TOP && launchMode != SceneFragment.LAUNCH_MODE_SINGLE_TASK)) { "Invalid launch mode: $launchMode" }
            sLaunchModeMap[clazz] = launchMode
        }
    }
}
