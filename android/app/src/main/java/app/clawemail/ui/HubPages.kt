package app.clawemail.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.clawemail.AppIcon
import app.clawemail.AppModel
import app.clawemail.HubModel
import app.clawemail.Logo
import app.clawemail.Tab
import app.clawemail.data.HubService
import app.clawemail.data.NoticeLevel
import app.clawemail.data.NoticeSource
import app.clawemail.data.shortTime
import kotlinx.coroutines.launch

/** 设置里再往下一层的页面，例如某个服务或某个来源；关闭动画期间仍显示刚才的内容。 */
@Composable
private fun <T : Any> Nested(model: AppModel, target: T?, onBack: () -> Unit, under: @Composable (Modifier) -> Unit, over: @Composable (T) -> Unit) {
    var last by remember { mutableStateOf(target) }
    if (target != null) last = target
    val push = rememberPush(target != null)
    under(Modifier.beneath(push).then(if (target != null) Modifier.clearAndSetSemantics {} else Modifier))
    PushLayer(target != null, push, onBack, backEnabled = model.detail == null) { last?.let { over(it) } }
}

// ---------- 服务管理 ----------

@Composable
fun HubServicesPage(model: AppModel, onBack: () -> Unit) {
    val hub = model.hub
    val close = { hub.editingService = null }
    Nested(model, hub.editingService, close, { modifier ->
        PageFrame("服务管理", onBack, modifier) {
            block(14.dp) { Group { SettingRow("添加服务", Glyph.Plus, go = Go.NEXT) { hub.editingService = HubModel.NEW } } }
            val services = hub.services
            when {
                services == null -> item { hub.servicesError?.let { EmptyState("读取失败", it, "重试", hub::loadServices) } ?: Loading() }
                services.isNotEmpty() -> block {
                    Group("管理服务", "这里显示能不能连上，节点离线等情况在“服务”页查看。") {
                        services.forEachIndexed { index, service ->
                            if (index > 0) Divider(64.dp)
                            val (text, color) = if (service.error != null) "连不上" to palette.danger else if (service.nodes != null) "正常" to palette.good else "正在读取" to palette.text3
                            TileRow(service.name, service.host, { IconTile(Glyph.Server, Hue.GREEN) }, text, color) { hub.editingService = service.id }
                        }
                    }
                }
            }
        }
    }) { id -> ServicePage(model, hub.services.orEmpty().firstOrNull { it.id == id }, close) }
}

@Composable
private fun TileRow(title: String, note: String, tile: @Composable () -> Unit, value: String, color: Color = palette.text2, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().tap(role = null, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    tile()
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Label(title, Type.row)
        if (note.isNotEmpty()) Label(note, Type.facts.digits, color = palette.text3)
    }
    Label(value, Type.value, color = color)
    Glyph(Glyph.Forward, 16.dp, tint = palette.faint)
}

/** 添加或修改一个服务；[old] 为空时是添加。 */
@Composable
private fun ServicePage(model: AppModel, old: HubService?, onBack: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(old?.name ?: "Komari") }
    var url by rememberSaveable { mutableStateOf(old?.baseUrl.orEmpty()) }
    var secret by remember { mutableStateOf("") }
    var checked by remember(url, secret) { mutableStateOf<Int?>(null) }
    var deleting by remember { mutableStateOf(false) }
    val busy = remember { mutableStateOf(false) }
    PageFrame(if (old == null) "添加服务" else old.name, onBack) {
        if (old == null) block(14.dp) {
            Group("选择服务", "Nginx Proxy Manager、frps 和 Sub-Store 会在后面的版本加入。") {
                SettingRow("Komari", leading = { IconTile(Glyph.Server, Hue.GREEN, 30.dp) }, note = "服务器状态监控", trailing = { Glyph(Glyph.Check, 16.dp, "已选择", palette.control) })
            }
        }
        block(if (old == null) 20.dp else 14.dp) {
            Form("密钥保存在你的服务器上，手机里不留。") {
                FieldGroup("名称") { Field(name, { name = it.take(40) }, "例如 Komari") }
                FieldGroup("域名") { Field(url, { url = it }, "https://status.example.com", keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri)) }
                FieldGroup("API Key") { SecretField(secret, { secret = it }, if (old?.hasSecret == true) "已设置，留空则不变" else "公开站点可以留空") }
                checked?.let {
                    Row(Modifier.padding(horizontal = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Glyph(Glyph.Check, 15.dp, tint = palette.good)
                        Label("连接正常，读到 $it 个节点", Type.facts.digits, color = palette.good)
                    }
                }
                val ready = name.isNotBlank() && url.isNotBlank()
                // 已保存的密钥不会传回手机，没重新填写时由保存一并验证。
                if (old == null || secret.isNotEmpty()) SubmitButton("测试连接", ButtonKind.SUBTLE, url.isNotBlank(), busy) {
                    val (count, error) = model.hub.test(url, secret)
                    checked = count
                    error
                }
                SubmitButton("保存", enabled = ready, busy = busy, onDone = onBack) { model.hub.saveService(old, name, url, secret) }
            }
        }
        if (old != null) block { Group { SettingRow("移除服务", Glyph.Trash, tint = palette.danger, feel = Feel.HEAVY) { deleting = true } } }
    }
    if (deleting && old != null) ConfirmDialog("移除 ${old.name}？", "只是不再从这里查看，不影响 Komari 本身。已收到的通知会保留。", "移除", { deleting = false }) {
        model.hub.deleteService(old).also { if (it == null) onBack() }
    }
}

