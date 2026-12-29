package com.norhaven.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * 能拖动排序的几行；拖过半行就与相邻的一行换位。
 *
 * [current] 每次都取最新顺序，一帧内连续移动也不会错；[row] 是行高，各行要一样高；[line] 是分隔线从哪里开始。
 */
@Composable
fun <T> Reorder(current: () -> List<T>, id: (T) -> Any, label: (T) -> String, row: Dp, onChange: (List<T>) -> Unit, line: Dp = 14.dp, firstLine: Boolean = true, content: @Composable (T, handle: @Composable () -> Unit) -> Unit) {
    val vibrate = rememberFeel()
    val change by rememberUpdatedState(onChange)
    val latest by rememberUpdatedState(current)
    var dragged by remember { mutableStateOf<Any?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    fun at(key: Any) = latest().indexOfFirst { id(it) == key }
    fun move(key: Any, by: Int) {
        val from = at(key)
        if (from >= 0) change(latest().toMutableList().apply { add((from + by).coerceIn(0, lastIndex), removeAt(from)) })
    }
    current().forEachIndexed { index, item ->
        val id = id(item)
        key(id) {
            val held = id == dragged
            val lift by animateFloatAsState(if (held) 1f else 0f, label = "lift")
            Column(
                Modifier.zIndex(if (held) 1f else 0f).graphicsLayer {
                    translationY = if (held) offset else 0f
                    shadowElevation = lift * 6.dp.toPx()
                }.background(if (held) palette.raised else Color.Transparent).semantics {
                    customActions = listOf(CustomAccessibilityAction("前移") { move(id, -1); true }, CustomAccessibilityAction("后移") { move(id, 1); true })
                },
            ) {
                if (firstLine || index > 0) Divider(line)
                content(item) {
                    Box(
                        Modifier.size(44.dp).pointerInput(id) {
                            val height = row.toPx()
                            detectDragGestures(
                                onDragStart = {
                                    dragged = id
                                    offset = 0f
                                    vibrate(Feel.HEAVY)
                                },
                                onDragEnd = { dragged = null },
                                onDragCancel = { dragged = null },
                            ) { event, amount ->
                                event.consume()
                                offset += amount.y
                                val step = if (offset > height / 2 && at(id) < latest().lastIndex) 1 else if (offset < -height / 2 && at(id) > 0) -1 else 0
                                if (step != 0) {
                                    move(id, step)
                                    offset -= step * height
                                    vibrate(Feel.SLIDE)
                                }
                            }
                        },
                        Alignment.Center,
                    ) { Glyph(Glyph.Handle, 18.dp, "拖动${label(item)}", palette.faint) }
                }
            }
        }
    }
}
