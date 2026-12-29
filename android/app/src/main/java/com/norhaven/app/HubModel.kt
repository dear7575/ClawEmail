package com.norhaven.app

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.norhaven.app.data.ApiException
import com.norhaven.app.data.HubService
import com.norhaven.app.data.LoginForm
import com.norhaven.app.data.LoginReply
import com.norhaven.app.data.Node
import com.norhaven.app.data.NodeHistory
import com.norhaven.app.data.Notice
import com.norhaven.app.data.NoticeLevel
import com.norhaven.app.data.NoticePage
import com.norhaven.app.data.NoticeSource
import com.norhaven.app.data.OTHER_AREA
import com.norhaven.app.data.ServiceAction
import com.norhaven.app.notify.Notifier
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 通知列表的筛选，同一时间只选一项。 */
data class NoticeFilter(val label: String, val unread: Boolean = false, val alert: Boolean = false, val sourceId: String? = null)

/** 节点的排序；离线的始终在最前。 */
enum class NodeSort(val label: String) { NAME("名称"), CPU("CPU 占用"), RAM("内存占用"), DISK("硬盘占用"), SPEED("网速") }

/** 管理中心的内容：接入的服务、节点和通知。 */
class HubModel(private val model: AppModel, private val scope: CoroutineScope) {
    /** 接入的服务；null 表示还没读到。 */
    var services by mutableStateOf<List<HubService>?>(null)
        private set
    var servicesError by mutableStateOf<String?>(null)
        private set

    /** 服务器能否保存账号登录信息；旧版服务器不支持时为 null。 */
    var encryption by mutableStateOf<Boolean?>(null)
        private set

    /** 在用的服务。 */
    val active by derivedStateOf { services?.filter { it.enabled } }
    val komari by derivedStateOf { active?.filter { it.isKomari } }
    val allKomari get() = services.orEmpty().filter { it.isKomari }

    /** 用管理员账号登录了的 Komari，可以管理节点；登录失效时只能查看。 */
    val admins by derivedStateOf { komari.orEmpty().filter { it.signed && !it.needsLogin } }
    val nodes by derivedStateOf { active.orEmpty().flatMap { it.nodes.orEmpty() } }

    // 节点列表的筛选。
    var onlyOffline by mutableStateOf(false)
        private set
    var area by mutableStateOf<String?>(null)
        private set
    var group by mutableStateOf<String?>(null)
    var sort by mutableStateOf<NodeSort?>(null)
    var nodeKeyword by mutableStateOf("")

    /** 正在查看的节点，为空时没有打开。 */
    var openNode by mutableStateOf<Node?>(null)

    var notices by mutableStateOf(ListState<Notice>())
        private set
    var recent by mutableStateOf<List<Notice>>(emptyList())
        private set
    var recentLoaded by mutableStateOf(false)
        private set
    var unread by mutableStateOf(0)
        private set
    var filter by mutableStateOf(ALL)
        private set
    var keyword by mutableStateOf("")
        private set
    var opened by mutableStateOf<Notice?>(null)

    var sources by mutableStateOf<List<NoticeSource>?>(null)
        private set
    var sourcesError by mutableStateOf<String?>(null)
        private set

    /** 正在修改连接设置的服务；[NEW] 表示接入新的，[newKind] 是要接入的种类。 */
    var editingService by mutableStateOf<String?>(null)
    var newKind by mutableStateOf("")

    private var servicesJob: Job? = null
    private var recentJob: Job? = null
    private var noticesJob: Job? = null

    fun clear() {
        listOf(servicesJob, recentJob, noticesJob).forEach { it?.cancel() }
        services = null
        servicesError = null
        encryption = null
        showArea(null)
        group = null
        sort = null
        nodeKeyword = ""
        openNode = null
        notices = ListState()
        recent = emptyList()
        recentLoaded = false
        unread = 0
        filter = ALL
        keyword = ""
        opened = null
        sources = null
        sourcesError = null
        editingService = null
        newKind = ""
    }

    fun reload() {
        loadServices()
        loadRecent()
        if (notices.loaded || model.tab == Tab.NOTICES) loadNotices(reset = false)
        loadSources()
    }

    suspend fun join() = listOf(servicesJob, recentJob, noticesJob).forEach { it?.join() }

    /** 旧版服务器没有这些接口。 */
    private fun failure(error: IOException) =
        if ((error as? ApiException)?.code == 404) "服务器还没有更新到 2.0，更新后就能使用" else model.failure(error)

    // ---------- 服务和节点 ----------

