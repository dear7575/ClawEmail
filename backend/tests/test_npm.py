import json

import pytest
from sqlalchemy import text

import app.services.hub as hub_module
from app.db.hub_repository import HubRepository
from app.db.settings_repository import create_settings_engine
from app.services.hub import HubMonitor, HubService
from app.services.notices import NoticeService
from app.services.npm import RENEW_SECONDS, covers
from app.services.outside import Jobs, ServiceError, clean
from tests.fake_npm import FakeNpm


URL = "https://npm.example.net"
ACCOUNT = {"account": "me@example.com", "password": "correct-horse"}


class Quiet:
    def broadcast(self, _payload: dict, _label: str) -> None:
        pass

    def publish(self, *_args) -> None:
        pass

    def send_message(self, _text: str) -> None:
        pass


@pytest.fixture
def npm():
    return FakeNpm()


@pytest.fixture
def hub(tmp_path, monkeypatch, npm):
    monkeypatch.setattr(hub_module, "encryption_enabled", lambda: True)
    return HubService(HubRepository(create_settings_engine(f"sqlite:///{(tmp_path / 'hub.db').as_posix()}")), kinds={"npm": npm.client})


@pytest.fixture
def api(test_client, hub, monkeypatch):
    import app.api.hub as module

    monkeypatch.setattr(module, "hub_service", hub)
    return test_client


def sign_in(api, **values):
    return api.post("/api/hub/services/login", json={"kind": "npm", "name": "NPM", "baseUrl": URL, **ACCOUNT, **values})


@pytest.fixture
def service(api):
    created = sign_in(api).json()["service"]
    return f"/api/hub/services/{created['id']}"


def stored(hub) -> dict:
    return json.loads(hub.repository.services()[0]["secret"])


# ---------- 登录 ----------


def test_password_login_keeps_only_a_long_token(api, hub, npm) -> None:
    created = sign_in(api)

    assert created.json()["service"] == {
        "id": created.json()["service"]["id"], "kind": "npm", "name": "NPM", "baseUrl": URL,
        "hasSecret": True, "enabled": True, "account": "me@example.com", "method": "account",
    }
    # 登录得到一天的 Token，再换成 30 天的；密码没有存下来。
    assert stored(hub)["token"] == "npm-token-2"
    assert "correct-horse" not in hub.repository.services()[0]["secret"]
    assert "npm-token" not in api.get("/api/hub/overview").text


def test_login_problems_are_explained(api, npm) -> None:
    wrong = sign_in(api, password="nope")
    assert (wrong.status_code, wrong.json()["error"]) == (502, "账号或密码不正确")
    assert sign_in(api, account="").json()["error"] == "请填写账号和密码"
    assert sign_in(api, token="made-up").json()["error"] == "Token 不正确或已过期"
    npm.down = True
    assert "连不上" in sign_in(api).json()["error"]


def test_long_token_can_be_used_instead_of_password(api, hub, npm) -> None:
    npm.valid.add("pasted")
    created = sign_in(api, account="", password="", token=" pasted ").json()["service"]
    assert (created["method"], created["account"]) == ("token", "me@example.com")
    assert stored(hub)["token"] == "npm-token-1"


def test_two_factor_code_finishes_login(api, hub, npm) -> None:
    npm.two_factor = True
    first = sign_in(api).json()
    assert first.keys() == {"ticket", "seconds", "recovery"} and hub.repository.services() == []
    url = f"/api/hub/services/login/{first['ticket']}"

    wrong = api.post(url, json={"code": "000000"})
    assert (wrong.status_code, wrong.json()["error"]) == (502, "验证码不正确")
    assert api.post(url, json={"code": "123456"}).json()["service"]["account"] == "me@example.com"
    # 用过就作废。
    assert api.post(url, json={"code": "123456"}).status_code == 404


def test_two_factor_ticket_expires_and_limits_tries(npm, hub) -> None:
    now = {"value": 0.0}
    hub.clock, npm.two_factor = lambda: now["value"], True
    ticket = hub.login(None, "npm", "NPM", URL, ACCOUNT)["ticket"]
    for _ in range(5):
        with pytest.raises(ServiceError):
            hub.enter_code(ticket, "000000")
    with pytest.raises(LookupError):
        hub.enter_code(ticket, "123456")
    ticket = hub.login(None, "npm", "NPM", URL, ACCOUNT)["ticket"]
    now["value"] = 301
    with pytest.raises(LookupError):
        hub.enter_code(ticket, "123456")


def test_accounts_need_encryption(api, hub, monkeypatch) -> None:
    monkeypatch.setattr(hub_module, "encryption_enabled", lambda: False)
    refused = sign_in(api)
    assert refused.status_code == 400 and "CREDENTIAL_ENCRYPTION_KEY" in refused.json()["error"]
    assert hub.repository.services() == []


