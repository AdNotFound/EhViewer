package com.hippo.ehviewer.spider

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpiderInfoTest {
    @Test
    fun testIsWebtoonSerialization() {
        val defaultInfo = SpiderInfo(gid = 12345L, token = "abcdef", pages = 10)
        val decodedDefault = SpiderInfo.decode(SpiderInfo.encode(defaultInfo))
        assertFalse(decodedDefault.isWebtoon)

        val webtoonInfo = SpiderInfo(
            gid = 12345L,
            token = "abcdef",
            pages = 10,
            isWebtoon = true,
        )
        val decodedWebtoon = SpiderInfo.decode(SpiderInfo.encode(webtoonInfo))
        assertEquals(12345L, decodedWebtoon.gid)
        assertEquals("abcdef", decodedWebtoon.token)
        assertEquals(10, decodedWebtoon.pages)
        assertTrue(decodedWebtoon.isWebtoon)
    }
}
