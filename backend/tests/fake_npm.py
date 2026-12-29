import json
from datetime import datetime, timedelta, timezone

import httpx

from app.services.npm import NpmClient


def _date(days: float) -> str:
    return (datetime.now(timezone.utc) + timedelta(days=days)).strftime("%Y-%m-%dT%H:%M:%S.000Z")


def _site(site_id: int, domain: str, port: int, cert: int = 0, enabled: bool = True, error: str | None = None) -> dict:
    return {
        "id": site_id, "domain_names": [domain], "forward_scheme": "http", "forward_host": "172.17.0.1", "forward_port": port,
        "certificate_id": cert, "access_list_id": 0, "ssl_forced": bool(cert), "enabled": enabled, "locations": [],
        "meta": {"nginx_online": error is None, "nginx_err": error},
    }


class FakeNpm:
    """按官方源码的返回格式模拟 Nginx Proxy Manager。"""

    def __init__(self, two_factor: bool = False) -> None:
        self.two_factor = two_factor
        self.password = "correct-horse"
        self.valid: set[str] = set()
        self.issued = 0
        self.requests: list[tuple[str, str]] = []
        self.bodies: list[bytes] = []
        self.down = False
        self.minor = 14
        self.data: dict[str, list[dict]] = {
            "proxy-hosts": [
                _site(1, "app.example.com", 3000, 1), _site(2, "blog.example.com", 8080, 1),
                _site(3, "old.example.com", 9000, enabled=False),
            ],
            "redirection-hosts": [], "dead-hosts": [],
            "streams": [{"id": 1, "incoming_port": 2222, "forwarding_host": "10.0.0.2", "forwarding_port": 22, "enabled": True, "meta": {}}],
            "certificates": [
                {"id": 1, "provider": "letsencrypt", "nice_name": "example.com", "domain_names": ["*.example.com"], "expires_on": _date(60),
                 "meta": {"dns_challenge": True, "dns_provider": "cloudflare", "dns_provider_credentials": "dns-secret"}},
                {"id": 2, "provider": "other", "nice_name": "未使用", "domain_names": [], "expires_on": _date(2),
                 "meta": {"certificate": "PEM-TEXT", "certificate_key": "KEY-TEXT"}},
            ],
            "access-lists": [{"id": 1, "name": "家里", "items": [{"username": "me", "password": "", "hint": "a****"}], "clients": []}],
        }

    def expire_certificate(self, days: float) -> None:
        self.data["certificates"][0]["expires_on"] = _date(days)

    def client(self, base_url: str, secret: dict | None = None, save=lambda _secret: None) -> NpmClient:
        return NpmClient(base_url, secret, save, lambda **kwargs: httpx.Client(transport=httpx.MockTransport(self.respond), **kwargs))

    def _token(self) -> str:
        self.issued += 1
        token = f"npm-token-{self.issued}"
        self.valid.add(token)
        return token

    @staticmethod
    def _error(status: int, message: str) -> httpx.Response:
        return httpx.Response(status, json={"error": {"code": status, "message": message}})

    def respond(self, request: httpx.Request) -> httpx.Response:
        if self.down:
            raise httpx.ConnectError("refused", request=request)
        method, path = request.method, request.url.path.removeprefix("/api/")
        self.requests.append((method, path))
        self.bodies.append(request.content)
        if path == "":
            return httpx.Response(200, json={"status": "OK", "version": {"major": 2, "minor": self.minor, "revision": 0}})
        if path == "tokens" and method == "POST":
            body = json.loads(request.content)
            if body != {"identity": "me@example.com", "secret": self.password}:
                return self._error(400, "Invalid email or password")
            if self.two_factor:
                return httpx.Response(200, json={"requires_2fa": True, "challenge_token": "challenge-1"})
            return httpx.Response(200, json={"token": self._token(), "expires": _date(1)})
        if path == "tokens/2fa":
            body = json.loads(request.content)
            if body != {"challenge_token": "challenge-1", "code": "123456"}:
                return self._error(400, "Invalid verification code")
            return httpx.Response(200, json={"token": self._token(), "expires": _date(1)})
        if request.headers.get("authorization", "").removeprefix("Bearer ") not in self.valid:
            return self._error(400, "Token has expired")
        if path == "tokens":
            assert request.url.params["expiry"] == "30d"
            return httpx.Response(200, json={"token": self._token(), "expires": _date(30)})
        if path == "users/me":
            return httpx.Response(200, json={"id": 7, "email": "me@example.com", "name": "Me", "roles": ["admin"]})
        if path == "users/7/auth":
            self.password = json.loads(request.content)["secret"]
            self.valid.clear()
            return httpx.Response(200, json=True)
        parts = path.split("/")
        items = self.data.get(parts[1], []) if parts[0] == "nginx" and len(parts) > 1 else []
        if len(parts) == 2 and method == "GET":
            return httpx.Response(200, json=items)
        if len(parts) == 2:
            created = {"id": 99, "enabled": True, "meta": {}, **json.loads(request.content)}
            items.append(created)
            return httpx.Response(201, json=created)
        item = next((item for item in items if str(item["id"]) == parts[2]), None)
        if not item:
            return self._error(404, f"Not Found - {parts[2]}")
        if len(parts) == 4:
            if parts[3] in {"enable", "disable"}:
                item["enabled"] = parts[3] == "enable"
            return httpx.Response(200, json=True)
        if method == "DELETE":
            items.remove(item)
            return httpx.Response(200, json=True)
        if method == "PUT":
            item.update(json.loads(request.content))
        return httpx.Response(200, json=item)
