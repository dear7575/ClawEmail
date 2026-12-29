import json
import time
from urllib.parse import quote

import pytest

import app.services.hub as hub_module
from app.db.hub_repository import HubRepository
from app.db.settings_repository import create_settings_engine
from app.services.hub import HubMonitor, HubService
from app.services.notices import NoticeService
from app.services.substore import HIDDEN_PATH, SubStoreClient
from tests.fake_substore import PATH, FakeSubStore
from tests.test_npm import Quiet


HOST = "https://sub.example.net"


@pytest.fixture
def store():
    SubStoreClient.flows.clear()
    return FakeSubStore()


@pytest.fixture
def hub(tmp_path, monkeypatch, store):
    monkeypatch.setattr(hub_module, "encryption_enabled", lambda: True)
    return HubService(HubRepository(create_settings_engine(f"sqlite:///{(tmp_path / 'hub.db').as_posix()}")), kinds={"substore": store.client})


@pytest.fixture
def api(test_client, hub, monkeypatch):
    import app.api.hub as module

    monkeypatch.setattr(module, "hub_service", hub)
    return test_client


def sign_in(api, url: str = f"{HOST}{PATH}", **values):
    return api.post("/api/hub/services/login", json={"kind": "substore", "name": "Sub-Store", "baseUrl": url, **values})


@pytest.fixture
def service(api):
    return f"/api/hub/services/{sign_in(api).json()['service']['id']}"


def test_backend_path_stays_on_the_server(api, hub) -> None:
    created = sign_in(api).json()["service"]
    assert created == {
        "id": created["id"], "kind": "substore", "name": "Sub-Store", "baseUrl": HOST, "hasSecret": True, "enabled": True,
        "account": "", "method": "address", "shareUrl": HOST,
    }
    assert json.loads(hub.repository.services()[0]["secret"])["path"] == PATH
    assert PATH not in api.get("/api/hub/overview").text


@pytest.mark.parametrize("url", [HOST, f"{HOST}/wrong"])
def test_address_without_the_right_path_is_explained(api, url: str) -> None:
    assert "带后台路径的完整地址" in sign_in(api, url).json()["error"]


def test_setup_link_and_share_domain_are_accepted(api, service) -> None:
    linked = sign_in(api, f"https://front.example.com/?api={HOST}{PATH}").json()["service"]
    assert linked["baseUrl"] == HOST
    # 只改链接域名时不用再填后台路径。
    changed = sign_in(api, HOST, id=linked["id"], shareUrl="https://share.example.com/").json()["service"]
    assert changed["shareUrl"] == "https://share.example.com"
    assert "地址格式不正确" in sign_in(api, shareUrl="ftp://x").json()["error"]


def test_changed_path_asks_for_login(api, store, service) -> None:
    store.path = "/another"
    assert api.get(f"{service}/api/subs").status_code == 409
    assert api.get("/api/hub/overview?fresh=true").json()["items"][0]["state"] == "login"


def test_path_is_hidden_in_content_and_restored_when_saving(api, store, service) -> None:
    shown = api.get(f"{service}/api/subs")
    assert PATH not in shown.text
    url = shown.json()["data"][1]["url"]
    assert HIDDEN_PATH in url
    api.patch(f"{service}/api/sub/{quote('备用')}", json={"url": url, "remark": "新备注"})
    assert store.bodies[-1] == {"url": f"http://127.0.0.1:3001{PATH}/download/x", "remark": "新备注"}
    assert PATH not in api.get(f"{service}/api/logs").text
    assert PATH not in api.get(f"{service}/api/utils/env").text
    assert api.get(f"{service}/api/tags").json()["error"] == f"打不开 http://127.0.0.1:3001{HIDDEN_PATH}/x"


def test_secrets_are_not_returned(api, store, service) -> None:
    settings = api.get(f"{service}/api/settings").json()["data"]
    assert settings == {"defaultTimeout": 8000, "hasGistToken": True, "hasAgeKey": True}
    api.patch(f"{service}/api/settings", json={"defaultTimeout": 9000, "hasGistToken": True})
    assert store.bodies[-1] == {"defaultTimeout": 9000}
    preview = api.post(f"{service}/api/preview/sub", json={"name": "主力"})
    assert "node-password" not in preview.text
    assert [len(preview.json()["data"][key]) for key in ("original", "processed")] == [2, 1]


def test_empty_lists_and_errors_are_readable(api, service) -> None:
    assert api.get(f"{service}/api/files").json()["data"] == []
    assert api.post(f"{service}/api/subs", json={"name": "主力"}).json()["error"] == "已经有同名的了，请换一个名称"
    assert api.get(f"{service}/api/sub/none").json()["error"] == "没有找到，可能已被删除"


@pytest.mark.parametrize(("method", "path"), [
    ("GET", "storage"), ("POST", "storage"), ("GET", "utils/backup"), ("GET", "artifacts/restore"), ("PUT", "subs"), ("POST", "proxy/parse"), ("GET", "sub/..")])
def test_whole_backup_and_unlisted_operations_are_refused(api, store, service, method: str, path: str) -> None:
    before = len(store.requests)
    assert api.request(method, f"{service}/api/{path}", json={}).status_code == 404
    assert len(store.requests) == before


def test_actions_are_recorded_without_share_tokens(api, service) -> None:
    api.post(f"{service}/api/token", json={"payload": {"type": "sub", "name": "主力"}, "options": {}})
    api.delete(f"{service}/api/token/share-token?type=sub&name={quote('主力')}")
    listed = api.get(f"{service}/actions")
    assert [(item["action"], item["target"]) for item in listed.json()["items"]] == [("删除分享链接", ""), ("创建分享链接", "主力")]
    assert "share-token" not in listed.text


def test_flows_are_cached_and_survive_short_failures(api, store, service) -> None:
    flows = api.get(f"{service}/api/flows").json()["data"]
    assert flows["备用"] == {"none": True}
    assert flows["主力"]["download"] == 40 * 1024**3
    # 自建节点没有流量，不去查询。
    assert "自建" not in flows
    count = len([item for item in store.requests if item[1].startswith("sub/flow")])
    api.get(f"{service}/api/flows")
    assert len([item for item in store.requests if item[1].startswith("sub/flow")]) == count
    store.flows["主力"] = None
    assert api.get(f"{service}/api/flows?fresh=true").json()["data"]["主力"] == {"none": True}


def test_low_traffic_and_expiry_are_reported_once(hub, store) -> None:
    hub.login(None, "substore", "Sub-Store", f"{HOST}{PATH}", {})
    notices = NoticeService(hub.repository, Quiet(), Quiet(), Quiet())
    clock = [0.0]

    def check() -> list[str]:
        SubStoreClient.flows.clear()
        monitor = HubMonitor(hub, notices, clock=lambda: clock[0])
        monitor.check_once()
        return sorted(row["title"] for row in hub.repository.notices(50)[0])

    assert check() == []
    gib = 1024**3
    store.flows["主力"] = {"expires": int(time.time()) + 3 * 86400 + 60, "total": 100 * gib, "usage": {"upload": 0, "download": 92 * gib}}
    assert check() == ["主力机场 3 天后到期", "主力机场 流量只剩 8%"]
    assert len(check()) == 2, "重启后不能重复提醒"
    store.flows["主力"]["usage"]["download"] = 100 * gib
    assert "主力机场 流量已用完" in check()
