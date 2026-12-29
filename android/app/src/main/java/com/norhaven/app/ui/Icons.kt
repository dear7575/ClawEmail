package com.norhaven.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.norhaven.app.AppIcon

/** 统一线宽的图标，路径画在 24×24 的画布上。 */
object Glyph {
    val Home = line("M4 11.5 12 5l8 6.5V19a1 1 0 0 1-1 1h-4.5v-5h-5v5H5a1 1 0 0 1-1-1Z")
    val Inbox = line("M4 13h4.5l1.5 2.5h4L15.5 13H20", "M6.5 5h11L20 13v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1v-5Z")
    val Shield = line("M12 3.5 5 6v5.5c0 4.3 2.9 7.4 7 9 4.1-1.6 7-4.7 7-9V6Z")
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
    val Look = line("M12 4a8 8 0 1 0 0 16a8 8 0 0 0 0-16Z", "M12 4v16M12 9h7.4M12 14.5h7.6")
    val Finger = line("M7 17.5c1-1.6 1.3-3.4 1.3-5.2a3.7 3.7 0 0 1 7.4 0c0 2.600-.3 4.800-1.100 7", "M12 12.300c0 2.900-.6 5.400-1.900 7.700", "M5 13.500V12a7 7 0 0 1 14 0c0 1.700 0 3.100-.3 4.500")
    val Leave = line("M10 4.500H6.500a1.500 1.500 0 0 0-1.500 1.500v12a1.500 1.500 0 0 0 1.500 1.500H10", "M10 12h9.500M16 8.300l3.700 3.700-3.700 3.700")
    val Eye = line("M3.500 12c2-3.800 5-5.700 8.500-5.700s6.500 1.900 8.500 5.700c-2 3.800-5 5.700-8.500 5.700S5.500 15.800 3.500 12Z", "M14.600 12a2.600 2.600 0 1 1-5.200 0a2.600 2.600 0 0 1 5.200 0Z")
    val User = line("M15.500 8.500a3.500 3.500 0 1 1-7 0a3.500 3.500 0 0 1 7 0Z", "M5 19.500c.6-3.400 3.300-5.200 7-5.200s6.400 1.800 7 5.200")
    val Swap = line("M5 8.500h13M14.500 5l3.500 3.500-3.500 3.500", "M19 15.500H6M9.500 12 6 15.500 9.500 19")
    val Bell = line("M6.5 16.5V11a5.5 5.5 0 0 1 11 0v5.5l1.5 1H5Z", "M10 20.5h4")

    val Layers = line("m12 4 8.500 4.500-8.500 4.500-8.500-4.500Z", "m4 12.300 8 4.200 8-4.200", "m4 16 8 4.200 8-4.200")
    val Tray = line("M12 4v8.500M8.500 9.500 12 13l3.500-3.500", "M4.500 14v3.500a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2V14")
    val Download = line("M12 4.500v10M8 11l4 4 4-4M5.500 19.500h13")
    val Outside = line("M13.500 5H19v5.500M19 5l-7.500 7.500", "M10 6H7a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h9a2 2 0 0 0 2-2v-3")
    val Apps = line("M5 5h5.500v5.500H5ZM13.500 5H19v5.500h-5.500ZM5 13.500h5.500V19H5ZM13.500 13.500H19V19h-5.500Z")
    val Touch = line("M9 12.500V6a1.700 1.700 0 0 1 3.400 0v5l4.600 1a2 2 0 0 1 1.600 2.300l-.6 3.700a2.500 2.500 0 0 1-2.500 2h-3.300a3 3 0 0 1-2.300-1.100L6 14.500a1.500 1.500 0 0 1 2.200-2Z")
    val Link = line("M10 14a3.800 3.800 0 0 0 5.400 0l3-3A3.800 3.800 0 0 0 13 5.600l-1 1", "M14 10a3.800 3.800 0 0 0-5.400 0l-3 3a3.800 3.800 0 0 0 5.400 5.400l1-1")
    val History = line("M4.500 12a7.500 7.500 0 1 0 2.500-5.600L4.500 8.500M4.500 4.500v4h4", "M12 8v4.300l2.800 1.700")
    val Info = line("M12 4a8 8 0 1 0 0 16a8 8 0 0 0 0-16Z", "M12 11.300V16M12 8v.1")
    val Alert = line("M12 4.500 3.500 19h17Z", "M12 10v4.200M12 16.700v.1")
    val Globe = line("M12 4a8 8 0 1 0 0 16a8 8 0 0 0 0-16Z", "M4 12h16M12 4c2.300 2.200 3.400 5 3.400 8s-1.100 5.800-3.400 8c-2.300-2.200-3.400-5-3.400-8S9.700 6.200 12 4Z")
    val Code = line("m8.500 7.500-4.500 4.500 4.500 4.500M15.500 7.500l4.500 4.500-4.500 4.500")
    val Send = line("M20 4.500 10.500 14M20 4.500l-6 15.500-3.500-6-6-3.500Z")
    val Battery = line("M5.500 8h11A1.500 1.500 0 0 1 18 9.500v5a1.500 1.500 0 0 1-1.500 1.500h-11A1.500 1.500 0 0 1 4 14.500v-5A1.500 1.500 0 0 1 5.500 8Z", "M20.500 11v2M7 11v2M10 11v2")
    val Island = line("M8 5h8a3 3 0 0 1 0 6H8a3 3 0 0 1 0-6Z", "M5 15h14M8 19h8")
    val Tune = line("M4.500 8h8M16.500 8h3M4.500 16h3M11.500 16h8", "M14.500 6a2 2 0 1 0 0 4a2 2 0 0 0 0-4ZM9.500 14a2 2 0 1 0 0 4a2 2 0 0 0 0-4Z")

