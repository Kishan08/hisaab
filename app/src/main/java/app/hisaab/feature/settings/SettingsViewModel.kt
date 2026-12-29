package app.hisaab.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.hisaab.core.model.AppearancePrefs
import app.hisaab.core.model.GeneralPrefs
import app.hisaab.core.model.ThemeMode
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.notifications.Notifier
import app.hisaab.schedule.MonthlyScheduler
import app.hisaab.security.AppLockController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val prefs: UserPreferencesRepository,
    private val scheduler: MonthlyScheduler,
    private val notifier: Notifier,
    private val lock: AppLockController,
) : ViewModel() {

    val appearance: StateFlow<AppearancePrefs> = prefs.appearance
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppearancePrefs())

    val general: StateFlow<GeneralPrefs> = prefs.general
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GeneralPrefs())

    /** Android-level permission; when it's off, the in-app income card still works. */
    fun systemNotificationsAllowed(): Boolean = notifier.hasPermission()

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { prefs.setThemeMode(mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { prefs.setDynamicColor(enabled) }
    }

    fun setNotifications(enabled: Boolean) {
        viewModelScope.launch { prefs.setNotificationsEnabled(enabled) }
    }

    fun setBudgetAlerts(enabled: Boolean) {
        viewModelScope.launch { prefs.setBudgetAlerts(enabled) }
    }

    /** Call only after the user authenticated, so they can't lock themselves out with a lock they can't open. */
    fun setAppLock(enabled: Boolean) {
        if (enabled) lock.enabledNow() else lock.disabled()
        viewModelScope.launch { prefs.setAppLock(enabled, general.value.lockTimeoutSeconds) }
    }

    fun setLockTimeout(seconds: Int) {
        viewModelScope.launch { prefs.setAppLock(general.value.appLock, seconds) }
    }

    fun setHideInRecents(enabled: Boolean) {
        viewModelScope.launch { prefs.setHideInRecents(enabled) }
    }

    /** Saves the reminder day and time and moves the alarm to match. */
    fun setReminder(day: Int, minuteOfDay: Int) {
        viewModelScope.launch {
            prefs.setReminder(day, minuteOfDay)
            scheduler.schedule()
        }
    }
}
