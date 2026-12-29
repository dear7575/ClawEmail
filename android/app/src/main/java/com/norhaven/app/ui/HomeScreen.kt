package com.norhaven.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.norhaven.app.AppModel
import com.norhaven.app.BoardCard
import com.norhaven.app.CardFacts
import com.norhaven.app.HubModel
import com.norhaven.app.MailModel
import com.norhaven.app.Module
import com.norhaven.app.SettingsPage
import com.norhaven.app.Tab
import com.norhaven.app.data.Connection
import com.norhaven.app.data.HubService
import com.norhaven.app.data.Issue
import com.norhaven.app.data.Mail
import com.norhaven.app.data.Node
import com.norhaven.app.data.Notice
import com.norhaven.app.data.byteText
import com.norhaven.app.data.prettyCode
import com.norhaven.app.data.shortTime
import com.norhaven.app.data.usageText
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

/** 在用的模块里需要处理的；停用的不算。 */
fun troubles(model: AppModel): List<Trouble> = troubles(model.hub.active.orEmpty(), if (model.mail.on) model.mail.server.connections.orEmpty() else emptyList())

/** 总览：每个在用的模块一张卡片，一屏往下看完，没有底栏。 */
@Composable
fun HomeScreen(model: AppModel, list: LazyListState, top: Dp) {
    val hub = model.hub
    val home = model.mail.home
    val issues = troubles(model)
    var listing by rememberSaveable { mutableStateOf(false) }
    val empty = hub.services != null && hub.sources != null && model.modules.none { it.enabled }
    // 服务器完全连不上时只提示一次。
    val lost = hub.services == null && hub.servicesError != null && (!model.mail.on || (!home.loaded && home.error != null))
    PullList(model, list, top, if (home.codes.isEmpty()) 0.dp else 60.dp) {
        item(key = "hello") { Hello(model, issues.size, empty) }
        when {
            lost -> item(key = "lost") { EmptyState("暂时读不到内容", home.error ?: hub.servicesError, "重试", model::reload) }
            empty -> item(key = "empty") { InCard { EmptyBoard(model) } }
            else -> model.cards.filter { it.shown }.forEach { card ->
                item(key = "card-${card.key}") { Box(Modifier.animateItem()) { BoardCardView(model, card, issues) { listing = true } } }
            }
        }
        item(key = "links") { BoardLinks(model, !empty && !lost) }
    }
    if (listing) Sheet("需要处理", { listing = false }) {
        Card(Modifier.weight(1f, fill = false), 16.dp) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                issues.forEachIndexed { index, issue ->
                    if (index > 0) Divider(60.dp)
                    TroubleRow(model, issue) { listing = false }
                }
            }
        }
    }
}

@Composable
private fun Hello(model: AppModel, issues: Int, empty: Boolean) = Headline(greeting(LocalTime.now().hour)) {
    val home = model.mail.home
    val strong = Type.facts.copy(fontWeight = FontWeight.Medium).digits
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        val waiting = if (model.mail.on) !home.loaded && home.error == null else model.hub.services == null && model.hub.servicesError == null
        if (empty || waiting) {
            Label(if (empty) "还没有添加模块" else "正在读取", Type.facts, color = palette.text3)
            return@Row
        }
        val pits = model.modules.filter { it.enabled && it.kind == "mailpit" }.mapNotNull { module -> (model.board.facts[module.service?.id] as? CardFacts.Pit)?.home?.let { module to it } }
        val codes = home.codes.size + pits.sumOf { it.second.codes.size }
        val unread = home.unreadTotal + pits.sumOf { it.second.unread }
        val parts = listOfNotNull(if (issues > 0) "$issues 项需要处理" else null, if (codes > 0) "$codes 个新验证码" else null)
        parts.forEachIndexed { index, text ->
            if (index > 0) Label("·", Type.facts, color = palette.text3)
            Label(text, if (index == 0) strong else Type.facts.digits, color = if (index == 0) palette.text else palette.text2)
        }
        if (unread > 0) {
            if (parts.isNotEmpty()) Label("·", Type.facts, color = palette.text3)
            Label("$unread 封未读", strong, Modifier.clip(CircleShape).clickable(onClickLabel = "查看未读邮件") { if (home.unreadTotal > 0) model.mail.openInbox(MailModel.UNREAD) else model.enter(pits.first { it.second.unread > 0 }.first) }, palette.control)
        }
        if (parts.isEmpty() && unread == 0) Label("没有需要处理的事", Type.facts, color = palette.text3)
    }
}

