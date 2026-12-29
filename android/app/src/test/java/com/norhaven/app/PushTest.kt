package com.norhaven.app

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import org.unifiedpush.android.connector.data.PushMessage
import com.norhaven.app.notify.PushReceiver
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.norhaven.app.data.Session
import com.norhaven.app.data.Store
import com.norhaven.app.notify.Hub
import com.norhaven.app.notify.MailWatcher
import com.norhaven.app.notify.Notifier
import com.norhaven.app.notify.NoticeWatcher
import com.norhaven.app.notify.Push
import com.norhaven.app.notify.PushRegistrar
import com.norhaven.app.notify.PushState
import com.norhaven.app.notify.PushTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 代替手机谷歌服务：申请后立即给出推送地址，[url] 为空时不响应。 */
class FakeRegistrar(var url: String? = "https://push.example/device-1") : PushRegistrar {
    var unregistered = false

    override fun register(context: Context, serverKey: String) {
        url?.let { Push.onTarget(context, PushTarget(it, "public", "auth")) }
    }

    override fun unregister(context: Context) {
        unregistered = true
    }
}

/** 系统推送：开启、失败提示、提醒去重和关闭。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PushTest {
    private val fake = FakeServer()
    private val registrar = FakeRegistrar()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val store get() = Store(app)
    private val session = Session(fake.url, FakeServer.PASSWORD)
    private val shown get() = app.getSystemService(NotificationManager::class.java).activeNotifications.filter { it.tag == "mail" }

    @Before
    fun setUp() {
        FakeKeyStore.install()
        Notifier.createChannels(app)
        Push.registrar = registrar
        Push.waitMs = 1000
        Push.state.value = PushState()
        Hub.visible = false
        store.saveSession(session)
        fake.onPushTest = { Push.onContent(app, """{"title":"Norhaven 通知正常","body":"","mailId":null,"code":null}""".toByteArray()) }
    }

    @After
    fun tearDown() {
        Push.waitMs = 30_000
    }

    private fun sync(force: Boolean = false) = runBlocking { Push.sync(app, force).join() }

    private fun payload(id: Long, code: String?) = JSONObject()
        .put("title", if (code != null) "验证码 $code · 云杉笔记" else "云杉笔记")
        .put("body", "登录验证码\n发给 info@mail.example").put("mailId", id).put("code", code ?: JSONObject.NULL)
        .toString().toByteArray()

    @Test
    fun `收到测试推送后才算可用，且不显示测试通知`() {
        sync()
        assertEquals(PushState(ready = true), Push.state.value)
        assertTrue(store.pushReady)
        assertEquals(setOf("id-device-1"), fake.pushDevices.keys)
        assertEquals("public", fake.pushDevices.values.single().getJSONObject("keys").getString("p256dh"))
        assertEquals(0, app.getSystemService(NotificationManager::class.java).activeNotifications.size)

        val before = fake.requests.size
        sync()
        assertEquals("一天内不重复检查", before, fake.requests.size)
    }

    @Test
    fun `推送地址更换后登记新地址并移除旧的`() {
        sync()
        registrar.url = "https://push.example/device-2"
        sync(force = true)
        assertEquals(setOf("id-device-2"), fake.pushDevices.keys)
        assertTrue(store.pushReady)
    }

    @Test
    fun `推送不可用时说明原因`() {
        registrar.url = null
        sync()
        assertEquals("手机连不上谷歌推送服务", Push.state.value.error)

        registrar.url = "https://push.example/device-1"
        fake.pushError = "服务器连不上推送服务 push.example，请检查系统设置里的代理地址"
        sync(force = true)
        assertEquals(fake.pushError, Push.state.value.error)

        fake.pushError = null
        fake.onPushTest = {}
        sync(force = true)
        assertEquals("服务器已发出测试，但手机没有收到", Push.state.value.error)
        assertFalse(store.pushReady)
    }

    @Test
    fun `连续几封都提醒，正在联网查询也不耽误`() = runBlocking {
        MailWatcher.check(app, session)
        fake.delayMs = 5000
        val slow = launch(Dispatchers.IO) { MailWatcher.check(app, session) }
        delay(300)
        val codes = listOf("593031", "349222", null, "G-518010")
        withTimeout(4000) { codes.forEachIndexed { index, code -> Push.onContent(app, payload(100L + index, code))!!.join() } }
        assertEquals(listOf(100, 101, 102, 103), shown.map { it.id }.sorted())
        assertEquals(List(4) { "已显示" }, store.pushLog.map { it.result })
        assertEquals(103L, store.pushLog.first().mailId)
        fake.delayMs = 0
        slow.join()
    }

    @Test
    fun `推送由 App 直接接收，不经过会断开的转发服务`() {
        val receivers = app.packageManager.queryBroadcastReceivers(Intent("org.unifiedpush.android.connector.MESSAGE").setPackage(app.packageName), 0)
        // 组件自带的接收器优先级为 -500，存在更高优先级的接收器时它不会运行。
        assertEquals(listOf("com.norhaven.app.notify.PushReceiver"), receivers.map { it.activityInfo.name }.filter { it.startsWith("com.norhaven.app") })
        val receiver = PushReceiver()
        receiver.onMessage(app, PushMessage(payload(201, "593031"), true), "default")
        assertEquals("返回时通知已经显示", 201, shown.single().id)
        receiver.onMessage(app, PushMessage(payload(202, null), false), "default")
        assertEquals("无法解密的不显示", 1, shown.size)
        assertEquals(listOf("收到但无法解密", "已显示"), store.pushLog.map { it.result })
    }

    @Test
    fun `推送和查询不会重复提醒，读过后自动收起`() = runBlocking {
        MailWatcher.check(app, session)
        val added = fake.add("云杉笔记 <no-reply@spruce.example>", "登录验证码", 0, code = "112233")
        val id = added.getLong("id")
        Push.onContent(app, payload(id, "112233"))!!.join()
        assertEquals("验证码 112 233", shown.single().notification.extras.getString("android.title"))
        assertEquals("云杉笔记 · 登录验证码", shown.single().notification.extras.getString("android.text"))
        app.getSystemService(NotificationManager::class.java).cancelAll()

        MailWatcher.check(app, session)
        Push.onContent(app, payload(id, "112233"))!!.join()
        assertEquals("已提醒过的不再出现", 0, shown.size)

        val next = fake.add("云杉笔记 <no-reply@spruce.example>", "普通邮件", 0)
        Push.onContent(app, payload(next.getLong("id"), null))!!.join()
        assertEquals("云杉笔记", shown.single().notification.extras.getString("android.title"))
        next.put("read_at", "2026-12-28T00:00:00Z")
        MailWatcher.check(app, session)
        assertEquals("在别处读过后收起", 0, shown.size)
    }

    private val notices get() = app.getSystemService(NotificationManager::class.java).activeNotifications.filter { it.tag == "notice" }

    private fun noticePayload(id: Long, body: String = "root 登录成功") = JSONObject().put("title", "SSH 登录提醒").put("body", body).put("mailId", JSONObject.NULL).put("code", JSONObject.NULL)
        .put("noticeId", id).put("sourceName", "SSH 登录提醒").put("alert", false).put("silent", false).put("nightMute", false).toString().toByteArray()

    @Test
    fun `通知推送和查询不会重复提醒，在别处读过后收起`() = runBlocking {
        NoticeWatcher.check(app, session)
        assertEquals("首次登录不提醒已有通知", 0, notices.size)
        val added = fake.hub.add("ssh", "SSH 登录提醒", "root 登录成功", 0)
        val id = added.getLong("id")
        Push.onContent(app, noticePayload(id))!!.join()
        val shown = notices.single().notification
        assertEquals("SSH 登录提醒", shown.extras.getString("android.title"))
        assertEquals("root 登录成功", shown.extras.getString("android.text"))
        assertEquals("notice", shown.channelId)
        assertEquals("通知 $id：已显示", store.pushLog.first().result)

        NoticeWatcher.check(app, session)
        assertEquals("推送过的不再提醒", 1, notices.size)
        // 没推送到的由查询补上；只进列表的不提醒。
        fake.hub.add("ssh", "第二条", "", 0)
        fake.hub.add("backup", "备份完成", "", 0)
        NoticeWatcher.check(app, session)
        assertEquals(setOf(id.toInt(), id.toInt() + 1), notices.map { it.id }.toSet())

        added.put("unread", false)
        NoticeWatcher.check(app, session)
        assertEquals(listOf(id.toInt() + 1), notices.map { it.id })
        Notifier.cancelNotices(app)
        assertEquals("最后一条收起后分组标题也收起", 0, app.getSystemService(NotificationManager::class.java).activeNotifications.size)
    }

    @Test
    fun `停用邮件后不提醒邮件，其他通知照常`() = runBlocking {
        store.pushReady = true
        store.mail = MailUse.OFF.name
        assertNull("不处理邮件的推送", Push.onContent(app, payload(6, "640271")))
        fake.requests.clear()
        MailWatcher.check(app, session)
        assertEquals("停用后不读取邮件", emptyList<String>(), fake.requests.toList())
        fun notice(id: Long, kind: String) = JSONObject("""{"title":"有情况","body":"说明","mailId":null,"code":null,"sourceName":"来源","alert":true}""").put("noticeId", id).put("kind", kind).toString().toByteArray()
        assertNull("邮箱账号断开一类的也不提醒", Push.onContent(app, notice(901, "mail")))
        Push.onContent(app, notice(902, "komari"))!!.join()
        assertEquals(listOf(902), notices.map { it.id })
        assertEquals(0, shown.size)
        store.mail = MailUse.ON.name
        Push.onContent(app, payload(6, "640271"))!!.join()
        assertEquals(1, shown.size)
    }

    @Test
    fun `旧版服务器没有通知中心时不报错`() = runBlocking {
        fake.hub.missing = true
        NoticeWatcher.check(app, session)
        assertEquals(-1L, store.lastNoticeId)
    }

    @Test
    fun `关闭通知后不再提醒，并从服务器移除`() {
        sync()
        store.notify = false
        assertNull(Push.onContent(app, payload(99, "112233")))
        runBlocking { Push.stop(app, session).join() }
        assertTrue(registrar.unregistered)
        assertEquals(0, fake.pushDevices.size)
        assertNull(store.pushId)
    }

    @Test
    fun `验证码按实时通知发出，到时间后变回普通通知`() {
        val mail = Push.parseMail(JSONObject(String(payload(7, "112233"))))!!
        val notification = Notifier.mail(app, mail, codeOnLockScreen = true, island = true)
        assertTrue(NotificationCompat.isRequestPromotedOngoing(notification))
        assertEquals("112 233", NotificationCompat.getShortCriticalText(notification))
        assertTrue(notification.flags and NotificationCompat.FLAG_ONGOING_EVENT != 0)
        val hidden = Notifier.mail(app, mail, codeOnLockScreen = false, island = true)
        assertEquals("锁屏不显示验证码时，岛上也不显示", "验证码", NotificationCompat.getShortCriticalText(hidden))

        app.getSystemService(NotificationManager::class.java).notify("mail", 7, notification)
        Notifier.leaveIsland(app, 7)
        val after = shown.single().notification
        assertFalse(NotificationCompat.isRequestPromotedOngoing(after))
        assertEquals(0, after.flags and NotificationCompat.FLAG_ONGOING_EVENT)
        assertEquals("验证码 112 233", after.extras.getString("android.title"))
    }
}
