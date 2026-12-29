package com.norhaven.app

import com.norhaven.app.data.Api
import com.norhaven.app.data.ApiException
import com.norhaven.app.data.Mail
import com.norhaven.app.data.Session
import com.norhaven.app.data.normalizeServer
import com.norhaven.app.data.parseSender
import com.norhaven.app.data.parseTime
import com.norhaven.app.data.prettyCode
import com.norhaven.app.data.readable
import com.norhaven.app.data.shortTime
import com.norhaven.app.notify.MailWatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import com.norhaven.app.data.Notice
import com.norhaven.app.data.areaOf
import com.norhaven.app.data.byteText
import com.norhaven.app.data.isNight
import com.norhaven.app.data.spanText
import com.norhaven.app.data.usageText
import com.norhaven.app.notify.NoticeWatcher
import com.norhaven.app.notify.Notifier
import com.norhaven.app.ui.niceTop
import java.time.Duration
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class DataTest {
    private val now = Instant.parse("2026-12-27T13:41:00Z")
    private val shanghai = ZoneId.of("Asia/Shanghai")

    private fun mail(id: Long, at: Instant?, unread: Boolean = true, code: String? = null) =
        Mail(id, "c", "a@b.c", "s", "s@x.y", "a@b.c", "t", "", unread, at, code)

    @Test
    fun `服务器地址只保留域名且默认使用 https`() {
        assertEquals("https://mail.example.com", normalizeServer(" mail.example.com ", false))
        assertEquals("https://mail.example.com:8443", normalizeServer("https://mail.example.com:8443/inbox?a=1", false))
        assertNull(normalizeServer("http://mail.example.com", false))
        assertEquals("http://127.0.0.1:3000", normalizeServer("http://127.0.0.1:3000/", true))
        assertNull(normalizeServer("  ", false))
        assertNull(normalizeServer("ftp://mail.example.com", true))
    }

    @Test
    fun `发件人拆成名称和地址`() {
        assertEquals("云杉笔记" to "a@b.c", parseSender("\"云杉笔记\" <a@b.c>"))
        assertEquals("a" to "a@b.c", parseSender("a@b.c"))
        assertEquals("a" to "a@b.c", parseSender("<a@b.c>"))
        assertEquals("未知发件人", parseSender("").first)
    }

    @Test
    fun `能读懂服务器的各种时间格式`() {
        val expected = Instant.parse("2026-12-27T13:41:00Z")
        listOf("2026-12-27T13:41:00Z", "2026-12-27T21:41:00+08:00", "2026-12-27 21:41:00+0800", "2026-12-27 21:41:00", "Sun, 27 Dec 2026 21:41:00 +0800")
            .forEach { assertEquals(it, expected, parseTime(it, shanghai)) }
        assertEquals(expected, parseTime("2026-12-27 13:41:00", ZoneOffset.UTC))
        assertNull(parseTime("不是时间", shanghai))
    }

    @Test
    fun `列表时间由近到远逐步简化`() {
        fun text(value: String) = shortTime(Instant.parse(value), now, shanghai)
        assertEquals("刚刚", text("2026-12-27T13:40:40Z"))
        assertEquals("29 分钟前", text("2026-12-27T13:12:00Z"))
        assertEquals("09:00", text("2026-12-27T01:00:00Z"))
        assertEquals("昨天 18:22", text("2026-12-26T10:22:00Z"))
        assertEquals("12-19", text("2026-12-19T10:22:00Z"))
        assertEquals("2025-12-19", text("2025-12-19T10:22:00Z"))
    }

    @Test
    fun `验证码显示时分段`() {
        assertEquals("640 271", prettyCode("640271"))
        assertEquals("8830", prettyCode("8830"))
        assertEquals("AB12CD", prettyCode("AB12CD"))
    }

    @Test
    fun `只提醒上次之后到达的未读新邮件`() {
        val recent = now.minusSeconds(60)
        val mails = listOf(
            mail(12, recent), mail(11, recent.minusSeconds(60)), mail(10, recent), mail(13, recent, unread = false), mail(14, now.minusSeconds(90_000)),
        )
        assertEquals(listOf(11L, 12L), MailWatcher.selectNew(mails, 10, now).map { it.id })
        assertEquals(emptyList<Mail>(), MailWatcher.selectNew(mails, -1, now))
        assertEquals(5, MailWatcher.selectNew((1L..20L).map { mail(it, recent) }, 0, now).size)
    }

    @Test
    fun `总览只放一小时内的验证码`() {
        val code = mail(3, now.minusSeconds(60), code = "123456")
        val old = mail(2, now.minusSeconds(7200), code = "654321")
        val home = MailModel.buildHome(listOf(code, old, mail(1, now)), 2, now)
        assertEquals(listOf(code), home.codes)
        assertEquals(2, home.unreadTotal)
    }

    @Test
    fun `模块按保存的顺序排，没排过的在最后，没读到的不丢`() {
        val modules = listOf("mail", "komari", "svc-a", "svc-b").map { Module(it, it, it) }
        fun keys(saved: String?) = ModuleOrder.of(saved).sort(modules) { it.key }.map { it.key }
        assertEquals(modules.map { it.key }, keys(null))
        assertEquals(listOf("svc-b", "mail", "komari", "svc-a"), keys("svc-b,gone,-mail,svc-b,,-"))
        val order = ModuleOrder.of("svc-b,gone,-mail")
        assertEquals(setOf("mail"), order.hidden)
        assertEquals("mail 换到前面后仍是隐藏的，gone 还留着", "-mail,svc-b,gone", order.arrange(listOf("mail", "svc-b")).save())
        assertEquals("svc-b,gone,mail,-komari", order.show("mail", true).show("komari", false).save())
    }

    @Test
    fun `看板的卡片默认跟着模块的顺序，单独排过以后不再跟着变`() {
        val modules = listOf(Module("mail", "mail", "邮件"), Module("svc-a", "npm", "反向代理"))
        fun cards(list: List<Module>, saved: String? = null, counts: String? = null) = BoardCard.all(list, ModuleOrder.of(saved), saved != null, BoardCard.countsOf(counts))
        assertEquals(listOf("alerts", "mail", "notices", "svc-a"), cards(modules).map { it.key })
        assertEquals("没有邮件时通知在模块前面", listOf("alerts", "notices", "svc-a"), cards(modules.drop(1)).map { it.key })
        val saved = cards(modules + Module("svc-new", "substore", "订阅"), "svc-a,-notices,alerts,mail", "mail=5,alerts=99,svc-new=1")
        assertEquals("新添加的在最后", listOf("svc-a", "notices", "alerts", "mail", "svc-new"), saved.map { it.key })
        assertEquals(listOf("notices"), saved.filter { !it.shown }.map { it.key })
        assertEquals("不能选的条数按默认", listOf(5, 3, 1), listOf("mail", "alerts", "svc-new").map { key -> saved.first { it.key == key }.count })
        assertEquals(mapOf("a=b" to 2, "mail" to 3), BoardCard.countsOf(BoardCard.save(mapOf("a=b" to 2, "mail" to 3))))
    }

    @Test
    fun `每个底栏页面都归在一种模块下`() {
        assertEquals(PanelModel.KINDS, Tab.entries.filter { it.outside }.map { it.kind }.toSet())
        assertEquals(listOf(Tab.CERTS, Tab.SITES, Tab.FILES, Tab.SUBS, Tab.RENEWALS), listOf("npm" to "certificates", "npm" to "proxy-hosts", "substore" to "file", "substore" to "sub", "renewlet" to "item").map { (kind, page) -> Tab.under(kind, page) })
        assertEquals(StartModule("svc-1", "npm", "反向\n代理"), StartModule.of(StartModule("svc-1", "npm", "反向\n代理").save()))
        assertEquals("旧版或写坏的设置当作没有", listOf(null, null, null), listOf(null, "mail", "x\ny\nz").map(StartModule::of))
    }

    @Test
    fun `流量、时长和地区的写法`() {
        assertEquals(listOf("0 B", "999 B", "1 KB", "8.2 MB", "612 GB", "1 TB"), listOf(0.0, 999.0, 1024.0, 8.2 * (1 shl 20), 612.0 * (1 shl 30), 1024.0 * (1 shl 30)).map(::byteText))
        assertEquals("4.9 / 8 GB", usageText((4.9 * (1L shl 30)).toLong(), 8L shl 30))
        assertEquals("512 MB / 2 GB", usageText(512L shl 20, 2L shl 30))
        assertEquals(listOf("42 天", "3 小时", "1 分钟"), listOf(Duration.ofDays(42), Duration.ofMinutes(190), Duration.ofSeconds(5)).map(::spanText))
        assertEquals(listOf("亚洲", "美洲", "欧洲", "其他"), listOf("hk", "US", "DE", "").map(::areaOf))
        assertEquals(listOf(true, true, false, false), listOf(23, 7, 8, 22).map(::isNight))
    }

    @Test
    fun `图表的最大刻度取整，且不低于数据`() {
        assertEquals(listOf(50.0, 100.0, 200.0, 1.0), listOf(42.0, 100.0, 101.0, 0.7).map { niceTop(it) })
        assertEquals(10.0 * (1 shl 20), niceTop(8.0 * (1 shl 20), 1024.0), 0.1)
        for (value in listOf(1.0, 999.0, 1001.0, 1023.0, 5e5, 1e6, 3.3e9)) assertTrue("$value", niceTop(value, 1024.0) >= value * 0.999)
    }

    @Test
    fun `通知按来源设置和时间决定响不响`() {
        val plain = Notice(5, "a", "脚本", "script", "标题", "", alert = false, unread = true, at = now, nightMute = true)
        assertEquals(listOf("notice", "notice-quiet"), listOf(12, 23).map { Notifier.channelOf(plain, it) })
        assertEquals("告警不受夜间静音影响", "alert", Notifier.channelOf(plain.copy(alert = true), 23))
        assertEquals("静音的来源始终不响", "notice-quiet", Notifier.channelOf(plain.copy(alert = true, silent = true), 12))
        val items = listOf(plain, plain.copy(id = 6, remind = false), plain.copy(id = 7, unread = false), plain.copy(id = 8, at = now.minusSeconds(90_000)), plain.copy(id = 9))
        assertEquals(listOf(5L, 9L), NoticeWatcher.selectNew(items, 4, now).map { it.id })
        assertTrue(NoticeWatcher.selectNew(items, -1, now).isEmpty())
    }

    @Test
    fun `刷新开头时保留已加载的更早邮件并去掉已删除的`() {
        val old = (1L..6L).map { mail(it, now.minusSeconds(it * 60)) }
        val head = listOf(mail(9, now), old[0], old[2])
        assertEquals(listOf(9L, 1L, 3L, 4L, 5L, 6L), MailModel.mergeHead(head, old).map { it.id })
    }

    @Test
    fun `错误提示来自服务器且密码错误有说明`() = runBlocking {
        val fake = FakeServer()
        val api = Api(Session(fake.url, FakeServer.PASSWORD))
        api.check()
        assertEquals("mail not found", assertThrows(ApiException::class.java) { runBlocking { api.mail(999) } }.message)
        val wrong = assertThrows(ApiException::class.java) { runBlocking { Api(Session(fake.url, "wrong")).check() } }
        assertEquals(401, wrong.code)
        assertEquals("密码不正确", wrong.message)
    }

    @Test
    fun `实时连接能区分新邮件和已读`() {
        val fake = FakeServer()
        fake.events = ": connected\n\n: ping\n\nevent: mail\ndata: {\"id\": 5}\n\nevent: mail\ndata: {\"type\": \"mark_read\", \"data\": {\"id\": 7, \"updated\": 1}}\n\nevent: notice\ndata: {\"type\": \"notice\", \"data\": {\"id\": 8}}\n\nevent: notice\ndata: {\"type\": \"notice_read\", \"data\": {\"noticeId\": 9}}\n\n"
        val seen = mutableListOf<Long?>()
        var opened = 0
        val read = mutableListOf<Long?>()
        Api(Session(fake.url, FakeServer.PASSWORD)).listen({}, { opened++ }, { read += it }) { seen += it }
        assertEquals(1, opened)
        assertEquals(listOf(null, 7L, null, null), seen)
        assertEquals("通知编号不能当成邮件编号", listOf(9L), read)
    }

    @Test
    fun `取消请求不会当成网络错误`() = runBlocking {
        val fake = FakeServer().apply { delayMs = 3000 }
        var failure: Throwable? = null
        val job = launch(Dispatchers.Default) {
            try {
                Api(Session(fake.url, FakeServer.PASSWORD)).check()
            } catch (error: Throwable) {
                failure = error
                throw error
            }
        }
        delay(500)
        job.cancelAndJoin()
        assertTrue("$failure", failure is CancellationException)
    }

    @Test
    fun `返回内容不对时给出提示而不是崩溃`() {
        val fake = FakeServer()
        val api = Api(Session(fake.url, FakeServer.PASSWORD))
        for (content in listOf("<html>其他网站</html>", "{}", "")) {
            fake.garbage = content
            val error = assertThrows(ApiException::class.java) { runBlocking { api.mails(limit = 5) } }
            assertTrue(error.readable(), "请检查服务器地址" in error.readable())
        }
    }
}
