package com.norhaven.app

import android.app.Application
import android.app.NotificationManager
import android.app.job.JobScheduler
import com.norhaven.app.data.Session
import com.norhaven.app.data.Store
import com.norhaven.app.notify.Hub
import com.norhaven.app.notify.Link
import com.norhaven.app.notify.MailService
import com.norhaven.app.notify.Notifier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 后台连接：收到事件后提醒、断开后重连、密码失效后停止。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ServiceTest {
    private val fake = FakeServer()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val notifications get() = app.getSystemService(NotificationManager::class.java).activeNotifications
    private val service = Robolectric.buildService(MailService::class.java)
    private var started = false

    @Before
    fun setUp() {
        FakeKeyStore.install()
        Notifier.createChannels(app)
        Hub.link.value = Link.OFF
        Hub.visible = false
    }

    @After
    fun tearDown() {
        if (started) service.destroy()
    }

    private fun waitUntil(message: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue(message, System.currentTimeMillis() < deadline)
            Thread.sleep(50)
        }
    }

    private fun start(password: String) {
        Store(app).apply {
            saveSession(Session(fake.url, password))
            lastMailId = 4
            keepConnected = true
        }
        started = true
        service.create().startCommand(0, 1)
    }

    @Test
    fun `断线期间的新邮件在重连后补上提醒`() {
        fake.events = ": connected\n\n"
        start(FakeServer.PASSWORD)
        assertNotNull(shadowOf(service.get()).lastForegroundNotification)
        waitUntil("应当查询过邮件") { fake.requests.any { it.startsWith("GET /api/mails?") } }
        assertTrue(notifications.none { it.tag == "mail" })

        val added = fake.add("新发件人 <new@example.com>", "你的验证码", 0, code = "112233")
        waitUntil("重连后应当提醒新邮件") { notifications.any { it.tag == "mail" } }
        assertEquals(added.getInt("id"), notifications.single { it.tag == "mail" }.id)
        assertTrue(fake.requests.count { it == "GET /api/events" } >= 2)
    }

    @Test
    fun `密码失效后停止连接并提示重新登录`() {
        start("wrong")
        waitUntil("应当停止服务") { shadowOf(service.get()).isStoppedBySelf }
        assertEquals(Link.DENIED, Hub.link.value)
        assertTrue(notifications.any { it.notification.extras.getString("android.title") == "需要重新登录" })
        assertEquals(1, fake.requests.count { it == "GET /api/events" })
    }

    @Test
    fun `使用系统推送时只在打开 App 期间连接，没有常驻通知`() {
        Store(app).saveSession(Session(fake.url, FakeServer.PASSWORD))
        MailService.sync(app)
        assertNull("后台不启动连接", shadowOf(app).nextStartedService)
        Hub.visible = true
        MailService.sync(app)
        assertNotNull(shadowOf(app).nextStartedService)
        started = true
        service.create().startCommand(0, 1)
        waitUntil("打开 App 时应当连接") { fake.requests.any { it == "GET /api/events" } }
        assertTrue("不应出现常驻通知", notifications.none { it.id == Notifier.KEEP_ALIVE_ID })
        Hub.visible = false
        MailService.sync(app)
        assertNotNull("离开 App 后断开", shadowOf(app).nextStoppedService)
    }

    @Test
    fun `关闭通知后停止服务和定时检查`() {
        Store(app).saveSession(Session(fake.url, FakeServer.PASSWORD))
        Store(app).keepConnected = true
        val jobs = app.getSystemService(JobScheduler::class.java)
        MailService.sync(app)
        assertEquals(1, jobs.allPendingJobs.size)
        assertEquals(MailService::class.java.name, shadowOf(app).nextStartedService.component?.className)
        Store(app).notify = false
        MailService.sync(app)
        assertEquals(0, jobs.allPendingJobs.size)
        assertNotNull(shadowOf(app).nextStoppedService)
        assertNull(shadowOf(app).nextStartedService)
    }
}
