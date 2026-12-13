# M-Pesa SMS parser

Pure Kotlin (`android/core/parser`), no Android dependencies. Version: `DefaultMpesaParser.VERSION`.

## Behaviour

| Input | Result |
|---|---|
| Sender is not `MPESA` (case-insensitive; `MPESA-PROMO` and similar are rejected) | `NotMpesa` |
| Sender is MPESA but body has no `<10-char ref> Confirmed` (promos, balance info) | `NotMpesa` |
| Transaction-like but no rule matches, or amount is missing/zero | `Unrecognized`: **must be stored, never dropped** |
| A rule matches | `Parsed` with rule id and confidence |

Fields absent from the message are `null`. The SMS receive time is never used as the transaction time; if the message has no valid date (for example Fuliza notices), `occurredAt` is null and the caller decides how to display it.

Confidence: **HIGH** = reference, date and balance all present; **MEDIUM** = date or balance present; **LOW** = neither.

## Rules (`Rules.kt`, first match wins)

reversal.v1, fuliza.repay.v1, fuliza.borrow.v1, bank.in.v1, received.v1, received.noPhone.v1, airtime.v1, withdraw.atm.v1, withdraw.agent.v1, deposit.agent.v1 (**unverified**), bank.out.v1, paybill.v1, buygoods.v1, send.unregistered.v1, send.registered.v1.

## Known gaps (honest status)

The fixtures are **synthetic**, written from formats I know. Real-world coverage is unproven until tested on real messages.

- **No rule yet** (no real sample): `REFUND`, standalone `TRANSACTION_CHARGE`, explicit `LIPA_NA_MPESA` wording, `OTHER`. Until then such messages land in `Unrecognized` and are kept. `MONEY_SENT` is reserved and unused (sends are classified as registered/unregistered).
- **Agent deposit** rule is a guess at the wording.
- **Till and paybill numbers** are not in typical SMS text, so `till`/`paybill` stay null; payee name goes in `merchantName`, account number in `accountRef`. For agent/ATM withdrawals the agent number is stored in `accountRef`.
- Bank detection is by the word "Bank" in the payee name.
- The sender ID can be spoofed by anyone who can send SMS; the app should treat parsed data as unauthenticated.

## Adding a rule

1. Add a `Rule(...)` to `Rules.kt` above any rule it could be confused with.
2. Add fixtures (synthetic or redacted) to `fixtures/sms/*.fixtures` with `expect.rule`.
3. Bump `VERSION`. Tests fail if a rule has no fixture.

## Deduplication (`Dedup.kt`)

Primary key: M-Pesa reference. Fallback fingerprint: SHA-256 over type, amount, minute, counterparty/merchant/account and reported balance (phone numbers normalised to `07XXXXXXXXX`). Unparseable messages use `messageFingerprint` (sender plus whitespace-normalised body).
