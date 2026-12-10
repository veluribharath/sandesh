package app.sandesh.perf

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Telephony
import android.util.Log
import app.sandesh.data.MessageStore

/**
 * Debug-only benchmark hooks for the emulator job in CI (see .github/workflows/perf.yml):
 *  - SEED fills the SMS database with a realistic mix (people, banks, OTPs, deals). Needs Sandesh
 *    to be the default SMS app.
 *  - BENCH times reading the inbox the old way (v0.9.1) and the new way, in the same process on
 *    the same data, and logs the medians under the tag SandeshPerf.
 */
class PerfReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Seeding takes minutes, past the broadcast time limit, so the work runs on its own thread
        // while the app is open on screen (the script starts it first) and the receiver returns at once.
        val app = context.applicationContext
        Thread {
            try {
                when (intent.action) {
                    "app.sandesh.perf.SEED" -> seed(app, intent.getIntExtra("messages", 5000))
                    "app.sandesh.perf.BENCH" -> bench(app, intent.getIntExtra("runs", 7))
                }
            } catch (e: Exception) {
                Log.e(TAG, "perf hook failed", e)
            }
        }.start()
    }

    private fun seed(context: Context, count: Int) {
        val start = SystemClock.elapsedRealtime()
        val now = System.currentTimeMillis()
        val people = List(120) { "+9198${(10_000_000 + it * 7919).toString().padStart(8, '0')}" }
        val banks = listOf("AX-HDFCBK-S", "VM-ICICIB-S", "JD-AXISBK-S", "BZ-SBIINB-S", "AD-KOTAKB-S")
        val otps = listOf("VK-AMAZON-S", "AD-PAYTMB-S", "JM-SWIGGY-S", "VM-FLPKRT-S", "BP-GOOGLE-S")
        val deals = List(60) { "VK-SHOP${it.toString().padStart(2, '0')}-P" }
        val values = ArrayList<ContentValues>(count)
        for (i in 0 until count) {
            val (address, body) = when (i % 10) {
                0, 1, 2 -> people[i % people.size] to "Hi, are we still meeting at ${i % 12 + 1} today? Message number $i, call me when you are free."
                3, 4 -> banks[i % banks.size] to "Rs.${(i * 37) % 9000 + 100}.00 debited from A/c XX${1000 + i % 9} to VPA shop$i@icici on 04-12-26. Avl Bal Rs ${(i * 911) % 90000}.55. Not you? Call 18002586161"
                5, 6 -> otps[i % otps.size] to "${100000 + (i * 7) % 899999} is your OTP for login. Valid for 10 mins. Do not share it with anyone."
                else -> deals[i % deals.size] to "Flat ${10 + i % 60}% off on winter wear! Shop now at shop.example/sale before stocks run out. T&C apply. Message $i"
            }
            values += ContentValues().apply {
                put(Telephony.Sms.ADDRESS, address)
                put(Telephony.Sms.BODY, body)
                put(Telephony.Sms.DATE, now - (count - i) * 600_000L)
                put(Telephony.Sms.READ, if (i > count - 40) 0 else 1)
                put(Telephony.Sms.SEEN, 1)
                put(Telephony.Sms.TYPE, if (i % 13 == 0 && i % 10 < 3) Telephony.Sms.MESSAGE_TYPE_SENT else Telephony.Sms.MESSAGE_TYPE_INBOX)
            }
        }
        values.chunked(500).forEachIndexed { i, chunk ->
            context.contentResolver.bulkInsert(Telephony.Sms.CONTENT_URI, chunk.toTypedArray())
            Log.i(TAG, "seeding: ${(i + 1) * 500} of $count after ${SystemClock.elapsedRealtime() - start} ms")
        }
        Log.i(TAG, "seeded $count messages in ${SystemClock.elapsedRealtime() - start} ms")
    }

    private fun bench(context: Context, runs: Int) {
        val store = MessageStore(context)
        // Warm up both paths once (class loading, provider process, contact cache).
        LegacyInbox.conversations(context); store.conversations()
        val old = LongArray(runs); val new = LongArray(runs)
        var chats = 0
        repeat(runs) { i ->
            var t = SystemClock.elapsedRealtimeNanos()
            LegacyInbox.conversations(context)
            old[i] = (SystemClock.elapsedRealtimeNanos() - t) / 1_000_000
            t = SystemClock.elapsedRealtimeNanos()
            chats = store.conversations().size
            new[i] = (SystemClock.elapsedRealtimeNanos() - t) / 1_000_000
        }
        old.sort(); new.sort()
        Log.i(TAG, "BENCH inbox read, $chats chats, median of $runs: old ${old[runs / 2]} ms, new ${new[runs / 2]} ms")
    }

    private companion object { const val TAG = "SandeshPerf" }
}
