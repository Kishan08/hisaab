package app.hisaab.security

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** When the app should lock. Pure, so it's easy to test. */
object AppLockPolicy {
    /**
     * Lock when the lock is on and either the app was never unlocked in this process, or it was in the background
     * for at least [timeoutSeconds] (0 = lock every time it leaves the screen).
     */
    fun shouldLock(enabled: Boolean, unlockedOnce: Boolean, backgroundedAtMillis: Long?, nowMillis: Long, timeoutSeconds: Int): Boolean {
        if (!enabled) return false
        if (!unlockedOnce) return true
        val since = backgroundedAtMillis ?: return false
        return nowMillis - since >= timeoutSeconds * 1000L
    }

    val TIMEOUTS = listOf(0, 60, 300, 900)
}

/**
 * In-memory lock state for this process. The activity reports when it leaves and comes back; the UI shows a lock
 * screen while [locked] is true. Unlocking uses the phone's own biometrics or screen lock (PIN, pattern, password);
 * Hisaab never sees or stores them.
 */
@Singleton
class AppLockController @Inject constructor() {
    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()
    private var unlockedOnce = false
    private var backgroundedAt: Long? = null

    fun onForeground(enabled: Boolean, timeoutSeconds: Int, now: Long = System.currentTimeMillis()) {
        _locked.value = AppLockPolicy.shouldLock(enabled, unlockedOnce, backgroundedAt, now, timeoutSeconds)
        backgroundedAt = null
    }

    fun onBackground(now: Long = System.currentTimeMillis()) {
        if (!_locked.value) backgroundedAt = now
    }

    fun unlocked() {
        unlockedOnce = true
        _locked.value = false
    }

    /** Turning the lock on right after authenticating shouldn't lock again immediately. */
    fun enabledNow() {
        unlockedOnce = true
    }

    /** Turning it off releases a lock that's showing. */
    fun disabled() {
        _locked.value = false
    }
}

object Biometrics {
    /** Biometrics or the screen lock. Strong biometrics plus credential isn't allowed before Android 11. */
    val authenticators: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    /** Whether the phone has a screen lock or biometrics set up, so the lock can work. */
    fun available(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS

    fun prompt(activity: FragmentActivity, title: String, subtitle: String?, onSuccess: () -> Unit, onFail: (String?) -> Unit = {}) {
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .apply { subtitle?.let(::setSubtitle) }
            .setAllowedAuthenticators(authenticators)
            .build()
        BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val cancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED || errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    onFail(if (cancelled) null else errString.toString())
                }
            },
        ).authenticate(info)
    }
}
