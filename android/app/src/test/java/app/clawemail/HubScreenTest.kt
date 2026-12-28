package app.clawemail

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import app.clawemail.data.NoticeLevel
import app.clawemail.data.Store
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
    private fun go(tab: Tab, text: String) {
        start()
        waitFor("个新验证码")
        rule.onNodeWithContentDescription(tab.label).performClick()
        waitFor(text)
    }

    private fun gone(text: String) = waitUntil { rule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }

    private fun back() = rule.onAllNodesWithContentDescription("返回").onLast().performClick()

    @Test
    fun `查看节点、筛选和详情里的曲线`() {
        go(Tab.KOMARI, "7 / 8 在线")
        shot("komari")
        tap("离线")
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
        tap("全部节点")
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
        go(Tab.NOTICES, "数据库备份完成")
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
    fun `服务页进入各个服务，没有接入时引导去设置`() {
        fake.hub.services.clear()
        go(Tab.SERVICES, "还没有接入其他服务")
        shot("services-empty")
        tap("去添加")
        waitFor("选择服务")
        shot("service-add")
        type("https://status.example.com", "https://bad.example.com")
        submit("测试连接", "连不上这个地址")
        shot("service-error")
        type("https://status.example.com", "/x")
        fake.hub.serviceError = null
        rule.runOnIdle { model.settings = null }
        waitUntil { rule.onAllNodesWithText("选择服务").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun `添加、修改和移除服务`() {
        fake.hub.services.clear()
        openPage(SettingsPage.SERVICES, "添加服务")
        tap("添加服务")
        waitFor("选择服务")
        type("https://status.example.com", "https://k.example.com")
        type("公开站点可以留空", "key-for-test")
        submit("测试连接", "连接正常，读到 8 个节点")
        shot("service-tested")
        submit("保存", "已添加 Komari")
        assertEquals("key-for-test", fake.bodies["POST /api/hub/services"]!!.getString("secret"))
        waitFor("k.example.com")
        waitFor("正常")
        shot("service-list")
        tap("Komari")
        waitFor("移除服务")
        type("例如 Komari", "2")
        submit("保存", "已保存")
        assertTrue("没重新填写时不能清掉原来的密钥", !fake.bodies["PUT /api/hub/services/k1"]!!.has("secret"))
        gone("移除服务")
        tap(fake.hub.services.single().getString("name"))
        tap("移除服务")
        waitFor("不影响 Komari 本身")
        submit("移除", "已移除")
        assertTrue(fake.hub.services.isEmpty())
    }

    @Test
    fun `添加来源后可以复制地址和 Token`() {
        openPage(SettingsPage.SOURCES, "备份脚本")
        shot("sources")
        tap("添加来源")
        type("例如 SSH 登录提醒", "路由器")
        submit("添加", "已添加 路由器")
        waitFor("接收地址")
        gone("添加来源")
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
        rule.onNodeWithText("删除来源").performScrollToIfNeeded().performClick()
        waitFor("已收到的通知会保留")
        submit("删除", "已删除 路由器")
        assertEquals(3, fake.hub.sources.size)
        waitUntil { rule.onAllNodesWithText("接收地址").fetchSemanticsNodes().isEmpty() }
        tap("Komari")
        waitFor("夜间静音")
        assertTrue("服务的通知不用 Token", rule.onAllNodesWithText("接收地址").fetchSemanticsNodes().isEmpty())
        shot("source-service")
    }

    @Test
    fun `调整底部栏，移除的页面仍能进入`() {
        openPage(SettingsPage.DOCK, "底栏显示")
        shot("dock")
        val density = app.resources.displayMetrics.density
        rule.onNodeWithContentDescription("拖动通知").performTouchInput {
            down(center)
            repeat(12) { moveBy(Offset(0f, -10f * density)) }
            up()
        }
        rule.waitForIdle()
        assertEquals(listOf(Tab.HOME, Tab.NOTICES, Tab.MAIL, Tab.KOMARI, Tab.SERVICES), model.dock)
        rule.onNodeWithContentDescription("移除Komari").performClick()
        waitFor("可以换上")
        shot("dock-changed")
        assertEquals("NOTICES,MAIL", Store(app).dock)
        rule.runOnIdle { model.settings = null }
        waitUntil { rule.onAllNodesWithText("底栏显示").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithContentDescription("服务").performClick()
        waitFor("1 台离线")
        shot("services")
        tap("Komari")
        waitFor("7 / 8 在线")
        shot("komari-outside")
    }

    @Test
    fun `换图标后 App 内的标志一起换`() {
        openPage(SettingsPage.ICON, "灯塔")
        shot("icons")
        rule.onNodeWithContentDescription("灯塔 · 浅色").performClick()
        assertEquals("C-light", Store(app).icon)
        val pm = app.packageManager
        AppIcon(Logo.C, true).apply(app)
        val main = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(app.packageName)
        assertEquals(listOf("app.clawemail.IconCLight"), pm.queryIntentActivities(main, 0).map { it.activityInfo.name })
        back()
        waitUntil { model.settings == SettingsPage.MAIN }
        shot("settings-top")
    }

    @Test
    fun `旧版服务器和连不上时给出说明`() {
        fake.hub.missing = true
        start()
        waitFor("服务器还没有更新到 2.0")
        shot("home-old")
        rule.onNodeWithContentDescription("Komari").performClick()
        waitFor("没能读取节点")
        fake.hub.missing = false
        fake.hub.serviceError = "API Key 不正确"
        tap("重试")
        waitFor("Komari：API Key 不正确")
        rule.onNodeWithContentDescription("总览").performClick()
        waitFor("Komari 连不上")
        waitFor("最近通知")
        shot("home-down")
        assertNull(model.hub.openNode)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes() = listOf(arrayOf("light"), arrayOf("dark"))
    }
}
