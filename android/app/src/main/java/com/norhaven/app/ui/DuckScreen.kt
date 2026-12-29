package com.norhaven.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.norhaven.app.AppModel
import com.norhaven.app.SettingsPage
import com.norhaven.app.data.DuckAddress
import com.norhaven.app.data.Mailbox
import com.norhaven.app.data.shortTime
import kotlinx.coroutines.launch

@Composable
fun DuckScreen(model: AppModel, list: LazyListState, top: Dp) {
    val state = model.mail.duck
    var editing by remember { mutableStateOf<DuckAddress?>(null) }
    var deleting by remember { mutableStateOf<DuckAddress?>(null) }
    OnListEnd(list) { model.mail.moreDuck() }
    PullList(model, list, top) {
        if (state.error != null) item { EmptyState("没能读取地址", state.error, "重试") { model.mail.loadDuck(reset = true) } }
        if (state.items.isNotEmpty()) item(key = "count") { SectionBar("Duck 地址", state.total, 10.dp) }
        cardItems(state.items, { it.id }) { DuckRow(model, it, { editing = it }) { deleting = it } }
        when {
            // 首次加载和底部翻页分开标识，否则加载完后列表会跟着“加载中”一起跳到底部。
            state.items.isEmpty() && state.loading -> item(key = "first") { Loading() }
            state.loading || state.hasMore -> item(key = "more") { Loading() }
            state.items.isEmpty() && state.error == null -> item {
                when {
                    model.mail.duckKeyword.isNotBlank() -> EmptyState("没有找到相关地址", "换个关键词试试。")
                    model.mail.duckAccounts.isEmpty() -> EmptyState("还没有 Duck 账号", "添加账号后就能在这里生成地址。", "添加账号") { model.openSettings(SettingsPage.DUCK) }
                    else -> EmptyState("还没有 Duck 地址", "点右下角的加号生成一个。")
                }
            }
        }
    }
    editing?.let { DuckEditor(model, it) { editing = null } }
    deleting?.let { item ->
        ConfirmDialog("删除这条记录？", "${item.address} 只会从列表里删除，这个地址仍会继续转发邮件。", "删除", { deleting = null }) { model.mail.deleteDuck(item) }
    }
}

/** 点一下复制地址；右滑编辑，左滑删除，长按显示全部操作。 */
@Composable
private fun DuckRow(model: AppModel, item: DuckAddress, onEdit: () -> Unit, onDelete: () -> Unit) {
    val colors = palette
    val copy = { model.copy(item.address, "已复制 ${item.address}") }
    val edit = SwipeAction(Glyph.Edit, "编辑", colors.control, Color.White, Feel.TAP, onEdit)
    val delete = SwipeAction(Glyph.Trash, "删除", colors.danger, Color.White, Feel.HEAVY, onDelete)
    val menu = listOfNotNull(
        SwipeAction(Glyph.Copy, "复制地址", colors.control, Color.White, Feel.DONE, copy),
        if (item.hasPassword) SwipeAction(Glyph.Lock, "复制 OpenAI 密码", colors.control, Color.White, Feel.DONE) { model.mail.copyDuckPassword(item) } else null,
        edit, delete,
    )
    val vibrate = rememberFeel()
    ActionRow("duck-${item.id}", edit, delete, menu, clickLabel = "复制地址", onClick = {
        vibrate(Feel.DONE)
        copy()
    }) {
        Avatar(item.address, 34.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(item.address, Type.row, Modifier.weight(1f))
                Label(shortTime(item.at), Type.facts.digits, color = colors.text3)
            }
            Label(listOfNotNull(item.forwardTo, item.note).joinToString(" · ").ifEmpty { "点按复制" }, Type.facts, color = colors.text3)
        }
        if (item.hasPassword) Glyph(Glyph.Lock, 14.dp, "已保存密码", colors.faint)
        Glyph(Glyph.Copy, 16.dp, tint = colors.faint)
    }
}

