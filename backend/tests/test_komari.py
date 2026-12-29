import json
import time

import pytest

import app.services.hub as hub_module
from app.db.hub_repository import HubRepository
from app.db.settings_repository import create_settings_engine
from app.services.hub import HubMonitor, HubService
from app.services.komari import KomariClient
from app.services.komari_admin import KomariAdmin
from app.services.notices import NoticeService
from tests.fake_komari import ACCOUNT, CODE, GB, PASSWORD, FakeKomari
from tests.test_npm import Quiet


HOST = "https://status.example.net"


@pytest.fixture
def komari():
    KomariAdmin.sessions.clear()
    KomariAdmin.locks.clear()
    return FakeKomari()


@pytest.fixture
def hub(tmp_path, monkeypatch, komari):
    monkeypatch.setattr(hub_module, "encryption_enabled", lambda: True)
    repository = HubRepository(create_settings_engine(f"sqlite:///{(tmp_path / 'hub.db').as_posix()}"))
    hub = HubService(repository, client=lambda url, key: KomariClient(url, key, komari.http), kinds={"komari": komari.client})
    # 测试里不让后台线程和断言同时进行。
    monkeypatch.setattr(hub, "_leave_later", lambda service: hub._leave(hub.outside(service)))
    return hub


@pytest.fixture
def api(test_client, hub, monkeypatch):
    import app.api.hub as module

    monkeypatch.setattr(module, "hub_service", hub)
    return test_client


def sign_in(api, **values):
    body = {"kind": "komari", "name": "Komari", "baseUrl": HOST, "account": ACCOUNT, "password": PASSWORD, **values}
    return api.post("/api/hub/services/login", json=body)


@pytest.fixture
def service(api):
    return f"/api/hub/services/{sign_in(api).json()['service']['id']}"


def stored(hub) -> dict:
    return json.loads(hub.repository.services()[0]["secret"])


def store(hub, **values) -> None:
    hub.repository.update_secret(hub.repository.services()[0]["id"], json.dumps({**stored(hub), **values}))


def overview(api) -> dict:
    return api.get("/api/hub/overview?fresh=true").json()["items"][0]


# ---------- 登录 ----------


def test_login_keeps_secrets_on_the_server(api, hub) -> None:
    reply = sign_in(api)
    found = reply.json()["service"]
    assert found == {"id": found["id"], "kind": "komari", "name": "Komari", "baseUrl": HOST, "hasSecret": True, "enabled": True, "account": ACCOUNT, "method": "account"}
    secret = stored(hub)
    assert secret["password"] == PASSWORD
    shown = reply.text + api.get("/api/hub/overview").text
    assert PASSWORD not in shown and secret["session"] not in shown and "agent-token" not in shown
    # 登录后能看到对访客隐藏的节点。
    assert [node["name"] for node in overview(api)["nodes"]] == ["东京", "香港"]


def test_wrong_password_is_explained(api) -> None:
    assert sign_in(api, password="nope").json()["error"] == "用户名或密码不正确"
    assert "用户名和密码" in sign_in(api, password="").json()["error"]


@pytest.mark.parametrize("code", [CODE, "recovery-1"])
def test_two_step_login(api, komari, code: str) -> None:
    komari.mfa = True
    waiting = sign_in(api).json()
    assert waiting["recovery"] is True
    url = f"/api/hub/services/login/{waiting['ticket']}"
    assert api.post(url, json={"code": "000000"}).json()["error"] == "验证码不正确"
    assert api.post(url, json={"code": code}).json()["service"]["account"] == ACCOUNT


@pytest.mark.parametrize("lost", ["expiring", "revoked"])
def test_session_is_renewed_automatically(api, hub, komari, service, lost: str) -> None:
    if lost == "expiring":
        store(hub, until=int(time.time()) + 60)
        KomariAdmin.sessions.clear()
    else:
        komari.sessions.clear()
    assert len(overview(api)["nodes"]) == 2 and komari.logins == 2
    komari.sessions.clear()
    assert len(api.get(f"{service}/api/nodes").json()["data"]) == 2 and komari.logins == 3


def test_lost_login_falls_back_to_guest(api, hub, komari, service) -> None:
    komari.sessions.clear()
    komari.mfa = True
    found = overview(api)
    assert found["state"] == "login" and "验证码" in found["error"]
    assert [node["name"] for node in found["nodes"]] == ["香港"]
    tries = len([path for _, path, _ in komari.requests if path == "/api/login"])
    assert api.get(f"{service}/api/nodes").status_code == 409
    assert api.get(f"{service}/nodes/hk/history?hours=1").status_code == 200
    # 需要用户处理时不反复尝试登录。
    assert len([path for _, path, _ in komari.requests if path == "/api/login"]) == tries
    # 重新登录只补验证码，不用再填密码。
    waiting = sign_in(api, id=service.rsplit("/", 1)[1], account="", password="").json()
    api.post(f"/api/hub/services/login/{waiting['ticket']}", json={"code": CODE})
    assert overview(api)["state"] == "ok"


