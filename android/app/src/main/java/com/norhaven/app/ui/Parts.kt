package com.norhaven.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.norhaven.app.Tab
import com.norhaven.app.data.Mail
import com.norhaven.app.data.prettyCode
import com.norhaven.app.data.shortTime
import dev.chrisbanes.haze.rememberHazeState
import java.time.Instant
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@Composable
fun Label(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = palette.text,
    lines: Int = 1,
    align: TextAlign? = null,
) = Text(text, modifier, color, maxLines = lines, overflow = TextOverflow.Ellipsis, textAlign = align, style = style)

/** 圆形图标按钮：看到的是 38dp，可点范围 48dp。 */
@Composable
fun RoundButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val press = rememberPress(0.92f)
    Box(
        modifier.size(48.dp).tap(press, enabled = enabled, shade = false, onClick = onClick).semantics { contentDescription = description },
        Alignment.Center,
    ) {
        Box(press.shrink.size(38.dp).alpha(if (enabled) 1f else 0.45f)) {
            Box(Modifier.fillMaxSize().glass(CircleShape).indication(press.source, LocalIndication.current), Alignment.Center) { Glyph(icon, 18.dp, tint = palette.text) }
        }
    }
}

/** 图标右上角的未读数。 */
@Composable
fun Badge(count: Int, modifier: Modifier) {
    val text = if (count > 99) "99+" else "$count"
    Box(
        modifier.offset(x = (5 + text.length * 3).dp, y = (-6).dp).clearAndSetSemantics {}
            .clip(CircleShape).background(palette.page).padding(1.5.dp).clip(CircleShape).background(palette.accentDot).padding(horizontal = 4.dp, vertical = 1.dp),
    ) { Label(text, Type.tag.copy(fontSize = 9.5.sp, lineHeight = 11.sp, fontWeight = FontWeight.Bold).digits, color = Color.White) }
}

enum class ButtonKind { PRIMARY, SOLID, DANGER, SUBTLE, PLAIN }

@Composable
fun AppButton(
    text: String,
    modifier: Modifier = Modifier,
    kind: ButtonKind = ButtonKind.PRIMARY,
    icon: ImageVector? = null,
    compact: Boolean = false,
    busy: Boolean = false,
    enabled: Boolean = true,
    feel: Feel = Feel.TAP,
    description: String? = null,
    onClick: () -> Unit,
) {
    val colors = palette
    val press = rememberPress(0.97f)
    val (back, front) = when (kind) {
        ButtonKind.PRIMARY -> colors.primary to colors.primaryText
        ButtonKind.SOLID -> colors.solid to colors.solidText
        ButtonKind.DANGER -> colors.dangerSoft to colors.danger
        ButtonKind.SUBTLE -> colors.field to colors.text
        // 直接放在页面上、不在卡片里的次要按钮。
        ButtonKind.PLAIN -> colors.raised to colors.text
    }
    Row(
        modifier.then(press.shrink).alpha(if (enabled) 1f else 0.45f).heightIn(min = if (compact) 32.dp else 44.dp)
            .clip(RoundedCornerShape(if (compact) 8.dp else 12.dp)).background(back)
            .then(if (kind == ButtonKind.DANGER || kind == ButtonKind.PLAIN) Modifier.border(0.5.dp, if (kind == ButtonKind.DANGER) colors.dangerLine else colors.line, RoundedCornerShape(if (compact) 8.dp else 12.dp)) else Modifier)
            .tap(press, feel, enabled && !busy, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)
            .padding(horizontal = if (compact) 11.dp else 16.dp, vertical = if (compact) 6.dp else 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(if (compact) 13.dp else 15.dp), front, 2.dp)
        else if (icon != null) Glyph(icon, if (compact) 15.dp else 18.dp, tint = front)
        Label(text, if (compact) Type.buttonSmall else Type.button, color = front)
    }
}

