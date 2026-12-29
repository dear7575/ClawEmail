package com.norhaven.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.norhaven.app.data.Api
import com.norhaven.app.data.MenuButton
import com.norhaven.app.data.MenuPage
import com.norhaven.app.data.MenuReply
import com.norhaven.app.data.Notice
import com.norhaven.app.data.NoticeSource
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 脚本的菜单：发出指令或按钮操作，显示脚本返回的页面。 */
class MenuModel(private val model: AppModel, private val scope: CoroutineScope) {
    /** 正在打开的来源，为空时没有打开。 */
    var source by mutableStateOf<NoticeSource?>(null)
        private set

    /** 依次打开过的页面，最后一个是当前页。 */
    var pages by mutableStateOf<List<MenuPage>>(emptyList())
        private set

    /** 正在等待回应的按钮；空文字表示在打开或刷新页面。 */
    var busy by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val page get() = pages.lastOrNull()

    /** 菜单首页的标题；从通知直接进来时还不知道。 */
    private var home by mutableStateOf<String?>(null)
    val atHome get() = page != null && page?.title == home

    private var job: Job? = null
    private var seen = 0L

    fun open(target: NoticeSource) {
        show(target)
        load()
    }

    /** 按下通知里的按钮，直接打开它返回的页面。 */
    fun open(notice: Notice, button: MenuButton) {
        val page = notice.page ?: return
        val target = model.hub.source(notice.sourceId) ?: return model.show("这个来源已被删除")
        show(target)
        press(page, button)
    }

    private fun show(target: NoticeSource) {
        job?.cancel()
        source = target
        pages = emptyList()
        home = null
        error = null
        busy = null
        seen = 0
    }

    fun close() {
        job?.cancel()
        source = null
        busy = null
    }

    /** 打开菜单首页。 */
    fun load() = run("", toHome = true) { api, id -> api.openMenu(id) }

    fun press(button: MenuButton) = page?.let { press(it, button) }

    private fun press(on: MenuPage, button: MenuButton) {
        val data = button.data ?: return
        run(data, replace = button.stays, toHome = button.isHome) { api, id -> api.pressMenu(id, on.messageId, data) }
    }

    fun refresh() {
        val current = page ?: return load()
        val button = current.refresh ?: return
        run("", replace = true) { api, id -> api.pressMenu(id, current.messageId, button.data.orEmpty()) }
    }

    /** 返回上一页；已经是第一页时关闭。 */
    fun back() {
        val leaving = page
        // 确认页和结果页只对应一次操作，返回时跳过。
        val rest = pages.dropLast(1).dropLastWhile { it.refresh == null }
        if (rest.isEmpty()) {
            val target = source
            close()
            if (leaving?.cancel != null && target != null) scope.launch { cancel(target.id, leaving) }
            return
        }
        pages = rest
        val button = rest.last().refresh ?: return
        // 离开确认页等于放弃这次操作，要告诉脚本；上一页的内容可能也变了。
        run("", replace = true) { api, id ->
            if (leaving?.cancel != null) cancel(id, leaving)
            api.pressMenu(id, rest.last().messageId, button.data.orEmpty())
        }
    }

    private suspend fun cancel(id: String, page: MenuPage) {
        try {
            model.api()?.pressMenu(id, page.messageId, page.cancel?.data.orEmpty())
        } catch (error: IOException) {
            // 没取消成功也不要紧，操作凭证会自动过期。
            model.failure(error)
        }
    }

    private fun run(mark: String, replace: Boolean = false, toHome: Boolean = false, ask: suspend (Api, String) -> MenuReply) {
        val api = model.api() ?: return
        val target = source ?: return
        job?.cancel()
        busy = mark
        error = null
        job = scope.launch {
            try {
                val reply = ask(api, target.id)
                reply.toast?.let(model::show)
                if (toHome) reply.page?.let { home = it.title }
                reply.page?.let { put(it, replace) }
                // 通知上的按钮已经换成新的。
                if (reply.page != null && reply.page.messageId < FIRST_MESSAGE) model.hub.refreshNotices()
                busy = null
            } catch (problem: IOException) {
                busy = null
                val text = model.failure(problem)
                when {
                    pages.isEmpty() -> error = text
                    // 服务器重启后，之前的页面不能再操作。
                    EXPIRED in text -> {
                        model.show("页面已过期，已重新打开")
                        pages = emptyList()
                        load()
                    }
                    else -> model.show(text)
                }
            }
        }
    }

    private fun put(next: MenuPage, replace: Boolean) {
        seen = maxOf(seen, next.version)
        val same = pages.indexOfFirst { it.title == next.title }
        pages = when {
            same >= 0 -> pages.take(same) + next
            replace -> pages.dropLast(1) + next
            else -> pages + next
        }
    }

    /** 脚本可能先回应、稍后再改写页面，打开期间定时看一下。 */
    suspend fun follow() {
        val current = page ?: return
        val target = source ?: return
        if (busy != null) return
        try {
            val latest = model.api()?.menuPage(target.id, current.messageId) ?: return
            if (busy == null && page === current && latest.version > seen) put(latest, replace = true)
        } catch (error: IOException) {
            // 只是补充更新，失败时下次再看。
            model.failure(error)
        }
    }

    private companion object {
        const val EXPIRED = "已过期"

        /** 比它小的编号是通知，不是菜单消息。 */
        const val FIRST_MESSAGE = 1_000_000_000L
    }
}
