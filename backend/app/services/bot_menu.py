import asyncio
import logging
import time
from collections import OrderedDict, deque
from collections.abc import Callable
from dataclasses import dataclass, field
from typing import Any


logger = logging.getLogger(__name__)
# 菜单消息的编号从这里往上，不会与通知的编号重复。
FIRST_MESSAGE_ID = 1_000_000_000


class BotMenuError(RuntimeError):
    """脚本没有在线，或没有给出回应。"""


@dataclass
class Waiter:
    """App 发出的一次操作，正在等脚本回应。"""

    update_id: int
    message_id: int | None
    delivered: bool = False
    answered: bool = False
    toast: str = ""
    page: dict[str, Any] | None = None
    # 期间收到的新消息：已按通知保存，脚本没有改写原消息时再当作回应。
    spare: dict[str, Any] | None = None
    changed_at: float = 0


@dataclass
class Session:
    """一个来源的菜单状态，只放在内存里。"""

    updates: deque[tuple[float, dict[str, Any]]] = field(default_factory=deque)
    pages: OrderedDict[int, dict[str, Any]] = field(default_factory=OrderedDict)
    offered: OrderedDict[int, set[str]] = field(default_factory=OrderedDict)
    lock: asyncio.Lock = field(default_factory=asyncio.Lock)
    waiter: Waiter | None = None
    polls: int = 0
    polling: bool = False
    last_poll: float = 0
    # 菜单首页的标题；等待首页时，标题不同的消息仍按通知处理。
    home_title: str = ""
    # 脚本怎样回应按钮：改写原消息，还是另发一条。没弄清之前，新消息一律按通知处理，避免漏掉提醒。
    edits: bool = False
    replies: bool = False


