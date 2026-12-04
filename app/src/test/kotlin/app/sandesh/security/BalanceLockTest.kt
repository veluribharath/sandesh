package app.sandesh.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BalanceLockTest {
    @Test fun unlockLastsFiveMinutesThenLocks() {
        BalanceLock.unlock(now = 1_000)
        assertTrue(BalanceLock.unlocked)
        assertEquals(BalanceLock.TIMEOUT_MS - 60_000, BalanceLock.remaining(now = 61_000))
        assertEquals(0, BalanceLock.remaining(now = 1_000 + BalanceLock.TIMEOUT_MS + 5))
        BalanceLock.lock()
        assertFalse(BalanceLock.unlocked)
        assertEquals(0, BalanceLock.remaining(now = 2_000))
    }
}
