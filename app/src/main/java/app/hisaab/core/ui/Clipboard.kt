package app.hisaab.core.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

/**
 * Copies bank SMS text marked as sensitive, so Android 13+ hides it from the clipboard preview and keyboard
 * suggestions (it can hold amounts and account numbers).
 */
fun copySensitive(context: Context, text: String) {
    val clip = ClipData.newPlainText("SMS", text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}
