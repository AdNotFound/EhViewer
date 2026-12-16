package com.hippo.ehviewer.client.parser

import com.hippo.ehviewer.client.data.MyTagFilterMode
import com.hippo.ehviewer.client.data.MyTagItem
import com.hippo.ehviewer.client.data.MyTagsStateLogic
import com.hippo.ehviewer.client.exception.EhException
import com.hippo.ehviewer.client.exception.NotLoggedInException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MyTagsParserTest {
    @Test
    fun parseFullMyTagsPageExtractsTagSetsTagsAndApiCredentials() {
        val html =
            """
            <html>
              <body>
                <div id="outer">
                  <script type="text/javascript">
                    var apiuid = 123456;
                    var apikey = "abcdef0123456789";
                  </script>
                  <div id="tagset_outer">
                    <div>
                      <select>
                        <option value="1">Default</option>
                        <option value="2" selected="selected">Favorite Artists</option>
                      </select>
                      <input type="text" id="tagset_name" value="Favorite Artists" />
                      <input type="checkbox" id="tagset_enable" checked="checked" />
                      <input type="text" id="tagcolor" value="#009688" />
                    </div>
                  </div>
                  <div id="usertags_outer">
                    <div id="usertag_0"></div>
                    <div id="usertag_101">
                      <div id="tagpreview_101" title="female:sole female">sole female</div>
                      <input type="checkbox" id="tagwatch_101" checked="checked" />
                      <input type="checkbox" id="taghide_101" />
                      <input type="text" id="tagcolor_101" value="#4caf50" />
                      <input type="text" id="tagweight_101" value="15" />
                    </div>
                    <div id="usertag_202">
                      <div id="tagpreview_202" title="artist:example">example</div>
                      <input type="checkbox" id="tagwatch_202" />
                      <input type="checkbox" id="taghide_202" checked="checked" />
                      <input type="text" id="tagcolor_202" value="" />
                      <input type="text" id="tagweight_202" value="-20" />
                    </div>
                  </div>
                </div>
              </body>
            </html>
            """.trimIndent()

        val result = MyTagsParser.parse(html, requestedTagSet = 1)

        assertEquals(2, result.tagSets.size)
        assertEquals(2, result.currentTagSet)
        assertEquals("Favorite Artists", result.tagSetName)
        assertTrue(result.tagSetEnabled)
        assertEquals("#009688", result.tagSetColor)
        assertEquals(123456L, result.apiUid)
        assertEquals("abcdef0123456789", result.apiKey)

        assertEquals(2, result.tags.size)
        val first = result.tags[0]
        assertEquals(101, first.tagId)
        assertEquals("female", first.namespace)
        assertEquals("sole female", first.key)
        assertEquals("female:sole female", first.rawTag)
        assertTrue(first.watched)
        assertFalse(first.hidden)
        assertEquals("#4CAF50", first.color)
        assertEquals(15, first.weight)

        val second = result.tags[1]
        assertEquals(202, second.tagId)
        assertEquals("artist", second.namespace)
        assertEquals("example", second.key)
        assertFalse(second.watched)
        assertTrue(second.hidden)
        assertEquals("", second.color)
        assertEquals(-20, second.weight)
    }

    @Test(expected = NotLoggedInException::class)
    fun parseThrowsNotLoggedInWhenBounceLoginPresent() {
        MyTagsParser.parse("<html><body>You must be logged in to access this page.</body></html>")
    }

    @Test(expected = NotLoggedInException::class)
    fun parseMutationResultPrioritizesNotLoggedInOverOuterErrorParagraph() {
        MyTagsParser.parseMutationResult(
            """<html><body><div id="outer"><p>You must be logged in to use bounce_login.</p></div></body></html>""",
        )
    }

    @Test(expected = EhException::class)
    fun parseMutationResultThrowsOnTagsetLimit() {
        MyTagsParser.parseMutationResult("<html><body><p>No more tags can be added to this tagset.</p></body></html>")
    }

    @Test
    fun parseNormalizesCorruptedSimultaneousWatchAndHide() {
        val html =
            """
            <html><body>
              <div id="usertags_outer">
                <div id="usertag_303">
                  <div id="tagpreview_303" title="female:test">test</div>
                  <input type="checkbox" id="tagwatch_303" checked="checked" />
                  <input type="checkbox" id="taghide_303" checked="checked" />
                  <input type="text" id="tagweight_303" value="5" />
                </div>
              </div>
            </body></html>
            """.trimIndent()
        val parsed = MyTagsParser.parse(html)
        assertEquals(1, parsed.tags.size)
        assertTrue(parsed.tags[0].watched)
        assertFalse(parsed.tags[0].hidden)
    }

    @Test(expected = IllegalArgumentException::class)
    fun myTagItemRejectsSimultaneousWatchedAndHidden() {
        MyTagItem(1, "female", "x", watched = true, hidden = true, color = "", weight = 0)
    }

    @Test
    fun parseSetUserTagResponseHandlesSuccessAndError() {
        MyTagsParser.parseSetUserTagResponse("""{"tagid":101,"tagwatch":1,"taghide":0}""")
        var failed = false
        try {
            MyTagsParser.parseSetUserTagResponse("""{"error":"Invalid tag"}""")
        } catch (e: EhException) {
            failed = e.message == "Invalid tag"
        }
        assertTrue(failed)
    }

    @Test
    fun normalizeColorValidatesHex() {
        assertEquals("#009688", MyTagsParser.normalizeColor("009688"))
        assertEquals("#AABBCC", MyTagsParser.normalizeColor(" #aabbcc "))
        assertEquals("", MyTagsParser.normalizeColor("invalid"))
        assertEquals("", MyTagsParser.normalizeColor(""))
    }

    @Test
    fun galleryListParserReturnsNoWatchedTagsWithoutThrowing() {
        val html =
            """
            <html>
              <body>
                <p class="searchwarn">You do not have any watched tags. You can change your watched tags from My Tags</p>
                <p>No hits found</p>
              </body>
            </html>
            """.trimIndent()

        val result = GalleryListParser.parse(html)

        assertTrue(result.noWatchedTags)
        assertTrue(result.galleryInfoList.isEmpty())
    }

    @Test
    fun stateLogicTogglesWatchAndHideMutuallyExclusively() {
        val initial = MyTagItem(1, "female", "sole female", watched = false, hidden = true, color = "", weight = -10)
        val watched = MyTagsStateLogic.toggleWatch(initial)
        assertTrue(watched.watched)
        assertFalse(watched.hidden)

        val cleared = MyTagsStateLogic.toggleWatch(watched)
        assertFalse(cleared.watched)
        assertFalse(cleared.hidden)

        val hidden = MyTagsStateLogic.toggleHide(watched)
        assertFalse(hidden.watched)
        assertTrue(hidden.hidden)
    }

    @Test
    fun stateLogicFiltersByModeAndBilingualQuery() {
        val rows = listOf(
            MyTagsStateLogic.buildRow(
                MyTagItem(1, "female", "sole female", watched = true, hidden = false, color = "", weight = 10),
                translated = "女性:唯一女性",
            ),
            MyTagsStateLogic.buildRow(
                MyTagItem(2, "artist", "example", watched = false, hidden = true, color = "", weight = -10),
                translated = null,
            ),
        )

        assertEquals(2, MyTagsStateLogic.filterRows(rows, MyTagFilterMode.ALL, "").size)
        assertEquals(1, MyTagsStateLogic.filterRows(rows, MyTagFilterMode.WATCHED, "").size)
        assertEquals(1, MyTagsStateLogic.filterRows(rows, MyTagFilterMode.HIDDEN, "").size)
        assertEquals(1, MyTagsStateLogic.filterRows(rows, MyTagFilterMode.ALL, "唯一").size)
        assertEquals(1, MyTagsStateLogic.filterRows(rows, MyTagFilterMode.ALL, "ARTIST:EX").size)
        assertTrue(MyTagsStateLogic.filterRows(rows, MyTagFilterMode.WATCHED, "example").isEmpty())
    }

    @Test
    fun stateLogicFindsDuplicateRawTagCaseInsensitivelyAndFormatsWeight() {
        val rows = listOf(
            MyTagsStateLogic.buildRow(
                MyTagItem(1, "female", "sole female", watched = true, hidden = false, color = "", weight = 10),
                translated = "女性:唯一女性",
            ),
        )

        assertNotNull(MyTagsStateLogic.findByRawTag(rows, "  FEMALE:Sole Female "))
        assertNull(MyTagsStateLogic.findByRawTag(rows, "artist:unknown"))
        assertNull(MyTagsStateLogic.findByRawTag(rows, "   "))

        assertEquals("+10", MyTagsStateLogic.formatWeight(10))
        assertEquals("0", MyTagsStateLogic.formatWeight(0))
        assertEquals("-15", MyTagsStateLogic.formatWeight(-15))
    }

    @Test
    fun parseStripsCountSuffixFromSelectedOptionWhenHiddenInputEmpty() {
        val html = """
            <html><body>
            <div id="tagset_outer">
                <select><option value="1" selected="selected">GG (2)</option></select>
                <input type="hidden" id="tagset_name" name="tagset_name" value="" />
                <input type="checkbox" id="tagset_enable" checked="checked" />
                <input id="tagcolor" value="#E91E63" />
            </div>
            <div id="usertags_outer"></div>
            </body></html>
        """.trimIndent()
        val result = MyTagsParser.parse(html, 1)
        assertEquals("GG", result.tagSetName)
        assertEquals("#E91E63", result.tagSetColor)
    }
}
