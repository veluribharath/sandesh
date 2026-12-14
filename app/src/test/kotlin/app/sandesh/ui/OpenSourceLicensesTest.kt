package app.sandesh.ui

import app.sandesh.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenSourceLicensesTest {

    @Test fun shipsTheFullApacheLicenseText() {
        val text = RuntimeEnvironment.getApplication().resources
            .openRawResource(R.raw.apache_license_2_0).bufferedReader().use { it.readText() }
        assertTrue(text.contains("Apache License"))
        assertTrue(text.contains("Version 2.0, January 2004"))
        assertTrue(text.contains("END OF TERMS AND CONDITIONS"))
        // The unmodified text from apache.org/licenses/LICENSE-2.0.txt (counted with Unix line ends,
        // so a checkout that turns them into Windows ones still passes).
        assertEquals(11358, text.replace("\r\n", "\n").toByteArray().size)
    }

    @Test fun titleKeepsItsLinesAndBodyParagraphsAreJoined() {
        val text = RuntimeEnvironment.getApplication().resources
            .openRawResource(R.raw.apache_license_2_0).bufferedReader().use { it.readText() }
        val paragraphs = licenseParagraphs(text)
        assertEquals("Apache License\nVersion 2.0, January 2004\nhttp://www.apache.org/licenses/", paragraphs.first())
        assertTrue(paragraphs.drop(1).none { "\n" in it })
        assertEquals(paragraphs, licenseParagraphs(text.replace("\n", "\r\n")))
    }

    @Test fun everyPartNamesItsCopyrightHolder() {
        assertTrue(openSourceParts.isNotEmpty())
        openSourceParts.forEach { assertTrue(it.name, it.copyright.startsWith("Copyright ")) }
    }
}
