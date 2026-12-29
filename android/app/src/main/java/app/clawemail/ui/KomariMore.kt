package app.clawemail.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.clawemail.AppModel
import app.clawemail.data.GEO_PROVIDERS
import app.clawemail.data.byteText
import app.clawemail.data.deviceName
import app.clawemail.data.logText
import app.clawemail.data.objects
import app.clawemail.data.on
import app.clawemail.data.only
import app.clawemail.data.parseTime
import app.clawemail.data.segment
import app.clawemail.data.shortTime
import app.clawemail.data.strings
import app.clawemail.data.text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneOffset

@Composable
fun KomariMorePage(root: Root) {
    val model = root.model
    val panel = model.panel
    val id = panel.service?.id
    val settings = rememberLoad(id, panel.version) { panel.read("settings") as JSONObject }
    val sessions = rememberLoad(id, panel.version) { (panel.read("sessions") as? JSONArray)?.length() ?: 0 }
    val database = rememberLoad(id, panel.version) { panel.read("database") as JSONObject }
    var asking by remember { mutableStateOf<String?>(null) }
    RootPage(root) {
        adminChips(model)
        block(14.dp) {
            Group("站点") {
                SettingRow("站点设置", Glyph.Globe, go = Go.NEXT) { panel.go("site") }
                Divider()
                SettingRow("节点排序", Glyph.Handle, go = Go.NEXT) { panel.go("sort", "nodes") }
            }
        }
        block {
            Group("通知") { SettingRow("Komari 自己的通知", Glyph.Bell, value = settings.data?.let { if (it.on("notification_enabled")) "已开启" else "已关闭" }, go = Go.NEXT) { panel.go("notifications") } }
        }
        block {
            Group("安全") {
                SettingRow("登录设备", Glyph.Phone, value = sessions.data?.let { "$it" }, go = Go.NEXT) { panel.go("sessions") }
                Divider()
                SettingRow("操作日志", Glyph.History, go = Go.NEXT) { panel.go("logs") }
            }
        }
        block {
            Group("维护", "终端、远程执行命令、文件管理、插件和主题要到网页上操作。") {
                SettingRow("数据库", Glyph.Database, note = "整理后释放不用的空间", value = database.data?.let { data -> data.optDouble("size", 0.0).takeIf { it > 0 }?.let(::byteText) }, go = Go.NEXT) { asking = "vacuum" }
                Divider()
                SettingRow("清理监控记录", Glyph.Trash, go = Go.NEXT) { asking = "records" }
            }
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

// ---------- 设置 ----------

/** Komari 的设置：开关点一下就保存，保存完成前先显示新的状态。 */
private class LiveSettings(private val model: AppModel, private val work: CoroutineScope) {
    var saved by mutableStateOf(JSONObject())
    private val edits = mutableStateMapOf<String, Any>()

    fun on(name: String) = edits[name]?.let { it == true } ?: saved.on(name)
    fun text(name: String) = edits[name]?.toString() ?: saved.text(name).orEmpty()

    fun set(name: String, value: Any) {
        edits[name] = value
        work.launch {
            model.panel.send("PATCH", "settings", JSONObject().put(name, value)) { reply -> (reply as? JSONObject)?.let { saved = it } }?.let(model::show)
            edits.remove(name)
        }
    }

    @Composable
    fun Switch(title: String, name: String, note: String? = null) = SwitchRow(title, on(name), note = note) { set(name, it) }

    /** 不在常用选项里的值也照样显示。 */
    @Composable
    fun Pick(title: String, name: String, options: List<Pair<String, String>>, number: Boolean = false, icon: androidx.compose.ui.graphics.vector.ImageVector = Glyph.Layers, other: (String) -> String = { it }) {
        val value = text(name).let { if (number) it.removeSuffix(".0") else it }
        ChooseRow(title, if (value.isEmpty() || options.any { it.first == value }) options else options + (value to other(value)), value, icon) { set(name, if (number) it.toInt() else it) }
    }
}

@Composable
private fun rememberSettings(model: AppModel, start: JSONObject): LiveSettings {
    val work = rememberCoroutineScope()
    return remember(start) { LiveSettings(model, work).apply { saved = start } }
}

@Composable
fun KomariSitePage(model: AppModel, onBack: () -> Unit) {
    val load = rememberLoad(Unit) { model.panel.read("settings") as JSONObject }
    PageFrame("站点设置", onBack) {
        loaded(load) { data ->
            item {
                val live = rememberSettings(model, data)
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp), Arrangement.spacedBy(20.dp)) {
                    SettingsForm(model, data, null, "节点连接用的地址会写进接入命令。平时用内网地址打开 Komari、节点却在外面时才需要填写。", listOf("sitename", "description", "script_domain")) { draft ->
                        draft.Text("站点名称", "sitename", "Komari", max = 100)
                        draft.Text("站点描述", "description", "可以留空", max = 500)
                        draft.Text("节点连接用的地址（可选）", "script_domain", "https://status.example.com", KeyboardType.Uri, max = 200)
                    }
                    Card {
                        live.Switch("私有站点", "private_site", "不登录就看不到任何节点")
                        Divider(14.dp)
                        live.Switch("向访客显示 IP", "send_ip_addr_to_guest", "关闭时只有自己能看到")
                    }
                    Card { live.Switch("检查 API 来源", "cors_origin_check_enabled", "只允许下面的域名在网页里调用 Komari 的接口") }
                    if (live.on("cors_origin_check_enabled")) SettingsForm(model, data, null, "每行一个，Komari 自己的域名不用填。", listOf("cors_allowed_origins")) { draft ->
                        draft.Long("允许的域名", "cors_allowed_origins", "https://www.example.com", height = 66.dp)
                    }
                    Group("地区识别") {
                        live.Switch("按 IP 识别节点所在地", "geo_ip_enabled")
                        if (live.on("geo_ip_enabled")) {
                            Divider(14.dp)
                            live.Pick("查询服务", "geo_ip_provider", GEO_PROVIDERS, icon = Glyph.Globe)
                        }
                    }
                }
            }
        }
    }
}

/** 几项一起保存的文字设置，没有改动时不显示保存按钮。 */
@Composable
private fun SettingsForm(model: AppModel, data: JSONObject, title: String?, note: String?, names: List<String>, content: @Composable (Draft) -> Unit) {
    var saved by remember { mutableStateOf(data.only(*names.toTypedArray())) }
    val draft = rememberDraft(names.first()) { saved }
    Form(note, title) {
        content(draft)
        val body = JSONObject().apply { names.forEach { if (draft.text(it).trim() != saved.text(it).orEmpty()) put(it, draft.text(it).trim()) } }
        if (body.length() > 0) SubmitButton("保存") { model.panel.send("PATCH", "settings", body, "已保存") { reply -> (reply as? JSONObject)?.let { saved = it } } }
    }
}

// ---------- 通知 ----------

private val METHODS = listOf("none" to "不发送", "webhook" to "Webhook", "javascript" to "JavaScript 脚本")

private fun graceText(seconds: Int) = if (seconds >= 60 && seconds % 60 == 0) "${seconds / 60} 分钟" else "$seconds 秒"

@Composable
fun KomariNoticePage(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad(panel.version) { panel.read("notifications") as JSONObject }
    var editing by remember { mutableStateOf<String?>(null) }
    val nodes = model.managedNodes
    PageFrame("Komari 自己的通知", onBack) {
        block(14.dp) { Label("App 已经会提醒节点离线，这里是 Komari 另外往外发的。两边都开会收到两次。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 3) }
        loaded(load) { data ->
            item {
                val live = rememberSettings(model, data.optJSONObject("settings") ?: JSONObject())
                val method = live.text("notification_method").ifEmpty { "none" }
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), Arrangement.spacedBy(20.dp)) {
                    Group(null, if (method == "javascript") "脚本的内容要到网页上修改。" else null) {
                        live.Switch("发送通知", "notification_enabled")
                        Divider(14.dp)
                        val channels = data.strings("channels")
                        live.Pick("发送方式", "notification_method", METHODS.filter { it.first == "none" || it.first in channels } + channels.filter { id -> METHODS.none { it.first == id } }.map { it to it }, icon = Glyph.Send)
                        if (method == "webhook") {
                            Divider(14.dp)
                            SettingRow("Webhook 设置", value = if ("url" in data.optJSONObject("webhook")?.strings("filled").orEmpty()) "已填写" else "未填写", go = Go.NEXT) { panel.go("webhook") }
                        }
                        if (method != "none") {
                            Divider(14.dp)
                            val work = rememberCoroutineScope()
                            SettingRow("发一条测试", go = Go.NEXT) {
                                model.show("正在发送")
                                work.launch { model.show(panel.send("POST", "notifications/test") ?: "已发送，看看有没有收到") }
                            }
                        }
                    }
                    Group("内容") {
                        live.Switch("有人登录后台", "login_notification")
                        Divider(14.dp)
                        live.Switch("节点快到期", "expire_notification_enabled")
                        if (live.on("expire_notification_enabled")) {
                            Divider(14.dp)
                            live.Pick("提前几天", "expire_notification_lead_days", listOf(1, 3, 7, 14, 30).map { "$it" to "$it 天" }, true, Glyph.Calendar) { "$it 天" }
                        }
                        Divider(14.dp)
                        live.Pick("流量用到多少时提醒", "traffic_limit_percentage", listOf(50, 60, 70, 80, 90, 95, 100).map { "$it" to "$it%" }, true, Glyph.Chart) { "$it%" }
                    }
                }
            }
            if (nodes.isNotEmpty()) block {
                val offline = data.objects("offline").associateBy { it.text("client") }
                Group("离线通知", "每台节点可以单独打开，并设置离线多久才发。") {
                    nodes.forEachIndexed { index, node ->
                        if (index > 0) Divider(60.dp)
                        val row = offline[node.id]
                        SettingRow(node.name, value = if (row?.on("enable") == true) "离线 ${graceText(row.optInt("grace_period"))}后" else "关闭", go = Go.NEXT, leading = { NodeTile(node, 32.dp) }) { editing = node.id }
                    }
                }
            }
        }
    }
    val node = nodes.firstOrNull { it.id == editing } ?: return
    val row = load.data?.objects("offline")?.firstOrNull { it.text("client") == node.id }
    FormSheet(node.name, { editing = null }) { busy ->
        var on by rememberSaveable { mutableStateOf(row?.on("enable") == true) }
        var seconds by rememberSaveable { mutableStateOf("${row?.optInt("grace_period")?.takeIf { it > 0 } ?: 300}") }
        Card { SwitchRow("离线时通知", on) { on = it } }
        if (on) FieldGroup("离线多久后发送") { Field(seconds, { seconds = it.filter(Char::isDigit).take(6) }, "300", keyboard = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number), suffix = "秒") }
        SubmitButton("保存", busy = busy, onDone = { editing = null }) {
            val grace = seconds.toIntOrNull()?.takeIf { it > 0 } ?: return@SubmitButton "请填写离线多久后发送"
            panel.send("PUT", "notifications/offline/${segment(node.id)}", JSONObject().put("enable", on).put("grace_period", grace), "已保存")
        }
    }
}

