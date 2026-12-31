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
import java.io.File

/** A photo, video, audio clip or other file inside an MMS. */
data class Attachment(val uri: Uri, val contentType: String) {
    val isImage get() = contentType.startsWith("image/")
}

/** A part to restore into MMS storage without loading binary files into heap memory. */
data class StreamingMmsPart(
    val contentType: String,
    val text: String? = null,
    val file: File? = null,
    val name: String? = null,
    val contentId: String? = null,
) {
    val isText get() = contentType.lowercase().startsWith("text/plain")
    val isSmil get() = contentType.equals("application/smil", ignoreCase = true)
}

/**
 * MMS live in the same shared database as SMS, but split over three tables:
 * the message itself, its parts (text, photo...) and its addresses.
 */
class MmsStore(private val context: Context) {
    private val resolver get() = context.contentResolver

    companion object {
        const val BOX_FAILED = 5 // Telephony.BaseMmsColumns.MESSAGE_BOX_FAILED
        private const val BOX_DRAFTS = 3
        private const val ADDR_FROM = 137
        private const val ADDR_TO = 151
        private const val ADDR_CC = 130
        private const val TYPE_SEND_REQ = 128
        private const val TYPE_RETRIEVE_CONF = 132
        private const val CHUNK_SIZE = 400
        private val PART_URI: Uri = Uri.parse("content://mms/part")
        private const val MAX_CARDS_SEARCHED = 300
        private val VALID_MMS_FILTER =
            "${Telephony.Mms.MESSAGE_BOX} != $BOX_DRAFTS AND " +
                "(${Telephony.Mms.MESSAGE_TYPE} IS NULL OR ${Telephony.Mms.MESSAGE_TYPE} IN ($TYPE_SEND_REQ, $TYPE_RETRIEVE_CONF))"
    }

    data class Row(val id: Long, val threadId: Long, val date: Long, val box: Int, val read: Boolean)

    /** MMS rows, newest first. Filters out drafts and protocol notification rows. Dates are in ms. */
    fun rows(selection: String?, args: Array<String>?, limit: Int = Int.MAX_VALUE, ascending: Boolean = false): List<Row> {
        val out = ArrayList<Row>()
        val combinedSelection = if (selection.isNullOrBlank()) VALID_MMS_FILTER else "($selection) AND ($VALID_MMS_FILTER)"
        resolver.query(
            Telephony.Mms.CONTENT_URI,
            arrayOf(Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.READ),
            combinedSelection, args,
            "${Telephony.Mms.DATE} ${if (ascending) "ASC" else "DESC"}",
        )?.use { c ->
            while (out.size < limit && c.moveToNext()) {
                out += Row(c.getLong(0), c.getLong(1), c.getLong(2) * 1000, c.getInt(3), c.getInt(4) == 1)
            }
        }
        return out
    }

    /** Chunked lookup for a collection of MMS ids, avoiding SQLite IN-clause size limits. */
    fun rowsByIds(ids: Collection<Long>, limit: Int = Int.MAX_VALUE): List<Row> {
        if (ids.isEmpty()) return emptyList()
        val out = ArrayList<Row>()
        for (chunk in ids.distinct().chunked(CHUNK_SIZE)) {
            if (out.size >= limit) break
            out += rows("${Telephony.Mms._ID} IN (${chunk.joinToString(",")})", null, limit = limit - out.size)
        }
        return out
    }

    /** Text and attachments of one MMS. */
    fun content(mmsId: Long): Pair<String, List<Attachment>> =
        contentsFor(listOf(mmsId))[mmsId] ?: ("" to emptyList())

    /** Batched text and attachments lookup for many MMS ids (avoids N+1 queries). */
    fun contentsFor(mmsIds: Collection<Long>): Map<Long, Pair<String, List<Attachment>>> {
        if (mmsIds.isEmpty()) return emptyMap()
        val texts = HashMap<Long, MutableList<String>>()
        val attachments = HashMap<Long, MutableList<Attachment>>()
        for (chunk in mmsIds.distinct().chunked(CHUNK_SIZE)) {
            resolver.query(
                PART_URI,
                arrayOf(Telephony.Mms.Part._ID, Telephony.Mms.Part.MSG_ID, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.TEXT),
                "${Telephony.Mms.Part.MSG_ID} IN (${chunk.joinToString(",")})", null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val partId = c.getLong(0)
                    val msgId = c.getLong(1)
                    val type = c.getString(2).orEmpty().lowercase()
                    val part = Uri.withAppendedPath(PART_URI, partId.toString())
                    when {
                        type.startsWith("text/plain") -> (c.getString(3) ?: runCatching {
                            resolver.openInputStream(part)?.use { it.readBytes().toString(Charsets.UTF_8) }
                        }.getOrNull())?.let { texts.getOrPut(msgId) { ArrayList() } += it }
                        type == "application/smil" -> Unit
                        // RCS business chats can keep a rich card's words in JSON: show them as text.
                        // A part with no words we can read stays an attachment, so nothing goes missing.
                        isRichCardJson(type) -> cardText(part, c.getString(3))?.let { texts.getOrPut(msgId) { ArrayList() } += it }
                            ?: run { attachments.getOrPut(msgId) { ArrayList() } += Attachment(part, type) }
                        else -> attachments.getOrPut(msgId) { ArrayList() } += Attachment(part, type)
                    }
                }
            }
        }
        return mmsIds.associateWith { id ->
            texts[id].orEmpty().joinToString("\n") to attachments[id].orEmpty()
        }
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