def test_read_only_can_be_upgraded_and_changed_back(api, hub, komari) -> None:
    found = api.post("/api/hub/services", json={"name": "Komari", "baseUrl": HOST, "secret": ""}).json()
    assert found["method"] == "guest" and overview(api)["state"] == "ok"
    url = f"/api/hub/services/{found['id']}"
    assert "登录后才能管理" in api.get(f"{url}/api/nodes").json()["error"]
    assert sign_in(api, id=found["id"]).json()["service"]["id"] == found["id"]
    assert len(api.get(f"{url}/api/nodes").json()["data"]) == 2
    # 只改名称时保留登录。
    assert api.put(url, json={"name": "监控", "baseUrl": HOST}).json()["method"] == "account"
    assert "重新登录" in api.put(url, json={"name": "监控", "baseUrl": "https://other.example.net"}).json()["error"]
    assert api.put(url, json={"name": "监控", "baseUrl": HOST, "secret": ""}).json()["method"] == "guest"
    assert komari.sessions == [] and len(overview(api)["nodes"]) == 1


def test_removing_the_service_signs_out(api, komari, service) -> None:
    api.delete(service)
    assert komari.sessions == []


# ---------- 管理 ----------


def test_nodes_can_be_managed(api, komari, service) -> None:
    rows = api.get(f"{service}/api/nodes")
    assert "token" not in rows.text and rows.json()["data"][1]["remark"] == "跑备份"
    assert api.post(f"{service}/api/nodes", json={"name": " 新加坡 "}).json()["data"] == {"uuid": "new"}
    api.patch(f"{service}/api/nodes/new", json={"group": "亚洲", "hidden": True, "token": "changed", "uuid": "hk"})
    assert komari.nodes["new"]["group"] == "亚洲" and komari.nodes["new"]["token"] == "agent-token-new"
    api.put(f"{service}/api/nodes/order", json={"ids": ["new", "hk", "jp"]})
    assert [row["uuid"] for row in api.get(f"{service}/api/nodes").json()["data"]] == ["new", "hk", "jp"]
    api.delete(f"{service}/api/nodes/new")
    assert "new" not in komari.nodes
    actions = [(row["action"], row["target"]) for row in api.get(f"{service}/actions").json()["items"]]
    assert actions == [("删除节点", "新加坡"), ("调整节点顺序", ""), ("修改节点", "新加坡"), ("新增节点", "新加坡")]


def test_install_command_uses_the_official_format(api, komari, service) -> None:
    found = api.get(f"{service}/api/nodes/hk/install").json()["data"]
    script = "https://raw.githubusercontent.com/komari-monitor/komari-agent/refs/heads/main/install"
    assert found["linux"] == f"wget -qO- {script}.sh | sudo bash -s -- -e {HOST} -t agent-token-hk{{options}}"
    assert found["windows"].endswith(f"& '.\\install.ps1' '-e' '{HOST}' '-t' 'agent-token-hk'{{options}}\"")
    komari.settings["script_domain"] = "agent.example.net/"
    assert " -e http://agent.example.net -t " in api.get(f"{service}/api/nodes/hk/install").json()["data"]["macos"]
    # 设置里的内容会成为命令的一部分，不能带别的命令。
    komari.settings["script_domain"] = "x.example.net;reboot"
    assert "格式不正确" in api.get(f"{service}/api/nodes/hk/install").json()["error"]
    assert api.get(f"{service}/actions").json()["items"][0]["action"] == "查看接入命令"


def test_traffic_can_be_set_and_calibrated(api, komari, service) -> None:
    url = f"{service}/api/nodes/hk/traffic"
    assert api.get(url).json()["data"]["timezone"] == ""
    assert "先改成每月" in api.post(f"{url}/calibrate", json={"target_up": 1, "target_down": 2}).json()["error"]
    found = api.put(url, json={"mode": "monthly", "reset_day": 5, "traffic_limit": 500 * GB}).json()["data"]
    assert (found["mode"], found["reset_day"], found["traffic_limit"], found["traffic_limit_type"]) == ("monthly", 5, 500 * GB, "max")
    api.put(url, json={"mode": "fixed_days", "interval_days": 30})
    assert len(komari.traffic["anchor_date"]) == 10
    assert api.post(f"{url}/calibrate", json={"target_up": 1, "target_down": 2}).json()["data"]["effective_down"] == 2
    assert api.post(f"{url}/reset").json()["data"]["effective_down"] == 0


