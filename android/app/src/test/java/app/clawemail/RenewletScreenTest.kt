package app.clawemail

import android.app.Application
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import app.clawemail.data.objects
import app.clawemail.data.strings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config

/** 登录 Renewlet，以及它的各个页面。 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w390dp-h844dp-xhdpi")
class RenewletScreenTest(theme: String) : ScreenCase(theme) {
    private val renewlet get() = fake.hub.renewlet
    private fun sent(route: String) = renewlet.bodies.getValue(route)

    private fun open(text: String, vararg spots: Spot) {
        fake.hub.addRenewlet()
        openPanel("renewlet", "未来 30 天要付", *spots)
        find(text)
        waitFor(text)
    }

    @Test
    fun `用账号登录，或改用只读 Token`() {
        openPage(SettingsPage.SERVICES, "添加服务")
        tap("添加服务")
        waitFor("选择服务")
        tap("Renewlet")
        waitFor("只读 Token")
        rule.onAllNodesWithContentDescription("https://renewlet.example.com").onFirst().performTextReplacement("https://renew.example.com")
        type("admin@example.com", "me@example.com")
        type("密码", "need-code")
        shot("rl-login")
        rule.onAllNodesWithText("登录").onLast().performScrollToIfNeeded().performClick()
        waitFor("输入 6 位验证码")
        type("验证码", "123456")
        rule.onAllNodesWithText("验证").onLast().performClick()
        waitUntil { model.hub.editingService == null }
        assertEquals("renewlet  ", fake.bodies.getValue("POST /api/hub/services/login").let { it.getString("kind") + " " + it.getString("shareUrl") + " " + it.getString("token") })

        rule.runOnIdle { model.hub.editingService = "r1" }
        waitFor("已保存，没改过就不用填")
        tap("只读 Token")
        type("重新登录时填写", "rlt_abc")
        rule.onAllNodesWithText("重新登录").onLast().performScrollToIfNeeded().performClick()
        waitUntil { model.hub.editingService == null }
        assertEquals("rlt_abc ", fake.bodies.getValue("POST /api/hub/services/login").let { it.getString("token") + " " + it.getString("password") })
    }

    @Test
    fun `主页按日期排列，能进入详情`() {
        fake.hub.addRenewlet()
        start()
        waitFor("香港 VPS 明天到期")
        shot("rl-overview")
        tap("香港 VPS 明天到期")
        waitFor("需要手动续费")
        back()
        waitFor("约 ¥279.93")
        waitFor("$20.99 ＋ ¥133，按当天汇率换算")
        waitFor("过期 3 天")
        shot("rl-home")
        dock(Tab.RENEW_MORE)
        waitFor("导出")
        assertTrue(rule.onAllNodesWithContentDescription("新增续费项目").fetchSemanticsNodes().isEmpty())
        shot("rl-more")
        dock(Tab.RENEWALS)
        rule.onNodeWithContentDescription("搜索").performClick()
        waitFor("全部分类")
        type("搜索名称、备注或标签", "备份")
        gone("音乐会员")
        waitFor("香港 VPS")
        rule.onAllNodesWithContentDescription("清空").onLast().performClick()
        press("已暂停或取消")
        waitFor("游戏月卡")
        shot("rl-list")
    }

    @Test
    fun `续费和删除`() {
        open("2025 年 3 月 29 日", Spot("item", "vps"))
        shot("rl-item")
        press("已续费")
        waitFor("改为")
        shot("rl-renew")
        rule.onNodeWithContentDescription("价格").performTextReplacement("9")
        submit("确认", "下次续费：1 月 29 日")
        val body = sent("POST subscriptions/vps/renew")
        assertEquals("continue 2026-12-29 9 2027-01-29", listOf("mode", "expectedNextBillingDate", "price", "nextBillingDate").joinToString(" ") { body.getString(it) })
        assertTrue(body.has("expectedUpdatedAt") && !body.has("startDate"))

        rule.runOnIdle { model.panel.go("item", "late") }
        waitFor("已过期 3 天")
        press("已续费")
        press("从今天重新算")
        submit("确认", "下次续费：2027 年 12 月 28 日")
        assertEquals("restart 2026-12-28", sent("POST subscriptions/late/renew").let { it.getString("mode") + " " + it.getString("startDate") })
        gone("确认")
        press("删除")
        waitFor("记录会保留")
        shot("rl-delete")
        submit("删除", "已删除旧域名")
        assertTrue("DELETE subscriptions/late" in renewlet.requests)
    }

    @Test
    fun `修改项目，填写分摊的人`() {
        open("官网", Spot("item", "vps"), Spot("edit", "vps"))
        shot("rl-edit")
        rule.onNodeWithContentDescription("0.00").performTextReplacement("10")
        press("提前提醒")
        press("7 天")
        press("更多")
        find("和别人分摊")
        shot("rl-edit-more")
        press("和别人分摊")
        press("添加一个人")
        type("例如 小王", "小张")
        shot("rl-member")
        press("完成")
        waitFor("小张")
        confirm("保存", "已保存")
        val body = sent("PATCH subscriptions/vps")
        assertEquals(setOf("price", "reminderDays", "costSharing", "expectedUpdatedAt"), body.keys().asSequence().toSet())
        assertEquals("小张", body.getJSONObject("costSharing").objects("members").single().getString("name"))
    }

    @Test
    fun `新增项目，选择日期和周期`() {
        open("香港 VPS")
        rule.onNodeWithContentDescription("新增续费项目").performClick()
        waitFor("下次续费")
        find("保存")
        rule.onAllNodesWithText("保存").onLast().performClick()
        waitFor("请填写名称")
        type("例如 香港 VPS", "新域名")
        type("0.00", "60")
        tap("2027-01-28")
        waitFor("确定")
        shot("rl-date")
        tap("确定")
        press("每月")
        press("只付一次")
        press("有使用期限")
        type("例如 1", "2")
        waitFor("到期时间：2028 年 12 月 28 日")
        shot("rl-new")
        confirm("保存", "已添加")
        val body = sent("POST subscriptions")
        assertEquals("新域名 60 one-time 2028-12-28 year", listOf("name", "price", "billingCycle", "nextBillingDate", "oneTimeTermUnit").joinToString(" ") { body.getString(it) })
    }

    @Test
    fun `日历和统计`() {
        open("香港 VPS")
        dock(Tab.CALENDAR)
        waitFor("2026 年 12 月")
        waitFor("香港 VPS")
        rule.onNodeWithContentDescription("下个月").performClick()
        waitFor("1 月 12 日")
        rule.onNodeWithContentDescription("1 月 1 日，1 项要付").performClick()
        gone("音乐会员")
        shot("rl-calendar")
        dock(Tab.STATS)
        waitFor("平均每月")
        waitFor("超出 ¥15.91")
        rule.onNodeWithContentDescription("2027 年 1 月", substring = true).performClick()
        waitFor("example.org")
        shot("rl-stats")
        tap("只算自己的")
        waitFor("¥105.91")
        find("支付宝")
        shot("rl-stats-more")
    }

    @Test
    fun `分类、设置和提醒渠道`() {
        open("服务器", Spot("lists"))
        press("服务器")
        rule.onNodeWithContentDescription("名称").performTextReplacement("VPS")
        press("完成")
        shift("拖动生产力", 1)
        shot("rl-lists")
        confirm("保存", "已保存")
        val saved = sent("PUT custom-config").objects("categories")
        assertEquals(listOf("VPS", "娱乐", "生产力"), saved.take(3).map { it.getJSONObject("labels").getString("zh-CN") })
        press("货币")
        waitFor("CNY 人民币")
        shot("rl-currencies")

        rule.runOnIdle { model.panel.go("settings") }
        waitFor("每月预算")
        shot("rl-settings")
        rule.onNodeWithContentDescription("0").performTextReplacement("200")
        confirm("保存", "已保存")
        assertEquals("""{"monthlyBudget":"200"}""", sent("PUT settings").toString())
        find("立即检查并发送")
        shot("rl-channels")
        press("立即检查并发送")
        waitFor("已发送到 Telegram")
        press("钉钉机器人")
        waitFor("加签密钥")
        press("清除已保存的加签密钥")
        press("启用")
        shot("rl-channel")
        confirm("发送测试提醒", "没有填写机器人地址")
        confirm("保存", "已保存")
        assertEquals(listOf("telegram", "dingtalk"), sent("PUT settings").strings("enabledChannels"))
        assertEquals("clear", sent("PUT settings").getJSONObject("secretUpdates").getJSONObject("dingtalkSecret").getString("action"))

        rule.runOnIdle { model.panel.go("history") }
        waitFor("旧域名")
        tap("失败")
        gone("香港 VPS")
        rule.onAllNodesWithText("旧域名").onLast().performClick()
        waitFor("Telegram：Unauthorized")
        shot("rl-history")
    }

    @Test
    fun `日历订阅、公开状态页和 Token`() {
        open("单个项目", Spot("feeds"))
        press("全部项目")
        waitFor("添加到日历应用里使用")
        submit("开启", "已开启")
        waitFor("复制链接")
        shot("rl-feed")
        tap("复制链接")
        assertEquals("https://renew.example.com/calendar/old.ics", clipboard())
        tap("换一个新链接")
        waitFor("原来的链接马上失效")
        submit("更换", "已换成新链接")
        tap("关闭日历订阅")
        waitFor("用到它的日历不再更新")
        submit("关闭", "已关闭")
        waitFor("添加到日历应用里使用")
        rule.onAllNodesWithContentDescription("关闭").onLast().performClick()

        rule.runOnIdle { model.panel.go("public") }
        waitFor("没有开启")
        submit("开启", "已开启")
        press("显示价格")
        waitFor("已保存")
        shot("rl-public")
        assertEquals("""{"showPrices":true,"hideExpired":false,"hideLifetime":true}""", sent("PATCH public-status-page").toString())

        rule.runOnIdle { model.panel.go("tokens") }
        waitFor("Norhaven 正在用")
        rule.onAllNodesWithContentDescription("新增").onLast().performClick()
        waitFor("例如 家里的看板")
        type("例如 家里的看板", "看板")
        tap("创建")
        waitFor("只显示这一次")
        shot("rl-token")
        tap("复制")
        assertEquals("rlt_new-token", clipboard())
        press("看板")
        submit("删除", "已删除 Token")
    }

    @Test
    fun `只读时不能修改，登录到期仍能查看`() {
        fake.hub.addRenewlet()
        fake.hub.loginLost = true
        renewlet.readonly("login", "登录已到期，需要输入验证码")
        start()
        waitFor("香港 VPS 明天到期")
        rule.runOnIdle { model.enter(model.hub.services!!.first { it.kind == "renewlet" }) }
        waitFor("暂时只能查看")
        assertTrue(rule.onAllNodesWithContentDescription("新增续费项目").fetchSemanticsNodes().isEmpty())
        shot("rl-readonly")
        dock(Tab.RENEW_MORE)
        waitFor("暂时只能查看")
        assertFalse(rule.onAllNodesWithText("设置和提醒渠道").fetchSemanticsNodes().isNotEmpty())
        rule.runOnIdle { model.panel.go("item", "vps") }
        waitFor("打开官网")
        assertTrue(rule.onAllNodesWithText("已续费").fetchSemanticsNodes().isEmpty())
        back()
        press("重新登录")
        waitFor("已保存，没改过就不用填")
        shot("rl-relogin")
        rule.onAllNodesWithText("重新登录").onLast().performScrollToIfNeeded().performClick()
        waitUntil { model.hub.editingService == null }
        waitFor("正常")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes() = listOf(arrayOf("light"), arrayOf("dark"))
    }
}