    /** Removes a failed MMS that is being sent again; false if it's gone or no longer failed. See [MessageStore.deleteFailed]. */
    fun deleteFailed(mmsId: Long): Boolean = resolver.delete(
        Telephony.Mms.CONTENT_URI,
        "${Telephony.Mms._ID} = ? AND ${Telephony.Mms.MESSAGE_BOX} = ?",
        arrayOf(mmsId.toString(), BOX_FAILED.toString()),
    ) > 0

    fun isFailed(mmsId: Long): Boolean = runCatching {
        resolver.query(
            Telephony.Mms.CONTENT_URI, arrayOf(Telephony.Mms._ID),
            "${Telephony.Mms._ID} = ? AND ${Telephony.Mms.MESSAGE_BOX} = ?", arrayOf(mmsId.toString(), BOX_FAILED.toString()), null,
        )?.use { it.count > 0 }
    }.getOrNull() ?: false

    /** Who sent an incoming MMS. */
    fun sender(mmsId: Long): String? {
        return runCatching {
            resolver.query(
                Uri.parse("content://mms/$mmsId/addr"),
                arrayOf(Telephony.Mms.Addr.ADDRESS),
                "${Telephony.Mms.Addr.TYPE} = $ADDR_FROM", null, null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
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
     * Rolls back the parent row if writing any part or address fails.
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
        val uri = insertHeader(
            box = box,
            participants = participants,
            dateMillis = dateMillis,
            sentDateSeconds = sentDateSeconds,
            messageId = messageId,
            transactionId = transactionId,
            subject = subject,
            subId = subId,
            textOnly = parts.all { it.isText || it.isSmil },
        ) ?: return null
        val id = uri.lastPathSegment ?: return null
        try {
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
                        ?: throw java.io.IOException("Could not open MMS part output stream")
                }
            }
            insertAddresses(id, from, to)
            return uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    /**
     * Save an MMS by streaming binary attachment files straight from disk (no heap ByteArray copy).
     * Used by [RecentlyDeleted] when restoring large photo/video MMS.
     */
    fun insertStreaming(
        box: Int,
        from: String?,
        to: List<String>,
        parts: List<StreamingMmsPart>,
        participants: Set<String>,
        dateMillis: Long,
        sentDateSeconds: Long? = null,
        subject: String? = null,
        subId: Int? = null,
    ): Uri? {
        val uri = insertHeader(
            box = box,
            participants = participants,
            dateMillis = dateMillis,
            sentDateSeconds = sentDateSeconds,
            messageId = null,
            transactionId = null,
            subject = subject,
            subId = subId,
            textOnly = parts.all { it.isText || it.isSmil },
        ) ?: return null
        val id = uri.lastPathSegment ?: return null
        try {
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
                        put(Telephony.Mms.Part.TEXT, p.text.orEmpty())
                    }
                }
                val partUri = resolver.insert(Uri.parse("content://mms/$id/part"), pv)
                if (!p.isText && partUri != null) {
                    val file = p.file ?: throw java.io.IOException("Missing file for MMS part $i")
                    file.inputStream().use { input ->
                        resolver.openOutputStream(partUri)?.use { output -> input.copyTo(output) }
                            ?: throw java.io.IOException("Could not open MMS part output stream")
                    }
                }
            }
            insertAddresses(id, from, to)
            return uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    private fun insertHeader(
        box: Int,
        participants: Set<String>,
        dateMillis: Long,
        sentDateSeconds: Long?,
        messageId: String?,
        transactionId: String?,
        subject: String?,
        subId: Int?,
        textOnly: Boolean,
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
            put(Telephony.Mms.TEXT_ONLY, if (textOnly) 1 else 0)
        }
        return resolver.insert(Telephony.Mms.CONTENT_URI, values)
    }

    private fun insertAddresses(id: String, from: String?, to: List<String>) {
        val addrUri = Uri.parse("content://mms/$id/addr")
        fun addAddr(address: String, type: Int) = resolver.insert(addrUri, ContentValues().apply {
            put(Telephony.Mms.Addr.MSG_ID, id)
            put(Telephony.Mms.Addr.ADDRESS, address)
            put(Telephony.Mms.Addr.TYPE, type)
            put(Telephony.Mms.Addr.CHARSET, Charsets.UTF8)
        })
        addAddr(from ?: "insert-address-token", ADDR_FROM)
        to.forEach { addAddr(it, ADDR_TO) }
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
fun threadRecipients(context: Context): Map<Long, List<String>> = runCatching {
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
    out
}.getOrDefault(emptyMap())

/** Addresses of one conversation, without dumping every thread in the database. */
fun recipientsForThread(context: Context, threadId: Long): List<String> = runCatching {
    val resolver = context.contentResolver
    val recipientIds = resolver.query(
        Uri.parse("content://mms-sms/conversations?simple=true"),
        arrayOf(Telephony.Threads.RECIPIENT_IDS),
        "${Telephony.Threads._ID} = ?",
        arrayOf(threadId.toString()),
        null,
    )?.use { c -> if (c.moveToFirst()) c.getString(0).orEmpty().split(' ').mapNotNull { it.toLongOrNull() } else emptyList() }
        .orEmpty()
    if (recipientIds.isEmpty()) return emptyList()
    val canonical = HashMap<Long, String>()
    resolver.query(
        Uri.parse("content://mms-sms/canonical-addresses"),
        arrayOf("_id", "address"),
        "_id IN (${recipientIds.joinToString(",")})",
        null,
        null,
    )?.use { c -> while (c.moveToNext()) canonical[c.getLong(0)] = c.getString(1).orEmpty() }
    recipientIds.mapNotNull { canonical[it] }
}.getOrDefault(emptyList())
