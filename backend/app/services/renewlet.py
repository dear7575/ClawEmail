import logging
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, timedelta, timezone
from http.cookies import SimpleCookie
from typing import Any
from urllib.parse import urlsplit, urlunsplit
from zoneinfo import ZoneInfo

import httpx

from app.db.mail_time import CLAW_TIMEZONE
from app.services.outside import SLOW_SECONDS, TIMEOUT_SECONDS, CodeRequired, LoginRequired, Outside, Rule, ServiceError, clean, issue, parse_time
from app.services.renewlet_lists import BUILT_IN_PAYMENTS, COLORS, CURRENCIES, complete
from app.services.renewlet_math import add_term, is_buyout, monthly, number, own_share, parse_day, pay_dates, renew_date, statistics, status_of


logger = logging.getLogger(__name__)
SESSION_COOKIE = "renewlet_session"
CSRF_COOKIE = "renewlet_csrf"
# 登录 30 天后失效且不会顺延，提前一天重新登录。
RENEW_MARGIN = 24 * 3600
TOKEN_NAME = "Norhaven"
TOKEN_PREFIX = "rlt_"
DUE_DAYS = 30
# 过期太久的不再提醒。
OVERDUE_DAYS = 30
DATES_MONTHS = 12
PAGE_SIZE = 100
MAX_PAGES = 50
RATE_SECONDS = 12 * 3600
RATE_RETRY_SECONDS = 1800
RATE_TIMEOUT = 8
RATE_FEEDS = {
    "frankfurter": f"https://api.frankfurter.dev/v2/rates?base=USD&quotes={','.join(CURRENCIES)}",
    "floatrates": "https://www.floatrates.com/daily/usd.json",
    "exchange-api": "https://cdn.jsdelivr.net/npm/@fawazahmed0/currency-api@latest/v1/currencies/usd.min.json",
}
# 登录不能自动恢复时的原因。
BLOCKED = {
    "code": "登录已到期，需要输入验证码",
    "password": "密码不正确，可能已经改过，请重新登录",
    "robot": "Renewlet 开启了人机验证，不能用账号登录，请改用只读 Token",
}
READONLY = {
    "token": "用的是只读 Token。要在手机上修改，请改用账号登录。",
    "changed": "Renewlet 升级后，修改用的接口变了。更新 Norhaven 后可以恢复。",
}
MESSAGES = {
    "SUBSCRIPTION_RENEW_CONFLICT": "刚刚在别处改过，请刷新后再试",
    "SUBSCRIPTION_UPDATE_CONFLICT": "刚刚在别处改过，请刷新后再试",
    "SUBSCRIPTION_RENEW_NOT_ALLOWED": "这一项现在不能手动续费",
}
SECRET_SETTINGS = {
    "telegramBotToken", "notifyxApiKey", "webhookUrl", "webhookHeaders", "dingtalkWebhookUrl", "dingtalkSecret", "wechatWebhookUrl",
    "smtpPassword", "barkDeviceKey", "serverchanSendKey", "discordWebhookUrl", "pushplusToken", "apiKey",
}
SYMBOLS = {"CNY": "¥", "USD": "$", "EUR": "€", "GBP": "£", "JPY": "JP¥", "HKD": "HK$", "TWD": "NT$", "KRW": "₩", "SGD": "S$"}
FEED = ("calendar-feed", "subscriptions/{name}/calendar-feed")


class Changed(ServiceError):
    """接口没有找到或返回的内容不认识，多半是服务升级后有变化。"""


class Rejected(ServiceError):
    """提交的内容没有通过检查，什么都没有写入。"""


class Refused(ServiceError):
    """登录没有成功；[reason] 见 BLOCKED，为空时以后还可以再试。"""

    def __init__(self, message: str, reason: str = "") -> None:
        super().__init__(message)
        self.reason = reason


def money(amount: float, currency: str) -> str:
    """金额的写法，没有常用符号的写货币代码。"""

    text = f"{amount:,.2f}".removesuffix(".00")
    return f"{SYMBOLS[currency]}{text}" if currency in SYMBOLS else f"{text} {currency}"


