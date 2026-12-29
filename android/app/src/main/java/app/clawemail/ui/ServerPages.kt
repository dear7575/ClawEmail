package app.clawemail.ui

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.clawemail.AppModel
import app.clawemail.MailModel
import app.clawemail.data.Connection
import app.clawemail.data.DayCount
import app.clawemail.data.Listener
import app.clawemail.data.MailStats
import app.clawemail.data.NetworkSettings
import app.clawemail.data.PushDevice
import app.clawemail.data.SyncSettings
import app.clawemail.data.fullTime
import app.clawemail.data.readable
import app.clawemail.notify.Link
import java.io.IOException
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** 等服务器返回内容：读取中显示进度，失败时可以重试。 */
private fun <T : Any> LazyListScope.whenLoaded(value: T?, error: String?, retry: () -> Unit, content: LazyListScope.(T) -> Unit) {
    if (value != null) return content(value)
    item { error?.let { EmptyState("读取失败", it, "重试", retry) } ?: Loading() }
}

@Composable
fun ConnectionsPage(model: AppModel, onBack: () -> Unit) {
    var binding by rememberSaveable { mutableStateOf(false) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val connections = model.mail.server.connections
    PageFrame("Claw 连接", onBack) {
        whenLoaded(connections, model.mail.server.error, model.mail::loadServer) { items ->
            if (items.isNotEmpty()) block(14.dp) {
                Group("已绑定的账号") {
                    items.forEachIndexed { index, connection ->
                        if (index > 0) Divider()
                        val (text, color) = connectionState(connection)
                        SettingRow(connection.name, Glyph.Link, value = text, dot = color, go = Go.NEXT) { opened = connection.id }
                    }
                }
            }
            block(if (items.isEmpty()) 14.dp else 20.dp) {
                Group(note = "用 163 邮箱收到的验证码绑定 Claw 账号，绑定后会自动同步它的邮箱。") { SettingRow("添加账号", Glyph.Plus) { binding = true } }
            }
        }
    }
    if (binding) BindSheet(model) { binding = false }
    connections?.firstOrNull { it.id == opened }?.let { ConnectionSheet(model, it) { opened = null } }
}

@Composable
private fun connectionState(connection: Connection): Pair<String, Color> = when {
    connection.online -> "在线" to palette.good
    connection.disconnected -> "已断开" to palette.faint
    else -> "需要重新绑定" to palette.danger
}

@Composable
private fun ConnectionSheet(model: AppModel, connection: Connection, onDismiss: () -> Unit) {
    var listeners by remember(connection.id) { mutableStateOf<List<Listener>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(connection.id) {
        try {
            listeners = model.mail.listeners(connection.id)
        } catch (error: IOException) {
            problem = error.readable()
        }
    }
    FormSheet(connection.name, onDismiss) { busy ->
        Card(radius = 16.dp) {
            SettingRow("账号", value = connection.account ?: "—")
            Divider(14.dp)
            SettingRow("根邮箱", value = connection.rootEmail ?: "—")
            Divider(14.dp)
            SettingRow("API Key", value = connection.apiKey ?: "—")
            Divider(14.dp)
            val all = listeners
            val failed = all.orEmpty().filter { it.failed }
            SettingRow(
                "收信监听", value = if (all == null) problem ?: "正在读取" else if (all.isEmpty()) "未运行" else "${all.count { it.live }} / ${all.size} 正常",
                dot = if (all.isNullOrEmpty()) null else if (failed.isEmpty()) palette.good else palette.danger,
            )
            failed.take(5).forEach {
                Divider(14.dp)
                SettingRow(it.email, note = it.error ?: "连接已断开")
            }
        }
        SubmitButton("刷新连接", ButtonKind.PRIMARY, busy = busy, onDone = onDismiss) { model.mail.refreshConnection(connection) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!connection.disconnected) AppButton("断开", Modifier.weight(1f), ButtonKind.DANGER, enabled = !busy.value) { asking = "断开" }
            // 与网页版一致：在线的连接要先断开才能删除。
            if (!connection.online) AppButton("删除", Modifier.weight(1f), ButtonKind.DANGER, enabled = !busy.value) { asking = "删除" }
        }
    }
    if (asking != null) {
        val delete = asking == "删除"
        ConfirmDialog(
            if (delete) "删除这个连接？" else "断开这个连接？",
            if (delete) "只删除服务器上的连接记录和缓存，不会注销 Claw 账号。" else "断开后不再收取它的新邮件，需要时可以重新绑定。",
            asking!!, { asking = null },
        ) { (if (delete) model.mail.deleteConnection(connection) else model.mail.disconnect(connection)).also { if (it == null) onDismiss() } }
    }
}

@Composable
private fun BindSheet(model: AppModel, onDismiss: () -> Unit) = FormSheet("添加 Claw 账号", onDismiss) { busy ->
    var account by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var sent by rememberSaveable { mutableStateOf(false) }
    FieldGroup("163 邮箱") {
        Field(
            account, { account = it.trim().replace('＠', '@').lowercase().removeSuffix(MailModel.LOGIN_DOMAIN) }, "账号名",
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Email), suffix = MailModel.LOGIN_DOMAIN,
        )
    }
    val valid = account.isNotEmpty() && '@' !in account
    if (sent) {
        FieldGroup("邮箱收到的验证码") { Field(code, { code = it.filter(Char::isDigit) }, "验证码", keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)) }
        SubmitButton("绑定", enabled = valid && code.isNotEmpty(), busy = busy, onDone = onDismiss) { model.mail.bind(account, code) }
    }
    SubmitButton(if (sent) "重新发送验证码" else "发送验证码", if (sent) ButtonKind.SUBTLE else ButtonKind.SOLID, valid, busy, { sent = true }) { model.mail.sendLoginCode(account) }
}

