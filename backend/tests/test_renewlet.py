import json
import time
from datetime import date

import pytest

import app.services.hub as hub_module
from app.db.hub_repository import HubRepository
from app.db.settings_repository import create_settings_engine
from app.services.hub import HubMonitor, HubService
from app.services.notices import NoticeService
from app.services.renewlet import RenewletClient
from app.services.renewlet_lists import BUILT_IN_PAYMENTS, complete
from app.services.renewlet_math import monthly, own_share, pay_dates, renew_date, statistics, status_of
from tests.fake_renewlet import CODE, EMAIL, PASSWORD, FakeRenewlet, day, item
from tests.test_npm import Quiet


HOST = "https://renew.example.net"


@pytest.fixture
def renewlet():
    for shared in (RenewletClient.sessions, RenewletClient.locks, RenewletClient.views, RenewletClient.rates):
        shared.clear()
    return FakeRenewlet()


@pytest.fixture
def hub(tmp_path, monkeypatch, renewlet):
    monkeypatch.setattr(hub_module, "encryption_enabled", lambda: True)
    return HubService(HubRepository(create_settings_engine(f"sqlite:///{(tmp_path / 'hub.db').as_posix()}")), kinds={"renewlet": renewlet.client})


@pytest.fixture
def api(test_client, hub, monkeypatch):
    import app.api.hub as module

    monkeypatch.setattr(module, "hub_service", hub)
    return test_client


def sign_in(api, **values):
    body = {"kind": "renewlet", "name": "Renewlet", "baseUrl": HOST, "account": EMAIL, "password": PASSWORD, **values}
    return api.post("/api/hub/services/login", json=body)


@pytest.fixture
def service(api):
    return f"/api/hub/services/{sign_in(api).json()['service']['id']}"


def stored(hub) -> dict:
    return json.loads(hub.repository.services()[0]["secret"])


def store(hub, **values) -> None:
    hub.repository.update_secret(hub.repository.services()[0]["id"], json.dumps({**stored(hub), **values}))


def home(api, service: str) -> dict:
    return api.get(f"{service}/api/home").json()["data"]


# ---------- 登录 ----------


def test_login_keeps_secrets_on_the_server(api, hub, renewlet) -> None:
    reply = sign_in(api)
    assert reply.json()["service"] == {
        "id": reply.json()["service"]["id"], "kind": "renewlet", "name": "Renewlet", "baseUrl": HOST, "hasSecret": True, "enabled": True,
        "account": EMAIL, "method": "account", "shareUrl": HOST,
    }
    secret = stored(hub)
    assert secret["password"] == PASSWORD and secret["token"].startswith("rlt_")
    shown = reply.text + api.get("/api/hub/overview?fresh=true").text
    assert not any(secret[key] in shown for key in ("password", "session", "csrf", "token"))
    # 再登录一次继续用原来的只读 Token，不会越建越多。
    sign_in(api, id=reply.json()["service"]["id"])
    assert len(renewlet.tokens) == 1


def test_wrong_password_and_robot_check_are_explained(api, renewlet) -> None:
    assert sign_in(api, password="nope").json()["error"] == "邮箱或密码错误"
    assert "填写邮箱和密码" in sign_in(api, password="").json()["error"]
    renewlet.turnstile = True
    assert "改用只读 Token" in sign_in(api).json()["error"]


@pytest.mark.parametrize("code", [CODE, "recovery-1"])
def test_two_step_login(api, renewlet, code: str) -> None:
    renewlet.mfa = True
    waiting = sign_in(api).json()
    assert waiting["recovery"] is True
    url = f"/api/hub/services/login/{waiting['ticket']}"
    assert api.post(url, json={"code": "000000"}).json()["error"] == "验证码不正确"
    assert api.post(url, json={"code": code}).json()["service"]["account"] == EMAIL


def test_expiring_session_is_renewed_once(api, hub, renewlet, service) -> None:
    store(hub, until=int(time.time()) + 60)
    RenewletClient.sessions.clear()
    assert len(home(api, service)["subscriptions"]) == 4
    assert renewlet.logins == 2 and stored(hub)["until"] > time.time() + 86400


def test_revoked_session_logs_in_again(api, renewlet, service) -> None:
    renewlet.sessions.clear()
    assert home(api, service)["readonly"] == ""
    assert renewlet.logins == 2


