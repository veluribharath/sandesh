package app.sandesh.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

/**
 * Google Messages' real address for an RCS business chat, as read from a Galaxy S21+ in
 * Dec 2026: base32 of "agent_id_;_Display Name_;_#colour" (with "@" as "__AT__") at
 * "@bot.rcs.google.com". Play 0.12.0 rejected these, so users saw the base32 text.
 */
class RbmBotAddressTest {
    private val bot = "@bot.rcs.google.com"
    // Exactly as stored on the phone.
    private val omniStar = "n5ww42k7on2gc4s7nbqtg4lsmn2wix3bm5sw45c7l5avix27ojrg2lthn5xwoxz3l5hw23tjebjxiylsl45v6izrii2ukmrq$bot"
    // Same format, matching the starts users saw in their screenshots ("mzqxg2djn5xf6ztbmn2g64tzl5vx…", "mntggx3dl5tg64s7mnxxmzlsl5udk5…").
    private val fashionFactory = "mzqxg2djn5xf6ztbmn2g64tzl5vxaodygjytcyk7mftwk3tul5pucvc7l5zge3jom5xw6z27hnpumyltnbuw63raizqwg5dpoj4v6o27enbtmmrygi4a$bot"
    private val cfc = "mntggx3dl5tg64s7mnxxmzlsl5udk5bzpazgwmk7mftwk3tul5pucvc7l5zge3jom5xw6z27hnpugicgn5zcaq3pozsxexz3l4rtgnzug42em$bot"

    @Test fun readsTheBrandNameGoogleStored() {
        assertEquals(RbmAgent.Info("omni_star_ha3qrcud_agent@rbm.goog", "Omni Star"), RbmAgent.parse(omniStar))
        assertEquals("Fashion Factory", RbmAgent.name(fashionFactory))
        assertEquals("C For Cover", RbmAgent.name(cfc))
    }

    @Test fun sameAgentAsThePlainIdInEachMessage() {
        // Each MMS row's own address is the plain id; both must be one sender.
        assertEquals(SenderKey.of("omni_star_ha3qrcud_agent@rbm.goog"), SenderKey.of(omniStar))
        assertEquals("Omni Star", RbmAgent.name("omni_star_ha3qrcud_agent@rbm.goog"))
    }

    @Test fun parsedAsAVerifiedAgentAndSortedOutOfPersonal() {
        val s = SenderParser.parse(cfc)
        assertIs<Sender.Agent>(s)
        assertTrue(s.verified)
        // A Telugu-in-Latin promo with no English offer words still lands in Deals.
        assertEquals(Category.PROMOTIONS, Classifier.classify(cfc, "Paatha Cover enni rojulu vaadatharu? Kotha Style tho phone ni meripistharu!"))
    }

    @Test fun nonEnglishNames() {
        val telugu = "orswy5lhovpxg2dpobpwcyrrgjrwimzul5qwozloorpv6qkul5pxeytnfztw633hl45v7yfqutqldbxawczobmmb4cyjpyfrqeqobmfx4cyl5yfqvlqlddk7hnpsgmbqgaydama$bot"
        assertEquals("తెలుగు షాప్", RbmAgent.name(telugu))
    }

    @Test fun carrierAgentsShownButNotTrusted() {
        val jio = "mzqxg2djn5xf6ztbmn2g64tzl5vxaodygjytcyk7mftwk3tul5pucvc7l5zgg4zonjuw6ltdn5wv6o27izqxg2djn5xcartbmn2g64tzl45v6izqgaydambq$bot"
        val s = assertIs<Sender.Agent>(SenderParser.parse(jio))
        assertEquals("Fashion Factory", s.name)
        assertFalse(s.verified)
    }

    @Test fun noNameFieldFallsBackToTheId() {
        assertEquals("Fashion Factory", RbmAgent.name("mzqxg2djn5xf6ztbmn2g64tzl5vxaodygjytcyk7mftwk3tul5pucvc7l5zge3jom5xw6zy$bot"))
        assertEquals("Fashion Factory", RbmAgent.name("mzqxg2djn5xf6ztbmn2g64tzl5vxaodygjytcyk7mftwk3tul5pucvc7l5zge3jom5xw6zy====$bot"))
    }

    @Test fun otherDomainsAndJunkStayUnknown() {
        assertNull(RbmAgent.parse("mzqxg2djn5xf6ztbmn2g64tzl5vxaodygjytcyk7mftwk3tul5pucvc7l5zge3jom5xw6zy@evil.example"))
        assertNull(RbmAgent.parse("not-base32!$bot"))
        assertNull(RbmAgent.parse("aaaaaaaaaaaaaaaaaaaaaaaa$bot")) // decodes to control bytes
        assertIs<Sender.Unknown>(SenderParser.parse("someone@example.com"))
        // Without the wrapper, a made-up id can't claim a business name.
        assertNull(RbmAgent.parse("onxw2zlpnzsv6o27ijqw42zakn2xa4dpoj2a")) // "someone_;_Bank Support"
    }

    @Test fun idsWithoutAgentDropTheirRandomTail() {
        assertEquals("Fashion Factory", RbmAgent.nameOf("fashion_factory_kp8x2q@rbm.goog"))
        assertEquals("CFC C For Cover", RbmAgent.nameOf("cfc_c_for_cover_h5t9x2k1_agent@rbm.goog"))
        assertEquals("Fashion Factory", RbmAgent.nameOf("Fashion_Factory_Kp1A2B_agent@rbm.goog"))
    }
}
