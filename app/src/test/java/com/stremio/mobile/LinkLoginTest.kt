package com.stremio.mobile

import com.stremio.mobile.auth.LinkLogin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkLoginTest {
    @Test
    fun readsTheCodeAndItsLink() {
        val link = LinkLogin.parseLink(
            """{"success":true,"result":{"success":true,"code":"AB12","link":"https://link.stremio.com/AB12","qrcode":"https://link.stremio.com/qr?data=x"},"error":null}""",
        )
        assertEquals(LinkLogin.Link("AB12", "https://link.stremio.com/AB12", "https://link.stremio.com/qr?data=x"), link)
    }

    @Test
    fun codeNotAcceptedYetHasNoKey() {
        assertNull(LinkLogin.parseAuthKey("""{"result":null,"error":{"code":101,"message":"Invalid or expired token"}}"""))
    }

    @Test
    fun acceptedCodeGivesTheKey() {
        assertEquals("k", LinkLogin.parseAuthKey("""{"result":{"success":true,"authKey":"k"},"error":null}"""))
    }
}
