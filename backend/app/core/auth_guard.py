import hmac
import threading
import time
from collections.abc import Callable


DEFAULT_ADMIN_PASSWORD = "admin@123456"


def require_secure_admin_password(password: str) -> None:
    """拒绝空密码和公开的默认密码。"""

    if not password.strip() or password == DEFAULT_ADMIN_PASSWORD:
        raise RuntimeError("ADMIN_PASSWORD 未设置或仍为公开的默认值，请在 .env 或环境变量中改为自己的强密码后重启")


def password_matches(candidate: str | None, expected: str) -> bool:
    """以固定时间比较密码，避免通过响应耗时推断内容。"""

    if not candidate:
        return False
    return hmac.compare_digest(candidate.encode("utf-8"), expected.encode("utf-8"))


class LoginRateLimiter:
    """按来源限制密码错误次数，并用全局上限防止伪造来源绕过。"""

    WINDOW_SECONDS = 300
    MAX_CLIENT_FAILURES = 10
    MAX_GLOBAL_FAILURES = 100

    def __init__(self, clock: Callable[[], float] = time.monotonic) -> None:
        """初始化进程内失败记录。"""

        self.clock = clock
        self.failures: list[tuple[float, str]] = []
        self.trusted_clients: set[str] = set()
        self.lock = threading.Lock()

    def _prune(self) -> None:
        """清理窗口外的失败记录。"""

        cutoff = self.clock() - self.WINDOW_SECONDS
        self.failures = [item for item in self.failures if item[0] > cutoff]

    def is_blocked(self, client: str) -> bool:
        """判断来源是否应暂时拒绝；曾登录成功的来源不受全局上限影响。"""

        with self.lock:
            self._prune()
            client_failures = sum(1 for _, key in self.failures if key == client)
            if client_failures >= self.MAX_CLIENT_FAILURES:
                return True
            return client not in self.trusted_clients and len(self.failures) >= self.MAX_GLOBAL_FAILURES

    def record_failure(self, client: str) -> None:
        """记录一次密码错误。"""

        with self.lock:
            self.failures.append((self.clock(), client))

    def record_success(self, client: str) -> None:
        """记录成功来源，使其不会被他人的错误尝试锁在门外。"""

        with self.lock:
            self.trusted_clients.add(client)
