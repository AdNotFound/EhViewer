package com.hippo.ehviewer.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class SpiderInfoTest {
    @Test
    fun testBlockedAdPagesSerialization() {
        val info = SpiderInfo(
            gid = 12345L,
            token = "abcdef",
        ).apply {
            addBlockedAdPage(18)
            addBlockedAdPage(19)
            addBypassedAdPage(17)
            hasAds = true
            isWebtoon = true
        }

        val bytes = SpiderInfo.encode(info)
        val decoded = SpiderInfo.decode(bytes)

        assertEquals(12345L, decoded.gid)
        assertEquals("abcdef", decoded.token)
        assertEquals(setOf(18, 19), decoded.blockedAdPagesSnapshot())
        assertEquals(setOf(17), decoded.bypassedAdPagesSnapshot())
        assertTrue(decoded.hasAds)
        assertTrue(decoded.isWebtoon)
    }

    @Test
    fun testBypassedPagesOverrideBlockedPagesAfterReload() {
        val info = SpiderInfo(12345L).apply {
            addBlockedAdPage(17)
            addBypassedAdPage(17)
        }
        val decoded = SpiderInfo.decode(SpiderInfo.encode(info))
        assertTrue(decoded.isBypassedAdPage(17))
        assertFalse(decoded.addBlockedAdPage(17))
        assertEquals(setOf(17), decoded.storedBlockedAdPagesSnapshot())
        assertTrue(decoded.blockedAdPagesSnapshot().isEmpty())

        decoded.removeBypassedAdPage(17)
        assertFalse(decoded.addBlockedAdPage(17))
        assertEquals(setOf(17), decoded.blockedAdPagesSnapshot())
    }

    @Test
    fun testAdPageSnapshotsDoNotChangeWithLaterMutations() {
        val info = SpiderInfo(12345L).apply { addBlockedAdPage(18) }
        val blocked = info.blockedAdPagesSnapshot()
        info.removeBlockedAdPage(18)
        assertEquals(setOf(18), blocked)
        assertTrue(info.blockedAdPagesSnapshot().isEmpty())
    }

    @Test
    fun testConcurrentAdPageUpdatesAndSerialization() {
        val info = SpiderInfo(12345L)
        val executor = Executors.newFixedThreadPool(3)
        val start = CountDownLatch(1)
        try {
            val writers = (0 until 2).map { worker ->
                executor.submit {
                    start.await()
                    repeat(1000) {
                        val index = worker * 1000 + it
                        info.addBlockedAdPage(index)
                        info.addBypassedAdPage(index + 2000)
                    }
                }
            }
            val reader = executor.submit {
                start.await()
                repeat(100) {
                    SpiderInfo.decode(SpiderInfo.encode(info))
                }
            }
            start.countDown()
            (writers + reader).forEach { it.get(10, TimeUnit.SECONDS) }
            val decoded = SpiderInfo.decode(SpiderInfo.encode(info))
            assertEquals((0 until 2000).toSet(), decoded.blockedAdPagesSnapshot())
            assertEquals((2000 until 4000).toSet(), decoded.bypassedAdPagesSnapshot())
        } finally {
            executor.shutdownNow()
        }
    }
}
