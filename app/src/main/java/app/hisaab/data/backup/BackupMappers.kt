package app.hisaab.data.backup

import app.hisaab.data.database.entity.AccountEntity
import app.hisaab.data.database.entity.CategoryEntity
import app.hisaab.data.database.entity.RecurringAmountEntity
import app.hisaab.data.database.entity.RecurringRuleEntity
import app.hisaab.data.database.entity.TransactionEntity
import app.hisaab.data.database.entity.TransactionLineEntity
import app.hisaab.data.database.entity.TxnGroupEntity

// Field-by-field copies between database rows and backup records. Named arguments, so reordering a
// constructor can never silently swap two values of the same type.

internal fun AccountEntity.toBackup() = BackupAccount(
    id = id,
    name = name,
    type = type,
    institution = institution,
    maskLast4 = maskLast4,
    openingBalanceMinor = openingBalanceMinor,
    openingBalanceDate = openingBalanceDate,
    currency = currency,
    color = color,
    icon = icon,
    isArchived = isArchived,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun BackupAccount.toEntity() = AccountEntity(
    id = id,
    name = name,
    type = type,
    institution = institution,
    maskLast4 = maskLast4,
    openingBalanceMinor = openingBalanceMinor,
    openingBalanceDate = openingBalanceDate,
    currency = currency,
    color = color,
    icon = icon,
    isArchived = isArchived,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

internal fun CategoryEntity.toBackup() = BackupCategory(
    id = id,
    name = name,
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

internal fun BackupCategory.toEntity() = CategoryEntity(
    id = id,
    name = name,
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

internal fun TransactionLineEntity.toBackup() = BackupBillLine(name, kind, amountMinor, quantityMilli, categoryId)

internal fun TransactionEntity.toBackup(lines: List<TransactionLineEntity>) = BackupTransaction(
    id = id,
    type = type,
    detail = detail,
    amountMinor = amountMinor,
    currency = currency,
    categoryId = categoryId,
    accountId = accountId,
    toAccountId = toAccountId,
    paymentMethod = paymentMethod,
    merchant = merchant,
    description = description,
    notes = notes,
    occurredAt = occurredAt,
    zoneId = zoneId,
    attributedMonth = attributedMonth,
    source = source,
    status = status,
    confidence = confidence,
    upiRef = upiRef,
    bankRef = bankRef,
    smsFingerprint = smsFingerprint,
    smsSender = smsSender,
    linkedTxnId = linkedTxnId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    groupId = groupId,
    recurringRuleId = recurringRuleId,
    recurringMonth = recurringMonth,
    lines = lines.map { it.toBackup() },
)

internal fun BackupTransaction.toEntity() = TransactionEntity(
    id = id,
    type = type,
    detail = detail,
    amountMinor = amountMinor,
    currency = currency,
    categoryId = categoryId,
    accountId = accountId,
    toAccountId = toAccountId,
    paymentMethod = paymentMethod,
    merchant = merchant,
    description = description,
    notes = notes,
    occurredAt = occurredAt,
    zoneId = zoneId,
    attributedMonth = attributedMonth,
    source = source,
    status = status,
    confidence = confidence,
    upiRef = upiRef,
    bankRef = bankRef,
    smsFingerprint = smsFingerprint,
    smsSender = smsSender,
    linkedTxnId = linkedTxnId,
    createdAt = createdAt,
    updatedAt = updatedAt,
    groupId = groupId,
    recurringRuleId = recurringRuleId,
    recurringMonth = recurringMonth,
)

internal fun TxnGroupEntity.toBackup() = BackupGroup(
    id = id,
    name = name,
    icon = icon,
    color = color,
    isArchived = isArchived,
    sortOrder = sortOrder,
    createdAt = createdAt,
)

internal fun BackupGroup.toEntity() = TxnGroupEntity(
    id = id,
    name = name,
    icon = icon,
    color = color,
    isArchived = isArchived,
    sortOrder = sortOrder,
    createdAt = createdAt,
)

internal fun RecurringRuleEntity.toBackup(amounts: List<RecurringAmountEntity>) = BackupRecurringRule(
    id = id,
    name = name,
    type = type,
    categoryId = categoryId,
    accountId = accountId,
    paymentMethod = paymentMethod,
    merchant = merchant,
    notes = notes,
    groupId = groupId,
    dayOfMonth = dayOfMonth,
    countInNextMonth = countInNextMonth,
    startMonth = startMonth,
    endMonth = endMonth,
    postedThrough = postedThrough,
    isPaused = isPaused,
    currency = currency,
    createdAt = createdAt,
    updatedAt = updatedAt,
    amounts = amounts.associate { it.fromMonth to it.amountMinor },
)

internal fun BackupRecurringRule.toEntity() = RecurringRuleEntity(
    id = id,
    name = name.trim(),
    type = type,
    categoryId = categoryId,
    accountId = accountId,
    paymentMethod = paymentMethod,
    merchant = merchant,
    notes = notes,
    groupId = groupId,
    dayOfMonth = dayOfMonth,
    countInNextMonth = countInNextMonth,
    startMonth = startMonth,
    endMonth = endMonth,
    postedThrough = postedThrough,
    isPaused = isPaused,
    currency = currency,
    createdAt = createdAt,
    updatedAt = updatedAt,
)