@Composable
fun MailpitPage(model: AppModel, onBack: () -> Unit) = PageFrame("Mailpit 服务", onBack) {
    whenLoaded(model.mail.server.mailpit, model.mail.server.error, model.mail::loadServer) { saved ->
        block(14.dp) {
            var url by rememberSaveable(saved) { mutableStateOf(saved.url) }
            var user by rememberSaveable(saved) { mutableStateOf(saved.user) }
            var password by remember(saved) { mutableStateOf("") }
            Form("收取自建临时邮箱的邮件。用户名和密码用于 Mailpit 前面的反向代理，没有设置访问验证时留空。") {
                FieldGroup("服务地址") { Field(url, { url = it }, "http://mailpit:8025", keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri)) }
                FieldGroup("用户名") { Field(user, { user = it }, "可选") }
                FieldGroup("密码") { SecretField(password, { password = it }, if (saved.hasPassword) "已设置，留空则不变" else "可选") }
                SubmitButton("保存") { model.mail.saveMailpit(url, user, password) }
            }
        }
    }
}

/** 选中后立即保存的单选分组。 */
@Composable
private fun PickGroup(title: String, note: String, options: List<Pair<String, String>>, selected: String, onPick: (String) -> Unit) = Group(title, note) {
    options.forEachIndexed { index, (value, text) ->
        if (index > 0) Divider(14.dp)
        SettingRow(text, feel = Feel.TICK, trailing = { if (value == selected) Glyph(Glyph.Check, 16.dp, "已选择", palette.control) }) { if (value != selected) onPick(value) }
    }
}

@Composable
fun SyncPage(model: AppModel, onBack: () -> Unit) {
    val work = rememberCoroutineScope()
    fun save(value: SyncSettings) {
        work.launch { model.mail.saveSync(value)?.let(model::show) }
    }
    PageFrame("后台同步", onBack) {
        whenLoaded(model.mail.server.sync, model.mail.server.error, model.mail::loadServer) { saved ->
            block(14.dp) {
                PickGroup("收件同步", "服务器按这个频率检查全部邮箱，发现新邮件就发通知。", SYNC_OPTIONS, saved.interval) { save(saved.copy(interval = it)) }
            }
            block {
                PickGroup("断线重连", "服务器与邮箱的实时连接断开后，多久重试一次。", listOf("standard" to "标准", "slow" to "慢速"), saved.reconnect) { save(saved.copy(reconnect = it)) }
            }
            block {
                PickGroup("服务器日志", "控制服务器是否输出连接过程，平时用静默即可。", listOf("quiet" to "静默", "lifecycle" to "连接和断开", "verbose" to "详细"), saved.log) { save(saved.copy(log = it)) }
            }
        }
    }
}

