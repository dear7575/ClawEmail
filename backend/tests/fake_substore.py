import json
import time
from urllib.parse import unquote

import httpx

from app.services.substore import SubStoreClient


PATH = "/random-backend-path"
KINDS = {"sub": "subs", "collection": "collections", "file": "files", "artifact": "artifacts"}


def _ok(data=None) -> httpx.Response:
    return httpx.Response(200, json={"status": "success", "data": data})


def _failed(code: str, details: str = "", status: int = 500) -> httpx.Response:
    return httpx.Response(status, json={"status": "failed", "error": {"code": code, "type": "x", "message": "failed", "details": details}})


class FakeSubStore:
    """按真实 Sub-Store 2.46 的返回内容模拟。"""

    def __init__(self) -> None:
        now = int(time.time())
        self.path = PATH
        self.requests: list[tuple[str, str]] = []
        self.bodies: list = []
        self.data: dict[str, object] = {
            "subs": [
                {"name": "主力", "displayName": "主力机场", "source": "remote", "url": "https://airport.example.com/a", "process": []},
                {"name": "备用", "source": "remote", "url": f"http://127.0.0.1:3001{PATH}/download/x", "process": []},
                {"name": "自建", "source": "local", "content": "trojan://pw@a.example.com:443", "process": []},
            ],
            "collections": [{"name": "全部", "subscriptions": ["主力", "备用"], "process": []}],
            "files": {}, "artifacts": {}, "archives": [],
            "tokens": [{"type": "sub", "name": "主力", "token": "share-token", "createdAt": 1}],
        }
        self.settings = {"gistToken": "github-secret", "age-secret-key": "age-secret", "defaultTimeout": 8000}
        self.flows: dict[str, dict | None] = {
            "主力": {"expires": now + 90 * 86400, "total": 100 * 1024**3, "usage": {"upload": 0, "download": 40 * 1024**3}},
            "备用": None,
        }

    def client(self, base_url: str, secret: dict | None = None, save=lambda _secret: None) -> SubStoreClient:
        return SubStoreClient(base_url, secret, save, lambda **kwargs: httpx.Client(transport=httpx.MockTransport(self.respond), **kwargs))

    def respond(self, request: httpx.Request) -> httpx.Response:
        raw = request.url.raw_path.decode().split("?")[0]
        if not raw.startswith(f"{self.path}/api/"):
            # 官方镜像找不到路径时返回网页。
            return httpx.Response(200, text="<!doctype html><title>Sub Store</title>")
        parts = [unquote(part) for part in raw.removeprefix(f"{self.path}/api/").split("/")]
        body = json.loads(request.content) if request.content else None
        self.requests.append((request.method, "/".join(parts)))
        self.bodies.append(body)
        if parts == ["utils", "env"]:
            return _ok({"backend": "Node", "version": "2.46.1", "feature": {"share": True}, "meta": {"node": {"env": {"PATH": self.path}}}})
        if parts[:2] == ["sub", "flow"]:
            flow = self.flows.get(parts[2])
            return _ok(flow) if isinstance(flow, dict) else _failed("NO_FLOW_INFO", "noFlow", 400)
        if parts == ["settings"]:
            if request.method == "PATCH":
                self.settings |= body
            return _ok(self.settings)
        if parts[0] == "preview":
            node = {"name": "香港 01", "type": "trojan", "server": "a.example.com", "port": 443, "password": "node-password"}
            return _ok({"original": [node, node], "processed": [node]})
        if parts == ["logs"]:
            return _ok({"logs": [{"id": "1", "time": 1, "level": "info", "message": f"GET {self.path}/api/subs"}], "total": 1, "maxCount": 100})
        if parts[0] == "token":
            return _ok({"token": "new-share"} if request.method == "POST" else None)
        if parts[0] in self.data and request.method == "GET" and len(parts) == 1:
            return _ok(self.data[parts[0]])
        if parts[0] in KINDS and len(parts) == 2:
            found = next((item for item in self.data[KINDS[parts[0]]] if item["name"] == parts[1]), None)
            if not found:
                return _failed("RESOURCE_NOT_FOUND", "", 404)
            if request.method == "PATCH":
                found.update(body)
            return _ok(found)
        if parts[0] == "subs" and request.method == "POST":
            return _failed("DUPLICATE_KEY") if body["name"] == "主力" else _ok(body)
        return _failed("OTHER", f"Reason: 打不开 http://127.0.0.1:3001{self.path}/x")
