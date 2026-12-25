from datetime import datetime, timedelta, timezone
from types import SimpleNamespace

import pytest
from sqlalchemy import text

from app.api.mails import attachment_disposition
from app.db.mail_repository import MailRepository
from app.db.mail_time import utc_sort_time
from app.db.settings_repository import SettingsRepository, create_settings_engine
from app.services.listener_settings import ListenerSettingsService, ListenerSettingsUpdate
from app.services.mail_alerts import MailAlertService
from app.services.mails import MailService


NOW = datetime(2026, 12, 24, 12, 0, tzinfo=timezone.utc)


class FakeTelegram:
    def __init__(self, enabled: bool = True, error: Exception | None = None) -> None:
        self.settings = SimpleNamespace(enabled=enabled, bot_token="t", chat_id="c", message_format="html")
        self.error = error
        self.calls = 0

    def get_settings(self):
        return self.settings

    def send_message(self, *_args, **_kwargs) -> None:
        self.calls += 1
        if self.error:
            raise self.error


class FakeClient:
    """按邮箱返回远端邮件，可指定读取失败的邮件。"""

    def __init__(self, inboxes: dict[str, list[dict]], failing: set[str] | None = None) -> None:
        self.inboxes = inboxes
        self.failing = failing or set()
        self.reads: list[str] = []
        self.repository = self

    def resolve_connection(self, connection_id=None) -> dict:
        return {"id": connection_id}

    def list_inbox_message_ids(self, mailbox, max_messages=None, connection_id=None) -> list[str]:
        if mailbox not in self.inboxes:
            raise ValueError("missing api key")
        return [mail["id"] for mail in self.inboxes[mailbox]]

    def read_mail(self, mailbox, provider_mail_id, connection_id=None, mark_read=False) -> dict:
        self.reads.append(provider_mail_id)
        if provider_mail_id in self.failing:
            raise RuntimeError("broken mail")
        return next(mail for mail in self.inboxes[mailbox] if mail["id"] == provider_mail_id)


@pytest.fixture
def repository(tmp_path) -> MailRepository:
    return MailRepository(create_settings_engine(f"sqlite:///{tmp_path / 'mails.db'}"))


def alerts(repository, telegram) -> MailAlertService:
    return MailAlertService(telegram, SettingsRepository(repository.engine), repository)


def service(repository, client, telegram=None) -> MailService:
    return MailService(repository, client, alerts(repository, telegram or FakeTelegram(enabled=False)))


def add_mailbox(repository, name: str) -> str:
    email = f"{name}@claw.163.com"
    repository.upsert_mailbox({"id": name, "connection_id": "conn", "email": email, "prefix": name})
    return email


def remote(mail_id: str, date: str | None = None) -> dict:
    return {"id": mail_id, "subject": mail_id, "date": date}


def subjects(repository) -> list[str]:
    return [item["subject"] for item in repository.list_mails()["items"]]


def job_count(repository) -> int:
    with repository.engine.connect() as connection:
        return connection.execute(text("SELECT COUNT(*) FROM telegram_notification_jobs")).scalar()


@pytest.mark.parametrize(("value", "expected"), [
    ("2026-06-02 08:00:00", "2026-06-02 00:00:00"),
    ("2026-06-02T08:00:00+08:00", "2026-06-02 00:00:00"),
    ("2026-06-02T00:00:00.123456789+00:00", "2026-06-02 00:00:00"),
    ("2026-06-02T00:00:00Z", "2026-06-02 00:00:00"),
    ("Tue, 02 Jun 2026 08:00:00 +0800", "2026-06-02 00:00:00"),
    ("2099-01-01T00:00:00Z", "2026-12-24 12:00:00"),
    ("not a date", None),
    (None, None),
])
def test_utc_sort_time_normalizes_sources(value, expected) -> None:
    assert utc_sort_time(value, NOW) == expected


