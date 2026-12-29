package com.norhaven.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.norhaven.app.data.ApiException
import com.norhaven.app.data.PitDetail
import com.norhaven.app.data.PitFile
import com.norhaven.app.data.PitHome
import com.norhaven.app.data.PitMail
import com.norhaven.app.data.objects
import com.norhaven.app.data.readable
import com.norhaven.app.data.segment
import com.norhaven.app.data.toPitDetail
import com.norhaven.app.data.toPitHome
import com.norhaven.app.data.toPitMail
import java.io.IOException
import java.net.URLConnection
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

enum class PitFilter(val value: String?, val label: String) { ALL(null, "全部"), UNREAD("unread", "未读"), CODE("code", "验证码") }

/** 看哪些邮件；[address] 为空时是全部地址。 */
data class PitView(val address: String? = null, val filter: PitFilter = PitFilter.ALL, val keyword: String = "")

/** 已经读到的邮件；[next] 是下一页从哪里开始，没有更多时为空。 */
data class PitList(val items: List<PitMail> = emptyList(), val next: Int? = null, val loaded: Boolean = false)

/** 直接来自 Mailpit 的邮件，与“邮件”模块互不相干。 */
class MailpitModel(private val model: AppModel, private val panel: PanelModel) {
    var home by mutableStateOf<PitHome?>(null)
        private set
    var list by mutableStateOf(PitList())
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var view by mutableStateOf(PitView())
        private set

    /** “地址”页的搜索。 */
    var addressKeyword by mutableStateOf("")
    private var turning = false

    fun clear() {
        home = null
        list = PitList()
        error = null
        view = PitView()
        addressKeyword = ""
    }

    /** 换了范围后，页面会随着 [view] 重新读取。 */
    fun show(next: PitView) {
        if (next == view) return
        view = next
        list = PitList()
    }

    suspend fun load() {
        val from = panel.service?.id
        val wanted = view
        // 输入停顿后再搜索。
        if (wanted.keyword.isNotEmpty() && !list.loaded) delay(300)
        try {
            coroutineScope {
                val top = async { readHome { path, query -> panel.read(path, query) } }
                val (items, next) = page(0, wanted)
                val latest = top.await()
                if (panel.service?.id != from) return@coroutineScope
                home = latest
                if (view == wanted) {
                    // 静默刷新时保留已经翻出来的更早内容。
                    val edge = items.lastOrNull()?.at
                    val known = items.mapTo(HashSet()) { it.id }
                    val older = if (next == null || edge == null) emptyList() else list.items.drop(items.size).filter { it.id !in known && it.at?.isBefore(edge) == true }
                    list = PitList(items + older, if (older.isEmpty()) next else list.next, true)
                }
                error = null
            }
        } catch (failure: IOException) {
            if (panel.service?.id == from) error = failure.readable()
        }
    }

    /** 快滑到底时读取下一页；读不到时下次再试。 */
    suspend fun more() {
        val start = list.next ?: return
        if (turning) return
        turning = true
        val wanted = view
        val from = panel.service?.id
        try {
            val (items, next) = page(start, wanted)
            if (view == wanted && panel.service?.id == from) {
                val known = list.items.mapTo(HashSet()) { it.id }
                list = list.copy(items = list.items + items.filter { it.id !in known }, next = next)
            }
        } catch (failure: IOException) {
            error = failure.readable()
        } finally {
            turning = false
        }
    }

    private suspend fun page(start: Int, view: PitView): Pair<List<PitMail>, Int?> {
        val reply = panel.read("messages", mapOf("start" to "$start", "filter" to view.filter.value, "address" to view.address, "keyword" to view.keyword.trim().ifEmpty { null }))
        val found = reply as? JSONObject ?: throw ApiException(0, "返回的内容无法识别")
        return found.objects("items").map { it.toPitMail() } to if (found.isNull("next")) null else found.getInt("next")
    }

    // ---------- 邮件 ----------

    /** 列表里已有的内容，详情还没读到时先显示。 */
    fun known(id: String): PitMail? = (list.items + home?.codes.orEmpty()).firstOrNull { it.id == id }

    /** 读取失败时抛出异常；读过以后 Mailpit 会把它标为已读。 */
    suspend fun read(id: String): PitDetail {
        val detail = (panel.read("message/${segment(id)}") as? JSONObject ?: throw ApiException(0, "返回的内容无法识别")).toPitDetail()
        if (known(id)?.unread == true) {
            list = list.copy(items = list.items.map { if (it.id == id) it.copy(unread = false) else it })
            home = home?.let { now ->
                now.copy(unread = maxOf(0, now.unread - 1), codes = now.codes.filter { it.id != id }, addresses = now.addresses.map { if (it.address in detail.mail.to) it.copy(unread = maxOf(0, it.unread - 1)) else it })
            }
        }
        model.hub.refreshServices()
        return detail
    }

    suspend fun delete(mail: PitMail): String? = panel.send("POST", "messages/delete", JSONObject().put("ids", JSONArray().put(mail.id)), "已删除")

    suspend fun markAllRead(): String? = panel.send("POST", "messages/read", JSONObject().put("all", true), "已全部标为已读")

    /** 清空一个地址收到的邮件；[address] 为空时清空全部。 */
    suspend fun clear(address: String?): String? {
        val body = if (address == null) JSONObject().put("all", true) else JSONObject().put("address", address)
        return panel.send("POST", "messages/clear", body) { reply ->
            if (address == null || view.address == address) show(PitView())
            model.show("已清空 ${(reply as? JSONObject)?.optInt("deleted") ?: 0} 封邮件")
        }
    }

    fun download(mail: String, file: PitFile) {
        val api = model.api() ?: return
        val service = panel.service?.id ?: return
        model.show("正在下载 ${file.name}")
        model.saveFile(file.name, URLConnection.guessContentTypeFromName(file.name) ?: "application/octet-stream") { api.downloadFile(service, mail, file.id, it) }
    }

    companion object {
        private val CODE_LIFE = Duration.ofHours(1)

        /** 未读、今天收到几封、一小时内的验证码和各个地址。 */
        suspend fun readHome(get: suspend (String, Map<String, String?>) -> Any?): PitHome {
            val since = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant()
            val home = (get("home", mapOf("since" to "$since")) as? JSONObject ?: throw ApiException(0, "返回的内容无法识别")).toPitHome()
            val edge = Instant.now() - CODE_LIFE
            return home.copy(codes = home.codes.filter { it.at?.isAfter(edge) == true }.take(3))
        }
    }
}
