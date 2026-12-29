package app.hisaab.data.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.RuleOrigin
import app.hisaab.data.database.dao.AccountDao
import app.hisaab.data.database.dao.BackupDao
import app.hisaab.data.database.dao.BudgetDao
import app.hisaab.data.database.dao.CategoryDao
import app.hisaab.data.database.dao.MerchantRuleDao
import app.hisaab.data.database.dao.ParserRuleDao
import app.hisaab.data.database.dao.RecurringDao
import app.hisaab.data.database.dao.ReminderDao
import app.hisaab.data.database.dao.ReportDao
import app.hisaab.data.database.dao.SmsLogDao
import app.hisaab.data.database.dao.TransactionDao
import app.hisaab.data.database.dao.TxnGroupDao
import app.hisaab.data.database.entity.AccountEntity
import app.hisaab.data.database.entity.BudgetEntity
import app.hisaab.data.database.entity.CategoryEntity
import app.hisaab.data.database.entity.MerchantRuleEntity
import app.hisaab.data.database.entity.MonthlyReportEntity
import app.hisaab.data.database.entity.ParserRuleEntity
import app.hisaab.data.database.entity.RecurringAmountEntity
import app.hisaab.data.database.entity.RecurringRuleEntity
import app.hisaab.data.database.entity.ReminderStateEntity
import app.hisaab.data.database.entity.SmsLogEntity
import app.hisaab.data.database.entity.TransactionEntity
import app.hisaab.data.database.entity.TransactionLineEntity
import app.hisaab.data.database.entity.TxnGroupEntity
import java.time.Clock

