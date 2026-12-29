# Hisaab — Implementation Plan

Offline-first personal expense manager for Android (F-Droid distribution).
Source requirements: `C:\personal\expense-app.md`.
Design directions: https://claude.ai/artifact/WPurQNb8xAtadLCvD1h94W

---

## 0. Name

**Hisaab** (हिसाब — "the account / reckoning"). Package: `app.hisaab` (working name; change before the first public release — the package id is permanent once published).

## 0.1 Decisions (confirmed 2026-11-07)

| Question | Decision |
|---|---|
| Design | **Direction C — Bento Bright**, with full light + dark themes (system default), optional dynamic colour |
| Unverified SMS transactions | **Not counted** in any total until the user confirms. Each one triggers a notification asking to confirm; they wait in the review queue |
| Raw SMS bodies | ~~Parse and discard~~ **Changed 2026-11-07: bank SMS text is kept** in the encrypted database (`sms_log.body`), for showing where a transaction came from and finding formats the parser misses. Kept: messages that became transactions, and bank messages turned down for no amount / no direction / not completed, plus unknown business senders that looked like payments. Never kept: OTPs, promotions, personal numbers. Text goes into backups only when the backup has a password. The system SMS inbox is still **never modified** (read permissions only). See 12.7 |
Alternatives: Kosh, Paisa Pulse, Ledgerleaf.

## 1. What we take from PennyWise (ideas only, no code)

Reviewed `sarim2000/pennywiseai-tracker`:

| PennyWise idea | Hisaab approach |
|---|---|
| Separate pure-Kotlin `parser-core` module with one parser class per bank (≈180 banks) | Same split: `:sms-parser` is a JVM-only module, unit-testable without Android. Start with ~10 Indian banks/wallets, written from scratch |
| Rules engine (conditions + actions: set category, block, etc.) | Simpler first version: merchant→category rules learned from corrections; a full rules engine is a later option |
| Account key `BankName‖Last4` | Accounts identified by institution + masked last 4 digits |
| On-device LLM chat | **Out of scope.** The only model is the text recogniser for receipts (12.11, decided 2026-12-25; this replaces "no AI/ML dependency"). Everything else is heuristics |
| Widgets, multi-currency | Later (budgets: built, see 12.14). Currency field exists from day 1 so multi-currency stays possible |

Hisaab differs in UI, architecture, schema, branding and parsing code.

## 2. Key technical decisions

| Topic | Decision | Why |
|---|---|---|
| SMS access | `RECEIVE_SMS` (live) + `READ_SMS` (inbox scan/backfill) behind explicit consent screen | F-Droid build, so Play's SMS policy doesn't apply. Both are still runtime permissions and need clear consent |
| SMS fallback | (1) Paste SMS text → parse, (2) import an SMS backup XML (open "SMS Backup & Restore" format), (3) CSV import | Works with no SMS permission |
| Money | `Long` in minor units (paise) + ISO currency code; `BigDecimal` only for display/percentages | No floating point |
| DB encryption | SQLCipher for Android (`net.zetetic:sqlcipher-android`) via Room `SupportOpenHelperFactory`; random 256-bit passphrase wrapped by AES-GCM key in Android Keystore | Open source, F-Droid-compatible. We only say "encrypted" once tested (Phase 6 has a check) |
| Backup | JSON (versioned schema) → optional AES-256-GCM with PBKDF2-HMAC-SHA256 key from a user password; CSV for transactions | Documented and portable |
| Charts | **Vico 2.x** for bar/line/grouped/column charts; **custom Compose Canvas** donut (Vico has no pie/donut) | Actively maintained; themeable |
| Scheduling | Monthly reminder: `AlarmManager.setAndAllowWhileIdle` (inexact is fine for a 9 AM reminder, so no `SCHEDULE_EXACT_ALARM`), rescheduled on `BOOT_COMPLETED`, `TIME_SET`, `TIMEZONE_CHANGED`. Report generation: `WorkManager` periodic daily check that builds missing reports | Reliable without exact-alarm permission |
| PDF export | `android.graphics.pdf.PdfDocument` (framework) | No dependency |
| App lock | `androidx.biometric` (BIOMETRIC_STRONG or DEVICE_CREDENTIAL) + timeout | |
| Network | **No `INTERNET` permission.** No Firebase, analytics or crash SDK. Google Fonts are bundled as font resources (no downloadable fonts) | Offline, private |
| Logging | Timber in debug only; release tree drops logs. Never log SMS bodies, amounts or account numbers | |
| minSdk / target | minSdk 26 (Android 8.0), compile/target latest stable (36 at time of writing) | |
| Toolchain | Android Studio's bundled JBR (`C:\Program Files\Android\Android Studio\jbr`) as `JAVA_HOME` for CLI Gradle and `keytool` | Java isn't installed separately |

Library versions are pinned in `gradle/libs.versions.toml` and checked against the latest stable at Phase 0: Kotlin 2.x + KSP, AGP 8.x, Compose BOM, Material 3, Navigation Compose (type-safe routes), Room 2.7+, Hilt, WorkManager, DataStore, Vico 2.x, SQLCipher, Biometric, kotlinx-serialization, kotlinx-datetime.

## 3. Architecture

MVVM + Clean Architecture, unidirectional data flow.

```
UI (Compose screens)  ──events──▶  ViewModel  ──calls──▶  UseCases (domain)
      ▲                              │  StateFlow<UiState>        │
      └──────────── state ───────────┘                            ▼
                                                     Repository interfaces (domain)
                                                                  │ implemented by
                                                                  ▼
                                   Data: Room DAOs · DataStore · SMS source · File I/O (SAF)
                                                                  ▲
                         Background: SmsReceiver → ParseSmsUseCase · WorkManager workers · AlarmReceiver
```

- **Domain** is pure Kotlin: models, repository interfaces, use cases (`AddTransaction`, `ProcessIncomingSms`, `ComputeMonthSummary`, `CompareWithHistory`, `GenerateMonthlyReport`, `LearnMerchantCategory` …).
- **Data** implements repositories with Room and DataStore and maps entities to domain models.
- **`:sms-parser`** is pure JVM: `SmsParser` → `ParsedSms` (or `NotFinancial`). It knows nothing about Room.
- **Analytics engine** (`:core:domain/analytics`) is pure functions over month aggregates, so it is fully unit-testable.
- DI: Hilt modules per layer. Coroutines with injected dispatchers for testability.

### SMS pipeline

