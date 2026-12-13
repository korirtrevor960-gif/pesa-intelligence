# SMS fixtures

Synthetic M-Pesa SMS samples used by the parser tests. **All names, numbers, references and
balances are invented.** Never commit real personal messages.

## File format (`*.fixtures`)

Blocks are separated by a line containing `---`. Each line is `key: value`. Lines starting with
`#` are comments. `body` is a single line; write `\n` for a line break inside the message.

```
id: received-basic
sender: MPESA
received: 2026-12-13T12:58:00Z
body: SLA1B2C3D4 Confirmed.You have received Ksh1,500.00 from ...
expect.result: PARSED          # PARSED | UNRECOGNIZED | NOT_MPESA
expect.rule: received.v1
expect.type: MONEY_RECEIVED
expect.direction: IN
expect.amount: 1500.00
expect.confidence: HIGH
...
```

For PARSED fixtures the test is strict: any field not listed under `expect.` must be null.
Keys: reference, type, direction, amount, occurredAt (ISO with offset), counterpartyName,
counterpartyPhone, merchantName, till, paybill, accountRef, fee, fulizaAmount,
fulizaOutstanding, balance, originalReference, confidence, rule.

## Coverage status

Fixtures are written from the formats I know. **They are not real captured messages.** Rules marked
UNVERIFIED in `Rules.kt` (agent deposit) and the types with no rule yet (refund, standalone
transaction charge, Lipa na M-PESA wording) need real redacted samples.
