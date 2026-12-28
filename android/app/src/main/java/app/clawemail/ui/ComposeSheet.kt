package app.clawemail.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.clawemail.AppModel
import app.clawemail.FilterKind
import app.clawemail.SettingsPage
import kotlinx.coroutines.flow.filter

/** 右下角加号：选择要新建的内容。 */
@Composable
fun CreateMenu(onDismiss: () -> Unit, onMail: () -> Unit, onDuck: () -> Unit, onMailbox: () -> Unit) = Sheet("新建", onDismiss) {
    Card(radius = 16.dp) {
        SettingRow("写邮件", Glyph.Edit, go = Go.NEXT, onClick = onMail)
        Divider()
        SettingRow("Duck 地址", Glyph.Shield, go = Go.NEXT, onClick = onDuck)
        Divider()
        SettingRow("Claw 邮箱", Glyph.Inbox, go = Go.NEXT, onClick = onMailbox)
    }
}

/** 写邮件；内容保存在 [AppModel.draft]，误关后再打开还在。 */
@Composable
fun ComposeSheet(model: AppModel, onDismiss: () -> Unit) = FormSheet("写邮件", onDismiss) { busy ->
    val draft = model.draft
    // Mailpit 只能收信，发件人只列 Claw 邮箱。
    val senders = model.mailboxes.filter { !it.fromMailpit }
    val from = draft.from?.takeIf { email -> senders.any { it.email == email } } ?: model.scope?.takeIf { !it.fromMailpit }?.email
        ?: senders.minByOrNull { it.email.length }?.email // 主邮箱没有后缀，地址最短
    var picking by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(draft.cc.isNotEmpty() || draft.bcc.isNotEmpty()) }
    if (from == null) {
        EmptyState("还没有可以发信的邮箱", "绑定 Claw 账号后才能发邮件。", "查看 Claw 连接") {
            model.settings = SettingsPage.CLAW_LINK
            onDismiss()
        }
        return@FormSheet
    }
    val email = KeyboardOptions(keyboardType = KeyboardType.Email)
    FieldGroup("发件人") { PickField(from) { picking = true } }
    FieldGroup("收件人") { Field(draft.to, { model.draft = draft.copy(to = it) }, "多个地址用逗号隔开", keyboard = email) }
    if (more) {
        FieldGroup("抄送") { Field(draft.cc, { model.draft = draft.copy(cc = it) }, "抄送，可选", keyboard = email) }
        FieldGroup("密送") { Field(draft.bcc, { model.draft = draft.copy(bcc = it) }, "密送，可选", keyboard = email) }
    } else {
        AppButton("添加抄送或密送", kind = ButtonKind.SUBTLE, compact = true) { more = true }
    }
    FieldGroup("主题") { Field(draft.subject, { model.draft = draft.copy(subject = it) }, "可选") }
    FieldGroup("正文") { Field(draft.body, { model.draft = draft.copy(body = it) }, "写点什么", singleLine = false, minHeight = 150.dp) }
    Card { SwitchRow("以 HTML 发送", draft.html) { model.draft = draft.copy(html = it) } }
    SubmitButton("发送", enabled = AppModel.addresses(draft.to).isNotEmpty(), busy = busy, onDone = onDismiss) { model.send(from) }
    if (picking) {
        ChoiceSheet("发件人", null, Glyph.Inbox, senders.map { Choice(it.email, it.email, null) }, from, { picking = false }) {
            model.draft = draft.copy(from = it)
            picking = false
        }
    }
}

/** 对当前范围内的全部邮件操作。 */
@Composable
fun InboxMenu(model: AppModel, onDismiss: () -> Unit) {
    var clearing by rememberSaveable { mutableStateOf(false) }
    val name = model.scope?.email ?: model.filter.takeIf { it.kind == FilterKind.CONNECTION }?.let { "${it.label} 的邮箱" } ?: "全部邮箱"
    val keyword = model.keyword.trim()
    // 只看未读或验证码时不提供清空，避免把没显示出来的邮件一起删掉。
    val partial = model.filter.kind == FilterKind.UNREAD || model.filter.kind == FilterKind.CODE
    FormSheet(name, onDismiss) { busy ->
        SubmitButton(if (keyword.isEmpty()) "全部标为已读" else "把“$keyword”的结果标为已读", ButtonKind.PRIMARY, busy = busy, onDone = onDismiss) { model.markAllRead() }
        AppButton("清空邮件", Modifier.fillMaxWidth(), ButtonKind.DANGER, enabled = !partial && model.inbox.total > 0 && !busy.value, feel = Feel.HEAVY) { clearing = true }
        if (partial) Label("切换到“全部”后才能清空。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3)
    }
    if (clearing) {
        ConfirmDialog(
            "清空 ${model.inbox.total} 封邮件？",
            (if (keyword.isEmpty()) "“$name”里的全部邮件" else "“$name”里所有匹配“$keyword”的邮件") + "都会从邮箱服务器上一起删除，无法恢复。",
            "清空", { clearing = false },
        ) { model.clearInbox().also { if (it == null) onDismiss() } }
    }
}
