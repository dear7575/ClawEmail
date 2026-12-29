package com.norhaven.app

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performTouchInput
import androidx.core.content.pm.ShortcutManagerCompat
import com.norhaven.app.data.NoticeLevel
import com.norhaven.app.data.Store
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config

/** 管理中心的各个页面：Komari、通知、服务和相关设置。 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w390dp-h844dp-xhdpi")
class HubScreenTest(theme: String) : ScreenCase(theme) {
    private fun go(module: String, text: String) {
        start()
        waitFor("个新验证码")
        switchTo(module)
        waitFor(text)
    }

    private fun backKey() {
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    /** 重新打开 App。 */
    private fun reopen() = AppModel(app)

    @Test
    fun `查看节点、筛选和详情里的曲线`() {
        go("Komari", "7 / 8 在线")
        shot("komari")
        rule.onAllNodesWithText("离线").onLast().performClick()
        waitUntil { model.hub.shownNodes.size == 1 }
        tap("欧洲")
        assertEquals(listOf("法兰克福 01", "伦敦 01"), model.hub.shownNodes.map { it.name })
        tap("全部")
        rule.onNodeWithContentDescription("排序").performClick()
        waitFor("与 Komari 一致")
        shot("komari-sort")
        tap("CPU 占用")
        assertEquals("离线的始终在最前", listOf("东京 02", "伦敦 01", "香港 01"), model.hub.shownNodes.map { it.name }.take(3))
        gone("与 Komari 一致")
        assertEquals("没登录管理时只有节点和设置", listOf(Tab.KOMARI, Tab.KOMARI_SET), model.dockTabs)
        rule.onAllNodesWithText("全部节点").onFirst().performClick()
        tap("落地")
        waitFor("4 / 4 在线")
        gone("分组")
        tap("洛杉矶 01")
        waitFor("本月流量")
        waitUntil { rule.onAllNodesWithText("平均", substring = true).fetchSemanticsNodes().isNotEmpty() || rule.onAllNodesWithContentDescription("平均", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("node")
        rule.onNodeWithContentDescription("平均", substring = true).performTouchInput { click(Offset(width * 0.43f, height / 2f)) }
        shot("node-picked")
        tap("网络")
        waitUntil { rule.onAllNodesWithContentDescription("下载 最低", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("node-net")
        tap("7 天")
        waitUntil { fake.requests.any { "n3/history?hours=168" in it } }
        tap("延迟")
        shot("node-ping")
        rule.onNodeWithText("离线提醒").performScrollToIfNeeded().performClick()
        waitFor("手机不提醒")
        shot("level")
        tap("静音")
        waitUntil { fake.hub.sources.last().getString("level") == "silent" }
        gone("提醒方式")
        back()
        waitUntil { model.hub.openNode == null }
    }

    @Test
    fun `通知筛选、查看、标记和删除`() {
        go("通知", "数据库备份完成")
        shot("notices")
        tap("告警")
        waitUntil { model.hub.notices.loaded && model.hub.notices.items.size == 1 }
        tap("全部")
        waitFor("流量日报")
        rule.onNodeWithText("香港 01，root 登录成功", substring = true).performClick()
        waitFor("复制内容")
        shot("notice")
        waitUntil { fake.hub.notices.none { it.getLong("id") == 5L && it.getBoolean("unread") } }
        tap("复制内容")
        assertEquals("SSH 登录提醒\n香港 01\nroot 登录成功\n来源 203.0.113.8", clipboard())
        rule.onNodeWithContentDescription("关闭").performClick()
        gone("复制内容")
        assertEquals(2, model.hub.unread)

        rule.onNodeWithText("洛杉矶 01，deploy 登录成功", substring = true).performTouchInput { longClick() }
        waitFor("修改提醒方式")
        shot("notice-menu")
        tap("修改提醒方式")
        waitFor("手机不提醒")
        tap("只进列表")
        waitUntil { fake.hub.sources.first().getString("level") == "list" }
        gone("提醒方式")
        rule.onNodeWithText("数据库备份完成").performTouchInput { longClick() }
        tap("删除")
        waitUntil { fake.hub.notices.none { it.getString("title") == "数据库备份完成" } }

        rule.onNodeWithContentDescription("搜索").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("日报")
        waitUntil { model.hub.notices.loaded && model.hub.notices.items.size == 1 }
        tap("取消")
        waitUntil { model.hub.notices.items.size > 1 }
        rule.onNodeWithContentDescription("全部标为已读").performClick()
        waitFor("已标记 2 条为已读")
        assertTrue(fake.hub.notices.none { it.getBoolean("unread") })
    }

    @Test
    fun `脚本菜单逐级打开、返回和确认操作`() {
        fake.hub.addMenu()
        go("SSH 登录提醒", "登记概览")
        shot("menu-home")
        rule.onNodeWithText("安全状态").performScrollTo().performClick()
        waitFor("有服务停止或运行失败")
        shot("menu-security")
        back()
        waitFor("登记概览")
        waitUntil { "refresh_start" in fake.hub.presses }
        rule.onNodeWithText("磁盘状态").performScrollTo().performClick()
        waitFor("两台服务器根分区")
        shot("menu-disk")
        back()
        waitFor("登记概览")
        rule.onNodeWithText("异地备份").performScrollTo().performClick()
        waitFor("每天凌晨自动互备")
        rule.onNodeWithText("立即备份 服务器 A").performScrollTo().performClick()
        waitFor("不能从这里撤回")
        assertTrue("run_backup_a" !in fake.hub.presses)
        tap("执行")
        waitFor("已触发备份")
        rule.onNodeWithText("立即备份 服务器 A").performScrollTo()
        shot("menu-backup")
        assertEquals("结果仍是同一页", 2, model.menu.pages.size)
        back()
        waitFor("登记概览")
        rule.onNodeWithText("取消登记").performScrollTo().performClick()
        waitFor("可取消的配对 2 项")
        shot("menu-remove")
        rule.onAllNodes(hasText("取消登记") and hasClickAction()).onLast().performScrollTo().performClick()
        waitFor("确认取消登记")
        shot("menu-removing")
        back()
        waitFor("可取消的配对")
        waitUntil { fake.hub.presses.any { it.startsWith("cancel:") } }
        waitUntil { model.menu.busy == null }
        assertEquals(2, model.menu.pages.size)
        back()
        waitFor("登记概览")
        fake.hub.menuError = "脚本没有连上，请检查它是否在运行"
        back()
        waitUntil { model.menu.source == null }
        switchTo("SSH 登录提醒")
        waitFor("没能打开")
        shot("menu-offline")
    }

    @Test
    fun `在登录提醒里登记设备`() {
        fake.hub.addMenu()
        go("通知", "desktop-07")
        rule.onNodeWithText("desktop-07", substring = true).performClick()
        waitFor("登记设备与密钥")
        shot("notice-menu-page")
        tap("登记设备与密钥")
        waitFor("请核对设备和完整指纹")
        shot("menu-confirm")
        assertTrue("确认页不是菜单首页", !model.menu.atHome)
        rule.onNodeWithText("取消").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        tap("复制")
        assertTrue(clipboard()!!.startsWith("SHA256:AbCdEfGh1234"))
        tap("确认登记")
        waitFor("登记成功")
        shot("menu-done")
        assertEquals(listOf("add", "yes"), fake.hub.presses.map { it.substringBefore(':') })
        waitUntil { model.hub.notices.items.first().page!!.buttons[0][0].data == "pending" }
        back()
        waitUntil { model.menu.source == null }
    }

    @Test
    fun `没有接入 Komari 时不列出，从桌面菜单进来会引导去设置`() {
        fake.hub.services.clear()
        start()
        waitFor("个新验证码")
        waitUntil { model.hub.services != null }
        assertEquals(listOf("邮件", "SSH 登录提醒", "备份脚本"), model.modules.map { it.name })
        rule.runOnUiThread { model.run(Shortcut.SERVERS) }
        waitUntil { model.settings == SettingsPage.ADD }
        settle()
        rule.onNodeWithContentDescription("添加Komari").performClick()
        waitFor("登录管理")
        shot("service-add")
        tap("只查看")
        type("https://status.example.com", "https://bad.example.com")
        submit("测试连接", "连不上这个地址")
        shot("service-error")
        type("https://status.example.com", "/x")
        fake.hub.serviceError = null
        rule.runOnIdle { model.settings = null }
        gone("测试连接")
    }

    @Test
    fun `添加、修改和移除服务`() {
        fake.hub.services.clear()
        addModule("Komari", "登录管理")
        tap("只查看")
        type("https://status.example.com", "https://k.example.com")
        type("公开站点可以留空", "key-for-test")
        submit("测试连接", "连接正常，读到 8 个节点")
        shot("service-tested")
        submit("保存", "已添加 Komari")
        saved()
        assertEquals("key-for-test", fake.bodies["POST /api/hub/services"]!!.getString("secret"))
        waitUntil { rule.onAllNodesWithContentDescription("再加一个Komari").fetchSemanticsNodes().isNotEmpty() }
        rule.runOnIdle { model.settings = null }
        rule.runOnIdle { model.enter(model.modules.first { it.kind == Module.KOMARI }) }
        settle()
        dock(Tab.KOMARI_SET)
        waitFor("已连接")
        shot("module-komari")
        press("名称、地址和密码")
        type("例如 Komari", "2")
        submit("保存", "已保存")
        saved()
        assertTrue("没重新填写时不能清掉原来的密钥", !fake.bodies["PUT /api/hub/services/k1"]!!.has("secret"))
        press("移除模块")
        waitFor("不影响 Komari 本身")
        submit("移除", "已移除")
        assertTrue(fake.hub.services.isEmpty())
        waitUntil { model.tab == Tab.HOME }
        assertTrue(model.modules.none { it.kind == Module.KOMARI })
    }

    @Test
    fun `添加脚本后可以复制地址和 Token`() {
        openPage(SettingsPage.ADD, "已添加")
        waitUntil { model.hub.services != null && model.hub.sources != null }
        settle()
        shot("module-add")
        rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasContentDescription("再加一个脚本"))
        rule.onNodeWithContentDescription("再加一个脚本").performClick()
        type("例如 SSH 登录提醒", "路由器")
        submit("添加", "已添加 路由器")
        waitFor("接收地址")
        gone("添加脚本")
        shot("source")
        rule.onAllNodesWithContentDescription("复制Token").onLast().performScrollToIfNeeded().performClick()
        assertEquals("3234567890:abcdefghijklmnopqrstuvwxyzABCDEFGHI", clipboard())
        tap("Webhook")
        shot("source-webhook")
        rule.onAllNodesWithContentDescription("复制地址").onLast().performScrollToIfNeeded().performClick()
        assertEquals("${fake.url}/api/notify/3234567890:abcdefghijklmnopqrstuvwxyzABCDEFGHI", clipboard())
        rule.onNodeWithText("静音").performScrollToIfNeeded().performClick()
        waitUntil { model.hub.source("new")?.level == NoticeLevel.SILENT && fake.hub.sources.last().getString("level") == "silent" }
        submit("发送测试通知", "已发送测试通知")
        rule.onNodeWithText("重新生成 Token").performScrollToIfNeeded().performClick()
        waitFor("用到它的脚本都要改")
        submit("重新生成", "已更换 Token")
        gone("重新生成 Token？")
        press("移除模块")
        waitFor("脚本不能再发通知")
        submit("移除", "已移除 路由器")
        assertEquals(3, fake.hub.sources.size)
        waitUntil { model.settings == SettingsPage.ADD }
    }

    @Test
    fun `停用模块后不显示也不读取，再启用就回来`() {
        fake.hub.addNpm()
        openPage(SettingsPage.MODULES, "固定在最前")
        waitFor("反向代理")
        shot("modules")
        press("反向代理")
        assertNull("在用的服务直接打开它自己的设置", model.settings)
        assertEquals(Tab.NPM_SET, model.tab)
        waitFor("用户和权限")
        shot("npm-set")
        rule.onNodeWithText("启用").performClick()
        waitUntil { fake.hub.services.last().optBoolean("enabled", true).not() }
        waitUntil { model.tab == Tab.HOME }
        settle()
        assertTrue(model.shownModules.none { it.name == "反向代理" })
        assertTrue(model.cards.none { it.name == "反向代理" })
        fake.hub.npm.requests.clear()
        rule.runOnIdle { model.reload() }
        settle()
        assertEquals("停用后不再读取", emptyList<String>(), fake.hub.npm.requests.toList())

        rule.runOnIdle { model.settings = SettingsPage.MODULES }
        waitFor("已停用")
        shot("modules-off")
        press("反向代理")
        waitUntil { model.settings == SettingsPage.MODULE }
        waitFor("移除模块")
        shot("module-off")
        rule.onAllNodesWithText("启用").onLast().performClick()
        waitUntil { fake.hub.services.last().getBoolean("enabled") }
        settle()
        assertTrue(model.shownModules.any { it.name == "反向代理" })
        assertEquals("登录信息没有动", "admin@example.com", fake.hub.services.last().getString("account"))

        rule.runOnIdle { model.enable(model.modules.first { it.name == "备份脚本" }, false) }
        waitUntil { fake.hub.sources.first { it.getString("id") == "backup" }.optBoolean("enabled", true).not() }
        fake.hub.oldServer = true
        rule.runOnIdle { model.enable(model.modules.first { it.name == "SSH 登录提醒" }, false) }
        waitFor("服务器更新到 2.7 后才能停用")
        assertTrue("没成功就恢复原样", model.modules.first { it.name == "SSH 登录提醒" }.enabled)
    }

    @Test
    fun `底栏只有图标，长按显示名称`() {
        fake.hub.addNpm()
        openPanel("npm", "blog.example.net")
        assertTrue(rule.onAllNodesWithText("访问控制").fetchSemanticsNodes().isEmpty())
        rule.onNodeWithContentDescription("访问控制").performTouchInput { longClick() }
        waitFor("访问控制")
        assertEquals("长按不会切换", Tab.SITES, model.tab)
        dock(Tab.NPM_SET)
        rule.onNodeWithContentDescription("新增站点").performClick()
        waitFor("代理站点")
    }

    @Test
    fun `停用邮件后不再读取和提醒`() {
        start()
        waitFor("个新验证码")
        switchTo("邮件")
        dock(Tab.MAIL_SET)
        waitFor("Claw 连接")
        shot("mail-set")
        rule.onNodeWithText("启用").performClick()
        waitUntil { model.tab == Tab.HOME && !model.mail.on }
        settle()
        assertEquals(listOf("alerts", "notices"), model.cards.map { it.key }.take(2))
        assertTrue(model.shownModules.none { it.kind == Module.MAIL })
        fake.requests.clear()
        rule.runOnIdle { model.reload() }
        settle()
        assertEquals(emptyList<String>(), fake.requests.filter { "/api/mails" in it || "/api/mailboxes" in it || "/api/connections" in it })
        shot("home-no-mail")
        assertEquals("重新打开后仍是停用的", false, reopen().mail.on)

        rule.runOnIdle { model.enable(model.modules.first { it.kind == Module.MAIL }, true) }
        waitFor("个新验证码")
        rule.runOnIdle { model.configure(model.modules.first { it.kind == Module.MAIL }) }
        press("移除模块")
        waitFor("网页版不受影响")
        submit("移除", "已移除邮件")
        assertTrue(model.modules.none { it.kind == Module.MAIL })
        assertTrue("服务器上的邮件不动", fake.mails.isNotEmpty())
        rule.runOnIdle { model.settings = SettingsPage.ADD }
        waitUntil { rule.onAllNodesWithContentDescription("添加邮件").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("添加邮件").performClick()
        waitFor("已添加邮件")
        assertTrue(model.mail.on)
    }

    @Test
    fun `一个模块都没有时引导添加`() {
        fake.hub.services.clear()
        fake.hub.sources.clear()
        Store(app).mail = MailUse.REMOVED.name
        start()
        waitFor("用哪个，加哪个")
        waitFor("还没有添加模块")
        shot("home-empty")
        assertTrue(rule.onAllNodesWithContentDescription("搜索").fetchSemanticsNodes().isEmpty())
        tap("添加模块")
        waitFor("可以添加")
        shot("module-add-empty")
        back()
        waitUntil { model.settings == null }
        tap("设置")
        waitUntil { model.settings == SettingsPage.MAIN }
    }

    @Test
    fun `编辑看板：换顺序、不显示和改条数`() {
        fake.hub.addNpm()
        fake.hub.addSubStore()
        fake.hub.addRenewlet()
        fake.hub.addMenu()
        start()
        waitFor("个新验证码")
        waitUntil { model.board.facts.size == 3 }
        settle()
        shot("board")
        find("只剩 8 GB")
        shot("board-2")
        find("编辑看板")
        shot("board-3")
        tap("编辑看板")
        waitFor("新添加的模块会自动出现在最后")
        shot("board-edit")
        assertEquals(listOf("需要处理", "邮件", "通知", "Komari"), model.cards.map { it.name }.take(4))
        shift("拖动Komari", -3)
        assertEquals(listOf("Komari", "需要处理", "邮件", "通知"), model.cards.map { it.name }.take(4))
        rule.onNodeWithContentDescription("显示通知").performClick()
        rule.onNodeWithText("邮件").performClick()
        waitFor("1 条")
        shot("board-count")
        tap("1 条")
        waitFor("最近 1 封和验证码")
        back()
        waitUntil { model.settings == null }
        rule.waitForIdle()
        assertTrue("重新打开后还在", Store(app).board!!.startsWith("komari,alerts,mail,-notices,"))
        val next = reopen()
        assertEquals(listOf("alerts" to true, "mail" to true, "notices" to false), next.cards.map { it.key to it.shown }.take(3))
        assertEquals(1, next.cards.first { it.key == Module.MAIL }.count)
        assertTrue(rule.onAllNodesWithText("数据库备份完成").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `一个服务读不到时只影响它自己的卡片`() {
        fake.hub.addNpm()
        fake.hub.addRenewlet()
        fake.hub.renewlet.failure = "连接超时"
        start()
        waitFor("个新验证码")
        waitUntil { model.board.facts.containsKey("n1") && model.board.errors.containsKey("r1") }
        find("连接超时")
        shot("board-error")
        find("运行中")
        find("封未读")
    }

    @Test
    fun `从左上角切换模块，返回时先回第一页再回总览`() {
        fake.hub.addMenu()
        fake.hub.addNpm()
        fake.hub.addSubStore()
        fake.hub.addRenewlet()
        start()
        waitFor("个新验证码")
        waitUntil { model.modules.size == 7 }
        rule.onNodeWithContentDescription("切换模块，现在是总览").performClick()
        waitFor("1 台离线 · 7 / 8 在线")
        waitFor("项需要留意")
        waitFor("脚本菜单 · 已连接")
        shot("switcher")
        rule.onAllNodesWithText("反向代理").onLast().performClick()
        waitFor("blog.example.net")
        assertEquals(Tab.SITES, model.tab)
        dock(Tab.CERTS)
        waitFor("示例主证书")
        rule.runOnIdle { model.panel.go("certificates", "1") }
        rule.waitForIdle()
        backKey()
        assertEquals(Tab.CERTS, model.tab)
        assertTrue(model.panel.pages.isEmpty())
        backKey()
        assertEquals(Tab.SITES, model.tab)
        backKey()
        assertEquals(Tab.HOME, model.tab)
        val before = fake.hub.npm.requests.size
        switchTo("反向代理")
        rule.onNodeWithText("blog.example.net").assertIsDisplayed()
        waitUntil { fake.hub.npm.requests.size > before }
        // 服务被移除后，不停留在它的页面上。
        fake.hub.services.removeIf { it.getString("kind") == "npm" }
        rule.runOnIdle { model.hub.refreshServices() }
        waitUntil { model.tab == Tab.HOME && model.panel.service == null }
    }

    @Test
    fun `调整模块顺序和打开时先显示的`() {
        fake.hub.addNpm()
        openPage(SettingsPage.MODULES, "固定在最前")
        waitFor("反向代理")
        val density = app.resources.displayMetrics.density
        rule.onNodeWithContentDescription("拖动Komari").performTouchInput {
            down(center)
            repeat(12) { moveBy(Offset(0f, -10f * density)) }
            up()
        }
        rule.waitForIdle()
        assertEquals(listOf("Komari", "邮件", "反向代理"), model.modules.map { it.name }.take(3))
        press("打开 App 时先显示")
        waitFor("先显示")
        rule.onAllNodesWithText("反向代理").onLast().performClick()
        waitUntil { model.start?.key == "svc-n1" }
        rule.waitForIdle()
        shot("modules-changed")

        val next = reopen()
        assertEquals("服务列表还没读到就能进入", Tab.SITES, next.tab)
        assertEquals("反向代理", next.panel.service?.name)
        assertEquals(listOf("komari", "mail", "svc-n1"), Store(app).modules!!.split(',').take(3))
        rule.runOnIdle { model.enable(model.modules.first { it.key == "svc-n1" }, false) }
        waitUntil { model.start == null }
        assertNull("停用后不再先显示它", Store(app).start)
        assertEquals(Tab.HOME, reopen().tab)
    }

    @Test
    fun `换图标后 App 内的标志一起换`() {
        openPage(SettingsPage.ICON, "N 指北")
        shot("icons")
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasContentDescription("冰海 · 浅色"))
        shot("icons-more")
        rule.onNodeWithContentDescription("灯塔 · 浅色").performScrollTo().performClick()
        assertEquals("C-light", Store(app).icon)
        val pm = app.packageManager
        AppIcon(Logo.C, true).apply(app)
        val main = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(app.packageName)
        assertEquals(listOf("com.norhaven.app.IconCLight"), pm.queryIntentActivities(main, 0).map { it.activityInfo.name })
        back()
        waitUntil { model.settings == SettingsPage.MAIN }
        shot("settings-top")
    }

    @Test
    fun `长按桌面图标的菜单`() {
        fun published() = ShortcutManagerCompat.getDynamicShortcuts(app).sortedBy { it.rank }
        Shortcut.publish(app, AppIcon(), Shortcut.entries)
        assertEquals(listOf("复制最新验证码", "未读邮件", "最近通知", "服务器状态"), published().map { it.shortLabel })
        assertEquals(Shortcut.entries, published().map { Shortcut.of(it.intent) })
        Shortcut.publish(app, AppIcon(Logo.C, true), Shortcut.entries)
        assertEquals(setOf("com.norhaven.app.IconCLight"), published().map { it.activity?.className }.toSet())
        Shortcut.clear(app)
        assertEquals(0, published().size)

        start()
        waitFor("个新验证码")
        model.settings = SettingsPage.MAIN
        rule.runOnUiThread { model.run(Shortcut.CODE) }
        waitFor("已复制 ${model.mail.home.codes.first().code}")
        assertNull(model.settings)
        val clip = app.getSystemService(android.content.ClipboardManager::class.java).primaryClip
        assertEquals(model.mail.home.codes.first().code, clip?.getItemAt(0)?.text.toString())
        rule.runOnUiThread { model.run(Shortcut.UNREAD) }
        waitUntil { model.tab == Tab.INBOX && model.mail.filter == MailModel.UNREAD && model.mail.inbox.loaded }
        rule.runOnUiThread { model.run(Shortcut.NOTICES) }
        waitUntil { model.tab == Tab.NOTICES }
        rule.runOnUiThread { model.run(Shortcut.SERVERS) }
        waitFor("7 / 8 在线")
    }

    @Test
    fun `从旧版升级后默认图标换成新的一款`() {
        // 2.0 默认的图标占用 IconDark 和 IconLight，这两个入口现在是新图标。
        assertEquals(AppIcon(Logo.H), AppIcon.of("A-dark"))
        assertEquals(AppIcon(Logo.H, true), AppIcon.of("A-light"))
        assertEquals(AppIcon(Logo.E, true), AppIcon.of("E-light"))
        val main = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(app.packageName)
        assertEquals(listOf("com.norhaven.app.IconDark"), app.packageManager.queryIntentActivities(main, 0).map { it.activityInfo.name })
        AppIcon.ALL.forEach { icon ->
            icon.apply(app)
            assertEquals(1, app.packageManager.queryIntentActivities(main, 0).size)
        }
    }

    @Test
    fun `旧版服务器和连不上时给出说明`() {
        fake.hub.missing = true
        start()
        waitFor("服务器还没有更新到 2.0")
        shot("home-old")
        rule.runOnIdle { model.tab = Tab.KOMARI }
        waitFor("没能读取节点")
        fake.hub.missing = false
        fake.hub.serviceError = "API Key 不正确"
        tap("重试")
        waitFor("Komari：API Key 不正确")
        switchTo("总览")
        waitFor("Komari 连不上")
        shot("home-down")
        assertNull(model.hub.openNode)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes() = listOf(arrayOf("light"), arrayOf("dark"))
    }
}
