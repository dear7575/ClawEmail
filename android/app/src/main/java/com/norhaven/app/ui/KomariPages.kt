package com.norhaven.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.norhaven.app.AppModel
import com.norhaven.app.Spot
import com.norhaven.app.data.BILLING_CYCLES
import com.norhaven.app.data.CURRENCY_SIGNS
import com.norhaven.app.data.GB
import com.norhaven.app.data.INSTALL_FLAGS
import com.norhaven.app.data.Node
import com.norhaven.app.data.TRAFFIC_MODES
import com.norhaven.app.data.TRAFFIC_TYPES
import com.norhaven.app.data.byteText
import com.norhaven.app.data.expiryDay
import com.norhaven.app.data.expiryText
import com.norhaven.app.data.expiryValue
import com.norhaven.app.data.gbText
import com.norhaven.app.data.installCommand
import com.norhaven.app.data.installTarget
import com.norhaven.app.data.isMirror
import com.norhaven.app.data.labelOf
import com.norhaven.app.data.objects
import com.norhaven.app.data.only
import com.norhaven.app.data.segment
import com.norhaven.app.data.strings
import com.norhaven.app.data.text
import com.norhaven.app.data.trafficUsed
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

/** Komari 登录后的下级页面。 */
@Composable
fun KomariPage(model: AppModel, spot: Spot) {
    val back = model.panel::back
    val id = spot.id.orEmpty()
    when (spot.page) {
        "node" -> NodeForm(model, id, back)
        "install" -> InstallPage(model, id, back)
        "traffic" -> TrafficPage(model, id, back)
        "task" -> TaskForm(model, id, back)
        "sort" -> KomariSort(model, id == "tasks", back)
        "site" -> KomariSitePage(model, back)
        "notifications" -> KomariNoticePage(model, back)
        "webhook" -> KomariWebhookPage(model, back)
        "sessions" -> KomariSessionsPage(model, back)
        "logs" -> KomariLogsPage(model, back)
    }
}

/** 正在管理的 Komari 里的节点。 */
val AppModel.managedNodes: List<Node> get() = hub.nodes.filter { it.serviceId == panel.service?.id }

// ---------- 节点 ----------

@Composable
fun NewNodeSheet(model: AppModel, onDismiss: () -> Unit) = FormSheet("新增节点", onDismiss) { busy ->
    var name by rememberSaveable { mutableStateOf("") }
    FieldGroup("名称") { Field(name, { name = it.take(100) }, "例如 大阪 01") }
    val admins = model.hub.admins
    if (admins.size > 1) Choose("添加到", admins.map { it.id to it.name }, model.panel.service?.id.orEmpty(), Glyph.Server) { id -> admins.firstOrNull { it.id == id }?.let { model.panel.open(it) } }
    SubmitButton("新增", enabled = name.isNotBlank(), busy = busy, onDone = onDismiss) {
        model.panel.send("POST", "nodes", JSONObject().put("name", name.trim())) { reply -> (reply as? JSONObject)?.text("uuid")?.let { model.panel.go("install", it) } }
    }
}

@Composable
private fun NodeForm(model: AppModel, id: String, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad(id) { (panel.read("nodes") as? JSONArray)?.objects().orEmpty().firstOrNull { it.text("uuid") == id } ?: JSONObject() }
    PageFrame("编辑节点", onBack) {
        loaded(load) { node ->
            if (node.length() == 0) item { EmptyState("这个节点已被删除") } else item { NodeFields(model, node, onBack) }
        }
    }
}

