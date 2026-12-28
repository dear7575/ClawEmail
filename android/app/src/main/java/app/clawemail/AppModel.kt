package app.clawemail

import android.app.Application
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.clawemail.data.Api
import app.clawemail.data.ApiException
import app.clawemail.data.Attachment
import app.clawemail.data.DuckAccount
import app.clawemail.data.DuckAddress
import app.clawemail.data.MAILPIT
import app.clawemail.data.Mail
import app.clawemail.data.MailDetail
import app.clawemail.data.Mailbox
import app.clawemail.data.Session
import app.clawemail.data.Store
import app.clawemail.data.normalizeServer
import app.clawemail.data.readable
import app.clawemail.notify.Hub
import app.clawemail.notify.MailService
import app.clawemail.notify.Notifier
import app.clawemail.notify.copyText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.Duration
import java.time.Instant

enum class Tab { HOME, INBOX, DUCK, MORE }

enum class FilterKind { ALL, UNREAD, CODE, CONNECTION }

data class Filter(val kind: FilterKind, val label: String, val connectionId: String? = null)

data class HomeState(
    val codes: List<Mail> = emptyList(),
    val unread: List<Mail> = emptyList(),
    val earlier: List<Mail> = emptyList(),
    val unreadTotal: Int = 0,
    val loaded: Boolean = false,
    val error: String? = null,
)

data class ListState<T>(
    val items: List<T> = emptyList(),
    /** 已从服务器读取的条数，用作下一页的起点。 */
    val offset: Int = 0,
    val total: Int = 0,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
) {
    val hasMore get() = loaded && offset < total
}

data class DetailState(val id: Long, val mail: Mail?, val detail: MailDetail? = null, val error: String? = null)

@OptIn(FlowPreview::class)
class AppModel(app: Application) : AndroidViewModel(app) {
    val store = Store(app)

    var session by mutableStateOf(store.session())
        private set
    var locked by mutableStateOf(session != null && store.fingerprint)
    var toast by mutableStateOf<String?>(null)
        private set

    var tab by mutableStateOf(Tab.HOME)
    var refreshing by mutableStateOf(false)
        private set
    var scope by mutableStateOf<Mailbox?>(null)
        private set
    var mailboxes by mutableStateOf<List<Mailbox>>(emptyList())
        private set

    var home by mutableStateOf(HomeState())
        private set
    var filter by mutableStateOf(ALL)
        private set
    var keyword by mutableStateOf("")
        private set
    var inbox by mutableStateOf(ListState<Mail>())
        private set
    var detail by mutableStateOf<DetailState?>(null)
        private set

    var duckAccounts by mutableStateOf<List<DuckAccount>>(emptyList())
        private set
    var duckAccount by mutableStateOf<String?>(null)
        private set
    var duckKeyword by mutableStateOf("")
        private set
    var duck by mutableStateOf(ListState<DuckAddress>())
        private set

    private var homeJob: Job? = null
    private var inboxJob: Job? = null
    private var duckJob: Job? = null
    private var toastJob: Job? = null

    init {
        viewModelScope.launch { Hub.changes.debounce(400).collect { reload() } }
        reload()
    }

    val filters: List<Filter>
        get() {
            val claw = mailboxes.mapNotNull { it.connectionId }.filter { it != MAILPIT }.distinct()
            return buildList {
                add(ALL)
                add(UNREAD)
                add(CODE)
                claw.forEachIndexed { index, id -> add(Filter(FilterKind.CONNECTION, if (claw.size == 1) "Claw" else "Claw ${index + 1}", id)) }
                if (mailboxes.any { it.connectionId == MAILPIT }) add(Filter(FilterKind.CONNECTION, "Mailpit", MAILPIT))
            }
        }

    // ---------- 登录 ----------

