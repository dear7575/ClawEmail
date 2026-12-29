package app.clawemail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.clawemail.AppModel
import app.clawemail.SettingsPage
import app.clawemail.data.DuckAccount
import app.clawemail.data.DuckAddress
import app.clawemail.data.Mailbox
import app.clawemail.data.MailboxSummary
import app.clawemail.data.readable
import app.clawemail.notify.Link
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** 与网页版一致的通讯规则名称。 */
private fun ruleName(box: Mailbox) = when (box.level) {
    0 -> "仅个人"
    1 -> "仅内部"
    2 -> if (box.receiveAll == true) "可收外部" else "外部"
    else -> "未知"
}

/** “邮件”里的邮箱页：点一个只看它的邮件，长按管理。 */
@Composable
fun MailboxScreen(model: AppModel, list: LazyListState, top: Dp) {
    var opened by remember { mutableStateOf<Mailbox?>(null) }
    val work = rememberCoroutineScope()
    val summaries = remember { Summaries(model, work) }
    val word = model.mail.boxKeyword.trim()
    val all = model.mail.mailboxes
    // 收到新邮件后重新读取数量。
    LaunchedEffect(model.mail.home) { summaries.refresh() }
    PullList(model, list, top) {
        if (all.isEmpty()) {
            item { if (model.mail.home.loaded) EmptyState("还没有邮箱", "绑定 Claw 账号后会自动同步。", "添加账号") { model.openSettings(SettingsPage.CLAW_LINK) } else Loading() }
            return@PullList
        }
        if (word.isEmpty()) item(key = "all") {
            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                Card { BoxRow("全部邮箱", "${all.size} 个邮箱", model.mail.home.unreadTotal, model.mail.scope == null, { IconTile(Glyph.Layers, Hue.BLUE, 34.dp) }, {}) { model.mail.showMailbox(null) } }
            }
        }
        val connections = model.mail.server.connections.orEmpty()
        val shown = all.filter { word.isEmpty() || it.email.contains(word, ignoreCase = true) }
        listOf("Claw 邮箱" to shown.filter { !it.fromMailpit }.sortedByDescending { box -> connections.any { it.isRoot(box) } }, "Mailpit 邮箱" to shown.filter { it.fromMailpit }).forEach { (title, boxes) ->
            if (boxes.isEmpty()) return@forEach
            item(key = title) { SectionBar(title, boxes.size, 14.dp) }
            cardItems(boxes, { it.key }) { box ->
                LaunchedEffect(box.key) { summaries.want(box) }
                val summary = summaries.of(box)
                val note = if (box.status != "active") "已停用" else summary?.let { it.subject ?: "还没有邮件" }
                BoxRow(box.email, note.orEmpty(), summary?.unread ?: 0, model.mail.scope?.key == box.key, { Avatar(box.email, 34.dp) }, { opened = box }) { model.mail.showMailbox(box) }
            }
        }
        if (shown.isEmpty()) item { EmptyState("没有找到相关邮箱", "换个关键词试试。") }
    }
    opened?.let { MailboxActions(model, it) { opened = null } }
}

@Composable
private fun BoxRow(name: String, note: String, unread: Int, current: Boolean, lead: @Composable () -> Unit, onHold: () -> Unit, onClick: () -> Unit) {
    val vibrate = rememberFeel()
    Row(
        Modifier.fillMaxWidth().combinedClickable(
            onClickLabel = "只看它的邮件", onLongClickLabel = "管理邮箱",
            onLongClick = {
                vibrate(Feel.HEAVY)
                onHold()
            },
        ) {
            vibrate(Feel.TAP)
            onClick()
        }.padding(horizontal = 14.dp, vertical = 10.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        lead()
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Label(name, Type.row)
            if (note.isNotEmpty()) Label(note, Type.facts, color = palette.text3)
        }
        if (unread > 0) Label("$unread 未读", Type.facts.digits, color = palette.control)
        if (current) Glyph(Glyph.Check, 16.dp, "正在看", palette.control) else Glyph(Glyph.Forward, 16.dp, tint = palette.faint)
    }
}

