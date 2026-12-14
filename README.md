# Pesa Intelligence

Offline-first Android app that reads your M-Pesa SMS messages, builds a clean ledger, shows spending analytics, budgets and savings goals, and can forward each transaction to your own webhook. Optional self-hosted backend for sync and encrypted backups.

## Get the app
1. Open the repository's **Actions** tab, open the latest green **Android** run, download `pesa-intelligence-debug-apk`, unzip and install the APK on your phone.
2. Android 13+: for sideloaded apps open App info, three-dot menu, **Allow restricted settings**, then allow SMS in Settings inside the app.
3. A signed release APK needs your own keystore: see `docs/WINDOWS_SETUP.md` and the manual **Signed release APK** workflow.

## What is in the repo
`android/` app and pure-Kotlin core modules (parser, ledger, analytics, webhook engine), `backend/` FastAPI server, `fixtures/sms/` parser fixtures, `docs/`.

## Status (honest)
| Area | State |
|---|---|
| Parser, ledger, analytics, webhook engine | Unit tested (CI). Fixtures are **synthetic**, not real Safaricom messages |
| Android app screens, SMS receiver, sync, backup, export | Compile in CI. **Never run on a device by me**: please test on your phone |
| Backend | pytest suite passes in CI; Docker stack not run by me |
| Known parser gaps | No rules yet for refunds, standalone charges, Lipa na M-PESA wording, "other"; agent-deposit wording unverified. These are stored as "not understood", never dropped |

Docs: `docs/ARCHITECTURE.md`, `PARSER.md`, `DEPLOY.md`, `BACKUP_AND_RESTORE.md`, `SECURITY.md`, `DECISIONS.md`, `WINDOWS_SETUP.md`.
