package app.hisaab.feature.settings

import android.os.Build
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.CurrencyRupee
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.fragment.app.FragmentActivity
import app.hisaab.security.AppLockPolicy
import app.hisaab.security.Biometrics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.hisaab.core.ui.TimePickDialog
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hisaab.BuildConfig
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.component.IconBadge
import app.hisaab.core.designsystem.component.ScreenTitle
import app.hisaab.core.designsystem.theme.CategoryTone
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.model.AppearancePrefs
import app.hisaab.core.model.GeneralPrefs
import app.hisaab.core.model.ThemeMode

@Composable
fun SettingsScreen(
    onCategories: () -> Unit,
    onAccounts: () -> Unit,
    onSms: () -> Unit,
    onBackup: () -> Unit,
    onAbout: () -> Unit,
    onMerchantRules: () -> Unit = {},
    onGroups: () -> Unit = {},
    onRecurring: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val prefs by viewModel.appearance.collectAsStateWithLifecycle()
    val general by viewModel.general.collectAsStateWithLifecycle()
    SettingsContent(
        prefs = prefs,
        general = general,
        systemNotifications = viewModel.systemNotificationsAllowed(),
        onNotifications = viewModel::setNotifications,
        onReminder = viewModel::setReminder,
        onCategories = onCategories,
        onGroups = onGroups,
        onRecurring = onRecurring,
        onMerchantRules = onMerchantRules,
        onAccounts = onAccounts,
        onSms = onSms,
        onBackup = onBackup,
        onAbout = onAbout,
        security = {
            SecurityTile(general, viewModel::setAppLock, viewModel::setLockTimeout, viewModel::setHideInRecents)
        },
        onThemeMode = viewModel::setThemeMode,
        onDynamicColor = viewModel::setDynamicColor,
    )
}

@Composable
private fun SettingsContent(
    prefs: AppearancePrefs,
    general: GeneralPrefs,
    systemNotifications: Boolean,
    onNotifications: (Boolean) -> Unit,
    onReminder: (day: Int, minuteOfDay: Int) -> Unit,
    onCategories: () -> Unit,
    onGroups: () -> Unit,
    onRecurring: () -> Unit,
    onMerchantRules: () -> Unit,
    onAccounts: () -> Unit,
    onSms: () -> Unit,
    onBackup: () -> Unit,
    onAbout: () -> Unit,
    security: @Composable () -> Unit,
    onThemeMode: (ThemeMode) -> Unit,
    onDynamicColor: (Boolean) -> Unit,
) {
    val tones = HisaabThemeExt.colors
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
    ) {
        ScreenTitle("Settings", modifier = Modifier.padding(top = 8.dp))
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HisaabTile(Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 6.dp)) {
                NavRow(Icons.Outlined.Category, CategoryTone.ORANGE, "Categories", "Add, rename, archive or merge", onCategories)
                NavRow(Icons.Outlined.Folder, CategoryTone.BLUE, "Groups", "Keep a shopping trip or a card bill together", onGroups)
                NavRow(Icons.Outlined.EventRepeat, CategoryTone.GREEN, "Recurring", "EMI, SIP, rent, salary: logged every month", onRecurring)
                NavRow(Icons.Outlined.Storefront, CategoryTone.PINK, "Merchant rules", "Which category each shop goes to, and its name", onMerchantRules)
                NavRow(Icons.Outlined.AccountBalance, CategoryTone.BLUE, "Accounts", "Banks, cards, wallets and cash", onAccounts)
                NavRow(Icons.Outlined.Sms, CategoryTone.GREEN, "SMS detection", "Bank SMS, paste, import, custom rules", onSms)
                NavRow(Icons.Outlined.Backup, CategoryTone.TEAL, "Backup & export", "Back up, restore, export to CSV", onBackup)
            }

            HisaabTile(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val t = tones.tone(CategoryTone.VIOLET)
                    IconBadge(Icons.Outlined.Palette, t.container, t.content, size = 40)
                    Text("Appearance", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    "Theme",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                )
                val modes = listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    modes.forEachIndexed { i, (mode, label) ->
                        SegmentedButton(
                            selected = prefs.themeMode == mode,
                            onClick = { onThemeMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                        ) { Text(label) }
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                            .toggleable(value = prefs.dynamicColor, role = Role.Switch, onValueChange = onDynamicColor),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text("Wallpaper colours", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Use your wallpaper colours instead of the Hisaab palette",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = prefs.dynamicColor, onCheckedChange = null)
                    }
                }
            }

            RemindersTile(general, systemNotifications, onNotifications, onReminder)

            security()

            HisaabTile(Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 6.dp)) {
                NavRow(Icons.Outlined.CurrencyRupee, CategoryTone.YELLOW, "Currency", "Indian rupee (₹). Amounts are stored with their currency, so others can be added later.", onClick = null)
                NavRow(Icons.Outlined.Info, CategoryTone.SLATE, "Privacy & about", "What Hisaab stores, permissions, licences", onAbout)
            }

            Text(
                "Hisaab ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun NavRow(icon: ImageVector, tone: CategoryTone, title: String, subtitle: String, onClick: (() -> Unit)?) {
    val t = HisaabThemeExt.colors.tone(tone)
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(icon, t.container, t.content, size = 40)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onClick != null) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RemindersTile(
    general: GeneralPrefs,
    systemNotifications: Boolean,
    onNotifications: (Boolean) -> Unit,
    onReminder: (day: Int, minuteOfDay: Int) -> Unit,
) {
    var pickTime by remember { mutableStateOf(false) }
    var pickDay by remember { mutableStateOf(false) }
    val time = LocalTime.of(general.reminderMinuteOfDay / 60, general.reminderMinuteOfDay % 60)
    HisaabTile(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val t = HisaabThemeExt.colors.tone(CategoryTone.BLUE)
            IconBadge(Icons.Outlined.NotificationsNone, t.container, t.content, size = 40)
            Text("Reminders & notifications", style = MaterialTheme.typography.titleMedium)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .toggleable(value = general.notificationsEnabled, role = Role.Switch, onValueChange = onNotifications),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text("Notifications", style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (systemNotifications) "Detected transactions, income reminder, monthly report"
                    else "Notifications are turned off for Hisaab in Android settings. The home screen card still reminds you.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = general.notificationsEnabled, onCheckedChange = null)
        }
        Text(
            "Income reminder",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
        )
        Text(
            "If a month has no income yet, you get a reminder on this day. It isn't shown once income is added.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                OutlinedButton(onClick = { pickDay = true }, modifier = Modifier.fillMaxWidth()) { Text("Day ${general.reminderDay}") }
                DropdownMenu(expanded = pickDay, onDismissRequest = { pickDay = false }, modifier = Modifier.heightIn(max = 320.dp)) {
                    (1..28).forEach { d ->
                        DropdownMenuItem(text = { Text(if (d == 1) "1 (start of month)" else d.toString()) }, onClick = {
                            pickDay = false
                            onReminder(d, general.reminderMinuteOfDay)
                        })
                    }
                }
            }
            OutlinedButton(onClick = { pickTime = true }, modifier = Modifier.weight(1f)) {
                Text(time.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)))
            }
        }
        Text(
            "Monthly reports are made on the 1st at the same time.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
    if (pickTime) {
        TimePickDialog(time, onPick = { t ->
            pickTime = false
            onReminder(general.reminderDay, t.hour * 60 + t.minute)
        }, onDismiss = { pickTime = false })
    }
}

