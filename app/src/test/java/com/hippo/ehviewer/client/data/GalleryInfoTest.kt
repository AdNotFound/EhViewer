package com.hippo.ehviewer.client.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryInfoTest {
    @Test
    fun testIsWebtoonTag() {
        assertTrue(isWebtoonTag("webtoon"))
        assertTrue(isWebtoonTag("Webtoon"))
        assertTrue(isWebtoonTag("other:webtoon"))
        assertTrue(isWebtoonTag("misc:webtoon"))
        assertTrue(isWebtoonTag("_Lwebtoon"))
        assertTrue(isWebtoonTag("_Wother:webtoon"))
        assertTrue(isWebtoonTag("other:_Lwebtoon"))
        assertTrue(isWebtoonTag("other:_L_Uwebtoon"))

        assertFalse(isWebtoonTag("parody:webtoon"))
        assertFalse(isWebtoonTag("other:webtoon style"))
        assertFalse(isWebtoonTag("female:glasses"))
    }

    @Test
    fun testIsWebtoonFromSimpleTagsAndDetailTags() {
        val simpleWebtoon = BaseGalleryInfo().apply {
            simpleTags = arrayOf("language:korean", "other:webtoon")
        }
        assertTrue(simpleWebtoon.isWebtoon)

        val nonWebtoon = BaseGalleryInfo().apply {
            simpleTags = arrayOf("language:japanese", "female:glasses")
        }
        assertFalse(nonWebtoon.isWebtoon)

        val detailWebtoon = GalleryDetail(
            tags = arrayOf(
                GalleryTagGroup(arrayListOf("_Lwebtoon"), groupName = "other"),
            ),
        )
        assertTrue(detailWebtoon.isWebtoon)

        val detailWrongNamespace = GalleryDetail(
            tags = arrayOf(
                GalleryTagGroup(arrayListOf("webtoon"), groupName = "parody"),
            ),
        )
        assertFalse(detailWrongNamespace.isWebtoon)
    }
}
