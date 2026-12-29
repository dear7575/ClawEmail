package com.norhaven.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.norhaven.app.data.ApiException
import com.norhaven.app.data.HubService
import org.json.JSONObject

/** 服务里的一个页面，例如 proxy-hosts 的 3 号。 */
data class Spot(val page: String, val id: String? = null)

/** 正在查看的服务：打开了哪些页面，以及读取和修改它的内容。 */
class PanelModel(private val model: AppModel) {
    /** 正在看或刚看过的服务；切换到别的模块后内容还留着，回来时不用重新等。 */
    var service by mutableStateOf<HubService?>(null)
        private set

    /** 底栏页面上面依次打开的页面。 */
    var pages by mutableStateOf<List<Spot>>(emptyList())
        private set

    /** 每次修改后加一，页面据此重新读取。 */
    var version by mutableIntStateOf(0)
        private set

    val npm = NpmModel(model, this)
    val store = SubStoreModel(model, this)
    val renewlet = RenewletModel(this)
    val komari = KomariModel(this)
    val mailpit = MailpitModel(model, this)

    fun open(target: HubService, issue: String = "") {
        if (service?.id != target.id) clear()
        service = target
        pages = if (issue.isEmpty()) emptyList() else listOf(Spot(issue.substringBefore('/'), issue.substringAfter('/', "").ifEmpty { null }))
    }

    fun go(page: String, id: String? = null) {
        pages = pages + Spot(page, id)
    }

    /** 用新页面换掉当前页面，例如新建完成后直接看结果。 */
    fun swap(page: String, id: String? = null) {
        pages = pages.dropLast(1) + Spot(page, id)
    }

    /** 改名后，让下面打开着的页面跟着换。 */
    fun renamed(page: String, old: String, new: String) {
        pages = pages.map { if (it.page == page && it.id == old) Spot(page, new) else it }
    }

    fun back() {
        pages = pages.dropLast(1)
    }

    /** 换成刚读到的内容，例如改了名称。 */
    fun follow(latest: HubService) {
        service = latest
    }

    /** 退回到第 [depth] 层。 */
    fun backTo(depth: Int) {
        pages = pages.take(depth)
    }

    fun close() {
        clear()
        service = null
        pages = emptyList()
    }

    private fun clear() {
        npm.clear()
        store.clear()
        renewlet.clear()
        komari.clear()
        mailpit.clear()
    }

    fun reload() {
        version++
    }

    /** 用别的应用打开网址前，先确认是网页地址。 */
    fun isWeb(url: String) = url.startsWith("https://") || url.startsWith("http://")

    /** 读取失败时抛出异常。 */
    suspend fun read(path: String, query: Map<String, String?> = emptyMap()): Any? {
        val api = model.api() ?: throw ApiException(0, "请先登录")
        return api.outside(service?.id ?: throw ApiException(0, "这个服务已关闭"), "GET", path, query = query)
    }

    /** 用提交的内容查询，不修改任何东西；读取失败时抛出异常。 */
    suspend fun ask(path: String, body: JSONObject): Any? {
        val api = model.api() ?: throw ApiException(0, "请先登录")
        return api.outside(service?.id ?: throw ApiException(0, "这个服务已关闭"), "POST", path, body)
    }

    /** 修改内容，成功后提示 [done] 并重新读取；返回失败原因。 */
    suspend fun send(method: String, path: String, body: Any? = null, done: String? = null, use: (Any?) -> Unit = {}): String? {
        val id = service?.id ?: return "这个服务已关闭"
        return model.action { api ->
            use(api.outside(id, method, path, body))
            reload()
            model.hub.refreshServices()
            done?.let(model::show)
        }
    }

    companion object {
        /** 每个都单独作为一个模块的服务；几个 Komari 合成一个，不在这里。 */
        val KINDS = setOf("npm", "substore", "renewlet", "mailpit")
    }
}
