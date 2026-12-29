import logging
import sys
import time
from contextlib import asynccontextmanager
from pathlib import Path


if __package__ in {None, ""}:
    backend_root = Path(__file__).resolve().parents[1]
    if str(backend_root) not in sys.path:
        sys.path.insert(0, str(backend_root))

from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import JSONResponse
from pydantic import ValidationError

from app.api.claw_auth import router as claw_auth_router
from app.api.duck import router as duck_router
from app.api.events import router as events_router
from app.api.health import router as health_router
from app.api.hub import router as hub_router
from app.api.inbucket import router as inbucket_router
from app.api.mailboxes import router as mailboxes_router
from app.api.mails import router as mails_router
from app.api.notices import is_inbound, router as notices_router, safe_path
from app.api.push import router as push_router
from app.api.send import router as send_router
from app.api.system import router as system_router
from app.api.telegram import router as telegram_router
from app.core.auth_guard import LoginRateLimiter, password_matches, require_secure_admin_password
from app.core.config import get_settings
from app.core.logging import configure_logging
from app.db.credential_migration import prepare_stored_credentials
from app.db.settings_repository import settings_repository
from app.services.claw_auth import claw_auth_service
from app.services.hub import hub_monitor
from app.services.inbucket import InbucketMonitor, inbucket_settings_service
from app.services.mail_alerts import mail_alert_service
from app.services.mails import mail_service
from app.services.inbox_sync_scheduler import inbox_sync_scheduler
from app.services.mailpit_monitor import mailpit_monitor
from app.services.notices import notice_service
from app.services.web_push import web_push_service


settings = get_settings()
configure_logging(settings.log_level)
logger = logging.getLogger("app.main")
inbucket_monitor = InbucketMonitor(mail_service.receive_inbucket_event)


@asynccontextmanager
async def lifespan(_app: FastAPI):
    """管理 API 进程级后台任务生命周期。"""

    try:
        require_secure_admin_password(settings.admin_password)
        prepare_stored_credentials(settings_repository.engine)
    except RuntimeError as exc:
        logger.error("启动失败：%s", exc)
        raise
    web_push_service.start()
    claw_auth_service.restore_listeners()
    inbox_sync_scheduler.start()
    inbucket_monitor.start()
    mail_alert_service.start()
    notice_service.start()
    hub_monitor.start()
    mailpit_monitor.start()
    try:
        yield
    finally:
        mailpit_monitor.shutdown()
        hub_monitor.shutdown()
        notice_service.shutdown()
        mail_alert_service.shutdown()
        inbucket_monitor.shutdown()
        inbox_sync_scheduler.shutdown()
        web_push_service.shutdown()


def create_app() -> FastAPI:
    """创建 FastAPI 应用并注册路由、中间件和异常处理器。"""

    app = FastAPI(title=settings.app_name, lifespan=lifespan)
    login_limiter = LoginRateLimiter()
    app.state.login_limiter = login_limiter
    app.include_router(health_router)
    app.include_router(inbucket_router)
    app.include_router(system_router)
    app.include_router(duck_router)
    app.include_router(telegram_router)
    app.include_router(push_router)
    app.include_router(hub_router)
    app.include_router(notices_router)
    app.include_router(events_router)
    app.include_router(claw_auth_router)
    app.include_router(mailboxes_router)
    app.include_router(mails_router)
    app.include_router(send_router)

    @app.middleware("http")
    async def admin_authentication(request: Request, call_next):
        """对 /api/ 路径执行后台密码校验。"""

        is_telegram_webhook = request.url.path == "/api/telegram/webhook"
        if request.url.path.startswith("/api/") and not is_telegram_webhook and not is_inbound(request.url.path):
            header_password = request.headers.get("x-admin-password")
            query_password = request.query_params.get("token")
            # 经 Next.js 转发时对端恒为本机，来源取自 X-Forwarded-For；该头可伪造，由限流器的全局上限兜底。
            forwarded_for = request.headers.get("x-forwarded-for", "").split(",")[0].strip()[:64]
            client_key = forwarded_for or (request.client.host if request.client else "unknown")
            has_password = bool(header_password or query_password)
            if has_password and login_limiter.is_blocked(client_key):
                logger.warning("%s %s -> 429 too many failed logins", request.method, request.url.path)
                return JSONResponse(
                    status_code=429,
                    content={"error": "密码错误次数过多，请 5 分钟后再试"},
                    headers={"retry-after": str(login_limiter.WINDOW_SECONDS)},
                )
            if password_matches(header_password, settings.admin_password) or password_matches(
                query_password, settings.admin_password
            ):
                login_limiter.record_success(client_key)
            else:
                if has_password:
                    login_limiter.record_failure(client_key)
                logger.warning("%s %s -> 401 unauthorized", request.method, request.url.path)
                return JSONResponse(status_code=401, content={"error": "unauthorized"})
        return await call_next(request)

    @app.middleware("http")
    async def request_logging(request: Request, call_next):
        """记录请求入口、响应状态和耗时。"""

        started_at = time.perf_counter()
        path = safe_path(request.url.path)
        logger.info("%s %s <- incoming", request.method, path)
        response = await call_next(request)
        elapsed_ms = (time.perf_counter() - started_at) * 1000
        logger.info("%s %s -> %s %.2fms", request.method, path, response.status_code, elapsed_ms)
        return response

    @app.exception_handler(ValidationError)
    async def validation_error_handler(_request: Request, exc: ValidationError):
        """将 Pydantic 校验错误转换为统一 400 响应。"""

        logger.warning("validation error: %s", exc)
        return JSONResponse(
            status_code=400,
            content={"error": "invalid input", "details": exc.errors()}
        )

    @app.exception_handler(HTTPException)
    async def http_error_handler(_request: Request, exc: HTTPException):
        """将 FastAPI HTTPException 转换为统一错误响应。"""

        logger.warning("http error: %s", exc.detail)
        return JSONResponse(
            status_code=exc.status_code,
            content={"error": exc.detail}
        )

    @app.exception_handler(ValueError)
    async def value_error_handler(_request: Request, exc: ValueError):
        """将业务参数错误转换为 JSON 响应。"""

        logger.warning("value error: %s", exc)
        return JSONResponse(
            status_code=500,
            content={"error": str(exc)}
        )

    @app.exception_handler(RuntimeError)
    async def runtime_error_handler(_request: Request, exc: RuntimeError):
        """将外部服务或运行时失败转换为 JSON 响应。"""

        logger.error("runtime error: %s", exc)
        return JSONResponse(
            status_code=500,
            content={"error": str(exc)}
        )

    @app.exception_handler(Exception)
    async def unhandled_error_handler(_request: Request, exc: Exception):
        """兜底捕获未处理异常，避免返回非结构化错误。"""

        logger.exception("unhandled error: %s", exc)
        return JSONResponse(
            status_code=500,
            content={"error": str(exc)}
        )

    return app


app = create_app()


def run_server() -> None:
    """从 IDE 或 python app/main.py 直接启动 FastAPI 开发服务器。"""

    import uvicorn

    logger.info("启动 ClawEmail API：host=%s port=%s", settings.host, settings.port)
    uvicorn.run(
        app,
        host=settings.host,
        port=settings.port,
        log_config=None,
        access_log=False,
    )


if __name__ == "__main__":
    run_server()
