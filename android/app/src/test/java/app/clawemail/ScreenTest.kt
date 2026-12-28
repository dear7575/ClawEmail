package app.clawemail

import android.app.Application
import android.app.NotificationManager
import android.content.ClipboardManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.clawemail.data.Session
import app.clawemail.data.Store
import app.clawemail.notify.MailWatcher
import app.clawemail.notify.Notifier
import app.clawemail.ui.AppScreen
import app.clawemail.ui.ClawTheme
import app.clawemail.ui.SystemState
import com.github.takahirom.roborazzi.captureScreenRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** 用示例服务器走一遍主要操作，并保存每个页面的截图。 */
@OptIn(ExperimentalTestApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w390dp-h844dp-xhdpi")
class ScreenTest(private val theme: String) {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val fake = FakeServer()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var model: AppModel
    private var system by mutableStateOf(SystemState())

    @Before
    fun setUp() {
        FakeKeyStore.install()
        Notifier.createChannels(app)
    }

    private fun start(signedIn: Boolean = true) {
        if (signedIn) Store(app).saveSession(Session(fake.url, FakeServer.PASSWORD))
        model = AppModel(app)
        rule.setContent {
            ClawTheme(theme == "dark") { AppScreen(model, system, theme, {}, {}, { _, done -> done() }, {}, {}, {}) }
        }
    }

    /** 等待条件成立，同时推进主线程上的延时任务。 */
    private fun waitUntil(condition: () -> Boolean) = rule.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        condition()
    }

    private fun waitFor(text: String) = waitUntil {
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun tap(text: String) {
        rule.onAllNodesWithText(text).onFirst().performClick()
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        captureScreenRoboImage("build/shots/$theme-$name.png")
    }

    private fun clipboard() = app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    @Test
    fun `登录`() {
        start(signedIn = false)
        shot("login")
        rule.onAllNodes(hasSetTextAction())[0].performTextInput(fake.url)
        rule.onAllNodes(hasSetTextAction())[1].performTextInput("wrong")
        tap("登录")
        waitFor("密码不正确")
        shot("login-error")
        rule.onAllNodes(hasSetTextAction())[1].performTextInput("x")
        fake.password = "wrongx"
        tap("登录")
        waitFor("个新验证码")
        assertEquals(Session(fake.url, "wrongx"), Store(app).session())
    }

    @Test
    fun `首页复制验证码并打开邮件`() {
        start()
        waitFor("2 个新验证码")
        waitFor("4 封未读")
        shot("home")
        tap("复制验证码")
        assertEquals("640271", clipboard())
        waitFor("已复制 640271")
        rule.onAllNodesWithText("云杉笔记").onFirst().performClick()
        waitFor("你正在登录云杉笔记")
        rule.mainClock.advanceTimeBy(4000)
        shot("detail")
        rule.onNodeWithContentDescription("返回").performClick()
        waitFor("3 封未读")
    }

    @Test
    fun `收件箱筛选搜索和删除`() {
        start()
        waitFor("个新验证码")
        rule.onNodeWithContentDescription("收件").performClick()
        waitFor("今天")
        shot("inbox")
        tap("验证码")
        waitUntil { model.inbox.loaded && model.inbox.items.size == 2 }
        tap("Mailpit")
        waitUntil { model.inbox.loaded && model.inbox.items.size == 2 && model.inbox.items.all { it.fromMailpit } }
        tap("全部")
        rule.onNodeWithContentDescription("搜索").performClick()
        rule.onNode(hasSetTextAction()).performTextInput("账单")
        waitUntil { model.inbox.loaded && model.inbox.items.size == 1 }
        shot("search")
        tap("账单通知")
        waitFor("你正在登录云杉笔记")
        tap("删除")
        waitFor("无法恢复")
        shot("delete")
        rule.onAllNodesWithText("删除")[rule.onAllNodesWithText("删除").fetchSemanticsNodes().size - 1].performClick()
        waitUntil { model.detail == null }
        assertTrue(fake.mails.none { it.getLong("id") == 6L })
    }

    @Test
    fun `生成 Duck 地址并复制`() {
        start()
        waitFor("个新验证码")
        rule.onNodeWithContentDescription("Duck").performClick()
        waitFor("maple-river-tide@duck.com")
        rule.onNodeWithContentDescription("生成 Duck 地址").performClick()
        waitFor("使用的账号")
        shot("duck")
        tap("不指定")
        waitFor("转发到哪个邮箱")
        tap("work@mail.example")
        rule.onNodeWithContentDescription("例如注册用途").performTextInput("测试")
        tap("生成并复制")
        waitFor("fresh-pine-owl@duck.com")
        assertEquals("fresh-pine-owl@duck.com", clipboard())
        assertEquals("work@mail.example", fake.duck.last().getString("forwarding_mailbox_email"))
        assertEquals("测试", fake.duck.last().getString("note"))
    }

    @Test
    fun `更多页的开关会保存，退出后清除密码`() {
        start()
        system = SystemState(notificationsAllowed = false, backgroundAllowed = false)
        waitFor("个新验证码")
        rule.onNodeWithContentDescription("更多").performClick()
        waitFor("锁屏显示验证码")
        shot("more")
        tap("锁屏显示验证码")
        assertEquals(false, Store(app).codeOnLockScreen)
        model.logout()
        waitFor("连接到你自己的服务器")
        assertNull(Store(app).session())
    }

    @Test
    fun `新邮件只提醒一次`() = runBlocking {
        val session = Session(fake.url, FakeServer.PASSWORD)
        Store(app).saveSession(session)
        val manager = app.getSystemService(NotificationManager::class.java)
        fun shown() = manager.activeNotifications.filter { it.tag == "mail" }

        MailWatcher.check(app, session)
        assertEquals("首次登录不提醒旧邮件", 0, shown().size)
        val added = fake.add("新发件人 <new@example.com>", "你的验证码", 0, code = "112233")
        MailWatcher.check(app, session)
        MailWatcher.check(app, session)
        assertEquals(1, shown().size)
        val notification = shown().single().notification
        assertEquals("验证码 112 233", notification.extras.getString("android.title"))
        assertEquals("复制验证码", notification.actions.single().title)
        assertTrue("提醒不能把邮件变成已读", added.isNull("read_at"))
        assertTrue(fake.requests.none { it.startsWith("GET /api/mails/") })

        Notifier.cancelMail(app, added.getLong("id"))
        assertEquals(0, manager.activeNotifications.size)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes() = listOf(arrayOf("light"), arrayOf("dark"))
    }
}
