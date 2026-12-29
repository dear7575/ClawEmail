import logging
import threading
import time
from collections.abc import Callable
from datetime import date
from http.cookies import SimpleCookie
from typing import Any

import httpx

from app.services.komari import KomariClient, KomariError, SessionLost
from app.services.outside import SLOW_SECONDS, TIMEOUT_SECONDS, CodeRequired, LoginRequired, Outside, Rule, ServiceError, parse_time


logger = logging.getLogger(__name__)
SESSION_COOKIE = "session_token"
# 登录 30 天到期，提前一天换新的。
SESSION_SECONDS = 30 * 86400
RENEW_MARGIN = 86400
# 保存的登录信息里表示账号登录的写法，另一种是只填 API Key。
ACCOUNT = "account"
BLOCKED = {
    "code": "Komari 的登录已到期，需要再输一次验证码",
    "password": "Komari 的账号或密码已改变，请重新登录",
}
MESSAGES = {
    "invalid credentials": "用户名或密码不正确",
    "invalid 2fa code": "验证码不正确",
    "2fa code is required": "需要验证码",
    "password login is disabled": "Komari 关闭了密码登录，请先在网页的设置里打开",
    "traffic calibration is not supported in agent mode": "流量跟随节点统计时不能校准，请先改成每月或固定天数重置",
    "cycle reset is not supported in agent mode": "流量跟随节点统计时不能重置，请先改成每月或固定天数重置",
    "main database maintenance is only supported for sqlite": "只有 SQLite 数据库才能在这里整理",
    "client not found": "这个节点已被删除",
    "record not found": "没有找到，可能已被删除",
}
NODE_FIELDS = (
    "name", "group", "tags", "remark", "public_remark", "hidden", "price", "billing_cycle", "currency", "auto_renewal", "expired_at",
)
NODE_SHOWN = ("uuid", *NODE_FIELDS, "traffic_limit", "traffic_limit_type", "region", "ipv4", "ipv6", "version")
TASK_FIELDS = ("name", "type", "target", "interval", "clients", "default_on")
TRAFFIC_FIELDS = ("mode", "reset_day", "interval_days", "anchor_date", "timezone", "traffic_limit", "traffic_limit_type")
TRAFFIC_SHOWN = ("mode", "reset_day", "interval_days", "anchor_date", "timezone", "cycle_end_at", "effective_up", "effective_down", "traffic_limit", "traffic_limit_type")
# 设置里还有 API Key、登录方式和网页代码，不经过 App。
SETTING_FIELDS = (
    "sitename", "description", "private_site", "send_ip_addr_to_guest", "cors_origin_check_enabled", "cors_allowed_origins", "geo_ip_enabled",
    "geo_ip_provider", "script_domain", "notification_enabled", "notification_method", "expire_notification_enabled",
    "expire_notification_lead_days", "login_notification", "traffic_limit_percentage",
)
# 发送方式里可能带有密钥的内容，只告诉 App 有没有填写。
WEBHOOK_SECRETS = ("url", "headers", "body", "password")
WEBHOOK_FIELDS = ("url", "method", "content_type", "headers", "body", "username", "password")
AGENT_SCRIPTS = "https://raw.githubusercontent.com/komari-monitor/komari-agent/refs/heads/main"
LOG_PAGE = 50
RULES = [
    Rule("GET", "nodes"),
    Rule("POST", "nodes", "新增节点"),
    Rule("PUT", "nodes/order", "调整节点顺序"),
    Rule("PATCH", "nodes/{name}", "修改节点"),
    Rule("DELETE", "nodes/{name}", "删除节点"),
    # 命令里有节点的密钥，查看也留下记录。
    Rule("GET", "nodes/{name}/install", "查看接入命令"),
    Rule("GET", "nodes/{name}/traffic"),
    Rule("PUT", "nodes/{name}/traffic", "修改流量设置"),
    Rule("POST", "nodes/{name}/traffic/calibrate", "校准流量"),
    Rule("POST", "nodes/{name}/traffic/reset", "重置流量"),
    Rule("GET", "tasks"),
    Rule("POST", "tasks", "新增监测"),
    Rule("PUT", "tasks/order", "调整监测顺序"),
    Rule("PUT", "tasks/{id}", "修改监测"),
    Rule("DELETE", "tasks/{id}", "删除监测"),
    Rule("GET", "settings"),
    Rule("PATCH", "settings", "修改 Komari 设置"),
    Rule("GET", "notifications"),
    Rule("PUT", "notifications/webhook", "修改 Webhook"),
    Rule("POST", "notifications/test", "发送测试通知", slow=True),
    Rule("PUT", "notifications/offline/{name}", "修改离线通知"),
    Rule("GET", "sessions"),
    Rule("DELETE", "sessions", "退出全部设备"),
    Rule("DELETE", "sessions/{name}", "退出设备"),
    Rule("GET", "logs", query=frozenset({"page", "q"})),
    Rule("GET", "database"),
    Rule("POST", "database/vacuum", "整理数据库", slow=True),
    Rule("DELETE", "records", "清理监控记录", slow=True),
]


