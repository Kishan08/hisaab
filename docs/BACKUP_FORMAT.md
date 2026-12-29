# Hisaab backup format (version 5)

A backup is one UTF-8 JSON file, made from **Settings → Backup & export** and saved wherever the user picks
(Storage Access Framework). Hisaab never uploads it anywhere.

## Plain backup

```json
{
  "format": "hisaab-backup",
  "version": 5,
  "createdAtMillis": 1794292200000,
  "appVersion": "0.1.0",
  "preferences": { "themeMode": "SYSTEM", "dynamicColor": false, "currency": "INR",
                   "notificationsEnabled": true, "reminderDay": 1, "reminderMinuteOfDay": 540, "budgetAlerts": true },
  "accounts":      [ { "id": 1, "name": "HDFC Savings", "type": "SAVINGS", "institution": "HDFC", "maskLast4": "4521" } ],
  "categories":    [ { "id": 1, "name": "Food & dining", "kind": "EXPENSE", "parentId": null, "icon": "restaurant", "color": "ORANGE" } ],
  "transactions":  [ { "id": 7, "type": "EXPENSE", "detail": "UPI", "amountMinor": 48600, "currency": "INR",
                       "categoryId": 1, "accountId": 1, "paymentMethod": "UPI", "merchant": "Swiggy",
                       "occurredAt": 1794292200000, "zoneId": "Asia/Kolkata", "attributedMonth": "2026-11",
                       "source": "SMS", "status": "VERIFIED", "upiRef": "530912345678", "linkedTxnId": null, "groupId": 3 } ],
  "merchantRules": [],
  "parserRules":   [],
  "reports":       [ { "yearMonth": "2026-10", "revision": 1, "isCurrent": true, "schemaVersion": 1, "payloadJson": "{...}" } ],
  "groups":        [ { "id": 3, "name": "DMart 14 Nov", "icon": "local_mall", "color": "BLUE", "isArchived": false } ],
  "budgets":       [ { "categoryId": null, "limitMinor": 3000000 }, { "categoryId": 1, "limitMinor": 500000 } ],
  "reminders":     [ { "yearMonth": "2026-11", "dismissedAt": null, "snoozedUntil": null, "notifiedAt": 1794292200000 } ]
}
```

(Rows are shortened here. Every field is listed in `app/src/main/java/app/hisaab/data/backup/BackupFormat.kt`.)

- **Money** is an integer number of minor units (paise for INR): `48600` = ₹486.00. No floating point anywhere.
- **Times** are epoch milliseconds (UTC); `zoneId` records the zone the transaction happened in.
- **Ids** link rows inside the file only (a transaction's `categoryId` → a category's `id`). A restore assigns new ids.
- **Bill items** are a transaction's optional `lines`: `name`, `kind` (ITEM | TAX | CHARGE), `amountMinor` (line total, negative
  for a discount), and optionally `quantityMilli` (thousandths: 2 pieces = `2000`) and `categoryId`. Without a `categoryId` the
  line belongs to the transaction's category, and so does any part of the amount the lines don't explain.
- **Budgets** are monthly limits; a null `categoryId` is the limit for all spending. A limit already on the phone wins over the file's.
- **Enums** are stored by name: `type` EXPENSE | INCOME | REFUND | TRANSFER | EXCLUDED; `status` VERIFIED | UNVERIFIED | IGNORED; and so on.
- **Reports** keep their frozen JSON (`payloadJson`, `MonthlyReport` schema 1) byte for byte.
- `smsMessages` (stored bank SMS: `sender`, `receivedAt`, `fingerprint`, `parseResult`, `templateId`, `body`, `rejectReason`) is filled **only in password-protected backups**; a plain backup has an empty list. Restore adds messages by fingerprint and fills in text for ones already seen. Only the last 4 digits of account numbers are kept (`maskLast4` is 1–4 digits: some SMS show only 3).
- Unknown fields are ignored, so files with extra fields still open; a higher `version` is refused with a message.

## Password-protected backup

```json
{ "format": "hisaab-backup-encrypted", "version": 1, "kdf": "PBKDF2WithHmacSHA256",
  "iterations": 310000, "salt": "<16 bytes, base64>", "iv": "<12 bytes, base64>", "ciphertext": "<base64>" }
```

`ciphertext` is the plain backup JSON encrypted with **AES-256-GCM** (128-bit tag). The key is
PBKDF2-HMAC-SHA256(password, salt, iterations, 256 bits); restore accepts 10,000–2,000,000 iterations. The string `hisaab-backup-encrypted` is the GCM
associated data. A wrong password or any change to the file fails the tag check, and nothing is restored.
Passwords must be at least 8 characters and are never stored.

## Restore rules

Restore validates the whole file first (references, amounts > 0, months, zones, currencies, patterns). Then it
**merges** in a single database transaction, so a failure changes nothing:

| Data | Matched with existing by | If matched |
|---|---|---|
| Categories | name (any case) + kind + parent | reuse existing |
| Groups | name (any case) | reuse existing |
| Accounts | same bank (ignoring "Bank", case and punctuation) + last digits; else name + type | reuse existing |
| Transactions | UPI ref + type, bank ref + account + type, SMS fingerprint, or amount + type + time + account + merchant (also against rows added earlier from the same file) | skipped ("already here") |
| Merchant / custom SMS rules | pattern + match type / name + pattern | skipped |
| Reports | month | months with reports on the phone keep theirs |
| Preferences | — | theme, currency, notifications and reminder replace the current ones |

A restore never deletes anything on the phone. Device-specific settings (SMS permission, app lock, onboarding)
are not restored.

## Transactions CSV

**Export CSV** writes every transaction (RFC 4180, UTF-8 with BOM, oldest first) with the columns
`date,time,type,amount,currency,category,parent_category,account,to_account,payment_method,merchant,description,notes,status,counted_in_month,source,upi_ref,bank_ref,group,items`.
`items` lists a bill's lines as `name amount [category]`, separated by `; `. A line without a category is in the transaction's own.
Amounts are positive decimals. Text starting with `= + - @` gets a leading `'` so spreadsheets don't run it as a
formula. The CSV is for spreadsheets only and can't be restored from.

## Version history

- **5** (app 0.8.0): adds `budgets` and the `budgetAlerts` preference. Older files leave both on the phone as they are.
- **4** (app 0.5.0): adds each transaction's optional `lines`.
- **3** (app 0.2.0): adds `recurring`, each transaction's `recurringRuleId` and `recurringMonth`, and categories' `isInvestment`.
- **2** (app 0.1.0): adds `groups` and each transaction's optional `groupId`. A transaction keeps its own
  category; a group only collects transactions. Version 1 files have neither field and restore unchanged.
- **1** (app 0.0.1): first format.