// ---------- 通知来源 ----------

@Composable
fun SourcesPage(model: AppModel, onBack: () -> Unit) {
    val hub = model.hub
    val close = { hub.editingSource = null }
    var adding by rememberSaveable { mutableStateOf(false) }
    Nested(model, hub.source(hub.editingSource), close, { modifier ->
        PageFrame("通知来源", onBack, modifier) {
            val sources = hub.sources
            if (sources == null) {
                item { hub.sourcesError?.let { EmptyState("读取失败", it, "重试", hub::loadSources) } ?: Loading() }
                return@PageFrame
            }
            block(14.dp) { Group(note = "每个脚本或软件用一个来源，可以分别设置提醒方式。") { SettingRow("添加来源", Glyph.Plus, go = Go.NEXT) { adding = true } } }
            val (scripts, services) = sources.partition { it.fromScript }
            listOf("脚本和其他软件" to scripts, "已接入的服务" to services).forEach { (title, items) ->
                if (items.isNotEmpty()) block {
                    Group(title, if (items === services) "新邮件的提醒在“这台设备 → 通知”里设置。" else null) {
                        items.forEachIndexed { index, source ->
                            if (index > 0) Divider(64.dp)
                            TileRow(source.name, source.lastAt?.let { "上次收到：${shortTime(it)}" } ?: "还没有收到通知", { SourceTile(source) }, source.level.label) { hub.editingSource = source.id }
                        }
                    }
                }
            }
        }
    }) { shown -> SourcePage(model, hub.source(shown.id) ?: shown, close) }
    if (adding) NameSheet("添加来源", "", "添加", { adding = false }) { hub.addSource(it) }
}

@Composable
private fun NameSheet(title: String, value: String, action: String, onDismiss: () -> Unit, onSave: suspend (String) -> String?) = FormSheet(title, onDismiss) { busy ->
    var name by rememberSaveable { mutableStateOf(value) }
    FieldGroup("名称") { Field(name, { name = it.take(40) }, "例如 SSH 登录提醒") }
    SubmitButton(action, enabled = name.isNotBlank(), busy = busy, onDone = onDismiss) { onSave(name) }
}

