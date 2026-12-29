import json
import time
from datetime import datetime, timedelta, timezone

import httpx

from app.services.renewlet import RATE_FEEDS, RenewletClient


EMAIL, PASSWORD, CODE = "me@example.com", "correct-horse", "123456"
FIELDS = {
    "name", "logo", "price", "currency", "billingCycle", "customDays", "customCycleUnit", "oneTimeTermCount", "oneTimeTermUnit", "category", "status",
    "pinned", "publicHidden", "paymentMethod", "startDate", "nextBillingDate", "autoRenew", "autoCalculateNextBillingDate", "trialEndDate", "website",
    "notes", "tags", "reminderDays", "repeatReminderEnabled", "repeatReminderInterval", "repeatReminderWindow", "costSharing", "extra", "balance", "balanceCurrency",
}


def day(offset: int) -> str:
    return (datetime.now(timezone(timedelta(hours=8))).date() + timedelta(days=offset)).isoformat()


def item(item_id: str, name: str, price: str, currency: str, due: int, **values) -> dict:
    return {
        "id": item_id, "name": name, "price": price, "currency": currency, "billingCycle": "monthly", "category": "hosting_domains", "status": "active",
        "pinned": False, "publicHidden": False, "paymentMethod": "paypal", "startDate": None, "nextBillingDate": day(due), "autoRenew": False,
        "autoCalculateNextBillingDate": False, "reminderDays": -1, "tags": [], "repeatReminderEnabled": False, "repeatReminderInterval": "12h",
        "repeatReminderWindow": "72h", "extra": {}, "updatedAt": "2026-12-01T00:00:00.123Z", **values,
    }


