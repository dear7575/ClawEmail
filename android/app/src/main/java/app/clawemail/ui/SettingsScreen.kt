package app.clawemail.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import app.clawemail.AppIcon
import app.clawemail.AppModel
import app.clawemail.BuildConfig
import app.clawemail.SettingsPage
import app.clawemail.data.MAILPIT
import app.clawemail.notify.Hub
import app.clawemail.notify.Link
import app.clawemail.notify.Push
import app.clawemail.notify.PushState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 精确到秒，方便与服务器日志对照。 */
private val pushTime = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

/** 开启了通知却收不到时为真，用于头像上的红点和设置里的提示。 */
fun hasTrouble(model: AppModel, system: SystemState, push: PushState) =
    model.store.notify && (!system.notificationsAllowed || (!model.store.keepConnected && push.error != null))

/** 依次打开的设置页，一层盖一层；关闭动画期间仍显示刚才的内容。 */
@Composable
fun SettingsScreen(
    model: AppModel,
    system: SystemState,
    theme: String,
    onTheme: (String) -> Unit,
    onFingerprint: (Boolean, () -> Unit) -> Unit,
    onIcon: (AppIcon) -> Unit,
    onAllowNotifications: () -> Unit,
    onAllowBackground: () -> Unit,
    onAllowIsland: () -> Unit,
) {
    val store = model.store
    var notify by remember { mutableStateOf(store.notify) }
    var keepConnected by remember { mutableStateOf(store.keepConnected) }
    var fingerprint by remember { mutableStateOf(store.fingerprint) }
    LaunchedEffect(Unit) {
        model.loadServer()
        model.mail.loadServer()
    }
    val push by Push.state.collectAsState()
    val link by Hub.link.collectAsState()
    val back = model::leaveSettings

    var pages by remember { mutableStateOf(model.settingsPages) }
    if (model.settingsPages.isNotEmpty()) pages = model.settingsPages
    SettingsLayer(model, pages, 0) { page ->
        when (page) {
            SettingsPage.MAIN -> MainPage(model, system, theme, notify, keepConnected, fingerprint, push, back)
            SettingsPage.ACCOUNT -> AccountPage(model, back)
            SettingsPage.MODULES -> ModulesPage(model, back)
            SettingsPage.ADD -> AddModulePage(model, back)
            SettingsPage.MODULE -> ModulePage(model, back)
            SettingsPage.SERVICE -> ServicePage(model, back)
            SettingsPage.ACTIONS -> ActionsPage(model, back)
            SettingsPage.BOARD -> BoardPage(model, back)
            SettingsPage.CLAW -> MailboxPage(model, false, back)
            SettingsPage.MAILPIT -> MailboxPage(model, true, back)
            SettingsPage.DUCK -> DuckAccountsPage(model, back)
            SettingsPage.STATS -> StatsPage(model, back)
            SettingsPage.CLAW_LINK -> ConnectionsPage(model, back)
            SettingsPage.MAILPIT_LINK -> MailpitPage(model, back)
            SettingsPage.SYNC -> SyncPage(model, back)
            SettingsPage.CODES -> CodesPage(model, system, notify, onAllowIsland, back)
            SettingsPage.NETWORK -> NetworkPage(model, back)
            SettingsPage.TELEGRAM -> TelegramPage(model, back)
            SettingsPage.DEVICES -> DevicesPage(model, back)
            SettingsPage.NOTIFY -> NotifyPage(model, system, notify, {
                notify = it
                model.setNotify(it)
            }, onAllowNotifications, back)
            SettingsPage.CONNECT -> ConnectPage(model, system, notify, keepConnected, {
                keepConnected = it
                model.setKeepConnected(it)
            }, push, link, onAllowBackground, back)
            SettingsPage.LOOK -> LookPage(theme, onTheme, back)
            SettingsPage.ICON -> IconPage(model.icon, onIcon, back)
            SettingsPage.FEEL -> PageFrame("手感", back) {
                block(14.dp) {
                    Group(note = "还需在手机系统里打开“触感反馈”。") { SwitchRow("按键震动", model.feelOn, Glyph.Touch) { model.setFeel(it) } }
                }
            }
            SettingsPage.LOCK -> PageFrame("安全", back) {
                block(14.dp) {
                    Group("应用锁定", if (system.canLock) "离开一分钟后再打开需要验证，最近任务里也不显示内容。可以使用指纹、面容或锁屏密码。" else "请先在手机系统里设置锁屏密码。") {
                        SwitchRow("指纹解锁", fingerprint, Glyph.Finger, enabled = system.canLock || fingerprint) { on -> onFingerprint(on) { fingerprint = on } }
                    }
                }
            }
            SettingsPage.LOG -> LogPage(model, back)
            SettingsPage.ABOUT -> PageFrame("关于", back) {
                block(28.dp) {
                    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
                        BrandMark(72.dp)
                        Label("Norhaven", Type.title.copy(fontSize = 18.sp), Modifier.padding(top = 8.dp))
                        Label("北港不夏", Type.facts, color = palette.text2)
                        Label("版本 ${BuildConfig.VERSION_NAME}", Type.facts, color = palette.text3)
                    }
                }
                block { Group { OpenRow("项目主页", Glyph.Code, "https://github.com/dear7575/Norhaven") } }
            }
        }
    }
}

