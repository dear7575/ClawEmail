package app.clawemail.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.clawemail.AppModel
import app.clawemail.Module
import app.clawemail.SettingsPage

/** 模块的图标和颜色。 */
val Module.look: Pair<ImageVector, Hue>
    get() = when {
        kind == Module.HOME -> Glyph.Home to Hue.GRAY
        kind == Module.MAIL -> Glyph.Mail to Hue.BLUE
        menu != null -> noticeIcon(menu.kind, menu.name)
        else -> SERVICES[kind]?.run { icon to hue } ?: (Glyph.Apps to Hue.GRAY)
    }

/** 正在看的模块；服务列表还没读到时先用已知的名称。 */
val AppModel.module: Module
    get() = modules.firstOrNull { it.key == moduleKey } ?: Module(moduleKey, tab.kind, panel.service?.name?.takeIf { tab.outside } ?: SERVICES[tab.kind]?.short ?: tab.label)

/** 一句话说明现在的情况；[level] 为 0 正常、1 要留意、2 有问题。 */
class ModuleState(val text: String, val level: Int = 0) {
    val color
        @Composable get() = when (level) {
            2 -> palette.danger
            1 -> palette.warning
            else -> palette.text3
        }
}

fun AppModel.stateOf(module: Module): ModuleState {
    val connections = server.connections.orEmpty()
    val service = module.service
    return when {
        module.kind == Module.HOME -> {
            val count = troubles(hub.services.orEmpty(), connections).size
            val parts = listOfNotNull(if (count > 0) "$count 项需要处理" else null, if (hub.unread > 0) "${hub.unread} 条新通知" else null)
            ModuleState(parts.joinToString(" · ").ifEmpty { "一切正常" })
        }
        module.kind == Module.MAIL -> {
            val lost = connections.count { !it.online && !it.disconnected }
            if (lost > 0) ModuleState("$lost 个 Claw 账号需要重新绑定", 2) else ModuleState(if (home.unreadTotal > 0) "${home.unreadTotal} 封未读" else "没有未读邮件")
        }
        module.kind == Module.KOMARI -> {
            val all = hub.komari.orEmpty()
            val down = all.firstOrNull { it.error != null }
            val offline = hub.nodes.count { !it.online }
            val online = "${hub.nodes.size - offline} / ${hub.nodes.size} 在线"
            when {
                down != null -> ModuleState(if (down.needsLogin) "需要重新登录" else if (all.size > 1) "${down.name} 连不上" else "连不上", 2)
                all.all { it.nodes == null } -> ModuleState("正在读取")
                offline > 0 -> ModuleState("$offline 台离线 · $online", 2)
                else -> ModuleState(online)
            }
        }
        module.menu != null -> if (module.menu.online) ModuleState("脚本菜单 · 已连接") else ModuleState("脚本没有连上", 2)
        service != null -> {
            val worst = service.issues.sortedByDescending { it.bad }
            when {
                service.needsLogin -> ModuleState("需要重新登录", 1)
                service.error != null -> ModuleState("连不上", 2)
                worst.isNotEmpty() -> ModuleState(
                    if (worst.size == 1) worst[0].title else listOf("${worst.size} 项需要留意", service.summary).filter { it.isNotEmpty() }.joinToString(" · "), if (worst[0].bad) 2 else 1,
                )
                else -> ModuleState(service.summary.ifEmpty { if (service.nodes == null) "正在读取" else service.host })
            }
        }
        else -> ModuleState("")
    }
}

/** 从左上角切换模块。 */
@Composable
fun ModuleSheet(model: AppModel, onDismiss: () -> Unit) = Sheet("切换模块", onDismiss) {
    val current = model.moduleKey
    Card(Modifier.weight(1f, fill = false), 16.dp) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            model.shownModules.forEachIndexed { index, module ->
                if (index > 0) Divider(64.dp)
                val on = module.key == current
                val state = model.stateOf(module)
                Row(
                    Modifier.fillMaxWidth().background(if (on) palette.field else Color.Transparent).tap(feel = Feel.TICK, role = Role.RadioButton) {
                        onDismiss()
                        if (!on) model.enter(module)
                    }.semantics { selected = on }.padding(horizontal = 14.dp, vertical = 9.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    val (icon, hue) = module.look
                    IconTile(icon, hue, 38.dp)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
                        Label(module.name, Type.row)
                        Label(state.text, Type.facts.digits, color = state.color)
                    }
                    if (on) Glyph(Glyph.Check, 18.dp, "正在看", palette.control)
                }
            }
        }
    }
    Card(radius = 16.dp) {
        SettingRow("调整顺序和隐藏", Glyph.Tune, go = Go.NEXT) {
            onDismiss()
            model.settings = SettingsPage.MODULES
        }
    }
}

private val MODULE_ROW = 58.dp

/** 设置里的“模块”：换顺序、隐藏不用的，选择打开 App 时先显示哪个。 */
@Composable
fun ModulesPage(model: AppModel, onBack: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    PageFrame("模块", onBack) {
        block(14.dp) {
            Group(note = "按住右边的横线拖动可以换位置。关掉的不在切换列表和总览里显示，通知照常接收。") {
                ModuleRow(model.modules.first(), null)
                Reorder({ model.modules.drop(1) }, { it.key }, { it.name }, MODULE_ROW, { list -> model.arrangeModules(list.map { it.key }) }, 64.dp) { module, handle ->
                    ModuleRow(module, module.key !in model.order.hidden, handle) { model.showModule(module.key, it) }
                }
            }
        }
        if (model.hub.services == null) block(8.dp) { Label(model.hub.servicesError ?: "正在读取接入的服务", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 3) }
        block {
            Group("打开 App 时") { SettingRow("先显示", Glyph.Home, value = model.startName, go = Go.NEXT) { picking = true } }
        }
    }
    if (picking) {
        val options = model.shownModules.filter { it.hasPages && it.key != Module.HOME }
        ChoiceSheet("先显示", "总览", Glyph.Layers, options.map { Choice(it.key, it.name, null) }, model.start?.key, { picking = false }) { picked ->
            model.startWith(options.firstOrNull { it.key == picked })
            picking = false
        }
    }
}

private val AppModel.startName get() = start?.let { first -> modules.firstOrNull { it.key == first.key }?.name ?: first.name } ?: "总览"

/** [shown] 为空时固定显示，不能隐藏和移动。 */
@Composable
private fun ModuleRow(module: Module, shown: Boolean?, handle: (@Composable () -> Unit)? = null, onChange: (Boolean) -> Unit = {}) = Row(
    Modifier.fillMaxWidth().height(MODULE_ROW), verticalAlignment = Alignment.CenterVertically,
) {
    val vibrate = rememberFeel()
    val source = remember { MutableInteractionSource() }
    val toggle = if (shown == null) Modifier else Modifier.toggleable(shown, source, LocalIndication.current, role = Role.Switch) {
        vibrate(if (it) Feel.ON else Feel.OFF)
        onChange(it)
    }
    Row(Modifier.weight(1f).fillMaxHeight().then(toggle).padding(start = 14.dp, end = if (handle == null) 14.dp else 4.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        val (icon, hue) = module.look
        IconTile(icon, hue, 36.dp)
        Label(module.name, Type.row, Modifier.weight(1f), if (shown == false) palette.text3 else palette.text)
        if (shown == null) Label("固定在最前", Type.value, color = palette.text3) else SquareSwitch(shown, source)
    }
    handle?.invoke()
}
