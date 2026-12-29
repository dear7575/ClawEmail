import json
from datetime import datetime, timedelta, timezone

import httpx
import pytest
from sqlalchemy import text

from app.db.credential_migration import prepare_stored_credentials
from app.db.hub_repository import HubRepository, service_source_id
from app.db.settings_repository import create_settings_engine
from app.services.hub import HubMonitor, HubService, duration_text, normalize_url
from app.services.komari import KomariClient, KomariError, region_code, traffic_used
from app.services.notices import NoticeRateError, NoticeService, looks_like_alert, plain_text, split_message


class RecordingPush:
    def __init__(self) -> None:
        self.sent: list[dict] = []

    def broadcast(self, payload: dict, _label: str) -> None:
        self.sent.append(payload)


class RecordingTelegram:
    def __init__(self, *errors: Exception) -> None:
        self.errors = list(errors)
        self.sent: list[str] = []

    def send_message(self, text: str) -> None:
        if self.errors:
            raise self.errors.pop(0)
        self.sent.append(text)


class RecordingEvents:
    def __init__(self) -> None:
        self.events: list[dict] = []

    def broadcast(self, _event: str, payload: dict) -> None:
        self.events.append(payload)


@pytest.fixture
def notices(tmp_path):
    repository = HubRepository(create_settings_engine(f"sqlite:///{tmp_path / 'hub.db'}"))
    return NoticeService(repository, RecordingPush(), RecordingTelegram(), RecordingEvents())


@pytest.fixture
def inbound(test_client, notices, monkeypatch):
    """不带后台密码的客户端，模拟脚本调用。"""

    import app.api.notices as api
    from fastapi.testclient import TestClient

    monkeypatch.setattr(api, "notice_service", notices)
    return TestClient(test_client.app)


def add_source(notices: NoticeService, name: str = "SSH 登录提醒", **values) -> dict:
    source_id = notices.repository.add_source(name)
    notices.repository.update_source(source_id, values)
    return notices.repository.source(source_id)


# ---------- 内容解析 ----------


@pytest.mark.parametrize(("title", "alert"), [
    ("东京 02 离线", True), ("Node down", True), ("备份失败", True),
    ("东京 02 恢复在线", False), ("Service is up", False), ("Download finished", False), ("SSH 登录提醒", False),
])
def test_alert_is_guessed_from_title(title, alert) -> None:
    assert looks_like_alert(title) is alert


@pytest.mark.parametrize(("raw", "mode", "expected"), [
    ("<b>登录</b> &lt;root&gt; <a href=\"https://a.example\">查看</a>", "HTML", "登录 <root> 查看"),
    ("*登录* `root` [查看](https://a.example) my_file_name", "Markdown", "登录 root 查看 my_file_name"),
    ("*登录* 1\\.2\\.3\\.4 _注意_", "MarkdownV2", "登录 1.2.3.4 注意"),
    ("a < b *c*", None, "a < b *c*"),
])
def test_telegram_markup_is_removed(raw, mode, expected) -> None:
    assert plain_text(raw, mode) == expected


def test_first_line_becomes_title() -> None:
    assert split_message("\n🔐 登录\n\n 香港 01 \nroot\n") == ("🔐 登录", "香港 01\nroot")


# ---------- 接收 ----------


@pytest.mark.parametrize("send", [
    lambda client, url: client.post(url, json={"chat_id": 5, "text": "登录提醒\n香港 01"}),
    lambda client, url: client.post(url, data={"chat_id": "5", "text": "登录提醒\n香港 01"}),
    lambda client, url: client.post(url, files={"chat_id": (None, "5"), "text": (None, "登录提醒\n香港 01")}),
    lambda client, url: client.get(url, params={"chat_id": "5", "text": "登录提醒\n香港 01"}),
])
def test_telegram_format_accepts_every_way_of_sending(inbound, notices, send) -> None:
    source = add_source(notices)

    response = send(inbound, f"/api/tg/bot{source['token']}/sendMessage")

    assert response.status_code == 200
    body = response.json()
    assert body["ok"] is True and body["result"]["chat"]["id"] == 5
    rows, total = notices.repository.notices(10)
    assert total == 1
    assert (rows[0]["title"], rows[0]["body"], rows[0]["source_name"]) == ("登录提醒", "香港 01", "SSH 登录提醒")