def test_expired_login_with_code_falls_back_to_reading(api, hub, renewlet, service) -> None:
    home(api, service)
    renewlet.sessions.clear()
    renewlet.mfa = True
    shown = home(api, service)
    assert (shown["readonly"], shown["note"]) == ("login", "登录已到期，需要输入验证码")
    # 设置和分类沿用上次读到的，项目来自只读接口。
    assert shown["currency"] == "CNY" and len(shown["subscriptions"]) == 4
    assert api.delete(f"{service}/api/subscriptions/vps").status_code == 409
    assert api.get(f"{service}/api/subscriptions/vps").json()["data"]["name"] == "香港 VPS"
    # 不反复尝试登录。
    assert renewlet.logins == 2
    # 补验证码时不用再填密码。
    waiting = sign_in(api, id=service.rsplit("/", 1)[1], password="").json()
    api.post(f"/api/hub/services/login/{waiting['ticket']}", json={"code": CODE})
    assert home(api, service)["readonly"] == ""


def test_changed_password_needs_login(api, renewlet, service) -> None:
    renewlet.sessions.clear()
    renewlet.password = "new-password"
    item_status = api.get("/api/hub/overview?fresh=true").json()["items"][0]
    assert item_status["state"] == "login" and "密码不正确" in item_status["error"]
    assert item_status["issues"][0]["title"] == "香港 VPS 明天到期"


def test_password_is_not_sent_to_another_address(api, service) -> None:
    reply = sign_in(api, id=service.rsplit("/", 1)[1], baseUrl="https://other.example.net", password="")
    assert "填写邮箱和密码" in reply.json()["error"]


def test_read_only_token(api, renewlet) -> None:
    renewlet.tokens["mine"] = {"plain": "rlt_" + "a" * 43, "shown": {"id": "mine"}}
    assert "rlt_ 开头" in sign_in(api, token="abc").json()["error"]
    assert "Token 不正确" in sign_in(api, token="rlt_wrong").json()["error"]
    created = sign_in(api, token="rlt_" + "a" * 43).json()["service"]
    assert (created["method"], created["account"]) == ("token", "")
    url = f"/api/hub/services/{created['id']}"
    shown = home(api, url)
    assert shown["readonly"] == "token" and len(shown["subscriptions"]) == 4
    assert api.post(f"{url}/api/subscriptions", json={"name": "x"}).status_code == 409
    assert api.get("/api/hub/overview?fresh=true").json()["items"][0]["state"] == "ok"


def test_changed_interface_becomes_read_only(api, renewlet, service) -> None:
    renewlet.broken = {"subscriptions/export", "settings"}
    shown = home(api, service)
    assert shown["readonly"] == "changed" and len(shown["subscriptions"]) == 4


def test_removing_the_service_cleans_up(api, hub, renewlet, service) -> None:
    api.delete(service)
    for _ in range(100):
        if not renewlet.sessions:
            break
        time.sleep(0.02)
    assert not renewlet.tokens and not renewlet.sessions


# ---------- 主页 ----------


def test_home_converts_and_projects(api, service) -> None:
    shown = home(api, service)
    assert shown["due"] == {"days": 30, "count": 3, "total": 191.0, "sums": [{"currency": "USD", "amount": 8.0}, {"currency": "CNY", "amount": 135.0}]}
    vps = next(found for found in shown["subscriptions"] if found["id"] == "vps")
    assert vps["dates"][0] == day(1) and vps["renewTo"] == vps["dates"][1] and vps["notes"] == "跑备份脚本"
    music = next(found for found in shown["subscriptions"] if found["id"] == "music")
    assert music["renewTo"] is None
    # 8 美元 + 一年 120 + 每月 15。
    assert shown["stats"]["total"]["monthly"] == 81.0 and shown["stats"]["total"]["budget"] == 100
    assert shown["stats"]["total"]["categories"] == [{"value": "hosting_domains", "amount": 66.0}, {"value": "music", "amount": 15.0}]
    assert shown["stats"]["total"]["saved"] == 30.0


def test_missing_rates_use_snapshots_or_stay_separate(api, renewlet, service) -> None:
    renewlet.rates = None
    assert home(api, service)["due"]["total"] is None
    RenewletClient.rates.clear()
    renewlet.snapshots = [{"month": "2026-11", "rates": {"USD": 1, "CNY": 5}}, {"month": "2026-12", "rates": {"USD": 1, "CNY": 6}}]
    assert home(api, service)["due"]["total"] == 183.0


# ---------- 修改 ----------


