package app.clawemail

import app.clawemail.data.Api
import app.clawemail.data.ApiException
import app.clawemail.data.Mail
import app.clawemail.data.Session
import app.clawemail.data.normalizeServer
import app.clawemail.data.parseSender
import app.clawemail.data.parseTime
import app.clawemail.data.prettyCode
import app.clawemail.data.readable
import app.clawemail.data.shortTime
import app.clawemail.notify.MailWatcher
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
    fun `首页验证码不会在未读里重复出现`() {
        val code = mail(3, now.minusSeconds(60), code = "123456")
        val old = mail(2, now.minusSeconds(7200), code = "654321")
        val read = mail(1, now.minusSeconds(9000), unread = false)
        val home = AppModel.buildHome(listOf(code, old, read), listOf(code, old), 2, now)
        assertEquals(listOf(code), home.codes)
        assertEquals(listOf(old), home.unread)
        assertEquals(listOf(read), home.earlier)
        assertEquals(2, home.unreadTotal)
    }

    @Test
    fun `刷新开头时保留已加载的更早邮件并去掉已删除的`() {
        val old = (1L..6L).map { mail(it, now.minusSeconds(it * 60)) }
        val head = listOf(mail(9, now), old[0], old[2])
        assertEquals(listOf(9L, 1L, 3L, 4L, 5L, 6L), AppModel.mergeHead(head, old).map { it.id })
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
        fake.events = ": connected\n\n: ping\n\nevent: mail\ndata: {\"id\": 5}\n\nevent: mail\ndata: {\"type\": \"mark_read\", \"data\": {\"id\": 7, \"updated\": 1}}\n\n"
        val seen = mutableListOf<Long?>()
        var opened = 0
        Api(Session(fake.url, FakeServer.PASSWORD)).listen({}, { opened++ }, { seen += it })
        assertEquals(1, opened)
        assertEquals(listOf(null, 7L), seen)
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
