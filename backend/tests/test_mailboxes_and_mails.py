import importlib
import json

import httpx

from app.main import app


class FakeDashboard:
    def __init__(self) -> None:
        self.created_suffixes: list[tuple[str, str | None]] = []
        self.updated_settings: list[tuple[str, dict, str | None]] = []
        self.deleted_mailboxes: list[tuple[str, str | None]] = []
        self.remote_mailboxes: list[dict] = []

    def list_mailboxes(self, connection_id: str | None = None) -> list[dict]:
        return self.remote_mailboxes

    def create_mailbox(self, suffix: str, connection_id: str | None = None) -> dict:
        self.created_suffixes.append((suffix, connection_id))
        return {
            "id": f"remote-{suffix}",
            "email": f"{suffix}@claw.163.com",
            "prefix": suffix,
            "status": "active",
        }

    def update_mailbox_comm_settings(
        self,
        mailbox_id: str,
        payload: dict,
        connection_id: str | None = None,
    ) -> None:
        self.updated_settings.append((mailbox_id, payload, connection_id))

    def delete_mailbox(self, mailbox_id: str, connection_id: str | None = None) -> None:
        self.deleted_mailboxes.append((mailbox_id, connection_id))


class FakeMailClient:
    def __init__(self) -> None:
        self.deleted_mails: list[tuple[str, str, str | None]] = []
        self.delete_error: Exception | None = None

    def delete_mail(self, mailbox_email: str, provider_mail_id: str, connection_id: str | None = None) -> None:
        if self.delete_error:
            raise self.delete_error
        self.deleted_mails.append((mailbox_email, provider_mail_id, connection_id))


class FakeConnectionRepository:
    """测试用连接仓储，确保同步路径会进入远端拉取。"""

    def resolve_connection(self, connection_id: str | None = None) -> dict:
        """返回可用连接记录。"""

        return {"id": connection_id or "legacy", "api_key": "test-key"}


class FailingSyncMailClient:
    """测试用邮件客户端，模拟 Claw HTTPS 握手失败。"""

    repository = FakeConnectionRepository()

    def list_inbox_message_ids(
        self,
        mailbox_email: str,
        max_messages: int = 500,
        connection_id: str | None = None,
    ) -> list[str]:
        """模拟 httpx 在 TLS 握手阶段抛出的连接错误。"""

        raise httpx.ConnectError("[SSL: UNEXPECTED_EOF_WHILE_READING] EOF occurred in violation of protocol")


class CompleteSnapshotSyncMailClient:
    repository = FakeConnectionRepository()

    def __init__(self, ids: list[str]) -> None:
        self.ids = ids
        self.requested_limit = 500

    def list_inbox_message_ids(
        self,
        mailbox_email: str,
        max_messages: int | None = 500,
        connection_id: str | None = None,
    ) -> list[str]:
        self.requested_limit = max_messages
        return self.ids


def reset_mail_services(tmp_path, monkeypatch):
    database_url = f"sqlite:///{tmp_path / 'mail.db'}"
    monkeypatch.setenv("DATABASE_URL", database_url)
    import app.core.config as config_module
    import app.db.mail_repository as mail_repository_module
    import app.services.listeners as listeners_module
    import app.services.mailboxes as mailboxes_service_module
    import app.services.mails as mails_service_module

    config_module.get_settings.cache_clear()
    importlib.reload(mail_repository_module)
    importlib.reload(listeners_module)
    importlib.reload(mailboxes_service_module)
    importlib.reload(mails_service_module)
    import app.api.events as events_api_module
    import app.api.mailboxes as mailboxes_api_module
    import app.api.mails as mails_api_module

    events_api_module.listener_manager = listeners_module.listener_manager
    events_api_module.listener_manager.worker_enabled = False
    mailboxes_api_module.mailbox_service = mailboxes_service_module.mailbox_service
    mails_api_module.mail_service = mails_service_module.mail_service
    return mail_repository_module.mail_repository, mailboxes_service_module.mailbox_service


