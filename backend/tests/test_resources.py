from datetime import datetime, timezone

from fastapi.testclient import TestClient

from tests.helpers import API, BASE_MS, bearer, login, push, register, signed_in, tx


def ms(y: int, m: int, d: int, h: int = 9, minute: int = 0) -> int:
    return int(datetime(y, m, d, h, minute, tzinfo=timezone.utc).timestamp() * 1000)


# ---------------- transactions ----------------
def test_list_filter_search_and_get(client: TestClient) -> None:
    h = signed_in(client)
    push(client, h, transactions=[
        tx(1, type="BUY_GOODS", merchant_name="NAIVAS", category_id="food", occurred_at=ms(2026, 12, 1)),
        tx(2, type="SEND_MONEY_REGISTERED", counterparty_name="MARY WANJIKU", counterparty_phone="0722000222", occurred_at=ms(2026, 12, 2)),
        tx(3, type="MONEY_RECEIVED", direction="IN", counterparty_name="JOHN KAMAU", occurred_at=ms(2026, 12, 3)),
    ])
    listed = client.get(f"{API}/transactions", headers=h).json()
    assert listed["total"] == 3 and [t["id"] for t in listed["items"]][0] == "tx-000003-aaaa"  # newest first
    assert client.get(f"{API}/transactions", headers=h, params={"type": "BUY_GOODS"}).json()["total"] == 1
    assert client.get(f"{API}/transactions", headers=h, params={"category": "food"}).json()["total"] == 1
    assert client.get(f"{API}/transactions", headers=h, params={"direction": "IN"}).json()["total"] == 1
    assert client.get(f"{API}/transactions", headers=h, params={"q": "mary"}).json()["total"] == 1
    assert client.get(f"{API}/transactions", headers=h, params={"q": "0722"}).json()["total"] == 1
    assert client.get(f"{API}/transactions", headers=h, params={"q": "REF0000003"}).json()["total"] == 1
    assert client.get(f"{API}/transactions", headers=h, params={"from_ms": ms(2026, 12, 2), "to_ms": ms(2026, 12, 3)}).json()["total"] == 1
    assert client.get(f"{API}/transactions", headers=h, params={"limit": 1, "offset": 1}).json()["items"][0]["id"] == "tx-000002-aaaa"
    assert client.get(f"{API}/transactions", headers=h, params={"type": "NOPE"}).status_code == 422
    assert client.get(f"{API}/transactions/tx-000001-aaaa", headers=h).json()["merchant_name"] == "NAIVAS"
    assert client.get(f"{API}/transactions/missing-id-0001", headers=h).status_code == 404


def test_search_treats_wildcards_literally(client: TestClient) -> None:
    h = signed_in(client)
    push(client, h, transactions=[tx(1, note="plain"), tx(2, note="100% legit")])
    assert client.get(f"{API}/transactions", headers=h, params={"q": "%"}).json()["total"] == 1
    assert client.get(f"{API}/transactions", headers=h, params={"q": "_"}).json()["total"] == 0


def test_patch_changes_only_category_and_note(client: TestClient) -> None:
    h = signed_in(client)
    push(client, h, transactions=[tx(1)])
    r = client.patch(f"{API}/transactions/tx-000001-aaaa", headers=h, json={"category_id": "transport", "note": "bus fare"})
    body = r.json()
    assert r.status_code == 200 and body["category_id"] == "transport" and body["note"] == "bus fare" and body["version"] == 2
    assert body["amount_cents"] == 50_000
    # Amount cannot be patched: the field is simply not part of the schema and is ignored.
    client.patch(f"{API}/transactions/tx-000001-aaaa", headers=h, json={"amount_cents": 1})
    assert client.get(f"{API}/transactions/tx-000001-aaaa", headers=h).json()["amount_cents"] == 50_000
    assert client.patch(f"{API}/transactions/tx-000001-aaaa", headers=h, json={"category_id": "nonsense"}).status_code == 422
    assert client.patch(f"{API}/transactions/tx-000001-aaaa", headers=h, json={"note": "x", "expected_version": 1}).status_code == 409
    assert client.patch(f"{API}/transactions/tx-000001-aaaa", headers=h, json={"category_id": None}).json()["category_id"] is None


