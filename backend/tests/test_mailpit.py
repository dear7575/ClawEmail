import json
from contextlib import contextmanager
from types import SimpleNamespace

import pytest

import app.services.hub as hub_module
import app.services.mailpit as mailpit_module
from app.db.hub_repository import HubRepository, service_source_id
from app.db.settings_repository import create_settings_engine
from app.services.hub import HubService
from app.services.mailpit import MailpitClient, covers_sync
from app.services.mailpit_monitor import MailpitMonitor, MailpitWatcher
from app.services.notices import NoticeService
from tests.fake_mailpit import ACCOUNT, PASSWORD, FakeMailpit


HOST = "http://mailpit.example.net:8025"
DAY = 24 * 60


class Outbox:
    """记下发往手机、Telegram 和各个页面的内容。"""

    def __init__(self) -> None:
        self.pushed: list[dict] = []
        self.events: list[dict] = []

    def broadcast(self, payload, label) -> None:
        (self.events if payload == "notice" else self.pushed).append(label if payload == "notice" else payload)

    def send_message(self, _text: str) -> None:
        pass


@pytest.fixture
def outbox():
    return Outbox()


@pytest.fixture
def synced(monkeypatch):
    """邮件服务同步的 Mailpit：地址，以及已经同步过来的邮件编号。"""

    state = SimpleNamespace(url="", ids=set())
    monkeypatch.setattr(mailpit_module, "inbucket_settings_service", SimpleNamespace(get=lambda: SimpleNamespace(base_url=state.url)))
    monkeypatch.setattr(mailpit_module, "mail_repository", SimpleNamespace(
        has_provider_mail=lambda _connection, ids: any(one.removeprefix("inbucket:") in state.ids for one in ids)))
    return state


@pytest.fixture
def pit(synced):
    MailpitClient.codes.clear()
    pit = FakeMailpit()
    pit.add("m1", ["shop@pit.example"], "Order received", "Thanks for your order.", minutes=3 * DAY, read=True)
    pit.add("m2", ["test-shop@pit.example"], "Weekly report", "Numbers inside.", minutes=2 * DAY)
    pit.add("m3", ["Shop@pit.example"], "Your code", "Your verification code is 482913.", minutes=1, name="Example")
    return pit


@pytest.fixture
def hub(tmp_path, monkeypatch, pit, outbox):
    monkeypatch.setattr(hub_module, "encryption_enabled", lambda: True)
    repository = HubRepository(create_settings_engine(f"sqlite:///{(tmp_path / 'hub.db').as_posix()}"))
    return HubService(repository, kinds={"mailpit": pit.client}, notices=NoticeService(repository, outbox, outbox, outbox))


@pytest.fixture
def api(test_client, hub, monkeypatch):
    import app.api.hub as module

    monkeypatch.setattr(module, "hub_service", hub)
    return test_client


def sign_in(api, **values):
    return api.post("/api/hub/services/login", json={"kind": "mailpit", "name": "Mailpit", "baseUrl": HOST, **values})


@pytest.fixture
def service(api):
    return f"/api/hub/services/{sign_in(api).json()['service']['id']}"


def stored(hub) -> dict:
    return json.loads(hub.repository.services()[0]["secret"])


def ids(reply) -> list[str]:
    return [item["id"] for item in reply.json()["data"]["items"]]


# ---------- 连接 ----------


def test_connects_without_account(api, hub) -> None:
    reply = sign_in(api, baseUrl="mailpit.example.net:8025")
    # 没写协议时按内网的 http 处理。
    assert reply.json()["service"]["baseUrl"] == HOST
    assert stored(hub)["method"] == "open"


def test_account_is_checked_and_never_returned(api, hub, pit) -> None:
    pit.locked = True
    assert "需要填写用户名和密码" in sign_in(api).text
    assert "用户名或密码不正确" in sign_in(api, account=ACCOUNT, password="wrong").text
    reply = sign_in(api, account=ACCOUNT, password=PASSWORD)
    assert reply.json()["service"]["account"] == ACCOUNT
    assert PASSWORD not in reply.text and PASSWORD not in api.get("/api/hub/overview").text
    # 只改名称时不用重填密码；换了地址就要重填，免得把密码发到别处。
    known = {"id": reply.json()["service"]["id"], "account": ACCOUNT}
    assert sign_in(api, name="测试邮箱", **known).status_code == 200
    assert sign_in(api, baseUrl="http://other.example.net", **known).status_code != 200