@Composable
private fun SecurityTile(
    general: GeneralPrefs,
    onAppLock: (Boolean) -> Unit,
    onTimeout: (Int) -> Unit,
    onHideInRecents: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    var error by remember { mutableStateOf<String?>(null) }
    HisaabTile(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val t = HisaabThemeExt.colors.tone(CategoryTone.GREEN)
            IconBadge(Icons.Outlined.Shield, t.container, t.content, size = 40)
            Text("Security", style = MaterialTheme.typography.titleMedium)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .toggleable(value = general.appLock, role = Role.Switch, onValueChange = { want ->
                    error = null
                    if (activity == null) return@toggleable
                    if (want && !Biometrics.available(context)) {
                        error = "Set up a screen lock or fingerprint in Android settings first."
                        return@toggleable
                    }
                    // Confirm with the phone's lock both ways, so nobody else can turn it off either.
                    Biometrics.prompt(
                        activity,
                        if (want) "Turn on app lock" else "Turn off app lock",
                        null,
                        onSuccess = { onAppLock(want) },
                        onFail = { msg -> error = msg },
                    )
                }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text("App lock", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Ask for your fingerprint, face or screen lock when opening Hisaab",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = general.appLock, onCheckedChange = null)
        }
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (general.appLock) {
            Text(
                "Lock after leaving the app for",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 8.dp),
            )
            // Two per row with large text, so "At once" isn't cut off.
            val rows = AppLockPolicy.TIMEOUTS.let { if (LocalDensity.current.fontScale > 1.3f) it.chunked(2) else listOf(it) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                rows.forEach { options ->
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        options.forEachIndexed { i, sec ->
                            SegmentedButton(
                                selected = general.lockTimeoutSeconds == sec,
                                onClick = { onTimeout(sec) },
                                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                                icon = {},
                            ) { Text(if (sec == 0) "At once" else "${sec / 60} min", style = MaterialTheme.typography.labelMedium, maxLines = 1) }
                        }
                    }
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
                .toggleable(value = general.hideInRecents, role = Role.Switch, onValueChange = onHideInRecents),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                Text("Hide in recent apps", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Blank preview in Recents, and screenshots are blocked",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = general.hideInRecents, onCheckedChange = null)
        }
    }
}
