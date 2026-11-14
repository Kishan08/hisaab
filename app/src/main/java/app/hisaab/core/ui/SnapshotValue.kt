package app.hisaab.core.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.Flow

/**
 * View-model state that text fields read and write. It must be Compose snapshot state, not a StateFlow:
 * a flow is collected asynchronously, so fast typing reads a stale value and drops or reorders characters
 * (seen on device: typing "486.50" saved "4806").
 */
class SnapshotValue<T>(initial: T) {
    var value: T by mutableStateOf(initial)

    fun update(transform: (T) -> T) {
        // Snapshot writes are atomic per assignment; view models call this from the main thread.
        value = transform(value)
    }

    fun asFlow(): Flow<T> = snapshotFlow { value }
}