def test_other_sites_are_not_mailpit(api, pit) -> None:
    pit.broken = 404
    assert "没有找到 Mailpit" in sign_in(api).text


# ---------- 查看 ----------


def test_home_counts_and_addresses(api, service, pit) -> None:
    since = (pit.now.replace(microsecond=0)).isoformat()
    pit.add("m4", ["shop@pit.example"], "Hi", minutes=-1)
    data = api.get(f"{service}/api/home", params={"since": since}).json()["data"]
    assert (data["total"], data["unread"], data["today"]) == (4, 3, 1)
    assert [(one["address"], one["total"], one["unread"], one["subject"]) for one in data["addresses"]] == [
        ("shop@pit.example", 3, 2, "Hi"), ("test-shop@pit.example", 1, 1, "Weekly report")]
    assert [(one["id"], one["code"]) for one in data["codes"]] == [("m3", "482913")]


def test_list_filters(api, service, pit) -> None:
    def found(**query):
        return ids(api.get(f"{service}/api/messages", params=query))

    assert found() == ["m3", "m2", "m1"]
    assert found(filter="unread") == ["m3", "m2"]
    assert found(filter="code") == ["m3"]
    # test-shop@ 里也有 shop@，不能混进来。
    assert found(address="shop@pit.example") == ["m3", "m1"]
    assert found(keyword="report") == ["m2"]
    # 看列表不会改变已读状态。
    assert not pit.find("m3")["Read"]


def test_list_pages(api, service, pit) -> None:
    for index in range(60):
        pit.add(f"p{index}", ["many@pit.example"], f"Mail {index}", minutes=100 + index)
    first = api.get(f"{service}/api/messages").json()["data"]
    assert len(first["items"]) == 50 and first["next"] == 50
    second = api.get(f"{service}/api/messages", params={"start": first["next"]}).json()["data"]
    assert len(second["items"]) == 13 and second["next"] is None


def test_message_with_images_and_files(api, service, pit) -> None:
    pit.add("m5", ["a@pit.example"], "Report", html='<img src="cid:logo"><p>See attached</p>', files=[
        {"PartID": "1.2", "FileName": "logo.png", "ContentType": "image/png", "ContentID": "logo", "content": b"\x89PNG"},
        {"PartID": "2", "FileName": "报表.pdf", "ContentType": "application/pdf", "content": b"%PDF"}])
    data = api.get(f"{service}/api/message/m5").json()["data"]
    assert "data:image/png;base64,iVBORw==" in data["html"]
    assert data["files"] == [{"id": "2", "name": "报表.pdf", "size": 4}]
    assert pit.find("m5")["Read"]
    reply = api.get(f"{service}/files/m5/2")
    assert reply.content == b"%PDF" and reply.headers["content-type"] == "application/octet-stream"
    assert "attachment" in reply.headers["content-disposition"]
    assert api.get(f"{service}/files/m5/9").status_code == 404


def test_missing_message(api, service) -> None:
    reply = api.get(f"{service}/api/message/gone")
    assert reply.status_code == 404 and "已经不在" in reply.text
    # latest 在 Mailpit 里表示最新一封，不能当成编号。
    assert api.get(f"{service}/api/message/latest").status_code == 400


# ---------- 删除 ----------


@pytest.mark.parametrize("path,body", [
    ("delete", {}), ("delete", {"ids": []}), ("delete", {"ids": [""]}), ("delete", None), ("read", {"ids": []}), ("clear", {}), ("clear", {"all": "yes"}),
])
def test_empty_selection_never_reaches_mailpit(api, service, pit, path, body) -> None:
    pit.requests.clear()
    assert api.post(f"{service}/api/messages/{path}", json=body).status_code >= 400
    assert len(pit.mails) == 3 and not [one for one in pit.requests if one[0] != "GET"]


def test_delete_clear_and_records(api, service, pit, hub) -> None:
    assert api.post(f"{service}/api/messages/delete", json={"ids": ["m2"]}).status_code == 200
    pit.add("m6", ["test-shop@pit.example"], "Keep me")
    assert api.post(f"{service}/api/messages/clear", json={"address": "shop@pit.example"}).json()["data"] == {"deleted": 2}
    assert [mail["ID"] for mail in pit.mails] == ["m6"]
    assert api.post(f"{service}/api/messages/clear", json={"all": True}).json()["data"] == {"deleted": 1}
    assert pit.mails == []
    actions = api.get(f"{service}/actions").json()["items"]
    assert [(one["action"], one["target"]) for one in actions] == [("清空邮件", "全部邮件"), ("清空邮件", "shop@pit.example"), ("删除邮件", "1 封")]


