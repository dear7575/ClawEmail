package com.norhaven.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.norhaven.app.AppModel
import com.norhaven.app.MailpitModel
import com.norhaven.app.PitFilter
import com.norhaven.app.PitView
import com.norhaven.app.SettingsPage
import com.norhaven.app.Spot
import com.norhaven.app.Tab
import com.norhaven.app.data.PitAddress
import com.norhaven.app.data.PitDetail
import com.norhaven.app.data.PitMail
import com.norhaven.app.data.byteText
import com.norhaven.app.data.dayLabel
import com.norhaven.app.data.fullTime
import com.norhaven.app.data.prettyCode
import com.norhaven.app.data.shortTime
import kotlinx.coroutines.launch

private fun AppModel.copyCode(code: String) = copy(code, "已复制 $code", secret = true)

/** Mailpit 的首页：未读和今天的情况、新验证码，下面是邮件列表。 */
@Composable
fun PitInboxPage(root: Root, pit: MailpitModel) {
    val model = root.model
    val work = rememberCoroutineScope()
    var deleting by remember { mutableStateOf<PitMail?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val list = pit.list
    val view = pit.view
    val days = remember(list.items) { list.items.groupBy { dayLabel(it.at) } }
    OnListEnd(root.list) { work.launch { pit.more() } }
    RootPage(root) {
        if (view.keyword.isBlank()) {
            item(key = "head") { PitHead(pit) }
            val codes = pit.home?.codes.orEmpty()
            if (view.address == null && view.filter == PitFilter.ALL && codes.isNotEmpty()) item(key = "codes") {
                InCard {
                    CardHead("新验证码", "${codes.size}")
                    codes.forEach { mail ->
                        Divider(14.dp)
                        CardRow(prettyCode(mail.code.orEmpty()), "${mail.sender} · 发给 ${mail.recipient}", { Avatar(mail.sender, 34.dp) }, onClick = { model.panel.go("message", mail.id) }) {
                            AppButton("复制", compact = true, feel = Feel.DONE, description = "复制验证码 ${mail.code}") { model.copyCode(mail.code.orEmpty()) }
                        }
                    }
                }
            }
        }
        item(key = "chips") {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp), Arrangement.spacedBy(8.dp)) {
                PickChip(view.address ?: "全部地址") { picking = true }
                PitFilter.entries.forEach { filter ->
                    Chip(filter.label, filter == view.filter, if (filter == PitFilter.UNREAD) pit.unread.takeIf { it > 0 } else null, palette.card) { pit.show(view.copy(filter = filter)) }
                }
            }
        }
        if (!state(list.loaded, pit.error, model.panel)) return@RootPage
        days.entries.forEachIndexed { index, (day, mails) ->
            // 最上面一般就是今天的，不用再写一遍。
            if (index > 0 || day != "今天") item(key = day) { SectionBar(day, top = if (index == 0) 6.dp else 18.dp) }
            cardItems(mails, { it.id }) { mail ->
                MailRow(mail.id, mail.sender, mail.subject, mail.code, mail.at, mail.unread, { deleting = mail }, onCopy = mail.code?.let { { model.copyCode(it) } }) { model.panel.go("message", mail.id) }
            }
        }
        if (list.next != null) item(key = "more") { Loading() }
        if (list.items.isEmpty()) item {
            when {
                view.keyword.isNotBlank() -> EmptyState("没有找到相关邮件", "换个关键词试试。")
                view.filter == PitFilter.UNREAD -> EmptyState("没有未读邮件")
                view.filter == PitFilter.CODE -> EmptyState("最近没有验证码", "这里只查看最近 500 封邮件。")
                else -> EmptyState("还没有邮件", "Mailpit 收到新邮件后会显示在这里。")
            }
        }
    }
    deleting?.let { DeleteMail(pit, it) { deleting = null } }
    if (picking) ChoiceSheet("地址", "全部地址", Glyph.At, pit.home?.addresses.orEmpty().map { Choice(it.address, it.address, if (it.unread > 0) "${it.unread} 未读" else "${it.total} 封") }, view.address, { picking = false }) {
        pit.show(view.copy(address = it))
        picking = false
    }
}

/** 正在看的范围里有几封未读。 */
private val MailpitModel.unread get() = home?.let { home -> view.address?.let { address -> home.addresses.firstOrNull { it.address == address }?.unread ?: 0 } ?: home.unread } ?: 0

