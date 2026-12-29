package app.clawemail.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clawemail.AppModel
import app.clawemail.Module
import app.clawemail.SettingsPage
import app.clawemail.Tab
import app.clawemail.data.Connection
import app.clawemail.data.HubService
import app.clawemail.data.Issue
import app.clawemail.data.Mail
import app.clawemail.data.Node
import app.clawemail.data.Notice
import app.clawemail.data.prettyCode
import app.clawemail.data.shortTime
import java.time.LocalTime

fun greeting(hour: Int): String = when (hour) {
    in 5..10 -> "早上好"
    in 11..12 -> "中午好"
    in 13..17 -> "下午好"
    in 18..23 -> "晚上好"
    else -> "夜深了"
}

/** 需要处理的事项。 */
sealed interface Trouble {
    data class Down(val service: HubService) : Trouble
    data class Attention(val issue: Issue, val service: HubService) : Trouble
    data class Offline(val node: Node, val service: String) : Trouble
    data class Unbound(val connection: Connection) : Trouble
}

/** 服务连不上、节点离线、站点出错或证书快到期、Claw 账号需要重新绑定；自己断开的账号不算。 */
fun troubles(services: List<HubService>, connections: List<Connection>): List<Trouble> =
    services.filter { it.error != null }.map { Trouble.Down(it) } +
        services.flatMap { service -> service.issues.map { Trouble.Attention(it, service) } } +
        services.flatMap { service -> service.nodes.orEmpty().filter { !it.online }.map { Trouble.Offline(it, service.name) } } +
        connections.filter { !it.online && !it.disconnected }.map { Trouble.Unbound(it) }

@Composable
fun HomeScreen(model: AppModel, list: LazyListState, top: Dp) {
    val home = model.home
    val hub = model.hub
    val issues = troubles(hub.services.orEmpty(), model.server.connections.orEmpty())
    PullList(model, list, top, if (home.codes.isEmpty()) 0.dp else 60.dp) {
        item(key = "hello") { Hello(model, issues.size) }
        // 服务器完全连不上时只提示一次。
        if (!home.loaded && home.error != null) {
            item { EmptyState("暂时读不到内容", home.error, "重试", model::reload) }
            return@PullList
        }
        if (home.error != null) item(key = "error") { Label(home.error, Type.facts, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), palette.danger, lines = 3) }
        if (issues.isNotEmpty()) {
            item(key = "issues") { SectionBar("需要处理", issues.size, 10.dp) }
            items(issues) { TroubleRow(model, it) }
        }
        if (home.codes.isNotEmpty()) {
            item(key = "codes") { SectionBar("验证码", home.codes.size, 10.dp) }
            itemsIndexed(home.codes, key = { index, mail -> if (index == 0) "hero" else "code-${mail.id}" }) { _, mail ->
                CodeRow(mail, onOpen = { model.open(mail.id) }) { model.copy(mail.code.orEmpty(), "已复制 ${mail.code}", secret = true) }
            }
        }
        item(key = "modules") { ModuleStrip(model) }
        if (hub.recent.isNotEmpty()) {
            item(key = "recent") { SectionBar("最近通知", action = "查看全部") { model.tab = Tab.NOTICES } }
            items(hub.recent, key = { "notice-${it.id}" }) { NoticeRow(model, it, Modifier.animateItem()) }
        } else if (hub.recentLoaded) {
            item(key = "quiet") { EmptyState("还没有通知", "接入服务或脚本后，它们的通知会显示在这里。", "添加通知来源") { model.settings = SettingsPage.SOURCES } }
        } else {
            item(key = "waiting") { hub.servicesError?.let { Label(it, Type.facts, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 20.dp), palette.text3, lines = 3, align = TextAlign.Center) } ?: Loading() }
        }
    }
}

@Composable
private fun Hello(model: AppModel, issues: Int) = Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
    val home = model.home
    Label(greeting(LocalTime.now().hour), Type.hello, Modifier.semantics { heading() })
    val strong = Type.facts.copy(fontWeight = FontWeight.Medium).digits
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        if (!home.loaded) {
            Label("正在读取", Type.facts, color = palette.text3)
            return@Row
        }
        val parts = listOfNotNull(if (issues > 0) "$issues 项需要处理" else null, if (home.codes.isNotEmpty()) "${home.codes.size} 个新验证码" else null)
        parts.forEachIndexed { index, text ->
            if (index > 0) Label("·", Type.facts, color = palette.text3)
            Label(text, if (index == 0) strong else Type.facts.digits, color = if (index == 0) palette.text else palette.text2)
        }
        if (home.unreadTotal > 0) {
            if (parts.isNotEmpty()) Label("·", Type.facts, color = palette.text3)
            Row(
                Modifier.clip(CircleShape).clickable(onClickLabel = "查看未读邮件") { model.openInbox(AppModel.UNREAD) }.padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(1.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Label("${home.unreadTotal} 封未读", strong, color = palette.control)
                Glyph(Glyph.Forward, 13.dp, tint = palette.control)
            }
        }
        if (parts.isEmpty() && home.unreadTotal == 0) Label("一切正常，没有未读邮件", Type.facts, color = palette.text3)
    }
}