def test_ping_tasks_can_be_managed(api, komari, service) -> None:
    url = f"{service}/api/tasks"
    assert api.get(url).json()["data"] == [
        {"id": 3, "name": "电信", "type": "tcp", "target": "192.0.2.9:443", "interval": 60, "clients": ["hk"], "default_on": True, "avg": 42, "loss": 0.4},
    ]
    task = {"name": "联通", "type": "icmp", "target": "192.0.2.10", "interval": 30, "clients": ["hk", "jp"], "default_on": False}
    assert api.post(url, json=task).status_code == 200
    assert "间隔" in api.post(url, json={**task, "interval": 0}).json()["error"]
    api.put(f"{url}/4", json={**task, "name": "移动"})
    api.put(f"{url}/order", json={"ids": [4, 3]})
    assert [(row["name"], row["avg"]) for row in api.get(url).json()["data"]] == [("移动", None), ("电信", 42)]
    api.delete(f"{url}/3")
    assert [row["id"] for row in komari.tasks] == [4]
    last = api.get(f"{service}/actions").json()["items"][0]
    assert (last["action"], last["target"]) == ("删除监测", "电信") and not last["error"]


def test_settings_only_pass_listed_fields(api, komari, service) -> None:
    reply = api.get(f"{service}/api/settings")
    assert reply.json()["data"]["sitename"] == "我的监控" and "secret" not in reply.text and "custom_head" not in reply.text
    api.patch(f"{service}/api/settings", json={"private_site": True, "api_key": "changed"})
    assert komari.settings["private_site"] is True and komari.settings["api_key"] == "very-secret-key"
    assert api.patch(f"{service}/api/settings", json={"disable_password_login": True}).status_code == 400


def test_webhook_secrets_stay_on_the_server(api, komari, service) -> None:
    reply = api.get(f"{service}/api/notifications")
    assert "hidden-part" not in reply.text and "hook-pass" not in reply.text
    found = reply.json()["data"]
    assert found["webhook"]["filled"] == ["url", "body", "password"] and found["channels"] == ["javascript", "webhook"]
    assert found["offline"] == [{"client": "hk", "enable": True, "grace_period": 300}]
    api.put(f"{service}/api/notifications/webhook", json={"method": "GET", "url": None})
    assert komari.webhook["method"] == "GET" and komari.webhook["url"].endswith("hidden-part") and komari.webhook["password"] == "hook-pass"
    api.put(f"{service}/api/notifications/offline/jp", json={"enable": True, "grace_period": 60})
    assert komari.offline == [{"client": "jp", "enable": True, "grace_period": 60}]
    assert api.post(f"{service}/api/notifications/test").json() == {"data": None}


def test_sessions_logs_and_database(api, komari, service) -> None:
    komari.sessions.insert(0, "browser")
    rows = api.get(f"{service}/api/sessions").json()["data"]
    assert [(row["id"], row["current"]) for row in rows] == [("public-1", True), ("public-0", False)]
    api.delete(f"{service}/api/sessions/public-0")
    assert ("POST", "/api/admin/session/remove", {"session": "public-0"}) in komari.requests
    # 全部退出后自己马上重新登录。
    assert api.delete(f"{service}/api/sessions").status_code == 200 and overview(api)["state"] == "ok"
    komari.old = True
    assert "版本太旧" in api.get(f"{service}/api/sessions").json()["error"]
    logs = api.get(f"{service}/api/logs?page=1&q=set").json()["data"]
    assert logs["items"][0]["text"] == "Update settings: count=1"
    assert api.get(f"{service}/api/database").json()["data"]["size"] == 300
    assert "SQLite" in api.post(f"{service}/api/database/vacuum").json()["error"]
    assert api.delete(f"{service}/api/records").status_code == 200


def test_signing_out_everywhere_with_two_step(api, komari, service) -> None:
    komari.mfa = True
    assert api.delete(f"{service}/api/sessions").status_code == 200
    assert overview(api)["state"] == "login"


@pytest.mark.parametrize(("method", "path"), [("GET", "exec"), ("POST", "client/hk/terminal"), ("GET", "nodes/hk/token"), ("GET", "api-keys")])
def test_other_requests_are_rejected(api, komari, service, method: str, path: str) -> None:
    before = len(komari.requests)
    assert api.request(method, f"{service}/api/{path}").status_code == 404
    assert len(komari.requests) == before


# ---------- 提醒 ----------


def test_monitor_reports_lost_login_once(hub, api, komari, service) -> None:
    monitor = HubMonitor(hub, NoticeService(hub.repository, Quiet(), Quiet(), Quiet()))
    monitor.check_once()
    komari.sessions.clear()
    komari.mfa = True
    monitor.check_once()
    monitor.check_once()
    komari.online.discard("hk")
    monitor.check_once()
    monitor.check_once()
    titles = [row["title"] for row in hub.repository.notices(20)[0]]
    assert titles == ["香港 离线", "Komari 需要重新登录"]
