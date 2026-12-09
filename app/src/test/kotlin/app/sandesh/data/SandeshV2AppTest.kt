package app.sandesh.data

import android.content.ContentValues
import android.provider.Telephony
import app.sandesh.core.Category
import app.sandesh.security.BalanceLock
import app.sandesh.settings.Feature
import app.sandesh.settings.Prefs
import app.sandesh.sms.MmsFiles
import app.sandesh.ui.inr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SandeshV2AppTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private lateinit var sms: FakeSmsProvider

    @Before fun setUp() {
        SandeshIndex.resetForTests()
        sms = Robolectric.setupContentProvider(FakeSmsProvider::class.java, "sms")
    }

    private fun insertSms(threadId: Long, address: String, body: String, date: Long, read: Int = 0) {
        context.contentResolver.insert(Telephony.Sms.CONTENT_URI, ContentValues().apply {
            put(Telephony.Sms.THREAD_ID, threadId)
            put(Telephony.Sms.ADDRESS, address)
            put(Telephony.Sms.BODY, body)
            put(Telephony.Sms.DATE, date)
            put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
            put(Telephony.Sms.READ, read)
        })
    }

    @Test fun sandeshIndexBuildsIncrementallySearchesFtsAndReclassifies() {
        val store = MessageStore(context)
        insertSms(1L, "AD-HDFCBK-S", "Rs.499.00 debited from A/c XX1234 to VPA swiggy@icici. Never share OTP/PIN.", 1_700_000_000_000L)
        insertSms(2L, "+919811111111", "Reached home safely, dinner at 8", 1_700_000_100_000L)

        val initial = store.conversations()
        assertEquals(2, initial.size)
        assertEquals(Category.PERSONAL, initial[0].category)
        assertEquals(Category.TRANSACTIONS, initial[1].category)

        // Incremental append: add a 3rd SMS without deleting anything.
        insertSms(3L, "AX-AMAZON-T", "Your OTP for Amazon: 482913", 1_700_000_200_000L)
        val afterAppend = store.conversations()
        assertEquals(3, afterAppend.size)
        assertEquals(Category.OTP, afterAppend[0].category)

        // FTS4 word search + symbol fallback search.
        val ftsHits = store.searchMessages("swiggy")
        assertEquals(1, ftsHits.size)
        assertEquals(1L, ftsHits[0].threadId)

        val symbolHits = store.searchMessages("swiggy@icici")
        assertEquals(1, symbolHits.size)
        assertEquals(1L, symbolHits[0].threadId)

        // Indexed transactions query finds the HDFC debit directly.
        val txs = store.transactions(1_699_000_000_000L, 1_701_000_000_000L)
        assertEquals(1, txs.size)
        assertEquals(499.0, txs[0].tx.amount, 0.01)

        // Reclassify purely inside SQLite after moving a sender.
        SavedOverrides.move(context, listOf("AD-HDFCBK-S" to Category.TRANSACTIONS), Category.PROMOTIONS)
        SandeshIndex.get(context).reclassify()
        val reclassified = SandeshIndex.get(context).conversations().first { it.threadId == 1L }
        assertEquals(Category.PROMOTIONS, reclassified.category)
        assertTrue(reclassified.overridden)

        // Mark read updates local unread count immediately.
        store.markThreadRead(2L)
        val readThread = SandeshIndex.get(context).conversations().first { it.threadId == 2L }
        assertEquals(0, readThread.unread)
    }

    @Test fun mmsFilesSafeFileBlocksPathTraversal() {
        val good = MmsFiles.safeFile(context, "dl-1234.pdu")
        assertNotNull(good)
        assertEquals("mms", good!!.parentFile?.name)

        // Path traversal attempts collapse to filename or get rejected cleanly.
        assertNull(MmsFiles.safeFile(context, ".."))
        assertNull(MmsFiles.safeFile(context, "."))
        assertNull(MmsFiles.safeFile(context, ""))
        val stripped = MmsFiles.safeFile(context, "../../etc/passwd")
        assertNotNull(stripped)
        assertEquals("mms", stripped!!.parentFile?.name)
        assertEquals("passwd", stripped.name)
    }

    @Test fun spamFilterNormalizesDltHeadersAcrossCarrierPrefixes() {
        Prefs.get(context).setFeature(Feature.SPAM, true)
        val filter = SpamFilter.get(context)
        filter.report(listOf("AX-SCAMMR-P"))
        assertNotNull(filter.verdict("VM-SCAMMR-S", "Hello there"))
        filter.markNotSpam(listOf("JD-SCAMMR-T"))
        assertNull(filter.verdict("AX-SCAMMR-P", "You won a lottery prize! Click http://bad.xyz"))
    }

    @Test fun balanceLockIsUnlockedRespectsTimeout() {
        BalanceLock.unlock(now = 10_000L)
        assertTrue(BalanceLock.isUnlocked(now = 10_000L + 60_000L))
        assertFalse(BalanceLock.isUnlocked(now = 10_000L + BalanceLock.TIMEOUT_MS + 1L))
        BalanceLock.lock()
        assertFalse(BalanceLock.isUnlocked(now = 10_000L))
    }

    @Test fun moneyFormattingIsThreadSafeUnderConcurrency() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val tasks = (1..200).map { i ->
                Callable {
                    val amount = i * 1234.50
                    amount.inr()
                }
            }
            val results = pool.invokeAll(tasks).map { it.get() }
            assertEquals(200, results.size)
            assertTrue(results.all { it.contains("₹") })
        } finally {
            pool.shutdownNow()
        }
    }
}