@Composable
fun BigCode(code: String, modifier: Modifier = Modifier) = Text(
    prettyCode(code),
    modifier.fillMaxWidth().semantics { contentDescription = "验证码 ${code.toList().joinToString(" ")}" },
    color = palette.text,
    textAlign = TextAlign.Center,
    maxLines = 1,
    style = Type.hello.copy(fontSize = if (code.length > 8) 28.sp else 38.sp, lineHeight = 46.sp, letterSpacing = 0.04.em).digits,
)

private val LightTints = listOf(
    0xFFE6F4EE to 0xFF1F7A57, 0xFFE9EFFC to 0xFF3A62C4, 0xFFF4EAFA to 0xFF8A45B5, 0xFFFCF2DF to 0xFF8F5B0C,
    0xFFFDEAE9 to 0xFFB83A35, 0xFFE6F3F7 to 0xFF1F6D84, 0xFFF1F1F2 to 0xFF55575D,
)
private val DarkTints = listOf(0xFF2F4A43, 0xFF2C3A55, 0xFF4A3357, 0xFF50402A, 0xFF51302F, 0xFF33424A, 0xFF3A3A40)

@Composable
fun Avatar(name: String, size: Dp = 38.dp) {
    val letter = name.firstOrNull(Char::isLetterOrDigit)?.uppercase() ?: "@"
    LetterTile(letter, name, size)
}

/** 写着字母的色块，颜色由 [seed] 决定。 */
@Composable
fun LetterTile(text: String, seed: String, size: Dp = 38.dp, dot: Color? = null) = Tile(Hue.entries[Math.floorMod(seed.hashCode(), Hue.entries.size)], size, dot) {
    val scale = if (text.length > 1) 0.37f else 0.42f
    Label(text, Type.row.copy(fontSize = (size.value * scale).sp, lineHeight = (size.value * 0.5f).sp), Modifier.clearAndSetSemantics {}, it)
}

/** 第 [index] 种配色的底色和字色。 */
@Composable
internal fun tintOf(index: Int): Pair<Color, Color> = if (palette.dark) Color(DarkTints[index]) to Color.White else LightTints[index].let { Color(it.first) to Color(it.second) }