def test_telegram_rich_message_table_becomes_lines(inbound, notices) -> None:
    import json

    source = add_source(notices)
    rich = {"html": "<p><b>异地备份完成</b></p><p>已同步</p>"
                     "<table compact striped><tr><td>├ 来源服务器</td><td align=\"left\">服务器 A</td></tr>"
                     "<tr><td>└ 备份大小</td><td align=\"left\">333 MB</td></tr></table>"}
    url = f"/api/tg/bot{source['token']}/sendRichMessage"

    # 脚本用表单发送，rich_message 是一段 JSON 文字；JSON 发送时它直接是对象。
    assert inbound.post(url, data={"chat_id": "5", "rich_message": json.dumps(rich)}).status_code == 200
    assert inbound.post(url, json={"chat_id": 5, "rich_message": rich}).status_code == 200
    assert inbound.post(url, json={"chat_id": 5, "rich_message": {"html": ""}}).json()["error_code"] == 400

    rows, total = notices.repository.notices(10)
    assert total == 2
    assert (rows[0]["title"], rows[0]["body"]) == ("异地备份完成", "已同步\n├ 来源服务器 服务器 A\n└ 备份大小 333 MB")


def test_token_looks_like_a_telegram_token(notices) -> None:
    import re

    assert re.fullmatch(r"\d{10}:[\w-]{35}", add_source(notices)["token"])


def test_telegram_errors_use_telegram_format(inbound, notices) -> None:
    token = add_source(notices)["token"]

    assert inbound.get(f"/api/tg/bot{token}/getMe").json()["result"]["is_bot"] is True
    assert inbound.post("/api/tg/bot1:wrong/sendMessage", json={"text": "x"}).json()["error_code"] == 401
    assert inbound.post(f"/api/tg/bot{token}/sendPhoto").json()["error_code"] == 404
    assert inbound.post(f"/api/tg/bot{token}/sendMessage", json={"text": " "}).json()["error_code"] == 400
    assert inbound.post(f"/api/tg/bot{token}/sendMessage", content=b"x" * 70000).status_code == 413


def test_webhook_accepts_json_and_plain_text(inbound, notices) -> None:
    url = f"/api/notify/{add_source(notices)['token']}"

    assert inbound.post(url, json={"title": "日报", "message": "共 91 GB", "alert": True}).status_code == 200
    # 换行没有转义的 JSON 也要能读。
    broken = '{"title":"备份","message":"第一行\n第二行"}'.encode()
    assert inbound.post(url, content=broken, headers={"content-type": "application/json"}).status_code == 200
    assert inbound.post(url, content="磁盘快满了\n剩余 2 GB".encode()).status_code == 200
    assert inbound.post(url, json={}).status_code == 400
    assert inbound.post("/api/notify/wrong", json={"title": "x"}).status_code == 401

    rows, _total = notices.repository.notices(10)
    assert [(row["title"], row["body"], row["alert"]) for row in rows] == [
        ("磁盘快满了", "剩余 2 GB", 0), ("备份", "第一行\n第二行", 0), ("日报", "共 91 GB", 1),
    ]


def test_source_token_cannot_read_anything(inbound, notices) -> None:
    token = add_source(notices)["token"]

    assert inbound.get("/api/notices", headers={"x-admin-password": token}).status_code == 401
    assert inbound.get("/api/hub/overview").status_code == 401
    assert inbound.get(f"/api/notify/{token}/../../notices").status_code in {401, 404, 405}


