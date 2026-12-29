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
            seedBeforeV5(db)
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
            seedBeforeV5(db)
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

    @Test fun `version 4 to 5 adds recurring, new categories and rules, and re-files fruit and vegetable words`() = runTest {
        helper.createDatabase(name, 4).use { db ->
            seedBeforeV5(db)
            // The user already made their own "Insurance" and deleted the built-in Bills category (and its rules).
            db.execSQL("INSERT INTO categories (name, kind, parent_id, icon, color, is_default, is_archived, sort_order, created_at) VALUES ('insurance', 'EXPENSE', NULL, 'category', 'BLUE', 0, 0, 50, 1)")
            db.execSQL("DELETE FROM merchant_rules WHERE category_id = ${DefaultSeed.BILLS}")
            db.execSQL("INSERT INTO categories (name, kind, parent_id, icon, color, is_default, is_archived, sort_order, created_at) VALUES ('investments', 'EXPENSE', NULL, 'category', 'GREEN', 0, 0, 51, 1)")
            db.execSQL("DELETE FROM categories WHERE id = ${DefaultSeed.BILLS}")
            // A fruit word the user moved stays where they put it.
            db.execSQL("UPDATE merchant_rules SET origin = 'USER', category_id = ${DefaultSeed.FOOD} WHERE pattern = 'fruits'")
            db.execSQL(
                "INSERT INTO transactions (type, detail, amount_minor, currency, category_id, payment_method, occurred_at, zone_id, " +
                    "attributed_month, source, status, created_at, updated_at) VALUES ('EXPENSE', 'OTHER', 48600, 'INR', " +
                    "${DefaultSeed.FOOD}, 'UPI', 1, 'Asia/Kolkata', '2026-11', 'MANUAL', 'VERIFIED', 1, 1)",
            )
        }
        helper.runMigrationsAndValidate(name, 5, true, *hisaabMigrations(clock)).use { db ->
            fun count(sql: String) = db.query(sql).use { c -> c.moveToFirst(); c.getInt(0) }
            assertEquals(1, count("SELECT COUNT(*) FROM transactions WHERE recurring_rule_id IS NULL AND duplicate_of_id IS NULL"))
            // New subcategories under Groceries; none under the deleted Bills; the user's Insurance isn't doubled.
            assertEquals(1, count("SELECT COUNT(*) FROM categories WHERE id = ${DefaultSeed.FRUITS} AND parent_id = ${DefaultSeed.GROCERIES}"))
            assertEquals(1, count("SELECT COUNT(*) FROM categories WHERE id = ${DefaultSeed.VEGETABLES} AND parent_id = ${DefaultSeed.GROCERIES}"))
            assertEquals(0, count("SELECT COUNT(*) FROM categories WHERE parent_id = ${DefaultSeed.BILLS}"))
            assertEquals(1, count("SELECT COUNT(*) FROM categories WHERE name = 'Insurance' COLLATE NOCASE AND parent_id IS NULL"))
            // The user's own "investments" blocks the built-in one (and its subcategories) and takes the flag.
            assertEquals(0, count("SELECT COUNT(*) FROM categories WHERE id IN (${DefaultSeed.INVESTMENTS}, ${DefaultSeed.SIP})"))
            assertEquals(1, count("SELECT is_investment FROM categories WHERE name = 'investments'"))
            assertEquals(0, count("SELECT COUNT(*) FROM merchant_rules WHERE pattern = 'groww'"))
            // New categories sort after the user's own.
            assertTrue(count("SELECT sort_order FROM categories WHERE id = ${DefaultSeed.HOUSEHOLD_HELP}") > 50)
            // Rules: v5 ones added (except Insurance ones, whose built-in category was skipped), vegetable words re-filed,
            // the user's change to "fruits" kept, and deleted Bills rules not back.
            assertEquals(1, count("SELECT COUNT(*) FROM merchant_rules WHERE pattern = 'supertails' AND category_id = ${DefaultSeed.PETS}"))
            assertEquals(0, count("SELECT COUNT(*) FROM merchant_rules WHERE pattern = 'policybazaar'"))
            assertEquals(1, count("SELECT COUNT(*) FROM merchant_rules WHERE pattern = 'sabzi' AND category_id = ${DefaultSeed.VEGETABLES}"))
            assertEquals(1, count("SELECT COUNT(*) FROM merchant_rules WHERE pattern = 'fruits' AND category_id = ${DefaultSeed.FOOD}"))
            assertEquals(0, count("SELECT COUNT(*) FROM merchant_rules WHERE pattern = 'electricity'"))
            // One logged row per rule and month.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL(
                "INSERT INTO recurring_rules (name, type, category_id, payment_method, day_of_month, count_in_next_month, start_month, " +
                    "is_paused, currency, created_at, updated_at) VALUES ('EMI', 'EXPENSE', ${DefaultSeed.EMI_LOANS}, 'OTHER', 5, 0, '2026-11', 0, 'INR', 1, 1)",
            )
            db.execSQL("UPDATE transactions SET recurring_rule_id = 1, recurring_month = '2026-11'")
            assertEquals(1, count("SELECT COUNT(*) FROM transactions WHERE recurring_rule_id = 1"))
        }
    }

    @Test fun `version 5 to 6 adds bill items and leaves transactions as they were`() = runTest {
        helper.createDatabase(name, 5).use { db ->
            db.execSQL("INSERT INTO categories (id, name, kind, icon, color, is_default, is_archived, sort_order, created_at) VALUES (1, 'Food', 'EXPENSE', 'x', 'BLUE', 0, 0, 1, 1)")
            db.execSQL(
                "INSERT INTO transactions (id, type, detail, amount_minor, currency, category_id, payment_method, occurred_at, zone_id, " +
                    "attributed_month, source, status, created_at, updated_at) VALUES (7, 'EXPENSE', 'OTHER', 48600, 'INR', " +
                    "1, 'UPI', 1, 'Asia/Kolkata', '2026-11', 'MANUAL', 'VERIFIED', 1, 1)",
            )
        }
        helper.runMigrationsAndValidate(name, 6, true, *hisaabMigrations(clock)).use { db ->
            fun count(sql: String) = db.query(sql).use { c -> c.moveToFirst(); c.getInt(0) }
            assertEquals(1, count("SELECT COUNT(*) FROM transactions WHERE id = 7 AND amount_minor = 48600"))
            assertEquals(0, count("SELECT COUNT(*) FROM transaction_lines"))
            // Items go with their transaction.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("INSERT INTO transaction_lines (transaction_id, position, kind, name, amount_minor) VALUES (7, 0, 'ITEM', 'Tea', 48600)")
            db.execSQL("DELETE FROM transactions")
            assertEquals(0, count("SELECT COUNT(*) FROM transaction_lines"))
        }
    }

    @Test fun `version 6 to 7 adds budgets, one per category, removed with it`() = runTest {
        helper.createDatabase(name, 6).use { db ->
            db.execSQL("INSERT INTO categories (id, name, kind, icon, color, is_default, is_archived, sort_order, created_at) VALUES (1, 'Food', 'EXPENSE', 'x', 'BLUE', 0, 0, 1, 1)")
        }
        helper.runMigrationsAndValidate(name, 7, true, *hisaabMigrations(clock)).use { db ->
            fun count(sql: String) = db.query(sql).use { c -> c.moveToFirst(); c.getInt(0) }
            assertEquals(1, count("SELECT COUNT(*) FROM categories"))
            assertEquals(0, count("SELECT COUNT(*) FROM budgets"))
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("INSERT INTO budgets (category_id, limit_minor, alert_level) VALUES (1, 500000, 0)")
            db.execSQL("INSERT OR IGNORE INTO budgets (category_id, limit_minor, alert_level) VALUES (1, 900000, 0)")
            assertEquals(1, count("SELECT COUNT(*) FROM budgets"))
            db.execSQL("DELETE FROM categories")
            assertEquals(0, count("SELECT COUNT(*) FROM budgets"))
        }
    }

    /** What a pre-v5 install holds: the categories and built-in rules of that time, with the old columns. */
    private fun seedBeforeV5(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        DefaultSeed.categories.filter { it.since < DefaultSeed.CATEGORIES_V5 }.forEachIndexed { index, c ->
            db.execSQL(
                """INSERT INTO categories (id, name, kind, parent_id, icon, color, is_default, is_archived, sort_order, created_at)
                   VALUES (?, ?, ?, NULL, ?, ?, 1, 0, ?, ?)""",
                arrayOf<Any>(c.id, c.name, c.kind.name, c.icon, c.color, index, clock.millis()),
            )
        }
        SeedCallback.insertBuiltInRules(db, clock.millis(), DefaultSeed.rulesBeforeV5())
    }

    private companion object {
        const val LATEST = 7
    }
}
