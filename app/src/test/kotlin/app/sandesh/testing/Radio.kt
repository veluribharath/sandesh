package app.sandesh.testing

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBroadcastPendingResult
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Delivers [intent] to this receiver the way Android does, with [resultCode] as the broadcast's
 * result (what the radio reports for a sent SMS), and waits until the receiver's background work
 * has called finish(). A receiver that returns before going async is done when onReceive returns.
 */
fun BroadcastReceiver.receive(context: Context, intent: Intent, resultCode: Int = Activity.RESULT_OK) {
    val create = ShadowBroadcastPendingResult::class.java.getDeclaredMethod(
        "create", Int::class.javaPrimitiveType, String::class.java, Bundle::class.java, Boolean::class.javaPrimitiveType,
    ).apply { isAccessible = true }
    val pending = create.invoke(null, resultCode, null, null, true) as BroadcastReceiver.PendingResult
    BroadcastReceiver::class.java.getDeclaredMethod("setPendingResult", BroadcastReceiver.PendingResult::class.java)
        .invoke(this, pending)
    onReceive(context, intent)
    val stillOurs = BroadcastReceiver::class.java.getDeclaredMethod("getPendingResult").invoke(this)
    if (stillOurs == null) {
        // goAsync() took it: wait for the background thread to finish.
        Shadow.extract<ShadowBroadcastPendingResult>(pending).future.get(10, TimeUnit.SECONDS)
    }
}

/** Builds the raw 3GPP (GSM) PDUs a phone's radio hands to the SMS app. */
object GsmPdu {
    /**
     * An SMS-DELIVER (an incoming SMS) from [from] (a number such as "+919811111111" or a sender
     * name such as "AX-HDFCBK") with [text] in the GSM 7-bit alphabet (letters, digits, plain
     * punctuation). [concat] = (reference, total parts, this part) marks one part of a long SMS,
     * with an 8-bit concatenation header (IEI 0x00).
     */
    fun deliver(from: String, text: String, concat: Triple<Int, Int, Int>? = null): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x00) // no SMSC
        out.write(0x04 or (if (concat != null) 0x40 else 0)) // SMS-DELIVER, no more messages, UDHI if concatenated
        writeAddress(out, from)
        out.write(0x00) // TP-PID
        out.write(0x00) // TP-DCS: GSM 7-bit
        out.write(TIMESTAMP)
        val header = concat?.let { (ref, total, seq) -> byteArrayOf(0x00, 0x03, ref.toByte(), total.toByte(), seq.toByte()) }
        val (septets, packed) = pack7(text, header)
        out.write(septets)
        out.write(packed)
        return out.toByteArray()
    }

    /** An SMS-STATUS-REPORT (delivery report) with TP-Status [status]: 0 delivered, 0x20.. pending, 0x40.. failed. */
    fun statusReport(to: String, status: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x00)
        out.write(0x06) // SMS-STATUS-REPORT
        out.write(0x01) // TP-MR
        writeAddress(out, to)
        out.write(TIMESTAMP) // service centre time stamp
        out.write(TIMESTAMP) // discharge time
        out.write(status)
        return out.toByteArray()
    }

    /** 1 Dec 2025, 10:30:00, IST (+05:30 = 22 quarter hours), as swapped semi-octets. */
    private val TIMESTAMP = byteArrayOf(0x52, 0x21, 0x10, 0x01, 0x03, 0x00, 0x22)

    private fun writeAddress(out: ByteArrayOutputStream, address: String) {
        val digits = address.filter { it.isDigit() }
        if (digits.length == address.removePrefix("+").length) {
            out.write(digits.length)
            out.write(if (address.startsWith("+")) 0x91 else 0x81)
            val padded = if (digits.length % 2 == 1) digits + "F" else digits
            for (i in padded.indices step 2) {
                out.write((padded[i + 1].digitToInt(16) shl 4) or padded[i].digitToInt(16))
            }
        } else {
            val (septets, packed) = pack7(address, null)
            out.write((septets * 7 + 3) / 4) // length in semi-octets
            out.write(0xD0) // alphanumeric
            out.write(packed)
        }
    }

    /** Packs [text] as GSM 7-bit after an optional user-data header. Returns (length in septets, bytes). */
    private fun pack7(text: String, header: ByteArray?): Pair<Int, ByteArray> {
        val bits = ArrayList<Boolean>()
        fun put(value: Int, n: Int) = repeat(n) { bits += (value shr it) and 1 == 1 }
        if (header != null) {
            put(header.size, 8) // UDHL: the header's length, not counting this byte
            header.forEach { put(it.toInt() and 0xFF, 8) }
            while (bits.size % 7 != 0) bits += false // fill bits up to a septet boundary
        }
        text.forEach { c ->
            require(c.code in 0x20..0x7E && c !in "@\$_`[]{}\\^~|") { "keep test text in the plain GSM alphabet: '$c'" }
            put(c.code, 7)
        }
        val septets = bits.size / 7
        val bytes = ByteArray((bits.size + 7) / 8)
        bits.forEachIndexed { i, b -> if (b) bytes[i / 8] = (bytes[i / 8].toInt() or (1 shl (i % 8))).toByte() }
        return septets to bytes
    }
}

