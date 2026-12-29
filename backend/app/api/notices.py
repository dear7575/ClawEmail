import asyncio
import json
import logging
import re
import time
from email import message_from_bytes
from typing import Any, Literal
from urllib.parse import parse_qsl

from fastapi import APIRouter, HTTPException, Request
from fastapi.concurrency import run_in_threadpool
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field, field_validator

from app.services.bot_menu import FIRST_MESSAGE_ID, BotMenuError, bot_menus
from app.services.bot_page import read_page
from app.services.notices import NoticeRateError, notice_service, plain_text, rich_text, split_message
from app.services.sse import sse_hub


router = APIRouter(tags=["notices"])
logger = logging.getLogger(__name__)
MAX_BODY_BYTES = 64 * 1024
# 这些地址由脚本和其他软件调用，只认来源自己的 Token，不需要也不接受后台密码。
# 菜单机器人启动时常调用这些方法，Norhaven 用不到，直接返回成功。
IGNORED_METHODS = {
    "setmycommands", "deletemycommands", "setchatmenubutton", "deletewebhook", "sendchataction", "deletemessage", "logout", "close",
}
SEND_METHODS = {"sendmessage", "sendrichmessage"}
EDIT_METHODS = {"editmessagetext", "editmessagereplymarkup"}
INBOUND_PATH = re.compile(r"^/api/(?:tg/bot|notify/)[^/]+(?=/|$)")


def is_inbound(path: str) -> bool:
    """判断是否为接收通知的地址。"""

    return bool(INBOUND_PATH.match(path))


def safe_path(path: str) -> str:
    """去掉路径里的 Token，用于写日志。"""

    return re.sub(r"^(/api/(?:tg/bot|notify/))[^/]+", r"\1***", path)


class SourceBody(BaseModel):
    """新建来源。"""

    name: str = Field(min_length=1, max_length=40)

    @field_validator("name")
    @classmethod
    def trim_name(cls, value: str) -> str:
        """名称不能只有空格。"""

        if not value.strip():
            raise ValueError("请填写名称")
        return value.strip()


class SourceUpdate(BaseModel):
    """修改来源，未带的项保持不变。"""

    name: str | None = Field(default=None, min_length=1, max_length=40)
    level: Literal["ring", "silent", "list"] | None = None
    forwardTelegram: bool | None = None
    nightMute: bool | None = None
    enabled: bool | None = None
    chatId: str | None = Field(default=None, pattern=r"^-?\d{1,18}$")


class MenuBody(BaseModel):
    """打开菜单，或按下页面上的一个按钮。"""

    command: str = Field(default="/start", min_length=1, max_length=64)
    messageId: int | None = None
    data: str | None = Field(default=None, max_length=256)


class ReadBody(BaseModel):
    """标记已读，两项都不带表示全部。"""

    id: int | None = None
    sourceId: str | None = None


def _notice(row: dict[str, Any]) -> dict[str, Any]:
    return {
        "id": row["id"],
        "sourceId": row["source_id"],
        "sourceName": row["source_name"],
        "kind": row.get("source_kind") or "script",
        "title": row["title"],
        "body": row["body"],
        "alert": bool(row["alert"]),
        "unread": row["read_at"] is None,
        "createdAt": row["created_at"],
        # 手机没收到推送、改为定时查询时，按这几项决定怎么提醒。
        "remind": (row.get("source_level") or "list") != "list",
        "silent": bool(row["silent"]) or row.get("source_level") == "silent",
        "nightMute": bool(row.get("night_mute")),
        "page": {**json.loads(row["page"]), "messageId": row["id"]} if row.get("page") else None,
        "mail": json.loads(row["mail"]) if row.get("mail") else None,
    }


def _source(row: dict[str, Any]) -> dict[str, Any]:
    return {
        "id": row["id"], "kind": row["kind"], "name": row["name"], "level": row["level"],
        "forwardTelegram": bool(row["forward_telegram"]), "nightMute": bool(row["night_mute"]),
        "token": row["token"] or None, "lastAt": row["last_at"],
        "enabled": bool(row["enabled"]), "chatId": row["chat_id"] or None, "menu": bool(row["menu"]), "online": bot_menus.online(row["id"]),
    }