def test_first_sync_lists_newest_mail_first(repository) -> None:
    email = add_mailbox(repository, "one")
    client = FakeClient({email: [
        remote("newest", "2026-06-03 08:00:00"),
        remote("middle", "2026-06-02T12:00:00Z"),
        remote("oldest", "2026-06-02 08:00:00"),
    ]})

    service(repository, client).sync_mailbox_inbox("conn", email)

    assert subjects(repository) == ["newest", "middle", "oldest"]
    assert [item["subject"] for item in repository.list_recent_mail_summaries(2)] == ["newest", "middle"]


def test_existing_database_is_backfilled(repository) -> None:
    for mail_id, date in (("new", "2026-06-03 08:00:00"), ("old", "2026-06-01 08:00:00"), ("undated", None)):
        repository.save_mail({
            "provider_mail_id": mail_id, "mailbox_email": "a@b.c", "subject": mail_id,
            "received_at": date, "raw_json": "{}",
        })
    with repository.engine.begin() as connection:
        for name in ("sort_id", "mailbox_sort_id", "connection_sort_id", "connection_mailbox_sort_id"):
            connection.execute(text(f"DROP INDEX idx_mails_{name}"))
        connection.execute(text("ALTER TABLE mails DROP COLUMN sort_at"))

    assert subjects(MailRepository(repository.engine)) == ["undated", "new", "old"]


def test_sync_reads_only_unknown_mail_and_skips_broken_one(repository) -> None:
    email = add_mailbox(repository, "one")
    client = FakeClient({email: [remote("a"), remote("b"), remote("c")]}, failing={"b"})
    mail_service = service(repository, client)

    errors = mail_service.sync_all_mailbox_inboxes("conn")
    client.reads.clear()
    client.failing.clear()
    retried = mail_service.sync_all_mailbox_inboxes("conn")

    assert "1 封" in errors[0]["error"]
    assert retried == []
    assert client.reads == ["b"]
    assert sorted(subjects(repository)) == ["a", "b", "c"]


def test_sync_stops_after_consecutive_failures(repository) -> None:
    email = add_mailbox(repository, "one")
    ids = [str(index) for index in range(10)]
    client = FakeClient({email: [remote(mail_id) for mail_id in ids]}, failing=set(ids))

    assert len(service(repository, client).sync_all_mailbox_inboxes("conn")) == 1
    assert client.reads == ["0", "1", "2"]


def test_parallel_sync_isolates_mailbox_failure(repository) -> None:
    emails = [add_mailbox(repository, f"box{index}") for index in range(8)]
    client = FakeClient({
        email: [remote(f"{email}-{index}") for index in range(5)] for email in emails if email != emails[3]
    })

    errors = service(repository, client).sync_all_mailbox_inboxes("conn")

    assert [item["mailbox"] for item in errors] == [emails[3]]
    assert repository.list_mails()["total"] == 35


def test_history_is_not_notified_but_new_mail_is(repository) -> None:
    email = add_mailbox(repository, "one")
    telegram = FakeTelegram()
    now = datetime.now(timezone.utc)
    client = FakeClient({email: [
        remote("new", now.isoformat()),
        remote("history", (now - timedelta(days=30)).isoformat()),
    ]})

    service(repository, client, telegram).sync_mailbox_inbox("conn", email)

    assert telegram.calls == 1
    assert job_count(repository) == 0


def save(repository, mail_id: str) -> dict:
    return repository.save_mail({"provider_mail_id": mail_id, "mailbox_email": "a@b.c", "raw_json": "{}"})


def test_disabled_telegram_leaves_no_backlog(repository) -> None:
    telegram = FakeTelegram(enabled=False)
    alert_service = alerts(repository, telegram)

    assert alert_service.notify_new_mail(save(repository, "a"))["skipped"] == "disabled"
    save(repository, "old-backlog")
    alert_service.retry_pending_once()

    assert job_count(repository) == 0
    assert telegram.calls == 0


def test_same_mail_is_notified_once(repository) -> None:
    telegram = FakeTelegram()
    alert_service = alerts(repository, telegram)
    mail = save(repository, "a")

    alert_service.notify_new_mail(mail)
    alert_service.notify_new_mail(mail)

    assert telegram.calls == 1


