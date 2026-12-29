import html
import json
import logging
import re
import threading
import time
from collections import defaultdict, deque
from collections.abc import Callable
from concurrent.futures import ThreadPoolExecutor
from typing import Any

from app.db.hub_repository import HubRepository, hub_repository
from app.services.sse import SseHub, sse_hub
from app.services.telegram import TelegramService, telegram_service
from app.services.web_push import WebPushService, web_push_service


logger = logging.getLogger(__name__)
TITLE_LIMIT = 120
BODY_LIMIT = 4000
# 推送服务对单条内容有长度限制，手机上点开后再显示全文。
PUSH_BODY_LIMIT = 500
MAIL_SOURCE_ID = "mail-service"
# 来源停用时不保存通知，回复给发送方的编号。
SKIPPED_ID = 1

RECOVERED = re.compile(r"恢复|解除|已上线|recover|resolved|back online|\bis up\b", re.I)
PROBLEM = re.compile(
    r"离线|掉线|宕机|故障|告警|警报|异常|失败|断开|超时|连不上|\boffline\b|\bdown\b|\bcritical\b|\balert\b|\berror\b|\bfail(ed|ure)?\b", re.I
)


class NoticeRateError(RuntimeError):
    """同一来源短时间内发得太多。"""


def looks_like_alert(title: str) -> bool:
    """来源没有说明级别时，按标题判断是不是告警。"""

    return bool(PROBLEM.search(title)) and not RECOVERED.search(title)


def split_message(text: str) -> tuple[str, str]:
    """把一段文字拆成标题（第一行）和正文。"""

    lines = [line.strip() for line in text.strip().splitlines()]
    title = lines[0] if lines else ""
    body = re.sub(r"\n{3,}", "\n\n", "\n".join(lines[1:]).strip())
    return title, body


def rich_text(value: Any) -> str:
    """把 sendRichMessage 的内容拆成纯文字：段落和表格行各占一行，单元格用空格分开。

    富文本消息形如 {"html": "<p>标题</p><table>...</table>"}，表单发送时它是一段 JSON 文字。
    """

    if isinstance(value, str):
        try:
            value = json.loads(value)
        except ValueError:
            return plain_text(value, "html")
    if not isinstance(value, dict):
        return ""
    content = next((str(value[key]) for key in ("html", "text", "message") if value.get(key)), "")
    if not content:
        return ""
    text = re.sub(r"<br\s*/?>", "\n", content, flags=re.I)
    text = re.sub(r"</(?:p|div|h[1-6]|li|tr|table)>", "\n", text, flags=re.I)
    text = re.sub(r"</(?:td|th)>", "  ", text, flags=re.I)
    text = html.unescape(re.sub(r"</?[a-zA-Z][^>]*>", "", text))
    lines = [" ".join(line.split()) for line in text.splitlines()]
    return "\n".join(line for line in lines if line)


def plain_text(text: str, parse_mode: str | None) -> str:
    """去掉 Telegram 消息里的排版标记，只保留文字。"""

    mode = (parse_mode or "").lower()
    if mode == "html":
        return html.unescape(re.sub(r"</?[a-zA-Z][^>]*>", "", text))
    if mode in {"markdown", "markdownv2"}:
        text = re.sub(r"(?<!\\)\[([^\]]+)\]\([^)\s]+\)", r"\1", text)
        return re.sub(
            r"\\([!-/:-@\[-`{-~])|```(?:\w+\n)?|[*`~]{1,2}|\|\||(?<!\w)_+|_+(?!\w)", lambda match: match.group(1) or "", text
        )
    return text


def _clip(value: str, limit: int) -> str:
    return value if len(value) <= limit else f"{value[:limit - 1]}…"


