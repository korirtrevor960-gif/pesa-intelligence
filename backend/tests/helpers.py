from fastapi.testclient import TestClient

PASSWORD = "correct-horse-battery"
API = "/api/v1"
BASE_MS = 1_765_600_000_000  # December 2025


def register(client: TestClient, email: str = "a@example.com") -> dict:
    r = client.post(f"{API}/auth/register", json={"email": email, "password": PASSWORD})
    assert r.status_code == 201, r.text
    return r.json()


def login(client: TestClient, email: str = "a@example.com", device_id: str = "device-aaaa-0001", name: str = "Phone") -> dict:
    r = client.post(f"{API}/auth/login", json={"email": email, "password": PASSWORD, "device_id": device_id, "device_name": name})
    assert r.status_code == 200, r.text
    return r.json()


def bearer(tokens: dict) -> dict:
    return {"Authorization": f"Bearer {tokens['access_token']}"}


def signed_in(client: TestClient, email: str = "a@example.com", device_id: str = "device-aaaa-0001") -> dict:
    """Registers (if needed) and logs in; returns Authorization headers."""
    client.post(f"{API}/auth/register", json={"email": email, "password": PASSWORD})
    return bearer(login(client, email, device_id))


def tx(i: int, **kw) -> dict:
    d = {
        "id": f"tx-{i:06d}-aaaa", "source": "SMS", "reference": f"REF{i:07d}", "type": "BUY_GOODS", "direction": "OUT",
        "amount_cents": 50_000, "fee_cents": 0, "occurred_at": BASE_MS + i * 1000, "time_estimated": False,
        "counterparty_name": None, "counterparty_phone": None, "merchant_name": None, "account_ref": None,
        "reported_balance_cents": None, "fuliza_outstanding_cents": None, "original_reference": None,
        "category_id": None, "note": None, "fingerprint": f"fingerprint-{i:08d}", "deleted": False,
        "updated_at": BASE_MS, "base_version": 0,
    }
    d.update(kw)
    return d


def push(client: TestClient, headers: dict, **entities) -> dict:
    r = client.post(f"{API}/sync/push", headers=headers, json=entities)
    assert r.status_code == 200, r.text
    return r.json()