def test_mailbox_local_crud_and_comm_settings(tmp_path, monkeypatch, test_client) -> None:
    repository, mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    dashboard = FakeDashboard()
    mailbox_service.dashboard = dashboard
    client = test_client

    created = client.post("/api/mailboxes", json={"connectionId": "conn-1", "suffix": "demo"})
    listed = client.get("/api/mailboxes")
    updated = client.post(f"/api/mailboxes/{created.json()['id']}/comm-settings", json={
        "commLevel": 1,
    })
    deleted = client.delete(f"/api/mailboxes/{created.json()['id']}")
    listed_after_delete = client.get("/api/mailboxes")

    assert created.status_code == 201
    assert created.json()["email"] == "demo@claw.163.com"
    assert created.json()["id"] == "conn-1:remote-demo"
    assert created.json()["comm_level"] == 2
    assert dashboard.created_suffixes == [("demo", "conn-1")]
    assert dashboard.updated_settings[0] == ("remote-demo", {
        "commLevel": 2,
        "extReceiveType": 1,
        "extSendType": 1,
    }, "conn-1")
    assert listed.status_code == 200
    assert listed.json()["items"][0]["email"] == "demo@claw.163.com"
    assert updated.status_code == 200
    assert updated.json()["comm_level"] == 1
    assert updated.json()["ext_receive_type"] is None
    assert dashboard.updated_settings[1] == ("remote-demo", {"commLevel": 1}, "conn-1")
    assert deleted.status_code == 200
    assert dashboard.deleted_mailboxes == [("remote-demo", "conn-1")]
    assert listed_after_delete.json()["items"] == []
    assert repository.get_mailbox(created.json()["id"])["status"] == "deleted"


def test_mailbox_sync_imports_remote_rows(tmp_path, monkeypatch, test_client) -> None:
    repository, mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    dashboard = FakeDashboard()
    dashboard.remote_mailboxes = [{
        "id": "remote-demo",
        "email": "demo@claw.163.com",
        "prefix": "demo",
        "display_name": "Demo",
        "status": "active",
        "comm_level": 2,
        "ext_receive_type": 1,
        "ext_send_type": 1,
    }]
    mailbox_service.dashboard = dashboard
    client = test_client

    response = client.get("/api/mailboxes?connectionId=conn-1&sync=true")

    assert response.status_code == 200
    assert response.json()["items"][0]["id"] == "conn-1:remote-demo"
    assert response.json()["items"][0]["display_name"] == "Demo"
    assert repository.get_mailbox("conn-1:remote-demo")["email"] == "demo@claw.163.com"


def test_mail_list_detail_and_remote_delete(tmp_path, monkeypatch, test_client) -> None:
    repository, _mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    fake_mail_client = FakeMailClient()
    import app.api.mails as mails_api_module

    mails_api_module.mail_service.mail_client = fake_mail_client
    repository.save_mail({
        "provider_mail_id": "remote-1",
        "mailbox_email": "demo@claw.163.com",
        "source": "sender@example.com",
        "address": "demo@claw.163.com",
        "subject": "hello",
        "text": "body",
        "html": None,
        "raw_json": json.dumps({"id": "remote-1", "subject": "hello"}),
        "has_attachments": True,
        "attachments": [{
            "provider_part_id": "part-1",
            "filename": "a.txt",
            "content_type": "text/plain",
            "size": 3,
        }],
    })
    client = test_client

    listed = client.get("/api/mails?mailbox=demo@claw.163.com")
    detail = client.get(f"/api/mails/{listed.json()['items'][0]['id']}")
    deleted = client.delete(f"/api/mails/{listed.json()['items'][0]['id']}")
    listed_after_delete = client.get("/api/mails")

    assert listed.status_code == 200
    assert listed.json()["count"] == 1
    assert listed.json()["total"] == 1
    assert listed.json()["limit"] == 50
    assert listed.json()["offset"] == 0
    assert listed.json()["items"][0]["subject"] == "hello"
    assert detail.status_code == 200
    assert detail.json()["parsed"] == {"id": "remote-1", "subject": "hello"}
    assert detail.json()["attachments"][0]["provider_part_id"] == "part-1"
    assert detail.json()["read_at"] is not None
    assert deleted.status_code == 200
    assert deleted.json() == {"success": True}
    assert listed_after_delete.json()["count"] == 0
    assert fake_mail_client.deleted_mails == [("demo@claw.163.com", "remote-1", "legacy")]


