package app.clawemail.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clawemail.AppModel
import app.clawemail.MailUse
import app.clawemail.Module
import app.clawemail.SettingsPage
import app.clawemail.data.HubService
import app.clawemail.data.MAILPIT
import app.clawemail.data.Mail
import app.clawemail.data.Store
import app.clawemail.data.byteText
import app.clawemail.data.on
import app.clawemail.data.shortTime
import app.clawemail.data.text
import app.clawemail.notify.Link
import java.security.Key
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 模块设置最上面的卡片：是什么、连上没有，以及启用的开关。 */
@Composable
fun ModuleHead(model: AppModel, module: Module) = Card {
    val service = module.service
    val source = module.source
    val lost = model.mail.server.connections.orEmpty().any { !it.online && !it.disconnected }
    val (text, color) = when {
        !module.enabled -> "已停用" to palette.text3
        service?.needsLogin == true -> "需要重新登录" to palette.warning
        service?.error != null -> "连不上" to palette.danger
        service != null && service.nodes == null -> "正在读取" to palette.text3
        module.kind == Module.MAIL && lost -> "有账号需要重新绑定" to palette.danger
        source != null && !source.menu -> (source.lastAt?.let { "上次通知 ${shortTime(it)}" } ?: "还没有收到通知") to palette.text3
        source != null && !source.online -> "脚本没有连上" to palette.danger
        else -> "已连接" to palette.good
    }
    Row(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        ModuleTile(module, 50.dp)
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Label(module.name, Type.row.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold))
            val host = service?.host ?: model.session?.host.orEmpty().takeIf { module.kind == Module.MAIL }.orEmpty()
            if (host.isEmpty()) Label(text, Type.facts.digits, color = color) else FactLine(text to color, host to palette.text3)
        }
    }
    Divider(14.dp)
    SwitchRow("启用", module.enabled) { model.enable(module, it) }
}

/** 在总览里显示不显示，以及它的通知怎样提醒。 */
@Composable
private fun InAppGroup(model: AppModel, module: Module, more: @Composable () -> Unit = {}) = Group("在 App 里") {
    val card = model.cards.firstOrNull { it.key == module.key }
    SwitchRow("在总览显示", card?.shown == true) { model.showCard(module.key, it) }
    model.hub.source(module.service?.sourceId)?.let { source ->
        Divider()
        SettingRow("提醒方式", Glyph.Bell, value = source.level.label, go = Go.NEXT) { model.levelOf = source.id }
    }
    more()
}

@Composable
private fun LinkGroup(model: AppModel, service: HubService) = Group("连接") {
    SettingRow("名称、地址和密码", Glyph.Edit, go = Go.NEXT) { model.editService(service.id) }
    if (!service.isKomari || service.signed) {
        Divider()
        SettingRow("操作记录", Glyph.History, go = Go.NEXT) {
            model.hub.editingService = service.id
            model.openSettings(SettingsPage.ACTIONS)
        }
    }
}

@Composable
private fun RemoveButton(module: Module, note: String, onRemove: suspend () -> String?) {
    var asking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(7.dp)) {
        AppButton("移除模块", Modifier.fillMaxWidth(), ButtonKind.DANGER, Glyph.Trash, feel = Feel.HEAVY) { asking = true }
        Label(note, Type.facts, Modifier.padding(horizontal = 8.dp), palette.text3, lines = 4)
    }
    if (asking) ConfirmDialog("移除${if (module.name.first().code < 128) " " else ""}${module.name}？", note, "移除", { asking = false }, onRemove)
}

/** 服务共用的几组：在 App 里、连接和移除。 */
private fun LazyListScope.serviceGroups(model: AppModel, module: Module) {
    val service = module.service ?: return
    if (module.enabled) block { InAppGroup(model, module) }
    block { LinkGroup(model, service) }
    block { RemoveButton(module, "只是从 App 里移除并删掉登录信息，不影响 ${service.look.label} 本身。已收到的通知会保留。") { model.hub.deleteService(service) } }
}