@Composable
private fun NodeFields(model: AppModel, node: JSONObject, onBack: () -> Unit) = Column(Modifier.padding(horizontal = 16.dp).padding(top = 14.dp)) {
    val draft = rememberDraft(node.text("uuid")) {
        val price = node.optDouble("price", 0.0)
        val cycle = "${node.optInt("billing_cycle")}"
        node.only("name", "group", "tags", "remark", "public_remark", "hidden", "auto_renewal").put("free", price == -1.0)
            .put("price", if (price <= 0) "" else price.toBigDecimal().stripTrailingZeros().toPlainString())
            .put("currency", node.text("currency")?.ifBlank { null } ?: "$")
            .put("cycle", if (cycle == "0") "30" else if (BILLING_CYCLES.any { it.first == cycle }) cycle else "custom").put("days", cycle)
            .put("expires", expiryDay(node.text("expired_at"))?.toString() ?: JSONObject.NULL)
    }
    Form {
        draft.Text("名称", "name", "例如 香港 01", max = 100)
        Side({ draft.Text("分组", "group", "可以留空", max = 100) }, { draft.Text("标签", "tags", "用分号隔开") })
        draft.Text("公开备注", "public_remark", "所有人都能看到")
        draft.Text("私有备注", "remark", "只有登录后能看到")
    }
    Box(Modifier.padding(top = 12.dp)) { Card { draft.Switch("对访客隐藏", "hidden", "不登录的人看不到这个节点") } }
    Box(Modifier.padding(top = 20.dp)) {
        Form("价格留空时不显示。自动续费只是把到期时间往后推一个周期，不会真的付款。", "续费") {
            if (!draft.on("free")) Side({ draft.Text("价格", "price", "0", KeyboardType.Decimal, max = 12) }, { Choose("货币", (CURRENCY_SIGNS + (draft.text("currency") to draft.text("currency"))).distinctBy { it.first }, draft.text("currency"), Glyph.Database) { draft["currency"] = it } })
            Choose("付款周期", BILLING_CYCLES + ("custom" to "自定义天数"), draft.text("cycle"), Glyph.Calendar) { draft["cycle"] = it }
            if (draft.text("cycle") == "custom") draft.Text("每几天付一次", "days", "30", KeyboardType.Number, "天", 4)
            ExpiryField(draft)
            Card(fill = palette.field) {
                draft.Switch("免费", "free")
                Divider(14.dp)
                draft.Switch("自动续费", "auto_renewal", "到期后如果还在线，自动改成下个周期")
            }
        }
    }
    Box(Modifier.padding(top = 20.dp)) {
        SubmitButton("保存", enabled = draft.text("name").isNotBlank(), onDone = onBack) {
            val price = if (draft.on("free")) -1.0 else draft.text("price").ifBlank { "0" }.toDoubleOrNull()?.takeIf { it >= 0 }
            val cycle = if (draft.text("cycle") == "custom") draft.number("days")?.takeIf { it > 0 } else draft.text("cycle").toInt()
            when {
                price == null -> "价格不正确"
                cycle == null -> "请填写每几天付一次"
                else -> {
                    val body = draft.json().only("name", "group", "remark", "public_remark", "hidden", "currency", "auto_renewal").put("price", price).put("billing_cycle", cycle)
                        .put("tags", draft.text("tags").split(';', '；', '、', '，', ',').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(";"))
                    val day = draft.text("expires").ifEmpty { null }?.let(LocalDate::parse)
                    if (day != expiryDay(node.text("expired_at"))) body.put("expired_at", expiryValue(day, node.text("expired_at")))
                    model.panel.send("PATCH", "nodes/${segment(node.getString("uuid"))}", body, "已保存")
                }
            }
        }
    }
}

@Composable
private fun ExpiryField(draft: Draft) {
    var open by remember { mutableStateOf(false) }
    val day = draft.text("expires").ifEmpty { null }?.let(LocalDate::parse)
    FieldGroup("到期时间") { PickField(expiryText(day)) { open = true } }
    if (open) DateDialog(if (day != null && day.year < 2100) "$day" else "", day != null, { open = false }) { draft["expires"] = it }
    if (day == null) TextAction("设为长期") { draft["expires"] = "${LocalDate.now().plusYears(200)}" }
}

// ---------- 接入命令 ----------