    /** 登录成功返回 null，否则返回失败原因。 */
    suspend fun login(server: String, password: String): String? {
        val url = normalizeServer(server, allowHttp = BuildConfig.DEBUG)
            ?: return if (server.trim().startsWith("http://")) "为了保护密码，只支持 https 开头的地址" else "请填写正确的服务器地址"
        val next = Session(url, password)
        return try {
            Api(next).check()
            store.saveSession(next)
            session = next
            tab = Tab.HOME
            MailService.sync(getApplication())
            reload()
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            error.readable()
        }
    }

    fun logout() {
        val app = getApplication<Application>()
        listOf(homeJob, inboxJob, duckJob).forEach { it?.cancel() }
        store.clearSession()
        MailService.sync(app)
        Notifier.cancelAll(app)
        session = null
        home = HomeState()
        inbox = ListState()
        duck = ListState()
        duckAccounts = emptyList()
        mailboxes = emptyList()
        detail = null
        scope = null
        filter = ALL
        keyword = ""
        duckKeyword = ""
        duckAccount = null
    }

    // ---------- 列表 ----------

    /** 静默刷新当前内容，不清空已显示的列表。 */
    fun reload() {
        if (session == null) return
        loadHome()
        loadInbox(reset = false)
        if (mailboxes.isEmpty()) loadMailboxes()
        if (tab == Tab.DUCK || duck.loaded) loadDuck(reset = false)
    }

    /** 下拉刷新：让服务器先从各邮箱收取一次。 */
    fun pull() {
        val api = api() ?: return
        if (refreshing) return
        refreshing = true
        viewModelScope.launch {
            attempt { if (tab != Tab.DUCK) api.mails(limit = 1, connectionId = scope?.connectionId, mailbox = scope?.email, sync = true) }
            reload()
            loadMailboxes()
            listOf(homeJob, inboxJob, duckJob).forEach { it?.join() }
            refreshing = false
        }
    }

    fun chooseScope(mailbox: Mailbox?) {
        scope = mailbox
        if (mailbox != null && filter.kind == FilterKind.CONNECTION) filter = ALL
        home = HomeState()
        loadHome()
        loadInbox(reset = true)
    }

    private fun loadHome() {
        val api = api() ?: return
        homeJob?.cancel()
        homeJob = viewModelScope.launch {
            try {
                coroutineScope {
                    val recent = async { api.mails(limit = 40, connectionId = scope?.connectionId, mailbox = scope?.email) }
                    val unread = async { api.mails(limit = 20, unread = true, connectionId = scope?.connectionId, mailbox = scope?.email) }
                    home = buildHome(recent.await().items, unread.await().items, unread.await().total, Instant.now())
                }
            } catch (error: IOException) {
                home = home.copy(error = failure(error))
            }
        }
    }

    fun chooseFilter(next: Filter) {
        filter = next
        if (next.kind == FilterKind.CONNECTION) scope = null
        loadInbox(reset = true)
    }

    fun search(text: String) {
        keyword = text
        loadInbox(reset = true, wait = 300)
    }

    fun loadInbox(reset: Boolean, wait: Long = 0) {
        if (reset) inbox = ListState(loading = true)
        inboxJob?.cancel()
        inboxJob = viewModelScope.launch {
            delay(wait)
            fetchInbox(0)
        }
    }

    fun moreInbox() {
        if (inbox.loading || !inbox.hasMore || inboxJob?.isActive == true) return
        inbox = inbox.copy(loading = true)
        inboxJob = viewModelScope.launch { fetchInbox(inbox.offset) }
    }

