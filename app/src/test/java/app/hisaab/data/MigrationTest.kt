package app.hisaab.data

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.SeedCallback
import app.hisaab.data.database.hisaabMigrations
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** Every migration, from the exported schemas in app/schemas, validated by Room against the current entities. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-07T06:30:00Z"), ZoneId.of("Asia/Kolkata"))
    private val name = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        HisaabDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory(),
    )

    @Test fun `version 1 upgrades to the latest and keeps data`() = runTest {
        helper.createDatabase(name, 1).use { db ->
            SeedCallback.seed(db, clock.millis()) // the v1 seed used the same tables
            db.execSQL("DELETE FROM merchant_rules WHERE priority < 0") // v1 had no shop-word rules
            db.execSQL("UPDATE merchant_rules SET origin = 'LEARNED', category_id = ${DefaultSeed.RENT} WHERE pattern = 'swiggy'")
            db.execSQL(
                "INSERT INTO sms_log (sender, received_at, fingerprint, parse_result, template_id) VALUES ('HDFCBK', 1, 'abc', 'PARSED', 'hdfc')",
            )
        }
        helper.runMigrationsAndValidate(name, LATEST, true, *hisaabMigrations(clock)).use { db ->
            db.query("SELECT body, reject_reason FROM sms_log WHERE fingerprint = 'abc'").use { c ->
                c.moveToFirst()
                assertNull(c.getString(0))
                assertNull(c.getString(1))
            }
            db.query("SELECT origin, category_id FROM merchant_rules WHERE pattern = 'swiggy'").use { c ->
                c.moveToFirst()
                assertEquals("LEARNED", c.getString(0))
                assertEquals(DefaultSeed.RENT, c.getLong(1))
            }
            db.query("SELECT COUNT(*) FROM merchant_rules").use { c ->
                c.moveToFirst()
                assertEquals(DefaultSeed.rules.size, c.getInt(0))
            }
        }
        // And Room opens the migrated file with the real builder.
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val room = Room.databaseBuilder(context, HisaabDatabase::class.java, name)
            .addMigrations(*hisaabMigrations(clock))
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals(0, room.smsLogDao().allStored().size) // the old row has no text yet
            assertEquals(1, room.smsLogDao().countMissingBodies())
        } finally {
            room.close()
        }
    }

    @Test fun `version 3 to 4 adds groups and keeps transactions ungrouped`() = runTest {
        helper.createDatabase(name, 3).use { db ->
            SeedCallback.seed(db, clock.millis())
            db.execSQL(
                "INSERT INTO transactions (type, detail, amount_minor, currency, category_id, payment_method, occurred_at, zone_id, " +
                    "attributed_month, source, status, created_at, updated_at) VALUES ('EXPENSE', 'OTHER', 48600, 'INR', " +
                    "${DefaultSeed.FOOD}, 'UPI', 1, 'Asia/Kolkata', '2026-11', 'MANUAL', 'VERIFIED', 1, 1)",
            )
        }
        helper.runMigrationsAndValidate(name, 4, true, *hisaabMigrations(clock)).use { db ->
            db.query("SELECT group_id FROM transactions").use { c ->
                c.moveToFirst()
                assertTrue(c.isNull(0))
            }
            // Deleting a group ungroups its transactions instead of failing or deleting them.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("INSERT INTO txn_groups (name, icon, color, is_archived, sort_order, created_at) VALUES ('DMart', 'folder', 'BLUE', 0, 1, 1)")
            db.execSQL("UPDATE transactions SET group_id = (SELECT id FROM txn_groups WHERE name = 'dmart')") // NOCASE
            db.query("SELECT COUNT(*) FROM transactions WHERE group_id IS NOT NULL").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
            db.execSQL("DELETE FROM txn_groups")
            db.query("SELECT COUNT(*), COUNT(group_id) FROM transactions").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
                assertEquals(0, c.getInt(1))
            }
        }
    }

    private companion object {
        const val LATEST = 4
    }
}
