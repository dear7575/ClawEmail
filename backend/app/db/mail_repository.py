import json
from typing import Any

from sqlalchemy import bindparam, text
from sqlalchemy.engine import Connection, Engine

from app.db.claw_repository import LEGACY_CONNECTION_ID
from app.db.mail_time import utc_sort_time
from app.db.settings_repository import create_settings_engine


def ensure_mail_tables(engine: Engine) -> None:
    """创建邮箱、邮件和附件表及索引。"""

    with engine.begin() as connection:
        connection.execute(text("""
            CREATE TABLE IF NOT EXISTS mailboxes (
              id TEXT PRIMARY KEY,
              connection_id TEXT,
              provider_mailbox_id TEXT,
              email TEXT NOT NULL UNIQUE,
              prefix TEXT NOT NULL,
              display_name TEXT,
              account_id TEXT,
              status TEXT NOT NULL DEFAULT 'active',
              openclaw_status TEXT,
              install_command TEXT,
              auth_url TEXT,
              comm_level INTEGER,
              ext_receive_type INTEGER,
              ext_send_type INTEGER,
              created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
              updated_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
            )
        """))
        connection.execute(text("CREATE INDEX IF NOT EXISTS idx_mailboxes_email ON mailboxes(email)"))
        connection.execute(text("CREATE INDEX IF NOT EXISTS idx_mailboxes_status ON mailboxes(status)"))
        connection.execute(text("CREATE INDEX IF NOT EXISTS idx_mailboxes_connection_id ON mailboxes(connection_id)"))
        connection.execute(text("CREATE INDEX IF NOT EXISTS idx_mailboxes_connection_email ON mailboxes(connection_id, email)"))
        connection.execute(text("""
            CREATE TABLE IF NOT EXISTS mails (
              id INTEGER PRIMARY KEY AUTOINCREMENT,
              connection_id TEXT,
              provider_mail_id TEXT NOT NULL,
              mailbox_email TEXT NOT NULL,
              source TEXT,
              address TEXT,
              subject TEXT,
              text TEXT,
              html TEXT,
              raw_json TEXT NOT NULL,
              header_raw TEXT,
              has_attachments INTEGER NOT NULL DEFAULT 0,
              read_at TEXT,
              received_at TEXT,
              sort_at TEXT,
              created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
              UNIQUE(mailbox_email, provider_mail_id)
            )
        """))
        connection.execute(text("CREATE INDEX IF NOT EXISTS idx_mails_mailbox_email ON mails(mailbox_email)"))
        connection.execute(text("CREATE INDEX IF NOT EXISTS idx_mails_created_at ON mails(created_at)"))
        connection.execute(text("CREATE INDEX IF NOT EXISTS idx_mails_connection_id ON mails(connection_id)"))
        connection.execute(text("CREATE INDEX IF NOT EXISTS idx_mails_connection_mailbox ON mails(connection_id, mailbox_email)"))
        ensure_mail_sort_time(connection)
        for index_name in (
            "idx_mails_mailbox_created_id",
            "idx_mails_connection_created_id",
            "idx_mails_connection_mailbox_created_id",
        ):
            # 旧索引服务于按入库时间排序，已由 sort_at 索引取代。
            connection.execute(text(f"DROP INDEX IF EXISTS {index_name}"))
        connection.execute(text("CREATE INDEX IF NOT EXISTS idx_mails_sort_id ON mails(sort_at DESC, id DESC)"))
        connection.execute(text(
            "CREATE INDEX IF NOT EXISTS idx_mails_mailbox_sort_id ON mails(mailbox_email, sort_at DESC, id DESC)"
        ))
        connection.execute(text(
            "CREATE INDEX IF NOT EXISTS idx_mails_connection_sort_id ON mails(connection_id, sort_at DESC, id DESC)"
        ))
        connection.execute(text(
            "CREATE INDEX IF NOT EXISTS idx_mails_connection_mailbox_sort_id "
            "ON mails(connection_id, mailbox_email, sort_at DESC, id DESC)"
        ))
        connection.execute(text("""
            CREATE TABLE IF NOT EXISTS attachments (
              id INTEGER PRIMARY KEY AUTOINCREMENT,
              mail_id INTEGER NOT NULL,
              provider_part_id TEXT NOT NULL,
              filename TEXT,
              content_type TEXT,
              size INTEGER,
              created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
              FOREIGN KEY(mail_id) REFERENCES mails(id) ON DELETE CASCADE
            )
        """))
        connection.execute(text("CREATE INDEX IF NOT EXISTS idx_attachments_mail_id ON attachments(mail_id)"))
        connection.execute(text("""
            CREATE TABLE IF NOT EXISTS telegram_notification_jobs (
              mail_id INTEGER PRIMARY KEY,
              attempts INTEGER NOT NULL DEFAULT 0,
              next_attempt_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
              last_error TEXT,
              created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
            )
        """))
        connection.execute(text(
            "CREATE INDEX IF NOT EXISTS idx_telegram_notification_jobs_due "
            "ON telegram_notification_jobs(next_attempt_at)"
        ))


