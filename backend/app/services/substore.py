import threading
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from typing import Any
from urllib.parse import quote, urlsplit

import httpx

from app.services.outside import SLOW_SECONDS, TIMEOUT_SECONDS, LoginRequired, Outside, Rule, ServiceError, issue


# 网页用后台路径代替密码，不能让手机看到；内容里出现时换成这段文字，保存时再换回来。
HIDDEN_PATH = "/{后台路径}"
# 流量来自各个机场，不能查得太勤。
FLOW_SECONDS = 1800
FLOW_WORKERS = 6
LOW_PERCENT = 10
URGENT_PERCENT = 3
EXPIRE_DAYS = 7
SECRET_SETTINGS = {"gistToken": "hasGistToken", "age-secret-key": "hasAgeKey"}
LISTS = {"subs", "collections", "files", "artifacts", "tokens", "archives"}
MESSAGES = {
    "DUPLICATE_KEY": "已经有同名的了，请换一个名称",
    "DUPLICATE_TOKEN": "已经有相同的分享了",
    "DUPLICATE_TAG": "已经有这个标签了",
    "INVALID_NAME": "名称里不能有斜杠",
    "INVALID_ARTIFACT_NAME": "名称只能用字母、数字、点、横线和下划线",
    "INVALID_ARTIFACT_CRON": "定时格式不正确",
    "RESOURCE_NOT_FOUND": "没有找到，可能已被删除",
    "SUBSCRIPTION_NOT_FOUND": "没有找到，可能已被删除",
    "FILE_NOT_FOUND": "没有找到，可能已被删除",
    "ARCHIVE_ENTRY_NOT_FOUND": "没有找到，可能已被删除",
    "RESOURCE_HAS_NO_SOURCE": "还没有选择来源",
    "URL_NOT_ACCESSIBLE": "订阅地址打不开",
    "INVALID_ENV": "这个版本的 Sub-Store 不支持分享",
}


def _rules() -> list[Rule]:
    rules = []
    for path, one, label in (("subs", "sub", "订阅"), ("collections", "collection", "组合订阅"), ("files", "file", "文件"), ("artifacts", "artifact", "同步任务")):
        rules += [
            Rule("GET", path),
            Rule("POST", path, f"新增{label}"),
            # 读取文件要用 wholeFile，file 返回的是处理后的内容。
            Rule("GET", "wholeFile/{name}" if one == "file" else f"{one}/{{name}}"),
            Rule("PATCH", f"{one}/{{name}}", f"修改{label}"),
            # 删除同步任务时会一起删除已上传的文件。
            Rule("DELETE", f"{one}/{{name}}", f"删除{label}", frozenset({"mode"}), slow=one == "artifact"),
            Rule("POST", f"sort/{path}", f"调整{label}顺序"),
        ]
    return [
        *rules,
        Rule("GET", "flows", query=frozenset({"fresh"}), slow=True),
        Rule("GET", "sub/flow/{name}", slow=True),
        *(Rule("POST", f"preview/{kind}", query=frozenset({"target"}), slow=True) for kind in ("sub", "collection", "file")),
        Rule("POST", "utils/node-info", slow=True),
        Rule("GET", "tokens"),
        Rule("POST", "token", "创建分享链接"),
        Rule("DELETE", "token/{name}", "删除分享链接", frozenset({"type", "name", "mode"})),
        Rule("GET", "sync/artifacts", "同步全部任务", slow=True),
        Rule("GET", "sync/artifact/{name}", "执行同步任务", slow=True),
        Rule("GET", "utils/env"),
        Rule("GET", "utils/refresh", "刷新缓存", slow=True),
        Rule("GET", "archives"),
        Rule("POST", "archives/{name}/restore", "恢复归档"),
        Rule("DELETE", "archives/{name}", "彻底删除归档"),
        Rule("GET", "settings", slow=True),
        Rule("PATCH", "settings", "修改设置", slow=True),
        Rule("GET", "logs", query=frozenset({"limit", "keyword", "ignoreCase"})),
        Rule("DELETE", "logs", "清空日志"),
        Rule("GET", "tags"),
        Rule("POST", "tags/rename", "修改标签"),
        Rule("POST", "tags/delete", "删除标签"),
    ]