```
SMS_RECEIVED ─▶ SmsReceiver (goAsync) ─▶ enqueue expedited ProcessSmsWorker
                                              │
   1. Sender filter (DLT header e.g. "AD-HDFCBK", "JM-SBIUPI"; drop personal numbers/OTP)
   2. Financial pre-check (amount pattern + debit/credit keywords, reject OTP/promo/"will be debited")
   3. BankTemplateRegistry.match(sender, body) → bank-specific template, else GenericTemplate
   4. Extract: amount, currency, datetime, account mask, merchant/VPA, UPI ref, bank ref, balance
   5. Classify type: DEBIT | CREDIT | UPI | ATM | TRANSFER | CARD | REFUND | REVERSAL | CASH_DEPOSIT | INTEREST | CHARGE | FAILED
   6. Merchant normalise (strip "VPA", "@ybl", "PAYTM*", title-case) → MerchantRule lookup → category
   7. Confidence score; below threshold or ambiguous credit → status = UNVERIFIED (excluded from totals until confirmed)
   8. Dedupe (see below) → insert in a single Room transaction
   9. Notify: verified → "₹486 spent at Swiggy · Food" (action: Change category);
      unverified → "Confirm ₹8,000 credit from R. Sharma" (actions: Confirm · Review)
  10. SMS body dropped from memory; never written to disk or logs
```

**Credit handling:** a credit is INCOME only if a salary/income keyword matches ("SALARY", "SAL CR", employer rule) or the user confirms. Refund keywords → REFUND (linked to the original if found). "Reversal", "reversed", "failed" → REVERSAL/FAILED (excluded from totals). Transfers between the user's own accounts (same amount, debit from one known account and credit to another within ±10 min) → TRANSFER pair. Anything else → UNVERIFIED credit in the review queue.

**Dedupe key** (checked in order):
1. same `upi_ref` or `bank_ref` (non-null) → duplicate
2. same `sms_fingerprint` (SHA-256 of normalised sender + body) → duplicate
3. same amount + account mask + direction within ±2 min **and** from a different sender of the same bank (bank sends both UPI and account SMS) → flagged as *possible duplicate* and kept UNVERIFIED. Never auto-deleted.

Identical amounts at different times are never treated as duplicates.

**Bank templates (initial):** SBI, HDFC, ICICI, Axis, Kotak, IDFC FIRST, Bank of Baroda, PNB, Yes Bank, IndusInd, plus wallets/UPI apps (Paytm Payments Bank, Amazon Pay, PhonePe/GPay alerts where they exist). Each template = sender patterns + ordered regex list + field mapping. A user-editable `parser_rules` table adds custom templates as JSON, with a test-it-on-a-sample screen.

## 4. Project directory structure

```
hisaab/
├─ settings.gradle.kts
├─ build.gradle.kts
├─ gradle/libs.versions.toml
├─ keystore.properties              # git-ignored; points to C:\Users\Kishan.Patel\.keystores\hisaab-release.jks
├─ build-logic/convention/          # convention plugins: android-library, compose, hilt, room, jvm-library
├─ app/
│  └─ src/main/
│     ├─ AndroidManifest.xml        # RECEIVE_SMS, READ_SMS, POST_NOTIFICATIONS, RECEIVE_BOOT_COMPLETED, USE_BIOMETRIC — no INTERNET
│     └─ java/app/hisaab/
│        ├─ HisaabApp.kt            # @HiltAndroidApp, WorkManager config, notification channels
│        ├─ MainActivity.kt         # edge-to-edge, lock gate, deep links
│        ├─ navigation/             # HisaabNavHost, TopLevelDestination, routes (type-safe @Serializable)
│        ├─ receiver/               # SmsReceiver, BootReceiver, ReminderAlarmReceiver, TimeChangeReceiver
│        └─ worker/                 # ProcessSmsWorker, InboxScanWorker, MonthlyReportWorker, ReminderScheduler
├─ core/
│  ├─ common/                       # Money, YearMonth helpers, Result, dispatchers, Clock abstraction
│  ├─ model/                        # domain models & enums (Transaction, Category, Account, TxnType, PaymentMethod …)
│  ├─ database/                     # Room DB, entities, DAOs, migrations, SQLCipher factory, KeyManager (Keystore)
│  ├─ datastore/                    # Preferences (theme, currency, reminder time, sms enabled, lock timeout)
│  ├─ data/                         # repository implementations, mappers, backup/restore, CSV/PDF exporters
│  ├─ domain/                       # use cases, analytics engine (HistoryComparator, MonthSummarizer, InsightGenerator)
│  ├─ designsystem/                 # HisaabTheme (dynamic + fixed scheme), typography, tokens, icons, category palette
│  ├─ ui/                           # shared composables: MoneyText, CategoryIcon, DonutChart, EmptyState, charts wrappers
│  ├─ notifications/                # channels, builders, PendingIntents
│  └─ testing/                      # fakes, test dispatchers, fixtures
├─ sms-parser/                      # PURE JVM (kotlin("jvm")) — no Android deps
│  ├─ src/main/kotlin/app/hisaab/parser/
│  │  ├─ SmsParser.kt               # entry point
│  │  ├─ SenderResolver.kt          # DLT header → Bank
│  │  ├─ FinancialPrefilter.kt
│  │  ├─ templates/                 # BankTemplate, SbiTemplate, HdfcTemplate, IciciTemplate, AxisTemplate, KotakTemplate, IdfcTemplate, …, GenericTemplate
│  │  ├─ extract/                   # AmountExtractor, DateExtractor, AccountMaskExtractor, RefExtractor, MerchantExtractor
│  │  ├─ classify/TxnClassifier.kt
│  │  ├─ merchant/MerchantNormalizer.kt
│  │  └─ rules/CustomRuleTemplate.kt  # JSON-defined templates
│  └─ src/test/
│     ├─ kotlin/…                   # per-bank tests, classifier tests, negative tests (OTP, promo, failed)
│     └─ resources/sms-corpus/      # anonymised samples, one .txt/.json per bank
├─ feature/
│  ├─ onboarding/                   # welcome, privacy, SMS consent, notification permission, first scan
│  ├─ home/                         # dashboard
│  ├─ transactions/                 # list, filters, search, detail, add/edit, review queue
│  ├─ insights/                     # analytics charts, category detail, month drill-down
│  ├─ reports/                      # report list, report detail, export
│  ├─ income/                       # income entry & sources
│  ├─ categories/                   # manage categories, merchant rules
│  ├─ accounts/                     # manage accounts, balances
│  ├─ settings/                     # all settings, backup/restore, app lock, about/privacy
│  └─ lock/                         # biometric lock screen
└─ docs/
   ├─ IMPLEMENTATION_PLAN.md
   ├─ BACKUP_FORMAT.md
   └─ PARSER_RULES.md
```

Each feature module: `XxxScreen.kt` (stateless UI), `XxxRoute.kt` (wires the ViewModel), `XxxViewModel.kt`, `XxxUiState.kt`, `navigation/XxxNavigation.kt`.

## 5. Database schema (Room, version 1)

