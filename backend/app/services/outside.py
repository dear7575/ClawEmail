import logging
import secrets
import threading
import time
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timezone
from typing import Any
from urllib.parse import quote

import httpx


logger = logging.getLogger(__name__)
TIMEOUT_SECONDS = 12
# 申请证书、同步上传这类操作可能要几分钟。
SLOW_SECONDS = 300
MAX_RESPONSE_BYTES = 8 * 1024 * 1024
# 返回给手机前去掉的内容；只去掉文字，不影响同名的对象。
HIDDEN_FIELDS = {"password", "secret", "token", "certificate", "certificate_key", "intermediate_certificate", "dns_provider_credentials"}


class ServiceError(RuntimeError):
    """访问接入的服务失败，消息可直接显示给用户。"""


class LoginRequired(ServiceError):
    """保存的登录状态已失效，需要用户重新登录。"""


class CodeRequired(Exception):
    """账号开启了两步验证，还需要验证码才能完成登录。"""

    def __init__(self, state: dict[str, Any], recovery: bool = False) -> None:
        """[state] 为提交验证码时要带上的内容，只留在服务器；[recovery] 表示也能用恢复码。"""

        super().__init__("需要验证码")
        self.state = state
        self.recovery = recovery


@dataclass(frozen=True)
class Rule:
    """允许 App 调用的一个接口。

    path 里的 {id} 只匹配数字，{name} 匹配任意名称；带 label 的是修改操作，会留下记录。
    """

    method: str
    path: str
    label: str = ""
    query: frozenset[str] = frozenset()
    slow: bool = False

    def matches(self, method: str, segments: list[str]) -> bool:
        """判断请求是否符合这条规则。"""

        parts = self.path.split("/")
        if method != self.method or len(parts) != len(segments):
            return False
        return all(
            (value.isascii() and value.isdigit()) if part == "{id}" else part == "{name}" or part == value
            for part, value in zip(parts, segments, strict=True)
        )


def parse_time(value: Any) -> datetime | None:
    """解析服务返回的时间；没写时区时按 UTC 处理。"""

    try:
        parsed = datetime.fromisoformat(str(value))
    except ValueError:
        return None
    return parsed if parsed.tzinfo else parsed.replace(tzinfo=timezone.utc)


def clean(value: Any, hidden: frozenset[str] | set[str] = HIDDEN_FIELDS) -> Any:
    """去掉返回内容里的密码、密钥和证书原文。"""

    if isinstance(value, list):
        return [clean(item, hidden) for item in value]
    if isinstance(value, dict):
        return {key: clean(item, hidden) for key, item in value.items() if not (key in hidden and isinstance(item, str))}
    return value


def issue(key: str, title: str, note: str = "", target: str = "", bad: bool = False) -> dict[str, Any]:
    """一条需要留意的事项；[key] 用于判断是否提醒过，[target] 是 App 里对应的页面。"""

    return {"key": key, "title": title, "note": note, "target": target, "bad": bad}


