package app.clawemail.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.clawemail.data.Mail
import app.clawemail.data.prettyCode
import app.clawemail.data.shortTime

/** 浅色下为白底细线加淡阴影，深色下为单色块。 */
@Composable
fun Modifier.raised(shape: Shape, color: Color = palette.card, elevation: Dp = 4.dp): Modifier {
    val colors = palette
    val base = if (colors.dark) this else shadow(elevation, shape, ambientColor = Color(0x33141620), spotColor = Color(0x33141620))
    return base.clip(shape).background(color).border(BorderStroke(1.dp, colors.line), shape)
}

@Composable
fun Label(
    text: String,
    size: Int,
    modifier: Modifier = Modifier,
    color: Color = palette.text,
    weight: FontWeight = FontWeight.Normal,
    lines: Int = 1,
    align: TextAlign? = null,
) = Text(
    text, modifier, color,
    fontSize = size.sp, fontWeight = weight, lineHeight = 1.4.em, maxLines = lines,
    overflow = TextOverflow.Ellipsis, textAlign = align,
)

@Composable
fun RoundButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(46.dp).raised(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Glyph(icon, 21.dp, description, palette.text) }
}

@Composable
fun BigButton(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = palette.solid,
    content: Color = palette.solidText,
    icon: ImageVector? = null,
    busy: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val alpha = if (enabled || busy) 1f else 0.4f
    Row(
        modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(18.dp)).background(color.copy(alpha = color.alpha * alpha))
            .clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp), content, 2.dp)
        } else {
            if (icon != null) {
                Glyph(icon, 19.dp, tint = content)
                Spacer(Modifier.width(9.dp))
            }
            Label(text, 16, color = content.copy(alpha = alpha), weight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun CopyCodeButton(modifier: Modifier = Modifier, onClick: () -> Unit) =
    BigButton("复制验证码", modifier, palette.copy, palette.copyText, Glyph.Copy, onClick = onClick)

@Composable
fun BigCode(code: String, modifier: Modifier = Modifier) = Text(
    prettyCode(code),
    modifier.fillMaxWidth().semantics { contentDescription = "验证码 ${code.toList().joinToString(" ")}" },
    color = palette.text,
    fontSize = if (code.length > 8) 34.sp else 50.sp,
    fontWeight = if (palette.dark) FontWeight.Light else FontWeight.Normal,
    letterSpacing = 0.05.em,
    textAlign = TextAlign.Center,
    maxLines = 1,
    style = TextStyle(fontFeatureSettings = "tnum"),
)

private val LightTints = listOf(
    0xFFE6F4EE to 0xFF1F7A57, 0xFFE9EFFC to 0xFF3A62C4, 0xFFF4EAFA to 0xFF8A45B5, 0xFFFCF2DF to 0xFF8F5B0C,
    0xFFFDEAE9 to 0xFFB83A35, 0xFFE6F3F7 to 0xFF1F6D84, 0xFFF1F1F2 to 0xFF55575D,
)
private val DarkTints = listOf(0xFF2F4A43, 0xFF2C3A55, 0xFF4A3357, 0xFF50402A, 0xFF51302F, 0xFF33424A, 0xFF3A3A40)

@Composable
fun Avatar(name: String, size: Dp = 42.dp) {
    val index = Math.floorMod(name.hashCode(), LightTints.size)
    val (back, front) = if (palette.dark) Color(DarkTints[index]) to Color.White else LightTints[index].let { Color(it.first) to Color(it.second) }
    val letter = name.firstOrNull(Char::isLetterOrDigit)?.uppercase() ?: "@"
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.32f)).background(back),
        contentAlignment = Alignment.Center,
    ) { Label(letter, if (size < 36.dp) 13 else 16, color = front, weight = FontWeight.Medium) }
}