All money is `INTEGER` minor units. Times are `INTEGER` epoch millis (UTC) plus a stored `zone_id` where local month matters.

```
accounts
  id PK · name · type (SAVINGS|CURRENT|CREDIT_CARD|CASH|WALLET|OTHER)
  institution (nullable, e.g. "HDFC Bank") · mask_last4 (nullable, 4 chars max)
  opening_balance_minor · opening_balance_date · currency (ISO, default INR)
  color · icon · is_archived · created_at · updated_at
  UNIQUE(institution, mask_last4)

categories
  id PK · name · kind (EXPENSE|INCOME) · parent_id FK→categories (nullable, subcategory)
  icon · color · is_default · is_archived · sort_order · created_at
  UNIQUE(name, kind, parent_id)

transactions
  id PK
  type (EXPENSE|INCOME|REFUND|TRANSFER|EXCLUDED)         -- drives analytics
  detail (UPI|CARD|ATM|NEFT_IMPS_RTGS|CASH_DEPOSIT|INTEREST|CHARGE|REVERSAL|FAILED|OTHER)
  amount_minor (>0) · currency
  category_id FK→categories (nullable for TRANSFER)
  account_id FK→accounts (nullable) · to_account_id FK→accounts (TRANSFER only)
  payment_method (UPI|DEBIT_CARD|CREDIT_CARD|CASH|BANK_TRANSFER|OTHER)
  merchant · description · notes
  occurred_at · zone_id · attributed_month ("2026-11", for income booked on the 31st for next month)
  source (SMS|MANUAL|IMPORT|BACKUP) · status (VERIFIED|UNVERIFIED|IGNORED)
  confidence (0–100, SMS only)
  upi_ref · bank_ref · sms_fingerprint · sms_sender
  linked_txn_id FK→transactions (refund↔purchase, transfer pair, reversal↔original)
  created_at · updated_at
  INDEX(occurred_at) · INDEX(category_id, occurred_at) · INDEX(account_id) · INDEX(status)
  UNIQUE(upi_ref, type) · UNIQUE(bank_ref, account_id, type) · UNIQUE(sms_fingerprint)
  (plain Room indexes: SQLite treats NULLs as distinct, so rows without refs never collide; `type` is part of the key
   because a debit and its reversal share the same UPI ref)

sms_log                                     -- NO message body is ever stored
  id PK · sender · received_at · fingerprint (SHA-256) UNIQUE
  parse_result (PARSED|NOT_FINANCIAL|FAILED|DUPLICATE) · template_id
  (lets an inbox rescan skip messages already seen; "source" view shows sender + time + extracted fields, and offers "Open in Messages")

merchant_rules
  id PK · pattern (normalised) · match_type (EXACT|CONTAINS|PREFIX|REGEX)
  category_id FK · display_name (nullable) · origin (BUILT_IN|LEARNED|USER)
  priority · hit_count · updated_at · UNIQUE(pattern, match_type)

parser_rules                                -- user custom SMS templates
  id PK · name · sender_regex · body_regex · field_map_json · txn_type_hint · enabled · created_at

monthly_reports
  id PK · year_month ("2026-10") · revision (1,2,…) · generated_at
  is_current (only one per month) · is_stale (set when a txn in that month is edited)
  schema_version · payload_json (frozen snapshot: overview, categories, comparisons, insights)
  UNIQUE(year_month, revision)

reminder_state                               -- tiny table (or DataStore) for income reminder
  year_month PK · dismissed_at · snoozed_until · notified_at
```

**What counts in analytics**
- Spend = `EXPENSE` − matched `REFUND`s (refunds reduce the category they refund; unlinked refunds reduce the chosen category).
- Income = `INCOME` only. `REFUND`, `TRANSFER`, `EXCLUDED` (reversal/failed) never count as income.
- `UNVERIFIED` rows are **excluded from all totals** until confirmed; the dashboard shows "N transactions waiting for your confirmation".
- Account balance = opening balance + Σ credits − Σ debits for that account, including transfers in/out.

DataStore (preferences): theme mode, dynamic colour on/off, currency, reminder day (1–28) and time, notification toggle, SMS monitoring on/off (per-sender mutes in Phase 3), lock enabled and timeout, onboarding done, last inbox scan time. (No "unverified in totals" switch: unverified rows are always excluded until confirmed.)

Migrations: `exportSchema = true`, JSON schemas checked into `app/schemas`, `MigrationTestHelper` test for every version.

## 6. Screen navigation plan

```
App start ─▶ [Lock] (if enabled) ─▶ first run? ─yes─▶ Onboarding: Welcome → Privacy promise → SMS consent
                                         │                         (Allow / Use without SMS) → Notifications
                                         │                         → Pick accounts found → Initial scan progress
                                         no
                                         ▼
 ┌───────────────── Bottom nav (+ FAB "Add") ─────────────────┐
 │ Home           Transactions        Insights        Settings │
 └─────────────────────────────────────────────────────────────┘
 Home ─▶ Category detail(id, period) · Transaction detail(id) · Transactions(all) · Add income · Review queue · Report(ym)
 Transactions ─▶ Search/filters sheet · Transaction detail(id) ─▶ Edit · Review queue ─▶ Edit
 Insights ─▶ Period picker · Month detail(ym) · Category detail(id) · Reports list ─▶ Report detail(ym) ─▶ Export PDF/CSV
 Settings ─▶ Appearance · Currency · Reminders · Notifications · SMS (monitoring, rescan, paste/import SMS, custom parser rules)
             · Categories ─▶ Edit category · Merchant rules · Accounts ─▶ Edit account · Backup & restore · Export
             · App lock · Privacy · About/licences
 FAB ─▶ Add transaction sheet (Expense | Income | Refund | Transfer)
```

Deep links (notification actions): `hisaab://add?type=INCOME`, `hisaab://transaction/{id}`, `hisaab://review`, `hisaab://report/{yyyy-MM}`.
Large screens: `NavigationSuiteScaffold` switches to a navigation rail; list-detail panes on tablets for Transactions and Reports.

## 7. Analytics & history engine (core rules)

- Baseline = **completed** months only, oldest month = month of the first transaction. Missing months inside that range count as zero spend for the category; months before a category's first use are excluded for that category (handles new categories).
- Historical average = Σ completed-month spend / number of completed months in the window. Rolling 3/6/12-month averages use whichever months are available, labelled "based on N months".
- % change = (current − baseline) / baseline × 100; baseline = 0 → show "new spending" instead of ∞.
- **Current month:** compare **daily averages** (MTD spend / days elapsed vs baseline monthly / days in month), and label as "month-to-date". Fewer than 3 completed months → "Not enough history yet".
- Archived categories stay in history under their archived name; deleted categories must be reassigned first.
- Insights are worded neutrally ("higher than usual", not "overspent") and come from a fixed set of templates driven by thresholds (e.g. |Δ| ≥ 10% and ≥ ₹500).