def _find_source(source_id: str) -> dict[str, Any]:
    source = notice_service.repository.source(source_id)
    if not source:
        raise HTTPException(status_code=404, detail="这个来源已被删除")
    return source


@router.get("/api/notices")
def list_notices(
    limit: int = 50,
    offset: int = 0,
    after: int | None = None,
    unread: bool = False,
    alert: bool = False,
    sourceId: str | None = None,
    keyword: str = "",
    mails: bool = False,
) -> dict[str, Any]:
    """查询收到的通知；mails 为真时包括 Mailpit 的新邮件，手机用来补上没收到的提醒。"""

    rows, total = notice_service.repository.notices(
        max(1, min(limit, 200)), max(0, offset), after, unread, alert, sourceId, keyword[:100], mails
    )
    return {"items": [_notice(row) for row in rows], "total": total, "unread": notice_service.repository.unread_count()}


@router.post("/api/notices/read")
def mark_notices_read(body: ReadBody) -> dict[str, int]:
    """标记已读，并让其他设备同步。"""

    updated = notice_service.repository.mark_read(body.id, body.sourceId)
    if updated:
        sse_hub.broadcast("notice", {"type": "notice_read", "data": {"noticeId": body.id}})
    return {"updated": updated}


@router.delete("/api/notices/{notice_id}")
def delete_notice(notice_id: int) -> dict[str, bool]:
    """删除一条通知。"""

    notice_service.repository.delete_notice(notice_id)
    return {"success": True}


@router.get("/api/notice-sources")
def list_sources() -> dict[str, Any]:
    """列出通知来源。"""

    return {"items": [_source(row) for row in notice_service.repository.sources()]}


@router.post("/api/notice-sources")
def add_source(body: SourceBody) -> dict[str, Any]:
    """新建来源。"""

    source_id = notice_service.repository.add_source(body.name)
    logger.info("已添加通知来源：id=%s", source_id)
    return _source(_find_source(source_id))


@router.patch("/api/notice-sources/{source_id}")
def update_source(source_id: str, body: SourceUpdate) -> dict[str, Any]:
    """修改来源的名称和提醒方式。"""

    source = _find_source(source_id)
    values = {
        "level": body.level,
        "forward_telegram": body.forwardTelegram,
        "night_mute": body.nightMute,
        "enabled": body.enabled,
        "chat_id": body.chatId,
        # 服务的名称在服务管理里改。
        "name": body.name.strip() if body.name and source["kind"] == "script" else None,
    }
    notice_service.repository.update_source(source_id, {
        key: int(value) if isinstance(value, bool) else value for key, value in values.items() if value not in (None, "")
    })
    return _source(_find_source(source_id))


@router.post("/api/notice-sources/{source_id}/token")
def renew_source_token(source_id: str) -> dict[str, Any]:
    """重新生成 Token。"""

    if _find_source(source_id)["kind"] != "script":
        raise HTTPException(status_code=400, detail="这个来源不使用 Token")
    notice_service.repository.renew_token(source_id)
    logger.info("已重新生成来源 Token：id=%s", source_id)
    return _source(_find_source(source_id))


@router.post("/api/notice-sources/{source_id}/test")
def test_source(source_id: str) -> dict[str, bool]:
    """以这个来源的名义发一条测试通知。"""

    source = _find_source(source_id)
    try:
        notice_service.receive(source, "测试通知", f"“{source['name']}”的通知会这样显示。", alert=False)
    except NoticeRateError as exc:
        raise HTTPException(status_code=429, detail=str(exc)) from exc
    return {"success": True}


@router.delete("/api/notice-sources/{source_id}")
def delete_source(source_id: str) -> dict[str, bool]:
    """删除来源，原来的 Token 立即失效。"""

    if _find_source(source_id)["kind"] != "script":
        raise HTTPException(status_code=400, detail="请在这个服务的设置里移除")
    notice_service.repository.delete_source(source_id)
    bot_menus.forget(source_id)
    logger.info("已删除通知来源：id=%s", source_id)
    return {"success": True}


# ---------- 脚本的菜单 ----------


