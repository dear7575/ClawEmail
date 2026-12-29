package com.norhaven.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.norhaven.app.AppModel
import com.norhaven.app.PanelModel
import com.norhaven.app.Preview
import com.norhaven.app.Spot
import com.norhaven.app.SubStoreModel
import com.norhaven.app.Tab
import com.norhaven.app.data.CLIENTS
import com.norhaven.app.data.Flow
import com.norhaven.app.data.Share
import com.norhaven.app.data.Store
import com.norhaven.app.data.StoreItem
import com.norhaven.app.data.StoreKind
import com.norhaven.app.data.byteText
import com.norhaven.app.data.dateText
import com.norhaven.app.data.objects
import com.norhaven.app.data.on
import com.norhaven.app.data.segment
import com.norhaven.app.data.shortTime
import com.norhaven.app.data.shownName
import com.norhaven.app.data.text
import com.norhaven.app.data.usageText
import com.norhaven.app.notify.Link
import java.time.Instant
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Sub-Store 的下级页面。 */
@Composable
fun SubStorePage(model: AppModel, spot: Spot) {
    val panel = model.panel
    val store = panel.store
    val back = panel::back
    val id = spot.id.orEmpty()
    when (spot.page) {
        "edit" -> StoreForm(model, store, StoreKind.of(id.substringBefore('/')), id.substringAfter('/', ""), back)
        "preview" -> PreviewPage(model, store, back)
        "task" -> TaskPage(model, store, id, back)
        "edit-task" -> TaskForm(model, store, id, back)
        "archives" -> ArchivesPage(model, back)
        "sort" -> SortPage(model, store, back)
        "tags" -> TagsPage(model, back)
        "settings" -> StoreSettings(model, back)
        "logs" -> StoreLogs(model, back)
        else -> ItemPage(model, store, StoreKind.of(spot.page), id, back)
    }
}

fun storeIcon(kind: StoreKind) = when (kind) {
    StoreKind.SUB -> Glyph.Feed
    StoreKind.COLLECTION -> Glyph.Layers
    StoreKind.FILE -> Glyph.File
}

// ---------- 底栏页面 ----------

/** 按标签筛选；没有用到标签时不显示。 */
private fun LazyListScope.tagChips(store: SubStoreModel) {
    val tags = store.tags
    if (tags.isNotEmpty()) item(key = "tags") {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 8.dp), Arrangement.spacedBy(8.dp)) {
            Chip("全部", store.tag == null, fill = palette.card) { store.tag = null }
            tags.forEach { tag -> Chip(tag, store.tag == tag, fill = palette.card) { store.tag = tag } }
        }
    }
}

private fun LazyListScope.itemRows(panel: PanelModel, store: SubStoreModel, kind: StoreKind, title: String?, top: Int, trailing: (@Composable (StoreItem) -> Unit)? = null) {
    val list = store.shown(kind)
    if (list.isNotEmpty()) block(top.dp) {
        Group(title) {
            list.forEachIndexed { index, one ->
                if (index > 0) Divider(60.dp)
                TileRow(one.title, itemNote(store, one), { IconTile(storeIcon(kind), Hue.TEAL, 34.dp) }, "", trailing = trailing?.let { { it(one) } }) { panel.go(kind.one, one.name) }
            }
        }
    }
}

@Composable
fun SubsPage(root: Root, store: SubStoreModel) {
    val panel = root.model.panel
    var sharing by remember { mutableStateOf<StoreItem?>(null) }
    RootPage(root) {
        if (!state(store.items != null, store.error, panel)) return@RootPage
        if (store.of(StoreKind.SUB).isEmpty() && store.of(StoreKind.COLLECTION).isEmpty()) {
            item { EmptyState("还没有订阅", "点右下角的加号，添加机场的订阅链接或自己的节点。") }
            return@RootPage
        }
        if (store.keyword.isBlank()) {
            item(key = "head") { FlowHead(store) }
            item(key = "figures") {
                val synced = store.tasks.mapNotNull(::taskTime).maxOrNull()
                InCard { Figures(Figure("${store.of(StoreKind.SUB).size}", "订阅"), Figure("${store.of(StoreKind.COLLECTION).size}", "组合订阅"), Figure(synced?.let { shortTime(it) } ?: "—", "上次同步")) }
            }
        }
        tagChips(store)
        val subs = store.shown(StoreKind.SUB)
        if (subs.isNotEmpty()) block(if (store.tags.isEmpty()) 8.dp else 16.dp) {
            Group("订阅") {
                subs.forEachIndexed { index, sub ->
                    if (index > 0) Divider(14.dp)
                    SubRow(sub, store.flows[sub.name], store.flowBusy) { panel.go("sub", sub.name) }
                }
            }
        }
        itemRows(panel, store, StoreKind.COLLECTION, StoreKind.COLLECTION.label, if (subs.isEmpty()) 14 else 20) { item ->
            AppButton("复制链接", compact = true, feel = Feel.DONE, description = "复制 ${item.title} 的链接") {
                // 已经分享过的直接复制，没有的先选有效期和客户端。
                val link = store.shares.firstOrNull { it.kind == item.kind && it.name == item.name && it.lasting }
                if (link != null) root.model.copy(store.link(link, ""), "已复制链接，不要公开", secret = true) else sharing = item
            }
        }
        if (subs.isEmpty() && store.shown(StoreKind.COLLECTION).isEmpty()) item { EmptyState("没有找到订阅") }
    }
    sharing?.let { ShareSheet(root.model, store, it) { sharing = null } }
}