def test_unread_count_is_fresh_after_reading(api, service) -> None:
    def shown() -> str:
        return api.get("/api/hub/overview").json()["items"][0]["summary"]

    assert shown() == "2 封未读"
    api.get(f"{service}/api/message/m3")
    assert shown() == "1 封未读"
    api.post(f"{service}/api/messages/read", json={"all": True})
    assert shown() == "没有未读"


# ---------- 新邮件提醒 ----------


@pytest.fixture
def watcher(hub, service):
    return MailpitWatcher(service.rsplit("/", 1)[1], hub, hub.notices)


def test_only_new_mail_reminds_once(watcher, pit, outbox) -> None:
    watcher.check()
    assert outbox.pushed == []
    pit.add("n1", ["me@pit.example"], "Sign in", "x " * 200 + "Your verification code is 771204.", minutes=-0.05, name="Example")
    watcher.check()
    watcher.check()
    assert [(one["title"], one["body"], one["code"]) for one in outbox.pushed] == [("验证码 771204 · Example", "Sign in\n发给 me@pit.example", "771204")]
    assert outbox.pushed[0]["mail"] == {"id": "n1", "serviceId": watcher.service_id, "code": "771204"}
    # 提醒不能把邮件标为已读。
    assert not pit.find("n1")["Read"]


def test_first_mail_of_empty_mailbox_reminds(watcher, pit, outbox) -> None:
    pit.mails.clear()
    watcher.check()
    pit.add("n1", ["me@pit.example"], "Hello")
    watcher.check()
    assert [one["title"] for one in outbox.pushed] == ["noreply@example.com"]


def test_old_mail_never_reminds_again(watcher, pit, outbox, hub) -> None:
    pit.mails.clear()
    watcher.check()
    pit.add("n1", ["me@pit.example"], "Hello", minutes=90)
    watcher.check()
    # 提醒记录过期清理后。
    for row in hub.repository.notices(50, mails=True)[0]:
        hub.repository.delete_notice(row["id"])
    watcher.check()
    assert len(outbox.pushed) == 1


def test_many_mails_are_merged(watcher, pit, outbox) -> None:
    watcher.check()
    for index in range(8):
        pit.add(f"n{index}", ["me@pit.example"], f"Mail {index}", minutes=-1 - index)
    watcher.check()
    watcher.check()
    assert [one["title"] for one in outbox.pushed] == ["收到 8 封新邮件"]


def test_reminders_stay_out_of_notice_list(watcher, pit, hub, api, service, outbox) -> None:
    watcher.check()
    pit.add("n1", ["me@pit.example"], "Hello", minutes=-1)
    watcher.check()
    assert hub.repository.notices(50) == ([], 0) and hub.repository.unread_count() == 0
    row = hub.repository.notices(50, mails=True)[0][0]
    assert row["read_at"] is None
    # “全部标为已读”只管通知列表。
    hub.repository.mark_read()
    assert hub.repository.notices(50, mails=True)[0][0]["read_at"] is None
    api.get(f"{service}/api/message/n1")
    assert hub.repository.notices(50, mails=True)[0][0]["read_at"]
    assert outbox.events[-1] == {"type": "notice_read", "data": {"noticeId": row["id"]}}


def test_disabled_service_forgets_its_place(watcher, pit, hub, outbox) -> None:
    watcher.check()
    hub.enable(watcher.service_id, False)
    pit.add("n1", ["me@pit.example"], "While off", minutes=-1)
    watcher.check()
    hub.enable(watcher.service_id, True)
    watcher.check()
    assert outbox.pushed == []
    pit.add("n2", ["me@pit.example"], "Back on", minutes=-2)
    watcher.check()
    assert len(outbox.pushed) == 1


def test_live_event_triggers_check(watcher, pit, outbox) -> None:
    calls = {}

    class Socket:
        def recv(self, timeout: float) -> str:
            if "sent" in calls:
                watcher.stop_event.set()
                raise TimeoutError
            calls["sent"] = True
            pit.add("n1", ["me@pit.example"], "Live", minutes=-1)
            return json.dumps({"Type": "new", "Data": {"ID": "n1"}})

    @contextmanager
    def opener(url: str, **options):
        calls.update(url=url, **options)
        yield Socket()

    watcher.opener = opener
    watcher._run()
    assert calls["url"] == "ws://mailpit.example.net:8025/api/events" and calls["additional_headers"] is None
    assert len(outbox.pushed) == 1