/** 列表行：左右滑动露出 [right] 和 [left]，长按弹出 [menu]。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ActionRow(
    key: Any,
    right: SwipeAction?,
    left: SwipeAction?,
    menu: List<SwipeAction>,
    modifier: Modifier = Modifier,
    state: String? = null,
    clickLabel: String? = null,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = palette
    val vibrate = rememberFeel()
    var expanded by remember { mutableStateOf(false) }
    SwipeRow(key, right, left, modifier) { opened, close ->
        Box {
            Row(
                Modifier.fillMaxWidth()
                    .combinedClickable(
                        onClickLabel = clickLabel,
                        onLongClickLabel = "更多操作",
                        onLongClick = {
                            vibrate(Feel.HEAVY)
                            expanded = true
                        },
                    ) { if (opened) close() else onClick() }
                    .semantics(mergeDescendants = true) {
                        if (state != null) stateDescription = state
                        customActions = menu.map { CustomAccessibilityAction(it.text) { it.run(); true } }
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
            DropdownMenu(expanded, { expanded = false }, shape = RoundedCornerShape(14.dp), containerColor = colors.raised, border = BorderStroke(0.5.dp, colors.line), offset = DpOffset(66.dp, 0.dp)) {
                menu.forEach { action ->
                    val tint = if (action.back == colors.danger) colors.danger else colors.text
                    DropdownMenuItem(
                        { Label(action.text, Type.row.copy(fontSize = 14.5.sp), color = tint) },
                        leadingIcon = { Glyph(action.icon, 16.dp, tint = tint) },
                        onClick = {
                            expanded = false
                            vibrate(action.feel)
                            action.run()
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun MailRow(mail: Mail, onDelete: () -> Unit, modifier: Modifier = Modifier, onCopy: (() -> Unit)? = null, onClick: () -> Unit) =
    MailRow(mail.id, mail.sender, mail.subject, mail.code, mail.at, mail.unread, onDelete, modifier, onCopy, onClick)

@Composable
fun MailRow(id: Any, sender: String, subject: String, code: String?, at: Instant?, unread: Boolean, onDelete: () -> Unit, modifier: Modifier = Modifier, onCopy: (() -> Unit)? = null, onClick: () -> Unit) {
    val colors = palette
    val copy = onCopy?.let { SwipeAction(Glyph.Copy, "复制", colors.control, Color.White, Feel.DONE, it) }
    val delete = SwipeAction(Glyph.Trash, "删除", colors.danger, Color.White, Feel.HEAVY, onDelete)
    val menu = listOfNotNull(onCopy?.let { SwipeAction(Glyph.Copy, "复制验证码", colors.control, Color.White, Feel.DONE, it) }, delete)
    ActionRow(id, copy, delete, menu, modifier, if (unread) "未读" else null, onClick = onClick) {
        Avatar(sender, 34.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Label(sender, if (unread) Type.row.copy(fontWeight = FontWeight.SemiBold) else Type.row)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(subject, Type.facts, Modifier.weight(1f), if (unread) colors.text2 else colors.text3)
                if (code != null) CodeTag(code)
            }
        }
        Stamp(shortTime(at), unread)
    }
}

@Composable
fun Dot(color: Color, size: Dp = 7.dp) = Box(Modifier.size(size).clip(CircleShape).background(color))

@Composable
fun CodeTag(code: String) = Label(
    prettyCode(code), Type.pill.copy(fontWeight = FontWeight.SemiBold).digits,
    Modifier.clip(RoundedCornerShape(6.dp)).background(palette.accentSoft).padding(horizontal = 6.dp, vertical = 1.dp),
    palette.accent,
)

/** 列表分组标题；[action] 为右侧的小按钮。 */
@Composable
fun SectionBar(text: String, count: Int? = null, top: Dp = 18.dp, action: String? = null, onAction: () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = top, bottom = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Label(text, Type.group, Modifier.semantics { heading() }, palette.text2)
    if (count != null) Label("$count", Type.facts.digits, color = palette.faint)
    Spacer(Modifier.weight(1f))
    if (action != null) {
        val press = rememberPress()
        Label(
            action, Type.pill,
            press.shrink.clip(CircleShape).background(palette.field).tap(press, onClick = onAction).padding(horizontal = 9.dp, vertical = 3.dp),
            palette.text3,
        )
    }
}

@Composable
fun Chip(text: String, selected: Boolean, count: Int? = null, fill: Color = palette.field, onClick: () -> Unit) {
    val colors = palette
    val press = rememberPress(0.94f)
    val back by animateColorAsState(if (selected) colors.solid else fill, tween(140), label = "chip")
    Row(
        press.shrink.heightIn(min = 28.dp).clip(CircleShape).background(back).tap(press, Feel.TICK, role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }.padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(text, Type.pill, color = if (selected) colors.solidText else colors.text2)
        if (count != null) Label("$count", Type.tag.digits, color = if (selected) colors.solidText.copy(alpha = 0.78f) else colors.text3)
    }
}

