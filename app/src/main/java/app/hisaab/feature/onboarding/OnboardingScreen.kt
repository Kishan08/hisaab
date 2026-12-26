package app.hisaab.feature.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.IconBadge
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.feature.sms.BatchStatus
import app.hisaab.feature.sms.rememberSmsPermission
import app.hisaab.sms.BatchState
import app.hisaab.sms.SmsBatchRunner
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class OnboardingViewModel @Inject constructor(
    private val prefs: UserPreferencesRepository,
    private val batch: SmsBatchRunner,
) : ViewModel() {
    val batchState: StateFlow<BatchState> = batch.state

    fun smsAllowed() = viewModelScope.launch {
        prefs.setSmsMonitoring(true)
        batch.scanInbox()
    }

    fun smsSkipped() = viewModelScope.launch { prefs.setSmsMonitoring(false) }

    fun finish(onDone: () -> Unit) = viewModelScope.launch {
        prefs.setOnboardingDone(true)
        if (batch.state.value !is BatchState.Running) batch.reset()
        onDone()
    }
}

private enum class Step { WELCOME, PRIVACY, SMS, NOTIFICATIONS, READY }

@Composable
fun OnboardingScreen(onFinished: () -> Unit, onReview: () -> Unit, viewModel: OnboardingViewModel = hiltViewModel()) {
    var stepIndex by rememberSaveable { mutableIntStateOf(0) }
    val steps = Step.entries.filter { it != Step.NOTIFICATIONS || Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU }
    val step = steps[stepIndex.coerceIn(0, steps.lastIndex)]
    val next = { stepIndex = (stepIndex + 1).coerceAtMost(steps.lastIndex) }
    val batch by viewModel.batchState.collectAsStateWithLifecycle()
    val sms = rememberSmsPermission { granted -> if (granted) viewModel.smsAllowed() else viewModel.smsSkipped(); next() }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { next() }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(32.dp))
        when (step) {
            Step.WELCOME -> {
                Page(Icons.Outlined.Savings, "Welcome to Hisaab", "Track what you spend and earn, see where your money goes, and keep it all on your phone.")
                Button(onClick = next, modifier = Modifier.fillMaxWidth()) { Text("Get started") }
            }
            Step.PRIVACY -> {
                Page(Icons.Outlined.CloudOff, "Your data stays here", null)
                Bullet("No internet permission. Hisaab can't send your data anywhere.")
                Bullet("No accounts, ads or tracking.")
                Bullet("Everything is stored on this phone.")
                Button(onClick = next, modifier = Modifier.fillMaxWidth()) { Text("Continue") }
            }
            Step.SMS -> {
                Page(Icons.Outlined.Sms, "Detect spending from bank SMS", "Hisaab can read the payment alerts your bank already sends you and record them automatically.")
                Bullet("Only bank and payment messages are used. Messages from personal numbers are skipped.")
                Bullet("Bank messages are kept in Hisaab's encrypted database so you can check them later. OTPs and offers are not.")
                Bullet("When Hisaab isn't sure, it asks you before counting anything.")
                Bullet("Hisaab can't delete, change or send messages.")
                if (sms.granted) {
                    Button(onClick = { viewModel.smsAllowed(); next() }, modifier = Modifier.fillMaxWidth()) { Text("Continue with SMS detection") }
                } else {
                    Button(onClick = sms.request, modifier = Modifier.fillMaxWidth()) { Text("Allow SMS access") }
                }
                OutlinedButton(onClick = { viewModel.smsSkipped(); next() }, modifier = Modifier.fillMaxWidth()) { Text("Use without SMS") }
                Text(
                    "Without SMS access you can add transactions yourself, paste a message or import an SMS backup. You can change this later in More › Bank SMS.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Step.NOTIFICATIONS -> {
                Page(Icons.Outlined.Notifications, "Stay in the loop", "Get a notification when a transaction is found, with buttons to confirm it right away.")
                Button(
                    onClick = { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) else next() },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Allow notifications") }
                OutlinedButton(onClick = next, modifier = Modifier.fillMaxWidth()) { Text("Not now") }
            }
            Step.READY -> {
                Page(Icons.Outlined.CheckCircle, "You're all set", if (sms.granted) "Hisaab is checking your recent messages for transactions." else "Tap + on the home screen to record your first expense.")
                BatchStatus(batch, onDismiss = {}, onReview = null)
                val s = (batch as? BatchState.Done)?.summary
                if (s != null && s.unconfirmed > 0) {
                    Button(onClick = { viewModel.finish(onReview) }, modifier = Modifier.fillMaxWidth()) { Text("Review ${s.unconfirmed} to confirm") }
                    OutlinedButton(onClick = { viewModel.finish(onFinished) }, modifier = Modifier.fillMaxWidth()) { Text("Later") }
                } else {
                    // The scan keeps running in the background if the user moves on.
                    Button(onClick = { viewModel.finish(onFinished) }, modifier = Modifier.fillMaxWidth()) { Text("Go to Hisaab") }
                }
            }
        }
    }
}

@Composable
private fun Page(icon: ImageVector, title: String, message: String?) {
    IconBadge(icon, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, size = 72)
    Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
    if (message != null) Text(message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Bullet(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
