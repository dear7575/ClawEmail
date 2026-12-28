import json
import threading
from datetime import datetime, timezone

import httpx
import pytest
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.asymmetric.utils import encode_dss_signature

from app.db.mail_repository import MailRepository
from app.db.push_repository import PushRepository
from app.db.settings_repository import SettingsRepository, create_settings_engine
from app.services.mail_alerts import MailAlertService
from app.services.web_push import (
    PushTemporaryError,
    WebPushService,
    b64url_decode,
    b64url_encode,
    encrypt_payload,
    mail_push_payload,
    vapid_authorization,
)


# RFC 8291 附录 A 的标准样例。
DEVICE_KEY = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"
DEVICE_AUTH = "BTBZMqHH6r4Tts7J_aSIgg"
ENDPOINT = "https://push.example.net/device/abc"


def make_service(tmp_path, status: int = 201, error: Exception | None = None):
    engine = create_settings_engine(f"sqlite:///{tmp_path / 'push.db'}")
    requests: list[httpx.Request] = []

    def respond(request: httpx.Request) -> httpx.Response:
        if error:
            raise error
        requests.append(request)
        return httpx.Response(status)

    service = WebPushService(
        repository=PushRepository(engine),
        settings_repository_value=SettingsRepository(engine),
        client_factory=lambda **_kwargs: httpx.Client(transport=httpx.MockTransport(respond)),
    )
    return service, requests


def add_device(service: WebPushService) -> dict:
    device_id = service.repository.save(ENDPOINT, DEVICE_KEY, DEVICE_AUTH, "安卓手机")
    return service.repository.get(device_id)


def test_encryption_matches_rfc_8291_example() -> None:
    server_key = ec.derive_private_key(
        int.from_bytes(b64url_decode("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw"), "big"), ec.SECP256R1()
    )

    encrypted = encrypt_payload(
        b"When I grow up, I want to be a watermelon",
        DEVICE_KEY,
        DEVICE_AUTH,
        salt=b64url_decode("DGv6ra1nlYgDCS1FRnbzlw"),
        server_key=server_key,
    )

    assert b64url_encode(encrypted) == (
        "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8w"
        "EqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN"
    )


def test_vapid_header_is_signed_for_push_origin() -> None:
    key = ec.generate_private_key(ec.SECP256R1())

    token = vapid_authorization(ENDPOINT, key, now=1000).removeprefix("vapid t=").split(", k=")[0]

    unsigned, signature = token.rsplit(".", 1)
    claims = json.loads(b64url_decode(unsigned.split(".")[1]))
    raw = b64url_decode(signature)
    key.public_key().verify(
        encode_dss_signature(int.from_bytes(raw[:32], "big"), int.from_bytes(raw[32:], "big")),
        unsigned.encode(),
        ec.ECDSA(hashes.SHA256()),
    )
    assert claims["aud"] == "https://push.example.net"
    assert claims["exp"] == 1000 + 12 * 3600


def test_payload_puts_code_first() -> None:
    payload = mail_push_payload({
        "id": 7,
        "source": '"云杉笔记" <no-reply@spruce.example>',
        "address": "info@mail.example",
        "subject": "登录验证码",
        "text": "您的验证码：482913",
    })

    assert payload == {
        "title": "验证码 482913 · 云杉笔记",
        "body": "登录验证码\n发给 info@mail.example",
        "mailId": 7,
        "code": "482913",
    }


def test_key_is_stable_and_send_uses_encrypted_body(tmp_path) -> None:
    service, requests = make_service(tmp_path)
    device = add_device(service)

    assert service.public_key() == service.public_key()
    assert len(b64url_decode(service.public_key())) == 65
    assert service.send(device, {"title": "验证码 482913"})

    request = requests[0]
    assert str(request.url) == ENDPOINT
    assert request.headers["content-encoding"] == "aes128gcm"
    assert request.headers["urgency"] == "high"
    assert b"482913" not in request.content
    assert service.devices()[0]["lastSentAt"]
    assert "endpoint" not in service.devices()[0]


def test_expired_device_is_removed(tmp_path) -> None:
    service, _requests = make_service(tmp_path, status=410)
    device = add_device(service)

    assert service.send(device, {"title": "x"}) is False
    assert service.devices() == []


@pytest.mark.parametrize("kwargs", [{"status": 503}, {"status": 429}, {"error": httpx.ConnectError("down")}])
def test_temporary_failures_keep_device_for_retry(tmp_path, kwargs) -> None:
    service, _requests = make_service(tmp_path, **kwargs)
    device = add_device(service)

    with pytest.raises(PushTemporaryError):
        service.send(device, {"title": "x"})
    assert len(service.devices()) == 1


def test_delivery_retries_after_temporary_failure(tmp_path) -> None:
    service, _requests = make_service(tmp_path)
    service.RETRY_DELAYS = (0,)
    results: list = [PushTemporaryError("down"), True]
    delivered = threading.Event()

    def send(_device, _payload):
        result = results.pop(0)
        if isinstance(result, Exception):
            raise result
        delivered.set()
        return result

    service.send = send
    add_device(service)

    service.notify_mail({"id": 1, "source": "a@example.com", "subject": "x"})

    assert delivered.wait(5)
    service.shutdown()


class RecordingPush:
    def __init__(self, error: Exception | None = None) -> None:
        self.error = error
        self.mail_ids: list[int] = []

    def notify_mail(self, mail: dict) -> None:
        if self.error:
            raise self.error
        self.mail_ids.append(mail["id"])


