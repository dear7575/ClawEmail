from __future__ import annotations

import json
import logging
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timedelta, timezone

import httpx
from pydantic import BaseModel, Field, field_validator

from app.db.mail_repository import MailRepository, mail_repository, parse_mail_raw_json
from app.services.claw_mail import ClawMailClient, claw_mail_client, mail_to_repository_input
from app.services.mailpit import covers_sync
from app.services.inbucket import CONNECTION_ID, CONNECTION_ID as INBUCKET_CONNECTION_ID, inbucket_client, inbucket_settings_service
from app.services.mail_address import normalize_recipient_address
from app.services.mail_alerts import MailAlertService, mail_alert_service
from app.services.sse import sse_hub
from app.services.verification_code import mail_verification_code


logger = logging.getLogger(__name__)
SYNC_RECOVERABLE_ERRORS = (RuntimeError, ValueError, httpx.HTTPError, OSError)
MAX_PARALLEL_MAILBOX_SYNCS = 4
MAX_CONSECUTIVE_READ_FAILURES = 3
MAX_CACHED_CODES = 5000


def _header_value(headers: object, name: str) -> object | None:
    if isinstance(headers, dict):
        return next((value for key, value in headers.items() if str(key).casefold() == name.casefold()), None)
    if isinstance(headers, list):
        for header in headers:
            if isinstance(header, dict) and str(header.get("name", "")).casefold() == name.casefold():
                return header.get("value")
    return None


class SendMailBody(BaseModel):
    """邮件发送请求。"""

    from_: str = Field(alias="from")
    to: list[str] = Field(min_length=1)
    cc: list[str] | None = None
    bcc: list[str] | None = None
    subject: str | None = None
    body: str | None = None
    html: bool | None = None

    @field_validator("from_")
    @classmethod
    def normalize_sender(cls, value: str) -> str:
        """归一化并校验发件邮箱。"""

        normalized = value.strip().lower()
        if "@" not in normalized:
            raise ValueError("from must be an email address")
        return normalized

    @field_validator("to", "cc", "bcc")
    @classmethod
    def normalize_recipients(cls, value: list[str] | None) -> list[str] | None:
        """归一化并校验收件人、抄送和密送地址列表。"""

        if value is None:
            return None
        normalized = [str(item).strip().lower() for item in value]
        if any("@" not in item for item in normalized):
            raise ValueError("recipient must be an email address")
        return normalized


class ReplyMailBody(BaseModel):
    """邮件回复请求。"""

    mailId: int = Field(gt=0)
    body: str | None = None
    html: bool | None = None
    toAll: bool | None = None


