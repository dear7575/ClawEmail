package app.clawemail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clawemail.AppModel
import app.clawemail.Filter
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

@Composable
fun HomeScreen(model: AppModel, list: LazyListState, top: Dp, onPickMailbox: () -> Unit, onDelete: (Mail) -> Unit) {
    val home = model.home
    fun goInbox(filter: Filter) {
        model.chooseFilter(filter)
        model.tab = Tab.INBOX
    }
    PullList(model, list, top, if (home.codes.isEmpty()) 0.dp else 60.dp) {
        item(key = "hello") { Hello(home, model.scope?.email) }
        when {
            !home.loaded && home.error != null -> item { EmptyState("暂时读不到邮件", home.error, "重试", model::reload) }
            !home.loaded -> item { Loading() }
            else -> {
                if (home.error != null) item(key = "error") { Label(home.error, Type.facts, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), palette.danger, lines = 3) }
                if (home.codes.isNotEmpty()) {
                    item(key = "codes") { SectionBar("验证码", home.codes.size, 10.dp) }
                    itemsIndexed(home.codes, key = { index, mail -> if (index == 0) "hero" else "code-${mail.id}" }) { _, mail ->
                        CodeRow(mail, onOpen = { model.open(mail.id) }) { model.copy(mail.code.orEmpty(), "已复制 ${mail.code}", secret = true) }
                    }
                }
                if (model.quickMailboxes.size > 1) item(key = "mailboxes") { MailboxStrip(model, onPickMailbox) }
                if (home.unread.isNotEmpty()) {
                    item(key = "unread") { SectionBar("未读", home.unreadTotal, action = "查看全部") { goInbox(AppModel.UNREAD) } }
                    items(home.unread, key = { it.id }) { MailRow(it, { onDelete(it) }, Modifier.animateItem(), copyAction(model, it)) { model.open(it.id) } }
                }
                if (home.earlier.isNotEmpty()) {
                    item(key = "earlier") { SectionBar("更早", action = "全部收件") { goInbox(AppModel.ALL) } }
                    items(home.earlier, key = { it.id }) { MailRow(it, { onDelete(it) }, Modifier.animateItem(), copyAction(model, it)) { model.open(it.id) } }
                }
                if (home.codes.isEmpty() && home.unread.isEmpty() && home.earlier.isEmpty()) item { EmptyState("还没有邮件", "收到新邮件后会显示在这里。") }
            }
        }
    }
}

@Composable
private fun Hello(home: HomeState, scope: String?) = Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp)) {
    Label(scope ?: greeting(LocalTime.now().hour), Type.hello, Modifier.semantics { heading() })
    val strong = Type.facts.copy(fontWeight = FontWeight.Medium).digits
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        when {
            !home.loaded -> Label("正在读取", Type.facts, color = palette.text3)
            home.codes.isEmpty() && home.unreadTotal == 0 -> Label("没有未读邮件", Type.facts, color = palette.text3)
            else -> {
                if (home.codes.isNotEmpty()) Label("${home.codes.size} 个新验证码", strong)
                if (home.codes.isNotEmpty() && home.unreadTotal > 0) Label("·", Type.facts, color = palette.text3)
                if (home.unreadTotal > 0) Label("${home.unreadTotal} 封未读", if (home.codes.isEmpty()) strong else Type.facts.digits, color = if (home.codes.isEmpty()) palette.text else palette.text2)
            }
        }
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
        Box(Modifier.align(Alignment.TopEnd).offset(3.dp, (-3).dp).size(12.dp).clip(CircleShape).background(palette.page), Alignment.Center) { Dot(palette.accentDot, 8.dp) }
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

/** 横排的邮箱，点一下只看这个邮箱，再点一下恢复。 */
@Composable
private fun MailboxStrip(model: AppModel, onAll: () -> Unit) = Column {
    SectionBar("邮箱", model.mailboxes.size, 10.dp, "全部邮箱", onAll)
    LazyRow(contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items(model.quickMailboxes, key = { it.key }) { box ->
            val on = box.key == model.scope?.key
            val press = rememberPress(0.94f)
            Column(
                press.shrink.width(70.dp).tap(press, Feel.TICK, role = Role.Tab, shade = false) { model.chooseScope(if (on) null else box) }
                    .semantics(mergeDescendants = true) {
                        selected = on
                        contentDescription = box.email
                    }.padding(vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box {
                    Avatar(box.email, 54.dp)
                    if (on) Box(Modifier.align(Alignment.TopEnd).offset(5.dp, (-5).dp).size(20.dp).clip(CircleShape).background(palette.page).padding(2.dp).clip(CircleShape).background(palette.control), Alignment.Center) {
                        Glyph(Glyph.Check, 12.dp, tint = Color.White)
                    }
                }
                Label(
                    box.email.substringBefore('@'), Type.pill, Modifier.widthIn(max = 68.dp).clearAndSetSemantics {},
                    if (on) palette.text else palette.text2, align = TextAlign.Center,
                )
            }
        }
    }
}
