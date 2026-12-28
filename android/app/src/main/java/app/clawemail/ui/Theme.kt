package app.clawemail.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** 界面颜色。浅色以纯白、细线和淡阴影区分层次，深色以明度区分；铜色只用于验证码和未读。 */
@Immutable
data class Palette(
    val dark: Boolean,
    val page: Color,
    /** 卡片、圆形按钮。 */
    val card: Color,
    /** 输入框、未选中的筛选项。 */
    val field: Color,
    val chip: Color,
    val line: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val accent: Color,
    val accentSoft: Color,
    /** 复制验证码按钮。 */
    val copy: Color,
    val copyText: Color,
    /** 主要操作按钮。 */
    val solid: Color,
    val solidText: Color,
    /** 底部导航选中项。 */
    val navOn: Color,
    val navOnText: Color,
    val bar: Color,
    val sheet: Color,
    val danger: Color,
    val good: Color,
)

private val Light = Palette(
    dark = false,
    page = Color.White,
    card = Color.White,
    field = Color(0xFFF4F4F6),
    chip = Color(0xFFF4F4F6),
    line = Color(0x13000000),
    text = Color(0xFF1D1E20),
    text2 = Color(0xFF5D5F65),
    text3 = Color(0xFF75777D),
    accent = Color(0xFFB94D1B),
    accentSoft = Color(0xFFFDF0E8),
    copy = Color(0xFFFDEEE4),
    copyText = Color(0xFFA8461A),
    solid = Color(0xFF1D1E20),
    solidText = Color.White,
    navOn = Color(0xFFEFEFF1),
    navOnText = Color(0xFF1D1E20),
    bar = Color(0xF7FFFFFF),
    sheet = Color.White,
    danger = Color(0xFFB3372C),
    good = Color(0xFF2FB26A),
)

private val Dark = Palette(
    dark = true,
    page = Color(0xFF0C0D0F),
    card = Color(0xFF17181B),
    field = Color(0xFF26282D),
    chip = Color(0xFF17181B),
    line = Color(0x12FFFFFF),
    text = Color(0xFFF1F1EF),
    text2 = Color(0xFFA2A4AA),
    text3 = Color(0xFF83858C),
    accent = Color(0xFFE9B08F),
    accentSoft = Color(0x21E9B08F),
    copy = Color(0xFFE9B08F),
    copyText = Color(0xFF23130A),
    solid = Color(0xFFE9B08F),
    solidText = Color(0xFF23130A),
    navOn = Color(0x21E9B08F),
    navOnText = Color(0xFFE9B08F),
    bar = Color(0xF526282D),
    sheet = Color(0xFF1A1B1F),
    danger = Color(0xFFF08C82),
    good = Color(0xFF7FC8A2),
)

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
        primary = colors.accent,
        onPrimary = colors.solidText,
        background = colors.page,
        onBackground = colors.text,
        surface = colors.page,
        onSurface = colors.text,
        onSurfaceVariant = colors.text2,
        surfaceContainerLow = colors.sheet,
        surfaceContainer = colors.sheet,
        surfaceContainerHigh = colors.sheet,
        surfaceContainerHighest = colors.field,
        outline = colors.line,
        error = colors.danger,
    )
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalPalette provides colors, content = content)
    }
}