/** 邮件模块的设置。 */
@Composable
fun MailSettings(root: Root) {
    val model = root.model
    val mail = model.mail
    LaunchedEffect(Unit) {
        mail.loadServer()
        model.loadServer()
    }
    val module = model.module
    RootPage(root) {
        block(8.dp) { ModuleHead(model, module) }
        block {
            Group("账号") {
                // 自己断开的账号不算故障；读到之前不显示值，避免先出现错误的状态。
                val lost = mail.server.connections.orEmpty().count { !it.online && !it.disconnected }
                SettingRow(
                    "Claw 连接", Glyph.Mail, value = mail.server.connections?.let { if (it.isEmpty()) "未绑定" else if (lost > 0) "$lost 个需要绑定" else "${it.count { one -> one.online }} 个在线" },
                    valueColor = if (lost > 0) palette.danger else palette.text2, go = Go.NEXT,
                ) { model.openSettings(SettingsPage.CLAW_LINK) }
                Divider()
                SettingRow("Mailpit 服务", Glyph.Server, value = mail.server.mailpit?.let { if (it.url.isEmpty()) "未设置" else "已设置" }, go = Go.NEXT) { model.openSettings(SettingsPage.MAILPIT_LINK) }
                Divider()
                SettingRow("Duck 账号", Glyph.Shield, value = "${mail.duckAccounts.count { it.usable }}", go = Go.NEXT) { model.openSettings(SettingsPage.DUCK) }
            }
        }
        block {
            val (mailpit, claw) = mail.mailboxes.partition { it.fromMailpit }
            Group("邮箱") {
                SettingRow("Claw 邮箱", Glyph.Inbox, value = "${claw.size}", go = Go.NEXT) { model.openSettings(SettingsPage.CLAW) }
                Divider()
                SettingRow("Mailpit 邮箱", Glyph.Tray, value = "${mailpit.size}", go = Go.NEXT) { model.openSettings(SettingsPage.MAILPIT) }
            }
        }
        block {
            Group("收信") {
                SettingRow("后台同步", Glyph.Sync, value = mail.server.sync?.let { syncName(it.interval) }, go = Go.NEXT) { model.openSettings(SettingsPage.SYNC) }
                Divider()
                SettingRow("网络代理", Glyph.Globe, value = model.server.network?.let { if (it.proxy.isEmpty()) "未使用" else "已设置" }, go = Go.NEXT) { model.openSettings(SettingsPage.NETWORK) }
                Divider()
                SettingRow("收信统计", Glyph.Chart, go = Go.NEXT) { model.openSettings(SettingsPage.STATS) }
            }
        }
        block {
            InAppGroup(model, module) {
                Divider()
                SettingRow("提醒和验证码", Glyph.Bell, value = if (model.store.autoCopy) "自动复制" else null, go = Go.NEXT) { model.openSettings(SettingsPage.CODES) }
                Divider()
                SettingRow("Telegram 转发和命令", Glyph.Send, value = model.server.telegram?.let { if (it.ready) "已启用" else "未启用" }, go = Go.NEXT) { model.openSettings(SettingsPage.TELEGRAM) }
            }
        }
        block {
            RemoveButton(module, "只是从这部手机的 App 里移除，邮件、邮箱和网页版不受影响。") {
                model.useMail(MailUse.REMOVED)
                model.show("已移除邮件")
                null
            }
        }
    }
}

@Composable
fun NpmSettings(root: Root) {
    val model = root.model
    val panel = model.panel
    val site = rememberLoad(panel.service?.id, panel.version) { (panel.read("settings/default-site") as? JSONObject)?.text("value").orEmpty() }
    RootPage(root) {
        block(8.dp) { ModuleHead(model, model.module) }
        block {
            Group("NPM") {
                SettingRow("用户和权限", Glyph.User, go = Go.NEXT) { panel.go("users") }
                Divider()
                SettingRow("默认站点", Glyph.Home, value = site.data?.let { value -> DEFAULT_SITES.firstOrNull { it.first == value }?.second?.substringAfterLast(' ') }, go = Go.NEXT) { panel.go("default-site") }
            }
        }
        block {
            Group("日志") {
                SettingRow("操作日志", Glyph.History, go = Go.NEXT) { panel.go("audit-log") }
                Divider()
                SettingRow("运行日志", Glyph.File, go = Go.NEXT) { panel.go("log", "system") }
                Divider()
                SettingRow("证书申请日志", Glyph.Lock, go = Go.NEXT) { panel.go("log", "letsencrypt") }
            }
        }
        serviceGroups(model, model.module)
    }
}