/** 筛选行最前面的范围选择，点开后从列表里选。 */
@Composable
fun PickChip(text: String, onClick: () -> Unit) {
    val press = rememberPress(0.94f)
    Row(
        press.shrink.heightIn(min = 28.dp).widthIn(max = 220.dp).clip(CircleShape).background(palette.primary).tap(press, role = Role.DropdownList, onClick = onClick).padding(start = 12.dp, end = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(text, Type.pill, Modifier.weight(1f, fill = false), palette.primaryText)
        Glyph(Glyph.Down, 12.dp, tint = palette.primaryText)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, radius: Dp = 15.dp, padding: PaddingValues = PaddingValues(), fill: Color = palette.card, ring: Color? = null, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().raised(RoundedCornerShape(radius), fill, ring).padding(padding), content = content)

/** 设置分组：标题在卡片外上方，补充说明在卡片外下方。 */
@Composable
fun Group(title: String? = null, note: String? = null, padding: PaddingValues = PaddingValues(), content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth()) {
    if (title != null) Label(title, Type.section, Modifier.padding(start = 6.dp, end = 6.dp, bottom = 7.dp).semantics { heading() }, palette.text3)
    Card(padding = padding, content = content)
    if (note != null) Label(note, Type.facts, Modifier.padding(start = 8.dp, end = 8.dp, top = 7.dp), palette.text3, lines = 6)
}

/** 右侧的箭头：进入下一级，或跳到系统设置、浏览器。 */
enum class Go { NEXT, OUTSIDE }

/** 设置项：图标、标题，右侧为当前值。[dot] 在值前显示状态圆点。 */
@Composable
fun SettingRow(
    title: String,
    icon: ImageVector? = null,
    note: String? = null,
    noteColor: Color? = null,
    value: String? = null,
    valueColor: Color = palette.text2,
    dot: Color? = null,
    go: Go? = null,
    tint: Color? = null,
    enabled: Boolean = true,
    feel: Feel = Feel.TAP,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) = Row(
    Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f)
        .then(if (onClick != null) Modifier.tap(feel = feel, enabled = enabled, role = null, onClick = onClick) else Modifier)
        .padding(horizontal = 14.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (leading != null || icon != null) Box(Modifier.widthIn(min = 24.dp), Alignment.Center) { if (leading != null) leading() else Glyph(icon!!, 20.dp, tint = tint ?: palette.icon) }
    // 右侧的值较短时完整显示，过长时最多占一半多一点。
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Label(title, Type.row, color = tint ?: palette.text)
        if (note != null) Label(note, Type.facts, color = noteColor ?: palette.text3, lines = 3)
    }
    if (dot != null || value != null || trailing != null) {
        Row(Modifier.widthIn(max = 200.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            if (dot != null) Dot(dot)
            trailing?.invoke()
            if (value != null) Label(value, Type.value.digits, color = valueColor)
        }
    }
    when (go) {
        Go.NEXT -> Glyph(Glyph.Forward, 16.dp, tint = palette.faint)
        Go.OUTSIDE -> Glyph(Glyph.Outside, 15.dp, tint = palette.faint)
        null -> Unit
    }
}

/** 开关行，点整行都能切换。 */
@Composable
fun SwitchRow(title: String, checked: Boolean, icon: ImageVector? = null, note: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val vibrate = rememberFeel()
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.45f)
            .toggleable(checked, source, LocalIndication.current, enabled, Role.Switch) {
                vibrate(if (it) Feel.ON else Feel.OFF)
                onChange(it)
            }.padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Box(Modifier.width(24.dp), Alignment.Center) { Glyph(icon, 20.dp, tint = palette.icon) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Label(title, Type.row, lines = 2)
            if (note != null) Label(note, Type.facts, color = palette.text3, lines = 3)
        }
        SquareSwitch(checked, source)
    }
}

/** 圆角方形开关，按住时滑块变宽。 */
@Composable
internal fun SquareSwitch(checked: Boolean, source: InteractionSource) {
    val colors = palette
    val held by source.collectIsPressedAsState()
    val place by animateFloatAsState(if (checked) 1f else 0f, spring(0.68f, 460f), label = "switch")
    val width by animateDpAsState(if (held) 28.dp else 22.dp, spring(0.78f, 560f), label = "thumb")
    val on = place.coerceIn(0f, 1f)
    val thumb = RoundedCornerShape(7.dp)
    Box(Modifier.size(42.dp, 26.dp).clip(RoundedCornerShape(9.dp)).background(lerp(colors.track, colors.switchOn, on)).padding(2.dp)) {
        Box(Modifier.offset { IntOffset(((38.dp - width) * on).roundToPx(), 0) }.size(width, 22.dp).softShadow(1.5.dp, thumb, 0.08f, 0.22f).clip(thumb).background(Color.White))
    }
}

/** 从文字左侧开始的细分隔线。 */
@Composable
fun Divider(start: Dp = 48.dp) = Box(Modifier.fillMaxWidth().padding(start = start).height(0.5.dp).background(palette.hairline))

