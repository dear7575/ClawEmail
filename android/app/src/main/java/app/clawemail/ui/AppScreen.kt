package app.clawemail.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.indication
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clawemail.AppModel
import app.clawemail.SettingsPage
import app.clawemail.Tab
import app.clawemail.data.Mail
import app.clawemail.data.prettyCode
import app.clawemail.data.shortTime
import app.clawemail.notify.Push
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch

/** 系统授权情况，每次回到 App 时更新。 */
@Immutable
data class SystemState(
    val notificationsAllowed: Boolean = true,
    val backgroundAllowed: Boolean = true,
    val canLock: Boolean = true,
    val islandSupported: Boolean = true,
    val islandAllowed: Boolean = true,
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
    onAllowIsland: () -> Unit,
) {
    val openRow = remember { mutableStateOf<Any?>(null) }
    CompositionLocalProvider(LocalFeelOn provides model.feelOn, LocalOpenRow provides openRow) {
        Surface(Modifier.fillMaxSize(), color = palette.page, contentColor = palette.text) {
            Box(Modifier.fillMaxSize()) {
                when {
                    model.session == null -> LoginScreen(model)
                    model.locked -> LockScreen(onUnlock)
                    else -> Main(model, system) {
                        SettingsScreen(model, system, theme, onTheme, onFingerprint, onLightIcon, onAllowNotifications, onAllowBackground, onAllowIsland)
                    }
                }
                Toast(model.toast)
            }
        }
    }
}

