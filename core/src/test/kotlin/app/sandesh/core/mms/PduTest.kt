package app.sandesh.core.mms

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class PduTest {
    /** A hand-built m-notification-ind like the ones carriers send by WAP push. */
    private fun notificationInd(): ByteArray {
        val w = WspWriter()
        w.shortInt(0x0C).u8(MessageType.NOTIFICATION_IND)
        w.shortInt(0x18).text("T12345")
        w.shortInt(0x0D).shortInt(0x12)
        // From: value-length, address-present token, encoded string
        val from = WspWriter().u8(0x80).text("+919876543210/TYPE=PLMN").toByteArray()
        w.shortInt(0x09).valueLength(from.size).bytes(from)
        w.shortInt(0x0A).shortInt(0x00)
        w.shortInt(0x0E).longInt(48213)
        // Expiry: relative, 7 days (skipped by the parser)
        val exp = WspWriter().u8(0x81).longInt(604800).toByteArray()
        w.shortInt(0x08).valueLength(exp.size).bytes(exp)
        w.shortInt(0x03).text("http://mms.carrier.example/get?id=abc")
        return w.toByteArray()
    }

    @Test fun parsesNotification() {
        val h = PduParser.parse(notificationInd()).headers
        assertEquals(MessageType.NOTIFICATION_IND, h.messageType)
        assertEquals("T12345", h.transactionId)
        assertEquals("+919876543210", h.from)
        assertEquals(48213L, h.messageSize)
        assertEquals("http://mms.carrier.example/get?id=abc", h.contentLocation)
    }

    @Test fun composedSendReqParsesBack() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0, 0xFF.toByte(), 0xD9.toByte())
        val pdu = PduComposer.sendReq(
            to = listOf("+919811111111", "98222 22222"),
            parts = listOf(
                MmsPart("text/plain", "नमस्ते, photo attached".toByteArray(), Charsets.UTF8, "text.txt"),
                MmsPart("image/jpeg", jpeg, name = "photo.jpg"),
            ),
            transactionId = "abc123",
        )
        val parsed = PduParser.parse(pdu)
        assertEquals(MessageType.SEND_REQ, parsed.headers.messageType)
        assertEquals(listOf("+919811111111", "9822222222"), parsed.headers.to)
        assertEquals("application/vnd.wap.multipart.mixed", parsed.headers.contentType)
        assertEquals("नमस्ते, photo attached", parsed.text)
        assertEquals(1, parsed.attachments.size)
        assertEquals("image/jpeg", parsed.attachments[0].contentType)
        assertEquals("photo.jpg", parsed.attachments[0].name)
        assertContentEquals(jpeg, parsed.attachments[0].data)
    }

    @Test fun uintvarRoundTrip() {
        for (v in listOf(0L, 1L, 127L, 128L, 16383L, 16384L, 2_000_000L)) {
            val bytes = WspWriter().uintvar(v).toByteArray()
            assertEquals(v, WspReader(bytes).uintvar())
        }
    }

    @Test fun utf16SubjectIsNotCutAtTheFirstZeroByte() {
        // UCS2 is MIBenum 1000, which needs a long-integer.
        val charset = WspWriter().longInt(Charsets.UCS2.toLong()).toByteArray()
        val text = "Hi नमस्ते".toByteArray(kotlin.text.Charsets.UTF_16BE) + byteArrayOf(0, 0)
        val value = charset + text
        val w = WspWriter()
        w.shortInt(0x0C).u8(MessageType.RETRIEVE_CONF)
        w.shortInt(0x16).valueLength(value.size).bytes(value)
        assertEquals("Hi नमस्ते", PduParser.parse(w.toByteArray()).headers.subject)
    }

    @Test fun malformedPartsAreRejectedNotTrusted() {
        val w = WspWriter()
        w.shortInt(0x0C).u8(MessageType.RETRIEVE_CONF)
        w.shortInt(0x04).shortInt(ContentTypes.MULTIPART_MIXED)
        w.uintvar(Int.MAX_VALUE.toLong())   // claims two billion parts
        assertFailsWith<IllegalArgumentException> { PduParser.parse(w.toByteArray()) }

        val w2 = WspWriter()
        w2.shortInt(0x0C).u8(MessageType.RETRIEVE_CONF)
        w2.shortInt(0x04).shortInt(ContentTypes.MULTIPART_MIXED)
        w2.uintvar(1).uintvar(1).uintvar(5000).shortInt(0x03).bytes(byteArrayOf(1, 2, 3))
        assertFailsWith<IllegalArgumentException> { PduParser.parse(w2.toByteArray()) }

        // Cut off in the middle of a header.
        assertFailsWith<IllegalArgumentException> { PduParser.parse(byteArrayOf(0x8C.toByte())) }
    }
}
