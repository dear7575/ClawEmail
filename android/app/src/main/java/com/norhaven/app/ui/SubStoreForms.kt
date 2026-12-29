package com.norhaven.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.norhaven.app.AppModel
import com.norhaven.app.Preview
import com.norhaven.app.SubStoreModel
import com.norhaven.app.data.ADD_PROXIES
import com.norhaven.app.data.CLIENTS
import com.norhaven.app.data.FILE_OPERATIONS
import com.norhaven.app.data.NODE_OPERATIONS
import com.norhaven.app.data.PROTOCOLS
import com.norhaven.app.data.QUICK
import com.norhaven.app.data.QUICK_OPTIONS
import com.norhaven.app.data.REGIONS
import com.norhaven.app.data.SCRIPTS
import com.norhaven.app.data.SORTS
import com.norhaven.app.data.StoreKind
import com.norhaven.app.data.newOperation
import com.norhaven.app.data.objects
import com.norhaven.app.data.on
import com.norhaven.app.data.operationArgs
import com.norhaven.app.data.operationForm
import com.norhaven.app.data.operationLabel
import com.norhaven.app.data.operationNote
import com.norhaven.app.data.orEmpty
import com.norhaven.app.data.segment
import com.norhaven.app.data.shownName
import com.norhaven.app.data.strings
import com.norhaven.app.data.text
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val MIHOMO = "mihomoConfig"
private val FAILURES = listOf(
    "disabled" to "报错并通知", "enabled" to "跳过失败的，并通知", "quiet" to "跳过失败的，不通知", "fallbackNotify" to "任何错误都返回空结果，并通知", "fallbackQuiet" to "任何错误都返回空结果，不通知",
)
private val MERGES = listOf("" to "不使用", "localFirst" to "使用，本地的在前", "remoteFirst" to "使用，远程的在前")

private fun blank(kind: StoreKind) = JSONObject().put("process", JSONArray()).apply {
    when (kind) {
        StoreKind.SUB -> put("source", "remote")
        StoreKind.COLLECTION -> put("subscriptions", JSONArray()).put("subscriptionTags", JSONArray())
        StoreKind.FILE -> put("source", "local").put("type", "file")
    }
}

/** 用空格、逗号或换行分开的标签。 */
private fun splitTags(text: String) = JSONArray(text.split(Regex("[\\s,，、]+")).filter { it.isNotEmpty() }.distinct())

/** 新增或修改订阅、组合订阅和文件；[name] 为空时是新增。 */
@Composable
fun StoreForm(model: AppModel, store: SubStoreModel, kind: StoreKind, name: String, onBack: () -> Unit) {
    // 文件的内容不在列表里，修改前要单独读取。
    val load = rememberLoad(kind, name) {
        when {
            name.isEmpty() -> blank(kind)
            kind == StoreKind.FILE -> model.panel.read("wholeFile/${segment(name)}") as JSONObject
            else -> model.panel.read("${kind.one}/${segment(name)}") as JSONObject
        }
    }
    val start = load.data
    if (start != null) FormBody(model, store, kind, name, start, onBack)
    else PageFrame("编辑", onBack) { loaded(load) {} }
}

