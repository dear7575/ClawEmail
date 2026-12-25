import httpx
import pytest

import app.services.claw_auth as claw_auth_module
from app.db.claw_repository import ClawRepository
from app.db.mail_repository import MailRepository
from app.db.settings_repository import SettingsRepository, create_settings_engine
from app.services.claw_dashboard import ClawDashboardClient


class FakeListenerManager:
    def __init__(self) -> None:
        self.synced: dict[str, list[str]] = {}
        self.stopped: list[str] = []

    def sync_mailboxes(self, connection_id, mailboxes) -> None:
        self.synced[connection_id] = [item["email"] for item in mailboxes]

    def mark_connection_stopped(self, connection_id) -> None:
        self.stopped.append(connection_id)


def build_service(tmp_path, monkeypatch, handler):
    engine = create_settings_engine(f"sqlite:///{tmp_path / 'recovery.db'}")
    settings = SettingsRepository(engine)
    repository = ClawRepository(engine, settings)
    mails = MailRepository(engine)
    listeners = FakeListenerManager()
    monkeypatch.setattr(claw_auth_module, "listener_manager", listeners)
    dashboard = ClawDashboardClient(
        repository,
        lambda **_kwargs: httpx.Client(transport=httpx.MockTransport(handler)),
    )
    service = claw_auth_module.ClawAuthService(repository, settings, mails, dashboard)
    for connection_id, status in (("active", "active"), ("old", "disconnected")):
        repository.upsert_connection({
            "id": connection_id,
            "workspace_id": f"workspace-{connection_id}",
            "parent_mailbox_id": "parent",
            "root_prefix": "root",
            "api_key": "key",
            "dashboard_cookie": "cookie",
            "status": status,
        })
        mails.upsert_mailbox({
            "id": "mailbox",
            "connection_id": connection_id,
            "email": f"{connection_id}@claw.163.com",
            "prefix": connection_id,
        })
    return service, repository, listeners


def raise_timeout(_request):
    raise httpx.ConnectTimeout("timeout")


@pytest.mark.parametrize("handler", [
    raise_timeout,
    lambda _request: httpx.Response(502, text="bad gateway"),
    lambda _request: httpx.Response(503),
    lambda _request: httpx.Response(429, json={"message": "slow down"}),
    lambda _request: httpx.Response(200, text="<html>portal</html>"),
    lambda _request: httpx.Response(200, json={"success": False, "code": 500, "message": "busy"}),
])
def test_transient_failure_keeps_connection(tmp_path, monkeypatch, handler) -> None:
    service, repository, listeners = build_service(tmp_path, monkeypatch, handler)

    assert service.get_connection("active")["connected"] is True
    assert repository.get_connection("active")["status"] == "active"
    assert listeners.stopped == []


@pytest.mark.parametrize("handler", [
    lambda _request: httpx.Response(401),
    lambda _request: httpx.Response(401, text="login required"),
    lambda _request: httpx.Response(200, json={"success": False, "code": 401, "message": "unauthorized"}),
    lambda _request: httpx.Response(200, json={"success": False, "code": 10001, "message": "session expired"}),
])
def test_rejected_session_disconnects(tmp_path, monkeypatch, handler) -> None:
    service, repository, listeners = build_service(tmp_path, monkeypatch, handler)

    assert service.get_connection("active")["connected"] is False
    assert repository.get_connection("active")["status"] == "disconnected"
    assert listeners.stopped == ["active"]


def test_restore_listeners_uses_active_connections_without_network(tmp_path, monkeypatch) -> None:
    service, _repository, listeners = build_service(tmp_path, monkeypatch, raise_timeout)

    service.restore_listeners()

    assert listeners.synced == {"active": ["active@claw.163.com"]}
