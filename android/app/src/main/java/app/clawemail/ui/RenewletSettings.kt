package app.clawemail.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import app.clawemail.data.CHANNELS
import app.clawemail.data.JOB_STATES
import app.clawemail.data.RenewletHome
import app.clawemail.data.STATUSES
import app.clawemail.data.channelBody
import app.clawemail.data.channelName
import app.clawemail.data.day
import app.clawemail.data.dayText
import app.clawemail.data.itemLabel
import app.clawemail.data.labelOf
import app.clawemail.data.objects
import app.clawemail.data.on
import app.clawemail.data.only
import app.clawemail.data.secret
import app.clawemail.data.segment
import app.clawemail.data.strings
import app.clawemail.data.text
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import java.util.UUID

private val PROVIDERS = listOf("frankfurter" to "Frankfurter", "floatrates" to "FloatRates", "exchange-api" to "Exchange API")
private val BASIC = arrayOf("defaultCurrency", "monthlyBudget", "exchangeRateProvider", "notificationTimeLocal", "timezone", "notificationReminderDays", "showExpired")

private suspend fun AppModel.renewlet(path: String, query: Map<String, String?> = emptyMap()) = panel.read(path, query) as JSONObject

// ---------- 设置 ----------

@Composable
fun RenewletSettings(model: AppModel, home: RenewletHome, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad(panel.version) { model.renewlet("settings") }
    val overview = rememberLoad(panel.version) { model.renewlet("notifications/overview") }
    val work = rememberCoroutineScope()
    PageFrame("设置和提醒渠道", onBack) {
        loaded(load) { data ->
            val settings = data.getJSONObject("settings")
            block(14.dp) { BasicForm(model, home, settings.only(*BASIC)) }
            block {
                val enabled = settings.strings("enabledChannels")
                Group("提醒渠道", "由 Renewlet 自己发送。快到期时 Norhaven 也会在手机上提醒，不开这些也可以。") {
                    CHANNELS.forEachIndexed { index, channel ->
                        if (index > 0) Divider(14.dp)
                        val on = channel.id in enabled
                        SettingRow(channel.label, value = if (on) "开" else "关", valueColor = if (on) palette.good else palette.text3, go = Go.NEXT) { panel.go("channel", channel.id) }
                    }
                }
            }
            block {
                val summary = overview.data?.optJSONObject("summary")
                val next = summary?.optJSONObject("nextCheck")
                val batch = summary?.optJSONObject("nextContentBatch")
                Group("发送情况", summary?.strings("blockers")?.joinToString("\n")?.ifEmpty { null }) {
                    if (next != null) {
                        SettingRow("下次检查", value = scheduleText(next, home))
                        Divider(14.dp)
                        SettingRow("下次有内容", value = batch?.let { "${scheduleText(it, home)}，${it.objects("items").size} 项" } ?: "暂时没有")
                        Divider(14.dp)
                    }
                    SettingRow("立即检查并发送", note = "把现在该提醒的发到已打开的渠道") {
                        work.launch {
                            model.show("正在检查")
                            panel.send("POST", "notifications/run", JSONObject()) { reply -> model.show(runText(reply as? JSONObject)) }?.let(model::show)
                        }
                    }
                }
            }
        }
    }
}

private fun scheduleText(at: JSONObject, home: RenewletHome) = "${dayText(day(at.text("scheduledLocalDate")), home.today)} ${at.text("scheduledLocalTime").orEmpty()}"

private fun runText(reply: JSONObject?): String {
    val summary = reply?.optJSONObject("summary") ?: return "现在没有要提醒的"
    val failed = summary.objects("failed")
    return if (failed.isEmpty()) "已发送到 ${summary.strings("succeeded").joinToString("、", transform = ::channelName)}"
    else failed.joinToString("\n") { "${channelName(it.text("channel").orEmpty())}发送失败：${it.text("error")}" }
}

