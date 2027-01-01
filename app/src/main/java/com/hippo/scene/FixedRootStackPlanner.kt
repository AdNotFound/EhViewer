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
package com.hippo.scene

/**
 * Immutable snapshot of one entry in [StageActivity]'s scene stack,
 * stripped of Android framework types for pure JVM planning and testing.
 */
data class FixedRootStackEntry(
    val tag: String,
    val isRootClass: Boolean,
    val matchesRoot: Boolean,
    val matchesTarget: Boolean,
    val isDetached: Boolean,
    val isMissing: Boolean = false,
)

/**
 * Explicit transition plan produced by [FixedRootStackPlanner] and executed
 * by [StageActivity.navigateToFixedRoot].
 */
sealed interface FixedRootPlan {
    data object NoOp : FixedRootPlan

    data class PopToRoot(
        val rootTag: String,
        val removeTags: List<String>,
        val attachRoot: Boolean,
        val resetRootArgs: Boolean,
        val nextStackTags: List<String>,
    ) : FixedRootPlan

    data class PopToExistingTarget(
        val rootTag: String,
        val targetTag: String,
        val removeTags: List<String>,
        val attachTarget: Boolean,
        val nextStackTags: List<String>,
    ) : FixedRootPlan

    data class ReplaceAboveRoot(
        val rootTag: String,
        val detachRoot: Boolean,
        val removeTags: List<String>,
        val newTargetTag: String,
        val nextStackTags: List<String>,
        val nextId: Int,
    ) : FixedRootPlan

    data class RebuildRoot(
        val removeTags: List<String>,
        val newRootTag: String,
        val newTargetTag: String?,
        val nextStackTags: List<String>,
        val nextId: Int,
    ) : FixedRootPlan
}

/**
 * Pure-Kotlin state-transition planner enforcing fixed-root drawer navigation:
 * - Index 0 always anchors the user's configured root destination.
 * - Navigating to a non-root drawer destination caps drawer depth at 2: [Root, Target].
 * - Navigating to the root destination pops everything above index 0 and preserves
 *   the existing root instance, only resetting arguments when index 0 drifted.
 */
/**
 * Precondition: [nextId] must be strictly greater than any existing numeric tag in [entries]
 * (guaranteed by [StageActivity]'s monotonic [java.util.concurrent.atomic.AtomicInteger] saved via `KEY_NEXT_ID`).
 */
object FixedRootStackPlanner {
    fun plan(
        entries: List<FixedRootStackEntry>,
        nextId: Int,
        isRootTarget: Boolean,
    ): FixedRootPlan {
        val root = entries.firstOrNull()
        if (root == null || root.isMissing || !root.isRootClass) {
            val newRootTag = nextId.toString()
            return if (isRootTarget) {
                FixedRootPlan.RebuildRoot(
                    removeTags = entries.map { it.tag },
                    newRootTag = newRootTag,
                    newTargetTag = null,
                    nextStackTags = listOf(newRootTag),
                    nextId = nextId + 1,
                )
            } else {
                val newTargetTag = (nextId + 1).toString()
                FixedRootPlan.RebuildRoot(
                    removeTags = entries.map { it.tag },
                    newRootTag = newRootTag,
                    newTargetTag = newTargetTag,
                    nextStackTags = listOf(newRootTag, newTargetTag),
                    nextId = nextId + 2,
                )
            }
        }

        if (isRootTarget) {
            val removeTags = entries.drop(1).map { it.tag }
            val attachRoot = root.isDetached
            val resetRootArgs = !root.matchesRoot
            return if (removeTags.isEmpty() && !attachRoot && !resetRootArgs) {
                FixedRootPlan.NoOp
            } else {
                FixedRootPlan.PopToRoot(
                    rootTag = root.tag,
                    removeTags = removeTags,
                    attachRoot = attachRoot,
                    resetRootArgs = resetRootArgs,
                    nextStackTags = listOf(root.tag),
                )
            }
        }

        val existingSecondary = entries.getOrNull(1)
        if (existingSecondary != null && !existingSecondary.isMissing && existingSecondary.matchesTarget) {
            val removeTags = entries.drop(2).map { it.tag }
            val attachTarget = existingSecondary.isDetached
            return if (removeTags.isEmpty() && !attachTarget) {
                FixedRootPlan.NoOp
            } else {
                FixedRootPlan.PopToExistingTarget(
                    rootTag = root.tag,
                    targetTag = existingSecondary.tag,
                    removeTags = removeTags,
                    attachTarget = attachTarget,
                    nextStackTags = listOf(root.tag, existingSecondary.tag),
                )
            }
        }

        val newTargetTag = nextId.toString()
        return FixedRootPlan.ReplaceAboveRoot(
            rootTag = root.tag,
            detachRoot = !root.isDetached,
            removeTags = entries.drop(1).map { it.tag },
            newTargetTag = newTargetTag,
            nextStackTags = listOf(root.tag, newTargetTag),
            nextId = nextId + 1,
        )
    }
}
