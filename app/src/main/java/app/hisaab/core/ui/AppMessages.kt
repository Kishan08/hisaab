package app.hisaab.core.ui

import app.hisaab.di.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** A snackbar shown by the app shell, so it outlives the screen that raised it (e.g. an editor that closes on save). */
data class AppMessage(
    val text: String,
    val actionLabel: String? = null,
    /** Runs in the application scope, so it finishes even if the user navigates away. */
    val action: (suspend () -> Unit)? = null,
)

@Singleton
class AppMessages @Inject constructor(@ApplicationScope private val scope: CoroutineScope) {
    private val _messages = MutableSharedFlow<AppMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<AppMessage> = _messages.asSharedFlow()

    fun show(message: AppMessage) {
        _messages.tryEmit(message)
    }

    fun runAction(message: AppMessage) {
        val action = message.action ?: return
        scope.launch { action() }
    }
}