@Composable
private fun FormBody(model: AppModel, store: SubStoreModel, kind: StoreKind, old: String, start: JSONObject, onBack: () -> Unit) {
    val panel = model.panel
    val draft = rememberDraft(kind, old) {
        JSONObject(start.toString()).apply {
            put("displayName", shownName(this).takeIf { it != text("name") }.orEmpty())
            put("tagText", strings("tag").joinToString("，"))
            put("process", JSONArray(optJSONArray("process").orEmpty().objects().onEach { if (it.isNull("id")) it.put("id", UUID.randomUUID().toString()) }))
        }
    }
    val failureKey = if (kind == StoreKind.FILE) "ignoreFailedRemoteFile" else "ignoreFailedRemoteSub"
    val config = kind == StoreKind.FILE && draft.text("type") == MIHOMO
    var more by rememberSaveable { mutableStateOf(false) }

    /** 整理成要提交的内容；有问题时返回说明。 */
    fun build(): Pair<JSONObject?, String?> {
        val name = draft.text("name").trim()
        if (name.isEmpty()) return null to "请填写名称"
        if ('/' in name) return null to "名称里不能有斜杠"
        if (kind == StoreKind.COLLECTION && draft.names("subscriptions").isEmpty() && draft.names("subscriptionTags").isEmpty()) return null to "请选择订阅"
        if (config && draft.text("sourceType").ifEmpty { "collection" } in setOf("subscription", "collection") && draft.text("sourceName").isBlank()) return null to "请选择来源"
        val body = draft.json().put("name", name).put("displayName", draft.text("displayName").trim()).put("tag", splitTags(draft.text("tagText")))
        // 旧版网页只认这个写法。
        body.put("display-name", body.getString("displayName")).remove("tagText")
        if (draft.text(failureKey) == "disabled") body.put(failureKey, false)
        return body to null
    }

    PageFrame(if (old.isEmpty()) "新增${kind.label}" else "编辑", onBack) {
        block(14.dp) {
            Form(if (kind == StoreKind.SUB) "可以填多个链接，每行一个。" else null) {
                draft.Text("名称", "name", if (kind == StoreKind.FILE) "例如 mihomo.yaml" else "例如 主力")
                when (kind) {
                    StoreKind.SUB -> SourceFields(draft, "订阅链接", "节点内容")
                    StoreKind.COLLECTION -> Unit
                    StoreKind.FILE -> FileFields(draft, store)
                }
            }
        }
        if (kind == StoreKind.COLLECTION) block(12.dp) { MemberPicker(draft, store) }
        block { Operations(draft, store, kind, config) }
        block {
            Group {
                SettingRow("更多设置", Glyph.Tune, note = if (more) null else "显示名称、标签、下载方式等", trailing = { Glyph(if (more) Glyph.Down else Glyph.Forward, 16.dp, tint = palette.faint) }) { more = !more }
                if (more) {
                    Column(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(14.dp)) {
                        draft.Text("显示名称", "displayName", "留空则显示名称")
                        draft.Text("标签", "tagText", "多个标签用逗号分开")
                        draft.Text("备注", "remark", "备注")
                        if (kind != StoreKind.COLLECTION) {
                            draft.Text("下载时的 User-Agent", "ua", "留空则用默认")
                            draft.Text("代理", "proxy", "例如 socks5://127.0.0.1:7890", KeyboardType.Uri)
                        } else draft.Text("代理", "proxy", "例如 socks5://127.0.0.1:7890", KeyboardType.Uri)
                        if (kind == StoreKind.FILE) draft.Text("流量信息链接", "subInfoUrl", "可以留空", KeyboardType.Uri)
                        else draft.Text("自定流量信息", "subUserinfo", "流量信息或查询链接，可以留空")
                        draft.Text("图标链接", "icon", "可以留空", KeyboardType.Uri)
                        val failure = when (val value = draft[failureKey]) {
                            true -> "quiet"
                            null, false, "" -> "disabled"
                            else -> value.toString()
                        }
                        Choose("下载失败时", if (kind == StoreKind.FILE) FAILURES.take(3) else FAILURES, failure) { draft[failureKey] = it }
                    }
                    Box(Modifier.padding(top = 14.dp)) { Divider(14.dp) }
                    when (kind) {
                        StoreKind.SUB -> {
                            draft.Switch("转发客户端的 User-Agent", "passThroughUA", "打开后上面填的不生效")
                            draft.Switch("不使用缓存", "noCache", "每次都重新下载")
                            draft.Switch("不查询流量", "noFlow")
                        }
                        StoreKind.COLLECTION -> {
                            draft.Switch("返回第一条订阅的流量", "firstSubFlow")
                            draft.Switch("不查询流量", "noFlow")
                        }
                        StoreKind.FILE -> {
                            draft.Switch("不使用缓存", "noCache", "每次都重新下载")
                            draft.Switch("作为附件下载", "download", "文件名用显示名称")
                        }
                    }
                }
            }
        }
        block {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AppButton(if (kind == StoreKind.FILE) "预览结果" else "预览节点", Modifier.fillMaxWidth(), ButtonKind.PLAIN, Glyph.Eye) {
                    // 没有起名也能先看结果。
                    val body = build().first ?: draft.json().apply { if (optString("name").isBlank()) put("name", "预览") }
                    store.preview = Preview(kind, shownName(body), body)
                    panel.go("preview")
                }
                SubmitButton("保存") {
                    val (body, problem) = build()
                    if (body == null) return@SubmitButton problem
                    val name = body.getString("name")
                    val error = if (old.isEmpty()) panel.send("POST", kind.path, body, "已新增") else panel.send("PATCH", "${kind.one}/${segment(old)}", body, "已保存")
                    if (error == null) {
                        store.load()
                        if (old.isEmpty()) panel.swap(kind.one, name) else {
                            panel.renamed(kind.one, old, name)
                            onBack()
                        }
                    }
                    error
                }
            }
        }
    }
}

