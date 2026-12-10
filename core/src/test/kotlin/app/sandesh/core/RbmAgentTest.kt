package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RbmAgentTest {
    // Base32 of "bigbasket_xjb58qp_agent@rbm.goog", the shape seen on a real phone ("mjuwoytbonvwk5c7…").
    private val bigBasket = "mjuwoytbonvwk5c7pbvgenjyofyf6ylhmvxhiqdsmjws4z3pn5tq"
    private val hdfcLoan = "nbsgmy27mjqw4227nrxwc3s7nmzg2olygfpwcz3fnz2a" // hdfc_bank_loan_k2m9x1_agent
    private val ajioLuxe = "mfvgs327nr2xqzk7oe4ho4rsl5qwozlooq" // ajio_luxe_q8wr2_agent
    private val googlePay = "m5xw6z3mmvpxaylzl5ygm4lmpizv6ylhmvxhi" // google_pay_pfqlz3_agent

    @Test fun decodesTheAgentId() {
        assertEquals("bigbasket_xjb58qp_agent@rbm.goog", RbmAgent.agentId(bigBasket))
        assertEquals("hdfc_bank_loan_k2m9x1_agent", RbmAgent.agentId(hdfcLoan))
    }

    @Test fun readableBrandNames() {
        assertEquals("BigBasket", RbmAgent.name(bigBasket))
        assertEquals("HDFC Bank Loan", RbmAgent.name(hdfcLoan))
        assertEquals("AJIO Luxe", RbmAgent.name(ajioLuxe))
        assertEquals("Google Pay", RbmAgent.name(googlePay))
    }

    @Test fun plainAgentIdsToo() {
        assertEquals("BigBasket", RbmAgent.name("bigbasket_xjb58qp_agent@rbm.goog"))
        assertEquals("BigBasket", RbmAgent.name(bigBasket.uppercase()))
    }

    @Test fun leavesOtherSendersAlone() {
        assertNull(RbmAgent.name("+919876543210"))
        assertNull(RbmAgent.name("AX-HDFCBK-S"))
        assertNull(RbmAgent.name("HDFCBK"))
        assertNull(RbmAgent.name("someone@example.com"))
        assertNull(RbmAgent.name("abcdefghijklmnopqrstuvwxyz")) // base32 letters, but not text
        assertNull(RbmAgent.name("Mom"))
        // Decodes to clean text, but isn't an RBM agent id: stays an unknown sender.
        assertNull(RbmAgent.name("mnqwy3c7nvsv6ylhmfuw4")) // "call_me_again"
        assertNull(RbmAgent.name("bigbasket_x_agent@evil.example"))
    }

    @Test fun parsedAsAnAgentAndNotAPerson() {
        val s = SenderParser.parse(bigBasket)
        assertIs<Sender.Agent>(s)
        assertEquals("BigBasket", s.name)
    }

    @Test fun photoOnlyCardsGoToDealsNotPersonal() {
        assertEquals(Category.PROMOTIONS, Classifier.classify(bigBasket, ""))
        assertEquals(Category.PROMOTIONS, Classifier.classify(ajioLuxe, "Flat 50% off on luxe brands. Shop now"))
    }

    @Test fun realAlertsFromAgentsStillSortByWords() {
        assertEquals(Category.TRANSACTIONS, Classifier.classify(hdfcLoan, "Rs 12,450 debited from A/c XX1234 towards your loan EMI"))
        assertEquals(Category.OTP, Classifier.classify(googlePay, "Your OTP for Google Pay is 482913. Do not share it with anyone."))
    }

    @Test fun anotherDomainIsNeverAnAgent() {
        // Base32 of "kyc_support_agent", sent from an email address.
        assertNull(RbmAgent.agentId("nn4wgx3tovyha33sorpwcz3fnz2a@evil.example"))
        assertIs<Sender.Unknown>(SenderParser.parse("nn4wgx3tovyha33sorpwcz3fnz2a@evil.example"))
    }

    @Test fun onlyTheRbmDomainIsVerified() {
        assertEquals(true, (SenderParser.parse(bigBasket) as Sender.Agent).verified)
        assertEquals(false, (SenderParser.parse("nn4wgx3tovyha33sorpwcz3fnz2a") as Sender.Agent).verified)
        assertEquals(true, (SenderParser.parse("ajio_luxe_q8wr2_agent@rbm.goog") as Sender.Agent).verified)
    }

    @Test fun unverifiedAgentsGetTheStricterSpamCheck() {
        val scam = "Your bank KYC has expired and your account will be blocked today. Update now: https://bit.ly/kyc-upd8"
        // Same text: an unverified base32 "agent" is flagged like any unknown sender…
        assertNotNull(SpamDetector.check("nn4wgx3tovyha33sorpwcz3fnz2a", scam))
        assertNotNull(SpamDetector.check("+919876543210", scam))
        // …and a verified brand still isn't flagged for an ordinary offer.
        assertNull(SpamDetector.check(bigBasket, "Fresh fruits, flat 30% off. Shop now at https://www.bigbasket.com"))
    }

    @Test fun vanityIdsAndPadding() {
        assertEquals("HDFC Bank", RbmAgent.name("hdfcbank@rbm.goog"))
        assertEquals("Swiggy", RbmAgent.name("swiggy@rbm.goog"))
        assertEquals("Airtel India", RbmAgent.name("airtel_india@rbm.goog"))
        assertEquals("Google Pay", RbmAgent.name("m5xw6z3mmvpxaylzl5qwozlooraheytnfztw633h")) // google_pay_agent@rbm.goog
        assertEquals("Kyc Support", RbmAgent.name("nn4wgx3tovyha33sorpwcz3fnz2a====")) // padded
    }

    @Test fun keepsRealWordsBeforeAgent() {
        assertEquals("HDFC Bank", RbmAgent.nameOf("hdfc_bank_agent@rbm.goog"))
        assertEquals("Google Pay", RbmAgent.nameOf("google_pay_agent@rbm.goog"))
        assertEquals("Air India", RbmAgent.nameOf("air_india_agent@rbm.goog"))
        assertEquals("Axis Bank Credit", RbmAgent.nameOf("axis_bank_credit_agent@rbm.goog"))
        // …and drops random ones.
        assertEquals("AJIO", RbmAgent.nameOf("ajio_anhrcswp_agent@rbm.goog"))
        assertEquals("Google Pay", RbmAgent.nameOf("google_pay_pfqlz3_agent@rbm.goog"))
    }

    @Test fun agentDebitsCarryTheBrandAsBank() {
        val tx = assertNotNull(FinanceParser.parse(hdfcLoan, "Rs 12,450.00 debited from A/c XX1234 towards your loan EMI on 10-12-26."))
        assertEquals("HDFC Bank Loan", tx.bank)
    }

    @Test fun movingOneAgentDoesNotMoveAnother() {
        assertEquals("rbm:bigbasket_xjb58qp_agent", SenderKey.of(bigBasket))
        assertNotEquals(SenderKey.of(bigBasket), SenderKey.of(ajioLuxe))
    }
}