private val SYNC_OPTIONS = listOf("manual" to "仅手动", "30" to "每 30 秒", "60" to "每 60 秒", "300" to "每 5 分钟")

fun syncName(interval: String) = SYNC_OPTIONS.firstOrNull { it.first == interval }?.second.orEmpty()

@Composable
fun NetworkPage(model: AppModel, onBack: () -> Unit) = PageFrame("网络代理", onBack) {
    whenLoaded(model.server.network, model.server.error, model::loadServer) { saved ->
        block(14.dp) {
            var proxy by rememberSaveable(saved) { mutableStateOf(saved.proxy) }
            var timeout by rememberSaveable(saved) { mutableStateOf("${saved.timeoutMs}") }
            val limit = timeout.toIntOrNull()?.takeIf { it in 1000..120_000 }
            Form("服务器访问 Duck、Telegram 和系统推送时使用。能直接访问时代理留空。") {
                FieldGroup("代理地址") { Field(proxy, { proxy = it }, "http://host.docker.internal:7890", keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri)) }
                FieldGroup("请求超时（毫秒，1000 到 120000）") { Field(timeout, { timeout = it.filter(Char::isDigit).take(6) }, "15000", keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)) }
                SubmitButton("保存", enabled = limit != null) { model.saveNetwork(NetworkSettings(proxy.trim(), limit!!)) }
            }
        }
    }
}

@Composable
fun TelegramPage(model: AppModel, onBack: () -> Unit) = PageFrame("Telegram", onBack) {
    whenLoaded(model.server.telegram, model.server.error, model::loadServer) { saved ->
        block(14.dp) {
            var enabled by rememberSaveable(saved) { mutableStateOf(saved.enabled) }
            var token by remember(saved) { mutableStateOf("") }
            var chat by rememberSaveable(saved) { mutableStateOf(saved.chatId) }
            var webhook by rememberSaveable(saved) { mutableStateOf(saved.webhook) }
            var html by rememberSaveable(saved) { mutableStateOf(saved.html) }
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Group { SwitchRow("转发新邮件", enabled, Glyph.Send) { enabled = it } }
                Form("Token 从 BotFather 获取。公网地址用于接收命令，也是通知里“打开”按钮的链接；安装命令后要先卸载才能修改。") {
                    FieldGroup("Bot Token") { SecretField(token, { token = it }, saved.tokenPreview?.let { "$it，留空则不变" } ?: "从 BotFather 获取") }
                    FieldGroup("Chat ID") { Field(chat, { chat = it }, "私聊、群组或频道的编号") }
                    FieldGroup("公网地址") {
                        Field(webhook, { webhook = it }, "https://mail.example.com", keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri), enabled = !saved.commands)
                    }
                    FieldGroup("通知格式") { Segments(listOf("html" to "富文本", "plain" to "纯文本"), if (html) "html" else "plain") { html = it == "html" } }
                    SubmitButton("保存") {
                        model.saveTelegram(saved.copy(enabled = enabled, chatId = chat, webhook = webhook, html = html), token)
                    }
                }
            }
        }
        if (saved.ready) {
            block {
                Group("邮件命令", if (saved.webhook.isEmpty()) "需要先填写公网地址。" else "安装后可以在聊天里发送 /latest、/unread、/help 查邮件。", PaddingValues(14.dp)) {
                    SubmitButton(if (saved.commands) "卸载命令" else "安装命令", if (saved.commands) ButtonKind.SUBTLE else ButtonKind.PRIMARY, saved.commands || saved.webhook.isNotEmpty()) {
                        model.setTelegramCommands(!saved.commands)
                    }
                }
            }
            block {
                var text by rememberSaveable { mutableStateOf("") }
                Form(title = "发一条消息") {
                    Field(text, { text = it.take(4096) }, "要发送到 Telegram 的内容", singleLine = false, minHeight = 100.dp)
                    SubmitButton("发送", ButtonKind.PRIMARY, text.isNotBlank(), onDone = { text = "" }) { model.sendTelegram(text) }
                }
            }
        }
    }
}