@Composable
private fun PitHead(pit: MailpitModel) {
    val home = pit.home
    val address = pit.view.address
    Headline(if (home == null) "邮件" else if (pit.unread > 0) "${pit.unread} 封未读" else "没有未读") {
        when {
            address != null -> FactLine(address to palette.text2, "共 ${home?.addresses?.firstOrNull { it.address == address }?.total ?: 0} 封" to palette.text3)
            home != null -> FactLine((if (home.today > 0) "今天收到 ${home.today} 封" else "今天还没有收到邮件") to palette.text2, "共 ${home.total} 封" to palette.text3)
        }
    }
}

@Composable
private fun DeleteMail(pit: MailpitModel, mail: PitMail, onDone: () -> Unit = {}, onDismiss: () -> Unit) =
    ConfirmDialog("删除这封邮件？", "“${mail.subject}”会从 Mailpit 里删除，无法恢复。", "删除", onDismiss) { pit.delete(mail).also { if (it == null) onDone() } }

/** 收到过邮件的地址：点一个只看它的邮件，长按复制或清空。 */
@Composable
fun PitAddressPage(root: Root, pit: MailpitModel) {
    val model = root.model
    var clearing by remember { mutableStateOf<PitAddress?>(null) }
    val word = pit.addressKeyword.trim()
    fun open(address: String?) {
        pit.show(PitView(address))
        model.tab = Tab.PIT_INBOX
    }
    RootPage(root) {
        val home = pit.home
        if (!state(home != null, pit.error, model.panel) || home == null) return@RootPage
        val all = home.addresses
        if (word.isEmpty()) block(8.dp) {
            Card { ActionRow("all", null, null, emptyList(), clickLabel = "查看全部邮件", onClick = { open(null) }) { AddressRow("全部地址", if (all.isEmpty()) "还没有收到过邮件" else "${all.size} 个地址收到过邮件", home.unread) { IconTile(Glyph.Layers, Hue.BLUE, 34.dp) } } }
        }
        val shown = all.filter { word.isEmpty() || it.address.contains(word, true) }
        if (shown.isNotEmpty()) item(key = "title") { SectionBar("收到过邮件的地址", shown.size, 14.dp) }
        cardItems(shown, { it.address }) { one ->
            val copy = SwipeAction(Glyph.Copy, "复制", palette.control, Color.White, Feel.DONE) { model.copy(one.address, "已复制 ${one.address}") }
            val clear = SwipeAction(Glyph.Trash, "清空", palette.danger, Color.White, Feel.HEAVY) { clearing = one }
            ActionRow(
                one.address, copy, clear,
                listOf(SwipeAction(Glyph.Copy, "复制地址", palette.control, Color.White, Feel.DONE, copy.run), SwipeAction(Glyph.Trash, "清空它的邮件", palette.danger, Color.White, Feel.HEAVY, clear.run)),
                clickLabel = "只看它的邮件", onClick = { open(one.address) },
            ) { AddressRow(one.address, listOf(one.subject, shortTime(one.at)).filter { it.isNotEmpty() }.joinToString(" · "), one.unread) { Avatar(one.address, 34.dp) } }
        }
        if (shown.isEmpty() && word.isNotEmpty()) item { EmptyState("没有找到相关地址", "换个关键词试试。") }
        else block(8.dp) { Label("Mailpit 不用先建邮箱，发到哪个地址，哪个地址就会出现在这里。点一下只看它的邮件，长按可以复制地址或清空。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 4) }
    }
    clearing?.let { one ->
        ConfirmDialog("清空这个地址的邮件？", "发到 ${one.address} 的 ${one.total} 封邮件会从 Mailpit 里删除，无法恢复。", "清空", { clearing = null }) { pit.clear(one.address) }
    }
}

@Composable
private fun RowScope.AddressRow(name: String, note: String, unread: Int, lead: @Composable () -> Unit) {
    lead()
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Label(name, Type.row)
        Label(note, Type.facts.digits, color = palette.text3)
    }
    if (unread > 0) Label("$unread 未读", Type.facts.digits, color = palette.control)
    Glyph(Glyph.Forward, 16.dp, tint = palette.faint)
}

/** Mailpit 模块的设置。 */
@Composable
fun MailpitSettings(root: Root, pit: MailpitModel) {
    val model = root.model
    val total = pit.home?.total
    var asking by rememberSaveable { mutableStateOf(false) }
    RootPage(root) {
        block(8.dp) { ModuleHead(model, model.module) }
        block {
            Group("收信") { SettingRow("清空所有邮件", Glyph.Trash, value = total?.let { "$it 封" }, go = Go.NEXT, enabled = total != null && total > 0) { asking = true } }
        }
        serviceGroups(model, model.module) {
            Divider()
            SettingRow("提醒和验证码", Glyph.Key, value = if (model.store.autoCopy) "自动复制" else null, go = Go.NEXT) { model.openSettings(SettingsPage.CODES) }
        }
    }
    if (asking) ConfirmDialog("清空所有邮件？", "Mailpit 里的 $total 封邮件会全部删除，无法恢复。", "清空", { asking = false }) { pit.clear(null) }
}

// ---------- 一封邮件 ----------

@Composable
fun MailpitPage(model: AppModel, spot: Spot) {
    val pit = model.panel.mailpit
    val id = spot.id.orEmpty()
    val load = rememberLoad(id) { pit.read(id) }
    val first = remember { pit.known(id) }
    val detail = load.data
    val mail = detail?.mail ?: first
    var deleting by rememberSaveable { mutableStateOf(false) }
    // 正文由网页组件显示，不参与毛玻璃模糊，避免部分手机上闪烁。
    PageFrame("", model.panel::back, glass = false) {
        // 合成一项，避免网页组件滚出屏幕后重新加载。
        item {
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
                if (mail != null) PitHeader(model, mail)
                if (detail != null) {
                    PitBody(id, detail)
                    if (detail.files.isNotEmpty()) Card {
                        detail.files.forEachIndexed { index, file ->
                            if (index > 0) Divider()
                            SettingRow(file.name, Glyph.File, value = byteText(file.size.toDouble()), trailing = { Glyph(Glyph.Download, 16.dp, "下载", palette.faint) }) { pit.download(id, file) }
                        }
                    }
                    AppButton("删除", Modifier.fillMaxWidth(), ButtonKind.DANGER, Glyph.Trash, feel = Feel.HEAVY) { deleting = true }
                } else load.error?.let { EmptyState("打不开这封邮件", it, "重试", load::again) } ?: Loading()
            }
        }
    }
    if (deleting && mail != null) DeleteMail(pit, mail, model.panel::back) { deleting = false }
}