def test_token_is_not_written_to_logs(inbound, notices, caplog) -> None:
    token = add_source(notices)["token"]

    with caplog.at_level("INFO"):
        inbound.post(f"/api/tg/bot{token}/sendMessage", json={"text": "x"})
        inbound.post(f"/api/notify/{token}", json={"title": "x"})

    app_logs = [record.getMessage() for record in caplog.records if record.name.startswith("app")]
    assert any("/api/tg/bot***/sendMessage" in line for line in app_logs)
    assert any("/api/notify/***" in line for line in app_logs)
    assert not any(token in line for line in app_logs)


# ---------- 提醒方式 ----------


@pytest.mark.parametrize(("level", "pushed", "silent"), [("ring", 1, False), ("silent", 1, True), ("list", 0, None)])
def test_level_decides_how_phone_is_reminded(notices, level, pushed, silent) -> None:
    notices.receive(add_source(notices, level=level, night_mute=1), "登录提醒", "香港 01")

    assert len(notices.push.sent) == pushed
    if pushed:
        payload = notices.push.sent[0]
        assert payload["silent"] is silent and payload["nightMute"] is True
        assert payload["mailId"] is None and payload["noticeId"] == 1
    assert notices.events.events == [{"type": "notice", "data": {"id": 1}}]


def test_long_text_fits_push_limit(notices) -> None:
    notices.receive(add_source(notices), "标" * 300, "文" * 5000)

    assert len(json.dumps(notices.push.sent[0], ensure_ascii=False).encode()) < 3000
    assert notices.repository.notices(1)[0][0]["body"].startswith("标" * 300)


@pytest.mark.parametrize(("errors", "sent"), [
    ([], 1), ([RuntimeError("down")], 1), ([ValueError("未启用")], 0),
])
def test_forward_to_telegram_retries_only_temporary_errors(notices, errors, sent) -> None:
    notices.telegram = RecordingTelegram(*errors)
    notices.TELEGRAM_DELAYS = (0, 0, 0)
    source = add_source(notices, forward_telegram=1)

    notices.receive(source, "登录提醒", "香港 01")
    notices.executor.shutdown(wait=True)

    assert notices.telegram.sent == ["SSH 登录提醒 · 登录提醒\n香港 01"][:sent]


def test_flood_is_limited_per_source(notices) -> None:
    noisy, other = add_source(notices, "失控脚本"), add_source(notices, "正常脚本")
    for index in range(notices.MAX_PER_WINDOW):
        notices.receive(noisy, f"第 {index} 条")

    with pytest.raises(NoticeRateError):
        notices.receive(noisy, "再来一条")
    assert notices.receive(other, "照常收到")["title"] == "照常收到"


# ---------- 管理接口 ----------


def test_sources_and_notices_can_be_managed(test_client, inbound, notices) -> None:
    source = test_client.post("/api/notice-sources", json={"name": " 备份脚本 "}).json()
    assert source["name"] == "备份脚本" and source["level"] == "ring"
    url = f"/api/notice-sources/{source['id']}"

    assert test_client.patch(url, json={"level": "list", "forwardTelegram": True}).json()["forwardTelegram"] is True
    changed = test_client.patch(url, json={"forwardTelegram": False}).json()
    assert (changed["level"], changed["forwardTelegram"]) == ("list", False)
    assert test_client.patch(url, json={"level": "loud"}).status_code == 422

    renewed = test_client.post(f"{url}/token").json()["token"]
    assert renewed != source["token"]
    assert inbound.post(f"/api/notify/{source['token']}", json={"title": "x"}).status_code == 401
    assert inbound.post(f"/api/notify/{renewed}", json={"title": "备份失败"}).status_code == 200
    assert test_client.post(f"{url}/test").json() == {"success": True}

    page = test_client.get("/api/notices").json()
    assert (page["total"], page["unread"]) == (2, 2)
    assert page["items"][0]["remind"] is False
    assert [item["title"] for item in test_client.get("/api/notices?alert=true").json()["items"]] == ["备份失败"]
    assert [item["title"] for item in test_client.get("/api/notices?keyword=失败").json()["items"]] == ["备份失败"]
    assert test_client.get("/api/notices?keyword=%25").json()["total"] == 0
    assert test_client.post("/api/notices/read", json={"id": page["items"][0]["id"]}).json() == {"updated": 1}
    assert test_client.get("/api/notices?unread=true").json()["total"] == 1
    assert test_client.post("/api/notices/read", json={}).json() == {"updated": 1}

    # 删除来源后，已收到的通知仍然保留。
    assert test_client.delete(url).json() == {"success": True}
    assert inbound.post(f"/api/notify/{renewed}", json={"title": "x"}).status_code == 401
    assert test_client.get("/api/notices").json()["total"] == 2
    assert test_client.patch(url, json={"level": "ring"}).status_code == 404


