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
        // The unmodified text from apache.org/licenses/LICENSE-2.0.txt.
        assertEquals(11358, text.toByteArray().size)
    }

    @Test fun everyPartNamesItsCopyrightHolder() {
        assertTrue(openSourceParts.isNotEmpty())
        openSourceParts.forEach { assertTrue(it.name, it.copyright.startsWith("Copyright ")) }
    }
}