def ensure_mail_sort_time(connection: Connection) -> None:
    """补齐统一的 UTC 排序时间列，并回填旧版本写入的邮件。"""

    columns = {row["name"] for row in connection.execute(text("PRAGMA table_info(mails)")).mappings()}
    if "sort_at" not in columns:
        connection.execute(text("ALTER TABLE mails ADD COLUMN sort_at TEXT"))
    rows = connection.execute(text(
        "SELECT id, received_at, created_at FROM mails WHERE sort_at IS NULL"
    )).mappings().all()
    if rows:
        connection.execute(text("UPDATE mails SET sort_at = :sort_at WHERE id = :id"), [
            {"id": row["id"], "sort_at": utc_sort_time(row["received_at"]) or row["created_at"]}
            for row in rows
        ])


# 不带 skip_connection 时不排除任何邮件。
SKIP_FILTER_SQL = "(:skip_connection IS NULL OR connection_id IS NULL OR connection_id != :skip_connection)"
KEYWORD_FILTER_SQL = """(
    mailbox_email LIKE :keyword
    OR source LIKE :keyword
    OR address LIKE :keyword
    OR subject LIKE :keyword
    OR text LIKE :keyword
)"""


class MailRepository:
    """旧版 mailboxes/mails/attachments 表的迁移兼容仓储。"""

    def __init__(self, engine: Engine | None = None) -> None:
        """初始化邮件仓储并确保表结构存在。"""

        self.engine = engine or create_settings_engine()
        ensure_mail_tables(self.engine)

    def upsert_mailbox(self, input_value: dict[str, Any]) -> dict[str, Any]:
        """新增或更新本地邮箱记录。"""

        connection_id = input_value.get("connection_id") or LEGACY_CONNECTION_ID
        provider_mailbox_id = input_value.get("provider_mailbox_id") or input_value["id"]
        local_id = f"{connection_id}:{provider_mailbox_id}" if input_value.get("connection_id") else input_value["id"]
        payload = {
            "id": local_id,
            "connection_id": connection_id,
            "provider_mailbox_id": provider_mailbox_id,
            "email": input_value["email"],
            "prefix": input_value["prefix"],
            "display_name": input_value.get("display_name"),
            "account_id": input_value.get("account_id"),
            "status": input_value.get("status") or "active",
            "openclaw_status": input_value.get("openclaw_status"),
            "install_command": input_value.get("install_command"),
            "auth_url": input_value.get("auth_url"),
            "comm_level": input_value.get("comm_level"),
            "ext_receive_type": input_value.get("ext_receive_type"),
            "ext_send_type": input_value.get("ext_send_type"),
        }
        with self.engine.begin() as connection:
            connection.execute(text("""
                INSERT INTO mailboxes
                  (
                    id, connection_id, provider_mailbox_id, email, prefix, display_name, account_id, status,
                    openclaw_status, install_command, auth_url, comm_level, ext_receive_type, ext_send_type
                  )
                VALUES
                  (
                    :id, :connection_id, :provider_mailbox_id, :email, :prefix, :display_name, :account_id, :status,
                    :openclaw_status, :install_command, :auth_url, :comm_level, :ext_receive_type, :ext_send_type
                  )
                ON CONFLICT(id) DO UPDATE SET
                  connection_id = excluded.connection_id,
                  provider_mailbox_id = excluded.provider_mailbox_id,
                  email = excluded.email,
                  prefix = excluded.prefix,
                  display_name = excluded.display_name,
                  account_id = excluded.account_id,
                  status = excluded.status,
                  openclaw_status = excluded.openclaw_status,
                  install_command = excluded.install_command,
                  auth_url = excluded.auth_url,
                  comm_level = excluded.comm_level,
                  ext_receive_type = excluded.ext_receive_type,
                  ext_send_type = excluded.ext_send_type,
                  updated_at = CURRENT_TIMESTAMP
                ON CONFLICT(email) DO UPDATE SET
                  id = excluded.id,
                  connection_id = excluded.connection_id,
                  provider_mailbox_id = excluded.provider_mailbox_id,
                  prefix = excluded.prefix,
                  display_name = excluded.display_name,
                  account_id = excluded.account_id,
                  status = excluded.status,
                  openclaw_status = excluded.openclaw_status,
                  install_command = excluded.install_command,
                  auth_url = excluded.auth_url,
                  comm_level = excluded.comm_level,
                  ext_receive_type = excluded.ext_receive_type,
                  ext_send_type = excluded.ext_send_type,
                  updated_at = CURRENT_TIMESTAMP
            """), payload)
        return self.get_mailbox(local_id) or {}

    def list_mailboxes(self, connection_id: str | None = None, include_deleted: bool = False) -> list[dict[str, Any]]:
        """列出本地邮箱，可按连接过滤。"""

        where: list[str] = []
        params: dict[str, Any] = {}
        if not include_deleted:
            where.append("status != 'deleted'")
        if connection_id:
            where.append("connection_id = :connection_id")
            params["connection_id"] = connection_id
        where_sql = f"WHERE {' AND '.join(where)}" if where else ""
        with self.engine.connect() as connection:
            return [dict(row) for row in connection.execute(text(f"""
                SELECT * FROM mailboxes
                {where_sql}
                ORDER BY created_at DESC, email ASC
            """), params).mappings().all()]

    def list_active_mailboxes(self, connection_id: str | None = None) -> list[dict[str, Any]]:
        """列出 active 状态邮箱，用于远端收件箱同步。"""

        params: dict[str, Any] = {}
        where = "WHERE status = 'active'"
        if connection_id:
            where += " AND connection_id = :connection_id"
            params["connection_id"] = connection_id
        with self.engine.connect() as connection:
            return [dict(row) for row in connection.execute(text(f"""
                SELECT * FROM mailboxes
                {where}
                ORDER BY email ASC
            """), params).mappings().all()]

    def get_mailbox(self, mailbox_id: str) -> dict[str, Any] | None:
        """按本地邮箱 ID 读取邮箱。"""

        with self.engine.connect() as connection:
            row = connection.execute(text("SELECT * FROM mailboxes WHERE id = :id"), {"id": mailbox_id}).mappings().first()
        return dict(row) if row else None

    def get_mailbox_by_email(self, email: str, connection_id: str | None = None) -> dict[str, Any] | None:
        """按邮箱地址读取未删除邮箱。"""

        params: dict[str, Any] = {"email": email.strip().lower()}
        where = "email = :email AND status != 'deleted'"
        if connection_id:
            where += " AND connection_id = :connection_id"
            params["connection_id"] = connection_id
        with self.engine.connect() as connection:
            row = connection.execute(text(f"SELECT * FROM mailboxes WHERE {where}"), params).mappings().first()
        return dict(row) if row else None

    def mark_mailbox_deleted(self, mailbox_id: str) -> bool:
        """将本地邮箱标记为 deleted。"""

        with self.engine.begin() as connection:
            result = connection.execute(text("""
                UPDATE mailboxes
                SET status = 'deleted', updated_at = CURRENT_TIMESTAMP
                WHERE id = :id
            """), {"id": mailbox_id})
        return result.rowcount > 0

    def update_mailbox_comm_settings(self, mailbox_id: str, input_value: dict[str, Any]) -> dict[str, Any] | None:
        """更新本地邮箱通信设置缓存。"""

        with self.engine.begin() as connection:
            connection.execute(text("""
                UPDATE mailboxes
                SET comm_level = :comm_level,
                    ext_receive_type = :ext_receive_type,
                    ext_send_type = :ext_send_type,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = :id
            """), {
                "id": mailbox_id,
                "comm_level": input_value["comm_level"],
                "ext_receive_type": input_value.get("ext_receive_type"),
                "ext_send_type": input_value.get("ext_send_type"),
            })
        return self.get_mailbox(mailbox_id)

    def save_mail(self, input_value: dict[str, Any]) -> dict[str, Any]:
        """保存或更新本地邮件及其附件。"""

        connection_id = input_value.get("connection_id") or LEGACY_CONNECTION_ID
        with self.engine.begin() as connection:
            existing = connection.execute(text("""
                SELECT id FROM mails
                WHERE mailbox_email = :mailbox_email AND provider_mail_id = :provider_mail_id
            """), {
                "mailbox_email": input_value["mailbox_email"],
                "provider_mail_id": input_value["provider_mail_id"],
            }).first()
            connection.execute(text("""
                INSERT INTO mails
                  (
                    connection_id, provider_mail_id, mailbox_email, source, address, subject, text,
                    html, raw_json, header_raw, has_attachments, received_at, sort_at
                  )
                VALUES
                  (
                    :connection_id, :provider_mail_id, :mailbox_email, :source, :address, :subject, :text,
                    :html, :raw_json, :header_raw, :has_attachments, :received_at,
                    COALESCE(:sort_at, CURRENT_TIMESTAMP)
                  )
                ON CONFLICT(mailbox_email, provider_mail_id) DO UPDATE SET
                  connection_id = excluded.connection_id,
                  source = excluded.source,
                  address = excluded.address,
                  subject = excluded.subject,
                  text = excluded.text,
                  html = excluded.html,
                  raw_json = excluded.raw_json,
                  header_raw = excluded.header_raw,
                  has_attachments = excluded.has_attachments,
                  received_at = excluded.received_at,
                  sort_at = CASE WHEN :sort_at IS NULL THEN mails.sort_at ELSE excluded.sort_at END
            """), {
                "connection_id": connection_id,
                "provider_mail_id": input_value["provider_mail_id"],
                "mailbox_email": input_value["mailbox_email"],
                "source": input_value.get("source"),
                "address": input_value.get("address"),
                "subject": input_value.get("subject"),
                "text": input_value.get("text"),
                "html": input_value.get("html"),
                "raw_json": input_value["raw_json"],
                "header_raw": input_value.get("header_raw"),
                "has_attachments": 1 if input_value.get("has_attachments") else 0,
                "received_at": input_value.get("received_at"),
                "sort_at": utc_sort_time(input_value.get("received_at")),
            })
            row = connection.execute(text("""
                SELECT * FROM mails
                WHERE connection_id = :connection_id
                  AND mailbox_email = :mailbox_email
                  AND provider_mail_id = :provider_mail_id
            """), {
                "connection_id": connection_id,
                "mailbox_email": input_value["mailbox_email"],
                "provider_mail_id": input_value["provider_mail_id"],
            }).mappings().first()
            mail = dict(row) if row else {}
            if not existing:
                connection.execute(text("""
                    INSERT OR IGNORE INTO telegram_notification_jobs (mail_id)
                    VALUES (:mail_id)
                """), {"mail_id": mail["id"]})
            connection.execute(text("DELETE FROM attachments WHERE mail_id = :mail_id"), {"mail_id": mail["id"]})
            for attachment in input_value.get("attachments") or []:
                connection.execute(text("""
                    INSERT INTO attachments (mail_id, provider_part_id, filename, content_type, size)
                    VALUES (:mail_id, :provider_part_id, :filename, :content_type, :size)
                """), {
                    "mail_id": mail["id"],
                    "provider_part_id": attachment["provider_part_id"],
                    "filename": attachment.get("filename"),
                    "content_type": attachment.get("content_type"),
                    "size": attachment.get("size"),
                })
        return self.get_mail(mail["id"]) or {}

    def list_mails(
        self,
        connection_id: str | None = None,
        mailbox_email: str | None = None,
        limit: int = 50,
        offset: int = 0,
        keyword: str | None = None,
        unread_only: bool = False,
        skip_connection: str | None = None,
    ) -> dict[str, Any]:
        """分页查询本地邮件列表；skip_connection 的邮件不列出。"""

        where: list[str] = []
        params: dict[str, Any] = {"limit": limit, "offset": offset}
        if skip_connection:
            where.append(SKIP_FILTER_SQL)
            params["skip_connection"] = skip_connection
        if connection_id:
            where.append("connection_id = :connection_id")
            params["connection_id"] = connection_id
        if mailbox_email:
            where.append("mailbox_email = :mailbox_email")
            params["mailbox_email"] = mailbox_email
        if keyword:
            where.append(KEYWORD_FILTER_SQL)
            params["keyword"] = f"%{keyword}%"
        if unread_only:
            where.append("read_at IS NULL")
        where_sql = f"WHERE {' AND '.join(where)}" if where else ""
        with self.engine.connect() as connection:
            items = [dict(row) for row in connection.execute(text(f"""
                SELECT
                  id, connection_id, provider_mail_id, mailbox_email, source, address, subject,
                  SUBSTR(text, 1, 512) AS text, NULL AS html, has_attachments, read_at, received_at, created_at
                FROM mails
                {where_sql}
                ORDER BY sort_at DESC, id DESC
                LIMIT :limit OFFSET :offset
            """), params).mappings().all()]
            count = connection.execute(text(f"SELECT COUNT(*) AS count FROM mails {where_sql}"), {
                key: value for key, value in params.items() if key not in {"limit", "offset"}
            }).mappings().first()
        total = count["count"] if count else 0
        return {"items": items, "count": total, "total": total, "limit": limit, "offset": offset}

    def count_mails(self, skip_connection: str | None = None) -> dict[str, int]:
        """统计全部本地邮件数量和未读数量。"""

        with self.engine.connect() as connection:
            row = connection.execute(text(
                f"SELECT COUNT(*) AS total, COUNT(*) - COUNT(read_at) AS unread FROM mails WHERE {SKIP_FILTER_SQL}"
            ), {"skip_connection": skip_connection}).mappings().one()
        return {"total": row["total"], "unread": row["unread"]}

    def count_mails_by_day(self, since: str, utc_offset_minutes: int = 0, skip_connection: str | None = None) -> dict[str, int]:
        """按指定时区的日期统计收信数量，只返回有邮件的日期。

        参数:
            since: 起始时间，格式与 sort_at 相同（UTC）。
            utc_offset_minutes: 时区相对 UTC 的分钟数，东八区为 480。
        """

        with self.engine.connect() as connection:
            rows = connection.execute(text(f"""
                SELECT date(sort_at, :shift) AS day, COUNT(*) AS count
                FROM mails
                WHERE sort_at >= :since AND {SKIP_FILTER_SQL}
                GROUP BY day
            """), {"shift": f"{utc_offset_minutes:+d} minutes", "since": since, "skip_connection": skip_connection}).mappings().all()
        return {row["day"]: row["count"] for row in rows}

    def summarize_mailboxes(self, connection_id: str, mailbox_emails: list[str]) -> list[dict[str, Any]]:
        """返回指定邮箱的邮件数、未读数和最近一封邮件的主题。"""

        if not mailbox_emails:
            return []
        # SQLite 保证只有一个 MAX() 时，subject 取自最大值所在的行。
        statement = text("""
            SELECT mailbox_email AS email, COUNT(*) AS total, COUNT(*) - COUNT(read_at) AS unread,
              subject AS latest_subject, MAX(sort_at) AS latest_at
            FROM mails
            WHERE connection_id = :connection_id AND mailbox_email IN :emails
            GROUP BY mailbox_email
        """).bindparams(bindparam("emails", expanding=True))
        with self.engine.connect() as connection:
            rows = connection.execute(statement, {
                "connection_id": connection_id, "emails": mailbox_emails,
            }).mappings().all()
        return [dict(row) for row in rows]

    def list_recent_mail_summaries(self, limit: int = 5, unread_only: bool = False) -> list[dict[str, Any]]:
        """列出最近邮件摘要，可选仅返回未读邮件。"""

        unread_clause = "AND read_at IS NULL" if unread_only else ""
        with self.engine.connect() as connection:
            rows = connection.execute(text(f"""
                SELECT id, mailbox_email, source, subject, has_attachments, received_at, created_at
                FROM mails
                WHERE 1 = 1 {unread_clause}
                ORDER BY sort_at DESC, id DESC
                LIMIT :limit
            """), {"limit": max(1, min(limit, 10))}).mappings().all()
        return [dict(row) for row in rows]

    def list_mail_provider_ids(self, mailbox_email: str, connection_id: str | None = None) -> list[str]:
        """列出指定邮箱已缓存的远端邮件 ID。"""

        params: dict[str, Any] = {"mailbox_email": mailbox_email}
        where = "mailbox_email = :mailbox_email"
        if connection_id:
            where += " AND connection_id = :connection_id"
            params["connection_id"] = connection_id
        with self.engine.connect() as connection:
            rows = connection.execute(text(f"""
                SELECT provider_mail_id FROM mails
                WHERE {where}
            """), params).mappings().all()
        return [str(row["provider_mail_id"]) for row in rows]

    def get_mail_by_provider_id(
        self,
        mailbox_email: str,
        provider_mail_id: str,
        connection_id: str | None = None,
    ) -> dict[str, Any] | None:
        """按邮箱和远端邮件 ID 读取本地邮件。"""

        params: dict[str, Any] = {
            "mailbox_email": mailbox_email,
            "provider_mail_id": provider_mail_id,
        }
        where = "mailbox_email = :mailbox_email AND provider_mail_id = :provider_mail_id"
        if connection_id:
            where += " AND connection_id = :connection_id"
            params["connection_id"] = connection_id
        with self.engine.connect() as connection:
            row = connection.execute(text(f"SELECT * FROM mails WHERE {where}"), params).mappings().first()
        return dict(row) if row else None

    def has_provider_mail(self, connection_id: str, provider_ids: list[str]) -> bool:
        """这些编号的邮件里，有没有已经保存过的。"""

        if not provider_ids:
            return False
        with self.engine.connect() as connection:
            return connection.execute(
                text("SELECT 1 FROM mails WHERE connection_id = :connection_id AND provider_mail_id IN :ids LIMIT 1").bindparams(bindparam("ids", expanding=True)),
                {"connection_id": connection_id, "ids": provider_ids},
            ).first() is not None

    def delete_mails_by_provider_ids(
        self,
        mailbox_email: str,
        provider_mail_ids: list[str],
        connection_id: str | None = None,
    ) -> int:
        """按远端邮件 ID 批量删除本地邮件缓存。"""

        if not provider_mail_ids:
            return 0
        deleted = 0
        with self.engine.begin() as connection:
            for provider_mail_id in provider_mail_ids:
                params: dict[str, Any] = {
                    "mailbox_email": mailbox_email,
                    "provider_mail_id": provider_mail_id,
                }
                where = "mailbox_email = :mailbox_email AND provider_mail_id = :provider_mail_id"
                if connection_id:
                    where += " AND connection_id = :connection_id"
                    params["connection_id"] = connection_id
                connection.execute(text(f"""
                    DELETE FROM telegram_notification_jobs
                    WHERE mail_id IN (SELECT id FROM mails WHERE {where})
                """), params)
                result = connection.execute(text(f"DELETE FROM mails WHERE {where}"), params)
                deleted += result.rowcount
        return deleted

    def list_due_telegram_notifications(self, limit: int = 20) -> list[dict[str, Any]]:
        """读取到期通知任务及对应邮件。"""

        with self.engine.connect() as connection:
            rows = connection.execute(text("""
                SELECT j.attempts, m.*
                FROM telegram_notification_jobs AS j
                JOIN mails AS m ON m.id = j.mail_id
                WHERE j.next_attempt_at <= CURRENT_TIMESTAMP
                ORDER BY j.next_attempt_at ASC, j.mail_id ASC
                LIMIT :limit
            """), {"limit": max(1, min(limit, 100))}).mappings().all()
        return [dict(row) for row in rows]

    def complete_telegram_notification(self, mail_id: int) -> None:
        """移除已成功发送的通知任务。"""

        with self.engine.begin() as connection:
            connection.execute(text(
                "DELETE FROM telegram_notification_jobs WHERE mail_id = :mail_id"
            ), {"mail_id": mail_id})

    def fail_telegram_notification(self, mail_id: int, error: str, retry_after_seconds: int) -> None:
        """记录发送失败并安排下一次尝试。"""

        with self.engine.begin() as connection:
            connection.execute(text("""
                UPDATE telegram_notification_jobs
                SET attempts = attempts + 1,
                    next_attempt_at = datetime('now', :retry_modifier),
                    last_error = :last_error
                WHERE mail_id = :mail_id
            """), {
                "mail_id": mail_id,
                "retry_modifier": f"+{max(1, retry_after_seconds)} seconds",
                "last_error": error[:1000],
            })

    def get_telegram_notification_attempts(self, mail_id: int) -> int | None:
        """读取通知任务已尝试次数；任务不存在时返回 None。"""

        with self.engine.connect() as connection:
            attempts = connection.execute(text(
                "SELECT attempts FROM telegram_notification_jobs WHERE mail_id = :mail_id"
            ), {"mail_id": mail_id}).scalar()
        return int(attempts) if attempts is not None else None

    def is_historical_mail(self, mail_id: int) -> bool:
        """判断邮件是否在邮箱接入本系统之前就已收到。

        Mailpit 邮箱由首封邮件自动创建，没有独立的接入时间，因此不适用。
        """

        with self.engine.connect() as connection:
            row = connection.execute(text("""
                SELECT 1 FROM mails AS m
                JOIN mailboxes AS b ON lower(b.email) = lower(m.mailbox_email)
                WHERE m.id = :mail_id
                  AND m.connection_id != 'inbucket'
                  AND m.sort_at < datetime(b.created_at, '-5 minutes')
            """), {"mail_id": mail_id}).first()
        return row is not None

    def new_mails(
        self, after: int | None, pending: list[int], skip_connection: str | None = None, limit: int = 50,
    ) -> dict[str, Any]:
        """列出编号在 after 之后的未读新邮件（先到的在前），以及 pending 中已读或已删除的。

        与通知一样，不包括邮箱接入本系统之前就已收到的邮件。
        """

        with self.engine.connect() as connection:
            latest = connection.execute(text("SELECT COALESCE(MAX(id), 0) FROM mails")).scalar_one()
            items: list[dict[str, Any]] = []
            total = 0
            if after is not None:
                source = f"""
                    FROM mails AS m
                    WHERE m.id > :after AND m.id <= :latest AND m.read_at IS NULL AND {SKIP_FILTER_SQL}
                      AND NOT EXISTS (
                        SELECT 1 FROM mailboxes AS b
                        WHERE lower(b.email) = lower(m.mailbox_email) AND m.connection_id != 'inbucket'
                          AND m.sort_at < datetime(b.created_at, '-5 minutes')
                      )
                """
                values = {"after": after, "latest": latest, "skip_connection": skip_connection}
                total = connection.execute(text(f"SELECT COUNT(*) {source}"), values).scalar_one()
                # 太多时只取最近的，仍按先后排列。
                rows = connection.execute(text(f"SELECT m.id, m.mailbox_email, m.source, m.address, m.subject {source} ORDER BY m.id DESC LIMIT :limit"),
                                          {**values, "limit": limit}).mappings().all()
                items = [dict(row) for row in reversed(rows)]
            unread = set(connection.execute(
                text("SELECT id FROM mails WHERE read_at IS NULL AND id IN :ids").bindparams(bindparam("ids", expanding=True)), {"ids": pending},
            ).scalars()) if pending else set()
        return {"latest": latest, "total": total, "items": items, "gone": [one for one in pending if one not in unread]}

    def list_mails_for_deletion(
        self,
        connection_id: str | None = None,
        mailbox_email: str | None = None,
        keyword: str | None = None,
        skip_connection: str | None = None,
    ) -> list[dict[str, Any]]:
        """列出准备执行远端删除的本地邮件，筛选条件与列表查询一致。"""

        where: list[str] = []
        params: dict[str, Any] = {}
        if skip_connection:
            where.append(SKIP_FILTER_SQL)
            params["skip_connection"] = skip_connection
        if keyword:
            where.append(KEYWORD_FILTER_SQL)
            params["keyword"] = f"%{keyword}%"
        if connection_id:
            where.append("connection_id = :connection_id")
            params["connection_id"] = connection_id
        if mailbox_email:
            where.append("mailbox_email = :mailbox_email")
            params["mailbox_email"] = mailbox_email
        where_sql = f"WHERE {' AND '.join(where)}" if where else ""
        with self.engine.connect() as connection:
            return [dict(row) for row in connection.execute(text(f"""
                SELECT * FROM mails
                {where_sql}
                ORDER BY created_at DESC, id DESC
            """), params).mappings().all()]

    def get_mail(self, mail_id: int) -> dict[str, Any] | None:
        """按本地邮件 ID 读取邮件。"""

        with self.engine.connect() as connection:
            row = connection.execute(text("SELECT * FROM mails WHERE id = :id"), {"id": mail_id}).mappings().first()
        return dict(row) if row else None

    def mark_mail_read(self, mail_id: int) -> dict[str, Any] | None:
        """将本地邮件标记为已读并返回最新记录。"""

        with self.engine.begin() as connection:
            connection.execute(text("""
                UPDATE mails
                SET read_at = COALESCE(read_at, CURRENT_TIMESTAMP)
                WHERE id = :id
            """), {"id": mail_id})
        return self.get_mail(mail_id)

    def mark_mails_read(
        self,
        connection_id: str | None = None,
        mailbox_email: str | None = None,
        keyword: str | None = None,
        skip_connection: str | None = None,
    ) -> int:
        """批量将匹配范围内的未读邮件标记为已读。"""

        where = ["read_at IS NULL"]
        params: dict[str, Any] = {}
        if skip_connection:
            where.append(SKIP_FILTER_SQL)
            params["skip_connection"] = skip_connection
        if keyword:
            where.append(KEYWORD_FILTER_SQL)
            params["keyword"] = f"%{keyword}%"
        if connection_id:
            where.append("connection_id = :connection_id")
            params["connection_id"] = connection_id
        if mailbox_email:
            where.append("mailbox_email = :mailbox_email")
            params["mailbox_email"] = mailbox_email
        with self.engine.begin() as connection:
            result = connection.execute(text(f"""
                UPDATE mails
                SET read_at = CURRENT_TIMESTAMP
                WHERE {" AND ".join(where)}
            """), params)
        return result.rowcount if result.rowcount >= 0 else 0

    def list_attachments(self, mail_id: int) -> list[dict[str, Any]]:
        """列出本地邮件附件元数据。"""

        with self.engine.connect() as connection:
            return [dict(row) for row in connection.execute(text("""
                SELECT * FROM attachments
                WHERE mail_id = :mail_id
                ORDER BY id ASC
            """), {"mail_id": mail_id}).mappings().all()]

    def delete_mail(self, mail_id: int) -> bool:
        """删除本地邮件缓存。"""

        with self.engine.begin() as connection:
            connection.execute(text(
                "DELETE FROM telegram_notification_jobs WHERE mail_id = :id"
            ), {"id": mail_id})
            result = connection.execute(text("DELETE FROM mails WHERE id = :id"), {"id": mail_id})
        return result.rowcount > 0

    def delete_mails_locally(self, connection_id: str | None = None, mailbox_email: str | None = None) -> dict[str, Any]:
        """仅删除本地邮件缓存，不调用远端。"""

        mails = self.list_mails_for_deletion(connection_id=connection_id, mailbox_email=mailbox_email)
        deleted = 0
        for mail in mails:
            if self.delete_mail(mail["id"]):
                deleted += 1
        return {"success": True, "deleted": deleted, "failed": 0, "errors": []}

    def delete_connection_cache(self, connection_id: str) -> dict[str, int]:
        """删除指定连接关联的本地邮箱、邮件和附件缓存。"""

        mails = self.list_mails_for_deletion(connection_id=connection_id)
        mailbox_count = len(self.list_mailboxes(connection_id=connection_id, include_deleted=True))
        with self.engine.begin() as connection:
            for mail in mails:
                connection.execute(text("DELETE FROM telegram_notification_jobs WHERE mail_id = :mail_id"), {
                    "mail_id": mail["id"],
                })
                connection.execute(text("DELETE FROM attachments WHERE mail_id = :mail_id"), {"mail_id": mail["id"]})
            mail_result = connection.execute(
                text("DELETE FROM mails WHERE connection_id = :connection_id"),
                {"connection_id": connection_id},
            )
            mailbox_result = connection.execute(
                text("DELETE FROM mailboxes WHERE connection_id = :connection_id"),
                {"connection_id": connection_id},
            )
        return {
            "mailboxes": mailbox_result.rowcount if mailbox_result.rowcount >= 0 else mailbox_count,
            "mails": mail_result.rowcount if mail_result.rowcount >= 0 else len(mails),
        }


def parse_mail_raw_json(mail: dict[str, Any]) -> Any:
    """解析本地邮件保存的原始 JSON。"""

    try:
        return json.loads(mail["raw_json"])
    except (TypeError, ValueError):
        return None


mail_repository = MailRepository()
