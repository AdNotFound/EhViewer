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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FixedRootStackPlannerTest {
    private fun entry(
        tag: String,
        isRootClass: Boolean = false,
        matchesRoot: Boolean = false,
        matchesTarget: Boolean = false,
        isDetached: Boolean = false,
        isMissing: Boolean = false,
    ) = FixedRootStackEntry(
        tag = tag,
        isRootClass = isRootClass,
        matchesRoot = matchesRoot,
        matchesTarget = matchesTarget,
        isDetached = isDetached,
        isMissing = isMissing,
    )

    @Test
    fun selectingRootWhenAlreadyCleanAttachedIsNoOp() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(entry("0", isRootClass = true, matchesRoot = true, isDetached = false)),
            nextId = 1,
            isRootTarget = true,
        )
        assertEquals(FixedRootPlan.NoOp, plan)
    }

    @Test
    fun selectingRootWhenDriftedOnIndexZeroResetsArgsWithoutRebuilding() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(entry("0", isRootClass = true, matchesRoot = false, isDetached = false)),
            nextId = 1,
            isRootTarget = true,
        ) as FixedRootPlan.PopToRoot
        assertEquals("0", plan.rootTag)
        assertTrue(plan.removeTags.isEmpty())
        assertFalse(plan.attachRoot)
        assertTrue(plan.resetRootArgs)
        assertEquals(listOf("0"), plan.nextStackTags)
    }

    @Test
    fun selectingRootFromDeepStackPreservesCleanRootWithoutReset() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(
                entry("0", isRootClass = true, matchesRoot = true, isDetached = true),
                entry("1", isDetached = true),
                entry("2", isDetached = false),
            ),
            nextId = 3,
            isRootTarget = true,
        ) as FixedRootPlan.PopToRoot
        assertEquals("0", plan.rootTag)
        assertEquals(listOf("1", "2"), plan.removeTags)
        assertTrue(plan.attachRoot)
        assertFalse(plan.resetRootArgs)
        assertEquals(listOf("0"), plan.nextStackTags)
    }

    @Test
    fun selectingRootFromDeepStackResetsDriftedRoot() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(
                entry("0", isRootClass = true, matchesRoot = false, isDetached = true),
                entry("1", isDetached = false),
            ),
            nextId = 2,
            isRootTarget = true,
        ) as FixedRootPlan.PopToRoot
        assertEquals(listOf("1"), plan.removeTags)
        assertTrue(plan.attachRoot)
        assertTrue(plan.resetRootArgs)
    }

    @Test
    fun selectingNonRootReplacesIntermediateDrawerScenesAndCapsDepthAtTwo() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(
                entry("0", isRootClass = true, matchesRoot = true, isDetached = true),
                entry("1", isDetached = true),
                entry("2", isDetached = false),
            ),
            nextId = 3,
            isRootTarget = false,
        ) as FixedRootPlan.ReplaceAboveRoot
        assertEquals("0", plan.rootTag)
        assertFalse(plan.detachRoot)
        assertEquals(listOf("1", "2"), plan.removeTags)
        assertEquals("3", plan.newTargetTag)
        assertEquals(listOf("0", "3"), plan.nextStackTags)
        assertEquals(4, plan.nextId)
    }

    @Test
    fun selectingNonRootFromRootDetachesRootAndPushesAtIndexOne() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(entry("0", isRootClass = true, matchesRoot = true, isDetached = false)),
            nextId = 1,
            isRootTarget = false,
        ) as FixedRootPlan.ReplaceAboveRoot
        assertTrue(plan.detachRoot)
        assertTrue(plan.removeTags.isEmpty())
        assertEquals(listOf("0", "1"), plan.nextStackTags)
        assertEquals(2, plan.nextId)
    }

    @Test
    fun selectingSameSecondaryFromDeeperDetailPopsBackToIndexOne() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(
                entry("0", isRootClass = true, matchesRoot = true, isDetached = true),
                entry("1", matchesTarget = true, isDetached = true),
                entry("2", isDetached = false),
            ),
            nextId = 3,
            isRootTarget = false,
        ) as FixedRootPlan.PopToExistingTarget
        assertEquals("0", plan.rootTag)
        assertEquals("1", plan.targetTag)
        assertEquals(listOf("2"), plan.removeTags)
        assertTrue(plan.attachTarget)
        assertEquals(listOf("0", "1"), plan.nextStackTags)
    }

    @Test
    fun selectingSameSecondaryAlreadyAtTopIsNoOp() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(
                entry("0", isRootClass = true, matchesRoot = true, isDetached = true),
                entry("1", matchesTarget = true, isDetached = false),
            ),
            nextId = 2,
            isRootTarget = false,
        )
        assertEquals(FixedRootPlan.NoOp, plan)
    }

    @Test
    fun coldStartDeepLinkToNonRootRebuildsRootAndPlacesTargetAtIndexOne() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(entry("0", isRootClass = false, isDetached = false)),
            nextId = 1,
            isRootTarget = false,
        ) as FixedRootPlan.RebuildRoot
        assertEquals(listOf("0"), plan.removeTags)
        assertEquals("1", plan.newRootTag)
        assertEquals("2", plan.newTargetTag)
        assertEquals(listOf("1", "2"), plan.nextStackTags)
        assertEquals(3, plan.nextId)
    }

    @Test
    fun coldStartDeepLinkToRootRebuildsOnlyRoot() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(entry("0", isRootClass = false, isDetached = false)),
            nextId = 1,
            isRootTarget = true,
        ) as FixedRootPlan.RebuildRoot
        assertEquals(listOf("0"), plan.removeTags)
        assertEquals("1", plan.newRootTag)
        assertNull(plan.newTargetTag)
        assertEquals(listOf("1"), plan.nextStackTags)
        assertEquals(2, plan.nextId)
    }

    @Test
    fun missingRootFragmentTriggersRebuild() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(entry("0", isRootClass = true, matchesRoot = true, isMissing = true)),
            nextId = 5,
            isRootTarget = true,
        ) as FixedRootPlan.RebuildRoot
        assertEquals(listOf("0"), plan.removeTags)
        assertEquals("5", plan.newRootTag)
        assertNull(plan.newTargetTag)
        assertEquals(6, plan.nextId)
    }

    @Test
    fun emptyStackRebuildsRootOnlyWhenTargetingRoot() {
        val plan = FixedRootStackPlanner.plan(
            entries = emptyList(),
            nextId = 0,
            isRootTarget = true,
        ) as FixedRootPlan.RebuildRoot
        assertTrue(plan.removeTags.isEmpty())
        assertEquals("0", plan.newRootTag)
        assertNull(plan.newTargetTag)
        assertEquals(listOf("0"), plan.nextStackTags)
        assertEquals(1, plan.nextId)
    }

    @Test
    fun emptyStackRebuildsRootAndTargetWhenTargetingNonRoot() {
        val plan = FixedRootStackPlanner.plan(
            entries = emptyList(),
            nextId = 0,
            isRootTarget = false,
        ) as FixedRootPlan.RebuildRoot
        assertTrue(plan.removeTags.isEmpty())
        assertEquals("0", plan.newRootTag)
        assertEquals("1", plan.newTargetTag)
        assertEquals(listOf("0", "1"), plan.nextStackTags)
        assertEquals(2, plan.nextId)
    }

    @Test
    fun driftedSecondaryAtIndexOneIsReplacedCleanly() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(
                entry("0", isRootClass = true, matchesRoot = true, isDetached = true),
                entry("1", matchesTarget = false, isDetached = false),
            ),
            nextId = 2,
            isRootTarget = false,
        ) as FixedRootPlan.ReplaceAboveRoot
        assertFalse(plan.detachRoot)
        assertEquals(listOf("1"), plan.removeTags)
        assertEquals("2", plan.newTargetTag)
        assertEquals(listOf("0", "2"), plan.nextStackTags)
        assertEquals(3, plan.nextId)
    }

    @Test
    fun missingSecondaryAtIndexOneIsReplacedInsteadOfReused() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(
                entry("0", isRootClass = true, matchesRoot = true, isDetached = true),
                entry("1", matchesTarget = true, isMissing = true),
            ),
            nextId = 2,
            isRootTarget = false,
        ) as FixedRootPlan.ReplaceAboveRoot
        assertEquals(listOf("1"), plan.removeTags)
        assertEquals(listOf("0", "2"), plan.nextStackTags)
        assertEquals(3, plan.nextId)
    }

    @Test
    fun multiEntryDeepLinkStackRemovesAllEntriesOnRebuild() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(
                entry("0", isRootClass = false, isDetached = true),
                entry("1", isRootClass = false, isDetached = false),
            ),
            nextId = 2,
            isRootTarget = false,
        ) as FixedRootPlan.RebuildRoot
        assertEquals(listOf("0", "1"), plan.removeTags)
        assertEquals(listOf("2", "3"), plan.nextStackTags)
        assertEquals(4, plan.nextId)
    }

    @Test
    fun detachedRootWithNoUpperEntriesReattachesWithoutResetWhenClean() {
        val plan = FixedRootStackPlanner.plan(
            entries = listOf(entry("0", isRootClass = true, matchesRoot = true, isDetached = true)),
            nextId = 1,
            isRootTarget = true,
        ) as FixedRootPlan.PopToRoot
        assertTrue(plan.removeTags.isEmpty())
        assertTrue(plan.attachRoot)
        assertFalse(plan.resetRootArgs)
    }
}
