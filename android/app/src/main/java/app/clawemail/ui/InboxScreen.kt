package app.clawemail.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.clawemail.AppModel
import app.clawemail.FilterKind
import app.clawemail.data.Mail
import app.clawemail.data.dayLabel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

@Composable
fun InboxScreen(model: AppModel, list: LazyListState, top: Dp, onDelete: (Mail) -> Unit) {
    val state = model.inbox
    val days = remember(state.items) { state.items.groupBy { dayLabel(it.at) } }
    OnListEnd(list) { model.moreInbox() }
    PullList(model, list, top) {
        if (state.error != null) item { EmptyState("没能读取邮件", state.error, "重试") { model.loadInbox(reset = state.items.isEmpty()) } }
        days.entries.forEachIndexed { index, (day, mails) ->
            item(key = day) { SectionBar(day, top = if (index == 0) 10.dp else 18.dp) }
            items(mails, key = { it.id }) { MailRow(it, { onDelete(it) }, Modifier.animateItem(), copyAction(model, it)) { model.open(it.id) } }
        }
        when {
            // 首次加载和底部翻页分开标识，否则加载完后列表会跟着“加载中”一起跳到底部。
            state.items.isEmpty() && state.loading -> item(key = "first") { Loading() }
            state.loading || state.hasMore -> item(key = "more") { Loading() }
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

/** 固定在顶栏下方的筛选。 */
@Composable
fun FilterChips(model: AppModel, onPick: () -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    PickChip(model.scope?.email ?: "全部邮箱", onPick)
    model.filters.forEach { filter ->
        Chip(filter.label, filter == model.filter, if (filter.kind == FilterKind.UNREAD) model.scopeUnread.takeIf { it > 0 } else null) { model.chooseFilter(filter) }
    }
}

/** 有验证码的邮件可以右滑复制。 */
fun copyAction(model: AppModel, mail: Mail): (() -> Unit)? = mail.code?.let { code -> { model.copy(code, "已复制 $code", secret = true) } }

/** 可下拉刷新的列表，内容从顶栏下方开始；触发刷新时轻震一下。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullList(model: AppModel, list: LazyListState, top: Dp, extra: Dp = 0.dp, content: LazyListScope.() -> Unit) {
    val vibrate = rememberFeel()
    val pull = rememberPullToRefreshState()
    PullToRefreshBox(
        model.refreshing,
        {
            vibrate(Feel.TAP)
            model.pull()
        },
        Modifier.fillMaxSize(), pull,
        indicator = {
            PullToRefreshDefaults.Indicator(pull, model.refreshing, Modifier.align(Alignment.TopCenter).padding(top = top), containerColor = palette.raised, color = palette.text2)
        },
    ) { LazyColumn(Modifier.fillMaxSize(), list, PaddingValues(top = top, bottom = dockSpace(model.dockTabs.size > 1) + extra), content = content) }
}

/** 快滑到底时加载下一页。 */
@Composable
fun OnListEnd(list: LazyListState, onEnd: () -> Unit) {
    val latest by rememberUpdatedState(onEnd)
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.let { info -> info.totalItemsCount to (info.visibleItemsInfo.lastOrNull()?.index ?: 0) } }
            .distinctUntilChanged()
            .filter { (total, last) -> total > 0 && last >= total - 8 }
            .collect { latest() }
    }
}