/** [depth] 是第几层；上面还有页面时，这一层不响应返回和读屏。 */
@Composable
private fun SettingsLayer(model: AppModel, pages: List<SettingsPage>, depth: Int, content: @Composable (SettingsPage) -> Unit) {
    val page = pages.getOrNull(depth)
    var last by remember { mutableStateOf(page) }
    if (page != null) last = page
    val covered = pages.size > depth + 1
    val above = rememberPush(covered)
    Box(Modifier.beneath(above).then(if (covered) Modifier.clearAndSetSemantics {} else Modifier)) { last?.let { key(it) { content(it) } } }
    PushLayer(covered, above, model::leaveSettings, backEnabled = pages.size == depth + 2 && model.settings != null && model.mail.detail == null) { SettingsLayer(model, pages, depth + 1, content) }
}

/** App 自己的设置，只列功能和当前值；各个模块的设置在它们自己的最后一页。 */
@Composable
private fun MainPage(model: AppModel, system: SystemState, theme: String, notify: Boolean, keepConnected: Boolean, fingerprint: Boolean, push: PushState, onBack: () -> Unit) {
    var leaving by remember { mutableStateOf(false) }
    PageFrame("设置", onBack) {
        block(14.dp) { AccountCard(model) { model.openSettings(SettingsPage.ACCOUNT) } }
        // 图标上有红点时，进来先看到是哪一项。
        val blocked = notify && !system.notificationsAllowed
        val broken = notify && !keepConnected && push.error != null
        if (blocked || broken) block {
            Group("需要处理") {
                if (blocked) SettingRow("系统没有允许发通知", Glyph.Bell, tint = palette.danger, go = Go.NEXT) { model.openSettings(SettingsPage.NOTIFY) }
                if (blocked && broken) Divider()
                if (broken) SettingRow("系统推送不可用", Glyph.Link, tint = palette.danger, go = Go.NEXT) { model.openSettings(SettingsPage.CONNECT) }
            }
        }
        block(12.dp) { Group { SettingRow("模块", Glyph.Layers, value = if (model.hub.services == null) null else "${model.modules.size}", go = Go.NEXT) { model.openSettings(SettingsPage.MODULES) } } }
        block {
            Group("通知") {
                SettingRow("通知总开关", Glyph.Bell, value = if (blocked) "需要处理" else onOff(notify), valueColor = if (blocked) palette.danger else palette.text2, go = Go.NEXT) { model.openSettings(SettingsPage.NOTIFY) }
                Divider()
                SettingRow(
                    "接收方式", Glyph.Link, value = if (broken) "需要处理" else if (keepConnected) "常驻连接" else "系统推送",
                    valueColor = if (broken) palette.danger else palette.text2, go = Go.NEXT,
                ) { model.openSettings(SettingsPage.CONNECT) }
                Divider()
                SettingRow("通知设备", Glyph.Phone, value = model.server.devices?.let { "${it.size}" }, go = Go.NEXT) { model.openSettings(SettingsPage.DEVICES) }
                Divider()
                SettingRow("转发到 Telegram", Glyph.Send, value = model.server.telegram?.let { if (it.ready) "已启用" else "未启用" }, go = Go.NEXT) { model.openSettings(SettingsPage.TELEGRAM) }
                Divider()
                SettingRow("推送记录", Glyph.History, go = Go.NEXT) { model.openSettings(SettingsPage.LOG) }
            }
        }
        block {
            Group("这台设备") {
                SettingRow("外观", Glyph.Look, value = themeName(theme), go = Go.NEXT) { model.openSettings(SettingsPage.LOOK) }
                Divider()
                SettingRow("图标", Glyph.Apps, value = model.icon.label, go = Go.NEXT, trailing = { BrandMark(22.dp) }) { model.openSettings(SettingsPage.ICON) }
                Divider()
                SettingRow("手感", Glyph.Touch, value = onOff(model.feelOn), go = Go.NEXT) { model.openSettings(SettingsPage.FEEL) }
                Divider()
                SettingRow("安全", Glyph.Lock, value = onOff(fingerprint), go = Go.NEXT) { model.openSettings(SettingsPage.LOCK) }
            }
        }
        block {
            Group("Norhaven 服务器") {
                SettingRow("网络代理", Glyph.Globe, value = model.server.network?.let { if (it.proxy.isEmpty()) "未使用" else "已设置" }, go = Go.NEXT) { model.openSettings(SettingsPage.NETWORK) }
            }
        }
        block {
            Group {
                SettingRow("关于", Glyph.Info, value = BuildConfig.VERSION_NAME, go = Go.NEXT) { model.openSettings(SettingsPage.ABOUT) }
                Divider()
                SettingRow("退出登录", Glyph.Leave, tint = palette.danger, feel = Feel.HEAVY) { leaving = true }
            }
        }
    }
    if (leaving) {
        ConfirmDialog("退出登录？", "这台手机将不再收到任何通知，服务器上的内容不受影响。", "退出", { leaving = false }) {
            model.logout()
            null
        }
    }
}

