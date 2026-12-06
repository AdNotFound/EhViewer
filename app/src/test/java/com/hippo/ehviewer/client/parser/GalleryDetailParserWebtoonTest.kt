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

    @Test
    fun detectsExtraneousAdsTagInOtherNamespace() {
        val html =
            """
            <html><body>
              <div id="taglist"><table><tbody>
                <tr>
                  <td class="tc">other:</td>
                  <td><div class="gt"><a href="#">extraneous ads</a></div></td>
                </tr>
              </tbody></table></div>
            </body></html>
            """.trimIndent()

        assertTrue(GalleryDetailParser.hasExtraneousAdsTag(html))
    }

    @Test
    fun ignoresExtraneousAdsTextOutsideOtherTags() {
        val html =
            """
            <html><body>
              <h1 id="gn">No extraneous_ads here</h1>
              <div id="cdiv"><div class="c6">Contains extraneous ads text in comment</div></div>
              <div id="taglist"><table><tbody>
                <tr>
                  <td class="tc">parody:</td>
                  <td><div class="gt"><a href="#">extraneous ads</a></div></td>
                </tr>
              </tbody></table></div>
            </body></html>
            """.trimIndent()

        assertFalse(GalleryDetailParser.hasExtraneousAdsTag(html))
    }
}
