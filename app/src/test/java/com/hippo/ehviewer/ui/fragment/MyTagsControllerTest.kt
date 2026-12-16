package com.hippo.ehviewer.ui.fragment

import com.hippo.ehviewer.client.data.MyTagItem
import com.hippo.ehviewer.client.data.MyTagSet
import com.hippo.ehviewer.client.data.MyTagSortMode
import com.hippo.ehviewer.client.data.MyTagsPageResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MyTagsControllerTest {
    private class FakeMyTagsGateway : MyTagsGateway {
        var pagesByTagSet = mutableMapOf<Int, MyTagsPageResult>()
        var failUpdateTag = false
        var failToggleEnable = false
        var updateCalls = 0
        var addCalls = 0
        var deleteCalls = 0
        var moveCalls = 0
        var renameTagSetCalls = 0
        var getGate: ((Int) -> CompletableDeferred<MyTagsPageResult>?)? = null

        override suspend fun getMyTags(tagSet: Int): MyTagsPageResult {
            getGate?.invoke(tagSet)?.let { return it.await() }
            return pagesByTagSet.getValue(tagSet)
        }

        override suspend fun addMyTag(
            tag: String,
            watch: Boolean,
            hidden: Boolean,
            weight: Int,
            color: String,
            tagSet: Int,
        ): MyTagsPageResult {
            addCalls++
            val current = pagesByTagSet.getValue(tagSet)
            val colon = tag.indexOf(':')
            val ns = if (colon > 0) tag.substring(0, colon) else "temp"
            val key = if (colon > 0) tag.substring(colon + 1) else tag
            val nextId = (current.tags.maxOfOrNull { it.tagId } ?: 100) + 1
            val updated = current.copy(tags = current.tags + MyTagItem(nextId, ns, key, watch, hidden, color, weight))
            pagesByTagSet[tagSet] = updated
            return updated
        }

        override suspend fun deleteMyTags(tagIds: Collection<Int>, tagSet: Int): MyTagsPageResult {
            deleteCalls++
            val current = pagesByTagSet.getValue(tagSet)
            val updated = current.copy(tags = current.tags.filterNot { it.tagId in tagIds })
            pagesByTagSet[tagSet] = updated
            return updated
        }

        override suspend fun moveMyTags(
            tagIds: Collection<Int>,
            targetTagSet: Int,
            currentTagSet: Int,
        ): MyTagsPageResult {
            moveCalls++
            val source = pagesByTagSet.getValue(currentTagSet)
            val moved = source.tags.filter { it.tagId in tagIds }
            val updatedSource = source.copy(tags = source.tags.filterNot { it.tagId in tagIds })
            pagesByTagSet[currentTagSet] = updatedSource
            pagesByTagSet[targetTagSet]?.let { target ->
                pagesByTagSet[targetTagSet] = target.copy(tags = target.tags + moved)
            }
            return updatedSource
        }

        override suspend fun renameMyTagSet(
            tagSet: Int,
            name: String,
            enable: Boolean,
            color: String,
        ): MyTagsPageResult {
            renameTagSetCalls++
            if (failToggleEnable) throw RuntimeException("network error")
            val current = pagesByTagSet.getValue(tagSet)
            val updatedSets = current.tagSets.map { if (it.number == tagSet) it.copy(name = name) else it }
            val updated = current.copy(tagSets = updatedSets, tagSetName = name)
            pagesByTagSet[tagSet] = updated
            return updated
        }

        override suspend fun updateMyTagSet(
            tagSet: Int,
            enable: Boolean,
            color: String,
            name: String,
        ): MyTagsPageResult {
            if (failToggleEnable) throw RuntimeException("network error")
            val current = pagesByTagSet.getValue(tagSet)
            val updatedSets = current.tagSets.map { if (it.number == tagSet) it.copy(name = name) else it }
            val updated = current.copy(
                tagSets = updatedSets,
                tagSetEnabled = enable,
                tagSetColor = color,
                tagSetName = name,
            )
            pagesByTagSet[tagSet] = updated
            return updated
        }

        override suspend fun updateMyTag(
            apiUid: Long,
            apiKey: String,
            tagId: Int,
            watch: Boolean,
            hidden: Boolean,
            weight: Int,
            color: String,
        ) {
            updateCalls++
            if (failUpdateTag) throw RuntimeException("api error")
        }

        override fun fallbackApiUid(): Long = 999L

        override fun translateTag(item: MyTagItem): String? = null
    }

    private fun samplePage(tagSet: Int, vararg tags: MyTagItem): MyTagsPageResult = MyTagsPageResult(
        tagSets = listOf(MyTagSet(1, "Default"), MyTagSet(2, "Alt")),
        currentTagSet = tagSet,
        tagSetName = if (tagSet == 1) "Default" else "Alt",
        tagSetEnabled = true,
        tagSetColor = "#009688",
        tags = tags.toList(),
        apiUid = 42L,
        apiKey = "secret",
    )

    @Test
    fun updateTagRollsBackOptimisticStateOnFailure() = runBlocking {
        val tag = MyTagItem(10, "female", "sole female", watched = true, hidden = false, color = "", weight = 10)
        val gateway = FakeMyTagsGateway().apply {
            pagesByTagSet[1] = samplePage(1, tag)
            failUpdateTag = true
        }
        val controller = MyTagsController(gateway)
        assertEquals(MyTagsActionResult.Applied, controller.load(1))

        val states = mutableListOf<MyTagsUiState>()
        val outcome = controller.updateTag(tag.copy(watched = false, hidden = true)) { states.add(it) }

        assertTrue(outcome is MyTagsActionResult.Failed)
        assertEquals(2, states.size)
        assertTrue(states[0].filteredRows.single().item.hidden)
        assertTrue(states[0].filteredRows.single().isPending)
        assertTrue(states[1].filteredRows.single().item.watched)
        assertFalse(states[1].filteredRows.single().item.hidden)
        assertFalse(states[1].filteredRows.single().isPending)
    }

    @Test
    fun addOrUpdateTagRoutesDuplicateToUpdateInsteadOfDuplicatePost() = runBlocking {
        val tag = MyTagItem(10, "female", "sole female", watched = true, hidden = false, color = "", weight = 10)
        val gateway = FakeMyTagsGateway().apply {
            pagesByTagSet[1] = samplePage(1, tag)
        }
        val controller = MyTagsController(gateway)
        controller.load(1)

        val outcome = controller.addOrUpdateTag(
            rawTag = " FEMALE:Sole Female ",
            watch = false,
            hidden = true,
            weight = -20,
            color = "#E91E63",
        ) {}

        assertEquals(MyTagsActionResult.Applied, outcome)
        assertEquals(0, gateway.addCalls)
        assertEquals(1, gateway.updateCalls)
        val updated = controller.snapshot().filteredRows.single().item
        assertTrue(updated.hidden)
        assertEquals(-20, updated.weight)
        assertEquals("#E91E63", updated.color)
    }

    @Test
    fun deleteAndRestoreDeletedTagRoundTripsCleanly() = runBlocking {
        val tag = MyTagItem(10, "artist", "example", watched = true, hidden = false, color = "#2196F3", weight = 15)
        val gateway = FakeMyTagsGateway().apply {
            pagesByTagSet[1] = samplePage(1, tag)
        }
        val controller = MyTagsController(gateway)
        controller.load(1)

        assertEquals(MyTagsActionResult.Applied, controller.deleteTag(tag) {})
        assertTrue(controller.snapshot().isEmptyTagSet)

        assertEquals(MyTagsActionResult.Applied, controller.restoreDeletedTag(tag) {})
        assertEquals(1, controller.snapshot().allCount)
        assertEquals("artist:example", controller.snapshot().filteredRows.single().item.rawTag)
        assertEquals(15, controller.snapshot().filteredRows.single().item.weight)
    }

    @Test
    fun staleLoadResponseIsIgnoredAfterTagSetSwitch() = runBlocking {
        val slowTagSet1 = CompletableDeferred<MyTagsPageResult>()
        val fastTagSet2 = CompletableDeferred<MyTagsPageResult>()
        val gateway = FakeMyTagsGateway().apply {
            getGate = { if (it == 1) slowTagSet1 else fastTagSet2 }
        }
        val controller = MyTagsController(gateway)

        val firstJob = async { controller.load(1) }
        val secondJob = async { controller.load(2) }

        fastTagSet2.complete(samplePage(2, MyTagItem(20, "artist", "two", true, false, "", 10)))
        assertEquals(MyTagsActionResult.Applied, secondJob.await())

        slowTagSet1.complete(samplePage(1, MyTagItem(10, "artist", "one", true, false, "", 10)))
        assertEquals(MyTagsActionResult.Ignored, firstJob.await())

        assertEquals(2, controller.currentTagSet)
        assertEquals("artist:two", controller.snapshot().filteredRows.single().item.rawTag)
    }

    @Test
    fun sortModeOrdersByWeightAndName() = runBlocking {
        val t1 = MyTagItem(1, "female", "zebra", true, false, "", 5)
        val t2 = MyTagItem(2, "artist", "alpha", false, true, "", -10)
        val t3 = MyTagItem(3, "female", "middle", true, false, "", 50)
        val gateway = FakeMyTagsGateway().apply {
            pagesByTagSet[1] = samplePage(1, t1, t2, t3)
        }
        val controller = MyTagsController(gateway)
        controller.load(1)

        val byWeight = controller.setSortMode(MyTagSortMode.WEIGHT_DESC).filteredRows.map { it.item.tagId }
        assertEquals(listOf(3, 1, 2), byWeight)

        val byName = controller.setSortMode(MyTagSortMode.NAME_ASC).filteredRows.map { it.item.tagId }
        assertEquals(listOf(2, 3, 1), byName)
    }

    @Test
    fun selectionModeBatchMovesAndDeletesCleanly() = runBlocking {
        val t1 = MyTagItem(1, "female", "one", true, false, "", 10)
        val t2 = MyTagItem(2, "female", "two", true, false, "", 20)
        val gateway = FakeMyTagsGateway().apply {
            pagesByTagSet[1] = samplePage(1, t1, t2)
            pagesByTagSet[2] = samplePage(2)
        }
        val controller = MyTagsController(gateway)
        controller.load(1)

        val s1 = controller.enterSelectionMode(1)
        assertTrue(s1.isSelectionMode)
        assertEquals(1, s1.selectedCount)

        val sAll = controller.selectAllFiltered()
        assertEquals(2, sAll.selectedCount)

        assertEquals(MyTagsActionResult.Applied, controller.moveSelectedTags(2) {})
        assertEquals(1, gateway.moveCalls)
        assertFalse(controller.snapshot().isSelectionMode)
        assertTrue(controller.snapshot().isEmptyTagSet)
        assertEquals(2, gateway.pagesByTagSet.getValue(2).tags.size)
    }

    @Test
    fun editTagSetUpdatesNameAndColorAndRollsBackOnFailure() = runBlocking {
        val gateway = FakeMyTagsGateway().apply {
            pagesByTagSet[1] = samplePage(1)
        }
        val controller = MyTagsController(gateway)
        controller.load(1)

        assertEquals(MyTagsActionResult.Applied, controller.editTagSet("Favorites", "#FF9800") {})
        assertEquals(1, gateway.renameTagSetCalls)
        assertEquals("Favorites", controller.currentTagSetName)
        assertEquals("#FF9800", controller.currentTagSetColor)

        gateway.failToggleEnable = true
        val failed = controller.editTagSet("Broken", "#000000") {}
        assertTrue(failed is MyTagsActionResult.Failed)
        assertEquals("Favorites", controller.currentTagSetName)
        assertEquals("#FF9800", controller.currentTagSetColor)
    }

    @Test
    fun batchUpdateSelectedTagsUpdatesModeAndColorCleanly() = runBlocking {
        val t1 = MyTagItem(1, "female", "one", watched = false, hidden = true, color = "", weight = -20)
        val t2 = MyTagItem(2, "female", "two", watched = false, hidden = false, color = "", weight = 0)
        val gateway = FakeMyTagsGateway().apply {
            pagesByTagSet[1] = samplePage(1, t1, t2)
        }
        val controller = MyTagsController(gateway)
        controller.load(1)
        controller.enterSelectionMode(1)
        controller.toggleSelection(2)

        val result = controller.batchUpdateSelectedTags(watch = true, hidden = false, color = "#2196F3") {}
        assertEquals(MyTagsActionResult.Applied, result)
        assertEquals(2, gateway.updateCalls)
        assertFalse(controller.snapshot().isSelectionMode)
        val updatedRows = controller.snapshot().filteredRows
        assertTrue(updatedRows.all { it.item.watched && !it.item.hidden && it.item.color == "#2196F3" })
        assertEquals(10, updatedRows.first { it.item.tagId == 1 }.item.weight)
    }
}
