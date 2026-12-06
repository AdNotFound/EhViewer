package com.hippo.ehviewer.client.parser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryDetailParserWebtoonTest {
    @Test
    fun detectsWebtoonTagInOtherNamespace() {
        val html =
            """
            <html><body>
              <div id="taglist"><table><tbody>
                <tr>
                  <td class="tc">other:</td>
                  <td><div class="gtl"><a href="#">webtoon</a></div></td>
                </tr>
              </tbody></table></div>
            </body></html>
            """.trimIndent()

        assertTrue(GalleryDetailParser.hasWebtoonTag(html))
    }

    @Test
    fun ignoresWebtoonWordOutsideOtherOrMiscTags() {
        val html =
            """
            <html><body>
              <h1 id="gn">My Webtoon Collection</h1>
              <div id="taglist"><table><tbody>
                <tr>
                  <td class="tc">parody:</td>
                  <td><div class="gt"><a href="#">webtoon</a></div></td>
                </tr>
              </tbody></table></div>
            </body></html>
            """.trimIndent()

        assertFalse(GalleryDetailParser.hasWebtoonTag(html))
    }
}