def test_retry_stops_round_on_failure_and_eventually_gives_up(repository) -> None:
    telegram = FakeTelegram(error=RuntimeError("down"))
    alert_service = alerts(repository, telegram)
    save(repository, "a")
    save(repository, "b")

    alert_service.retry_pending_once()
    assert telegram.calls == 1

    with repository.engine.begin() as connection:
        connection.execute(text(
            "UPDATE telegram_notification_jobs SET attempts = :n, next_attempt_at = datetime('now', '-1 hour')"
        ), {"n": alert_service.MAX_ATTEMPTS - 1})
    alert_service.retry_pending_once()
    alert_service.retry_pending_once()
    assert job_count(repository) == 0


@pytest.mark.parametrize("filename", ["发票 2026.pdf", 'a"b\r\nx: y.txt', "", "100%.txt", "\ud800.txt"])
def test_attachment_header_is_always_encodable(filename) -> None:
    header = attachment_disposition(filename)

    header.encode("latin-1")
    assert "\r" not in header and "\n" not in header
    assert header.count('"') == 2


def test_chinese_attachment_downloads_with_stored_name(tmp_path, monkeypatch, test_client, repository) -> None:
    import app.api.mails as mails_api

    mail = repository.save_mail({
        "provider_mail_id": "a", "mailbox_email": "a@b.c", "raw_json": "{}",
        "attachments": [{"provider_part_id": "2", "filename": "发票.pdf"}],
    })
    client = SimpleNamespace(download_attachment=lambda *_args: SimpleNamespace(
        content=b"pdf", content_type="application/pdf", filename="garbled"
    ))
    monkeypatch.setattr(mails_api, "mail_service", MailService(repository, client))

    response = test_client.get(f"/api/mails/{mail['id']}/attachments/2")

    assert response.status_code == 200
    assert "filename*=UTF-8''%E5%8F%91%E7%A5%A8.pdf" in response.headers["content-disposition"]


def test_mark_read_respects_keyword(repository) -> None:
    for subject in ("invoice", "news"):
        repository.save_mail({
            "provider_mail_id": subject, "mailbox_email": "a@b.c", "subject": subject, "raw_json": "{}",
        })

    assert repository.mark_mails_read(keyword="invoice") == 1
    assert [item["subject"] for item in repository.list_recent_mail_summaries(unread_only=True)] == ["news"]


def test_listener_settings_partial_update_keeps_other_values(repository) -> None:
    settings = ListenerSettingsService(SettingsRepository(repository.engine))
    settings.save(ListenerSettingsUpdate(reconnectMode="slow", inboxSyncInterval="60"))
    settings.save(ListenerSettingsUpdate(logMode="verbose"))

    assert settings.get().model_dump() == {
        "logMode": "verbose", "reconnectMode": "slow", "inboxSyncInterval": "60",
    }


def test_removing_inbucket_mailbox_is_local_and_reappears_on_new_mail(repository) -> None:
    from app.services.mailboxes import MailboxService

    class ForbiddenDashboard:
        def delete_mailbox(self, *_args) -> None:
            raise AssertionError("Inbucket 邮箱不能调用 Claw 删除接口")

    mailbox = {
        "id": "inbucket:test1", "connection_id": "inbucket", "provider_mailbox_id": "test1",
        "email": "test1", "prefix": "test1", "status": "active",
    }
    saved = repository.upsert_mailbox(mailbox)

    assert MailboxService(repository, ForbiddenDashboard()).delete(saved["id"]) is True
    assert repository.list_mailboxes() == []

    repository.upsert_mailbox(mailbox)
    assert [item["email"] for item in repository.list_mailboxes()] == ["test1"]