def test_mail_list_returns_bounded_preview_but_searches_full_body(tmp_path, monkeypatch, test_client) -> None:
    repository, _mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    full_text = "x" * 600 + "needle beyond preview"
    full_html = "<p>" + ("large body " * 1000) + "</p>"
    saved = repository.save_mail({
        "provider_mail_id": "remote-large",
        "mailbox_email": "demo@claw.163.com",
        "subject": "large message",
        "text": full_text,
        "html": full_html,
        "raw_json": json.dumps({"large": "x" * 1000}),
    })

    listed = test_client.get("/api/mails?keyword=needle")
    detail = test_client.get(f"/api/mails/{saved['id']}")
    item = listed.json()["items"][0]

    assert listed.json()["total"] == 1
    assert len(item["text"]) <= 512
    assert item["html"] is None
    assert "raw_json" not in item
    assert detail.json()["text"] == full_text
    assert detail.json()["html"] == full_html


def test_mail_list_ordering_indexes_are_created(tmp_path, monkeypatch) -> None:
    repository, _mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    from sqlalchemy import text
    from app.db.mail_repository import MailRepository

    with repository.engine.begin() as connection:
        connection.execute(text("DROP INDEX IF EXISTS idx_mails_mailbox_sort_id"))
        connection.execute(text("DROP INDEX IF EXISTS idx_mails_connection_sort_id"))
        connection.execute(text("DROP INDEX IF EXISTS idx_mails_connection_mailbox_sort_id"))

    MailRepository(repository.engine)
    with repository.engine.connect() as connection:
        indexes = {
            row["name"]
            for row in connection.execute(text("PRAGMA index_list(mails)")).mappings().all()
        }

    assert "idx_mails_mailbox_sort_id" in indexes
    assert "idx_mails_connection_sort_id" in indexes
    assert "idx_mails_connection_mailbox_sort_id" in indexes


def test_mail_detail_marks_only_the_selected_mail_read(tmp_path, monkeypatch, test_client) -> None:
    repository, _mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    first = repository.save_mail({
        "provider_mail_id": "remote-1",
        "mailbox_email": "one@claw.163.com",
        "subject": "selected unread",
        "raw_json": "{}",
    })
    second = repository.save_mail({
        "provider_mail_id": "remote-2",
        "mailbox_email": "two@claw.163.com",
        "subject": "other unread",
        "raw_json": "{}",
    })

    response = test_client.get(f"/api/mails/{first['id']}")

    assert response.status_code == 200
    assert repository.get_mail(first["id"])["read_at"] is not None
    assert repository.get_mail(second["id"])["read_at"] is None


    repository, _mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    repository.save_mail({
        "provider_mail_id": "remote-1",
        "mailbox_email": "demo@claw.163.com",
        "source": "sender@example.com",
        "address": "demo@claw.163.com",
        "subject": "alpha subject",
        "text": "first body",
        "raw_json": "{}",
    })
    repository.save_mail({
        "provider_mail_id": "remote-2",
        "mailbox_email": "demo@claw.163.com",
        "source": "other@example.com",
        "address": "demo@claw.163.com",
        "subject": "beta subject",
        "text": "second body",
        "raw_json": "{}",
    })
    client = test_client

    paged = client.get("/api/mails?mailbox=demo@claw.163.com&limit=1&offset=1")
    searched = client.get("/api/mails?keyword=alpha")

    assert paged.status_code == 200
    assert paged.json()["total"] == 2
    assert paged.json()["count"] == 2
    assert paged.json()["limit"] == 1
    assert paged.json()["offset"] == 1
    assert len(paged.json()["items"]) == 1
    assert searched.json()["total"] == 1
    assert searched.json()["items"][0]["subject"] == "alpha subject"


