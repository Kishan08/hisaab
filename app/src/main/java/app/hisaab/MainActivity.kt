package app.hisaab

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import app.hisaab.core.model.GeneralPrefs
import app.hisaab.navigation.HomeRoute
import app.hisaab.navigation.OnboardingRoute
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import android.view.WindowManager
import androidx.fragment.app.FragmentActivity
import app.hisaab.receipt.SharedReceipt
import app.hisaab.security.AppLockController
import app.hisaab.security.Biometrics
import app.hisaab.security.LockScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.theme.HisaabTheme
import app.hisaab.core.designsystem.theme.isAppInDarkTheme
import app.hisaab.core.model.AppearancePrefs
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.navigation.HisaabAppShell
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject lateinit var lock: AppLockController
    @Inject lateinit var sharedReceipt: SharedReceipt
    @Inject lateinit var appMessages: app.hisaab.core.ui.AppMessages
    private val viewModel: MainViewModel by viewModels()

    override fun onStart() {
        super.onStart()
        val g = viewModel.general.value
        // Without a screen lock there is nothing to unlock with; locking would shut the user out.
        lock.onForeground(g.appLock && Biometrics.available(this), g.lockTimeoutSeconds)
    }

    override fun onStop() {
        super.onStop()
        // Rotating or switching theme recreates the activity; that isn't leaving the app.
        if (!isChangingConfigurations) lock.onBackground()
    }
    private val newIntents = MutableSharedFlow<Intent>(extraBufferCapacity = 4)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!receiveReceipt(intent)) newIntents.tryEmit(intent)
    }

    private fun receiveReceipt(intent: Intent): Boolean {
        if (intent.action != Intent.ACTION_SEND) return false
        sharedReceipt.offer(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Not again after a rotation or when reopened from Recents.
        val reopened = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !reopened) receiveReceipt(intent)
        setContent {
            val prefs by viewModel.appearance.collectAsStateWithLifecycle()
            val dark = isAppInDarkTheme(prefs.themeMode)
            // Keep status/navigation bar icons readable when the in-app theme differs from the system theme.
            DisposableEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            val start by viewModel.startDestination.collectAsStateWithLifecycle()
            val general by viewModel.general.collectAsStateWithLifecycle()
            val locked by lock.locked.collectAsStateWithLifecycle()
            // Hide the app in Recents and block screenshots when asked, and always while locked.
            DisposableEffect(general.hideInRecents, locked) {
                if (general.hideInRecents || locked) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                onDispose {}
            }
            HisaabTheme(themeMode = prefs.themeMode, dynamicColor = prefs.dynamicColor) {
                // Wait for preferences so first-run users don't see Home flash before onboarding.
                val route = start
                if (route == null) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                } else {
                    val receipt by sharedReceipt.waiting.collectAsStateWithLifecycle()
                    HisaabAppShell(
                        startDestination = route,
                        intents = newIntents,
                        appMessages = appMessages,
                        receiptWaiting = receipt != null && !locked,
                    )
                }
                if (locked) LockScreen(onUnlock = { promptUnlock() })
            }
        }
    }

    private fun promptUnlock() {
        Biometrics.prompt(this, "Unlock Hisaab", "Use your fingerprint, face or screen lock", onSuccess = { lock.unlocked() })
    }
}

@HiltViewModel
class MainViewModel @Inject constructor(prefs: UserPreferencesRepository) : ViewModel() {
    /** Read eagerly so onStart can decide about the lock straight away. */
    val general: StateFlow<GeneralPrefs> = prefs.general
        .stateIn(viewModelScope, SharingStarted.Eagerly, runBlocking { prefs.general.first() })

    val appearance: StateFlow<AppearancePrefs> = prefs.appearance
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppearancePrefs())

    /** Decided once per launch; later preference changes don't swap the navigation graph's start. */
    val startDestination: StateFlow<Any?> = prefs.general
        .map<GeneralPrefs, Any?> { if (it.onboardingDone) HomeRoute else OnboardingRoute }
        .take(1)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
}