private fun onOff(on: Boolean) = if (on) "开" else "关"

private fun themeName(theme: String) = when (theme) {
    "light" -> "浅色"
    "dark" -> "深色"
    else -> "跟随系统"
}

/** 设置页里的一块内容，各块之间间距一致。 */
internal fun LazyListScope.block(top: Dp = 20.dp, content: @Composable () -> Unit) = item { Box(Modifier.padding(start = 16.dp, end = 16.dp, top = top)) { content() } }

@Composable
private fun AccountCard(model: AppModel, onClick: () -> Unit) = Card(Modifier.tap(onClick = onClick), 16.dp, PaddingValues(14.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        BrandMark(54.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Label("Norhaven", Type.title.copy(fontSize = 18.sp))
            Label(model.session?.host.orEmpty(), Type.value, color = palette.text3)
        }
        Glyph(Glyph.Forward, 16.dp, tint = palette.faint)
    }
}

/** 在浏览器里打开网页的一行。 */
@Composable
private fun OpenRow(title: String, icon: ImageVector, url: String) {
    val context = LocalContext.current
    SettingRow(title, icon, go = Go.OUTSIDE) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            // 手机上没有浏览器。
        }
    }
}

@Composable
private fun AccountPage(model: AppModel, onBack: () -> Unit) = PageFrame("账号", onBack) {
    block(14.dp) {
        Group("服务器") {
            SettingRow("地址", Glyph.Link, value = model.session?.host.orEmpty())
        }
    }
    block { Group { OpenRow("打开网页版", Glyph.Globe, model.session?.baseUrl.orEmpty()) } }
}

/** 需要用户处理的问题和处理按钮。 */
@Composable
private fun Notice(title: String, text: String, action: String, onClick: () -> Unit) = Card(padding = PaddingValues(14.dp), fill = palette.dangerSoft, ring = palette.dangerLine) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Glyph(Glyph.Alert, 20.dp, tint = palette.danger)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Label(title, Type.row.copy(fontWeight = FontWeight.SemiBold), lines = 2)
            Label(text, Type.facts, color = palette.text2, lines = 4)
            AppButton(action, Modifier.padding(top = 6.dp), compact = true, onClick = onClick)
        }
    }
}

@Composable
private fun NotifyPage(
    model: AppModel, system: SystemState, notify: Boolean, onNotify: (Boolean) -> Unit,
    onAllowNotifications: () -> Unit, onBack: () -> Unit,
) {
    val good = palette.good
    val bad = palette.danger
    PageFrame("通知", onBack) {
        if (notify && !system.notificationsAllowed) {
            block(14.dp) { Notice("系统没有允许 Norhaven 发通知", "邮件、验证码和其他通知都不会提醒，请在系统设置里打开。", "前往系统设置", onAllowNotifications) }
        }
        block(if (notify && !system.notificationsAllowed) 20.dp else 14.dp) {
            Group("通知总控") {
                SwitchRow("接收通知", notify, Glyph.Bell, onChange = onNotify)
                Divider()
                SettingRow(
                    "横幅与铃声", Glyph.Tune, value = if (system.notificationsAllowed) "已允许" else "未允许",
                    dot = if (system.notificationsAllowed) good else bad, valueColor = if (system.notificationsAllowed) palette.text2 else bad, go = Go.OUTSIDE, onClick = onAllowNotifications,
                )
            }
        }
    }
}

