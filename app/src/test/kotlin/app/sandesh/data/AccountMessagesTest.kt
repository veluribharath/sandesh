package app.sandesh.data

import app.sandesh.core.AccountKind
import app.sandesh.core.AccountParser
import app.sandesh.core.FinanceParser
import app.sandesh.ui.maskBalances
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountMessagesTest {
    private fun summary(kind: AccountKind, issuer: String, last4: String?) =
        AccountSummary("$kind|$issuer|$last4", kind, issuer, last4, 0, null, null, null, null, null, null)

    private fun owns(a: AccountSummary, address: String, body: String) =
        a.owns(address, body, AccountParser.parse(address, body), FinanceParser.parse(address, body))

    private val hdfc1234 = summary(AccountKind.BANK, "HDFCBK", "1234")

    @Test fun matchesSameBankAndDigits() {
        assertTrue(owns(hdfc1234, "AX-HDFCBK-S", "Rs.2,450.00 debited from A/c XX1234 to VPA swiggy@icici on 04-12-26. Avl Bal Rs 18,320.55"))
        assertTrue(owns(hdfc1234, "VM-HDFCBK-S", "Update! INR 1,200.00 credited to HDFC Bank A/c XX1234 on 03-12-26 by UPI rahul@okaxis"))
    }

    @Test fun rejectsOtherDigitsOrBank() {
        assertFalse(owns(hdfc1234, "AX-HDFCBK-S", "Rs.500.00 debited from A/c XX9999 to VPA a@b on 04-12-26."))
        assertFalse(owns(hdfc1234, "AX-ICICIB-S", "Rs.500.00 debited from A/c XX1234 to VPA a@b on 04-12-26."))
    }

    @Test fun fallsBackToDigitsInText() {
        assertTrue(hdfc1234.owns("AX-HDFCBK-S", "Your e-statement for 1234 is ready.", null, null))
        assertFalse(hdfc1234.owns("AX-HDFCBK-S", "Your e-statement for 912345 is ready.", null, null))
    }

    @Test fun walletTakesIssuerMessagesWithoutDigits() {
        val pay = summary(AccountKind.WALLET, "AMAZNP", null)
        assertTrue(owns(pay, "JD-AMAZNP-S", "Rs 120 paid from your Amazon Pay balance. Balance: Rs 640"))
        assertFalse(owns(pay, "JD-PAYTM-S", "Rs 120 paid from your Paytm wallet. Balance: Rs 640"))
    }

    @Test fun masksBalancesOnly() {
        assertEquals(
            "Rs.2,450.00 debited from A/c XX1234. Avl Bal Rs ••••",
            maskBalances("Rs.2,450.00 debited from A/c XX1234. Avl Bal Rs 18,320.55"),
        )
        assertEquals(
            "Available Bal in HDFC Bank A/c XX1234 as on 01-12-26 is INR ••••.",
            maskBalances("Available Bal in HDFC Bank A/c XX1234 as on 01-12-26 is INR 21,070.55."),
        )
        // No currency sign at all: the figure still hides, the date and account ending don't.
        assertEquals(
            "Available Bal in A/c XX1234 as on 01-12-26 is ••••",
            maskBalances("Available Bal in A/c XX1234 as on 01-12-26 is 21,070.55"),
        )
    }

    @Test fun cardBillPaymentStaysWithBank() {
        val body = "Rs.12,000.00 debited from A/c XX1234 on 01-12-26 towards HDFC Bank Credit Card XX7781 payment. Avl Bal Rs 33,070.55"
        assertTrue(owns(hdfc1234, "AX-HDFCBK-S", body))
    }

    @Test fun cardBillPaymentAlsoShowsOnCard() {
        val body = "Rs.12,000.00 debited from A/c XX1234 on 01-12-26 towards HDFC Bank Credit Card XX7781 payment. Avl Bal Rs 33,070.55"
        assertTrue(owns(summary(AccountKind.CARD, "HDFCBK", "7781"), "AX-HDFCBK-S", body))
    }

    @Test fun cardSmsDoesNotPassForBankWithSameDigits() {
        val body = "Spent INR 5,999 on HDFC Bank Credit Card XX1234 at AMAZON on 03-12-26. Avl Limit INR 84,001"
        assertFalse(owns(hdfc1234, "AX-HDFCBK-S", body))
        assertTrue(owns(summary(AccountKind.CARD, "HDFCBK", "1234"), "AX-HDFCBK-S", body))
    }
}
