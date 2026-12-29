package app.clawemail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.clawemail.data.Api
import app.clawemail.data.ApiException
import app.clawemail.data.Attachment
import app.clawemail.data.Connection
import app.clawemail.data.DayCount
import app.clawemail.data.DuckAccount
import app.clawemail.data.DuckAddress
import app.clawemail.data.Listener
import app.clawemail.data.MAILPIT
import app.clawemail.data.Mail
import app.clawemail.data.MailDetail
import app.clawemail.data.MailStats
import app.clawemail.data.Mailbox
import app.clawemail.data.MailboxSummary
import app.clawemail.data.MailpitSettings
import app.clawemail.data.SyncSettings
import app.clawemail.notify.Notifier
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class FilterKind { ALL, UNREAD, CODE, CONNECTION }

data class Filter(val kind: FilterKind, val label: String, val connectionId: String? = null)

data class HomeState(
    val codes: List<Mail> = emptyList(),
    /** 最近收到的几封。 */
    val recent: List<Mail> = emptyList(),
    val unreadTotal: Int = 0,
    val loaded: Boolean = false,
    val error: String? = null,
)

/** 邮件相关的服务器设置；还没读到的项为 null。 */
data class MailServer(
    val connections: List<Connection>? = null,
    val sync: SyncSettings? = null,
    val mailpit: MailpitSettings? = null,
    val error: String? = null,
)

/** 还没发出的邮件，关掉写信面板后仍然保留。 */
data class Draft(
    val from: String? = null,
    val to: String = "",
    val cc: String = "",
    val bcc: String = "",
    val subject: String = "",
    val body: String = "",
    val html: Boolean = false,
)

data class DetailState(val id: Long, val mail: Mail?, val detail: MailDetail? = null, val error: String? = null)

/** 邮件模块的状态；移除后可以在“添加模块”里加回来。 */
enum class MailUse {
    ON, OFF, REMOVED;

    companion object {
        /** 没有保存过时是在用：从旧版升级上来的人一直有邮件。 */
        fun of(saved: String?) = entries.firstOrNull { it.name == saved } ?: ON
    }
}

/** 邮件模块：收件、Duck 地址、邮箱和它们的设置。停用后不读取任何内容。 */
class MailModel(private val app: AppModel, private val work: CoroutineScope) {
    var scope by mutableStateOf<Mailbox?>(null)
        private set
    var mailboxes by mutableStateOf<List<Mailbox>>(emptyList())
        private set

    var home by mutableStateOf(HomeState())
        private set

    /** 最近七天每天收到几封，最后一天是今天；还没读到时为空。 */
    var days by mutableStateOf<List<DayCount>>(emptyList())
        private set

    /** 收件页当前范围内的未读数。 */
    var scopeUnread by mutableStateOf(0)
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

    /** “邮箱”页的搜索。 */
    var boxKeyword by mutableStateOf("")
    var duck by mutableStateOf(ListState<DuckAddress>())
        private set

    var server by mutableStateOf(MailServer())
        private set
    var draft by mutableStateOf(Draft())

    private var homeJob: Job? = null
    private var inboxJob: Job? = null
    private var duckJob: Job? = null
    private var serverJob: Job? = null

    /** 是否在用，以及有没有从 App 里移除；只影响这部手机。 */
    var use by mutableStateOf(MailUse.of(app.store.mail))
        private set
    val on get() = use == MailUse.ON

    fun use(next: MailUse) {
        use = next
        app.store.mail = next.name
        if (on) reload() else {
            clear()
            Notifier.cancelMails(app.getApplication())
        }
    }

    // ---------- 读取 ----------