def test_editing_renewing_and_history(api, hub, renewlet, service) -> None:
    created = api.post(f"{service}/api/subscriptions", json={"name": "新项目", "price": "1", "currency": "CNY"}).json()["data"]["subscription"]
    assert created["name"] == "新项目"
    vps = renewlet.items["vps"]
    body = {"expectedNextBillingDate": vps["nextBillingDate"], "expectedUpdatedAt": vps["updatedAt"], "mode": "continue", "price": "9", "currency": "USD",
            "nextBillingDate": day(32), "autoCalculateNextBillingDate": False}
    assert api.post(f"{service}/api/subscriptions/vps/renew", json=body).json()["data"]["subscription"]["price"] == "9"
    assert "刚刚在别处改过" in api.post(f"{service}/api/subscriptions/vps/renew", json=body).json()["error"]
    assert api.delete(f"{service}/api/subscriptions/old").status_code == 200 and "old" not in renewlet.items
    actions = [(row["action"], row["target"]) for row in api.get(f"{service}/actions").json()["items"]]
    assert ("标记已续费", "香港 VPS") in actions and ("删除续费项目", "旧服务") in actions


def test_older_version_without_conflict_fields(api, renewlet, service) -> None:
    renewlet.version = "0.3.30"
    reply = api.patch(f"{service}/api/subscriptions/vps", json={"price": "9", "expectedUpdatedAt": "2026-12-01T00:00:00.123Z"})
    assert reply.status_code == 200 and renewlet.items["vps"]["price"] == "9"
    renewlet.version = "0.3.41"
    renewlet.requests.clear()
    assert api.patch(f"{service}/api/subscriptions/vps", json={"wrong": 1, "expectedUpdatedAt": "2026-12-28T00:00:00.456Z"}).status_code == 502
    assert sum(method == "PATCH" for method, _ in renewlet.requests) == 1


def test_config_changes_keep_the_rest(api, renewlet, service) -> None:
    config = api.get(f"{service}/api/custom-config").json()["data"]
    assert config["categories"][0]["labels"]["zh-CN"] == "生产力"
    mine = {"id": "vps", "value": "vps", "labels": {"zh-CN": "服务器", "en-US": "服务器"}}
    saved = api.put(f"{service}/api/custom-config", json={"categories": [mine, *config["categories"]]}).json()["data"]
    assert saved["categories"][0]["color"].startswith("hsl(")
    assert {found["value"] for found in renewlet.config["paymentMethods"]} == BUILT_IN_PAYMENTS
    assert "自带的付款方式" in api.put(f"{service}/api/custom-config", json={"paymentMethods": [mine]}).json()["error"]
    assert api.put(f"{service}/api/custom-config", json={"statuses": [mine]}).status_code == 400


def test_settings_hide_secrets_from_older_versions(api, renewlet, service) -> None:
    renewlet.settings["telegramBotToken"] = "bot-secret"
    reply = api.put(f"{service}/api/settings", json={"monthlyBudget": "200"})
    assert "bot-secret" not in reply.text and reply.json()["data"]["settings"]["monthlyBudget"] == "200"


def test_links_use_the_public_domain(api, service) -> None:
    assert api.post(f"{service}/api/calendar-feed", json={}).json()["data"]["calendarFeed"]["feedUrl"].startswith(f"{HOST}/calendar/")
    sign_in(api, id=service.rsplit("/", 1)[1], shareUrl="https://public.example.com")
    url = api.post(f"{service}/api/subscriptions/vps/calendar-feed/rotate", json={}).json()["data"]["calendarFeed"]["feedUrl"]
    assert url == "https://public.example.com/calendar/renewals.ics?token=POST"


def test_tokens_mark_the_one_in_use(api, hub, renewlet, service) -> None:
    made = api.post(f"{service}/api/api-tokens", json={"name": "脚本"}).json()["data"]
    assert made["plainToken"].startswith("rlt_")
    listed = api.get(f"{service}/api/api-tokens").json()["data"]
    assert [found["own"] for found in listed] == [True, False]
    api.delete(f"{service}/api/api-tokens/{listed[0]['id']}")
    assert "token" not in stored(hub)


def test_unlisted_paths_are_refused(api, service) -> None:
    for method, path in (("GET", "admin/users"), ("POST", "admin/system/update"), ("GET", "auth/session"), ("POST", "import/apply"), ("GET", "cloud-backup/config")):
        assert api.request(method, f"{service}/api/{path}").status_code == 404


# ---------- 提醒 ----------


