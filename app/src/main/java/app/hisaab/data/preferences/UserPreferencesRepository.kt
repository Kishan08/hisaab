package app.hisaab.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.hisaab.core.model.AppearancePrefs
import app.hisaab.core.model.GeneralPrefs
import app.hisaab.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserPreferencesRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    private val data: Flow<Preferences> = dataStore.data
        // Unreadable settings fall back to defaults, except the app lock: failing open would unlock the app.
        .catch { e -> if (e is IOException) emit(emptyPreferences().toMutablePreferences().apply { this[APP_LOCK] = true }) else throw e }

    val appearance: Flow<AppearancePrefs> = data.map { p ->
        AppearancePrefs(
            themeMode = p[THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
            dynamicColor = p[DYNAMIC_COLOR] ?: false,
        )
    }.distinctUntilChanged()

    val general: Flow<GeneralPrefs> = data.map { p ->
        val d = GeneralPrefs()
        GeneralPrefs(
            currency = p[CURRENCY] ?: d.currency,
            onboardingDone = p[ONBOARDING_DONE] ?: d.onboardingDone,
            smsMonitoring = p[SMS_MONITORING] ?: d.smsMonitoring,
            notificationsEnabled = p[NOTIFICATIONS] ?: d.notificationsEnabled,
            reminderDay = (p[REMINDER_DAY] ?: d.reminderDay).coerceIn(1, 28),
            reminderMinuteOfDay = (p[REMINDER_MINUTE] ?: d.reminderMinuteOfDay).coerceIn(0, 24 * 60 - 1),
            appLock = p[APP_LOCK] ?: d.appLock,
            lockTimeoutSeconds = (p[LOCK_TIMEOUT] ?: d.lockTimeoutSeconds).coerceAtLeast(0),
            lastInboxScanMillis = p[LAST_INBOX_SCAN],
            hideInRecents = p[HIDE_IN_RECENTS] ?: d.hideInRecents,
            budgetAlerts = p[BUDGET_ALERTS] ?: d.budgetAlerts,
        )
    }.distinctUntilChanged()

    suspend fun setThemeMode(mode: ThemeMode) = dataStore.edit { it[THEME_MODE] = mode.name }
    suspend fun setDynamicColor(enabled: Boolean) = dataStore.edit { it[DYNAMIC_COLOR] = enabled }
    suspend fun setCurrency(code: String) = dataStore.edit { it[CURRENCY] = code }
    suspend fun setOnboardingDone(done: Boolean) = dataStore.edit { it[ONBOARDING_DONE] = done }
    suspend fun setSmsMonitoring(enabled: Boolean) = dataStore.edit { it[SMS_MONITORING] = enabled }
    suspend fun setNotificationsEnabled(enabled: Boolean) = dataStore.edit { it[NOTIFICATIONS] = enabled }

    suspend fun setBudgetAlerts(enabled: Boolean) = dataStore.edit { it[BUDGET_ALERTS] = enabled }

    suspend fun setReminder(day: Int, minuteOfDay: Int) {
        require(day in 1..28) { "Reminder day must be 1–28 so it exists in every month" }
        require(minuteOfDay in 0 until 24 * 60)
        dataStore.edit {
            it[REMINDER_DAY] = day
            it[REMINDER_MINUTE] = minuteOfDay
        }
    }

    suspend fun setAppLock(enabled: Boolean, timeoutSeconds: Int) = dataStore.edit {
        it[APP_LOCK] = enabled
        it[LOCK_TIMEOUT] = timeoutSeconds.coerceAtLeast(0)
    }

    suspend fun setHideInRecents(enabled: Boolean) = dataStore.edit { it[HIDE_IN_RECENTS] = enabled }

    suspend fun setLastInboxScan(millis: Long) = dataStore.edit { it[LAST_INBOX_SCAN] = millis }

    private companion object {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val CURRENCY = stringPreferencesKey("currency")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val SMS_MONITORING = booleanPreferencesKey("sms_monitoring")
        val NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
        val REMINDER_DAY = intPreferencesKey("reminder_day")
        val REMINDER_MINUTE = intPreferencesKey("reminder_minute_of_day")
        val APP_LOCK = booleanPreferencesKey("app_lock")
        val LOCK_TIMEOUT = intPreferencesKey("lock_timeout_seconds")
        val LAST_INBOX_SCAN = longPreferencesKey("last_inbox_scan")
        val HIDE_IN_RECENTS = booleanPreferencesKey("hide_in_recents")
        val BUDGET_ALERTS = booleanPreferencesKey("budget_alerts")
    }
}