def test_old_notices_are_removed(notices) -> None:
    source = add_source(notices)
    notices.receive(source, "旧的")
    notices.receive(source, "新的")
    with notices.repository.engine.begin() as connection:
        connection.execute(text("UPDATE notices SET created_at = datetime('now', '-31 days') WHERE title = '旧的'"))

    assert notices.repository.delete_expired() == 1
    assert [row["title"] for row in notices.repository.notices(10)[0]] == ["新的"]


def test_secrets_are_encrypted_when_key_is_set(tmp_path, monkeypatch) -> None:
    from app.core.config import get_settings

    engine = create_settings_engine(f"sqlite:///{tmp_path / 'secret.db'}")
    from app.db.settings_repository import SettingsRepository

    SettingsRepository(engine)
    repository = HubRepository(engine)
    service_id = repository.add_service("komari", "Komari", "https://status.example.com", "komari-secret")
    token = repository.source(repository.add_source("脚本"))["token"]
    monkeypatch.setenv("CREDENTIAL_ENCRYPTION_KEY", "unit-test-encryption-key")
    get_settings.cache_clear()
    try:
        assert prepare_stored_credentials(engine) == 2
        assert repository.service(service_id)["secret"] == "komari-secret"
        assert repository.source_by_token(token)["token"] == token
        with engine.connect() as connection:
            assert connection.execute(text("SELECT secret FROM hub_services")).scalar().startswith("enc:")
            assert connection.execute(text("SELECT token FROM notice_sources WHERE kind = 'script'")).scalar().startswith("enc:")
    finally:
        monkeypatch.delenv("CREDENTIAL_ENCRYPTION_KEY")
        get_settings.cache_clear()


# ---------- Komari ----------


NODES = {
    "b": {"uuid": "b", "name": "东京 02", "region": "🇯🇵", "weight": 2, "mem_total": 1024, "disk_total": 2048},
    "a": {"uuid": "a", "name": "香港 01", "region": "🇭🇰", "weight": 1, "cpu_cores": 4, "traffic_limit": 1000, "traffic_limit_type": "sum"},
}
STATUS = {
    "a": {
        "client": "a", "time": "2026-12-27T10:00:00.123456789Z", "cpu": 18.5, "ram": 500, "ram_total": 1000, "disk": 70, "disk_total": 80,
        "net_in": 10, "net_out": 20, "net_total_up": 300, "net_total_down": 312, "online": True, "uptime": 3600,
        "traffic_cycle_end": "2027-01-01T00:00:00Z",
        "ping": {"1": {"latest": 30, "loss": 0}, "2": {"latest": 42, "loss": 1}, "3": {"latest": -1, "loss": 100}},
    },
}


def komari_client(results: dict | None = None, status: int = 200, body: bytes | None = None, error: Exception | None = None, key: str = "key"):
    requests: list[httpx.Request] = []

    def respond(request: httpx.Request) -> httpx.Response:
        requests.append(request)
        if error:
            raise error
        if body is not None or status != 200:
            return httpx.Response(status, content=body or b"", headers={"location": "https://other.example"} if status == 302 else {})
        method = json.loads(request.content)["method"]
        return httpx.Response(200, json={"jsonrpc": "2.0", "id": 1, "result": (results or {})[method]})

    factory = lambda **kwargs: httpx.Client(transport=httpx.MockTransport(respond), headers=kwargs["headers"])  # noqa: E731
    return KomariClient("https://status.example.com", key, factory), requests


