package com.norhaven.app.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** 推入页面的进度：0 为在屏幕右侧外，1 为完全展开。 */
typealias PushMotion = Animatable<Float, AnimationVector1D>

@Composable
fun rememberPush(open: Boolean): PushMotion = remember { Animatable(if (open) 1f else 0f) }

/** 上层页面推入时，下层随之左移一小段。 */
fun Modifier.beneath(vararg pushes: PushMotion) = graphicsLayer {
    translationX = -size.width * 0.16f * pushes.maxOf { it.value }
}

/** 从右侧推入的整页；手指从屏幕边缘返回时页面跟手移动。上面还盖着别的页面时 [backEnabled] 传 false。 */
@Composable
fun PushLayer(open: Boolean, push: PushMotion, onBack: () -> Unit, modifier: Modifier = Modifier, backEnabled: Boolean = true, content: @Composable () -> Unit) {
    val work = rememberCoroutineScope()
    var mounted by remember { mutableStateOf(open) }
    LaunchedEffect(open) {
        if (open) mounted = true
        push.animateTo(if (open) 1f else 0f, spring(1f, 420f, 0.001f))
        if (!open) mounted = false
    }
    PredictiveBackHandler(open && backEnabled) { events ->
        try {
            events.collect { push.snapTo(1f - it.progress * 0.4f) }
            onBack()
        } catch (cancelled: CancellationException) {
            work.launch { push.animateTo(1f) }
            throw cancelled
        }
    }
    if (!open && !mounted) return
    // 整层拦住点击，空白处不会点到下面的邮件；关闭动画期间本层也不再响应。
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = 0.16f * push.value) }.pointerInput(Unit) { detectTapGestures {} })
    Box(modifier.fillMaxSize().graphicsLayer { translationX = size.width * (1f - push.value) }.pointerInput(Unit) { detectTapGestures {} }) { content() }
    if (!open) Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures {} })
}

class SwipeAction(val icon: ImageVector, val text: String, val back: Color, val front: Color, val feel: Feel, val run: () -> Unit)

/** 当前露出操作按钮的那一行；整个 App 同时只展开一行。 */
val LocalOpenRow = compositionLocalOf<MutableState<Any?>> { error("缺少 LocalOpenRow") }

/** 列表滚动时收起已展开的行。 */
@Composable
fun CloseRowOnScroll(list: LazyListState) {
    val open = LocalOpenRow.current
    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) open.value = null }
}

/** 左右滑动露出操作按钮，松手后停住，点按钮才执行，不会滑一下就误删。[right] 为右滑露出，[left] 为左滑露出。 */
@Composable
fun SwipeRow(key: Any, right: SwipeAction?, left: SwipeAction?, modifier: Modifier = Modifier, content: @Composable (opened: Boolean, close: () -> Unit) -> Unit) {
    val vibrate = rememberFeel()
    val work = rememberCoroutineScope()
    val open = LocalOpenRow.current
    val place = remember(key) { Animatable(0f) }
    val width = with(LocalDensity.current) { 74.dp.toPx() }
    var reached by remember(key) { mutableStateOf(false) }
    val settle = spring<Float>(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)
    val mine = open.value == key

    fun close() {
        if (open.value == key) open.value = null
        work.launch { place.animateTo(0f, settle) }
    }
    LaunchedEffect(mine) { if (!mine && place.value != 0f) place.animateTo(0f, settle) }

    val moved by remember(key) { derivedStateOf { place.value.sign } }
    Box(modifier.fillMaxWidth().clipToBounds()) {
        val action = if (moved > 0) right else if (moved < 0) left else null
        if (action != null) {
            Column(
                Modifier.matchParentSize().wrapContentWidth(if (moved > 0) Alignment.Start else Alignment.End).width(74.dp).fillMaxHeight().background(action.back)
                    .tap(feel = action.feel) {
                        close()
                        action.run()
                    },
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Glyph(action.icon, 18.dp, tint = action.front)
                Label(action.text, Type.tag, color = action.front)
            }
        }
        Box(
            Modifier.offset { IntOffset(place.value.roundToInt(), 0) }.background(if (moved != 0f) palette.card else Color.Transparent).draggable(
                rememberDraggableState { amount ->
                    // 超出按钮宽度后越拉越沉。
                    val outside = abs(place.value) >= width && amount.sign == place.value.sign
                    val next = place.value + if (outside) amount * 0.25f else amount
                    val limit = width + width * 0.27f
                    val target = next.coerceIn(if (left == null) 0f else -limit, if (right == null) 0f else limit)
                    val far = abs(target) >= width * 0.4f
                    if (far && !reached) vibrate(Feel.REACH)
                    if (far || abs(target) < width * 0.25f) reached = far
                    // 立即执行，避免同一帧里的多次位移互相覆盖。
                    work.launch(start = CoroutineStart.UNDISPATCHED) { place.snapTo(target) }
                },
                Orientation.Horizontal,
                onDragStarted = {
                    reached = abs(place.value) >= width * 0.4f
                    if (open.value != key) open.value = null
                },
                onDragStopped = { speed ->
                    val side = place.value.sign
                    val outward = speed * side
                    val stay = side != 0f && (outward > 550f || (outward >= -350f && abs(place.value) >= width * 0.4f))
                    if (stay) open.value = key else if (open.value == key) open.value = null
                    work.launch { place.animateTo(if (stay) side * width else 0f, settle) }
                },
            )
        ) { content(mine || moved != 0f, ::close) }
    }
}

/** 手指在底部栏上左右滑动时逐格切换。 */
fun Modifier.scrub(count: Int, current: () -> Int, onMove: (Int) -> Unit) = pointerInput(count) {
    var x = 0f
    detectHorizontalDragGestures(onDragStart = { x = it.x }) { change, amount ->
        change.consume()
        x += amount
        val index = (x / (size.width / count) - 0.5f).roundToInt().coerceIn(0, count - 1)
        if (index != current()) onMove(index)
    }
}