## 8. Monthly reports

- `MonthlyReportWorker` runs daily (WorkManager, battery-friendly). If the previous month has no report, it builds one and saves revision 1 as a frozen JSON snapshot.
- Editing a transaction in a reported month sets `is_stale = true`; the report shows a "2 transactions changed since" banner with **Regenerate**. Regenerating creates revision N+1 and keeps old revisions.
- Export: PDF (framework `PdfDocument`, branded layout, charts drawn to Canvas) and CSV, saved via SAF `CreateDocument`.

## 9. Reminders & notifications

Channels: `transactions_detected`, `review_needed`, `income_reminder`, `monthly_report`.
- Income reminder: alarm on day 1 at the user's time in the local zone → receiver checks "income for this month exists?" → notify only if missing, with "Add income" (deep link) and "Remind in 3 days" actions. The dashboard card stays until income is added or the user dismisses it for the month.
- Reschedule on boot, time change, timezone change and reminder-setting change.
- Android 13+: request `POST_NOTIFICATIONS` during onboarding. If denied, the in-app card still works and Settings shows a "notifications off" hint.

## 10. Security

- SQLCipher DB with a Keystore-wrapped key (losing the Keystore entry = data loss, so the backup UI warns about this).
- Optional biometric/device-credential lock with timeout; `FLAG_SECURE` option to hide content in Recents.
- Account numbers stored as last 4 only. SMS bodies are never persisted (parse-and-discard); the system inbox is read-only to Hisaab.
- `android:allowBackup="false"`, `dataExtractionRules` exclude everything (backups are user-driven only).
- R8 full mode; release logging stripped.

## 11. Testing strategy

| Layer | Tools | Coverage |
|---|---|---|
| `:sms-parser` | JUnit5 + parameterised tests over `sms-corpus` | every template; debit/credit/UPI/ATM/refund/reversal/failed/interest/charges; OTP/promo negatives; unknown sender; malformed; duplicate fingerprints |
| Analytics | JUnit + kotlinx-datetime fixed clock | totals, %, savings, historical average, zero baseline, missing months, refunds, transfers, partial month |
| Database | Room in-memory + `MigrationTestHelper` (instrumented) | CRUD, unique/dedupe constraints, migrations, backup round-trip |
| Workers/alarms | `WorkManagerTestInitHelper`, Robolectric for receivers | reminder fires only without income, suppression, boot reschedule, permission denied, report scheduling |
| ViewModels | Turbine + fakes | state transitions |
| UI | Compose UI tests | navigation, add transaction, edit category, theme switch, dashboard updates, report screen, empty states |

## 12. Roadmap (phases)

Each phase ends with a working, installable build and green tests.

| Phase | Scope | Exit criteria |
|---|---|---|
| **0. Foundation** | Gradle project, version catalog, convention plugins, Hilt, chosen theme (design direction) with light/dark/dynamic/fixed, typography & tokens, nav shell with 4 tabs + FAB + empty states. Generate release keystore in `C:\Users\Kishan.Patel\.keystores`, signing config from `keystore.properties` | `assembleRelease` gives a signed APK; app launches offline |
| **1. Data core** | Entities, DAOs, Money type, seeded default categories & merchant rules, repositories, DataStore, unit/DB tests | CRUD + dedupe constraints tested |
| **2. Transactions, categories, accounts** | Add/edit/delete (all 4 types, date-time autofill), list with search/filters/sort, detail with source badge, category CRUD/archive/reassign, subcategories, accounts + balances, transfers | Manual tracking works end to end |
| **3. SMS engine** | `:sms-parser` + 10 bank templates + corpus tests, consent onboarding, receiver + worker, inbox backfill scan, dedupe, review queue, learn-from-correction, detection notifications, paste/XML/CSV fallback import, custom parser rules screen | Parser tests pass; live SMS shows up and notifies; denied permission path works |
| **4. Dashboard & Insights** | Analytics engine, home dashboard (overview, donut, trend, recent, insights), Insights tab (7 charts, period picker, drill-downs), category detail | Numbers match engine tests; charts theme correctly in light/dark |
| **5. Income, reminders, reports** | Income sources & attributed month, reminder alarm + card + snooze/dismiss + reboot handling, monthly report worker, snapshots/revisions, report UI, PDF/CSV export | Reminder/report tests pass |
| **6. Settings, backup, security** | All settings, JSON backup/restore (+ optional password encryption, validation, dedupe on import), CSV export, SQLCipher with Keystore, biometric lock, privacy & about screens | Restore round-trip test; encrypted DB file can't be opened without the key (verified) |
| **7. Polish & release** | Motion/transitions, accessibility (TalkBack, contrast, font scale 200%), tablet layouts, performance (baseline profile), F-Droid metadata (`fastlane/metadata`), reproducible-build notes, final signed release | Signed `app-release.apk`, test report, F-Droid metadata ready |

## 12.1 As built: Phase 3 differences from the plan

- **No WorkManager for SMS.** `SmsReceiver` processes each message inside `goAsync()` in an application-scoped coroutine, and inbox scans / file imports run in the same scope (`SmsBatchRunner`). Passing a message to a worker would write its text into WorkManager's database, which breaks parse-and-discard. WorkManager arrives in Phase 5 for reports and reminders only.
- **Accounts are created automatically** the first time an SMS names a bank + last 4 digits (e.g. "HDFC Bank ••4521", opening balance 0). An existing account with the same last 4 digits and a similar bank name is reused.
- **What counts straight away:** confident debits, salary, interest and refunds (confidence ≥ 80). Plain credits, cash deposits, low-confidence messages, possible double alerts and detected self-transfers wait in the review queue, unconfirmed.
- **Self-transfers:** a debit on one account and a same-amount credit on another within 10 minutes are merged into one TRANSFER, left unconfirmed in case it was a coincidence.
- **Reversals** mark the original debit IGNORED (out of totals) and record the reversal as EXCLUDED, linked to it. Failed payments are recorded as EXCLUDED.
- **Unknown business senders** are trusted only if the message names an account number. Personal numbers are always skipped and are not written to `sms_log`.
- **CSV import is messages** (sender, message, date). A CSV import of transactions belongs with backup/restore in Phase 6.
- **Custom parser rules** use one regex with named groups (`amount` required; `merchant`, `account`, `ref`, `date` optional) plus a direction; `field_map_json` is stored as `{}`.
- **Not done:** per-sender mutes (moved to Phase 6 settings). Parser tests use JUnit 4 (same as the app) instead of JUnit 5.
- **Notification links** are explicit intents to MainActivity with `hisaab://` URIs handled by Navigation. No exported intent filter, so other apps can't open them. On the lock screen, notifications show only "Transaction recorded" / "needs confirming".