@router.post("/api/notice-sources/{source_id}/menu")
async def use_menu(source_id: str, body: MenuBody) -> dict[str, Any]:
    """把指令或按钮操作交给脚本，等它返回页面。"""

    source = await run_in_threadpool(_find_source, source_id)
    if source["kind"] != "script":
        raise HTTPException(status_code=400, detail="这个来源没有菜单")
    if not source["chat_id"]:
        raise HTTPException(status_code=400, detail="还不知道 Chat ID，请在 App 里打开这个脚本的设置填写")
    chat_id = int(source["chat_id"])
    try:
        if body.data is None or body.messageId is None:
            return await bot_menus.command(source, chat_id, body.command)
        page = None
        if body.messageId < FIRST_MESSAGE_ID:
            notice = await run_in_threadpool(notice_service.repository.notice, body.messageId, source_id)
            page = json.loads(notice["page"]) if notice and notice["page"] else None
        logger.info("菜单操作：source=%s message=%s action=%s", source_id, body.messageId, body.data.split(":")[0][:32])
        return await bot_menus.press(source, chat_id, body.messageId, body.data, page)
    except BotMenuError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc


@router.get("/api/notice-sources/{source_id}/menu/{message_id}")
async def read_menu(source_id: str, message_id: int) -> dict[str, Any]:
    """读取页面的最新内容；脚本可能在回应之后又改写了它。"""

    return {"page": bot_menus.page(source_id, message_id), "toast": None}


# ---------- 接收 ----------


async def _read_body(request: Request) -> bytes | None:
    """读取请求内容，超过上限时返回 None。"""

    chunks, size = [], 0
    async for chunk in request.stream():
        size += len(chunk)
        if size > MAX_BODY_BYTES:
            return None
        chunks.append(chunk)
    return b"".join(chunks)


async def _until_closed(request: Request) -> None:
    """对方断开连接时返回。"""

    while (await request.receive())["type"] != "http.disconnect":
        pass


def _parse_fields(raw: bytes, content_type: str) -> dict[str, Any] | None:
    """解析 JSON 或表单；都不是时返回 None。"""

    kind = content_type.split(";")[0].strip().lower()
    if kind == "multipart/form-data":
        message = message_from_bytes(b"Content-Type: " + content_type.encode("latin-1", "ignore") + b"\r\n\r\n" + raw)
        if not message.is_multipart():
            return None
        fields = {}
        for part in message.get_payload():
            name = part.get_param("name", header="content-disposition")
            if name and not part.get_filename():
                fields[str(name)] = (part.get_payload(decode=True) or b"").decode("utf-8", "replace")
        return fields
    if kind == "application/x-www-form-urlencoded" and not raw.lstrip().startswith(b"{"):
        return dict(parse_qsl(raw.decode("utf-8", "replace"), keep_blank_values=True))
    try:
        # 有些软件会把换行原样放进 JSON，允许这种写法。
        value = json.loads(raw.decode("utf-8", "replace"), strict=False)
    except ValueError:
        return None
    return value if isinstance(value, dict) else None


def _flag(value: Any) -> bool | None:
    if value is None or isinstance(value, bool):
        return value
    return str(value).strip().lower() in {"1", "true", "yes", "on"}


def _number(value: Any, default: int = 0) -> int:
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


def _telegram_error(code: int, description: str, **extra: Any) -> JSONResponse:
    return JSONResponse(status_code=code, content={"ok": False, "error_code": code, "description": description, **extra})


