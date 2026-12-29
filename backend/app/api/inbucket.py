import logging

from fastapi import APIRouter
from pydantic import BaseModel, Field

from app.db.mail_repository import mail_repository
from app.services.inbucket import (
    CONNECTION_ID,
    InbucketSettings,
    InbucketSettingsUpdate,
    inbucket_settings_service,
)

router = APIRouter(tags=["inbucket"])
logger = logging.getLogger(__name__)


class MailpitSample(BaseModel):
    """另一处接入的 Mailpit：地址和最近几封邮件的编号。"""

    baseUrl: str = Field(default="", max_length=500)
    ids: list[str] = Field(default_factory=list, max_length=100)


@router.post("/api/inbucket/contains")
def contains_mails(body: MailpitSample) -> dict[str, bool]:
    """判断是不是同一个 Mailpit；两边填的地址可能不同，再用邮件编号判断。"""

    address = inbucket_settings_service.get().base_url
    same = bool(address) and address == body.baseUrl.rstrip("/")
    return {"same": same or mail_repository.has_provider_mail(CONNECTION_ID, [f"inbucket:{one}" for one in body.ids])}


@router.get("/api/inbucket/settings", response_model=InbucketSettings, response_model_by_alias=True)
def get_inbucket_settings() -> InbucketSettings:
    return inbucket_settings_service.get()


@router.put("/api/inbucket/settings", response_model=InbucketSettings, response_model_by_alias=True)
def update_inbucket_settings(body: InbucketSettingsUpdate) -> InbucketSettings:
    settings = inbucket_settings_service.save(body)
    from app.main import inbucket_monitor
    inbucket_monitor.reload_settings()
    logger.info("Mailpit 设置已保存：configured=%s hasCredentials=%s", bool(settings.base_url), settings.has_password)
    return settings
