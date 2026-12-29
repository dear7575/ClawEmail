package com.norhaven.app.notify

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

enum class Link { OFF, CONNECTING, ONLINE, DENIED }

/** 后台连接与界面之间共享的状态。 */
object Hub {
    val link = MutableStateFlow(Link.OFF)

    /** App 是否正在屏幕上。 */
    @Volatile
    var visible = false

    /** 服务器上的邮件有变化，界面应刷新。 */
    val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
}