@Composable
private fun LockScreen(onUnlock: () -> Unit) = Column(
    Modifier.fillMaxSize().padding(40.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
) {
    BrandMark(72.dp)
    Label("ClawEmail 已锁定", Type.title)
    AppButton("解锁", Modifier.widthIn(min = 160.dp), ButtonKind.SOLID, onClick = onUnlock)
}

private enum class Creating { MENU, MAIL, DUCK, MAILBOX }

@Composable
private fun Main(model: AppModel, system: SystemState, settings: @Composable () -> Unit) {
    var creating by rememberSaveable { mutableStateOf<Creating?>(null) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Mail?>(null) }
    val lists = remember { Tab.entries.associateWith { LazyListState() } }
    val list = lists.getValue(model.tab)
    val work = rememberCoroutineScope()

    // 换了查看范围就回到顶部；只切换页面时保留原来的位置。
    LaunchedEffect(model.scope) { lists.getValue(Tab.HOME).requestScrollToItem(0) }
    LaunchedEffect(model.scope, model.filter, model.keyword) { lists.getValue(Tab.INBOX).requestScrollToItem(0) }
    LaunchedEffect(model.duckAccount, model.duckKeyword) { lists.getValue(Tab.DUCK).requestScrollToItem(0) }

    fun stopSearch() {
        searching = false
        if (model.keyword.isNotEmpty()) model.search("")
        if (model.duckKeyword.isNotEmpty()) model.searchDuck("")
    }

    fun show(tab: Tab) {
        if (searching) stopSearch()
        if (tab == Tab.DUCK) model.openDuck() else model.tab = tab
    }

    BackHandler(model.tab != Tab.HOME) { show(Tab.HOME) }
    BackHandler(searching) { stopSearch() }

    val reading = model.detail != null
    val setting = model.settings != null
    val detailPush = rememberPush(reading)
    val settingsPush = rememberPush(setting)
    val glass = rememberHazeState()

    CompositionLocalProvider(LocalGlass provides glass) {
        Box(Modifier.fillMaxSize().beneath(detailPush, settingsPush).then(if (reading || setting) Modifier.clearAndSetSemantics {} else Modifier)) {
            // 顶栏浮在内容上面，内容从顶栏高度以下开始。
            val density = LocalDensity.current
            val status = WindowInsets.statusBars.getTop(density)
            var measured by remember { mutableIntStateOf(0) }
            val top = with(density) { if (measured > 0) measured.toDp() else status.toDp() + BAR_HEIGHT }
            PageEnter(model.tab, Modifier.fillMaxSize().behindGlass().background(palette.page)) {
                CloseRowOnScroll(list)
                when (model.tab) {
                    Tab.HOME -> HomeScreen(model, list, top, onPickMailbox = { picking = true }, onDelete = { deleting = it })
                    Tab.INBOX -> InboxScreen(model, list, top, onDelete = { deleting = it })
                    Tab.DUCK -> DuckScreen(model, list, top)
                }
            }
            val filters = model.tab == Tab.INBOX
            Box(Modifier.fillMaxWidth().onSizeChanged { measured = it.height }) {
                BarVeil(list.canScrollBackward || searching, fade = !filters && !searching)
                Column(Modifier.fillMaxWidth().statusBarsPadding().pointerInput(Unit) { detectTapGestures {} }) {
                    if (searching) SearchBar(model, ::stopSearch) { managing = true } else TopBar(model, system, { picking = true }, { managing = true }) {
                        if (model.tab == Tab.HOME) model.tab = Tab.INBOX
                        searching = true
                    }
                    if (filters) FilterChips(model)
                }
            }
            if (!searching) {
                NavBar(
                    current = model.tab,
                    onSelect = { if (it != model.tab) show(it) else work.launch { list.animateScrollToItem(0) } },
                    onCreate = {
                        model.loadDuckAccounts()
                        creating = if (model.tab == Tab.DUCK) Creating.DUCK else Creating.MENU
                    },
                )
                val home = lists.getValue(Tab.HOME)
                val passed by remember { derivedStateOf { home.firstVisibleItemIndex > 0 && home.layoutInfo.visibleItemsInfo.none { it.key == "hero" } } }
                FloatingCode(
                    model.home.codes.firstOrNull()?.takeIf { passed && model.tab == Tab.HOME },
                    onOpen = { model.open(it.id) },
                ) { model.copy(it.code.orEmpty(), "已复制 ${it.code}", secret = true) }
            }
        }
    }

    PushLayer(setting, settingsPush, { model.settings = null }, Modifier.beneath(detailPush).then(if (reading) Modifier.clearAndSetSemantics {} else Modifier)) { settings() }

    // 关闭动画期间仍显示刚才那封邮件。
    var last by remember { mutableStateOf(model.detail) }
    if (model.detail != null) last = model.detail
    PushLayer(reading, detailPush, model::closeDetail) {
        last?.let { state -> DetailScreen(model, state, onDelete = { deleting = it }) }
    }

    when (creating) {
        Creating.MENU -> CreateMenu({ creating = null }, { creating = Creating.MAIL }, { creating = Creating.DUCK }) { creating = Creating.MAILBOX }
        Creating.MAIL -> ComposeSheet(model) { creating = null }
        Creating.DUCK -> CreateDuckSheet(model) { creating = null }
        Creating.MAILBOX -> CreateMailboxSheet(model) { creating = null }
        null -> Unit
    }
    if (managing) InboxMenu(model) { managing = false }
    if (picking) ScopeSheet(model) { picking = false }
    deleting?.let { mail ->
        ConfirmDialog(
            title = "删除这封邮件？",
            message = "“${mail.subject}”会从邮箱服务器上一起删除，无法恢复。",
            action = "删除",
            onDismiss = { deleting = null },
        ) { model.delete(mail.id) }
    }
}

/** 头像进入设置，旁边切换查看范围，右侧是未读和搜索。 */
@Composable
private fun TopBar(model: AppModel, system: SystemState, onPick: () -> Unit, onMore: () -> Unit, onSearch: () -> Unit) = Row(
    Modifier.fillMaxWidth().height(BAR_HEIGHT).padding(horizontal = 11.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val push by Push.state.collectAsState()
    val trouble = hasTrouble(model, system, push)
    val avatar = rememberPress(0.92f)
    Box(
        Modifier.size(48.dp).tap(avatar, shade = false) { model.settings = SettingsPage.MAIN }
            .semantics { contentDescription = if (trouble) "设置，有问题需要处理" else "设置" },
        Alignment.Center,
    ) {
        Box(avatar.shrink.size(38.dp)) {
            Box(Modifier.softShadow(4.dp, CircleShape).clip(CircleShape).indication(avatar.source, LocalIndication.current)) { BrandMark(38.dp) }
            if (trouble) Box(Modifier.align(Alignment.TopEnd).offset(1.dp, (-1).dp).size(11.dp).clip(CircleShape).background(palette.page).padding(2.dp).clip(CircleShape).background(palette.danger))
        }
    }
    Box(Modifier.weight(1f)) {
        val duck = model.tab == Tab.DUCK
        val text = if (duck) model.duckAccounts.firstOrNull { it.id == model.duckAccount }?.label ?: "全部账号" else model.scope?.email ?: "全部邮箱"
        val press = rememberPress()
        Row(
            press.shrink.height(38.dp).glass(CircleShape).tap(press, role = Role.DropdownList, onClick = onPick).padding(start = 11.dp, end = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(Glyph.Layers, 16.dp)
            Label(text, Type.buttonSmall.copy(fontSize = 14.5.sp), Modifier.weight(1f, fill = false))
            Glyph(Glyph.Down, 13.dp, tint = palette.text3)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        if (model.tab == Tab.HOME) {
            RoundButton(Glyph.Bell, "查看未读邮件", badge = model.home.unreadTotal) {
                model.chooseFilter(AppModel.UNREAD)
                model.tab = Tab.INBOX
            }
        }
        RoundButton(Glyph.Search, "搜索", onClick = onSearch)
        if (model.tab == Tab.INBOX) RoundButton(Glyph.More, "更多操作", onClick = onMore)
    }
}

@Composable
private fun SearchBar(model: AppModel, onStop: () -> Unit, onMore: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    val duck = model.tab == Tab.DUCK
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    Field(
        if (duck) model.duckKeyword else model.keyword, if (duck) model::searchDuck else model::search,
        if (duck) "搜索地址或备注" else "搜索主题、发件人或内容",
        Modifier.weight(1f).focusRequester(focus), minHeight = 42.dp, leading = Glyph.Search, clearable = true,
        keyboard = KeyboardOptions(imeAction = ImeAction.Search), actions = KeyboardActions(onSearch = { manager.clearFocus() }),
    )
    if (!duck && model.keyword.isNotBlank()) RoundButton(Glyph.More, "更多操作", onClick = onMore)
    TextAction("取消", palette.text, onClick = onStop)
}

/** 选择查看哪个邮箱或哪个 Duck 账号。 */
@Composable
private fun ScopeSheet(model: AppModel, onDismiss: () -> Unit) = if (model.tab == Tab.DUCK) {
    ChoiceSheet("Duck 账号", "全部账号", Glyph.Shield, model.duckAccounts.map { Choice(it.id, it.label, null) }, model.duckAccount, onDismiss) {
        model.chooseDuckAccount(it)
        onDismiss()
    }
} else {
    MailboxSheet("邮箱", "全部邮箱", model.mailboxes, model.scope, onDismiss) {
        model.chooseScope(it)
        onDismiss()
    }
}

/** 切换页面时新页面淡入，并从切换方向轻轻滑入；旧页面立即移除，不会在动画期间被误触。 */
@Composable
private fun PageEnter(tab: Tab, modifier: Modifier, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(tab) }
    var side by remember { mutableIntStateOf(1) }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(tab) {
        if (shown == tab) return@LaunchedEffect
        side = if (tab > shown) 1 else -1
        shown = tab
        progress.snapTo(0f)
        progress.animateTo(1f, tween(220, easing = FastOutSlowInEasing))
    }
    Box(modifier) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val value = if (shown == tab) progress.value else 0f
                alpha = value
                translationX = (1f - value) * size.width * 0.045f * side
            }
        ) { content() }
    }
}