def test_token_is_renewed_daily_and_expiry_asks_for_login(api, hub, npm, service) -> None:
    row = hub.repository.services()[0]
    old = stored(hub)
    hub.repository.update_secret(row["id"], json.dumps({**old, "at": old["at"] - RENEW_SECONDS - 1}))
    assert hub.status(hub.repository.services()[0], fresh=True)["state"] == "ok"
    assert stored(hub)["token"] == "npm-token-3"

    npm.valid.clear()
    expired = api.get(f"{service}/api/nginx/proxy-hosts")
    # 不能返回 401，App 会以为自己的密码不正确。
    assert expired.status_code == 409 and "重新登录" in expired.json()["error"]
    hub.statuses.clear()
    assert api.get("/api/hub/overview").json()["items"][0]["state"] == "login"
    # 重新登录后仍是原来的服务。
    again = sign_in(api, id=row["id"]).json()["service"]
    assert again["id"] == row["id"] and len(hub.repository.services()) == 1
    assert api.get("/api/hub/overview").json()["items"][0]["state"] == "ok"


def test_changing_own_password_signs_in_again(api, hub, npm, service) -> None:
    body = {"type": "password", "current": "correct-horse", "secret": "new-password-1"}
    assert api.put(f"{service}/api/users/7/auth", json=body).json() == {"data": True}
    assert api.get(f"{service}/api/nginx/proxy-hosts").status_code == 200
    assert "new-password-1" not in hub.repository.services()[0]["secret"]
    assert "new-password-1" not in api.get(f"{service}/actions").text


def test_rename_keeps_login_but_new_address_needs_login(api, service) -> None:
    assert api.put(service, json={"name": "代理", "baseUrl": URL}).json()["name"] == "代理"
    moved = api.put(service, json={"name": "代理", "baseUrl": "https://other.example.net"})
    assert moved.status_code == 400 and "重新登录" in moved.json()["error"]


# ---------- 操作 ----------


@pytest.mark.parametrize(("method", "path"), [
    ("GET", "nginx/certificates/1/download"), ("POST", "users/7/login"), ("GET", "tokens"), ("GET", "nginx/proxy-hosts/abc"),
    ("GET", "nginx/../tokens"), ("GET", "nginx/proxy-hosts/"), ("PATCH", "nginx/proxy-hosts/1"), ("DELETE", "nginx/proxy-hosts"),
    ("GET", "nginx/%2e%2e/tokens"), ("GET", "nginx/proxy-hosts/1%2F..%2F..%2Ftokens"),
])
def test_only_listed_operations_are_forwarded(api, npm, service, method, path) -> None:
    before = len(npm.requests)
    assert api.request(method, f"{service}/api/{path}").status_code in {404, 405}
    assert len(npm.requests) == before


def test_operations_are_forwarded_and_recorded(api, npm, service) -> None:
    assert [site["id"] for site in api.get(f"{service}/api/nginx/proxy-hosts?expand=certificate&x=1").json()["data"]] == [1, 2, 3]
    created = api.post(f"{service}/api/nginx/proxy-hosts", json={"domain_names": ["new.example.com"], "advanced_config": "SECRET-LINE"})
    assert created.json()["data"]["id"] == 99
    assert api.post(f"{service}/api/nginx/proxy-hosts/2/disable").json() == {"data": True}
    assert api.delete(f"{service}/api/nginx/streams/1").json() == {"data": True}
    assert api.delete(f"{service}/api/nginx/streams/1").json()["error"] == "没有找到，可能已被删除"

    log = api.get(f"{service}/actions")
    assert [(row["action"], row["target"], bool(row["error"])) for row in log.json()["items"]] == [
        ("删除端口转发", "", True), ("删除端口转发", "端口 2222", False), ("停用代理站点", "blog.example.com", False), ("新增代理站点", "new.example.com", False),
    ]
    assert "SECRET-LINE" not in log.text


def test_secrets_in_responses_are_removed(api, npm, service) -> None:
    text_ = api.get(f"{service}/api/nginx/certificates").text
    assert not any(secret in text_ for secret in ("dns-secret", "PEM-TEXT", "KEY-TEXT"))
    assert clean({"certificate": {"id": 1, "token": "x"}, "password": "p"}) == {"certificate": {"id": 1}}


def test_certificate_files_are_uploaded_as_a_form(api, npm, service) -> None:
    body = {"certificate": "PUBLIC", "certificate_key": "PRIVATE"}
    assert api.post(f"{service}/api/nginx/certificates/2/upload", json=body).json() == {"data": True}
    sent = npm.bodies[-1]
    assert b'name="certificate"' in sent and b"PRIVATE" in sent and b"intermediate" not in sent


@pytest.mark.parametrize(("minor", "extra"), [
    (12, {"letsencrypt_email": "me@example.com", "letsencrypt_agree": True}), (13, {}), (14, {"key_type": "ecdsa"}),
])
def test_certificate_request_fits_each_version(api, npm, service, minor, extra) -> None:
    npm.minor = minor
    body = {"provider": "letsencrypt", "domain_names": ["c.example.com"], "meta": {"dns_challenge": False, "key_type": "ecdsa"}}
    assert api.post(f"{service}/api/nginx/certificates", json=body).status_code == 200
    assert json.loads(npm.bodies[-1])["meta"] == {"dns_challenge": False, **extra}