class RichCardTextTest {
    @Test fun titleAndDescription() {
        val json = """{"message":{"generalPurposeCard":{"content":{"title":"Fresh fruits, 30% off","description":"Order by 6 pm for\n same-day delivery ₹","media":{"mediaUrl":"https://x"}}}}}"""
        assertEquals("Fresh fruits, 30% off\nOrder by 6 pm for\n same-day delivery ₹", RichCardText.extract(json))
    }

    @Test fun escapedQuotesAndNothingElse() {
        assertEquals("Say \"hi\"", RichCardText.extract("""{"text":"Say \"hi\"","url":"https://example.com"}"""))
        assertEquals("", RichCardText.extract("""{"media":{"height":"MEDIUM"}}"""))
    }
}

class RichCardTextMoreTest {
    @Test fun skipsSuggestedRepliesAndActions() {
        val json = """{"message":{"generalPurposeCard":{"content":{"title":"Big sale","description":"Up to 50% off",
            "suggestions":[{"reply":{"text":"STOP"}},{"action":{"text":"Remind me","createCalendarEventAction":{"title":"Sale reminder","description":"Sale starts"}}}]}}},
            "suggestions":[{"reply":{"text":"Unsubscribe"}}]}"""
        assertEquals("Big sale\nUp to 50% off", RichCardText.extract(json))
    }

    @Test fun carouselsAreCutShort() {
        val cards = (1..10).joinToString(",") { """{"title":"Card $it","description":"Offer $it"}""" }
        val text = RichCardText.extract("""{"message":{"generalPurposeCardCarousel":{"content":[$cards]}}}""")
        assertEquals(6, text.lines().size)
        assertTrue(text.startsWith("Card 1\nOffer 1"))
    }

    @Test fun escapes() {
        assertEquals("₹99 😀", RichCardText.extract("""{"text":"\u20b999 \ud83d\ude00"}"""))
        assertEquals("bad \\uZZ12 x", RichCardText.extract("""{"text":"bad \uZZ12 x"}"""))
        assertEquals("end \\u12", RichCardText.extract("""{"text":"end \u12"}"""))
    }
}

class AttachmentLabelTest {
    @Test fun videoWinsOverItsThumbnail() {
        assertEquals("🎥 Video", AttachmentLabel.of(listOf("image/jpeg", " video/mp4 ")))
    }

    @Test fun labelsByType() {
        assertEquals("📷 Photo", AttachmentLabel.of(listOf("image/jpeg")))
        assertEquals("🎥 Video", AttachmentLabel.of(listOf("video/mp4")))
        assertEquals("👤 Contact", AttachmentLabel.of(listOf("text/x-vCard")))
        assertEquals("📎 Attachment", AttachmentLabel.of(listOf("application/pdf")))
        assertEquals("", AttachmentLabel.of(emptyList()))
    }
}