def test_monitor_follows_services(hub, service, api) -> None:
    started, stopped = [], []

    class Watcher:
        def __init__(self, service_id, *_args) -> None:
            self.thread = SimpleNamespace(start=lambda: started.append(service_id))
            self.stop_event = SimpleNamespace(set=lambda: stopped.append(service_id))

    service_id = service.rsplit("/", 1)[1]
    monitor = MailpitMonitor(hub, hub.notices, Watcher)
    monitor.refresh()
    monitor.refresh()
    assert (started, stopped) == ([service_id], [])
    hub.enable(service_id, False)
    monitor.refresh()
    assert stopped == [service_id] and monitor.watchers == {}


# ---------- 与邮件服务的同步不重复 ----------


def test_same_mailpit_is_recognised(api, hub, synced) -> None:
    sign_in(api)
    assert not covers_sync(hub.repository)
    # 地址写法不同，但同一封邮件两边都有。
    synced.url, synced.ids = "http://10.0.0.2:8025", {"m2"}
    api.get("/api/hub/overview", params={"fresh": "true"})
    hub.statuses.clear()
    api.get("/api/hub/overview")
    assert covers_sync(hub.repository)
    # 改成同步另一个 Mailpit 后，两边不再重复。
    synced.ids = set()
    hub.statuses.clear()
    api.get("/api/hub/overview")
    assert not covers_sync(hub.repository)


def test_cleared_mailbox_keeps_the_answer(api, hub, synced, pit) -> None:
    synced.ids = {"m2"}
    sign_in(api)
    pit.mails.clear()
    api.get("/api/hub/overview")
    assert covers_sync(hub.repository)


def test_mail_lists_leave_out_the_synced_copy(tmp_path, monkeypatch) -> None:
    import app.services.mails as mails_module
    from app.db.mail_repository import MailRepository
    from app.services.inbucket import CONNECTION_ID

    repository = MailRepository(create_settings_engine(f"sqlite:///{(tmp_path / 'mail.db').as_posix()}"))
    for connection, mail_id in ((CONNECTION_ID, "inbucket:m1"), ("claw", "c1")):
        repository.save_mail({"connection_id": connection, "mailbox_email": "a@example.com", "provider_mail_id": mail_id, "source": "b@example.com",
                              "address": "a@example.com", "subject": mail_id, "text": "", "html": None, "received_at": "2026-12-01T00:00:00Z", "raw_json": "{}"})
    assert repository.has_provider_mail(CONNECTION_ID, ["inbucket:m1"]) and not repository.has_provider_mail(CONNECTION_ID, ["c1"])
    service = mails_module.MailService(repository=repository)
    monkeypatch.setattr(mails_module, "covers_sync", lambda: True)
    assert service.list(None, None, 50, 0)["total"] == 2 and service.stats()["total"] == 2
    assert [one["subject"] for one in service.list(None, None, 50, 0, apart=True)["items"]] == ["c1"]
    assert service.stats(apart=True) == {"total": 1, "unread": 1}
    assert service.mark_read(apart=True)["updated"] == 1
    monkeypatch.setattr(mails_module, "covers_sync", lambda: False)
    assert service.stats(apart=True) == {"total": 2, "unread": 1}


def test_synced_copy_is_not_pushed_twice(monkeypatch) -> None:
    import app.services.mail_alerts as alerts

    pushed = []
    service = SimpleNamespace(mail_repository=SimpleNamespace(is_historical_mail=lambda _id: False), push_service=SimpleNamespace(notify_mail=pushed.append))
    mail = {"id": 1, "connection_id": alerts.CONNECTION_ID}
    monkeypatch.setattr(alerts, "covers_sync", lambda: True)
    alerts.MailAlertService._push_to_devices(service, mail)
    alerts.MailAlertService._push_to_devices(service, {**mail, "connection_id": "claw"})
    monkeypatch.setattr(alerts, "covers_sync", lambda: False)
    alerts.MailAlertService._push_to_devices(service, mail)
    assert [one["connection_id"] for one in pushed] == ["claw", alerts.CONNECTION_ID]
