import logging
import threading
import time
from collections.abc import Callable
from concurrent.futures import ThreadPoolExecutor
from typing import Any
from urllib.parse import urlsplit

from app.db.hub_repository import HubRepository, hub_repository, service_source_id
from app.services.bot_menu import BotMenus, bot_menus
from app.services.komari import KomariClient, KomariError
from app.services.notices import NoticeRateError, NoticeService, notice_service


logger = logging.getLogger(__name__)
CACHE_SECONDS = 3


def normalize_url(value: str) -> str:
    """整理服务地址，没写协议时使用 https。"""

    raw = value.strip()
    if raw and "://" not in raw:
        raw = f"https://{raw}"
    try:
        target = urlsplit(raw)
        valid = target.scheme in {"http", "https"} and bool(target.hostname) and not target.query and not target.fragment
        # 读取端口时才会检查它是否有效。
        _ = target.port
    except ValueError:
        valid = False
    if not valid or any(char.isspace() for char in raw):
        raise ValueError("地址格式不正确")
    if target.username or target.password:
        raise ValueError("地址里不要包含账号密码")
    return raw.rstrip("/")


class HubService:
    """管理接入的服务并读取它们的状态。"""

    def __init__(
        self,
        repository: HubRepository = hub_repository,
        client: Callable[[str, str], KomariClient] = KomariClient,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        """初始化服务管理。"""

        self.repository = repository
        self.client = client
        self.clock = clock
        self.cache: dict[str, tuple[float, list[dict[str, Any]]]] = {}

    def _client(self, service: dict[str, Any]) -> KomariClient:
        return self.client(service["base_url"], service["secret"])

    def test(self, base_url: str, secret: str) -> int:
        """验证地址和密钥，返回读到的节点数。"""

        return self.client(normalize_url(base_url), secret.strip()).check()

    def save(self, service_id: str | None, name: str, base_url: str, secret: str | None) -> dict[str, Any]:
        """验证后保存；修改时密钥为 None 表示保留原来的。

        异常:
            LookupError: 要修改的服务不存在。
            ValueError: 地址格式不正确。
            KomariError: 连接失败。
        """

        current = self.repository.service(service_id) if service_id else None
        if service_id and not current:
            raise LookupError("这个服务已被删除")
        url = normalize_url(base_url)
        if secret is None:
            # 换了地址时不能把旧密钥发给新地址。
            if current and current["secret"] and current["base_url"] != url:
                raise ValueError("更换地址后需要重新填写 API Key")
            secret = current["secret"] if current else ""
        self.test(url, secret)
        if service_id:
            self.repository.update_service(service_id, name.strip(), url, secret.strip())
            self.cache.pop(service_id, None)
        else:
            service_id = self.repository.add_service("komari", name.strip(), url, secret.strip())
        logger.info("服务已保存：id=%s hasSecret=%s", service_id, bool(secret))
        return self.public(self.repository.service(service_id) or {})

    @staticmethod
    def public(service: dict[str, Any]) -> dict[str, Any]:
        """返回给客户端的内容，不包含密钥。"""

        return {
            "id": service["id"], "kind": service["kind"], "name": service["name"],
            "baseUrl": service["base_url"], "hasSecret": bool(service["secret"]),
        }

    def delete(self, service_id: str) -> None:
        """移除服务。"""

        self.repository.delete_service(service_id)
        self.cache.pop(service_id, None)

    def nodes(self, service: dict[str, Any], fresh: bool = False) -> list[dict[str, Any]]:
        """读取节点；几秒内重复读取时使用刚才的结果。"""

        cached = self.cache.get(service["id"])
        if not fresh and cached and self.clock() - cached[0] < CACHE_SECONDS:
            return cached[1]
        nodes = self._client(service).nodes()
        self.cache[service["id"]] = (self.clock(), nodes)
        return nodes

    def overview(self) -> list[dict[str, Any]]:
        """同时读取全部服务，单个服务出错不影响其他服务。"""

        services = self.repository.services()
        if not services:
            return []

        def read(service: dict[str, Any]) -> dict[str, Any]:
            try:
                return {**self.public(service), "error": None, "nodes": self.nodes(service)}
            except KomariError as exc:
                return {**self.public(service), "error": str(exc), "nodes": []}

        with ThreadPoolExecutor(max_workers=min(8, len(services))) as executor:
            return list(executor.map(read, services))

    def history(self, service_id: str, node_id: str, hours: int) -> dict[str, Any]:
        """读取单个节点的历史数据。"""

        service = self.repository.service(service_id)
        if not service:
            raise LookupError("这个服务已被删除")
        return self._client(service).history(node_id, hours)


def duration_text(seconds: float) -> str:
    """把时长写成“12 分钟”这样的文字。"""

    minutes = max(1, round(seconds / 60))
    if minutes < 60:
        return f"{minutes} 分钟"
    if minutes < 48 * 60:
        hours, rest = divmod(minutes, 60)
        return f"{hours} 小时 {rest} 分钟" if rest else f"{hours} 小时"
    return f"{minutes // (24 * 60)} 天"


class HubMonitor:
    """定时检查 Komari 节点，掉线和恢复时发出通知。"""

    INTERVAL_SECONDS = 60
    # 连续几次异常才算数，避免网络抖动误报。
    NODE_MISSES = 2
    SERVICE_MISSES = 3
    # 同时变化的节点超过这个数时合并成一条。
    MERGE_ABOVE = 3
    # 带菜单的脚本连续几次检查都没有连上时提醒。
    MENU_MISSES = 3

    def __init__(
        self,
        hub: HubService,
        notices: NoticeService = notice_service,
        clock: Callable[[], float] = time.monotonic,
        menus: BotMenus = bot_menus,
    ) -> None:
        """初始化检查任务。"""

        self.hub = hub
        self.notices = notices
        self.clock = clock
        self.stop_event = threading.Event()
        self.thread: threading.Thread | None = None
        self.states: dict[str, dict[str, Any]] = {}
        self.menus = menus
        self.menu_misses: dict[str, int] = {}

    def start(self) -> None:
        """启动后台检查。"""

        self.stop_event.clear()
        self.thread = threading.Thread(target=self._run, name="hub-monitor", daemon=True)
        self.thread.start()

    def shutdown(self) -> None:
        """停止后台检查。"""

        self.stop_event.set()
        if self.thread:
            self.thread.join(timeout=2)

    def _run(self) -> None:
        while not self.stop_event.is_set():
            try:
                self.check_once()
                self.check_menus()
                self.hub.repository.delete_expired()
            except Exception as exc:
                logger.exception("检查服务状态出错：%s", exc)
            self.stop_event.wait(self.INTERVAL_SECONDS)

    def check_once(self) -> None:
        """检查一遍全部服务。"""

        services = self.hub.repository.services()
        for service_id in set(self.states) - {service["id"] for service in services}:
            del self.states[service_id]
        for service in services:
            if self.stop_event.is_set():
                return
            # 换了地址后重新开始记录，不拿旧站点的节点来比较。
            key = service["base_url"]
            state = self.states.get(service["id"])
            if state is None or state["url"] != key:
                state = self.states[service["id"]] = {"url": key, "misses": 0, "down": False, "nodes": None}
            try:
                nodes = self.hub.nodes(service, fresh=True)
            except KomariError as exc:
                self._service_failed(service, state, str(exc))
                continue
            except Exception as exc:
                logger.exception("读取服务出错：service=%s error=%s", service["id"], exc)
                continue
            if state["down"]:
                self._notify(service, f"{service['name']} 已恢复连接", "", False)
            state["misses"], state["down"] = 0, False
            self._compare(service, state, nodes)

    def check_menus(self) -> None:
        """脚本停止接收指令时，它的提醒多半也发不出来，要告诉用户。"""

        for source_id in list(self.menus.sessions):
            source = self.notices.repository.source(source_id)
            if not source or not source["menu"]:
                continue
            misses = 0 if self.menus.online(source_id) else self.menu_misses.get(source_id, 0) + 1
            before, self.menu_misses[source_id] = self.menu_misses.get(source_id, 0), misses
            try:
                if misses == self.MENU_MISSES:
                    self.notices.receive(source, f"{source['name']} 连不上", "脚本已停止响应，它的提醒可能也发不出来。", alert=True)
                elif not misses and before >= self.MENU_MISSES:
                    self.notices.receive(source, f"{source['name']} 已恢复连接", "", alert=False)
            except NoticeRateError:
                logger.warning("通知过于频繁，已跳过：source=%s", source_id)

    def _service_failed(self, service: dict[str, Any], state: dict[str, Any], error: str) -> None:
        state["misses"] += 1
        if state["misses"] >= self.SERVICE_MISSES and not state["down"]:
            state["down"] = True
            self._notify(service, f"{service['name']} 连不上", error, True)

    def _compare(self, service: dict[str, Any], state: dict[str, Any], nodes: list[dict[str, Any]]) -> None:
        now, previous = self.clock(), state["nodes"]
        current: dict[str, dict[str, Any]] = {}
        offline: list[str] = []
        recovered: list[tuple[str, float | None]] = []
        for node in nodes:
            before = (previous or {}).get(node["id"])
            if node["online"]:
                if before and before["down"]:
                    recovered.append((node["name"], now - before["since"] if before["since"] is not None else None))
                current[node["id"]] = {"misses": 0, "down": False, "since": None}
            elif before is None:
                # 刚开始检查时就离线的节点不提醒，恢复时再说。
                current[node["id"]] = {"misses": 0, "down": True, "since": None}
            else:
                misses = before["misses"] + 1
                since = before["since"] if before["misses"] or before["down"] else now
                down = before["down"] or misses >= self.NODE_MISSES
                if down and not before["down"]:
                    offline.append(node["name"])
                current[node["id"]] = {"misses": misses, "down": down, "since": since}
        state["nodes"] = current
        if len(offline) > self.MERGE_ABOVE:
            self._notify(service, f"{len(offline)} 台节点离线", "、".join(offline), True)
        else:
            for name in offline:
                self._notify(service, f"{name} 离线", "连续两次检查都不在线", True)
        if len(recovered) > self.MERGE_ABOVE:
            self._notify(service, f"{len(recovered)} 台节点恢复在线", "、".join(name for name, _ in recovered), False)
        else:
            for name, seconds in recovered:
                self._notify(service, f"{name} 恢复在线", f"离线了 {duration_text(seconds)}" if seconds is not None else "", False)

    def _notify(self, service: dict[str, Any], title: str, body: str, alert: bool) -> None:
        source = self.hub.repository.ensure_source(service_source_id(service["id"]), service["kind"], service["name"])
        try:
            self.notices.receive(source, title, body, alert=alert)
        except NoticeRateError:
            logger.warning("通知过于频繁，已跳过：service=%s title=%s", service["id"], title)


hub_service = HubService()
hub_monitor = HubMonitor(hub_service)