/** 流量快用完的订阅。 */
val Flow.low get() = (share ?: 0.0) >= 0.85

/** 还剩多少流量，以及快用完和快到期的。 */
@Composable
private fun FlowHead(store: SubStoreModel) {
    val known = store.of(StoreKind.SUB).mapNotNull { sub -> store.flows[sub.name]?.takeIf { it.known && it.share != null }?.let { sub.title to it } }
    Headline(if (known.isEmpty()) "${store.of(StoreKind.SUB).size} 条订阅" else "剩余 ${byteText(known.sumOf { it.second.left }.toDouble())}") {
        val low = known.filter { it.second.low }.map { (name, flow) -> "${name}只剩 ${byteText(flow.left.toDouble())}" to usageColor(flow.share!!) }
        val ending = known.filter { (_, flow) -> flow.expires?.let { daysUntil(it) < 30 } == true }.map { (name, flow) -> "$name ${untilText(flow.expires!!)}" to if (daysUntil(flow.expires) < 7) untilColor(flow.expires) else palette.text2 }
        val facts = (low + ending).take(2)
        if (facts.isNotEmpty()) FactLine(*facts.toTypedArray())
        else Label(if (known.isNotEmpty()) "流量都还够用" else if (store.flowBusy) "正在读取流量" else "没有流量信息", Type.facts, color = palette.text3)
    }
}

@Composable
fun FilesPage(root: Root, store: SubStoreModel) = RootPage(root) {
    if (!state(store.items != null, store.error, root.model.panel)) return@RootPage
    if (store.of(StoreKind.FILE).isEmpty()) {
        item { EmptyState("还没有文件", "可以放客户端配置、规则等文本，用链接直接引用。", "新增文件") { root.model.panel.go("edit", "file/") } }
        return@RootPage
    }
    tagChips(store)
    itemRows(root.model.panel, store, StoreKind.FILE, null, 14)
    if (store.shown(StoreKind.FILE).isEmpty()) item { EmptyState("没有找到文件") }
}

/** 定时把订阅或文件上传到 GitHub Gist。 */
@Composable
fun GistPage(root: Root, store: SubStoreModel) {
    val model = root.model
    val panel = model.panel
    val work = rememberCoroutineScope()
    RootPage(root) {
        if (!state(store.items != null, store.error, panel)) return@RootPage
        if (store.tasks.isEmpty()) {
            item { EmptyState("还没有同步任务", "定时把订阅或文件上传到 GitHub Gist，客户端从那里读取。", "新增同步任务") { panel.go("edit-task") } }
            return@RootPage
        }
        block(8.dp) {
            Group("同步到 Gist") {
                store.tasks.forEachIndexed { index, task ->
                    if (index > 0) Divider(60.dp)
                    TileRow(shownName(task), taskNote(store, task), { IconTile(Glyph.Upload, Hue.TEAL, 34.dp) }, shortTime(taskTime(task))) { panel.go("task", task.getString("name")) }
                }
            }
        }
        block {
            Group {
                SettingRow("全部同步", Glyph.Sync) {
                    work.launch {
                        model.show("正在同步")
                        panel.send("GET", "sync/artifacts", done = "同步完成")?.let(model::show)
                    }
                }
            }
        }
    }
}

/** 选择新增订阅还是组合订阅。 */
@Composable
fun NewSubSheet(model: AppModel, onDismiss: () -> Unit) = Sheet("新增", onDismiss) {
    Card(radius = 16.dp) {
        listOf(StoreKind.SUB, StoreKind.COLLECTION).forEachIndexed { index, kind ->
            if (index > 0) Divider()
            SettingRow(kind.label, storeIcon(kind), note = kindNote(kind)) {
                onDismiss()
                model.panel.go("edit", "${kind.one}/")
            }
        }
    }
}

private fun kindNote(kind: StoreKind) = when (kind) {
    StoreKind.SUB -> "机场的订阅链接，或自己的节点"
    StoreKind.COLLECTION -> "把几条订阅合在一起"
    StoreKind.FILE -> "客户端配置、规则等文本"
}

private fun itemNote(store: SubStoreModel, item: StoreItem): String = when (item.kind) {
    StoreKind.SUB -> if (item.isLocal) "自己的节点" else "远程订阅"
    StoreKind.COLLECTION -> store.of(StoreKind.SUB).filter(item::uses).joinToString("、") { it.title }.ifEmpty { "还没有选择订阅" }
    StoreKind.FILE -> if (item.raw.text("type") == "mihomoConfig") "Mihomo 配置" else if (item.isLocal) "本地文件" else "远程文件"
}

