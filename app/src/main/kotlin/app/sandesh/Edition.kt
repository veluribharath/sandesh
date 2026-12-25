package app.sandesh

import android.app.Application
import android.content.Context
import app.sandesh.core.Region

/**
 * Sandesh comes in two editions from one codebase: India (the original) and US. The Gradle product
 * flavor picks the edition; this is the one place the app asks which it is.
 */
object Edition {
    /** Read from the build, not from [Region.current], so it is right however early it's asked. */
    const val isUs: Boolean = BuildConfig.REGION == "US"

    /** Finance, bill reminders and Upcoming read Indian bank, UPI, rail and courier SMS. */
    val hasFinance: Boolean get() = !isUs
}

/** Text that reads differently in the two editions ("OTP" and "colours", or "code" and "colors"). */
fun byRegion(india: String, us: String): String = if (Edition.isUs) us else india

/** Sets the edition before any receiver, screen or content provider of Sandesh runs. */
class SandeshApp : Application() {
    override fun attachBaseContext(base: Context) {
        Region.current = Region.valueOf(BuildConfig.REGION)
        super.attachBaseContext(base)
    }
}