def test_patched_change_reaches_other_devices_through_pull(client: TestClient) -> None:
    register(client)
    a = bearer(login(client, device_id="device-aaaa-0001"))
    b = bearer(login(client, device_id="device-bbbb-0002"))
    push(client, a, transactions=[tx(1)])
    cursor = client.get(f"{API}/sync/pull", headers=b).json()["cursor"]
    client.patch(f"{API}/transactions/tx-000001-aaaa", headers=a, json={"category_id": "food"})
    page = client.get(f"{API}/sync/pull", headers=b, params={"cursor": cursor}).json()
    assert page["items"]["transactions"][0]["category_id"] == "food"


# ---------------- summaries ----------------
def _dataset(client: TestClient, h: dict) -> None:
    d = ms(2026, 12, 10)
    push(client, h, transactions=[
        tx(1, type="MONEY_RECEIVED", direction="IN", amount_cents=1_000_000, occurred_at=d),
        tx(2, type="BUY_GOODS", amount_cents=50_000, category_id="food", occurred_at=d + 1),
        tx(3, type="SEND_MONEY_REGISTERED", amount_cents=150_000, fee_cents=2_300, reference="SENDREF001", category_id="family", occurred_at=d + 2),
        tx(4, type="REVERSAL", direction="IN", amount_cents=150_000, original_reference="SENDREF001", occurred_at=d + 3),
        tx(5, type="AGENT_WITHDRAWAL", amount_cents=200_000, fee_cents=3_300, occurred_at=d + 4),
        tx(6, type="FULIZA_BORROW", direction="IN", amount_cents=20_000, occurred_at=d + 5),
        tx(7, type="FULIZA_REPAYMENT", amount_cents=20_000, occurred_at=d + 6),
        tx(8, type="PAYBILL", amount_cents=100_000, category_id="utilities", occurred_at=d + 7),
    ])


def test_summary_separates_income_spending_and_own_money_movements(client: TestClient) -> None:
    h = signed_in(client)
    _dataset(client, h)
    s = client.get(f"{API}/summaries", headers=h, params={"from_ms": ms(2026, 12, 1), "to_ms": ms(2027, 1, 1)}).json()
    assert s["received_cents"] == 1_000_000            # borrowing and reversal credit are not income
    assert s["expenditure_cents"] == 150_000           # reversed send, withdrawal and Fuliza repayment are not spending
    assert s["sent_cents"] == 0                        # the only send was reversed
    assert s["fees_cents"] == 5_600                    # fees were really paid, even on the reversed send
    assert s["cash_withdrawn_cents"] == 200_000
    assert s["net_cash_flow_cents"] == 1_000_000 - 150_000 - 5_600
    assert s["transaction_count"] == 8
    assert [(c["category_id"], c["total_cents"], c["percent"]) for c in s["by_category"]] == [("utilities", 100_000, 66), ("food", 50_000, 33)]
    assert "buckets" not in s


def test_summary_buckets_use_nairobi_calendar_days(client: TestClient) -> None:
    h = signed_in(client)
    # 21:30 UTC on 31 Dec is 00:30 on 1 Jan in Nairobi.
    push(client, h, transactions=[tx(1, occurred_at=ms(2026, 12, 31, 21, 30)), tx(2, occurred_at=ms(2026, 12, 31, 20, 0))])
    s = client.get(f"{API}/summaries", headers=h, params={"from_ms": ms(2026, 12, 1), "to_ms": ms(2027, 2, 1), "period": "month"}).json()
    assert [(b["start"], b["expenditure_cents"]) for b in s["buckets"]] == [("2026-12-01", 50_000), ("2027-01-01", 50_000)]


def test_summary_validation_and_isolation(client: TestClient) -> None:
    a = signed_in(client, "a@example.com", "device-aaaa-0001")
    b = signed_in(client, "b@example.com", "device-bbbb-0002")
    push(client, a, transactions=[tx(1, occurred_at=ms(2026, 12, 10))])
    window = {"from_ms": ms(2026, 12, 1), "to_ms": ms(2027, 1, 1)}
    assert client.get(f"{API}/summaries", headers=b, params=window).json()["transaction_count"] == 0
    assert client.get(f"{API}/summaries", headers=a, params={"from_ms": 10, "to_ms": 5}).status_code == 422
    assert client.get(f"{API}/summaries", headers=a, params={**window, "period": "decade"}).status_code == 422


