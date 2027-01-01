package com.hippo.ehviewer.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EhTagIndexTest {

    private val index = EhTagIndex.fromTagGroups(
        mapOf(
            "n" to mapOf(
                "female" to "女性",
                "male" to "男性",
                "language" to "语言",
                "artist" to "画师",
                "parody" to "原作",
            ),
            "f" to mapOf(
                "glasses" to "眼镜",
                "dark glasses" to "墨镜",
                "glasses-wearing older sister" to "戴眼镜的姐姐",
                "big breasts" to "巨乳",
                "sole female" to "单女主",
                "stockings" to "丝袜",
            ),
            "m" to mapOf(
                "glasses" to "眼镜",
                "sole male" to "单男主",
            ),
            "l" to mapOf(
                "chinese" to "汉语",
                "translated" to "翻译",
                "english" to "英语",
                "japanese" to "日语",
                "korean" to "韩语",
                "arabic" to "阿拉伯语",
            ),
            "a" to mapOf(
                "alp" to "",
            ),
        ),
    )

    @Test
    fun exactMatchAndShortTagsRankAheadOfLongerSubstrings() {
        val results = index.suggest("glasses", translate = true, limit = 10)
        assertTrue(results.isNotEmpty())
        assertEquals("f:glasses", results[0].fullKeyword)
        assertEquals("m:glasses", results[1].fullKeyword)
        assertTrue(results.any { it.fullKeyword == "f:dark glasses" })
    }

    @Test
    fun namespaceBrowseWorksWithEmptySuffixAndCuratedLanguages() {
        val femaleBrowse = index.suggest("f:", translate = true, limit = 5)
        assertTrue(femaleBrowse.isNotEmpty())
        assertTrue(femaleBrowse.all { it.prefix == "f" && !it.isNamespace })

        val fullNsBrowse = index.suggest("female:", translate = true, limit = 5)
        assertEquals(femaleBrowse, fullNsBrowse)

        val langBrowse = index.suggest("l:", translate = true, limit = 5)
        assertEquals(
            listOf("l:chinese", "l:translated", "l:english"),
            langBrowse.take(3).map { it.fullKeyword },
        )
    }

    @Test
    fun quotesAndMultiTermAndUnderscoresMatchSmoothly() {
        val quoted = index.suggest("f:\"big bre", translate = true, limit = 5)
        assertEquals(listOf("f:big breasts"), quoted.map { it.fullKeyword })

        val underscored = index.suggest("sole_female", translate = true, limit = 5)
        assertEquals("f:sole female", underscored.first().fullKeyword)
    }

    @Test
    fun namespaceSuggestionsAndLanguageAliasesWork() {
        val byEn = index.suggest("fem", translate = true, limit = 5)
        assertTrue(byEn.first().isNamespace)
        assertEquals("female:", byEn.first().fullKeyword)
        assertEquals("女性", byEn.first().translation)

        val byZh = index.suggest("女", translate = true, limit = 5)
        assertTrue(byZh.any { it.isNamespace && it.fullKeyword == "female:" })

        val langAlias = index.suggest("中文", translate = true, limit = 5)
        assertEquals("l:chinese", langAlias.first().fullKeyword)
    }

    @Test
    fun respectsTranslateFlagAndLimit() {
        val untranslated = index.suggest("glasses", translate = false, limit = 2)
        assertEquals(2, untranslated.size)
        assertNull(untranslated[0].translation)
        assertFalse(index.suggest("眼镜", translate = false, limit = 5).any())
    }

    @Test
    fun contiguousModeMatchesExactAndPrefixPhrasesWithoutFalseMerges() {
        val soleFemale = index.suggest("f:sole female", translate = true, limit = 5, contiguousOnly = true)
        assertEquals(listOf("f:sole female"), soleFemale.map { it.fullKeyword })

        val reversedSeparateWords = index.suggest("f:glasses dark", translate = true, limit = 5, contiguousOnly = true)
        assertTrue(reversedSeparateWords.isEmpty())

        val unrelatedTwoWords = index.suggest("sister glasses", translate = true, limit = 5, contiguousOnly = true)
        assertTrue(unrelatedTwoWords.isEmpty())
    }

    @Test
    fun bitsetPrefilterKeepsAllScoringPaths() {
        val big = EhTagIndex.fromTagGroups(
            mapOf(
                "f" to (0 until 5_000).associate { "filler tag $it" to "填充$it" } + mapOf(
                    "glasses-wearing older sister" to "戴眼镜的姐姐",
                    "dark glasses" to "墨镜",
                ),
                "m" to mapOf("dark glasses" to "墨镜"),
                "l" to mapOf("chinese" to "汉语"),
            ),
        )
        // Word-boundary, multi-term, contiguous, translation, and alias paths
        // must all survive candidate pruning.
        assertTrue(big.suggest("sister", translate = true, limit = 5)
            .any { it.fullKeyword == "f:glasses-wearing older sister" })
        assertEquals(
            listOf("f:dark glasses"),
            big.suggest("f:dark glasses", translate = true, limit = 5).map { it.fullKeyword },
        )
        assertEquals(
            listOf("f:dark glasses"),
            big.suggest("f:dark glasses", translate = true, limit = 5, contiguousOnly = true)
                .map { it.fullKeyword },
        )
        assertTrue(big.suggest("眼镜", translate = true, limit = 5)
            .any { it.fullKeyword == "f:glasses-wearing older sister" })
        assertEquals("l:chinese", big.suggest("中文", translate = true, limit = 5).first().fullKeyword)
        assertTrue(big.suggest("zzzz", translate = true, limit = 5).isEmpty())
        // Small namespaces take the bucket scan, large ones the range AND.
        assertEquals(
            listOf("m:dark glasses"),
            big.suggest("m:dark glasses", translate = true, limit = 5).map { it.fullKeyword },
        )
        assertTrue(EhTagIndex.EMPTY.suggest("glasses", translate = true, limit = 5).isEmpty())
    }
}