/** 看板最下面的一行小字。 */
@Composable
private fun BoardLinks(model: AppModel, editable: Boolean) = Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), Arrangement.Center, Alignment.CenterVertically) {
    @Composable
    fun link(text: String, icon: ImageVector, page: SettingsPage) = Row(
        Modifier.heightIn(min = 44.dp).clip(CircleShape).tap { model.settings = page }.padding(horizontal = 13.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically,
    ) {
        Glyph(icon, 15.dp, tint = palette.text3)
        Label(text, Type.value, color = palette.text2)
    }
    if (editable) {
        link("添加模块", Glyph.Plus, SettingsPage.ADD)
        link("编辑看板", Glyph.Tune, SettingsPage.BOARD)
    }
    link("设置", Glyph.Gear, SettingsPage.MAIN)
}

/** 一个模块都没有时。 */
@Composable
private fun EmptyBoard(model: AppModel) = Column(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 24.dp, bottom = 18.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconTile(Glyph.Mail, Hue.BLUE, 40.dp)
        SERVICES.values.forEach { IconTile(it.icon, it.hue, 40.dp) }
    }
    Label("用哪个，加哪个", Type.title, Modifier.padding(top = 12.dp))
    Label("添加后就能在这里查看和管理，没添加的不会出现，也不会在后台运行。", Type.facts, color = palette.text3, lines = 3, align = TextAlign.Center)
    AppButton("添加模块", Modifier.fillMaxWidth().padding(top = 12.dp), ButtonKind.SOLID, Glyph.Plus) { model.settings = SettingsPage.ADD }
}

// ---------- 卡片 ----------

@Composable
private fun BoardCardView(model: AppModel, card: BoardCard, issues: List<Trouble>, onIssues: () -> Unit) {
    when (card.key) {
        BoardCard.ALERTS -> AlertCard(model, card, issues, onIssues)
        Module.NOTICES -> NoticeCard(model, card)
        else -> {
            val module = card.module ?: return
            when (module.kind) {
                Module.MAIL -> MailCard(model, card)
                Module.KOMARI -> KomariCard(model, card, module)
                Module.SCRIPT -> ScriptCard(model, card, module)
                else -> ServiceCard(model, card, module)
            }
        }
    }
}

@Composable
private fun BoardCard.Head(value: String, color: Color = palette.text3, onClick: () -> Unit) = CardHead(name, value, color, { CardTile(this, 28.dp) }, onClick)

/** 还没读到或读取失败时，卡片里只有一行字。 */
@Composable
private fun CardNote(text: String?) = Label(text ?: "正在读取", Type.facts, Modifier.padding(horizontal = 14.dp, vertical = 12.dp), if (text == null) palette.text3 else palette.danger, lines = 3)

@Composable
private fun AlertCard(model: AppModel, card: BoardCard, issues: List<Trouble>, onIssues: () -> Unit) {
    val hub = model.hub
    if (hub.services == null && issues.isEmpty()) {
        // 正在读取时先不占位置，读不到再说明原因。
        hub.servicesError?.let { InCard { CardNote(it) } }
        return
    }
    InCard {
        if (issues.isEmpty()) CardHead("一切正常", "刚刚检查过", tile = { Glyph(Glyph.Check, 19.dp, tint = palette.good) })
        else {
            card.Head("共 ${issues.size} 项", onClick = onIssues)
            issues.take(card.count).forEach { issue ->
                Divider(14.dp)
                TroubleRow(model, issue)
            }
        }
    }
}

