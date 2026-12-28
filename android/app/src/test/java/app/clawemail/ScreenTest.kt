package app.clawemail

import app.clawemail.data.MAILPIT
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.assertIsDisplayed
import android.app.Application
import android.app.NotificationManager
import android.content.ClipboardManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.click
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.clawemail.data.Session
import app.clawemail.data.Store
import app.clawemail.notify.MailWatcher
import app.clawemail.notify.Notifier
import app.clawemail.notify.Push
import app.clawemail.notify.PushState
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
        Push.registrar = FakeRegistrar()
        Push.state.value = PushState(ready = true)
        Notifier.createChannels(app)
    }

    private fun start(signedIn: Boolean = true) {
        if (signedIn) Store(app).saveSession(Session(fake.url, FakeServer.PASSWORD))
        model = AppModel(app)
        rule.setContent {
            ClawTheme(theme == "dark") { AppScreen(model, system, theme, {}, {}, { _, done -> done() }, {}, {}, {}, {}) }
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
        rule.onNodeWithContentDescription("复制验证码 640271").performClick()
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
    fun `点底部栏及其四周不会打开后面的邮件`() {
        repeat(20) { fake.add("发件人 $it <a@example.com>", "邮件 $it", 3000L + it, unread = false) }
        start()
        waitFor("个新验证码")
        rule.onNodeWithContentDescription("收件").performClick()
        waitFor("今天")
        val density = app.resources.displayMetrics.density
        // 从底部栏上沿外 10dp 到屏幕最下方，横向每 8dp 点一次；最右侧是新建按钮，不在此列。
        for (up in listOf(76, 70, 45, 14, 8, 2)) {
            for (x in 4..300 step 8) {
                rule.onRoot().performTouchInput { click(Offset(x * density, height - up * density)) }
                rule.runOnIdle { assertNull("距底部 ${up}dp、左侧 ${x}dp 处误触了邮件", model.detail) }
                if (model.tab != Tab.INBOX) rule.runOnIdle { model.tab = Tab.INBOX }
            }
        }
    }

    @Test
    fun `点邮箱只看这个邮箱，再点恢复`() {
        start()
        waitFor("个新验证码")
        waitUntil { model.quickMailboxes.size == 3 }
        rule.onNodeWithContentDescription("info.work@mail.example").performClick()
        waitUntil { model.scope?.email == "info.work@mail.example" && model.home.loaded }
        shot("home-scope")
        rule.onNodeWithContentDescription("info.work@mail.example").performClick()
        waitUntil { model.scope == null }
    }

    @Test
    fun `返回键逐层关闭，先关最上面的邮件`() {
        start()
        waitFor("个新验证码")
        fun back() {
            rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
            rule.waitForIdle()
        }
        rule.runOnIdle { model.settings = SettingsPage.MAIN }
        rule.waitForIdle()
        rule.runOnIdle { model.settings = SettingsPage.NOTIFY }
        rule.waitForIdle()
        rule.runOnIdle { model.open(6) }
        rule.waitForIdle()
        back()
        assertNull(model.detail)
        assertEquals(SettingsPage.NOTIFY, model.settings)
        back()
        assertEquals(SettingsPage.MAIN, model.settings)
        back()
        assertNull(model.settings)
    }

    @Test
    fun `往下翻时悬浮最新验证码，可直接复制`() {
        repeat(20) { fake.add("发件人 $it <a@example.com>", "邮件 $it", 3000L + it, unread = false) }
        start()
        waitFor("个新验证码")
        assertTrue(rule.onAllNodesWithContentDescription("复制最新验证码").fetchSemanticsNodes().isEmpty())
        repeat(3) { rule.onRoot().performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.2f) } }
        waitUntil { rule.onAllNodesWithContentDescription("复制最新验证码").fetchSemanticsNodes().isNotEmpty() }
        shot("home-floating")
        rule.onNodeWithContentDescription("复制最新验证码").performClick()
        assertEquals("640271", clipboard())
    }

    @Test
    fun `左右滑动只露出按钮，点了才执行，删除还要确认`() {
        start()
        waitFor("个新验证码")
        rule.onNodeWithContentDescription("收件").performClick()
        waitFor("今天")
        fun row() = rule.onAllNodesWithText("云杉笔记").onFirst()
        row().performTouchInput { swipeRight(startX = 0f, endX = 25f * density, durationMillis = 400) }
        rule.waitForIdle()
        assertTrue("滑一点会弹回", rule.onAllNodesWithText("复制").fetchSemanticsNodes().isEmpty())
        row().performTouchInput { swipeRight(startX = 0f, endX = 110f * density) }
        rule.waitForIdle()
        assertNull("滑动本身不能复制", clipboard())
        shot("inbox-swipe")
        rule.onNodeWithText("复制").assertHeightIsAtLeast(56.dp)
        tap("复制")
        assertEquals("640271", clipboard())
        assertNull("滑动不能打开邮件", model.detail)
        row().performTouchInput { swipeLeft(startX = 150f * density, endX = 40f * density) }
        rule.waitForIdle()
        row().performClick()
        rule.waitForIdle()
        assertNull("展开时点邮件只会收起", model.detail)
        row().performTouchInput { swipeLeft(startX = 150f * density, endX = 40f * density) }
        rule.waitForIdle()
        tap("删除")
        waitFor("无法恢复")
        assertEquals("确认前不能删除", 1, fake.mails.count { it.optString("subject").isNotEmpty() && it.getLong("id") == 6L })
    }

    /** 执行切换并等列表重新加载完。 */
    private fun change(action: () -> Unit) {
        rule.runOnIdle(action)
        rule.waitForIdle()
        waitUntil { !model.inbox.loading && !model.duck.loading && model.home.loaded }
        rule.waitForIdle()
    }

    private fun startWithManyMails() {
        repeat(90) { fake.add("发件人 $it <a$it@many.example>", "旧邮件 $it", 5000L + it, unread = false) }
        start()
        waitFor("个新验证码")
    }

    private fun showOneMailboxThenAll() {
        waitUntil { model.mailboxes.isNotEmpty() }
        change { model.chooseScope(model.mailboxes.first { it.connectionId == MAILPIT }) }
        change { model.chooseScope(null) }
    }

    @Test
    fun `首页切换邮箱后回到顶部`() {
        startWithManyMails()
        rule.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("更早"))).performScrollToIndex(8)
        showOneMailboxThenAll()
        rule.onNodeWithText("个新验证码", substring = true).assertIsDisplayed()
    }

    @Test
    fun `收件切换邮箱和筛选后回到顶部`() {
        startWithManyMails()
        rule.onNodeWithContentDescription("收件").performClick()
        waitFor("今天")
        showOneMailboxThenAll()
        rule.onNodeWithText("登录验证码").assertIsDisplayed()
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        change { model.chooseFilter(model.filters.first { it.kind == FilterKind.UNREAD }) }
        change { model.chooseFilter(AppModel.ALL) }
        rule.onNodeWithText("登录验证码").assertIsDisplayed()
        // 在别的页面切换邮箱，回来时也在顶部。
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        rule.onNodeWithContentDescription("首页").performClick()
        showOneMailboxThenAll()
        rule.onNodeWithContentDescription("收件").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("登录验证码").assertIsDisplayed()
    }

    @Test
    fun `Duck 切换账号后回到顶部`() {
        repeat(90) { fake.addDuck("old-$it@duck.com", "info@mail.example", null, 9000L + it) }
        start()
        waitFor("个新验证码")
        rule.onNodeWithContentDescription("Duck").performClick()
        waitFor("maple-river-tide@duck.com")
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        change { model.chooseDuckAccount(model.duckAccounts.last().id) }
        change { model.chooseDuckAccount(null) }
        rule.onNodeWithText("maple-river-tide@duck.com").assertIsDisplayed()
    }

    @Test
    fun `长按邮件弹出操作`() {
        start()
        waitFor("个新验证码")
        rule.onNodeWithContentDescription("收件").performClick()
        waitFor("今天")
        rule.onAllNodesWithText("云杉笔记").onFirst().performTouchInput { longClick() }
        waitFor("复制验证码")
        shot("inbox-menu")
        tap("复制验证码")
        assertEquals("640271", clipboard())
        assertNull(model.detail)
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
        rule.onNodeWithContentDescription("删除邮件").performClick()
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
        shot("duck-list")
        rule.onNodeWithContentDescription("生成 Duck 地址").performClick()
        waitFor("使用的账号")
        shot("duck")
        tap("不指定")
        waitFor("转发到哪个邮箱")
        shot("duck-forward")
        tap("info.work@mail.example")
        rule.onNodeWithContentDescription("例如注册用途").performTextInput("测试")
        tap("生成并复制")
        waitFor("fresh-pine-owl@duck.com")
        assertEquals("fresh-pine-owl@duck.com", clipboard())
        assertEquals("info.work@mail.example", fake.duck.last().getString("forwarding_mailbox_email"))
        assertEquals("测试", fake.duck.last().getString("note"))
    }

    @Test
    fun `设置从头像进入，开关会保存，退出后清除密码`() {
        start()
        system = SystemState(notificationsAllowed = false, backgroundAllowed = false, islandAllowed = false)
        waitFor("个新验证码")
        rule.onNodeWithContentDescription("设置，有问题需要处理").performClick()
        Store(app).logPush(2085, "已显示")
        waitFor("需要处理")
        shot("settings")
        assertTrue("总览只有值，没有开关", rule.onAllNodes(isToggleable()).fetchSemanticsNodes().isEmpty())
        fun reveal(text: String) {
            rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(text))
            rule.waitForIdle()
        }
        fun enter(title: String, page: SettingsPage) {
            reveal(title)
            tap(title)
            assertEquals(page, model.settings)
        }
        fun leave() {
            rule.onAllNodesWithContentDescription("返回").onLast().performClick()
            waitUntil { model.settings == SettingsPage.MAIN }
        }

        enter("通知", SettingsPage.NOTIFY)
        waitFor("系统没有允许 ClawEmail 发通知")
        shot("settings-notify-blocked")
        rule.runOnIdle { system = SystemState() }
        rule.waitForIdle()
        shot("settings-notify")
        tap("锁屏显示验证码")
        assertEquals(false, Store(app).codeOnLockScreen)
        leave()

        rule.runOnIdle { Push.state.value = PushState(error = "手机连不上谷歌推送服务") }
        enter("接收方式", SettingsPage.CONNECT)
        waitFor("手机连不上谷歌推送服务")
        shot("settings-push-failed")
        rule.runOnIdle { Push.state.value = PushState(ready = true) }
        waitFor("正常")
        shot("settings-connect")
        leave()

        enter("外观", SettingsPage.LOOK)
        shot("settings-look")
        leave()
        enter("桌面图标", SettingsPage.ICON)
        shot("settings-icon")
        leave()
        enter("手感", SettingsPage.FEEL)
        shot("settings-feel")
        tap("按键震动")
        assertEquals(false, Store(app).feel)
        leave()
        enter("安全", SettingsPage.LOCK)
        shot("settings-lock")
        leave()
        enter("推送记录", SettingsPage.LOG)
        waitFor("邮件编号 2085")
        shot("settings-log")
        leave()
        enter("关于 ClawEmail", SettingsPage.ABOUT)
        shot("settings-about")
        leave()
        reveal("退出登录")
        shot("settings-bottom")
        rule.runOnIdle { model.settings = SettingsPage.ACCOUNT }
        rule.waitForIdle()
        shot("settings-account")
        leave()
        enter("Mailpit 邮箱", SettingsPage.MAILPIT)
        shot("settings-mailboxes")
        tap(model.mailboxes.last().email)
        tap("查看邮件")
        assertNull("选邮箱后回到收件", model.settings)
        assertEquals(Tab.INBOX, model.tab)
        assertEquals(model.mailboxes.last(), model.scope)
        rule.waitForIdle()
        assertTrue("关闭后应回到主页面", rule.onAllNodesWithText("退出登录").fetchSemanticsNodes().isEmpty())
        model.logout()
        waitFor("连接到你自己的服务器")
        assertNull(Store(app).session())
    }

    /** 直接打开某个设置页。 */
    private fun openPage(page: SettingsPage, text: String) {
        start()
        waitFor("个新验证码")
        rule.runOnIdle { model.settings = SettingsPage.MAIN }
        rule.waitForIdle()
        rule.runOnIdle { model.settings = page }
        waitFor(text)
    }

    /** 等提交完成并出现提示。 */
    private fun submit(button: String, message: String) {
        rule.onAllNodesWithText(button).onLast().performScrollToIfNeeded().performClick()
        waitFor(message)
        rule.waitForIdle()
    }

    private fun SemanticsNodeInteraction.performScrollToIfNeeded() = apply { runCatching { performScrollTo() } }

    private fun type(placeholder: String, text: String) = rule.onNodeWithContentDescription(placeholder).performScrollToIfNeeded().performTextInput(text)

    @Test
    fun `新建、改规则和删除 Claw 邮箱`() {
        openPage(SettingsPage.CLAW, "info.work@mail.example")
        waitUntil { model.server.connections != null }
        waitFor("主邮箱")
        shot("claw-boxes")
        tap("新建邮箱")
        type("例如 shop", "Shop 1")
        waitFor("info.shop1@mail.example")
        shot("claw-create")
        submit("创建并复制", "已创建并复制")
        assertEquals("info.shop1@mail.example", clipboard())

        tap("info.shop1@mail.example")
        shot("claw-actions")
        tap("通讯规则")
        tap("开放外部通信")
        shot("claw-rules")
        submit("保存", "已保存通讯规则")
        val rules = fake.bodies["POST /api/mailboxes/new/comm-settings"]!!
        assertEquals("[2, 1, 0]", listOf("commLevel", "extReceiveType", "extSendType").map(rules::getInt).toString())

        waitUntil { rule.onAllNodesWithText("查看邮件").fetchSemanticsNodes().isEmpty() }
        tap("info.shop1@mail.example")
        tap("删除邮箱")
        waitFor("之后不能再收发邮件")
        assertEquals("确认前不能删除", 4, fake.mailboxes.size)
        submit("删除", "已删除 info.shop1@mail.example")
        assertEquals(3, fake.mailboxes.size)

        waitUntil { rule.onAllNodesWithText("查看邮件").fetchSemanticsNodes().isEmpty() }
        tap("info@mail.example")
        waitFor("查看邮件")
        assertTrue("主邮箱不能删除", rule.onAllNodesWithText("删除邮箱").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `绑定、查看、断开和删除 Claw 连接`() {
        openPage(SettingsPage.CLAW_LINK, "主连接")
        shot("connections")
        tap("主连接")
        waitFor("登录已过期")
        waitFor("1 / 2 正常")
        shot("connection")
        assertTrue("在线时不能删除", rule.onAllNodesWithText("删除").fetchSemanticsNodes().isEmpty())
        tap("断开")
        waitFor("需要时可以重新绑定")
        submit("断开", "已断开 主连接")
        waitUntil { rule.onAllNodesWithText("刷新连接").fetchSemanticsNodes().isEmpty() }
        tap("old@163.com")
        tap("删除")
        waitFor("不会注销 Claw 账号")
        submit("删除", "已删除 old@163.com")
        assertEquals(1, fake.connections.size)

        waitUntil { rule.onAllNodesWithText("刷新连接").fetchSemanticsNodes().isEmpty() }
        tap("添加账号")
        type("账号名", "New＠163.com")
        tap("发送验证码")
        waitFor("邮箱收到的验证码")
        assertEquals("new@163.com", fake.bodies["POST /api/connections/send-code"]!!.getString("email"))
        type("验证码", "12 34a56")
        shot("bind")
        submit("绑定", "已绑定，同步了 2 个邮箱")
        assertEquals("123456", fake.bodies["POST /api/connections/verify-code"]!!.getString("code"))
    }

    @Test
    fun `保存 Mailpit、同步和网络设置`() {
        openPage(SettingsPage.MAILPIT_LINK, "服务地址")
        rule.onAllNodes(hasSetTextAction())[1].performTextInput("admin")
        submit("保存", "已保存")
        shot("mailpit")
        val saved = fake.bodies["PUT /api/inbucket/settings"]!!
        assertEquals("admin", saved.getString("username"))
        assertTrue("没填密码时不能清掉原密码", !saved.has("password"))

        rule.runOnIdle { model.settings = SettingsPage.SYNC }
        waitFor("断线重连")
        shot("sync")
        tap("每 5 分钟")
        waitUntil { fake.sync.getString("inboxSyncInterval") == "300" }
        assertEquals("standard", fake.sync.getString("reconnectMode"))

        rule.runOnIdle { model.settings = SettingsPage.NETWORK }
        waitFor("代理地址")
        shot("network")
        fake.failures["PUT /api/system/network-settings"] = org.json.JSONObject("""{"detail":[{"loc":["body","proxyUrl"],"msg":"Input should be a valid URL, relative URL without a base"}]}""")
        type("http://host.docker.internal:7890", "abc")
        submit("保存", "代理地址格式不正确")
        shot("network-error")
        fake.failures.clear()
        submit("保存", "已保存")
        assertEquals("abc", fake.network.getString("proxyUrl"))
    }

    @Test
    fun `设置 Telegram 和移除通知设备`() {
        openPage(SettingsPage.TELEGRAM, "转发新邮件")
        shot("telegram")
        tap("纯文本")
        submit("保存", "已保存")
        val saved = fake.bodies["PUT /api/telegram/settings"]!!
        assertEquals("plain", saved.getString("messageFormat"))
        assertTrue("没填 Token 时保留原来的", !saved.has("botToken"))
        submit("安装命令", "已安装邮件命令")
        waitFor("卸载命令")
        type("要发送到 Telegram 的内容", "你好")
        shot("telegram-bottom")
        submit("发送", "已发送到 Telegram")
        assertEquals("你好", fake.bodies["POST /api/telegram/send"]!!.getString("text"))

        rule.runOnIdle { model.settings = SettingsPage.DEVICES }
        waitFor("Windows · Chrome")
        shot("devices")
        tap("Windows · Chrome")
        submit("移除", "已移除 Windows · Chrome")
        assertTrue(fake.devices.isEmpty())
    }

    @Test
    fun `管理 Duck 账号和地址`() {
        openPage(SettingsPage.DUCK, "主账号")
        shot("duck-accounts")
        tap("添加账号")
        type("例如主账号", "工作")
        type("从 DuckDuckGo 扩展的请求里复制", "token-for-test-only")
        submit("保存", "已添加 工作")
        waitUntil { rule.onAllNodesWithText("Bearer Token").fetchSemanticsNodes().isEmpty() }
        tap("备用账号")
        tap("删除账号")
        waitFor("已生成的地址仍会继续转发")
        submit("删除", "已删除 备用账号")
        assertEquals(listOf("main", "added"), fake.accounts.map { it.getString("id") })

        rule.runOnIdle {
            model.settings = null
            model.tab = Tab.DUCK
        }
        waitFor("maple-river-tide@duck.com")
        fun menu() {
            rule.onNodeWithText("maple-river-tide@duck.com").performTouchInput { longClick() }
            rule.waitForIdle()
        }
        menu()
        shot("duck-menu")
        tap("编辑")
        waitFor("OpenAI 密码")
        type("可选", "secret-1")
        shot("duck-edit")
        submit("保存", "已保存")
        assertEquals("secret-1", fake.passwords[1L])
        assertEquals("info@mail.example", fake.duck.first().getString("forwarding_mailbox_email"))
        waitUntil { rule.onAllNodesWithText("编辑地址").fetchSemanticsNodes().isEmpty() }
        menu()
        tap("复制 OpenAI 密码")
        waitUntil { clipboard() == "secret-1" }
        menu()
        tap("删除")
        waitFor("仍会继续转发邮件")
        submit("删除", "已删除")
        waitUntil { fake.duck.none { it.getLong("id") == 1L } }
    }

    @Test
    fun `写邮件，关掉后草稿还在`() {
        start()
        waitFor("个新验证码")
        waitUntil { model.mailboxes.isNotEmpty() }
        rule.onNodeWithContentDescription("新建").performClick()
        waitFor("写邮件")
        shot("create")
        tap("写邮件")
        waitFor("收件人")
        type("多个地址用逗号隔开", "a@example.com，b@example.com")
        type("写点什么", "正文")
        shot("compose")
        assertEquals("a@example.com，b@example.com", model.draft.to)
        submit("发送", "已发送")
        val mail = fake.bodies["POST /api/send"]!!
        assertEquals("""["a@example.com","b@example.com"]""", mail.getJSONArray("to").toString())
        assertEquals("info@mail.example", mail.getString("from"))
        assertEquals(Draft(), model.draft)
    }

    @Test
    fun `发送途中关掉面板，失败会提示并保留草稿，成功则清空`() {
        start()
        waitFor("个新验证码")
        waitUntil { model.mailboxes.isNotEmpty() }
        rule.runOnIdle { model.draft = Draft(to = "a@example.com", body = "正文") }
        fun sendAndClose() {
            rule.onNodeWithContentDescription("新建").performClick()
            waitFor("写邮件")
            tap("写邮件")
            waitFor("收件人")
            fake.delayMs = 700
            rule.onNodeWithText("发送").performScrollToIfNeeded().performClick()
            rule.onNodeWithContentDescription("关闭").performClick()
            waitUntil { rule.onAllNodesWithText("收件人").fetchSemanticsNodes().isEmpty() }
        }
        fake.failures["POST /api/send"] = org.json.JSONObject().put("error", "发信服务暂时不可用")
        sendAndClose()
        waitFor("发信服务暂时不可用")
        assertEquals("a@example.com", model.draft.to)
        fake.failures.clear()
        fake.delayMs = 0
        sendAndClose()
        waitUntil { model.draft == Draft() }
    }

    @Test
    fun `全部已读和清空只处理当前范围`() {
        start()
        waitFor("个新验证码")
        rule.onNodeWithContentDescription("收件").performClick()
        waitFor("今天")
        waitUntil { model.mailboxes.isNotEmpty() }
        rule.onNodeWithContentDescription("更多操作").performClick()
        shot("inbox-more")
        submit("全部标为已读", "已标记 4 封为已读")
        assertTrue(fake.mails.none { it.isNull("read_at") })
        change { model.chooseFilter(model.filters.first { it.kind == FilterKind.CODE }) }
        rule.onNodeWithContentDescription("更多操作").performClick()
        waitFor("切换到“全部”后才能清空")
        tap("清空邮件")
        assertTrue("只看验证码时不能清空", rule.onAllNodesWithText("无法恢复", substring = true).fetchSemanticsNodes().isEmpty())
        submit("全部标为已读", "没有未读邮件")
        change { model.chooseFilter(model.filters.first { it.label == "Mailpit" }) }
        rule.onNodeWithContentDescription("更多操作").performClick()
        tap("清空邮件")
        waitFor("清空 2 封邮件？")
        shot("inbox-clear")
        assertEquals("确认前不能删除", 9, fake.mails.size)
        submit("清空", "已清空 2 封邮件")
        assertEquals(7, fake.mails.size)
        assertTrue(fake.mails.all { it.getString("connection_id") == "claw-1" })
    }

    @Test
    fun `查看收信统计`() {
        openPage(SettingsPage.STATS, "最近两周收信")
        waitFor("今天")
        shot("stats")
        rule.onNodeWithContentDescription("封，", substring = true).performTouchInput { click(Offset(2f, height / 2f)) }
        waitFor("11 封")
    }

    @Test
    fun `读取服务器设置失败时可以重试`() {
        fake.failures["GET /api/telegram/settings"] = org.json.JSONObject().put("error", "数据库忙")
        openPage(SettingsPage.TELEGRAM, "数据库忙")
        fake.failures.clear()
        tap("重试")
        waitFor("转发新邮件")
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