@Composable
private fun InstallPage(model: AppModel, id: String, onBack: () -> Unit) {
    // 命令里有节点的密钥，每次打开都会在服务器上留下记录，不自动重复读取。
    val load = rememberLoad(id) { model.panel.read("nodes/${segment(id)}/install") as JSONObject }
    val node = model.managedNodes.firstOrNull { it.id == id }
    var system by rememberSaveable { mutableStateOf("linux") }
    val flags = remember { mutableStateListOf<String>() }
    var mirror by rememberSaveable { mutableStateOf("") }
    var choosing by remember { mutableStateOf(false) }
    PageFrame("接入命令", onBack) {
        block(14.dp) {
            val online = node?.online == true
            val note = if (online) "已连接" else if (node?.lastSeen != null) lastSeen(node) else "已创建，等待连接"
            LeadCard(Glyph.Server, Hue.GREEN, node?.name ?: "新节点", note, if (online) palette.good else palette.warning)
        }
        loaded(load) { data ->
            val template = data.text(system).orEmpty()
            val (host, token) = installTarget(data.text("linux").orEmpty())
            val command = installCommand(template, system == "windows", flags, mirror)
            block {
                Group("在这台服务器上运行", "命令里有这个节点的密钥，相当于密码，不要发给别人。App 只在打开这一页时读取，不保存。", CardPadding) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Segments(listOf("linux" to "Linux", "windows" to "Windows", "macos" to "macOS"), system) { system = it }
                        Label(
                            if (token.isEmpty()) command else command.replace(token, "••••••••"), Type.facts.copy(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 19.sp),
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(palette.field).padding(horizontal = 13.dp, vertical = 11.dp), palette.text2, lines = 14,
                        )
                        AppButton("复制命令", Modifier.fillMaxWidth(), ButtonKind.SOLID, Glyph.Copy, feel = Feel.DONE) { model.copy(command, "已复制命令", secret = true) }
                    }
                }
            }
            block(12.dp) {
                val count = flags.size + if (mirror.isBlank()) 0 else 1
                Group(null, "运行后会自动连上，不用刷新。节点会连接 $host，如果那台服务器打不开这个地址，请在“更多 → 站点设置”里填写节点连接用的地址。") {
                    SettingRow("安装选项", value = if (count == 0) "默认" else "已选 $count 项", go = Go.NEXT) { choosing = true }
                }
            }
        }
    }
    if (choosing) FormSheet("安装选项", { choosing = false }) { _ ->
        var draft by remember { mutableStateOf(mirror) }
        Card(radius = 16.dp) {
            INSTALL_FLAGS.forEachIndexed { index, (flag, title, note) ->
                if (index > 0) Divider(14.dp)
                SwitchRow(title, flag in flags, note = note) { if (it) flags += flag else flags -= flag }
            }
        }
        FieldGroup("GitHub 加速地址（可选）") { Field(draft, { draft = it.take(200) }, "服务器打不开 GitHub 时填写") }
        SubmitButton("完成", onDone = { choosing = false }) { if (isMirror(draft)) null.also { mirror = draft.trim() } else "加速地址不正确" }
    }
}

// ---------- 流量 ----------

