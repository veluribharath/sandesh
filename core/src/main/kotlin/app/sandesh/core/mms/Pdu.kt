package app.sandesh.core.mms

/**
 * The three MMS messages Sandesh needs:
 *  - m-notification-ind: "you have an MMS, download it from this URL" (arrives by WAP push)
 *  - m-retrieve-conf:    the downloaded MMS itself (sender, recipients, parts)
 *  - m-send-req:         an MMS we send
 */
object MessageType {
    const val SEND_REQ = 0x80
    const val SEND_CONF = 0x81
    const val NOTIFICATION_IND = 0x82
    const val NOTIFYRESP_IND = 0x83
    const val RETRIEVE_CONF = 0x84
    const val ACKNOWLEDGE_IND = 0x85
    const val DELIVERY_IND = 0x86
}

data class MmsPart(
    val contentType: String,
    val data: ByteArray,
    val charset: Int? = null,
    val name: String? = null,
    val contentId: String? = null,
) {
    val isText get() = contentType.startsWith("text/plain")
    val isSmil get() = contentType == "application/smil"
    /** An RCS rich card's JSON, kept small so a big JSON file is never read whole. */
    val isCardJson get() = isRichCardJson(contentType) && data.size <= MAX_CARD_JSON
    val text: String? get() = when {
        isText -> Charsets.decode(data, charset ?: Charsets.UTF8)
        isCardJson -> app.sandesh.core.RichCardText.extract(data.toString(kotlin.text.Charsets.UTF_8)).ifBlank { null }
        else -> null
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MmsPart) return false
        return contentType == other.contentType &&
            data.contentEquals(other.data) &&
            charset == other.charset &&
            name == other.name &&
            contentId == other.contentId
    }

    override fun hashCode(): Int {
        var result = contentType.hashCode()
        result = 31 * result + data.contentHashCode()
        result = 31 * result + (charset ?: 0)
        result = 31 * result + (name?.hashCode() ?: 0)
        result = 31 * result + (contentId?.hashCode() ?: 0)
        return result
    }
}

data class MmsHeaders(
    val messageType: Int = 0,
    val transactionId: String? = null,
    val messageId: String? = null,
    val contentLocation: String? = null,
    val from: String? = null,
    val to: List<String> = emptyList(),
    val cc: List<String> = emptyList(),
    val subject: String? = null,
    val dateSeconds: Long? = null,
    val messageSize: Long? = null,
    val status: Int? = null,
    val responseStatus: Int? = null,
    val contentType: String? = null,
)

data class MmsPdu(val headers: MmsHeaders, val parts: List<MmsPart> = emptyList()) {
    /** The message text (all text parts joined). */
    val text: String get() = parts.mapNotNull { it.text }.joinToString("\n").trim()
    /** Photos, videos, audio, contact cards… everything that isn't text or layout. */
    val attachments: List<MmsPart> get() = parts.filterNot { it.isText || it.isSmil || (it.isCardJson && it.text != null) }
}

/** Largest rich-card JSON part we read for its text. */
const val MAX_CARD_JSON = 64 * 1024

/** JSON that may be an RCS rich card ("application/vnd.gsma.botmessage.v1.0+json", "application/json"). */
fun isRichCardJson(contentType: String): Boolean {
    val t = contentType.lowercase().substringBefore(';').trim()
    return t == "application/json" || (t.startsWith("application/vnd.gsma.bot") && t.endsWith("json"))
}

/** Strips "/TYPE=PLMN" from "+919876543210/TYPE=PLMN". */
fun cleanAddress(raw: String): String = raw.substringBefore("/TYPE=").trim()

object PduParser {
    fun parse(pdu: ByteArray): MmsPdu {
        val r = WspReader(pdu)
        var h = MmsHeaders()
        var contentTypeFound = false
        while (r.hasMore && !contentTypeFound) {
            val field = r.u8()
            if (field < 0x80) { // application header: text name + text value
                r.pos--
                r.text(); r.text()
                continue
            }
            when (field) {
                0x8C -> h = h.copy(messageType = r.u8())
                0x98 -> h = h.copy(transactionId = r.text())
                0x8B -> h = h.copy(messageId = r.text())
                0x83 -> h = h.copy(contentLocation = r.text())
                0x89 -> h = h.copy(from = readFrom(r))
                0x97 -> h = h.copy(to = h.to + cleanAddress(r.encodedString()))
                0x82 -> h = h.copy(cc = h.cc + cleanAddress(r.encodedString()))
                0x96 -> h = h.copy(subject = r.encodedString())
                0x85 -> h = h.copy(dateSeconds = r.longInt())
                0x8E -> h = h.copy(messageSize = r.longInt())
                0x95 -> h = h.copy(status = r.u8())
                0x92 -> h = h.copy(responseStatus = r.u8())
                0x84 -> {
                    h = h.copy(contentType = ContentTypes.read(r).mediaType)
                    contentTypeFound = true
                }
                else -> r.skipValue()
            }
        }
        val parts = if (contentTypeFound && h.contentType?.contains("multipart") == true) parseMultipart(r)
        else if (contentTypeFound && r.hasMore) listOf(MmsPart(h.contentType!!, r.bytes(pdu.size - r.pos)))
        else emptyList()
        return MmsPdu(h, parts)
    }