@Database(
    entities = [
        AccountEntity::class,
        CategoryEntity::class,
        TransactionEntity::class,
        TransactionLineEntity::class,
        SmsLogEntity::class,
        MerchantRuleEntity::class,
        ParserRuleEntity::class,
        MonthlyReportEntity::class,
        ReminderStateEntity::class,
        TxnGroupEntity::class,
        RecurringRuleEntity::class,
        RecurringAmountEntity::class,
        BudgetEntity::class,
    ],
    version = 7,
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
    abstract fun recurringDao(): RecurringDao
    abstract fun budgetDao(): BudgetDao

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
                        """INSERT INTO categories (id, name, kind, parent_id, icon, color, is_default, is_archived, sort_order, created_at, is_investment)
                           VALUES (?, ?, ?, ?, ?, ?, 1, 0, ?, ?, ?)""",
                        arrayOf<Any?>(c.id, c.name, c.kind.name, c.parentId, c.icon, c.color, index, now, if (c.isInvestment) 1 else 0),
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
        fun insertBuiltInRules(db: SupportSQLiteDatabase, now: Long, rules: List<DefaultSeed.SeedRule> = DefaultSeed.rules) {
            rules.forEach { r ->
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
        SeedCallback.insertBuiltInRules(db, clock.millis(), DefaultSeed.rulesBeforeV5())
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

/**
 * Version 5 adds recurring expenses and income, the duplicate link between an auto-logged row and its bank SMS, the
 * investment flag on categories, and the categories and merchant rules first shipped in v5. Only the v5 additions are
 * inserted, so built-in categories and rules the user deleted stay deleted.
 */
class AddRecurringMigration(private val clock: Clock) : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `categories` ADD COLUMN `is_investment` INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `recurring_rules` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`name` TEXT NOT NULL, `type` TEXT NOT NULL, `category_id` INTEGER NOT NULL, `account_id` INTEGER, " +
                "`payment_method` TEXT NOT NULL, `merchant` TEXT, `notes` TEXT, `group_id` INTEGER, " +
                "`day_of_month` INTEGER NOT NULL, `count_in_next_month` INTEGER NOT NULL, `start_month` TEXT NOT NULL, " +
                "`end_month` TEXT, `posted_through` TEXT, `is_paused` INTEGER NOT NULL, `currency` TEXT NOT NULL, " +
                "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT , " +
                "FOREIGN KEY(`account_id`) REFERENCES `accounts`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL , " +
                "FOREIGN KEY(`group_id`) REFERENCES `txn_groups`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rules_category_id` ON `recurring_rules` (`category_id`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rules_account_id` ON `recurring_rules` (`account_id`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_recurring_rules_group_id` ON `recurring_rules` (`group_id`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `recurring_amounts` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`rule_id` INTEGER NOT NULL, `from_month` TEXT NOT NULL, `amount_minor` INTEGER NOT NULL, " +
                "FOREIGN KEY(`rule_id`) REFERENCES `recurring_rules`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_recurring_amounts_rule_id_from_month` ON `recurring_amounts` (`rule_id`, `from_month`)")
        db.execSQL(
            "ALTER TABLE `transactions` ADD COLUMN `recurring_rule_id` INTEGER DEFAULT NULL " +
                "REFERENCES `recurring_rules`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL",
        )
        db.execSQL("ALTER TABLE `transactions` ADD COLUMN `recurring_month` TEXT DEFAULT NULL")
        db.execSQL(
            "ALTER TABLE `transactions` ADD COLUMN `duplicate_of_id` INTEGER DEFAULT NULL " +
                "REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_transactions_recurring_rule_id_recurring_month` " +
                "ON `transactions` (`recurring_rule_id`, `recurring_month`)",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transactions_duplicate_of_id` ON `transactions` (`duplicate_of_id`)")

        val now = clock.millis()
        insertNewCategories(db, now)
        // A top-level "Investments" the user made before v5 blocks the built-in one, so it takes the flag instead.
        db.execSQL(
            "UPDATE categories SET is_investment = 1 WHERE parent_id IS NULL AND kind = ? AND name = ? COLLATE NOCASE",
            arrayOf<Any>(CategoryKind.EXPENSE.name, "Investments"),
        )
        SeedCallback.insertBuiltInRules(db, now, DefaultSeed.rulesV5)
        // Fruit and vegetable shop words move to the new subcategories, unless the user changed or removed them.
        refileBuiltInWords(db, now, DefaultSeed.FRUIT_WORDS, DefaultSeed.FRUITS)
        refileBuiltInWords(db, now, DefaultSeed.VEGETABLE_WORDS, DefaultSeed.VEGETABLES)
    }

    private fun refileBuiltInWords(db: SupportSQLiteDatabase, now: Long, words: Array<String>, to: Long) {
        db.execSQL(
            """UPDATE merchant_rules SET category_id = ?, updated_at = ?
               WHERE origin = ? AND category_id = ? AND pattern IN (${words.joinToString { "?" }})
                 AND EXISTS (SELECT 1 FROM categories WHERE id = ?)""",
            arrayOf<Any>(to, now, RuleOrigin.BUILT_IN.name, DefaultSeed.GROCERIES, *words, to),
        )
    }

    /**
     * Skips a category whose parent the user deleted (or made a subcategory itself), and one the user already made with the same name (NOCASE)
     * in the same place. New categories go after the user's own ones.
     */
    private fun insertNewCategories(db: SupportSQLiteDatabase, now: Long) {
        DefaultSeed.categories.filter { it.since == DefaultSeed.CATEGORIES_V5 }.forEach { c ->
            db.execSQL(
                """INSERT OR IGNORE INTO categories (id, name, kind, parent_id, icon, color, is_default, is_archived, sort_order, created_at, is_investment)
                   SELECT ?, ?, ?, ?, ?, ?, 1, 0, (SELECT COALESCE(MAX(sort_order), 0) + 1 FROM categories WHERE kind = ?), ?, ?
                   WHERE (? IS NULL OR EXISTS (SELECT 1 FROM categories WHERE id = ? AND parent_id IS NULL AND kind = ?))
                     AND NOT EXISTS (SELECT 1 FROM categories WHERE name = ? COLLATE NOCASE AND kind = ? AND parent_id IS ?)""",
                arrayOf<Any?>(
                    c.id, c.name, c.kind.name, c.parentId, c.icon, c.color, c.kind.name, now, if (c.isInvestment) 1 else 0,
                    c.parentId, c.parentId, c.kind.name,
                    c.name, c.kind.name, c.parentId,
                ),
            )
        }
    }
}

/** Version 6 adds the items of a bill. Existing transactions have none. */
object AddBillLinesMigration : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `transaction_lines` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`transaction_id` INTEGER NOT NULL, `position` INTEGER NOT NULL, `kind` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                "`quantity_milli` INTEGER, `amount_minor` INTEGER NOT NULL, `category_id` INTEGER, " +
                "FOREIGN KEY(`transaction_id`) REFERENCES `transactions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE RESTRICT )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transaction_lines_transaction_id` ON `transaction_lines` (`transaction_id`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_transaction_lines_category_id` ON `transaction_lines` (`category_id`)")
    }
}

/** Version 7 adds budgets. Nobody has one until they set it. */
object AddBudgetsMigration : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `budgets` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `category_id` INTEGER, " +
                "`limit_minor` INTEGER NOT NULL, `alert_month` TEXT, `alert_level` INTEGER NOT NULL, " +
                "FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_budgets_category_id` ON `budgets` (`category_id`)")
    }
}

fun hisaabMigrations(clock: Clock): Array<Migration> = arrayOf(
    AddBuiltInRulesMigration(clock, 1, 2),
    StoreSmsTextMigration,
    AddGroupsMigration,
    AddRecurringMigration(clock),
    AddBillLinesMigration,
    AddBudgetsMigration,
)