## 12.2 As built: Phase 4 differences from the plan

- **Charts use Compose Canvas, not Vico.** Donut, bar (single, grouped, stacked) and line charts are in `core/ui/charts/Charts.kt`. This avoids a dependency, keeps theming in one place, and the drawing code can be reused for PDF reports in Phase 5. Amounts stay `Long` minor units; they become `Float` only to place pixels.
- **Tooltips** work by tap-to-select: the exact amount appears in a caption line above the chart, which TalkBack also reads. Every chart has a content description that lists its values.
- **Analytics engine** is `domain/analytics/Ledger.kt` (pure Kotlin, integer maths: percentages round half away from zero). Spending = confirmed expenses − refunds. Categories with no net spending are left out of breakdowns. Subcategories count towards their parent.
- **Current month:** compared with the average scaled to the days elapsed (category detail, insights), and on Home with last month up to the same day. A partial month is never compared with a whole month.
- **Charts start at the first record**, so months before the app had data don't show as ₹0. Rolling 3/6/12-month averages appear only once that many full months exist.
- **Insights** (`InsightGenerator`) come from fixed templates. A change is mentioned only if it is ≥10% and ≥₹500. "So far this month" comparisons start on day 5. Arrows show direction, colours stay neutral, and there's a note when history is short.
- **Drill-downs:** category detail (month switcher, history chart, stats, transactions) and month detail (overview, observations, categories with change vs last month, daily chart, transactions). Month detail is the starting point for Phase 5 reports. The `hisaab://report/{yyyy-MM}` link arrives with reports.
- **Payment-method chart** depends on the payment method saved with each transaction. Manual entries without one show as "Other", and the chart says so.

## 12.3 As built: Phase 5 differences from the plan