@pytest.mark.parametrize(("method", "path", "body", "allowed"), [
    ("POST", "nginx/proxy-hosts/1/disable", None, False),
    ("DELETE", "nginx/proxy-hosts/1", None, False),
    ("DELETE", "nginx/certificates/1", None, False),
    ("PUT", "nginx/proxy-hosts/1", {"domain_names": ["else.example.com"]}, False),
    ("PUT", "nginx/proxy-hosts/1", {"forward_port": 1}, False),
    ("PUT", "nginx/proxy-hosts/1", {"certificate_id": 0}, False),
    ("PUT", "nginx/proxy-hosts/1", {"enabled": False}, False),
    ("PUT", "nginx/proxy-hosts/1", {"domain_names": ["app.example.com", "b.example.com"], "forward_port": 3000, "block_exploits": True}, True),
    ("DELETE", "nginx/proxy-hosts/2", None, True),
])
def test_site_used_by_the_app_is_protected(api, npm, service, method, path, body, allowed) -> None:
    before = json.dumps(npm.data)
    answer = api.request(method, f"{service}/api/{path}", json=body, headers={"x-forwarded-host": "app.example.com:443"})
    assert answer.status_code == (200 if allowed else 400), answer.text
    assert (json.dumps(npm.data) == before) is not allowed


def test_wildcard_domains_are_recognized() -> None:
    assert covers(["*.example.com"], "app.example.com") and covers(["APP.example.com"], "app.example.com")
    assert not covers(["*.example.com"], "example.com") and not covers(["example.com"], "app.example.com")


def test_slow_operations_return_a_job(api, hub, service, monkeypatch) -> None:
    monkeypatch.setattr(Jobs, "WAIT_SECONDS", 0)
    pending = api.post(f"{service}/api/nginx/certificates", json={"provider": "letsencrypt", "domain_names": ["c.example.com"]}).json()
    assert pending.keys() == {"job"}
    monkeypatch.setattr(Jobs, "WAIT_SECONDS", 5)
    assert api.get(f"/api/hub/jobs/{pending['job']}").json()["data"]["id"] == 99
    assert api.get("/api/hub/jobs/unknown").status_code == 404


# ---------- 概况和提醒 ----------


def test_overview_counts_sites_and_lists_problems(api, hub, npm, service) -> None:
    npm.data["proxy-hosts"][1]["meta"] = {"nginx_online": False, "nginx_err": "invalid port"}
    npm.expire_certificate(5.5)
    item = api.get("/api/hub/overview?fresh=true").json()["items"][0]
    assert (item["state"], item["summary"], item["nodes"]) == ("ok", "2 个站点运行中 · 1 个已停用", [])
    assert item["counts"] == {"total": 4, "running": 2, "stopped": 1, "failed": 1, "certificates": 2}
    # 没有站点使用的证书不提醒。
    assert [(entry["title"], entry["target"]) for entry in item["issues"]] == [
        ("blog.example.com 配置出错", "proxy-hosts/2"), ("*.example.com 的证书还有 5 天到期", "certificates/1"),
    ]


def test_problems_are_reported_once_even_after_restart(hub, npm) -> None:
    hub.login(None, "npm", "NPM", URL, ACCOUNT)
    notices = NoticeService(hub.repository, Quiet(), Quiet(), Quiet())
    now = {"value": 0.0}
    monitor = HubMonitor(hub, notices, clock=lambda: now["value"])

    def check(seconds: int = 300) -> list[str]:
        before = notices.repository.notices(1)[1]
        now["value"] += seconds
        monitor.check_once()
        rows, total = notices.repository.notices(50)
        return [row["title"] for row in rows[:total - before]]

    assert check() == []
    npm.expire_certificate(10.5)
    assert check(60) == [], "没到检查时间"
    assert check() == ["*.example.com 的证书还有 10 天到期"]
    monitor = HubMonitor(hub, notices, clock=lambda: now["value"])
    assert check() == []
    npm.expire_certificate(2.5)
    assert check() == ["*.example.com 的证书还有 2 天到期"]
    npm.expire_certificate(80)
    assert check() == []

    tokens = set(npm.valid)
    npm.valid.clear()
    assert [check(), check()] == [["NPM 需要重新登录"], []]
    npm.valid = tokens
    assert check() == []

    npm.down = True
    assert [check(), check(60), check(60), check(60)] == [[], [], ["NPM 连不上"], []]
    npm.down = False
    assert check(60) == ["NPM 已恢复连接"]


def test_deleted_service_forgets_alerts(hub) -> None:
    created = hub.login(None, "npm", "NPM", URL, ACCOUNT)["service"]
    assert hub.repository.add_alert(created["id"], "login") and not hub.repository.add_alert(created["id"], "login")
    hub.delete(created["id"])
    with hub.repository.engine.connect() as connection:
        assert connection.execute(text("SELECT COUNT(*) FROM hub_alerts")).scalar() == 0
