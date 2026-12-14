import time

import jwt
from fastapi.testclient import TestClient

from app.core.security import create_access_token
from tests.helpers import API, PASSWORD, bearer, login, register, signed_in


def test_register_login_and_use_token(client: TestClient) -> None:
    user = register(client)
    tokens = login(client)
    assert tokens["token_type"] == "bearer" and tokens["expires_in"] > 0
    r = client.get(f"{API}/devices", headers=bearer(tokens))
    assert r.status_code == 200
    devices = r.json()["devices"]
    assert len(devices) == 1 and devices[0]["current"] is True and user["email"] == "a@example.com"


def test_weak_password_and_bad_email_are_rejected(client: TestClient) -> None:
    assert client.post(f"{API}/auth/register", json={"email": "a@example.com", "password": "short"}).status_code == 422
    assert client.post(f"{API}/auth/register", json={"email": "not-an-email", "password": PASSWORD}).status_code == 422


def test_duplicate_email_is_rejected_case_insensitively(client: TestClient) -> None:
    register(client, "a@example.com")
    r = client.post(f"{API}/auth/register", json={"email": "A@Example.com", "password": PASSWORD})
    assert r.status_code == 409


def test_registration_can_be_disabled(client_factory) -> None:
    c = client_factory(allow_registration=False)
    assert c.post(f"{API}/auth/register", json={"email": "a@example.com", "password": PASSWORD}).status_code == 403


def test_wrong_password_and_unknown_user_look_identical(client: TestClient) -> None:
    register(client)
    body = {"device_id": "device-aaaa-0001", "device_name": "Phone"}
    wrong = client.post(f"{API}/auth/login", json={**body, "email": "a@example.com", "password": "wrong-password-1"})
    unknown = client.post(f"{API}/auth/login", json={**body, "email": "nobody@example.com", "password": "wrong-password-1"})
    assert wrong.status_code == unknown.status_code == 401
    assert wrong.json() == unknown.json()


def test_protected_routes_need_a_valid_token(client: TestClient) -> None:
    assert client.get(f"{API}/devices").status_code == 401
    assert client.get(f"{API}/devices", headers={"Authorization": "Bearer garbage"}).status_code == 401
    assert client.get(f"{API}/transactions").status_code == 401
    assert client.get(f"{API}/sync/pull").status_code == 401


def test_expired_and_forged_tokens_are_rejected(client: TestClient) -> None:
    user = register(client)
    tokens = login(client)
    settings = client.app.state.settings
    expired, _ = create_access_token(settings, user["id"], tokens["device_id"], now=time.time() - 10_000)
    assert client.get(f"{API}/devices", headers={"Authorization": f"Bearer {expired}"}).status_code == 401
    forged = jwt.encode({"sub": user["id"], "did": tokens["device_id"], "iss": settings.jwt_issuer, "typ": "access",
                         "exp": int(time.time()) + 600}, "a-different-secret-key-of-32-chars!!", algorithm="HS256")
    assert client.get(f"{API}/devices", headers={"Authorization": f"Bearer {forged}"}).status_code == 401
    none_alg = jwt.encode({"sub": user["id"], "did": tokens["device_id"], "iss": settings.jwt_issuer, "typ": "access",
                           "exp": int(time.time()) + 600}, key="", algorithm="none")
    assert client.get(f"{API}/devices", headers={"Authorization": f"Bearer {none_alg}"}).status_code == 401


def test_refresh_rotates_and_reuse_ends_the_session(client: TestClient) -> None:
    register(client)
    first = login(client)
    second = client.post(f"{API}/auth/refresh", json={"refresh_token": first["refresh_token"]})
    assert second.status_code == 200
    new = second.json()
    assert new["refresh_token"] != first["refresh_token"]
    assert client.get(f"{API}/devices", headers=bearer(new)).status_code == 200
    # Presenting the already-used token again is treated as theft: every session on the device ends.
    assert client.post(f"{API}/auth/refresh", json={"refresh_token": first["refresh_token"]}).status_code == 401
    assert client.post(f"{API}/auth/refresh", json={"refresh_token": new["refresh_token"]}).status_code == 401


def test_logout_revokes_the_refresh_token(client: TestClient) -> None:
    register(client)
    tokens = login(client)
    assert client.post(f"{API}/auth/logout", json={"refresh_token": tokens["refresh_token"]}).status_code == 204
    assert client.post(f"{API}/auth/refresh", json={"refresh_token": tokens["refresh_token"]}).status_code == 401


def test_revoked_device_is_locked_out_immediately(client: TestClient) -> None:
    register(client)
    a = login(client, device_id="device-aaaa-0001", name="Phone A")
    b = login(client, device_id="device-bbbb-0002", name="Phone B")
    assert client.delete(f"{API}/devices/{b['device_id']}", headers=bearer(a)).status_code == 204
    assert client.get(f"{API}/devices", headers=bearer(b)).status_code == 401  # unexpired token no longer works
    assert client.post(f"{API}/auth/refresh", json={"refresh_token": b["refresh_token"]}).status_code == 401
    r = client.post(f"{API}/auth/login", json={"email": "a@example.com", "password": PASSWORD,
                                               "device_id": "device-bbbb-0002", "device_name": "Phone B"})
    assert r.status_code == 403
    assert client.get(f"{API}/devices", headers=bearer(a)).status_code == 200


def test_cannot_revoke_another_users_device(client: TestClient) -> None:
    register(client, "a@example.com")
    register(client, "b@example.com")
    a = login(client, "a@example.com", "device-aaaa-0001")
    b = login(client, "b@example.com", "device-bbbb-0002")
    assert client.delete(f"{API}/devices/{b['device_id']}", headers=bearer(a)).status_code == 404


def test_login_is_rate_limited(client_factory) -> None:
    c = client_factory(auth_rate_limit_per_minute=3)
    body = {"email": "a@example.com", "password": "wrong-password-1", "device_id": "device-aaaa-0001", "device_name": "P"}
    assert [c.post(f"{API}/auth/login", json=body).status_code for _ in range(3)] == [401, 401, 401]
    r = c.post(f"{API}/auth/login", json=body)
    assert r.status_code == 429 and r.headers["retry-after"] == "60"


def test_audit_log_records_events_but_no_secrets(client: TestClient) -> None:
    register(client)
    client.post(f"{API}/auth/login", json={"email": "a@example.com", "password": "wrong-password-1",
                                           "device_id": "device-aaaa-0001", "device_name": "P"})
    headers = bearer(login(client))
    r = client.get(f"{API}/audit", headers=headers)
    actions = [e["action"] for e in r.json()["events"]]
    assert "login" in actions and "login_failed" in actions and "register" in actions
    assert PASSWORD not in r.text and "wrong-password-1" not in r.text


def test_security_headers_present(client: TestClient) -> None:
    r = client.get(f"{API}/health")
    assert r.headers["x-content-type-options"] == "nosniff"
    assert r.headers["cache-control"] == "no-store"
    assert r.headers["x-frame-options"] == "DENY"


def test_signed_in_helper_works(client: TestClient) -> None:
    assert client.get(f"{API}/devices", headers=signed_in(client)).status_code == 200
