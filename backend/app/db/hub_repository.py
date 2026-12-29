import hashlib
import json
import secrets
import uuid
from typing import Any

from sqlalchemy import text
from sqlalchemy.engine import Engine

from app.core.credentials import decrypt_fields, encrypt_credential
from app.db.settings_repository import create_settings_engine


NOTICE_KEEP_DAYS = 30
ACTION_KEEP_DAYS = 90
SOURCE_FIELDS = {"name", "level", "forward_telegram", "night_mute", "chat_id", "menu", "enabled"}
# 后来增加的列，旧数据库启动时补上。
ADDED_COLUMNS = {
    # seen 只用于 Mailpit：早于这个时间的邮件不再提醒。
    "hub_services": {"enabled": "INTEGER NOT NULL DEFAULT 1", "seen": "TEXT NOT NULL DEFAULT ''"},
    "notice_sources": {
        "chat_id": "TEXT NOT NULL DEFAULT ''", "menu": "INTEGER NOT NULL DEFAULT 0", "enabled": "INTEGER NOT NULL DEFAULT 1",
    },
    # mail 不为空的是 Mailpit 的新邮件，只用来提醒，不显示在通知列表里。
    "notices": {"page": "TEXT", "mail": "TEXT"},
}


def new_token() -> str:
    """生成与 Telegram Bot 相同格式的 Token，现有脚本和软件无需改动格式校验。"""

    return f"{secrets.randbelow(9 * 10**9) + 10**9}:{secrets.token_urlsafe(27)[:35]}"


def token_digest(token: str) -> str:
    """用于按 Token 查找来源的摘要；Token 本身是足够长的随机值。"""

    return hashlib.sha256(token.encode()).hexdigest()


def service_source_id(service_id: str) -> str:
    """已接入服务对应的通知来源 ID。"""

    return f"svc-{service_id}"