@Composable
private fun BasicForm(model: AppModel, home: RenewletHome, settings: JSONObject) {
    val draft = rememberDraft(settings.toString()) { settings }
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Form(title = "花费") {
            Choose("统计用的货币", currencyOptions(home.currencies, draft.text("defaultCurrency")), draft.text("defaultCurrency"), Glyph.Database) { draft["defaultCurrency"] = it }
            draft.Text("每月预算", "monthlyBudget", "0", KeyboardType.Decimal, max = 14)
            Choose("汇率来源", PROVIDERS, draft.text("exchangeRateProvider"), Glyph.Swap) { draft["exchangeRateProvider"] = it }
        }
        Form(title = "提醒") {
            FieldGroup("默认提前几天") {
                Field(draft.text("notificationReminderDays"), { draft["notificationReminderDays"] = it.filter(Char::isDigit).take(4) }, "3", keyboard = KeyboardOptions(keyboardType = KeyboardType.Number), suffix = "天")
            }
            draft.Text("每天几点提醒", "notificationTimeLocal", "08:00", KeyboardType.Text, max = 5)
            Choose("时区", remember { ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") }.sorted().map { it to it } }, draft.text("timezone"), Glyph.Globe) { draft["timezone"] = it }
            Card { draft.Switch("过期的也提醒", "showExpired") }
        }
        val body = JSONObject().apply { BASIC.forEach { name -> if (settings.has(name) && draft[name].toString() != settings.get(name).toString()) put(name, if (name == "notificationReminderDays") draft.number(name) ?: 0 else draft[name]) } }
        SubmitButton("保存", enabled = body.length() > 0) {
            when {
                !Regex("([01]\\d|2[0-3]):[0-5]\\d").matches(draft.text("notificationTimeLocal")) -> "时间写成 08:00 这样"
                draft.text("monthlyBudget").toBigDecimalOrNull() == null -> "请填写每月预算，不限制填 0"
                else -> model.panel.send("PUT", "settings", body, "已保存")
            }
        }
    }
}

@Composable
fun ChannelPage(model: AppModel, id: String, onBack: () -> Unit) {
    val panel = model.panel
    val channel = CHANNELS.first { it.id == id }
    val load = rememberLoad(id) { model.renewlet("settings") }
    PageFrame(channel.label, onBack) {
        loaded(load) { data ->
            val settings = data.getJSONObject("settings")
            val enabled = settings.strings("enabledChannels")
            val status = data.optJSONObject("secretStatus")
            block(14.dp) {
                val draft = rememberDraft(id) { settings.only(*channel.fields.filter { !it.secret }.map { it.name }.toTypedArray()).put("channelOn", id in enabled) }
                val busy = remember { mutableStateOf(false) }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Card { draft.Switch("启用", "channelOn") }
                    Form("密钥保存在 Renewlet 里，这里看不到原文。") {
                        channel.fields.forEach { field ->
                            val saved = status?.optJSONObject(field.name)?.on("configured") == true
                            val clearing = draft.on("clear:${field.name}")
                            when {
                                field.secret -> {
                                    draft.Secret(field.title, field.name, if (clearing) "保存后清除" else if (saved) "已设置，留空则不变" else field.hint)
                                    if (saved && field.kind == "optional") TextAction(if (clearing) "不清除" else "清除已保存的${field.title}") { draft["clear:${field.name}"] = !clearing }
                                }
                                field.kind == "text" -> draft.Text(field.title, field.name, field.hint)
                                field.kind == "long" -> draft.Long(field.title, field.name, field.hint)
                                field.kind == "switch" -> Card { draft.Switch(field.title, field.name) }
                                else -> Choose(field.title, field.kind.split(',').map { it.substringBefore('=') to it.substringAfter('=') }, draft.text(field.name)) { draft[field.name] = it }
                            }
                        }
                        SubmitButton("发送测试提醒", ButtonKind.SUBTLE, busy = busy) {
                            panel.send("POST", "notifications/test", JSONObject().put("channel", id).put("settings", channelBody(channel, draft.json(), null)), "已发送，看看有没有收到")
                        }
                        SubmitButton("保存", busy = busy, onDone = onBack) {
                            val channels = if (draft.on("channelOn")) (enabled + id).distinct() else enabled - id
                            panel.send("PUT", "settings", channelBody(channel, draft.json(), channels), "已保存")
                        }
                    }
                }
            }
        }
    }
}