    private suspend fun fetchInbox(offset: Int) {
        val api = api() ?: return
        val current = filter
        val onlyCodes = current.kind == FilterKind.CODE
        val limit = if (onlyCodes) CODE_SCAN / 2 else PAGE
        try {
            val page = api.mails(
                limit = limit,
                offset = offset,
                unread = current.kind == FilterKind.UNREAD,
                keyword = keyword,
                connectionId = scope?.connectionId ?: current.connectionId,
                mailbox = scope?.email,
            )
            val items = if (onlyCodes) page.items.filter { it.code != null } else page.items
            val total = if (onlyCodes) minOf(page.total, CODE_SCAN) else page.total
            inbox = if (offset == 0) {
                val merged = mergeHead(items, inbox.items)
                ListState(merged, if (merged.size > items.size) inbox.offset else page.items.size, total, loaded = true)
            } else {
                val known = inbox.items.mapTo(HashSet()) { it.id }
                inbox.copy(items = inbox.items + items.filter { it.id !in known }, offset = offset + page.items.size, total = total, loading = false, error = null)
            }
        } catch (error: IOException) {
            inbox = inbox.copy(loading = false, loaded = true, error = failure(error))
        }
    }

    private fun loadMailboxes() {
        val api = api() ?: return
        viewModelScope.launch { attempt { mailboxes = api.mailboxes().sortedWith(compareBy({ it.connectionId == MAILPIT }, { it.email })) } }
    }

    // ---------- 邮件 ----------

    fun open(id: Long) {
        val known = (home.codes + home.unread + home.earlier + inbox.items).firstOrNull { it.id == id }
        detail = DetailState(id, known)
        Notifier.cancelMail(getApplication(), id)
        loadDetail(id)
    }

    fun loadDetail(id: Long) {
        val api = api() ?: return
        viewModelScope.launch {
            try {
                val loaded = api.mail(id)
                if (detail?.id == id) detail = DetailState(id, loaded.mail, loaded)
                markRead(id)
                loadHome()
            } catch (error: IOException) {
                val message = if ((error as? ApiException)?.code == 404) "这封邮件已被删除" else failure(error)
                if (detail?.id == id) detail = detail?.copy(error = message)
            }
        }
    }

    fun closeDetail() {
        detail = null
    }

    private fun markRead(id: Long) {
        inbox = inbox.copy(items = inbox.items.map { if (it.id == id) it.copy(unread = false) else it })
    }

    /** 删除成功返回 null。 */
    suspend fun delete(id: Long): String? = action { api ->
        api.deleteMail(id)
        inbox = inbox.copy(items = inbox.items.filter { it.id != id }, offset = maxOf(0, inbox.offset - 1), total = maxOf(0, inbox.total - 1))
        if (detail?.id == id) detail = null
        Notifier.cancelMail(getApplication(), id)
        loadHome()
        show("已删除")
    }

    suspend fun reply(id: Long, body: String): String? = action { api ->
        api.reply(id, body)
        show("已发送")
    }

