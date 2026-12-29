package com.norhaven.app

import android.app.Application
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config

/** 用管理员账号登录 Komari 后的节点管理、监测和更多。 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w390dp-h844dp-xhdpi")
class KomariScreenTest(theme: String) : ScreenCase(theme) {
    private val komari get() = fake.hub.komari

    private fun open(tab: Tab? = null) {
        fake.hub.signKomari()
        start()
        waitFor("个新验证码")
        switchTo("Komari")
        waitFor("7 / 8 在线")
        waitUntil { model.panel.service != null }
        if (tab != null) dock(tab)
    }

    /** 直接打开下级页面，等 [text] 出现。 */
    private fun page(name: String, id: String?, text: String) {
        rule.runOnIdle { model.panel.go(name, id) }
        rule.waitForIdle()
        find(text)
        waitFor(text)
    }

    private fun top(text: String) {
        rule.waitForIdle()
        runCatching { rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(androidx.compose.ui.test.hasText(text)) }
        rule.waitForIdle()
    }

    private fun sent(route: String): JSONObject = komari.bodies.getValue(route)

    private fun replace(field: String, text: String) {
        runCatching { rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasContentDescription(field)) }
        rule.onAllNodesWithContentDescription(field).onLast().performTextReplacement(text)
        rule.waitForIdle()
    }

    @Test
    fun `登录管理，需要时输入验证码，也能改回只查看`() {
        start()
        waitFor("个新验证码")
        waitUntil { model.hub.allKomari.isNotEmpty() }
        rule.runOnIdle { model.editService("k1") }
        waitFor("只能查看节点状态")
        shot("km-view")
        tap("登录管理")
        type("admin", "admin")
        type("密码", "wrong")
        confirm("登录", "用户名或密码不正确")
        rule.onNodeWithContentDescription("密码").performTextReplacement("need-code")
        shot("km-login")
        rule.onAllNodesWithText("登录").onLast().performClick()
        waitFor("输入 6 位验证码")
        rule.onNodeWithContentDescription("验证码").performTextInput("123456")
        rule.onAllNodesWithText("验证").onLast().performClick()
        waitUntil { model.settings == null && model.hub.admins.size == 1 }
        val body = fake.bodies.getValue("POST /api/hub/services/login")
        assertEquals("komari", body.getString("kind"))
        assertEquals("k1", body.getString("id"))
        assertFalse("密码不能留在手机里", app.dataDir.walk().filter { it.isFile }.any { "need-code" in it.readBytes().decodeToString() })
        gone("输入 6 位验证码")
        rule.runOnIdle { model.editService("k1") }
        waitFor("登录管理")
        tap("只查看")
        waitFor("会退出 Komari 里的登录")
        confirm("保存", "已保存")
        waitUntil { model.hub.admins.isEmpty() }
        assertEquals("", fake.bodies.getValue("PUT /api/hub/services/k1").getString("secret"))
    }

    @Test
    fun `登录后才有底栏，登录失效时只能查看`() {
        open()
        shot("km-nodes")
        dock(Tab.PINGS)
        waitFor("上海电信")
        shot("km-pings")
        dock(Tab.KOMARI_SET)
        waitFor("186 MB")
        shot("km-more")
        fake.hub.loginLost = true
        rule.runOnIdle { model.hub.refreshServices() }
        waitUntil { model.hub.admins.isEmpty() }
        waitFor("需要重新登录")
        assertTrue("失效后不能管理", rule.onAllNodesWithText("站点设置").fetchSemanticsNodes().isEmpty())
        dock(Tab.KOMARI)
        waitFor("Komari 需要重新登录")
        shot("km-lost")
        assertEquals("没登录时也能打开设置", listOf(Tab.KOMARI, Tab.KOMARI_SET), model.dockTabs)
        assertTrue("失效后不能新增", rule.onAllNodesWithContentDescription("新增节点").fetchSemanticsNodes().isEmpty())
        tap("Komari 需要重新登录")
        waitUntil { model.settings == SettingsPage.SERVICE }
        assertEquals("k1", model.hub.editingService)
    }

    @Test
    fun `新增节点后给出接入命令`() {
        open()
        rule.onNodeWithContentDescription("新增节点").performClick()
        type("例如 大阪 01", "大阪 01")
        rule.onAllNodesWithText("新增").onLast().performClick()
        waitFor("已创建，等待连接")
        waitFor("••••••••")
        gone("新增节点")
        shot("km-install")
        assertTrue("命令里的密钥不直接显示", rule.onAllNodesWithText("agent-key", substring = true).fetchSemanticsNodes().isEmpty())
        press("复制命令")
        waitUntil { clipboard().orEmpty().endsWith("-e https://status.example.com -t agent-key") }
        press("安装选项")
        waitFor("禁用远程控制")
        tap("禁用远程控制")
        type("服务器打不开 GitHub 时填写", "https://mirror.example.com; reboot")
        submit("完成", "加速地址不正确")
        replace("服务器打不开 GitHub 时填写", "mirror.example.com/")
        shot("km-install-options")
        rule.onAllNodesWithText("完成").onLast().performClick()
        waitFor("已选 2 项")
        press("复制命令")
        waitUntil { clipboard().orEmpty() == "wget -qO- https://mirror.example.com/raw.githubusercontent.com/k/install.sh | sudo bash -s -- -e https://status.example.com -t agent-key --disable-web-ssh --install-ghproxy https://mirror.example.com" }
    }

    @Test
    fun `从节点详情修改资料和删除`() {
        open()
        press("洛杉矶 01")
        waitFor("编辑资料")
        shot("km-node")
        find("删除节点")
        shot("km-node-end")
        tap("编辑资料")
        waitFor("三网直连")
        shot("km-edit")
        replace("例如 香港 01", "洛杉矶 02")
        replace("用分号隔开", "备份，中转")
        find("到期时间")
        shot("km-edit-end")
        replace("0", "9.9")
        confirm("保存", "已保存")
        val body = sent("PATCH nodes/n3")
        assertEquals("洛杉矶 02", body.getString("name"))
        assertEquals("备份;中转", body.getString("tags"))
        assertEquals(9.9, body.getDouble("price"), 0.0)
        assertEquals(30, body.getInt("billing_cycle"))
        assertFalse("没有改的到期时间不提交", body.has("expired_at"))
        press("删除节点")
        waitFor("不能恢复")
        submit("删除", "已删除")
        waitUntil { model.hub.openNode == null && fake.hub.nodes.size == 7 }
    }

    @Test
    fun `流量的额度、重置方式和校准`() {
        open()
        page("traffic", "n3", "本周期已用")
        waitFor("612 GB")
        shot("km-traffic")
        press("流量上限")
        replace("流量上限", "2048")
        submit("保存", "已保存")
        waitUntil { komari.traffic.getLong("traffic_limit") == 2L shl 40 }
        gone("填 0 表示不限流量。1 TB 是 1024 GB。")
        press("校准已用流量")
        replace("下载", "571")
        replace("上传", "66")
        waitFor("612 GB → 637 GB")
        shot("km-calibrate")
        submit("保存", "已校准")
        assertEquals(571L shl 30, sent("POST nodes/n3/traffic/calibrate").getLong("target_down"))
        waitFor("637 GB")
        top("固定天数")
        press("固定天数")
        waitFor("从哪天开始算")
        assertEquals("fixed_days", sent("PUT nodes/n3/traffic").getString("mode"))
        press("立即重置本周期")
        submit("重置", "已重置")
        top("跟随节点")
        press("跟随节点")
        waitFor("按节点程序自己的统计显示")
        gone("校准已用流量")
    }

    @Test
    fun `新增、修改、排序和删除监测`() {
        open(Tab.PINGS)
        waitFor("丢包 12%")
        press("自己的博客")
        waitFor("由哪些节点监测")
        shot("km-task")
        press("东京 02")
        press("显示全部 8 台")
        press("圣何塞 01")
        find("保存")
        shot("km-task-end")
        confirm("保存", "已保存")
        val clients = sent("PUT tasks/5").getJSONArray("clients")
        assertEquals(setOf("n1", "n2", "n3", "n8"), (0 until clients.length()).map { clients.getString(it) }.toSet())
        gone("编辑监测")
        rule.onNodeWithContentDescription("新增监测").performClick()
        waitFor("由哪些节点监测")
        type("例如 上海电信", "北京电信")
        type("one.example.net", "bj-ct.example.com")
        confirm("保存", "已新增")
        assertEquals("新建时默认全部节点", 8, sent("POST tasks").getJSONArray("clients").length())
        gone("新增监测")
        rule.onNodeWithContentDescription("调整顺序").performClick()
        waitFor("监测排序")
        waitFor("北京电信")
        shift("拖动北京电信", -5)
        confirm("保存", "顺序已保存")
        assertEquals("北京电信", komari.tasks.first().getString("name"))
        gone("监测排序")
        press("上海移动")
        find("删除")
        rule.onAllNodesWithText("删除").onLast().performClick()
        waitFor("历史记录会从 Komari 里删除")
        submit("删除", "已删除 上海移动")
        waitUntil { komari.tasks.none { it.getString("name") == "上海移动" } }
    }

    @Test
    fun `站点设置和节点排序`() {
        open(Tab.KOMARI_SET)
        press("站点设置")
        waitFor("站点名称")
        shot("km-site")
        replace("Komari", "北边的服务器")
        submit("保存", "已保存")
        assertEquals("只提交改过的", setOf("sitename"), sent("PATCH settings").keys().asSequence().toSet())
        press("私有站点")
        waitUntil { komari.settings.getBoolean("private_site") }
        komari.failure = "Komari 没有响应"
        press("向访客显示 IP")
        waitFor("Komari 没有响应")
        komari.failure = null
        find("查询服务")
        shot("km-site-end")
        back()
        press("节点排序")
        waitFor("拖动")
        shift("拖动香港 01", -1)
        shot("km-sort")
        confirm("保存", "顺序已保存")
        assertEquals(listOf("n2", "n1"), komari.nodes.take(2).map { it.getString("uuid") })
    }

    @Test
    fun `Komari 自己的通知`() {
        open()
        page("notifications", null, "发送方式")
        shot("km-notify")
        submit("发一条测试", "看看有没有收到")
        press("有人登录后台")
        waitUntil { !komari.settings.getBoolean("login_notification") }
        press("流量用到多少时提醒")
        press("90%")
        waitUntil { komari.settings.getInt("traffic_limit_percentage") == 90 }
        find("离线通知")
        press("东京 02")
        waitFor("离线时通知")
        tap("离线时通知")
        replace("300", "120")
        shot("km-offline")
        submit("保存", "已保存")
        waitFor("离线 2 分钟后")
        assertEquals(120, sent("PUT notifications/offline/n1").getInt("grace_period"))
        top("Webhook 设置")
        press("Webhook 设置")
        waitFor("保存后这里看不到原文")
        shot("km-webhook")
        type("application/json", "; charset=utf-8")
        confirm("保存", "已保存")
        assertFalse("没填写的不覆盖原来的", sent("PUT notifications/webhook").has("url"))
    }

    @Test
    fun `登录设备、日志和维护`() {
        open(Tab.KOMARI_SET)
        press("登录设备")
        waitFor("Chrome · Windows")
        waitFor("修改节点")
        shot("km-sessions")
        rule.onNodeWithContentDescription("退出 Safari · macOS").performClick()
        submit("退出", "已退出 Safari")
        waitUntil { komari.sessions.size == 2 }
        press("全部日志")
        waitFor("操作日志")
        press("显示更早的")
        waitUntil { rule.onAllNodesWithText("显示更早的").fetchSemanticsNodes().isEmpty() }
        runCatching { rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasContentDescription("搜索内容或 IP")) }
        type("搜索内容或 IP", "sessions")
        waitFor("退出全部设备：2 项")
        waitUntil { rule.onAllNodesWithText("修改节点", substring = true).fetchSemanticsNodes().size <= 1 }
        shot("km-logs")
        rule.runOnIdle { model.panel.backTo(0) }
        gone("操作日志：")
        press("清理监控记录")
        waitFor("所有节点的历史负载和延迟都会删除")
        submit("清理", "已清理")
        assertTrue("DELETE records" in komari.requests)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes() = listOf(arrayOf("light"), arrayOf("dark"))
    }
}