private fun Draft.names(name: String): List<String> = (this[name] as? JSONArray).orEmpty().let { list -> (0 until list.length()).map(list::getString) }

/** 远程链接或自己写的内容，也可以两样一起用。 */
@Composable
private fun SourceFields(draft: Draft, link: String, content: String) {
    val source = draft.text("source").ifEmpty { "remote" }
    val merge = draft.text("mergeSources")
    val both = merge == "localFirst" || merge == "remoteFirst"
    FieldGroup("来源") { Segments(listOf("remote" to "远程链接", "local" to "自己填写"), source) { draft["source"] = it } }
    if (source == "remote" || both) draft.Long(link, "url", "https://example.com/sub?token=…", height = 80.dp)
    if (source == "local" || both) draft.Long(content, "content", "粘贴到这里", code = true, height = 140.dp)
    Choose(if (source == "remote") "同时使用自己填写的内容" else "同时使用远程链接", MERGES, if (both) merge else "") { draft["mergeSources"] = it }
}

@Composable
private fun FileFields(draft: Draft, store: SubStoreModel) {
    val config = draft.text("type") == MIHOMO
    FieldGroup("类型") { Segments(listOf("file" to "普通文件", MIHOMO to "Mihomo 配置"), if (config) MIHOMO else "file") { draft["type"] = it } }
    if (!config) {
        SourceFields(draft, "文件链接", "文件内容")
        return
    }
    val source = draft.text("sourceType").ifEmpty { "collection" }
    Choose("节点来自", listOf("collection" to "组合订阅", "subscription" to "订阅", "remote" to "远程链接", "local" to "自己填写", "none" to "不使用"), source) {
        draft["sourceType"] = it
        draft["sourceName"] = ""
    }
    when (source) {
        "collection", "subscription" -> {
            SourcePicker(store, StoreKind.entries.first { it.source == source }, draft.text("sourceName")) { draft["sourceName"] = it }
            Label("先生成只有节点的配置，再用下面的操作加入规则。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 3)
        }
        "remote" -> draft.Long("文件链接", "url", "https://example.com/config.yaml", height = 80.dp)
        "local" -> draft.Long("文件内容", "content", "粘贴到这里", code = true, height = 140.dp)
    }
    if (source == "remote" || source == "local") FieldGroup("怎么使用") { Segments(listOf("config" to "作为配置", "proxy" to "只取节点"), draft.text("mode").ifEmpty { "config" }) { draft["mode"] = it } }
}

@Composable
private fun SourcePicker(store: SubStoreModel, kind: StoreKind, value: String, onPick: (String) -> Unit) =
    Choose(kind.label, store.of(kind).map { it.name to it.title }, value, storeIcon(kind), onPick)

/** 组合订阅选哪些订阅；按标签选的以后新加的也会算进来。 */
@Composable
private fun MemberPicker(draft: Draft, store: SubStoreModel) {
    val chosen = draft.names("subscriptions")
    val byTag = draft.names("subscriptionTags")
    fun flip(name: String, list: List<String>, value: String) {
        draft[name] = JSONArray(if (value in list) list - value else list + value)
    }
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Group("包含的订阅", if (chosen.size > 1) "节点按点选的先后排列。" else null) {
            val subs = store.of(StoreKind.SUB)
            if (subs.isEmpty()) SettingRow("还没有订阅")
            subs.forEachIndexed { index, sub ->
                if (index > 0) Divider(14.dp)
                PickRow(sub.title, chosen.indexOf(sub.name).takeIf { it >= 0 }) { flip("subscriptions", chosen, sub.name) }
            }
        }
        val tags = (store.of(StoreKind.SUB).flatMap { it.tags } + byTag).distinct()
        if (tags.isNotEmpty()) Group("按标签选", "以后加上这个标签的订阅也会包含进来。") {
            tags.forEachIndexed { index, tag ->
                if (index > 0) Divider(14.dp)
                SwitchRow(tag, tag in byTag) { flip("subscriptionTags", byTag, tag) }
            }
        }
    }
}

