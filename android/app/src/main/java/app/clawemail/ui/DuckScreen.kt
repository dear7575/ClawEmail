package app.clawemail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.clawemail.AppModel
import app.clawemail.data.DuckAddress
import app.clawemail.data.Mailbox
import app.clawemail.data.shortTime
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuckScreen(model: AppModel, list: LazyListState) {
    val state = model.duck
    var searching by rememberSaveable { mutableStateOf(model.duckKeyword.isNotEmpty()) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TitleOrSearch(
            "Duck", "搜索地址或备注", searching, model.duckKeyword,
            onSearch = { searching = true },
            onStop = {
                searching = false
                if (model.duckKeyword.isNotEmpty()) model.searchDuck("")
            },
            onChange = model::searchDuck,
        )
        if (model.duckAccounts.size > 1) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Chip("全部", model.duckAccount == null) { model.chooseDuckAccount(null) }
                model.duckAccounts.forEach { account -> Chip(account.label, model.duckAccount == account.id) { model.chooseDuckAccount(account.id) } }
            }
        }
        LaunchedEffect(model.duckAccount, model.duckKeyword) { list.scrollToItem(0) }
        OnListEnd(list) { model.moreDuck() }
        PullToRefreshBox(model.refreshing, model::pull, Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), list, PagePadding) {
                if (state.error != null) item { EmptyState("没能读取地址", state.error, "重试") { model.loadDuck(reset = true) } }
                if (state.items.isNotEmpty()) item(key = "count") { SectionTitle("共 ${state.total} 个，点按复制") }
                items(state.items, key = { it.id }) { DuckRow(it) { model.copy(it.address, "已复制 ${it.address}") } }
                when {
                    state.loading || state.hasMore -> item(key = "loading") { Loading() }
                    state.items.isEmpty() && state.error == null -> item {
                        when {
                            model.duckKeyword.isNotBlank() -> EmptyState("没有找到相关地址", "换个关键词试试。")
                            model.duckAccounts.isEmpty() -> EmptyState("还没有 Duck 账号", "请先在网页版添加账号，之后就能在这里生成地址。")
                            else -> EmptyState("还没有 Duck 地址", "点右下角的加号生成一个。")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DuckRow(item: DuckAddress, onCopy: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClickLabel = "复制地址", onClick = onCopy).padding(horizontal = 20.dp, vertical = 11.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Column(Modifier.weight(1f)) {
        Label(item.address, 16, weight = FontWeight.Medium)
        val note = listOfNotNull(item.forwardTo, item.note).joinToString(" · ")
        if (note.isNotEmpty()) Label(note, 14, color = palette.text3)
    }
    Label(shortTime(item.at), 13, Modifier.padding(top = 3.dp), palette.text3)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
    containerColor = palette.sheet,
    contentColor = palette.text,
    scrimColor = if (palette.dark) Color(0x8C000000) else Color(0x47141620),
) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
        Label(title, 22, Modifier.padding(bottom = 12.dp), weight = FontWeight.SemiBold)
        content()
    }
}

@Composable
fun CreateDuckSheet(model: AppModel, onDismiss: () -> Unit) {
    val accounts = model.duckAccounts.filter { it.usable }
    var chosen by rememberSaveable { mutableStateOf(model.duckAccount) }
    var forward by rememberSaveable { mutableStateOf<String?>(null) }
    var note by rememberSaveable { mutableStateOf("") }
    var picking by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val work = rememberCoroutineScope()
    val account = accounts.firstOrNull { it.id == chosen } ?: accounts.firstOrNull()

    Sheet("生成 Duck 地址", { if (!busy) onDismiss() }) {
        if (account == null) {
            Label("还没有可用的 Duck 账号。请先在网页版添加，之后就能在这里生成地址。", 15, Modifier.padding(vertical = 12.dp), palette.text2, lines = 4)
            BigButton("知道了", onClick = onDismiss)
            return@Sheet
        }
        if (accounts.size > 1) {
            FieldLabel("使用的账号")
            Segments(accounts.map { it.id to it.label }, account.id) { chosen = it }
        }
        FieldLabel("转发到")
        PickField(forward ?: "不指定") { picking = true }
        FieldLabel("备注")
        Field(note, { if (it.length <= 300) note = it }, "例如注册用途")
        error?.let { Label(it, 14, Modifier.padding(top = 12.dp), palette.danger, lines = 4) }
        BigButton("生成并复制", Modifier.padding(top = 22.dp), busy = busy) {
            work.launch {
                busy = true
                error = model.createDuck(account.id, forward, note)
                busy = false
                if (error == null) onDismiss()
            }
        }
    }
    if (picking) {
        MailboxSheet("转发到哪个邮箱", "不指定", model.mailboxes, onDismiss = { picking = false }) {
            forward = it?.email
            picking = false
        }
    }
}

@Composable
private fun FieldLabel(text: String) = Label(text, 14, Modifier.padding(start = 2.dp, top = 14.dp, bottom = 8.dp), palette.text2)

@Composable
fun Segments(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) = Row(
    Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(17.dp)).background(palette.field).padding(5.dp)
        .then(if (options.size > 3) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
) {
    options.forEach { (value, text) ->
        val on = value == selected
        val shape = RoundedCornerShape(13.dp)
        Box(
            (if (options.size > 3) Modifier else Modifier.weight(1f)).height(44.dp)
                .then(if (on && !palette.dark) Modifier.shadow(2.dp, shape) else Modifier).clip(shape)
                .background(if (!on) Color.Transparent else if (palette.dark) Color(0xFF3A3D44) else Color.White)
                .clickable(role = Role.RadioButton) { onSelect(value) }.padding(horizontal = 14.dp),
            Alignment.Center,
        ) { Label(text, 15, color = if (on) palette.text else palette.text2, weight = if (on) FontWeight.SemiBold else FontWeight.Normal) }
    }
}

/** 选择邮箱；邮箱较多时可以搜索。选中第一项时回传 null。 */
@Composable
fun MailboxSheet(title: String, none: String, mailboxes: List<Mailbox>, onDismiss: () -> Unit, onPick: (Mailbox?) -> Unit) = Sheet(title, onDismiss) {
    var keyword by remember { mutableStateOf("") }
    val shown = mailboxes.filter { keyword.isBlank() || it.email.contains(keyword.trim(), ignoreCase = true) }
    if (mailboxes.size > 8) Field(keyword, { keyword = it }, "搜索邮箱", Modifier.padding(bottom = 8.dp), leading = Glyph.Search)
    LazyColumn(Modifier.heightIn(max = 440.dp)) {
        if (keyword.isBlank()) item { PickRow(none, null) { onPick(null) } }
        items(shown, key = { "${it.connectionId}:${it.email}" }) { PickRow(it.email, if (it.connectionId == app.clawemail.data.MAILPIT) "Mailpit" else "Claw") { onPick(it) } }
        if (shown.isEmpty()) item { EmptyState("没有找到邮箱") }
    }
}

@Composable
private fun PickRow(text: String, source: String?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Label(text, 16, Modifier.weight(1f))
    if (source != null) Label(source, 13, color = palette.text3)
}