/** 列出 Claw 或 Mailpit 的全部邮箱；邮箱可能很多，逐行加载。 */
@Composable
fun MailboxPage(model: AppModel, mailpit: Boolean, onBack: () -> Unit) {
    var keyword by rememberSaveable { mutableStateOf("") }
    var opened by remember { mutableStateOf<Mailbox?>(null) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }
    val work = rememberCoroutineScope()
    val connections = model.mail.server.connections.orEmpty()
    fun isRoot(box: Mailbox) = connections.any { it.isRoot(box) }
    val all = model.mail.mailboxes.filter { it.fromMailpit == mailpit }.sortedByDescending(::isRoot)
    val shown = all.filter { keyword.isBlank() || it.email.contains(keyword.trim(), ignoreCase = true) }
    val summaries = remember { Summaries(model, work) }

    PageFrame(if (mailpit) "Mailpit 邮箱" else "Claw 邮箱", onBack) {
        if (!mailpit) block(14.dp) {
            Group {
                SettingRow("新建邮箱", Glyph.Plus, go = Go.NEXT) { creating = true }
                Divider()
                SettingRow("从 Claw 同步邮箱", Glyph.Sync, value = if (syncing) "正在同步" else null, enabled = !syncing) {
                    work.launch {
                        syncing = true
                        model.mail.syncMailboxes()?.let(model::show)
                        syncing = false
                    }
                }
            }
        }
        if (all.size > 8) block(14.dp) { Field(keyword, { keyword = it }, "搜索邮箱地址", minHeight = 42.dp, leading = Glyph.Search, clearable = true) }
        if (shown.isEmpty()) item {
            when {
                all.isNotEmpty() -> EmptyState("没有找到相关邮箱", "换个关键词试试。")
                !mailpit -> EmptyState("还没有 Claw 邮箱", "绑定 Claw 账号后会自动同步。", "添加账号") { model.openSettings(SettingsPage.CLAW_LINK) }
                else -> EmptyState("还没有 Mailpit 邮箱", "Mailpit 收到邮件后，对应的邮箱会自动出现。", "设置 Mailpit") { model.openSettings(SettingsPage.MAILPIT_LINK) }
            }
        }
        itemsIndexed(shown, key = { _, it -> it.key }) { index, box ->
            // 首尾两行带圆角，连起来仍是一张卡片。
            val first = if (index == 0) 15.dp else 0.dp
            val last = if (index == shown.lastIndex) 15.dp else 0.dp
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = if (index == 0) 14.dp else 0.dp).clip(RoundedCornerShape(first, first, last, last)).background(palette.card)) {
                if (index > 0) Divider()
                val summary = summaries.of(box)
                if (mailpit) LaunchedEffect(box.email) { summaries.want(box) }
                SettingRow(
                    box.email, leading = { Avatar(box.email, 24.dp) }, go = Go.NEXT,
                    note = when {
                        mailpit -> summary?.let { it.subject ?: "还没有邮件" }
                        isRoot(box) -> "主邮箱"
                        else -> null
                    },
                    value = when {
                        mailpit -> summary?.let { if (it.unread > 0) "${it.unread} 未读" else "${it.total} 封" }
                        box.status != "active" -> "已停用"
                        else -> ruleName(box)
                    },
                ) { opened = box }
            }
        }
    }
    if (creating) CreateMailboxSheet(model) { creating = false }
    opened?.let { MailboxActions(model, it) { opened = null } }
}

/** 按需读取各邮箱的邮件数，滚动到哪里读到哪里，同一批合并成一次请求。 */
private class Summaries(private val model: AppModel, private val work: CoroutineScope) {
    private val known = mutableStateMapOf<String, MailboxSummary>()
    private val asked = LinkedHashMap<String, Mailbox>()
    private val waiting = ArrayDeque<Mailbox>()
    private var job: Job? = null

    fun of(box: Mailbox) = known["${box.connectionId}:${box.email.lowercase()}"]

    fun want(box: Mailbox) {
        if (asked.put(box.key, box) == null) ask(listOf(box))
    }

    /** 重新读取已经显示过的。 */
    fun refresh() = ask(asked.values.toList())

    private fun ask(boxes: List<Mailbox>) {
        waiting += boxes
        if (waiting.isEmpty() || job?.isActive == true) return
        job = work.launch {
            delay(60)
            while (waiting.isNotEmpty()) {
                val batch = List(minOf(100, waiting.size)) { waiting.removeFirst() }
                batch.groupBy { it.connectionId }.forEach { (connection, group) ->
                    if (connection == null) return@forEach
                    try {
                        model.mail.mailboxSummaries(connection, group.map { it.email }).forEach { known["$connection:${it.email.lowercase()}"] = it }
                    } catch (_: IOException) {
                        // 数量只是附加信息，读不到时留空。
                    }
                }
            }
        }
    }
}