/** An SMS_DELIVER intent carrying [pdus], as Android sends it to the default SMS app. */
fun smsDeliverIntent(vararg pdus: ByteArray, subId: Int? = null): Intent =
    Intent(android.provider.Telephony.Sms.Intents.SMS_DELIVER_ACTION)
        .putExtra("pdus", pdus.map { it as Any }.toTypedArray())
        .putExtra("format", "3gpp")
        .apply { subId?.let { putExtra("android.telephony.extra.SUBSCRIPTION_INDEX", it) } }

/** Builds the binary MMS messages (PDUs) the carrier exchanges with the phone. */
object MmsPdus {
    private fun from(w: app.sandesh.core.mms.WspWriter, address: String) {
        val f = app.sandesh.core.mms.WspWriter().u8(0x80).text("$address/TYPE=PLMN").toByteArray()
        w.shortInt(0x09).valueLength(f.size).bytes(f)
    }

    /** The small "an MMS is waiting at [location]" push (m-notification-ind). */
    fun notificationInd(from: String?, location: String?): ByteArray {
        val w = app.sandesh.core.mms.WspWriter()
        w.shortInt(0x0C).u8(app.sandesh.core.mms.MessageType.NOTIFICATION_IND)
        w.shortInt(0x18).text("T-notify")
        w.shortInt(0x0D).shortInt(0x12)
        from?.let { from(w, it) }
        w.shortInt(0x0E).longInt(48213)
        location?.let { w.shortInt(0x03).text(it) }
        return w.toByteArray()
    }

    /** A downloaded MMS (m-retrieve-conf) from [from] to [to] (and [cc]) with [parts]. */
    fun retrieveConf(
        from: String?, to: List<String>, parts: List<app.sandesh.core.mms.MmsPart>,
        cc: List<String> = emptyList(), subject: String? = null, dateSeconds: Long = 1_764_565_200,
    ): ByteArray {
        val w = app.sandesh.core.mms.WspWriter()
        w.shortInt(0x0C).u8(app.sandesh.core.mms.MessageType.RETRIEVE_CONF)
        w.shortInt(0x18).text("T-retrieve")
        w.shortInt(0x0D).shortInt(0x12)
        w.shortInt(0x0B).text("msg-123")
        w.shortInt(0x05).longInt(dateSeconds)
        from?.let { from(w, it) }
        to.forEach { w.shortInt(0x17).utf8String("$it/TYPE=PLMN") }
        cc.forEach { w.shortInt(0x02).utf8String("$it/TYPE=PLMN") }
        subject?.let { w.shortInt(0x16).utf8String(it) }
        w.shortInt(0x04).shortInt(app.sandesh.core.mms.ContentTypes.MULTIPART_MIXED)
        w.uintvar(parts.size.toLong())
        parts.forEach { p ->
            val headers = app.sandesh.core.mms.WspWriter()
            app.sandesh.core.mms.ContentTypes.write(headers, p.contentType, p.charset, p.name)
            val hb = headers.toByteArray()
            w.uintvar(hb.size.toLong()).uintvar(p.data.size.toLong()).bytes(hb).bytes(p.data)
        }
        return w.toByteArray()
    }

    /** The carrier's answer to an MMS we sent (m-send-conf); 0x80 means accepted. */
    fun sendConf(responseStatus: Int): ByteArray =
        app.sandesh.core.mms.WspWriter()
            .shortInt(0x0C).u8(app.sandesh.core.mms.MessageType.SEND_CONF)
            .shortInt(0x18).text("T-send")
            .shortInt(0x0D).shortInt(0x12)
            .shortInt(0x12).u8(responseStatus)
            .toByteArray()
}