/** 选项不多时使用的分段控件；选中块先伸出前缘，再收回后缘。 */
@Composable
fun Segments(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) = Box(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(11.dp)).background(palette.field).padding(2.dp)
) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(32.dp)) {
        val cell = constraints.maxWidth.toFloat() / options.size
        val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
        val ease = CubicBezierEasing(0.25f, 0.9f, 0.3f, 1f)
        var before by remember { mutableIntStateOf(index) }
        val right = index >= before
        val start by animateFloatAsState(cell * index, tween(if (right) 225 else 155, easing = ease), label = "start")
        val end by animateFloatAsState(cell * (index + 1), tween(if (right) 155 else 225, easing = ease), label = "end") { before = index }
        Box(Modifier.offset { IntOffset(start.roundToInt(), 0) }.width(with(LocalDensity.current) { (end - start).coerceAtLeast(0f).toDp() }).fillMaxHeight().raised(RoundedCornerShape(9.dp), palette.raised))
        Row(Modifier.fillMaxSize()) {
            options.forEach { (value, text) ->
                val on = value == selected
                Box(
                    Modifier.weight(1f).fillMaxHeight().tap(feel = Feel.TICK, role = Role.RadioButton, shade = false) { onSelect(value) }.semantics { this.selected = on }.padding(horizontal = 8.dp),
                    Alignment.Center,
                ) { Label(text, if (on) Type.buttonSmall.copy(fontWeight = FontWeight.SemiBold) else Type.buttonSmall, color = if (on) palette.text else palette.text2) }
            }
        }
    }
}

@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
    visual: VisualTransformation = VisualTransformation.None,
    singleLine: Boolean = true,
    minHeight: Dp = 44.dp,
    leading: ImageVector? = null,
    clearable: Boolean = false,
    suffix: String? = null,
    enabled: Boolean = true,
    style: TextStyle = Type.body,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = palette
    var focused by remember { mutableStateOf(false) }
    val line by animateColorAsState(if (focused) colors.control.copy(alpha = 0.55f) else colors.line, tween(140), label = "field")
    val shape = RoundedCornerShape(12.dp)
    BasicTextField(
        value, onChange, modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).onFocusChanged { focused = it.isFocused }.semantics { contentDescription = placeholder },
        enabled = enabled,
        textStyle = style.copy(color = colors.text),
        cursorBrush = SolidColor(colors.control),
        keyboardOptions = keyboard, keyboardActions = actions, visualTransformation = visual, singleLine = singleLine,
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = minHeight).clip(shape).background(colors.field).border(if (focused) 1.dp else 0.5.dp, line, shape).padding(horizontal = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
            ) {
                if (leading != null) Glyph(leading, 18.dp, tint = colors.text3)
                Box(Modifier.weight(1f).padding(vertical = if (singleLine) 0.dp else 11.dp)) {
                    if (value.isEmpty()) Label(placeholder, style, color = colors.faint, lines = if (singleLine) 1 else 6)
                    inner()
                }
                if (suffix != null) Label(suffix, Type.body, color = colors.text3)
                trailing?.invoke()
                if (clearable && value.isNotEmpty()) Box(Modifier.size(24.dp).clip(CircleShape).tap { onChange("") }, Alignment.Center) { Glyph(Glyph.Close, 13.dp, "清空", colors.text2) }
            }
        },
    )
}

/** 密码或 Token 输入框，不显示内容，也不让输入法记住。 */
@Composable
fun SecretField(value: String, onChange: (String) -> Unit, placeholder: String) {
    var shown by remember { mutableStateOf(false) }
    Field(
        value, onChange, placeholder, keyboard = KeyboardOptions(keyboardType = KeyboardType.Password), visual = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        trailing = if (value.isEmpty()) null else ({
            Box(Modifier.size(30.dp).clip(CircleShape).tap(feel = Feel.TICK) { shown = !shown }, Alignment.Center) { Glyph(Glyph.Eye, 17.dp, if (shown) "隐藏" else "显示", if (shown) palette.control else palette.text3) }
        }),
    )
}