class HubRepository:
    """保存接入的服务、通知来源和收到的通知。"""

    def __init__(self, engine: Engine | None = None) -> None:
        """初始化仓储并确保表结构存在。"""

        self.engine = engine or create_settings_engine()
        with self.engine.begin() as connection:
            connection.execute(text("""
                CREATE TABLE IF NOT EXISTS hub_services (
                  id TEXT PRIMARY KEY,
                  kind TEXT NOT NULL,
                  name TEXT NOT NULL,
                  base_url TEXT NOT NULL,
                  secret TEXT NOT NULL DEFAULT '',
                  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
            """))
            connection.execute(text("""
                CREATE TABLE IF NOT EXISTS notice_sources (
                  id TEXT PRIMARY KEY,
                  kind TEXT NOT NULL,
                  name TEXT NOT NULL,
                  level TEXT NOT NULL DEFAULT 'ring',
                  forward_telegram INTEGER NOT NULL DEFAULT 0,
                  night_mute INTEGER NOT NULL DEFAULT 0,
                  token TEXT NOT NULL DEFAULT '',
                  token_digest TEXT UNIQUE,
                  last_at TEXT,
                  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
            """))
            connection.execute(text("""
                CREATE TABLE IF NOT EXISTS notices (
                  id INTEGER PRIMARY KEY AUTOINCREMENT,
                  source_id TEXT NOT NULL,
                  source_name TEXT NOT NULL,
                  title TEXT NOT NULL,
                  body TEXT NOT NULL DEFAULT '',
                  alert INTEGER NOT NULL DEFAULT 0,
                  silent INTEGER NOT NULL DEFAULT 0,
                  read_at TEXT,
                  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
            """))
            connection.execute(text("""
                CREATE TABLE IF NOT EXISTS hub_actions (
                  id INTEGER PRIMARY KEY AUTOINCREMENT,
                  service_id TEXT NOT NULL,
                  action TEXT NOT NULL,
                  target TEXT NOT NULL DEFAULT '',
                  error TEXT NOT NULL DEFAULT '',
                  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
                )
            """))
            connection.execute(text("""
                CREATE TABLE IF NOT EXISTS hub_alerts (
                  service_id TEXT NOT NULL,
                  key TEXT NOT NULL,
                  created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
                  PRIMARY KEY (service_id, key)
                )
            """))
            for table, columns in ADDED_COLUMNS.items():
                known = {row["name"] for row in connection.execute(text(f"PRAGMA table_info({table})")).mappings()}
                for name, kind in columns.items():
                    if name not in known:
                        connection.execute(text(f"ALTER TABLE {table} ADD COLUMN {name} {kind}"))
            connection.execute(text("CREATE INDEX IF NOT EXISTS idx_notices_created ON notices (created_at)"))

    # ---------- 服务 ----------

    def services(self) -> list[dict[str, Any]]:
        """列出接入的服务，先添加的在前。"""

        return [decrypt_fields(row, "secret") for row in self._all("SELECT * FROM hub_services ORDER BY created_at, rowid")]

    def service(self, service_id: str) -> dict[str, Any] | None:
        """按 ID 读取服务。"""

        rows = self._all("SELECT * FROM hub_services WHERE id = :id", id=service_id)
        return decrypt_fields(rows[0], "secret") if rows else None

    def add_service(self, kind: str, name: str, base_url: str, secret: str) -> str:
        """保存新服务，并为它建立通知来源。"""

        service_id = uuid.uuid4().hex[:12]
        with self.engine.begin() as connection:
            connection.execute(text("""
                INSERT INTO hub_services (id, kind, name, base_url, secret)
                VALUES (:id, :kind, :name, :base_url, :secret)
            """), {"id": service_id, "kind": kind, "name": name, "base_url": base_url, "secret": encrypt_credential(secret) or ""})
            connection.execute(text("INSERT INTO notice_sources (id, kind, name) VALUES (:id, :kind, :name)"),
                               {"id": service_source_id(service_id), "kind": kind, "name": name})
        return service_id

    def update_service(self, service_id: str, name: str, base_url: str, secret: str) -> None:
        """修改服务；对应的通知来源同步改名。"""

        with self.engine.begin() as connection:
            connection.execute(text(
                "UPDATE hub_services SET name = :name, secret = :secret, "
                "seen = CASE WHEN base_url = :base_url THEN seen ELSE '' END, base_url = :base_url WHERE id = :id"
            ), {"id": service_id, "name": name, "base_url": base_url, "secret": encrypt_credential(secret) or ""})
            connection.execute(text("UPDATE notice_sources SET name = :name WHERE id = :id"),
                               {"id": service_source_id(service_id), "name": name})

    def update_secret(self, service_id: str, secret: str) -> None:
        """只更新登录信息。"""

        with self.engine.begin() as connection:
            connection.execute(text("UPDATE hub_services SET secret = :secret WHERE id = :id"),
                               {"id": service_id, "secret": encrypt_credential(secret) or ""})

    def enable_service(self, service_id: str, enabled: bool) -> None:
        """启用或停用服务，登录信息保留。"""

        with self.engine.begin() as connection:
            connection.execute(text("UPDATE hub_services SET enabled = :enabled, seen = '' WHERE id = :id"), {"id": service_id, "enabled": int(enabled)})

    def set_seen(self, service_id: str, base_url: str, seen: str) -> None:
        """记下邮件提醒到了哪里；期间换了地址时不更新。"""

        with self.engine.begin() as connection:
            connection.execute(text("UPDATE hub_services SET seen = :seen WHERE id = :id AND base_url = :base_url"),
                               {"id": service_id, "base_url": base_url, "seen": seen})

    def delete_service(self, service_id: str) -> None:
        """删除服务及其通知来源，已收到的通知和操作记录保留。"""

        with self.engine.begin() as connection:
            connection.execute(text("DELETE FROM hub_alerts WHERE service_id = :id"), {"id": service_id})
            connection.execute(text("DELETE FROM hub_services WHERE id = :id"), {"id": service_id})
            connection.execute(text("DELETE FROM notice_sources WHERE id = :id"), {"id": service_source_id(service_id)})

    def add_action(self, service_id: str, action: str, target: str, error: str = "") -> None:
        """记录一次修改操作；不记录提交的内容。"""

        with self.engine.begin() as connection:
            connection.execute(text("INSERT INTO hub_actions (service_id, action, target, error) VALUES (:id, :action, :target, :error)"),
                               {"id": service_id, "action": action, "target": target[:200], "error": error[:300]})

    def actions(self, service_id: str, limit: int = 100) -> list[dict[str, Any]]:
        """读取操作记录，新的在前。"""

        return self._all("SELECT * FROM hub_actions WHERE service_id = :id ORDER BY id DESC LIMIT :limit", id=service_id, limit=limit)

    def add_alert(self, service_id: str, key: str) -> bool:
        """记下已提醒的事项，之前没有提醒过时返回 True。"""

        with self.engine.begin() as connection:
            return bool(connection.execute(text("INSERT OR IGNORE INTO hub_alerts (service_id, key) VALUES (:id, :key)"),
                                           {"id": service_id, "key": key}).rowcount)

    def sync_alerts(self, service_id: str, keys: list[str]) -> set[str]:
        """更新已提醒的事项，返回这次新出现的；已消失的删除，下次出现时重新提醒。"""

        keys = list(dict.fromkeys(keys))
        known = {row["key"] for row in self._all("SELECT key FROM hub_alerts WHERE service_id = :id", id=service_id)}
        fresh = set(keys) - known
        with self.engine.begin() as connection:
            for key in known - set(keys):
                connection.execute(text("DELETE FROM hub_alerts WHERE service_id = :id AND key = :key"), {"id": service_id, "key": key})
            for key in fresh:
                connection.execute(text("INSERT INTO hub_alerts (service_id, key) VALUES (:id, :key)"), {"id": service_id, "key": key})
        return fresh

    # ---------- 通知来源 ----------

    def sources(self) -> list[dict[str, Any]]:
        """列出通知来源，先添加的在前。"""

        return [decrypt_fields(row, "token") for row in self._all("SELECT * FROM notice_sources ORDER BY created_at, rowid")]

    def source(self, source_id: str) -> dict[str, Any] | None:
        """按 ID 读取来源。"""

        rows = self._all("SELECT * FROM notice_sources WHERE id = :id", id=source_id)
        return decrypt_fields(rows[0], "token") if rows else None

    def source_by_token(self, token: str) -> dict[str, Any] | None:
        """按 Token 查找来源。"""

        rows = self._all("SELECT * FROM notice_sources WHERE token_digest = :digest", digest=token_digest(token))
        return decrypt_fields(rows[0], "token") if rows else None

    def add_source(self, name: str) -> str:
        """新建一个由脚本或其他软件使用的来源。"""

        source_id = uuid.uuid4().hex[:12]
        with self.engine.begin() as connection:
            connection.execute(text("INSERT INTO notice_sources (id, kind, name) VALUES (:id, 'script', :name)"),
                               {"id": source_id, "name": name})
        self.renew_token(source_id)
        return source_id

    def ensure_source(self, source_id: str, kind: str, name: str) -> dict[str, Any]:
        """取得内置来源，首次使用时建立。"""

        with self.engine.begin() as connection:
            connection.execute(text("INSERT OR IGNORE INTO notice_sources (id, kind, name) VALUES (:id, :kind, :name)"),
                               {"id": source_id, "kind": kind, "name": name})
        return self.source(source_id) or {}

    def update_source(self, source_id: str, values: dict[str, Any]) -> None:
        """修改来源的名称和提醒方式。"""

        changes = {key: value for key, value in values.items() if key in SOURCE_FIELDS}
        if not changes:
            return
        assignments = ", ".join(f"{key} = :{key}" for key in changes)
        with self.engine.begin() as connection:
            connection.execute(text(f"UPDATE notice_sources SET {assignments} WHERE id = :id"), {**changes, "id": source_id})

    def renew_token(self, source_id: str) -> str:
        """换一个新 Token，旧的立即失效。"""

        token = new_token()
        with self.engine.begin() as connection:
            connection.execute(text("UPDATE notice_sources SET token = :token, token_digest = :digest WHERE id = :id"),
                               {"id": source_id, "token": encrypt_credential(token), "digest": token_digest(token)})
        return token

    def delete_source(self, source_id: str) -> None:
        """删除来源，已收到的通知保留。"""

        with self.engine.begin() as connection:
            connection.execute(text("DELETE FROM notice_sources WHERE id = :id"), {"id": source_id})

    # ---------- 通知 ----------

    def add_notice(
        self, source: dict[str, Any], title: str, body: str, alert: bool, silent: bool, page: dict[str, Any] | None = None,
        mail: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        """保存一条通知并返回完整记录；[page] 为带表格或按钮的原始排版，[mail] 说明提醒的是哪封邮件。"""

        with self.engine.begin() as connection:
            notice_id = connection.execute(text("""
                INSERT INTO notices (source_id, source_name, title, body, alert, silent, page, mail)
                VALUES (:source_id, :source_name, :title, :body, :alert, :silent, :page, :mail)
            """), {"source_id": source["id"], "source_name": source["name"], "title": title, "body": body,
                   "alert": int(alert), "silent": int(silent),
                   "page": json.dumps(page, ensure_ascii=False) if page else None,
                   "mail": json.dumps(mail, ensure_ascii=False) if mail else None}).lastrowid
            # 新邮件不进通知列表，也就不算这个来源发过通知。
            if not mail:
                connection.execute(text("UPDATE notice_sources SET last_at = CURRENT_TIMESTAMP WHERE id = :id"), {"id": source["id"]})
        return self._all("SELECT * FROM notices WHERE id = :id", id=notice_id)[0]

    def notices(
        self,
        limit: int,
        offset: int = 0,
        after: int | None = None,
        unread: bool = False,
        alert: bool = False,
        source_id: str | None = None,
        keyword: str = "",
        mails: bool = False,
    ) -> tuple[list[dict[str, Any]], int]:
        """查询通知，新的在前；返回当前页和总数。[mails] 为真时包括 Mailpit 的新邮件。"""

        conditions, values = ["1 = 1" if mails else "n.mail IS NULL"], {}
        if after is not None:
            conditions.append("n.id > :after")
            values["after"] = after
        if unread:
            conditions.append("n.read_at IS NULL")
        if alert:
            conditions.append("n.alert = 1")
        if source_id:
            conditions.append("n.source_id = :source_id")
            values["source_id"] = source_id
        if keyword.strip():
            escaped = keyword.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            conditions.append(
                "(n.title LIKE :keyword ESCAPE '\\' OR n.body LIKE :keyword ESCAPE '\\' OR n.source_name LIKE :keyword ESCAPE '\\')"
            )
            values["keyword"] = f"%{escaped}%"
        where = " AND ".join(conditions)
        total = self._all(f"SELECT COUNT(*) AS total FROM notices n WHERE {where}", **values)[0]["total"]
        rows = self._all(f"""
            SELECT n.*, s.kind AS source_kind, s.level AS source_level, s.night_mute AS night_mute
            FROM notices n LEFT JOIN notice_sources s ON s.id = n.source_id
            WHERE {where} ORDER BY n.id DESC LIMIT :limit OFFSET :offset
        """, **values, limit=limit, offset=offset)
        return rows, total

    def notice(self, notice_id: int, source_id: str) -> dict[str, Any] | None:
        """按编号读取某个来源的通知。"""

        rows = self._all("SELECT * FROM notices WHERE id = :id AND source_id = :source_id", id=notice_id, source_id=source_id)
        return rows[0] if rows else None

    def set_buttons(self, notice_id: int, buttons: list[list[dict[str, Any]]]) -> None:
        """脚本改写通知后只更新按钮，原来的内容保留下来备查。"""

        rows = self._all("SELECT page FROM notices WHERE id = :id", id=notice_id)
        if not rows:
            return
        page = {**json.loads(rows[0]["page"] or '{"title": "", "blocks": []}'), "buttons": buttons}
        with self.engine.begin() as connection:
            connection.execute(text("UPDATE notices SET page = :page WHERE id = :id"),
                               {"id": notice_id, "page": json.dumps(page, ensure_ascii=False)})

    def unread_count(self) -> int:
        """未读通知数。"""

        return self._all("SELECT COUNT(*) AS total FROM notices WHERE read_at IS NULL AND mail IS NULL")[0]["total"]

    def mark_read(self, notice_id: int | None = None, source_id: str | None = None) -> int:
        """标记已读；不指定时标记全部，返回标记条数。"""

        conditions, values = ["read_at IS NULL"], {}
        if notice_id is not None:
            conditions.append("id = :id")
            values["id"] = notice_id
        else:
            conditions.append("mail IS NULL")
        if source_id:
            conditions.append("source_id = :source_id")
            values["source_id"] = source_id
        with self.engine.begin() as connection:
            return connection.execute(text(
                f"UPDATE notices SET read_at = CURRENT_TIMESTAMP WHERE {' AND '.join(conditions)}"
            ), values).rowcount

    def has_mail_notice(self, source_id: str, mail_id: str) -> bool:
        """这封邮件是不是已经提醒过。"""

        return bool(self._all("SELECT 1 FROM notices WHERE source_id = :id AND json_extract(mail, '$.id') = :mail_id LIMIT 1", id=source_id, mail_id=mail_id))

    def mark_mails_read(self, source_id: str, mail_ids: list[str] | None = None) -> list[int]:
        """把邮件的提醒标为已读；不指定时是这个来源的全部，返回通知编号。"""

        rows = self._all("SELECT id, mail FROM notices WHERE source_id = :id AND mail IS NOT NULL AND read_at IS NULL", id=source_id)
        found = [row["id"] for row in rows if mail_ids is None or json.loads(row["mail"]).get("id") in mail_ids]
        return [notice_id for notice_id in found if self.mark_read(notice_id)]

    def delete_notice(self, notice_id: int) -> None:
        """删除一条通知。"""

        with self.engine.begin() as connection:
            connection.execute(text("DELETE FROM notices WHERE id = :id"), {"id": notice_id})

    def delete_expired(self) -> int:
        """清理超过保留时间的通知和操作记录，返回清理的通知数。"""

        with self.engine.begin() as connection:
            connection.execute(text(f"DELETE FROM hub_actions WHERE created_at < datetime('now', '-{ACTION_KEEP_DAYS} days')"))
            return connection.execute(text(
                f"DELETE FROM notices WHERE created_at < datetime('now', '-{NOTICE_KEEP_DAYS} days')"
            )).rowcount

    def _all(self, statement: str, **values: Any) -> list[dict[str, Any]]:
        with self.engine.connect() as connection:
            return [dict(row) for row in connection.execute(text(statement), values).mappings().all()]


hub_repository = HubRepository()
