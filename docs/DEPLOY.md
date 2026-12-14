# Deploying the backend (optional)

The app works fully offline. The backend only adds sync and encrypted backups.

1. Get a small Linux server with Docker and a domain name pointing at it.
2. `cd backend && cp .env.example .env` and fill every value. Generate secrets with
   `python -c "import secrets; print(secrets.token_urlsafe(48))"`.
3. `docker compose up -d --build`. Caddy obtains the HTTPS certificate automatically.
4. In the app: Settings > Your own server. Enter `https://your-domain`, then **Create account**.
5. Set `PESA_ALLOW_REGISTRATION=false` in `.env` and run `docker compose up -d` again so nobody else can register.

Database: migrations run as the owner role at start-up; the API runs as a restricted role that cannot alter tables.
Back up the `pgdata` volume as you would any database. Interactive API docs are at `/api/v1/docs`.

## Backend API summary (`/api/v1`)
- `POST /auth/register|login|refresh|logout`; devices: `GET/DELETE /devices`
- `POST /sync/push`, `GET /sync/pull?cursor=`, `GET /sync/status`
- `GET /transactions`, `GET/PATCH /transactions/{id}`, `GET /summaries`
- `/budgets`, `/goals`, `/categories`, `/webhooks` (metadata only, never secrets)
- `POST/GET /backups`, `GET /backups/{id}/download` (encrypted blobs only; the server cannot read them)