@Composable
private fun TrafficPage(model: AppModel, id: String, onBack: () -> Unit) {
    val panel = model.panel
    val work = rememberCoroutineScope()
    val path = "nodes/${segment(id)}/traffic"
    val load = rememberLoad(id, panel.version) { panel.read(path) as JSONObject }
    var editing by remember { mutableStateOf<String?>(null) }
    fun change(vararg values: Pair<String, Any>) {
        val body = JSONObject().apply { values.forEach { (name, value) -> put(name, value) } }
        work.launch { panel.send("PUT", path, body, "已保存") { reply -> (reply as? JSONObject)?.let { load.data = it } }?.let(model::show) }
    }
    val zones = rememberZones()
    PageFrame("流量", onBack) {
        loaded(load) { data ->
            val up = data.optDouble("effective_up", 0.0)
            val down = data.optDouble("effective_down", 0.0)
            val limit = data.optDouble("traffic_limit", 0.0)
            val type = data.text("traffic_limit_type")?.ifEmpty { null } ?: "max"
            val mode = data.text("mode") ?: "agent"
            val used = trafficUsed(type, up, down)
            block(14.dp) {
                Card {
                    Column(Modifier.padding(14.dp), Arrangement.spacedBy(4.dp)) {
                        Label("本周期已用", Type.facts, color = palette.text3)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Label(byteText(used), Type.hello.digits, Modifier.alignByBaseline())
                            Label(if (limit > 0) "共 ${byteText(limit)}" else "不限流量", Type.body.digits, Modifier.alignByBaseline(), palette.text3)
                        }
                        if (limit > 0) Box(Modifier.padding(top = 8.dp)) { UsageBar(used / limit, 6.dp) }
                    }
                    SettingRow("下载", value = byteText(down), valueColor = palette.text)
                    Divider(14.dp)
                    SettingRow("上传", value = byteText(up), valueColor = palette.text)
                    val end = data.text("cycle_end_at")?.let { runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()).toLocalDate() }.getOrNull() }?.takeIf { it.year > 2000 }
                    if (end != null) {
                        Divider(14.dp)
                        SettingRow("下次重置", value = "${end.year} 年 ${end.monthValue} 月 ${end.dayOfMonth} 日", valueColor = palette.text)
                    }
                }
            }
            block {
                Group("额度") {
                    SettingRow("流量上限", value = if (limit > 0) byteText(limit) else "不限", go = Go.NEXT) { editing = "limit" }
                    Divider(14.dp)
                    ChooseRow("计算方式", TRAFFIC_TYPES, type, Glyph.Swap) { change("traffic_limit_type" to it) }
                }
            }
            block {
                Group("重置", when (mode) {
                    "agent" -> "按节点程序自己的统计显示。改成其他方式后，由 Komari 记录流量，现在的用量会保留。"
                    "manual" -> "不会自动重置，需要时在下面手动重置。"
                    else -> null
                }) {
                    Box(Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = if (mode in setOf("agent", "manual")) 14.dp else 4.dp)) { Segments(TRAFFIC_MODES, mode) { if (it != mode) change("mode" to it) } }
                    if (mode == "monthly") ChooseRow("每月几号", (1..31).map { "$it" to "$it 日" }, "${data.optInt("reset_day", 1)}", Glyph.Calendar) { change("reset_day" to it.toInt()) }
                    if (mode == "fixed_days") {
                        SettingRow("每几天重置", value = "${data.optInt("interval_days", 30)} 天", go = Go.NEXT) { editing = "days" }
                        Divider(14.dp)
                        SettingRow("从哪天开始算", value = data.text("anchor_date")?.ifEmpty { null } ?: "未设置", go = Go.NEXT) { editing = "anchor" }
                    }
                    if (mode == "monthly" || mode == "fixed_days") {
                        Divider(14.dp)
                        ChooseRow("时区", listOf("" to "跟随 Komari") + zones, data.text("timezone").orEmpty(), Glyph.Globe) { change("timezone" to it) }
                    }
                }
            }
            if (mode != "agent") block(12.dp) {
                Card {
                    SettingRow("校准已用流量", Glyph.Tune, go = Go.NEXT) { editing = "calibrate" }
                    Divider()
                    SettingRow("立即重置本周期", Glyph.Sync, go = Go.NEXT) { editing = "reset" }
                }
            }
        }
    }
    val data = load.data ?: return
    val close = { editing = null }
    when (editing) {
        "limit" -> NumberSheet("流量上限", "填 0 表示不限流量。1 TB 是 1024 GB。", gbText(data.optDouble("traffic_limit", 0.0)), "GB", close) { value ->
            panel.send("PUT", path, JSONObject().put("traffic_limit", (value * GB).toLong()), "已保存")
        }
        "days" -> NumberSheet("每几天重置", null, "${data.optInt("interval_days", 30)}", "天", close) { value ->
            if (value < 1 || value > 3660) "天数要在 1 到 3660 之间" else panel.send("PUT", path, JSONObject().put("interval_days", value.toInt()), "已保存")
        }
        "anchor" -> DateDialog(data.text("anchor_date").orEmpty(), false, close) { day -> day?.let { change("anchor_date" to it) } }
        "calibrate" -> CalibrateSheet(model, path, data, close)
        "reset" -> ConfirmDialog("重置本周期的流量？", "已用流量会从 0 重新开始算，不能恢复。", "重置", close) { panel.send("POST", "$path/reset", done = "已重置") }
    }
}

@Composable
private fun NumberSheet(title: String, note: String?, start: String, suffix: String, onDismiss: () -> Unit, onSave: suspend (Double) -> String?) = FormSheet(title, onDismiss) { busy ->
    var value by rememberSaveable { mutableStateOf(start) }
    if (note != null) Label(note, Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 3)
    Field(value, { value = it.take(12) }, title, keyboard = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal), suffix = suffix)
    val number = value.trim().toDoubleOrNull()?.takeIf { it >= 0 }
    SubmitButton("保存", enabled = number != null, busy = busy, onDone = onDismiss) { onSave(number ?: 0.0) }
}

@Composable
private fun CalibrateSheet(model: AppModel, path: String, data: JSONObject, onDismiss: () -> Unit) = FormSheet("校准已用流量", onDismiss) { busy ->
    val before = data.optDouble("effective_down", 0.0) to data.optDouble("effective_up", 0.0)
    var down by rememberSaveable { mutableStateOf(gbText(before.first)) }
    var up by rememberSaveable { mutableStateOf(gbText(before.second)) }
    fun bytes(text: String) = text.trim().toDoubleOrNull()?.takeIf { it >= 0 }?.times(GB)
    val next = bytes(down)?.let { a -> bytes(up)?.let { a to it } }
    val decimal = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal)
    Label("和服务商后台的数字对不上时，填后台显示的用量，之后从这个数继续累计。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 3)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.weight(1f)) { FieldGroup("下载（GB）") { Field(down, { down = it.take(12) }, "下载", keyboard = decimal) } }
        Box(Modifier.weight(1f)) { FieldGroup("上传（GB）") { Field(up, { up = it.take(12) }, "上传", keyboard = decimal) } }
    }
    Card { SettingRow("合计", value = "${byteText(before.first + before.second)} → ${next?.let { byteText(it.first + it.second) } ?: "—"}", valueColor = palette.text) }
    SubmitButton("保存", enabled = next != null, busy = busy, onDone = onDismiss) {
        model.panel.send("POST", "$path/calibrate", JSONObject().put("target_down", next!!.first.toLong()).put("target_up", next.second.toLong()), "已校准")
    }
}

