package app.sandesh.data

import app.sandesh.testing.resetAppSingletons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Half-written messages stay with their chat, and only that chat. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DraftsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val drafts get() = Drafts.get(context)

    @Before fun setUp() = resetAppSingletons()

    @Test fun aDraftOutlivesTheApp() {
        drafts.save("+919811111111", "On my w")
        Drafts.resetForTests() // the app was closed and opened again
        assertEquals("On my w", drafts.of("+919811111111"))
        assertNull(drafts.of("+919822222222"))
    }

    @Test fun oneNumberWrittenTwoWaysIsOneChat() {
        drafts.save("+91 98111-11111", "Hi")
        assertEquals("Hi", drafts.of("9811111111"))
    }

    @Test fun aGroupIsNotItsMembers() {
        drafts.save("+919811111111, +919822222222", "Hi all")
        assertEquals("Hi all", drafts.of("+919822222222, +919811111111"))
        assertNull(drafts.of("+919811111111"))
    }

    @Test fun clearingTheBoxForgetsTheDraft() {
        drafts.save("+919811111111", "Hi")
        drafts.save("+919811111111", " ")
        drafts.save("", "To nobody")
        assertNull(drafts.of(""))
        Drafts.resetForTests()
        assertNull(drafts.of("+919811111111"))
    }

    @Test fun sendingForgetsTheDraftButNotForOtherText() {
        drafts.save("+919811111111", "My own words ")
        drafts.sent("+919811111111", "Words from a link")
        assertEquals("My own words ", drafts.of("+919811111111"))
        drafts.sent("+919811111111", "My own words")
        assertNull(drafts.of("+919811111111"))
    }
}
