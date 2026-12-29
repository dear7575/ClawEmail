package com.norhaven.app

import android.app.Application
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.norhaven.app.data.Api
import com.norhaven.app.data.ApiException
import com.norhaven.app.data.HubService
import com.norhaven.app.data.NetworkSettings
import com.norhaven.app.data.Node
import com.norhaven.app.data.Notice
import com.norhaven.app.data.PushDevice
import com.norhaven.app.data.Session
import com.norhaven.app.data.Store
import com.norhaven.app.data.TelegramSettings
import com.norhaven.app.data.normalizeServer
import com.norhaven.app.data.readable
import com.norhaven.app.data.segment
import com.norhaven.app.notify.Hub
import com.norhaven.app.notify.MailService
import com.norhaven.app.notify.Notifier
import com.norhaven.app.notify.Push
import com.norhaven.app.notify.copyText
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

/** 盖在模块上面的整页设置；[MAIN] 是 App 自己的设置，其他的从它、从模块自己的设置或从总览打开。 */
enum class SettingsPage {
    MAIN, ACCOUNT, NOTIFY, CONNECT, DEVICES, TELEGRAM, LOG, LOOK, ICON, FEEL, LOCK, NETWORK, ABOUT,

    /** 添加和管理模块，[MODULE] 是其中一个，[SERVICE] 和 [ACTIONS] 是某个服务的连接和操作记录。 */
    MODULES, ADD, MODULE, SERVICE, ACTIONS, BOARD,

    /** 邮件模块的。 */
    CLAW, DUCK, STATS, CLAW_LINK, SYNC, CODES,
}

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

/** 服务器上的设置；还没读到的项为 null。 */
data class ServerState(
    val network: NetworkSettings? = null,
    val telegram: TelegramSettings? = null,
    val devices: List<PushDevice>? = null,
    val error: String? = null,
)

@OptIn(FlowPreview::class)
class AppModel(app: Application) : AndroidViewModel(app) {
    val store = Store(app)

    var session by mutableStateOf(store.session())
        private set
    var locked by mutableStateOf(session != null && store.fingerprint)
    var toast by mutableStateOf<String?>(null)
        private set

    /** 点按时是否震动。 */
    var feelOn by mutableStateOf(store.feel)
        private set

    /** 选用的图标，桌面和 App 内一起换。 */
    var icon by mutableStateOf(AppIcon.of(store.icon))
        private set

    var tab by mutableStateOf(Tab.HOME)

    /** 模块的顺序。 */
    var order by mutableStateOf(ModuleOrder.of(store.modules))
        private set

    /** 总览上卡片的顺序和隐藏；为空时还没有改过，跟着模块的顺序。 */
    private var boardOrder by mutableStateOf(store.board?.let(ModuleOrder::of))
    private var boardCounts by mutableStateOf(BoardCard.countsOf(store.boardCounts))

    /** 打开 App 时先显示的模块，为空时是总览。 */
    var start by mutableStateOf(StartModule.of(store.start))
        private set

    val mail = MailModel(this, viewModelScope)
    val hub = HubModel(this, viewModelScope)
    val menu = MenuModel(this, viewModelScope)
    val panel = PanelModel(this)
    val board = BoardModel(this, viewModelScope)

    /** 正在修改提醒方式的来源。 */
    var levelOf by mutableStateOf<String?>(null)

    /** 依次打开的设置页，最后一个在最上面。 */
    var settingsPages by mutableStateOf<List<SettingsPage>>(emptyList())
        private set

    /** 正在显示的设置页，为空时没有打开设置；赋值时关掉原来打开的。 */
    var settings: SettingsPage?
        get() = settingsPages.lastOrNull()
        set(value) {
            settingsPages = listOfNotNull(value)
        }

    /** [SettingsPage.MODULE] 显示的是哪个模块。 */
    var editingModule by mutableStateOf<String?>(null)
    var refreshing by mutableStateOf(false)
        private set
    var server by mutableStateOf(ServerState())
        private set

    private var toastJob: Job? = null
    private var serverJob: Job? = null

    init {
        if (session != null) openStart()
        viewModelScope.launch { Hub.changes.debounce(400).collect { reload() } }
        reload()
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
            Push.sync(getApplication(), force = true)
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
        serverJob?.cancel()
        val previous = session
        store.clearSession()
        MailService.sync(app)
        Push.stop(app, previous)
        Notifier.cancelAll(app)
        session = null
        settings = null
        server = ServerState()
        mail.clear()
        hub.clear()
        menu.close()
        panel.close()
        board.clear()
        levelOf = null
        tab = Tab.HOME
    }

    // ---------- 列表 ----------

