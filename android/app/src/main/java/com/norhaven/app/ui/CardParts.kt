package com.norhaven.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 模块首页最上面的大字和一行说明。 */
@Composable
fun Headline(title: String, facts: @Composable () -> Unit = {}) = Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 12.dp), Arrangement.spacedBy(4.dp)) {
    Label(title, Type.hello.digits, Modifier.semantics { heading() })
    facts()
}

/** 用圆点隔开的几句说明，各有各的颜色。 */
@Composable
fun FactLine(vararg facts: Pair<String, Color>) = Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
    facts.forEachIndexed { index, (text, color) ->
        if (index > 0) Label("·", Type.facts, color = palette.text3)
        Label(text, Type.facts.digits, Modifier.weight(1f, fill = false), color)
    }
}

/** 卡片里的标题行；有 [onClick] 时右侧有箭头，点一下进入。 */
@Composable
fun CardHead(title: String, value: String = "", color: Color = palette.text3, tile: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null) = Row(
    Modifier.fillMaxWidth().then(if (onClick != null) Modifier.tap(role = null, onClick = onClick) else Modifier).padding(horizontal = 14.dp, vertical = 10.dp),
    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
) {
    tile?.invoke()
    Label(title, Type.row.copy(fontWeight = FontWeight.SemiBold), Modifier.weight(1f).padding(vertical = 3.dp).semantics { heading() })
    if (value.isNotEmpty()) Label(value, Type.value.digits, color = color)
    if (onClick != null) Glyph(Glyph.Forward, 16.dp, tint = palette.faint)
}

/** 一个数字：[unit] 是跟在后面的小字。 */
class Figure(val value: String, val label: String, val unit: String = "", val color: Color? = null)

/** 把“12.4 MB/s”拆成数字和单位。 */
fun speedFigure(label: String, text: String) = Figure(text.substringBefore(' '), label, text.substringAfter(' ', ""))

/** 横排的几个数字，各占一样宽。 */
@Composable
fun Figures(vararg figures: Figure, top: Dp = 14.dp) = Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = top, bottom = 13.dp), Arrangement.spacedBy(8.dp)) {
    figures.forEach { figure ->
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Label(figure.value, Type.hello.copy(fontSize = 20.sp, lineHeight = 25.sp, letterSpacing = 0.sp).digits, Modifier.alignByBaseline(), figure.color ?: palette.text)
                if (figure.unit.isNotEmpty()) Label(figure.unit, Type.facts, Modifier.alignByBaseline(), palette.text2)
            }
            Label(figure.label, Type.facts, color = palette.text3)
        }
    }
}

/** 卡片里的一行：左边是色块，中间两行文字，右边是数值或按钮。 */
@Composable
fun CardRow(title: String, note: String, lead: (@Composable () -> Unit)? = null, titleColor: Color = palette.text, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().then(if (onClick != null) Modifier.tap(role = null, onClick = onClick) else Modifier).padding(horizontal = 14.dp, vertical = 9.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    lead?.invoke()
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Label(title, Type.row, color = titleColor)
        if (note.isNotEmpty()) Label(note, Type.facts.digits, color = palette.text3)
    }
    trailing()
}

/** 很长的列表逐行加载；首尾两行带圆角，连起来仍是一张卡片。 */
fun <T> LazyListScope.cardItems(items: List<T>, key: (T) -> Any, line: Dp = 60.dp, row: @Composable (T) -> Unit) = itemsIndexed(items, { _, it -> key(it) }) { index, item ->
    val first = if (index == 0) 15.dp else 0.dp
    val last = if (index == items.lastIndex) 15.dp else 0.dp
    Column(Modifier.animateItem().padding(horizontal = 16.dp).clip(RoundedCornerShape(first, first, last, last)).background(palette.card)) {
        if (index > 0) Divider(line)
        Box { row(item) }
    }
}
