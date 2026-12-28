import asyncio
from contextlib import asynccontextmanager, suppress

import httpx
import pytest
from sqlalchemy import text

from app.core.config import get_settings
from app.db.hub_repository import HubRepository
from app.db.settings_repository import create_settings_engine
from app.services.bot_menu import FIRST_MESSAGE_ID, BotMenuError, BotMenus
from app.services.bot_page import read_page
from app.services.hub import HubMonitor, HubService
from tests.ssh_bot import KEY, SshBot
from tests.test_hub import add_source, notices  # noqa: F401


CHAT = 10086


# ---------- 页面解析 ----------


def test_rich_page_is_split_into_blocks() -> None:
    html, _ = SshBot(None, "", "", CHAT).page("devices")

    page = read_page({"rich_message": {"html": html}}, True)

    assert page["title"] == "📱 已登记设备"
    assert page["blocks"][:4] == [
        {"type": "text", "text": "已登记配对 2 项"},
        {"type": "heading", "text": "📱 配对 01"},
        {"type": "table", "rows": [["设备", "desktop-01"], ["账号", "root"], ["来源 IP", "100.64.0.8"]]},
        {"type": "code", "text": KEY},
    ]
    assert page["blocks"][-1] == {"type": "note", "text": "更新于 12-28 19:42:10"}


@pytest.mark.parametrize(("fields", "rich"), [
    ({"rich_message": {"html": "<p><b>状态</b><br>正常</p><table><caption>服务</caption><tr><th>项目</th><th>值</th></tr><tr><td>SSH</td><td><b>运行中</b></td></tr></table>"}}, True),
    ({"rich_message": '{"markdown": "# 状态\\n正常\\n## 服务\\n|SSH|**运行中**|\\n|:--|--:|"}'}, True),
    ({"text": "<b>状态</b>\n正常\n\n<b>服务</b>\n├ SSH：运行中", "parse_mode": "HTML"}, False),
])
def test_other_layouts_give_the_same_page(fields, rich) -> None:
    page = read_page(fields, rich)

    assert (page["title"], page["blocks"]) == ("状态", [
        {"type": "text", "text": "正常"}, {"type": "heading", "text": "服务"}, {"type": "table", "rows": [["SSH", "运行中"]]},
    ])


def test_plain_text_links_and_buttons() -> None:
    page = read_page({"text": "菜单\nhttps://a.example/x\n磁盘: 58%", "reply_markup": {"inline_keyboard": [
        [{"text": "打开", "url": "https://a.example"}, {"text": "脚本", "url": "javascript:alert(1)"}, {"text": "执行", "callback_data": "run", "style": "danger"}], "bad",
    ]}}, False)

    assert page["blocks"] == [{"type": "text", "text": "https://a.example/x"}, {"type": "table", "rows": [["磁盘", "58%"]]}]
    assert [(button["text"], button["data"], button["danger"]) for button in page["buttons"][0]] == [("打开", None, False), ("执行", "run", True)]


# ---------- 完整流程 ----------


@pytest.fixture
def world(test_client, notices, monkeypatch):  # noqa: F811
    """启动模拟脚本，返回以管理员身份操作菜单的入口。"""

    import app.api.notices as api

    menus = BotMenus()
    menus.REPLY_SECONDS = 8
    monkeypatch.setattr(api, "notice_service", notices)
    monkeypatch.setattr(api, "bot_menus", menus)
    source = add_source(notices, chat_id=str(CHAT))
    path = f"/api/notice-sources/{source['id']}/menu"

    @asynccontextmanager
    async def start(running: bool = True):
        transport = httpx.ASGITransport(test_client.app)
        async with httpx.AsyncClient(transport=transport, base_url="http://test") as script, \
                httpx.AsyncClient(transport=transport, base_url="http://test", headers={"x-admin-password": get_settings().admin_password}) as admin:
            bot = SshBot(script, "/api/tg", source["token"], CHAT)

            async def use(**body):
                response = await admin.post(path, json=body)
                if running and not body:
                    assert response.status_code == 200, response.text
                return response

            async def press(page, label):
                data = next(button["data"] for row in page["buttons"] for button in row if button["text"] == label)
                response = await use(messageId=page["messageId"], data=data)
                assert response.status_code == 200, response.text
                return response.json()["page"]

            task = asyncio.create_task(bot.run()) if running else None
            while running and not menus.online(source["id"]):
                await asyncio.sleep(0.02)
            try:
                yield bot, use, press
            finally:
                if task:
                    task.cancel()
                    with suppress(asyncio.CancelledError):
                        await task

    start.menus, start.source, start.notices = menus, source, notices
    return start