/** 底部栏下沿到屏幕底边的距离：有手势条时让开手势条，没有时留 10dp。 */
@Composable
private fun Modifier.aboveEdge() = windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom).union(WindowInsets(bottom = 10.dp)))

/** 列表底部留白，最后一行可以滚到底部栏上方。 */
@Composable
fun dockSpace(): Dp = maxOf(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(), 10.dp) + 80.dp

/** 浮在内容上的底部栏；四周留有不响应的边，点偏时不会打开后面的邮件。 */
@Composable
fun BoxScope.Dock(content: @Composable RowScope.() -> Unit) {
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().pointerInput(Unit) { detectTapGestures {} }.aboveEdge().height(68.dp))
    Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().aboveEdge().padding(start = 16.dp, end = 16.dp, bottom = 2.dp).height(54.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun BoxScope.NavBar(current: Tab, onSelect: (Tab) -> Unit, onCreate: () -> Unit) {
    val colors = palette
    val vibrate = rememberFeel()
    val latest by rememberUpdatedState(current)
    val choose by rememberUpdatedState(onSelect)
    Dock {
        // 只放图标，各格等宽；切换时底色块滑到新位置。
        val place by animateFloatAsState(current.ordinal.toFloat(), spring(0.78f, 420f), label = "nav")
        Row(
            Modifier.weight(1f).fillMaxHeight().glass(CircleShape, 10.dp).padding(5.dp).drawBehind {
                val cell = Size(size.width / Tab.entries.size, size.height)
                val start = Offset(cell.width * place, 0f)
                val corner = CornerRadius(cell.height / 2)
                drawRoundRect(if (colors.dark) colors.raised.copy(alpha = 0.88f) else colors.field.copy(alpha = 0.92f), start, cell, corner)
                drawRoundRect(
                    Brush.verticalGradient(if (colors.dark) listOf(Color(0x2EFFFFFF), Color(0x0AFFFFFF)) else listOf(Color(0xBFFFFFFF), Color(0x12000000))),
                    start, cell, corner, style = Stroke(0.75.dp.toPx()),
                )
            }.scrub(Tab.entries.size, { latest.ordinal }) {
                vibrate(Feel.SLIDE)
                choose(Tab.entries[it])
            },
        ) {
            listOf(Triple(Tab.HOME, Glyph.Home, "首页"), Triple(Tab.INBOX, Glyph.Inbox, "收件"), Triple(Tab.DUCK, Glyph.Shield, "Duck")).forEach { (tab, icon, name) ->
                val on = tab == current
                val tint by animateColorAsState(if (on) colors.text else colors.text3, tween(180), label = "tint")
                val size by animateFloatAsState(if (on) 1.06f else 1f, spring(0.72f, 520f), label = "size")
                val press = rememberPress(0.9f)
                Box(
                    Modifier.weight(1f).fillMaxHeight().tap(press, Feel.TICK, role = Role.Tab, shade = false) { onSelect(tab) }.semantics { selected = on },
                    Alignment.Center,
                ) { Box(press.shrink.scale(size)) { Glyph(icon, 21.dp, name, tint) } }
            }
        }
        val press = rememberPress(0.91f)
        Box(press.shrink.size(54.dp).glass(CircleShape, 10.dp).tap(press, onClick = onCreate), Alignment.Center) { Glyph(Glyph.Plus, 22.dp, if (current == Tab.DUCK) "生成 Duck 地址" else "新建", colors.text) }
    }
}

/** 往下翻看不到验证码时，悬浮在底部栏上方的最新验证码。 */
@Composable
private fun BoxScope.FloatingCode(mail: Mail?, onOpen: (Mail) -> Unit, onCopy: (Mail) -> Unit) {
    var last by remember { mutableStateOf(mail) }
    if (mail != null) last = mail
    AnimatedVisibility(
        mail != null,
        Modifier.align(Alignment.BottomCenter).aboveEdge().padding(start = 12.dp, end = 12.dp, bottom = 64.dp),
        enter = fadeIn(tween(160)) + slideInVertically(spring(0.75f, 420f)) { it / 2 },
        exit = fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 2 },
    ) {
        val shown = last ?: return@AnimatedVisibility
        val press = rememberPress(0.97f)
        Row(
            press.shrink.fillMaxWidth().glass(RoundedCornerShape(30.dp), 10.dp, palette.accentDot.copy(alpha = 0.3f))
                .tap(press, label = "打开邮件") { onOpen(shown) }.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(shown.sender, 30.dp)
            Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
                Label(prettyCode(shown.code.orEmpty()), Type.row.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold).digits)
                Label("${shown.sender} · ${shortTime(shown.at)}", Type.facts, color = palette.text2)
            }
            AppButton("复制", compact = true, feel = Feel.DONE, description = "复制最新验证码") { onCopy(shown) }
        }
    }
}