@Composable
private fun SourcePage(model: AppModel, source: NoticeSource, onBack: () -> Unit) {
    val hub = model.hub
    val work = rememberCoroutineScope()
    var webhook by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf<String?>(null) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var chatting by rememberSaveable { mutableStateOf(false) }
    PageFrame(source.name, onBack) {
        block(14.dp) {
            Group("提醒方式", source.level.note + "。", androidx.compose.foundation.layout.PaddingValues(10.dp)) {
                Segments(NoticeLevel.entries.map { it.value to it.label }, source.level.value) { hub.setLevel(source, NoticeLevel.of(it)) }
            }
        }
        block {
            Group(note = if (source.telegram && model.server.telegram?.ready == false) "Telegram 还没有启用，要先在“设置 → Telegram”里填好才会转发。" else null) {
                SwitchRow("夜间静音", source.nightMute, Glyph.Moon, "晚上 11 点到早上 8 点不响，告警除外", source.level == NoticeLevel.RING) { hub.change(source.copy(nightMute = it)) }
                Divider()
                SwitchRow("同时转发到 TG", source.telegram, Glyph.Send) { hub.change(source.copy(telegram = it)) }
            }
        }
        val token = source.token
        if (token != null) block {
            val host = model.session?.baseUrl.orEmpty()
            val masked = "${token.take(4)}···${token.takeLast(4)}"
            Form(
                if (webhook) "用 POST 发送 JSON：title 为标题，message 为内容；加上 \"alert\": true 按告警处理。也可以直接发送文字。"
                else "把脚本里的 https://api.telegram.org 换成接口地址，再换掉 Token，Chat ID 不用改。",
                "接收地址",
            ) {
                FieldGroup("格式") { Segments(listOf("tg" to "兼容 TG 机器人", "hook" to "Webhook"), if (webhook) "hook" else "tg") { webhook = it == "hook" } }
                if (webhook) CopyField("地址", "$host/api/notify/$masked") { model.copy("$host/api/notify/$token", "已复制地址，里面有 Token，不要公开", secret = true) }
                else {
                    CopyField("接口地址", "$host/api/tg") { model.copy("$host/api/tg", "已复制接口地址") }
                    CopyField("Token", masked) { model.copy(token, "已复制 Token", secret = true) }
                }
            }
        }
        if (source.fromScript) block {
            Group(
                "菜单",
                if (source.menu) "菜单在“服务”页里打开，内容和按钮由脚本决定。"
                else "脚本如果带有 TG 机器人菜单，改好接口地址和 Token 并重启后，菜单会出现在“服务”页。",
            ) {
                SettingRow("连接状态", Glyph.Link, value = if (source.online) "已连上" else if (source.menu) "没有连上" else "没有菜单", dot = if (source.menu) source.menuDot() else null)
                Divider()
                SettingRow("Chat ID", Glyph.Send, note = "与脚本里填写的一致，收到通知后会自动填好", value = source.chatId ?: "未填写", go = Go.NEXT) { chatting = true }
            }
        }
        block {
            Group {
                SettingRow("发送测试通知", Glyph.Bell) { work.launch { hub.testSource(source)?.let(model::show) } }
                if (source.fromScript) {
                    Divider()
                    SettingRow("修改名称", Glyph.Edit, go = Go.NEXT) { naming = true }
                    Divider()
                    SettingRow("重新生成 Token", Glyph.Sync) { asking = "重新生成" }
                    Divider()
                    SettingRow("删除来源", Glyph.Trash, tint = palette.danger, feel = Feel.HEAVY) { asking = "删除" }
                }
            }
        }
    }
    if (chatting) FormSheet("Chat ID", { chatting = false }) { busy ->
        var chat by rememberSaveable { mutableStateOf(source.chatId.orEmpty()) }
        FieldGroup("Chat ID") { Field(chat, { text -> chat = text.filter { it.isDigit() || it == '-' }.take(19) }, "脚本里填写的数字", keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)) }
        SubmitButton("保存", enabled = Regex("-?\\d{1,18}").matches(chat), busy = busy, onDone = { chatting = false }) { hub.saveSource(source.copy(chatId = chat)) }
    }
    if (naming) NameSheet("修改名称", source.name, "保存", { naming = false }) { name -> hub.saveSource(source.copy(name = name.trim())) }
    when (asking) {
        "删除" -> ConfirmDialog("删除这个来源？", "它的 Token 立即失效，已收到的通知会保留。", "删除", { asking = null }) { hub.deleteSource(source).also { if (it == null) onBack() } }
        "重新生成" -> ConfirmDialog("重新生成 Token？", "原来的 Token 立即失效，用到它的脚本都要改。", "重新生成", { asking = null }) { hub.renewToken(source) }
    }
}

/** 只读的一项内容，点一下复制。 */
@Composable
private fun CopyField(title: String, text: String, onCopy: () -> Unit) = FieldGroup(title) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(shape).background(palette.field).border(0.5.dp, palette.line, shape)
            .tap(feel = Feel.DONE, label = "复制$title", onClick = onCopy).padding(horizontal = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(text, Type.value.digits, Modifier.weight(1f), lines = 2)
        Glyph(Glyph.Copy, 17.dp, "复制$title", palette.text3)
    }
}

// ---------- 底栏图标 ----------

private val DOCK_ROW = 58.dp

/** 调整底部栏：上面是实际效果，按住右侧拖动换位置。 */
@Composable
fun DockPage(model: AppModel, onBack: () -> Unit) = PageFrame("底栏图标", onBack) {
    val middle = model.dock.drop(1).dropLast(1)
    block(14.dp) {
        Row(Modifier.fillMaxWidth().height(54.dp).clearAndSetSemantics {}, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            DockTabs(model.dock, Tab.HOME) {}
            Box(Modifier.size(54.dp).glass(CircleShape, 10.dp), Alignment.Center) { Glyph(Glyph.Plus, 22.dp, tint = palette.text) }
        }
    }
    block {
        Group("底栏显示", "按住右边的横线拖动可以换位置。移除后仍可以从“服务”页进入。") {
            DockRow(Tab.HOME, null)
            Reorder({ model.dock.drop(1).dropLast(1) }, model::arrangeDock)
            Divider(64.dp)
            DockRow(Tab.SERVICES, null)
        }
    }
    val rest = AppModel.MOVABLE - middle.toSet()
    if (rest.isNotEmpty()) block {
        Group("可以换上") {
            rest.forEachIndexed { index, tab ->
                if (index > 0) Divider(64.dp)
                DockRow(tab, DockAction(Glyph.Plus, "添加", palette.good) { model.arrangeDock(middle + tab) })
            }
        }
    }
}