def test_menu_pages_open_without_creating_notices(world) -> None:
    async def scenario():
        async with world() as (_, use, press):
            home = (await use()).json()["page"]
            assert home["title"] == "🛡 SSH 安全中心" and home["messageId"] >= FIRST_MESSAGE_ID
            assert home["blocks"][0]["text"] == "暂无待登记设备"
            security = await press(home, "🛡 安全状态")
            assert security["messageId"] == home["messageId"] and security["version"] > home["version"]
            assert security["blocks"][2]["rows"][2] == ["Fail2ban", "🔴 运行失败"]
            # 返回首页后，首页上的其他按钮仍然有效。
            backup = await press(home, "🗄 异地备份")
            started = await press(backup, "▶️ 立即备份 服务器 B")
            assert started["blocks"][0]["text"].startswith("🟡 已触发备份")

    asyncio.run(scenario())
    assert world.notices.repository.notices(10)[1] == 0
    assert world.notices.repository.source(world.source["id"])["menu"] == 1


def test_register_a_device_from_the_login_notice(world) -> None:
    async def scenario():
        async with world() as (bot, use, press):
            await use()
            notice_id = await bot.login()
            row = world.notices.repository.notice(notice_id, world.source["id"])
            assert row["title"] == "🔴 SSH 登录成功 · desktop-07"
            import json
            alert = {**json.loads(row["page"]), "messageId": notice_id}
            confirm = await press(alert, "✅ 登记设备与密钥")
            assert confirm["title"] == "🔐 确认登记" and {"type": "code", "text": KEY} in confirm["blocks"]
            assert len(bot.pairs) == 3 and bot.log == []
            done = await press(confirm, "确认登记")
            assert done["blocks"][0]["text"] == "登记成功" and bot.pairs[-1]["state"] == "active"
            # 旧的 ticket 不能再用一次。
            again = await press(confirm, "确认登记")
            assert again["blocks"][0]["text"] == "操作已失效" and bot.log == ["yes"]
            # 通知保留原来的内容，按钮换成最新的。
            stored = json.loads(world.notices.repository.notice(notice_id, world.source["id"])["page"])
            assert stored["title"] == alert["title"] and stored["buttons"][0][0]["data"] == "pending"

    asyncio.run(scenario())
    assert len(world.notices.push.sent) == 1


def test_login_during_menu_use_is_still_a_notice(world) -> None:
    async def scenario():
        async with world() as (bot, use, press):
            home = (await use()).json()["page"]
            real = bot.page

            def slow(command):
                # 脚本处理指令时刚好有人登录，提醒先发出去。
                bot.pending_login = True
                return real(command)

            bot.page = slow
            call = bot.call

            async def interleaved(method, **fields):
                if method in {"sendRichMessage", "answerCallbackQuery"} and getattr(bot, "pending_login", False):
                    bot.pending_login = False
                    await bot.login()
                return await call(method, **fields)

            bot.call = interleaved
            assert (await use()).json()["page"]["title"] == "🛡 SSH 安全中心"
            assert (await press(home, "⏳ 待登记"))["title"] == "⏳ 待登记"

    asyncio.run(scenario())
    assert [row["title"] for row in world.notices.repository.notices(10)[0]] == ["🔴 SSH 登录成功 · desktop-07"] * 2


