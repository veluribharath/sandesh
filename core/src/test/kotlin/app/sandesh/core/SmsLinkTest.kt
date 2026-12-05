package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SmsLinkTest {
    @Test fun everyRecipientAndTheBody() {
        val link = SmsLink.parse("+919811111111,98222%2022222;98333?body=See%20you%20at%205%20%26%20bring%20cake")
        assertEquals(listOf("+919811111111", "98222 22222", "98333"), link.recipients)
        assertEquals("See you at 5 & bring cake", link.body)
    }

    @Test fun plainNumberNoBody() {
        val link = SmsLink.parse("%2B919811111111")
        assertEquals(listOf("+919811111111"), link.recipients)
        assertNull(link.body)
    }

    @Test fun hindiBodyAndBrokenEscapes() {
        assertEquals("नमस्ते", SmsLink.parse("98111?body=%E0%A4%A8%E0%A4%AE%E0%A4%B8%E0%A5%8D%E0%A4%A4%E0%A5%87").body)
        assertEquals("100% sure", SmsLink.parse("98111?body=100% sure").body)
        assertEquals(emptyList(), SmsLink.parse("?body=hi").recipients)
    }
}