def pick(value: Any, fields: tuple[str, ...]) -> dict[str, Any]:
    """只取列出的内容，其余的不返回给 App，也不提交给 Komari。"""

    return {key: value[key] for key in fields if key in value} if isinstance(value, dict) else {}


class Refused(ServiceError):
    """账号或密码不正确。"""


class KomariAdmin(Outside):
    """用管理员账号登录 Komari，通过它的网页接口管理节点。"""

    kind = "komari"
    label = "Komari"
    RULES = RULES
    # 同一账号正在使用的登录状态，几个请求同时发现到期时只登录一次。
    sessions: dict[tuple[str, str], dict[str, Any]] = {}
    locks: dict[tuple[str, str], threading.Lock] = {}
    guard_lock = threading.Lock()

    # ---------- 登录 ----------

    def sign_in(self, form: dict[str, str]) -> None:
        """用账号密码登录。密码要保存下来，30 天到期后用它自动重新登录。"""

        same = self.previous.get("base_url") == self.base_url and self.previous.get("method") == ACCOUNT
        account = form.get("account") or (self.previous.get("account", "") if same else "")
        # 只是补验证码时不用再填一次密码。
        password = form.get("password") or (self.previous.get("password", "") if same and account == self.previous.get("account") else "")
        if not account or not password:
            raise ValueError("请填写用户名和密码")
        self.secret = {"method": ACCOUNT, "account": account, "password": password}
        self._password_login()
        self._finish()

    def enter_code(self, state: dict[str, Any], code: str) -> None:
        """提交身份验证器的 6 位验证码，或一条恢复码。"""

        self._password_login(code)
        self._finish()

    def _finish(self) -> None:
        self.remember(self.secret)
        if self.previous.get("session") and self.previous.get("base_url") == self.base_url:
            # 换新的登录后退出旧的，不在 Komari 里越积越多。
            try:
                self.http("GET", "/api/logout", headers=self._headers(str(self.previous["session"])))
            except ServiceError as exc:
                # 退出后 Komari 会跳转到首页，这里不用理会。
                logger.debug("退出旧的登录：%s", exc)

    def _password_login(self, code: str = "") -> None:
        body = {"username": self.secret["account"], "password": self.secret["password"]}
        if code:
            body["2fa_code" if len(code) == 6 and code.isdigit() else "recovery_code"] = code
        response = self.http("POST", "/api/login", json=body, headers={"user-agent": "Norhaven"})
        found = self.parse(response)
        if not isinstance(found, dict) or "status" not in found:
            raise ServiceError("这个地址返回的不是 Komari 的内容")
        message = str(found.get("message") or "")
        if response.status_code == 401 and not code and (found.get("requires_2fa") or "2fa code is required" in message.lower()):
            raise CodeRequired({}, True)
        if response.status_code in {400, 401}:
            raise Refused(MESSAGES.get(message.lower()) or f"Komari：{message or '登录失败'}")
        self._check(response, found)
        jar = SimpleCookie()
        for value in response.headers.get_list("set-cookie"):
            jar.load(value)
        inside = ((found.get("data") or {}).get("set-cookie") or {}).get(SESSION_COOKIE)
        session = jar[SESSION_COOKIE].value if SESSION_COOKIE in jar else inside
        if not session:
            raise ServiceError("登录成功，但没有收到登录状态，可能是 Komari 的版本不兼容")
        state = {"session": session, "until": int(time.time()) + SESSION_SECONDS}
        self.secret = {key: value for key, value in self.secret.items() if key != "blocked"} | state
        self.sessions[self._key()] = state

    def leave(self) -> None:
        """移除服务或改成只查看时退出登录。"""

        if self.secret.get("session"):
            self.sessions.pop(self._key(), None)
            self.http("GET", "/api/logout", headers=self._headers())

    def _key(self) -> tuple[str, str]:
        return self.base_url, str(self.secret.get("account") or "")

    def _ensure_session(self) -> None:
        if self.secret.get("blocked"):
            raise LoginRequired(BLOCKED.get(self.secret["blocked"], BLOCKED["password"]))
        if not self.secret.get("session") or self.secret.get("until", 0) - time.time() < RENEW_MARGIN:
            self._again()

    def _again(self) -> None:
        """用保存的密码重新登录；需要用户处理时记下原因，不再反复尝试。"""

        stale = self.secret.get("session")
        with self.guard_lock:
            lock = self.locks.setdefault(self._key(), threading.Lock())
        with lock:
            known = self.sessions.get(self._key())
            if known and known["session"] != stale and known["until"] - time.time() >= RENEW_MARGIN:
                self.secret = {**self.secret, **known}
                return
            try:
                self._password_login()
            except (CodeRequired, Refused) as exc:
                reason = "code" if isinstance(exc, CodeRequired) else "password"
                self.remember({**self.secret, "blocked": reason})
                raise LoginRequired(BLOCKED[reason]) from exc
            self.remember(self.secret)

    # ---------- 请求 ----------

    def _headers(self, session: str = "") -> dict[str, str]:
        return {"cookie": f"{SESSION_COOKIE}={session or self.secret.get('session', '')}", "user-agent": "Norhaven"}

    def _check(self, response: httpx.Response, body: Any) -> None:
        if response.status_code < 400:
            return
        message = str(body.get("message") or "") if isinstance(body, dict) else ""
        known = next((text for key, text in MESSAGES.items() if key in message.lower()), None)
        if response.status_code == 429:
            raise ServiceError("尝试次数过多，请过几分钟再试")
        if response.status_code == 404:
            raise LookupError(known or "没有找到，可能已被删除，或者 Komari 的版本太旧")
        raise ServiceError(known or f"Komari：{message or f'返回错误 {response.status_code}'}"[:600])

    def _call(self, method: str, path: str, body: Any = None, query: dict[str, str] | None = None, timeout: float = TIMEOUT_SECONDS) -> Any:
        """用登录状态请求管理接口；登录被提前取消时重新登录一次。"""

        self._ensure_session()
        options: dict[str, Any] = {"params": query} if query else {}
        if method != "GET":
            options["json"] = {} if body is None else body

        def once() -> httpx.Response:
            return self.http(method, f"/api/admin/{path}", timeout, headers=self._headers(), **options)

        response = once()
        if response.status_code == 401:
            self._again()
            response = once()
        try:
            found = response.json()
        except ValueError as exc:
            # 旧版本没有这个接口时返回的是网页。
            raise ServiceError("现在的 Komari 版本没有这项功能，请先更新 Komari") from exc
        self._check(response, found)
        return found

    def _data(self, method: str, path: str, body: Any = None, query: dict[str, str] | None = None, timeout: float = TIMEOUT_SECONDS) -> Any:
        found = self._call(method, path, body, query, timeout)
        return found.get("data") if isinstance(found, dict) else None

    # ---------- 查看节点 ----------

    def read(self, action: Callable[[KomariClient], Any]) -> Any:
        """用登录状态读取节点，能看到对访客隐藏的节点；登录被提前取消时重新登录一次。"""

        self._ensure_session()
        try:
            return action(KomariClient(self.base_url, client_factory=self.client_factory, session=self.secret["session"]))
        except SessionLost:
            self._again()
        return action(KomariClient(self.base_url, client_factory=self.client_factory, session=self.secret["session"]))

    def guest(self) -> KomariClient:
        """登录失效时按访客身份读取。"""

        return KomariClient(self.base_url, client_factory=self.client_factory)

    # ---------- App 的操作 ----------

    def guard(self, rule: Rule, segments: list[str], body: Any, hosts: set[str]) -> str:
        """返回操作对象的名称，用于操作记录。"""

        if rule.path.startswith(("nodes/{name}", "notifications/offline/")):
            uuid = segments[1] if segments[0] == "nodes" else segments[-1]
            node = self._call("GET", f"client/{self.join([uuid])}")
            return str(node.get("name") or uuid) if isinstance(node, dict) else uuid
        if rule.path == "tasks/{id}":
            return next((str(task["name"]) for task in self._data("GET", "ping/") or [] if task["id"] == int(segments[1])), "")
        return str(body.get("name") or "").strip() if isinstance(body, dict) else ""

    def send(self, rule: Rule, segments: list[str], query: dict[str, str], body: Any) -> Any:
        """执行 App 发来的请求，只提交和返回列出的内容。"""

        body = body if isinstance(body, dict) else {}
        part = segments[0]
        if part == "nodes":
            return self._nodes(rule, segments, body)
        if part == "tasks":
            return self._tasks(rule, segments, body)
        if part == "notifications":
            return self._notifications(rule, segments, body)
        if part == "sessions":
            return self._sessions(rule, segments)
        if part == "settings":
            if rule.method == "PATCH":
                self._data("POST", "settings/", self._filled(pick(body, SETTING_FIELDS)))
            return pick(self._data("GET", "settings/"), SETTING_FIELDS)
        if part == "logs":
            return self._logs(query)
        if rule.path == "database":
            found = self._data("GET", "database/size") or {}
            return {"size": found.get("local_total") or found.get("size"), "type": found.get("type")}
        if rule.path == "database/vacuum":
            found = self._data("POST", "database/vacuum", timeout=SLOW_SECONDS) or {}
            for item in (found.get("main"), found.get("monitoring")):
                if isinstance(item, dict) and item.get("error"):
                    raise ServiceError(MESSAGES.get(str(item["error"]).lower()) or f"Komari：{item['error']}"[:600])
            return {"size": found.get("size")}
        self._data("POST", "record/clear/all", timeout=SLOW_SECONDS)
        return None

    @staticmethod
    def _filled(value: dict[str, Any]) -> dict[str, Any]:
        if not value:
            raise ValueError("没有要修改的内容")
        return value

    @staticmethod
    def _order(body: dict[str, Any]) -> dict[str, int]:
        ids = body.get("ids")
        if not isinstance(ids, list) or not ids:
            raise ValueError("没有要排序的内容")
        return {str(value): index for index, value in enumerate(ids)}

    def _nodes(self, rule: Rule, segments: list[str], body: dict[str, Any]) -> Any:
        if rule.path == "nodes":
            if rule.method == "GET":
                rows = self._call("GET", "client/list")
                return [pick(row, NODE_SHOWN) for row in sorted(rows or [], key=lambda row: (row.get("weight") or 0, row.get("name") or ""))]
            name = str(body.get("name") or "").strip()
            if not name:
                raise ValueError("请填写名称")
            return {"uuid": self._call("POST", "client/add", {"name": name})["uuid"]}
        if rule.path == "nodes/order":
            return self._data("POST", "client/order", self._order(body))
        path = f"client/{self.join(segments[1:2])}"
        action = segments[2:]
        if not action:
            if rule.method == "DELETE":
                return self._data("POST", f"{path}/remove")
            return self._data("POST", f"{path}/edit", self._filled(pick(body, NODE_FIELDS)))
        if action == ["install"]:
            return self._install(self._call("GET", f"{path}/token"))
        if action == ["traffic"]:
            if rule.method == "PUT":
                # 旧的周期设置和额度一起提交，没有改的保持原样。
                current = self._data("GET", f"{path}/traffic") or {}
                merged = {**pick(self._cycle(current), TRAFFIC_FIELDS), **pick(body, TRAFFIC_FIELDS), "preserve_current_usage": True}
                if merged.get("mode") == "fixed_days" and not merged.get("anchor_date"):
                    merged["anchor_date"] = date.today().isoformat()
                self._data("POST", f"{path}/traffic/config", merged)
            return self._cycle(self._data("GET", f"{path}/traffic"))
        if action[-1] == "calibrate":
            self._data("POST", f"{path}/traffic/calibrate", {**self._filled(pick(body, ("target_up", "target_down"))), "suppress_alert": True})
        else:
            self._data("POST", f"{path}/traffic/reset")
        return self._cycle(self._data("GET", f"{path}/traffic"))

    @staticmethod
    def _cycle(found: Any) -> dict[str, Any]:
        shown = pick(found, TRAFFIC_SHOWN)
        # 没有设置时区时返回的是 Local，提交回去会被当成无效的时区。
        return {**shown, "timezone": "" if shown.get("timezone") in {None, "Local"} else shown["timezone"]}

    def _install(self, found: Any) -> dict[str, str]:
        """按官方网页的写法生成接入命令；{options} 由 App 换成选中的安装选项。"""

        token = str((found or {}).get("token") or "")
        if not token:
            raise ServiceError("没有读到这个节点的密钥")
        settings = self._data("GET", "settings/") or {}
        host = str(settings.get("script_domain") or "").strip().rstrip("/") or self.base_url
        if "://" not in host:
            host = f"http://{host}"
        if any(char in host + token for char in " \t\r\n'\"`$;&|<>()\\"):
            raise ServiceError("Komari 的脚本域名格式不正确，请在网页的设置里检查")
        return {
            "linux": f"wget -qO- {AGENT_SCRIPTS}/install.sh | sudo bash -s -- -e {host} -t {token}{{options}}",
            "macos": f"zsh <(curl -sL {AGENT_SCRIPTS}/install.sh) -e {host} -t {token}{{options}}",
            "windows": (
                f"powershell.exe -NoProfile -ExecutionPolicy Bypass -Command \"iwr '{AGENT_SCRIPTS}/install.ps1' -UseBasicParsing -OutFile 'install.ps1';"
                f" & '.\\install.ps1' '-e' '{host}' '-t' '{token}'{{options}}\""
            ),
        }

    def _tasks(self, rule: Rule, segments: list[str], body: dict[str, Any]) -> Any:
        if rule.method == "GET":
            rows = self._data("GET", "ping/") or []
            try:
                stats = {item["id"]: item for item in self.read(KomariClient.ping_stats)}
            except KomariError as exc:
                # 读不到结果时仍然可以管理。
                logger.info("没有读到监测结果：%s", exc)
                stats = {}
            return [{**pick(row, ("id", *TASK_FIELDS)), **self._stat(stats.get(row["id"]))} for row in rows]
        if rule.path == "tasks/order":
            return self._data("POST", "ping/order", self._order(body))
        if rule.method == "DELETE":
            return self._data("POST", "ping/delete", {"id": [int(segments[1])]})
        task = pick(body, TASK_FIELDS)
        if not str(task.get("name") or "").strip() or not str(task.get("target") or "").strip():
            raise ValueError("请填写名称和地址")
        if task.get("type") not in {"icmp", "tcp", "http"} or not isinstance(task.get("interval"), int) or task["interval"] < 1:
            raise ValueError("监测方式或间隔不正确")
        task |= {"clients": task.get("clients") or [], "default_on": bool(task.get("default_on"))}
        if rule.method == "POST":
            return self._data("POST", "ping/add", task)
        return self._data("POST", "ping/edit", {"tasks": [{"id": int(segments[1]), **task}]})

    @staticmethod
    def _stat(found: dict[str, Any] | None) -> dict[str, Any]:
        if not found or not found.get("total"):
            return {"avg": None, "loss": None}
        loss = round(float(found.get("loss") or 0), 1)
        return {"avg": round(float(found.get("avg") or 0)) if loss < 100 else None, "loss": loss}

    def _notifications(self, rule: Rule, segments: list[str], body: dict[str, Any]) -> Any:
        if rule.path == "notifications/test":
            return self._data("POST", "test/sendMessage", timeout=60)
        if rule.path == "notifications/webhook":
            current = (self._data("GET", "notification/channel/configuration", query={"id": "webhook"}) or {}).get("data") or {}
            # 密钥类的内容 App 看不到，没有重新填写就保留原来的。
            merged = {**pick(current, WEBHOOK_FIELDS), **{key: value for key, value in pick(body, WEBHOOK_FIELDS).items() if value is not None}}
            if not str(merged.get("url") or "").strip():
                raise ValueError("请填写 Webhook 地址")
            self._data("POST", "notification/channel/configuration", {"id": "webhook", "data": merged})
        elif rule.method == "PUT":
            grace = body.get("grace_period")
            if not isinstance(grace, int) or grace < 1:
                raise ValueError("离线时长不正确")
            row = {"client": segments[-1], "enable": bool(body.get("enable")), "grace_period": grace}
            return self._data("POST", "notification/offline/edit", [row])
        channels = [str(item.get("id")) for item in self._data("GET", "notification/channels") or [] if isinstance(item, dict)]
        webhook = {}
        if "webhook" in channels:
            webhook = (self._data("GET", "notification/channel/configuration", query={"id": "webhook"}) or {}).get("data") or {}
        return {
            "settings": pick(self._data("GET", "settings/"), SETTING_FIELDS),
            "channels": channels,
            "webhook": {
                **{key: webhook.get(key) or "" for key in WEBHOOK_FIELDS if key not in WEBHOOK_SECRETS},
                "filled": [key for key in WEBHOOK_SECRETS if webhook.get(key)],
            },
            "offline": [pick(row, ("client", "enable", "grace_period")) for row in self._data("GET", "notification/offline") or []],
        }

    def _sessions(self, rule: Rule, segments: list[str]) -> Any:
        if rule.method == "GET":
            found = self._call("GET", "session/get")
            current = found.get("current")
            rows = [
                {
                    "id": row.get("id") or row.get("session"), "current": current in {row.get("id"), row.get("session")},
                    "agent": row.get("latest_user_agent") or row.get("user_agent") or "", "ip": row.get("latest_ip") or row.get("ip") or "",
                    "method": row.get("login_method") or "", "at": row.get("latest_online") or row.get("created_at"),
                } for row in found.get("data") or []
            ]
            # 旧版本用登录凭据本身当编号，不能传给手机。
            if any(len(str(row["id"])) > 32 or row["id"] == self.secret.get("session") for row in rows):
                raise ServiceError("现在的 Komari 版本太旧，请先更新 Komari，或到网页上管理登录设备")
            return sorted(rows, key=lambda row: (row["current"], str(row["at"])), reverse=True)
        if len(segments) == 2:
            return self._data("POST", "session/remove", {"session": segments[1]})
        self._data("POST", "session/remove/all")
        # 自己的登录也一起退出了，马上换新的。
        try:
            self._again()
        except LoginRequired as exc:
            # 开了两步验证时由用户重新登录，退出已经完成。
            logger.info("退出全部设备后需要重新登录：%s", exc)
        return None

    def _logs(self, query: dict[str, str]) -> dict[str, Any]:
        page = query.get("page", "1")
        asked = {"limit": str(LOG_PAGE), "page": page if page.isascii() and page.isdigit() and int(page) else "1"}
        if query.get("q"):
            asked["q"] = query["q"][:100]
        found = self._data("GET", "logs", query=asked) or {}
        # 第一行是概要，后面的明细可能包含设置里的密钥。
        items = [
            {"id": row.get("id"), "text": str(row.get("message") or "").split("\n", 1)[0][:300], "ip": row.get("ip") or "", "type": row.get("msg_type") or "", "at": row.get("time")}
            for row in found.get("logs") or [] if parse_time(row.get("time"))
        ]
        return {"items": items, "total": found.get("total") or 0}
