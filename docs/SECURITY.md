# Security notes

- No M-Pesa PIN is ever read or stored. No ads or analytics SDKs.
- SMS: only sender `MPESA` is accepted (lookalikes such as `MPESA-PROMO` are rejected). Raw messages stay on the phone unless a webhook explicitly opts in.
- Webhooks: HTTPS required (plain http only for localhost/private addresses with a per-endpoint opt-in); redirects are not followed; secrets and tokens are encrypted with an Android Keystore key; requests can be HMAC-signed; header-injection is blocked; logs never contain URLs with queries, headers or payloads.
- Transactions are saved before any delivery, so a failing endpoint cannot lose data; failures are retried with backoff and then kept as "failed for good" for manual retry.
- App lock uses the phone's own screen lock. Data is not encrypted at rest beyond Android's device encryption.
- Backend: Argon2id passwords, short-lived access tokens, rotating refresh tokens with reuse detection, per-device revocation, rate limiting, audit log without secrets, least-privilege database role.
- Your signing keystore is yours: never commit it (`.gitignore` blocks `*.jks`, `keystore.properties`, `.env`).