// ---------- 提醒记录 ----------

private const val PAGE = 30

@Composable
fun ReminderHistory(model: AppModel, home: RenewletHome, onBack: () -> Unit) {
    var filter by rememberSaveable { mutableStateOf("all") }
    var pages by remember(filter) { mutableStateOf(1) }
    var opened by remember { mutableStateOf<JSONObject?>(null) }
    val load = rememberLoad(filter, pages) {
        val jobs = mutableListOf<JSONObject>()
        var more = true
        // 每次从头读取，翻页期间新增的记录不会造成重复。
        for (page in 0 until pages) if (more) model.renewlet("notifications/history", mapOf("status" to filter, "limit" to "$PAGE", "offset" to "${page * PAGE}")).let {
            jobs += it.objects("jobs")
            more = it.on("hasMore")
        }
        Triple(filter, jobs.distinctBy { it.text("id") }, more)
    }
    PageFrame("提醒记录", onBack) {
        chips(listOf("all" to "全部", "sent" to "已发送", "failed" to "失败", "skipped" to "没有内容"), filter, 14) { filter = it }
        if (load.data?.first != filter && load.error == null) {
            item { Loading() }
            return@PageFrame
        }
        loaded(load) { (_, jobs, more) ->
            if (jobs.isEmpty()) item { EmptyState("还没有记录") } else block(14.dp) {
                Group {
                    jobs.forEachIndexed { index, job ->
                        if (index > 0) Divider(14.dp)
                        val status = job.text("status").orEmpty()
                        val items = job.optJSONObject("result")?.optJSONObject("message")?.objects("items").orEmpty()
                        SettingRow(
                            labelOf(JOB_STATES, status), note = items.joinToString("、") { it.text("name").orEmpty() }.ifEmpty { job.text("lastError") }, value = scheduleText(job, home),
                            tint = if (status == "failed") palette.danger else null, go = Go.NEXT,
                        ) { opened = job }
                    }
                }
            }
            if (more) block(12.dp) { AppButton("加载更多", Modifier.fillMaxWidth(), ButtonKind.PLAIN) { pages++ } }
        }
    }
    opened?.let { job ->
        FormSheet(labelOf(JOB_STATES, job.text("status")), { opened = null }) {
            val result = job.optJSONObject("result")
            val message = result?.optJSONObject("message")
            val channels = result?.optJSONObject("channels")
            Facts(null, listOfNotNull(
                Fact("计划时间", scheduleText(job, home)), Fact("尝试次数", "${job.optInt("attempts")}"),
                channels?.strings("succeeded")?.ifEmpty { null }?.let { Fact("发送成功", it.joinToString("、", transform = ::channelName)) },
            ))
            val errors = listOfNotNull(job.text("lastError")?.ifBlank { null }) + channels?.objects("failed").orEmpty().map { "${channelName(it.text("channel").orEmpty())}：${it.text("error")}" }
            if (errors.isNotEmpty()) Group("失败原因", padding = CardPadding) { Label(errors.distinct().joinToString("\n"), Type.facts, color = palette.danger, lines = 20) }
            val content = listOfNotNull(message?.text("title"), message?.text("content")).filter { it.isNotBlank() }.joinToString("\n\n")
            if (content.isNotEmpty()) Group("内容", padding = CardPadding) { Label(content, Type.facts, color = palette.text2, lines = 100) }
        }
    }
}

// ---------- 分类、付款方式和货币 ----------

private val LISTS = listOf("categories" to "分类", "paymentMethods" to "付款方式", "currencies" to "货币")