    /** 静默刷新当前内容，不清空已显示的列表。 */
    fun reload() {
        if (session == null) return
        mail.reload()
        hub.reload()
        if (tab == Tab.HOME) board.load()
        // 别处来了新邮件或读过了，跟着更新。
        if (tab.kind == "mailpit") panel.reload()
    }

    /** 下拉刷新；看邮件时让服务器先从各邮箱收取一次。 */
    fun pull() {
        if (session == null || refreshing) return
        refreshing = true
        viewModelScope.launch {
            if (tab == Tab.HOME || tab == Tab.INBOX) mail.collect()
            reload()
            if (tab.live && tab.kind != "mailpit") panel.reload()
            if (mail.on) mail.loadMailboxes()
            mail.join()
            hub.join()
            board.join()
            refreshing = false
        }
    }

    /** 从桌面图标菜单进来时，先关掉正在进行的搜索。 */
    var closeSearch by mutableStateOf(false)

    /** 桌面图标菜单里的项目，没有添加的模块不出现；服务列表还没读到时先都放上。 */
    val shortcuts: List<Shortcut>
        get() = Shortcut.entries.filter {
            when (it) {
                Shortcut.CODE, Shortcut.UNREAD -> mail.on
                Shortcut.NOTICES -> true
                Shortcut.SERVERS -> hub.komari?.isNotEmpty() != false
            }
        }

    /** 执行桌面图标菜单里的一项。 */
    fun run(shortcut: Shortcut) {
        mail.closeDetail()
        settings = null
        hub.openNode = null
        hub.opened = null
        menu.close()
        panel.backTo(0)
        closeSearch = true
        when (shortcut) {
            Shortcut.CODE -> {
                tab = Tab.HOME
                mail.copyLatestCode()
            }
            Shortcut.UNREAD -> mail.openInbox(MailModel.UNREAD)
            Shortcut.NOTICES -> tab = Tab.NOTICES
            // 桌面上可能还留着以前的菜单，这时带去添加。
            Shortcut.SERVERS -> if (hub.services != null && hub.komari.isNullOrEmpty()) {
                tab = Tab.HOME
                settings = SettingsPage.ADD
            } else tab = Tab.KOMARI
        }
    }

