package app.hisaab.feature.sms

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.hisaab.sms.BatchKind
import app.hisaab.sms.BatchState
import app.hisaab.sms.SmsPermissions

/** SMS permission state that refreshes when the user comes back from system settings. */
class SmsPermissionState(val granted: Boolean, val permanentlyDenied: Boolean, val request: () -> Unit, val openSettings: () -> Unit)

@Composable
fun rememberSmsPermission(onResult: (Boolean) -> Unit = {}): SmsPermissionState {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(SmsPermissions.canRead(context) && SmsPermissions.canReceive(context)) }
    var permanentlyDenied by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        granted = SmsPermissions.canRead(context) && SmsPermissions.canReceive(context)
        if (granted) permanentlyDenied = false
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        granted = result.values.all { it } && result.isNotEmpty()
        val activity = context.findActivity()
        // Denied and the system won't ask again: only the app settings page can turn it on now.
        permanentlyDenied = !granted && activity != null && SmsPermissions.ALL.none { activity.shouldShowRequestPermissionRationale(it) }
        onResult(granted)
    }
    return SmsPermissionState(
        granted = granted,
        permanentlyDenied = permanentlyDenied,
        request = { launcher.launch(SmsPermissions.ALL) },
        openSettings = { context.openAppSettings() },
    )
}

fun Context.openAppSettings() {
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private val BatchKind.label get() = when (this) {
    BatchKind.INBOX -> "Scanning messages"
    BatchKind.XML -> "Importing SMS backup"
    BatchKind.CSV -> "Importing CSV"
    BatchKind.FILL_TEXT -> "Matching messages"
}

/** Progress and result of a scan or import. Nothing when idle. */
@Composable
fun BatchStatus(state: BatchState, onDismiss: () -> Unit, onReview: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    when (state) {
        BatchState.Idle -> Unit
        is BatchState.Running -> Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "${state.kind.label}… ${state.done}${state.total?.let { " of $it" }.orEmpty()}",
                style = MaterialTheme.typography.bodyMedium,
            )
            val total = state.total
            if (total != null && total > 0) LinearProgressIndicator(progress = { state.done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        is BatchState.Done -> Column(modifier.fillMaxWidth()) {
            val s = state.summary
            Text(
                when {
                    state.kind == BatchKind.FILL_TEXT ->
                        if (s.textAdded == 0) "Checked ${s.checked} messages. No text to add."
                        else "Added the text of ${s.textAdded} ${if (s.textAdded == 1) "message" else "messages"}."
                    s.saved == 0 -> "Checked ${s.checked} messages. No new transactions."
                    else -> "Added ${s.saved} ${if (s.saved == 1) "transaction" else "transactions"} from ${s.checked} messages."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            val extra = listOfNotNull(
                if (s.unconfirmed > 0) "${s.unconfirmed} need confirming" else null,
                if (s.alreadyRecorded > 0) "${s.alreadyRecorded} already recorded" else null,
            )
            if (extra.isNotEmpty()) {
                Text(extra.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            androidx.compose.foundation.layout.Row {
                if (s.unconfirmed > 0 && onReview != null) TextButton(onClick = onReview) { Text("Review now") }
                TextButton(onClick = onDismiss) { Text("OK") }
            }
        }
        is BatchState.Failed -> Column(modifier.fillMaxWidth()) {
            Text(state.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            TextButton(onClick = onDismiss) { Text("OK") }
        }
    }
}