/** 选中后右侧显示是第几个。 */
@Composable
private fun PickRow(title: String, place: Int?, onClick: () -> Unit) = SettingRow(title, feel = Feel.TICK, value = place?.let { "${it + 1}" }, valueColor = palette.control, trailing = if (place == null) null else ({ Glyph(Glyph.Check, 16.dp, "已选择", palette.control) }), onClick = onClick)

// ---------- 操作 ----------

@Composable
private fun Operations(draft: Draft, store: SubStoreModel, kind: StoreKind, config: Boolean) {
    val all = draft.list("process")
    val quick = all.firstOrNull { it.optString("type") == QUICK }
    val list = all.filter { it.optString("type") != QUICK }
    var editing by remember { mutableStateOf<JSONObject?>(null) }
    var adding by remember { mutableStateOf(false) }
    var tuning by remember { mutableStateOf(false) }
    fun save(items: List<JSONObject>, common: JSONObject? = quick) {
        draft["process"] = JSONArray(listOfNotNull(common) + items)
    }
    Group(if (kind == StoreKind.FILE) "处理内容" else "处理节点", if (list.size > 1) "从上到下依次执行，按住右边的横线拖动可以换顺序。" else null) {
        if (kind != StoreKind.FILE) {
            val used = QUICK_OPTIONS.count { option -> quick?.optJSONObject("args")?.text(option.key).let { it != null && it != option.values[0].first } }
            SettingRow("常用设置", Glyph.Tune, value = if (used == 0) "默认" else "改了 $used 项", go = Go.NEXT) { tuning = true }
            Divider(14.dp)
        }
        Reorder({ draft.list("process").filter { it.optString("type") != QUICK } }, { it.optString("id") }, { operationLabel(it.optString("type")) }, OPERATION_ROW, { save(it) }, firstLine = false) { item, handle ->
            Row(Modifier.fillMaxWidth().height(OPERATION_ROW).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).fillMaxHeight().tap(role = null) { editing = item }.alpha(if (item.on("disabled")) 0.45f else 1f).padding(start = 14.dp), Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
                    Label(item.text("customName")?.ifBlank { null } ?: operationLabel(item.optString("type")), Type.row)
                    val note = operationNote(item)
                    val text = if (item.on("disabled")) "已停用" else note
                    if (text.isNotEmpty()) Label(text, Type.facts, color = palette.text3)
                }
                handle()
            }
        }
        if (list.isNotEmpty()) Divider(14.dp)
        SettingRow("添加操作", Glyph.Plus) { adding = true }
    }
    val choices = if (kind != StoreKind.FILE) NODE_OPERATIONS else if (config) FILE_OPERATIONS + ADD_PROXIES else FILE_OPERATIONS
    if (adding) FormSheet("添加操作", { adding = false }) { _ ->
        Card(radius = 16.dp) {
            choices.forEachIndexed { index, choice ->
                if (index > 0) Divider(14.dp)
                SettingRow(choice.label, note = choice.note, go = Go.NEXT) {
                    adding = false
                    editing = newOperation(choice.id)
                }
            }
        }
    }
    editing?.let { item ->
        val fresh = list.none { it.optString("id") == item.optString("id") }
        OperationSheet(store, item, fresh, { editing = null }, { save(list.filter { it.optString("id") != item.optString("id") }) }) { changed ->
            save(if (fresh) list + changed else list.map { if (it.optString("id") == item.optString("id")) changed else it })
        }
    }
    if (tuning) QuickSheet(quick, { tuning = false }) { save(list, it) }
}

