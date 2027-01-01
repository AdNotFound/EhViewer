package com.hippo.ehviewer.client

import com.hippo.ehviewer.client.exception.EhException
import com.hippo.ehviewer.client.exception.InsufficientFundsException
import com.hippo.ehviewer.client.exception.NotLoggedInException
import com.hippo.ehviewer.client.exception.QuotaExceededException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EhImageResponsePolicyTest {
    @Test
    fun classifyUrlError_detects509Variants() {
        assertTrue(EhImageResponsePolicy.classifyUrlError("https://ehgt.org/g/509.gif") is QuotaExceededException)
        assertTrue(EhImageResponsePolicy.classifyUrlError("https://ehgt.org/g/509s.gif?x=1") is QuotaExceededException)
        assertNull(EhImageResponsePolicy.classifyUrlError("https://ehgt.org/g/509.gif.jpg"))
    }

    @Test
    fun classifyUrlError_detectsLoginAndKokomade() {
        assertTrue(EhImageResponsePolicy.classifyUrlError("https://exhentai.org/img/kokomade.jpg") is NotLoggedInException)
        assertTrue(EhImageResponsePolicy.classifyUrlError("https://e-hentai.org/bounce_login.php?b=d") is NotLoggedInException)
        assertNull(EhImageResponsePolicy.classifyUrlError("https://hath.network/h/abc/image.jpg"))
    }

    @Test
    fun classifyTextError_detectsBanQuotaAndGp() {
        val ban = EhImageResponsePolicy.classifyTextError("  Your IP address has been temporarily banned.  ")
        assertTrue(ban is EhException)
        assertEquals("Your IP address has been temporarily banned.", ban?.message)

        assertTrue(
            EhImageResponsePolicy.classifyTextError("You have reached the image limit for today.") is QuotaExceededException,
        )
        assertTrue(
            EhImageResponsePolicy.classifyTextError("Image viewing limits exceeded") is QuotaExceededException,
        )
        assertTrue(
            EhImageResponsePolicy.classifyTextError("Downloading original files requires GP.") is InsufficientFundsException,
        )
        assertNull(EhImageResponsePolicy.classifyTextError(""))
        assertNull(EhImageResponsePolicy.classifyTextError("<html>unexpected</html>"))
    }
}
