package app.clawemail.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.clawemail.AppModel
import app.clawemail.HubModel
import app.clawemail.SettingsPage
import app.clawemail.Tab
import app.clawemail.data.HubService
import app.clawemail.data.Notice
import app.clawemail.data.NoticeLevel
import app.clawemail.data.NoticeSource
import app.clawemail.data.dayLabel
import app.clawemail.data.fullTime
import app.clawemail.data.layout
import app.clawemail.data.speedText

@Composable
fun NoticeScreen(model: AppModel, list: LazyListState, top: Dp) {
    val hub = model.hub
    val state = hub.notices
    val days = remember(state.items) { state.items.groupBy { dayLabel(it.at) } }
    OnListEnd(list) { hub.moreNotices() }
    PullList(model, list, top) {
        if (state.error != null) item { EmptyState("没能读取通知", state.error, "重试") { hub.loadNotices(reset = state.items.isEmpty()) } }
        days.entries.forEachIndexed { index, (day, notices) ->
            item(key = day) { SectionBar(day, top = if (index == 0) 10.dp else 18.dp) }
            items(notices, key = { it.id }) { NoticeRow(model, it, Modifier.animateItem()) }
        }
        when {
            state.items.isEmpty() && state.loading -> item(key = "first") { Loading() }
            state.loading || state.hasMore -> item(key = "more") { Loading() }
            state.items.isEmpty() && state.error == null -> item {
                when {
                    hub.keyword.isNotBlank() -> EmptyState("没有找到相关通知", "换个关键词试试。")
                    hub.filter.unread -> EmptyState("没有未读通知")
                    hub.filter.alert -> EmptyState("没有告警")
                    else -> EmptyState("还没有通知", "脚本和其他软件可以像发给 TG 机器人一样，把通知发到这里。", "添加通知来源") { model.settings = SettingsPage.SOURCES }
                }
            }
        }
    }
}

/** 固定在顶栏下方的筛选。 */
@Composable
fun NoticeChips(hub: HubModel) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    hub.filters.forEach { filter ->
        val on = filter == hub.filter || (filter.sourceId != null && filter.sourceId == hub.filter.sourceId)
        Chip(filter.label, on, if (filter.unread) hub.unread.takeIf { it > 0 } else null) { hub.choose(filter) }
    }
}

/** 一条通知的全文；脚本带了按钮时可以直接处理。 */
@Composable
fun NoticeSheet(model: AppModel, notice: Notice, onDismiss: () -> Unit) = Sheet("通知", onDismiss) {
    val layout = remember(notice) { notice.page?.layout(root = false, inside = true) }
    Card(radius = 16.dp, padding = PaddingValues(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            NoticeTile(notice)
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                Label(notice.title, Type.row, color = if (notice.alert) palette.danger else palette.text, lines = 4)
                Label("${notice.source} · ${fullTime(notice.at)}", Type.facts.digits, color = palette.text3)
            }
        }
        if (layout == null && notice.body.isNotBlank()) SelectionContainer(Modifier.padding(top = 14.dp)) {
            Text(notice.body, Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()), palette.text, style = Type.body)
        }
    }
    if (layout != null) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { NoticeContent(model, layout) }
        NoticeActions(model, layout) { button ->
            onDismiss()
            model.menu.open(notice, button)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        AppButton("复制内容", Modifier.weight(1f), ButtonKind.SUBTLE, Glyph.Copy, feel = Feel.DONE) {
            model.copy(listOf(notice.title, notice.body).filter { it.isNotBlank() }.joinToString("\n"), "已复制")
        }
        AppButton("删除", Modifier.weight(1f), ButtonKind.DANGER, Glyph.Trash, feel = Feel.HEAVY) {
            onDismiss()
            model.deleteNotice(notice)
        }
    }
}

/** 选择某个来源的提醒方式。 */
@Composable
fun LevelSheet(model: AppModel, source: NoticeSource, onDismiss: () -> Unit) = Sheet("提醒方式", onDismiss) {
    Label(source.name, Type.facts, Modifier.fillMaxWidth(), palette.text3, align = TextAlign.Center)
    Card(radius = 16.dp) {
        NoticeLevel.entries.forEachIndexed { index, level ->
            if (index > 0) Divider(47.dp)
            ChoiceRow(level.label, level.note, levelIcon(level), level == source.level) {
                if (level != source.level) model.hub.setLevel(source, level)
                onDismiss()
            }
        }
    }
}