private fun taskTime(task: JSONObject): Instant? = task.optLong("updated").takeIf { it > 0 }?.let(Instant::ofEpochMilli)

private fun taskNote(store: SubStoreModel, task: JSONObject): String {
    val kind = StoreKind.entries.firstOrNull { it.source == task.text("type") } ?: StoreKind.SUB
    val from = store.titleOf(kind, task.text("source").orEmpty())
    return listOfNotNull(from, clientName(task.text("platform")).takeIf { kind != StoreKind.FILE }, if (task.on("sync")) null else "没有定时").filter { it.isNotEmpty() }.joinToString(" · ")
}

fun clientName(id: String?): String = CLIENTS.firstOrNull { it.first == id }?.second ?: id.orEmpty()

@Composable
private fun SubRow(sub: StoreItem, flow: Flow?, busy: Boolean, onClick: () -> Unit) = Column(
    Modifier.fillMaxWidth().tap(role = null, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp),
) {
    val share = flow?.takeIf { it.known }?.share
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(sub.title, Type.row, Modifier.weight(1f))
        if (flow != null && share != null) Label("剩余 ${byteText(flow.left.toDouble())}", Type.value.digits, color = if (share >= 0.85) usageColor(share) else palette.text2)
        Glyph(Glyph.Forward, 16.dp, tint = palette.faint)
    }
    if (flow != null && share != null) {
        UsageBar(share, 5.dp)
        Row {
            Label("已用 ${usageText(flow.used, flow.total)}", Type.facts.digits, Modifier.weight(1f), palette.text3)
            Label(flow.expires?.let { untilText(it) } ?: "长期有效", Type.facts.digits, color = flow.expires?.let { untilColor(it) } ?: palette.text3)
        }
    } else Label(
        when {
            sub.isLocal && flow == null -> "自己的节点，没有流量信息"
            flow == null -> if (busy) "正在读取流量" else "没有查询流量"
            flow.none -> "机场没有提供流量信息"
            flow.error != null -> flow.error
            else -> flow.expires?.let { untilText(it) }.orEmpty()
        },
        Type.facts, color = if (flow?.error != null) palette.warning else palette.text3, lines = 2,
    )
}

private fun daysUntil(at: Instant): Long = Math.floorDiv(at.epochSecond - Instant.now().epochSecond, 86_400L)

private fun untilText(at: Instant): String = if (daysUntil(at) < 0) "已到期" else "${dateText(at)}到期"

@Composable
private fun untilColor(at: Instant) = when (daysUntil(at)) {
    in Long.MIN_VALUE..1L -> palette.danger
    in 2L..6L -> palette.warning
    else -> palette.text3
}

// ---------- 详情 ----------

