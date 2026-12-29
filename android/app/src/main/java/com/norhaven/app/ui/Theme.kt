package com.norhaven.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** 界面颜色。主要页面用 [page]，设置和弹窗用 [desk] 衬托白色卡片；蓝色表示可操作和未读，橙色只用于验证码。 */
@Immutable
data class Palette(
    val dark: Boolean,
    val page: Color,
    val desk: Color,
    val card: Color,
    /** 输入框、未选中的筛选项、分段控件底色。 */
    val field: Color,
    /** 分段控件的选中块、弹出菜单。 */
    val raised: Color,
    val press: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val faint: Color,
    val icon: Color,
    val line: Color,
    val hairline: Color,
    /** 主要操作按钮。 */
    val solid: Color,
    val solidText: Color,
    val control: Color,
    val primary: Color,
    val primaryText: Color,
    val switchOn: Color,
    val track: Color,
    val accent: Color,
    val accentDot: Color,
    val accentSoft: Color,
    /** 图上的第二条线，与 [switchOn] 搭配时色弱也能分清。 */
    val line2: Color,
    val good: Color,
    val warning: Color,
    val warningSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val dangerLine: Color,
    val scrim: Color,
    val toast: Color,
    val toastText: Color,
)

internal val Light = Palette(
    dark = false,
    page = Color.White,
    desk = Color(0xFFF6F6F7),
    card = Color.White,
    field = Color(0xFFF4F4F5),
    raised = Color.White,
    press = Color(0x0A000000),
    text = Color(0xFF1F1F1F),
    text2 = Color(0xFF5C5C5C),
    text3 = Color(0xFF6E6E6E),
    faint = Color(0xFF9A9A9A),
    icon = Color(0xFF636363),
    line = Color(0x1A000000),
    hairline = Color(0x0F000000),
    solid = Color(0xFF1B1C1F),
    solidText = Color.White,
    control = Color(0xFF0060E2),
    primary = Color(0x170060E2),
    primaryText = Color(0xFF0A59CC),
    switchOn = Color(0xFF3C85E9),
    track = Color(0xFFD5DAE1),
    accent = Color(0xFFC2410C),
    accentDot = Color(0xFFFA5615),
    accentSoft = Color(0xFFFFF4EE),
    good = Color(0xFF2FB26A),
    line2 = Color(0xFFE0541B),
    warning = Color(0xFF936600),
    warningSoft = Color(0xFFF9F4E6),
    danger = Color(0xFFDC3F3A),
    dangerSoft = Color(0xFFFAF3F2),
    dangerLine = Color(0xFFF0DCD9),
    scrim = Color(0x5210161E),
    toast = Color(0xFF161C24),
    toastText = Color(0xFFE9EDF2),
)

internal val Dark = Palette(
    dark = true,
    page = Color(0xFF141416),
    desk = Color(0xFF0E0E10),
    card = Color(0xFF212124),
    field = Color(0xFF2A2A2D),
    raised = Color(0xFF333336),
    press = Color(0x0FFFFFFF),
    text = Color(0xFFE9E9EA),
    text2 = Color(0xFFABABAD),
    text3 = Color(0xFF98989B),
    faint = Color(0xFF77777A),
    icon = Color(0xFFA5A5A7),
    line = Color(0x1FFFFFFF),
    hairline = Color(0x14FFFFFF),
    solid = Color(0xFFECECEE),
    solidText = Color(0xFF141416),
    control = Color(0xFF5B9AFF),
    primary = Color(0x295B9AFF),
    primaryText = Color(0xFFA3C6FF),
    switchOn = Color(0xFF4D8DFF),
    track = Color(0xFF3A424D),
    accent = Color(0xFFFB8A55),
    accentDot = Color(0xFFFA6E28),
    accentSoft = Color(0xFF2E211B),
    good = Color(0xFF2FB26A),
    line2 = Color(0xFFE8622A),
    warning = Color(0xFFD9B463),
    warningSoft = Color(0xFF2D281C),
    danger = Color(0xFFE5605A),
    dangerSoft = Color(0xFF2D2022),
    dangerLine = Color(0xFF4A3034),
    scrim = Color(0x85000000),
    toast = Color(0xFF2B2B2F),
    toastText = Color(0xFFE9EDF2),
)

/** 全部文字只用这几种字号。 */
object Type {
    val hello = style(26f, 32, FontWeight.SemiBold, -0.4f)
    val title = style(17f, 22, FontWeight.SemiBold)
    val row = style(16f, 21, FontWeight.Medium)
    val body = style(16f, 23)
    val facts = style(13f, 18)
    val section = style(13.5f, 18, FontWeight.Medium)
    val button = style(15f, 20, FontWeight.Medium)
    val buttonSmall = style(13.5f, 18, FontWeight.Medium)
    val pill = style(12.5f, 16, FontWeight.Medium)
    val tag = style(11f, 14, FontWeight.Medium)

    /** 列表分组的标题。 */
    val group = style(15f, 20, FontWeight.SemiBold)
    val value = style(14f, 18)

    private fun style(size: Float, line: Int, weight: FontWeight = FontWeight.Normal, spacing: Float = 0f) = TextStyle(
        fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )
}

/** 数字等宽，验证码和时间对得齐。 */
val TextStyle.digits get() = copy(fontFeatureSettings = "tnum")

val LocalPalette = staticCompositionLocalOf { Light }

val palette: Palette
    @Composable get() = LocalPalette.current

@Composable
fun isDark(mode: String): Boolean = when (mode) {
    "light" -> false
    "dark" -> true
    else -> isSystemInDarkTheme()
}

@Composable
fun ClawTheme(dark: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) Dark else Light
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = colors.control,
        onPrimary = colors.solidText,
        background = colors.page,
        onBackground = colors.text,
        surface = colors.card,
        onSurface = colors.text,
        onSurfaceVariant = colors.text2,
        surfaceContainerLow = colors.desk,
        surfaceContainer = colors.raised,
        surfaceContainerHigh = colors.card,
        surfaceContainerHighest = colors.field,
        outline = colors.line,
        error = colors.danger,
    )
    val pressed = remember(colors) { PressShade(colors.press) }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalPalette provides colors, LocalIndication provides pressed, content = content)
    }
}

/** 按下时整块均匀变色，代替从手指处扩散的水波纹。 */
private data class PressShade(val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = PressShadeNode(interactionSource, color)
}

private class PressShadeNode(private val source: InteractionSource, private val color: Color) : Modifier.Node(), DrawModifierNode {
    private val shade = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            val held = mutableSetOf<Interaction>()
            source.interactions.collect { event ->
                when (event) {
                    is PressInteraction.Press -> held += event
                    is PressInteraction.Release -> held -= event.press
                    is PressInteraction.Cancel -> held -= event.press
                    is FocusInteraction.Focus -> held += event
                    is FocusInteraction.Unfocus -> held -= event.focus
                }
                val down = held.isNotEmpty()
                launch { shade.animateTo(if (down) 1f else 0f, tween(if (down) 60 else 140)) }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (shade.value > 0f) drawRect(color, alpha = shade.value)
    }
}