@Composable
private fun MailboxActions(model: AppModel, box: Mailbox, onDismiss: () -> Unit) {
    var rules by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val connections = model.mail.server.connections
    val connection = connections?.firstOrNull { it.id == box.connectionId }
    Sheet(box.email, onDismiss) {
        Card(radius = 16.dp) {
            SettingRow("查看邮件", Glyph.Inbox) {
                model.mail.showMailbox(box)
                onDismiss()
            }
            Divider()
            SettingRow("复制地址", Glyph.Copy, feel = Feel.DONE) {
                model.copy(box.email, "已复制 ${box.email}")
                onDismiss()
            }
            if (!box.fromMailpit) {
                Divider()
                SettingRow("通讯规则", Glyph.Tune, value = ruleName(box), go = Go.NEXT, enabled = connection?.manageable == true) { rules = true }
            }
        }
        // 主邮箱不能删除；连接还没读到时先不显示。
        if (box.fromMailpit || (connections != null && connection?.isRoot(box) != true)) {
            Card(radius = 16.dp) { SettingRow(if (box.fromMailpit) "从列表移除" else "删除邮箱", Glyph.Trash, tint = palette.danger, feel = Feel.HEAVY) { deleting = true } }
        }
    }
    if (rules) RulesSheet(model, box) { saved ->
        rules = false
        if (saved) onDismiss()
    }
    if (deleting) {
        ConfirmDialog(
            if (box.fromMailpit) "移除这个邮箱？" else "删除这个邮箱？",
            if (box.fromMailpit) "不会删除 Mailpit 里的邮件，再次收到新邮件时会重新出现。" else "${box.email} 会从 Claw 删除，之后不能再收发邮件。",
            if (box.fromMailpit) "移除" else "删除", { deleting = false },
        ) { model.mail.deleteMailbox(box).also { if (it == null) onDismiss() } }
    }
}

@Composable
private fun RulesSheet(model: AppModel, box: Mailbox, onDismiss: (saved: Boolean) -> Unit) = FormSheet("通讯规则", { onDismiss(false) }) { busy ->
    var level by rememberSaveable { mutableIntStateOf(box.level ?: 1) }
    var receiveAll by rememberSaveable { mutableStateOf(box.receiveAll ?: true) }
    var sendAll by rememberSaveable { mutableStateOf(box.sendAll ?: false) }
    Card(radius = 16.dp) {
        listOf(
            Triple("仅个人邮箱", "只能与 Claw 账号的邮箱互相收发", Glyph.Lock),
            Triple("仅内部通信", "还能与同账号下开启内部通信的邮箱收发", Glyph.Link),
            Triple("开放外部通信", "可以与外部邮箱收发，范围在下面设置", Glyph.Globe),
        ).forEachIndexed { index, (name, note, icon) ->
            if (index > 0) Divider(47.dp)
            ChoiceRow(name, note, icon, level == index) { level = index }
        }
    }
    if (level == 2) {
        val ranges = listOf("all" to "所有人", "trusted" to "仅信任联系人")
        FieldGroup("可以收谁的邮件") { Segments(ranges, if (receiveAll) "all" else "trusted") { receiveAll = it == "all" } }
        FieldGroup("可以发给谁") { Segments(ranges, if (sendAll) "all" else "trusted") { sendAll = it == "all" } }
    }
    SubmitButton("保存", busy = busy, onDone = { onDismiss(true) }) { model.mail.saveRules(box, level, receiveAll, sendAll) }
}

@Composable
fun CreateMailboxSheet(model: AppModel, onDismiss: () -> Unit) = FormSheet("新建 Claw 邮箱", onDismiss) { busy ->
    LaunchedEffect(Unit) { if (model.mail.server.connections == null) model.loadServer() }
    val connections = model.mail.server.connections?.filter { it.online && it.manageable && it.rootEmail != null }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var suffix by rememberSaveable { mutableStateOf("") }
    val connection = connections?.firstOrNull { it.id == (chosen ?: model.mail.scope?.connectionId) } ?: connections?.firstOrNull()
    when {
        connections == null -> model.server.error?.let { EmptyState("读取失败", it, "重试", model::loadServer) } ?: Loading()
        connection == null -> EmptyState("还没有可用的 Claw 账号", "绑定并在线后才能新建邮箱。", "查看 Claw 连接") {
            model.openSettings(SettingsPage.CLAW_LINK)
            onDismiss()
        }
        else -> {
            if (connections.size > 1) FieldGroup("所属账号") { PickField(connection.name) { picking = true } }
            FieldGroup("后缀，只能用小写字母和数字") {
                Field(suffix, { text -> suffix = text.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(32) }, "例如 shop", keyboard = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false))
            }
            Label("${connection.rootPrefix}.${suffix.ifEmpty { "…" }}@${connection.domain}", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text2, lines = 2)
            SubmitButton("创建并复制", enabled = suffix.isNotEmpty(), busy = busy, onDone = onDismiss) { model.mail.createMailbox(connection.id, suffix) }
        }
    }
    if (picking) {
        ChoiceSheet("所属账号", null, Glyph.Link, connections.orEmpty().map { Choice(it.id, it.name, it.rootEmail) }, connection?.id, { picking = false }) {
            chosen = it
            picking = false
        }
    }
}

