package app.hisaab.di

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.CallSuper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Hilt injects @AndroidEntryPoint receivers in a generated onReceive that subclasses must call. Kotlin will not
 * compile super.onReceive() on the abstract framework method, so this gives it a concrete one to call.
 */
abstract class HiltBroadcastReceiver : BroadcastReceiver() {
    @CallSuper
    override fun onReceive(context: Context, intent: Intent) = Unit

    /**
     * Runs [work] after onReceive returns (goAsync). A failure is logged and swallowed: it must not crash the app
     * from a background broadcast, and the receiver must always be finished.
     */
    protected fun launchAsync(scope: CoroutineScope, work: suspend () -> Unit) {
        val pending = goAsync()
        scope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logFailure(javaClass.simpleName, e)
            } finally {
                pending.finish()
            }
        }
    }
}

/** Only the exception type is logged: messages can carry SMS text, amounts or account numbers. */
internal fun logFailure(where: String, e: Throwable) {
    Log.w("Hisaab", "$where failed: ${e.javaClass.name}")
}