/** [onOpen] 在打开之前执行，例如先关掉列表。 */
@Composable
private fun TroubleRow(model: AppModel, trouble: Trouble, onOpen: () -> Unit = {}) {
    val colors = palette
    fun open(block: () -> Unit): () -> Unit = {
        onOpen()
        block()
    }
    when (trouble) {
        is Trouble.Offline -> CardRow("${trouble.node.name} 离线", lastSeen(trouble.node, trouble.service), { NodeTile(trouble.node, 34.dp) }, colors.danger, open { model.hub.openNode = trouble.node }) { Stamp(shortTime(trouble.node.lastSeen), false) }
        is Trouble.Down -> trouble.service.let { service ->
            val edit = open { model.editService(service.id) }
            CardRow(if (service.needsLogin) "${service.name} 需要重新登录" else "${service.name} 连不上", service.error.orEmpty(), { IconTile(service.look.icon, service.look.hue, 34.dp, colors.danger) }, colors.danger, edit) {
                if (service.needsLogin) AppButton("登录", compact = true, description = "登录 ${service.name}", onClick = edit)
            }
        }
        is Trouble.Attention -> trouble.service.let { service ->
            val go = open { model.enter(service, trouble.issue.target) }
            val page = trouble.issue.target.substringBefore('/')
            CardRow(
                trouble.issue.title, listOf(service.name, trouble.issue.note.lines().first()).filter { it.isNotEmpty() }.joinToString(" · "),
                { IconTile(if (page == "certificates") Glyph.Lock else service.look.icon, service.look.hue, 34.dp, if (trouble.issue.bad) colors.danger else colors.warning) }, onClick = go,
            ) {
                val action = if (service.kind != "npm" || page.isEmpty()) null else if (page == "certificates") "续期" else "修改"
                if (action != null) AppButton(action, compact = true, description = "$action：${trouble.issue.title}", onClick = go)
            }
        }
        is Trouble.Unbound -> CardRow("Claw 账号需要重新绑定", trouble.connection.name, { IconTile(Glyph.Mail, Hue.BLUE, 34.dp, colors.danger) }, colors.danger, open { model.openSettings(SettingsPage.CLAW_LINK) })
    }
}

@Composable
private fun MailCard(model: AppModel, card: BoardCard) = InCard {
    val home = model.mail.home
    card.Head(if (home.unreadTotal > 0) "${home.unreadTotal} 封未读" else if (home.loaded) "没有未读" else "") { model.mail.openInbox() }
    val fresh = home.codes.mapTo(HashSet()) { it.id }
    // 新验证码不会被后来的邮件挤掉。
    val shown = (home.codes + home.recent).distinctBy { it.id }.take(maxOf(card.count, home.codes.size)).sortedByDescending { it.at }
    if (home.error != null || !home.loaded) CardNote(home.error)
    if (home.loaded && shown.isEmpty()) Label("还没有邮件", Type.facts, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), palette.text3)
    shown.forEach { mail ->
        Divider(14.dp)
        CardRow(mail.sender, mail.subject, { Avatar(mail.sender, 34.dp) }, onClick = { model.mail.open(mail.id) }) {
            if (mail.id in fresh) AppButton("复制 ${prettyCode(mail.code.orEmpty())}", compact = true, feel = Feel.DONE, description = "复制验证码 ${mail.code}") { model.copy(mail.code.orEmpty(), "已复制 ${mail.code}", secret = true) }
            else Stamp(shortTime(mail.at), mail.unread)
        }
    }
}

@Composable
private fun NoticeCard(model: AppModel, card: BoardCard) = InCard {
    val hub = model.hub
    card.Head(if (!hub.recentLoaded) "" else if (hub.unread > 0) "${hub.unread} 条新的" else "没有新的") {
        if (hub.filter.sourceId != null) hub.choose(HubModel.ALL)
        model.tab = Tab.NOTICES
    }
    if (!hub.recentLoaded) CardNote(hub.servicesError)
    else if (hub.recent.isEmpty()) Label("还没有通知。接入服务或脚本后，它们的通知会显示在这里。", Type.facts, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), palette.text3, lines = 2)
    hub.recent.take(card.count).forEach { notice ->
        key(notice.id) {
            Divider(14.dp)
            NoticeRow(model, notice)
        }
    }
}

@Composable
private fun KomariCard(model: AppModel, card: BoardCard, module: Module) = InCard {
    val hub = model.hub
    val nodes = hub.nodes
    val offline = nodes.count { !it.online }
    val state = model.stateOf(module)
    val down = hub.komari.orEmpty().any { it.error != null }
    card.Head(if (down) state.text else if (nodes.isEmpty()) "" else if (offline > 0) "$offline 台离线" else "全部在线", if (down || offline > 0) palette.danger else palette.text3) { model.enter(module) }
    if (nodes.isEmpty()) {
        CardNote(hub.komari.orEmpty().firstNotNullOfOrNull { it.error })
        return@InCard
    }
    Figures(Figure("${nodes.size - offline}", "在线", "/ ${nodes.size}"), *netFigures(nodes), top = 2.dp)
    // 离线的已经写在“需要处理”里，不重复。
    val known = model.cards.any { it.key == BoardCard.ALERTS && it.shown }
    watchList(nodes).filter { !known || it.node.online }.take(card.count).forEach {
        Divider(14.dp)
        WatchRow(model, it)
    }
}

