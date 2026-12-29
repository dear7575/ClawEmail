import base64
import json
import logging
import re
from datetime import datetime, timedelta, timezone
from email import message_from_bytes, policy
from typing import Any
from urllib.parse import quote, unquote

import httpx

from app.db.hub_repository import HubRepository, hub_repository
from app.db.mail_repository import mail_repository
from app.services.inbucket import CONNECTION_ID, inbucket_settings_service
from app.services.outside import LoginRequired, Outside, Rule, ServiceError, parse_time
from app.services.verification_code import find_verification_code, mail_verification_code


logger = logging.getLogger(__name__)
# Mailpit 默认只保留最近 500 封，地址和验证码都从这些里面找。
RECENT = 500
PAGE = 50
CODES_SHOWN = 5
MAX_CODES = 2000
SYNC_DELAY = timedelta(minutes=10)
MAX_FILE_BYTES = 40 * 1024 * 1024
# 正文里引用的图片直接放进内容里，太大或太多的不放。
MAX_IMAGES = 12
MAX_IMAGE_BYTES = 1024 * 1024
# latest 在 Mailpit 里表示最新一封，不能当成编号。
MESSAGE_ID = re.compile(r"(?!latest$)[A-Za-z0-9_-]{1,64}")


def _address(value: Any) -> dict[str, str]:
    value = value if isinstance(value, dict) else {}
    address = str(value.get("Address") or "")
    return {"name": str(value.get("Name") or "") or address, "address": address}


def recipients(message: dict[str, Any]) -> list[str]:
    """收件地址；只写在密送里的也算。"""

    found = message.get("To") or message.get("Bcc") or message.get("Cc") or []
    return list(dict.fromkeys(address.lower() for item in found if (address := _address(item)["address"].strip())))


def _received(value: Any) -> str | None:
    parsed = parse_time(value)
    return parsed.astimezone(timezone.utc).isoformat() if parsed else None