class Outside:
    """用账号接入的服务。登录信息只在服务器上使用，App 通过 [RULES] 里列出的接口操作。"""

    kind = ""
    label = ""
    RULES: list[Rule] = []

    def __init__(
        self,
        base_url: str,
        secret: dict[str, Any] | None = None,
        save: Callable[[dict[str, Any]], None] = lambda _secret: None,
        client_factory: Callable[..., httpx.Client] = httpx.Client,
    ) -> None:
        """初始化；[save] 在登录信息更新后调用。"""

        self.base_url = base_url
        self.secret = secret or {}
        self.save = save
        self.client_factory = client_factory
        # 重新登录时原来的登录信息和地址。
        self.previous: dict[str, Any] = {}

    # ---------- 各服务实现 ----------

    def sign_in(self, form: dict[str, str]) -> None:
        """用填写的内容登录，成功后登录信息在 [secret] 里；需要验证码时抛出 CodeRequired。"""

        raise NotImplementedError

    def enter_code(self, state: dict[str, Any], code: str) -> None:
        """提交验证码完成登录。"""

        raise ServiceError("这个服务不需要验证码")

    def overview(self) -> dict[str, Any]:
        """读取概况：summary 为一行文字，issues 为需要留意的事项，counts 为各项数量。"""

        raise NotImplementedError

    def send(self, rule: Rule, segments: list[str], query: dict[str, str], body: Any) -> Any:
        """执行一次 App 发来的请求。"""

        raise NotImplementedError

    def guard(self, rule: Rule, segments: list[str], body: Any, hosts: set[str]) -> str:
        """修改前检查是否允许，返回操作对象的名称；[hosts] 为 App 连接服务器用的域名。"""

        return ""

    def leave(self) -> None:
        """用户移除服务后清理在那边留下的内容。"""

    # ---------- 公共部分 ----------

    def rule(self, method: str, segments: list[str]) -> Rule:
        """查找允许的接口；没有列出的一律拒绝。"""

        found = next((rule for rule in self.RULES if rule.matches(method, segments)), None)
        if not found or any(part in {"", ".", ".."} for part in segments):
            raise LookupError("App 不支持这个操作")
        return found

    def http(self, method: str, path: str, timeout: float = TIMEOUT_SECONDS, limit: int = MAX_RESPONSE_BYTES, **options: Any) -> httpx.Response:
        """发送请求，把连接问题转成能看懂的说明；状态码由调用方判断。"""

        try:
            # 不跟随跳转，避免把登录信息带到其他网站；地址可能在内网，不走代理。
            with (
                self.client_factory(timeout=httpx.Timeout(timeout, connect=TIMEOUT_SECONDS), follow_redirects=False, trust_env=False) as client,
                client.stream(method, f"{self.base_url}{path}", **options) as stream,
            ):
                content = bytearray()
                for chunk in stream.iter_bytes():
                    content += chunk
                    if len(content) > limit:
                        raise ServiceError(f"{self.label} 返回的内容太大")
                headers = httpx.Headers([(key, value) for key, value in stream.headers.multi_items()
                                         if key.lower() not in {"content-encoding", "content-length", "transfer-encoding"}])
                response = httpx.Response(stream.status_code, headers=headers, content=bytes(content), request=stream.request)
        except httpx.TimeoutException as exc:
            raise ServiceError(f"{self.label} 响应超时") from exc
        except httpx.ConnectError as exc:
            reason = "证书无效，请检查地址或证书" if "CERTIFICATE" in str(exc).upper() else "请检查地址"
            raise ServiceError(f"连不上 {self.label}，{reason}") from exc
        except (httpx.HTTPError, httpx.InvalidURL) as exc:
            raise ServiceError(f"连不上 {self.label}，请检查地址") from exc
        if response.is_redirect:
            raise ServiceError("这个地址会跳转到别处，请填写跳转后的地址")
        if response.status_code in {502, 503, 504}:
            raise ServiceError(f"{self.label} 暂时不可用（{response.status_code}）")
        return response

    def parse(self, response: httpx.Response) -> Any:
        """读取 JSON 内容。"""

        try:
            return response.json()
        except ValueError as exc:
            raise ServiceError(f"这个地址返回的不是 {self.label} 的内容") from exc

    @staticmethod
    def join(segments: list[str]) -> str:
        """拼成路径，每一段都单独编码。"""

        return "/".join(quote(part, safe="") for part in segments)

    def remember(self, secret: dict[str, Any]) -> None:
        """更新登录信息并保存。"""

        self.secret = secret
        self.save(secret)


class Jobs:
    """执行可能很慢的操作：很快完成时直接返回结果，否则先返回编号，由 App 稍后来取。

    反向代理通常一两分钟就会断开连接，不能让手机一直等着。
    """

    WAIT_SECONDS = 20
    KEEP_SECONDS = 1800

    def __init__(self, clock: Callable[[], float] = time.monotonic) -> None:
        """初始化任务记录。"""

        self.clock = clock
        self.items: dict[str, dict[str, Any]] = {}
        self.lock = threading.Lock()

    def run(self, action: Callable[[], Any]) -> dict[str, Any]:
        """执行操作，返回 {"data"} 或 {"job"}。"""

        job: dict[str, Any] = {"done": threading.Event(), "at": self.clock(), "data": None, "error": None}

        def work() -> None:
            try:
                job["data"] = action()
            except Exception as exc:
                if not isinstance(exc, (ServiceError, ValueError, LookupError)):
                    logger.exception("后台操作出错：%s", exc)
                job["error"] = exc
            job["at"] = self.clock()
            job["done"].set()

        threading.Thread(target=work, name="service-job", daemon=True).start()
        if job["done"].wait(self.WAIT_SECONDS):
            return self._result(job)
        job_id = secrets.token_urlsafe(16)
        with self.lock:
            for old in [key for key, item in self.items.items() if item["done"].is_set() and self.clock() - item["at"] > self.KEEP_SECONDS]:
                del self.items[old]
            self.items[job_id] = job
        return {"job": job_id}

    def result(self, job_id: str) -> dict[str, Any]:
        """读取结果；还没完成时仍返回编号。"""

        job = self.items.get(job_id)
        if not job:
            raise LookupError("没有找到这个操作的结果，请刷新后查看")
        # 稍等一下再回复，减少来回查询。
        return self._result(job) if job["done"].wait(min(self.WAIT_SECONDS, 10)) else {"job": job_id}

    @staticmethod
    def _result(job: dict[str, Any]) -> dict[str, Any]:
        if job["error"] is not None:
            raise job["error"]
        return {"data": job["data"]}