def test_nodes_are_merged_and_sorted() -> None:
    client, requests = komari_client({"common:getNodes": NODES, "common:getNodesLatestStatus": STATUS})

    first, second = client.nodes()

    assert requests[0].headers["authorization"] == "Bearer key"
    assert (first["name"], first["region"], first["online"], first["cpu"]) == ("香港 01", "HK", True, 18.5)
    assert (first["ping"], first["loss"], first["trafficUsed"]) == (36, 33.7, 612)
    assert first["lastSeen"] == "2026-12-27T10:00:00Z" and first["trafficResetAt"] == "2027-01-01T00:00:00Z"
    # 从未上报过的节点没有数值，但仍要列出。
    assert (second["name"], second["online"], second["cpu"], second["ramTotal"]) == ("东京 02", False, None, 1024)


def test_region_and_traffic_rules() -> None:
    assert [region_code(value) for value in ("🇺🇸", "de", "", None, "🌐")] == ["US", "DE", None, None, None]
    assert [traffic_used(kind, 5, 8) for kind in ("sum", "max", "min", "up", "down", None)] == [13, 8, 5, 5, 8, 8]


@pytest.mark.parametrize(("options", "message"), [
    ({"status": 401, "key": ""}, "需要填写 API Key"),
    ({"status": 401}, "API Key 不正确"),
    ({"status": 302}, "跳转"),
    ({"status": 502}, "暂时不可用"),
    ({"body": b"<html>"}, "不是 Komari"),
    ({"body": b'{"status":"ok"}'}, "不是 Komari"),
    ({"error": httpx.ConnectError("down")}, "连不上"),
    ({"error": httpx.ReadTimeout("slow")}, "超时"),
    ({"results": {"common:getMe": {"logged_in": False}}}, "API Key 不正确"),
])
def test_connection_problems_are_explained(options, message) -> None:
    client, _requests = komari_client(**options)

    with pytest.raises(KomariError, match=message):
        client.check()


def test_history_is_averaged_and_skips_lost_pings() -> None:
    now = datetime.now(timezone.utc)
    at = lambda minutes: (now - timedelta(minutes=minutes)).isoformat()  # noqa: E731
    client, _requests = komari_client({"common:getRecords": {"records": {"a": [
        {"time": at(10), "cpu": 10, "ram": 1}, {"time": at(10), "cpu": 30, "ram": 3}, {"time": at(2000), "cpu": 99},
    ]}}})
    load = client.history
    original = client._call

    def call(http, method, params=None):
        if params and params.get("type") == "ping":
            return {"records": [{"time": at(10), "value": 40}, {"time": at(10), "value": -1}]}
        return original(http, method, params)

    client._call = call
    result = load("a", 24)

    assert [(point["cpu"], point["ram"]) for point in result["load"]] == [(20, 2)]
    assert [point["value"] for point in result["ping"]] == [40]
    assert result["end"] - result["start"] == 24 * 3600


# ---------- 服务管理和掉线检测 ----------


class FakeKomari:
    """按设定返回节点，记录使用的地址和密钥。"""

    opened: list[tuple[str, str]] = []
    result: object = []

    def __init__(self, base_url: str, secret: str) -> None:
        self.opened.append((base_url, secret))

    def check(self) -> int:
        return len(self.nodes())

    def nodes(self) -> list[dict]:
        if isinstance(self.result, Exception):
            raise self.result
        return [{"id": name, "name": name, "online": online} for name, online in self.result]

    def history(self, node_id: str, hours: int) -> dict:
        return {"id": node_id, "hours": hours}


@pytest.fixture
def hub(notices):
    FakeKomari.opened, FakeKomari.result = [], []
    return HubService(notices.repository, FakeKomari)