/** 带小标题的一项输入。 */
@Composable
fun FieldGroup(title: String, content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
    Label(title, Type.section, Modifier.padding(horizontal = 6.dp), palette.text3)
    content()
}

/** 设置页里的一组输入，放在一张卡片中。 */
@Composable
fun Form(note: String? = null, title: String? = null, content: @Composable ColumnScope.() -> Unit) =
    Group(title, note, PaddingValues(14.dp)) { Column(verticalArrangement = Arrangement.spacedBy(14.dp), content = content) }

/** 提交按钮：执行时显示进度，[action] 返回失败原因时显示在按钮上方。 */
@Composable
fun SubmitButton(
    text: String,
    kind: ButtonKind = ButtonKind.SOLID,
    enabled: Boolean = true,
    busy: MutableState<Boolean> = remember { mutableStateOf(false) },
    onDone: () -> Unit = {},
    action: suspend () -> String?,
) {
    val work = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    var error by remember { mutableStateOf<String?>(null) }
    var mine by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        error?.let { Label(it, Type.facts, Modifier.padding(horizontal = 6.dp), palette.danger, lines = 5) }
        AppButton(text, Modifier.fillMaxWidth(), kind, busy = mine, enabled = enabled && (mine || !busy.value)) {
            keyboard?.hide()
            work.launch {
                busy.value = true
                mine = true
                error = action()
                mine = false
                busy.value = false
                if (error == null) onDone()
            }
        }
    }
}

/** 点开后选择内容的输入框。 */
@Composable
fun PickField(text: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(shape).background(palette.field).border(0.5.dp, palette.line, shape)
            .tap(role = Role.DropdownList, onClick = onClick).padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(text, Type.body, Modifier.weight(1f))
        Glyph(Glyph.Down, 13.dp, tint = palette.text3)
    }
}

/** 列表为空、加载中或失败时的说明。 */
@Composable
fun EmptyState(title: String, note: String? = null, action: String? = null, onAction: () -> Unit = {}) = Column(
    Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 64.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    Label(title, Type.row, lines = 2, align = TextAlign.Center)
    if (note != null) Label(note, Type.facts, color = palette.text3, lines = 4, align = TextAlign.Center)
    if (action != null) AppButton(action, Modifier.padding(top = 8.dp), compact = true, onClick = onAction)
}

@Composable
fun Loading() = Box(Modifier.fillMaxWidth().padding(28.dp), Alignment.Center) {
    CircularProgressIndicator(Modifier.size(20.dp), palette.text3, 2.dp)
}

@Composable
fun TextAction(text: String, color: Color = palette.control, feel: Feel = Feel.TAP, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(8.dp)).tap(feel = feel, onClick = onClick).padding(horizontal = 10.dp),
    Alignment.Center,
) { Label(text, Type.button, color = color) }

/** 从顶部落下的提示。 */
@Composable
fun BoxScope.Toast(message: String?) {
    // 消失动画期间仍显示刚才的文字。
    var last by remember { mutableStateOf("") }
    if (message != null) last = message
    val shape = RoundedCornerShape(16.dp)
    AnimatedVisibility(
        message != null,
        Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 10.dp, start = 16.dp, end = 16.dp),
        enter = fadeIn(tween(140)) + slideInVertically(spring(0.8f, 500f)) { -it },
        exit = fadeOut(tween(160)) + slideOutVertically(tween(180)) { -it / 2 },
    ) {
        Label(
            last, Type.buttonSmall,
            Modifier.softShadow(8.dp, shape).clip(shape).background(palette.toast).border(0.5.dp, palette.toastText.copy(alpha = 0.14f), shape).padding(horizontal = 14.dp, vertical = 11.dp),
            palette.toastText, lines = 3, align = TextAlign.Center,
        )
    }
}