@Composable
private fun ItemPage(model: AppModel, store: SubStoreModel, kind: StoreKind, name: String, onBack: () -> Unit) {
    val panel = model.panel
    val item = store.item(kind, name)
    val work = rememberCoroutineScope()
    val openUrl = rememberOpenUrl(model)
    var sharing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    PageFrame(item?.title ?: kind.label, onBack, action = if (item == null) null else ({ RoundButton(Glyph.Edit, "编辑") { panel.go("edit", "${kind.one}/$name") } })) {
        if (item == null) {
            item { if (store.items == null) store.error?.let { EmptyState("读取失败", it, "重试", panel::reload) } ?: Loading() else EmptyState("这个${kind.label}已被删除") }
            return@PageFrame
        }
        val flow = store.flows[name]?.takeIf { kind == StoreKind.SUB }
        block(14.dp) {
            if (flow != null && flow.known) FlowCard(flow)
            else LeadCard(storeIcon(kind), Hue.TEAL, item.title, flow?.error ?: item.remark.ifEmpty { itemNote(store, item) }, if (flow?.error != null) palette.warning else palette.text3)
        }
        block {
            Group {
                SettingRow("复制链接", Glyph.Link, value = if (kind == StoreKind.FILE) null else "选择客户端", go = Go.NEXT) { sharing = true }
                Divider()
                SettingRow(if (kind == StoreKind.FILE) "查看内容" else "预览节点", Glyph.Eye, go = Go.NEXT) {
                    // 文件的内容不在列表里，要单独读取。
                    if (kind == StoreKind.FILE) work.launch {
                        runCatching { panel.read("wholeFile/${segment(name)}") as JSONObject }.onSuccess {
                            store.preview = Preview(kind, item.title, it)
                            panel.go("preview")
                        }.onFailure { model.show("读取失败") }
                    } else {
                        store.preview = Preview(kind, item.title, item.raw)
                        panel.go("preview")
                    }
                }
                if (flow != null) {
                    Divider()
                    SettingRow("刷新流量", Glyph.Sync, value = shortTime(store.flowAt)) { work.launch { model.show(store.refreshFlow(name) ?: "流量已更新") } }
                }
                if (flow != null && panel.isWeb(flow.site)) {
                    Divider()
                    SettingRow("打开官网", Glyph.Outside, go = Go.OUTSIDE) { openUrl(flow.site) }
                }
            }
        }
        val facts = listOfNotNull(
            if (kind == StoreKind.COLLECTION) null else Fact("来源", itemNote(store, item)),
            item.remark.takeIf { it.isNotEmpty() && flow?.known == true }?.let { Fact("备注", it) },
            item.tags.takeIf { it.isNotEmpty() }?.let { Fact("标签", it.joinToString("、")) },
            item.raw.optJSONArray("process")?.objects()?.count { it.optString("type") != "Quick Setting Operator" && !it.on("disabled") }?.takeIf { it > 0 }
                ?.let { count -> Fact("操作", "$count 项") { panel.go("edit", "${kind.one}/$name") } },
        )
        if (facts.isNotEmpty()) block { Facts("信息", facts) }
        val members = if (kind == StoreKind.COLLECTION) store.of(StoreKind.SUB).filter(item::uses) else emptyList()
        if (members.isNotEmpty()) block { Facts("包含的订阅", members.map { sub -> Fact(sub.title, store.flows[sub.name]?.share?.let { "已用 ${percent(it)}" }.orEmpty()) { panel.go("sub", sub.name) } }) }
        val parents = if (kind == StoreKind.SUB) store.of(StoreKind.COLLECTION).filter { it.uses(item) } else emptyList()
        val tasks = store.tasks.filter { it.text("type") == kind.source && it.text("source") == name }
        if (parents.isNotEmpty() || tasks.isNotEmpty()) block {
            Facts("用在", parents.map { Fact(it.title, "组合订阅") { panel.go("collection", it.name) } } + tasks.map { Fact(shownName(it), "同步任务") { panel.go("task", it.getString("name")) } })
        }
        val shares = store.shares.filter { it.kind == kind && it.name == name }
        if (shares.isNotEmpty()) block { Facts(null, listOf(Fact("已分享的链接", "${shares.size} 个") { panel.backTo(0); model.tab = Tab.SHARES })) }
        block { AppButton("删除", Modifier.fillMaxWidth(), ButtonKind.DANGER, Glyph.Trash, feel = Feel.HEAVY) { deleting = true } }
    }
    if (item != null && sharing) ShareSheet(model, store, item) { sharing = false }
    if (item != null && deleting) DeleteSheet(model, item, { deleting = false }, onBack)
}

@Composable
private fun FlowCard(flow: Flow) = Card {
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(6.dp)) {
        if (flow.share != null) {
            Label("剩余流量", Type.facts, color = palette.text3)
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Label(byteText(flow.left.toDouble()), Type.hello.digits)
                Label("共 ${byteText(flow.total.toDouble())}", Type.value.digits, Modifier.padding(bottom = 4.dp), palette.text3)
            }
            Box(Modifier.padding(top = 6.dp)) { UsageBar(flow.share, 5.dp) }
        } else Label("不限流量", Type.hello)
    }
    val rows = listOfNotNull(
        Fact("已下载", byteText(flow.download.toDouble())),
        Fact("已上传", byteText(flow.upload.toDouble())),
        flow.resetDays?.let { Fact("流量重置", if (it <= 0) "今天" else "$it 天后") },
        Fact("到期时间", flow.expires?.let { at -> dateText(at) + daysUntil(at).let { if (it < 0) "，已到期" else if (it < 7) "，还剩 $it 天" else "" } } ?: "长期有效", flow.expires?.let { untilColor(it) }?.takeIf { it != palette.text3 }),
        flow.plan.takeIf { it.isNotEmpty() }?.let { Fact("套餐", it) },
    )
    rows.forEach { fact ->
        Divider(14.dp)
        SettingRow(fact.name, value = fact.value, valueColor = fact.color ?: palette.text)
    }
}

