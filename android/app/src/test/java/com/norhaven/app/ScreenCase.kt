package com.norhaven.app

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performScrollToNode
import android.app.Application
import android.content.ClipboardManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.norhaven.app.data.Api
import com.norhaven.app.data.Session
import com.norhaven.app.data.Store
import com.norhaven.app.notify.Notifier
import com.norhaven.app.notify.Push
import com.norhaven.app.notify.PushState
import com.norhaven.app.ui.AppScreen
import com.norhaven.app.ui.ClawTheme
import com.norhaven.app.ui.SystemState
import com.github.takahirom.roborazzi.captureScreenRoboImage
import okhttp3.OkHttpClient
import org.junit.Before
import org.junit.Rule
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** 界面测试的公用部分：连接示例服务器，查找、点按和截图。 */
@OptIn(ExperimentalTestApi::class)
abstract class ScreenCase(private val theme: String) {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    protected val fake = FakeServer()
    protected val app: Application get() = RuntimeEnvironment.getApplication()
    protected lateinit var model: AppModel
    protected var system by mutableStateOf(SystemState())

    @Before
    fun setUp() {
        FakeKeyStore.install()
        Push.registrar = FakeRegistrar()
        Push.state.value = PushState(ready = true)
        Notifier.createChannels(app)
    }

    protected fun start(signedIn: Boolean = true) {
        if (signedIn) Store(app).saveSession(Session(fake.url, FakeServer.PASSWORD))
        model = AppModel(app)
        rule.setContent {
            ClawTheme(theme == "dark") { AppScreen(model, system, theme, {}, {}, { _, done -> done() }, { model.chooseIcon(it) }, {}, {}, {}) }
        }
    }