@Composable
fun KomariWebhookPage(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad(Unit) { (panel.read("notifications") as JSONObject).optJSONObject("webhook") ?: JSONObject() }
    PageFrame("Webhook 设置", onBack) {
        loaded(load) { data ->
            block(14.dp) {
                val filled = data.strings("filled")
                fun hint(name: String, empty: String) = if (name in filled) "已设置，留空则不变" else empty
                val draft = rememberDraft(Unit) { data.only("method", "content_type", "username").apply { if (text("method").isNullOrEmpty()) put("method", "POST") } }
                Form("地址、请求头和内容里可能有密钥，保存后这里看不到原文。内容里的 {{title}} 和 {{message}} 会换成通知的标题和正文。") {
                    draft.Text("地址", "url", hint("url", "https://hook.example.com"), KeyboardType.Uri)
                    FieldGroup("请求方式") { Segments(listOf("POST" to "POST", "GET" to "GET"), draft.text("method")) { draft["method"] = it } }
                    draft.Text("内容类型", "content_type", "application/json")
                    draft.Long("请求头（JSON）", "headers", hint("headers", "可以留空"), code = true, height = 66.dp)
                    draft.Long("内容", "body", hint("body", "{\"message\":\"{{message}}\",\"title\":\"{{title}}\"}"), code = true, height = 88.dp)
                    draft.Text("用户名", "username", "可以留空")
                    draft.Secret("密码", "password", hint("password", "可以留空"))
                    SubmitButton("保存", enabled = "url" in filled || draft.text("url").isNotBlank(), onDone = onBack) {
                        val body = draft.json().only("method", "content_type", "username")
                        listOf("url", "headers", "body", "password").forEach { name -> draft.text(name).ifBlank { null }?.let { body.put(name, it) } }
                        panel.send("PUT", "notifications/webhook", body, "已保存")
                    }
                }
            }
        }
    }
}

