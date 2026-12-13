# M-Pesa Finance Intelligence: Architecture & Implementation Plan

Status: **Approved** (recommendations accepted; see [DECISIONS.md](DECISIONS.md)). Phase 1 in progress.

## 1. Repository structure (monorepo)

```
pesa-intelligence/
├── android/                     # Native Android app (Gradle multi-module)
│   ├── app/                     # Application shell, DI wiring, navigation
│   ├── core/
│   │   ├── model/               # Pure Kotlin domain models (no Android deps)
│   │   ├── parser/              # M-Pesa SMS parser (pure Kotlin/JVM, unit-testable)
│   │   ├── ledger/              # Balance & reconciliation engine (pure Kotlin)
│   │   ├── analytics/           # Summaries, insights, recurring detection (pure Kotlin)
│   │   └── common/              # Money type, time (Africa/Nairobi), Result types
│   ├── data/
│   │   ├── db/                  # Room entities, DAOs, migrations
│   │   ├── repository/          # Repository implementations
│   │   ├── sms/                 # BroadcastReceiver, SMS inbox import
│   │   ├── forwarding/          # Outbox, WorkManager workers, webhook client
│   │   ├── sync/                # Backend sync client + workers
│   │   └── security/            # Keystore wrapper, app lock, encrypted prefs
│   └── feature/                 # Compose UI: home, transactions, analytics, budgets, settings
├── backend/                     # FastAPI service
│   ├── app/{api/v1,core,models,schemas,services,db}
│   ├── alembic/
│   ├── tests/
│   └── docker-compose.yml
├── fixtures/sms/                # Synthetic/anonymized SMS fixtures (shared by Android + backend tests)
├── docs/                        # Architecture, API, webhook contract, Windows setup, backup/restore
└── README.md
```

Key decision: parser, ledger and analytics are **pure Kotlin/JVM modules**. They run in fast unit tests on a laptop with no emulator and no Android SDK, which suits an i5-6300U/8 GB machine.

## 2. Android architecture

- Clean Architecture: `feature (UI + ViewModel) -> domain (use cases, core/*) -> data (Room, network, SMS)`.
- MVVM with `StateFlow`, Compose Material 3, Navigation Compose with 5 tabs (Home, Transactions, Analytics, Budgets, Settings).
- DI: Hilt would add KSP/kapt load on your hardware. **Proposal: manual DI (constructor injection + a small `AppContainer`)** to keep builds light. Can switch to Hilt if you prefer.
- Money is stored as **integer cents (Long)**, never floating point. Timestamps stored as UTC epoch millis, displayed in Africa/Nairobi.

### SMS reception flow

1. `SmsReceiver` (manifest-registered `BroadcastReceiver`, `android.provider.Telephony.SMS_RECEIVED`) receives the message. Requires only `RECEIVE_SMS`.
2. Sender filter (`MPESA`) plus content signature check. Non-M-Pesa messages are dropped immediately and never stored.
3. `goAsync()` hands off to a short coroutine that persists the raw record in `sms_records` **before anything else**, then enqueues a unique `ProcessSmsWorker`.
4. Worker: parse, validate, dedupe, write `transactions`, categorize, and write outbox rows for each matching webhook. Unknown formats are stored with status `UNPARSED` (never silently dropped) and shown in Parser Diagnostics.
5. `DeliveryWorker` (WorkManager, network-constrained, exponential backoff) sends outbox rows.

Optional historical import reads the SMS inbox and requires `READ_SMS`. This is a **separate, opt-in permission** requested only when the user taps "Import history".

## 3. Database schema (Room)

| Table | Purpose / key columns |
|---|---|
| `accounts` | id, name, type (MPESA, CASH), opening_balance_cents |
| `sms_records` | id, received_at, sender, body (encrypted-at-rest option), fingerprint, status (RECEIVED/PARSED/UNPARSED/DUPLICATE), parser_version, error |
| `transactions` | id (UUID), account_id, reference (nullable, unique per account when present), fingerprint (unique), type, direction, amount_cents, fee_cents, currency, occurred_at, counterparty_id, merchant_id, till, paybill, account_ref, reported_balance_cents, fuliza_amount_cents, fuliza_outstanding_cents, category_id, source (SMS/MANUAL/IMPORT), confidence, linked_transaction_id (reversals), sms_record_id, created_at |
| `counterparties` | id, name, phone, normalized_key |
| `merchants` | id, name, till, paybill |
| `categories` | id, name, icon, is_system |
| `category_rules` | id, match_type, pattern, category_id, origin (SYSTEM/USER_APPROVED) |
| `transaction_notes` | transaction_id, note, updated_at |
| `budgets` | id, category_id (nullable = overall), period (WEEK/MONTH), amount_cents, start_date, archived |
| `savings_goals`, `savings_contributions` | goal target, target_date, manual contributions |
| `recurring_patterns` | key, interval_days, avg_amount_cents, confirmed (user), last_seen |
| `webhook_configs` | id, name, url, enabled, auth_type, header_refs (secrets in Keystore), types_filter, payload_format, include_raw (default false), signing_enabled |
| `webhook_outbox` | id, webhook_id, transaction_id, idempotency_key (unique), status (PENDING/SENDING/DELIVERED/FAILED/DEAD), attempts, next_attempt_at, last_http_status, failure_class |
| `webhook_delivery_log` | id, outbox_id, attempted_at, http_status, duration_ms, failure_class (no secrets) |
| `sync_records` | id, entity, entity_id, version, device_id, synced_at, state |
| `financial_snapshots` | id, as_of, confirmed_balance_cents, estimated_balance_cents, basis |

