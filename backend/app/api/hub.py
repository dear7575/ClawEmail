import logging
from typing import Annotated, Any, Literal

from fastapi import APIRouter, HTTPException
from pydantic import BaseModel, BeforeValidator, Field

from app.services.hub import hub_service
from app.services.komari import KomariError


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


def _run(action) -> Any:
    try:
        return action()
    except LookupError as exc:
        raise HTTPException(status_code=404, detail=str(exc)) from exc
    except ValueError as exc:
        raise HTTPException(status_code=400, detail=str(exc)) from exc
    except KomariError as exc:
        raise HTTPException(status_code=502, detail=str(exc)) from exc


@router.get("/overview")
def get_overview() -> dict[str, Any]:
    """读取全部服务及其节点。"""

    return {"items": hub_service.overview()}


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


@router.put("/services/{service_id}")
def update_service(service_id: str, body: ServiceBody) -> dict[str, Any]:
    """修改服务。"""

    return _run(lambda: hub_service.save(service_id, body.name, body.baseUrl, body.secret))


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
