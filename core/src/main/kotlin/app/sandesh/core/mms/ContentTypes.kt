package app.sandesh.core.mms

/** Reading and writing WSP Content-Type values (media type + parameters). */
object ContentTypes {
    const val MULTIPART_MIXED = 0x23
    const val MULTIPART_RELATED = 0x33

    data class Value(val mediaType: String, val charset: Int? = null, val name: String? = null)

    /** WSP well-known media types (the ones that matter for MMS). */
    private val wellKnown = mapOf(
        0x00 to "*/*", 0x01 to "text/*", 0x02 to "text/html", 0x03 to "text/plain",
        0x06 to "text/x-vCalendar", 0x07 to "text/x-vCard", 0x08 to "text/vnd.wap.wml",
        0x1C to "image/*", 0x1D to "image/gif", 0x1E to "image/jpeg", 0x1F to "image/tiff",
        0x20 to "image/png", 0x21 to "image/vnd.wap.wbmp",
        0x22 to "application/vnd.wap.multipart.*", 0x23 to "application/vnd.wap.multipart.mixed",
        0x26 to "application/vnd.wap.multipart.alternative", 0x33 to "application/vnd.wap.multipart.related",
    )
    private val byName = wellKnown.entries.associate { (k, v) -> v to k }

    fun read(r: WspReader): Value {
        val b = r.peek()
        if (b >= 0x80) return Value(media(r.shortInt()))
        if (b > 31) return Value(r.text())

        // General form: length, media type, then parameters, strictly bounded by [len].
        val len = r.valueLength()
        require(len > 0) { "empty Content-Type value" }
        val sub = r.slice(len)
        val media = if (sub.peek() >= 0x80) media(sub.shortInt()) else sub.text()
        var charset: Int? = null
        var name: String? = null
        while (sub.hasMore) {
            val key = sub.peek()
            if (key < 0x80) { sub.text(); if (sub.hasMore) sub.skipValue(); continue }
            sub.pos++
            if (!sub.hasMore) break
            when (key and 0x7F) {
                0x01 -> charset = if (sub.peek() == 0x80) { sub.pos++; null } else sub.integer().toInt() // Charset (0x80 = any)
                0x05, 0x17 -> name = sub.text()      // Name
                0x06, 0x18 -> name = name ?: sub.text() // Filename
                else -> sub.skipValue()
            }
        }
        return Value(media.lowercase(), charset, name)
    }

    fun write(w: WspWriter, mediaType: String, charset: Int? = null, name: String? = null) {
        val code = byName[mediaType]
        if (charset == null && name == null) {
            if (code != null) w.shortInt(code) else w.text(mediaType)
            return
        }
        val inner = WspWriter()
        if (code != null) inner.shortInt(code) else inner.text(mediaType)
        charset?.let {
            inner.shortInt(0x01)
            if (it < 0x80) inner.shortInt(it) else inner.longInt(it.toLong())
        }
        name?.let { inner.shortInt(0x05).text(it) }
        val bytes = inner.toByteArray()
        w.valueLength(bytes.size).bytes(bytes)
    }

    private fun media(code: Int) = wellKnown[code] ?: "application/octet-stream"
}
