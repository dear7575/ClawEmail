import html
import logging
from datetime import datetime, timezone
import threading
from typing import Any
from urllib.parse import urlsplit

from app.db.mail_repository import MailRepository, mail_repository
from app.db.settings_repository import SettingsRepository, settings_repository
from app.services.inbucket import CONNECTION_ID
from app.services.mailpit import covers_sync
from app.services.telegram import (
    WEBHOOK_BASE_URL_KEY,
    TelegramService,
    telegram_service,
)
from app.services.verification_code import mail_verification_code
from app.services.web_push import WebPushService, web_push_service


logger = logging.getLogger(__name__)


def compact_text(value: Any, limit: int = 500) -> str:
    """将可选字段转换为适合 Telegram 展示的单行文本。"""

    text = str(value or "").strip()
    if not text:
        return "-"
    text = " ".join(text.split())
    return text if len(text) <= limit else f"{text[:limit - 3]}..."


def format_new_mail_message(
    mail: dict[str, Any],
    message_format: str = "html",
    webhook_base_url: str = "",
) -> tuple[str, str | None, dict[str, Any] | None]:
    """生成带安全 HTML 格式和收件箱按钮的新邮件通知。"""

    values = {
        "mailbox": compact_text(mail.get("address") or mail.get("mailbox_email"), 200),
        "source": compact_text(mail.get("source"), 300),
        "subject": compact_text(mail.get("subject"), 500),
        "received_at": compact_text(mail.get("received_at") or mail.get("created_at"), 120),
        "attachments": "有" if mail.get("has_attachments") else "无",
    }
    base_url = webhook_base_url.strip().rstrip("/")
    parsed_base_url = urlsplit(base_url)
    keyboard = None
    if parsed_base_url.scheme == "https" and parsed_base_url.netloc and not parsed_base_url.query and not parsed_base_url.fragment:
        keyboard = {"inline_keyboard": [[{"text": "打开 ClawEmail", "url": base_url}]]}

    if message_format == "plain":
        text = "\n".join([
            "收到新邮件",
            "",
            f"收件邮箱：{values['mailbox']}",
            f"发件人：{values['source']}",
            f"主题：{values['subject']}",
            f"时间：{values['received_at']}",
            f"附件：{values['attachments']}",
        ])
        return text, None, keyboard

    text = "\n".join([
        "<b>收到新邮件</b>",
        "",
        f"<b>收件邮箱：</b>{html.escape(values['mailbox'])}",
        f"<b>发件人：</b>{html.escape(values['source'])}",
        f"<b>主题：</b>{html.escape(values['subject'])}",
        f"<b>时间：</b>{html.escape(values['received_at'])}",
        f"<b>附件：</b>{values['attachments']}",
    ])
    return text, "HTML", keyboard



def _format_received_at(value: Any) -> str:
    """把 ISO 时间转成本地可读格式。"""

    text = compact_text(value, 120)
    try:
        parsed = datetime.fromisoformat(text.replace("Z", "+00:00"))
    except ValueError:
        return text
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=timezone.utc)
    return parsed.astimezone().strftime("%Y-%m-%d %H:%M:%S")

def _rich_row(label: str, value: str) -> str:
    return f"<tr><td>{label}</td><td>{html.escape(value)}</td></tr>"


def _rich_header(title: str) -> str:
    return f'<tr><th colspan="2" align="left">{title}</th></tr>'