@router.api_route("/api/tg/bot{token}/{method}", methods=["GET", "POST"])
async def receive_telegram(token: str, method: str, request: Request) -> JSONResponse:
    """接收按 Telegram Bot 格式发来的消息，返回格式也与 Telegram 相同。"""

    source = await run_in_threadpool(notice_service.repository.source_by_token, token)
    if not source:
        return _telegram_error(401, "Unauthorized")
    bot = {"id": int(token.split(":")[0]), "is_bot": True, "first_name": source["name"], "username": "notice_bot"}
    name = method.lower()
    if name == "getme":
        return JSONResponse({"ok": True, "result": bot})
    if name in IGNORED_METHODS:
        return JSONResponse({"ok": True, "result": True})
    if name == "getwebhookinfo":
        return JSONResponse({"ok": True, "result": {"url": "", "has_custom_certificate": False, "pending_update_count": 0}})
    if name not in SEND_METHODS | EDIT_METHODS | {"getupdates", "answercallbackquery"}:
        return _telegram_error(404, "Not Found: method is not supported")
    raw = await _read_body(request)
    if raw is None:
        return _telegram_error(413, "Request Entity Too Large")
    fields = {**request.query_params, **(_parse_fields(raw, request.headers.get("content-type", "")) or {})}
    if name == "getupdates":
        if not source["menu"]:
            await run_in_threadpool(notice_service.repository.update_source, source["id"], {"menu": 1})
        # 经过中间件后 is_disconnected 查不到断开，改为一直等断开的消息。
        closed = asyncio.create_task(_until_closed(request))
        try:
            updates = await bot_menus.poll(
                source["id"], _number(fields.get("offset")), _number(fields.get("limit"), 100), _number(fields.get("timeout")), closed.done
            )
        finally:
            closed.cancel()
        return JSONResponse({"ok": True, "result": updates})
    if name == "answercallbackquery":
        bot_menus.answered(source["id"], str(fields.get("callback_query_id") or ""), str(fields.get("text") or ""))
        return JSONResponse({"ok": True, "result": True})

    raw_chat = str(fields.get("chat_id") or "0")
    chat_id = int(raw_chat) if re.fullmatch(r"-?\d{1,18}", raw_chat) else 0
    if chat_id and not source["chat_id"]:
        await run_in_threadpool(notice_service.repository.update_source, source["id"], {"chat_id": str(chat_id)})
    rich = bool(fields.get("rich_message"))
    if rich:
        text = rich_text(fields.get("rich_message"))
    else:
        text = plain_text(str(fields.get("text") or ""), fields.get("parse_mode"))
    if not text.strip() and name != "editmessagereplymarkup":
        return _telegram_error(400, "Bad Request: message text is empty")
    page = read_page(fields, rich)

    def message(message_id: int) -> JSONResponse:
        return JSONResponse({"ok": True, "result": {
            "message_id": message_id, "from": bot, "chat": {"id": chat_id, "type": "private"}, "date": int(time.time()), "text": text,
        }})

    if name in EDIT_METHODS:
        message_id = _number(fields.get("message_id"))
        if message_id <= 0:
            return _telegram_error(400, "Bad Request: message identifier is not specified")
        if message_id < FIRST_MESSAGE_ID and source["enabled"]:
            if not await run_in_threadpool(notice_service.repository.notice, message_id, source["id"]):
                return _telegram_error(400, "Bad Request: message to edit not found")
            await run_in_threadpool(notice_service.repository.set_buttons, message_id, page["buttons"])
        bot_menus.edited(source["id"], message_id, page, name == "editmessagereplymarkup")
        return message(message_id)

    answer = bot_menus.sent(source["id"], page)
    if answer:
        return message(answer)
    title, body = split_message(text)
    try:
        notice = await run_in_threadpool(
            notice_service.receive, source, title, body, None, bool(_flag(fields.get("disable_notification"))),
            page if rich or page["buttons"] else None,
        )
    except NoticeRateError:
        return _telegram_error(429, "Too Many Requests: retry after 60", parameters={"retry_after": 60})
    return message(notice["id"])


@router.post("/api/notify/{token}")
async def receive_webhook(token: str, request: Request) -> JSONResponse:
    """接收 Webhook：JSON 或表单里的 title 和 message，也可以直接发送纯文字。"""

    source = await run_in_threadpool(notice_service.repository.source_by_token, token)
    if not source:
        return JSONResponse(status_code=401, content={"error": "Token 不正确"})
    raw = await _read_body(request)
    if raw is None:
        return JSONResponse(status_code=413, content={"error": "内容过长"})
    fields = _parse_fields(raw, request.headers.get("content-type", ""))
    if fields is None:
        title, body, alert, silent = "", raw.decode("utf-8", "replace"), None, False
    else:
        title = str(fields.get("title") or "")
        body = str(next((fields[key] for key in ("message", "body", "text", "content") if fields.get(key)), ""))
        alert, silent = _flag(fields.get("alert")), bool(_flag(fields.get("silent")))
    try:
        notice = await run_in_threadpool(notice_service.receive, source, title, body, alert, silent)
    except ValueError as exc:
        return JSONResponse(status_code=400, content={"error": str(exc)})
    except NoticeRateError as exc:
        return JSONResponse(status_code=429, content={"error": str(exc)}, headers={"retry-after": "60"})
    return JSONResponse({"success": True, "id": notice["id"]})