# ---------------- categories, budgets, goals ----------------
def test_categories_and_rules(client: TestClient) -> None:
    h = signed_in(client)
    cats = client.get(f"{API}/categories", headers=h).json()
    assert len(cats["categories"]) == 14 and cats["rules"] == []
    r = client.post(f"{API}/categories/rules", headers=h, json={"field": "MERCHANT", "pattern": "naivas", "category_id": "food"})
    assert r.status_code == 201
    assert len(client.get(f"{API}/categories", headers=h).json()["rules"]) == 1
    assert client.post(f"{API}/categories/rules", headers=h, json={"field": "MERCHANT", "pattern": "x", "category_id": "bogus"}).status_code == 422
    assert client.delete(f"{API}/categories/rules/{r.json()['id']}", headers=h).status_code == 204
    assert client.get(f"{API}/categories", headers=h).json()["rules"] == []
    assert client.delete(f"{API}/categories/rules/{r.json()['id']}", headers=h).status_code == 404


def test_budget_lifecycle(client: TestClient) -> None:
    h = signed_in(client)
    body = {"category_id": "food", "period": "MONTH", "limit_cents": 500_000}
    created = client.put(f"{API}/budgets/budget-0001", headers=h, json=body).json()
    assert created["version"] == 1
    updated = client.put(f"{API}/budgets/budget-0001", headers=h, json={**body, "limit_cents": 700_000, "expected_version": 1}).json()
    assert updated["version"] == 2 and updated["limit_cents"] == 700_000
    assert client.put(f"{API}/budgets/budget-0001", headers=h, json={**body, "expected_version": 1}).status_code == 409
    assert client.put(f"{API}/budgets/budget-0002", headers=h, json={**body, "category_id": "bogus"}).status_code == 422
    assert len(client.get(f"{API}/budgets", headers=h).json()["budgets"]) == 1
    assert client.delete(f"{API}/budgets/budget-0001", headers=h).status_code == 204
    assert client.get(f"{API}/budgets", headers=h).json()["budgets"] == []
    assert len(client.get(f"{API}/budgets", headers=h, params={"include_archived": True}).json()["budgets"]) == 1


def test_savings_goal_lifecycle(client: TestClient) -> None:
    h = signed_in(client)
    body = {"name": "Laptop", "target_cents": 8_000_000, "start_epoch_day": 20000, "target_epoch_day": 20200}
    assert client.put(f"{API}/goals/goal-00001", headers=h, json=body).json()["contributions"] == []
    c = client.post(f"{API}/goals/goal-00001/contributions", headers=h, json={"amount_cents": 100_000, "at": BASE_MS})
    assert c.status_code == 201 and c.json()["contributions"][0]["amount_cents"] == 100_000
    assert client.post(f"{API}/goals/goal-00001/contributions", headers=h, json={"amount_cents": 0, "at": BASE_MS}).status_code == 422
    assert client.post(f"{API}/goals/missing-goal/contributions", headers=h, json={"amount_cents": 5, "at": BASE_MS}).status_code == 404
    assert client.delete(f"{API}/goals/goal-00001", headers=h).status_code == 204
    assert client.get(f"{API}/goals", headers=h).json()["goals"] == []


# ---------------- webhooks ----------------
def test_webhook_metadata_never_stores_secrets_in_the_url(client: TestClient) -> None:
    h = signed_in(client)
    body = {"name": "Sheet", "url": "https://hooks.example.com/path?token=SECRET#frag", "types": ["BUY_GOODS"]}
    created = client.post(f"{API}/webhooks", headers=h, json=body)
    assert created.status_code == 201
    assert created.json()["url"] == "https://hooks.example.com/path"
    assert "SECRET" not in client.get(f"{API}/webhooks", headers=h).text
    assert client.post(f"{API}/webhooks", headers=h, json={**body, "url": "https://user:pw@example.com/x"}).status_code == 422
    assert client.post(f"{API}/webhooks", headers=h, json={**body, "url": "ftp://example.com/x"}).status_code == 422
    assert client.post(f"{API}/webhooks", headers=h, json={**body, "types": ["NOPE"]}).status_code == 422


