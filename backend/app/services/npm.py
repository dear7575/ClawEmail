import re
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from typing import Any
from urllib.parse import urlsplit

import httpx

from app.services.outside import SLOW_SECONDS, TIMEOUT_SECONDS, CodeRequired, LoginRequired, Outside, Rule, ServiceError, clean, issue, parse_time


TOKEN_LIFETIME = "30d"
# 每天换一次新 Token，服务器停机不到 30 天都不用重新登录。
RENEW_SECONDS = 24 * 3600
CERT_WARN_DAYS = 14
CERT_URGENT_DAYS = 3
HOST_KINDS = {"proxy-hosts": "代理站点", "redirection-hosts": "重定向", "dead-hosts": "404 站点", "streams": "端口转发"}
# 登录失效时 Nginx Proxy Manager 返回 400，只能按内容区分。
EXPIRED = re.compile(r"token has expired|invalid token|empty token|for token|token supplied|issued before|jwt|signature", re.I)
MESSAGES = {
    "invalid email or password": "账号或密码不正确",
    "invalid verification code": "验证码不正确",
    "invalid or expired challenge token": "验证码已过期，请重新登录",
    "permission denied": "这个账号没有权限做这项操作",
    "current password was not supplied": "请填写当前密码",
    "certificate does not match the certificate key": "证书和私钥不匹配",
    "certificate has expired": "这张证书已经过期",
    "you cannot delete yourself.": "不能删除当前登录的用户",
}


def _expand(*names: str) -> frozenset[str]:
    return frozenset(names or ("expand",))


def _rules() -> list[Rule]:
    rules = []
    for path, name in HOST_KINDS.items():
        rules += [
            Rule("GET", f"nginx/{path}", query=_expand()),
            Rule("GET", f"nginx/{path}/{{id}}", query=_expand()),
            # 选择“申请新证书”时要等证书签发。
            Rule("POST", f"nginx/{path}", f"新增{name}", slow=True),
            Rule("PUT", f"nginx/{path}/{{id}}", f"修改{name}", slow=True),
            Rule("DELETE", f"nginx/{path}/{{id}}", f"删除{name}"),
            Rule("POST", f"nginx/{path}/{{id}}/enable", f"启用{name}"),
            Rule("POST", f"nginx/{path}/{{id}}/disable", f"停用{name}"),
        ]
    return [
        *rules,
        Rule("GET", "nginx/certificates", query=_expand()),
        Rule("GET", "nginx/certificates/dns-providers"),
        Rule("GET", "nginx/certificates/{id}", query=_expand()),
        Rule("POST", "nginx/certificates", "新增证书", slow=True),
        Rule("POST", "nginx/certificates/test-http", slow=True),
        Rule("POST", "nginx/certificates/validate"),
        Rule("POST", "nginx/certificates/{id}/upload", "上传证书"),
        Rule("POST", "nginx/certificates/{id}/renew", "续期证书", slow=True),
        Rule("DELETE", "nginx/certificates/{id}", "删除证书"),
        Rule("GET", "nginx/access-lists", query=_expand()),
        Rule("GET", "nginx/access-lists/{id}", query=_expand()),
        Rule("POST", "nginx/access-lists", "新增访问控制"),
        Rule("PUT", "nginx/access-lists/{id}", "修改访问控制"),
        Rule("DELETE", "nginx/access-lists/{id}", "删除访问控制"),
        Rule("GET", "users", query=_expand()),
        Rule("GET", "users/me", query=_expand()),
        Rule("GET", "users/{id}", query=_expand()),
        Rule("POST", "users", "新增用户"),
        Rule("PUT", "users/{id}", "修改用户"),
        Rule("DELETE", "users/{id}", "删除用户"),
        Rule("PUT", "users/{id}/auth", "修改用户密码"),
        Rule("PUT", "users/{id}/permissions", "修改用户权限"),
        Rule("GET", "settings/default-site"),
        Rule("PUT", "settings/default-site", "修改默认站点"),
        Rule("GET", "audit-log", query=_expand()),
        Rule("GET", "logs/sources"),
        Rule("GET", "logs/tail", query=_expand("type", "host_type", "host_id", "channel", "lines", "level", "search")),
    ]


def title_of(item: Any) -> str:
    """取站点、证书、用户等的名称。"""

    if not isinstance(item, dict):
        return ""
    if item.get("domain_names"):
        return str(item["domain_names"][0])
    if item.get("incoming_port"):
        return f"端口 {item['incoming_port']}"
    return str(item.get("nice_name") or item.get("name") or item.get("email") or "")


def covers(domains: list[str], host: str) -> bool:
    """判断域名列表是否包含某个域名，支持 *.example.com。"""

    names = [name.lower() for name in domains]
    return host in names or any(name.startswith("*.") and host.endswith(name[1:]) for name in names)