def test_mail_stats_count_all_mail_regardless_of_filters(test_client, monkeypatch, repository) -> None:
    import app.api.mails as mails_api

    for index in range(25):
        repository.save_mail({"provider_mail_id": str(index), "mailbox_email": f"m{index}@b.c", "raw_json": "{}"})
    repository.mark_mails_read(mailbox_email="m1@b.c")
    monkeypatch.setattr(mails_api, "mail_service", MailService(repository, SimpleNamespace()))

    assert test_client.get("/api/mails/stats").json() == {"total": 25, "unread": 24}


def test_mail_list_can_show_unread_only(test_client, monkeypatch, repository) -> None:
    import app.api.mails as mails_api

    for index in range(3):
        repository.save_mail({"provider_mail_id": str(index), "mailbox_email": f"m{index}@b.c", "raw_json": "{}"})
    repository.mark_mails_read(mailbox_email="m1@b.c")
    monkeypatch.setattr(mails_api, "mail_service", MailService(repository, SimpleNamespace()))

    result = test_client.get("/api/mails?unread=true").json()
    assert result["total"] == 2
    assert {item["mailbox_email"] for item in result["items"]} == {"m0@b.c", "m2@b.c"}
    assert test_client.get("/api/mails").json()["total"] == 3


def test_daily_counts_use_browser_timezone(test_client, monkeypatch, repository) -> None:
    from datetime import datetime, timedelta, timezone

    import app.api.mails as mails_api

    # 东八区今天 00:30 在 UTC 仍是昨天，应计入今天；昨天 23:30 计入昨天。
    local = timezone(timedelta(hours=8))
    midnight = datetime.now(local).replace(hour=0, minute=0, second=0, microsecond=0)
    times = [midnight + timedelta(minutes=30), midnight - timedelta(minutes=30), midnight - timedelta(days=40)]
    for index, received_at in enumerate(times):
        repository.save_mail({
            "provider_mail_id": str(index), "mailbox_email": "a@b.c", "raw_json": "{}",
            "received_at": received_at.isoformat(),
        })
    monkeypatch.setattr(mails_api, "mail_service", MailService(repository, SimpleNamespace()))

    items = test_client.get("/api/mails/daily?days=14&utcOffset=480").json()["items"]
    assert len(items) == 14
    assert items[-1] == {"date": midnight.date().isoformat(), "count": 1}
    assert items[-2]["count"] == 1
    assert sum(item["count"] for item in items) == 2


def test_mailbox_summary_returns_latest_subject(test_client, monkeypatch, repository) -> None:
    import app.api.mails as mails_api

    for index, (mailbox, received_at) in enumerate([
        ("a@b.c", "2026-01-02T00:00:00+00:00"), ("a@b.c", "2026-01-01T00:00:00+00:00"),
        ("other@b.c", "2026-01-03T00:00:00+00:00"),
    ]):
        repository.save_mail({
            "provider_mail_id": str(index), "mailbox_email": mailbox, "connection_id": "inbucket",
            "subject": f"s{index}", "received_at": received_at, "raw_json": "{}",
        })
    monkeypatch.setattr(mails_api, "mail_service", MailService(repository, SimpleNamespace()))

    items = test_client.get(
        "/api/mails/mailbox-summary?connectionId=inbucket&mailbox=a@b.c&mailbox=none@b.c"
    ).json()["items"]
    assert [(item["email"], item["total"], item["unread"], item["latest_subject"]) for item in items] == [
        ("a@b.c", 2, 2, "s0"),
    ]
    assert test_client.get("/api/mails/mailbox-summary?connectionId=inbucket").status_code == 422


def test_mailpit_filter_limits_bulk_operations(repository) -> None:
    for connection_id in ("conn", "inbucket"):
        repository.save_mail({
            "provider_mail_id": connection_id, "mailbox_email": f"{connection_id}@b.c",
            "connection_id": connection_id, "raw_json": "{}",
        })

    assert repository.list_mails(connection_id="inbucket")["total"] == 1
    assert [mail["connection_id"] for mail in repository.list_mails_for_deletion("inbucket")] == ["inbucket"]
    assert repository.mark_mails_read(connection_id="inbucket") == 1
    assert repository.count_mails() == {"total": 2, "unread": 1}