// ---------- 延迟监测 ----------

private val PING_TYPES = listOf("icmp" to "ICMP", "tcp" to "TCP", "http" to "HTTP")

/** 有几个已登录的 Komari 时，选择管理哪个。 */
internal fun LazyListScope.adminChips(model: AppModel) {
    val admins = model.hub.admins
    if (admins.size > 1) chips(admins.map { it.id to it.name }, model.panel.service?.id.orEmpty(), 8) { id -> admins.firstOrNull { it.id == id }?.let { model.panel.open(it) } }
}

@Composable
fun PingsPage(root: Root) {
    val model = root.model
    val panel = model.panel
    val komari = panel.komari
    RootPage(root) {
        adminChips(model)
        if (!state(komari.tasks != null, komari.error, panel)) return@RootPage
        val tasks = komari.tasks.orEmpty()
        if (tasks.isEmpty()) {
            item { EmptyState("还没有延迟监测", "点右下角的加号，让各台节点定时连接一个地址，查看延迟和丢包。") }
            return@RootPage
        }
        block(14.dp) {
            Group("延迟监测", "由各台节点去连接这些地址，显示最近 1 小时的结果。") {
                tasks.forEachIndexed { index, task ->
                    if (index > 0) Divider(14.dp)
                    PingRow(task) { panel.go("task", "${task.optInt("id")}") }
                }
            }
        }
    }
}

@Composable
private fun PingRow(task: JSONObject, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
    Column(Modifier.weight(1f), Arrangement.spacedBy(1.dp)) {
        Label(task.text("name").orEmpty(), Type.row)
        Label("${labelOf(PING_TYPES, task.text("type"))} · ${task.text("target")}", Type.facts, color = palette.text3)
    }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        val loss = task.optDouble("loss", Double.NaN)
        val average = task.optDouble("avg", Double.NaN)
        val lossy = loss >= 5
        Label(
            if (lossy) "丢包 ${"%.0f".format(loss)}%" else if (average.isNaN()) "没有数据" else "平均 ${"%.0f".format(average)} ms",
            Type.value.digits, color = if (loss >= 50) palette.danger else if (lossy) palette.warning else if (average.isNaN()) palette.text3 else palette.text,
        )
        Label("${task.strings("clients").size} 台节点", Type.facts.digits, color = palette.text3)
    }
    Glyph(Glyph.Forward, 16.dp, tint = palette.faint)
}

private const val FIRST_NODES = 6

