package app.clawemail.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clawemail.AppModel
import app.clawemail.HomeState
import app.clawemail.Tab
import app.clawemail.data.Mail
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

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(model: AppModel, list: LazyListState, onPickMailbox: () -> Unit, onSearch: () -> Unit, onDelete: (Mail) -> Unit) {
    val home = model.home
    fun copyCode(mail: Mail) = model.copy(mail.code.orEmpty(), "已复制 ${mail.code}", secret = true)
    PullToRefreshBox(model.refreshing, model::pull, Modifier.fillMaxSize().statusBarsPadding()) {
        LazyColumn(Modifier.fillMaxSize(), list, PagePadding) {
            item(key = "top") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f, fill = false).height(46.dp).raised(CircleShape).clickable(role = Role.DropdownList, onClick = onPickMailbox)
                            .padding(start = 9.dp, end = 13.dp),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BrandMark(28.dp)
                        Label(model.scope?.email ?: "全部邮箱", 15, Modifier.weight(1f, fill = false))
                        Glyph(Glyph.Down, 18.dp, tint = palette.text3)
                    }
                    Spacer(Modifier.size(12.dp))
                    RoundButton(Glyph.Search, "搜索邮件", onClick = onSearch)
                }
            }
            item(key = "hello") { Hello(home) }
            when {
                !home.loaded && home.error != null -> item { EmptyState("暂时读不到邮件", home.error, "重试", model::reload) }
                !home.loaded -> item { Loading() }
                else -> {
                    if (home.error != null) item(key = "error") { Label(home.error, 14, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp), palette.danger, lines = 3) }
                    home.codes.firstOrNull()?.let { mail ->
                        item(key = "hero") { HeroCode(mail, onOpen = { model.open(mail.id) }) { copyCode(mail) } }
                    }
                    items(home.codes.drop(1), key = { "code-${it.id}" }) { mail ->
                        SmallCode(mail, onOpen = { model.open(mail.id) }) { copyCode(mail) }
                    }
                    if (home.unread.isNotEmpty()) {
                        item(key = "unread") {
                            SectionTitle("未读") {
                                TextAction("查看全部", palette.text3) {
                                    model.chooseFilter(AppModel.UNREAD)
                                    model.tab = Tab.INBOX
                                }
                            }
                        }
                        items(home.unread, key = { it.id }) { MailRow(it, { onDelete(it) }) { model.open(it.id) } }
                    }
                    if (home.earlier.isNotEmpty()) {
                        item(key = "earlier") {
                            SectionTitle("更早") {
                                TextAction("全部收件", palette.text3) {
                                    model.chooseFilter(AppModel.ALL)
                                    model.tab = Tab.INBOX
                                }
                            }
                        }
                        items(home.earlier, key = { it.id }) { MailRow(it, { onDelete(it) }) { model.open(it.id) } }
                    }
                    if (home.codes.isEmpty() && home.unread.isEmpty() && home.earlier.isEmpty()) {
                        item { EmptyState("还没有邮件", "收到新邮件后会显示在这里。") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hello(home: HomeState) = Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 18.dp)) {
    Label(greeting(LocalTime.now().hour), 31, weight = FontWeight.SemiBold)
    if (home.loaded) {
        val accent = palette.accent
        androidx.compose.material3.Text(
            buildAnnotatedString {
                if (home.codes.isNotEmpty()) {
                    withStyle(SpanStyle(color = accent)) { append("${home.codes.size} 个新验证码") }
                    append("，")
                }
                append(if (home.unreadTotal > 0) "${home.unreadTotal} 封未读" else "没有未读邮件")
            },
            Modifier.padding(top = 4.dp), color = palette.text2, fontSize = 16.sp,
        )
    }
}

@Composable
private fun HeroCode(mail: Mail, onOpen: () -> Unit, onCopy: () -> Unit) = Card(Modifier.padding(horizontal = 16.dp), 26.dp, 10.dp) {
    Column(Modifier.clickable(onClickLabel = "打开邮件", onClick = onOpen).padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(mail.sender)
            Column(Modifier.weight(1f)) {
                Label(mail.sender, 16, weight = FontWeight.SemiBold)
                Label("发给 ${mail.recipient}", 13, color = palette.text2)
            }
            Label(shortTime(mail.at), 13, Modifier.align(Alignment.Top), palette.text3)
        }
        BigCode(mail.code.orEmpty(), Modifier.padding(top = 12.dp, bottom = 14.dp))
    }
    CopyCodeButton(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp), onCopy)
}

@Composable
private fun SmallCode(mail: Mail, onOpen: () -> Unit, onCopy: () -> Unit) = Card(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp), 20.dp) {
    Row(
        Modifier.clickable(onClickLabel = "打开邮件", onClick = onOpen).heightIn(min = 58.dp).padding(start = 13.dp, end = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(mail.sender, 32.dp)
        Column(Modifier.weight(1f)) {
            Label(mail.sender, 15, weight = FontWeight.Medium)
            Label(shortTime(mail.at), 12, color = palette.text3)
        }
        Label(prettyCode(mail.code.orEmpty()), 19, weight = FontWeight.Medium)
        Box(Modifier.size(46.dp).clickable(role = Role.Button, onClick = onCopy), Alignment.Center) {
            Glyph(Glyph.Copy, 19.dp, "复制验证码 ${mail.code}", palette.accent)
        }
    }
}
