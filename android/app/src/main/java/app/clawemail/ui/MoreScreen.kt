package app.clawemail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.clawemail.AppModel
import app.clawemail.BuildConfig
import app.clawemail.data.MAILPIT
import app.clawemail.notify.Hub
import app.clawemail.notify.Link

@Composable
fun MoreScreen(
    model: AppModel,
    system: SystemState,
    theme: String,
    onTheme: (String) -> Unit,
    onFingerprint: (Boolean, () -> Unit) -> Unit,
    onLightIcon: (Boolean) -> Unit,
    onAllowNotifications: () -> Unit,
    onAllowBackground: () -> Unit,
) {
    val store = model.store
    var notify by remember { mutableStateOf(store.notify) }
    var codeOnLock by remember { mutableStateOf(store.codeOnLockScreen) }
    var autoCopy by remember { mutableStateOf(store.autoCopy) }
    var fingerprint by remember { mutableStateOf(store.fingerprint) }
    var lightIcon by remember { mutableStateOf(store.lightIcon) }
    var leaving by remember { mutableStateOf(false) }
    val link by Hub.link.collectAsState()

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(PagePadding)) {
        Row(Modifier.heightIn(min = 66.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Label("更多", 28, weight = FontWeight.SemiBold)
        }
        Card(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Row(Modifier.padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                BrandMark(48.dp)
                Column(Modifier.weight(1f)) {
                    Label(model.session?.host.orEmpty(), 17, weight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                        val (dot, text) = when {
                            !notify -> palette.text3 to "已登录，通知已关闭"
                            link == Link.ONLINE -> palette.good to "已连接，新邮件会立即提醒"
                            link == Link.CONNECTING -> palette.accent to "正在连接"
                            else -> palette.text3 to "后台连接未运行"
                        }
                        Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
                        Label(text, 14, color = palette.text2)
                    }
                }
            }
        }

        Group("通知") {
            SwitchRow("新邮件通知", notify) {
                notify = it
                model.setNotify(it)
            }
            if (notify && !system.notificationsAllowed) {
                Divider()
                SettingRow("系统未允许通知", "点按去系统设置里打开", danger = true, onClick = onAllowNotifications) { Glyph(Glyph.Forward, 17.dp, tint = palette.text3) }
            }
            Divider()
            SwitchRow("锁屏显示验证码", codeOnLock, "关闭后解锁才能看到", enabled = notify) {
                codeOnLock = it
                store.codeOnLockScreen = it
            }
            Divider()
            SwitchRow("收到后自动复制验证码", autoCopy, enabled = notify) {
                autoCopy = it
                store.autoCopy = it
            }
            Divider()
            SettingRow(
                "后台运行",
                if (system.backgroundAllowed) "小米、华为、OPPO、vivo 等还需在系统里允许自启动" else "未允许时，息屏后通知可能延迟",
                onClick = if (system.backgroundAllowed) null else onAllowBackground,
            ) { if (system.backgroundAllowed) Label("已允许", 15, color = palette.text3) else ValueArrow("去允许") }
        }

        Group("安全与外观") {
            SwitchRow("指纹解锁", fingerprint, if (system.canLock) "也可使用面容或锁屏密码" else "请先在系统里设置锁屏密码", enabled = system.canLock || fingerprint) { on ->
                onFingerprint(on) { fingerprint = on }
            }
            Divider()
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
                Label("外观", 16, weight = FontWeight.Medium)
                Segments(listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色"), theme, onTheme)
                Label("桌面图标", 16, Modifier.padding(top = 6.dp), weight = FontWeight.Medium)
                Segments(listOf("dark" to "深色", "light" to "浅色"), if (lightIcon) "light" else "dark") {
                    if (lightIcon != (it == "light")) {
                        lightIcon = it == "light"
                        onLightIcon(lightIcon)
                    }
                }
            }
        }

        Group("邮箱") {
            val (mailpit, claw) = model.mailboxes.partition { it.connectionId == MAILPIT }
            SettingRow("Claw 邮箱") { Label("${claw.size}", 15, color = palette.text3) }
            Divider()
            SettingRow("Mailpit 邮箱") { Label("${mailpit.size}", 15, color = palette.text3) }
        }

        Group("账号") { SettingRow("退出登录", danger = true, onClick = { leaving = true }) }
        Label("ClawEmail ${BuildConfig.VERSION_NAME}　添加邮箱、连接等设置请使用网页版", 13, Modifier.padding(horizontal = 20.dp, vertical = 16.dp), palette.text3, lines = 2)
    }

    if (leaving) {
        ConfirmDialog("退出登录？", "这台手机将不再收到新邮件通知，服务器上的邮件不受影响。", "退出", { leaving = false }) {
            model.logout()
            null
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    SectionTitle(title)
    Card(Modifier.padding(horizontal = 16.dp)) { content() }
}