def test_only_offered_buttons_can_be_pressed(world) -> None:
    async def scenario():
        async with world() as (bot, use, _):
            home = (await use()).json()["page"]
            for message_id, data in ((home["messageId"], "run_backup_a"), (home["messageId"] + 9, "security"), (3, "security")):
                response = await use(messageId=message_id, data=data)
                assert response.status_code == 502 and "已过期" in response.json()["error"], response.text

    asyncio.run(scenario())


def test_offline_script_never_receives_old_commands(world) -> None:
    async def scenario():
        async with world(running=False) as (bot, use, _):
            assert "没有连上" in (await use()).json()["error"]
            await bot.step(timeout=0)
            response = await use()
            assert response.status_code == 502 and "没有连上" in response.json()["error"]
            assert (await bot.call("getUpdates", timeout=0))["result"] == []

    asyncio.run(scenario())


def test_menu_needs_the_admin_password_and_a_chat_id(world, test_client, notices) -> None:  # noqa: F811
    from fastapi.testclient import TestClient

    path = f"/api/notice-sources/{world.source['id']}/menu"
    assert TestClient(test_client.app).post(path, json={}).status_code == 401
    notices.repository.update_source(world.source["id"], {"chat_id": ""})
    assert "Chat ID" in test_client.post(path, json={}).json()["error"]
    assert test_client.patch(path.removesuffix("/menu"), json={"chatId": "abc"}).status_code == 422
    assert test_client.patch(path.removesuffix("/menu"), json={"chatId": "42"}).json()["chatId"] == "42"


def test_startup_calls_and_unknown_methods(world, test_client) -> None:
    from fastapi.testclient import TestClient

    script, base = TestClient(test_client.app), f"/api/tg/bot{world.source['token']}"
    for method in ("setMyCommands", "deleteWebhook", "getWebhookInfo", "getMe"):
        assert script.post(f"{base}/{method}", json={}).json()["ok"] is True
    assert script.post(f"{base}/sendPhoto", json={}).json()["error_code"] == 404
    assert script.post(f"{base}/editMessageText", json={"message_id": 77, "text": "x"}).json()["error_code"] == 400


def test_toast_without_a_new_page() -> None:
    async def scenario():
        menus = BotMenus()
        source = {"id": "s", "token": "1:x", "name": "机器人"}

        async def script():
            offset = 0
            while True:
                for update in await menus.poll("s", offset, timeout=5):
                    offset = update["update_id"] + 1
                    if "message" in update:
                        menus.sent("s", {"title": "菜单", "blocks": [], "buttons": [[{"text": "查询", "data": "q"}]]})
                    else:
                        menus.answered("s", update["callback_query"]["id"], "没有新内容")

        task = asyncio.create_task(script())
        await asyncio.sleep(0.05)
        home = (await menus.command(source, 1, "/start"))["page"]
        assert await menus.press(source, 1, home["messageId"], "q") == {"page": None, "toast": "没有新内容"}
        task.cancel()

    asyncio.run(scenario())


def test_bot_that_answers_with_new_messages() -> None:
    async def scenario():
        menus = BotMenus()
        source, notices_seen = {"id": "s", "token": "1:x", "name": "机器人"}, []

        async def script():
            offset = 0
            while True:
                for update in await menus.poll("s", offset, timeout=5):
                    offset = update["update_id"] + 1
                    title = "菜单" if "message" in update else "结果"
                    if menus.sent("s", {"title": title, "blocks": [], "buttons": [[{"text": "查询", "data": "q"}]]}) is None:
                        notices_seen.append(title)

        task = asyncio.create_task(script())
        await asyncio.sleep(0.05)
        page = (await menus.command(source, 1, "/start"))["page"]
        # 第一次还不确定，同时存成通知；之后就只当作页面。
        for _ in range(3):
            page = (await menus.press(source, 1, page["messageId"], "q"))["page"]
            assert page["title"] == "结果"
        assert notices_seen == ["结果"]
        task.cancel()

    asyncio.run(scenario())


