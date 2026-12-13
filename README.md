# M-Pesa Finance Intelligence

Offline-first, privacy-conscious Kenyan personal finance app that reads M-Pesa SMS notifications, stores everything locally, optionally forwards selected transaction data to webhooks you configure, and optionally syncs with a backend you host yourself.

**Status: Phase 2a (SMS parser) done; Phase 2b (receiver and permissions) next.**

| Phase | Scope | State |
|---|---|---|
| 1 | Repo, Android shell (5 tabs), core money/time/model types, backend skeleton, CI | Done; CI green |
| 2 | SMS receiver, permissions, parser + fixtures | Parser, dedup and fixtures done (2a); receiver, permission screen and storage next (2b) |
| 3 | Room database, dashboard, ledger, categories, analytics | Not started |
| 4 | Webhook forwarding engine | Not started |
| 5 | Backend API, auth, sync | Not started |
| 6 | Budgets, goals, recurring, exports | Not started |
| 7 | Hardening, release APK, docs | Not started |

## Layout

```
android/    Kotlin + Jetpack Compose app (Gradle modules: app, core/common, core/model, core/parser)
backend/    FastAPI service
fixtures/   Synthetic SMS fixtures shared by tests
docs/       Architecture, decisions, Windows setup
```

## Getting started

See [docs/WINDOWS_SETUP.md](docs/WINDOWS_SETUP.md). Design and roadmap: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md). Decisions: [docs/DECISIONS.md](docs/DECISIONS.md).

## Principles

- Local-first: the app works without internet or a backend.
- Integer-cents money, never floating point.
- No M-Pesa PINs, no ads, no analytics SDKs, no hidden SMS transmission.
- Raw SMS text is never forwarded unless you explicitly opt in per endpoint.