/** 选择客户端和有效期，生成并复制链接；[share] 不为空时直接用已有的链接。 */
@Composable
private fun ShareSheet(model: AppModel, store: SubStoreModel, item: StoreItem?, share: Share? = null, onDismiss: () -> Unit) = FormSheet("复制订阅链接", onDismiss) { _ ->
    var client by remember { mutableStateOf("") }
    var life by remember { mutableStateOf("30") }
    val kind = item?.kind ?: share!!.kind
    Label(if (share != null) "链接不包含 Sub-Store 的后台地址。" else "会生成一个单独的链接，不包含 Sub-Store 的后台地址。拿到链接的人都能使用，可以随时在“分享链接”里删除。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text2, lines = 4)
    if (kind != StoreKind.FILE) FieldGroup("客户端") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CLIENTS.chunked(3).forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    line.forEach { (id, text) -> PickTile(text, client == id, Modifier.weight(1f)) { client = id } }
                    repeat(3 - line.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
    if (share == null) FieldGroup("有效期") { Segments(listOf("1" to "1 天", "30" to "30 天", "365" to "1 年", "" to "长期"), life) { life = it } }
    SubmitButton("复制链接", onDone = onDismiss) {
        val copy = { link: String -> model.copy(link, "已复制链接", secret = true) }
        if (share != null) null.also { copy(store.link(share, client)) } else store.share(item!!, life.toIntOrNull(), client, copy)
    }
}

/** 排成几列的单选项。 */
@Composable
fun PickTile(text: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val press = rememberPress(0.96f)
    Box(
        modifier.then(press.shrink).height(38.dp).clip(RoundedCornerShape(11.dp)).background(if (on) palette.solid else palette.raised).border(0.5.dp, if (on) Color.Transparent else palette.line, RoundedCornerShape(11.dp))
            .tap(press, Feel.TICK, role = Role.RadioButton, onClick = onClick).semantics { selected = on }.padding(horizontal = 4.dp),
        Alignment.Center,
    ) { Label(text, Type.buttonSmall.copy(fontSize = 13.sp), color = if (on) palette.solidText else palette.text2, align = TextAlign.Center) }
}

@Composable
private fun DeleteSheet(model: AppModel, item: StoreItem, onDismiss: () -> Unit, onDone: () -> Unit) = FormSheet("删除 ${item.title}？", onDismiss) { busy ->
    suspend fun remove(mode: String) = model.panel.send("DELETE", "${item.kind.one}/${segment(item.name)}?mode=$mode", done = if (mode == "archive") "已放进归档" else "已删除 ${item.title}")
    Label("放进归档后可以随时恢复。用到它的组合订阅、同步任务和分享链接会失效。", Type.body, Modifier.padding(horizontal = 6.dp), palette.text2, lines = 4)
    val finish = { onDismiss(); onDone() }
    SubmitButton("放进归档", busy = busy, onDone = finish) { remove("archive") }
    SubmitButton("彻底删除", ButtonKind.DANGER, busy = busy, onDone = finish) { remove("permanent") }
}

// ---------- 预览 ----------

@Composable
private fun PreviewPage(model: AppModel, store: SubStoreModel, onBack: () -> Unit) {
    val panel = model.panel
    val shown = remember { store.preview }
    var side by remember { mutableStateOf("processed") }
    var keyword by remember { mutableStateOf("") }
    var node by remember { mutableStateOf<JSONObject?>(null) }
    val load = rememberLoad(shown) { if (shown == null) JSONObject() else panel.ask("preview/${shown.kind.one}", shown.body) as? JSONObject ?: JSONObject() }
    PageFrame(shown?.title.orEmpty(), onBack, action = { RoundButton(Glyph.Sync, "刷新", onClick = load::again) }) {
        if (load.data == null && load.error == null) item { Label("正在下载并处理，可能要几秒。", Type.facts, Modifier.fillMaxWidth().padding(top = 28.dp), palette.text3, align = TextAlign.Center) }
        loaded(load) { result ->
            if (shown?.kind == StoreKind.FILE) {
                val text = result.opt(side)?.let { it as? String ?: it.toString() }.orEmpty()
                block(14.dp) { Segments(listOf("processed" to "处理后", "original" to "原始内容"), side) { side = it } }
                if (text.isBlank()) item { EmptyState("内容是空的") } else block(12.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Card(padding = CardPadding) {
                            // 太长时只显示开头，全文可以复制。
                            SelectionContainer { Label(text.take(MAX_SHOWN), Type.facts.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 16.sp), color = palette.text2, lines = Int.MAX_VALUE) }
                        }
                        if (text.length > MAX_SHOWN) Label("内容较长，这里只显示开头。", Type.facts, Modifier.padding(horizontal = 8.dp), palette.text3)
                        AppButton("复制全部", Modifier.fillMaxWidth(), ButtonKind.PLAIN, Glyph.Copy, feel = Feel.DONE) { model.copy(text, "已复制", secret = true) }
                    }
                }
                return@loaded
            }
            val counts = listOf("processed", "original").associateWith { result.optJSONArray(it)?.length() ?: 0 }
            val nodes = (result.optJSONArray(side) ?: JSONArray()).objects().filter { one -> keyword.isBlank() || listOf("name", "type", "server").any { one.text(it).orEmpty().contains(keyword.trim(), true) } }
            block(14.dp) { Segments(listOf("processed" to "处理后 ${counts["processed"]}", "original" to "原始 ${counts["original"]}"), side) { side = it } }
            if (counts.getValue(side) > 8) block(10.dp) { Field(keyword, { keyword = it }, "搜索名称、协议或地址", minHeight = 42.dp, leading = Glyph.Search, clearable = true) }
            if (nodes.isEmpty()) item { EmptyState(if (keyword.isBlank()) "没有节点" else "没有找到", if (keyword.isBlank()) "检查订阅地址，或看看操作里是不是把节点都过滤掉了。" else null) }
            else cardRows(nodes, 12.dp) { one ->
                val more = listOfNotNull(one.text("network")?.takeIf { it != "tcp" }, if (one.on("tls")) "TLS" else null, if (one.on("udp")) "UDP" else null)
                SettingRow(one.text("name").orEmpty(), note = listOf("${one.text("server").orEmpty()}:${one.opt("port") ?: ""}", more.joinToString(" ")).filter { it.isNotEmpty() }.joinToString(" · "), value = one.text("type")) { node = one }
            }
        }
    }
    node?.let { NodeSheet(model, it) { node = null } }
}

