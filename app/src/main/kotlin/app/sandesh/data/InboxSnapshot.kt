package app.sandesh.data

import android.content.Context
import android.util.AtomicFile
import app.sandesh.core.Category
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * The inbox as it was last shown, kept in Sandesh's private storage (never backed up, never
 * leaves the phone). Opening the app draws this straight away, then swaps in the fresh list
 * a moment later, so the inbox is never blank while the SMS database is read.
 */
class InboxSnapshot(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "inbox.snapshot"))

    fun read(): List<Conversation>? = runCatching {
        if (!file.baseFile.exists() || file.baseFile.length() > MAX_BYTES) return null
        DataInputStream(file.openRead().buffered()).use { input ->
            if (input.readInt() != VERSION) return null
            List(input.readInt()) {
                val threadId = input.readLong()
                val address = input.readUTF()
                val snippet = input.readUTF()
                val date = input.readLong()
                val unread = input.readInt()
                val category = Category.entries.getOrNull(input.readByte().toInt()) ?: Category.PERSONAL
                val overridden = input.readBoolean()
                val spamReason = if (input.readBoolean()) input.readUTF() else null
                val name = if (input.readBoolean()) input.readUTF() else null
                Conversation(threadId, address, snippet, date, unread, category, overridden, spamReason, name)
            }
        }
    }.getOrNull()

    fun write(list: List<Conversation>) {
        runCatching {
            val out = file.startWrite()
            try {
                val data = DataOutputStream(out.buffered())
                data.writeInt(VERSION)
                data.writeInt(list.size)
                list.forEach { c ->
                    data.writeLong(c.threadId)
                    data.writeUTF(c.address.take(MAX_TEXT))
                    data.writeUTF(c.snippet.take(MAX_TEXT))
                    data.writeLong(c.date)
                    data.writeInt(c.unread)
                    data.writeByte(c.category.ordinal)
                    data.writeBoolean(c.overridden)
                    data.writeBoolean(c.spamReason != null); c.spamReason?.let { data.writeUTF(it.take(MAX_TEXT)) }
                    data.writeBoolean(c.name != null); c.name?.let { data.writeUTF(it.take(MAX_TEXT)) }
                }
                data.flush()
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
            }
        }
    }

    fun clear() = runCatching { file.delete() }

    private companion object {
        const val VERSION = 1
        const val MAX_BYTES = 4L * 1024 * 1024
        /** A row shows two lines of snippet at most; writeUTF also caps a string at 64 KB. */
        const val MAX_TEXT = 1000
    }
}