class MailpitClient(Outside):
    """直接读取 Mailpit 收到的邮件，不在服务器上另存一份。"""

    kind = "mailpit"
    label = "Mailpit"
    RULES = [
        Rule("GET", "home", query=frozenset({"since"})),
        Rule("GET", "messages", query=frozenset({"start", "filter", "address", "keyword"})),
        # Mailpit 读取一封邮件时会把它标为已读。
        Rule("GET", "message/{name}"),
        Rule("POST", "messages/read"),
        Rule("POST", "messages/delete", "删除邮件"),
        Rule("POST", "messages/clear", "清空邮件", slow=True),
    ]
    # 识别过的验证码在各次请求之间共用；内容不会变，编号也不会重复。
    codes: dict[str, str | None] = {}

    # ---------- 登录 ----------

    def sign_in(self, form: dict[str, str]) -> None:
        """验证地址和账号；没有设置访问验证的不用填。"""

        account, password = form.get("account") or "", form.get("password") or ""
        same = self.previous.get("base_url") == self.base_url and (self.previous.get("account") or "") == account
        if account and not password and same:
            password = self.previous.get("password") or ""
        self.secret = {"account": account, "password": password, "method": "account" if account else "open"}
        try:
            info = self._get("info")
        except LoginRequired as exc:
            raise ServiceError("用户名或密码不正确" if account else "这个 Mailpit 需要填写用户名和密码") from exc
        except LookupError as exc:
            raise ServiceError("这个地址没有找到 Mailpit，请检查地址") from exc
        if not isinstance(info, dict) or "Version" not in info or "Messages" not in info:
            raise ServiceError("这个地址返回的不是 Mailpit 的内容")
        kept = bool(self.previous.get("synced")) and self.previous.get("base_url") == self.base_url
        self.remember({**self.secret, "synced": self._is_synced(self.recent(PAGE), kept)})

    @staticmethod
    def _saved(rows: list[dict[str, Any]]) -> bool:
        return mail_repository.has_provider_mail(CONNECTION_ID, [f"inbucket:{row.get('ID')}" for row in rows])

    def _is_synced(self, rows: list[dict[str, Any]], before: bool) -> bool:
        """邮件服务是不是也在同步这个 Mailpit；两边填的地址可能不同，再用邮件编号判断。"""

        if inbucket_settings_service.get().base_url == self.base_url or self._saved(rows):
            return True
        # 刚收到的可能还没同步过去；没有更早的邮件时无法判断，保持原来的结果。
        limit = datetime.now(timezone.utc) - SYNC_DELAY
        return before and not any((at := parse_time(row.get("Created"))) and at < limit for row in rows)

    # ---------- 请求 ----------

    def _request(self, method: str, path: str, **options: Any) -> httpx.Response:
        account = self.secret.get("account") or ""
        if account:
            options["auth"] = (account, self.secret.get("password") or "")
        response = self.http(method, f"/api/v1/{path}", **options)
        if response.status_code == 401:
            raise LoginRequired("用户名或密码已失效，请重新填写")
        if response.status_code == 404:
            raise LookupError("这封邮件已经不在 Mailpit 里了")
        if response.status_code >= 400:
            raise ServiceError(f"Mailpit 没有完成这个操作（{response.status_code}）")
        return response

    def _get(self, path: str, **params: Any) -> Any:
        return self.parse(self._request("GET", path, params=params or None))

    def _list(self, start: int, limit: int, query: str = "") -> dict[str, Any]:
        found = self._get("search", query=query, start=start, limit=limit) if query else self._get("messages", start=start, limit=limit)
        if not isinstance(found, dict) or not isinstance(found.get("messages"), list | None):
            raise ServiceError("这个地址返回的不是 Mailpit 的内容")
        return {**found, "messages": found.get("messages") or []}

    def recent(self, limit: int = RECENT) -> list[dict[str, Any]]:
        """最近收到的邮件，新的在前。"""

        return self._list(0, limit)["messages"]

    # ---------- 展示 ----------

    def code(self, message: dict[str, Any]) -> str | None:
        """列表里只有开头一段正文，先从这里找验证码。"""

        key = str(message.get("ID"))
        if key not in self.codes:
            self._keep_code(key, find_verification_code(f"{message.get('Subject') or ''}\n{message.get('Snippet') or ''}"))
        return self.codes.get(key)

    def _keep_code(self, key: str, code: str | None) -> None:
        if len(self.codes) >= MAX_CODES:
            self.codes.clear()
        self.codes[key] = code

    def full_code(self, message: dict[str, Any]) -> str | None:
        """开头没有验证码时再查看全文；读取原文不会把邮件标为已读。"""

        found = self.code(message)
        if found:
            return found
        response = self._request("GET", f"message/{self._id(message.get('ID'))}/raw")
        mail = message_from_bytes(response.content, policy=policy.default)
        parts = {}
        for name, kind in (("text", "plain"), ("html", "html")):
            part = mail.get_body((kind,))
            try:
                parts[name] = part.get_content() if part else ""
            except (LookupError, ValueError):
                # 邮件里写了不存在的编码。
                parts[name] = ""
        code = mail_verification_code({"subject": message.get("Subject"), **parts})
        self._keep_code(str(message["ID"]), code)
        return code

    def shown(self, message: dict[str, Any]) -> dict[str, Any]:
        """列表里的一封邮件。"""

        return {
            "id": message.get("ID"), "from": _address(message.get("From")), "to": recipients(message), "subject": str(message.get("Subject") or ""),
            "preview": str(message.get("Snippet") or ""), "at": _received(message.get("Created")), "unread": not message.get("Read"),
            "attachments": message.get("Attachments") or 0, "code": self.code(message),
        }

    def send(self, rule: Rule, segments: list[str], query: dict[str, str], body: Any) -> Any:
        """执行一次 App 发来的请求。"""

        if rule.path == "home":
            return self.home(parse_time(query.get("since")))
        if rule.path == "messages":
            return self.messages(query)
        if rule.path == "message/{name}":
            return self.message(self._id(segments[1]))
        body = body if isinstance(body, dict) else {}
        if rule.path == "messages/clear":
            return self.clear(str(body.get("address") or ""), body.get("all") is True)
        # 不带编号时 Mailpit 会作用于全部邮件，所以必须先确认有编号。
        ids = body.get("ids")
        if rule.path == "messages/read" and body.get("all") is True:
            self._request("PUT", "messages", json={"Read": True})
            return None
        if not isinstance(ids, list) or not ids or len(ids) > RECENT:
            raise ValueError("没有选择邮件")
        ids = [self._id(one) for one in ids]
        if rule.path == "messages/read":
            self._request("PUT", "messages", json={"IDs": ids, "Read": True})
        else:
            self._request("DELETE", "messages", json={"IDs": ids})
        return None

    @staticmethod
    def _id(value: Any) -> str:
        if not isinstance(value, str) or not MESSAGE_ID.fullmatch(value):
            raise ValueError("邮件编号不正确")
        return value

    def home(self, since: datetime | None) -> dict[str, Any]:
        """首页和地址页要用的统计；[since] 是手机上今天的零点。"""

        found = self._list(0, RECENT)
        rows = found["messages"]
        addresses: dict[str, dict[str, Any]] = {}
        today = 0
        for row in rows:
            at = parse_time(row.get("Created"))
            if since and at and at >= since:
                today += 1
            for address in recipients(row):
                # 新的在前，第一次遇到的就是最近一封。
                one = addresses.setdefault(address, {"address": address, "total": 0, "unread": 0, "subject": str(row.get("Subject") or ""), "at": _received(row.get("Created"))})
                one["total"] += 1
                one["unread"] += not row.get("Read")
        codes = [self.shown(row) for row in rows if not row.get("Read") and self.code(row)]
        return {
            "total": found.get("total") or 0, "unread": found.get("unread") or 0, "today": today, "scanned": len(rows),
            "codes": codes[:CODES_SHOWN], "addresses": list(addresses.values()),
        }

    def messages(self, query: dict[str, str]) -> dict[str, Any]:
        """邮件列表；[next] 是下一页从哪里开始，没有更多时为空。"""

        address, kind = (query.get("address") or "").lower(), query.get("filter") or ""
        words = [(query.get("keyword") or "").strip()[:200], "is:unread" if kind == "unread" else ""]
        search = " ".join(word for word in words if word)
        if address or kind == "code":
            # Mailpit 按一部分文字匹配地址，会把相似的也找出来，这里自己筛选。
            rows = [
                row for row in self._list(0, RECENT, search)["messages"]
                if (not address or address in recipients(row)) and (kind != "code" or self.code(row))
            ]
            return {"items": [self.shown(row) for row in rows], "next": None}
        try:
            start = max(0, int(query.get("start") or 0))
        except ValueError as exc:
            raise ValueError("页码不正确") from exc
        rows = self._list(start, PAGE, search)["messages"]
        return {"items": [self.shown(row) for row in rows], "next": start + PAGE if len(rows) == PAGE else None}

    def message(self, message_id: str) -> dict[str, Any]:
        """一封邮件的全部内容。"""

        found = self._get(f"message/{message_id}")
        if not isinstance(found, dict) or "ID" not in found:
            raise ServiceError("这个地址返回的不是 Mailpit 的内容")
        code = mail_verification_code({"subject": found.get("Subject"), "text": found.get("Text"), "html": found.get("HTML")})
        self._keep_code(message_id, code)
        page = str(found.get("HTML") or "")
        inline = [item for item in found.get("Inline") or [] if isinstance(item, dict)]
        used = [item for item in inline if item.get("ContentID") and f"cid:{item['ContentID']}" in page]
        files = [item for item in found.get("Attachments") or [] if isinstance(item, dict)] + [item for item in inline if item not in used]
        return {
            "id": found["ID"], "from": _address(found.get("From")), "to": recipients(found), "subject": str(found.get("Subject") or ""),
            "at": _received(found.get("Date")), "text": str(found.get("Text") or ""), "html": self._with_images(message_id, page, used) or None, "code": code,
            "files": [{"id": item.get("PartID"), "name": item.get("FileName") or "附件", "size": item.get("Size") or 0} for item in files if item.get("PartID")],
        }

    def _with_images(self, message_id: str, page: str, images: list[dict[str, Any]]) -> str:
        for item in images[:MAX_IMAGES]:
            kind = str(item.get("ContentType") or "").split(";")[0]
            if not re.fullmatch(r"image/(png|jpeg|gif|webp|bmp)", kind) or (item.get("Size") or 0) > MAX_IMAGE_BYTES:
                continue
            try:
                content = self.file(message_id, str(item.get("PartID")))[1]
            except (ServiceError, LookupError) as exc:
                logger.info("邮件里的图片没有读到：%s", exc)
                continue
            page = page.replace(f"cid:{item['ContentID']}", f"data:{kind};base64,{base64.b64encode(content).decode()}")
        return page

    def file(self, message_id: str, part: str) -> tuple[str, bytes]:
        """下载一个附件，返回名称和内容。"""

        if not re.fullmatch(r"[0-9.]{1,40}", part):
            raise ValueError("附件编号不正确")
        response = self._request("GET", f"message/{self._id(message_id)}/part/{quote(part)}", limit=MAX_FILE_BYTES)
        name = re.search(r'filename="([^"]*)"', response.headers.get("content-disposition") or "")
        return unquote(name.group(1)) if name else "附件", response.content

    # ---------- 修改 ----------

    def guard(self, rule: Rule, segments: list[str], body: Any, hosts: set[str]) -> str:
        """返回操作对象的名称，用于操作记录。"""

        body = body if isinstance(body, dict) else {}
        if rule.path == "messages/clear":
            return str(body.get("address") or "全部邮件")
        return f"{len(body['ids'])} 封" if isinstance(body.get("ids"), list) else ""

    def clear(self, address: str, everything: bool) -> dict[str, Any]:
        """删除发到一个地址的全部邮件，或删除所有邮件。"""

        if not address:
            if not everything:
                raise ValueError("没有选择邮件")
            count = self._list(0, 1).get("total") or 0
            self._request("DELETE", "messages", json={"IDs": []})
            return {"deleted": count, "ids": None}
        ids, start = [], 0
        while True:
            rows = self._list(start, RECENT)["messages"]
            ids += [str(row["ID"]) for row in rows if address.lower() in recipients(row)]
            if len(rows) < RECENT:
                break
            start += RECENT
        for at in range(0, len(ids), RECENT):
            self._request("DELETE", "messages", json={"IDs": ids[at:at + RECENT]})
        return {"deleted": len(ids), "ids": ids}

    # ---------- 概况 ----------

    def overview(self) -> dict[str, Any]:
        """未读和总数。"""

        found = self._list(0, PAGE)
        total, unread = found.get("total") or 0, found.get("unread") or 0
        before = bool(self.secret.get("synced"))
        synced = self._is_synced(found["messages"], before)
        if synced != before:
            self.remember({**self.secret, "synced": synced})
        return {"summary": f"{unread} 封未读" if unread else "没有未读" if total else "还没有邮件", "issues": [], "counts": {"unread": unread, "total": total}}


def covers_sync(repository: HubRepository = hub_repository) -> bool:
    """邮件服务同步的 Mailpit 是不是已经单独接入；是的话，那些邮件只在单独的模块里显示和提醒。"""

    for service in repository.services():
        if service["kind"] != MailpitClient.kind:
            continue
        try:
            if json.loads(service["secret"] or "{}").get("synced"):
                return True
        except ValueError:
            # 加密密钥换过后读不出来，当作没有接入。
            continue
    return False