@Composable
private fun PitHeader(model: AppModel, mail: PitMail) {
    SelectionContainer { Label(mail.subject, Type.hello.copy(fontSize = 22.sp, lineHeight = 28.sp), Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp), lines = 6) }
    Card {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Avatar(mail.sender, 34.dp)
            SelectionContainer(Modifier.weight(1f)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Label(mail.sender, Type.row.copy(fontWeight = FontWeight.SemiBold))
                    if (mail.senderAddress.isNotEmpty()) Label(mail.senderAddress, Type.facts, color = palette.text3)
                }
            }
            Label(shortTime(mail.at), Type.facts.digits, Modifier.semantics { contentDescription = fullTime(mail.at) }, palette.text3)
        }
        mail.to.forEach { address ->
            Divider(14.dp)
            Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 3.dp, bottom = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Label("收件地址", Type.facts, color = palette.text3)
                    Label(address, Type.row)
                }
                RoundButton(Glyph.Copy, "复制收件地址 $address") { model.copy(address, "已复制 $address") }
            }
        }
    }
    if (mail.code != null) Card {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(prettyCode(mail.code), Type.hello.digits, Modifier.semantics { contentDescription = "验证码 ${mail.code.toList().joinToString(" ")}" })
                Label("验证码", Type.facts, color = palette.text3)
            }
            AppButton("复制", compact = true, feel = Feel.DONE, description = "复制验证码 ${mail.code}") { model.copyCode(mail.code) }
        }
    }
}

@Composable
private fun PitBody(id: String, detail: PitDetail) {
    if (detail.html == null) Card(padding = PaddingValues(vertical = 6.dp)) { MailBody(id, null, detail.text) }
    else Column { MailBody(id, detail.html, detail.text, 0.dp) }
}