@Composable
fun CreateDuckSheet(model: AppModel, onDismiss: () -> Unit) {
    val accounts = model.mail.duckAccounts.filter { it.usable }
    var chosen by rememberSaveable { mutableStateOf(model.mail.duckAccount) }
    var forward by rememberSaveable { mutableStateOf<String?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var picking by rememberSaveable { mutableStateOf(false) }
    var pickingAccount by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val work = rememberCoroutineScope()
    val account = accounts.firstOrNull { it.id == chosen } ?: accounts.firstOrNull()

    Sheet("生成 Duck 地址", onDismiss) {
        if (account == null) {
            EmptyState("还没有可用的 Duck 账号", "添加账号后就能生成地址。", "添加账号") {
                model.openSettings(SettingsPage.DUCK)
                onDismiss()
            }
            return@Sheet
        }
        Column(Modifier.imePadding(), Arrangement.spacedBy(14.dp)) {
            if (accounts.size > 1) {
                FieldGroup("使用的账号") {
                    if (accounts.size <= 3) Segments(accounts.map { it.id to it.label }, account.id) { chosen = it } else PickField(account.label) { pickingAccount = true }
                }
            }
            FieldGroup("转发到") { PickField(forward ?: "不指定") { picking = true } }
            FieldGroup("备注") { Field(note, { if (it.length <= 300) note = it }, "例如注册用途") }
            error?.let { Label(it, Type.facts, color = palette.danger, lines = 4) }
            AppButton("生成并复制", Modifier.fillMaxWidth().padding(top = 4.dp), ButtonKind.SOLID, busy = busy) {
                work.launch {
                    busy = true
                    error = model.mail.createDuck(account.id, forward, note)
                    busy = false
                    if (error == null) onDismiss()
                }
            }
        }
    }
    if (picking) {
        MailboxSheet("转发到哪个邮箱", "不指定", model.mail.mailboxes, model.mail.mailboxes.firstOrNull { it.email == forward }, { picking = false }) {
            forward = it?.email
            picking = false
        }
    }
    if (pickingAccount) {
        ChoiceSheet("使用的账号", null, Glyph.Shield, accounts.map { Choice(it.id, it.label, null) }, account?.id, { pickingAccount = false }) {
            chosen = it
            pickingAccount = false
        }
    }
}

data class Choice(val id: String, val text: String, val note: String?)

/** 单选面板：[none] 为“全部”一类的首项，选中时回传 null；选项较多时可以搜索。 */
@Composable
fun ChoiceSheet(title: String, none: String?, icon: ImageVector, options: List<Choice>, selected: String?, onDismiss: () -> Unit, onPick: (String?) -> Unit) = Sheet(title, onDismiss) {
    var keyword by remember { mutableStateOf("") }
    val shown = options.filter { keyword.isBlank() || it.text.contains(keyword.trim(), ignoreCase = true) }
    if (options.size > 8) Field(keyword, { keyword = it }, "搜索", minHeight = 42.dp, leading = Glyph.Search, clearable = true)
    if (none != null && keyword.isBlank()) Card(radius = 16.dp) { ChoiceRow(none, null, Glyph.Layers, selected == null) { onPick(null) } }
    if (shown.isEmpty()) EmptyState(if (options.isEmpty()) "还没有可选的内容" else "没有找到") else Card(radius = 16.dp) {
        LazyColumn(Modifier.heightIn(max = 440.dp)) {
            itemsIndexed(shown, key = { _, it -> it.id }) { index, choice ->
                if (index > 0) Divider(47.dp)
                ChoiceRow(choice.text, choice.note, icon, choice.id == selected) { onPick(choice.id) }
            }
        }
    }
}

/** 选择邮箱；选中第一项时回传 null。 */
@Composable
fun MailboxSheet(title: String, none: String, mailboxes: List<Mailbox>, selected: Mailbox?, onDismiss: () -> Unit, onPick: (Mailbox?) -> Unit) {
    ChoiceSheet(
        title, none, Glyph.Inbox, mailboxes.map { Choice(it.key, it.email, if (it.fromMailpit) null else "Claw") }, selected?.key, onDismiss,
    ) { picked -> onPick(mailboxes.firstOrNull { it.key == picked }) }
}