private class DockAction(val icon: ImageVector, val name: String, val color: Color, val run: () -> Unit)

/** 能拖动排序的几行；拖过半行就与相邻的一行换位。[current] 每次都取最新顺序，一帧内连续移动也不会错。 */
@Composable
private fun Reorder(current: () -> List<Tab>, onChange: (List<Tab>) -> Unit) {
    val vibrate = rememberFeel()
    val change by rememberUpdatedState(onChange)
    var dragged by remember { mutableStateOf<Tab?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    fun move(tab: Tab, by: Int) {
        val from = current().indexOf(tab)
        change(current().toMutableList().apply { add((from + by).coerceIn(0, lastIndex), removeAt(from)) })
    }
    current().forEach { tab ->
        androidx.compose.runtime.key(tab) {
            val held = tab == dragged
            val lift by animateFloatAsState(if (held) 1f else 0f, label = "lift")
            Column(
                Modifier.zIndex(if (held) 1f else 0f).graphicsLayer {
                    translationY = if (held) offset else 0f
                    shadowElevation = lift * 6.dp.toPx()
                }.background(if (held) palette.raised else Color.Transparent).semantics {
                    customActions = listOf(CustomAccessibilityAction("前移") { move(tab, -1); true }, CustomAccessibilityAction("后移") { move(tab, 1); true })
                },
            ) {
                Divider(64.dp)
                DockRow(tab, DockAction(Glyph.Minus, "移除", palette.danger) { change(current() - tab) }) {
                    Box(
                        Modifier.size(44.dp).pointerInput(tab) {
                            val row = DOCK_ROW.toPx()
                            detectDragGestures(
                                onDragStart = {
                                    dragged = tab
                                    offset = 0f
                                    vibrate(Feel.HEAVY)
                                },
                                onDragEnd = { dragged = null },
                                onDragCancel = { dragged = null },
                            ) { event, amount ->
                                event.consume()
                                offset += amount.y
                                val at = current().indexOf(tab)
                                val step = if (offset > row / 2 && at < current().lastIndex) 1 else if (offset < -row / 2 && at > 0) -1 else 0
                                if (step != 0) {
                                    move(tab, step)
                                    offset -= step * row
                                    vibrate(Feel.SLIDE)
                                }
                            }
                        },
                        Alignment.Center,
                    ) { Glyph(Glyph.Handle, 18.dp, "拖动${tab.label}", palette.faint) }
                }
            }
        }
    }
}

@Composable
private fun DockRow(tab: Tab, action: DockAction?, handle: (@Composable () -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().height(DOCK_ROW).padding(start = 6.dp, end = if (handle == null) 14.dp else 4.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (action == null) Box(Modifier.width(40.dp)) else {
        val press = rememberPress(0.9f)
        Box(Modifier.size(40.dp).tap(press, shade = false, label = "${action.name}${tab.label}", onClick = action.run), Alignment.Center) {
            Box(press.shrink.size(20.dp).clip(CircleShape).background(action.color), Alignment.Center) { Glyph(action.icon, 14.dp, "${action.name}${tab.label}", Color.White) }
        }
    }
    IconTile(tab.icon, tab.hue, 36.dp)
    Label(tab.label, Type.row, Modifier.weight(1f).padding(start = 4.dp))
    if (action == null) Label("固定", Type.value, color = palette.text3)
    handle?.invoke()
}

// ---------- 图标 ----------

/** 每款图标有深浅两种；桌面、通知栏和 App 内一起换。 */
@Composable
fun IconPage(current: AppIcon, onPick: (AppIcon) -> Unit, onBack: () -> Unit) = PageFrame("图标", onBack) {
    listOf(false, true).forEach { chinese ->
        block(14.dp) {
            Group(if (chinese) "北港不夏" else "Norhaven", if (chinese) "桌面、通知栏和 App 里的标志会一起更换。桌面可能要几秒才更新，有的手机会把图标移到末尾。" else null) {
                Logo.entries.filter { it.chinese == chinese }.forEachIndexed { index, logo ->
                    if (index > 0) Divider(14.dp)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Label(logo.label, Type.row, Modifier.weight(1f))
                        listOf(false, true).forEach { light ->
                            val icon = AppIcon(logo, light)
                            Pick(if (light) "浅色" else "深色", icon == current, Modifier.width(86.dp), { if (icon != current) onPick(icon) }, icon.label) { BrandMark(58.dp, Modifier.padding(2.dp), icon) }
                        }
                    }
                }
            }
        }
    }
}