    fun clear() {
        listOf(homeJob, inboxJob, duckJob, serverJob).forEach { it?.cancel() }
        server = MailServer()
        draft = Draft()
        scopeUnread = 0
        home = HomeState()
        days = emptyList()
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

    /** 静默刷新当前内容，不清空已显示的列表。 */
    fun reload() {
        if (!on) return
        loadHome()
        loadInbox(reset = false)
        if (app.tab == Tab.INBOX) loadDays()
        if (mailboxes.isEmpty()) loadMailboxes()
        if (duck.loaded || app.tab == Tab.DUCK) loadDuck(reset = false)
        loadConnections()
    }

    /** 下拉刷新时让服务器先从各邮箱收取一次。 */
    suspend fun collect() {
        if (!on) return
        app.attempt { app.api()?.mails(limit = 1, connectionId = scope?.connectionId, mailbox = scope?.email, sync = true) }
    }

    suspend fun join() = listOf(homeJob, inboxJob, duckJob).forEach { it?.join() }

    /** 需要处理的事项里要提示断开的 Claw 账号。 */
    private fun loadConnections() {
        val api = app.api() ?: return
        // 先等结果再复制：直接写在 copy 里会用等待前的旧内容，盖掉这期间读到的其他设置。
        work.launch { app.attempt { api.connections().let { server = server.copy(connections = it) } } }
    }

    /** 打开邮件的设置时读取；各项互不影响，先到先显示。 */
    fun loadServer() {
        val api = app.api() ?: return
        if (!on) return
        loadMailboxes()
        loadDuckAccounts()
        serverJob?.cancel()
        server = server.copy(error = null)
        serverJob = work.launch {
            suspend fun read(block: suspend () -> Unit) {
                try {
                    block()
                } catch (error: IOException) {
                    val message = app.failure(error)
                    if (app.session != null) server = server.copy(error = message)
                }
            }
            launch { read { api.connections().let { server = server.copy(connections = it) } } }
            launch { read { api.syncSettings().let { server = server.copy(sync = it) } } }
            launch { read { api.mailpit().let { server = server.copy(mailpit = it) } } }
        }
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

    fun chooseScope(mailbox: Mailbox?) {
        scope = mailbox
        if (mailbox != null && filter.kind == FilterKind.CONNECTION) filter = ALL
        loadHome()
        loadInbox(reset = true)
    }

    /** 只看某个邮箱的邮件，清掉原来的筛选和搜索。 */
    fun showMailbox(box: Mailbox?) {
        keyword = ""
        filter = ALL
        chooseScope(box)
        openInbox()
        app.settings = null
    }

    fun openInbox(next: Filter = filter) {
        if (next != filter) chooseFilter(next)
        app.tab = Tab.INBOX
    }

    /** 先从服务器读取，避免复制到上次打开时的旧验证码。 */
    fun copyLatestCode() {
        work.launch {
            app.action { api ->
                val code = buildHome(api.mails(limit = 40).items, 0, Instant.now()).codes.firstOrNull()?.code
                if (code != null) app.copy(code, "已复制 $code", secret = true) else app.show("最近一小时没有收到验证码")
            }?.let(app::show)
        }
    }

    /** 收件页最上面的柱状图；读不到时不显示。 */
    fun loadDays() {
        val api = app.api() ?: return
        if (on) work.launch { app.attempt { api.daily(7).let { days = it } } }
    }

    private fun loadHome() {
        val api = app.api() ?: return
        homeJob?.cancel()
        homeJob = work.launch {
            try {
                coroutineScope {
                    // 总览始终看全部邮箱，收件页的未读数按所选邮箱计算。
                    val recent = async { api.mails(limit = 40) }
                    val unread = async { api.mails(limit = 1, unread = true).total }
                    val within = scope?.let { async { api.mails(limit = 1, unread = true, connectionId = it.connectionId, mailbox = it.email).total } } ?: unread
                    home = buildHome(recent.await().items, unread.await(), Instant.now())
                    scopeUnread = within.await()
                }
            } catch (error: IOException) {
                home = home.copy(error = app.failure(error))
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
        inboxJob = work.launch {
            delay(wait)
            fetchInbox(0)
        }
    }

    fun moreInbox() {
        if (inbox.loading || !inbox.hasMore || inboxJob?.isActive == true) return
        inbox = inbox.copy(loading = true)
        inboxJob = work.launch { fetchInbox(inbox.offset) }
    }

    private suspend fun fetchInbox(offset: Int) {
        val api = app.api() ?: return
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
            inbox = inbox.copy(loading = false, loaded = true, error = app.failure(error))
        }
    }

    fun loadMailboxes() {
        val api = app.api() ?: return
        work.launch { app.attempt { fetchMailboxes(api) } }
    }

    private suspend fun fetchMailboxes(api: Api) {
        mailboxes = api.mailboxes().sortedWith(compareBy({ it.fromMailpit }, { it.email }))
        // 正在查看的邮箱被删除后，回到全部邮箱。
        val current = scope ?: return
        if (mailboxes.none { it.key == current.key }) chooseScope(null)
    }

    // ---------- 邮件 ----------

    fun open(id: Long) {
        val known = (home.codes + home.recent + inbox.items).firstOrNull { it.id == id }
        detail = DetailState(id, known)
        Notifier.cancelMail(app.getApplication(), id)
        loadDetail(id)
    }

    fun loadDetail(id: Long) {
        val api = app.api() ?: return
        work.launch {
            try {
                val loaded = api.mail(id)
                if (detail?.id == id) detail = DetailState(id, loaded.mail, loaded)
                markRead(id)
                loadHome()
            } catch (error: IOException) {
                val message = if ((error as? ApiException)?.code == 404) "这封邮件已被删除" else app.failure(error)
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
    suspend fun delete(id: Long): String? = app.action { api ->
        api.deleteMail(id)
        inbox = inbox.copy(items = inbox.items.filter { it.id != id }, offset = maxOf(0, inbox.offset - 1), total = maxOf(0, inbox.total - 1))
        if (detail?.id == id) detail = null
        Notifier.cancelMail(app.getApplication(), id)
        loadHome()
        app.show("已删除")
    }

    suspend fun reply(id: Long, body: String, toAll: Boolean, html: Boolean): String? = app.action { api ->
        api.reply(id, body, toAll, html)
        app.show("已发送")
    }

    /** 发送草稿，成功后清空。 */
    suspend fun send(from: String): String? = app.action { api ->
        val mail = draft
        api.send(from, addresses(mail.to), addresses(mail.cc), addresses(mail.bcc), mail.subject, mail.body, mail.html)
        draft = Draft()
        app.show("已发送")
    }

    /** 把当前范围内的邮件全部标为已读。 */
    suspend fun markAllRead(): String? = app.action { api ->
        val count = api.markRead(keyword, rangeConnection, scope?.email)
        if (rangeConnection == null && keyword.isBlank()) Notifier.cancelMails(app.getApplication())
        loadHome()
        loadInbox(reset = filter.kind == FilterKind.UNREAD)
        app.show(if (count > 0) "已标记 $count 封为已读" else "没有未读邮件")
    }

    /** 从邮箱服务器上删除当前范围内的全部邮件。 */
    suspend fun clearInbox(): String? = app.action { api ->
        val (deleted, failed) = api.clear(keyword, rangeConnection, scope?.email)
        loadHome()
        loadInbox(reset = true)
        app.show(if (failed > 0) "已删除 $deleted 封，$failed 封删除失败" else "已清空 $deleted 封邮件")
    }

    private val rangeConnection get() = scope?.connectionId ?: filter.connectionId

    fun download(mailId: Long, attachment: Attachment) {
        val api = app.api() ?: return
        app.show("正在下载 ${attachment.name}")
        app.saveFile(attachment.name, attachment.type) { api.download(mailId, attachment.partId, it) }
    }

    // ---------- Duck ----------

    fun chooseDuckAccount(id: String?) {
        duckAccount = id
        loadDuck(reset = true)
    }

    fun searchDuck(text: String) {
        duckKeyword = text
        loadDuck(reset = true, wait = 300)
    }

    fun loadDuckAccounts() {
        val api = app.api() ?: return
        work.launch { app.attempt { duckAccounts = api.duckAccounts() } }
    }

    fun loadDuck(reset: Boolean, wait: Long = 0) {
        if (reset) duck = ListState(loading = true)
        loadDuckAccounts()
        duckJob?.cancel()
        duckJob = work.launch {
            delay(wait)
            fetchDuck(0)
        }
    }

    fun moreDuck() {
        if (duck.loading || !duck.hasMore || duckJob?.isActive == true) return
        duck = duck.copy(loading = true)
        duckJob = work.launch { fetchDuck(duck.offset) }
    }

    private suspend fun fetchDuck(offset: Int) {
        val api = app.api() ?: return
        try {
            val page = api.duckAddresses(duckAccount, duckKeyword, PAGE, offset)
            val before = if (offset == 0) emptyList() else duck.items
            val known = before.mapTo(HashSet()) { it.id }
            duck = ListState(before + page.items.filter { it.id !in known }, offset + page.items.size, page.total, loaded = true)
        } catch (error: IOException) {
            duck = duck.copy(loading = false, loaded = true, error = app.failure(error))
        }
    }

    suspend fun createDuck(accountId: String, forwardTo: String?, note: String): String? = app.action { api ->
        val created = api.createDuckAddress(accountId, forwardTo, note)
        app.copy(created.address, "已生成并复制 ${created.address}")
        app.tab = Tab.DUCK
        loadDuck(reset = true)
    }

    suspend fun saveDuck(item: DuckAddress, forwardTo: String?, note: String, password: String): String? = app.action { api ->
        val saved = api.saveDuckAddress(item.id, forwardTo, note, password)
        duck = duck.copy(items = duck.items.map { if (it.id == saved.id) saved else it })
        app.show("已保存")
    }

    suspend fun deleteDuck(item: DuckAddress): String? = app.action { api ->
        api.deleteDuckAddress(item.id)
        duck = duck.copy(items = duck.items.filter { it.id != item.id }, offset = maxOf(0, duck.offset - 1), total = maxOf(0, duck.total - 1))
        app.show("已删除")
    }

    suspend fun duckPassword(item: DuckAddress): String = app.api()?.duckPassword(item.id).orEmpty()

    fun copyDuckPassword(item: DuckAddress) {
        work.launch {
            app.action { app.copy(duckPassword(item), "已复制 OpenAI 密码", secret = true) }?.let(app::show)
        }
    }

    suspend fun addDuckAccount(label: String, token: String): String? = app.action { api ->
        api.addDuckAccount(label, token)
        refreshDuckAccounts(api)
        app.show("已添加 ${label.trim()}")
    }

    suspend fun updateDuckToken(account: DuckAccount, token: String): String? = app.action { api ->
        api.updateDuckToken(account.id, token)
        refreshDuckAccounts(api)
        app.show("已更新 ${account.label}")
    }

    suspend fun deleteDuckAccount(account: DuckAccount): String? = app.action { api ->
        api.deleteDuckAccount(account.id)
        refreshDuckAccounts(api)
        app.show("已删除 ${account.label}")
    }

    private suspend fun refreshDuckAccounts(api: Api) {
        duckAccounts = api.duckAccounts()
        if (duckAccounts.none { it.id == duckAccount }) duckAccount = null
        loadDuck(reset = true)
    }

    suspend fun saveSync(value: SyncSettings): String? = app.action { api ->
        api.save(value).let { server = server.copy(sync = it) }
        app.show("已保存")
    }

    suspend fun saveMailpit(url: String, user: String, password: String): String? = app.action { api ->
        api.saveMailpit(url, user, password).let { server = server.copy(mailpit = it) }
        app.show("已保存")
    }

    /** 收信统计；读取失败时抛出异常。 */
    suspend fun stats(): MailStats = app.api()?.stats() ?: throw ApiException(0, "请先登录")

    suspend fun mailboxSummaries(connectionId: String, emails: List<String>): List<MailboxSummary> = app.api()?.mailboxSummaries(connectionId, emails).orEmpty()

    suspend fun listeners(connectionId: String): List<Listener> = app.api()?.listeners().orEmpty().filter { it.connectionId == connectionId }

    // ---------- 邮箱和 Claw 连接 ----------

    /** 从每个能管理的连接重新读取邮箱。 */
    suspend fun syncMailboxes(): String? = app.action { api ->
        api.connections().also { server = server.copy(connections = it) }.filter { it.manageable }.forEach { api.syncMailboxes(it.id) }
        fetchMailboxes(api)
        app.show("已同步 ${mailboxes.count { !it.fromMailpit }} 个邮箱")
    }

    suspend fun createMailbox(connectionId: String, suffix: String): String? = app.action { api ->
        val created = api.createMailbox(connectionId, suffix)
        fetchMailboxes(api)
        app.copy(created.email, "已创建并复制 ${created.email}")
    }

    suspend fun deleteMailbox(box: Mailbox): String? = app.action { api ->
        api.deleteMailbox(box.id)
        fetchMailboxes(api)
        app.show(if (box.fromMailpit) "已移除 ${box.email}" else "已删除 ${box.email}")
    }

    suspend fun saveRules(box: Mailbox, level: Int, receiveAll: Boolean, sendAll: Boolean): String? = app.action { api ->
        api.saveRules(box.id, level, receiveAll, sendAll)
        fetchMailboxes(api)
        app.show("已保存通讯规则")
    }

    suspend fun sendLoginCode(account: String): String? = app.action { api -> api.sendLoginCode(account + LOGIN_DOMAIN) }

    suspend fun bind(account: String, code: String): String? = app.action { api ->
        val count = api.bind(account + LOGIN_DOMAIN, code)
        afterConnection(api)
        app.show("已绑定，同步了 $count 个邮箱")
    }

    suspend fun refreshConnection(connection: Connection): String? = app.action { api ->
        val count = api.refreshConnection(connection.id)
        afterConnection(api)
        app.show("已刷新，同步了 $count 个邮箱")
    }

    suspend fun disconnect(connection: Connection): String? = app.action { api ->
        api.disconnect(connection.id)
        afterConnection(api)
        app.show("已断开 ${connection.name}")
    }

    suspend fun deleteConnection(connection: Connection): String? = app.action { api ->
        api.deleteConnection(connection.id)
        if (filter.connectionId == connection.id) chooseFilter(ALL)
        afterConnection(api)
        reload()
        app.show("已删除 ${connection.name}")
    }

    private suspend fun afterConnection(api: Api) {
        api.connections().let { server = server.copy(connections = it) }
        fetchMailboxes(api)
    }

    companion object {
        val ALL = Filter(FilterKind.ALL, "全部")
        val UNREAD = Filter(FilterKind.UNREAD, "未读")
        val CODE = Filter(FilterKind.CODE, "验证码")
        private const val PAGE = 50

        /** Claw 目前只支持用 163 邮箱登录。 */
        const val LOGIN_DOMAIN = "@163.com"

        /** 拆开用逗号、分号或换行隔开的多个收件人。 */
        fun addresses(text: String): List<String> = text.split(Regex("[,，;；\\n]")).map(String::trim).filter(String::isNotEmpty)

        /** 验证码只在最近的这些邮件里找，更早的早已过期。 */
        const val CODE_SCAN = 200
        private val CODE_LIFE = Duration.ofHours(1)

        /** 总览只放一小时内的验证码和未读数。 */
        fun buildHome(recent: List<Mail>, unreadTotal: Int, now: Instant) = HomeState(
            codes = recent.filter { it.code != null && it.at != null && it.at.isAfter(now - CODE_LIFE) }.take(3),
            recent = recent.take(5),
            unreadTotal = unreadTotal,
            loaded = true,
        )

        /** 用最新一页替换列表开头，保留已加载的更早内容；开头范围内已消失的邮件会去掉。 */
        fun mergeHead(head: List<Mail>, old: List<Mail>): List<Mail> {
            val edge = head.lastOrNull()?.at ?: return head
            if (old.size <= head.size) return head
            val known = head.mapTo(HashSet()) { it.id }
            return head + old.filter { it.id !in known && it.at != null && it.at.isBefore(edge) }
        }
    }
}
