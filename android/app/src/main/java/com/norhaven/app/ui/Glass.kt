package com.norhaven.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource

/** 页面内容登记在这里，浮在上面的顶栏和底栏据此显示毛玻璃；为空时改用半透明底色。 */
val LocalGlass = compositionLocalOf<HazeState?> { null }

/** 登记为毛玻璃背后的内容。 */
@Composable
fun Modifier.behindGlass(): Modifier = LocalGlass.current?.let { hazeSource(it) } ?: this

@Composable
fun Modifier.softShadow(elevation: Dp, shape: Shape, ambient: Float = if (palette.dark) 0.30f else 0.06f, spot: Float = if (palette.dark) 0.50f else 0.11f) =
    if (elevation > 0.dp) shadow(elevation, shape, false, Color.Black.copy(alpha = ambient), Color.Black.copy(alpha = spot)) else this

/** 浮动控件的毛玻璃底：模糊背后的内容，边缘有一圈上亮下暗的细线。 */
@Composable
fun Modifier.glass(shape: Shape, elevation: Dp = 4.dp, ring: Color? = null): Modifier {
    val colors = palette
    val state = LocalGlass.current
    val tint = if (colors.dark) Color(0xB8242428) else Color(0xADFFFFFF)
    val solid = colors.card.copy(alpha = 0.94f)
    val rim = if (ring != null) SolidColor(ring) else Brush.verticalGradient(
        if (colors.dark) listOf(Color(0x38FFFFFF), Color(0x12FFFFFF)) else listOf(Color(0xA6FFFFFF), Color(0x17000000))
    )
    return softShadow(elevation, shape).clip(shape)
        .then(if (state == null) Modifier.background(solid) else Modifier.hazeEffect(state, HazeStyle(colors.card, listOf(HazeTint(tint)), 22.dp, 0.03f, HazeTint(solid))))
        .border(if (ring != null) 1.dp else 0.5.dp, rim, shape)
}

/** 顶栏的毛玻璃：内容滚到后面时才出现。[fade] 为真时向下渐隐。 */
@Composable
fun BoxScope.BarVeil(shown: Boolean, color: Color = palette.page, fade: Boolean = true) {
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(160), label = "veil")
    if (alpha <= 0.001f) return
    val state = LocalGlass.current
    val solid = color.copy(alpha = 0.94f)
    val tint = color.copy(alpha = if (fade) 0.76f else 0.86f)
    Box(
        Modifier.matchParentSize().then(
            if (state != null) {
                Modifier.hazeEffect(state, HazeStyle(color, listOf(HazeTint(tint)), 20.dp, 0.02f, HazeTint(solid))) {
                    this.alpha = alpha
                    if (fade) progressive = HazeProgressive.verticalGradient(startIntensity = 1f, endIntensity = 0f, preferPerformance = true)
                }
            } else {
                Modifier.background(solid.copy(alpha = solid.alpha * alpha))
            }
        )
    )
    if (!fade) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(0.5.dp).background(palette.hairline.copy(alpha = palette.hairline.alpha * alpha)))
}

/** 卡片：细描边加很淡的阴影。 */
@Composable
fun Modifier.raised(shape: Shape, fill: Color = palette.card, ring: Color? = null): Modifier {
    val dark = palette.dark
    return softShadow(1.5.dp, shape, if (dark) 0.26f else 0.04f, if (dark) 0.36f else 0.06f)
        .clip(shape).background(fill)
        .border(0.5.dp, ring ?: if (dark) Color(0x1CFFFFFF) else Color(0x14000000), shape)
}
