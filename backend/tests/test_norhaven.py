from types import SimpleNamespace

import pytest

from app.db.mail_repository import MailRepository
from app.db.settings_repository import create_settings_engine
from app.services.inbucket import CONNECTION_ID
from app.services.mails import MailService


@pytest.fixture
def repository(tmp_path):
    repository = MailRepository(create_settings_engine(f"sqlite:///{(tmp_path / 'mail.db').as_posix()}"))
    repository.upsert_mailbox({"id": "box", "connection_id": "claw", "email": "a@claw.163.com", "prefix": "a", "status": "active"})
    return repository


@pytest.fixture
def api(test_client, repository, monkeypatch):
    import app.api.inbucket as inbucket_api
    import app.api.mails as mails_api

    monkeypatch.setattr(mails_api, "mail_service", MailService(repository=repository))
    monkeypatch.setattr(inbucket_api, "mail_repository", repository)
    monkeypatch.setattr(inbucket_api, "inbucket_settings_service", SimpleNamespace(get=lambda: SimpleNamespace(base_url="http://mailpit:8025")))
    return test_client


def save(repository, provider_id: str, connection: str = "claw", received_at: str = "2099-01-01T00:00:00Z", **values) -> int:
    return repository.save_mail({
        "connection_id": connection, "mailbox_email": "a@claw.163.com", "provider_mail_id": provider_id, "source": "Example <b@example.com>",
        "address": "a@claw.163.com", "subject": provider_id, "text": "", "html": None, "received_at": received_at, "raw_json": "{}", **values,
    })["id"]


def test_new_mails_after_a_position(api, repository) -> None:
    first = save(repository, "m1")
    # 没有给出位置时只返回现在到了哪里。
    assert api.get("/api/mails/new").json() == {"latest": first, "total": 0, "items": [], "gone": []}
    old = save(repository, "old", received_at="2020-01-01T00:00:00Z")
    code = save(repository, "m2", subject="登录验证码", text="您的验证码：482913")
    last = save(repository, "m3")
    found = api.get("/api/mails/new", params={"after": first}).json()
    # 邮箱接入以前的旧邮件不算新邮件，但位置会越过它。
    assert [(one["id"], one["verification_code"]) for one in found["items"]] == [(code, "482913"), (last, None)]
    assert found["latest"] == last > old and found["total"] == 2
    assert "text" not in found["items"][0]


def test_read_and_deleted_mails_are_reported(api, repository) -> None:
    ids = [save(repository, f"m{index}") for index in range(4)]
    api.get(f"/api/mails/{ids[0]}")
    repository.delete_mail(ids[1])
    pending = ",".join(str(one) for one in ids)
    found = api.get("/api/mails/new", params={"after": 0, "pending": pending}).json()
    assert found["gone"] == ids[:2]
    assert [one["id"] for one in found["items"]] == ids[2:]
    assert api.get("/api/mails/new", params={"pending": "1,x"}).status_code == 422


def test_many_new_mails_keep_the_latest(repository) -> None:
    ids = [save(repository, f"m{index}") for index in range(6)]
    found = repository.new_mails(0, [], limit=2)
    assert found["total"] == 6 and [one["id"] for one in found["items"]] == ids[-2:]


def test_mailpit_copies_can_be_left_out(api, repository) -> None:
    save(repository, "inbucket:p1", CONNECTION_ID)
    claw = save(repository, "c1")
    assert api.get("/api/mails/stats").json()["total"] == 2
    query = {"mailpit": "false"}
    assert api.get("/api/mails/stats", params=query).json()["total"] == 1
    assert [one["id"] for one in api.get("/api/mails", params=query).json()["items"]] == [claw]
    assert [one["id"] for one in api.get("/api/mails/new", params={**query, "after": 0}).json()["items"]] == [claw]
    assert sum(one["count"] for one in api.get("/api/mails/daily", params=query).json()["items"]) <= 1
    assert api.post("/api/mails/mark-read", params=query).json()["updated"] == 1
    assert api.get("/api/mails/stats").json()["unread"] == 1


def test_same_mailpit_is_recognised(api, repository) -> None:
    def same(**body):
        return api.post("/api/inbucket/contains", json=body).json()["same"]

    save(repository, "inbucket:p1", CONNECTION_ID)
    assert same(baseUrl="http://mailpit:8025/") and same(baseUrl="http://10.0.0.2:8025", ids=["p1"])
    assert not same(baseUrl="http://10.0.0.2:8025", ids=["c1"]) and not same()