def format_new_mail_rich_message(
    mail: dict[str, Any],
    webhook_base_url: str = "",
) -> tuple[str, dict[str, Any] | None]:
    """生成与服务器登录通知同款的富文本表格面板新邮件通知。"""

    mailbox = compact_text(mail.get("address") or mail.get("mailbox_email"), 200)
    source = compact_text(mail.get("source"), 300)
    subject = compact_text(mail.get("subject"), 500)
    received_at = _format_received_at(mail.get("received_at") or mail.get("created_at"))
    attachments = "有" if mail.get("has_attachments") else "无"
    code = mail_verification_code(mail)
    preview = compact_text(mail.get("text"), 200)
    if preview == "-":
        preview = ""

    base_url = webhook_base_url.strip().rstrip("/")
    parsed_base_url = urlsplit(base_url)
    keyboard = None
    if parsed_base_url.scheme == "https" and parsed_base_url.netloc and not parsed_base_url.query and not parsed_base_url.fragment:
        keyboard = {"inline_keyboard": [[{"text": "打开 ClawEmail", "url": base_url}]]}

    rows = [
        _rich_row("├ 主题", subject),
        _rich_row("├ 发件人", source),
        _rich_row("├ 收件", mailbox),
        _rich_row("├ 时间", received_at),
        _rich_row("└ 附件", attachments),
    ]
    parts = [
        "<h2>📬 新邮件</h2>",
        "<p><b>✉️ 邮件信息</b></p>",
        "<table compact striped>" + "".join(rows) + "</table>",
    ]
    if code:
        parts.append("<p><b>🔑 验证码</b></p>")
        parts.append(
            "<table compact striped><tr><td>└ 验证码</td>"
            f"<td><code>{html.escape(code)}</code></td></tr></table>"
        )
    if preview:
        parts.append("<p><b>📄 正文预览</b></p>")
        parts.append(f"<p>{html.escape(preview)}</p>")
    return "".join(parts), keyboard


