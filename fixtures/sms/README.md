# SMS fixtures

Synthetic or anonymized M-Pesa SMS samples used by parser tests on both Android and backend.

Rules:
- **Never commit real personal messages.** Replace names, phone numbers, references and balances with invented values.
- Fixtures are added in Phase 2 together with the parser rules they cover (one file per transaction type, several formats per type).
- Each fixture records the message text and the expected parsed fields, so a rule change that alters output fails a test.