@Composable
fun DuckAccountsPage(model: AppModel, onBack: () -> Unit) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var opened by remember { mutableStateOf<DuckAccount?>(null) }
    val accounts = model.mail.duckAccounts.filter { it.usable }
    PageFrame("Duck 账号", onBack) {
        if (accounts.isNotEmpty()) block(14.dp) {
            Group("已添加的账号") {
                accounts.forEachIndexed { index, account ->
                    if (index > 0) Divider()
                    SettingRow(
                        account.label, Glyph.Shield, account.error, value = if (account.error != null) "需要处理" else account.mask,
                        valueColor = if (account.error != null) palette.danger else palette.text2, go = Go.NEXT,
                    ) { opened = account }
                }
            }
        }
        block(if (accounts.isEmpty()) 14.dp else 20.dp) { Group { SettingRow("添加账号", Glyph.Plus) { adding = true } } }
    }
    if (adding) TokenSheet(model, null) { adding = false }
    opened?.let { DuckAccountSheet(model, it) { opened = null } }
}

@Composable
private fun DuckAccountSheet(model: AppModel, account: DuckAccount, onDismiss: () -> Unit) {
    var updating by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    Sheet(account.label, onDismiss) {
        Card(radius = 16.dp) {
            SettingRow("更新 Token", Glyph.Sync, value = account.mask, go = Go.NEXT) { updating = true }
        }
        Card(radius = 16.dp) { SettingRow("删除账号", Glyph.Trash, tint = palette.danger, feel = Feel.HEAVY) { deleting = true } }
    }
    if (updating) TokenSheet(model, account) {
        updating = false
        onDismiss()
    }
    if (deleting) {
        ConfirmDialog("删除这个 Duck 账号？", "它的 Token 和生成记录会从服务器删除，无法恢复。已生成的地址仍会继续转发。", "删除", { deleting = false }) {
            model.mail.deleteDuckAccount(account).also { if (it == null) onDismiss() }
        }
    }
}

/** 添加账号，或更新 [account] 的 Token。 */
@Composable
private fun TokenSheet(model: AppModel, account: DuckAccount?, onDismiss: () -> Unit) = FormSheet(if (account == null) "添加 Duck 账号" else "更新 Token", onDismiss) { busy ->
    var label by rememberSaveable { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    if (account == null) FieldGroup("名称") { Field(label, { label = it.take(80) }, "例如主账号") }
    FieldGroup("Bearer Token") { SecretField(token, { token = it }, "从 DuckDuckGo 扩展的请求里复制") }
    SubmitButton("保存", enabled = token.trim().length >= 12 && (account != null || label.isNotBlank()), busy = busy, onDone = onDismiss) {
        if (account == null) model.mail.addDuckAccount(label, token) else model.mail.updateDuckToken(account, token)
    }
}

/** 编辑 Duck 地址的目标邮箱、备注和 OpenAI 密码。 */
@Composable
fun DuckEditor(model: AppModel, item: DuckAddress, onDismiss: () -> Unit) = FormSheet("编辑地址", onDismiss) { busy ->
    var forward by rememberSaveable { mutableStateOf(item.forwardTo) }
    var note by rememberSaveable { mutableStateOf(item.note.orEmpty()) }
    // 先读出原密码再允许保存，避免读取失败时把它清掉。
    var password by remember { mutableStateOf(if (item.hasPassword) null else "") }
    var problem by remember { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(item.id) {
        if (item.hasPassword) try {
            password = model.mail.duckPassword(item)
        } catch (error: IOException) {
            problem = "读取原密码失败：${error.readable()}"
        }
    }
    Label(item.address, Type.row, Modifier.padding(horizontal = 6.dp), lines = 2)
    FieldGroup("目标邮箱") { PickField(forward ?: "不指定") { picking = true } }
    FieldGroup("备注") { Field(note, { note = it.take(300) }, "例如注册用途") }
    FieldGroup("OpenAI 密码") { Field(password.orEmpty(), { password = it }, if (password == null) "正在读取" else "可选", enabled = password != null) }
    problem?.let { Label(it, Type.facts, color = palette.danger, lines = 4) }
    SubmitButton("保存", enabled = password != null, busy = busy, onDone = onDismiss) { model.mail.saveDuck(item, forward, note, password.orEmpty()) }
    if (picking) {
        MailboxSheet("转发到哪个邮箱", "不指定", model.mail.mailboxes, model.mail.mailboxes.firstOrNull { it.email == forward }, { picking = false }) {
            forward = it?.email
            picking = false
        }
    }
}
