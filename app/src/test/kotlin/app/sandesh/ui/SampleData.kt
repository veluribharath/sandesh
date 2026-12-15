package app.sandesh.ui

import app.sandesh.core.AccountKind
import app.sandesh.data.AccountMessage
import app.sandesh.data.AccountSummary
import android.provider.Telephony
import app.sandesh.core.Category
import app.sandesh.core.Direction
import app.sandesh.core.Mode
import app.sandesh.core.Transaction
import app.sandesh.data.Conversation
import app.sandesh.data.FinanceItem
import app.sandesh.data.Message

/**
 * A believable inbox for screenshots. Banks, shops and operators are made up (Mango Bank, Bazaarly,
 * Lehar Mobile...), so store images never show a real company's name. They get friendly names
 * the way the app names real banks. Times are relative to now so labels read naturally. */
object SampleData {
    private val now = System.currentTimeMillis()
    private const val MIN = 60_000L
    private const val HOUR = 60 * MIN
    private const val DAY = 24 * HOUR

    // Friendly names for the made-up sender headers, as SenderNames has for real banks.
    init {
        app.sandesh.core.SenderNames.registerForScreenshots(mapOf(
            "MANGOB" to "Mango Bank", "PEACKB" to "Peacock Bank", "BANYAN" to "Banyan Bank", "NEELAB" to "Neela Bank",
            "BZARLY" to "Bazaarly", "THRDLY" to "Threadly", "LEHARM" to "Lehar Mobile", "PAISAW" to "Paisa Wallet",
        ))
    }

    val names = mapOf(
        "+919876543210" to "Priya (Daughter)",
        "+919845012345" to "Ravi Kumar",
        "+918012398765" to "+91 80123 98765",
        "+919900011122" to "Lakshmi",
        "+919900033344" to "Suresh",
        "+917702233445" to "Dr. Rao",
        "+919123456780" to "Anand",
    )

    val conversations = listOf(
        Conversation(1, "+919876543210", "Hi Appa, dinner at 8 tonight? Bringing the kids along 😊", now - 4 * MIN, 2, Category.PERSONAL),
        Conversation(2, "+919845012345", "Reached Hyderabad safely. Will call you in the evening.", now - 2 * HOUR, 0, Category.PERSONAL),
        Conversation(3, "+918012398765", "Sir, your car service is due on Monday. Please confirm the slot.", now - 5 * HOUR, 1, Category.PERSONAL),
        Conversation(4, "+919900011122, +919900033344", "Lakshmi: Photos from the wedding are in the album now", now - 1 * DAY, 0, Category.PERSONAL),
        Conversation(5, "+917702233445", "Ok, thank you", now - 3 * DAY, 0, Category.PERSONAL),
        Conversation(6, "+919123456780", "Happy birthday uncle! Many happy returns of the day 🎂", now - 6 * DAY, 0, Category.PERSONAL),
        Conversation(10, "AX-MANGOB-S", "Rs.2,450.00 debited from A/c XX1234 to VPA spicecafe@peacock on 04-12-26. Avl Bal Rs 18,320.55", now - 30 * MIN, 1, Category.TRANSACTIONS),
        Conversation(11, "VM-PEACKB-S", "Dear Customer, Acct XX5678 is credited with INR 85,000.00 on 04-Dec-26 by NEFT. Avl Bal INR 1,02,450.20", now - 3 * HOUR, 0, Category.TRANSACTIONS),
        Conversation(12, "JD-BANYAN-S", "Spent INR 5,999 on Banyan Bank Card XX9012 at URBAN LIFESTYLE on 03-12-26.", now - 1 * DAY, 0, Category.TRANSACTIONS),
        Conversation(20, "AD-MANGOB-S", "123456 is your OTP for txn of Rs 2,450 at SPICE CAFE. Valid for 5 mins. Do not share with anyone.", now - 2 * MIN, 1, Category.OTP),
        Conversation(21, "VK-BZARLY-S", "482913 is your Bazaarly OTP. Do not share it with anyone.", now - 2 * HOUR, 0, Category.OTP),
        Conversation(30, "VK-THRDLY-P", "Flat 60% off on winter wear! Shop now before stocks run out.", now - 1 * HOUR, 1, Category.PROMOTIONS),
        Conversation(31, "AD-LEHARM-P", "Recharge with ₹299 and get 2GB/day for 28 days. Offer valid till Sunday.", now - 1 * DAY, 0, Category.PROMOTIONS),
    )

    private fun msg(id: Long, body: String, ago: Long, incoming: Boolean, status: Int = -1, address: String = "+919876543210") =
        Message(
            id = id, threadId = 1, address = address, body = body, date = now - ago,
            type = if (incoming) Telephony.Sms.MESSAGE_TYPE_INBOX else Telephony.Sms.MESSAGE_TYPE_SENT,
            status = status, read = true,
        )

    val messages = listOf(
        msg(1, "Good morning Appa! Did you take your tablets?", 26 * HOUR, true),
        msg(2, "Yes, after breakfast. Going for a walk now.", 25 * HOUR, false, Telephony.Sms.STATUS_COMPLETE),
        msg(3, "Great 👍 Don't forget the umbrella, it may rain.", 25 * HOUR - 5 * MIN, true),
        msg(4, "Hi Appa, dinner at 8 tonight?", 6 * MIN, true),
        msg(5, "Bringing the kids along 😊", 4 * MIN, true),
        msg(6, "Sure, we will be ready. Amma is making payasam.", 1 * MIN, false, Telephony.Sms.STATUS_NONE),
    )

