package app.clawemail

import androidx.compose.ui.test.SemanticsNodeInteraction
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
import app.clawemail.data.Session
import app.clawemail.data.Store
import app.clawemail.notify.Notifier
import app.clawemail.notify.Push
import app.clawemail.notify.PushState
import app.clawemail.ui.AppScreen
import app.clawemail.ui.ClawTheme
import app.clawemail.ui.SystemState
import com.github.takahirom.roborazzi.captureScreenRoboImage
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

    protected fun waitFor(text: String) = waitUntil {
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    protected fun tap(text: String) {
        rule.onAllNodesWithText(text).onFirst().performClick()
        rule.waitForIdle()
    }

    protected fun openDuck() {
        rule.onNodeWithContentDescription("邮件").performClick()
        rule.waitForIdle()
        tap("Duck 地址")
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
        rule.runOnIdle { model.settings = page }
        waitFor(text)
    }

    /** 等提交完成并出现提示。 */
    protected fun submit(button: String, message: String) {
        // 先等上一次的同名提示消失，否则会把旧提示当成这次的结果。
        waitUntil { rule.onAllNodesWithText(message, substring = true).fetchSemanticsNodes().isEmpty() }
        rule.onAllNodesWithText(button).onLast().performScrollToIfNeeded().performClick()
        waitFor(message)
        rule.waitForIdle()
    }

    protected fun SemanticsNodeInteraction.performScrollToIfNeeded() = apply { runCatching { performScrollTo() } }

    protected fun type(placeholder: String, text: String) = rule.onNodeWithContentDescription(placeholder).performScrollToIfNeeded().performTextInput(text)

    /** 执行切换并等列表重新加载完。 */
    protected fun change(action: () -> Unit) {
        rule.runOnIdle(action)
        rule.waitForIdle()
        waitUntil { !model.inbox.loading && !model.duck.loading && model.home.loaded }
        rule.waitForIdle()
    }
}