    private const val MAX_PARTS = 256

    private fun readFrom(r: WspReader): String? {
        val len = r.valueLength()
        if (len == 0) return null
        val sub = r.slice(len)
        val token = sub.u8()
        return if (token == 0x80 && sub.hasMore) cleanAddress(sub.encodedString()) else null // 0x81 = "insert my number"
    }

    private fun parseMultipart(r: WspReader): List<MmsPart> {
        // Counts and lengths come from the network: check them against what's actually there.
        val count = r.length()
        require(count <= MAX_PARTS) { "too many MMS parts: $count" }
        val parts = ArrayList<MmsPart>(minOf(count, 64))
        repeat(count) {
            val headersLen = r.length()
            val dataLen = r.length()
            require(headersLen > 0) { "empty MMS part headers" }
            require(headersLen.toLong() + dataLen <= r.remaining) { "MMS part past end of PDU" }
            val hr = r.slice(headersLen)
            val ct = ContentTypes.read(hr)
            var name = ct.name
            var cid: String? = null
            while (hr.hasMore) {
                val field = hr.peek()
                if (field < 0x80) { hr.text(); if (hr.hasMore) hr.skipValue(); continue }
                hr.pos++
                if (!hr.hasMore) break
                when (field) {
                    0x8E -> name = name ?: hr.text()            // Content-Location
                    0xC0 -> cid = hr.text().trim('<', '>', '"') // Content-ID
                    else -> hr.skipValue()
                }
            }
            parts += MmsPart(ct.mediaType, r.bytes(dataLen), ct.charset, name, cid)
        }
        return parts
    }
}

object PduComposer {
    /**
     * Builds an m-send-req. Parts are sent as multipart/mixed (no SMIL layout),
     * which every carrier and phone we know of displays fine.
     */
    fun sendReq(to: List<String>, parts: List<MmsPart>, transactionId: String, subject: String? = null): ByteArray {
        val w = WspWriter()
        w.shortInt(0x0C).shortInt(MessageType.SEND_REQ - 0x80)
        w.shortInt(0x18).text(transactionId)
        w.shortInt(0x0D).shortInt(0x12)            // MMS version 1.2
        w.shortInt(0x09).u8(1).u8(0x81)            // From: insert my own number
        to.forEach { w.shortInt(0x17).utf8String(formatAddress(it)) }
        subject?.let { w.shortInt(0x16).utf8String(it) }
        w.shortInt(0x0A).shortInt(0x00)            // Message class: personal
        w.shortInt(0x06).shortInt(0x01)            // Delivery report: no
        w.shortInt(0x10).shortInt(0x01)            // Read report: no
        w.shortInt(0x04).shortInt(ContentTypes.MULTIPART_MIXED)

        w.uintvar(parts.size.toLong())
        parts.forEach { p ->
            val headers = WspWriter()
            ContentTypes.write(headers, p.contentType, p.charset, p.name)
            p.name?.let { headers.shortInt(0x0E).text(it) } // Content-Location
            p.contentId?.let { headers.shortInt(0x40).text("<$it>") }
            val hb = headers.toByteArray()
            w.uintvar(hb.size.toLong()).uintvar(p.data.size.toLong()).bytes(hb).bytes(p.data)
        }
        return w.toByteArray()
    }

    private fun formatAddress(a: String): String {
        val trimmed = a.trim()
        if (trimmed.contains('@')) return trimmed
        val digits = buildString {
            trimmed.forEachIndexed { idx, ch ->
                if (ch.isDigit() || (ch == '+' && idx == 0)) append(ch)
            }
        }
        return if (digits.isNotEmpty()) "$digits/TYPE=PLMN" else trimmed
    }
}