def when(days: int) -> str:
    """离今天几天的说法。"""

    return {0: "今天", 1: "明天", 2: "后天"}.get(days, f"{days} 天后")


def _rules() -> list[Rule]:
    rules = [
        # 主页要用的内容一次读完，日期推算、汇率换算和统计都在服务器上做。
        Rule("GET", "home", slow=True),
        Rule("GET", "subscriptions/export"),
        Rule("GET", "subscriptions/calendar-feeds", query=frozenset({"limit", "offset"})),
        Rule("POST", "subscriptions", "新增续费项目"),
        Rule("GET", "subscriptions/{name}"),
        Rule("PATCH", "subscriptions/{name}", "修改续费项目"),
        Rule("DELETE", "subscriptions/{name}", "删除续费项目"),
        Rule("POST", "subscriptions/{name}/renew", "标记已续费"),
        Rule("GET", "settings"),
        Rule("PUT", "settings", "修改 Renewlet 设置"),
        Rule("GET", "custom-config"),
        Rule("PUT", "custom-config", "修改分类和付款方式"),
        Rule("GET", "notifications/overview"),
        Rule("GET", "notifications/history", query=frozenset({"status", "limit", "offset"})),
        Rule("POST", "notifications/test", "发送测试提醒", slow=True),
        Rule("POST", "notifications/run", "立即检查提醒", slow=True),
        Rule("GET", "api-tokens"),
        Rule("POST", "api-tokens", "创建只读 Token"),
        Rule("DELETE", "api-tokens/{name}", "删除只读 Token"),
        Rule("GET", "public-status-page"),
        Rule("POST", "public-status-page", "开启公开状态页"),
        Rule("PATCH", "public-status-page", "修改公开状态页"),
        Rule("DELETE", "public-status-page", "关闭公开状态页"),
    ]
    for path in FEED:
        rules += [
            Rule("GET", path),
            Rule("POST", path, "创建日历订阅"),
            Rule("POST", f"{path}/rotate", "更换日历订阅链接"),
            Rule("DELETE", path, "关闭日历订阅"),
        ]
    return rules


