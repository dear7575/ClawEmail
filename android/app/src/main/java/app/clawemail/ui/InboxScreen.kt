package app.clawemail.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.clawemail.AppModel
import app.clawemail.FilterKind
import app.clawemail.data.Mail
import app.clawemail.data.dayLabel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    model: AppModel,
    list: LazyListState,
    searching: Boolean,
    onSearch: () -> Unit,
    onStopSearch: () -> Unit,
    onDelete: (Mail) -> Unit,
) {
    val state = model.inbox
    val days = remember(state.items) { state.items.groupBy { dayLabel(it.at) } }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TitleOrSearch("收件", "搜索主题、发件人或内容", searching, model.keyword, onSearch, onStopSearch, model::search)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            model.scope?.let { Chip("${it.email}  ×", selected = false) { model.chooseScope(null) } }
            model.filters.forEach { filter ->
                Chip(filter.label, filter == model.filter, if (filter.kind == FilterKind.UNREAD) model.home.unreadTotal.takeIf { it > 0 } else null) {
                    model.chooseFilter(filter)
                }
            }
        }
        LaunchedEffect(model.filter, model.scope, model.keyword) { list.scrollToItem(0) }
        OnListEnd(list) { model.moreInbox() }
        PullToRefreshBox(model.refreshing, model::pull, Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize(), list, PagePadding) {
                if (state.error != null) item { EmptyState("没能读取邮件", state.error, "重试") { model.loadInbox(reset = state.items.isEmpty()) } }
                days.forEach { (day, mails) ->
                    item(key = day) { SectionTitle(day) }
                    items(mails, key = { it.id }) { MailRow(it, { onDelete(it) }) { model.open(it.id) } }
                }
                when {
                    state.loading || state.hasMore -> item(key = "loading") { Loading() }
                    state.items.isEmpty() && state.error == null -> item {
                        when {
                            model.keyword.isNotBlank() -> EmptyState("没有找到相关邮件", "换个关键词试试。")
                            model.filter.kind == FilterKind.UNREAD -> EmptyState("没有未读邮件")
                            model.filter.kind == FilterKind.CODE -> EmptyState("最近没有验证码", "这里只查看最近 ${AppModel.CODE_SCAN} 封邮件。")
                            else -> EmptyState("还没有邮件", "收到新邮件后会显示在这里。")
                        }
                    }
                }
            }
        }
    }
}

/** 页面标题，点搜索后变成输入框。 */
@Composable
fun TitleOrSearch(
    title: String,
    placeholder: String,
    searching: Boolean,
    keyword: String,
    onSearch: () -> Unit,
    onStop: () -> Unit,
    onChange: (String) -> Unit,
) = Row(
    Modifier.fillMaxWidth().heightIn(min = 66.dp).padding(start = 20.dp, end = 18.dp),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (searching) {
        val focus = remember { FocusRequester() }
        val manager = LocalFocusManager.current
        LaunchedEffect(Unit) { focus.requestFocus() }
        Field(
            keyword, onChange, placeholder, Modifier.weight(1f).focusRequester(focus), minHeight = 46.dp, leading = Glyph.Search,
            keyboard = KeyboardOptions(imeAction = ImeAction.Search), actions = KeyboardActions(onSearch = { manager.clearFocus() }),
        )
        RoundButton(Glyph.Close, "结束搜索", onClick = onStop)
    } else {
        Label(title, 28, Modifier.weight(1f), weight = FontWeight.SemiBold)
        RoundButton(Glyph.Search, "搜索", onClick = onSearch)
    }
}

/** 快滑到底时加载下一页。 */
@Composable
fun OnListEnd(list: LazyListState, onEnd: () -> Unit) {
    val latest by androidx.compose.runtime.rememberUpdatedState(onEnd)
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.let { info -> info.totalItemsCount to (info.visibleItemsInfo.lastOrNull()?.index ?: 0) } }
            .distinctUntilChanged()
            .filter { (total, last) -> total > 0 && last >= total - 8 }
            .collect { latest() }
    }
}
