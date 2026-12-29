import logging
import re
from urllib.parse import quote

from fastapi import APIRouter, HTTPException, Query, Response, status
from fastapi.responses import JSONResponse

from app.services.mails import mail_service

router = APIRouter(tags=["mails"])
logger = logging.getLogger(__name__)


def attachment_disposition(filename: str) -> str:
    """生成支持中文文件名且不可注入的下载响应头。"""

    cleaned = re.sub(r"[\x00-\x1f\x7f]", "", filename).strip() or "attachment"
    fallback = re.sub(r'[^\x20-\x7e]|["\\%]', "_", cleaned)
    encoded = quote(cleaned.encode("utf-8", "replace"), safe="")
    return f"attachment; filename=\"{fallback}\"; filename*=UTF-8''{encoded}"


def normalize_filter_keyword(keyword: str | None) -> str | None:
    """归一化批量操作关键字；空白关键字不能退化为作用于全部邮件。"""

    normalized = keyword.strip() if keyword is not None else None
    if normalized == "":
        raise HTTPException(status_code=400, detail="keyword must not be blank")
    return normalized


@router.get("/api/mails/stats")
def mail_stats(apart: bool = Query(default=False), mailpit: bool = Query(default=True)) -> dict[str, int]:
    """返回全部邮件的总数与未读数，不受列表筛选影响。

    apart 由 App 使用：Mailpit 单独接入后，这里和下面几个接口都不包括从它同步来的邮件。
    mailpit=false 由 Norhaven 服务器使用，一定不包括从 Mailpit 同步来的邮件。
    """

    return mail_service.stats(apart, mailpit)


@router.get("/api/mails/daily")
def mail_daily_counts(
    days: int = Query(default=14, ge=1, le=90),
    utcOffset: int = Query(default=0, ge=-840, le=840),
    apart: bool = Query(default=False),
    mailpit: bool = Query(default=True),
) -> dict:
    """按浏览器所在时区返回最近每天的收信数量。"""

    return {"items": mail_service.daily_counts(days, utcOffset, apart, mailpit)}


@router.get("/api/mails/mailbox-summary")
def mailbox_summary(
    connectionId: str = Query(min_length=1),
    mailbox: list[str] = Query(min_length=1, max_length=100),
) -> dict:
    """返回一页邮箱各自的邮件数、未读数和最近主题。"""

    return {"items": mail_service.mailbox_summaries(connectionId, mailbox)}


@router.get("/api/mails")
def list_mails(
    connectionId: str | None = Query(default=None),
    mailbox: str | None = Query(default=None),
    sync: str | None = Query(default=None),
    limit: int = Query(default=50, ge=1, le=100),
    offset: int = Query(default=0, ge=0),
    keyword: str | None = Query(default=None, max_length=200),
    unread: bool = Query(default=False),
    codes: bool = Query(default=False),
    apart: bool = Query(default=False),
    mailpit: bool = Query(default=True),
) -> dict:
    """查询邮件列表，可按参数触发远端同步；codes 为真时附带每封邮件的验证码。"""

    logger.info(
        "API 查询邮件列表：connection=%s mailbox=%s sync=%s limit=%s offset=%s keyword=%s",
        connectionId or "all",
        mailbox or "all",
        sync == "true",
        limit,
        offset,
        bool(keyword),
    )
    return mail_service.list_with_optional_sync(
        connection_id=connectionId,
        mailbox_email=mailbox,
        limit=limit,
        offset=offset,
        keyword=keyword,
        sync=sync == "true",
        unread_only=unread,
        with_codes=codes,
        apart=apart,
        mailpit=mailpit,
    )


@router.get("/api/mails/new")
def list_new_mails(
    after: int | None = Query(default=None, ge=0),
    pending: str = Query(default="", max_length=2000, pattern=r"^(\d{1,18}(,\d{1,18})*)?$"),
    mailpit: bool = Query(default=True),
) -> dict:
    """返回编号在 after 之后的新邮件，以及 pending（逗号隔开的编号）中已读或已删除的；供 Norhaven 提醒。"""

    return mail_service.news(after, [int(one) for one in pending.split(",") if one], mailpit)


@router.get("/api/mails/{mail_id}")
def get_mail(mail_id: int) -> dict:
    """读取邮件详情并标记本地已读。"""

    detail = mail_service.detail(mail_id)
    if not detail:
        raise HTTPException(status_code=404, detail="mail not found")
    return detail


@router.get("/api/mails/{mail_id}/attachments/{part_id}")
def download_attachment(mail_id: int, part_id: str) -> Response:
    """下载邮件附件。"""

    attachment = mail_service.download_attachment(mail_id, part_id)
    if not attachment:
        raise HTTPException(status_code=404, detail="mail not found")
    return Response(
        content=attachment.content,
        media_type=attachment.content_type,
        headers={
            "content-disposition": attachment_disposition(attachment.filename),
            "x-content-type-options": "nosniff",
        },
    )


@router.delete("/api/mails")
def clear_mails(
    connectionId: str | None = Query(default=None),
    mailbox: str | None = Query(default=None),
    keyword: str | None = Query(default=None, max_length=200),
    apart: bool = Query(default=False),
    mailpit: bool = Query(default=True),
) -> dict:
    """批量删除远端邮件并清理本地缓存。"""

    normalized_keyword = normalize_filter_keyword(keyword)
    logger.info(
        "API 批量删除邮件：connection=%s mailbox=%s keyword=%s",
        connectionId or "all",
        mailbox or "all",
        bool(normalized_keyword),
    )
    result = mail_service.clear_remote(
        connection_id=connectionId,
        mailbox_email=mailbox,
        keyword=normalized_keyword,
        apart=apart,
        mailpit=mailpit,
    )
    if result["failed"]:
        return JSONResponse(status_code=status.HTTP_207_MULTI_STATUS, content=result)
    return result


@router.post("/api/mails/mark-read")
def mark_mails_read(
    connectionId: str | None = Query(default=None),
    mailbox: str | None = Query(default=None),
    keyword: str | None = Query(default=None, max_length=200),
    apart: bool = Query(default=False),
    mailpit: bool = Query(default=True),
) -> dict[str, int | bool]:
    """批量将当前范围内的本地邮件标记为已读。"""

    logger.info("API 批量标记邮件已读：connection=%s mailbox=%s", connectionId or "all", mailbox or "all")
    return mail_service.mark_read(
        connection_id=connectionId,
        mailbox_email=mailbox,
        keyword=normalize_filter_keyword(keyword),
        apart=apart,
        mailpit=mailpit,
    )


@router.delete("/api/mails/{mail_id}")
def delete_mail(mail_id: int) -> dict[str, bool]:
    """删除单封远端邮件并清理本地缓存。"""

    logger.info("API 删除邮件：mailId=%s", mail_id)
    mail_service.delete_remote(mail_id)
    return {"success": True}