private val OPERATION_ROW = 60.dp

@Composable
private fun QuickSheet(quick: JSONObject?, onDismiss: () -> Unit, onSave: (JSONObject) -> Unit) = FormSheet("常用设置", onDismiss) { _ ->
    val draft = rememberDraft { JSONObject(quick?.optJSONObject("args")?.toString() ?: "{}") }
    Options(null, "对全部节点生效，“默认”表示不改。", *QUICK_OPTIONS.map<_, @Composable () -> Unit> { option ->
        { ChooseRow(option.label, option.values, draft.text(option.key).ifEmpty { option.values[0].first }) { draft[option.key] = it } }
    }.toTypedArray())
    SubmitButton("确定", onDone = onDismiss) {
        val args = draft.json()
        QUICK_OPTIONS.forEach { if (args.isNull(it.key)) args.put(it.key, it.values[0].first) }
        onSave((quick?.let { JSONObject(it.toString()) } ?: newOperation(QUICK)).put("args", args))
        null
    }
}

@Composable
private fun OperationSheet(store: SubStoreModel, item: JSONObject, fresh: Boolean, onDismiss: () -> Unit, onRemove: () -> Unit, onSave: (JSONObject) -> Unit) {
    val type = item.optString("type")
    FormSheet(operationLabel(type), onDismiss) { _ ->
        val draft = rememberDraft(item.optString("id")) { operationForm(type, item.opt("args")) }
        var note by rememberSaveable { mutableStateOf(item.text("customName").orEmpty()) }
        var disabled by rememberSaveable { mutableStateOf(item.on("disabled")) }
        OperationFields(draft, store, type)
        FieldGroup("备注名") { Field(note, { note = it.take(60) }, "可以留空") }
        Card { SwitchRow("启用", !disabled) { disabled = !it } }
        SubmitButton("确定", onDone = onDismiss) {
            try {
                onSave(JSONObject(item.toString()).put("args", operationArgs(type, draft.json())).put("customName", note.trim()).put("disabled", disabled))
                null
            } catch (problem: IllegalArgumentException) {
                problem.message
            }
        }
        if (!fresh) AppButton("移除这个操作", Modifier.fillMaxWidth(), ButtonKind.DANGER, Glyph.Trash) {
            onRemove()
            onDismiss()
        }
    }
}

@Composable
private fun Draft.Pick(title: String, name: String, options: List<Pair<String, String>>) = FieldGroup(title) { Segments(options, text(name)) { this[name] = it } }

@Composable
private fun Draft.Keep() = FieldGroup("符合条件的节点") { Segments(listOf("true" to "保留", "false" to "去掉"), "${on("keep")}") { this["keep"] = it == "true" } }