/** 脚本：最近一条通知和打开菜单的按钮。 */
@Composable
private fun ScriptCard(model: AppModel, card: BoardCard, module: Module) = InCard {
    val source = module.source ?: return@InCard
    card.Head(if (!source.menu) "" else if (source.online) "已连接" else "没有连上", if (source.menu && !source.online) palette.danger else palette.text3) { model.hub.showSource(source) }
    Divider(14.dp)
    val latest = model.hub.recent.firstOrNull { it.sourceId == source.id }
    val title = latest?.title ?: if (source.lastAt != null) "最近一次通知" else "还没有收到通知"
    val note = latest?.let { notice -> listOf(notice.body.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("，"), shortTime(notice.at)).filter { it.isNotEmpty() }.joinToString(" · ") } ?: shortTime(source.lastAt)
    CardRow(title, note, onClick = latest?.let { { model.hub.open(it) } }) {
        if (source.menu) AppButton("打开菜单", compact = true, description = "打开${source.name}的菜单") { model.menu.open(source) }
    }
}

/** 反向代理、Sub-Store、Renewlet 和 Mailpit：数字单独读取，读不到时只影响这一张。 */
@Composable
private fun ServiceCard(model: AppModel, card: BoardCard, module: Module) = InCard {
    val service = module.service ?: return@InCard
    val facts = model.board.facts[service.id]
    val open = { model.enter(module) }
    if (service.error != null || facts == null) {
        card.Head(if (service.needsLogin) "需要重新登录" else if (service.error != null) "连不上" else "", if (service.needsLogin) palette.warning else palette.danger, open)
        CardNote(service.error ?: model.board.errors[service.id])
        return@InCard
    }
    when (facts) {
        is CardFacts.Proxy -> {
            val broken = facts.sites.count { it.enabled && it.failure != null }
            card.Head(if (broken > 0) "$broken 个出错" else "运行正常", if (broken > 0) palette.danger else palette.text3, open)
            Figures(Figure("${facts.sites.count { it.running }}", "运行中"), Figure("${facts.sites.count { !it.enabled }}", "已停用"), Figure("${facts.certs.size}", "证书", "张"), top = 2.dp)
        }
        is CardFacts.Subs -> {
            val flows = facts.flows
            card.Head(if (flows.isEmpty()) "没有流量信息" else "剩余 ${byteText(flows.sumOf { it.second.left }.toDouble())}", onClick = open)
            // 快用完的一定显示，其余按原来的顺序。
            val picked = (flows.filter { it.second.low } + flows.filter { !it.second.low }).take(card.count)
            flows.filter { it in picked }.forEach { (name, flow) ->
                Divider(14.dp)
                Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(7.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Label(name, Type.row, Modifier.weight(1f))
                        if (flow.low) Label("只剩 ${byteText(flow.left.toDouble())}", Type.facts.digits, color = usageColor(flow.share ?: 0.0)) else Label("已用 ${usageText(flow.used, flow.total)}", Type.facts.digits, color = palette.text3)
                    }
                    UsageBar(flow.share, 4.dp)
                }
            }
        }
        is CardFacts.Pit -> {
            val home = facts.home
            card.Head(if (home.unread > 0) "${home.unread} 封未读" else "没有未读", onClick = open)
            val fresh = home.codes.mapTo(HashSet()) { it.id }
            // 新验证码不会被后来的邮件挤掉。
            val shown = (home.codes + facts.recent).distinctBy { it.id }.take(maxOf(card.count, home.codes.size)).sortedByDescending { it.at }
            if (shown.isEmpty()) Label("还没有邮件", Type.facts, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), palette.text3)
            shown.forEach { mail ->
                Divider(14.dp)
                CardRow(mail.sender, mail.subject, { Avatar(mail.sender, 34.dp) }, onClick = { model.enter(service, "message/${mail.id}") }) {
                    if (mail.id in fresh) AppButton("复制 ${prettyCode(mail.code.orEmpty())}", compact = true, feel = Feel.DONE, description = "复制验证码 ${mail.code}") { model.copy(mail.code.orEmpty(), "已复制 ${mail.code}", secret = true) }
                    else Stamp(shortTime(mail.at), mail.unread)
                }
            }
        }
        is CardFacts.Renewals -> {
            val home = facts.home
            card.Head(dueText(home)?.let { "30 天内$it" } ?: "30 天内没有要付的", onClick = open)
            comingRenewals(home).take(card.count).forEach { item ->
                Divider(14.dp)
                RenewalRow(home, item) { model.enter(service, "item/${item.id}") }
            }
        }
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
            shortTime(notice.at), if (notice.alert && notice.unread) colors.danger else colors.text, notice.unread, lead = { NoticeTile(notice, 34.dp) },
        )
    }
}
