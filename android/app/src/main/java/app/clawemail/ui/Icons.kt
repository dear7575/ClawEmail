package app.clawemail.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 统一线宽的图标，路径画在 24×24 的画布上。 */
object Glyph {
    val Home = line("M4 11.5 12 5l8 6.5V19a1 1 0 0 1-1 1h-4.5v-5h-5v5H5a1 1 0 0 1-1-1Z")
    val Inbox = line("M4 13h4.5l1.5 2.5h4L15.5 13H20", "M6.5 5h11L20 13v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1v-5Z")
    val Shield = line("M12 3.5 5 6v5.5c0 4.3 2.9 7.4 7 9 4.1-1.6 7-4.7 7-9V6Z")
    val More = line("M5.5 12h.01M12 12h.01M18.5 12h.01", width = 2.6f)
    val Plus = line("M12 5v14M5 12h14")
    val Search = line("M17 11a6 6 0 1 1-12 0a6 6 0 0 1 12 0Z", "m16 16 4 4")
    val Copy = line(
        "M11.5 9h6a2.5 2.5 0 0 1 2.5 2.5v6a2.5 2.5 0 0 1-2.5 2.5h-6A2.5 2.5 0 0 1 9 17.5v-6A2.5 2.5 0 0 1 11.5 9Z",
        "M15 9V6.5A2.5 2.5 0 0 0 12.5 4h-6A2.5 2.5 0 0 0 4 6.5v6A2.5 2.5 0 0 0 6.5 15H9",
    )
    val Back = line("m14.5 5-7 7 7 7")
    val Down = line("m7 10 5 5 5-5")
    val Forward = line("m10 7 5 5-5 5")
    val Reply = line("M10 7 5 12l5 5", "M5 12h9a5 5 0 0 1 5 5v1")
    val Trash = line("M5 7h14M10 7V4.5h4V7M7 7l.8 12.5h8.4L17 7")
    val Check = line("m5 12.5 4.5 4.5L19 7.5")
    val Lock = line("M8.5 11h7a2.5 2.5 0 0 1 2.5 2.5v4a2.5 2.5 0 0 1-2.5 2.5h-7A2.5 2.5 0 0 1 6 17.5v-4A2.5 2.5 0 0 1 8.5 11Z", "M8.5 11V8a3.5 3.5 0 0 1 7 0v3")
    val Close = line("m6.5 6.5 11 11M17.5 6.5l-11 11")
    val File = line("M7 4h6.5L18 8.5V19a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1Z", "M13.5 4v4.5H18")
    val Bell = line("M6.5 16.5V11a5.5 5.5 0 0 1 11 0v5.5l1.5 1H5Z", "M10 20.5h4")

    private fun line(vararg paths: String, width: Float = 1.7f): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).apply {
            paths.forEach {
                addPath(
                    pathData = PathParser().parsePathString(it).toNodes(),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = width,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()
}

@Composable
fun Glyph(icon: ImageVector, size: Dp = 22.dp, description: String? = null, tint: Color = LocalContentColor.current) {
    Icon(icon, description, Modifier.size(size), tint)
}

private val MarkBox = PathParser().parsePathString(
    "M220 104H372a36 36 0 0 1 0 72H232a52 52 0 0 0-52 52v56a52 52 0 0 0 52 52H372a36 36 0 0 1 0 72H220A116 116 0 0 1 104 292V220A116 116 0 0 1 220 104Z"
).toPath()

/** ClawEmail 标志，配色跟随深浅主题。 */
@Composable
fun BrandMark(size: Dp, modifier: Modifier = Modifier) {
    val dark = palette.dark
    val line = palette.line
    Canvas(modifier.size(size)) {
        val unit = this.size.width / 512f
        fun colors(darkA: Long, darkB: Long, lightA: Long, lightB: Long) =
            if (dark) listOf(Color(darkA), Color(darkB)) else listOf(Color(lightA), Color(lightB))
        scale(unit, unit, pivot = Offset.Zero) {
            val tile = Size(512f, 512f)
            val corner = CornerRadius(118f)
            drawRoundRect(
                Brush.linearGradient(colors(0xFF2A2C33, 0xFF0C0D10, 0xFFFFFFFF, 0xFFF3F0EC), Offset.Zero, Offset(256f, 512f)),
                size = tile, cornerRadius = corner,
            )
            drawRoundRect(line, size = tile, cornerRadius = corner, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx() / unit))
            scale(1.1f, 1.1f, pivot = Offset(261f, 256f)) {
                drawPath(MarkBox, Brush.verticalGradient(colors(0xFFFFFFFF, 0xFFDEDCD8, 0xFF34363D, 0xFF17181B), 104f, 408f))
                drawRoundRect(
                    Brush.linearGradient(colors(0xFFFFC9A6, 0xFFE0834F, 0xFFF2985F, 0xFFCB5620), Offset(222f, 216f), Offset(422f, 296f)),
                    topLeft = Offset(222f, 216f), size = Size(200f, 80f), cornerRadius = CornerRadius(40f),
                )
            }
        }
    }
}
