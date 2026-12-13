from fastapi.testclient import TestClient

from app.db.session import get_db


def test_health_ok(client: TestClient) -> None:
    response = client.get("/api/v1/health")
    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "ok"
    assert body["database"] == "ok"
    assert body["version"]


def test_health_reports_database_failure_without_leaking_details(client: TestClient) -> None:
    class BrokenSession:
        def execute(self, *args, **kwargs):
            raise RuntimeError("secret-connection-detail")

        def close(self) -> None:
            pass

    def broken_db():
        yield BrokenSession()

    client.app.dependency_overrides[get_db] = broken_db
    response = client.get("/api/v1/health")
    assert response.status_code == 503
    assert response.json()["database"] == "unavailable"
    assert "secret-connection-detail" not in response.text


def test_openapi_schema_is_versioned(client: TestClient) -> None:
    response = client.get("/api/v1/openapi.json")
    assert response.status_code == 200
    assert "/api/v1/health" in response.json()["paths"]