    /** 等待条件成立，同时推进主线程上的延时任务。 */
    protected fun waitUntil(condition: () -> Boolean) = rule.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        condition()
    }

    /** App 的网络连接；内容全部读完以后才会空闲。 */
    private val connections by lazy { (Api::class.java.getDeclaredField("base").apply { isAccessible = true }.get(null) as OkHttpClient).connectionPool }
    private val reading get() = fake.pending.get() > 0 || connections.connectionCount() > connections.idleConnectionCount()

    /**
     * 等 App 读完全部内容、界面也更新完。提示会比关闭页面和重新读取早出现，不等就继续操作会点到还没换掉的内容。
     * 只看服务器有没有回应还不够，内容可能还在路上。故意让服务器变慢的测试要看中间状态，不等。
     */
    protected fun settle() {
        if (fake.delayMs > 0) return
        val end = System.currentTimeMillis() + 10_000
        var quiet = 0
        while (quiet < 3 && System.currentTimeMillis() < end) {
            val before = fake.received.get()
            rule.waitForIdle()
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
            quiet = if (!reading && fake.received.get() == before) quiet + 1 else 0
        }
        rule.waitForIdle()
    }

    protected fun waitFor(text: String) = waitUntil {
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    protected fun tap(text: String) {
        rule.onAllNodesWithText(text).onFirst().performClick()
        settle()
    }

    /** 从左上角切换到某个模块。 */
    protected fun switchTo(name: String) {
        waitUntil { model.shownModules.any { it.name == name } }
        rule.onNodeWithContentDescription("切换模块", substring = true).performClick()
        waitFor("管理模块")
        rule.onAllNodesWithText(name).onLast().performClick()
        gone("管理模块")
    }

    /** 点底栏上的图标。 */
    protected fun dock(tab: Tab) {
        rule.onAllNodes(hasContentDescription(tab.label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).onLast().performClick()
        waitUntil { model.tab == tab }
        settle()
    }

    protected fun openMail() {
        switchTo("邮件")
        waitUntil { model.tab == Tab.INBOX }
    }

    protected fun openDuck() {
        openMail()
        dock(Tab.DUCK)
    }

    protected fun shot(name: String) {
        rule.waitForIdle()
        captureScreenRoboImage("build/shots/$theme-$name.png")
    }

    protected fun clipboard() = app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    /** 直接打开某个设置页。 */
    protected fun openPage(page: SettingsPage, text: String) {
        start()
        waitFor("个新验证码")
        rule.runOnIdle { model.settings = SettingsPage.MAIN }
        rule.waitForIdle()
        rule.runOnIdle { model.openSettings(page) }
        waitFor(text)
    }

    /** 从“添加模块”打开一种服务的登录页。 */
    protected fun addModule(name: String, text: String) {
        openPage(SettingsPage.ADD, "已添加")
        waitUntil { model.hub.services != null && model.hub.sources != null }
        settle()
        val button = hasContentDescription("添加$name") or hasContentDescription("再加一个$name")
        rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(button)
        rule.onNode(button).performClick()
        waitFor(text)
    }

    /** 登录或保存成功后，服务的页面会自己关上。 */
    protected fun saved() = waitUntil { model.settings != SettingsPage.SERVICE }.also { settle() }

    /** 等提交完成并出现提示。 */
    protected fun submit(button: String, message: String) {
        // 先等上一次的同名提示消失，否则会把旧提示当成这次的结果。
        waitUntil { rule.onAllNodesWithText(message, substring = true).fetchSemanticsNodes().isEmpty() }
        rule.onAllNodesWithText(button).onLast().performScrollToIfNeeded().performClick()
        waitFor(message)
        settle()
    }

    // ---------- 服务的页面 ----------

    /** 打开服务，等第一页出现 [home]，再依次进入 [spots] 这些页面。 */
    protected fun openPanel(kind: String, home: String, vararg spots: Spot) {
        start()
        waitFor("个新验证码")
        waitUntil { model.hub.services?.any { it.kind == kind && it.nodes != null } == true }
        rule.runOnIdle { model.enter(model.hub.services!!.first { it.kind == kind }) }
        waitFor(home)
        spots.forEach { spot ->
            rule.runOnIdle { model.panel.go(spot.page, spot.id) }
            settle()
        }
    }

    /** 列表里没有滚到的行还没有生成，先滚过去；内容还没读到时等它出现。 */
    protected fun find(text: String) {
        settle()
        waitUntil {
            runCatching { rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(text, substring = true)) }
            rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        clearDock(text)
    }

    /** 刚好滚到底栏后面时再往上滚一点，否则点到的是底栏。 */
    private fun clearDock(text: String) {
        rule.waitForIdle()
        val node = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().last()
        val edge = 90 * app.resources.displayMetrics.density
        if (node.boundsInRoot.bottom < rule.onAllNodes(isRoot()).fetchSemanticsNodes().maxOf { it.boundsInRoot.bottom } - edge) return
        runCatching { rule.onAllNodes(hasScrollToNodeAction()).onLast().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, edge) } }
        rule.waitForIdle()
    }

    protected fun press(text: String) {
        find(text)
        waitFor(text)
        rule.onAllNodesWithText(text).onLast().performClick()
        settle()
    }

    /** 先滚到按钮，再提交并等结果。 */
    protected fun confirm(button: String, message: String) {
        settle()
        runCatching { rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(button)) }
        submit(button, message)
    }

    protected fun gone(text: String) {
        waitUntil { rule.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }
        settle()
    }

    protected fun back() {
        rule.onAllNodesWithContentDescription("返回").onLast().performClick()
        settle()
    }

    /** 用辅助功能的“前移”“后移”换位置，负数是前移。 */
    protected fun shift(row: String, by: Int) = repeat(kotlin.math.abs(by)) {
        rule.runOnIdle {}
        val node = rule.onNode(hasAnyDescendant(hasContentDescription(row)) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNode()
        rule.runOnIdle { node.config[SemanticsActions.CustomActions].first { it.label == if (by < 0) "前移" else "后移" }.action() }
    }

    protected fun SemanticsNodeInteraction.performScrollToIfNeeded() = apply { runCatching { performScrollTo() } }

    protected fun type(placeholder: String, text: String) = rule.onNodeWithContentDescription(placeholder).performScrollToIfNeeded().performTextInput(text)

    /** 执行切换并等列表重新加载完。 */
    protected fun change(action: () -> Unit) {
        rule.runOnIdle(action)
        rule.waitForIdle()
        waitUntil { !model.mail.inbox.loading && !model.mail.duck.loading && model.mail.home.loaded }
        rule.waitForIdle()
    }
}
