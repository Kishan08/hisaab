package app.hisaab.data.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.hisaab.core.model.AccountType
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.MatchType
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.RuleOrigin
import app.hisaab.core.model.SmsParseResult
import app.hisaab.core.model.TxnDetail
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType

// Money columns are INTEGER minor units. Timestamps are INTEGER epoch millis (UTC).

@Entity(
    tableName = "accounts",
    indices = [Index(value = ["institution", "mask_last4"], unique = true)],
)
data class AccountEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: AccountType,
    val institution: String?,
    @ColumnInfo(name = "mask_last4") val maskLast4: String?,
    @ColumnInfo(name = "opening_balance_minor") val openingBalanceMinor: Long,
    @ColumnInfo(name = "opening_balance_date") val openingBalanceDate: Long?,
    val currency: String,
    val color: String,
    val icon: String,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "categories",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["parent_id"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [Index(value = ["name", "kind", "parent_id"], unique = true), Index("parent_id")],
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
    val kind: CategoryKind,
    @ColumnInfo(name = "parent_id") val parentId: Long?,
    val icon: String,
    val color: String,
    @ColumnInfo(name = "is_default") val isDefault: Boolean,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(CategoryEntity::class, ["id"], ["category_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(AccountEntity::class, ["id"], ["account_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(AccountEntity::class, ["id"], ["to_account_id"], onDelete = ForeignKey.RESTRICT),
        ForeignKey(TransactionEntity::class, ["id"], ["linked_txn_id"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(TxnGroupEntity::class, ["id"], ["group_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [
        Index("occurred_at"),
        Index(value = ["category_id", "occurred_at"]),
        Index("account_id"),
        Index("to_account_id"),
        Index("linked_txn_id"),
        Index("status"),
        Index("attributed_month"),
        Index("group_id"),
        // Dedupe. A debit and its reversal can share a UPI ref, so uniqueness includes the type.
        // SQLite treats NULLs as distinct, so manual entries without refs never collide.
        Index(value = ["upi_ref", "type"], unique = true),
        Index(value = ["bank_ref", "account_id", "type"], unique = true),
        Index(value = ["sms_fingerprint"], unique = true),
    ],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: TxnType,
    val detail: TxnDetail,
    @ColumnInfo(name = "amount_minor") val amountMinor: Long,
    val currency: String,
    @ColumnInfo(name = "category_id") val categoryId: Long?,
    @ColumnInfo(name = "account_id") val accountId: Long?,
    @ColumnInfo(name = "to_account_id") val toAccountId: Long?,
    @ColumnInfo(name = "payment_method") val paymentMethod: PaymentMethod,
    val merchant: String?,
    val description: String?,
    val notes: String?,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long,
    @ColumnInfo(name = "zone_id") val zoneId: String,
    /** "yyyy-MM". */
    @ColumnInfo(name = "attributed_month") val attributedMonth: String,
    val source: TxnSource,
    val status: TxnStatus,
    val confidence: Int?,
    @ColumnInfo(name = "upi_ref") val upiRef: String?,
    @ColumnInfo(name = "bank_ref") val bankRef: String?,
    @ColumnInfo(name = "sms_fingerprint") val smsFingerprint: String?,
    @ColumnInfo(name = "sms_sender") val smsSender: String?,
    @ColumnInfo(name = "linked_txn_id") val linkedTxnId: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** Optional user group (a shopping trip, a card statement). Added in v4, so it's last. */
    @ColumnInfo(name = "group_id") val groupId: Long? = null,
)

/** A user-made bucket of transactions, e.g. one DMart trip or one card bill. Added in v4. */
@Entity(
    tableName = "txn_groups",
    indices = [Index(value = ["name"], unique = true)],
)
data class TxnGroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String,
    val icon: String,
    val color: String,
    @ColumnInfo(name = "is_archived") val isArchived: Boolean,
    @ColumnInfo(name = "sort_order") val sortOrder: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * Record of SMS already seen, so an inbox rescan can skip them. [body] is kept only for bank messages: ones that
 * became transactions and ones the parser couldn't read. It's null for OTPs, promotions and anything older than
 * the database v3. Personal numbers are never logged at all.
 */
@Entity(
    tableName = "sms_log",
    indices = [Index(value = ["fingerprint"], unique = true), Index(value = ["received_at"])],
)
data class SmsLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sender: String,
    @ColumnInfo(name = "received_at") val receivedAt: Long,
    val fingerprint: String,
    @ColumnInfo(name = "parse_result") val parseResult: SmsParseResult,
    @ColumnInfo(name = "template_id") val templateId: String?,
    val body: String? = null,
    /** Why the parser turned it down (a RejectReason name), for NOT_FINANCIAL rows. */
    @ColumnInfo(name = "reject_reason") val rejectReason: String? = null,
)

@Entity(
    tableName = "merchant_rules",
    foreignKeys = [ForeignKey(CategoryEntity::class, ["id"], ["category_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["pattern", "match_type"], unique = true), Index("category_id")],
)
data class MerchantRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val pattern: String,
    @ColumnInfo(name = "match_type") val matchType: MatchType,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    @ColumnInfo(name = "display_name") val displayName: String?,
    val origin: RuleOrigin,
    val priority: Int,
    @ColumnInfo(name = "hit_count") val hitCount: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** User-defined SMS templates (Phase 3). */
@Entity(tableName = "parser_rules")
data class ParserRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "sender_regex") val senderRegex: String,
    @ColumnInfo(name = "body_regex") val bodyRegex: String,
    @ColumnInfo(name = "field_map_json") val fieldMapJson: String,
    @ColumnInfo(name = "txn_type_hint") val txnTypeHint: TxnType?,
    val enabled: Boolean,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/** Frozen monthly report snapshots (Phase 5). Regenerating adds a revision; old ones are kept. */
@Entity(
    tableName = "monthly_reports",
    indices = [Index(value = ["year_month", "revision"], unique = true)],
)
data class MonthlyReportEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "year_month") val yearMonth: String,
    val revision: Int,
    @ColumnInfo(name = "generated_at") val generatedAt: Long,
    @ColumnInfo(name = "is_current") val isCurrent: Boolean,
    @ColumnInfo(name = "is_stale") val isStale: Boolean,
    @ColumnInfo(name = "schema_version") val schemaVersion: Int,
    @ColumnInfo(name = "payload_json") val payloadJson: String,
)

/** Income reminder state per month (Phase 5). */
@Entity(tableName = "reminder_state")
data class ReminderStateEntity(
    @PrimaryKey @ColumnInfo(name = "year_month") val yearMonth: String,
    @ColumnInfo(name = "dismissed_at") val dismissedAt: Long?,
    @ColumnInfo(name = "snoozed_until") val snoozedUntil: Long?,
    @ColumnInfo(name = "notified_at") val notifiedAt: Long?,
)