Migrations: Room `exportSchema = true`, schema JSON checked into git, `MigrationTestHelper` tests per version.

## 4. Parser interface & transaction model

```kotlin
interface MpesaParser {
    val version: String
    fun parse(sms: IncomingSms): ParseResult
}

sealed interface ParseResult {
    data class Parsed(val tx: ParsedTransaction, val confidence: Confidence, val ruleId: String) : ParseResult
    data class Unrecognized(val reason: String) : ParseResult   // stored, surfaced in diagnostics
    data object NotMpesa : ParseResult                          // filtered out
}

data class ParsedTransaction(
    val reference: String?,
    val type: TxType,            // 18 categories from spec §5
    val direction: Direction,    // IN, OUT, NEUTRAL
    val amountCents: Long,
    val currency: String,        // "KES"
    val occurredAt: Instant?,    // null if not present; never invented
    val counterpartyName: String?, val counterpartyPhone: String?,
    val merchantName: String?, val till: String?, val paybill: String?, val accountRef: String?,
    val feeCents: Long?, val fulizaCents: Long?, val fulizaOutstandingCents: Long?,
    val reportedBalanceCents: Long?,
    val originalReversalRef: String?,
)
```

- Design: ordered list of `ParseRule`s (regex + extractor), each with an id and fixture coverage. First high-confidence match wins; a classifier handles type; shared extractors handle amounts, dates, phone numbers.
- Confidence: `HIGH` (all core fields matched), `MEDIUM` (core fields, some optional missing), `LOW` (classified but incomplete, flagged for user review).
- **Important caveat:** I will build rules and fixtures from the formats I know. Safaricom changes templates, so real-world coverage must be validated against your own messages. Parser Diagnostics will let you export *redacted* unrecognized messages so we can add rules without you sharing raw SMS.

### Deduplication
1. Primary key: M-Pesa reference (e.g. 10-character code) per account.
2. Fallback fingerprint: SHA-256 of `type | amount | occurredAt(minute) | counterparty/till/paybill | reportedBalance`.
3. Unique indexes enforce both at the database level; imports, retransmissions and sync all go through the same insert path.

### Reversals
Reversal rows are stored separately and linked via `linked_transaction_id` when the original reference is in the message or uniquely matchable. The ledger treats the pair as a net effect; analytics exclude both from income/expense when fully reversed.

## 5. Ledger & balance

- Ledger entries derived from transactions: amount, fee, direction. Fuliza borrowing/repayment tracked as a liability, not income.
- **Confirmed balance** = the latest `reported_balance` from an SMS. **Estimated balance** = last confirmed balance plus ledger movements after it, or from opening balance when none exists.
- Gap detection: if a reported balance disagrees with the ledger's expectation beyond a tolerance, flag "missing records" and mark the displayed figure as estimated.
- Reconciliation tool: user enters a statement balance for a date; the app shows the delta and candidate causes.

## 6. Webhook JSON contract (v1)

```http
POST {url}
Content-Type: application/json
Idempotency-Key: <uuid>
X-Pesa-Timestamp: 1765630000
X-Pesa-Signature: sha256=<HMAC-SHA256(secret, timestamp + "." + body)>
<custom user headers / bearer token>
```
```json
{
  "schema_version": "1.0",
  "event": "transaction.created",
  "event_id": "uuid",
  "device_id": "uuid",
  "sent_at": "2026-12-13T16:10:00+03:00",
  "transaction": {
    "id": "uuid",
    "reference": "ABC1D2E3F4",
    "type": "SEND_MONEY",
    "direction": "OUT",
    "amount": { "value": "1500.00", "currency": "KES" },
    "fee": { "value": "23.00", "currency": "KES" },
    "occurred_at": "2026-12-13T15:58:00+03:00",
    "counterparty": { "name": "JOHN D", "phone": "0712***456" },
    "merchant": null,
    "category": "Family and friends",
    "balance_reported": { "value": "3200.50", "currency": "KES" },
    "confidence": "HIGH"
  }
}
```
- Minimal data by default; phone numbers masked unless the user opts in. `raw_message` is included **only** if the per-endpoint opt-in is on.
- Success = HTTP 2xx. 4xx (except 408/429) = permanent failure, goes to DEAD after review. 5xx/timeout/network = retry with exponential backoff and jitter (30s base, cap 6h, max 10 attempts by default), then DEAD with manual retry available.
- Receivers dedupe on `Idempotency-Key`.
- HTTPS required, except HTTP to explicitly marked local-dev hosts (localhost, 10.x, 192.168.x, 172.16-31.x).

