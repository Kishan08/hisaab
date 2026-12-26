package app.hisaab.feature.sms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import app.hisaab.core.designsystem.component.HisaabTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.ui.DetailLine
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.SnapshotValue
import app.hisaab.parser.Direction
import app.hisaab.parser.ParseOutcome
import app.hisaab.parser.ParsedSms
import app.hisaab.parser.RejectReason
import app.hisaab.parser.SmsKind
import app.hisaab.parser.SmsMessage
import app.hisaab.sms.ProcessResult
import app.hisaab.sms.SmsOrigin
import app.hisaab.sms.SmsProcessor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class PasteState(
    val sender: String = "",
    val body: String = "",
    val preview: ParseOutcome? = null,
    val savedId: Long? = null,
    val message: String? = null,
)

@HiltViewModel
class PasteSmsViewModel @Inject constructor(private val processor: SmsProcessor, private val clock: Clock) : ViewModel() {
    val state = SnapshotValue(PasteState())
    private var previewJob: Job? = null

    fun setSender(v: String) { state.update { it.copy(sender = v.take(40)) }; refresh() }
    fun setBody(v: String) { state.update { it.copy(body = v.take(1_000)) }; refresh() }
    fun messageShown() = state.update { it.copy(message = null) }

    private fun message() = SmsMessage(state.value.sender, state.value.body, clock.millis())

    private fun refresh() {
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            delay(250)
            val body = state.value.body
            val preview = if (body.isBlank()) null else processor.preview(message(), SmsOrigin.PASTE)
            state.update { it.copy(preview = preview) }
        }
    }

    fun save() = viewModelScope.launch {
        if (state.value.body.isBlank()) return@launch
        when (val r = processor.process(message(), SmsOrigin.PASTE)) {
            is ProcessResult.Saved -> state.update { it.copy(savedId = r.transactionId) }
            is ProcessResult.Linked -> state.update { it.copy(savedId = r.transactionId) }
            is ProcessResult.Duplicate ->
                if (r.existingTransactionId != null) state.update { it.copy(savedId = r.existingTransactionId, message = "Already recorded") }
                else state.update { it.copy(message = "This message was already checked") }
            is ProcessResult.NotFinancial -> state.update { it.copy(message = reasonText(r.reason)) }
            ProcessResult.Failed -> state.update { it.copy(message = "Couldn't save this transaction") }
        }
    }
}

fun reasonText(reason: RejectReason) = when (reason) {
    RejectReason.PERSONAL_SENDER -> "Messages from personal numbers are skipped"
    RejectReason.UNKNOWN_SENDER -> "Unknown sender and no account number"
    RejectReason.OTP -> "Looks like an OTP, not a transaction"
    RejectReason.PROMOTIONAL -> "Looks like an offer or advert"
    RejectReason.NOT_COMPLETED -> "A reminder, request or upcoming payment, not a completed transaction"
    RejectReason.NO_AMOUNT -> "No amount found"
    RejectReason.NO_DIRECTION -> "Can't tell whether money went out or came in"
}

@Composable
fun PasteSmsScreen(onBack: () -> Unit, onSaved: (Long) -> Unit, viewModel: PasteSmsViewModel = hiltViewModel()) {
    val s = viewModel.state.value
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(s.savedId) { s.savedId?.let(onSaved) }
    LaunchedEffect(s.message) { s.message?.let { snackbar.showSnackbar(it); viewModel.messageShown() } }
    Scaffold(contentWindowInsets = WindowInsets(0), snackbarHost = { SnackbarHost(snackbar) }, topBar = { HisaabTopBar("Paste an SMS", onBack) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            HisaabTextField(
                value = s.body,
                onValueChange = viewModel::setBody,
                label = { Text("Message text") },
                placeholder = { Text("e.g. Sent Rs.486.50 From HDFC Bank A/C *4521 To SWIGGY…") },
                minLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            HisaabTextField(
                value = s.sender,
                onValueChange = viewModel::setSender,
                label = { Text("Sender (optional)") },
                placeholder = { Text("e.g. AD-HDFCBK") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "The text is checked on this phone. If it's added, the text is kept with the transaction.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (val p = s.preview) {
                null -> Unit
                is ParseOutcome.NotFinancial -> HisaabTile(Modifier.fillMaxWidth()) {
                    Text("Not a transaction", style = MaterialTheme.typography.titleMedium)
                    Text(reasonText(p.reason), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                is ParseOutcome.Parsed -> {
                    ParsedPreview(p.sms)
                    Button(onClick = { viewModel.save() }, modifier = Modifier.fillMaxWidth()) { Text("Add transaction") }
                }
            }
        }
    }
}

private val previewTime = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)

@Composable
fun ParsedPreview(p: ParsedSms) {
    HisaabTile(Modifier.fillMaxWidth()) {
        Text("Found", style = MaterialTheme.typography.titleMedium)
        DetailLine("Amount", (if (p.direction == Direction.DEBIT) "-" else "+") + MoneyFormat.format(Money(p.amountMinor), p.currency))
        DetailLine("Type", kindText(p.kind))
        p.merchant?.let { DetailLine(if (p.direction == Direction.DEBIT) "Paid to" else "From", it) }
        if (p.institution != null || p.accountMask != null) {
            DetailLine("Account", listOfNotNull(p.institution, p.accountMask?.let { "••$it" }).joinToString(" "))
        }
        DetailLine("When", Instant.ofEpochMilli(p.occurredAtMillis).atZone(java.time.ZoneId.systemDefault()).format(previewTime))
        p.upiRef?.let { DetailLine("UPI ref", it) }
        DetailLine("Confidence", "${p.confidence}%" + if (p.confidence < SmsProcessor.CONFIDENT) " (you'll be asked to confirm)" else "")
    }
}

fun kindText(kind: SmsKind) = when (kind) {
    SmsKind.SPEND -> "Payment"
    SmsKind.CREDIT -> "Money received"
    SmsKind.SALARY -> "Salary"
    SmsKind.INTEREST -> "Interest"
    SmsKind.REFUND -> "Refund"
    SmsKind.REVERSAL -> "Reversal (not counted)"
    SmsKind.FAILED -> "Failed (not counted)"
    SmsKind.ATM_WITHDRAWAL -> "ATM withdrawal"
    SmsKind.CASH_DEPOSIT -> "Cash deposit"
    SmsKind.CHARGE -> "Bank charge"
}
