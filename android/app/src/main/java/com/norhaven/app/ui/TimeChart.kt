package com.norhaven.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.Instant
import kotlin.math.abs
import kotlin.math.pow

/** 图上的一条线。 */
class ChartLine(val color: Color, val points: List<Pair<Instant, Double>>)

/** 比 [value] 大的整齐刻度，取 1、2、5 的倍数；[base] 为 1024 时按字节换算。 */
fun niceTop(value: Double, base: Double = 10.0): Double {
    if (value <= 0) return base
    var unit = 1.0
    if (base > 10) while (value > unit * 1000) unit *= base
    val scaled = value / unit
    var step = 10.0.pow(kotlin.math.floor(kotlin.math.log10(scaled)))
    if (step <= 0) step = 1.0
    return listOf(1.0, 2.0, 5.0, 10.0).map { it * step }.first { it >= scaled * 0.999 } * unit
}

/**
 * 按时间画的折线图，只有一条纵轴；中间没有数据时断开。
 *
 * 点按或左右滑动时用竖线标出 [picked] 处的数值，[onPick] 传回手指所在的时间。
 */
@Composable
fun TimeChart(
    lines: List<ChartLine>, start: Instant, end: Instant, top: Double, picked: Instant?, summary: String,
    label: (Double) -> String, timeLabel: (Instant) -> String, onPick: (Instant?) -> Unit,
) {
    val colors = palette
    val measurer = rememberTextMeasurer()
    val style = Type.tag.digits.copy(color = colors.text3)
    val pick by rememberUpdatedState(onPick)
    val span = Duration.between(start, end).toMillis().coerceAtLeast(1)
    fun timeAt(x: Float, width: Int): Instant = start.plusMillis((x / width * span).toLong().coerceIn(0, span))

    Canvas(
        Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = summary }
            .pointerInput(start) { detectTapGestures(onTap = { pick(timeAt(it.x, size.width)) }) }
            .pointerInput(start) { detectHorizontalDragGestures(onDragStart = { pick(timeAt(it.x, size.width)) }) { change, _ -> pick(timeAt(change.position.x, size.width)) } },
    ) {
        val foot = 20.dp.toPx()
        val head = 14.dp.toPx()
        val base = size.height - foot
        fun x(at: Instant) = Duration.between(start, at).toMillis().toFloat() / span * size.width
        fun y(value: Double) = base - (value / top).coerceIn(0.0, 1.0).toFloat() * (base - head)

        listOf(0.0, top / 2, top).forEach { drawLine(colors.line, Offset(0f, y(it)), Offset(size.width, y(it)), 1.dp.toPx() / 2) }
        val gap = span / GAP_PARTS
        lines.forEach { line ->
            val parts = mutableListOf<MutableList<Pair<Instant, Double>>>()
            line.points.forEach { point ->
                val last = parts.lastOrNull()?.last()
                if (last == null || Duration.between(last.first, point.first).toMillis() > gap) parts += mutableListOf(point) else parts.last() += point
            }
            parts.forEach { part ->
                if (part.size == 1) {
                    drawCircle(line.color, 2.dp.toPx(), Offset(x(part[0].first), y(part[0].second)))
                    return@forEach
                }
                val path = Path().apply { part.forEachIndexed { index, (at, value) -> if (index == 0) moveTo(x(at), y(value)) else lineTo(x(at), y(value)) } }
                if (lines.size == 1) {
                    val area = Path().apply {
                        addPath(path)
                        lineTo(x(part.last().first), base)
                        lineTo(x(part.first().first), base)
                        close()
                    }
                    drawPath(area, line.color.copy(alpha = 0.12f))
                }
                drawPath(path, line.color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        // 刻度写在横线右上方，不另占一列；垫一层底色，曲线经过时也能看清。
        listOf(top / 2, top).forEach { value ->
            val text = measurer.measure(label(value), style)
            val at = Offset(size.width - text.size.width, y(value) - text.size.height - 1.dp.toPx())
            val edge = 3.dp.toPx()
            drawRoundRect(colors.card.copy(alpha = 0.85f), Offset(at.x - edge, at.y), Size(text.size.width + edge, text.size.height.toFloat()), CornerRadius(edge))
            drawText(text, topLeft = at)
        }
        for (part in 0..4) {
            val at = start.plusMillis(span * part / 4)
            val text = measurer.measure(if (part == 4) "现在" else timeLabel(at), style)
            val left = (size.width * part / 4 - text.size.width / 2f).coerceIn(0f, size.width - text.size.width)
            drawText(text, topLeft = Offset(left, size.height - text.size.height))
        }
        if (picked != null) {
            drawLine(colors.text3, Offset(x(picked), head), Offset(x(picked), base), 1.dp.toPx())
            lines.forEach { line ->
                val value = nearest(line.points, picked, span)?.second ?: return@forEach
                drawCircle(colors.card, 6.dp.toPx(), Offset(x(picked), y(value)))
                drawCircle(line.color, 4.dp.toPx(), Offset(x(picked), y(value)))
            }
        }
    }
}

/** 离 [at] 最近的一个点；附近没有数据时为 null。 */
fun nearest(points: List<Pair<Instant, Double>>, at: Instant, spanMs: Long): Pair<Instant, Double>? =
    points.minByOrNull { abs(Duration.between(it.first, at).toMillis()) }?.takeIf { abs(Duration.between(it.first, at).toMillis()) <= spanMs / GAP_PARTS }

// 服务器把整段时间分成 120 份，连着四份没有数据才算断开。
private const val GAP_PARTS = 30
