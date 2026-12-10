package app.sandesh.core.mms

import java.io.ByteArrayOutputStream

/**
 * MMS messages travel as binary "PDUs" in the WAP/WSP encoding (OMA-MMS-ENC 1.3).
 * These helpers read and write its building blocks: short and long integers,
 * variable-length integers (uintvar), and zero-terminated strings.
 */
class WspReader(private val data: ByteArray, var pos: Int = 0, private val end: Int = data.size) {
    val hasMore get() = pos < end
    val remaining get() = end - pos

    // Every read checks the bounds: a PDU comes from the network and can be cut short or malformed.
    fun peek(): Int { require(pos < end) { "PDU truncated" }; return data[pos].toInt() and 0xFF }
    fun u8(): Int { require(pos < end) { "PDU truncated" }; return data[pos++].toInt() and 0xFF }

    /** Returns a bounded sub-reader over the next [n] bytes and advances this reader past them. */
    fun slice(n: Int): WspReader {
        require(n >= 0 && n <= end - pos) { "PDU truncated" }
        val start = pos
        pos += n
        return WspReader(data, start, start + n)
    }

    /** Moves past [n] bytes, failing if that runs off the end. */
    fun skip(n: Int) {
        require(n >= 0 && n <= end - pos) { "PDU truncated" }
        pos += n
    }

    /** A uintvar used as a length or count: must fit in what's left of the PDU. */
    fun length(): Int {
        val v = uintvar()
        require(v <= remaining) { "length $v past end of PDU" }
        return v.toInt()
    }

    fun bytes(n: Int): ByteArray {
        require(n >= 0 && n <= end - pos) { "PDU truncated" }
        return data.copyOfRange(pos, pos + n).also { pos += n }
    }

    fun uintvar(): Long {
        var value = 0L
        repeat(5) {
            val b = u8()
            value = (value shl 7) or (b and 0x7F).toLong()
            if (b and 0x80 == 0) return value
        }
        error("uintvar too long")
    }

    /** Short-integer: one byte with the high bit set. */
    fun shortInt(): Int = u8() and 0x7F

    /** Long-integer: a length byte (0–30) then that many big-endian bytes. */
    fun longInt(): Long {
        val len = u8()
        require(len in 1..8) { "bad long-integer length $len" }
        var v = 0L
        repeat(len) { v = (v shl 8) or u8().toLong() }
        return v
    }

    /** Integer-value: either a short-integer or a long-integer. */
    fun integer(): Long = if (peek() >= 0x80) shortInt().toLong() else longInt()

    /** Value-length: 0–30 directly, or 31 followed by a uintvar. */
    fun valueLength(): Int {
        val b = u8()
        return when {
            b <= 30 -> b
            b == 31 -> length()
            else -> error("bad value-length $b")
        }.also { require(it <= remaining) { "value-length $it past end of PDU" } }
    }

    /** Text-string: optional 0x7F quote, characters, then 0x00. */
    fun text(charset: Int = Charsets.UTF8): String {
        if (hasMore && peek() == 0x7F) pos++
        val start = pos
        // UTF-16 text has a zero byte in every ASCII character ("A" is 00 41), so it ends
        // at a zero *pair* on a character boundary instead of at the first zero byte.
        val wide = charset == Charsets.UCS2 || charset == Charsets.UTF16
        if (wide) {
            while (pos + 1 < end && !(data[pos] == 0.toByte() && data[pos + 1] == 0.toByte())) pos += 2
            if (pos + 1 >= end) pos = end
        } else {
            while (pos < end && data[pos] != 0.toByte()) pos++
        }
        val s = Charsets.decode(data.copyOfRange(start, pos), charset)
        if (pos < end) pos += if (wide) 2 else 1 // skip terminator
        return s
    }

    /** Encoded-string-value: plain text, or a length + charset + text. */
    fun encodedString(): String {
        val b = peek()
        if (b > 31) return text()
        val len = valueLength()
        if (len == 0) return ""
        val sub = slice(len)
        val charset = sub.integer().toInt()
        return if (sub.hasMore) sub.text(charset) else ""
    }

    /** Skip any header value, whatever its type (the WSP encoding makes this possible). */
    fun skipValue() {
        val b = peek()
        when {
            b <= 30 -> { pos++; skip(b) }
            b == 31 -> { pos++; skip(length()) }
            b < 128 -> text()
            else -> pos++
        }
    }
}

class WspWriter {
    private val out = ByteArrayOutputStream()

    fun u8(b: Int) = apply { out.write(b and 0xFF) }
    fun bytes(b: ByteArray) = apply { out.write(b) }
    fun shortInt(v: Int) = u8(v or 0x80)

    fun uintvar(value: Long) = apply {
        var v = value
        val tmp = ArrayList<Int>()
        tmp += (v and 0x7F).toInt()
        v = v shr 7
        while (v > 0) {
            tmp += ((v and 0x7F) or 0x80).toInt()
            v = v shr 7
        }
        tmp.asReversed().forEach { u8(it) }
    }

    fun longInt(value: Long) = apply {
        val bs = ArrayList<Int>()
        var v = value
        do { bs += (v and 0xFF).toInt(); v = v shr 8 } while (v > 0)
        u8(bs.size)
        bs.asReversed().forEach { u8(it) }
    }

    fun valueLength(len: Int) = apply { if (len <= 30) u8(len) else { u8(31); uintvar(len.toLong()) } }

    fun text(s: String) = apply {
        val b = s.toByteArray(Charsets.UTF_8)
        if (b.isNotEmpty() && (b[0].toInt() and 0xFF) >= 0x80) u8(0x7F)
        bytes(b); u8(0)
    }

    /** Encoded-string-value with an explicit UTF-8 charset. */
    fun utf8String(s: String) = apply {
        val inner = WspWriter().shortInt(Charsets.UTF8).text(s).toByteArray()
        valueLength(inner.size); bytes(inner)
    }

    fun toByteArray(): ByteArray = out.toByteArray()
    val size get() = out.size()
}

/** IANA MIBenum charset numbers used in MMS. */
object Charsets {
    const val US_ASCII = 3
    const val ISO_8859_1 = 4
    const val UTF8 = 106
    const val UCS2 = 1000
    const val UTF16 = 1015

    val UTF_8: java.nio.charset.Charset = kotlin.text.Charsets.UTF_8

    fun decode(bytes: ByteArray, mib: Int): String = when (mib) {
        US_ASCII -> String(bytes, kotlin.text.Charsets.US_ASCII)
        ISO_8859_1 -> String(bytes, kotlin.text.Charsets.ISO_8859_1)
        UCS2 -> String(bytes, kotlin.text.Charsets.UTF_16BE)
        UTF16 -> String(bytes, kotlin.text.Charsets.UTF_16)
        else -> String(bytes, kotlin.text.Charsets.UTF_8)
    }
}
