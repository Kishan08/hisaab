package app.hisaab.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.hisaab.core.model.Money
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnType
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.SeedCallback
import org.junit.After
import org.junit.Before
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** In-memory Room database with the real seed callback, run on the JVM through Robolectric. */
abstract class DbTest {
    protected val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    protected val now: Instant = Instant.parse("2026-11-07T06:30:00Z")
    protected val clock: Clock = Clock.fixed(now, zone)
    protected lateinit var db: HisaabDatabase

    @Before fun openDb() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, HisaabDatabase::class.java)
            .addCallback(SeedCallback(clock))
            .allowMainThreadQueries()
            .build()
    }

    @After fun closeDb() = db.close()

    protected fun expense(
        amount: Long = 48_600,
        at: Instant = now,
        categoryId: Long? = DefaultSeed.FOOD,
        accountId: Long? = null,
        type: TxnType = TxnType.EXPENSE,
    ) = Transaction(
        type = type,
        amount = Money(amount),
        categoryId = categoryId,
        accountId = accountId,
        merchant = "Swiggy",
        occurredAt = at,
        zoneId = zone,
    )
}