    /** 把 [write] 写出的内容存进手机的“下载”文件夹。 */
    fun saveFile(name: String, type: String, write: suspend (OutputStream) -> Unit) {
        viewModelScope.launch {
            val resolver = getApplication<Application>().contentResolver
            val target = resolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
                    put(MediaStore.Downloads.MIME_TYPE, type)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                },
            )
            if (target == null) {
                show("无法写入下载目录")
                return@launch
            }
            try {
                resolver.openOutputStream(target)!!.use { write(it) }
                resolver.update(target, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                show("已保存到“下载”")
            } catch (error: IOException) {
                resolver.delete(target, null, null)
                show(failure(error))
            }
        }
    }

    // ---------- 模块 ----------

    /** 添加了的模块，按设置的顺序，停用的也在里面。 */
    val modules: List<Module> get() = order.sort(Module.all(mail.use, hub.services.orEmpty(), hub.scripts)) { it.key }

    /** 切换列表里的：总览、通知和在用的模块。 */
    val shownModules: List<Module> get() = listOf(Module.home, Module.notices) + modules.filter { it.enabled }

    /** 正在看的模块。 */
    val moduleKey: String get() = if (tab.outside) panel.service?.sourceId.orEmpty() else tab.kind

    /** 现在的模块有哪些页面；Komari 登录后才能管理延迟监测。 */
    val dockTabs: List<Tab> get() = Tab.of(tab.kind).filter { it != Tab.PINGS || hub.admins.isNotEmpty() }

    /** 总览上的卡片，按设置的顺序，隐藏的也在里面。 */
    val cards: List<BoardCard> get() = BoardCard.all(modules.filter { it.enabled }, boardOrder ?: order, boardOrder != null, boardCounts)

    fun arrangeCards(keys: List<String>) = keepBoard((boardOrder ?: ModuleOrder(hidden = order.hidden)).arrange(keys))

    fun showCard(key: String, on: Boolean) {
        // 第一次改动时连现在的顺序一起记下，否则会跟着模块的顺序变。
        keepBoard((boardOrder ?: ModuleOrder(cards.map { it.key }, order.hidden)).show(key, on))
        if (on) board.load()
    }

    fun countCard(key: String, count: Int) {
        boardCounts = boardCounts + (key to count)
        store.boardCounts = BoardCard.save(boardCounts)
    }

    private fun keepBoard(next: ModuleOrder) {
        boardOrder = next
        store.board = next.save()
    }

    /** 停用后不显示、不读取，也不提醒；登录信息保留。 */
    fun enable(module: Module, on: Boolean) {
        val source = module.source
        when {
            module.key == Module.MAIL -> useMail(if (on) MailUse.ON else MailUse.OFF)
            source != null -> hub.enable(source, on)
            else -> hub.enable(module.service?.let(::listOf) ?: hub.allKomari, on)
        }
        if (!on && start?.key == module.key) startWith(null)
    }

    /** 添加、停用或移除邮件；邮件一直由服务器收着，这里只决定这部手机用不用。 */
    fun useMail(next: MailUse) {
        // 停用期间到达的邮件不再补提醒。
        if (next == MailUse.ON) store.lastMailId = -1
        mail.use(next)
        if (next == MailUse.ON) return
        if (tab.kind == Module.MAIL) tab = Tab.HOME
        if (start?.key == Module.MAIL) startWith(null)
    }

    /** 打开节点的管理页面。 */
    fun manage(node: Node, page: String) {
        val service = hub.admins.firstOrNull { it.id == node.serviceId } ?: return
        if (panel.service?.id != service.id) panel.open(service)
        panel.go(page, node.id)
    }

    suspend fun deleteNode(node: Node): String? {
        val service = hub.admins.firstOrNull { it.id == node.serviceId } ?: return "登录后才能删除"
        if (panel.service?.id != service.id) panel.open(service)
        return panel.send("DELETE", "nodes/${segment(node.id)}", done = "已删除 ${node.name}")
    }

    /** 切换到一个模块的第一页；脚本有菜单时打开菜单，没有时看它的通知。 */
    fun enter(module: Module) {
        val source = module.source
        when {
            !module.enabled -> configure(module)
            source?.menu == true -> menu.open(source)
            source != null -> hub.showSource(source)
            module.service != null -> enter(module.service)
            else -> tab = Tab.of(module.kind).first()
        }
    }

    /** 打开模块的设置：在用的服务和邮件是它自己的最后一个页面，脚本和停用的单独打开。 */
    fun configure(module: Module) {
        val service = module.service
        val page = Tab.settings(module.kind)
        when {
            !module.enabled || page == null -> {
                editingModule = module.key
                openSettings(SettingsPage.MODULE)
            }
            service != null && !service.isKomari && !service.viewable -> editService(service.id)
            else -> {
                settings = null
                if (service != null && page.outside) panel.open(service)
                tab = page
            }
        }
    }

    /** 打开服务的连接设置；[id] 为 [HubModel.NEW] 时接入新的，[kind] 是它的种类。 */
    fun editService(id: String, kind: String = "") {
        hub.editingService = id
        hub.newKind = kind
        openSettings(SettingsPage.SERVICE)
    }

    /** 在现在的页面上面再打开一页设置。 */
    fun openSettings(page: SettingsPage) {
        if (settings != page) settingsPages = settingsPages + page
    }

    /** 返回上一级；最后一级关闭后回到原来的模块。 */
    fun leaveSettings() {
        settingsPages = settingsPages.dropLast(1)
    }

    /** 进入一个服务，[target] 是它里面的某个页面；登录失效时先去重新登录。 */
    fun enter(service: HubService, target: String = "") {
        when {
            service.isKomari && !service.needsLogin -> tab = Tab.KOMARI
            !service.viewable || service.kind !in PanelModel.KINDS -> editService(service.id)
            else -> {
                panel.open(service, target)
                tab = Tab.under(service.kind, target.substringBefore('/'))
            }
        }
    }

    /** 从通知打开 Mailpit 的邮件，[mail] 为空时只打开收件页；这时服务列表可能还没读到。 */
    fun openMailpit(id: String, mail: String) {
        val known = hub.services?.firstOrNull { it.id == id }
        if (hub.services != null && known?.enabled != true) return show("这个 Mailpit 已停用或移除")
        this.mail.closeDetail()
        settings = null
        hub.openNode = null
        hub.opened = null
        menu.close()
        closeSearch = true
        panel.open(known ?: HubService(id, "mailpit", "Mailpit", "", true), if (mail.isEmpty()) "" else "message/$mail")
        tab = Tab.PIT_INBOX
    }

    fun arrangeModules(keys: List<String>) {
        order = order.arrange(keys)
        store.modules = order.save()
    }

    fun startWith(module: Module?) {
        start = module?.takeIf { it.key != Module.HOME }?.let { StartModule(it.key, it.kind, it.name) }
        store.start = start?.save()
    }

    /** 打开 App 时进入选好的模块；这时服务列表还没读到。 */
    private fun openStart() {
        val first = start?.takeIf { it.kind != Module.MAIL || mail.on } ?: return
        val page = Tab.of(first.kind).firstOrNull() ?: return
        if (page.outside) panel.open(HubService(first.key.removePrefix("svc-"), first.kind, first.name, "", true))
        tab = page
    }

    /** 正在看的服务被停用、移除或登录失效时回到总览，否则换成最新的内容。 */
    fun followService(services: List<HubService>) {
        if (tab.kind == Module.KOMARI) if (hub.komari.isNullOrEmpty()) tab = Tab.HOME else if (tab !in dockTabs) tab = Tab.KOMARI
        val current = panel.service ?: return
        val latest = services.firstOrNull { it.id == current.id }
        if (latest != null && latest.enabled && (latest.viewable && (!latest.isKomari || latest.signed))) return panel.follow(latest)
        val watching = tab.outside
        panel.close()
        if (watching) tab = Tab.HOME
    }

    fun copy(text: String, message: String, secret: Boolean = false) {
        copyText(getApplication(), text, secret)
        show(message)
    }

    // ---------- 服务器设置 ----------

    /** 打开设置时读取；各项互不影响，先到先显示。 */
    fun loadServer() {
        val api = api() ?: return
        hub.loadServices()
        hub.loadSources()
        serverJob?.cancel()
        server = server.copy(error = null)
        serverJob = viewModelScope.launch {
            suspend fun read(block: suspend () -> Unit) {
                try {
                    block()
                } catch (error: IOException) {
                    val message = failure(error)
                    if (session != null) server = server.copy(error = message)
                }
            }
            launch { read { api.network().let { server = server.copy(network = it) } } }
            launch { read { api.telegram().let { server = server.copy(telegram = it) } } }
            launch { read { api.pushDevices().let { server = server.copy(devices = it) } } }
        }
    }

    suspend fun saveNetwork(value: NetworkSettings): String? = action { api ->
        api.save(value).let { server = server.copy(network = it) }
        show("已保存")
    }

    suspend fun saveTelegram(value: TelegramSettings, token: String): String? = action { api ->
        api.saveTelegram(value, token).let { server = server.copy(telegram = it) }
        show("已保存")
    }

    suspend fun setTelegramCommands(on: Boolean): String? = action { api ->
        api.setTelegramCommands(on)
        api.telegram().let { server = server.copy(telegram = it) }
        show(if (on) "已安装邮件命令" else "已卸载邮件命令")
    }

    suspend fun sendTelegram(text: String): String? = action { api ->
        api.sendTelegram(text.trim())
        show("已发送到 Telegram")
    }

    suspend fun removeDevice(device: PushDevice): String? = action { api ->
        api.deletePush(device.id)
        server = server.copy(devices = server.devices?.filter { it.id != device.id })
        show("已移除 ${device.label}")
    }

    // ---------- 设置 ----------

    fun setNotify(on: Boolean) {
        store.notify = on
        applyChannel()
    }

    fun setFeel(on: Boolean) {
        store.feel = on
        feelOn = on
    }

    /** 滑动或菜单里直接删除，失败时用提示告知。 */
    fun deleteNotice(notice: Notice) {
        viewModelScope.launch { hub.delete(notice)?.let(::show) }
    }

    fun chooseIcon(next: AppIcon) {
        store.icon = next.id
        icon = next
    }

    /** 选择系统推送或常驻连接。 */
    fun setKeepConnected(on: Boolean) {
        store.keepConnected = on
        applyChannel()
    }

    fun showSample() {
        show("请回到桌面，5 秒后出现")
        val app = getApplication<Application>()
        viewModelScope.launch {
            delay(5000)
            Notifier.showSample(app)
        }
    }

    fun retryPush() {
        Push.sync(getApplication(), force = true)
    }

    private fun applyChannel() {
        val app = getApplication<Application>()
        MailService.sync(app)
        if (store.notify && !store.keepConnected) Push.sync(app, force = true) else Push.stop(app, session)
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

    internal fun api(): Api? = session?.let(::Api)

    /** 密码在别处改过时回到登录页，其余错误返回提示文字。 */
    internal fun failure(error: Throwable): String {
        if ((error as? ApiException)?.code == 401 && session != null) {
            logout()
            show("服务器密码已更改，请重新登录")
        }
        return error.readable()
    }

    internal suspend fun attempt(block: suspend CoroutineScope.() -> Unit) {
        try {
            coroutineScope(block)
        } catch (error: IOException) {
            failure(error)
        }
    }

    /** 执行一次操作，返回失败原因。中途关掉页面不会打断它，这时改用提示告知失败。 */
    internal suspend fun action(block: suspend (Api) -> Unit): String? {
        val api = api() ?: return "请先登录"
        val work = viewModelScope.async {
            try {
                block(api)
                null
            } catch (error: IOException) {
                failure(error)
            }
        }
        try {
            return work.await()
        } catch (closed: CancellationException) {
            viewModelScope.launch { work.await()?.let(::show) }
            throw closed
        }
    }
}