class NoticeService:
    """接收各来源的通知：入库、推送到手机，并按需转发到 Telegram。"""

    WINDOW_SECONDS = 60
    MAX_PER_WINDOW = 30
    TELEGRAM_DELAYS = (0, 10, 60)

    def __init__(
        self,
        repository: HubRepository = hub_repository,
        push: WebPushService = web_push_service,
        telegram: TelegramService = telegram_service,
        events: SseHub = sse_hub,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        """初始化通知服务。"""

        self.repository = repository
        self.push = push
        self.telegram = telegram
        self.events = events
        self.clock = clock
        self.lock = threading.Lock()
        self.recent: dict[str, deque[float]] = defaultdict(deque)
        self.executor: ThreadPoolExecutor | None = None
        self.stop_event = threading.Event()

    def start(self) -> None:
        """允许转发到 Telegram。"""

        self.stop_event.clear()

    def shutdown(self) -> None:
        """停止转发。"""

        self.stop_event.set()
        with self.lock:
            executor, self.executor = self.executor, None
        if executor:
            executor.shutdown(wait=False, cancel_futures=True)

    def receive(
        self, source: dict[str, Any], title: str, body: str = "", alert: bool | None = None, silent: bool = False,
        page: dict[str, Any] | None = None, mail: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        """保存通知并提醒用户；[mail] 说明提醒的是哪封邮件，这种不显示在通知列表里。

        异常:
            ValueError: 没有内容。
            NoticeRateError: 同一来源一分钟内超过上限。
        """

        title, body = " ".join(title.split()), body.strip()
        if not title:
            title, body = split_message(body)
        if not title:
            raise ValueError("通知内容不能为空")
        if not source.get("enabled", 1):
            # 发送方照常得到成功，避免脚本因为停用而报错或反复重试。
            return {"id": SKIPPED_ID}
        if len(title) > TITLE_LIMIT:
            body = f"{title}\n{body}".strip()
        self._check_rate(source["id"])
        if alert is None:
            alert = looks_like_alert(title)
        notice = self.repository.add_notice(source, _clip(title, TITLE_LIMIT), _clip(body, BODY_LIMIT), alert, silent, page, mail)
        logger.info("收到通知：id=%s source=%s alert=%s", notice["id"], source["id"], alert)
        self.events.broadcast("notice", {"type": "notice", "data": {"id": notice["id"]}})
        self._remind(source, notice)
        return notice

    def read_mails(self, source_id: str, mail_ids: list[str] | None = None) -> None:
        """邮件已经读过或删除，收起手机上的提醒。"""

        found = self.repository.mark_mails_read(source_id, mail_ids)
        if found:
            self.events.broadcast("notice", {"type": "notice_read", "data": {"noticeId": found[0] if len(found) == 1 else None}})

    def receive_mail_trouble(self, title: str, body: str) -> None:
        """邮件服务自身出问题时提醒，失败不影响收信。"""

        try:
            self.receive(self.repository.ensure_source(MAIL_SOURCE_ID, "mail", "邮件服务"), title, body, alert=True)
        except Exception as exc:
            logger.warning("邮件服务告警保存失败：%s", exc)

    def _check_rate(self, source_id: str) -> None:
        now = self.clock()
        with self.lock:
            recent = self.recent[source_id]
            while recent and recent[0] <= now - self.WINDOW_SECONDS:
                recent.popleft()
            if len(recent) >= self.MAX_PER_WINDOW:
                raise NoticeRateError("发送太频繁，请稍后再试")
            recent.append(now)

    def _remind(self, source: dict[str, Any], notice: dict[str, Any]) -> None:
        if source["level"] != "list":
            try:
                self.push.broadcast(push_payload(source, notice), f"noticeId={notice['id']}")
            except Exception as exc:
                # 通知已入库，推送出错不能让发送方收到失败并重复发送。
                logger.error("通知推送失败：id=%s error=%s", notice["id"], exc)
        if source["forward_telegram"]:
            with self.lock:
                if self.stop_event.is_set():
                    return
                if self.executor is None:
                    self.executor = ThreadPoolExecutor(max_workers=2, thread_name_prefix="notice-telegram")
                self.executor.submit(self._forward, notice)

    def _forward(self, notice: dict[str, Any]) -> None:
        text = _clip("\n".join(part for part in (f"{notice['source_name']} · {notice['title']}", notice["body"]) if part), 4096)
        for delay in self.TELEGRAM_DELAYS:
            if self.stop_event.wait(delay):
                return
            try:
                self.telegram.send_message(text)
                return
            except ValueError as exc:
                logger.warning("通知未转发到 Telegram：id=%s error=%s", notice["id"], exc)
                return
            except Exception as exc:
                logger.warning("通知转发到 Telegram 失败：id=%s error=%s", notice["id"], exc)


def push_payload(source: dict[str, Any], notice: dict[str, Any]) -> dict[str, Any]:
    """生成推送到手机的内容；夜间是否静音由手机按当地时间判断。"""

    mail = json.loads(notice["mail"]) if notice.get("mail") else None
    return {
        "title": notice["title"],
        "body": _clip(notice["body"], PUSH_BODY_LIMIT) or source["name"],
        "mailId": None,
        "code": mail["code"] if mail else None,
        "mail": mail,
        "noticeId": notice["id"],
        "sourceName": source["name"],
        "kind": source["kind"],
        "alert": bool(notice["alert"]),
        "silent": source["level"] == "silent" or bool(notice["silent"]),
        "nightMute": bool(source["night_mute"]),
    }


notice_service = NoticeService()
