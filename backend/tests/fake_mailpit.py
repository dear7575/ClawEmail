import base64
import json
import re
from datetime import datetime, timedelta, timezone
from email.message import EmailMessage

import httpx

from app.services.mailpit import MailpitClient


ACCOUNT, PASSWORD = "viewer", "pit-secret"


class FakeMailpit:
    """按 Mailpit 1.31 的源码模拟：读取一封会标为已读，不带编号的删除会清空全部。"""

    def __init__(self) -> None:
        self.locked = False
        self.password = PASSWORD
        self.broken = 0
        self.requests: list[tuple[str, str]] = []
        self.mails: list[dict] = []
        self.now = datetime.now(timezone.utc)

    def add(self, mail_id: str, to: list[str], subject: str, text: str = "", minutes: float = 0, sender: str = "noreply@example.com", name: str = "",
            read: bool = False, html: str = "", files: list[dict] | None = None, bcc: list[str] | None = None) -> dict:
        """收到一封邮件；[minutes] 为多少分钟以前。"""

        at = (self.now - timedelta(minutes=minutes)).isoformat().replace("+00:00", "123Z")
        mail = {"ID": mail_id, "From": {"Name": name, "Address": sender}, "To": [{"Name": "", "Address": one} for one in to], "Cc": [],
                "Bcc": [{"Name": "", "Address": one} for one in bcc or []], "Subject": subject, "Text": text, "HTML": html, "Read": read, "Created": at, "Files": files or []}
        self.mails.insert(0, mail)
        self.mails.sort(key=lambda one: one["Created"], reverse=True)
        return mail

    def client(self, base_url: str, secret: dict | None = None, save=lambda _secret: None) -> MailpitClient:
        return MailpitClient(base_url, secret, save, lambda **kwargs: httpx.Client(transport=httpx.MockTransport(self.respond), **kwargs))

    def find(self, mail_id: str) -> dict | None:
        return next((one for one in self.mails if one["ID"] == mail_id), None)

    @staticmethod
    def summary(mail: dict) -> dict:
        body = mail["Text"] or re.sub("<[^>]+>", " ", mail["HTML"])
        return {**{key: value for key, value in mail.items() if key not in {"Text", "HTML", "Files"}}, "Attachments": len(mail["Files"]), "Snippet": " ".join(body.split())[:250]}

    def listing(self, found: list[dict], request: httpx.Request) -> httpx.Response:
        start, limit = int(request.url.params.get("start", 0)), int(request.url.params.get("limit", 50))
        return httpx.Response(200, json={
            "total": len(self.mails), "unread": sum(not one["Read"] for one in self.mails), "messages_count": len(found), "start": start, "tags": [],
            "messages": [self.summary(one) for one in found[start:start + limit]],
        })

    def respond(self, request: httpx.Request) -> httpx.Response:
        path = request.url.path.removeprefix("/api/v1/")
        self.requests.append((request.method, path))
        if self.broken:
            return httpx.Response(self.broken, text="broken")
        if self.locked:
            wanted = base64.b64encode(f"{ACCOUNT}:{self.password}".encode()).decode()
            if request.headers.get("authorization") != f"Basic {wanted}":
                return httpx.Response(401, text="Unauthorised.\n")
        body = json.loads(request.content) if request.content else {}
        if path == "info":
            return httpx.Response(200, json={"Version": "v1.31.0", "Messages": len(self.mails), "Unread": 0})
        if path == "messages" and request.method == "GET":
            return self.listing(self.mails, request)
        if path == "messages" and request.method == "PUT":
            for mail in self.mails:
                if not body.get("IDs") or mail["ID"] in body["IDs"]:
                    mail["Read"] = body["Read"]
            return httpx.Response(200, text="ok")
        if path == "messages" and request.method == "DELETE":
            self.mails = [mail for mail in self.mails if body.get("IDs") and mail["ID"] not in body["IDs"]]
            return httpx.Response(200, text="ok")
        if path == "search":
            words = request.url.params["query"].split()
            found = [mail for mail in self.mails if all(
                not mail["Read"] if word == "is:unread" else word.lower() in json.dumps(self.summary(mail), ensure_ascii=False).lower() for word in words)]
            return self.listing(found, request)
        parts = path.split("/")
        mail = self.find(parts[1]) if parts[0] == "message" and len(parts) > 1 else None
        if not mail:
            return httpx.Response(404, text="Error: message not found")
        if len(parts) == 2:
            mail["Read"] = True
            files = [{**{key: value for key, value in one.items() if key != "content"}, "Size": len(one["content"])} for one in mail["Files"]]
            return httpx.Response(200, json={**{key: value for key, value in mail.items() if key not in {"Read", "Created", "Files"}}, "Date": mail["Created"],
                                             "Inline": [one for one in files if one.get("ContentID")], "Attachments": [one for one in files if not one.get("ContentID")]})
        if parts[2] == "raw":
            message = EmailMessage()
            message["Subject"] = mail["Subject"]
            message.set_content(mail["Text"])
            if mail["HTML"]:
                message.add_alternative(mail["HTML"], subtype="html")
            return httpx.Response(200, content=message.as_bytes())
        part = next((one for one in mail["Files"] if one["PartID"] == parts[3]), None)
        if not part:
            return httpx.Response(404, text="Error: message not found")
        return httpx.Response(200, content=part["content"], headers={"content-type": part["ContentType"], "content-disposition": 'attachment; filename="%E6%8A%A5%E8%A1%A8.pdf"'})