def test_reminders_follow_renewlet_settings(api, hub, renewlet, service) -> None:
    notices = NoticeService(hub.repository, Quiet(), Quiet(), Quiet())
    monitor = HubMonitor(hub, notices, clock=lambda: 0)

    def titles() -> list[str]:
        monitor.states.clear()
        monitor.check_once()
        return [row["title"] for row in hub.repository.notices(50)[0]]

    renewlet.items["late"] = item("late", "旧域名", "60", "CNY", -2)
    renewlet.items["once"] = item("once", "授权", "60", "CNY", 2, billingCycle="one-time", oneTimeTermCount=1, oneTimeTermUnit="year")
    first = titles()
    assert sorted(first) == ["授权 后天到期", "旧域名 已过期 2 天", "香港 VPS 明天到期"]
    assert titles() == first
    # 登录到期后仍能提醒，并且只说一次要重新登录。
    renewlet.sessions.clear()
    renewlet.mfa = True
    renewlet.items["new"] = item("new", "新到期", "1", "CNY", 0, autoRenew=True)
    assert sorted(set(titles()) - set(first)) == ["Renewlet 需要重新登录", "新到期 今天续费"]
    assert len(titles()) == 5


# ---------- 日期和统计 ----------


TODAY = date(2026, 12, 28)


def entry(**values) -> dict:
    return {**item("a", "A", "10", "CNY", 1), "nextBillingDate": "2026-12-31", **values}


def test_month_end_does_not_drift() -> None:
    days = pay_dates(entry(startDate="2026-01-31", autoCalculateNextBillingDate=True), TODAY, date(2027, 4, 30))
    assert [found.isoformat() for found in days] == ["2026-12-31", "2027-01-31", "2027-02-28", "2027-03-31", "2027-04-30"]


@pytest.mark.parametrize(("values", "expected"), [
    ({}, "2027-01-31"),
    ({"nextBillingDate": "2026-06-30", "status": "expired"}, "2026-12-30"),
    ({"billingCycle": "custom", "customDays": 10, "customCycleUnit": "day"}, "2027-01-10"),
    ({"billingCycle": "annual", "nextBillingDate": "2028-02-29"}, "2029-02-28"),
    ({"autoRenew": True}, None), ({"status": "paused"}, None), ({"billingCycle": "one-time"}, None),
    ({"autoCalculateNextBillingDate": True, "startDate": None}, None),
])
def test_renewed_date(values: dict, expected: str | None) -> None:
    found = renew_date(entry(**values), TODAY)
    assert (found and found.isoformat()) == expected


def test_status_and_monthly_cost() -> None:
    assert status_of(entry(nextBillingDate="2026-12-27"), TODAY) == "expired"
    assert status_of(entry(nextBillingDate="2020-01-01", billingCycle="one-time"), TODAY) == "active"
    assert monthly(entry(billingCycle="weekly"), 10) == pytest.approx(43.3)
    assert monthly(entry(billingCycle="one-time"), 10) == 0
    assert monthly(entry(billingCycle="one-time", oneTimeTermCount=2, oneTimeTermUnit="year"), 240) == 10


def test_shared_cost() -> None:
    def exchange(amount: float, source: str, target: str) -> float:
        return amount if source == target else amount * 7

    members = [{"id": "1", "name": "甲"}, {"id": "2", "name": "乙"}]
    assert own_share(entry(costSharing={"enabled": True, "splitMode": "equal", "members": members}), exchange) == 3.33
    custom = [{**members[0], "customAmount": "1", "currency": "USD"}, {**members[1], "customAmount": "2"}]
    assert own_share(entry(costSharing={"enabled": True, "splitMode": "custom", "members": custom}), exchange) == 1
    assert own_share(entry(costSharing={"enabled": False, "splitMode": "equal", "members": members}), exchange) == 10


def test_statistics_by_month() -> None:
    items = [entry(), entry(id="w", billingCycle="weekly", nextBillingDate="2026-12-30"), entry(id="x", currency="USD")]
    found = statistics(items, TODAY, lambda amount, code: amount if code == "CNY" else None, lambda one: float(one["price"]), 50)
    assert found["skipped"] == 1 and found["count"] == 2 and found["monthly"] == 53.3
    assert [bucket["month"] for bucket in found["trend"]][::11] == ["2026-12", "2027-11"]
    # 12 月剩下的日子各付一次；1 月付月费一次、周费四次。
    assert [bucket["cash"] for bucket in found["trend"][:2]] == [20, 50]
    assert found["trend"][1]["items"][0] == {"id": "w", "name": "A", "amount": 40, "count": 4}


def test_untouched_lists_are_completed() -> None:
    legacy = [{"value": value} for value in ("finance", "productivity", "lifestyle", "entertainment")]
    assert len(complete({"categories": legacy})["categories"]) == 23
    assert complete({"categories": legacy[:2]})["categories"] == legacy[:2]
    assert complete({"currencies": [{"value": "USD"}, {"value": "???"}]})["currencies"][0]["value"] == "USD"