    /** 上一次还没读完时不重复读取。 */
    fun loadServices() {
        val api = model.api() ?: return
        if (servicesJob?.isActive == true) return
        servicesJob = scope.launch {
            try {
                val overview = api.hubOverview()
                val first = services == null
                services = overview.services
                if (first && model.tab == Tab.HOME) model.board.load()
                encryption = overview.encryption
                servicesError = null
                model.followService(overview.services)
                if (!recentLoaded) loadRecent()
                openNode = openNode?.let { old -> nodes.firstOrNull { it.key == old.key } ?: old }
                if (group != null && nodes.none { it.group == group }) group = null
                if (area != null && nodes.none { it.area == area }) area = null
                if (nodes.all { it.online }) onlyOffline = false
            } catch (error: IOException) {
                servicesError = failure(error)
            }
        }
    }

    fun showArea(value: String?) {
        area = value
        onlyOffline = false
    }

    fun showOffline() {
        area = null
        onlyOffline = true
    }

    /** 分组和其中的节点数，没有分组的节点不计。 */
    val nodeGroups get() = nodes.filter { it.group.isNotEmpty() }.groupingBy { it.group }.eachCount().toList()

    /** 当前分组里的节点，筛选项上的数量按它计算。 */
    val groupNodes get() = if (group == null) nodes else nodes.filter { it.group == group }

    /** 大洲和其中的节点数，多的在前。 */
    val areas get() = groupNodes.groupingBy { it.area }.eachCount().toList().sortedWith(compareBy({ it.first == OTHER_AREA }, { -it.second }))

    val shownNodes: List<Node>
        get() {
            val word = nodeKeyword.trim()
            val picked = groupNodes.filter {
                (!onlyOffline || !it.online) && (area == null || it.area == area) &&
                    (word.isEmpty() || it.name.contains(word, true) || it.region.equals(word, true) || it.group.contains(word, true))
            }
            val sorted = when (sort) {
                null -> picked
                NodeSort.NAME -> picked.sortedBy { it.name.lowercase() }
                NodeSort.CPU -> picked.sortedByDescending { it.cpu ?: -1.0 }
                NodeSort.RAM -> picked.sortedByDescending { it.ramShare ?: -1.0 }
                NodeSort.DISK -> picked.sortedByDescending { it.diskShare ?: -1.0 }
                NodeSort.SPEED -> picked.sortedByDescending { (it.netIn ?: 0) + (it.netOut ?: 0) }
            }
            return sorted.sortedBy { it.online }
        }

    /** 读取失败时抛出异常。 */
    suspend fun history(node: Node, hours: Int): NodeHistory = model.api()?.nodeHistory(node, hours) ?: throw ApiException(0, "请先登录")

    /** 能连上时返回节点数，否则返回失败原因。 */
    suspend fun test(url: String, secret: String): Pair<Int?, String?> {
        var count: Int? = null
        val error = model.action { count = it.testService(url, secret) }
        return count to error
    }

    /** [secret] 为空时，修改保留原来的密钥，新建按公开站点处理；从登录改成只查看时也当作公开站点。 */
    suspend fun saveService(old: HubService?, name: String, url: String, secret: String): String? = model.action { api ->
        val saved = api.saveService(old?.id, name, url, secret.ifBlank { null } ?: if (old == null || old.signed) "" else null)
        val others = services.orEmpty()
        services = if (old == null) others + saved else others.map { if (it.id == saved.id) saved else it }
        refresh()
        model.show(if (old == null) "已添加 ${saved.name}" else "已保存")
    }

    /** 登录并保存服务；[onCode] 在还需要验证码时调用。 */
    suspend fun login(old: HubService?, form: LoginForm, onCode: (LoginReply) -> Unit): String? = model.action { api ->
        val reply = api.loginService(old?.id, form)
        if (reply.service != null) loggedIn(old, reply.service) else onCode(reply)
    }

    suspend fun enterCode(old: HubService?, ticket: String, code: String): String? = model.action { api ->
        api.enterServiceCode(ticket, code).service?.let { loggedIn(old, it) }
    }

    private fun loggedIn(old: HubService?, saved: HubService) {
        // 概况要等下一次读取，先显示为正在读取。
        services = services.orEmpty().filter { it.id != saved.id } + saved
        refresh()
        if (saved.kind == "mailpit") model.mail.regroup()
        model.show(if (old == null) "已接入 ${saved.name}" else if (old.isKomari && !old.signed) "已登录 ${saved.name}" else "已重新登录 ${saved.name}")
    }

    /** 在服务里做了修改后，重新读取它的概况。 */
    fun refreshServices() {
        servicesJob?.cancel()
        loadServices()
    }

    /** 读取失败时抛出异常。 */
    suspend fun actions(service: HubService): List<ServiceAction> = model.api()?.serviceActions(service.id) ?: throw ApiException(0, "请先登录")

