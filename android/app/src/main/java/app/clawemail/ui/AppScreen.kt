package app.clawemail.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.clawemail.AppModel
import app.clawemail.Tab
import app.clawemail.data.Mail
import kotlinx.coroutines.launch

/** 系统授权情况，每次回到 App 时更新。 */
@Immutable
data class SystemState(
    val notificationsAllowed: Boolean = true,
    val backgroundAllowed: Boolean = true,
    val canLock: Boolean = true,
)

@Composable
fun AppScreen(
    model: AppModel,
    system: SystemState,
    theme: String,
    onTheme: (String) -> Unit,
    onUnlock: () -> Unit,
    onFingerprint: (Boolean, () -> Unit) -> Unit,
    onLightIcon: (Boolean) -> Unit,
    onAllowNotifications: () -> Unit,
    onAllowBackground: () -> Unit,
) {
    Surface(Modifier.fillMaxSize(), color = palette.page, contentColor = palette.text) {
        Box(Modifier.fillMaxSize()) {
            when {
                model.session == null -> LoginScreen(model)
                model.locked -> LockScreen(onUnlock)
                else -> Main(model) {
                    MoreScreen(model, system, theme, onTheme, onFingerprint, onLightIcon, onAllowNotifications, onAllowBackground)
                }
            }
            Toast(model.toast)
        }
    }
}

@Composable
private fun LockScreen(onUnlock: () -> Unit) = Column(
    Modifier.fillMaxSize().padding(40.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterVertically),
) {
    BrandMark(84.dp)
    Label("ClawEmail 已锁定", 20, weight = FontWeight.Medium)
    BigButton("解锁", Modifier.widthIn(max = 220.dp), onClick = onUnlock)
}

@Composable
private fun Main(model: AppModel, more: @Composable () -> Unit) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Mail?>(null) }
    val homeList = rememberLazyListState()
    val inboxList = rememberLazyListState()
    val duckList = rememberLazyListState()
    val work = rememberCoroutineScope()

    fun stopSearch() {
        searching = false
        if (model.keyword.isNotEmpty()) model.search("")
    }

    BackHandler(model.tab != Tab.HOME) { model.tab = Tab.HOME }
    BackHandler(searching && model.tab == Tab.INBOX) { stopSearch() }

    val covered = model.detail != null
    Box(Modifier.fillMaxSize().then(if (covered) Modifier.clearAndSetSemantics {} else Modifier)) {
        when (model.tab) {
            Tab.HOME -> HomeScreen(
                model, homeList,
                onPickMailbox = { picking = true },
                onSearch = {
                    searching = true
                    model.tab = Tab.INBOX
                },
                onDelete = { deleting = it },
            )
            Tab.INBOX -> InboxScreen(
                model, inboxList, searching,
                onSearch = { searching = true },
                onStopSearch = ::stopSearch,
                onDelete = { deleting = it },
            )
            Tab.DUCK -> DuckScreen(model, duckList)
            Tab.MORE -> more()
        }
        NavBar(
            current = model.tab,
            onSelect = {
                when {
                    it == Tab.DUCK -> model.openDuck()
                    it == model.tab -> work.launch {
                        when (it) {
                            Tab.HOME -> homeList.animateScrollToItem(0)
                            Tab.INBOX -> inboxList.animateScrollToItem(0)
                            else -> Unit
                        }
                    }
                    else -> model.tab = it
                }
            },
            onCreate = {
                model.loadDuckAccounts()
                creating = true
            },
        )
    }

    // 关闭动画期间仍显示刚才那封邮件。
    var last by remember { mutableStateOf(model.detail) }
    if (model.detail != null) last = model.detail
    AnimatedVisibility(
        visible = covered,
        enter = slideInHorizontally { it / 4 } + fadeIn(),
        exit = slideOutHorizontally { it / 4 } + fadeOut(),
    ) {
        last?.let { state -> DetailScreen(model, state, onDelete = { deleting = it }) }
    }
    BackHandler(covered) { model.closeDetail() }

    if (creating) CreateDuckSheet(model) { creating = false }
    if (picking) {
        MailboxSheet("查看哪个邮箱", "全部邮箱", model.mailboxes, onDismiss = { picking = false }) {
            model.chooseScope(it)
            picking = false
        }
    }
    deleting?.let { mail ->
        ConfirmDialog(
            title = "删除这封邮件？",
            message = "“${mail.subject}”会从邮箱服务器上一起删除，无法恢复。",
            action = "删除",
            onDismiss = { deleting = null },
        ) { model.delete(mail.id) }
    }
}

/** 需要确认的操作；[onConfirm] 返回 null 表示成功，否则显示失败原因。 */
@Composable
fun ConfirmDialog(title: String, message: String, action: String, onDismiss: () -> Unit, onConfirm: suspend () -> String?) {
    val work = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = palette.sheet,
        title = { Label(title, 20, weight = FontWeight.SemiBold, lines = 2) },
        text = { Label(error ?: message, 15, color = if (error != null) palette.danger else palette.text2, lines = 6) },
        dismissButton = { TextAction("取消", palette.text2) { if (!busy) onDismiss() } },
        confirmButton = {
            TextAction(if (busy) "请稍候" else action, palette.danger) {
                if (!busy) work.launch {
                    busy = true
                    error = onConfirm()
                    busy = false
                    if (error == null) onDismiss()
                }
            }
        },
    )
}

/** 让列表内容在底部栏后面渐隐。 */
@Composable
fun BoxScope.BottomFade() {
    val page = palette.page
    Box(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().height(120.dp)
            .background(Brush.verticalGradient(0f to page.copy(alpha = 0f), 0.6f to page))
    )
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(page).navigationBarsPadding())
}

@Composable
private fun BoxScope.NavBar(current: Tab, onSelect: (Tab) -> Unit, onCreate: () -> Unit) {
    val colors = palette
    BottomFade()
    Row(
        Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 18.dp, end = 18.dp, bottom = 14.dp).widthIn(max = 460.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).height(62.dp).raised(CircleShape, colors.bar, 10.dp).padding(6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            listOf(
                Triple(Tab.HOME, Glyph.Home, "首页"), Triple(Tab.INBOX, Glyph.Inbox, "收件"),
                Triple(Tab.DUCK, Glyph.Shield, "Duck"), Triple(Tab.MORE, Glyph.More, "更多"),
            ).forEach { (tab, icon, name) ->
                val on = tab == current
                val tint = if (on) colors.navOnText else colors.text2
                Row(
                    Modifier.height(50.dp).widthIn(min = 54.dp).clip(CircleShape).background(if (on) colors.navOn else Color.Transparent)
                        .clickable(role = Role.Tab) { onSelect(tab) }.semantics { selected = on }.padding(horizontal = if (on) 18.dp else 0.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(icon, 22.dp, if (on) null else name, tint)
                    if (on) Label(name, 15, color = tint, weight = FontWeight.SemiBold)
                }
            }
        }
        Box(
            Modifier.size(62.dp).raised(CircleShape, if (colors.dark) colors.text else colors.card, 10.dp).clickable(role = Role.Button, onClick = onCreate),
            contentAlignment = Alignment.Center,
        ) { Glyph(Glyph.Plus, 24.dp, "生成 Duck 地址", if (colors.dark) colors.page else colors.text) }
    }
}