private const val MAX_SHOWN = 30_000

/** 一张卡片里的很多行，只生成看得到的部分。 */
private fun <T> LazyListScope.cardRows(rows: List<T>, top: androidx.compose.ui.unit.Dp, content: @Composable (T) -> Unit) = itemsIndexed(rows) { index, one ->
    val upper = if (index == 0) 15.dp else 0.dp
    val lower = if (index == rows.lastIndex) 15.dp else 0.dp
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = if (index == 0) top else 0.dp).clip(RoundedCornerShape(upper, upper, lower, lower)).background(palette.card)) {
        if (index > 0) Divider(14.dp)
        content(one)
    }
}

/** 查询节点入口的位置和运营商。 */
@Composable
private fun NodeSheet(model: AppModel, node: JSONObject, onDismiss: () -> Unit) = FormSheet(node.text("name").orEmpty(), onDismiss) { _ ->
    val load = rememberLoad(node) { (model.panel.ask("utils/node-info", JSONObject().put("server", node.text("server"))) as? JSONObject)?.optJSONObject("info") ?: JSONObject() }
    val info = load.data
    if (info == null) load.error?.let { Label("查不到位置：$it", Type.facts, Modifier.padding(horizontal = 6.dp), palette.warning, lines = 4) } ?: Loading()
    Facts(null, listOfNotNull(
        Fact("协议", node.text("type").orEmpty()),
        Fact("地址", "${node.text("server").orEmpty()}:${node.opt("port") ?: ""}"),
        info?.let { one -> Fact("位置", listOf("country", "regionName", "city").mapNotNull { one.text(it)?.ifBlank { null } }.distinct().joinToString(" ").ifEmpty { "未知" }) },
        info?.text("isp")?.let { Fact("运营商", it) },
        info?.text("query")?.let { Fact("IP", it) },
    ), if (info == null) null else "这是节点入口的位置，和实际出口可能不同。")
}

// ---------- 分享 ----------

@Composable
fun SharesPage(root: Root, store: SubStoreModel) {
    val model = root.model
    val panel = model.panel
    var opened by remember { mutableStateOf<Share?>(null) }
    var copying by remember { mutableStateOf<Share?>(null) }
    var deleting by remember { mutableStateOf<Share?>(null) }
    RootPage(root) {
        if (!state(store.items != null, store.error, panel)) return@RootPage
        val (ended, valid) = store.shares.sortedByDescending { it.created }.partition { it.ended() }
        if (store.shares.isEmpty()) item { EmptyState("还没有分享链接", "在订阅的详情页点“复制链接”就会生成一个。") }
        listOf("可以使用" to valid, "已失效" to ended).forEach { (title, list) ->
            if (list.isNotEmpty()) block(if (title == "可以使用") 14.dp else 20.dp) {
                Group(title) {
                    list.forEachIndexed { index, share ->
                        if (index > 0) Divider(60.dp)
                        TileRow(store.titleOf(share.kind, share.name), "${share.kind.label} · ${lifeText(share)}", { IconTile(storeIcon(share.kind), if (title == "已失效") Hue.GRAY else Hue.TEAL, 34.dp) }, "") { opened = share }
                    }
                }
            }
        }
    }
    opened?.let { share ->
        Sheet(store.titleOf(share.kind, share.name), { opened = null }) {
            Facts(null, listOfNotNull(
                Fact("有效期", lifeText(share)), share.created?.let { Fact("创建时间", dateText(it)) }, share.title.takeIf { it != share.name && it != store.titleOf(share.kind, share.name) }?.let { Fact("名称", it) },
                share.raw.text("remark")?.takeIf { it.isNotBlank() }?.let { Fact("备注", it) },
            ))
            Card(radius = 16.dp) {
                if (!share.ended()) {
                    SettingRow("复制链接", Glyph.Copy) { opened = null; copying = share }
                    Divider()
                }
                SettingRow("删除", Glyph.Trash, tint = palette.danger, feel = Feel.HEAVY) { opened = null; deleting = share }
            }
        }
    }
    copying?.let { ShareSheet(model, store, null, it) { copying = null } }
    deleting?.let { share ->
        ConfirmDialog("删除这个链接？", "正在使用这个链接的客户端会更新失败，订阅本身不受影响。", "删除", { deleting = null }) {
            panel.send("DELETE", "token/${segment(share.token)}?type=${share.kind.share}&name=${segment(share.name)}", done = "已删除链接")
        }
    }
}