    /** 用账号接入的服务只改名称，不用重新登录。 */
    suspend fun rename(old: HubService, name: String): String? = model.action { api ->
        val saved = api.saveService(old.id, name, old.baseUrl, null)
        services = services?.map { if (it.id == saved.id) it.copy(name = saved.name) else it }
        refresh()
        model.show("已保存")
    }

    /** 先改界面，保存失败再恢复。 */
    fun enable(targets: List<HubService>, on: Boolean) {
        fun mark(ids: Set<String>, value: Boolean) {
            services = services?.map { if (it.id in ids) it.copy(enabled = value) else it }
            services?.let(model::followService)
        }
        servicesJob?.cancel()
        mark(targets.mapTo(HashSet()) { it.id }, on)
        scope.launch {
            for (service in targets) {
                var known = true
                val error = model.action { known = it.enableService(service.id, on) } ?: if (known) null else OLD_SERVER
                if (error != null) {
                    mark(setOf(service.id), !on)
                    model.show(error)
                }
            }
            refresh()
            model.board.load()
        }
    }

    suspend fun deleteService(service: HubService): String? = model.action { api ->
        api.deleteService(service.id)
        services = services?.filter { it.id != service.id }
        services?.let(model::followService)
        refresh()
        if (service.kind == "mailpit") model.mail.regroup()
        model.show("已移除 ${service.name}")
    }

    /** 服务有变动后重新读取；正在进行的读取可能还是旧内容，先停掉。 */
    private fun refresh() {
        servicesJob?.cancel()
        loadServices()
        loadSources()
    }

    // ---------- 通知 ----------

    val filters: List<NoticeFilter>
        get() = listOf(ALL, UNREAD, ALERT) + sources.orEmpty().filter { it.lastAt != null }.sortedByDescending { it.lastAt }.take(MAX_CHIPS).map { NoticeFilter(it.name, sourceId = it.id) }

    /** 处理过通知里的按钮后，重新读取通知上的按钮。 */
    fun refreshNotices() {
        loadRecent()
        if (notices.loaded) loadNotices(reset = false)
    }

    private fun loadRecent() {
        val api = model.api() ?: return
        recentJob?.cancel()
        recentJob = scope.launch {
            try {
                val page = api.notices(limit = RECENT)
                recent = page.items
                recentLoaded = true
                unread = page.unread
            } catch (error: IOException) {
                // 总览里少一块内容即可，不另外提示。
                failure(error)
            }
        }
    }

    fun choose(next: NoticeFilter) {
        filter = next
        loadNotices(reset = true)
    }

    /** 只看一个来源的通知。 */
    fun showSource(source: NoticeSource) {
        model.tab = Tab.NOTICES
        choose(NoticeFilter(source.name, sourceId = source.id))
    }

    fun search(text: String) {
        keyword = text
        loadNotices(reset = true, wait = 300)
    }

    fun loadNotices(reset: Boolean, wait: Long = 0) {
        if (reset) notices = ListState(loading = true)
        noticesJob?.cancel()
        noticesJob = scope.launch {
            delay(wait)
            fetch(0)
        }
    }

    fun moreNotices() {
        if (notices.loading || !notices.hasMore || noticesJob?.isActive == true) return
        notices = notices.copy(loading = true)
        noticesJob = scope.launch { fetch(notices.offset) }
    }

    private suspend fun fetch(offset: Int) {
        val api = model.api() ?: return
        try {
            val page: NoticePage = api.notices(PAGE, offset, unread = filter.unread, alert = filter.alert, sourceId = filter.sourceId, keyword = keyword)
            unread = page.unread
            val before = if (offset == 0) emptyList() else notices.items
            val known = before.mapTo(HashSet()) { it.id }
            val merged = before + page.items.filter { it.id !in known }
            // 静默刷新时保留已经翻出来的更早内容。
            val edge = merged.lastOrNull()?.id
            val older = if (offset == 0 && edge != null) notices.items.filter { it.id < edge } else emptyList()
            notices = ListState(merged + older, if (older.isEmpty()) offset + page.items.size else notices.offset, page.total, loaded = true)
        } catch (error: IOException) {
            notices = notices.copy(loading = false, loaded = true, error = failure(error))
        }
    }

    fun open(notice: Notice) {
        opened = notice
        markRead(notice)
    }

    /** 从系统通知打开。 */
    fun open(id: Long) {
        model.tab = Tab.NOTICES
        val known = (notices.items + recent).firstOrNull { it.id == id }
        if (known != null) return open(known)
        val api = model.api() ?: return
        scope.launch {
            try {
                // 只取它和更新的通知，最后一条就是它。
                api.notices(limit = 200, after = id - 1).items.firstOrNull { it.id == id }?.let(::open) ?: model.show("这条通知已被删除")
            } catch (error: IOException) {
                model.show(failure(error))
            }
        }
    }