@Composable
private fun TroubleRow(model: AppModel, trouble: Trouble) {
    val colors = palette
    @Composable
    fun row(title: String, note: String, time: String, open: () -> Unit, lead: @Composable () -> Unit) =
        FactRow(title, note, time, colors.danger, lead = lead, modifier = Modifier.clickable(onClick = open).padding(horizontal = 16.dp, vertical = 10.dp))
    when (trouble) {
        is Trouble.Offline -> row("${trouble.node.name} 离线", lastSeen(trouble.node, trouble.service), shortTime(trouble.node.lastSeen), { model.hub.openNode = trouble.node }) { NodeTile(trouble.node) }
        is Trouble.Down -> row(if (trouble.service.needsLogin) "${trouble.service.name} 需要重新登录" else "${trouble.service.name} 连不上", trouble.service.error.orEmpty(), "", {
            model.hub.editingService = trouble.service.id
            model.settings = SettingsPage.SERVICES
        }) { IconTile(trouble.service.look.icon, Hue.RED, dot = colors.danger) }
        is Trouble.Attention -> trouble.service.let { service ->
            FactRow(
                trouble.issue.title, listOf(service.name, trouble.issue.note.lines().first()).filter { it.isNotEmpty() }.joinToString(" · "), "",
                if (trouble.issue.bad) colors.danger else colors.text, lead = { IconTile(service.look.icon, service.look.hue, dot = if (trouble.issue.bad) colors.danger else colors.warning) },
                modifier = Modifier.clickable { model.enter(service, trouble.issue.target) }.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
        is Trouble.Unbound -> row("Claw 账号需要重新绑定", trouble.connection.name, "", { model.settings = SettingsPage.CLAW_LINK }) { IconTile(Glyph.Mail, Hue.BLUE, dot = colors.danger) }
    }
}

/** 新验证码：点整行打开邮件，右侧按钮直接复制。 */
@Composable
private fun CodeRow(mail: Mail, onOpen: () -> Unit, onCopy: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClickLabel = "打开邮件", onClick = onOpen).padding(horizontal = 16.dp, vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box {
        Avatar(mail.sender)
        StatusDot(palette.accentDot)
    }
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(prettyCode(mail.code.orEmpty()), Type.title.copy(fontSize = 19.sp, lineHeight = 24.sp).digits, Modifier.weight(1f, fill = false))
            Label(shortTime(mail.at), Type.facts.digits, color = palette.text3)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Label(mail.sender, Type.facts, color = palette.text2)
            Label("· 发给 ${mail.recipient}", Type.facts, color = palette.text3)
        }
    }
    AppButton("复制", compact = true, feel = Feel.DONE, description = "复制验证码 ${mail.code}", onClick = onCopy)
}

/** 横排的模块，点一下进入。 */
@Composable
private fun ModuleStrip(model: AppModel) = Column {
    SectionBar("模块", top = 14.dp)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), Arrangement.spacedBy(4.dp)) {
        val lost = model.server.connections.orEmpty().any { !it.online && !it.disconnected }
        model.shownModules.filter { it.key != Module.HOME }.forEach { module ->
            val (icon, hue) = module.look
            val dot = when {
                module.menu != null -> module.menu.menuDot()
                module.service != null -> module.service.dot()
                module.key == Module.MAIL -> if (lost) palette.danger else palette.good
                else -> model.hub.komari.orEmpty().map { it.dot() }.let { dots -> dots.firstOrNull { it == palette.danger } ?: dots.firstOrNull { it == palette.warning } ?: dots.firstOrNull() }
            }
            ModuleIcon(module.name, icon, hue, dot) { model.enter(module) }
        }
    }
}

@Composable
private fun ModuleIcon(name: String, icon: ImageVector, hue: Hue, dot: Color?, onClick: () -> Unit) {
    val press = rememberPress(0.94f)
    Column(
        press.shrink.width(70.dp).tap(press, shade = false, onClick = onClick).semantics(mergeDescendants = true) {}.padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IconTile(icon, hue, 50.dp, dot)
        Label(name, Type.pill, Modifier.widthIn(max = 66.dp), palette.text2, align = TextAlign.Center)
    }
}

/** 通知的一行：点开看全文，长按修改提醒方式。 */
@Composable
fun NoticeRow(model: AppModel, notice: Notice, modifier: Modifier = Modifier) {
    val colors = palette
    val read = if (notice.unread) SwipeAction(Glyph.Check, "已读", colors.control, Color.White, Feel.DONE) { model.hub.markRead(notice) } else null
    val delete = SwipeAction(Glyph.Trash, "删除", colors.danger, Color.White, Feel.HEAVY) { model.deleteNotice(notice) }
    val source = model.hub.source(notice.sourceId)
    val menu = listOfNotNull(
        read?.let { SwipeAction(Glyph.Check, "标为已读", colors.control, Color.White, Feel.DONE, it.run) },
        source?.let { SwipeAction(Glyph.Bell, "修改提醒方式", colors.control, Color.White, Feel.TAP) { model.levelOf = it.id } },
        delete,
    )
    ActionRow("notice-${notice.id}", read, delete, menu, modifier, if (notice.unread) "未读" else null, onClick = { model.hub.open(notice) }) {
        FactRow(
            notice.title, listOf(notice.source.takeIf { it != notice.title }.orEmpty(), notice.body.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("，")).filter { it.isNotEmpty() }.joinToString(" · "),
            shortTime(notice.at), if (notice.alert && notice.unread) colors.danger else colors.text, notice.unread, lead = { NoticeTile(notice) },
        )
    }
}