    val Gear = line("M12 9a3 3 0 1 0 0 6a3 3 0 0 0 0-6Z", "M10.300 4.500h3.400l.5 2.200 1.700 1 2.200-.7 1.700 2.900-1.700 1.500v2l1.700 1.500-1.700 2.900-2.200-.7-1.700 1-.5 2.200h-3.400l-.5-2.200-1.700-1-2.200.7-1.700-2.900 1.700-1.500v-2L4.200 9.900l1.700-2.900 2.200.7 1.700-1Z")
    val Edit = line("M15.500 5.500a1.800 1.800 0 0 1 2.600 2.600L8.500 17.700l-3.700 1.100 1.100-3.700Z", "M13.800 7.200l2.600 2.600")
    val More = line("M5.300 12a0.700 0.700 0 1 0 1.400 0a0.700 0.700 0 1 0 -1.400 0Z", "M11.300 12a0.700 0.700 0 1 0 1.400 0a0.700 0.700 0 1 0 -1.400 0Z", "M17.300 12a0.700 0.700 0 1 0 1.400 0a0.700 0.700 0 1 0 -1.400 0Z")
    val Chart = line("M5 19.500h14", "M7.500 16.500v-5M12 16.500v-10M16.500 16.500v-7")
    val Sync = line("M5 11.500a7 7 0 0 1 12-4l2 2M19 5.500v4h-4", "M19 12.500a7 7 0 0 1-12 4l-2-2M5 18.500v-4h4")
    val Phone = line("M8.500 3.500h7A1.500 1.500 0 0 1 17 5v14a1.500 1.500 0 0 1-1.500 1.500h-7A1.500 1.500 0 0 1 7 19V5a1.500 1.500 0 0 1 1.500-1.500Z", "M11 17.500h2")
    val Server = line("M6 4.500h12a1.500 1.500 0 0 1 1.500 1.500v3.500A1.500 1.500 0 0 1 18 11H6a1.500 1.500 0 0 1-1.500-1.500V6A1.500 1.500 0 0 1 6 4.500ZM6 13h12a1.500 1.500 0 0 1 1.500 1.500V18a1.500 1.500 0 0 1-1.500 1.500H6A1.500 1.500 0 0 1 4.500 18v-3.500A1.500 1.500 0 0 1 6 13Z", "M8 7.750v.1M8 16.250v.1")

    val Mail = line("M5.5 5.500h13A1.500 1.500 0 0 1 20 7v10a1.500 1.500 0 0 1-1.500 1.500h-13A1.500 1.500 0 0 1 4 17V7a1.500 1.500 0 0 1 1.500-1.500Z", "m4.500 7 7.500 5.700L19.500 7")
    val Key = line("M8 12.500a3.700 3.700 0 1 0 0 7.400a3.700 3.700 0 0 0 0-7.400Z", "M10.700 13.600 19 5.300M15.500 8.800l2.700 2.700M13 11.300l1.700 1.700")
    val Database = line("M12 4c3.900 0 6.500 1.100 6.500 2.700S15.900 9.400 12 9.400S5.500 8.300 5.500 6.700S8.100 4 12 4Z", "M5.500 6.700v10.600C5.500 18.900 8.100 20 12 20s6.500-1.100 6.500-2.700V6.700", "M5.500 12c0 1.600 2.600 2.700 6.500 2.700s6.500-1.100 6.500-2.700")
    val Minus = line("M5 12h14")
    val Handle = line("M5 9h14M5 15h14")
    val At = line("M15.500 12a3.500 3.500 0 1 0-7 0a3.500 3.500 0 0 0 7 0Z", "M15.500 8.500v4.700a2.300 2.300 0 0 0 4.500 0V12a8 8 0 1 0-3.200 6.400")
    val Feed = line("M5.500 11.500a7 7 0 0 1 7 7M5.500 5.500a13 13 0 0 1 13 13", "M6.300 18.500a.6.6 0 1 0-1.200 0a.6.6 0 0 0 1.200 0Z")
    val Tag = line("M4.500 5.500a1 1 0 0 1 1-1h6l8 8-7 7-8-8Z", "M8.500 8.500v.1")
    val Archive = line("M4.500 5h15v4h-15Z", "M6 9v9.500a1 1 0 0 0 1 1h10a1 1 0 0 0 1-1V9M10 13h4")
    val Upload = line("M12 14.500v-10M8 8l4-4 4 4", "M4.500 14v3.500a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2V14")
    val Calendar = line("M6 6h12a1.500 1.500 0 0 1 1.500 1.500v10.500a1.500 1.500 0 0 1-1.500 1.500H6A1.500 1.500 0 0 1 4.500 18V7.500A1.500 1.500 0 0 1 6 6Z", "M4.500 10.500h15M8.500 4v3.500M15.500 4v3.500")
    val Moon = line("M19 14.200A7.500 7.500 0 0 1 9.800 5a7.500 7.500 0 1 0 9.200 9.200Z")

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

/** 当前选用的图标。 */
val LocalAppIcon = compositionLocalOf { AppIcon() }

/** App 标志，与桌面图标是同一款。 */
@Composable
fun BrandMark(size: Dp, modifier: Modifier = Modifier, icon: AppIcon = LocalAppIcon.current) {
    val shape = RoundedCornerShape(size * 0.23f)
    Box(modifier.size(size).clip(shape).border(0.5.dp, palette.line, shape), Alignment.Center) {
        // 桌面图标的图形四周留有被系统裁掉的边，这里放大到只显示中间部分。
        listOf(icon.tile, icon.mark).forEach { Image(painterResource(it), null, Modifier.requiredSize(size * 1.5f)) }
    }
}