@pytest.mark.parametrize(("raw", "expected"), [
    (" status.example.com/ ", "https://status.example.com"), ("http://10.0.0.2:25774", "http://10.0.0.2:25774"),
])
def test_service_url_is_normalized(raw, expected) -> None:
    assert normalize_url(raw) == expected


@pytest.mark.parametrize("raw", ["", "ftp://a.example", "https://", "https://u:p@a.example", "https://a.example/?x=1", "https://a.example:x"])
def test_invalid_service_url_is_rejected(raw) -> None:
    with pytest.raises(ValueError):
        normalize_url(raw)


def test_services_are_managed_without_exposing_secret(test_client, hub, monkeypatch) -> None:
    import app.api.hub as api

    monkeypatch.setattr(api, "hub_service", hub)
    FakeKomari.result = [("香港 01", True)]
    assert test_client.post("/api/hub/services/test", json={"baseUrl": "status.example.com"}).json() == {"nodes": 1}

    created = test_client.post("/api/hub/services", json={"name": "Komari", "baseUrl": "status.example.com", "secret": "s3cret"}).json()
    url = f"/api/hub/services/{created['id']}"
    assert created == {"id": created["id"], "kind": "komari", "name": "Komari", "baseUrl": "https://status.example.com", "hasSecret": True, "enabled": True, "method": "key"}
    overview = test_client.get("/api/hub/overview")
    assert overview.json()["items"][0]["nodes"][0]["name"] == "香港 01"
    assert "s3cret" not in overview.text

    # 不重填密钥时沿用原来的；换地址必须重填，避免把密钥发给别的网站。
    assert test_client.put(url, json={"name": "监控", "baseUrl": "status.example.com"}).json()["hasSecret"] is True
    assert hub.repository.source(service_source_id(created["id"]))["name"] == "监控"
    moved = test_client.put(url, json={"name": "监控", "baseUrl": "other.example.com"})
    assert moved.status_code == 400 and "重新填写" in moved.json()["error"]
    assert ("https://other.example.com", "s3cret") not in FakeKomari.opened

    history = f"{url}/nodes/a/history"
    assert [test_client.get(history + query).json()["hours"] for query in ("", "?hours=1", "?hours=24", "?hours=168")] == [24, 1, 24, 168]
    assert [test_client.get(f"{history}?hours={value}").status_code for value in ("5", "x")] == [422, 422]

    FakeKomari.result = KomariError("连不上 Komari，请检查地址")
    assert test_client.post("/api/hub/services", json={"name": "x", "baseUrl": "bad.example.com"}).status_code == 502
    hub.cache.clear()
    assert test_client.get("/api/hub/overview").json()["items"][0]["error"] == "连不上 Komari，请检查地址"

    assert test_client.delete(url).json() == {"success": True}
    assert test_client.get("/api/hub/services").json()["items"] == []
    assert hub.repository.sources() == []


def make_monitor(hub, notices):
    clock = {"now": 0.0}
    monitor = HubMonitor(hub, notices, clock=lambda: clock["now"])
    hub.repository.add_service("komari", "Komari", "https://status.example.com", "")

    def check(result) -> list[str]:
        """检查一次，返回这次新产生的通知标题。"""

        FakeKomari.result = result
        before = notices.repository.notices(1)[1]
        clock["now"] += 60
        monitor.check_once()
        rows, total = notices.repository.notices(50)
        return [row["title"] for row in rows[:total - before]]

    return check


def test_offline_and_recovery_are_reported_once(hub, notices) -> None:
    check = make_monitor(hub, notices)

    assert check([("东京 02", True)]) == []
    assert check([("东京 02", False)]) == []
    assert check([("东京 02", False)]) == ["东京 02 离线"]
    assert check([("东京 02", False)]) == []
    assert check([("东京 02", True)]) == ["东京 02 恢复在线"]
    rows, _total = notices.repository.notices(2)
    assert (rows[0]["body"], rows[0]["alert"], rows[1]["alert"]) == ("离线了 3 分钟", 0, 1)


