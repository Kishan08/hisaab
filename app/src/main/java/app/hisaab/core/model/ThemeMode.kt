package app.hisaab.core.model

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppearancePrefs(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
)

/** Non-appearance settings. Defaults are what a fresh install uses. */
data class GeneralPrefs(
    val currency: String = MoneyFormat.DEFAULT_CURRENCY,
    val onboardingDone: Boolean = false,
    val smsMonitoring: Boolean = false,
    val notificationsEnabled: Boolean = true,
    /** Day of month (1–28) and local time for the income reminder. */
    val reminderDay: Int = 1,
    val reminderMinuteOfDay: Int = 9 * 60,
    val appLock: Boolean = false,
    val lockTimeoutSeconds: Int = 60,
    val lastInboxScanMillis: Long? = null,
    /** Blank the app in Recents and block screenshots (FLAG_SECURE). */
    val hideInRecents: Boolean = false,
    /** Notify when a budget is almost used or reached. */
    val budgetAlerts: Boolean = true,
)
