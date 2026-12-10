package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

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

class AttachmentLabelTest {
    @Test fun labelsByType() {
        assertEquals("📷 Photo", AttachmentLabel.of(listOf("image/jpeg")))
        assertEquals("🎥 Video", AttachmentLabel.of(listOf("video/mp4")))
        assertEquals("👤 Contact", AttachmentLabel.of(listOf("text/x-vCard")))
        assertEquals("📎 Attachment", AttachmentLabel.of(listOf("application/pdf")))
        assertEquals("", AttachmentLabel.of(emptyList()))
    }
}