def test_unanswered_command_is_never_run_later() -> None:
    async def scenario():
        menus = BotMenus()
        menus.REPLY_SECONDS = 0.3
        source, closed = {"id": "s", "token": "1:x", "name": "机器人"}, [False]
        poll = asyncio.create_task(menus.poll("s", timeout=5, gone=lambda: closed[0]))
        await asyncio.sleep(0.1)
        closed[0] = True
        # 连接已断开：指令不会交给它，也不会留给重启后的脚本。
        with pytest.raises(BotMenuError, match="没有连上"):
            await menus.command(source, 1, "/start")
        assert await poll == [] and await menus.poll("s") == []
        # 已经送达但没有回应的，同样不再重发。
        poll = asyncio.create_task(menus.poll("s", timeout=5))
        with pytest.raises(BotMenuError, match="没有回应"):
            await menus.command(source, 1, "/start")
        assert len(await poll) == 1 and await menus.poll("s") == []

    asyncio.run(scenario())


def test_new_poll_replaces_the_old_one_and_offsets_confirm() -> None:
    async def scenario():
        menus = BotMenus()
        old = asyncio.create_task(menus.poll("s", timeout=5))
        await asyncio.sleep(0.1)
        new = asyncio.create_task(menus.poll("s", timeout=5))
        assert await asyncio.wait_for(old, 1) == []
        session = menus.sessions["s"]
        session.updates.append((menus.clock(), {"update_id": 7}))
        assert await new == [{"update_id": 7}]
        assert await menus.poll("s", 7) == [{"update_id": 7}]
        assert await menus.poll("s", 8) == []
        with pytest.raises(BotMenuError):
            await menus.press({"id": "s", "token": "1:x", "name": ""}, 1, 5, "x")

    asyncio.run(scenario())


def test_monitor_reports_a_silent_script(notices) -> None:  # noqa: F811
    now = [100.0]
    menus = BotMenus(lambda: now[0])
    source = add_source(notices, menu=1)
    monitor = HubMonitor(HubService(notices.repository), notices, menus=menus)
    asyncio.run(menus.poll(source["id"]))
    monitor.check_menus()
    now[0] += 60
    for _ in range(5):
        monitor.check_menus()
    asyncio.run(menus.poll(source["id"]))
    monitor.check_menus()

    rows = notices.repository.notices(10)[0]
    assert [(row["title"], row["alert"]) for row in rows] == [("SSH 登录提醒 已恢复连接", 0), ("SSH 登录提醒 连不上", 1)]


def test_old_database_gets_the_new_columns(tmp_path) -> None:
    engine = create_settings_engine(f"sqlite:///{tmp_path / 'old.db'}")
    with engine.begin() as connection:
        connection.execute(text("CREATE TABLE notice_sources (id TEXT PRIMARY KEY, kind TEXT, name TEXT, level TEXT DEFAULT 'ring', forward_telegram INTEGER DEFAULT 0, "
                                "night_mute INTEGER DEFAULT 0, token TEXT DEFAULT '', token_digest TEXT, last_at TEXT, created_at TEXT DEFAULT CURRENT_TIMESTAMP)"))
        connection.execute(text("CREATE TABLE notices (id INTEGER PRIMARY KEY AUTOINCREMENT, source_id TEXT, source_name TEXT, title TEXT, body TEXT DEFAULT '', "
                                "alert INTEGER DEFAULT 0, silent INTEGER DEFAULT 0, read_at TEXT, created_at TEXT DEFAULT CURRENT_TIMESTAMP)"))
        connection.execute(text("INSERT INTO notice_sources (id, kind, name) VALUES ('a', 'script', '旧来源')"))
        connection.execute(text("INSERT INTO notices (source_id, source_name, title) VALUES ('a', '旧来源', '旧通知')"))

    HubRepository(engine)
    repository = HubRepository(engine)

    assert (repository.source("a")["chat_id"], repository.source("a")["menu"]) == ("", 0)
    assert repository.notices(10)[0][0]["page"] is None
