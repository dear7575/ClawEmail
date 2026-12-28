"""模拟 SSH 登录提醒机器人：菜单、二次确认和 ticket 轮换都与真实脚本一致，数据是编的。

单独运行可以连到正在运行的服务：python tests/ssh_bot.py http://127.0.0.1:8000/api/tg <Token> <Chat ID>
"""

import asyncio
import json
import sys
from typing import Any

import httpx


KEY = "SHA256:AbCdEfGh1234IjKlMnOp5678QrStUvWx90YzAbCdEfG"
HOME = [
    [("🛡 安全状态", "security"), ("🖥 在线终端", "online")], [("📱 已登记设备", "devices"), ("🔑 密钥指纹", "keys")],
    [("⏳ 待登记", "pending"), ("➖ 取消登记", "remove")], [("🕘 登录历史", "history"), ("🔄 刷新概览", "refresh_start")],
    [("💾 磁盘状态", "disk"), ("🗄 异地备份", "backup")],
]


def table(title: str, *rows: tuple[str, str], code: str = "") -> str:
    """一个区块：小标题、两列表格，下面可以再带一行指纹。"""

    cells = "".join(f'<tr><td>{"└" if index == len(rows) - 1 else "├"} {name}</td><td align="left">{value}</td></tr>'
                    for index, (name, value) in enumerate(rows))
    return f"<p><b>{title}</b></p><table compact striped>{cells}</table>" + (f"<p><code>{code}</code></p>" if code else "")


def layout(title: str, subtitle: str, *parts: str, note: str = "") -> str:
    """页面外框。"""

    return f"<h2>{title}</h2><p>{subtitle}</p>{''.join(parts)}<footer>{note or '更新于 12-28 19:42:10'}</footer>"


