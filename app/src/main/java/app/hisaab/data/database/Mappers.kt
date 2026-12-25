package app.hisaab.data.database

import app.hisaab.core.model.Account
import app.hisaab.core.model.BillLine
import app.hisaab.core.model.Category
import app.hisaab.core.model.MerchantRule
import app.hisaab.core.model.Money
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnGroup
import app.hisaab.data.database.entity.AccountEntity
import app.hisaab.data.database.entity.CategoryEntity
import app.hisaab.data.database.entity.MerchantRuleEntity
import app.hisaab.data.database.entity.TransactionEntity
import app.hisaab.data.database.entity.TransactionLineEntity
import app.hisaab.data.database.entity.TransactionWithLines
import app.hisaab.data.database.entity.TxnGroupEntity
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

fun TransactionEntity.toModel() = Transaction(
    id = id,
    type = type,
    detail = detail,
    amount = Money(amountMinor),
    currency = currency,
    categoryId = categoryId,
    accountId = accountId,
    toAccountId = toAccountId,
    paymentMethod = paymentMethod,
    merchant = merchant,
    description = description,
    notes = notes,
    occurredAt = Instant.ofEpochMilli(occurredAt),
    zoneId = ZoneId.of(zoneId),
    attributedMonth = YearMonth.parse(attributedMonth),
    source = source,
    status = status,
    confidence = confidence,
    upiRef = upiRef,
    bankRef = bankRef,
    smsFingerprint = smsFingerprint,
    smsSender = smsSender,
    linkedTxnId = linkedTxnId,
    createdAt = Instant.ofEpochMilli(createdAt),
    updatedAt = Instant.ofEpochMilli(updatedAt),
    groupId = groupId,
    recurringRuleId = recurringRuleId,
    recurringMonth = recurringMonth?.let(YearMonth::parse),
    duplicateOfId = duplicateOfId,
)

fun Transaction.toEntity() = TransactionEntity(
    id = id,
    type = type,
    detail = detail,
    amountMinor = amount.minor,
    currency = currency,
    categoryId = categoryId,
    accountId = accountId,
    toAccountId = toAccountId,
    paymentMethod = paymentMethod,
    merchant = merchant?.trim()?.ifEmpty { null },
    description = description?.trim()?.ifEmpty { null },
    notes = notes?.trim()?.ifEmpty { null },
    occurredAt = occurredAt.toEpochMilli(),
    zoneId = zoneId.id,
    attributedMonth = attributedMonth.toString(),
    source = source,
    status = status,
    confidence = confidence,
    upiRef = upiRef?.trim()?.ifEmpty { null },
    bankRef = bankRef?.trim()?.ifEmpty { null },
    smsFingerprint = smsFingerprint,
    smsSender = smsSender,
    linkedTxnId = linkedTxnId,
    createdAt = createdAt.toEpochMilli(),
    updatedAt = updatedAt.toEpochMilli(),
    groupId = groupId,
    recurringRuleId = recurringRuleId,
    recurringMonth = recurringMonth?.toString(),
    duplicateOfId = duplicateOfId,
)

fun TransactionWithLines.toModel() = transaction.toModel().copy(lines = lines.sortedBy { it.position }.map { it.toModel() })

fun TransactionLineEntity.toModel() = BillLine(name, Money(amountMinor), kind, categoryId, quantityMilli)

fun List<BillLine>.toEntities(transactionId: Long) = mapIndexed { i, l ->
    TransactionLineEntity(0, transactionId, i, l.kind, l.name.trim(), l.quantityMilli, l.amount.minor, l.categoryId)
}

fun TxnGroupEntity.toModel() = TxnGroup(
    id = id,
    name = name,
    icon = icon,
    color = color,
    isArchived = isArchived,
    sortOrder = sortOrder,
    createdAt = Instant.ofEpochMilli(createdAt),
)

fun TxnGroup.toEntity() = TxnGroupEntity(
    id = id,
    name = name.trim(),
    icon = icon,
    color = color,
    isArchived = isArchived,
    sortOrder = sortOrder,
    createdAt = createdAt.toEpochMilli(),
)

fun CategoryEntity.toModel() = Category(
    id = id,
    name = name,
    kind = kind,
    parentId = parentId,
    icon = icon,
    color = color,
    isDefault = isDefault,
    isArchived = isArchived,
    sortOrder = sortOrder,
    isInvestment = isInvestment,
)

fun Category.toEntity(createdAt: Long) = CategoryEntity(
    id = id,
    name = name.trim(),
    kind = kind,
    parentId = parentId,
    icon = icon,
    color = color,
    isDefault = isDefault,
    isArchived = isArchived,
    sortOrder = sortOrder,
    createdAt = createdAt,
    isInvestment = isInvestment,
)

fun AccountEntity.toModel() = Account(
    id = id,
    name = name,
    type = type,
    institution = institution,
    maskLast4 = maskLast4,
    openingBalance = Money(openingBalanceMinor),
    openingBalanceDate = openingBalanceDate?.let(Instant::ofEpochMilli),
    currency = currency,
    color = color,
    icon = icon,
    isArchived = isArchived,
)

fun Account.toEntity(createdAt: Long, updatedAt: Long) = AccountEntity(
    id = id,
    name = name.trim(),
    type = type,
    institution = institution?.trim()?.ifEmpty { null },
    maskLast4 = normalizeMask(maskLast4),
    openingBalanceMinor = openingBalance.minor,
    openingBalanceDate = openingBalanceDate?.toEpochMilli(),
    currency = currency,
    color = color,
    icon = icon,
    isArchived = isArchived,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

/** Keeps only the last 4 digits of whatever was entered ("XXXX1234" -> "1234"). */
fun normalizeMask(raw: String?): String? =
    raw?.filter { it in '0'..'9' }?.takeLast(4)?.ifEmpty { null }

fun MerchantRuleEntity.toModel() = MerchantRule(
    id = id,
    pattern = pattern,
    matchType = matchType,
    categoryId = categoryId,
    displayName = displayName,
    origin = origin,
    priority = priority,
    hitCount = hitCount,
)

fun MerchantRule.toEntity(updatedAt: Long) = MerchantRuleEntity(
    id = id,
    pattern = pattern,
    matchType = matchType,
    categoryId = categoryId,
    displayName = displayName,
    origin = origin,
    priority = priority,
    hitCount = hitCount,
    updatedAt = updatedAt,
)