/** 下一级页面：顶栏标题居中，内容滚到顶栏后面时才显示毛玻璃。 */
@Composable
fun PageFrame(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, back: Color = palette.desk, glass: Boolean = true, list: LazyListState = rememberLazyListState(), bottom: Dp = 36.dp, action: (@Composable () -> Unit)? = null, content: LazyListScope.() -> Unit) {
    val state = if (glass) rememberHazeState() else null
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + BAR_HEIGHT
    val end = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + bottom
    CompositionLocalProvider(LocalGlass provides state) {
        Box(modifier.fillMaxSize().background(back)) {
            LazyColumn(Modifier.fillMaxSize().imePadding().behindGlass().background(back), list, PaddingValues(top = top, bottom = end), content = content)
            Box(Modifier.fillMaxWidth()) {
                BarVeil(list.canScrollBackward, back, fade = false)
                Box(Modifier.fillMaxWidth().statusBarsPadding().height(BAR_HEIGHT).padding(horizontal = 8.dp), Alignment.Center) {
                    RoundButton(Glyph.Back, "返回", Modifier.align(Alignment.CenterStart), onClick = onBack)
                    Label(title, Type.title, Modifier.padding(horizontal = 56.dp).semantics { heading() })
                    if (action != null) Box(Modifier.align(Alignment.CenterEnd)) { action() }
                }
            }
        }
    }
}

val BAR_HEIGHT = 54.dp

/** 底部弹出的面板：左上角关闭，标题居中。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    containerColor = palette.desk,
    contentColor = palette.text,
    scrimColor = palette.scrim,
    dragHandle = {
        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), Alignment.Center) { Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(palette.faint.copy(alpha = 0.45f))) }
    },
) {
    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 11.dp), Alignment.Center) {
            val press = rememberPress(0.92f)
            Box(Modifier.align(Alignment.CenterStart).size(40.dp).tap(press, shade = false, onClick = onDismiss), Alignment.Center) {
                Box(press.shrink.size(30.dp).clip(CircleShape).background(if (palette.dark) palette.field else Color(0x0E000000)), Alignment.Center) { Glyph(Glyph.Close, 14.dp, "关闭", palette.text2) }
            }
            Label(title, Type.title.copy(fontSize = 16.sp), Modifier.padding(horizontal = 48.dp))
        }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp), Arrangement.spacedBy(10.dp), content = content)
    }
}

/** 带输入框的面板：可以滚动，避开键盘。 */
@Composable
fun FormSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.(busy: MutableState<Boolean>) -> Unit) {
    val busy = remember { mutableStateOf(false) }
    Sheet(title, onDismiss) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) { content(busy) }
    }
}

/** 面板里的单选行。 */
@Composable
fun ChoiceRow(text: String, note: String?, icon: ImageVector, selected: Boolean, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 52.dp).tap(feel = Feel.TICK, role = Role.RadioButton, onClick = onClick).semantics { this.selected = selected }.padding(horizontal = 14.dp, vertical = 9.dp),
    horizontalArrangement = Arrangement.spacedBy(11.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Box(Modifier.width(22.dp), Alignment.Center) { Glyph(icon, 18.dp, tint = palette.text) }
    Column(Modifier.weight(1f), Arrangement.spacedBy(1.5.dp)) {
        Label(text, Type.row.copy(fontSize = 15.sp, lineHeight = 20.sp))
        if (note != null) Label(note, Type.facts.copy(fontSize = 12.5.sp, lineHeight = 17.sp), color = palette.text3)
    }
    if (selected) Glyph(Glyph.Check, 16.dp, tint = palette.control)
}

/** 需要确认的操作；[onConfirm] 返回 null 表示成功，否则显示失败原因。 */
@Composable
fun ConfirmDialog(title: String, message: String, action: String, onDismiss: () -> Unit, onConfirm: suspend () -> String?) {
    val work = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = palette.card,
        title = { Label(title, Type.title, lines = 2) },
        text = { Label(error ?: message, Type.body, color = if (error != null) palette.danger else palette.text2, lines = 6) },
        dismissButton = { TextAction("取消", palette.text2) { if (!busy) onDismiss() } },
        confirmButton = {
            TextAction(if (busy) "请稍候" else action, palette.danger, Feel.HEAVY) {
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
