package app.hisaab.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.hisaab.BuildConfig
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.ui.HisaabTopBar

private val sections = listOf(
    "Your data stays on this phone" to listOf(
        "Hisaab has no internet permission, so it can't send anything anywhere. There are no accounts, ads, analytics or tracking.",
        "Everything is kept in a database on this phone, encrypted with SQLCipher (AES-256). Its key is protected by Android Keystore and can't be copied off the phone.",
        "Backups are files you create and keep yourself. You can protect them with a password (AES-256-GCM).",
    ),
    "SMS" to listOf(
        "With your permission, Hisaab reads bank SMS to find transactions. It can't send, change or delete messages.",
        "The text of bank messages is kept in the encrypted database: ones that became transactions and ones Hisaab couldn't read. You can view, export or delete it in Settings › SMS detection › Bank messages.",
        "OTPs, offers and messages from personal numbers are never kept. Message text is never logged, and goes into a backup only if the backup has a password.",
        "Only the last 4 digits of account and card numbers are kept.",
    ),
    "Receipts" to listOf(
        "Receipts are read on this phone, by a model built into Hisaab. The image and its text are never kept or logged; only the details you save are.",
        "Photos are taken by your camera app and deleted once read, so Hisaab needs no camera or storage permission.",
    ),
    "Permissions" to listOf(
        "Read and receive SMS: to detect transactions (optional; manual entry and paste work without it).",
        "Notifications: detected transactions, the income reminder and monthly reports (optional).",
        "Run at startup: to set the monthly reminder again after the phone restarts.",
    ),
    "App lock" to listOf(
        "App lock uses your phone's own fingerprint, face or screen lock. Hisaab never sees or stores them.",
    ),
)

private val licences = listOf(
    "AndroidX, Jetpack Compose, Room, DataStore, Biometric" to "Apache License 2.0, © The Android Open Source Project",
    "Kotlin, kotlinx.coroutines, kotlinx.serialization" to "Apache License 2.0, © JetBrains s.r.o.",
    "Dagger Hilt" to "Apache License 2.0, © The Dagger Authors",
    "SQLCipher for Android" to "BSD-style licence, © Zetetic LLC",
    "ONNX Runtime" to "MIT License, © Microsoft Corporation",
    "PP-OCRv5 text recognition models" to "Apache License 2.0, © PaddlePaddle Authors",
)

@Composable
fun AboutScreen(onBack: () -> Unit) {
    Scaffold(topBar = { HisaabTopBar("Privacy & about", onBack) }, containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            sections.forEach { (title, lines) ->
                HisaabTile(Modifier.fillMaxWidth()) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp)) }
                }
            }
            HisaabTile(Modifier.fillMaxWidth()) {
                Text("Open-source licences", style = MaterialTheme.typography.titleMedium)
                licences.forEach { (name, licence) ->
                    Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 10.dp))
                    Text(licence, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                "Hisaab ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}