    val bankMessages = listOf(
        Message(20, 20, "AD-MANGOB-S", "123456 is your OTP for txn of Rs 2,450 at SPICE CAFE. Valid for 5 mins. Do not share with anyone.", now - 3 * MIN, Telephony.Sms.MESSAGE_TYPE_INBOX, -1, true),
        Message(21, 20, "AD-MANGOB-S", "Rs.2,450.00 debited from A/c XX1234 to VPA spicecafe@peacock on 04-12-26. Not you? Call 18000000000. Avl Bal Rs 18,320.55", now - 2 * MIN, Telephony.Sms.MESSAGE_TYPE_INBOX, -1, true),
    )

    private fun fin(amount: Double, dir: Direction, who: String?, bank: String, mode: Mode, ago: Long, bal: Double? = null, acct: String? = null) =
        FinanceItem(Transaction(amount, dir, acct, who, bal, mode, bank), now - ago, 10, "AX-$bank-S")

    val finance = listOf(
        fin(5999.0, Direction.DEBIT, "URBAN LIFESTYLE", "BANYAN", Mode.CARD, 1 * HOUR),
        fin(1200.0, Direction.CREDIT, "rahul@okmango", "MANGOB", Mode.UPI, 3 * HOUR),
        fin(349.0, Direction.DEBIT, "MASALA CAFE", "NEELAB", Mode.UPI, 5 * HOUR),
        fin(85000.0, Direction.CREDIT, "NEFT", "PEACKB", Mode.NETBANKING, 1 * DAY, 102450.20, "5678"),
        fin(2450.0, Direction.DEBIT, "SPICE CAFE", "MANGOB", Mode.UPI, 2 * DAY, 18320.55, "1234"),
        fin(12000.0, Direction.TRANSFER, null, "MANGOB", Mode.NETBANKING, 3 * DAY),
        fin(2000.0, Direction.DEBIT, null, "NEELAB", Mode.ATM, 4 * DAY),
        fin(899.0, Direction.DEBIT, "CARE PHARMACY", "BANYAN", Mode.CARD, 5 * DAY),
        fin(299.0, Direction.DEBIT, "LEHAR RECHARGE", "NEELAB", Mode.UPI, 6 * DAY),
        fin(1500.0, Direction.DEBIT, "ramesh@okpeacock", "MANGOB", Mode.UPI, 6 * DAY),
    )

    private fun acct(kind: AccountKind, issuer: String, last4: String?, ago: Long, balance: Double? = null, limit: Double? = null, due: Double? = null, dueDate: String? = null) =
        AccountSummary(
            key = "$kind|$issuer|$last4", kind = kind, issuer = issuer, last4 = last4, lastSeen = now - ago,
            balance = balance, balanceDate = balance?.let { now - ago },
            availableLimit = limit, limitDate = limit?.let { now - ago },
            totalDue = due, dueDate = dueDate,
        )

    val accounts = listOf(
        acct(AccountKind.BANK, "MANGOB", "1234", 30 * MIN, balance = 18320.55),
        acct(AccountKind.BANK, "PEACKB", "5678", 1 * DAY, balance = 102450.20),
        acct(AccountKind.BANK, "NEELAB", "4410", 12 * DAY, balance = 46210.00),
        acct(AccountKind.CARD, "BANYAN", "9012", 1 * DAY, limit = 84001.0, due = 15998.0, dueDate = "18-12-2026"),
        acct(AccountKind.CARD, "MANGOB", "7781", 9 * DAY, limit = 142500.0),
        acct(AccountKind.WALLET, "PAISAW", null, 3 * DAY, balance = 640.0),
    )

    private fun sms(id: Long, address: String, body: String, ago: Long) = run {
        val m = Message(id, 10, address, body, now - ago, Telephony.Sms.MESSAGE_TYPE_INBOX, -1, true)
        AccountMessage(m, app.sandesh.core.FinanceParser.parse(address, body))
    }

    val mangoMessages = listOf(
        sms(101, "AX-MANGOB-S", "Rs.2,450.00 debited from A/c XX1234 to VPA spicecafe@peacock on 04-12-26. Not you? Call 18000000000. Avl Bal Rs 18,320.55", 30 * MIN),
        sms(102, "VM-MANGOB-S", "Update! INR 1,200.00 credited to Mango Bank A/c XX1234 on 04-12-26 by VPA rahul@okmango. Avl Bal INR 20,770.55", 3 * HOUR),
        sms(103, "AX-MANGOB-S", "Rs.1,500.00 debited from A/c XX1234 to VPA ramesh@okpeacock on 02-12-26. Avl Bal Rs 19,570.55", 2 * DAY),
        sms(104, "AX-MANGOB-S", "Available Bal in Mango Bank A/c XX1234 as on 01-12-26 is INR 21,070.55. Cheque clearing may affect balance.", 3 * DAY),
        sms(105, "AX-MANGOB-S", "Rs.12,000.00 debited from A/c XX1234 on 01-12-26 towards Mango Bank Credit Card XX7781 payment. Avl Bal Rs 33,070.55", 3 * DAY + 2 * HOUR),
    )
}
