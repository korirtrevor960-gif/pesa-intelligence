from fastapi.testclient import TestClient

from tests.helpers import API, BASE_MS, bearer, login, push, register, signed_in, tx


def _pull_all(client: TestClient, headers: dict, limit: int = 200) -> tuple[list[dict], int]:
    cursor, items = 0, []
    while True:
        page = client.get(f"{API}/sync/pull", headers=headers, params={"cursor": cursor, "limit": limit}).json()
        items += page["items"]["transactions"]
        cursor = page["cursor"]
        if not page["has_more"]:
            return items, cursor


def test_push_then_pull_returns_the_transactions(client: TestClient) -> None:
    h = signed_in(client)
    res = push(client, h, transactions=[tx(1), tx(2)])
    assert [a["version"] for a in res["accepted"]] == [1, 1]
    assert res["conflicts"] == [] and res["rejected"] == [] and res["duplicates"] == []
    items, cursor = _pull_all(client, h)
    assert {i["id"] for i in items} == {"tx-000001-aaaa", "tx-000002-aaaa"}
    assert cursor == res["cursor"] == 2


def test_push_is_idempotent_so_retries_are_safe(client: TestClient) -> None:
    h = signed_in(client)
    batch = [tx(1), tx(2, category_id="food", base_version=0)]
    first = push(client, h, transactions=batch)
    again = push(client, h, transactions=batch)
    assert again["conflicts"] == [] and again["rejected"] == [] and again["duplicates"] == []
    assert again["cursor"] == first["cursor"]  # nothing changed on the server
    items, _ = _pull_all(client, h)
    assert len(items) == 2


def test_same_mpesa_transaction_from_two_devices_is_not_double_counted(client: TestClient) -> None:
    register(client)
    a = bearer(login(client, device_id="device-aaaa-0001"))
    b = bearer(login(client, device_id="device-bbbb-0002"))
    push(client, a, transactions=[tx(1)])
    # Device B received the same SMS and created its own id, same M-Pesa reference.
    res = push(client, b, transactions=[tx(99, reference="REF0000001", fingerprint="fingerprint-other-99")])
    assert res["accepted"] == []
    assert res["duplicates"] == [{"entity": "transaction", "id": "tx-000099-aaaa", "existing_id": "tx-000001-aaaa"}]
    items, _ = _pull_all(client, a)
    assert len(items) == 1


def test_duplicate_detected_by_fingerprint_when_reference_missing(client: TestClient) -> None:
    h = signed_in(client)
    push(client, h, transactions=[tx(1, reference=None, fingerprint="shared-fingerprint-1")])
    res = push(client, h, transactions=[tx(2, reference=None, fingerprint="shared-fingerprint-1")])
    assert len(res["duplicates"]) == 1


def test_mpesa_transaction_core_fields_cannot_be_changed(client: TestClient) -> None:
    h = signed_in(client)
    push(client, h, transactions=[tx(1)])
    res = push(client, h, transactions=[tx(1, amount_cents=999_999)])
    assert len(res["rejected"]) == 1 and "cannot be changed" in res["rejected"][0]["reason"]
    items, _ = _pull_all(client, h)
    assert items[0]["amount_cents"] == 50_000


def test_category_edits_are_versioned_and_stale_edits_conflict(client: TestClient) -> None:
    h = signed_in(client)
    push(client, h, transactions=[tx(1)])
    ok = push(client, h, transactions=[tx(1, category_id="food", base_version=1, updated_at=BASE_MS + 10)])
    assert ok["accepted"][0]["version"] == 2
    stale = push(client, h, transactions=[tx(1, category_id="transport", base_version=1, updated_at=BASE_MS + 20)])
    assert stale["accepted"] == [] and len(stale["conflicts"]) == 1
    assert stale["conflicts"][0]["server_state"]["category_id"] == "food"
    items, _ = _pull_all(client, h)
    assert items[0]["category_id"] == "food"


def test_sms_transactions_cannot_be_deleted_but_manual_ones_can(client: TestClient) -> None:
    h = signed_in(client)
    manual = tx(2, source="MANUAL", type="OTHER", reference=None, fingerprint="manual:tx-000002-aaaa")
    push(client, h, transactions=[tx(1), manual])
    res = push(client, h, transactions=[tx(1, deleted=True, base_version=1), {**manual, "deleted": True, "base_version": 1}])
    assert len(res["rejected"]) == 1 and res["rejected"][0]["id"] == "tx-000001-aaaa"
    assert len(res["accepted"]) == 1 and res["accepted"][0]["id"] == "tx-000002-aaaa"
    assert client.get(f"{API}/transactions/tx-000002-aaaa", headers=h).status_code == 404