/** 排成几列、可以选多个。 */
@Composable
private fun Draft.Many(title: String, name: String, options: List<Pair<String, String>>, columns: Int) = FieldGroup(title) {
    val chosen = names(name)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.chunked(columns).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.forEach { (id, text) -> PickTile(text, id in chosen, Modifier.weight(1f)) { this@Many[name] = JSONArray(if (id in chosen) chosen - id else chosen + id) } }
                repeat(columns - line.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun OperationFields(draft: Draft, store: SubStoreModel, type: String) {
    when (type) {
        "Regex Filter" -> {
            draft.Keep()
            draft.Long("节点名称的正则", "lines", "香港|HK\n每行一条，符合任意一条就算", code = true)
        }
        "Region Filter" -> {
            draft.Keep()
            draft.Many("地区", "value", REGIONS, 4)
        }
        "Type Filter" -> {
            draft.Keep()
            draft.Many("协议", "value", (PROTOCOLS + draft.names("value")).distinct().map { it to it }, 3)
        }
        "Regex Rename Operator" -> draft.Long("改名规则", "lines", "原来的正则 => 新的文字\n每行一条", code = true)
        "Regex Delete Operator" -> draft.Long("要删掉的文字", "lines", "正则，每行一条", code = true)
        "Flag Operator" -> {
            draft.Pick("国旗", "mode", listOf("add" to "加上", "remove" to "去掉"))
            if (draft.text("mode") == "add") Choose("台湾节点使用", listOf("cn" to "🇨🇳", "ws" to "🇼🇸", "tw" to "🇹🇼"), draft.text("tw")) { draft["tw"] = it }
        }
        "Sort Operator" -> Choose("顺序", SORTS, draft.text("value")) { draft["value"] = it }
        "Regex Sort Operator" -> {
            draft.Long("排列顺序", "lines", "香港\n日本\n每行一条正则，先写的排在前面", code = true)
            draft.Pick("其余的节点", "order", listOf("asc" to "A 到 Z", "desc" to "Z 到 A", "original" to "不变"))
        }
        "Handle Duplicate Operator" -> {
            draft.Pick("同名的节点", "action", listOf("rename" to "加上编号", "delete" to "只留一个"))
            if (draft.text("action") == "rename") {
                draft.Pick("编号位置", "position", listOf("front" to "名称前面", "back" to "名称后面"))
                draft.Text("分隔符", "link", "-")
                draft.Text("编号用的数字", "template", "0 1 2 3 4 5 6 7 8 9")
            }
        }
        "Resolve Domain Operator" -> {
            Choose("解析服务", listOf("Google" to "Google", "Cloudflare" to "Cloudflare", "Ali" to "阿里", "Tencent" to "腾讯", "IP-API" to "IP-API", "Custom" to "自定义"), draft.text("provider"), Glyph.Globe) { draft["provider"] = it }
            if (draft.text("provider") == "Custom") draft.Long("DNS 地址", "url", "https://dns.example.com/dns-query", height = 66.dp)
            draft.Pick("解析成", "type", listOf("IPv4" to "IPv4", "IPv6" to "IPv6"))
            Choose("解析之后", listOf("disabled" to "全部保留", "removeFailed" to "去掉解析失败的", "IPOnly" to "只留 IP 节点", "IPv4Only" to "只留 IPv4 节点", "IPv6Only" to "只留 IPv6 节点"), draft.text("filter")) { draft["filter"] = it }
            draft.Pick("缓存结果", "cache", listOf("enabled" to "开", "disabled" to "关"))
            draft.Text("超时", "timeout", "默认", KeyboardType.Number, "毫秒", 6)
        }
        in SCRIPTS -> {
            draft.Pick("脚本", "mode", listOf("link" to "链接", "script" to "自己写"))
            if (draft.text("mode") == "link") draft.Long("脚本链接", "content", "https://example.com/rename.js#key=value\n参数写在 # 后面", height = 80.dp)
            else {
                draft.Long("脚本内容", "content", "function operator(proxies) {\n  return proxies\n}", code = true, height = 200.dp)
                draft.Long("参数", "params", "key=value\n每行一个，可以留空", code = true, height = 66.dp)
            }
            Label("脚本在你的 Sub-Store 服务器上运行，只使用信得过的。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 2)
        }
        ADD_PROXIES.id -> {
            val source = draft.text("sourceType")
            FieldGroup("节点来自") {
                Segments(listOf("subscription" to "订阅", "collection" to "组合订阅"), source) {
                    draft["sourceType"] = it
                    draft["sourceName"] = ""
                }
            }
            SourcePicker(store, StoreKind.entries.first { it.source == source }, draft.text("sourceName")) { draft["sourceName"] = it }
            draft.Pick("原有的节点", "position", listOf("replace" to "换掉", "front" to "放在后面", "back" to "放在前面"))
        }
        else -> {
            draft.Long("参数", "json", "JSON", code = true, height = 160.dp)
            Label("App 还不认识这种操作，可以直接改参数，或到网页上修改。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 2)
        }
    }
}

// ---------- 同步任务 ----------

@Composable
fun TaskForm(model: AppModel, store: SubStoreModel, old: String, onBack: () -> Unit) {
    val panel = model.panel
    val draft = rememberDraft(old) {
        store.task(old)?.let { JSONObject(it.toString()).put("displayName", shownName(it).takeIf { shown -> shown != old }.orEmpty()) }
            ?: JSONObject().put("type", "subscription").put("platform", "ClashMeta").put("sync", true)
    }
    val kind = StoreKind.entries.firstOrNull { it.source == draft.text("type") } ?: StoreKind.SUB
    PageFrame(if (old.isEmpty()) "新增同步任务" else "编辑", onBack) {
        block(14.dp) {
            Form("需要先在设置里填写 GitHub Token。") {
                draft.Text("文件名", "name", "例如 clash.yaml")
                draft.Text("显示名称", "displayName", "可以留空")
                FieldGroup("内容来自") {
                    Segments(StoreKind.entries.map { it.source to it.label }, kind.source) {
                        draft["type"] = it
                        draft["source"] = ""
                    }
                }
                SourcePicker(store, kind, draft.text("source")) { draft["source"] = it }
                if (kind != StoreKind.FILE) Choose("客户端", CLIENTS.drop(1), draft.text("platform"), Glyph.Phone) { draft["platform"] = it }
            }
        }
        block(12.dp) {
            // 旧数据没有 upload，表示要上传。
            Options(null, null,
                { draft.Switch("定时同步", "sync", "按 Sub-Store 部署时设置的时间") },
                { SwitchRow("上传到 Gist", draft["upload"] != false, note = "关掉后只执行，不上传") { draft["upload"] = it } },
                if (kind == StoreKind.FILE) null else ({ draft.Switch("包含客户端不支持的节点", "includeUnsupportedProxy") }),
            )
        }
        block(12.dp) { Form("填写后按自己的时间执行，不跟随统一的定时。例如 55 23 * * * 表示每天 23:55。") { draft.Text("单独定时", "cron", "可以留空") } }
        block {
            SubmitButton("保存") {
                val name = draft.text("name").trim()
                if (!name.matches(Regex("[a-zA-Z0-9._-]+"))) return@SubmitButton "文件名只能用字母、数字、点、横线和下划线"
                if (draft.text("source").isEmpty()) return@SubmitButton "请选择内容来自哪里"
                val body = draft.json().put("name", name).put("cron", draft.text("cron").trim())
                val error = if (old.isEmpty()) panel.send("POST", "artifacts", body, "已新增") else panel.send("PATCH", "artifact/${segment(old)}", body, "已保存")
                if (error == null) {
                    store.load()
                    if (old.isEmpty()) panel.swap("task", name) else {
                        panel.renamed("task", old, name)
                        onBack()
                    }
                }
                error
            }
        }
    }
}

// ---------- 设置 ----------

private class Setting(val key: String, val label: String, val hint: String, val unit: String? = null, val number: Boolean = true)

private val SYNC_SETTINGS = listOf(
    Setting("githubUser", "GitHub 用户名", "可以留空", number = false),
    Setting("githubProxy", "GitHub 加速地址", "可以留空", number = false),
    Setting("githubApiUrl", "GitHub API 地址", "https://api.github.com", number = false),
)
private val DOWNLOAD_SETTINGS = listOf(
    Setting("defaultUserAgent", "默认 User-Agent", "可以留空", number = false),
    Setting("defaultFlowUserAgent", "查询流量的 User-Agent", "可以留空", number = false),
    Setting("defaultProxy", "默认代理", "例如 socks5://127.0.0.1:7890", number = false),
    Setting("defaultTimeout", "下载超时", "8000", "毫秒"),
    Setting("backendRequestConcurrency", "同时下载几个", "10"),
)
private val CACHE_SETTINGS = listOf(
    Setting("resourceCacheTtl", "订阅缓存多久", "3600", "秒"),
    Setting("headersCacheTtl", "流量缓存多久", "60", "秒"),
    Setting("scriptCacheTtl", "脚本缓存多久", "172800", "秒"),
    Setting("cacheThreshold", "超过多大不缓存", "1024", "KB"),
    Setting("logsMaxCount", "保存多少条日志", "0，表示不保存"),
)

@Composable
fun StoreSettings(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad(panel.version) { panel.read("settings") as? JSONObject ?: JSONObject() }
    val env = rememberLoad(Unit) { panel.read("utils/env") as? JSONObject ?: JSONObject() }
    val start = load.data
    val draft = rememberDraft(start?.toString()) { JSONObject(start?.toString() ?: "{}") }
    PageFrame("设置", onBack) {
        loaded(load) { saved ->
            block(14.dp) {
                Form("同步任务会用这个 Token 上传到你的 Gist，只需要 gist 权限。填写后只存在 Sub-Store 里，App 读不到。", "同步到 Gist") {
                    draft.Secret("GitHub Token", "gistToken", if (saved.optBoolean("hasGistToken")) "已设置，留空则不变" else "ghp_…")
                    SYNC_SETTINGS.forEach { SettingField(draft, it) }
                }
            }
            block { Form(title = "下载订阅") { DOWNLOAD_SETTINGS.forEach { SettingField(draft, it) } } }
            block { Form("留空则使用默认值。", "缓存和日志") { CACHE_SETTINGS.forEach { SettingField(draft, it) } } }
            block {
                SubmitButton("保存") {
                    // 只提交改过的；改 GitHub 相关的内容会让服务重新连接。
                    val body = JSONObject()
                    (SYNC_SETTINGS + DOWNLOAD_SETTINGS + CACHE_SETTINGS).forEach { one ->
                        val value = draft.text(one.key).trim()
                        if (value != saved.text(one.key).orEmpty()) body.put(one.key, value)
                    }
                    draft.text("gistToken").trim().takeIf { it.isNotEmpty() }?.let { body.put("gistToken", it) }
                    if (body.length() == 0) "没有修改" else panel.send("PATCH", "settings", body, "已保存")
                }
            }
            env.data?.text("version")?.let { version -> block(12.dp) { Label("Sub-Store $version", Type.facts, Modifier.fillMaxWidth(), palette.text3, align = androidx.compose.ui.text.style.TextAlign.Center) } }
        }
    }
}

@Composable
private fun SettingField(draft: Draft, one: Setting) = draft.Text(one.label, one.key, one.hint, if (one.number) KeyboardType.Number else KeyboardType.Text, one.unit)