/** 自带的付款方式编号都是小写英文；自己加的带 custom- 开头。 */
private const val OWN = "custom-"

@Composable
fun ListsPage(model: AppModel, home: RenewletHome, onBack: () -> Unit) {
    val panel = model.panel
    var list by rememberSaveable { mutableStateOf("categories") }
    val saved = home.config.objects(list)
    var items by remember(list, saved.toString()) { mutableStateOf(saved) }
    var editing by remember { mutableStateOf<JSONObject?>(null) }
    var word by rememberSaveable { mutableStateOf("") }
    val changed = items.toString() != saved.toString()
    val currency = list == "currencies"
    PageFrame("分类、付款方式和货币", onBack, action = if (currency) null else ({ RoundButton(Glyph.Plus, "新增") { editing = JSONObject() } })) {
        block(14.dp) { Segments(LISTS, list) { list = it; word = "" } }
        if (changed) block(12.dp) { SubmitButton("保存") { panel.send("PUT", "custom-config", JSONObject().put(list, JSONArray(items)), "已保存").also { if (it == null) panel.renewlet.load() } } }
        if (currency) {
            block(12.dp) { Field(word, { word = it }, "搜索货币", leading = Glyph.Search, clearable = true) }
            val names = currencyOptions(items.map { it.getString("value") }, "").toMap()
            val shown = items.filter { names[it.getString("value")].orEmpty().contains(word.trim(), ignoreCase = true) }
            block(12.dp) { Label("关掉的货币不会出现在选项里。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3) }
            itemsIndexed(shown, key = { _, item -> item.getString("value") }) { _, item ->
                val value = item.getString("value")
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
                    Card { SwitchRow(names[value] ?: value, item.optBoolean("enabled", true)) { on -> items = items.map { if (it === item) JSONObject(it.toString()).put("enabled", on) else it } } }
                }
            }
        } else block(12.dp) {
            Group(note = "按住右边的横线调整顺序，点名称可以修改。") {
                Reorder({ items }, { it.getString("value") }, ::itemLabel, 52.dp, { items = it }, firstLine = false) { item, handle ->
                    Row(Modifier.fillMaxWidth().height(52.dp).tap(role = null) { editing = item }.padding(start = 14.dp, end = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Label(itemLabel(item), Type.row, Modifier.weight(1f))
                        val used = home.items.count { (if (list == "categories") it.category else it.payment) == item.getString("value") }
                        if (used > 0) Label("$used 项", Type.facts.digits, color = palette.text3)
                        handle()
                    }
                }
            }
        }
    }
    editing?.let { old ->
        val value = old.text("value")
        FormSheet(if (value == null) "新增${labelOf(LISTS, list)}" else "修改${labelOf(LISTS, list)}", { editing = null }) {
            var name by remember { mutableStateOf(if (value == null) "" else itemLabel(old)) }
            FieldGroup("名称") { Field(name, { name = it.take(80) }, "名称") }
            SubmitButton("完成", enabled = name.isNotBlank() && items.none { it !== old && itemLabel(it) == name.trim() }) {
                if (value == null) {
                    val id = OWN + UUID.randomUUID().toString().take(8)
                    items = listOf(JSONObject().put("id", id).put("value", id).put("labels", JSONObject().put("zh-CN", name.trim()).put("en-US", name.trim()))) + items
                } else items = items.map { if (it === old) JSONObject(it.toString()).apply { getJSONObject("labels").put("zh-CN", name.trim()) } else it }
                editing = null
                null
            }
            val removable = value != null && items.size > 1 && (list == "categories" || value.startsWith(OWN))
            if (removable) SubmitButton("删除", ButtonKind.DANGER) {
                items = items.filter { it !== old }
                editing = null
                null
            }
            Label("改好后点页面上的“保存”才会生效。" + if (removable) "删除后，用到它的项目会显示原来的编号。" else "", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 3)
        }
    }
}

// ---------- 链接和 Token ----------

@Composable
fun FeedsPage(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad(panel.version) {
        val items = mutableListOf<JSONObject>()
        do {
            val page = model.renewlet("subscriptions/calendar-feeds", mapOf("limit" to "50", "offset" to "${items.size}")).getJSONObject("calendarFeeds")
            items += page.objects("items")
        } while (page.on("hasMore") && page.objects("items").isNotEmpty())
        items
    }
    var opened by remember { mutableStateOf<Pair<String, String>?>(null) }
    PageFrame("日历订阅", onBack) {
        block(14.dp) {
            Group(note = "把链接添加到手机或电脑的日历里，就能看到续费日期。知道链接的人都能查看，不要发给别人。") {
                SettingRow("全部项目", Glyph.Calendar, go = Go.NEXT) { opened = "全部项目" to "calendar-feed" }
            }
        }
        loaded(load) { items ->
            if (items.isNotEmpty()) block {
                Group("单个项目") {
                    items.forEachIndexed { index, item ->
                        if (index > 0) Divider(14.dp)
                        val target = item.getJSONObject("subscription")
                        SettingRow(target.text("name").orEmpty(), value = labelOf(STATUSES, target.text("status")), go = Go.NEXT) { opened = target.text("name").orEmpty() to "subscriptions/${segment(target.getString("id"))}/calendar-feed" }
                    }
                }
            }
        }
    }
    opened?.let { (name, path) -> FeedSheet(model, name, path) { opened = null } }
}

/** 开启、复制、更换和关闭一个日历链接。 */
@Composable
fun FeedSheet(model: AppModel, name: String, path: String, onDismiss: () -> Unit) = FormSheet("日历订阅：$name", onDismiss) { busy ->
    val panel = model.panel
    val load = rememberLoad(path, panel.version) { model.renewlet(path).getJSONObject("calendarFeed") }
    // 正在确认的操作：换链接或关闭。
    var asking by remember { mutableStateOf("") }
    val feed = load.data
    if (feed == null) load.error?.let { Label(it, Type.facts, Modifier.padding(horizontal = 6.dp), palette.danger, lines = 4) } ?: Loading()
    else if (!feed.on("enabled")) {
        Label("开启后会生成一个链接，添加到日历应用里使用。", Type.body, Modifier.padding(horizontal = 6.dp), palette.text2, lines = 3)
        SubmitButton("开启", busy = busy) { panel.send("POST", path, JSONObject(), "已开启") }
    } else {
        feed.text("feedUrl")?.let { url -> AppButton("复制链接", Modifier.fillMaxWidth(), ButtonKind.SOLID, Glyph.Copy, feel = Feel.DONE) { model.copy(url, "已复制链接", secret = true) } }
        AppButton("换一个新链接", Modifier.fillMaxWidth(), ButtonKind.SUBTLE) { asking = "rotate" }
        AppButton("关闭日历订阅", Modifier.fillMaxWidth(), ButtonKind.DANGER, feel = Feel.HEAVY) { asking = "close" }
    }
    val rotate = asking == "rotate"
    if (asking.isNotEmpty()) ConfirmDialog(if (rotate) "换一个新链接？" else "关闭日历订阅？", "原来的链接马上失效，用到它的日历不再更新。", if (rotate) "更换" else "关闭", { asking = "" }) {
        if (rotate) panel.send("POST", "$path/rotate", JSONObject(), "已换成新链接") else panel.send("DELETE", path, done = "已关闭")
    }
}

@Composable
fun PublicPage(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    val work = rememberCoroutineScope()
    val openUrl = rememberOpenUrl(model)
    val load = rememberLoad(panel.version) { model.renewlet("public-status-page").getJSONObject("publicStatusPage") }
    var closing by remember { mutableStateOf(false) }
    PageFrame("公开状态页", onBack) {
        loaded(load) { page ->
            if (!page.on("enabled")) {
                item { EmptyState("没有开启", "开启后会生成一个网页，知道链接的人不用登录就能看到你的续费项目。") }
                block(0.dp) { SubmitButton("开启") { panel.send("POST", "public-status-page", JSONObject(), "已开启") } }
                return@loaded
            }
            block(14.dp) {
                Group {
                    val url = page.text("pageUrl").orEmpty()
                    SettingRow("复制链接", Glyph.Copy, feel = Feel.DONE) { model.copy(url, "已复制链接") }
                    Divider()
                    SettingRow("打开看看", Glyph.Outside, go = Go.OUTSIDE) { openUrl(url) }
                }
            }
            block {
                val names = listOf("showPrices" to "显示价格", "hideExpired" to "隐藏已到期的", "hideLifetime" to "隐藏买断的")
                Group(note = "某个项目不想公开，可以在编辑里打开“不在公开状态页显示”。") {
                    names.forEachIndexed { index, (name, title) ->
                        if (index > 0) Divider(14.dp)
                        SwitchRow(title, page.on(name)) { on ->
                            val body = JSONObject().apply { names.forEach { put(it.first, if (it.first == name) on else page.on(it.first)) } }
                            work.launch { panel.send("PATCH", "public-status-page", body, "已保存")?.let(model::show) }
                        }
                    }
                }
            }
            block { AppButton("关闭状态页", Modifier.fillMaxWidth(), ButtonKind.DANGER) { closing = true } }
        }
    }
    if (closing) ConfirmDialog("关闭公开状态页？", "现在的链接马上打不开，再次开启会换成新链接。", "关闭", { closing = false }) { panel.send("DELETE", "public-status-page", done = "已关闭") }
}

@Composable
fun TokensPage(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad(panel.version) { (panel.read("api-tokens") as JSONArray).let { list -> (0 until list.length()).map { list.getJSONObject(it) } } }
    var adding by remember { mutableStateOf(false) }
    var made by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<JSONObject?>(null) }
    PageFrame("只读 Token", onBack, action = { RoundButton(Glyph.Plus, "新增") { adding = true } }) {
        loaded(load) { tokens ->
            if (tokens.isEmpty()) item { EmptyState("还没有 Token", "给别的程序读取续费项目用，不能修改。") } else block(14.dp) {
                Group(note = "点一下可以删除。") {
                    tokens.forEachIndexed { index, token ->
                        if (index > 0) Divider()
                        SettingRow(token.text("name").orEmpty(), Glyph.Key, note = "${token.text("tokenPrefix").orEmpty()}…" + if (token.on("own")) "，Norhaven 正在用" else "") { deleting = token }
                    }
                }
            }
        }
    }
    if (adding) FormSheet("新增 Token", { adding = false }) { busy ->
        var name by remember { mutableStateOf("") }
        FieldGroup("名称") { Field(name, { name = it.take(80) }, "例如 家里的看板") }
        SubmitButton("创建", enabled = name.isNotBlank(), busy = busy, onDone = { adding = false }) {
            panel.send("POST", "api-tokens", JSONObject().put("name", name.trim())) { made = (it as? JSONObject)?.text("plainToken") }
        }
    }
    made?.let { token ->
        FormSheet("Token 已创建", { made = null }) {
            Label("只显示这一次，请现在复制保存。", Type.body, Modifier.padding(horizontal = 6.dp), palette.text2, lines = 2)
            Card(padding = CardPadding) { Label(token, Type.facts, lines = 4) }
            AppButton("复制", Modifier.fillMaxWidth(), ButtonKind.SOLID, Glyph.Copy, feel = Feel.DONE) { model.copy(token, "已复制 Token", secret = true); made = null }
        }
    }
    deleting?.let { token ->
        ConfirmDialog("删除“${token.text("name")}”？", if (token.on("own")) "这是 Norhaven 登录到期后用来继续查看的 Token，删除后到期就只能重新登录。" else "正在用它的程序会马上读取不到内容。", "删除", { deleting = null }) {
            panel.send("DELETE", "api-tokens/${segment(token.getString("id"))}", done = "已删除 Token")
        }
    }
}
