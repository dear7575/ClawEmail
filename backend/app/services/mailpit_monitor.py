import base64
import json
import logging
import threading
from datetime import datetime, timedelta, timezone
from typing import Any

from websockets.sync.client import connect

from app.db.hub_repository import service_source_id
from app.services.hub import HubService, account_of, hub_service
from app.services.mailpit import MailpitClient, recipients
from app.services.notices import NoticeRateError, NoticeService, notice_service
from app.services.outside import LoginRequired, ServiceError, parse_time


logger = logging.getLogger(__name__)
# 一次看最近这么多封；断开期间收到更多时合并成一条提醒。
RECENT = 50
MERGE_ABOVE = 5
# 几乎同时到达的邮件，先后顺序可能与时间不一致，往前多看几秒；已经提醒过的不会重复。
OVERLAP = timedelta(seconds=10)
SETTLED = timedelta(hours=1)


class MailpitWatcher:
    """守着一个 Mailpit，有新邮件就提醒。"""

    # 连不上实时通知时，隔这么久查一次。
    RETRY_SECONDS = 30
    # 连着的时候也定时核对，防止漏掉。
    CHECK_SECONDS = 300

    def __init__(self, service_id: str, hub: HubService, notices: NoticeService, opener: Any = connect) -> None:
        """初始化；[opener] 用来建立实时连接。"""

        self.service_id = service_id
        self.hub = hub
        self.notices = notices
        self.opener = opener
        self.stop_event = threading.Event()
        self.thread = threading.Thread(target=self._run, name="mailpit-watch", daemon=True)

    def _run(self) -> None:
        while not self.stop_event.is_set():
            try:
                self.check()
                self._listen()
            except (LoginRequired, ServiceError, LookupError) as exc:
                # 连不上和登录失效由服务检查统一提醒。
                logger.info("暂时读不到 Mailpit：service=%s error=%s", self.service_id, exc)
            except Exception as exc:
                logger.warning("Mailpit 实时连接断开，将重连：service=%s errorType=%s", self.service_id, type(exc).__name__)
            self.stop_event.wait(self.RETRY_SECONDS)

    def _listen(self) -> None:
        service = self.hub.repository.service(self.service_id)
        if not service:
            return
        secret = account_of(service) or {}
        token = base64.b64encode(f"{secret.get('account') or ''}:{secret.get('password') or ''}".encode()).decode()
        with self.opener(
            f"ws{service['base_url'].removeprefix('http')}/api/events",
            additional_headers={"Authorization": f"Basic {token}"} if secret.get("account") else None,
            proxy=None, open_timeout=10, max_size=2**20,
        ) as socket:
            # 连上之前到达的邮件。
            self.check()
            idle = 0
            while not self.stop_event.is_set():
                try:
                    message = json.loads(socket.recv(timeout=1))
                except TimeoutError:
                    idle += 1
                    if idle >= self.CHECK_SECONDS:
                        idle = 0
                        self.check()
                    continue
                if isinstance(message, dict) and message.get("Type") == "new":
                    self.check()

    def check(self) -> None:
        """找出还没提醒过的邮件。第一次只记下位置，已有的邮件不提醒。"""

        repository = self.hub.repository
        service = repository.service(self.service_id)
        if not service or not service["enabled"] or service["kind"] != MailpitClient.kind:
            return
        client = self.hub.outside(service)
        rows = [(at, row) for row in client.recent(RECENT) if (at := parse_time(row.get("Created")))]
        newest = max((at for at, _ in rows), default=None)
        seen = parse_time(service["seen"]) if service["seen"] else None
        if seen is None:
            # 还没有邮件时记下很早的时间，这样第一封也会提醒。
            repository.set_seen(self.service_id, service["base_url"], newest.isoformat() if newest else "2000-01-01T00:00:00+00:00")
            return
        source = repository.ensure_source(service_source_id(self.service_id), service["kind"], service["name"])
        fresh = [row for at, row in sorted(rows, key=lambda one: one[0]) if at > seen and not repository.has_mail_notice(source["id"], str(row["ID"]))]
        if fresh:
            self.hub.statuses.pop(self.service_id, None)
        if len(fresh) > MERGE_ABOVE:
            subjects = "\n".join(str(row.get("Subject") or "（无主题）") for row in reversed(fresh[-MERGE_ABOVE:]))
            self._send(source, f"收到 {len(fresh)} 封新邮件", subjects, {"id": "", "serviceId": self.service_id, "code": None})
        else:
            for row in fresh:
                self._remind(client, source, row)
        if newest:
            # 提醒记录过些天会清理，所以邮件放久了就直接以它的时间为准。
            settled = len(fresh) > MERGE_ABOVE or datetime.now(timezone.utc) - newest > SETTLED
            reached = newest if settled else newest - OVERLAP
            if reached > seen:
                repository.set_seen(self.service_id, service["base_url"], reached.isoformat())

    def _remind(self, client: MailpitClient, source: dict[str, Any], row: dict[str, Any]) -> None:
        try:
            code = client.full_code(row)
        except (ServiceError, LoginRequired, LookupError, ValueError) as exc:
            # 看不了全文也要提醒，验证码点开后再看。
            logger.info("没有读到邮件全文：%s", exc)
            code = client.code(row)
        shown = client.shown(row)
        sender = shown["from"]["name"] or "未知发件人"
        to = "、".join(recipients(row)) or "未知地址"
        self._send(
            source, f"验证码 {code} · {sender}" if code else sender, f"{' '.join(shown['subject'].split())[:200] or '（无主题）'}\n发给 {to}",
            {"id": str(row["ID"]), "serviceId": self.service_id, "code": code},
        )

    def _send(self, source: dict[str, Any], title: str, body: str, mail: dict[str, Any]) -> None:
        try:
            self.notices.receive(source, title, body, alert=False, mail=mail)
        except NoticeRateError:
            logger.warning("新邮件太多，已跳过提醒：service=%s", self.service_id)


