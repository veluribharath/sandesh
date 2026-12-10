package app.sandesh.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import app.sandesh.core.RichCardText
import app.sandesh.core.mms.Charsets
import app.sandesh.core.mms.MAX_CARD_JSON
import app.sandesh.core.mms.isRichCardJson
import app.sandesh.core.mms.MmsPart

/** A photo, video, audio clip or other file inside an MMS. */
data class Attachment(val uri: Uri, val contentType: String) {
    val isImage get() = contentType.startsWith("image/")
}

/**
 * MMS live in the same shared database as SMS, but split over three tables:
 * the message itself, its parts (text, photo...) and its addresses.
 */
class MmsStore(private val context: Context) {
    private val resolver get() = context.contentResolver

    companion object {
        const val BOX_FAILED = 5 // Telephony.BaseMmsColumns.MESSAGE_BOX_FAILED
        private const val ADDR_FROM = 137
        private const val ADDR_TO = 151
        private const val ADDR_CC = 130
        private const val TYPE_SEND_REQ = 128
        private const val TYPE_RETRIEVE_CONF = 132
        private val PART_URI: Uri = Uri.parse("content://mms/part")
        private const val MAX_CARDS_SEARCHED = 300
    }

    data class Row(val id: Long, val threadId: Long, val date: Long, val box: Int, val read: Boolean)

    /** MMS rows, newest first. Dates are converted from seconds to milliseconds. */
    fun rows(selection: String?, args: Array<String>?, limit: Int = Int.MAX_VALUE, ascending: Boolean = false): List<Row> {
        val out = ArrayList<Row>()
        resolver.query(
            Telephony.Mms.CONTENT_URI,
            arrayOf(Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.READ),
            selection, args,
            "${Telephony.Mms.DATE} ${if (ascending) "ASC" else "DESC"}",
        )?.use { c ->
            while (out.size < limit && c.moveToNext()) {
                out += Row(c.getLong(0), c.getLong(1), c.getLong(2) * 1000, c.getInt(3), c.getInt(4) == 1)
            }
        }
        return out
    }