    fun download(mailId: Long, attachment: Attachment) {
        val api = api() ?: return
        show("正在下载 ${attachment.name}")
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            val target = resolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, attachment.name.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
                    put(MediaStore.Downloads.MIME_TYPE, attachment.type)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                },
            )
            if (target == null) {
                show("无法写入下载目录")
                return@launch
            }
            try {
                resolver.openOutputStream(target)!!.use { api.download(mailId, attachment.partId, it) }
                resolver.update(target, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                show("已保存到“下载”")
            } catch (error: IOException) {
                resolver.delete(target, null, null)
                show(failure(error))
            }
        }
    }

    fun copy(text: String, message: String, secret: Boolean = false) {
        copyText(getApplication(), text, secret)
        show(message)
    }

    // ---------- Duck ----------

    fun openDuck() {
        tab = Tab.DUCK
        if (!duck.loaded && !duck.loading) loadDuck(reset = true)
    }

    fun chooseDuckAccount(id: String?) {
        duckAccount = id
        loadDuck(reset = true)
    }

    fun searchDuck(text: String) {
        duckKeyword = text
        loadDuck(reset = true, wait = 300)
    }

    fun loadDuckAccounts() {
        val api = api() ?: return
        viewModelScope.launch { attempt { duckAccounts = api.duckAccounts() } }
    }

    fun loadDuck(reset: Boolean, wait: Long = 0) {
        if (reset) duck = ListState(loading = true)
        loadDuckAccounts()
        duckJob?.cancel()
        duckJob = viewModelScope.launch {
            delay(wait)
            fetchDuck(0)
        }
    }

    fun moreDuck() {
        if (duck.loading || !duck.hasMore || duckJob?.isActive == true) return
        duck = duck.copy(loading = true)
        duckJob = viewModelScope.launch { fetchDuck(duck.offset) }
    }

    private suspend fun fetchDuck(offset: Int) {
        val api = api() ?: return
        try {
            val page = api.duckAddresses(duckAccount, duckKeyword, PAGE, offset)
            val before = if (offset == 0) emptyList() else duck.items
            val known = before.mapTo(HashSet()) { it.id }
            duck = ListState(before + page.items.filter { it.id !in known }, offset + page.items.size, page.total, loaded = true)
        } catch (error: IOException) {
            duck = duck.copy(loading = false, loaded = true, error = failure(error))
        }
    }

    suspend fun createDuck(accountId: String, forwardTo: String?, note: String): String? = action { api ->
        val created = api.createDuckAddress(accountId, forwardTo, note)
        copy(created.address, "已生成并复制 ${created.address}")
        openDuck()
        loadDuck(reset = true)
    }

    // ---------- 设置 ----------

    fun setNotify(on: Boolean) {
        store.notify = on
        MailService.sync(getApplication())
    }

    // ---------- 工具 ----------

    fun show(message: String) {
        toast = message
        toastJob?.cancel()
        toastJob = viewModelScope.launch {
            delay(2600)
            toast = null
        }
    }

    private fun api(): Api? = session?.let(::Api)

    /** 密码在别处改过时回到登录页，其余错误返回提示文字。 */
    private fun failure(error: Throwable): String {
        if ((error as? ApiException)?.code == 401 && session != null) {
            logout()
            show("服务器密码已更改，请重新登录")
        }
        return error.readable()
    }

    private suspend fun attempt(block: suspend CoroutineScope.() -> Unit) {
        try {
            coroutineScope(block)
        } catch (error: IOException) {
            failure(error)
        }
    }

    private suspend fun action(block: suspend (Api) -> Unit): String? {
        val api = api() ?: return "请先登录"
        return try {
            block(api)
            null
        } catch (error: IOException) {
            failure(error)
        }
    }

    companion object {
        val ALL = Filter(FilterKind.ALL, "全部")
        val UNREAD = Filter(FilterKind.UNREAD, "未读")
        val CODE = Filter(FilterKind.CODE, "验证码")
        private const val PAGE = 50

        /** 验证码只在最近的这些邮件里找，更早的早已过期。 */
        const val CODE_SCAN = 200
        private val CODE_LIFE = Duration.ofHours(1)

        /** 首页先放一小时内的验证码，再是其余未读，最后是已读的近期邮件。 */
        fun buildHome(recent: List<Mail>, unread: List<Mail>, unreadTotal: Int, now: Instant): HomeState {
            val codes = recent.filter { it.code != null && it.at != null && it.at.isAfter(now - CODE_LIFE) }.take(3)
            val shown = codes.mapTo(HashSet()) { it.id }
            // 两次查询之间邮件可能刚被读过，避免同一封出现两次。
            val waiting = unread.mapTo(HashSet()) { it.id }
            return HomeState(
                codes = codes,
                unread = unread.filter { it.id !in shown }.take(6),
                earlier = recent.filter { !it.unread && it.id !in shown && it.id !in waiting }.take(12),
                unreadTotal = unreadTotal,
                loaded = true,
            )
        }

        /** 用最新一页替换列表开头，保留已加载的更早内容；开头范围内已消失的邮件会去掉。 */
        fun mergeHead(head: List<Mail>, old: List<Mail>): List<Mail> {
            val edge = head.lastOrNull()?.at ?: return head
            if (old.size <= head.size) return head
            val known = head.mapTo(HashSet()) { it.id }
            return head + old.filter { it.id !in known && it.at != null && it.at.isBefore(edge) }
        }
    }
}
