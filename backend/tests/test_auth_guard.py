import logging

import pytest
from fastapi.testclient import TestClient

from app.core.auth_guard import LoginRateLimiter, require_secure_admin_password
from app.core.logging import configure_logging
from app.main import create_app


@pytest.mark.parametrize("password", ["", "   ", "admin@123456"])
def test_startup_rejects_insecure_password(password) -> None:
    with pytest.raises(RuntimeError, match="ADMIN_PASSWORD"):
        require_secure_admin_password(password)


def test_startup_accepts_custom_password() -> None:
    require_secure_admin_password("a-custom-password")


def test_lifespan_refuses_default_password() -> None:
    with pytest.raises(RuntimeError, match="ADMIN_PASSWORD"):
        with TestClient(create_app()):
            pass


def test_repeated_wrong_passwords_block_only_that_client() -> None:
    client = TestClient(create_app())
    attacker = {"x-forwarded-for": "203.0.113.1", "x-admin-password": "错误".encode()}

    statuses = [client.get("/api/missing", headers=attacker).status_code for _ in range(11)]
    correct = client.get("/api/missing", headers={**attacker, "x-admin-password": "admin@123456"})
    other = client.get(
        "/api/missing", headers={"x-forwarded-for": "203.0.113.2", "x-admin-password": "admin@123456"}
    )

    assert statuses == [401] * 10 + [429]
    assert correct.status_code == 429
    assert other.status_code == 404


def test_missing_password_is_not_counted_as_failure() -> None:
    client = TestClient(create_app())

    statuses = {client.get("/api/missing").status_code for _ in range(15)}

    assert statuses == {401}


def test_global_limit_stops_spoofed_sources_but_keeps_trusted_client() -> None:
    now = [0.0]
    limiter = LoginRateLimiter(clock=lambda: now[0])
    limiter.record_success("owner")
    for index in range(limiter.MAX_GLOBAL_FAILURES):
        limiter.record_failure(f"spoofed-{index}")

    assert limiter.is_blocked("new-client")
    assert not limiter.is_blocked("owner")
    now[0] = limiter.WINDOW_SECONDS + 1
    assert not limiter.is_blocked("new-client")


def test_http_client_info_logs_are_disabled() -> None:
    root = logging.getLogger()
    handlers, level = root.handlers[:], root.level
    try:
        configure_logging("info")
        assert not logging.getLogger("httpx").isEnabledFor(logging.INFO)
        assert not logging.getLogger("httpcore").isEnabledFor(logging.INFO)
    finally:
        root.handlers[:] = handlers
        root.setLevel(level)