def test_mark_mails_read_updates_filtered_local_rows(tmp_path, monkeypatch, test_client) -> None:
    """一键已读只更新当前邮箱范围内的未读邮件。"""

    repository, _mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    repository.save_mail({
        "provider_mail_id": "remote-1",
        "mailbox_email": "one@claw.163.com",
        "subject": "one unread",
        "raw_json": "{}",
    })
    repository.save_mail({
        "provider_mail_id": "remote-2",
        "mailbox_email": "one@claw.163.com",
        "subject": "one unread again",
        "raw_json": "{}",
    })
    repository.save_mail({
        "provider_mail_id": "remote-3",
        "mailbox_email": "two@claw.163.com",
        "subject": "two unread",
        "raw_json": "{}",
    })
    client = test_client

    response = client.post("/api/mails/mark-read?mailbox=one@claw.163.com")
    listed = client.get("/api/mails")

    assert response.status_code == 200
    assert response.json() == {"success": True, "updated": 2}
    rows = {item["subject"]: item for item in listed.json()["items"]}
    assert rows["one unread"]["read_at"] is not None
    assert rows["one unread again"]["read_at"] is not None
    assert rows["two unread"]["read_at"] is None


def test_mail_sync_network_error_returns_local_cache(tmp_path, monkeypatch, test_client) -> None:
    """远端同步网络失败时返回本地缓存，避免前端代理收到 502/连接重置。"""

    repository, _mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    import app.api.mails as mails_api_module

    mails_api_module.mail_service.mail_client = FailingSyncMailClient()
    repository.upsert_mailbox({
        "id": "remote-demo",
        "connection_id": "conn-1",
        "provider_mailbox_id": "remote-demo",
        "email": "demo@claw.163.com",
        "prefix": "demo",
        "status": "active",
    })
    repository.save_mail({
        "connection_id": "conn-1",
        "provider_mail_id": "cached-1",
        "mailbox_email": "demo@claw.163.com",
        "subject": "cached",
        "raw_json": "{}",
    })
    client = test_client

    response = client.get("/api/mails?limit=20&offset=0&sync=true")
    health = client.get("/health")

    assert response.status_code == 200
    assert response.json()["count"] == 1
    assert response.json()["items"][0]["subject"] == "cached"
    assert response.json()["syncErrors"][0]["connectionId"] == "conn-1"
    assert response.json()["syncErrors"][0]["mailbox"] == "demo@claw.163.com"
    assert "UNEXPECTED_EOF_WHILE_READING" in response.json()["syncErrors"][0]["error"]
    assert health.status_code == 200


def test_mail_sync_uses_complete_remote_snapshot_before_pruning_cache(tmp_path, monkeypatch, test_client) -> None:
    repository, _mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    import app.api.mails as mails_api_module

    ids = [f"remote-{index}" for index in range(600)]
    mail_client = CompleteSnapshotSyncMailClient(ids)
    mails_api_module.mail_service.mail_client = mail_client
    for provider_id in [*ids, "stale-cache"]:
        repository.save_mail({
            "connection_id": "conn-1",
            "provider_mail_id": provider_id,
            "mailbox_email": "demo@claw.163.com",
            "raw_json": "{}",
        })

    mails_api_module.mail_service.sync_mailbox_inbox("conn-1", "demo@claw.163.com")

    assert mail_client.requested_limit is None
    assert repository.get_mail_by_provider_id("demo@claw.163.com", "remote-599", "conn-1") is not None
    assert repository.get_mail_by_provider_id("demo@claw.163.com", "stale-cache", "conn-1") is None


def test_clear_mails_deletes_filtered_remote_and_local_rows(tmp_path, monkeypatch, test_client) -> None:
    repository, _mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    fake_mail_client = FakeMailClient()
    import app.api.mails as mails_api_module

    mails_api_module.mail_service.mail_client = fake_mail_client
    repository.save_mail({
        "provider_mail_id": "remote-1",
        "mailbox_email": "one@claw.163.com",
        "raw_json": "{}",
    })
    repository.save_mail({
        "provider_mail_id": "remote-2",
        "mailbox_email": "two@claw.163.com",
        "raw_json": "{}",
    })
    client = test_client

    response = client.delete("/api/mails?mailbox=one@claw.163.com")

    assert response.status_code == 200
    assert response.json() == {"success": True, "deleted": 1, "failed": 0, "errors": []}
    assert client.get("/api/mails").json()["count"] == 1
    assert fake_mail_client.deleted_mails == [("one@claw.163.com", "remote-1", "legacy")]


