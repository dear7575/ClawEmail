import json
from datetime import datetime, timedelta, timezone

import httpx

from app.services.komari_admin import KomariAdmin


ACCOUNT, PASSWORD, CODE = "admin", "correct-horse", "123456"
GB = 1024**3


def ago(**values) -> str:
    return (datetime.now(timezone.utc) - timedelta(**values)).isoformat().replace("+00:00", "Z")


def node(uuid: str, name: str, weight: int, **values) -> dict:
    return {
        "uuid": uuid, "name": name, "weight": weight, "token": f"agent-token-{uuid}", "group": "", "tags": "", "region": "🇭🇰", "remark": "", "public_remark": "",
        "hidden": False, "price": 0, "billing_cycle": 30, "currency": "$", "auto_renewal": False, "expired_at": None, "traffic_limit": 0, "traffic_limit_type": "max",
        "ipv4": "192.0.2.1", "ipv6": "", "version": "1.4.0", "cpu_cores": 2, "mem_total": GB, "os": "Debian", **values,
    }


class FakeKomari:
    """按 Komari 1.7.0 的源码模拟：登录状态在 Cookie 里，登录失效后公开的内容按访客返回。"""

    def __init__(self) -> None:
        self.requests: list[tuple[str, str, object]] = []
        self.password, self.mfa, self.private, self.old = PASSWORD, False, False, False
        self.sessions: list[str] = []
        self.logins = 0
        self.nodes = {row["uuid"]: row for row in [
            node("hk", "香港", 1, remark="跑备份", traffic_limit=1000 * GB, price=5), node("jp", "东京", 0, hidden=True),
        ]}
        self.online = {"hk", "jp"}
        self.traffic = {
            "mode": "agent", "reset_day": 1, "interval_days": 30, "anchor_at": None, "timezone": "Local", "effective_up": 10 * GB, "effective_down": 20 * GB,
            "traffic_limit": 1000 * GB, "traffic_limit_type": "max", "cycle_end_at": None, "raw_up": 1,
        }
        self.tasks = [{"id": 3, "weight": 3, "name": "电信", "type": "tcp", "target": "192.0.2.9:443", "interval": 60, "clients": ["hk"], "default_on": True}]
        self.settings = {
            "sitename": "我的监控", "description": "", "private_site": False, "api_key": "very-secret-key", "script_domain": "", "auto_discovery_key": "discover-secret",
            "notification_enabled": True, "notification_method": "webhook", "expire_notification_lead_days": 7, "custom_head": "<script></script>",
        }
        self.webhook = {"url": "https://hook.example.com/hidden-part", "method": "POST", "content_type": "application/json", "headers": "", "body": "{}", "username": "", "password": "hook-pass"}
        self.offline = [{"client": "hk", "enable": True, "grace_period": 300, "last_notified": ago(days=1)}]

    def client(self, base_url: str, secret: dict | None = None, save=lambda _secret: None) -> KomariAdmin:
        return KomariAdmin(base_url, secret, save, self.http)

    def http(self, **options) -> httpx.Client:
        return httpx.Client(transport=httpx.MockTransport(self.respond), **options)

    # ---------- 回应 ----------

    @staticmethod
    def ok(data=None) -> httpx.Response:
        return httpx.Response(200, json={"status": "success", "message": "", **({} if data is None else {"data": data})})

    @staticmethod
    def error(status: int, message: str, **more) -> httpx.Response:
        return httpx.Response(status, json={"status": "error", "message": message, **more})

    def respond(self, request: httpx.Request) -> httpx.Response:
        path = request.url.path
        body = json.loads(request.content) if request.content else None
        self.requests.append((request.method, path, body))
        cookie = request.headers.get("cookie", "")
        signed = any(cookie == f"session_token={value}" for value in self.sessions)
        if path == "/api/rpc2":
            return self.rpc(signed, body)
        if path == "/api/login":
            return self.login(body)
        if path == "/api/logout":
            self.sessions = [value for value in self.sessions if value not in cookie]
            return httpx.Response(302, headers={"location": "/"})
        if not path.startswith("/api/admin/"):
            return httpx.Response(200, text="<html></html>")
        if not signed:
            return self.error(401, "Unauthorized.")
        return self.admin(request, path.removeprefix("/api/admin/"), body)

    def login(self, body: dict) -> httpx.Response:
        if body.get("username") != ACCOUNT or body.get("password") != self.password:
            return self.error(401, "Invalid credentials")
        if self.mfa:
            if not body.get("2fa_code") and not body.get("recovery_code"):
                return self.error(401, "2FA code is required", requires_2fa=True)
            if body.get("2fa_code") != CODE and body.get("recovery_code") != "recovery-1":
                return self.error(401, "Invalid 2FA code")
        self.logins += 1
        token = f"session-value-{self.logins}"
        self.sessions.append(token)
        found = self.ok({"set-cookie": {"session_token": token}})
        found.headers["set-cookie"] = f"session_token={token}; Path=/; Max-Age=2592000; HttpOnly"
        return found

    def rpc(self, signed: bool, body: dict) -> httpx.Response:
        if self.private and not signed:
            return self.error(401, "Private site")
        shown = {key: row for key, row in self.nodes.items() if signed or not row["hidden"]}
        results = {
            "common:getMe": {"logged_in": signed, "username": ACCOUNT if signed else "Guest"},
            "common:getNodes": shown,
            "common:getNodesLatestStatus": {key: {"online": key in self.online, "cpu": 12.5, "time": ago(seconds=2)} for key in shown},
            "common:getRecords": {"records": [], "tasks": [{"id": 3, "avg": 41.6, "loss": 0.4, "total": 60}]},
        }
        return httpx.Response(200, json={"jsonrpc": "2.0", "id": 1, "result": results[body["method"]]})

    def admin(self, request: httpx.Request, path: str, body) -> httpx.Response:
        method, parts = request.method, path.strip("/").split("/")
        if parts[0] == "client":
            return self.nodes_api(method, parts, body)
        if parts[0] == "ping":
            return self.ping_api(parts, body)
        if parts[0] == "settings":
            if method == "POST":
                self.settings |= body
            return self.ok(None if method == "POST" else self.settings)
        if parts[0] == "session":
            if parts[1] == "get":
                rows = [{"id": value if self.old else f"public-{index}", "user_agent": "Firefox", "ip": "192.0.2.5", "latest_online": ago(hours=index)}
                        for index, value in enumerate(self.sessions)]
                return httpx.Response(200, json={"status": "success", "current": rows[-1]["id"], "data": rows})
            if parts[-1] == "all":
                self.sessions = []
            return self.ok()
        if path.startswith("notification/"):
            return self.notify_api(method, path, body)
        if path == "logs":
            rows = [{"id": 1, "ip": "192.0.2.5", "uuid": "", "message": "Update settings: count=1\n  api_key=very-secret-key", "msg_type": "info", "time": ago(minutes=5)}]
            return self.ok({"logs": rows, "total": 1})
        if path == "database/size":
            return self.ok({"type": "sqlite", "size": 100, "local_total": 300})
        if path == "database/vacuum":
            return self.ok({"size": 80, "all_succeeded": False, "main": {"success": False, "error": "main database maintenance is only supported for SQLite"}})
        if path in {"record/clear/all", "test/sendMessage"}:
            return self.ok()
        # 旧版本没有的接口返回网页。
        return httpx.Response(200, text="<html></html>")

    def nodes_api(self, method: str, parts: list[str], body) -> httpx.Response:
        if parts[1] == "list":
            return httpx.Response(200, json=list(self.nodes.values()))
        if parts[1] == "add":
            self.nodes["new"] = node("new", body["name"], 9)
            return httpx.Response(200, json={"status": "success", "uuid": "new", "token": "agent-token-new"})
        if parts[1] == "order":
            for key, weight in body.items():
                self.nodes[key]["weight"] = weight
            return self.ok()
        row = self.nodes.get(parts[1])
        if not row:
            return self.error(500, "record not found")
        action = "/".join(parts[2:])
        if action == "token":
            return httpx.Response(200, json={"status": "success", "token": row["token"]})
        if action == "edit":
            row |= body
        elif action == "remove":
            del self.nodes[parts[1]]
        elif action == "traffic":
            return self.ok(self.traffic)
        elif action == "traffic/config":
            if body.get("timezone") == "Local":
                return self.error(400, 'invalid traffic timezone "Local"')
            self.traffic |= body
        elif action.startswith("traffic/"):
            if self.traffic["mode"] == "agent":
                return self.error(400, "traffic calibration is not supported in agent mode")
            self.traffic |= {"effective_up": body.get("target_up", 0), "effective_down": body.get("target_down", 0)}
        else:
            return httpx.Response(200, json=row)
        return self.ok()

    def ping_api(self, parts: list[str], body) -> httpx.Response:
        action = parts[1] if len(parts) > 1 else ""
        if action == "add":
            self.tasks.append({"id": 4, "weight": 4, **body})
        elif action == "edit":
            self.tasks = [task | next((new for new in body["tasks"] if new["id"] == task["id"]), {}) for task in self.tasks]
        elif action == "delete":
            self.tasks = [task for task in self.tasks if task["id"] not in body["id"]]
        elif action == "order":
            self.tasks.sort(key=lambda task: body[str(task["id"])])
        else:
            return self.ok(self.tasks)
        return self.ok()

    def notify_api(self, method: str, path: str, body) -> httpx.Response:
        if path.endswith("channels"):
            return self.ok([{"id": "javascript", "configuration": {}}, {"id": "webhook", "configuration": {}}])
        if path.endswith("configuration"):
            if method == "POST":
                self.webhook = body["data"]
            return self.ok(None if method == "POST" else {"configuration": {}, "data": self.webhook})
        if path.endswith("edit"):
            self.offline = body
            return self.ok()
        return self.ok(self.offline)
