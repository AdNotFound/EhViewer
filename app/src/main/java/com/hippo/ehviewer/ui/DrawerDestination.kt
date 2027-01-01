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
package com.hippo.ehviewer.ui

import android.os.Bundle
import androidx.annotation.IdRes
import com.hippo.ehviewer.R
import com.hippo.ehviewer.ui.scene.DownloadsScene
import com.hippo.ehviewer.ui.scene.FavoritesScene
import com.hippo.ehviewer.ui.scene.GalleryListScene
import com.hippo.ehviewer.ui.scene.HistoryScene
import com.hippo.scene.Announcer
import com.hippo.scene.SceneFragment

/**
 * Single source of truth for scene-backed navigation drawer destinations,
 * unifying menu item IDs, launch-page action keys, [Announcer] creation,
 * and scene-identity matching.
 */
sealed class DrawerDestination(
    @IdRes val navId: Int,
    val sceneClass: Class<out SceneFragment>,
    val galleryListAction: String? = null,
) {
    data object Homepage : DrawerDestination(
        navId = R.id.nav_homepage,
        sceneClass = GalleryListScene::class.java,
        galleryListAction = GalleryListScene.ACTION_HOMEPAGE,
    )

    data object Subscription : DrawerDestination(
        navId = R.id.nav_subscription,
        sceneClass = GalleryListScene::class.java,
        galleryListAction = GalleryListScene.ACTION_SUBSCRIPTION,
    )

    data object WhatsHot : DrawerDestination(
        navId = R.id.nav_whats_hot,
        sceneClass = GalleryListScene::class.java,
        galleryListAction = GalleryListScene.ACTION_WHATS_HOT,
    )

    data object TopList : DrawerDestination(
        navId = R.id.nav_toplist,
        sceneClass = GalleryListScene::class.java,
        galleryListAction = GalleryListScene.ACTION_TOP_LIST,
    )

    data object Favorites : DrawerDestination(
        navId = R.id.nav_favourite,
        sceneClass = FavoritesScene::class.java,
    )

    data object History : DrawerDestination(
        navId = R.id.nav_history,
        sceneClass = HistoryScene::class.java,
    )

    data object Downloads : DrawerDestination(
        navId = R.id.nav_downloads,
        sceneClass = DownloadsScene::class.java,
    )

    fun createAnnouncer(): Announcer = if (galleryListAction != null) {
        val args = Bundle().apply {
            putString(GalleryListScene.KEY_ACTION, galleryListAction)
        }
        Announcer(sceneClass).setArgs(args)
    } else {
        Announcer(sceneClass)
    }

    fun matchesScene(scene: SceneFragment): Boolean = if (galleryListAction != null) {
        scene is GalleryListScene && scene.getNavCheckedItem() == navId
    } else {
        sceneClass.isInstance(scene)
    }

    companion object {
        private val ALL: List<DrawerDestination> = listOf(
            Homepage,
            Subscription,
            WhatsHot,
            TopList,
            Favorites,
            History,
            Downloads,
        )

        fun fromNavId(@IdRes navId: Int): DrawerDestination? = ALL.firstOrNull { it.navId == navId }

        fun fromLaunchAction(action: String): DrawerDestination = ALL.firstOrNull { it.galleryListAction == action } ?: Homepage
    }
}