/** 邮件模块的“提醒和验证码”。 */
@Composable
private fun CodesPage(model: AppModel, system: SystemState, notify: Boolean, onAllowIsland: () -> Unit, onBack: () -> Unit) {
    val store = model.store
    var island by remember { mutableStateOf(store.island) }
    var codeOnLock by remember { mutableStateOf(store.codeOnLockScreen) }
    var autoCopy by remember { mutableStateOf(store.autoCopy) }
    val good = palette.good
    val bad = palette.danger
    PageFrame("提醒和验证码", onBack) {
        block(14.dp) {
            Group("验证码") {
                val supported = system.islandSupported
                SwitchRow("验证码上岛", island && supported, Glyph.Island, if (supported) "在屏幕顶部显示 5 分钟" else "需要安卓 16", notify && supported) {
                    island = it
                    store.island = it
                }
                if (supported) {
                    Divider()
                    SettingRow(
                        "实时通知权限", Glyph.Tune, value = if (system.islandAllowed) "已允许" else "未允许", dot = if (system.islandAllowed) good else bad,
                        valueColor = if (system.islandAllowed) palette.text2 else bad, go = Go.OUTSIDE, enabled = notify, onClick = onAllowIsland,
                    )
                }
                Divider()
                SwitchRow("锁屏显示验证码", codeOnLock, Glyph.Lock, "关闭后解锁才能看到", notify) {
                    codeOnLock = it
                    store.codeOnLockScreen = it
                }
                Divider()
                SwitchRow("自动复制验证码", autoCopy, Glyph.Copy, enabled = notify) {
                    autoCopy = it
                    store.autoCopy = it
                }
            }
        }
        model.hub.sources.orEmpty().firstOrNull { it.kind == "mail" }?.let { source ->
            block { Group(note = "Claw 账号断开、Mailpit 连不上时的通知。") { SettingRow("收信出问题时", Glyph.Alert, value = source.level.label, go = Go.NEXT) { model.levelOf = source.id } } }
        }
        if (!notify) block { Group { SettingRow("通知已经关闭", Glyph.Bell, value = "去打开", go = Go.NEXT) { model.openSettings(SettingsPage.NOTIFY) } } }
        block { Group(note = "点按后回到桌面，5 秒后会收到一条示例验证码。") { SettingRow("发送示例通知", Glyph.Send, enabled = notify, onClick = model::showSample) } }
    }
}

@Composable
private fun ConnectPage(
    model: AppModel, system: SystemState, notify: Boolean, keepConnected: Boolean, onKeep: (Boolean) -> Unit,
    push: PushState, link: Link, onAllowBackground: () -> Unit, onBack: () -> Unit,
) = PageFrame("接收方式", onBack) {
    val broken = notify && !keepConnected && push.error != null
    if (broken) block(14.dp) { Notice("系统推送不可用", "${push.error}。在恢复之前，每 15 分钟检查一次。", "重试", model::retryPush) }
    block(if (broken) 20.dp else 14.dp) {
        Group("通知怎样送到手机") {
            WayRow("系统推送", "由谷歌服务送达，通知栏没有常驻通知", Glyph.Send, !keepConnected) { onKeep(false) }
            Divider()
            WayRow("常驻连接", "不依赖谷歌服务，通知栏会一直有一条通知", Glyph.Link, keepConnected) { onKeep(true) }
        }
    }
    block {
        Group("状态", "部分国产手机还需在系统的应用管理里允许 Norhaven 自启动，否则息屏后可能收不到。") {
            val (dot, text) = when {
                !notify -> palette.faint to "通知已关闭"
                keepConnected && link == Link.ONLINE -> palette.good to "已连接"
                keepConnected && link == Link.CONNECTING -> palette.accentDot to "正在连接"
                keepConnected -> palette.faint to "未运行"
                push.ready -> palette.good to "正常"
                push.checking -> palette.accentDot to "正在检查"
                else -> palette.danger to "不可用"
            }
            SettingRow("连接", Glyph.Link, value = text, dot = dot)
            Divider()
            SettingRow(
                "后台运行", Glyph.Battery, value = if (system.backgroundAllowed) "已允许" else "未允许", dot = if (system.backgroundAllowed) palette.good else palette.danger,
                valueColor = if (system.backgroundAllowed) palette.text2 else palette.danger, go = if (system.backgroundAllowed) null else Go.OUTSIDE,
                onClick = if (system.backgroundAllowed) null else onAllowBackground,
            )
        }
    }
}

