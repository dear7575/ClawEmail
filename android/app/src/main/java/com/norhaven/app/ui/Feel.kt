package com.norhaven.app.ui

import android.view.View
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat

/** 震动的种类；旧系统不支持的会自动换成相近的一种。 */
enum class Feel(val constant: Int) {
    /** 切换页面、筛选和选项：最轻的一下。 */
    TICK(HapticFeedbackConstantsCompat.SEGMENT_TICK),

    /** 手指滑动经过每一格。 */
    SLIDE(HapticFeedbackConstantsCompat.SEGMENT_FREQUENT_TICK),

    /** 滑动到露出操作按钮的位置。 */
    REACH(HapticFeedbackConstantsCompat.GESTURE_THRESHOLD_ACTIVATE),

    /** 普通按钮。 */
    TAP(HapticFeedbackConstantsCompat.CONTEXT_CLICK),

    /** 复制成功、发送完成。 */
    DONE(HapticFeedbackConstantsCompat.CONFIRM),
    ON(HapticFeedbackConstantsCompat.TOGGLE_ON),
    OFF(HapticFeedbackConstantsCompat.TOGGLE_OFF),

    /** 删除、退出等需要留意的操作。 */
    HEAVY(HapticFeedbackConstantsCompat.LONG_PRESS),
}

/** 设置里关闭“按键震动”后为假。 */
val LocalFeelOn = staticCompositionLocalOf { true }

/** 返回用于震动的函数；手机系统里关闭了触感反馈时不会震动。 */
@Composable
fun rememberFeel(): (Feel) -> Unit {
    val view: View = LocalView.current
    val on = LocalFeelOn.current
    return remember(view, on) { { feel -> if (on) ViewCompat.performHapticFeedback(view, feel.constant) } }
}

/** 按压状态：按下时缩小，松开后回弹。[shrink] 须放在背景之前，整块按钮才会一起缩放。 */
class Press(val source: MutableInteractionSource, private val scale: State<Float>) {
    val shrink = Modifier.graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

@Composable
fun rememberPress(pressed: Float = 0.95f): Press {
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (down) pressed else 1f, spring(dampingRatio = 0.72f, stiffness = 620f), label = "press")
    return remember(source, scale) { Press(source, scale) }
}

/** 带震动的点击；传入 [press] 时同时有按压回弹。[shade] 为假时按下不变色。 */
@Composable
fun Modifier.tap(
    press: Press? = null,
    feel: Feel? = Feel.TAP,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    label: String? = null,
    shade: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val vibrate = rememberFeel()
    val source = press?.source ?: remember { MutableInteractionSource() }
    return clickable(source, if (shade) LocalIndication.current else null, enabled, label, role) {
        if (feel != null) vibrate(feel)
        onClick()
    }
}