fun levelIcon(level: NoticeLevel) = when (level) {
    NoticeLevel.RING -> Glyph.Bell
    NoticeLevel.SILENT -> Glyph.Moon
    NoticeLevel.LIST -> Glyph.Layers
}

// ---------- 服务 ----------

@Composable
fun ServicesScreen(model: AppModel, list: LazyListState, top: Dp) {
    val hub = model.hub
    val services = hub.services
    val lost = model.server.connections.orEmpty().count { !it.online && !it.disconnected }
    PullList(model, list, top) {
        item(key = "title") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
                Label("服务", Type.hello, Modifier.semantics { heading() })
                val bad = services.orEmpty().count { it.error != null || it.issues.isNotEmpty() || it.nodes.orEmpty().any { node -> !node.online } } + hub.menus.count { !it.online } + if (lost > 0) 1 else 0
                val total = "共 ${services.orEmpty().size + hub.menus.size + 1} 个"
                Label(if (bad > 0) "$bad 个需要留意 · $total" else "$total，全部正常", Type.facts.digits, color = if (bad > 0) palette.text2 else palette.text3)
            }
        }
        items(services.orEmpty(), key = { it.id }) { service -> HubRow(service) { model.enter(service) } }
        items(hub.menus, key = { "menu-${it.id}" }) { source ->
            ServiceRow(source.name, "脚本菜单", if (source.online) null else "脚本没有连上", { SourceTile(source, 50.dp, source.menuDot()) }) { model.menu.open(source) }
        }
        item(key = "mail") {
            ServiceRow(
                "Cmail", "${if (model.home.unreadTotal > 0) "${model.home.unreadTotal} 封未读" else "没有未读"} · ${model.mailboxes.size} 个邮箱",
                if (lost > 0) "$lost 个 Claw 账号需要重新绑定" else null, { IconTile(Glyph.Mail, Hue.BLUE, 50.dp, if (lost > 0) palette.danger else palette.good) },
            ) { model.openInbox() }
        }
        if (services == null) item(key = "state") { hub.servicesError?.let { EmptyState("没能读取其他服务", it, "重试", hub::loadServices) } ?: Loading() }
        else if (services.isEmpty() && hub.menus.isEmpty()) item(key = "add") { EmptyState("还没有接入其他服务", "可以接入 Komari、Nginx Proxy Manager 等，在这里统一查看和管理。", "去添加") { addService(model) } }
    }
}

@Composable
private fun HubRow(service: HubService, onClick: () -> Unit) {
    if (!service.isKomari) {
        val worst = service.issues.sortedByDescending { it.bad }
        ServiceRow(
            service.name, service.summary.ifEmpty { if (service.error == null && service.nodes == null) "正在读取" else service.host },
            service.error ?: worst.firstOrNull()?.let { if (worst.size > 1) "${it.title}等 ${worst.size} 项" else it.title },
            { IconTile(service.look.icon, service.look.hue, 50.dp, service.dot()) }, if (service.needsLogin || (service.error == null && worst.none { it.bad })) palette.warning else palette.danger, onClick,
        )
        return
    }
    val nodes = service.nodes.orEmpty()
    val offline = nodes.count { !it.online }
    ServiceRow(
        service.name,
        if (service.error != null || service.nodes == null) service.host else "${nodes.size - offline} / ${nodes.size} 在线 · ↓ ${speedText(nodes.sumOf { it.netIn ?: 0 }.toDouble())}",
        service.error ?: if (offline > 0) "$offline 台离线" else null, { IconTile(Glyph.Server, Hue.GREEN, 50.dp, service.dot()) }, onClick = onClick,
    )
}

@Composable
private fun ServiceRow(name: String, note: String, warning: String?, tile: @Composable () -> Unit, warningColor: Color = palette.danger, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(13.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    tile()
    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
        Label(name, Type.row)
        Label(note, Type.facts.digits, color = palette.text3)
        if (warning != null) Label(warning, Type.facts.digits, color = warningColor, lines = 2)
    }
    Glyph(Glyph.Forward, 16.dp, tint = palette.faint)
}