class SshBot:
    """用 Telegram 的方式收指令、改写消息。"""

    def __init__(self, client: httpx.AsyncClient, base: str, token: str, chat_id: int) -> None:
        self.client, self.url, self.chat_id = client, f"{base}/bot{token}", chat_id
        self.serial = 0
        self.log: list[str] = []
        self.pairs = [self.pair("active", "desktop-01", "root", "100.64.0.8"), self.pair("active", "laptop-02", "root", "100.64.0.9")]

    def pair(self, state: str, device: str, account: str, address: str) -> dict[str, str]:
        """一组设备、账号和密钥。"""

        return self.rotate({"state": state, "device": device, "account": account, "address": address})

    def rotate(self, pair: dict[str, str]) -> dict[str, str]:
        """每次操作后换一个 ticket。"""

        self.serial += 1
        pair["ticket"] = f"t{self.serial}"
        return pair

    def card(self, title: str, pair: dict[str, str], *extra: tuple[str, str]) -> str:
        """设备卡。"""

        return table(title, ("设备", pair["device"]), ("账号", pair["account"]), ("来源 IP", pair["address"]), *extra, code=KEY)

    def page(self, command: str) -> tuple[str, list]:
        """按指令返回页面和按钮。"""

        name, _, value = command.partition(":")
        name = name.removeprefix("refresh_")
        waiting = [pair for pair in self.pairs if pair["state"] in {"pending", "confirm"}]
        active = [pair for pair in self.pairs if pair["state"] in {"active", "remove"}]
        foot = [[("🔄 刷新", f"refresh_{name}"), ("🏠 主菜单", "start")]]
        if name == "start":
            state = f"🟡 有 {len(waiting)} 项等待确认" if waiting else "暂无待登记设备"
            return layout("🛡 SSH 安全中心", state, table("🗂 登记概览", ("设备", f"{len(active)} 台"), ("密钥配对", f"{len(active)} 组"), ("待登记", f"{len(waiting)} 项")),
                          note="密钥登录后 10 分钟内可登记。登记只影响提醒标识，不改变 SSH 权限。"), HOME
        if name == "security":
            return layout("🛡 安全状态", "🔴 有服务停止或运行失败", table("⚙️ 核心服务", ("SSH", "🟢 运行中"), ("Tailscale", "🟢 运行中"), ("Fail2ban", "🔴 运行失败"), ("登录通知", "🟢 运行中")),
                          table("🔐 SSH 防护", ("当前封禁", "2 个"), ("24h 失败", "37 条"))), [[("🕘 登录历史", "history"), ("🖥 在线终端", "online")], [("🔄 刷新状态", "refresh_security"), ("🏠 主菜单", "start")]]
        if name in {"devices", "remove"}:
            cards = [self.card(f"📱 配对 {index:02}", pair) for index, pair in enumerate(active, 1)]
            drops = [[(f"取消登记 {index:02}", f"del:{pair['ticket']}")] for index, pair in enumerate(active, 1)] if name == "remove" else []
            title, state = ("➖ 取消登记", "可取消的配对") if name == "remove" else ("📱 已登记设备", "已登记配对")
            return layout(title, f"{state} {len(active)} 项" if active else "暂时没有登记的设备。", *cards), drops + foot
        if name == "keys":
            return layout("🔑 密钥指纹", "已知密钥 1 项", table("🔑 密钥 01", ("备注", "办公电脑"), code=KEY), note="绿色登录标识还需匹配设备和账号。"), foot
        if name == "pending":
            cards = [self.card(f"📱 配对 {index:02}", pair, ("有效至", "19:52:10")) for index, pair in enumerate(waiting, 1)]
            acts = [[(f"登记 {index:02}", f"add:{pair['ticket']}"), (f"忽略 {index:02}", f"ignore:{pair['ticket']}")] for index, pair in enumerate(waiting, 1)]
            return layout("⏳ 待登记", f"待登记 {len(waiting)} 项" if waiting else "新设备通过密钥登录后，可在 10 分钟内登记。", *cards), acts + foot
        if name == "online":
            return layout("🖥 在线终端", "有终端的会话 1 项", table("🖥 终端 01", ("账号", "root"), ("终端", "pts/0"), ("登录时间", "12-28 19:42:10"), ("来源", "100.64.0.8"))), foot
        if name == "history":
            return layout("🕘 登录历史", "最近成功认证 2 项", table("🕘 登录 01", ("时间", "12-28 19:42:10"), ("账号", "root"), ("认证方式", "密钥"), ("来源", "100.64.0.8")),
                          table("🕘 登录 02", ("时间", "12-28 08:15:33"), ("账号", "deploy"), ("认证方式", "密码"), ("来源", "100.64.0.9"))), foot
        if name == "disk":
            return layout("💾 磁盘状态", "两台服务器根分区", *(
                table(f"🖥 服务器 {server}", ("内网地址", address), ("总容量", total), ("已用空间", used), ("剩余空间", free), ("使用率", share))
                for server, address, total, used, free, share in (("A", "100.64.0.1", "60 GB", "35 GB", "25 GB", "58%"), ("B", "100.64.0.2", "40 GB", "36 GB", "4 GB", "90%")))), foot
        if name in {"backup", "run_backup_a", "run_backup_b"}:
            started = name != "backup"
            return layout("🗄 异地备份", "🟡 已触发备份，约 2 分钟内开始，完成后推送结果。" if started else "每天凌晨自动互备",
                          table("🗄 备份概览", ("备份方式", "两台异地互备"), ("执行计划", "每天凌晨 4:10 / 4:20"), ("保留份数", "每方向 3 份")),
                          table("📦 服务器 A → B", ("来源服务器", "服务器 A"), ("目标服务器", "服务器 B"), ("最新备份", "12-28 04:25"), ("现有份数", "3 份")),
                          table("📦 服务器 B → A", ("来源服务器", "服务器 B"), ("目标服务器", "服务器 A"), ("最新备份", "12-28 04:15"), ("现有份数", "3 份"))), \
                [[("▶️ 立即备份 服务器 A", "run_backup_a"), ("▶️ 立即备份 服务器 B", "run_backup_b")], [("🔄 刷新", "refresh_backup"), ("🏠 主菜单", "start")]]
        return self.act(name, value)

    def act(self, name: str, ticket: str) -> tuple[str, list]:
        """登记和取消登记的状态变化。"""

        home = [[("⏳ 待登记", "pending"), ("🏠 主菜单", "start")]]
        needed = {"add": {"pending", "confirm"}, "ignore": {"pending", "confirm"}, "yes": {"confirm"}, "del": {"active", "remove"}, "drop": {"remove"}, "cancel": {"confirm", "remove"}}
        pair = next((pair for pair in self.pairs if pair["ticket"] == ticket and pair["state"] in needed.get(name, set())), None)
        if not pair:
            return layout("🗂 登记管理", "操作已失效"), home
        self.rotate(pair)
        if name in {"add", "del"}:
            pair["state"] = "confirm" if name == "add" else "remove"
            what, go = ("登记", "yes") if name == "add" else ("取消登记", "drop")
            return layout(f"🔐 确认{what}", "请核对设备和完整指纹", self.card("📱 设备", pair), note="仅改变提醒标识，不修改 SSH 权限。"), \
                [[(f"确认{what}", f"{go}:{pair['ticket']}"), ("取消", f"cancel:{pair['ticket']}")]]
        if name in {"ignore", "drop"}:
            self.pairs.remove(pair)
        else:
            pair["state"] = "active" if name == "yes" or pair["state"] == "remove" else "pending"
        self.log.append(name)
        result = {"yes": "登记成功", "drop": "已取消登记", "ignore": "本次已忽略", "cancel": "已取消本次操作"}[name]
        return layout("🗂 登记管理", result, self.card("📱 设备", pair)), home

    async def call(self, method: str, **fields: Any) -> dict[str, Any]:
        """与真实脚本一样用表单发送，复杂内容写成 JSON 文字。"""

        data = {key: json.dumps(value, ensure_ascii=False) if isinstance(value, (dict, list)) else str(value) for key, value in fields.items()}
        body = (await self.client.post(f"{self.url}/{method}", data=data, timeout=70)).json()
        if not body["ok"]:
            raise RuntimeError(body["description"])
        return body

    @staticmethod
    def keyboard(rows: list) -> dict[str, Any]:
        """按钮的 Telegram 格式。"""

        return {"inline_keyboard": [[{"text": text, "callback_data": data} for text, data in row] for row in rows]}

    async def login(self) -> int:
        """有陌生设备登录，发出提醒。"""

        pair = self.pair("pending", "desktop-07", "root", "100.64.0.17")
        self.pairs.append(pair)
        page = layout("🔴 SSH 登录成功 · desktop-07", "🔴 密钥指纹未登记，请核对",
                      table("🖥 服务器信息", ("主机名称", "server-a"), ("操作系统", "Debian 13"), ("内网地址", "100.64.0.1"), ("运行时间", "42 天")),
                      table("👤 登录信息", ("登录账号", "root"), ("登录权限", "超级管理员"), ("登录时间", "12-28 19:42:10"), ("认证方式", "密钥"), ("短指纹", "SHA256:AbCdEfGh1234…"), ("密钥状态", "⚠️ 未登记")),
                      table("🛡 安全信息", ("在线终端", "1 个"), ("来源设备", "待核对"), ("设备与密钥", "未确认")))
        rows = [[("✅ 登记设备与密钥", f"add:{pair['ticket']}"), ("忽略", f"ignore:{pair['ticket']}")], [("🖥 已登记设备", "devices"), ("🏠 主菜单", "start")]]
        return (await self.call("sendRichMessage", chat_id=self.chat_id, rich_message={"html": page}, reply_markup=self.keyboard(rows)))["result"]["message_id"]

    async def step(self, offset: int = 0, timeout: int = 5) -> int:
        """收一批指令并处理，返回下一次的 offset。"""

        for update in (await self.call("getUpdates", offset=offset, timeout=timeout, allowed_updates=["message", "callback_query"]))["result"]:
            offset = update["update_id"] + 1
            query = update.get("callback_query")
            message = query["message"] if query else update["message"]
            # 只响应绑定的私聊本人。
            if message["chat"]["id"] != self.chat_id or message["chat"]["type"] != "private" or (query or message)["from"]["id"] != self.chat_id:
                continue
            html, rows = self.page(query["data"] if query else message["text"].lstrip("/"))
            fields = {"chat_id": self.chat_id, "rich_message": {"html": html}, "reply_markup": self.keyboard(rows)}
            if query:
                await self.call("answerCallbackQuery", callback_query_id=query["id"])
                await self.call("editMessageText", message_id=message["message_id"], **fields)
            else:
                await self.call("sendRichMessage", **fields)
        return offset

    async def run(self, timeout: int = 5) -> None:
        """一直运行。"""

        offset = 0
        while True:
            offset = await self.step(offset, timeout)


async def main() -> None:
    """连到正在运行的服务，并发出一条登录提醒。"""

    async with httpx.AsyncClient() as client:
        bot = SshBot(client, sys.argv[1], sys.argv[2], int(sys.argv[3]))
        await bot.login()
        await bot.run(30)


if __name__ == "__main__":
    asyncio.run(main())
