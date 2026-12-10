package app.sandesh.core

import app.sandesh.core.mms.ContentTypes
import app.sandesh.core.mms.MessageType as MmsMessageType
import app.sandesh.core.mms.MmsPart
import app.sandesh.core.mms.PduParser
import app.sandesh.core.mms.WspWriter
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class V2CoreRegressionTest {
    @Test fun bareShortEntitiesAndParenthesizedPhonesParseCleanly() {
        val gpay = SenderParser.parse("GPAY")
        assertIs<Sender.Business>(gpay)
        assertEquals("GPAY", gpay.entity)

        val uidai = SenderParser.parse("UIDAI")
        assertIs<Sender.Business>(uidai)
        assertEquals("UIDAI", uidai.entity)

        val intl = SenderParser.parse("+1 (415) 555-2671")
        assertIs<Sender.Person>(intl)
    }

    @Test fun otpAccountNumberAndInternationalPersonAutoDelete() {
        assertNull(OtpExtractor.extract("OTP requested for your account number: 1234"))
        assertFalse(OtpExtractor.mayAutoDelete("+1 (415) 555-2671", "482913 is your OTP for login."))
        assertFalse(OtpExtractor.looksLikeOtpFromPerson("4582 is your gate code"))
        assertTrue(OtpExtractor.looksLikeOtpFromPerson("482913 is your login code"))
    }

    @Test fun footerStripperHandlesOxfordCommasAndIndianCredentials() {
        val t1 = FinanceParser.parse("AD-HDFCBK-S", "Rs 500.00 debited from A/c XX1234 to VPA swiggy@icici. Do not share your UPI PIN, CVV, or OTP")
        assertNotNull(t1)
        assertEquals(500.0, t1.amount)
        assertEquals(Direction.DEBIT, t1.direction)

        val t2 = FinanceParser.parse("AD-ICICIB-S", "INR 1,200 debited from A/c XX5678. Never share your Card No, MPIN or OTP with anyone.")
        assertNotNull(t2)
        assertEquals(1200.0, t2.amount)
    }

    @Test fun billPaymentAtBankNameRemainsTransferAndNegativeBalancePreserved() {
        val pay = FinanceParser.parse(
            "AD-HDFCCC-T",
            "Thank you for your payment of Rs 12,500.00 received at HDFC Bank Credit Card XX4321.",
        )
        assertNotNull(pay)
        assertEquals(Direction.TRANSFER, pay.direction)

        val neg = FinanceParser.parse("AD-HDFCBK-S", "Rs 500.00 debited from A/c XX1234. Avl Bal Rs -250.50")
        assertNotNull(neg)
        assertEquals(-250.50, neg.balance)
    }

    @Test fun billsDoNotCrossMarkDifferentBanksWithSameLast4() {
        val hdfcStmt = Bills.Statement(
            AccountUpdate(AccountKind.CARD, "HDFCCC", "1234", totalDue = 8500.0, dueDate = "20-12-26"),
            receivedAt = 1000L,
            receivedOn = LocalDate.of(2026, 12, 1),
        )
        val iciciPayment = Bills.Payment(
            Transaction(amount = 8500.0, direction = Direction.TRANSFER, account = "1234", counterparty = null, balance = null, mode = Mode.NETBANKING, bank = "ICICIC"),
            receivedAt = 2000L,
            body = "Payment of Rs 8,500 received on ICICI Credit Card XX1234",
        )
        val bills = Bills.from(listOf(hdfcStmt), listOf(iciciPayment))
        assertEquals(1, bills.size)
        assertFalse(bills.first().paid)
    }

    @Test fun billsIgnoreCardDigitsMatchingRupeeAmount() {
        val stmt = Bills.Statement(
            AccountUpdate(AccountKind.CARD, "HDFCCC", "4500", totalDue = 12000.0, dueDate = "20-12-26"),
            receivedAt = 1000L,
            receivedOn = LocalDate.of(2026, 12, 1),
        )
        val otherCardPay = Bills.Payment(
            Transaction(amount = 4500.0, direction = Direction.TRANSFER, account = "9999", counterparty = null, balance = null, mode = Mode.NETBANKING, bank = "HDFCBK"),
            receivedAt = 2000L,
            body = "Rs 4500 debited from A/c XX9999 towards your HDFC Credit Card XX7777",
        )
        val bills = Bills.from(listOf(stmt), listOf(otherCardPay))
        assertEquals(1, bills.size)
        assertFalse(bills.first().paid)
    }

    @Test fun smsDatesHandlesLeapDayTwoDigitMdyAndNonWeekdays() {
        assertEquals(LocalDate.of(2028, 2, 29), SmsDates.parse("Due by 29 Feb", LocalDate.of(2027, 12, 20)))
        assertEquals(LocalDate.of(2026, 12, 8), SmsDates.parse("Arriving Dec 08, 26", LocalDate.of(2026, 12, 1)))
        assertNull(SmsDates.relative("money", LocalDate.of(2026, 12, 8)))
        assertEquals(LocalDate.of(2026, 12, 14), SmsDates.relative("Mon", LocalDate.of(2026, 12, 8)))
    }

    @Test fun spamDetectorCatchesNewlineSeparatedScamsAndIgnoresEmails() {
        val scam = SpamDetector.check(
            "+919876543210",
            "Dear user your KYC\nis expired and account will be blocked.\nClick http://kyc-fix.xyz",
        )
        assertNotNull(scam)

        val normalEmail = SpamDetector.check("+919876543210", "Hey, please email support@company.com about your KYC pending form")
        assertNull(normalEmail)
    }

    @Test fun flightPnrOnlyCancellationMergesWithBooking() {
        val day = LocalDate.of(2026, 12, 10)
        val booked = TripParser.parse("AX-INDIGO-S", "IndiGo PNR: X7YB2K. 6E 2134 DEL-BOM, 18 Dec 2026, 06:15", day)
        val cancelled = TripParser.parse("AX-INDIGO-S", "Your IndiGo flight booking PNR X7YB2K has been cancelled.", day)
        assertNotNull(booked)
        assertNotNull(cancelled)
        assertEquals(booked.key, cancelled.key)
        val merged = booked.merge(cancelled)
        assertTrue(merged.cancelled)
        assertEquals("6E 2134", merged.number)
    }

    @Test fun mmsParserRejectsZeroLengthHeadersAndExcessiveParts() {
        val zeroHeader = WspWriter()
            .shortInt(0x0C).u8(MmsMessageType.RETRIEVE_CONF)
            .shortInt(0x04).shortInt(ContentTypes.MULTIPART_MIXED)
            .uintvar(1).uintvar(0).uintvar(0)
            .toByteArray()
        assertFailsWith<IllegalArgumentException> { PduParser.parse(zeroHeader) }

        val p1 = MmsPart("text/plain", byteArrayOf(1, 2, 3))
        val p2 = MmsPart("text/plain", byteArrayOf(1, 2, 3))
        assertEquals(p1, p2)
        assertEquals(p1.hashCode(), p2.hashCode())
    }

    @Test fun debitWithAnyOtpOrCardPinFooterIsStillATransaction() {
        listOf(
            "Rs 500.00 debited from A/c XX1234 on 10-12-26. Do not share any OTP.",
            "Rs 500.00 debited from A/c XX1234 on 10-12-26. Never share your card PIN/OTP with anyone.",
        ).forEach { body ->
            assertNotNull(FinanceParser.parse("VM-HDFCBK-S", body), body)
        }
    }
}