def test_webhook_update_delivery_reporting_and_status(client: TestClient) -> None:
    h = signed_in(client)
    hook = client.post(f"{API}/webhooks", headers=h, json={"name": "A", "url": "https://example.com/a"}).json()
    updated = client.put(f"{API}/webhooks/{hook['id']}", headers=h, json={"name": "B", "url": "https://example.com/b", "enabled": False})
    assert updated.json()["name"] == "B" and updated.json()["enabled"] is False
    batch = {"deliveries": [
        {"outbox_id": "o1", "at": 1000, "attempt": 1, "http_status": 503, "failure_class": "SERVER_ERROR", "duration_ms": 120},
        {"outbox_id": "o1", "at": 2000, "attempt": 2, "http_status": 200, "failure_class": "NONE", "duration_ms": 90},
    ]}
    assert client.post(f"{API}/webhooks/{hook['id']}/deliveries", headers=h, json=batch).json() == {"stored": 2}
    assert client.post(f"{API}/webhooks/{hook['id']}/deliveries", headers=h, json=batch).json() == {"stored": 0}  # idempotent
    status = client.get(f"{API}/webhooks/{hook['id']}/status", headers=h).json()
    assert status == {"last_success_at": 2000, "last_failure_at": 1000, "total_attempts": 2}
    deliveries = client.get(f"{API}/webhooks/{hook['id']}/deliveries", headers=h).json()["deliveries"]
    assert [d["attempt"] for d in deliveries] == [2, 1]
    assert client.delete(f"{API}/webhooks/{hook['id']}", headers=h).status_code == 204
    assert client.get(f"{API}/webhooks/{hook['id']}/status", headers=h).status_code == 404


def test_webhooks_are_private_to_their_owner(client: TestClient) -> None:
    a = signed_in(client, "a@example.com", "device-aaaa-0001")
    b = signed_in(client, "b@example.com", "device-bbbb-0002")
    hook = client.post(f"{API}/webhooks", headers=a, json={"name": "A", "url": "https://example.com/a"}).json()
    assert client.get(f"{API}/webhooks", headers=b).json()["webhooks"] == []
    assert client.delete(f"{API}/webhooks/{hook['id']}", headers=b).status_code == 404
    assert client.get(f"{API}/webhooks/{hook['id']}/deliveries", headers=b).status_code == 404


# ---------------- backups ----------------
ENCRYPTED = b"PESABK1" + bytes(range(200))


def test_backup_upload_download_roundtrip(client: TestClient) -> None:
    h = signed_in(client)
    up = client.post(f"{API}/backups", headers=h, params={"label": "monthly"}, content=ENCRYPTED)
    assert up.status_code == 201 and up.json()["size_bytes"] == len(ENCRYPTED)
    listed = client.get(f"{API}/backups", headers=h).json()["backups"]
    assert len(listed) == 1 and listed[0]["label"] == "monthly" and "blob" not in listed[0]
    dl = client.get(f"{API}/backups/{up.json()['id']}/download", headers=h)
    assert dl.status_code == 200 and dl.content == ENCRYPTED and dl.headers["x-backup-sha256"] == up.json()["sha256"]
    assert client.delete(f"{API}/backups/{up.json()['id']}", headers=h).status_code == 204
    assert client.get(f"{API}/backups", headers=h).json()["backups"] == []


def test_backup_rejects_plaintext_and_oversize_uploads(client_factory) -> None:
    c = client_factory(max_backup_bytes=1000)
    h = signed_in(c)
    assert c.post(f"{API}/backups", headers=h, content=b'{"transactions": []}').status_code == 422
    assert c.post(f"{API}/backups", headers=h, content=b"PESABK1" + b"x" * 2000).status_code == 413
    assert c.get(f"{API}/backups", headers=h).json()["backups"] == []


def test_backups_are_private_to_their_owner(client: TestClient) -> None:
    a = signed_in(client, "a@example.com", "device-aaaa-0001")
    b = signed_in(client, "b@example.com", "device-bbbb-0002")
    up = client.post(f"{API}/backups", headers=a, content=ENCRYPTED).json()
    assert client.get(f"{API}/backups", headers=b).json()["backups"] == []
    assert client.get(f"{API}/backups/{up['id']}/download", headers=b).status_code == 404
    assert client.delete(f"{API}/backups/{up['id']}", headers=b).status_code == 404


def test_openapi_documents_the_versioned_api(client: TestClient) -> None:
    paths = client.get(f"{API}/openapi.json").json()["paths"]
    for p in ("/api/v1/auth/login", "/api/v1/sync/push", "/api/v1/sync/pull", "/api/v1/transactions", "/api/v1/summaries",
              "/api/v1/budgets", "/api/v1/goals", "/api/v1/webhooks", "/api/v1/backups", "/api/v1/devices"):
        assert p in paths, p
    assert client.get(f"{API}/docs").status_code == 200