private fun lifeText(share: Share): String = when {
    share.timesLeft != null -> if (share.timesLeft == 0) "次数已用完" else "还能用 ${share.timesLeft} 次"
    share.expires == null -> "长期有效"
    share.ended() -> "${dateText(share.expires)}已到期"
    else -> "${dateText(share.expires)}到期"
}

// ---------- 归档、顺序和标签 ----------

@Composable
private fun ArchivesPage(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad(panel.version) { (panel.read("archives") as? JSONArray)?.objects().orEmpty().sortedByDescending { it.optLong("archivedAt") } }
    var opened by remember { mutableStateOf<JSONObject?>(null) }
    PageFrame("归档", onBack) {
        loaded(load) { entries ->
            if (entries.isEmpty()) item { EmptyState("归档是空的", "删除订阅时选“放进归档”，以后可以从这里恢复。") } else block(14.dp) {
                Group {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0) Divider(14.dp)
                        SettingRow(shownName(entry.optJSONObject("snapshot") ?: entry), note = archiveLabel(entry), value = shortTime(Instant.ofEpochMilli(entry.optLong("archivedAt"))), go = Go.NEXT) { opened = entry }
                    }
                }
            }
        }
    }
    opened?.let { entry ->
        FormSheet(shownName(entry.optJSONObject("snapshot") ?: entry), { opened = null }) { busy ->
            Label("恢复后会回到原来的列表里。如果已经有同名的，要先改名或删除那一个。", Type.body, Modifier.padding(horizontal = 6.dp), palette.text2, lines = 4)
            SubmitButton("恢复", busy = busy, onDone = { opened = null }) { panel.send("POST", "archives/${segment(entry.getString("id"))}/restore", JSONObject(), "已恢复") }
            SubmitButton("彻底删除", ButtonKind.DANGER, busy = busy, onDone = { opened = null }) { panel.send("DELETE", "archives/${segment(entry.getString("id"))}", done = "已彻底删除") }
        }
    }
}

private fun archiveLabel(entry: JSONObject) = when (entry.text("itemType")) {
    "sub" -> "订阅"
    "col", "collection" -> "组合订阅"
    "file" -> "文件"
    "artifact" -> "同步任务"
    "share" -> "分享链接"
    else -> "其他"
}

@Composable
private fun SortPage(model: AppModel, store: SubStoreModel, onBack: () -> Unit) {
    val panel = model.panel
    val lists = StoreKind.entries.map { it.path to it.label } + ("artifacts" to "同步任务")
    var list by remember { mutableStateOf("subs") }
    fun names(path: String) = StoreKind.entries.firstOrNull { it.path == path }?.let { kind -> store.of(kind).map { it.name to it.title } } ?: store.tasks.map { it.getString("name") to shownName(it) }
    val saved = names(list)
    var order by remember(list, saved) { mutableStateOf(saved) }
    PageFrame("调整顺序", onBack) {
        block(14.dp) { Segments(lists, list) { list = it } }
        if (order.size < 2) item { EmptyState("不用排序", "两个以上才需要调整顺序。") } else {
            block(12.dp) {
                Group(note = "按住右边的横线拖动。") {
                    Reorder({ order }, { it.first }, { it.second }, 52.dp, { order = it }, firstLine = false) { (_, title), handle ->
                        Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Label(title, Type.row, Modifier.weight(1f))
                            handle()
                        }
                    }
                }
            }
            block { SubmitButton("保存", enabled = order != saved) { panel.send("POST", "sort/$list", JSONArray(order.map { it.first }), "顺序已保存").also { if (it == null) store.load() } } }
        }
    }
}