@Composable
private fun WayRow(title: String, note: String, icon: ImageVector, on: Boolean, onClick: () -> Unit) =
    SettingRow(title, icon, note, feel = Feel.TICK, trailing = { if (on) Glyph(Glyph.Check, 16.dp, "已选择", palette.control) }) { if (!on) onClick() }

@Composable
private fun LogPage(model: AppModel, onBack: () -> Unit) {
    val records = remember { model.store.pushLog }
    PageFrame("推送记录", onBack) {
        if (records.isEmpty()) item { EmptyState("还没有收到推送", "使用系统推送收到新邮件后，会在这里记录结果。") } else block(14.dp) {
            Group(note = "只记录手机收到的推送。邮件编号与服务器日志里的 mailId 相同；这里没有某个编号，说明系统没有把那条推送交给 App。") {
                records.forEachIndexed { index, record ->
                    if (index > 0) Divider(14.dp)
                    SettingRow(record.result, note = if (record.mailId > 0) "邮件编号 ${record.mailId}" else null, value = pushTime.format(Instant.ofEpochMilli(record.at).atZone(ZoneId.systemDefault())))
                }
            }
        }
    }
}

@Composable
private fun LookPage(theme: String, onTheme: (String) -> Unit, onBack: () -> Unit) = PageFrame("外观", onBack) {
    block(14.dp) {
        Group("颜色模式", padding = PaddingValues(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf("system" to listOf(Light, Dark), "light" to listOf(Light), "dark" to listOf(Dark)).forEach { (mode, colors) ->
                    Pick(themeName(mode), theme == mode, Modifier.weight(1f), { onTheme(mode) }) { shape ->
                        Row(Modifier.fillMaxWidth().height(134.dp).clip(shape)) { colors.forEach { MiniScreen(it, Modifier.weight(1f)) } }
                    }
                }
            }
        }
    }
}

/** 带预览的单选项，选中时有蓝色外框和对勾。 */
@Composable
internal fun Pick(name: String, on: Boolean, modifier: Modifier, onClick: () -> Unit, description: String? = null, preview: @Composable (RoundedCornerShape) -> Unit) = Column(
    modifier.clip(RoundedCornerShape(16.dp)).tap(feel = Feel.TICK, role = Role.RadioButton, onClick = onClick).semantics {
        selected = on
        if (description != null) contentDescription = description
    }.padding(2.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    val shape = RoundedCornerShape(11.dp)
    Box(Modifier.border(2.dp, if (on) palette.control else Color.Transparent, RoundedCornerShape(14.dp)).padding(3.dp)) { preview(shape) }
    Row(Modifier.heightIn(min = 20.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        if (on) Glyph(Glyph.Check, 14.dp, tint = palette.control)
        Label(name, if (on) Type.buttonSmall.copy(fontWeight = FontWeight.SemiBold) else Type.buttonSmall, color = if (on) palette.text else palette.text2)
    }
}

/** 主页面的缩略图，用所选配色画出。 */
@Composable
private fun MiniScreen(colors: Palette, modifier: Modifier) = Canvas(modifier.fillMaxHeight()) {
    val unit = 1.dp.toPx()
    fun bar(x: Float, y: Float, width: Float, height: Float, color: Color) = drawRoundRect(color, Offset(x * unit, y * unit), Size(width * unit, height * unit), CornerRadius(height * unit / 2))
    val wide = size.width / unit
    drawRect(colors.page)
    drawRect(colors.line, style = Stroke(unit))
    bar(8f, 9f, 9f, 9f, colors.solid)
    bar(20f, 9f, (wide - 28f) * 0.5f, 9f, colors.field)
    for (row in 0..2) {
        val y = 30f + row * 20f
        bar(8f, y, 12f, 12f, if (row == 0) colors.accentDot else colors.field)
        bar(24f, y + 1.5f, (wide - 32f) * 0.62f, 3.5f, colors.text2)
        bar(24f, y + 7.5f, (wide - 32f) * 0.9f, 3f, colors.line)
    }
    bar(8f, 112f, wide - 16f, 13f, colors.field)
}