class NpmClient(Outside):
    """通过 Nginx Proxy Manager 网页使用的接口管理站点和证书。"""

    kind = "npm"
    label = "Nginx Proxy Manager"
    RULES = _rules()

    # ---------- 登录 ----------

    def sign_in(self, form: dict[str, str]) -> None:
        """用账号密码或 Token 登录；密码只用这一次，不保存。"""

        if form.get("token"):
            try:
                self._accept(form["token"], "token")
            except LoginRequired as exc:
                raise ServiceError("Token 不正确或已过期") from exc
            return
        if not form.get("account") or not form.get("password"):
            raise ValueError("请填写账号和密码")
        result = self._read(self.http("POST", "/api/tokens", json={"identity": form["account"], "secret": form["password"]}))
        if isinstance(result, dict) and result.get("requires_2fa"):
            raise CodeRequired({"challenge": result["challenge_token"]})
        self._accept(self._token(result), "account")

    def enter_code(self, state: dict[str, Any], code: str) -> None:
        """提交两步验证的验证码。"""

        result = self._read(self.http("POST", "/api/tokens/2fa", json={"challenge_token": state["challenge"], "code": code}))
        self._accept(self._token(result), "account")

    def _token(self, result: Any) -> str:
        if not isinstance(result, dict) or not isinstance(result.get("token"), str):
            raise ServiceError(f"这个地址返回的不是 {self.label} 的内容")
        return result["token"]

    def _accept(self, token: str, method: str) -> None:
        # 登录得到的 Token 只有一天，换成更长的。
        self.secret = {"token": token, "method": method}
        self._renew()
        me = self._call("GET", "users/me")
        self.remember({**self.secret, "account": str(me.get("email") or ""), "user": me.get("id")})

    def _renew(self) -> None:
        response = self.http("GET", "/api/tokens", params={"expiry": TOKEN_LIFETIME}, headers=self._headers())
        self.remember({**self.secret, "token": self._token(self._read(response)), "at": int(time.time())})

    # ---------- 请求 ----------

    def _headers(self) -> dict[str, str]:
        return {"authorization": f"Bearer {self.secret.get('token', '')}"}

    def _read(self, response: httpx.Response) -> Any:
        body = self.parse(response)
        if response.status_code < 400:
            return body
        error = body.get("error") if isinstance(body, dict) else None
        message = str(error.get("message") or "") if isinstance(error, dict) else ""
        if response.status_code == 401 or (response.status_code == 400 and EXPIRED.search(message) and "challenge" not in message.lower()):
            raise LoginRequired("登录已失效，请重新登录")
        if response.status_code == 429:
            raise ServiceError("尝试次数过多，请过几分钟再试")
        if response.status_code == 404:
            raise LookupError("没有找到，可能已被删除")
        known = MESSAGES.get(message.strip().lower())
        raise ServiceError(known or f"{self.label}：{message or f'返回错误 {response.status_code}'}"[:600])

    def _call(self, method: str, path: str, timeout: float = TIMEOUT_SECONDS, **options: Any) -> Any:
        if self.secret.get("at") and time.time() - self.secret["at"] > RENEW_SECONDS:
            self._renew()
        return self._read(self.http(method, f"/api/{path}", timeout, headers=self._headers(), **options))

    def send(self, rule: Rule, segments: list[str], query: dict[str, str], body: Any) -> Any:
        """执行 App 发来的请求，返回内容去掉密钥。"""

        path = self.join(segments)
        options: dict[str, Any] = {"params": query} if query else {}
        if rule.path.endswith(("/upload", "/validate")):
            names = ("certificate", "certificate_key", "intermediate_certificate")
            options["files"] = {name: (f"{name}.pem", str(body[name]).encode()) for name in names if (body or {}).get(name)}
        elif body is not None and rule.method != "GET":
            options["json"] = self._fit(rule, body)
        result = self._call(rule.method, path, SLOW_SECONDS if rule.slow else TIMEOUT_SECONDS, **options)
        if rule.path == "users/{id}/auth" and int(segments[1]) == self.secret.get("user"):
            self._relogin(str((body or {}).get("secret") or ""))
        return clean(result)

    def _fit(self, rule: Rule, body: Any) -> Any:
        """按版本调整申请证书的内容：旧版要带邮箱和同意条款，密钥类型是后来才有的。"""

        applying = isinstance(body, dict) and (
            body.get("certificate_id") == "new" or (rule.path == "nginx/certificates" and body.get("provider") == "letsencrypt")
        )
        if not applying:
            return body
        version = self.parse(self.http("GET", "/api/")).get("version") or {}
        number = (version.get("major") or 0, version.get("minor") or 0)
        meta = dict(body.get("meta") or {})
        if number < (2, 14):
            meta.pop("key_type", None)
        if number < (2, 13):
            meta |= {"letsencrypt_email": self.secret.get("account") or "", "letsencrypt_agree": True}
        return {**body, "meta": meta}

    def _relogin(self, password: str) -> None:
        # 改了自己的密码后旧 Token 全部作废，用新密码重新登录；开了两步验证时由用户稍后重新登录。
        try:
            self.sign_in({"account": self.secret.get("account", ""), "password": password})
        except (CodeRequired, ServiceError, ValueError):
            self.remember({**self.secret, "token": "", "at": 0})

    # ---------- 保护自己用的站点 ----------

    def guard(self, rule: Rule, segments: list[str], body: Any, hosts: set[str]) -> str:
        """不允许停用 App 连接服务器时经过的站点，否则手机上再也改不回来。"""

        if len(segments) < 3 or not segments[2].isdigit() or segments[0] != "nginx":
            if segments[0] == "users" and len(segments) > 1:
                return title_of(self._call("GET", self.join(segments[:2])))
            return title_of(body)
        current = self._call("GET", self.join(segments[:3]))
        own = {host for host in {*hosts, urlsplit(self.base_url).hostname or ""} if host}
        if segments[1] == "certificates" and rule.method == "DELETE":
            sites = self._call("GET", "nginx/proxy-hosts")
            if any(site.get("certificate_id") == current.get("id") and self._uses(site, own) for site in sites):
                raise ValueError("App 连接服务器时正在使用这张证书，不能删除")
        if segments[1] != "streams" and self._uses(current, own):
            if rule.method == "DELETE" or rule.path.endswith("/disable"):
                raise ValueError("App 要通过这个站点连接服务器，停用或删除后手机会连不上。确实需要时请在网页上操作")
            if rule.method == "PUT":
                self._check_change(current, body or {}, own)
        return title_of(current)

    @staticmethod
    def _uses(site: dict[str, Any], own: set[str]) -> bool:
        return any(covers(site.get("domain_names") or [], host) for host in own)

    def _check_change(self, current: dict[str, Any], body: dict[str, Any], own: set[str]) -> None:
        lost = any(
            covers(current["domain_names"], host) and not covers(body.get("domain_names", current["domain_names"]), host) for host in own
        )
        moved = any(
            key in body and (body[key] or 0) != (current.get(key) or 0)
            for key in ("forward_scheme", "forward_host", "forward_port", "forward_domain_name", "access_list_id")
        )
        unsecured = bool(current.get("certificate_id")) and body.get("certificate_id", True) in {0, None}
        if lost or moved or unsecured or body.get("enabled") in {False, 0}:
            raise ValueError("App 要通过这个站点连接服务器，不能在手机上改它的域名、转发地址、访问控制或去掉证书。确实需要时请在网页上操作")

    # ---------- 概况 ----------

    def overview(self) -> dict[str, Any]:
        """读取站点和证书，找出配置出错和快到期的。"""

        def read(path: str) -> list[dict[str, Any]]:
            try:
                return self._call("GET", f"nginx/{path}")
            except LoginRequired:
                raise
            except ServiceError as exc:
                # 受限账号看不到的部分当作没有。
                if str(exc) == MESSAGES["permission denied"]:
                    return []
                raise

        # 先单独读一次，需要更新 Token 时不会同时更新几次。
        found = {"certificates": read("certificates")}
        with ThreadPoolExecutor(max_workers=len(HOST_KINDS)) as executor:
            found |= dict(zip(HOST_KINDS, executor.map(read, HOST_KINDS), strict=True))
        issues: list[dict[str, Any]] = []
        counts = {"total": 0, "running": 0, "stopped": 0, "failed": 0, "certificates": len(found["certificates"])}
        used: set[int] = set()
        for path in HOST_KINDS:
            for site in found[path]:
                counts["total"] += 1
                if not site.get("enabled"):
                    counts["stopped"] += 1
                    continue
                used.add(site.get("certificate_id") or 0)
                meta = site.get("meta") or {}
                if meta.get("nginx_online") is False:
                    counts["failed"] += 1
                    issues.append(issue(f"{path}-{site['id']}", f"{title_of(site)} 配置出错", str(meta.get("nginx_err") or "")[:300], f"{path}/{site['id']}", True))
                else:
                    counts["running"] += 1
        issues += [found_issue for item in found["certificates"] if item.get("id") in used and (found_issue := self._cert_issue(item))]
        parts = [f"{counts['running']} 个站点运行中"]
        if counts["stopped"]:
            parts.append(f"{counts['stopped']} 个已停用")
        return {"summary": " · ".join(parts), "issues": issues, "counts": counts}

    @staticmethod
    def _cert_issue(item: dict[str, Any]) -> dict[str, Any] | None:
        expires = parse_time(item.get("expires_on"))
        if not expires:
            return None
        left = (expires - datetime.now(timezone.utc)).total_seconds() / 86400
        if left > CERT_WARN_DAYS:
            return None
        # 同一张证书在剩 14 天、3 天和过期时各提醒一次，续期后重新计算。
        stage = "expired" if left <= 0 else "urgent" if left <= CERT_URGENT_DAYS else "soon"
        title = f"{title_of(item)} 的证书" + ("已过期" if left <= 0 else f"还有 {max(1, int(left))} 天到期")
        note = "自动续期可能没有成功，可以手动续期" if item.get("provider") == "letsencrypt" else "这是自己上传的证书，需要换新的"
        return issue(f"cert-{item['id']}-{expires:%Y%m%d}-{stage}", title, note, f"certificates/{item['id']}", stage != "soon")