class MailService:
    """迁移版邮件服务，负责本地缓存、远端同步和发信操作。"""

    def __init__(
        self,
        repository: MailRepository = mail_repository,
        mail_client: ClawMailClient = claw_mail_client,
        alert_service: MailAlertService = mail_alert_service,
        inbucket_client_value=inbucket_client,
        inbucket_settings_value=inbucket_settings_service,
    ) -> None:
        """初始化邮件服务。"""

        self.repository = repository
        self.mail_client = mail_client
        self.alert_service = alert_service
        self.inbucket_client = inbucket_client_value
        self.inbucket_settings = inbucket_settings_value
        self.code_cache: dict[int, str | None] = {}

    @staticmethod
    def sync_error_payload(
        connection_id: str | None,
        mailbox_email: str,
        error: Exception,
    ) -> dict[str, str | None]:
        """构造前端可读的同步失败信息。

        参数:
            connection_id: 同步失败的 Claw 连接 ID。
            mailbox_email: 同步失败的邮箱地址。
            error: 捕获到的外部同步异常。

        返回:
            包含连接、邮箱和错误摘要的字典。
        """

        return {
            "connectionId": connection_id,
            "mailbox": mailbox_email,
            "error": str(error),
        }

    def list(
        self,
        connection_id: str | None,
        mailbox_email: str | None,
        limit: int,
        offset: int,
        keyword: str | None = None,
        unread_only: bool = False,
        apart: bool = False,
        mailpit: bool = True,
    ) -> dict:
        """从本地缓存分页读取邮件列表（支持 offset）。"""
        normalized_mailbox = mailbox_email.strip().lower() if mailbox_email else None
        return self.repository.list_mails(
            connection_id=connection_id,
            mailbox_email=normalized_mailbox,
            limit=limit,
            offset=offset,
            keyword=keyword.strip() if keyword else None,
            unread_only=unread_only,
            **self._skip(apart, mailpit),
        )

    @staticmethod
    def _skip(apart: bool, mailpit: bool = True) -> dict[str, str]:
        """不包括从 Mailpit 同步来的邮件，避免与单独接入的 Mailpit 重复。

        [mailpit] 为假时一定不包括；[apart] 为真时，本服务也单独接入了 Mailpit 才不包括。
        """

        return {"skip_connection": CONNECTION_ID} if not mailpit or (apart and covers_sync()) else {}

    def news(self, after: int | None, pending: list[int], mailpit: bool = True) -> dict:
        """返回 after 之后的新邮件和验证码，供 Norhaven 提醒；after 为空时只返回现在最大的编号。"""

        found = self.repository.new_mails(after, pending, **self._skip(False, mailpit))
        self._attach_verification_codes(found["items"])
        return found

    def stats(self, apart: bool = False, mailpit: bool = True) -> dict[str, int]:
        """返回全部邮件的总数与未读数。"""

        return self.repository.count_mails(**self._skip(apart, mailpit))

    def daily_counts(self, days: int, utc_offset_minutes: int = 0, apart: bool = False, mailpit: bool = True) -> list[dict[str, str | int]]:
        """返回最近若干天（含今天）每天的收信数量，没有邮件的日期为 0。"""

        shift = timedelta(minutes=utc_offset_minutes)
        today = (datetime.now(timezone.utc) + shift).date()
        dates = [today - timedelta(days=index) for index in range(days - 1, -1, -1)]
        since = datetime.combine(dates[0], datetime.min.time()) - shift
        counts = self.repository.count_mails_by_day(since.strftime("%Y-%m-%d %H:%M:%S"), utc_offset_minutes, **self._skip(apart, mailpit))
        return [{"date": day.isoformat(), "count": counts.get(day.isoformat(), 0)} for day in dates]

    def mailbox_summaries(self, connection_id: str, mailbox_emails: list[str]) -> list[dict]:
        """返回指定邮箱的邮件数量和最近一封邮件的主题。"""

        return self.repository.summarize_mailboxes(connection_id, mailbox_emails)

    def detail(self, mail_id: int, connection_id: str | None = None, mailbox_email: str | None = None) -> dict | None:
        """读取单封邮件详情并仅将该邮件标记为已读。"""

        mail = self.repository.get_mail(mail_id)
        if not mail:
            return None
        if not mail.get("read_at"):
            mail = self.repository.mark_mail_read(mail_id) or mail
            self._broadcast_mail_event(
                "mark_read",
                mail.get("connection_id"),
                mail.get("mailbox_email"),
                {"id": mail_id, "updated": 1},
            )
        return {
            **mail,
            "parsed": parse_mail_raw_json(mail),
            "verification_code": mail_verification_code(mail),
            "attachments": self.repository.list_attachments(mail_id),
        }

    def sync_mailbox_inbox(self, connection_id: str | None, mailbox_email: str) -> None:
        """同步单个 Claw 邮箱收件箱。

        参数:
            connection_id: Claw 连接 ID；为空时使用 legacy 连接。
            mailbox_email: 要同步的 Claw 邮箱地址。
        """

        normalized_mailbox = mailbox_email.strip().lower()
        if connection_id == INBUCKET_CONNECTION_ID:
            self.sync_inbucket_inboxes(normalized_mailbox)
            return
        if not connection_id:
            mailbox = self.repository.get_mailbox_by_email(normalized_mailbox)
            connection_id = mailbox.get("connection_id") if mailbox else None
        if not self.mail_client.repository.resolve_connection(connection_id):
            logger.warning("跳过无可用 Claw 连接的邮箱收件箱同步：connection=%s mailbox=%s", connection_id or "legacy", normalized_mailbox)
            return
        logger.info("开始同步邮箱收件箱：connection=%s mailbox=%s", connection_id or "legacy", normalized_mailbox)
        remote_ids = self.mail_client.list_inbox_message_ids(
            normalized_mailbox,
            max_messages=None,
            connection_id=connection_id,
        )
        remote_id_set = set(remote_ids)
        local_ids = self.repository.list_mail_provider_ids(normalized_mailbox, connection_id)
        removed = self.repository.delete_mails_by_provider_ids(
            normalized_mailbox,
            [provider_id for provider_id in local_ids if provider_id not in remote_id_set],
            connection_id,
        )
        saved_count = 0
        failed_count = 0
        consecutive_failures = 0
        local_id_set = set(local_ids)
        for provider_mail_id in remote_ids:
            if provider_mail_id in local_id_set:
                continue
            try:
                mail = self.mail_client.read_mail(
                    normalized_mailbox,
                    provider_mail_id,
                    connection_id=connection_id,
                    mark_read=False,
                )
            except SYNC_RECOVERABLE_ERRORS as exc:
                # 单封邮件损坏不影响其余邮件；连续失败视为上游故障并提前结束。
                failed_count += 1
                consecutive_failures += 1
                logger.warning("读取远端邮件失败：mailbox=%s providerMailId=%s error=%s", normalized_mailbox, provider_mail_id, exc)
                if consecutive_failures >= MAX_CONSECUTIVE_READ_FAILURES:
                    raise
                continue
            consecutive_failures = 0
            saved_mail = self.repository.save_mail(mail_to_repository_input(normalized_mailbox, mail, connection_id))
            # Telegram 通知失败不影响收件箱同步。
            self.alert_service.notify_new_mail(saved_mail)
            sse_hub.broadcast("mail", {
                "connectionId": connection_id,
                "mailboxEmail": normalized_mailbox,
                "id": saved_mail["id"],
                "providerMailId": provider_mail_id,
            })
            saved_count += 1
        logger.info(
            "邮箱收件箱同步完成：connection=%s mailbox=%s remote=%s localRemoved=%s saved=%s",
            connection_id or "legacy",
            normalized_mailbox,
            len(remote_ids),
            removed,
            saved_count,
        )
        if failed_count:
            raise RuntimeError(f"{failed_count} 封邮件读取失败，将在下次同步时重试")

    def receive_inbucket_event(self, event: dict) -> None:
        variant = event.get("variant")
        identifier = event.get("identifier") or {}
        header = event.get("header") or {}
        mailbox = identifier.get("mailbox") or header.get("mailbox") or event.get("mailbox")
        message_id = identifier.get("id") or header.get("id") or event.get("id")
        if variant not in (None, "message-stored"):
            return
        if not isinstance(mailbox, str) or not isinstance(message_id, str) or not mailbox or not message_id:
            logger.warning("忽略格式无效的 Mailpit 监控事件")
            return
        mailbox = mailbox.strip().lower()
        if self.repository.get_mail_by_provider_id(mailbox, f"inbucket:{message_id}", CONNECTION_ID):
            return
        try:
            message = self.inbucket_client.read_message(mailbox, message_id)
            headers = message.get("header") or message.get("headers") or {}
            body = message.get("body") or {}
            from_value = message.get("from") or _header_value(headers, "From") or event.get("from") or ""
            if isinstance(from_value, list):
                from_value = ", ".join(str(value) for value in from_value)
            to_header = next((
                value for key in ("To", "Delivered-To", "X-Original-To")
                if (value := _header_value(headers, key))
            ), None)
            to_value = normalize_recipient_address(to_header or message.get("to") or mailbox) or mailbox
            text_body = body.get("text", "") if isinstance(body, dict) else ""
            html_body = body.get("html") if isinstance(body, dict) else None
            subject = message.get("subject") or _header_value(headers, "Subject") or event.get("subject")
            if isinstance(subject, list):
                subject = subject[0] if subject else ""
            received_at = message.get("date") or message.get("posix-millis") or event.get("posix-millis")
            if isinstance(received_at, (int, float)):
                received_at = datetime.fromtimestamp(received_at / 1000, timezone.utc).isoformat()
            self.repository.upsert_mailbox({
                "id": f"{CONNECTION_ID}:{mailbox}",
                "connection_id": CONNECTION_ID,
                "provider_mailbox_id": mailbox,
                "email": mailbox,
                "prefix": mailbox.split("@", 1)[0],
                "display_name": f"Mailpit: {mailbox}",
                "status": "active",
            })
            saved = self.repository.save_mail({
                "connection_id": CONNECTION_ID,
                "provider_mail_id": f"inbucket:{message_id}",
                "mailbox_email": mailbox,
                "source": str(from_value),
                "address": str(to_value),
                "subject": subject,
                "text": text_body if isinstance(text_body, str) else str(text_body),
                "html": html_body if isinstance(html_body, str) else None,
                "raw_json": json.dumps(message, ensure_ascii=False),
                "header_raw": None,
                "has_attachments": bool(message.get("attachments")),
                "received_at": received_at,
            })
            self.alert_service.notify_new_mail(saved)
            sse_hub.broadcast("mail", {
                "connectionId": CONNECTION_ID,
                "mailboxEmail": mailbox,
                "id": saved["id"],
                "providerMailId": message_id,
            })
        except SYNC_RECOVERABLE_ERRORS as exc:
            logger.warning("读取 Mailpit 新邮件失败：mailbox=%s message=%s error=%s", mailbox, message_id, exc)

    def sync_inbucket_inboxes(self, mailbox_filter: str | None = None) -> list[dict[str, str | None]]:
        """Mailpit 邮件由全局监控连接实时接收。"""
        return []

    def sync_all_mailbox_inboxes(self, connection_id: str | None = None) -> list[dict[str, str | None]]:
        """同步指定连接下所有本地活跃邮箱及已配置的 Mailpit 邮箱。"""

        errors = self.sync_inbucket_inboxes() if connection_id in (None, CONNECTION_ID) else []
        # Mailpit 邮件由监控连接实时接收，无需逐个邮箱同步。
        mailboxes = [
            mailbox for mailbox in self.repository.list_active_mailboxes(connection_id)
            if mailbox.get("connection_id") != INBUCKET_CONNECTION_ID
        ]

        def sync_one(mailbox: dict) -> dict[str, str | None] | None:
            """同步单个邮箱，返回可展示的错误。"""

            resolved_connection_id = mailbox.get("connection_id") or connection_id
            if not resolved_connection_id:
                logger.warning("跳过未绑定连接的邮箱收件箱同步：mailbox=%s", mailbox["email"])
                return None
            try:
                self.sync_mailbox_inbox(resolved_connection_id, mailbox["email"])
            except SYNC_RECOVERABLE_ERRORS as exc:
                logger.warning(
                    "邮箱收件箱同步失败，继续返回本地缓存：connection=%s mailbox=%s error=%s",
                    resolved_connection_id,
                    mailbox["email"],
                    exc,
                )
                return self.sync_error_payload(resolved_connection_id, mailbox["email"], exc)
            return None

        if mailboxes:
            workers = min(MAX_PARALLEL_MAILBOX_SYNCS, len(mailboxes))
            with ThreadPoolExecutor(max_workers=workers, thread_name_prefix="mail-sync") as executor:
                errors.extend(error for error in executor.map(sync_one, mailboxes) if error)
        logger.info(
            "全部邮箱收件箱同步完成：connection=%s mailboxCount=%s failed=%s",
            connection_id or "all",
            len(mailboxes),
            len(errors),
        )
        return errors

    def list_with_optional_sync(
        self,
        connection_id: str | None,
        mailbox_email: str | None,
        limit: int,
        offset: int,
        keyword: str | None = None,
        sync: bool = False,
        unread_only: bool = False,
        with_codes: bool = False,
        apart: bool = False,
        mailpit: bool = True,
    ) -> dict:
        """按请求参数决定是否先同步远端，再返回本地邮件列表。"""

        normalized_mailbox = mailbox_email.strip().lower() if mailbox_email else None
        sync_errors: list[dict[str, str | None]] = []
        if sync and normalized_mailbox:
            try:
                self.sync_mailbox_inbox(connection_id, normalized_mailbox)
            except SYNC_RECOVERABLE_ERRORS as exc:
                logger.warning(
                    "邮箱收件箱同步失败，返回本地缓存：connection=%s mailbox=%s error=%s",
                    connection_id or "auto",
                    normalized_mailbox,
                    exc,
                )
                sync_errors.append(self.sync_error_payload(connection_id, normalized_mailbox, exc))
        elif sync:
            sync_errors.extend(self.sync_all_mailbox_inboxes(connection_id))
        result = self.list(connection_id, normalized_mailbox, limit, offset, keyword, unread_only, apart, mailpit)
        if with_codes:
            self._attach_verification_codes(result["items"])
        if sync_errors:
            result["syncErrors"] = sync_errors
        return result

    def _attach_verification_codes(self, items: list[dict]) -> None:
        """为列表中的邮件补充验证码；邮件内容入库后不变，识别结果按邮件 ID 缓存。"""

        for item in items:
            mail_id = item["id"]
            if mail_id not in self.code_cache:
                if len(self.code_cache) >= MAX_CACHED_CODES:
                    self.code_cache.clear()
                self.code_cache[mail_id] = mail_verification_code(self.repository.get_mail(mail_id) or item)
            item["verification_code"] = self.code_cache[mail_id]

    def delete_remote(self, mail_id: int) -> bool:
        """删除单封远端邮件并删除本地缓存并广播 SSE。"""
        mail = self.repository.get_mail(mail_id)
        if not mail:
            logger.warning("删除邮件时本地记录不存在，按幂等成功处理：mailId=%s", mail_id)
            return True

        logger.info("开始删除邮件：mailId=%s mailbox=%s providerMailId=%s", mail_id, mail["mailbox_email"], mail["provider_mail_id"])
        if mail.get("connection_id") == INBUCKET_CONNECTION_ID:
            self.inbucket_client.delete_message(
                mail["mailbox_email"],
                mail["provider_mail_id"].removeprefix("inbucket:"),
            )
        else:
            self.mail_client.delete_mail(mail["mailbox_email"], mail["provider_mail_id"], mail.get("connection_id"))
        deleted = self.repository.delete_mail(mail_id)

        if deleted:
            self._broadcast_mail_event("delete", mail.get("connection_id"), mail.get("mailbox_email"))

        logger.info("邮件删除完成：mailId=%s success=%s", mail_id, deleted)
        return deleted

    def clear_remote(
        self,
        connection_id: str | None = None,
        mailbox_email: str | None = None,
        keyword: str | None = None,
        apart: bool = False,
        mailpit: bool = True,
    ) -> dict:
        """批量删除远端邮件并清理本地缓存并广播 SSE。"""
        normalized_mailbox = mailbox_email.strip().lower() if mailbox_email else None
        mails = self.repository.list_mails_for_deletion(
            connection_id=connection_id,
            mailbox_email=normalized_mailbox,
            keyword=keyword,
            **self._skip(apart, mailpit),
        )
        logger.info(
            "开始批量删除邮件：connection=%s mailbox=%s total=%s",
            connection_id or "all",
            normalized_mailbox or "all",
            len(mails),
        )
        errors: list[dict] = []
        deleted = 0
        failed = 0
        for mail in mails:
            try:
                if mail.get("connection_id") == INBUCKET_CONNECTION_ID:
                    self.inbucket_client.delete_message(
                        mail["mailbox_email"],
                        mail["provider_mail_id"].removeprefix("inbucket:"),
                    )
                else:
                    self.mail_client.delete_mail(mail["mailbox_email"], mail["provider_mail_id"], mail.get("connection_id"))
            except Exception as exc:
                logger.warning(
                    "远端删除邮件失败，保留本地缓存：mailId=%s mailbox=%s providerMailId=%s error=%s",
                    mail["id"],
                    mail["mailbox_email"],
                    mail["provider_mail_id"],
                    exc,
                )
                failed += 1
                errors.append({
                    "id": mail["id"],
                    "mailboxEmail": mail["mailbox_email"],
                    "providerMailId": mail["provider_mail_id"],
                    "error": str(exc),
                })
                continue
            if self.repository.delete_mail(mail["id"]):
                deleted += 1

        if deleted > 0 or failed > 0:
            self._broadcast_mail_event(
                "clear_remote",
                connection_id,
                normalized_mailbox,
                {"deleted": deleted, "failed": failed},
            )

        result = {
            "success": failed == 0,
            "deleted": deleted,
            "failed": failed,
            "errors": errors,
        }
        logger.info(
            "批量删除邮件完成：connection=%s mailbox=%s deleted=%s failed=%s",
            connection_id or "all",
            normalized_mailbox or "all",
            deleted,
            len(errors),
        )
        return result

    def _broadcast_mail_event(self, event_type: str, connection_id: str | None, mailbox_email: str | None, data: dict | None = None):
        """统一广播 SSE 事件。"""
        normalized_mailbox = mailbox_email.strip().lower() if mailbox_email else None
        sse_hub.broadcast("mail", {
            "type": event_type,
            "connectionId": connection_id,
            "mailboxEmail": normalized_mailbox,
            "data": data,
        })

    def mark_read(
        self,
        connection_id: str | None = None,
        mailbox_email: str | None = None,
        keyword: str | None = None,
        apart: bool = False,
        mailpit: bool = True,
    ) -> dict[str, int | bool]:
        """批量将本地邮件标记为已读并广播 SSE。"""
        normalized_mailbox = mailbox_email.strip().lower() if mailbox_email else None
        updated = self.repository.mark_mails_read(
            connection_id=connection_id,
            mailbox_email=normalized_mailbox,
            keyword=keyword,
            **self._skip(apart, mailpit),
        )

        if updated > 0:
            self._broadcast_mail_event("mark_read", connection_id, normalized_mailbox, {"updated": updated})

        logger.info(
            "批量标记邮件已读完成：connection=%s mailbox=%s updated=%s",
            connection_id or "all",
            normalized_mailbox or "all",
            updated,
        )
        return {"success": True, "updated": updated}

    def send(self, body: SendMailBody) -> dict[str, str]:
        """发送新邮件。"""

        mailbox_email = str(body.from_).strip().lower()
        mailbox = self.repository.get_mailbox_by_email(mailbox_email)
        if not mailbox:
            logger.warning("发送邮件失败，发件邮箱不受管理：from=%s", mailbox_email)
            raise ValueError("from mailbox is not managed by this app")
        logger.info("准备发送邮件：from=%s toCount=%s", mailbox_email, len(body.to))
        return self.mail_client.send_mail(
            mailbox_email,
            {
                "to": body.to,
                "cc": body.cc,
                "bcc": body.bcc,
                "subject": body.subject,
                "body": body.body,
                "html": body.html,
            },
            mailbox.get("connection_id"),
        )

    def reply(self, body: ReplyMailBody) -> dict[str, str]:
        """回复本地缓存中的邮件。"""

        mail = self.repository.get_mail(body.mailId)
        if not mail:
            logger.warning("回复邮件失败，邮件不存在：mailId=%s", body.mailId)
            raise ValueError("mail not found")
        logger.info("准备回复邮件：mailId=%s mailbox=%s", body.mailId, mail["mailbox_email"])
        return self.mail_client.reply_mail(
            mail["mailbox_email"],
            mail["provider_mail_id"],
            {
                "body": body.body,
                "html": body.html,
                "toAll": body.toAll,
            },
            mail.get("connection_id"),
        )

    def download_attachment(self, mail_id: int, part_id: str):
        """下载本地邮件对应的远端附件。"""

        mail = self.repository.get_mail(mail_id)
        if not mail:
            logger.warning("下载附件失败，邮件不存在：mailId=%s partId=%s", mail_id, part_id)
            return None
        logger.info("准备下载附件：mailId=%s partId=%s mailbox=%s", mail_id, part_id, mail["mailbox_email"])
        attachment = self.mail_client.download_attachment(
            mail["mailbox_email"],
            mail["provider_mail_id"],
            part_id,
            mail.get("connection_id"),
        )
        # 入库的文件名来自 JSON，编码可靠，优先于上游响应头。
        stored = next((
            item for item in self.repository.list_attachments(mail_id)
            if item["provider_part_id"] == part_id and item.get("filename")
        ), None)
        if stored:
            attachment.filename = stored["filename"]
        return attachment


mail_service = MailService()
