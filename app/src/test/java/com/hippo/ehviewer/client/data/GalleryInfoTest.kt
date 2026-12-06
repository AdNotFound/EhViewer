package com.hippo.ehviewer.client.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryInfoTest {
    @Test
    fun testIsExtraneousAdsTag() {
        assertTrue(isExtraneousAdsTag("extraneous ads"))
        assertTrue(isExtraneousAdsTag("extraneous_ads"))
        assertTrue(isExtraneousAdsTag("other:extraneous ads"))
        assertTrue(isExtraneousAdsTag("other:extraneous_ads"))
        assertTrue(isExtraneousAdsTag("_Lextraneous ads"))
        assertTrue(isExtraneousAdsTag("_Wextraneous ads"))
        assertTrue(isExtraneousAdsTag("_L_Uextraneous ads"))
        assertTrue(isExtraneousAdsTag("_Dextraneous ads"))
        assertTrue(isExtraneousAdsTag("_Lother:extraneous_ads"))
        assertTrue(isExtraneousAdsTag("other:_Lextraneous ads"))
        assertTrue(isExtraneousAdsTag("other:_Lextraneous_ads"))
        assertTrue(isExtraneousAdsTag("other:_L_Uextraneous ads"))

        assertFalse(isExtraneousAdsTag("no extraneous ads"))
        assertFalse(isExtraneousAdsTag("parody:extraneous ads"))
        assertFalse(isExtraneousAdsTag("female:glasses"))
    }

    @Test
    fun testHasAdsFromSimpleTags() {
        val info = BaseGalleryInfo().apply {
            simpleTags = arrayOf("language:chinese", "other:extraneous_ads")
        }
        assertTrue(info.hasAds)

        val cleanInfo = BaseGalleryInfo().apply {
            simpleTags = arrayOf("language:chinese", "female:glasses")
        }
        assertFalse(cleanInfo.hasAds)

        val detailAds = GalleryDetail(
            tags = arrayOf(
                GalleryTagGroup(arrayListOf("_Lextraneous ads"), groupName = "other"),
            ),
        )
        assertTrue(detailAds.hasAds)

        val detailWrongNamespace = GalleryDetail(
            tags = arrayOf(
                GalleryTagGroup(arrayListOf("extraneous ads"), groupName = "parody"),
            ),
        )
        assertFalse(detailWrongNamespace.hasAds)
    }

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