def test_manual_transactions_can_be_edited(client: TestClient) -> None:
    h = signed_in(client)
    manual = tx(5, source="MANUAL", type="OTHER", reference=None, fingerprint="manual:tx-000005-aaaa", amount_cents=1000)
    push(client, h, transactions=[manual])
    res = push(client, h, transactions=[{**manual, "amount_cents": 2500, "base_version": 1}])
    assert res["accepted"][0]["version"] == 2
    assert client.get(f"{API}/transactions/tx-000005-aaaa", headers=h).json()["amount_cents"] == 2500


def test_incremental_pull_pages_through_changes_in_order(client: TestClient) -> None:
    h = signed_in(client)
    push(client, h, transactions=[tx(i) for i in range(1, 6)])
    seen, cursor, pages = [], 0, 0
    while True:
        page = client.get(f"{API}/sync/pull", headers=h, params={"cursor": cursor, "limit": 2}).json()
        seen += [t["id"] for t in page["items"]["transactions"]]
        cursor, pages = page["cursor"], pages + 1
        if not page["has_more"]:
            break
    assert len(seen) == 5 and len(set(seen)) == 5 and pages == 3
    empty = client.get(f"{API}/sync/pull", headers=h, params={"cursor": cursor}).json()
    assert empty["items"]["transactions"] == [] and empty["cursor"] == cursor
    push(client, h, transactions=[tx(6)])
    newer = client.get(f"{API}/sync/pull", headers=h, params={"cursor": cursor}).json()
    assert [t["id"] for t in newer["items"]["transactions"]] == ["tx-000006-aaaa"]


def test_budgets_goals_and_rules_sync(client: TestClient) -> None:
    h = signed_in(client)
    res = push(
        client, h,
        budgets=[{"id": "budget-0001", "category_id": "food", "period": "MONTH", "limit_cents": 500_000, "archived": False, "updated_at": BASE_MS, "base_version": 0}],
        goals=[{"id": "goal-00001", "name": "Laptop", "target_cents": 8_000_000, "start_epoch_day": 20000, "target_epoch_day": 20200,
                "archived": False, "contributions": [{"amount_cents": 100_000, "at": BASE_MS, "note": None}], "updated_at": BASE_MS, "base_version": 0}],
        rules=[{"id": "rule-00001", "field": "MERCHANT", "pattern": "naivas", "category_id": "food", "deleted": False, "updated_at": BASE_MS, "base_version": 0}],
    )
    assert len(res["accepted"]) == 3
    page = client.get(f"{API}/sync/pull", headers=h).json()["items"]
    assert page["budgets"][0]["limit_cents"] == 500_000
    assert page["goals"][0]["contributions"][0]["amount_cents"] == 100_000
    assert page["rules"][0]["pattern"] == "naivas"
    # Stale budget edit conflicts; correct edit is accepted.
    edit = {"id": "budget-0001", "category_id": "food", "period": "MONTH", "limit_cents": 600_000, "archived": False, "updated_at": BASE_MS + 1}
    assert push(client, h, budgets=[{**edit, "base_version": 7}])["conflicts"][0]["id"] == "budget-0001"
    assert push(client, h, budgets=[{**edit, "base_version": 1}])["accepted"][0]["version"] == 2


def test_each_user_only_sees_their_own_data(client: TestClient) -> None:
    a = signed_in(client, "a@example.com", "device-aaaa-0001")
    b = signed_in(client, "b@example.com", "device-bbbb-0002")
    push(client, a, transactions=[tx(1)])
    assert _pull_all(client, b)[0] == []
    assert client.get(f"{API}/transactions/tx-000001-aaaa", headers=b).status_code == 404
    assert client.patch(f"{API}/transactions/tx-000001-aaaa", headers=b, json={"note": "hacked"}).status_code == 404
    assert client.get(f"{API}/transactions", headers=b).json()["total"] == 0
    # User B can push the very same id without touching A's row.
    assert push(client, b, transactions=[tx(1)])["accepted"][0]["version"] == 1
    assert client.get(f"{API}/transactions/tx-000001-aaaa", headers=a).json()["version"] == 1


def test_sync_status_reports_counts_and_devices(client: TestClient) -> None:
    h = signed_in(client)
    push(client, h, transactions=[tx(1), tx(2)])
    s = client.get(f"{API}/sync/status", headers=h).json()
    assert s["counts"]["transactions"] == 2 and s["server_cursor"] == 2
    assert s["devices"][0]["current"] is True and s["devices"][0]["last_sync_at"] is not None


def test_invalid_pushes_are_rejected_by_validation(client: TestClient) -> None:
    h = signed_in(client)
    for bad in (tx(1, type="NOT_A_TYPE"), tx(1, amount_cents=-5), tx(1, direction="SIDEWAYS"), tx(1, id="x"), tx(1, note="n" * 501)):
        assert client.post(f"{API}/sync/push", headers=h, json={"transactions": [bad]}).status_code == 422
    assert client.post(f"{API}/sync/push", headers=h, json={"transactions": [tx(i) for i in range(501)]}).status_code == 422
    assert client.get(f"{API}/sync/pull", headers=h, params={"limit": 0}).status_code == 422