class MailpitMonitor:
    """为每个启用的 Mailpit 各开一个监听，服务有变动时跟着调整。"""

    INTERVAL_SECONDS = 5

    def __init__(self, hub: HubService, notices: NoticeService = notice_service, watcher: Any = MailpitWatcher) -> None:
        """初始化监听。"""

        self.hub = hub
        self.notices = notices
        self.watcher = watcher
        self.stop_event = threading.Event()
        self.thread: threading.Thread | None = None
        self.watchers: dict[str, tuple[tuple[str, str, str], MailpitWatcher]] = {}

    def start(self) -> None:
        """启动监听。"""

        self.stop_event.clear()
        self.thread = threading.Thread(target=self._run, name="mailpit-monitor", daemon=True)
        self.thread.start()

    def shutdown(self) -> None:
        """停止全部监听。"""

        self.stop_event.set()
        if self.thread:
            self.thread.join(timeout=2)
        for service_id in list(self.watchers):
            self._stop(service_id)

    def _run(self) -> None:
        while not self.stop_event.is_set():
            try:
                self.refresh()
            except Exception as exc:
                logger.exception("调整 Mailpit 监听出错：%s", exc)
            self.stop_event.wait(self.INTERVAL_SECONDS)

    def refresh(self) -> None:
        """按现在的服务列表开始或停止监听。"""

        wanted = {}
        for service in self.hub.repository.services():
            if service["kind"] == MailpitClient.kind and service["enabled"]:
                secret = account_of(service) or {}
                wanted[service["id"]] = (service["base_url"], secret.get("account") or "", secret.get("password") or "")
        for service_id, (key, _) in list(self.watchers.items()):
            if wanted.get(service_id) != key:
                self._stop(service_id)
        for service_id, key in wanted.items():
            if service_id not in self.watchers:
                watcher = self.watcher(service_id, self.hub, self.notices)
                self.watchers[service_id] = (key, watcher)
                watcher.thread.start()

    def _stop(self, service_id: str) -> None:
        self.watchers.pop(service_id)[1].stop_event.set()


mailpit_monitor = MailpitMonitor(hub_service)
