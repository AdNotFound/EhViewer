package com.hippo.ehviewer.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSyntaxHelperTest {

    @Test
    fun splitOperatorPrefixOnlyStripsOperator() {
        assertEquals("-" to "female:big", SearchSyntaxHelper.splitOperatorPrefix("-female:big"))
        assertEquals("~" to "big", SearchSyntaxHelper.splitOperatorPrefix("~big"))
        assertEquals("" to "weak:female:big", SearchSyntaxHelper.splitOperatorPrefix("weak:female:big"))
    }

    @Test
    fun splitTagSearchPrefixStripsTagQualifiers() {
        assertEquals("weak:" to "female:big", SearchSyntaxHelper.splitTagSearchPrefix("weak:female:big"))
        assertEquals("tag:" to "sole_female", SearchSyntaxHelper.splitTagSearchPrefix("tag:sole_female"))
        assertEquals("-weak:" to "female:big", SearchSyntaxHelper.splitTagSearchPrefix("-weak:female:big"))
        assertEquals("~tag:" to "big", SearchSyntaxHelper.splitTagSearchPrefix("~tag:big"))
        assertEquals("-" to "female:big", SearchSyntaxHelper.splitTagSearchPrefix("-female:big"))
        assertEquals("" to "female:big", SearchSyntaxHelper.splitTagSearchPrefix("female:big"))
    }

    @Test
    fun wrapTagKeywordKeepsPrefixOutsideQuotes() {
        assertEquals("female:glasses$ ", SearchSyntaxHelper.wrapTagKeyword("female:glasses"))
        assertEquals("-female:glasses$ ", SearchSyntaxHelper.wrapTagKeyword("-female:glasses"))
        assertEquals(
            "female:\"big breasts$\" ",
            SearchSyntaxHelper.wrapTagKeyword("female:big breasts"),
        )
        assertEquals(
            "weak:female:\"big breasts$\" ",
            SearchSyntaxHelper.wrapTagKeyword("weak:female:big breasts"),
        )
        assertEquals(
            "-tag:female:\"big breasts$\" ",
            SearchSyntaxHelper.wrapTagKeyword("-tag:female:big breasts"),
        )
        assertEquals("female:", SearchSyntaxHelper.wrapTagKeyword("female:"))
    }

    @Test
    fun nonTagQualifierTokens() {
        assertTrue(SearchSyntaxHelper.isNonTagQualifierToken("uploader:abc"))
        assertTrue(SearchSyntaxHelper.isNonTagQualifierToken("favnote:待看"))
        assertFalse(SearchSyntaxHelper.isNonTagQualifierToken("weak:female:big"))
        assertFalse(SearchSyntaxHelper.isNonTagQualifierToken("female:big"))
    }

    @Test
    fun qualifierMatchingAndHints() {
        val gallery = SearchSyntaxHelper.matchQualifiers(SearchSyntaxMode.GALLERY, "up")
        assertEquals(listOf("uploader:"), gallery.map { it.token })
        val favorites = SearchSyntaxHelper.matchQualifiers(SearchSyntaxMode.FAVORITES, "-fav")
        assertEquals(listOf("favnote:"), favorites.map { it.token })
        assertTrue(SearchSyntaxHelper.matchQualifiers(SearchSyntaxMode.GALLERY, "fav").isEmpty())

        val hint = SearchSyntaxHelper.exactPrefixHint(SearchSyntaxMode.FAVORITES, "-favnote:")
        assertEquals("favnote:", hint?.token)
        assertTrue(hint?.quoteValue == true)
        val weakHint = SearchSyntaxHelper.exactPrefixHint(SearchSyntaxMode.GALLERY, "weak:")
        assertEquals("weak:", weakHint?.token)
        assertFalse(weakHint?.quoteValue == true)
        assertNull(SearchSyntaxHelper.exactPrefixHint(SearchSyntaxMode.GALLERY, "female:"))
    }

    @Test
    fun qualifierScopes() {
        val gallery = SearchSyntaxHelper.qualifiersForMode(SearchSyntaxMode.GALLERY).map { it.token }
        val favorites = SearchSyntaxHelper.qualifiersForMode(SearchSyntaxMode.FAVORITES).map { it.token }
        assertFalse("favnote:" in gallery)
        assertTrue("favnote:" in favorites)
        assertTrue(SearchSyntaxHelper.qualifiersForMode(SearchSyntaxMode.NONE).isEmpty())
        assertEquals(
            listOf("-", "~", "uploader:", "title:", "weak:"),
            gallery.take(5),
        )
    }

    @Test
    fun extractAndReplaceActiveTokenHandlesQuotes() {
        assertEquals(ActiveToken(0, ""), SearchSyntaxHelper.extractActiveToken(""))
        assertEquals(ActiveToken(11, ""), SearchSyntaxHelper.extractActiveToken("f:glasses$ "))
        assertEquals(ActiveToken(0, "f:\"big bre"), SearchSyntaxHelper.extractActiveToken("f:\"big bre"))
        assertEquals(
            ActiveToken(11, "-f:\"big bre"),
            SearchSyntaxHelper.extractActiveToken("f:glasses$ -f:\"big bre"),
        )
        assertEquals(
            ActiveToken(17, "a:alp"),
            SearchSyntaxHelper.extractActiveToken("f:\"big breasts$\" a:alp"),
        )
        assertEquals(
            "f:glasses$ -f:\"big breasts$\" ",
            SearchSyntaxHelper.replaceActiveToken("f:glasses$ -f:\"big bre", "-f:\"big breasts$\" "),
        )
        assertEquals(
            "f:glasses$ female:",
            SearchSyntaxHelper.replaceActiveToken("f:glasses$ fem", "female:"),
        )
    }

    @Test
    fun unclosedNamespaceAndTrailingPhraseCandidates() {
        assertEquals(
            ActiveToken(0, "f:sole female"),
            SearchSyntaxHelper.extractUnclosedNamespaceToken("f:sole female"),
        )
        assertEquals(
            ActiveToken(11, "-weak:f:big bre"),
            SearchSyntaxHelper.extractUnclosedNamespaceToken("f:glasses$ -weak:f:big bre"),
        )
        assertNull(SearchSyntaxHelper.extractUnclosedNamespaceToken("f:sole m:gla"))
        assertNull(SearchSyntaxHelper.extractUnclosedNamespaceToken("uploader:some user"))
        assertNull(SearchSyntaxHelper.extractUnclosedNamespaceToken("f:glasses$ big"))

        assertEquals(
            listOf(ActiveToken(0, "sole female")),
            SearchSyntaxHelper.extractTrailingPhraseCandidates("sole female"),
        )
        assertEquals(
            listOf(ActiveToken(11, "sole female")),
            SearchSyntaxHelper.extractTrailingPhraseCandidates("f:glasses$ sole female"),
        )
        assertEquals(
            listOf(ActiveToken(0, "-sole female")),
            SearchSyntaxHelper.extractTrailingPhraseCandidates("-sole female"),
        )
        assertTrue(SearchSyntaxHelper.extractTrailingPhraseCandidates("f:glasses$ ").isEmpty())
    }
}