def test_clear_mails_preserves_local_rows_when_remote_connection_missing(tmp_path, monkeypatch, test_client) -> None:
    repository, _mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    fake_mail_client = FakeMailClient()
    fake_mail_client.delete_error = ValueError("CLAW_API_KEY is required for mail operations; connect Claw first")
    import app.api.mails as mails_api_module

    mails_api_module.mail_service.mail_client = fake_mail_client
    repository.save_mail({
        "connection_id": "missing-connection",
        "provider_mail_id": "remote-1",
        "mailbox_email": "gone@claw.163.com",
        "raw_json": "{}",
    })
    client = test_client

    response = client.delete("/api/mails?mailbox=gone@claw.163.com")

    assert response.status_code == 207
    assert response.json()["success"] is False
    assert response.json()["deleted"] == 0
    assert response.json()["failed"] == 1
    assert response.json()["errors"][0]["id"] == 1
    assert "CLAW_API_KEY" in response.json()["errors"][0]["error"]
    assert client.get("/api/mails").json()["count"] == 1


def test_create_mailbox_registers_listener_snapshot(tmp_path, monkeypatch, test_client) -> None:
    _repository, mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    mailbox_service.dashboard = FakeDashboard()
    client = test_client

    created = client.post("/api/mailboxes", json={"connectionId": "conn-1", "suffix": "demo"})
    listeners = client.get("/api/listeners")

    assert created.status_code == 201
    assert listeners.status_code == 200
    assert listeners.json()["items"][0]["connectionId"] == "conn-1"
    assert listeners.json()["items"][0]["email"] == "demo@claw.163.com"
    assert listeners.json()["items"][0]["status"] == "starting"


def test_clear_mails_only_deletes_keyword_matches(tmp_path, monkeypatch, test_client) -> None:
    repository, _mailbox_service = reset_mail_services(tmp_path, monkeypatch)
    fake_mail_client = FakeMailClient()
    import app.api.mails as mails_api_module

    mails_api_module.mail_service.mail_client = fake_mail_client
    for mail_id, subject in (("remote-1", "invoice"), ("remote-2", "newsletter")):
        repository.save_mail({
            "provider_mail_id": mail_id,
            "mailbox_email": "one@claw.163.com",
            "subject": subject,
            "raw_json": "{}",
        })

    blank = test_client.delete("/api/mails?keyword=%20")
    response = test_client.delete("/api/mails?mailbox=one@claw.163.com&keyword=invoice")

    assert blank.status_code == 400
    assert response.json()["deleted"] == 1
    assert fake_mail_client.deleted_mails == [("one@claw.163.com", "remote-1", "legacy")]
    assert [item["subject"] for item in test_client.get("/api/mails").json()["items"]] == ["newsletter"]


def test_mail_list_includes_codes_only_when_requested(tmp_path, monkeypatch, test_client) -> None:
    """手机端列表需要验证码；正文只有 HTML 的邮件也要能识别，且不能因此变成已读。"""

    repository, _ = reset_mail_services(tmp_path, monkeypatch)
    for provider_id, subject, html in (
        ("m-1", "登录提醒", "<p>您的验证码是 <b>640271</b>，5 分钟内有效</p>"),
        ("m-2", "周报", "<p>本周一切正常</p>"),
    ):
        repository.save_mail({
            "connection_id": "conn-1", "provider_mail_id": provider_id, "mailbox_email": "demo@claw.163.com",
            "source": "a@example.com", "address": "demo@claw.163.com", "subject": subject, "text": None, "html": html,
            "raw_json": "{}", "header_raw": None, "has_attachments": False, "received_at": "2026-01-01T00:00:00Z",
        })

    plain = test_client.get("/api/mails").json()["items"]
    first = test_client.get("/api/mails?codes=true").json()["items"]
    second = test_client.get("/api/mails?codes=true").json()["items"]

    assert all("verification_code" not in item for item in plain)
    assert {item["subject"]: item["verification_code"] for item in first} == {"登录提醒": "640271", "周报": None}
    assert first == second
    assert all(item["read_at"] is None for item in second)