@Composable
fun MailRow(mail: Mail, onLongClick: () -> Unit, onClick: () -> Unit) {
    val colors = palette
    Row(
        Modifier.fillMaxWidth()
            .combinedClickable(onLongClickLabel = "更多操作", onLongClick = onLongClick, onClick = onClick)
            .semantics(mergeDescendants = true) { if (mail.unread) stateDescription = "未读" }
            .padding(horizontal = 20.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(mail.sender)
        Column(Modifier.weight(1f)) {
            Label(mail.sender, 16, color = if (mail.unread) colors.text else colors.text2, weight = if (mail.unread) FontWeight.SemiBold else FontWeight.Medium)
            Label(mail.subject, 14, color = if (mail.unread) colors.text2 else colors.text3)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Label(shortTime(mail.at), 13, color = colors.text3)
            when {
                mail.code != null -> CodeTag(mail.code)
                mail.unread -> Box(Modifier.height(20.dp), Alignment.Center) { Box(Modifier.size(8.dp).clip(CircleShape).background(if (colors.dark) colors.accent else Color(0xFFF0642A))) }
                else -> Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
fun CodeTag(code: String) = Label(
    prettyCode(code), 14,
    Modifier.clip(RoundedCornerShape(9.dp)).background(palette.accentSoft).padding(horizontal = 9.dp, vertical = 2.dp),
    palette.accent, FontWeight.SemiBold,
)

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp).heightIn(min = 44.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(text, 14, color = palette.text3)
        trailing()
    }
}

@Composable
fun Chip(text: String, selected: Boolean, count: Int? = null, onClick: () -> Unit) {
    val colors = palette
    Row(
        Modifier.height(40.dp).clip(CircleShape).background(if (selected) colors.text else colors.chip)
            .clickable(role = Role.Tab, onClick = onClick).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Label(text, 14, color = if (selected) colors.page else colors.text2, weight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        if (count != null) Label("$count", 14, color = if (selected) colors.page.copy(alpha = 0.7f) else colors.text3)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, radius: Dp = 24.dp, elevation: Dp = 4.dp, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().raised(RoundedCornerShape(radius), elevation = elevation), content = content)

/** 设置项；[trailing] 为右侧的开关、文字或箭头。 */
@Composable
fun SettingRow(
    title: String,
    note: String? = null,
    danger: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Label(title, 16, color = if (danger) palette.danger else palette.text, weight = FontWeight.Medium)
            if (note != null) Label(note, 13, color = palette.text3, lines = 3)
        }
        trailing()
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, note: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val colors = palette
    SettingRow(title, note, onClick = if (enabled) ({ onChange(!checked) }) else null) {
        Switch(
            checked, onCheckedChange = null, enabled = enabled,
            modifier = Modifier.semantics { contentDescription = title },
            colors = SwitchDefaults.colors(
                checkedTrackColor = if (colors.dark) colors.accent else colors.text,
                checkedThumbColor = if (colors.dark) colors.solidText else Color.White,
                uncheckedTrackColor = if (colors.dark) colors.field else Color(0xFFE4E4E7),
                uncheckedThumbColor = if (colors.dark) colors.text2 else Color.White,
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
fun ValueArrow(text: String) {
    Label(text, 15, color = palette.text3)
    Glyph(Glyph.Forward, 17.dp, tint = palette.text3)
}

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(palette.line))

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
    minHeight: Dp = 54.dp,
    leading: ImageVector? = null,
    trailing: @Composable () -> Unit = {},
) {
    val colors = palette
    BasicTextField(
        value, onChange, modifier.fillMaxWidth().semantics { contentDescription = placeholder },
        textStyle = TextStyle(color = colors.text, fontSize = 16.sp, lineHeight = 24.sp),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = keyboard, keyboardActions = actions, visualTransformation = visual, singleLine = singleLine,
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = minHeight).clip(RoundedCornerShape(17.dp)).background(colors.field)
                    .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
            ) {
                if (leading != null) Glyph(leading, 19.dp, tint = colors.text3)
                Box(Modifier.weight(1f).padding(vertical = if (singleLine) 0.dp else 10.dp)) {
                    if (value.isEmpty()) Label(placeholder, 16, color = colors.text3)
                    inner()
                }
                trailing()
            }
        },
    )
}

/** 点开后选择内容的输入框。 */
@Composable
fun PickField(text: String, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(17.dp)).background(palette.field)
        .clickable(role = Role.DropdownList, onClick = onClick).padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Label(text, 16, Modifier.weight(1f))
    Glyph(Glyph.Down, 19.dp, tint = palette.text3)
}

/** 列表为空、加载中或失败时的说明。 */
@Composable
fun EmptyState(title: String, note: String? = null, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Label(title, 17, weight = FontWeight.Medium, lines = 2, align = TextAlign.Center)
        if (note != null) Label(note, 14, color = palette.text2, lines = 4, align = TextAlign.Center)
        if (action != null) TextAction(action, onClick = onAction)
    }
}

@Composable
fun Loading() = Box(Modifier.fillMaxWidth().padding(28.dp), Alignment.Center) {
    CircularProgressIndicator(Modifier.size(24.dp), palette.text3, 2.dp)
}

@Composable
fun TextAction(text: String, color: Color = palette.accent, onClick: () -> Unit) = Box(
    Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp),
    contentAlignment = Alignment.Center,
) { Label(text, 14, color = color, weight = FontWeight.Medium) }

val PagePadding = PaddingValues(bottom = 132.dp)

@Composable
fun WithContentColor(color: Color, content: @Composable () -> Unit) = CompositionLocalProvider(LocalContentColor provides color, content = content)

@Composable
fun BoxScope.Toast(message: String?) {
    if (message == null) return
    Label(
        message, 15,
        Modifier.align(Alignment.BottomCenter).padding(bottom = 124.dp, start = 24.dp, end = 24.dp)
            .shadow(8.dp, RoundedCornerShape(16.dp)).background(if (palette.dark) Color(0xFFF1F1EF) else Color(0xFF1D1E20)).padding(horizontal = 18.dp, vertical = 12.dp),
        if (palette.dark) Color(0xFF17181B) else Color.White, lines = 3, align = TextAlign.Center,
    )
}
