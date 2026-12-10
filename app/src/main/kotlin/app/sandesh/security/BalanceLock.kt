package app.sandesh.security

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Whether Finance may show balances right now. Unlocking lasts [TIMEOUT_MS], and Sandesh locks
 * again as soon as it leaves the screen (MainActivity calls [lock] on stop). In memory only.
 */
object BalanceLock {
    const val TIMEOUT_MS = 5 * 60_000L

    var unlocked by mutableStateOf(false)
        private set
    private var unlockedAt = 0L

    // Time since boot, not the wall clock: changing the phone's time can't stretch an unlock.
    fun unlock(now: Long = android.os.SystemClock.elapsedRealtime()) { unlockedAt = now; unlocked = true }
    fun lock() { unlocked = false }

    /** True only when unlocked AND still within [TIMEOUT_MS]. */
    fun isUnlocked(now: Long = android.os.SystemClock.elapsedRealtime()): Boolean =
        unlocked && remaining(now) > 0

    /** Time left before the unlock runs out, in milliseconds. */
    fun remaining(now: Long = android.os.SystemClock.elapsedRealtime()): Long =
        if (unlocked) (unlockedAt + TIMEOUT_MS - now).coerceAtLeast(0) else 0
}

/**
 * Returns a function that asks for the phone's fingerprint, face or screen-lock PIN, then calls
 * its argument. On a phone with no screen lock there is nothing to ask for, so it goes straight on.
 */
@Composable
fun rememberBalanceGate(): (onUnlocked: () -> Unit) -> Unit {
    val context = LocalContext.current
    return remember(context) { { onUnlocked -> authenticate(context, onUnlocked) } }
}

// BIOMETRIC_STRONG with a PIN fallback needs Android 11; before that, any enrolled biometric plus PIN.
private val authenticators =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_WEAK or DEVICE_CREDENTIAL

private fun authenticate(context: Context, onUnlocked: () -> Unit) {
    val keyguard = context.getSystemService(KeyguardManager::class.java)
    val activity = context.findActivity()
    if (keyguard?.isDeviceSecure != true) {
        // No screen lock: the phone itself is unprotected, so there is nothing to ask for.
        onUnlocked(); return
    }
    // Stay locked when we can't ask, and say why instead of doing nothing.
    val status = BiometricManager.from(context).canAuthenticate(authenticators)
    if (activity == null || status != BiometricManager.BIOMETRIC_SUCCESS) {
        android.widget.Toast.makeText(context, "Can't check your fingerprint or PIN right now. Try again in a moment.", android.widget.Toast.LENGTH_LONG).show()
        return
    }
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(context),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onUnlocked()
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                    errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                    errorCode != BiometricPrompt.ERROR_CANCELED
                ) {
                    android.widget.Toast.makeText(context, errString, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        },
    )
    runCatching {
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Show balances")
                .setSubtitle("Use your fingerprint, face or phone PIN")
                .setAllowedAuthenticators(authenticators)
                .build(),
        )
    }.onFailure {
        android.widget.Toast.makeText(context, "Can't check your fingerprint or PIN right now.", android.widget.Toast.LENGTH_LONG).show()
    }
}

private tailrec fun Context.findActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
