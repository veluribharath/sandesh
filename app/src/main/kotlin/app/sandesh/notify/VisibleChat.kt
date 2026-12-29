package app.sandesh.notify

import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * The chat on screen right now, so a text that arrives in it counts as read and makes no
 * notification. Only while Sandesh is in front: with the phone locked, or another app open, the
 * chat may still be the current screen but nobody is looking at it.
 */
object VisibleChat {
    @Volatile private var threadId: Long? = null

    fun shown(id: Long) { threadId = id }

    /** Does nothing when another chat has been shown since. */
    fun hidden(id: Long) { if (threadId == id) threadId = null }

    fun isShowing(id: Long): Boolean = threadId == id

    /** Tests share one process. */
    internal fun resetForTests() { threadId = null }
}

/** Keeps [VisibleChat] up to date while the chat [threadId] is composed. [onInFront] runs each time it comes in front. */
@Composable
fun TrackVisibleChat(threadId: Long, onInFront: () -> Unit) {
    LifecycleResumeEffect(threadId) {
        VisibleChat.shown(threadId)
        onInFront()
        onPauseOrDispose { VisibleChat.hidden(threadId) }
    }
}