@Composable
fun StoreSettingsTab(root: Root) {
    val model = root.model
    val panel = model.panel
    val work = rememberCoroutineScope()
    RootPage(root) {
        block(8.dp) { ModuleHead(model, model.module) }
        block {
            Group("Sub-Store") {
                SettingRow("GitHub Token 和下载设置", Glyph.Tune, go = Go.NEXT) { panel.go("settings") }
                Divider()
                SettingRow("调整顺序", Glyph.Handle, go = Go.NEXT) { panel.go("sort") }
                Divider()
                SettingRow("标签", Glyph.Tag, go = Go.NEXT) { panel.go("tags") }
                Divider()
                SettingRow("归档", Glyph.Archive, note = "删除时可以先放在这里", go = Go.NEXT) { panel.go("archives") }
            }
        }
        block {
            Group("维护") {
                SettingRow("清除缓存", Glyph.Trash, note = "下次使用时重新下载订阅和脚本") {
                    work.launch { panel.send("GET", "utils/refresh", done = "缓存已清除")?.let(model::show) }
                }
                Divider()
                SettingRow("日志", Glyph.History, go = Go.NEXT) { panel.go("logs") }
            }
        }
        serviceGroups(model, model.module)
    }
}

@Composable
fun RenewletSettingsTab(root: Root) {
    val model = root.model
    val panel = model.panel
    val home = panel.renewlet.home
    RootPage(root) {
        block(8.dp) { ModuleHead(model, model.module) }
        if (home != null && !home.editable) block { ReadonlyCard(model, home) }
        // 只读 Token 读不到下面这些。
        if (home?.editable == true) {
            block {
                Group("Renewlet") {
                    SettingRow("分类、付款方式和货币", Glyph.Tag, go = Go.NEXT) { panel.go("lists") }
                    Divider()
                    SettingRow("设置和提醒渠道", Glyph.Tune, go = Go.NEXT) { panel.go("settings") }
                    Divider()
                    SettingRow("提醒记录", Glyph.History, go = Go.NEXT) { panel.go("history") }
                }
            }
            block {
                Group("分享") {
                    SettingRow("日历订阅", Glyph.Link, note = "让手机日历显示续费日期", go = Go.NEXT) { panel.go("feeds") }
                    Divider()
                    SettingRow("公开状态页", Glyph.Globe, go = Go.NEXT) { panel.go("public") }
                    Divider()
                    SettingRow("只读 Token", Glyph.Key, go = Go.NEXT) { panel.go("tokens") }
                    Divider()
                    SettingRow("导出", Glyph.Download, note = "把全部项目存成 JSON 文件") {
                        model.saveFile("renewlet-${home.today}.json", "application/json") { out ->
                            out.write((panel.read("subscriptions/export") as JSONObject).toString(2).encodeToByteArray())
                        }
                    }
                }
            }
        }
        serviceGroups(model, model.module)
    }
}

/** 有几个 Komari 时先选是哪一个；开关、连接和移除只对选中的有效。 */
@Composable
fun KomariSettings(root: Root) {
    val model = root.model
    val hub = model.hub
    val panel = model.panel
    val all = hub.allKomari
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val service = all.firstOrNull { it.id == chosen } ?: all.firstOrNull { it.id == panel.service?.id } ?: all.firstOrNull { it.enabled } ?: all.firstOrNull()
    val admin = service != null && hub.admins.any { it.id == service.id }
    LaunchedEffect(service?.id, admin) { if (admin && service.id != panel.service?.id) panel.open(service) }
    val ready = admin && panel.service?.id == service.id
    RootPage(root) {
        if (service == null) {
            item { hub.servicesError?.let { EmptyState("读取失败", it, "重试", hub::loadServices) } ?: Loading() }
            return@RootPage
        }
        // 排序和总览里几个 Komari 是同一项，开关和移除则各管各的。
        val module = Module(Module.KOMARI, Module.KOMARI, service.name, service, enabled = service.enabled)
        if (all.size > 1) chips(all.map { it.id to it.name }, service.id, 8) { chosen = it }
        block(if (all.size > 1) 14.dp else 8.dp) { ModuleHead(model, module) }
        if (ready) komariGroups(model) else if (service.enabled && !service.signed) block {
            Group(note = "用管理员账号登录后，可以管理节点、延迟监测和站点设置。") { SettingRow("登录后管理", Glyph.Key, go = Go.NEXT) { model.editService(service.id) } }
        }
        serviceGroups(model, module)
    }
}

