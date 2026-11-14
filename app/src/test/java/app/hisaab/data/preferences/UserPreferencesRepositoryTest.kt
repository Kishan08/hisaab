package app.hisaab.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.hisaab.core.model.GeneralPrefs
import app.hisaab.core.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Uses an in-memory DataStore: the file-backed one can't replace its file on the desktop JVM on Windows
 * (a host limitation, not an Android one). This still exercises all of the repository's key/default logic.
 */
class UserPreferencesRepositoryTest {

    private class InMemoryDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        private val lock = Mutex()
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            lock.withLock { transform(state.value).also { state.value = it } }
    }

    private fun repo() = UserPreferencesRepository(InMemoryDataStore())

    @Test fun `fresh install uses defaults`() = runTest {
        val r = repo()
        assertEquals(ThemeMode.SYSTEM, r.appearance.first().themeMode)
        assertEquals(GeneralPrefs(), r.general.first())
    }

    @Test fun `values round trip`() = runTest {
        val r = repo()
        r.setThemeMode(ThemeMode.DARK)
        r.setReminder(day = 5, minuteOfDay = 8 * 60 + 30)
        r.setSmsMonitoring(true)
        r.setLastInboxScan(1234L)
        assertEquals(ThemeMode.DARK, r.appearance.first().themeMode)
        val g = r.general.first()
        assertEquals(5, g.reminderDay)
        assertEquals(510, g.reminderMinuteOfDay)
        assertTrue(g.smsMonitoring)
        assertEquals(1234L, g.lastInboxScanMillis)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `reminder day must exist in every month`() = runTest {
        repo().setReminder(day = 31, minuteOfDay = 0)
    }
}