class BotMenus:
    """让脚本用 Telegram 的方式接收 App 发出的指令，并收集它返回的页面。

    只在事件循环里使用，因此不需要加锁；掉线检查只读取时间。
    """

    MAX_POLL_SECONDS = 50
    # 两次轮询之间的空档。
    GAP_SECONDS = 15
    REPLY_SECONDS = 12
    # 指令只在短时间内有效，脚本恢复后不会执行过时的操作。
    UPDATE_SECONDS = 30
    KEEP_PAGES = 12
    STEP_SECONDS = 0.05

    def __init__(self, clock: Callable[[], float] = time.monotonic) -> None:
        """初始化。"""

        self.clock = clock
        self.sessions: dict[str, Session] = {}
        self.last_id = 0

    def _next_id(self) -> int:
        # 用时间作起点，服务器重启后编号仍比之前的大。
        self.last_id = max(self.last_id + 1, int(time.time()))
        return self.last_id

    def _session(self, source_id: str) -> Session:
        return self.sessions.setdefault(source_id, Session())

    def forget(self, source_id: str) -> None:
        """来源被删除后清掉它的状态。"""

        self.sessions.pop(source_id, None)

    def online(self, source_id: str) -> bool:
        """脚本是否正在等待指令。"""

        session = self.sessions.get(source_id)
        return bool(session and session.last_poll and (session.polling or self.clock() - session.last_poll < self.GAP_SECONDS))

    # ---------- 脚本一侧 ----------

    async def poll(
        self, source_id: str, offset: int = 0, limit: int = 100, timeout: float = 0,
        gone: Callable[[], bool] = lambda: False,
    ) -> list[dict[str, Any]]:
        """等待新的指令，规则与 Telegram 的 getUpdates 相同。"""

        session = self._session(source_id)
        session.polls += 1
        mine, deadline = session.polls, self.clock() + min(max(timeout, 0), self.MAX_POLL_SECONDS)
        session.polling, session.last_poll = True, self.clock()
        try:
            while True:
                while session.updates and self.clock() - session.updates[0][0] > self.UPDATE_SECONDS:
                    session.updates.popleft()
                if offset > 0:
                    session.updates = deque(item for item in session.updates if item[1]["update_id"] >= offset)
                elif offset < 0:
                    session.updates = deque(list(session.updates)[offset:])
                    offset = 0
                # 连接已断开时不能交出指令，否则会当成已经送达。
                if mine != session.polls or gone():
                    return []
                if session.updates:
                    ready = [update for _, update in list(session.updates)[:max(1, min(limit, 100))]]
                    if session.waiter and any(update["update_id"] == session.waiter.update_id for update in ready):
                        session.waiter.delivered = True
                    return ready
                if self.clock() >= deadline:
                    return []
                await asyncio.sleep(self.STEP_SECONDS)
        finally:
            if mine == session.polls:
                session.polling, session.last_poll = False, self.clock()

    def sent(self, source_id: str, page: dict[str, Any]) -> int | None:
        """脚本发来新消息；是对指令的回应时返回消息编号，否则按通知处理。"""

        session = self.sessions.get(source_id)
        waiter = session.waiter if session else None
        if not session or not waiter or waiter.page or not waiter.delivered:
            return None
        if waiter.message_id is None:
            if session.home_title and page["title"] != session.home_title:
                return None
            session.home_title = page["title"]
        elif session.edits or not session.replies:
            waiter.spare = None if session.edits else page
            waiter.changed_at = self.clock()
            return None
        message_id = self._next_id()
        self._show(session, message_id, page, reply=True)
        return message_id

    def edited(self, source_id: str, message_id: int, page: dict[str, Any], offered_only: bool = False) -> dict[str, Any]:
        """脚本改写了一条消息；[offered_only] 表示只换了按钮。"""

        session = self._session(source_id)
        session.edits = True
        if offered_only:
            page = {**(session.pages.get(message_id) or {"title": "", "blocks": []}), "buttons": page["buttons"]}
        return self._show(session, message_id, page, reply=bool(session.waiter and session.waiter.message_id == message_id))

    def _show(self, session: Session, message_id: int, page: dict[str, Any], reply: bool) -> dict[str, Any]:
        page = {**page, "messageId": message_id, "version": self._next_id()}
        session.pages[message_id] = page
        session.pages.move_to_end(message_id)
        self.offer(session, message_id, page)
        while len(session.pages) > self.KEEP_PAGES:
            session.pages.popitem(last=False)
        if reply and session.waiter:
            session.waiter.page, session.waiter.changed_at = page, self.clock()
        return page

    def offer(self, session: Session, message_id: int, page: dict[str, Any]) -> None:
        """记住消息上出现过的按钮，App 只能触发这些操作。"""

        known = session.offered.setdefault(message_id, set())
        known.update(button["data"] for row in page.get("buttons") or [] for button in row if button.get("data"))
        session.offered.move_to_end(message_id)
        while len(session.offered) > self.KEEP_PAGES * 2:
            session.offered.popitem(last=False)

    def answered(self, source_id: str, query_id: str, text: str) -> None:
        """脚本确认收到按钮操作，可能带一句提示。"""

        session = self.sessions.get(source_id)
        waiter = session.waiter if session else None
        if waiter and str(waiter.update_id) == query_id:
            waiter.answered, waiter.toast = True, " ".join(text.split())[:200]
            waiter.changed_at = self.clock()

    # ---------- App 一侧 ----------

    def page(self, source_id: str, message_id: int) -> dict[str, Any] | None:
        """读取页面的最新内容。"""

        session = self.sessions.get(source_id)
        return session.pages.get(message_id) if session else None

    async def command(self, source: dict[str, Any], chat_id: int, text: str) -> dict[str, Any]:
        """发送一条指令，例如 /start。"""

        message = {
            "message_id": self._next_id(), "from": _person(chat_id), "chat": _chat(chat_id), "date": int(time.time()), "text": text,
        }
        if text.startswith("/"):
            message["entities"] = [{"offset": 0, "length": len(text.split()[0]), "type": "bot_command"}]
        return await self._ask(source["id"], None, lambda _: {"message": message})

    async def press(self, source: dict[str, Any], chat_id: int, message_id: int, data: str, notice: dict[str, Any] | None = None) -> dict[str, Any]:
        """按下一个按钮；[notice] 为通知自带的页面。"""

        session = self._session(source["id"])
        if notice:
            self.offer(session, message_id, notice)
        if data not in session.offered.get(message_id, set()):
            raise BotMenuError("页面已过期，请返回后重新打开")
        page = session.pages.get(message_id) or notice or {}
        return await self._ask(source["id"], message_id, lambda update_id: {"callback_query": {
            "id": str(update_id), "from": _person(chat_id), "chat_instance": source["id"], "data": data,
            "message": {
                "message_id": message_id, "from": _bot(source), "chat": _chat(chat_id), "date": int(time.time()), "text": page.get("title") or "",
            },
        }})

    async def _ask(self, source_id: str, message_id: int | None, build: Callable[[int], dict[str, Any]]) -> dict[str, Any]:
        session = self._session(source_id)
        async with session.lock:
            if not self.online(source_id):
                raise BotMenuError("脚本没有连上，请检查它是否在运行")
            update_id = self._next_id()
            waiter = session.waiter = Waiter(update_id, message_id)
            session.updates.append((self.clock(), {"update_id": update_id, **build(update_id)}))
            deadline = self.clock() + self.REPLY_SECONDS
            try:
                while self.clock() < deadline:
                    quiet = self.clock() - waiter.changed_at
                    # 改写页面和按钮提示是两次请求，先后不定，稍等一下另一个。
                    if waiter.page and (message_id is None or waiter.answered or quiet > 0.4):
                        break
                    if (waiter.spare or waiter.answered and waiter.toast) and quiet > 2:
                        break
                    await asyncio.sleep(self.STEP_SECONDS)
            finally:
                session.waiter = None
                # 等完就作废：脚本之后重启也不会再执行一次。
                session.updates = deque(item for item in session.updates if item[1]["update_id"] != update_id)
            if waiter.spare and not waiter.page:
                session.replies = not session.edits
                waiter.page = self._show(session, self._next_id(), waiter.spare, reply=False)
            if waiter.page or waiter.answered:
                return {"page": waiter.page, "toast": waiter.toast or None}
            if message_id is None:
                session.home_title = ""
            raise BotMenuError("脚本没有回应，请稍后再试" if waiter.delivered else "脚本没有连上，请检查它是否在运行")


def _bot(source: dict[str, Any]) -> dict[str, Any]:
    return {"id": int(source["token"].split(":")[0]), "is_bot": True, "first_name": source["name"], "username": "notice_bot"}


def _person(chat_id: int) -> dict[str, Any]:
    return {"id": chat_id, "is_bot": False, "first_name": "Norhaven"}


def _chat(chat_id: int) -> dict[str, Any]:
    return {"id": chat_id, "type": "private", "first_name": "Norhaven"} if chat_id > 0 else {"id": chat_id, "type": "group", "title": "Norhaven"}


bot_menus = BotMenus()
