import json
import logging
from typing import Annotated, Any, Literal
from urllib.parse import unquote, urlsplit

from fastapi import APIRouter, HTTPException, Request, Response
from fastapi.concurrency import run_in_threadpool
from pydantic import BaseModel, BeforeValidator, Field

from app.api.mails import attachment_disposition
from app.core.credentials import encryption_enabled
from app.services.hub import hub_service
from app.services.outside import LoginRequired, ServiceError


router = APIRouter(prefix="/api/hub", tags=["hub"])
logger = logging.getLogger(__name__)
# 网址里的参数是文字，要先转成数字才能与固定取值比较。
HistoryHours = Annotated[Literal[1, 24, 168], BeforeValidator(int)]


class ServiceTest(BaseModel):
    """验证服务能否连接的请求。"""

    baseUrl: str = Field(min_length=1, max_length=500)
    secret: str = Field(default="", max_length=500)


class ServiceBody(BaseModel):
    """添加或修改服务的请求；修改时不带 secret 表示保留原来的。"""

    kind: Literal["komari"] = "komari"
    name: str = Field(min_length=1, max_length=40)
    baseUrl: str = Field(min_length=1, max_length=500)
    secret: str | None = Field(default=None, max_length=500)


class ServiceLogin(BaseModel):
    """用账号或密钥登录服务的请求；带 id 表示重新登录已有的服务。"""

    id: str | None = Field(default=None, max_length=40)
    kind: Literal["npm", "substore", "renewlet", "mailpit", "komari"]
    name: str = Field(min_length=1, max_length=40)
    baseUrl: str = Field(min_length=1, max_length=500)
    account: str = Field(default="", max_length=254)
    password: str = Field(default="", max_length=200)
    token: str = Field(default="", max_length=4000)
    shareUrl: str = Field(default="", max_length=500)


class ServiceState(BaseModel):
    """启用或停用服务。"""

    enabled: bool


class ServiceCode(BaseModel):
    """两步验证的验证码。"""

    code: str = Field(min_length=6, max_length=40)


# 上传证书等内容的大小上限。
MAX_BODY_BYTES = 1024 * 1024


def _run(action) -> Any:
    try:
        return action()
    except LookupError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except LoginRequired as exc:
        # 不能用 401，App 会当成自己的密码不正确。
        raise HTTPException(status_code=409, detail=str(exc)) from exc
    except ServiceError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc


@router.get("/overview")
def get_overview(fresh: bool = False) -> dict[str, Any]:
    """读取全部服务及其状态；encryption 表示能否保存账号登录信息。"""

    return {"items": hub_service.overview(fresh), "encryption": encryption_enabled()}


@router.get("/services")
def list_services() -> dict[str, Any]:
    """列出接入的服务，不连接它们。"""

    return {"items": [hub_service.public(service) for service in hub_service.repository.services()]}


@router.post("/services/test")
def test_service(body: ServiceTest) -> dict[str, int]:
    """验证地址和密钥。"""

    return {"nodes": _run(lambda: hub_service.test(body.baseUrl, body.secret))}


@router.post("/services")
def add_service(body: ServiceBody) -> dict[str, Any]:
    """添加服务。"""

    return _run(lambda: hub_service.save(None, body.name, body.baseUrl, body.secret))


@router.post("/services/login")
def login_service(body: ServiceLogin) -> dict[str, Any]:
    """登录并保存服务；开启了两步验证时返回 ticket。"""

    form = {"account": body.account, "password": body.password, "token": body.token, "share": body.shareUrl}
    return _run(lambda: hub_service.login(body.id, body.kind, body.name, body.baseUrl, form))


@router.post("/services/login/{ticket}")
def enter_service_code(ticket: str, body: ServiceCode) -> dict[str, Any]:
    """提交两步验证码。"""

    return _run(lambda: hub_service.enter_code(ticket, body.code))


@router.get("/jobs/{job_id}")
def get_job(job_id: str) -> dict[str, Any]:
    """读取较慢操作的结果；还没完成时返回 job。"""

    return _run(lambda: hub_service.jobs.result(job_id))


@router.put("/services/{service_id}")
def update_service(service_id: str, body: ServiceBody) -> dict[str, Any]:
    """修改服务。"""

    return _run(lambda: hub_service.save(service_id, body.name, body.baseUrl, body.secret))


@router.patch("/services/{service_id}")
def enable_service(service_id: str, body: ServiceState) -> dict[str, Any]:
    """启用或停用服务；停用后不读取也不提醒，登录信息保留。"""

    return _run(lambda: hub_service.enable(service_id, body.enabled))


@router.delete("/services/{service_id}")
def delete_service(service_id: str) -> dict[str, bool]:
    """移除服务。"""

    hub_service.delete(service_id)
    logger.info("服务已移除：id=%s", service_id)
    return {"success": True}


@router.get("/services/{service_id}/nodes/{node_id}/history")
def get_node_history(service_id: str, node_id: str, hours: HistoryHours = 24) -> dict[str, Any]:
    """读取节点的历史数据。"""

    return _run(lambda: hub_service.history(service_id, node_id, hours))


@router.get("/services/{service_id}/actions")
def list_actions(service_id: str) -> dict[str, Any]:
    """读取在 App 里做过的修改操作。"""

    return {"items": [
        {"id": row["id"], "action": row["action"], "target": row["target"], "error": row["error"], "createdAt": row["created_at"]}
        for row in hub_service.repository.actions(service_id)
    ]}


def _hosts(request: Request) -> set[str]:
    """App 连接服务器时使用的域名。"""

    values = [request.headers.get("host") or "", *(request.headers.get("x-forwarded-host") or "").split(",")]
    return {host.lower() for value in values if (host := urlsplit(f"//{value.strip()}").hostname)}


@router.get("/services/{service_id}/files/{message_id}/{part}")
def download_file(service_id: str, message_id: str, part: str) -> Response:
    """下载邮件附件；一律当作文件保存，不在浏览器里打开。"""

    name, content = _run(lambda: hub_service.file(service_id, message_id, part))
    return Response(content, media_type="application/octet-stream", headers={
        "content-disposition": attachment_disposition(name), "x-content-type-options": "nosniff",
    })


@router.api_route("/services/{service_id}/api/{path:path}", methods=["GET", "POST", "PUT", "PATCH", "DELETE"])
async def call_service(service_id: str, path: str, request: Request) -> dict[str, Any]:
    """通过保存的登录信息调用服务的接口，只允许事先列出的操作。"""

    # 名称里可能有斜杠，要用未解码的路径来分段。
    raw = (request.scope.get("raw_path") or b"").decode("ascii", "ignore").split("?")[0]
    marker = f"/services/{service_id}/api/"
    segments = [unquote(part) for part in (raw.split(marker, 1)[1] if marker in raw else path).split("/")]
    content = bytearray()
    async for chunk in request.stream():
        content += chunk
        if len(content) > MAX_BODY_BYTES:
            raise HTTPException(status_code=413, detail="提交的内容太大")
    try:
        body = json.loads(content) if content else None
    except ValueError as exc:
        raise HTTPException(status_code=400, detail="提交的内容格式不正确") from exc
    query, hosts = dict(request.query_params), _hosts(request)
    return await run_in_threadpool(_run, lambda: hub_service.send(service_id, request.method, segments, query, body, hosts))