def _swap(value: Any, old: str, new: str) -> Any:
    """替换内容里所有文字中的 [old]。"""

    if isinstance(value, str):
        return value.replace(old, new)
    if isinstance(value, list):
        return [_swap(item, old, new) for item in value]
    if isinstance(value, dict):
        return {key: _swap(item, old, new) for key, item in value.items()}
    return value


def _node(proxy: Any) -> dict[str, Any]:
    # 节点里有密码，App 只需要这几项。
    keys = ("name", "type", "server", "port", "network", "tls", "udp")
    return {key: proxy[key] for key in keys if key in proxy} if isinstance(proxy, dict) else {"name": str(proxy)}


def _whole(value: Any) -> int:
    return max(0, int(value)) if isinstance(value, (int, float)) and value == value and abs(value) != float("inf") else 0


def size_text(value: float) -> str:
    """把字节数写成“12.5 GB”。"""

    for unit in ("B", "KB", "MB", "GB"):
        if value < 1024:
            return f"{value:.4g} {unit}"
        value /= 1024
    return f"{value:.4g} TB"


class SubStoreClient(Outside):
    """通过 Sub-Store 网页使用的接口管理订阅。"""

    kind = "substore"
    label = "Sub-Store"
    RULES = _rules()
    # 流量结果在各次请求之间共用。
    flows: dict[tuple[str, str], tuple[float, dict[str, Any]]] = {}
    flow_lock = threading.Lock()

    # ---------- 登录 ----------

    def sign_in(self, form: dict[str, str]) -> None:
        """验证后台地址；路径相当于密码，只存在服务器上。"""

        target = urlsplit(self.base_url)
        path = target.path.rstrip("/")
        # 只改链接域名时不用再填一次后台路径。
        if not path and self.previous.get("base_url") == self.base_url:
            path = self.previous.get("path") or ""
        self.base_url = f"{target.scheme}://{target.netloc}"
        self.secret = {"path": path, "method": "address"}
        try:
            env = self._call("GET", "utils/env")
        except (LoginRequired, ServiceError) as exc:
            if isinstance(exc, LoginRequired) or "不是" in str(exc):
                raise ServiceError("没有找到 Sub-Store 后台，请填写带后台路径的完整地址") from exc
            raise
        if not isinstance(env, dict) or "backend" not in env:
            raise ServiceError("没有找到 Sub-Store 后台，请填写带后台路径的完整地址")
        self.remember({**self.secret, "share": form.get("share") or ""})

    # ---------- 请求 ----------

    def _call(self, method: str, path: str, body: Any = None, query: dict[str, str] | None = None, timeout: float = TIMEOUT_SECONDS) -> Any:
        options: dict[str, Any] = {"params": query} if query else {}
        if body is not None:
            options["json"] = body
        response = self.http(method, f"{self.secret.get('path') or ''}/api/{path}", timeout, **options)
        return self._read(response)

    def _read(self, response: httpx.Response) -> Any:
        try:
            content = response.json()
        except ValueError as exc:
            # 路径不对时返回的是网页，或只有一句 404。
            raise LoginRequired("后台地址已失效，请重新填写") from exc
        if not isinstance(content, dict) or "status" not in content:
            raise ServiceError("这个地址返回的不是 Sub-Store 的内容")
        if content["status"] == "success":
            return content.get("data")
        error = content.get("error") if isinstance(content.get("error"), dict) else {}
        text = MESSAGES.get(str(error.get("code")))
        if not text:
            detail = str(error.get("details") or error.get("message") or "操作失败")
            text = self._hide(detail.removeprefix("Reason: "))[:300]
        raise ServiceError(text)

    def _hide(self, value: Any) -> Any:
        path = self.secret.get("path") or ""
        return _swap(value, path, HIDDEN_PATH) if len(path) > 1 else value

    def send(self, rule: Rule, segments: list[str], query: dict[str, str], body: Any) -> Any:
        """执行一次 App 发来的请求。"""

        if rule.path == "flows":
            return self.all_flows(self._list("subs"), fresh=query.get("fresh") == "true")
        if rule.path == "sub/flow/{name}":
            return self.flow(segments[-1], fresh=True)
        if self.secret.get("path"):
            body = _swap(body, HIDDEN_PATH, self.secret["path"])
        if rule.path == "settings" and isinstance(body, dict):
            body = {key: value for key, value in body.items() if key not in SECRET_SETTINGS.values()}
        found = self._call(rule.method, self.join(segments), body, query, SLOW_SECONDS if rule.slow else TIMEOUT_SECONDS)
        if rule.path.startswith("sort/"):
            return None
        if rule.method == "GET" and rule.path in LISTS:
            # 从来没有添加过时返回的是空对象。
            found = found if isinstance(found, list) else []
        if rule.path == "settings" and isinstance(found, dict):
            shown = {name: bool(found.get(key)) for key, name in SECRET_SETTINGS.items()}
            found = {key: value for key, value in found.items() if key not in SECRET_SETTINGS} | shown
        if rule.path in {"preview/sub", "preview/collection"} and isinstance(found, dict):
            found = {key: [_node(item) for item in found.get(key) or []] for key in ("original", "processed")}
        if rule.path == "utils/env" and isinstance(found, dict):
            found = {key: found.get(key) for key in ("version", "backend", "feature")}
        if rule.path in {"sub/{name}"} and rule.method in {"PATCH", "DELETE"}:
            self._forget(segments[-1])
        return self._hide(found)

    def _list(self, path: str) -> list[dict[str, Any]]:
        found = self._call("GET", path)
        return found if isinstance(found, list) else []

    def guard(self, rule: Rule, segments: list[str], body: Any, hosts: set[str]) -> str:
        """返回操作对象的名称，用于操作记录。"""

        if segments[0] == "token":
            # 分享的 Token 不能出现在记录里。
            return str((body.get("payload") or {}).get("name") or "") if isinstance(body, dict) else ""
        if segments[0] == "archives":
            entry = self._call("GET", self.join(segments[:2]))
            return str((entry.get("snapshot") or {}).get("name") or "") if isinstance(entry, dict) else ""
        if len(segments) > 1 and segments[0] in {"sub", "collection", "file", "artifact"}:
            return segments[1]
        if segments[0] == "sync" and len(segments) > 2:
            return segments[2]
        if segments[0] == "tags" and isinstance(body, dict):
            return str(body.get("from") or "、".join(body.get("tags") or []))
        return str(body.get("name") or "") if isinstance(body, dict) else ""

    # ---------- 流量 ----------

    def _key(self, name: str) -> tuple[str, str]:
        return f"{self.base_url}{self.secret.get('path') or ''}", name

    def _forget(self, name: str) -> None:
        with self.flow_lock:
            self.flows.pop(self._key(name), None)

    def flow(self, name: str, fresh: bool = False) -> dict[str, Any]:
        """读取一条订阅的流量；没有流量信息时 none 为真，失败时有 error。"""

        key = self._key(name)
        with self.flow_lock:
            cached = self.flows.get(key)
        if cached and not fresh and time.monotonic() - cached[0] < FLOW_SECONDS:
            return cached[1]
        try:
            response = self.http("GET", f"{self.secret.get('path') or ''}/api/sub/flow/{quote(name, safe='')}", 30)
            content = self.parse(response)
            if content.get("status") != "success":
                code = (content.get("error") or {}).get("code")
                found: dict[str, Any] = {"none": True} if code == "NO_FLOW_INFO" else {"error": MESSAGES.get(code) or "读取流量失败"}
            else:
                found = self._flow(content.get("data") or {})
        except ServiceError as exc:
            found = {"error": str(exc)}
        if "error" in found and cached and "error" not in cached[1] and not fresh:
            # 机场偶尔打不开时沿用上次的结果，避免恢复后重复提醒。
            found = cached[1]
        with self.flow_lock:
            self.flows[key] = (time.monotonic(), found)
        return found

    @staticmethod
    def _flow(data: dict[str, Any]) -> dict[str, Any]:
        usage = data.get("usage") or {}
        total = _whole(data.get("total"))
        return {
            "upload": _whole(usage.get("upload")), "download": _whole(usage.get("download")), "total": total,
            "expires": _whole(data.get("expires")) or None, "resetDays": data.get("remainingDays"),
            "plan": str(data.get("planName") or ""), "site": str(data.get("appUrl") or ""),
        } if total or data.get("expires") else {"none": True}

    def all_flows(self, subs: list[dict[str, Any]], fresh: bool = False) -> dict[str, dict[str, Any]]:
        """同时读取全部订阅的流量。"""

        def wanted(sub: dict[str, Any]) -> bool:
            local = sub.get("source") == "local" and sub.get("mergeSources") not in {"localFirst", "remoteFirst"}
            return not sub.get("noFlow") and not (local and not sub.get("subUserinfo"))

        names = [str(sub["name"]) for sub in subs if sub.get("name") and wanted(sub)]
        with ThreadPoolExecutor(max_workers=FLOW_WORKERS) as executor:
            return dict(zip(names, executor.map(lambda name: self.flow(name, fresh), names), strict=True))

    # ---------- 概况 ----------

    def overview(self) -> dict[str, Any]:
        """统计订阅数量，找出流量快用完和快到期的。"""

        with ThreadPoolExecutor(max_workers=4) as executor:
            lists = dict(zip(("subs", "collections", "files", "artifacts"), executor.map(self._list, ("subs", "collections", "files", "artifacts")), strict=True))
        parts = [f"{len(lists['subs'])} 条订阅"]
        if lists["collections"]:
            parts.append(f"{len(lists['collections'])} 个组合")
        issues = []
        flows = self.all_flows(lists["subs"])
        for sub in lists["subs"]:
            flow = flows.get(str(sub.get("name"))) or {}
            issues += self._flow_issues(str(sub["name"]), str(sub.get("displayName") or sub["name"]), flow)
        return {"summary": " · ".join(parts), "issues": issues, "counts": {key: len(value) for key, value in lists.items()}}

    @staticmethod
    def _flow_issues(name: str, title: str, flow: dict[str, Any]) -> list[dict[str, Any]]:
        found = []
        target = f"sub/{name}"
        now = datetime.now(timezone.utc).timestamp()
        expires = flow.get("expires")
        if expires:
            days = int((expires - now) // 86400)
            if days < EXPIRE_DAYS:
                stage = "expired" if days < 0 else "urgent" if days <= 1 else "soon"
                text = "已经到期" if days < 0 else "今天到期" if days == 0 else f"{days} 天后到期"
                found.append(issue(f"expire-{name}-{expires}-{stage}", f"{title} {text}", "续费后会自动更新", target, stage != "soon"))
        total = flow.get("total") or 0
        # 已经到期的不再提醒流量。
        if total and not (expires and expires < now):
            left = max(0, total - flow["upload"] - flow["download"])
            percent = left * 100 / total
            if percent < LOW_PERCENT:
                stage = "out" if not left else "urgent" if percent < URGENT_PERCENT else "low"
                text = "流量已用完" if not left else f"流量只剩 {percent:.0f}%" if percent >= 1 else "流量快用完了"
                reset = flow.get("resetDays")
                note = f"还剩 {size_text(left)}，共 {size_text(total)}" + (f"，{reset} 天后重置" if isinstance(reset, int) else "")
                found.append(issue(f"flow-{name}-{stage}", f"{title} {text}", note, target, stage != "low"))
        return found