@Composable
private fun TaskForm(model: AppModel, id: String, onBack: () -> Unit) {
    val panel = model.panel
    val old = panel.komari.task(id)
    val nodes = model.managedNodes
    val draft = rememberDraft(id) {
        old?.only("name", "type", "target", "interval", "clients", "default_on")
            ?: JSONObject().put("name", "").put("type", "icmp").put("target", "").put("interval", 60).put("clients", JSONArray(nodes.map { it.id })).put("default_on", true)
    }
    var all by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val busy = remember { mutableStateOf(false) }
    val picked = (draft["clients"] as? JSONArray)?.let { list -> (0 until list.length()).map { list.optString(it) } }.orEmpty()
    PageFrame(if (id == "new") "新增监测" else "编辑监测", onBack) {
        if (id != "new" && old == null && panel.komari.tasks != null) {
            item { EmptyState("这项监测已被删除") }
            return@PageFrame
        }
        block(14.dp) {
            Form {
                draft.Text("名称", "name", "例如 上海电信", max = 100)
                Segments(PING_TYPES, draft.text("type")) { draft["type"] = it }
                draft.Text("地址", "target", when (draft.text("type")) { "http" -> "https://blog.example.net"; "tcp" -> "one.example.net:443"; else -> "one.example.net" }, KeyboardType.Uri)
                draft.Text("间隔", "interval", "60", KeyboardType.Number, "秒", 6)
            }
        }
        if (nodes.isNotEmpty()) block {
            Group("由哪些节点监测") {
                val shown = if (all || nodes.size <= FIRST_NODES + 1) nodes else nodes.take(FIRST_NODES)
                shown.forEachIndexed { index, node ->
                    if (index > 0) Divider(60.dp)
                    CheckRow(node, node.id in picked) { on -> draft["clients"] = JSONArray(if (on) picked + node.id else picked - node.id) }
                }
                Divider(14.dp)
                Row(Modifier.padding(horizontal = 4.dp)) {
                    if (shown.size < nodes.size) TextAction("显示全部 ${nodes.size} 台") { all = true }
                    val full = nodes.all { it.id in picked }
                    TextAction(if (full) "全不选" else "全选") { draft["clients"] = JSONArray(if (full) picked - nodes.map { it.id }.toSet() else (picked + nodes.map { it.id }).distinct()) }
                }
            }
        }
        block(12.dp) { Card { draft.Switch("新节点自动加入", "default_on", "只影响以后新增的节点") } }
        block {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Bottom) {
                if (old != null) AppButton("删除", Modifier.weight(1f), ButtonKind.DANGER, feel = Feel.HEAVY) { deleting = true }
                Box(Modifier.weight(2f)) {
                    SubmitButton("保存", enabled = draft.text("name").isNotBlank() && draft.text("target").isNotBlank(), busy = busy, onDone = onBack) {
                        val seconds = draft.number("interval")?.takeIf { it > 0 } ?: return@SubmitButton "间隔不正确"
                        val body = draft.json().put("interval", seconds).put("name", draft.text("name").trim()).put("target", draft.text("target").trim())
                        if (old == null) panel.send("POST", "tasks", body, "已新增") else panel.send("PUT", "tasks/$id", body, "已保存")
                    }
                }
            }
        }
    }
    if (deleting && old != null) ConfirmDialog("删除 ${old.text("name")}？", "这项监测和它的历史记录会从 Komari 里删除，不能恢复。", "删除", { deleting = false }) {
        panel.send("DELETE", "tasks/$id", done = "已删除 ${old.text("name")}").also { if (it == null) onBack() }
    }
}

/** 带勾选框的一台节点。 */
@Composable
private fun CheckRow(node: Node, on: Boolean, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().height(50.dp).tap(feel = Feel.TICK, role = Role.Checkbox) { onChange(!on) }.semantics { stateDescription = if (on) "已选" else "未选" }.padding(horizontal = 14.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    NodeTile(node, 32.dp)
    Label(node.name, Type.row, Modifier.weight(1f))
    val shape = RoundedCornerShape(7.dp)
    Box(Modifier.size(22.dp).clip(shape).background(if (on) palette.switchOn else Color.Transparent).then(if (on) Modifier else Modifier.border(1.5.dp, palette.track, shape)), Alignment.Center) {
        if (on) Glyph(Glyph.Check, 15.dp, tint = Color.White)
    }
}

// ---------- 排序 ----------

/** 调整监测或节点的顺序，Komari 的网页上也会一起变。 */
@Composable
private fun KomariSort(model: AppModel, tasks: Boolean, onBack: () -> Unit) {
    val panel = model.panel
    val path = if (tasks) "tasks" else "nodes"
    val load = rememberLoad(path) { (panel.read(path) as? JSONArray)?.objects().orEmpty().map { (if (tasks) "${it.optInt("id")}" else it.getString("uuid")) to it.text("name").orEmpty() } }
    var order by remember(load.data) { mutableStateOf(load.data.orEmpty()) }
    PageFrame(if (tasks) "监测排序" else "节点排序", onBack) {
        loaded(load) { saved ->
            if (saved.size < 2) item { EmptyState("不用排序", "两个以上才需要调整顺序。") } else {
                block(14.dp) {
                    Group(null, "按住右边的横线拖动。Komari 的网页上也会按这个顺序显示。") {
                        Reorder({ order }, { it.first }, { it.second }, 52.dp, { order = it }, firstLine = false) { (_, title), handle ->
                            Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Label(title, Type.row, Modifier.weight(1f))
                                handle()
                            }
                        }
                    }
                }
                block {
                    SubmitButton("保存", enabled = order != saved, onDone = onBack) {
                        val ids = order.map { if (tasks) it.first.toInt() else it.first }
                        panel.send("PUT", "$path/order", JSONObject().put("ids", JSONArray(ids)), "顺序已保存")
                    }
                }
            }
        }
    }
}
