import hashlib
from typing import Any

from sqlalchemy import text
from sqlalchemy.engine import Engine

from app.db.settings_repository import create_settings_engine


def subscription_id(endpoint: str) -> str:
    """由推送地址得到固定的设备 ID；前端用相同算法判断本机是否已登记。"""

    return hashlib.sha256(endpoint.encode()).hexdigest()[:32]


class PushRepository:
    """保存开启了系统推送的设备。"""

    def __init__(self, engine: Engine | None = None) -> None:
        """初始化仓储并确保表结构存在。"""

        self.engine = engine or create_settings_engine()
        with self.engine.begin() as connection:
            connection.execute(text("""
                CREATE TABLE IF NOT EXISTS push_subscriptions (
                  id TEXT PRIMARY KEY,
                  endpoint TEXT NOT NULL UNIQUE,
                  p256dh TEXT NOT NULL,
                  auth TEXT NOT NULL,
                  label TEXT NOT NULL,
                  last_sent_at TEXT,
                  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
            """))

    def save(self, endpoint: str, p256dh: str, auth: str, label: str) -> str:
        """登记设备；同一推送地址重复登记时更新密钥和名称。"""

        device_id = subscription_id(endpoint)
        with self.engine.begin() as connection:
            connection.execute(text("""
                INSERT INTO push_subscriptions (id, endpoint, p256dh, auth, label)
                VALUES (:id, :endpoint, :p256dh, :auth, :label)
                ON CONFLICT(id) DO UPDATE SET
                  p256dh = excluded.p256dh, auth = excluded.auth, label = excluded.label
            """), {"id": device_id, "endpoint": endpoint, "p256dh": p256dh, "auth": auth, "label": label})
        return device_id

    def list(self) -> list[dict[str, Any]]:
        """列出全部设备，最近登记的在前。"""

        with self.engine.connect() as connection:
            rows = connection.execute(text(
                "SELECT * FROM push_subscriptions ORDER BY created_at DESC, id"
            )).mappings().all()
        return [dict(row) for row in rows]

    def get(self, device_id: str) -> dict[str, Any] | None:
        """按设备 ID 读取登记信息。"""

        with self.engine.connect() as connection:
            row = connection.execute(
                text("SELECT * FROM push_subscriptions WHERE id = :id"), {"id": device_id}
            ).mappings().first()
        return dict(row) if row else None

    def mark_sent(self, device_id: str) -> None:
        """记录最近一次推送成功的时间。"""

        with self.engine.begin() as connection:
            connection.execute(text(
                "UPDATE push_subscriptions SET last_sent_at = CURRENT_TIMESTAMP WHERE id = :id"
            ), {"id": device_id})

    def delete(self, device_id: str) -> None:
        """移除设备。"""

        with self.engine.begin() as connection:
            connection.execute(text("DELETE FROM push_subscriptions WHERE id = :id"), {"id": device_id})


push_repository = PushRepository()
