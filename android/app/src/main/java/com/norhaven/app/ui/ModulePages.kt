package com.norhaven.app.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.norhaven.app.AppModel
import com.norhaven.app.BoardCard
import com.norhaven.app.HubModel
import com.norhaven.app.MailUse
import com.norhaven.app.Module
import com.norhaven.app.SettingsPage
import com.norhaven.app.data.Mail
import com.norhaven.app.data.shortTime

/** 模块的图标和颜色。 */
val Module.look: Pair<ImageVector, Hue>
    get() = when {
        kind == Module.HOME -> Glyph.Home to Hue.GRAY
        kind == Module.NOTICES -> Glyph.Bell to Hue.GRAY
        kind == Module.MAIL -> Glyph.Mail to Hue.BLUE
        source != null -> noticeIcon(source.kind, source.name)
        else -> SERVICES[kind]?.run { icon to hue } ?: (Glyph.Apps to Hue.GRAY)
    }

@Composable
fun ModuleTile(module: Module, size: Dp = 38.dp) = module.look.let { (icon, hue) -> IconTile(icon, hue, size) }

/** 正在看的模块；服务列表还没读到时先用已知的名称。 */
val AppModel.module: Module
    get() = when (tab.kind) {
        Module.HOME -> Module.home
        Module.NOTICES -> Module.notices
        else -> modules.firstOrNull { it.key == moduleKey } ?: Module(moduleKey, tab.kind, panel.service?.name?.takeIf { tab.outside } ?: SERVICES[tab.kind]?.short ?: tab.label, panel.service?.takeIf { tab.outside })
    }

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
    val service = module.service
    val source = module.source
    return when {
        !module.enabled -> ModuleState("已停用")
        module.kind == Module.HOME -> ModuleState(troubles(this).size.let { if (it > 0) "$it 项需要处理" else "一切正常" })
        module.kind == Module.NOTICES -> ModuleState(if (hub.unread > 0) "${hub.unread} 条新的" else "没有新的")
        module.kind == Module.MAIL -> {
            val lost = mail.server.connections.orEmpty().count { !it.online && !it.disconnected }
            if (lost > 0) ModuleState("$lost 个 Claw 账号需要重新绑定", 2) else ModuleState(if (mail.home.unreadTotal > 0) "${mail.home.unreadTotal} 封未读" else "没有未读邮件")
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
        source != null -> when {
            !source.menu -> ModuleState(source.lastAt?.let { "上次通知 ${shortTime(it)}" } ?: "还没有收到通知")
            source.online -> ModuleState("脚本菜单 · 已连接")
            else -> ModuleState("脚本没有连上", 2)
        }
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
                    ModuleTile(module)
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
        SettingRow("管理模块", Glyph.Layers, go = Go.NEXT) {
            onDismiss()
            model.settings = SettingsPage.MODULES
        }
    }
}

private val ARRANGE_ROW = 62.dp

/** 能排序、能开关的一行：点左边的名称执行 [onClick]，右边是开关和拖动的横线。 */
@Composable
private fun ArrangeRow(title: String, note: String, on: Boolean, tile: @Composable () -> Unit, onClick: (() -> Unit)?, switch: String, onSwitch: (Boolean) -> Unit, handle: @Composable () -> Unit) =
    Row(Modifier.fillMaxWidth().height(ARRANGE_ROW), verticalAlignment = Alignment.CenterVertically) {
        val vibrate = rememberFeel()
        val source = remember { MutableInteractionSource() }
        Row(Modifier.weight(1f).fillMaxHeight().then(if (onClick != null) Modifier.tap(role = null, onClick = onClick) else Modifier).padding(start = 14.dp, end = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.alpha(if (on) 1f else 0.45f)) { tile() }
            Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
                Label(title, Type.row, color = if (on) palette.text else palette.text3)
                Label(note, Type.facts.digits, color = palette.text3)
            }
        }
        Box(
            Modifier.fillMaxHeight().toggleable(on, source, LocalIndication.current, role = Role.Switch) {
                vibrate(if (it) Feel.ON else Feel.OFF)
                onSwitch(it)
            }.semantics { contentDescription = switch }.padding(horizontal = 6.dp),
            Alignment.Center,
        ) { SquareSwitch(on, source) }
        handle()
    }

/** 模块是哪种、连接到哪里。 */
private fun AppModel.about(module: Module): String = when {
    !module.enabled -> "已停用"
    module.kind == Module.MAIL -> "邮件 · ${session?.host.orEmpty()}"
    module.source != null -> if (module.source.menu) "脚本 · 通知和菜单" else "脚本 · 通知"
    module.service != null -> "${module.service.look.short} · ${module.service.host}"
    else -> "${hub.allKomari.size} 个 Komari"
}