class Telegram:
    def __init__(self, enabled: bool, error: Exception | None = None) -> None:
        self.enabled = enabled
        self.error = error
        self.sent = 0
        self.bot_token = "token"
        self.chat_id = "chat"
        self.message_format = "html"

    def get_settings(self):
        return self

    def send_message(self, *_args, **_kwargs) -> None:
        if self.error:
            raise self.error
        self.sent += 1


def make_alerts(tmp_path, telegram: Telegram, push: RecordingPush):
    engine = create_settings_engine(f"sqlite:///{tmp_path / 'alerts.db'}")
    repository = MailRepository(engine)
    return repository, MailAlertService(
        telegram_service_value=telegram,
        settings_repository_value=SettingsRepository(engine),
        mail_repository_value=repository,
        push_service_value=push,
    )


def save_mail(repository: MailRepository, provider_id: str = "p-1", **values) -> dict:
    return repository.save_mail({
        "provider_mail_id": provider_id,
        "mailbox_email": "demo@claw.163.com",
        "subject": "普通邮件",
        "raw_json": "{}",
        **values,
    })


@pytest.mark.parametrize("telegram", [Telegram(False), Telegram(True), Telegram(True, RuntimeError("tg down"))])
def test_each_mail_is_pushed_once_regardless_of_telegram(tmp_path, telegram) -> None:
    push = RecordingPush()
    repository, alerts = make_alerts(tmp_path, telegram, push)
    mail = save_mail(repository)

    alerts.notify_new_mail(mail)
    alerts.notify_new_mail(mail)
    alerts.retry_pending_once()

    assert push.mail_ids == [mail["id"]]


@pytest.mark.parametrize("enabled", [True, False])
def test_mail_first_seen_by_retry_loop_is_pushed_once(tmp_path, enabled) -> None:
    push = RecordingPush()
    repository, alerts = make_alerts(tmp_path, Telegram(enabled), push)
    mail = save_mail(repository)

    alerts.retry_pending_once()
    alerts.notify_new_mail(mail)

    assert push.mail_ids == [mail["id"]]


def test_mail_arriving_while_backlog_is_cleared_is_still_pushed(tmp_path) -> None:
    """Telegram 未启用时清理积压，不能把刚入库、还没推送的邮件一起清掉。"""

    arrived: list[dict] = []

    class ArrivingPush(RecordingPush):
        def notify_mail(self, mail) -> None:
            super().notify_mail(mail)
            if not arrived:
                arrived.append(save_mail(repository, "p-2"))

    push = ArrivingPush()
    repository, alerts = make_alerts(tmp_path, Telegram(False), push)
    first = save_mail(repository)

    alerts.retry_pending_once()
    alerts.notify_new_mail(arrived[0])

    assert push.mail_ids == [first["id"], arrived[0]["id"]]


def test_push_failure_does_not_stop_telegram(tmp_path) -> None:
    telegram = Telegram(True)
    repository, alerts = make_alerts(tmp_path, telegram, RecordingPush(RuntimeError("push down")))

    assert alerts.notify_new_mail(save_mail(repository)) == {"sent": True}
    assert telegram.sent == 1


def test_historical_mail_is_not_pushed(tmp_path) -> None:
    push = RecordingPush()
    repository, alerts = make_alerts(tmp_path, Telegram(False), push)
    repository.upsert_mailbox({
        "id": "demo", "connection_id": "conn-1", "provider_mailbox_id": "demo",
        "email": "demo@claw.163.com", "prefix": "demo", "status": "active",
    })
    old = save_mail(repository, "old", connection_id="conn-1", received_at="2020-01-01T00:00:00+00:00")
    new = save_mail(repository, "new", connection_id="conn-1", received_at=datetime.now(timezone.utc).isoformat())

    alerts.notify_new_mail(old)
    alerts.notify_new_mail(new)

    assert push.mail_ids == [new["id"]]


def test_push_api_registers_tests_and_removes_device(test_client, tmp_path, monkeypatch) -> None:
    import app.api.push as push_api

    service, requests = make_service(tmp_path)
    monkeypatch.setattr(push_api, "web_push_service", service)
    body = {"endpoint": ENDPOINT, "keys": {"p256dh": DEVICE_KEY, "auth": DEVICE_AUTH}, "label": "安卓手机"}

    device_id = test_client.post("/api/push/subscriptions", json=body).json()["id"]
    test_client.post("/api/push/subscriptions", json={**body, "label": "新名称"})
    state = test_client.get("/api/push").json()

    assert [(item["id"], item["label"]) for item in state["devices"]] == [(device_id, "新名称")]
    assert state["publicKey"] == service.public_key()
    assert test_client.post(f"/api/push/subscriptions/{device_id}/test").json() == {"success": True}
    assert len(requests) == 1
    assert test_client.delete(f"/api/push/subscriptions/{device_id}").json() == {"success": True}
    assert test_client.get("/api/push").json()["devices"] == []


@pytest.mark.parametrize("change", [
    {"endpoint": "http://push.example.net/x"},
    {"keys": {"p256dh": "bad", "auth": DEVICE_AUTH}},
    {"keys": {"p256dh": DEVICE_KEY, "auth": "c2hvcnQ"}},
])
def test_push_api_rejects_invalid_subscription(test_client, change) -> None:
    body = {"endpoint": ENDPOINT, "keys": {"p256dh": DEVICE_KEY, "auth": DEVICE_AUTH}, **change}

    assert test_client.post("/api/push/subscriptions", json=body).status_code == 422
