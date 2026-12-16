package com.hippo.ehviewer.client.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MyTagsCacheTest {
    @Before
    fun setUp() {
        MyTagsCache.clear()
    }

    @Test
    fun cacheScopesByAccountAndSiteAndComputesEffectiveColor() {
        val page = MyTagsPageResult(
            tagSets = listOf(MyTagSet(1, "Default")),
            currentTagSet = 1,
            tagSetName = "Default",
            tagSetEnabled = true,
            tagSetColor = "#009688",
            tags = listOf(
                MyTagItem(1, "female", "sole female", watched = true, hidden = false, color = "", weight = 10),
                MyTagItem(2, "artist", "custom", watched = true, hidden = false, color = "#E91E63", weight = 20),
                MyTagItem(3, "male", "hidden tag", watched = false, hidden = true, color = "", weight = -10),
            ),
            apiUid = 123L,
            apiKey = "abc",
        )

        MyTagsCache.updateFromPage("123", 0, page)
        assertTrue(MyTagsCache.hasLoaded("123", 0))
        assertFalse(MyTagsCache.hasLoaded("123", 1))
        assertFalse(MyTagsCache.hasLoaded("456", 0))

        // Watched tag without custom color inherits tagset default color
        val inherited = MyTagsCache.findTag("123", 0, "FEMALE:Sole Female")
        assertNotNull(inherited)
        assertEquals("#009688", inherited!!.effectiveColor)

        // Custom per-tag color overrides tagset color
        val custom = MyTagsCache.findTag("123", 0, "artist:custom")
        assertEquals("#E91E63", custom!!.effectiveColor)

        // Hidden tag without custom color has empty effectiveColor
        val hidden = MyTagsCache.findTag("123", 0, "male:hidden tag")
        assertEquals("", hidden!!.effectiveColor)

        // Different account cannot read previous account's cache
        assertNull(MyTagsCache.findTag("456", 0, "female:sole female"))
    }

    @Test
    fun prefetchSlotAllowsOnlyOneAttemptPerScope() {
        assertTrue(MyTagsCache.tryAcquirePrefetchSlot("123", 0))
        assertFalse(MyTagsCache.tryAcquirePrefetchSlot("123", 0))
        assertTrue(MyTagsCache.tryAcquirePrefetchSlot("123", 1))
        assertFalse(MyTagsCache.tryAcquirePrefetchSlot(null, 0))
    }

    @Test
    fun disabledTagSetIsExcludedByDefaultAndMissingTagSetsAreDetected() {
        MyTagsCache.clear()
        val tag = MyTagItem(1, "female", "fox", watched = true, hidden = false, color = "#FF9800", weight = 10)
        val page1 = MyTagsPageResult(
            tagSets = listOf(MyTagSet(1, "One"), MyTagSet(2, "Two")),
            currentTagSet = 1,
            tagSetName = "One",
            tagSetEnabled = false,
            tagSetColor = "#E91E63",
            tags = listOf(tag),
            apiUid = 100L,
            apiKey = "key",
        )
        MyTagsCache.updateFromPage("100", 0, page1)
        assertNull(MyTagsCache.findTag("100", 0, "female:fox"))
        assertNotNull(MyTagsCache.findTag("100", 0, "female:fox", includeDisabled = true))
        assertEquals(listOf(2), MyTagsCache.missingTagSets("100", 0, page1.tagSets))
    }
}