// ---------- 登录设备和日志 ----------

@Composable
fun KomariSessionsPage(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad(panel.version) { (panel.read("sessions") as? JSONArray)?.objects().orEmpty() }
    val logs = rememberLoad(panel.version) { panel.read("logs") as JSONObject }
    var leaving by remember { mutableStateOf<JSONObject?>(null) }
    var all by remember { mutableStateOf(false) }
    PageFrame("登录设备", onBack) {
        loaded(load) { rows ->
            block(14.dp) {
                Card {
                    rows.forEachIndexed { index, row ->
                        if (index > 0) Divider(64.dp)
                        val name = deviceName(row.text("agent").orEmpty())
                        val mine = name == "Norhaven"
                        SettingRow(
                            name, note = listOf(row.text("ip").orEmpty(), shortTime(parseTime(row.text("at"), ZoneOffset.UTC))).filter { it.isNotEmpty() }.joinToString(" · "), value = if (row.on("current")) "当前" else null,
                            leading = { IconTile(if (mine) Glyph.Server else Glyph.Globe, if (mine) Hue.GREEN else Hue.BLUE, 32.dp) },
                            trailing = if (row.on("current")) null else ({ AppButton("退出", kind = ButtonKind.DANGER, compact = true, description = "退出 $name") { leaving = row } }),
                        )
                    }
                }
            }
            block(12.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("全部退出", Modifier.fillMaxWidth(), ButtonKind.DANGER, feel = Feel.HEAVY) { all = true }
                    Label("全部退出后，App 会用保存的密码重新登录；开了两步验证时，要再输一次验证码。", Type.facts, Modifier.padding(horizontal = 8.dp), palette.text3, lines = 3)
                }
            }
        }
        val recent = logs.data?.objects("items").orEmpty().take(3)
        if (recent.isNotEmpty()) block {
            Group("最近操作") {
                recent.forEach {
                    LogRow(it)
                    Divider(14.dp)
                }
                SettingRow("全部日志", go = Go.NEXT) { panel.go("logs") }
            }
        }
    }
    leaving?.let { row ->
        val name = deviceName(row.text("agent").orEmpty())
        ConfirmDialog("退出 $name？", "这台设备要重新登录才能进入 Komari 后台。", "退出", { leaving = null }) { panel.send("DELETE", "sessions/${segment(row.text("id").orEmpty())}", done = "已退出 $name") }
    }
    if (all) ConfirmDialog("退出全部设备？", "所有浏览器都要重新登录。App 会自动重新登录，开了两步验证时要再输一次验证码。", "全部退出", { all = false }) { panel.send("DELETE", "sessions", done = "已全部退出") }
}