    fun markRead(notice: Notice) {
        Notifier.cancelNotice(model.getApplication(), notice.id)
        if (!notice.unread) return
        val api = model.api() ?: return
        change { if (it.id == notice.id) it.copy(unread = false) else it }
        unread = maxOf(0, unread - 1)
        scope.launch {
            try {
                api.readNotices(notice.id)
            } catch (error: IOException) {
                failure(error)
                loadRecent()
            }
        }
    }

    /** 选了来源时只标记这个来源的。 */
    suspend fun markAllRead(): String? = model.action { api ->
        val count = api.readNotices(sourceId = filter.sourceId)
        if (filter.sourceId == null) Notifier.cancelNotices(model.getApplication())
        change { if (filter.sourceId == null || it.sourceId == filter.sourceId) it.copy(unread = false) else it }
        loadRecent()
        loadNotices(reset = filter.unread)
        model.show(if (count > 0) "已标记 $count 条为已读" else "没有未读通知")
    }

    suspend fun delete(notice: Notice): String? = model.action { api ->
        api.deleteNotice(notice.id)
        Notifier.cancelNotice(model.getApplication(), notice.id)
        if (opened?.id == notice.id) opened = null
        notices = notices.copy(items = notices.items.filter { it.id != notice.id }, offset = maxOf(0, notices.offset - 1), total = maxOf(0, notices.total - 1))
        loadRecent()
        model.show("已删除")
    }

    private fun change(block: (Notice) -> Notice) {
        notices = notices.copy(items = notices.items.map(block))
        recent = recent.map(block)
    }

    // ---------- 来源 ----------

    fun loadSources() {
        val api = model.api() ?: return
        scope.launch {
            try {
                sources = api.noticeSources()
                sourcesError = null
            } catch (error: IOException) {
                sourcesError = failure(error)
            }
        }
    }

    /** 脚本，每个都是一个模块。 */
    val scripts get() = sources.orEmpty().filter { it.fromScript }

    fun source(id: String?) = sources?.firstOrNull { it.id == id }

    /** 添加后打开它的设置，里面有要填进脚本的地址。 */
    suspend fun addSource(name: String): String? = model.action { api ->
        val added = api.addSource(name)
        sources = sources.orEmpty() + added
        model.editingModule = "menu-${added.id}"
        model.openSettings(SettingsPage.MODULE)
        model.show("已添加 ${added.name}")
    }

    /** 先改界面，保存失败再恢复。 */
    fun enable(source: NoticeSource, on: Boolean) {
        keep(source.copy(enabled = on))
        scope.launch {
            var known = true
            val error = model.action { known = it.enableSource(source.id, on).enabled == on } ?: if (known) null else OLD_SERVER
            if (error != null) {
                keep(source)
                model.show(error)
            }
        }
    }

    suspend fun saveSource(value: NoticeSource): String? = model.action { api -> keep(api.saveSource(value)) }

    fun setLevel(source: NoticeSource, level: NoticeLevel) = change(source.copy(level = level))

    /** 先改界面，保存失败再恢复。 */
    fun change(value: NoticeSource) {
        val old = source(value.id)
        keep(value)
        scope.launch {
            saveSource(value)?.let {
                if (old != null) keep(old)
                model.show(it)
            }
        }
    }

    suspend fun renewToken(source: NoticeSource): String? = model.action { api ->
        keep(api.renewToken(source.id))
        model.show("已更换 Token，记得改脚本")
    }

    suspend fun testSource(source: NoticeSource): String? = model.action { api ->
        api.testSource(source.id)
        loadRecent()
        model.show("已发送测试通知")
    }

    suspend fun deleteSource(source: NoticeSource): String? = model.action { api ->
        api.deleteSource(source.id)
        sources = sources?.filter { it.id != source.id }
        if (filter.sourceId == source.id) choose(ALL)
        model.show("已移除 ${source.name}")
    }

    private fun keep(value: NoticeSource) {
        sources = sources?.map { if (it.id == value.id) value else it }
    }

    companion object {
        val ALL = NoticeFilter("全部")
        val UNREAD = NoticeFilter("未读", unread = true)
        val ALERT = NoticeFilter("告警", alert = true)
        const val NEW = ""
        private const val PAGE = 50
        private const val RECENT = 5
        private const val OLD_SERVER = "服务器更新到 2.7 后才能停用"
        private const val MAX_CHIPS = 5
    }
}
