package com.norhaven.app

import android.app.Application
import android.app.NotificationManager
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.norhaven.app.data.Store
import com.norhaven.app.data.strings
import com.norhaven.app.notify.NoticeWatcher
import com.norhaven.app.notify.Push
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config

/** 直接接入 Mailpit：连接、看邮件、按地址查看、清空和提醒。 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w390dp-h844dp-xhdpi")
class MailpitScreenTest(theme: String) : ScreenCase(theme) {
    private val pit get() = fake.hub.pit
    private val texts: (String) -> Int = { text -> rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size }

    private fun open() {
        fake.hub.addMailpit()
        openPanel("mailpit", "今天收到")
        settle()
    }

    @Test
    fun `填地址就能连接，邮件里不再重复`() {
        addModule("Mailpit", "没有设置就留空")
        waitFor("如果 cmail 也在同步")
        shot("pit-login")
        assertEquals("没接入前仍在邮件里", 3, model.mail.mailboxes.size)
        rule.onAllNodesWithContentDescription("http://mailpit:8025").onLast().performTextInput("http://mailpit:8025")
        rule.onAllNodesWithText("连接").onLast().performScrollToIfNeeded().performClick()
        saved()
        assertEquals("mailpit Mailpit http://mailpit:8025", fake.bodies.getValue("POST /api/hub/services/login").let { "${it.getString("kind")} ${it.getString("name")} ${it.getString("baseUrl")}" })
        waitUntil { model.mail.mailboxes.size == 2 }
        rule.runOnIdle { model.settings = null }
        openMail()
        waitUntil { model.mail.inbox.loaded && model.mail.inbox.items.none { it.fromMailpit } }

        rule.runOnIdle { model.editService("p1") }
        waitFor("保存")
        rule.onAllNodesWithContentDescription("例如 Mailpit").onLast().performTextReplacement("测试邮箱")
        rule.onAllNodesWithText("保存").onLast().performScrollToIfNeeded().performClick()
        waitUntil { model.hub.services!!.any { it.name == "测试邮箱" } }
    }

    @Test
    fun `总览显示未读和验证码`() {
        fake.hub.addMailpit()
        pit.mails.removeIf { it.getString("id") == "a1" }
        pit.add("new", "支付平台", "pay@pay.example", "shop@pit.example", "Mailpit 测试验证码", 1, "771902")
        start()
        waitFor("封未读")
        find("3 封未读")
        find("Mailpit 测试验证码")
        shot("pit-overview")
        tap("复制 771 902")
        assertEquals("771902", clipboard())
        press("Mailpit 测试验证码")
        waitUntil { model.tab == Tab.PIT_INBOX && model.panel.pages.lastOrNull() == Spot("message", "new") }
    }

    @Test
    fun `收件页筛选、搜索和翻页`() {
        open()
        waitFor("3 封未读")
        waitFor("新验证码")
        shot("pit-inbox")
        assertEquals(FakeMailpit.PAGE, model.panel.mailpit.list.items.size)
        find("旧邮件 59")
        assertEquals(65, model.panel.mailpit.list.items.size)
        rule.runOnIdle { model.panel.mailpit.show(PitView(filter = PitFilter.CODE)) }
        settle()
        assertEquals(2, model.panel.mailpit.list.items.size)
        shot("pit-codes")
        rule.onNodeWithContentDescription("搜索").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("verification")
        waitUntil { model.panel.mailpit.list.loaded && model.panel.mailpit.list.items.size == 1 }
        rule.runOnIdle { model.closeSearch = true }
        waitUntil { model.panel.mailpit.view.keyword.isEmpty() }
        settle()
        rule.onNodeWithContentDescription("全部标为已读").performClick()
        waitFor("已全部标为已读")
        settle()
        waitFor("没有未读")
        assertEquals(0, pit.mails.count { it.getBoolean("unread") })
    }

    @Test
    fun `打开邮件后标为已读，能下载附件和删除`() {
        open()
        press("您的包裹已到达驿站")
        waitFor("取件说明.pdf")
        waitFor("shop@pit.example")
        shot("pit-file")
        assertEquals(2, model.panel.mailpit.home!!.unread)
        rule.onNodeWithContentDescription("复制收件地址 shop@pit.example").performClick()
        assertEquals("shop@pit.example", clipboard())
        press("取件说明.pdf")
        waitUntil { fake.requests.any { it == "GET /api/hub/services/p1/files/a3/2" } }
        press("删除")
        waitFor("无法恢复")
        shot("pit-delete")
        assertTrue("确认前不能删除", pit.mails.any { it.getString("id") == "a3" })
        submit("删除", "已删除")
        waitUntil { model.panel.pages.isEmpty() }
        assertEquals(listOf("a3"), pit.bodies.getValue("POST messages/delete").strings("ids"))
        assertEquals(0, texts("您的包裹已到达驿站"))

        rule.runOnIdle { model.panel.go("message", "a1") }
        waitFor("640 271")
        settle()
        shot("pit-mail")
        back()
        rule.runOnIdle { model.panel.go("message", "gone") }
        waitFor("已经不在 Mailpit 里了")
    }

    @Test
    fun `按地址查看和清空`() {
        open()
        dock(Tab.PIT_ADDRESSES)
        waitFor("4 个地址收到过邮件")
        waitFor("不用先建邮箱")
        shot("pit-addresses")
        tap("dev@pit.example")
        waitUntil { model.tab == Tab.PIT_INBOX && model.panel.mailpit.list.loaded }
        settle()
        waitFor("1 封未读")
        assertTrue("只看一个地址时不能全部标为已读", rule.onAllNodesWithContentDescription("全部标为已读").fetchSemanticsNodes().isEmpty())
        assertEquals(setOf("a2", "a5"), model.panel.mailpit.list.items.map { it.id }.toSet())
        shot("pit-one-address")

        dock(Tab.PIT_ADDRESSES)
        rule.onAllNodesWithText("load@pit.example").onLast().performTouchInput { longClick() }
        waitFor("清空它的邮件")
        tap("清空它的邮件")
        waitFor("60 封邮件会从 Mailpit 里删除")
        assertEquals(65, pit.mails.size)
        submit("清空", "已清空 60 封邮件")
        assertEquals("load@pit.example", pit.bodies.getValue("POST messages/clear").getString("address"))
        assertEquals("看着别的地址时不受影响", "dev@pit.example", model.panel.mailpit.view.address)
        gone("load@pit.example")
    }

    @Test
    fun `设置里能清空全部、停用和移除`() {
        open()
        dock(Tab.PIT_SET)
        waitFor("65 封")
        shot("pit-settings")
        press("清空所有邮件")
        waitFor("65 封邮件会全部删除")
        submit("清空", "已清空 65 封邮件")
        assertTrue(pit.bodies.getValue("POST messages/clear").getBoolean("all"))
        press("提醒和验证码")
        waitFor("锁屏显示验证码")
        back()
        find("移除模块")
        dock(Tab.PIT_INBOX)
        waitFor("还没有邮件")
        shot("pit-empty")
    }

    @Test
    fun `读不到时说明原因，能重试`() {
        fake.hub.addMailpit()
        pit.failure = "连不上 Mailpit，请检查地址"
        start()
        waitUntil { model.hub.services?.any { it.kind == "mailpit" } == true }
        rule.runOnIdle { model.enter(model.hub.services!!.first { it.kind == "mailpit" }) }
        waitFor("连不上 Mailpit")
        shot("pit-error")
        pit.failure = null
        rule.runOnIdle { model.panel.reload() }
        waitFor("3 封未读")
    }

    @Test
    fun `新邮件提醒像邮件一样，点开就是那封`() = runBlocking {
        fake.hub.addMailpit()
        start()
        waitFor("封未读")
        settle()
        val session = model.session!!
        NoticeWatcher.check(app, session)
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.cancelAll()
        val notice = fake.hub.addPitNotice("a1", "验证码 640271 · 云杉笔记", "登录验证码\n发给 shop@pit.example", "640271")
        val data = JSONObject().put("title", notice.getString("title")).put("body", notice.getString("body")).put("noticeId", notice.getLong("id")).put("sourceName", "Mailpit").put("kind", "mailpit")
            .put("silent", false).put("nightMute", false).put("code", "640271").put("mail", notice.getJSONObject("mail"))
        Push.onContent(app, data.toString().toByteArray())!!.join()
        NoticeWatcher.check(app, session)
        val shown = manager.activeNotifications.single { it.tag == "notice" }
        assertEquals("验证码 640 271", shown.notification.extras.getString("android.title"))
        assertEquals("mail", shown.notification.channelId)
        assertTrue(shown.notification.actions.any { "复制" in it.title })

        rule.runOnIdle { model.openMailpit("p1", "a1") }
        waitUntil { model.tab == Tab.PIT_INBOX && model.panel.pages.lastOrNull() == Spot("message", "a1") }
        waitFor("640 271")
        settle()
        notice.put("unread", false)
        NoticeWatcher.check(app, session)
        assertTrue("读过后收起", manager.activeNotifications.none { it.tag == "notice" })

        rule.runOnIdle { model.openMailpit("p1", "") }
        waitUntil { model.panel.pages.isEmpty() }
        assertNull(model.settings)
        // 新邮件不混在通知里。
        rule.runOnIdle { model.hub.loadNotices(reset = true) }
        settle()
        assertFalse(model.hub.notices.items.any { it.mail != null })
        assertTrue(Store(app).notify)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes() = listOf(arrayOf("light"), arrayOf("dark"))
    }
}
