package app.hisaab.data.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.hisaab.core.model.RuleOrigin
import app.hisaab.data.database.dao.AccountDao
import app.hisaab.data.database.dao.BackupDao
import app.hisaab.data.database.dao.CategoryDao
import app.hisaab.data.database.dao.MerchantRuleDao
import app.hisaab.data.database.dao.ParserRuleDao
import app.hisaab.data.database.dao.ReminderDao
import app.hisaab.data.database.dao.ReportDao
import app.hisaab.data.database.dao.SmsLogDao
import app.hisaab.data.database.dao.TransactionDao
import app.hisaab.data.database.dao.TxnGroupDao
import app.hisaab.data.database.entity.AccountEntity
import app.hisaab.data.database.entity.CategoryEntity
import app.hisaab.data.database.entity.MerchantRuleEntity
import app.hisaab.data.database.entity.MonthlyReportEntity
import app.hisaab.data.database.entity.ParserRuleEntity
import app.hisaab.data.database.entity.ReminderStateEntity
import app.hisaab.data.database.entity.SmsLogEntity
import app.hisaab.data.database.entity.TransactionEntity
import app.hisaab.data.database.entity.TxnGroupEntity
import java.time.Clock

@Database(
    entities = [
        AccountEntity::class,
        CategoryEntity::class,
        TransactionEntity::class,
        SmsLogEntity::class,
        MerchantRuleEntity::class,
        ParserRuleEntity::class,
        MonthlyReportEntity::class,
        ReminderStateEntity::class,
        TxnGroupEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class HisaabDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao
    abstract fun categoryDao(): CategoryDao
    abstract fun accountDao(): AccountDao
    abstract fun merchantRuleDao(): MerchantRuleDao
    abstract fun smsLogDao(): SmsLogDao
    abstract fun parserRuleDao(): ParserRuleDao
    abstract fun reportDao(): ReportDao
    abstract fun reminderDao(): ReminderDao
    abstract fun backupDao(): BackupDao
    abstract fun txnGroupDao(): TxnGroupDao

    companion object {
        const val NAME = "hisaab.db"
    }
}

/** Inserts default categories and built-in merchant rules once, when the database file is created. */
class SeedCallback(private val clock: Clock) : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        seed(db, clock.millis())
    }

    companion object {
        fun seed(db: SupportSQLiteDatabase, now: Long) {
            db.beginTransaction()
            try {
                DefaultSeed.categories.forEachIndexed { index, c ->
                    db.execSQL(
                        """INSERT INTO categories (id, name, kind, parent_id, icon, color, is_default, is_archived, sort_order, created_at)
                           VALUES (?, ?, ?, NULL, ?, ?, 1, 0, ?, ?)""",
                        arrayOf<Any>(c.id, c.name, c.kind.name, c.icon, c.color, index, now),
                    )
                }
                insertBuiltInRules(db, now)
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

        /**
         * Adds every built-in rule that isn't there yet. A rule whose pattern the user already has (e.g. learned)
         * is skipped by the unique index, and so is one whose category the user has deleted.
         */
        fun insertBuiltInRules(db: SupportSQLiteDatabase, now: Long) {
            DefaultSeed.rules.forEach { r ->
                db.execSQL(
                    """INSERT OR IGNORE INTO merchant_rules (pattern, match_type, category_id, display_name, origin, priority, hit_count, updated_at)
                       SELECT ?, ?, ?, NULL, ?, ?, 0, ? WHERE EXISTS (SELECT 1 FROM categories WHERE id = ?)""",
                    arrayOf<Any>(r.pattern, r.matchType.name, r.categoryId, RuleOrigin.BUILT_IN.name, r.priority, now, r.categoryId),
                )
            }
        }
    }
}

/** Schema is unchanged; version 2 brings the larger built-in merchant dictionary (DefaultSeed.RULES_VERSION 2). */
class AddBuiltInRulesMigration(private val clock: Clock, from: Int, to: Int) : Migration(from, to) {
    override fun migrate(db: SupportSQLiteDatabase) {
        SeedCallback.insertBuiltInRules(db, clock.millis())
    }
}

/** Version 3 keeps the text of bank SMS (see SmsLogEntity). Existing rows stay without text until filled from the inbox. */
object StoreSmsTextMigration : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sms_log ADD COLUMN body TEXT")
        db.execSQL("ALTER TABLE sms_log ADD COLUMN reject_reason TEXT")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_sms_log_received_at ON sms_log (received_at)")
    }
}

/** Version 4 adds transaction groups. Existing transactions stay ungrouped. */
object AddGroupsMigration : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `txn_groups` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`name` TEXT NOT NULL COLLATE NOCASE, `icon` TEXT NOT NULL, `color` TEXT NOT NULL, " +
                "`is_archived` INTEGER NOT NULL, `sort_order` INTEGER NOT NULL, `created_at` INTEGER NOT NULL)",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_txn_groups_name` ON `txn_groups` (`name`)")
        // SQLite allows a REFERENCES clause on an added column when its default is NULL.
        db.execSQL(
            "ALTER TABLE `transactions` ADD COLUMN `group_id` INTEGER DEFAULT NULL " +
                "REFERENCES `txn_groups`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_group_id` ON `transactions` (`group_id`)")
    }
}

fun hisaabMigrations(clock: Clock): Array<Migration> = arrayOf(
    AddBuiltInRulesMigration(clock, 1, 2),
    StoreSmsTextMigration,
    AddGroupsMigration,
)