## 7. Backend API (FastAPI, `/api/v1`)

| Area | Endpoints |
|---|---|
| Auth | `POST /auth/register`, `POST /auth/login`, `POST /auth/refresh`, `POST /auth/logout` |
| Devices | `POST /devices`, `GET /devices`, `DELETE /devices/{id}` |
| Sync | `POST /sync/push` (batch, idempotent), `GET /sync/pull?since=cursor`, `GET /sync/status` |
| Transactions | `GET /transactions`, `GET /transactions/{id}`, `PATCH /transactions/{id}` |
| Categories | `GET/POST/PATCH/DELETE /categories`, `/category-rules` |
| Summaries | `GET /summaries?period=&from=&to=` |
| Budgets / Goals | CRUD plus sync via push/pull |
| Webhooks | `GET/POST/PATCH/DELETE /webhooks`, `GET /webhooks/{id}/deliveries` |
| Backup | `POST /backups`, `GET /backups`, `POST /backups/{id}/restore` |

Security: Argon2id password hashing, short-lived JWT access tokens plus rotating refresh tokens bound to a device, per-route rate limiting, Pydantic validation, audit log table, secrets from environment variables, TLS via reverse proxy (Caddy in the compose file). Sync conflicts: per-entity `version` + `updated_at`; server returns `409` with both versions; default policy is "last writer wins on edits, never on deletes of financial records" (tombstones). The backend never sees M-Pesa credentials.

## 8. Android permissions & compatibility constraints

- `RECEIVE_SMS` (required, runtime permission). Not the default SMS app. If revoked, Settings shows status with a re-request/open-settings action, and no data is lost.
- `READ_SMS` optional, history import only.
- `INTERNET`, `ACCESS_NETWORK_STATE` for webhooks and sync. `USE_BIOMETRIC` for the optional app lock.
- **Google Play restricts SMS permissions** to default handlers and a few exceptions, so this app is intended for **sideloaded APK distribution** (matches your plan).
- **Android 13+**: sideloaded apps get "restricted settings" for SMS access. Users may need App info -> ⋮ -> "Allow restricted settings" before RECEIVE_SMS can be granted. Documented in install instructions and surfaced in the permission screen.
- Android 15 target (SDK 35): edge-to-edge enforced, 16 KB page-size compatibility (no native libs planned, so fine).
- Background: receiver does minimal work; WorkManager for everything else. Battery-optimization / OEM autostart (Tecno, Infinix, Xiaomi, Samsung are common in Kenya) can delay workers. The app will detect this and show guidance, but cannot fully control OEM behavior.
- minSdk 26 (Android 8). Covers essentially all active devices and avoids legacy workarounds.

## 9. Environment limits (important for planning)

- I can write all source, tests and docs, and run **pure Kotlin/JVM unit tests and the Python backend tests** in this workspace.
- This workspace has no Android SDK and package installs/network are restricted, so I **cannot build or verify an APK here**. The APK must be built on your Windows machine (or via GitHub Actions, which I recommend adding: it builds debug APKs on every push without loading your laptop).
- A **signed release APK requires your own keystore**, which only you should create and keep. I will provide the command and Gradle config, not the key.
- "Installs and launches on a physical phone" can only be confirmed by you. I will give a test checklist and expect you to report results.

## 10. Roadmap

| Phase | Deliverable | Verified how |
|---|---|---|
| 1 Foundation | Monorepo, Gradle modules, CI workflow, Compose shell with 5 tabs, FastAPI skeleton, docs | Gradle sync/CI build, backend tests |
| 2 SMS engine | Receiver, permissions UI, filter, parser rules, fixtures (all 18 types), dedupe | JVM unit tests (here), device test (you) |
| 3 Finance app | Room schema + migrations, transactions UI, ledger, dashboard, categories, analytics | JVM + Room instrumented tests in CI |
| 4 Forwarding | Webhook config UI, outbox, workers, signing, retry/DLQ | JVM tests with MockWebServer |
| 5 Backend | Auth, devices, sync, summaries, webhooks, Alembic, Docker | pytest here |
| 6 Advanced | Budgets, goals, recurring, calendar, insights, CSV/PDF exports | unit tests |
| 7 Finalize | Security review, perf, docs, Windows guide, APK build + signing steps | you on device |

## 11. Decisions I need from you

1. **Manual DI vs Hilt** (I recommend manual DI for build speed).
2. **GitHub Actions for APK builds** (recommended, since APK can't be built here).
3. **Phone numbers in webhook payloads**: masked by default (proposed) or full?
4. **Backend auth model**: single-user accounts (email + password) as proposed, or multi-user?
5. **Branching**: commit directly to `main`, or work on feature branches with PRs per phase?
6. Do you have **real (redacted) M-Pesa SMS samples** you're willing to share to validate parser rules beyond my synthetic fixtures?
