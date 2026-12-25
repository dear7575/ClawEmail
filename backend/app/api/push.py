import logging
from typing import Any
from urllib.parse import urlsplit

from fastapi import APIRouter
from pydantic import BaseModel, Field, field_validator

from app.services.web_push import b64url_decode, load_device_key, web_push_service


router = APIRouter(prefix="/api/push", tags=["push"])
logger = logging.getLogger(__name__)


class PushKeys(BaseModel):
    """浏览器为推送订阅生成的密钥。"""

    p256dh: str = Field(max_length=200)
    auth: str = Field(max_length=100)

    @field_validator("p256dh")
    @classmethod
    def validate_public_key(cls, value: str) -> str:
        """拒绝无法用于加密的设备公钥。"""

        load_device_key(value)
        return value

    @field_validator("auth")
    @classmethod
    def validate_auth(cls, value: str) -> str:
        """拒绝长度不正确的认证密钥。"""

        if len(b64url_decode(value)) != 16:
            raise ValueError("invalid auth secret")
        return value


class PushSubscriptionBody(BaseModel):
    """设备开启系统推送的请求。"""

    endpoint: str = Field(max_length=2000)
    keys: PushKeys
    label: str = Field(default="未命名设备", min_length=1, max_length=60)

    @field_validator("endpoint")
    @classmethod
    def validate_endpoint(cls, value: str) -> str:
        """推送地址由浏览器厂商提供，必须使用 HTTPS。"""

        target = urlsplit(value)
        if target.scheme != "https" or not target.hostname:
            raise ValueError("endpoint must be an https url")
        return value


@router.get("")
def get_push_state() -> dict[str, Any]:
    """返回订阅公钥和已开启推送的设备。"""

    return {"publicKey": web_push_service.public_key(), "devices": web_push_service.devices()}


@router.post("/subscriptions")
def save_push_subscription(body: PushSubscriptionBody) -> dict[str, str]:
    """登记开启系统推送的设备。"""

    device_id = web_push_service.repository.save(body.endpoint, body.keys.p256dh, body.keys.auth, body.label)
    logger.info("设备已开启系统推送：device=%s", device_id)
    return {"id": device_id}


@router.delete("/subscriptions/{device_id}")
def delete_push_subscription(device_id: str) -> dict[str, bool]:
    """停止向设备推送。"""

    web_push_service.repository.delete(device_id)
    logger.info("设备已关闭系统推送：device=%s", device_id)
    return {"success": True}


@router.post("/subscriptions/{device_id}/test")
def send_test_push(device_id: str) -> dict[str, bool]:
    """向设备发送测试通知。"""

    web_push_service.send_test(device_id)
    return {"success": True}