class FakeRenewlet:
    """按 Renewlet 0.3.41 的源码模拟：登录状态在 Cookie 里，修改要带防跨站的内容，不认识的字段一律拒绝。"""

    def __init__(self) -> None:
        self.requests: list[tuple[str, str]] = []
        self.password, self.mfa, self.turnstile = PASSWORD, False, False
        self.sessions: dict[str, str] = {}
        self.logins = 0
        self.lifetime = 30 * 86400
        self.version = "0.3.41"
        self.broken: set[str] = set()
        self.tokens: dict[str, dict] = {}
        self.items = {found["id"]: found for found in [
            item("vps", "香港 VPS", "8", "USD", 1, website="https://vps.example.com", notes="跑备份脚本"),
            item("domain", "example.org", "120", "CNY", 20, billingCycle="annual", autoRenew=True),
            item("music", "音乐会员", "15", "CNY", 12, autoRenew=True, category="music", reminderDays=-2),
            item("old", "旧服务", "30", "CNY", -3, status="cancelled"),
        ]}
        self.settings = {"defaultCurrency": "CNY", "timezone": "Asia/Shanghai", "notificationReminderDays": 3, "monthlyBudget": "100", "exchangeRateProvider": "frankfurter", "enabledChannels": []}
        self.config = {"categories": [], "statuses": [], "paymentMethods": [], "currencies": []}
        self.rates: dict | None = {"USD": 1, "CNY": 7, **{f"X{chr(65 + index)}{chr(65 + index)}": 2 for index in range(12)}}
        self.snapshots: list[dict] = []

    def client(self, base_url: str, secret: dict | None = None, save=lambda _secret: None) -> RenewletClient:
        return RenewletClient(base_url, secret, save, lambda **kwargs: httpx.Client(transport=httpx.MockTransport(self.respond), **kwargs))

    @staticmethod
    def ok(data=None, status: int = 200, cookies: list[str] = ()) -> httpx.Response:
        return httpx.Response(status, json={"ok": True, "data": data or {}}, headers=[("set-cookie", value) for value in cookies])

    @staticmethod
    def fail(status: int, message: str, code: str = "INVALID_PAYLOAD") -> httpx.Response:
        return httpx.Response(status, json={"error": {"code": code, "message": message}})

    def respond(self, request: httpx.Request) -> httpx.Response:
        if str(request.url) == RATE_FEEDS["frankfurter"] and self.rates:
            return httpx.Response(200, json=[{"date": "2026-12-28", "base": "USD", "quote": code, "rate": rate} for code, rate in self.rates.items()])
        if request.url.host != "renew.example.net":
            return httpx.Response(503)
        path, body = request.url.path, json.loads(request.content) if request.content else None
        self.requests.append((request.method, path))
        if path.removeprefix("/api/app/") in self.broken:
            return httpx.Response(200, text="<!doctype html>")
        if path.startswith("/api/public/v1/"):
            return self.public(path.removeprefix("/api/public/v1/"), request)
        path = path.removeprefix("/api/app/")
        unsafe = request.method != "GET"
        if unsafe and request.headers.get("sec-fetch-site") != "same-origin" and request.headers.get("origin") != "https://renew.example.net":
            return self.fail(403, "登录已过期", "FORBIDDEN")
        if path == "status":
            return self.ok({"setupRequired": False, "turnstile": {"enabled": self.turnstile, "siteKey": ""}})
        if path == "auth/login":
            return self.login(body)
        if path == "auth/mfa/verify":
            if body != {"method": "totp" if len(body["code"]) == 6 else "recovery_code", "ticketId": "ticket-1", "code": body["code"]} or body["code"] not in {CODE, "recovery-1"}:
                return self.fail(400, "验证码无效")
            return self.session()
        cookies = dict(part.split("=", 1) for part in request.headers.get("cookie", "").split("; ") if "=" in part)
        csrf = self.sessions.get(cookies.get("renewlet_session", ""))
        if not csrf:
            return self.fail(401, "请先登录", "UNAUTHORIZED")
        if unsafe and request.headers.get("x-renewlet-csrf") != csrf:
            return self.fail(403, "登录已过期", "FORBIDDEN")
        if request.method in {"POST", "PUT", "PATCH"} and body is None:
            return self.fail(400, "请求内容无效")
        if path == "auth/logout":
            self.sessions.pop(cookies["renewlet_session"])
            return self.ok()
        return self.private(request.method, path, body or {}, request)

    def login(self, body: dict) -> httpx.Response:
        self.logins += 1
        if self.turnstile:
            return self.fail(400, "请完成人机验证", "TURNSTILE_REQUIRED")
        if body != {"email": EMAIL, "password": self.password}:
            return self.fail(400, "邮箱或密码错误")
        if self.mfa:
            return self.ok({"type": "mfa_required", "ticketId": "ticket-1", "expiresAt": "2027-01-01T00:00:00Z", "methods": ["totp", "recovery_code"]})
        return self.session()

    def session(self) -> httpx.Response:
        name = f"session-{len(self.sessions) + self.logins}"
        self.sessions[name] = f"csrf-{name}"
        expires = datetime.fromtimestamp(time.time() + self.lifetime, timezone.utc).isoformat().replace("+00:00", "Z")
        options = "Path=/; Max-Age=2592000; SameSite=Lax; Secure"
        return self.ok(
            {"type": "session", "session": {"expiresAt": expires}, "user": {"id": "u1", "email": EMAIL, "name": "me", "role": "admin", "banned": False}},
            cookies=[f"renewlet_session={name}; {options}; HttpOnly", f"renewlet_csrf=csrf-{name}; {options}"],
        )

    def public(self, path: str, request: httpx.Request) -> httpx.Response:
        if request.headers.get("authorization", "").removeprefix("Bearer ") not in {token["plain"] for token in self.tokens.values()}:
            return self.fail(401, "Token 无效", "UNAUTHORIZED")
        if path == "me":
            return self.ok({"scopes": ["read"]})
        if path == "subscriptions":
            # 每页两条，用来检查翻页。
            start, rows = int(request.url.params.get("cursor") or 0), list(self.items.values())
            return self.ok({"subscriptions": rows[start:start + 2], "nextCursor": str(start + 2) if start + 2 < len(rows) else None})
        found = self.items.get(path.removeprefix("subscriptions/"))
        return self.ok({"subscription": found}) if found else self.fail(404, "NOT_FOUND")

    def private(self, method: str, path: str, body: dict, request: httpx.Request) -> httpx.Response:
        parts = path.split("/")
        if path == "subscriptions/export":
            return self.ok({"subscriptions": list(self.items.values())})
        if path == "settings":
            if method == "PUT":
                self.settings |= {key: value for key, value in body.items() if key != "secretUpdates"}
            return self.ok({"settings": self.settings, "secretStatus": {"telegramBotToken": {"configured": False}}})
        if path == "custom-config":
            if method == "PUT":
                if set(body) != {"config"} or set(body["config"]) != set(self.config):
                    return self.fail(400, "请求内容无效")
                self.config = body["config"]
            return self.ok({"config": self.config})
        if path == "system/version":
            return self.ok({"currentVersion": self.version})
        if path == "exchange-rate-snapshots":
            return self.ok({"snapshots": self.snapshots})
        if parts[0] == "api-tokens":
            return self.api_tokens(method, parts, body)
        if parts[-1] in {"calendar-feed", "rotate"} or path == "public-status-page":
            key, field = ("publicStatusPage", "pageUrl") if path == "public-status-page" else ("calendarFeed", "feedUrl")
            return self.ok({key: {"enabled": True, field: f"https://renew.example.net/calendar/renewals.ics?token={method}"}})
        if path == "notifications/history":
            return self.ok({"jobs": [], "status": request.url.params.get("status"), "limit": 20, "offset": 0, "hasMore": False})
        if parts[0] == "subscriptions":
            return self.subscriptions(method, parts, body)
        return self.fail(404, "NOT_FOUND", "NOT_FOUND")

    def api_tokens(self, method: str, parts: list[str], body: dict) -> httpx.Response:
        if method == "POST":
            token_id = f"t{len(self.tokens) + 1}"
            self.tokens[token_id] = {"plain": f"rlt_{token_id:x<43}", "shown": {"id": token_id, "name": body["name"], "tokenPrefix": "rlt_ab", "scopes": ["read"], "createdAt": "2026-12-28"}}
            return self.ok({"token": self.tokens[token_id]["shown"], "plainToken": self.tokens[token_id]["plain"]}, 201)
        if method == "DELETE":
            return self.ok() if self.tokens.pop(parts[1], None) else self.fail(404, "NOT_FOUND")
        return self.ok({"tokens": [token["shown"] for token in self.tokens.values()]})

    def subscriptions(self, method: str, parts: list[str], body: dict) -> httpx.Response:
        renewing = parts[-1] == "renew"
        guards = {"expectedUpdatedAt", "expectedNextBillingDate"} if renewing else {"expectedUpdatedAt"}
        known = {"mode", "price", "currency", "startDate", "nextBillingDate", "autoCalculateNextBillingDate"} if renewing else FIELDS
        if self.version >= "0.3.38":
            known = known | guards
        if set(body) - known or (renewing and self.version >= "0.3.38" and guards - set(body)):
            return self.fail(400, "请求内容无效")
        if method == "POST" and len(parts) == 1:
            self.items["new"] = {**item("new", "", "0", "CNY", 1), **body}
            return self.ok({"subscription": self.items["new"]}, 201)
        found = self.items.get(parts[1])
        if not found:
            return self.fail(404, "NOT_FOUND", "NOT_FOUND")
        if method == "DELETE":
            del self.items[parts[1]]
            return self.ok()
        if body.get("expectedUpdatedAt", found["updatedAt"]) != found["updatedAt"]:
            return self.fail(409, "conflict", "SUBSCRIPTION_RENEW_CONFLICT")
        if method != "GET":
            found |= {key: value for key, value in body.items() if key in FIELDS} | {"updatedAt": "2026-12-28T00:00:00.456Z"}
        return self.ok({"subscription": found})