/** 设置里的“模块”：换顺序、停用不用的，选择打开 App 时先显示哪个。 */
@Composable
fun ModulesPage(model: AppModel, onBack: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val add = { model.openSettings(SettingsPage.ADD) }
    PageFrame("模块", onBack, action = { RoundButton(Glyph.Plus, "添加模块", onClick = add) }) {
        block(14.dp) {
            Group(note = "点名称可以设置这个模块，按住右侧横线拖动换位置。停用后不显示、不读取，也不提醒；登录信息保留，随时可以再打开。") {
                Row(Modifier.fillMaxWidth().height(ARRANGE_ROW).padding(horizontal = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    ModuleTile(Module.home, 36.dp)
                    Label(Module.home.name, Type.row, Modifier.weight(1f))
                    Label("固定在最前", Type.value, color = palette.text3)
                }
                Reorder({ model.modules }, { it.key }, { it.name }, ARRANGE_ROW, { list -> model.arrangeModules(list.map { it.key }) }, 62.dp) { module, handle ->
                    ArrangeRow(module.name, model.about(module), module.enabled, { ModuleTile(module, 36.dp) }, { model.configure(module) }, "启用${module.name}", { model.enable(module, it) }, handle)
                }
            }
        }
        val hub = model.hub
        if (hub.services == null) block(8.dp) { Label(hub.servicesError ?: "正在读取接入的服务", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 3) }
        else if (model.modules.isEmpty()) block { AppButton("添加模块", Modifier.fillMaxWidth(), ButtonKind.SOLID, Glyph.Plus, onClick = add) }
        block { Group { SettingRow("打开 App 时先显示", Glyph.Home, value = model.startName, go = Go.NEXT) { picking = true } } }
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

/** 可以添加的一种模块。 */
private class Addable(val kind: String, val name: String, val note: String, val icon: ImageVector, val hue: Hue)

private val ADDABLE = listOf(Addable(Module.MAIL, "邮件", "收发邮件，管理邮箱和 Duck 地址", Glyph.Mail, Hue.BLUE)) +
    SERVICES.map { (kind, look) -> Addable(kind, look.label, look.note, look.icon, look.hue) } +
    Addable(Module.SCRIPT, "脚本", "接收通知，点菜单让脚本干活", Glyph.Code, Hue.GRAY)

@Composable
fun AddModulePage(model: AppModel, onBack: () -> Unit) {
    var naming by rememberSaveable { mutableStateOf(false) }
    val modules = model.modules
    val (added, fresh) = ADDABLE.partition { one -> modules.any { it.kind == one.kind } }
    fun add(kind: String) = when (kind) {
        Module.MAIL -> {
            model.useMail(MailUse.ON)
            model.show("已添加邮件")
        }
        Module.SCRIPT -> naming = true
        else -> model.editService(HubModel.NEW, kind)
    }
    PageFrame("添加模块", onBack) {
        // 还不知道加过哪些时先不列，免得重复添加。
        if (model.hub.services == null) {
            item { model.hub.servicesError?.let { EmptyState("读取失败", it, "重试", model.hub::loadServices) } ?: Loading() }
            return@PageFrame
        }
        @Composable
        fun row(one: Addable, action: String) = CardRow(one.name, one.note, { IconTile(one.icon, one.hue, 36.dp) }) {
            // 邮件只有一份，加过就不能再加。
            if (action.isEmpty() || one.kind == Module.MAIL && one in added) Glyph(Glyph.Check, 17.dp, "已添加", palette.good)
            else AppButton(action, kind = if (one in added) ButtonKind.SUBTLE else ButtonKind.PRIMARY, compact = true, description = "$action${one.name}") { add(one.kind) }
        }
        if (fresh.isNotEmpty()) block(14.dp) {
            Group("可以添加") {
                fresh.forEachIndexed { index, one ->
                    if (index > 0) Divider(62.dp)
                    row(one, "添加")
                }
            }
        }
        if (added.isNotEmpty()) block(if (fresh.isEmpty()) 14.dp else 20.dp) {
            Group("已添加", "同一种可以加多个，例如两台服务器各有一个 Nginx Proxy Manager。") {
                added.forEachIndexed { index, one ->
                    if (index > 0) Divider(62.dp)
                    row(one, "再加一个")
                }
            }
        }
    }
    if (naming) NameSheet("添加脚本", "", "添加", { naming = false }) { model.hub.addSource(it) }
}

/** 编辑总览：显示哪些卡片、什么顺序、各显示几条。 */
@Composable
fun BoardPage(model: AppModel, onBack: () -> Unit) {
    var counting by rememberSaveable { mutableStateOf<String?>(null) }
    PageFrame("编辑看板", onBack) {
        block(14.dp) {
            Group(note = "按住右侧横线拖动换位置，点名称选择显示几条。新添加的模块会自动出现在最后。") {
                Reorder({ model.cards }, { it.key }, { it.name }, ARRANGE_ROW, { list -> model.arrangeCards(list.map { it.key }) }, 62.dp, firstLine = false) { card, handle ->
                    ArrangeRow(card.name, card.note, card.shown, { CardTile(card, 36.dp) }, if (card.counts.isEmpty()) null else ({ counting = card.key }), "显示${card.name}", { model.showCard(card.key, it) }, handle)
                }
            }
        }
    }
    model.cards.firstOrNull { it.key == counting }?.let { card ->
        ChoiceSheet(card.name, null, Glyph.Layers, card.counts.map { Choice("$it", if (it == 0) "不显示" else "$it 条", null) }, "${card.count}", { counting = null }) { picked ->
            picked?.toIntOrNull()?.let { model.countCard(card.key, it) }
            counting = null
        }
    }
}

@Composable
fun CardTile(card: BoardCard, size: Dp) = when {
    card.module != null -> ModuleTile(card.module, size)
    card.key == BoardCard.ALERTS -> IconTile(Glyph.Alert, Hue.RED, size)
    else -> ModuleTile(Module.notices, size)
}