private fun LazyListScope.komariGroups(model: AppModel) {
    val panel = model.panel
    item(key = "komari-groups") {
        val id = panel.service?.id
        val settings = rememberLoad(id, panel.version) { panel.read("settings") as JSONObject }
        val sessions = rememberLoad(id, panel.version) { (panel.read("sessions") as? JSONArray)?.length() ?: 0 }
        val database = rememberLoad(id, panel.version) { panel.read("database") as JSONObject }
        var asking by remember { mutableStateOf<String?>(null) }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp), Arrangement.spacedBy(20.dp)) {
            Group("Komari") {
                SettingRow("站点设置", Glyph.Globe, go = Go.NEXT) { panel.go("site") }
                Divider()
                SettingRow("节点排序", Glyph.Handle, go = Go.NEXT) { panel.go("sort", "nodes") }
                Divider()
                SettingRow("Komari 自己的通知", Glyph.Bell, value = settings.data?.let { if (it.on("notification_enabled")) "已开启" else "已关闭" }, go = Go.NEXT) { panel.go("notifications") }
                Divider()
                SettingRow("登录设备", Glyph.Phone, value = sessions.data?.let { "$it" }, go = Go.NEXT) { panel.go("sessions") }
                Divider()
                SettingRow("操作日志", Glyph.History, go = Go.NEXT) { panel.go("logs") }
            }
            Group("维护", "终端、远程执行命令、文件管理、插件和主题要到网页上操作。") {
                SettingRow("数据库", Glyph.Database, note = "整理后释放不用的空间", value = database.data?.let { data -> data.optDouble("size", 0.0).takeIf { it > 0 }?.let(::byteText) }, go = Go.NEXT) { asking = "vacuum" }
                Divider()
                SettingRow("清理监控记录", Glyph.Trash, go = Go.NEXT) { asking = "records" }
            }
        }
        when (asking) {
            "vacuum" -> ConfirmDialog("整理数据库？", "把删除内容后空出来的空间还给系统，不会删除数据。可能要一两分钟，期间 Komari 会变慢。", "整理", { asking = null }) {
                panel.send("POST", "database/vacuum", done = "整理好了")
            }
            "records" -> ConfirmDialog("清理全部监控记录？", "所有节点的历史负载和延迟都会删除，图表从现在重新开始，不能恢复。节点和设置不受影响。", "清理", { asking = null }) {
                panel.send("DELETE", "records", done = "已清理")
            }
        }
    }
}

/** 单独打开的模块设置：脚本，以及停用了的服务和邮件。 */
@Composable
fun ModulePage(model: AppModel, onBack: () -> Unit) {
    val found = model.modules.firstOrNull { it.key == model.editingModule }
    // 移除后关闭动画期间仍显示刚才的内容。
    var last by remember { mutableStateOf(found) }
    if (found != null) last = found
    val module = last
    PageFrame(module?.name.orEmpty(), onBack) {
        if (module == null) {
            item { model.hub.sourcesError?.let { EmptyState("读取失败", it, "重试", model::reload) } ?: Loading() }
            return@PageFrame
        }
        block(14.dp) { ModuleHead(model, module) }
        val source = module.source
        when {
            source != null -> {
                sourceGroups(model, source)
                block { InAppGroup(model, module) }
                block { RemoveButton(module, "它的 Token 会立即失效，脚本不能再发通知。已收到的通知会保留。") { model.hub.deleteSource(source).also { if (it == null) onBack() } } }
            }
            module.service != null -> {
                block { LinkGroup(model, module.service) }
                block {
                    RemoveButton(module, "只是从 App 里移除并删掉登录信息，不影响 ${module.service.look.label} 本身。已收到的通知会保留。") { model.hub.deleteService(module.service).also { if (it == null) onBack() } }
                }
            }
            module.kind == Module.MAIL -> block {
                RemoveButton(module, "只是从这部手机的 App 里移除，邮件、邮箱和网页版不受影响。") {
                    model.useMail(MailUse.REMOVED)
                    model.show("已移除邮件")
                    onBack()
                    null
                }
            }
        }
    }
}