@Composable
private fun TagsPage(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad(panel.version) { (panel.read("tags") as? JSONObject)?.optJSONArray("tags")?.objects().orEmpty() }
    var editing by remember { mutableStateOf<String?>(null) }
    PageFrame("标签", onBack) {
        loaded(load) { tags ->
            if (tags.isEmpty()) item { EmptyState("还没有标签", "编辑订阅时可以填写标签，用来在主页筛选。") } else block(14.dp) {
                Group {
                    tags.forEachIndexed { index, tag ->
                        if (index > 0) Divider()
                        SettingRow(tag.text("name").orEmpty(), Glyph.Tag, value = "${tag.optInt("count")} 处在用", go = Go.NEXT) { editing = tag.text("name") }
                    }
                }
            }
        }
    }
    editing?.let { old ->
        FormSheet("标签", { editing = null }) { busy ->
            var name by remember { mutableStateOf(old) }
            FieldGroup("名称") { Field(name, { name = it }, "标签名称") }
            SubmitButton("改名", enabled = name.isNotBlank() && name.trim() != old, busy = busy, onDone = { editing = null }) { panel.send("POST", "tags/rename", JSONObject().put("from", old).put("to", name.trim()), "已改名") }
            SubmitButton("删除标签", ButtonKind.DANGER, busy = busy, onDone = { editing = null }) { panel.send("POST", "tags/delete", JSONObject().put("tags", JSONArray(listOf(old))), "已删除标签") }
            Label("只是去掉标签，用到它的订阅不会删除。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3, lines = 2)
        }
    }
}

// ---------- 同步任务和日志 ----------

@Composable
private fun TaskPage(model: AppModel, store: SubStoreModel, name: String, onBack: () -> Unit) {
    val panel = model.panel
    val task = store.task(name)
    var deleting by remember { mutableStateOf(false) }
    PageFrame(task?.let(::shownName) ?: "同步任务", onBack, action = if (task == null) null else ({ RoundButton(Glyph.Edit, "编辑") { panel.go("edit-task", name) } })) {
        if (task == null) {
            item { if (store.items == null) Loading() else EmptyState("这个任务已被删除") }
            return@PageFrame
        }
        val kind = StoreKind.entries.firstOrNull { it.source == task.text("type") } ?: StoreKind.SUB
        val source = task.text("source").orEmpty()
        val url = task.text("url").orEmpty()
        block(14.dp) { LeadCard(Glyph.Upload, Hue.TEAL, shownName(task), taskTime(task)?.let { "上次同步：${shortTime(it)}" } ?: "还没有同步过") }
        block {
            Facts(null, listOfNotNull(
                Fact("来源", store.titleOf(kind, source)) { panel.go(kind.one, source) },
                if (kind == StoreKind.FILE) null else Fact("客户端", clientName(task.text("platform"))),
                Fact("定时同步", if (task.on("sync")) "开" else "关"),
                task.text("cron")?.ifBlank { null }?.let { Fact("单独定时", it) },
                Fact("上传到 Gist", if (task.opt("upload") == false) "关" else "开"),
            ))
        }
        block { SubmitButton("立即同步") { panel.send("GET", "sync/artifact/${segment(name)}", done = "同步完成") } }
        if (url.isNotEmpty()) block(10.dp) { AppButton("复制 Gist 链接", Modifier.fillMaxWidth(), ButtonKind.PLAIN, Glyph.Copy, feel = Feel.DONE) { model.copy(url, "已复制链接", secret = true) } }
        block { AppButton("删除", Modifier.fillMaxWidth(), ButtonKind.DANGER, Glyph.Trash, feel = Feel.HEAVY) { deleting = true } }
    }
    if (task != null && deleting) ConfirmDialog("删除 ${shownName(task)}？", "已经上传到 Gist 的文件也会一起删除，正在使用那个链接的客户端会更新失败。", "删除", { deleting = false }) {
        panel.send("DELETE", "artifact/${segment(name)}", done = "已删除 ${shownName(task)}").also { if (it == null) onBack() }
    }
}

@Composable
private fun StoreLogs(model: AppModel, onBack: () -> Unit) {
    val panel = model.panel
    val load = rememberLoad(panel.version) { panel.read("logs", mapOf("limit" to "300")) as? JSONObject ?: JSONObject() }
    var clearing by remember { mutableStateOf(false) }
    PageFrame("日志", onBack, action = { RoundButton(Glyph.Sync, "刷新", onClick = load::again) }) {
        loaded(load) { result ->
            val logs = result.optJSONArray("logs").let { it ?: JSONArray() }.objects().sortedByDescending { it.optLong("time") }
            when {
                logs.isEmpty() && result.optInt("maxCount") == 0 -> {
                    item { EmptyState("日志没有开启", "开启后会保存最近 500 条，出错时可以在这里看原因。") }
                    block(0.dp) { SubmitButton("开启日志") { panel.send("PATCH", "settings", JSONObject().put("logsMaxCount", "500"), "已开启日志") } }
                }
                logs.isEmpty() -> item { EmptyState("还没有日志") }
                else -> {
                    block(14.dp) {
                        Card(padding = CardPadding) {
                            SelectionContainer {
                                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                    logs.forEach { log ->
                                        val color = when (log.text("level")) {
                                            "error" -> palette.danger
                                            "warn" -> palette.warning
                                            else -> palette.text2
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                            Label(shortTime(Instant.ofEpochMilli(log.optLong("time"))), Type.tag.digits.copy(fontWeight = FontWeight.Normal), color = palette.text3)
                                            Label(log.text("message").orEmpty(), Type.facts.copy(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, lineHeight = 16.sp), color = color, lines = 12)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    block { AppButton("清空日志", Modifier.fillMaxWidth(), ButtonKind.DANGER, Glyph.Trash) { clearing = true } }
                }
            }
        }
    }
    if (clearing) ConfirmDialog("清空日志？", "只清空记录，不影响订阅。", "清空", { clearing = false }) { panel.send("DELETE", "logs", done = "日志已清空") }
}