@Composable
fun DevicesPage(model: AppModel, onBack: () -> Unit) {
    var removing by remember { mutableStateOf<PushDevice?>(null) }
    PageFrame("通知设备", onBack) {
        whenLoaded(model.server.devices, model.server.error, model::loadServer) { devices ->
            if (devices.isEmpty()) item { EmptyState("还没有设备", "开启系统推送的手机和浏览器会显示在这里。") } else block(14.dp) {
                val own = model.store.pushId
                Group(note = "点一下可以移除不再使用的设备。") {
                    devices.forEachIndexed { index, device ->
                        if (index > 0) Divider()
                        val mine = device.id == own
                        SettingRow(
                            device.label, Glyph.Bell, device.lastSentAt?.let { "最近通知 ${fullTime(it).drop(5)}" } ?: "还没有发过通知",
                            value = if (mine) "本机" else null, onClick = if (mine) null else ({ removing = device }),
                        )
                    }
                }
            }
        }
    }
    removing?.let { device ->
        ConfirmDialog("移除这台设备？", "“${device.label}”将不再收到通知，可以在那台设备上重新开启。", "移除", { removing = null }) { model.removeDevice(device) }
    }
}

@Composable
fun StatsPage(model: AppModel, onBack: () -> Unit) {
    var stats by remember { mutableStateOf<MailStats?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    LaunchedEffect(tries) {
        error = null
        try {
            stats = model.mail.stats()
        } catch (failure: IOException) {
            error = failure.readable()
        }
    }
    PageFrame("收信统计", onBack) {
        val shown = stats
        if (shown == null) {
            item { error?.let { EmptyState("读取失败", it, "重试") { tries++ } } ?: Loading() }
            return@PageFrame
        }
        if (shown.days.isNotEmpty()) block(14.dp) { Group("最近两周收信", padding = PaddingValues(14.dp)) { DailyBars(shown.days) } }
        block {
            Group("总数") {
                val mailpit = model.mail.mailboxes.count { it.fromMailpit }
                listOf("邮件" to shown.total, "未读" to shown.unread, "Claw 邮箱" to model.mail.mailboxes.size - mailpit, "Mailpit 邮箱" to mailpit, "Duck 地址" to shown.duck)
                    .forEachIndexed { index, (name, count) ->
                        if (index > 0) Divider(14.dp)
                        SettingRow(name, value = "%,d".format(count))
                    }
            }
        }
    }
}

/** 每天收信数量的柱形图；点按或滑动查看某一天，默认为今天。 */
@Composable
private fun DailyBars(days: List<DayCount>) {
    var picked by remember(days) { mutableIntStateOf(days.lastIndex) }
    val vibrate = rememberFeel()
    val colors = palette
    val peak = days.maxOf { it.count }.coerceAtLeast(1)
    fun name(index: Int) = if (index == days.lastIndex) "今天" else "${days[index].date.monthValue}月${days[index].date.dayOfMonth}日"
    fun pick(x: Float, width: Int) {
        val index = (x / width * days.size).toInt().coerceIn(0, days.lastIndex)
        if (index != picked) vibrate(Feel.TICK)
        picked = index
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
        Label("${days[picked].count} 封", Type.hello.digits)
        Label(name(picked), Type.facts, Modifier.padding(bottom = 5.dp), colors.text3)
    }
    Canvas(
        Modifier.fillMaxWidth().padding(top = 12.dp).height(120.dp)
            .semantics { contentDescription = days.indices.joinToString("，") { "${name(it)} ${days[it].count} 封" } }
            .pointerInput(days) { detectTapGestures { pick(it.x, size.width) } }
            .pointerInput(days) { detectHorizontalDragGestures { change, _ -> pick(change.position.x, size.width) } },
    ) {
        val cell = size.width / days.size
        val bar = minOf(cell - 4.dp.toPx(), 16.dp.toPx())
        val base = size.height - 1.dp.toPx()
        days.forEachIndexed { index, day ->
            val height = base * day.count / peak
            if (day.count > 0) {
                val corner = CornerRadius(minOf(4.dp.toPx(), height, bar / 2))
                val area = Path().apply {
                    addRoundRect(RoundRect(Rect(Offset(cell * index + (cell - bar) / 2, base - height), Size(bar, height)), topLeft = corner, topRight = corner))
                }
                drawPath(area, if (index == picked) colors.control else colors.control.copy(alpha = 0.35f))
            }
        }
        drawLine(colors.line, Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
        Label(name(0), Type.facts, color = colors.text3)
        Label("今天", Type.facts, color = colors.text3)
    }
}