def test_short_drop_and_initial_offline_do_not_alert(hub, notices) -> None:
    check = make_monitor(hub, notices)

    assert check([("a", True), ("b", False)]) == []
    assert check([("a", False), ("b", False)]) == []
    assert check([("a", True), ("b", False)]) == []
    assert check([("a", True), ("b", True)]) == ["b 恢复在线"]


def test_many_nodes_are_merged_and_removed_nodes_ignored(hub, notices) -> None:
    check = make_monitor(hub, notices)
    names = ["a", "b", "c", "d", "gone"]
    check([(name, True) for name in names])

    check([(name, False) for name in names[:4]])
    assert check([(name, False) for name in names[:4]]) == ["4 台节点离线"]
    assert check([(name, True) for name in names[:4]]) == ["4 台节点恢复在线"]


def test_unreachable_service_is_reported_and_keeps_node_state(hub, notices) -> None:
    check = make_monitor(hub, notices)
    down = KomariError("Komari 响应超时")
    check([("a", True)])

    assert [check(down), check(down), check(down), check(down)] == [[], [], ["Komari 连不上"], []]
    assert check([("a", True)]) == ["Komari 已恢复连接"]


def test_disabled_service_is_neither_read_nor_reported(test_client, hub, notices, monkeypatch) -> None:
    import app.api.hub as api

    monkeypatch.setattr(api, "hub_service", hub)
    check = make_monitor(hub, notices)
    service_id = hub.repository.services()[0]["id"]
    url = f"/api/hub/services/{service_id}"
    check([("a", True)])

    assert test_client.patch(url, json={"enabled": False}).json()["enabled"] is False
    FakeKomari.opened.clear()
    assert [check([("a", False)]) for _ in range(3)] == [[], [], []]
    item = test_client.get("/api/hub/overview").json()["items"][0]
    assert (item["enabled"], item["nodes"], item["error"]) == (False, [], None)
    assert FakeKomari.opened == []

    # 重新启用后从头记录，停用期间的变化不补发。
    assert test_client.patch(url, json={"enabled": True}).json()["enabled"] is True
    assert check([("a", False)]) == []
    assert check([("a", True)]) == ["a 恢复在线"]
    assert test_client.patch("/api/hub/services/none", json={"enabled": True}).status_code == 404


def test_disabled_source_accepts_but_does_not_keep_notices(inbound, test_client, notices) -> None:
    source = add_source(notices)
    changed = test_client.patch(f"/api/notice-sources/{source['id']}", json={"enabled": False}).json()
    assert changed["enabled"] is False

    sent = inbound.post(f"/api/tg/bot{source['token']}/sendMessage", json={"chat_id": 5, "text": "登录提醒"})
    edited = inbound.post(f"/api/tg/bot{source['token']}/editMessageText", json={"chat_id": 5, "message_id": sent.json()["result"]["message_id"], "text": "改"})
    hook = inbound.post(f"/api/notify/{source['token']}", json={"title": "备份完成"})
    assert [reply.status_code for reply in (sent, edited, hook)] == [200, 200, 200]
    assert notices.repository.notices(10)[1] == 0 and notices.push.sent == []

    test_client.patch(f"/api/notice-sources/{source['id']}", json={"enabled": True})
    inbound.post(f"/api/notify/{source['token']}", json={"title": "备份完成"})
    assert notices.repository.notices(10)[1] == 1 and notices.push.sent[0]["kind"] == "script"


def test_duration_text() -> None:
    assert [duration_text(value) for value in (10, 720, 3600, 5400, 3 * 86400)] == ["1 分钟", "12 分钟", "1 小时", "1 小时 30 分钟", "3 天"]


def test_disconnected_claw_account_is_reported(notices) -> None:
    notices.receive_mail_trouble("Claw 连接已断开", "me 收不到新邮件，请重新登录")

    row = notices.repository.notices(1)[0][0]
    assert (row["source_name"], row["source_kind"], row["alert"]) == ("邮件服务", "mail", 1)