class MailAlertService:
    """邮件通知及失败补发服务。"""

    RETRY_POLL_SECONDS = 5
    INITIAL_RETRY_SECONDS = 30
    MAX_RETRY_SECONDS = 3600
    # 按上述退避约等于持续重试 24 小时。
    MAX_ATTEMPTS = 30

    def __init__(
        self,
        telegram_service_value: TelegramService = telegram_service,
        settings_repository_value: SettingsRepository = settings_repository,
        mail_repository_value: MailRepository = mail_repository,
        push_service_value: WebPushService = web_push_service,
    ) -> None:
        self.telegram_service = telegram_service_value
        self.settings_repository = settings_repository_value
        self.mail_repository = mail_repository_value
        self.push_service = push_service_value
        self.stop_event = threading.Event()
        self.thread: threading.Thread | None = None
        self.lifecycle_lock = threading.Lock()
        self.send_lock = threading.Lock()

    def start(self) -> None:
        """启动持久化通知任务的后台重试线程。"""

        with self.lifecycle_lock:
            if self.thread and self.thread.is_alive():
                return
            self.stop_event.clear()
            self.thread = threading.Thread(target=self._run, name="telegram-notification-retry", daemon=True)
            self.thread.start()
            logger.info("Telegram 通知补发调度器已启动")

    def shutdown(self) -> None:
        """停止通知补发线程。"""

        with self.lifecycle_lock:
            self.stop_event.set()
            thread = self.thread
        if thread and thread.is_alive():
            thread.join(timeout=5)
        logger.info("Telegram 通知补发调度器已停止")

    def _run(self) -> None:
        while not self.stop_event.wait(self.RETRY_POLL_SECONDS):
            try:
                self.retry_pending_once()
            except Exception as exc:
                logger.error("Telegram 通知补发轮询失败：error=%s", exc)

    def notify_new_mail(self, mail: dict[str, Any]) -> dict[str, Any]:
        """立即尝试发送随邮件入库的通知任务。"""

        mail_id = mail.get("id")
        if mail_id is None:
            logger.error("新邮件 Telegram 通知未入队：缺少本地邮件 ID")
            return {"sent": False, "error": "missing mail id"}
        with self.send_lock:
            # 同一邮件可能同时被实时推送和定时同步发现，只处理尚未尝试过的任务。
            if self.mail_repository.get_telegram_notification_attempts(int(mail_id)) != 0:
                return {"sent": False, "skipped": "handled"}
            return self._attempt_notification(mail, attempts=0)

    def retry_pending_once(self) -> None:
        """发送所有到期的持久化通知任务。"""

        if not self.send_lock.acquire(blocking=False):
            return
        try:
            due = self.mail_repository.list_due_telegram_notifications()
            if not due:
                return
            if not self._is_configured():
                # 刚入库的邮件可能先被本轮询发现，清理前仍需推送到手机；
                # 逐封清理，期间新入库的邮件留给下一轮，避免未推送就被清掉。
                for mail in due:
                    if not mail.get("attempts"):
                        self._push_to_devices(mail)
                    self.mail_repository.complete_telegram_notification(int(mail["id"]))
                logger.info("Telegram 通知未启用，已清理积压任务：count=%s", len(due))
                return
            for mail in due:
                if self.stop_event.is_set():
                    return
                result = self._attempt_notification(mail, attempts=int(mail.get("attempts") or 0))
                if "error" in result:
                    # 上游故障时不逐封等待超时，剩余任务留到下一轮。
                    return
        finally:
            self.send_lock.release()

    def _is_configured(self) -> bool:
        """判断 Telegram 通知是否启用且配置完整。"""

        settings = self.telegram_service.get_settings()
        return bool(settings.enabled and settings.bot_token and settings.chat_id)

    def _push_to_devices(self, mail: dict[str, Any]) -> None:
        """把新邮件交给系统推送；推送异常不影响 Telegram 通知和收信。"""

        try:
            if mail.get("connection_id") == CONNECTION_ID and covers_sync():
                # Mailpit 单独接入后由它自己提醒，否则同一封会响两次。
                return
            if not self.mail_repository.is_historical_mail(int(mail["id"])):
                self.push_service.notify_mail(mail)
        except Exception as exc:
            logger.error("新邮件系统推送未入队：mailId=%s errorType=%s", mail.get("id"), type(exc).__name__)

    def _attempt_notification(self, mail: dict[str, Any], attempts: int) -> dict[str, Any]:
        mail_id = int(mail["id"])
        # 每封邮件只有首次处理时推送，之后的重试只针对 Telegram。
        if attempts == 0:
            self._push_to_devices(mail)
        try:
            if not self._is_configured():
                self.mail_repository.complete_telegram_notification(mail_id)
                return {"sent": False, "skipped": "disabled"}
            if self.mail_repository.is_historical_mail(mail_id):
                self.mail_repository.complete_telegram_notification(mail_id)
                return {"sent": False, "skipped": "historical"}
            settings = self.telegram_service.get_settings()
            webhook_base_url = self.settings_repository.get(WEBHOOK_BASE_URL_KEY) or ""
            if settings.message_format == "html":
                rich_html, keyboard = format_new_mail_rich_message(mail, webhook_base_url)
                try:
                    self.telegram_service.send_rich_message(rich_html, reply_markup=keyboard)
                except Exception:
                    logger.warning("富文本 Telegram 通知失败，回退普通格式：mailId=%s", mail_id)
                    message, parse_mode, keyboard = format_new_mail_message(
                        mail, settings.message_format, webhook_base_url,
                    )
                    self.telegram_service.send_message(message, parse_mode=parse_mode, reply_markup=keyboard)
            else:
                message, parse_mode, keyboard = format_new_mail_message(
                    mail, settings.message_format, webhook_base_url,
                )
                self.telegram_service.send_message(message, parse_mode=parse_mode, reply_markup=keyboard)
        except Exception as exc:
            error_type = type(exc).__name__
            if attempts + 1 >= self.MAX_ATTEMPTS:
                self.mail_repository.complete_telegram_notification(mail_id)
                logger.error(
                    "新邮件 Telegram 通知多次失败，已放弃：mailId=%s attempts=%s errorType=%s",
                    mail_id,
                    attempts + 1,
                    error_type,
                )
                return {"sent": False, "error": str(exc)}
            retry_after = min(self.MAX_RETRY_SECONDS, self.INITIAL_RETRY_SECONDS * (2 ** min(attempts, 7)))
            self.mail_repository.fail_telegram_notification(mail_id, error_type, retry_after)
            logger.error(
                "新邮件 Telegram 通知失败，将补发：mailId=%s mailbox=%s attempts=%s retryAfterSeconds=%s errorType=%s",
                mail_id,
                mail.get("mailbox_email"),
                attempts + 1,
                retry_after,
                error_type,
            )
            return {"sent": False, "error": str(exc)}

        self.mail_repository.complete_telegram_notification(mail_id)
        logger.info("新邮件 Telegram 通知已发送：mailId=%s mailbox=%s", mail_id, mail.get("mailbox_email"))
        return {"sent": True}


mail_alert_service = MailAlertService()