    /** Text and attachments of one MMS. */
    fun content(mmsId: Long): Pair<String, List<Attachment>> {
        val texts = ArrayList<String>()
        val attachments = ArrayList<Attachment>()
        resolver.query(
            PART_URI,
            arrayOf(Telephony.Mms.Part._ID, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.TEXT),
            "${Telephony.Mms.Part.MSG_ID} = ?", arrayOf(mmsId.toString()), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val type = c.getString(1).orEmpty().lowercase()
                val part = Uri.withAppendedPath(PART_URI, c.getLong(0).toString())
                when {
                    // "text/plain; charset=utf-8" counts too, and long text is kept in a file, not the column.
                    type.startsWith("text/plain") -> (c.getString(2) ?: runCatching {
                        resolver.openInputStream(part)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    }.getOrNull())?.let { texts += it }
                    type == "application/smil" -> Unit
                    // RCS business chats can keep a rich card's words in JSON: show them as text.
                    // A part with no words we can read stays an attachment, so nothing goes missing.
                    isRichCardJson(type) -> cardText(part, c.getString(2))?.let { texts += it } ?: run { attachments += Attachment(part, type) }
                    else -> attachments += Attachment(part, type)
                }
            }
        }
        return texts.joinToString("\n") to attachments
    }

    /** A rich card's words, from the part's text column or its file; null if none or too big. */
    private fun cardText(part: Uri, column: String?): String? = runCatching {
        val json = column ?: resolver.openInputStream(part)?.use { input ->
            // Read at most one byte past the cap: a bigger file isn't a card and is never loaded whole.
            val buf = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            while (buf.size() <= MAX_CARD_JSON) {
                val n = input.read(chunk)
                if (n < 0) break
                buf.write(chunk, 0, n)
            }
            if (buf.size() > MAX_CARD_JSON) null else buf.toString("UTF-8")
        }
        json?.let(RichCardText::extract)?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** Who sent an incoming MMS. */
    fun sender(mmsId: Long): String? {
        resolver.query(
            Uri.parse("content://mms/$mmsId/addr"),
            arrayOf(Telephony.Mms.Addr.ADDRESS),
            "${Telephony.Mms.Addr.TYPE} = $ADDR_FROM", null, null,
        )?.use { c -> if (c.moveToFirst()) return c.getString(0) }
        return null
    }

    /** MMS ids whose text contains [text]. */
    fun searchText(text: String): Set<Long> {
        val ids = HashSet<Long>()
        resolver.query(
            PART_URI, arrayOf(Telephony.Mms.Part.MSG_ID),
            "${Telephony.Mms.Part.CONTENT_TYPE} LIKE 'text/plain%' AND ${Telephony.Mms.Part.TEXT} LIKE ? ESCAPE '\\'",
            arrayOf(likePattern(text)), null,
        )?.use { c -> while (c.moveToNext()) ids += c.getLong(0) }
        // Rich cards: their words live in JSON, often in a file, so read the newest few and look.
        resolver.query(
            PART_URI, arrayOf(Telephony.Mms.Part._ID, Telephony.Mms.Part.MSG_ID, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.TEXT),
            "${Telephony.Mms.Part.CONTENT_TYPE} LIKE '%json%'", null, "${Telephony.Mms.Part._ID} DESC",
        )?.use { c ->
            var n = 0
            while (n < MAX_CARDS_SEARCHED && c.moveToNext()) {
                if (!isRichCardJson(c.getString(2).orEmpty())) continue
                n++
                val part = Uri.withAppendedPath(PART_URI, c.getLong(0).toString())
                if (cardText(part, c.getString(3))?.contains(text, ignoreCase = true) == true) ids += c.getLong(1)
            }
        }
        return ids
    }

    /**
     * Save an MMS (incoming, or outgoing before we send it).
     * [participants] are the other people in the conversation (one, or several for a group).
     */
    fun insert(
        box: Int,
        from: String?,
        to: List<String>,
        parts: List<MmsPart>,
        participants: Set<String>,
        dateMillis: Long = System.currentTimeMillis(),
        sentDateSeconds: Long? = null,
        messageId: String? = null,
        transactionId: String? = null,
        subject: String? = null,
        subId: Int? = null,
    ): Uri? {
        val threadId = Telephony.Threads.getOrCreateThreadId(context, participants)
        val incoming = box == Telephony.Mms.MESSAGE_BOX_INBOX
        val values = ContentValues().apply {
            put(Telephony.Mms.THREAD_ID, threadId)
            put(Telephony.Mms.DATE, dateMillis / 1000)
            sentDateSeconds?.let { put(Telephony.Mms.DATE_SENT, it) }
            put(Telephony.Mms.MESSAGE_BOX, box)
            put(Telephony.Mms.READ, if (incoming) 0 else 1)
            put(Telephony.Mms.SEEN, if (incoming) 0 else 1)
            put(Telephony.Mms.MESSAGE_TYPE, if (incoming) TYPE_RETRIEVE_CONF else TYPE_SEND_REQ)
            put(Telephony.Mms.MMS_VERSION, 0x12)
            put(Telephony.Mms.CONTENT_TYPE, "application/vnd.wap.multipart.related")
            messageId?.let { put(Telephony.Mms.MESSAGE_ID, it) }
            transactionId?.let { put(Telephony.Mms.TRANSACTION_ID, it) }
            subject?.let {
                put(Telephony.Mms.SUBJECT, it)
                put(Telephony.Mms.SUBJECT_CHARSET, Charsets.UTF8)
            }
            subId?.let { put(Telephony.Mms.SUBSCRIPTION_ID, it) }
            put(Telephony.Mms.TEXT_ONLY, if (parts.all { it.isText || it.isSmil }) 1 else 0)
        }
        val uri = resolver.insert(Telephony.Mms.CONTENT_URI, values) ?: return null
        val id = uri.lastPathSegment ?: return null

        parts.forEachIndexed { i, p ->
            val pv = ContentValues().apply {
                put(Telephony.Mms.Part.MSG_ID, id)
                put(Telephony.Mms.Part.SEQ, i)
                put(Telephony.Mms.Part.CONTENT_TYPE, p.contentType)
                put(Telephony.Mms.Part.CONTENT_ID, "<${p.contentId ?: "part$i"}>")
                put(Telephony.Mms.Part.CONTENT_LOCATION, p.name ?: "part$i")
                p.name?.let { put(Telephony.Mms.Part.NAME, it) }
                if (p.isText) {
                    put(Telephony.Mms.Part.CHARSET, Charsets.UTF8)
                    put(Telephony.Mms.Part.TEXT, p.text)
                }
            }
            val partUri = resolver.insert(Uri.parse("content://mms/$id/part"), pv)
            if (!p.isText && partUri != null) {
                resolver.openOutputStream(partUri)?.use { it.write(p.data) }
            }
        }

        val addrUri = Uri.parse("content://mms/$id/addr")
        fun addAddr(address: String, type: Int) = resolver.insert(addrUri, ContentValues().apply {
            put(Telephony.Mms.Addr.MSG_ID, id)
            put(Telephony.Mms.Addr.ADDRESS, address)
            put(Telephony.Mms.Addr.TYPE, type)
            put(Telephony.Mms.Addr.CHARSET, Charsets.UTF8)
        })
        addAddr(from ?: "insert-address-token", ADDR_FROM)
        to.forEach { addAddr(it, ADDR_TO) }
        return uri
    }

    fun setBox(uri: Uri, box: Int) {
        resolver.update(uri, ContentValues().apply { put(Telephony.Mms.MESSAGE_BOX, box) }, null, null)
    }

    fun markThreadRead(threadId: Long) {
        resolver.update(
            Telephony.Mms.CONTENT_URI,
            ContentValues().apply { put(Telephony.Mms.READ, 1); put(Telephony.Mms.SEEN, 1) },
            "${Telephony.Mms.THREAD_ID} = ? AND ${Telephony.Mms.READ} = 0",
            arrayOf(threadId.toString()),
        )
    }
}

/** Addresses of everyone in each conversation, from Android's thread table. */
fun threadRecipients(context: Context): Map<Long, List<String>> {
    val resolver = context.contentResolver
    val canonical = HashMap<Long, String>()
    resolver.query(Uri.parse("content://mms-sms/canonical-addresses"), arrayOf("_id", "address"), null, null, null)
        ?.use { c -> while (c.moveToNext()) canonical[c.getLong(0)] = c.getString(1).orEmpty() }
    val out = HashMap<Long, List<String>>()
    resolver.query(
        Uri.parse("content://mms-sms/conversations?simple=true"),
        arrayOf(Telephony.Threads._ID, Telephony.Threads.RECIPIENT_IDS), null, null, null,
    )?.use { c ->
        while (c.moveToNext()) {
            val ids = c.getString(1).orEmpty().split(' ').mapNotNull { it.toLongOrNull() }
            out[c.getLong(0)] = ids.mapNotNull { canonical[it] }
        }
    }
    return out
}