class RenewletClient(Outside):
    """通过 Renewlet 网页使用的接口管理续费项目。"""

    kind = "renewlet"
    label = "Renewlet"
    RULES = _rules()
    # 同一账号正在使用的登录状态，几个请求同时发现到期时只登录一次。
    sessions: dict[tuple[str, str], dict[str, Any]] = {}
    locks: dict[tuple[str, str], threading.Lock] = {}
    guard_lock = threading.Lock()
    # 用只读 Token 时读不到设置和分类名称，沿用上次读到的。
    views: dict[str, dict[str, Any]] = {}
    rates: dict[str, dict[str, Any]] = {}

    # ---------- 登录 ----------

    def sign_in(self, form: dict[str, str]) -> None:
        """用账号密码或只读 Token 登录。密码要保存下来，30 天到期后用它自动重新登录。"""

        share = form.get("share", "")
        if form.get("token"):
            self._use_token(form["token"], share)
            return
        same = self.previous.get("base_url") == self.base_url and self.previous.get("method") == "account"
        account = form.get("account") or (self.previous.get("account", "") if same else "")
        same = same and account == self.previous.get("account")
        # 只是补验证码时不用再填一次密码。
        password = form.get("password") or (self.previous.get("password", "") if same else "")
        if not account or not password:
            raise ValueError("请填写邮箱和密码")
        kept = {key: self.previous[key] for key in ("token", "tokenId") if same and self.previous.get(key)}
        self.secret = {"method": "account", "account": account, "password": password, "share": share, **kept}
        status = self._read(self.http("GET", "/api/app/status", headers=self._headers()))
        if (status.get("turnstile") or {}).get("enabled"):
            raise ServiceError(BLOCKED["robot"])
        self._password_login()
        self._finish()

    def _use_token(self, token: str, share: str) -> None:
        if not token.startswith(TOKEN_PREFIX):
            raise ValueError("只读 Token 以 rlt_ 开头，在 Renewlet 的设置里创建")
        self.secret = {"method": "token", "token": token, "share": share}
        try:
            self._public("me")
        except LoginRequired as exc:
            raise ServiceError("Token 不正确或已删除") from exc
        self.remember(self.secret)

    def enter_code(self, state: dict[str, Any], code: str) -> None:
        """提交身份验证器的 6 位验证码，或一条恢复码。"""

        method = "totp" if len(code) == 6 and code.isdigit() else "recovery_code"
        body = {"method": method, "ticketId": state["ticket"], "code": code}
        try:
            self._accept(self.http("POST", "/api/app/auth/mfa/verify", json=body, headers=self._headers(True)))
        except Refused as exc:
            raise ServiceError("验证码不正确") from exc
        self._finish()

    def _password_login(self) -> None:
        body = {"email": self.secret["account"], "password": self.secret["password"]}
        found = self._accept(self.http("POST", "/api/app/auth/login", json=body, headers=self._headers(True)))
        if found.get("type") == "mfa_required":
            raise CodeRequired({"ticket": str(found.get("ticketId"))}, "recovery_code" in (found.get("methods") or []))

    def _accept(self, response: httpx.Response) -> dict[str, Any]:
        """读取登录结果，登录状态在 Cookie 里。"""

        if response.status_code in {400, 401, 403}:
            code, message = self._error(response)
            if code.startswith("TURNSTILE"):
                raise Refused(BLOCKED["robot"], "robot")
            raise Refused(message or "邮箱或密码不正确", "password")
        found = self._read(response)
        if found.get("type") == "mfa_required":
            return found
        jar = SimpleCookie()
        for value in response.headers.get_list("set-cookie"):
            jar.load(value)
        if SESSION_COOKIE not in jar or CSRF_COOKIE not in jar:
            raise Changed("登录成功，但没有收到登录状态，可能是 Renewlet 的版本不兼容")
        expires = parse_time(str((found.get("session") or {}).get("expiresAt") or "").replace("Z", "+00:00"))
        state = {
            "session": jar[SESSION_COOKIE].value, "csrf": jar[CSRF_COOKIE].value,
            "until": int(expires.timestamp()) if expires else int(time.time()) + 29 * 86400,
        }
        self.secret = {key: value for key, value in self.secret.items() if key != "blocked"} | state
        self.sessions[self._key()] = state
        return found

    def _finish(self) -> None:
        """登录成功后留一个只读 Token，登录到期或接口变化时还能查看。"""

        self.remember(self.secret)
        if self.secret.get("token"):
            try:
                self._public("me")
                return
            except ServiceError:
                self.secret = {key: value for key, value in self.secret.items() if key not in {"token", "tokenId"}}
        try:
            made = self._call("POST", "api-tokens", {"name": TOKEN_NAME})
            self.remember({**self.secret, "token": made["plainToken"], "tokenId": made["token"]["id"]})
        except (ServiceError, LookupError, KeyError, TypeError) as exc:
            logger.warning("没有创建只读 Token：%s", exc)

    def leave(self) -> None:
        """移除服务时删掉自己创建的 Token 并退出登录。"""

        if self.secret.get("method") != "account" or self.secret.get("blocked"):
            return
        if self.secret.get("tokenId"):
            self._call("DELETE", f"api-tokens/{self.secret['tokenId']}")
        self._call("POST", "auth/logout", {})
        self.sessions.pop(self._key(), None)

    def _key(self) -> tuple[str, str]:
        return self.base_url, str(self.secret.get("account") or "")

    def _ensure_session(self) -> None:
        """登录快到期时重新登录。"""

        if self.secret.get("method") != "account":
            raise LoginRequired(READONLY["token"])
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
            except CodeRequired as exc:
                self._block("code")
                raise LoginRequired(BLOCKED["code"]) from exc
            except Refused as exc:
                self._block(exc.reason)
                raise LoginRequired(BLOCKED[exc.reason]) from exc
            self.remember(self.secret)

    def _block(self, reason: str) -> None:
        self.remember({**self.secret, "blocked": reason})

    # ---------- 请求 ----------

    def _headers(self, unsafe: bool = False) -> dict[str, str]:
        """网页提交时会带的内容；没有它们会被当成跨站请求拒绝。"""

        headers = {"x-renewlet-locale": "zh-CN", "accept-language": "zh-CN"}
        if self.secret.get("session"):
            headers["cookie"] = f"{SESSION_COOKIE}={self.secret['session']}; {CSRF_COOKIE}={self.secret['csrf']}"
        if unsafe:
            headers |= {"origin": "{0.scheme}://{0.netloc}".format(urlsplit(self.base_url)), "sec-fetch-site": "same-origin"}
            if self.secret.get("csrf"):
                headers["x-renewlet-csrf"] = self.secret["csrf"]
        return headers

    def _error(self, response: httpx.Response) -> tuple[str, str]:
        body = self.parse(response)
        error = body.get("error") if isinstance(body, dict) else None
        return (str(error.get("code") or ""), str(error.get("message") or "")) if isinstance(error, dict) else ("", "")

    def _read(self, response: httpx.Response) -> dict[str, Any]:
        if response.status_code < 400:
            try:
                body = response.json()
            except ValueError as exc:
                raise Changed(f"这个地址返回的不是 {self.label} 的内容") from exc
            if not isinstance(body, dict) or body.get("ok") is not True or not isinstance(body.get("data"), dict):
                raise Changed(f"这个地址返回的不是 {self.label} 的内容")
            return body["data"]
        if response.status_code == 404:
            raise LookupError("没有找到，可能已被删除")
        if response.status_code == 429:
            raise ServiceError("尝试次数过多，请过几分钟再试")
        code, message = self._error(response)
        if response.status_code == 401:
            raise LoginRequired("登录已失效，请重新登录")
        kind = Rejected if response.status_code == 400 else ServiceError
        raise kind(MESSAGES.get(code) or f"{self.label}：{message or f'返回错误 {response.status_code}'}"[:600])

    def _call(self, method: str, path: str, body: Any = None, query: dict[str, str] | None = None, timeout: float = TIMEOUT_SECONDS) -> dict[str, Any]:
        """用登录状态请求；登录被提前取消时重新登录一次。"""

        self._ensure_session()
        options: dict[str, Any] = {"params": query} if query else {}
        if method in {"POST", "PUT", "PATCH"}:
            options["json"] = {} if body is None else body

        def once() -> httpx.Response:
            return self.http(method, f"/api/app/{path}", timeout, headers=self._headers(method != "GET"), **options)

        response = once()
        if response.status_code == 401:
            self._again()
            response = once()
        return self._read(response)

    def _public(self, path: str, query: dict[str, Any] | None = None) -> dict[str, Any]:
        """用只读 Token 请求。"""

        options = {"params": query} if query else {}
        return self._read(self.http("GET", f"/api/public/v1/{path}", headers={"authorization": f"Bearer {self.secret['token']}"}, **options))

    def send(self, rule: Rule, segments: list[str], query: dict[str, str], body: Any) -> Any:
        """执行 App 发来的请求。"""

        path = self.join(segments)
        if rule.path == "home":
            return self.home()
        if rule.path == "custom-config":
            return self._config() if rule.method == "GET" else self._save_config(body or {})
        if rule.path == "subscriptions/{name}" and rule.method == "GET":
            return self._one(path)
        found = self._send(rule, path, body, query)
        if rule.path == "settings":
            return self._settings(found)
        if rule.path == "api-tokens" and rule.method == "GET":
            return [{**token, "own": token.get("id") == self.secret.get("tokenId")} for token in found.get("tokens") or []]
        if rule.path == "api-tokens/{name}" and segments[1] == self.secret.get("tokenId"):
            self.remember({key: value for key, value in self.secret.items() if key not in {"token", "tokenId"}})
        return self._outer(found)

    def _send(self, rule: Rule, path: str, body: Any, query: dict[str, str]) -> dict[str, Any]:
        timeout = SLOW_SECONDS if rule.slow else TIMEOUT_SECONDS
        try:
            return self._call(rule.method, path, body, query, timeout)
        except Rejected:
            # 旧版不认识这两个防冲突的字段，会整个拒绝，去掉后再提交一次。
            extra = {"expectedUpdatedAt", "expectedNextBillingDate"} & set(body or {}) if rule.path.startswith("subscriptions/{name}") else set()
            if not extra or self._modern():
                raise
        return self._call(rule.method, path, {key: value for key, value in body.items() if key not in extra}, query, timeout)

    def _modern(self) -> bool:
        """判断是不是 0.3.38 以后的版本；读不到时当作是。"""

        try:
            version = str(self._call("GET", "system/version").get("currentVersion") or "")
            return tuple(int(part) for part in version.removeprefix("v").split("-")[0].split(".")[:3]) >= (0, 3, 38)
        except (ServiceError, LookupError, ValueError):
            return True

    def _outer(self, value: Any) -> Any:
        """日历和状态页的链接按请求地址生成；服务器走内网时换成对外的域名。"""

        share = self.secret.get("share")
        if not share:
            return value
        if isinstance(value, dict):
            return {key: self._swap(item, share) if key in {"feedUrl", "pageUrl"} and isinstance(item, str) else self._outer(item) for key, item in value.items()}
        return [self._outer(item) for item in value] if isinstance(value, list) else value

    @staticmethod
    def _swap(url: str, share: str) -> str:
        target, outer = urlsplit(url), urlsplit(share)
        return urlunsplit((outer.scheme, outer.netloc, target.path, target.query, target.fragment))

    def _settings(self, found: dict[str, Any]) -> dict[str, Any]:
        settings = found.get("settings") or {}
        # 旧版会返回密钥原文。
        status = found.get("secretStatus") or {key: {"configured": bool(settings.get(key))} for key in SECRET_SETTINGS if key in settings}
        return {"settings": clean(settings, SECRET_SETTINGS), "secretStatus": status}

    def _config(self) -> dict[str, Any]:
        return complete(self._call("GET", "custom-config").get("config") or {})

    def _save_config(self, changes: dict[str, Any]) -> dict[str, Any]:
        """只换掉提交的列表，其余保持 Renewlet 里最新的内容。"""

        allowed = {"categories", "paymentMethods", "currencies"}
        if not changes or set(changes) - allowed or not all(isinstance(value, list) and value for value in changes.values()):
            raise ValueError("提交的内容不正确")
        config = {**self._config(), **changes}
        config["categories"] = [
            item if item.get("color") else {**item, "color": f"hsl({COLORS[index % len(COLORS)]})"} for index, item in enumerate(config["categories"])
        ]
        if BUILT_IN_PAYMENTS - {item.get("value") for item in config["paymentMethods"]}:
            raise ValueError("自带的付款方式不能删除")
        return complete(self._call("PUT", "custom-config", {"config": config}).get("config") or config)

    def _one(self, path: str) -> dict[str, Any]:
        try:
            return self._call("GET", path)["subscription"]
        except LoginRequired:
            if not self.secret.get("token"):
                raise
            return self._public(path)["subscription"]

    def guard(self, rule: Rule, segments: list[str], body: Any, hosts: set[str]) -> str:
        """返回操作对象的名称。"""

        if rule.path.startswith("subscriptions/{name}"):
            return str(self._call("GET", self.join(segments[:2]))["subscription"].get("name") or "")
        return str((body or {}).get("name") or "") if isinstance(body, dict) else ""

    # ---------- 主页 ----------

    def _load(self) -> dict[str, Any]:
        """读取项目、设置和分类；不能用账号读取时改用只读 Token。"""

        reason, error = "", None
        if self.secret.get("method") == "token":
            reason = "token"
        else:
            try:
                return self._load_account()
            except LoginRequired as exc:
                reason, error = "login", exc
            except (Changed, LookupError, KeyError, TypeError) as exc:
                reason, error = "changed", exc
            if not self.secret.get("token"):
                raise error if isinstance(error, ServiceError) else Changed("返回的内容无法识别，可能是 Renewlet 升级后有变化")
        items, cursor = [], None
        for _ in range(MAX_PAGES):
            page = self._public("subscriptions", {"limit": PAGE_SIZE} | ({"cursor": cursor} if cursor else {}))
            items += page["subscriptions"]
            cursor = page.get("nextCursor")
            if not cursor:
                break
        view = self.views.get(self.base_url) or {"settings": {}, "config": complete({})}
        return {**view, "items": items, "reason": reason, "note": str(error) if reason == "login" else READONLY[reason]}

    def _load_account(self) -> dict[str, Any]:
        self._ensure_session()
        with ThreadPoolExecutor(max_workers=3) as executor:
            settings = executor.submit(self._call, "GET", "settings")
            config = executor.submit(self._config)
            items = self._items()
            view = {"settings": clean(settings.result()["settings"], SECRET_SETTINGS), "config": config.result()}
        self.views[self.base_url] = view
        return {**view, "items": items, "reason": "", "note": ""}

    def _items(self) -> list[dict[str, Any]]:
        try:
            # 导出接口一次返回全部内容，包括备注和官网。
            return self._call("GET", "subscriptions/export")["subscriptions"]
        except LookupError:
            return self._call("GET", "subscriptions/index")["subscriptions"]

    def _today(self, settings: dict[str, Any]) -> date:
        try:
            zone = ZoneInfo(settings["timezone"])
        except (KeyError, ValueError, OSError):
            zone = CLAW_TIMEZONE
        return datetime.now(zone).date()

    def home(self) -> dict[str, Any]:
        """主页、日历和统计需要的全部内容。"""

        found = self._load()
        items, settings = found["items"], found["settings"]
        today = self._today(settings)
        used = {str(item.get("currency") or "") for item in items}
        currency = settings.get("defaultCurrency") or max(sorted(used), key=lambda code: sum(item.get("currency") == code for item in items), default="CNY")
        # 只有一种货币时不需要汇率。
        rates = self._rates(settings.get("exchangeRateProvider") or "frankfurter", found["reason"] == "") if used - {currency} else {}

        def exchange(amount: float, source: str, target: str) -> float | None:
            if source == target:
                return amount
            return amount / rates[source] * rates[target] if rates.get(source) and rates.get(target) else None

        def convert(amount: float, source: str) -> float | None:
            return exchange(amount, source, currency)

        def full(item: dict[str, Any]) -> float:
            return number(item.get("price"))

        def share(item: dict[str, Any]) -> float:
            return own_share(item, exchange)

        until = add_term(today, DATES_MONTHS, "month")
        shown = []
        for item in items:
            renewed = renew_date(item, today)
            shown.append({
                **item, "effective": status_of(item, today), "buyout": is_buyout(item), "monthly": round(monthly(item, full(item)), 2),
                "share": share(item), "renewTo": renewed and renewed.isoformat(),
                "dates": [day.isoformat() for day in pay_dates(item, today, until)],
            })
        budget = number(settings.get("monthlyBudget"))
        return {
            "readonly": found["reason"], "note": found["note"], "today": today.isoformat(), "currency": currency, "timezone": settings.get("timezone") or "",
            "reminderDays": settings.get("notificationReminderDays", 3), "config": found["config"], "subscriptions": shown,
            "due": self._due(items, today, convert),
            "stats": {"total": statistics(items, today, convert, full, budget), "personal": statistics(items, today, convert, share, budget)},
        }

    @staticmethod
    def _due(items: list[dict[str, Any]], today: date, convert: Any) -> dict[str, Any]:
        """未来 30 天要付的钱：每种货币各多少，合计多少；缺汇率时没有合计。"""

        sums: dict[str, float] = {}
        count = 0
        for item in items:
            times = len(pay_dates(item, today, today + timedelta(days=DUE_DAYS)))
            if times:
                count += 1
                code = str(item.get("currency") or "")
                sums[code] = sums.get(code, 0.0) + number(item.get("price")) * times
        converted = [convert(amount, code) for code, amount in sums.items()]
        total = None if None in converted else round(sum(converted), 2)
        return {"days": DUE_DAYS, "count": count, "total": total, "sums": [{"currency": code, "amount": round(amount, 2)} for code, amount in sums.items()]}

    # ---------- 汇率 ----------

    def _rates(self, provider: str, signed: bool) -> dict[str, float]:
        """以美元为基准的汇率。和网页一样直接向汇率网站读取，请求里不带任何自己的内容。"""

        cached = self.rates.get(provider)
        if cached and time.time() < cached["until"]:
            return cached["rates"]
        order = [provider, *(name for name in RATE_FEEDS if name != provider)]
        with ThreadPoolExecutor(max_workers=len(order)) as executor:
            found = next((rates for rates in executor.map(self._feed, order) if rates), None)
        fresh = bool(found)
        if not found and cached:
            found = cached["rates"]
        if not found and signed:
            try:
                snapshots = self._call("GET", "exchange-rate-snapshots").get("snapshots") or []
                found = max(snapshots, key=lambda item: str(item.get("month"))).get("rates") if snapshots else None
            except (ServiceError, LookupError):
                found = None
        self.rates[provider] = {"rates": found or {}, "until": time.time() + (RATE_SECONDS if fresh else RATE_RETRY_SECONDS)}
        return found or {}

    def _feed(self, provider: str) -> dict[str, float]:
        try:
            with self.client_factory(timeout=RATE_TIMEOUT) as client:
                body = client.get(RATE_FEEDS[provider]).raise_for_status().json()
            if provider == "frankfurter":
                pairs = [(row["quote"], row["rate"]) for row in body]
            elif provider == "floatrates":
                pairs = [(row["alphaCode"], row["rate"]) for row in body.values()]
            else:
                pairs = list(body["usd"].items())
            rates = {str(code).upper(): float(rate) for code, rate in pairs if float(rate) > 0}
            return {**rates, "USD": 1.0} if len(rates) > 10 else {}
        except (httpx.HTTPError, ValueError, KeyError, TypeError, AttributeError) as exc:
            logger.warning("读取汇率失败：provider=%s error=%s", provider, exc)
            return {}

    # ---------- 概况 ----------

    def overview(self) -> dict[str, Any]:
        """读取续费项目，找出快到期和已经过期的。"""

        found = self._load()
        today = self._today(found["settings"])
        items, days = found["items"], found["settings"].get("notificationReminderDays", 3)
        running = [item for item in items if status_of(item, today) in {"active", "trial"}]
        due = self._due(items, today, lambda *_: None)["count"]
        shown: dict[str, Any] = {
            "summary": " · ".join([f"{len(running)} 项使用中", *([f"{DUE_DAYS} 天内 {due} 项要付"] if due else [])]),
            "issues": [found_issue for item in items if (found_issue := self._reminder(item, today, days))],
            "counts": {"total": len(items), "running": len(running), "due": due},
        }
        # 登录到期后靠只读 Token 仍能提醒续费，但要告诉用户去重新登录。
        return {**shown, "state": "login", "error": found["note"], "partial": True} if found["reason"] == "login" else shown

    @staticmethod
    def _reminder(item: dict[str, Any], today: date, default_days: int) -> dict[str, Any] | None:
        """按 Renewlet 里设置的提前天数提醒；-1 表示跟随总设置，-2 表示不提醒。"""

        days, due = item.get("reminderDays", -1), parse_day(item.get("nextBillingDate"))
        days = default_days if days == -1 else days
        if item.get("status") not in {"active", "trial"} or is_buyout(item) or not due or days < 0:
            return None
        left, automatic = (due - today).days, bool(item.get("autoRenew"))
        if left > days or left < -OVERDUE_DAYS or (left < 0 and automatic):
            return None
        once = item.get("billingCycle") == "one-time"
        name, price = str(item.get("name") or ""), money(number(item.get("price")), str(item.get("currency") or ""))
        note = "到期后不再续费" if once else f"{price}，{'自动续费' if automatic else '需要手动续费'}"
        title = f"{name} 已过期 {-left} 天" if left < 0 else f"{name} {when(left)}{'续费' if automatic else '到期'}"
        return issue(f"renew-{item.get('id')}-{due:%Y%m%d}" + ("-late" if left < 0 else ""), title, note, f"item/{item.get('id')}", left < 0)