- **No WorkManager.** One inexact `AlarmManager.setAndAllowWhileIdle` alarm (no `SCHEDULE_EXACT_ALARM`) fires at the soonest of: the income reminder (day 1–28 at the chosen time, local zone), the report check (the 1st at the same time) and the end of a snooze. `MonthlyTasks` makes last month's report if missing, posts the income reminder if due, and schedules the next alarm. Every step is idempotent. It also runs quietly on app start, which catches up after a missed alarm. `SystemEventsReceiver` (boot, time set, time zone change, package replaced) reschedules; after a reboot a missed reminder is still shown.
- **Income reminder:** notification only when the month has no confirmed income, the reminder time has passed, and it isn't dismissed. "Remind in 3 days" snoozes and notifies once more when the snooze ends. The home card shows all month until income exists, with Add / Later (3 days) / Dismiss. The notification is cancelled as soon as income is added. State lives in `reminder_state`.
- **Reports** are frozen JSON snapshots (`MonthlyReport`, schema 1; amounts as minor units; category names, icons and colours copied in). Contents: overview, categories against the previous month and against the average (baseline = completed months before the report month, from the category's first use), increases and decreases (including new and stopped categories), history (average, rolling 3/6/12, highest and lowest month including this one, a 12-month trend, last 3 months against the 3 before, categories up or down three months running), insights, payment methods, daily spending.
- **Staleness is computed, not stored.** Each report keeps `(id, hash)` of the counted transactions in its month (hash of amount, type, category, method and day). The detail screen counts added, removed and changed rows and offers "Make a new revision". Note edits don't count. Changes in other months (which affect comparisons) aren't tracked. The `is_stale` column is unused.
- **Auto-generation** covers only the last completed month. Older months (e.g. from an inbox backfill) get a "Make report" button in the list. Reports are never made for the current month.
- **Export:** PDF via `PdfDocument` (A4, real text, header band, overview tiles, trend chart, categories table, changes, history, observations, footer with page numbers), and CSV as one uniform table (`section,item,amount,share_pct,...`, decimals from minor units, UTF-8 BOM, formula-injection-safe text). Both are saved through SAF `CreateDocument`.
- **Deep links:** `hisaab://report/{yyyy-MM}` (report-ready notification) and `hisaab://add?type=INCOME` (reminder notification).

## 12.4 As built: Phase 6 differences from the plan

- **Database encryption is real and tested.** SQLCipher for Android 4.6.1 (AES-256) through Room's `openHelperFactory`. The 32-byte database key is random, stored in `no_backup/db.key`, and wrapped with a non-exportable AES-GCM key in Android Keystore (`hisaab_database_key`). It's used as a raw key (`x'...'`), so there's no slow passphrase derivation. The Keystore key doesn't require the device to be unlocked, because SMS and alarms need the database in the background.
- **Existing installs are migrated** on first start: a plaintext `hisaab.db` is copied with `sqlcipher_export` into `hisaab.db.encrypting`, the copy is checked (opens with the key, same transaction count), and only then replaces the original. If anything fails, the original is untouched.
  - Two traps: `ATTACH` uses the main database's open flags, so the plain database is opened with `CREATE_IF_NECESSARY`; and all statements run in a `postKey` hook on the one primary connection.
- **Verified:**
  - Instrumented tests (`app/src/androidTest`, run with `connectedDebugAndroidTest`): Android's SQLite and a wrong key both fail to open the file, the right key works, the marker text isn't in the file, migration keeps data, and the key file doesn't hold the raw key.
  - On the emulator: the migrated database is unreadable by a plain SQLite client, and there's no merchant text in the database or WAL.
  - Uninstalling deletes the Keystore key, which the backup screen warns about.
- **Backup/restore:** JSON with an optional password (PBKDF2-HMAC-SHA256 with 310k iterations, then AES-256-GCM with the header as associated data). Restore merges and never deletes. See `docs/BACKUP_FORMAT.md`. There's also a transactions CSV export. Everything goes through SAF; there's no storage permission.
- **App lock:** `BiometricPrompt` with BIOMETRIC_STRONG|DEVICE_CREDENTIAL (BIOMETRIC_WEAK|DEVICE_CREDENTIAL before Android 11).
  - It locks on the first open in a process, and after being away for the timeout (at once, 1, 5 or 15 minutes). Configuration changes don't count as leaving.
  - Turning it on or off needs the phone's lock, and it can't be turned on without a screen lock.
  - `FLAG_SECURE` applies while locked, and optionally always ("Hide in recent apps").
  - `MainActivity` is now a `FragmentActivity`.
- **Currency** stays INR only. Amounts carry their currency, but totals would mix currencies with no conversion, so the setting is informational until multi-currency totals are designed.
- **APK size** went from 2.2 MB to about 25 MB, from SQLCipher's native libraries for 4 ABIs. Publishing as an App Bundle (AAB) brings a per-device download to roughly 8-9 MB.
- **Settings:** reminders and notifications, security, Backup & export, currency, and a Privacy & about screen (what's stored, permissions, licences).

## 12.5 As built: Phase 7 differences from the plan

- **Motion:** tabs cross-fade; detail screens slide in a little from the end and slide back on return. The system "Remove animations" setting turns this off.
- **Accessibility:**
  - An automated uiautomator pass over the main screens checked for unlabelled controls and touch targets under 48 dp.
    - Fixed: the extended "Add" FAB had no accessible name, and the donut legend rows were 36 dp tall.
  - Contrast was computed for every text/background pair in both themes. All meet WCAG AA (worst text pair 4.67:1).
  - At 200% font scale:
    - Tab labels grow up to 1.5x on one line.
    - Chart headers wrap their switch under the title (FlowRow).
    - 4-option segmented pickers (transaction type, lock timeout) go two per row.
  - A TalkBack walk-through by a person is still worth doing before release. The automated pass reads the same semantics tree, but not reading order.
- **Tablets:** the existing NavigationSuiteScaffold gives a navigation rail. All screens are capped at 840 dp wide and centred. There are no two-pane layouts; the screens are single-column lists, so a second pane wouldn't add much.
- **Performance:** a `:baselineprofile` module (Macrobenchmark 1.4.1, since 1.3.x can't read Android 16 profile output) generates `baseline-prof.txt`, shipped through `profileinstaller`.
  - Cold start on the emulator is about 10-25% faster.
  - The R8 startup profile (DEX layout) is off because it made `classes.dex` differ between clean builds.
- **Reproducible build:** two clean builds were byte-identical. Notes and toolchain are in `docs/RELEASE.md`.
- **F-Droid:** `fastlane/metadata/android/en-US` has the descriptions, changelog, a 512 px icon and 4 screenshots. A draft recipe is in `docs/fdroid/app.hisaab.yml`.
- **Icon:** the final adaptive icon is a 2x2 "bento" with a rupee tile, plus a monochrome themed-icon variant.
- **Release:** a signed `app-release.apk` and the test report are in `docs/RELEASE.md`. Open before the first publish:
  - choose a licence
  - confirm the name and package id
  - set the versionName
  - publish the repository

## 12.6 After release prep: merchant categorisation and older SMS

PennyWise was used as a reference for behaviour only. The rules, word lists and code are Hisaab's own.

- **Built-in dictionary:** brands plus shop-type words ("kirana", "bakers", "medicals", "salon") for local businesses.
  - Shop words have lower priority (-10), so a brand always wins ("Starbucks Mart" is Food).
  - Between two shop words, the longer phrase wins ("car rental" beats "rental").
  - Wallets whose names start with a brand ("amazon pay", "ola money") are PREFIX rules for "Other", so they aren't filed as that brand. Plain wallet names get no rule, so "PAYTM*KFC" is still Food.
- **Database version 2:** the schema is unchanged. The migration adds missing built-in rules with `INSERT OR IGNORE` and skips any whose category was deleted. Learned rules are kept.
- **Learning:**
  - Picking a category for a merchant also moves that merchant's earlier transactions of the same kind that are still in "Other" or have no category.
  - Nothing is learned from channel names ("UPI payment", "ATM …", "NEFT transfer", phone numbers) or from a pick of "Other".
  - A snackbar from the app shell says what moved and offers **Undo**. Undo restores the previous rule and moves the rows back, except ones edited again since. It does nothing if the merchant was re-learned in the meantime.
- **Older SMS:** SMS settings has **Scan older messages** (6 months / 12 months / 2 years / everything on the phone).
  - Messages already seen are skipped by fingerprint.
  - Each transaction is dated from the message itself, so it lands in the month it happened.
  - The regular scan's starting point never moves backwards.
- **Transactions list:** when it goes beyond the current month, it gets month headers. Tapping one opens that month's summary.

## 12.7 Stored SMS, merchant names and merchant rules

- **Database version 3:** `sms_log` gains `body` and `reject_reason`, plus an index on `received_at`.
  - The rules for what's kept are in `SmsTextPolicy`. Text is capped at 2,000 characters.
  - Rows logged before v3 have no text. **Bank messages › Add text of older messages** reads the inbox once and fills them in by fingerprint. Messages that were turned down are re-parsed only to learn why; no transaction changes and nothing is notified.
- **Bank messages screen** (Settings › SMS detection):
  - Filters (all, not read, became transactions, duplicates) and search over the text and sender.
  - Each message shows what Hisaab made of it. Actions: copy, open its transaction, or **Make a rule from this**, which opens the custom parser rule editor with the message as the sample.
  - Menu: export as CSV, add text of older messages, delete stored text.
  - The CSV's first three columns (sender, message, date) can be imported again.
  - Deleting text keeps the fingerprints, so messages aren't processed twice.
- **Transaction detail** shows the original SMS when its text is stored.
- **Backups:** `smsMessages` is filled only in password-protected backups. Restore adds messages by fingerprint and fills text for ones already seen.
- **Merchant names (parser):**
  - A name in brackets after a VPA wins: "rk12@okaxis (RAMESH KUMAR)" becomes "Ramesh Kumar".
  - Gateway prefixes are dropped (RAZORPAY\*, PAYU\*, PAYTM\* …).
  - Legal suffixes are dropped (Pvt Ltd, Private Limited, Ltd, LLP, Inc).
  - Trailing refs, dates and a final country code are dropped ("STARBUCKS PUNE IN").
  - Bank footers ("SMS BLOCK…", "call…") are never taken as a merchant.
- **Merchant rules screen** (Settings › Merchant rules):
  - Lists your rules, learned rules and built-in rules (built-in ones folded by default), with search.
  - The editor sets the match type (contains / is / starts with / regex), category and an optional "Show as" name, and has a "try it" box that says whether a name matches and which rule wins.
  - Saving makes the rule a USER rule. It renames the existing transactions it decides and files the ones still in Other; ones the user filed elsewhere keep their category.
  - New SMS transactions take the "Show as" name. Categorisation still uses the raw name.
  - When you change the category of a renamed merchant, the rule that renamed it is updated, rather than learning an EXACT rule on the new name that future raw names would never match. Undo restores it.
  - Built-in rules can be edited or deleted. Future dictionary migrations must insert only newly added rules (note in `DefaultSeed`).
- **Migration tests:** `MigrationTest` (Robolectric + `MigrationTestHelper`) upgrades a v1 database to the latest and validates the schema. Schemas are assets of debug builds only.

## 12.8 Transaction groups (0.1.0)

- A **group** (`txn_groups`, Room v4) is a user-made bucket: name (unique, any case), icon, colour, archived.
  `transactions.group_id` is optional, `ON DELETE SET NULL`: deleting a group never deletes transactions.
- Groups are orthogonal to categories. Every grouped expense still has its own category, so category analytics
  are unchanged. Any type can be in a group (a card-bill transfer can sit with the spends it pays for).
- Counting rules are the Ledger's: `Ledger.groups(range)` returns each group's spending plus an ungrouped (null)
  row, so the rows add up to the period's spending. Groups are a split, never extra spending.
- Card spends count in the month they were made; the bill payment is a transfer. `GroupSummary` shows paid vs
  spent and flags a bank-transfer expense within 10% of the card spends, when the group has no transfer, as a likely bill payment
  saved as an expense (it would be counted twice).
- Activity collapses a group's matching transactions into one row at its first member's position
  (`ListEntries`); rows inside an open group don't repeat the group name.
- Monthly reports gain `groups` (top 5, name/icon/colour copied in). Shown in the app only; the PDF and CSV report
  exports are unchanged. The report source signature doesn't include the group, so regrouping doesn't mark old
  reports as changed.
- Backup format 2 adds `groups` and `groupId`; version 1 files still restore. The transactions CSV gains `group`.

## 12.9 Recurring entries, investments and v5 categories (0.2.0)

- **Recurring rules** (`recurring_rules`, `recurring_amounts`, Room v5): an EXPENSE or INCOME logged every month on
  `day_of_month` (1–31; a shorter month uses its last day) at 09:00 local time. `posted_through` is the last month
  logged or skipped. `RecurringSchedule` (pure) holds the date maths; `RecurringRepository.postDue()` logs every due
  month oldest first and can be run again safely. It runs from `MonthlyTasks` (alarm, app start, reboot); the alarm also
  fires at the next recurring due date.
- Logged rows have `source = RECURRING`, `recurring_rule_id` and `recurring_month`; a unique index allows one row per
  rule and month. Deleting a logged row ("Skip this month") doesn't bring it back, since `posted_through` has moved past it.
  Skip refuses a row a bank SMS was merged into (it records a real payment), and merging clears the row's notification.
  Deleting a rule keeps its rows (`ON DELETE SET NULL`).
- **Amounts** change by month: the amount for a month is the latest change starting on or before it, so past rows
  never change. If this month is already logged, the editor asks once whether to change it too or start next month.
- Pausing stops logging; resuming skips the months due while paused. "Make recurring" on a transaction links it as its
  month's entry, and the months between then and now count as handled (no backfill).
- Income can **count in the next month** (suggested from day 25), for end-of-month salary.
- **Possible duplicates**: a bank SMS of the same type, within ±3 days and ±10% of the amount of a logged row (or a
  logged row near an earlier SMS), is saved UNVERIFIED with `duplicate_of_id`; salary and bills vary a little. The user
  picks Merge (keep the logged row, take the SMS's amount, account, references and date; the counted month follows the
  new date with the rule's next-month shift; delete the SMS row) or Keep both. "Confirm all" on Review leaves these alone.
- **Investments**: `categories.is_investment` on a top-level expense category (built-in Investments, or any the user
  marks in the category editor); its subcategories follow it. The v5 migration flags a user-made top-level
  "Investments", which blocks the built-in one. Ledger, `Totals` and `GroupSummary` leave them out of spending;
  `invested` is shown with Saved on Home, Insights, reports (screen, PDF, CSV) and list totals.
- **v5 categories** have fixed ids from 1001 and `SeedCategory.since = 5`. The migration inserts only those, skipping one
  whose parent the user deleted and one the user already made with the same name. Fruits and Vegetables are
  subcategories of Groceries; the built-in fruit and vegetable shop words move there unless the user changed them.
  `DefaultSeed.rulesV5` are the only rules the v5 migration inserts; the v1→2 migration uses `rulesBeforeV5()`.
- Backup format 3 adds recurring rules, the transactions' recurring link and the investment flag. Restore matches
  rules by name and type; the duplicate link isn't kept.

## 12.10 Faster entry (0.3.0)
- **Learned defaults**: `EntryHistory` (pure) ranks the latest 2,000 confirmed transactions; nothing extra is stored.
  Method and account are learned as a pair from the last 20 matching rows, trying the merchant, the category, its
  parent family, then all rows of the type. UPI is only the starting value when there is no history.
- What the user picks is never replaced; picking one of method and account narrows the history for the other.
  Unconfirmed rows, SMS rows with an unknown method and archived accounts aren't learned. Editing fills in nothing.
- **Merchant autocomplete** offers up to 5 past names of the same type. Merchant rules still decide the category;
  the merchant's last category is used when no rule matches. Clearing the name clears a category it filled in.
- Picking a category teaches the merchant rule for future entries only: existing transactions are no longer moved out of
  "Other", and saving shows no message. This replaces the refile and Undo described in 12.6 and 12.7.
- **0.3.1**: rows logged by a recurring rule no longer teach a payment (their method is only assumed), and picking a
  category never changes a rule the user wrote, including one that renames the merchant (this replaces 12.7).
  0.3.0 was only installed locally, never tagged.
- **`PickerSheet`** (search and icon grid) is shared by categories and groups. The editors show 6 frequent categories
  plus "All categories", and one row for the group.

## 12.11 Receipt scanning (0.5.0)

- **Entry points**: the Scan tab (camera app through `FileProvider`, or the photo picker) and an
  `ACTION_SEND image/*` share target. No new permissions. A shared image waits for onboarding and the app lock.
- **Always confirmed**: a scan only fills the add screen. It never replaces what the user typed, and warns about an
  expense with the same UPI reference, or the same amount on the same day. The UPI reference is saved, so a bank SMS that
  arrives later is recognised as the same payment. If that SMS has another amount, it's held under "Already logged?" to
  merge (the bank's amount wins) or keep.
- **Engine** (`receipt/ocr`): PP-OCRv5 mobile detection and English recognition on ONNX Runtime. Tesseract was compared:
  it missed the main amount on 2 of 4 rendered UPI screens and the total on a simulated bill photo. Models come from
  `huggingface.co/PaddlePaddle` (`PP-OCRv5_mobile_det_onnx`, `en_PP-OCRv5_mobile_rec_onnx`, Apache-2.0).
- **The missing "₹"**: the model never writes it and often turns it into a digit ("₹500" → "2500"). It does leave a tiny
  score where the sign was. On 384 rendered amounts in 8 fonts that separated "misread" from "left out" every time, with
  no false alarms on 192 plain numbers. `LineDecoder` uses it; weak scores leave the amount blank and offer both readings.
- **Parser** (`domain/receipt`: `ReceiptRows`, `ReceiptAmount`, `ReceiptParser`): pure Kotlin. Joins labels and values into rows, ranks totals by their label, day-first
  dates. A plain number beside an amount under one "Total" is an item count. With no labelled total the amount stays blank and the largest figures are offered.
- **Measured** on 85 bills: 6 phone photos of the owner's bills and 79 public samples (19 Indian shop and restaurant
  receipts, 12 Indian pharmacy invoices, 26 computer-made Indian invoices, 12 Sri Lankan fuel slips, 10 Malaysian
  receipts). The amount was filled in correctly on 78, left blank with the right one offered on 6, and wrong by 0.01 on 1
  (a blurred digit). Real GPay and PhonePe screenshots haven't been tested.
- `BillSamplesTest` scans those bills and fails if any is read worse than before. They're private, so `bill-samples/` is
  ignored by git and the test is skipped without it. `bill-samples/expected.tsv` holds the answers and says how to add a bill.
  `ReceiptParserTest` and `OcrEngineTest` cover the same rules with made-up text and always run.
- Photos taken sideways or upside down are turned before reading, and `PageTilt` follows a slope that changes down the page.
- "Paid via Card" doesn't say debit or credit, so the user is asked to choose.
- **Scan animation** (`ReceiptScanView`): the add screen shows the image while it's read. A line sweeps over it until the text
  is located, then each line of text is outlined and fills in as it's read, from `ReceiptProgress`, so it shows real progress.
  Boxes are mapped back to the photo as taken. It then fades to the filled-in form. With system animations off there is no sweep.
- **Privacy**: camera photos are deleted once read (leftovers over an hour old at the next start), other images are never copied, and the
  preview lives in memory only. No receipt text is stored or logged.
- **Size**: the APK grew from 24.9 MB to 52.9 MB, with native libraries now compressed. ONNX Runtime stays at 1.22.0:
  later Android builds are up to twice as large. Tests use the 1.20.0 desktop build, because later Windows builds don't
  load in Android Studio's JDK.

## 12.12 Bill items (0.5.0)

- **Model**: a transaction has optional `lines` (`BillLine`: ITEM, TAX or CHARGE). A line without a category follows the
  expense's own. `Transaction.parts()` splits a bill by category and always adds up to the amount: whatever the lines don't
  explain goes to the expense's category, so totals never depend on how well a bill was read.
- **Reports** (`Ledger`, `Totals`) work on parts but count a bill once. Search and category filters look at items. Report
  hashes include items only when there are some, so older saved reports aren't marked out of date.
- **Storage**: database v6 adds `transaction_lines` (deleted with its transaction). Backup version 4 and the CSV include items.
- **Reading** (`ReceiptItems`): rows between the column headings and the totals. A quantity is kept only when quantity × rate
  equals the amount. Bills print one tax several times, or mention tax the prices already include, so the fewest charges that
  bring the items to the total are used. CGST, SGST, IGST and VAT become one "Tax" line. Without headings, items are kept only
  when they add up. Items that add up also settle a doubtful total.
- **Learning** (`EntryHistory.lineCategory`): by item name from saved bills, at the same shop first, then any shop. Tax starts
  in Taxes. No separate rules table.
- **Scan tab**: hands the image to `SharedReceipt`, so scanned and shared images open the add screen the same way. When the
  payment is already recorded without items, they can be added to that expense.
- **Already recorded?** (`ScannedPayment`): same UPI reference, same amount that day, or same amount at a similar shop name
  within 3 days; under a rupee apart counts as the same. Also a bill entered item by item: a group that adds up to it that
  day, or entries matching items worth at least half of it. The receipt card warns, and Save asks before adding a second one.
- **Measured** on the 73 sample bills that aren't fuel slips: items add up to the bill on 56, and on all 6 of the
  user's own. Most of the rest have a misread digit. `BillSamplesTest` checks the item counts.

## 12.13 As built: Bento Lift redesign

Replaces the navigation described in section 6 and the tablet rail in 12.5.

- **Navigation:** a floating bar (`FloatingBar`) with Home, Activity, Scan and More, and a separate round + that opens the new-expense form directly. It shows on those three pages only, on every screen size. Pages under it end with `floatingBarSpace`, so the last row scrolls clear.
- **More** opens a bottom sheet (`MoreSheet`, entries in `MoreDestination`): Insights, Reports, Accounts, Groups, Recurring, Categories, Merchant rules, Bank SMS, Backup, Settings. Insights and Settings are ordinary pages with a back button. Settings no longer repeats the links that are in the sheet.
- **Paste SMS** is also a button on a new entry. Saving from there drops the empty form.
- **Home:** running total against last month (`PaceChart`), income and saved tiles, and recurring entries due in the next 14 days.
- **Daily spending** is a calendar (`SpendCalendar`) in Insights and month details. Days are shaded by rank in quarters, so one large payment doesn't wash out the rest.
- **Shared parts** are in `core/designsystem/component`: `HeroTile`, `CardSlice`/`cardItems` (lazy rows that read as one card), `HisaabChip`, `SegmentedChoice`, `HisaabTextField`, `AddFab`, `FigureText` (amounts shrink to fit and are never cut).
- **Chart colours** are separate from text colours (`HisaabExtendedColors.chart`). They are for marks only, as some lack the contrast for text.

## 12.14 Budgets (0.8.0)

- **Model** (`domain/budgets`): a monthly limit for all spending or for a top-level category. `BudgetCalculator` reads this month's
  figures from `Ledger`, so refunds, subcategories, bill items, transfers and investments count exactly as they do elsewhere.
  Percentages round down, so 100% always means the limit was reached. "A day" spreads what's left over the days left, today included.
- **No history:** changing a limit applies to the current month. Past months don't show budget results.
- **Storage:** database v7 adds `budgets`, removed with its category. One per category; `BudgetRepository.set` keeps the overall one
  single, because SQLite's unique index allows repeated NULLs. Backup version 5.
- **Alerts** (`BudgetAlerts`): at 80% and 100%, once a month each, only the higher when both are passed at once. `markAlerted` is a
  single conditional UPDATE, so two checks can't both announce a level. Checked after a live SMS, a notification button, saving or
  confirming a transaction, and the monthly tasks. Inbox scans, imports, restores and new limits mark levels without notifying.
- **Screens:** Budgets (More and the Home card), the Home card with up to three categories at 80% or more, and the category page.
- **Not included:** recurring payments still due this month aren't taken off what's left; alert levels are fixed.

## 13. Build & signing (no standalone Java)

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
& "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -v -keystore C:\Users\Kishan.Patel\.keystores\hisaab-release.jks `
  -alias hisaab -keyalg RSA -keysize 4096 -validity 10000
.\gradlew.bat :app:assembleRelease      # or Build ▸ Generate Signed App Bundle/APK in Android Studio
```

`keystore.properties` (git-ignored) holds the path, alias and passwords. They're read in `app/build.gradle.kts`, never committed.

## 14. Module layout note

Phase 0 starts with two Gradle modules — `:app` (layered packages `core/…`, `data/…`, `feature/…` mirroring section 4) and the pure-JVM `:sms-parser`. Package boundaries follow section 4 so features can be split into Gradle modules later if build times warrant it; one developer doesn't need 15 modules on day one.