@Composable
private fun LogRow(row: JSONObject) = SettingRow(logText(row.text("text").orEmpty()), note = listOf(row.text("ip").orEmpty(), shortTime(parseTime(row.text("at"), ZoneOffset.UTC))).filter { it.isNotEmpty() }.joinToString(" · "))

@Composable
fun KomariLogsPage(model: AppModel, onBack: () -> Unit) {
    var keyword by rememberSaveable { mutableStateOf("") }
    var pages by remember(keyword) { mutableIntStateOf(1) }
    val load = rememberLoad(keyword, pages) {
        // 连续输入时等停下来再搜。
        if (keyword.isNotEmpty() && pages == 1) delay(300)
        val rows = mutableListOf<JSONObject>()
        var total = 0
        // 每次从头读取，翻页期间新增的记录不会造成重复。
        for (page in 1..pages) (model.panel.read("logs", mapOf("page" to "$page", "q" to keyword.trim().ifEmpty { null })) as JSONObject).let {
            rows += it.objects("items")
            total = it.optInt("total")
        }
        rows.distinctBy { it.optInt("id") } to total
    }
    PageFrame("操作日志", onBack) {
        block(14.dp) { Field(keyword, { keyword = it.take(100) }, "搜索内容或 IP", minHeight = 42.dp, leading = Glyph.Search, clearable = true) }
        loaded(load) { (rows, total) ->
            if (rows.isEmpty()) item { EmptyState(if (keyword.isBlank()) "还没有日志" else "没有找到") } else block(12.dp) {
                Group {
                    rows.forEachIndexed { index, row ->
                        if (index > 0) Divider(14.dp)
                        LogRow(row)
                    }
                }
            }
            if (rows.size < total) item { Box(Modifier.fillMaxWidth().padding(top = 8.dp), Alignment.Center) { TextAction("显示更早的") { pages++ } } }
        }
    }
}
