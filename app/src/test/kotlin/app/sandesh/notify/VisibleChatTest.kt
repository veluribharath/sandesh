package app.sandesh.notify

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A chat counts as on screen only while it is showing and Sandesh is in front. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VisibleChatTest {
    @get:Rule(order = 0) val activity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    private class Owner : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    @After fun tearDown() = VisibleChat.resetForTests()

    @Test fun aChatBeingLeftIsNotReadWhenSandeshComesBack() {
        val owner = Owner()
        var leaving = false
        var read = 0
        fun moveTo(state: Lifecycle.State) { compose.runOnUiThread { owner.lifecycle.currentState = state }; compose.waitForIdle() }
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) { TrackVisibleChat(17, { leaving }) { read++ } }
        }
        compose.waitForIdle()
        assertEquals(1, read)

        // Another chat's notification was tapped: this one is still composed as Sandesh resumes.
        moveTo(Lifecycle.State.STARTED)
        leaving = true
        moveTo(Lifecycle.State.RESUMED)
        assertFalse(VisibleChat.isShowing(17))
        assertEquals(1, read)

        moveTo(Lifecycle.State.STARTED)
        leaving = false
        moveTo(Lifecycle.State.RESUMED)
        assertTrue(VisibleChat.isShowing(17))
        assertEquals(2, read)
    }

    @Test fun onlyTheChatInFrontIsVisible() {
        val owner = Owner()
        var chat by mutableStateOf<Long?>(1L)
        val inFront = mutableListOf<Long>()
        fun moveTo(state: Lifecycle.State) { compose.runOnUiThread { owner.lifecycle.currentState = state }; compose.waitForIdle() }

        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                chat?.let { id -> key(id) { TrackVisibleChat(id) { inFront += id } } }
            }
        }
        compose.waitForIdle()
        assertTrue(VisibleChat.isShowing(1))

        moveTo(Lifecycle.State.STARTED) // another app, or the lock screen
        assertFalse(VisibleChat.isShowing(1))
        moveTo(Lifecycle.State.RESUMED)
        assertTrue(VisibleChat.isShowing(1))
        assertEquals("told each time it comes in front", listOf(1L, 1L), inFront)

        chat = 2 // straight to another chat, from a notification
        compose.waitForIdle()
        assertFalse(VisibleChat.isShowing(1))
        assertTrue(VisibleChat.isShowing(2))

        chat = null // back to the inbox
        compose.waitForIdle()
        assertFalse(VisibleChat.isShowing(2))
    }
}
