package com.norhaven.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.norhaven.app.AppModel
import com.norhaven.app.HubModel
import com.norhaven.app.Module
import com.norhaven.app.data.LoadPoint
import com.norhaven.app.data.Node
import com.norhaven.app.data.NodeHistory
import com.norhaven.app.data.byteText
import com.norhaven.app.data.readable
import com.norhaven.app.data.spanText
import com.norhaven.app.data.speedText
import com.norhaven.app.data.usageText
import java.io.IOException
import java.security.Key
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val clock = DateTimeFormatter.ofPattern("HH:mm")
private val dayClock = DateTimeFormatter.ofPattern("M月d日 HH:mm")

/** “最后在线 21:03”，不是今天的带上日期。 */
fun lastSeen(node: Node, service: String? = null): String {
    val at = node.lastSeen?.atZone(ZoneId.systemDefault())
    val text = when {
        at == null -> "没有上线记录"
        at.toLocalDate() == Instant.now().atZone(ZoneId.systemDefault()).toLocalDate() -> "最后在线 ${at.format(clock)}"
        else -> "最后在线 ${at.format(dayClock)}"
    }
    return listOfNotNull(service, text).joinToString(" · ")
}

@Composable
fun NodeTile(node: Node, size: Dp = 38.dp) =
    LetterTile(node.region.uppercase().ifEmpty { node.name.firstOrNull(Char::isLetterOrDigit)?.uppercase() ?: "?" }, node.region.ifEmpty { node.name }, size, if (node.online) palette.good else palette.danger)

@Composable
fun KomariScreen(model: AppModel, list: LazyListState, top: Dp, onPick: () -> Unit) {
    val hub = model.hub
    val services = hub.komari
    val down = services.orEmpty().filter { it.error != null }
    PullList(model, list, top) {
        when {
            services == null -> item { hub.servicesError?.let { EmptyState("没能读取节点", it, "重试", hub::loadServices) } ?: Loading() }
            services.isEmpty() -> item {
                EmptyState("还没有接入 Komari", "接入后可以在这里查看每台服务器的状态。", "去添加") { model.editService(HubModel.NEW, Module.KOMARI) }
            }
            else -> {
                val nodes = hub.groupNodes
                // 搜索时只留结果。
                val whole = hub.nodeKeyword.isBlank()
                if (whole) item(key = "summary") { NodeHead(nodes) }
                items(down, key = { "down-${it.id}" }) { service ->
                    if (service.needsLogin) Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)) {
                        Card { SettingRow("${service.name} 需要重新登录", Glyph.Key, note = "${service.error}。现在只能查看。", tint = palette.warning, go = Go.NEXT) { model.enter(service) } }
                    } else Label("${service.name}：${service.error}", Type.facts, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), palette.danger, lines = 3)
                }
                if (whole && nodes.isNotEmpty()) item(key = "figures") {
                    val pings = nodes.mapNotNull { it.ping }
                    InCard { Figures(*netFigures(nodes), Figure(if (pings.isEmpty()) "—" else "${pings.average().roundToInt()}", "平均延迟", if (pings.isEmpty()) "" else "ms")) }
                }
                val watched = watchList(nodes)
                if (whole && watched.isNotEmpty()) item(key = "watch") {
                    InCard {
                        CardHead("需要留意", "${watched.size}")
                        watched.forEach {
                            Divider(14.dp)
                            WatchRow(model, it)
                        }
                    }
                }
                if (hub.nodes.size > 1) item(key = "chips") { NodeChips(hub, onPick) }
                cardItems(hub.shownNodes, { it.key }, 64.dp) { NodeRow(it) { hub.openNode = it } }
                if (hub.shownNodes.isEmpty() && down.isEmpty()) item { EmptyState(if (hub.nodes.isEmpty()) "Komari 里还没有节点" else "没有找到节点") }
            }
        }
    }
}

/** 要留意的节点；[level] 为 1 要留意、2 有问题。 */
class Watch(val node: Node, val note: String, val value: String, val level: Int)

/** 离线的在前，其次是硬盘、内存、CPU 或本月流量快用完的；每个节点只写最严重的一项。 */
fun watchList(nodes: List<Node>): List<Watch> = nodes.filter { !it.online }.map { Watch(it, lastSeen(it), "离线", 2) } + nodes.filter { it.online }.mapNotNull { node ->
    val traffic = if (node.trafficLimit > 0) node.trafficUsed.toDouble() / node.trafficLimit else null
    listOfNotNull(
        node.diskShare?.takeIf { it >= 0.85 }?.let { "硬盘快满了" to it },
        node.ramShare?.takeIf { it >= 0.95 }?.let { "内存快用完了" to it },
        node.cpu?.div(100)?.takeIf { it >= 0.95 }?.let { "CPU 占用很高" to it },
        traffic?.takeIf { it >= 0.85 }?.let { "本月流量 ${usageText(node.trafficUsed, node.trafficLimit)}" to it },
    ).maxByOrNull { it.second }?.let { (note, share) -> share to Watch(node, note, percent(share), if (share >= 0.95) 2 else 1) }
}.sortedByDescending { it.first }.map { it.second }

@Composable
fun WatchRow(model: AppModel, watch: Watch) = CardRow(watch.node.name, watch.note, { NodeTile(watch.node, 34.dp) }, onClick = { model.hub.openNode = watch.node }) {
    Label(watch.value, Type.value.digits, color = if (watch.level > 1) palette.danger else palette.warning)
}

/** 下载、上传两个数字，节点列表和总览共用。 */
fun netFigures(nodes: List<Node>) = arrayOf(
    speedFigure("下载", speedText(nodes.sumOf { it.netIn ?: 0 }.toDouble())), speedFigure("上传", speedText(nodes.sumOf { it.netOut ?: 0 }.toDouble())),
)

@Composable
private fun NodeHead(nodes: List<Node>) = Headline("${nodes.count { it.online }} / ${nodes.size} 在线") {
    val offline = nodes.filter { !it.online }
    val one = offline.singleOrNull()
    val text = when {
        nodes.isEmpty() -> "还没有节点"
        offline.isEmpty() -> "全部在线"
        one != null -> "${one.name} 离线" + one.lastSeen?.let { " ${spanText(Duration.between(it, Instant.now()))}" }.orEmpty()
        else -> "${offline.size} 台离线"
    }
    Label(text, Type.facts.digits, color = if (offline.isEmpty()) palette.text3 else palette.danger)
}

@Composable
private fun NodeChips(hub: HubModel, onPick: () -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    val offline = hub.groupNodes.count { !it.online }
    if (hub.nodeGroups.size > 1) PickChip(hub.group ?: "全部节点", onPick)
    Chip("全部", hub.area == null && !hub.onlyOffline, fill = palette.card) { hub.showArea(null) }
    if (offline > 0) Chip("离线", hub.onlyOffline, offline, palette.card) { hub.showOffline() }
    if (hub.areas.size > 1) hub.areas.forEach { (area, count) -> Chip(area, hub.area == area, count, palette.card) { hub.showArea(area) } }
}

@Composable
private fun NodeRow(node: Node, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = if (node.online) Alignment.Top else Alignment.CenterVertically,
) {
    NodeTile(node)
    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(node.name, Type.row, Modifier.weight(1f), if (node.online) palette.text else palette.danger)
            val away = node.lastSeen?.let { Duration.between(it, Instant.now()) }
            Label(if (node.online) spanText(Duration.ofSeconds(node.uptime)) else if (away != null) "离线 ${spanText(away)}" else "离线", Type.facts.digits, color = palette.text3)
        }
        if (!node.online) {
            Label(lastSeen(node), Type.facts, color = palette.text3)
            return@Column
        }
        Row(Modifier.padding(top = 2.dp), Arrangement.spacedBy(12.dp)) {
            Usage("CPU", node.cpu?.div(100), Modifier.weight(1f))
            Usage("内存", node.ramShare, Modifier.weight(1f))
            Usage("硬盘", node.diskShare, Modifier.weight(1f))
        }
        val net = "↓ ${speedText((node.netIn ?: 0).toDouble())} · ↑ ${speedText((node.netOut ?: 0).toDouble())}"
        Label(listOfNotNull(net, node.ping?.let { "${it.roundToInt()} ms" }).joinToString(" · "), Type.facts.digits, Modifier.padding(top = 2.dp), palette.text3)
    }
}

@Composable
private fun Usage(name: String, share: Double?, modifier: Modifier) = Column(modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(3.dp)) {
    Row {
        Label(name, Type.tag, Modifier.weight(1f), palette.text3)
        Label(percent(share), Type.tag.digits, color = palette.text2)
    }
    UsageBar(share)
}

// ---------- 节点详情 ----------

/** 可以画成图的几项。 */
private enum class Metric(val label: String) { CPU("CPU"), RAM("内存"), DISK("硬盘"), NET("网络"), PING("延迟") }

@Composable
fun NodePage(model: AppModel, node: Node, onBack: () -> Unit) {
    var hours by rememberSaveable { mutableIntStateOf(24) }
    var metric by rememberSaveable { mutableStateOf(Metric.CPU) }
    var history by remember(node.key, hours) { mutableStateOf<NodeHistory?>(null) }
    var error by remember(node.key, hours) { mutableStateOf<String?>(null) }
    var tries by remember { mutableIntStateOf(0) }
    Repeat(node.key, hours, tries, everyMs = 60_000) {
        try {
            history = model.hub.history(node, hours)
            error = null
        } catch (failure: IOException) {
            error = failure.readable()
        }
    }
    val source = model.hub.source("svc-${node.serviceId}")
    val managed = model.hub.admins.any { it.id == node.serviceId }
    var deleting by remember { mutableStateOf(false) }
    PageFrame(node.name, onBack) {
        block(14.dp) {
            Card(padding = PaddingValues(14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    NodeTile(node, 50.dp)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                        Label(if (node.online) "在线 ${spanText(Duration.ofSeconds(node.uptime))}" else lastSeen(node), Type.row.copy(fontSize = 17.sp), color = if (node.online) palette.text else palette.danger)
                        Label(
                            listOfNotNull(node.os.ifEmpty { null }, if (node.cores > 0) "${node.cores} 核" else null, if (node.ramTotal > 0) "${byteText(node.ramTotal.toDouble())} 内存" else null).joinToString(" · "),
                            Type.facts, color = palette.text3, lines = 2,
                        )
                    }
                }
            }
        }
        block(12.dp) { Segments(listOf("1" to "1 小时", "24" to "24 小时", "168" to "7 天"), "$hours") { hours = it.toInt() } }
        block(12.dp) { Card(padding = PaddingValues(14.dp)) { MetricChart(node, metric, history, hours, error) { tries++ } } }
        block(12.dp) {
            Card {
                Metric.entries.forEachIndexed { index, one ->
                    if (index > 0) Divider(14.dp)
                    val (value, color) = valueOf(node, one)
                    SettingRow(
                        one.label, value = value, valueColor = color, feel = Feel.TICK,
                        trailing = { if (one == metric) Glyph(Glyph.Chart, 16.dp, "正在显示", palette.control) },
                    ) { metric = one }
                }
            }
        }
        if (managed) {
            block {
                Group("管理") {
                    TrafficRow(node) { model.manage(node, "traffic") }
                    Divider(14.dp)
                    SettingRow("编辑资料", Glyph.Edit, go = Go.NEXT) { model.manage(node, "node") }
                    Divider()
                    SettingRow("接入命令", Glyph.Code, go = Go.NEXT) { model.manage(node, "install") }
                    if (source != null) {
                        Divider()
                        SettingRow("离线提醒", Glyph.Bell, value = source.level.label, go = Go.NEXT) { model.levelOf = source.id }
                    }
                }
            }
            block(12.dp) { AppButton("删除节点", Modifier.fillMaxWidth(), ButtonKind.DANGER, Glyph.Trash, feel = Feel.HEAVY) { deleting = true } }
            return@PageFrame
        }
        block {
            Group(if (node.trafficResetAt != null) "本月流量" else "流量", padding = PaddingValues(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Label(byteText(node.trafficUsed.toDouble()), Type.row.digits, Modifier.weight(1f))
                    val reset = node.trafficResetAt?.atZone(ZoneId.systemDefault())?.let { "${it.monthValue} 月 ${it.dayOfMonth} 日重置" }
                    Label(listOfNotNull(if (node.trafficLimit > 0) "共 ${byteText(node.trafficLimit.toDouble())}" else "不限流量", reset).joinToString(" · "), Type.facts.digits, color = palette.text3)
                }
                if (node.trafficLimit > 0) Box(Modifier.padding(top = 10.dp)) { UsageBar(node.trafficUsed.toDouble() / node.trafficLimit, 6.dp) }
            }
        }
        if (source != null) block {
            Group(note = "对“${source.name}”的全部节点有效。") { SettingRow("离线提醒", value = source.level.label, go = Go.NEXT) { model.levelOf = source.id } }
        }
    }
    if (deleting) ConfirmDialog("删除 ${node.name}？", "会从 Komari 里删除这个节点和它的监控记录，不能恢复。服务器上的程序要自己卸载。", "删除", { deleting = false }) {
        model.deleteNode(node).also { if (it == null) onBack() }
    }
}

/** 本周期用了多少流量，点开后可以修改额度和重置日期。 */
@Composable
private fun TrafficRow(node: Node, onClick: () -> Unit) = Column(Modifier.fillMaxWidth().tap(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Label("流量", Type.row, Modifier.weight(1f))
        Label(if (node.trafficLimit > 0) usageText(node.trafficUsed, node.trafficLimit) else byteText(node.trafficUsed.toDouble()), Type.value.digits, color = palette.text2)
        Glyph(Glyph.Forward, 16.dp, tint = palette.faint)
    }
    if (node.trafficLimit > 0) UsageBar(node.trafficUsed.toDouble() / node.trafficLimit, 6.dp)
    Row {
        Label(if (node.trafficLimit > 0) "本周期已用 ${percent(node.trafficUsed.toDouble() / node.trafficLimit)}" else "不限流量", Type.facts.digits, Modifier.weight(1f), palette.text3)
        node.trafficResetAt?.atZone(ZoneId.systemDefault())?.let { Label("${it.monthValue} 月 ${it.dayOfMonth} 日重置", Type.facts.digits, color = palette.text3) }
    }
}

@Composable
private fun valueOf(node: Node, metric: Metric): Pair<String, androidx.compose.ui.graphics.Color> {
    fun shade(share: Double?) = if (share != null && share >= 0.85) share else null
    val normal = palette.text2
    if (!node.online) return "—" to palette.text3
    return when (metric) {
        Metric.CPU -> percent(node.cpu?.div(100)) to (shade(node.cpu?.div(100))?.let { usageColor(it) } ?: normal)
        Metric.RAM -> (node.ram?.let { usageText(it, node.ramTotal) } ?: "—") to (shade(node.ramShare)?.let { usageColor(it) } ?: normal)
        Metric.DISK -> (node.disk?.let { usageText(it, node.diskTotal) } ?: "—") to (shade(node.diskShare)?.let { usageColor(it) } ?: normal)
        Metric.NET -> "↓ ${speedText((node.netIn ?: 0).toDouble())} · ↑ ${speedText((node.netOut ?: 0).toDouble())}" to normal
        Metric.PING -> (listOfNotNull(node.ping?.let { "${it.roundToInt()} ms" }, node.loss?.let { "丢包 ${it.roundToInt()}%" }).joinToString("，").ifEmpty { "没有数据" }) to normal
    }
}

/** 一项指标的曲线；手指停在图上时，标题右侧换成那一刻的数值。 */
@Composable
private fun MetricChart(node: Node, metric: Metric, history: NodeHistory?, hours: Int, error: String?, onRetry: () -> Unit) {
    var picked by remember(metric, history) { mutableStateOf<Instant?>(null) }
    val names = if (metric == Metric.NET) listOf("下载", "上传") else listOf(metric.label)
    val colors = listOf(palette.switchOn, palette.line2)
    val series: List<List<Pair<Instant, Double>>> = history?.let { data ->
        fun pick(value: (com.norhaven.app.data.LoadPoint) -> Double?) = data.load.mapNotNull { point -> value(point)?.let { point.at to it } }
        when (metric) {
            Metric.CPU -> listOf(pick { it.cpu })
            Metric.RAM -> listOf(pick { it.ram })
            Metric.DISK -> listOf(pick { it.disk })
            Metric.NET -> listOf(pick { it.netIn }, pick { it.netOut })
            Metric.PING -> listOf(data.ping)
        }
    }.orEmpty()
    fun text(value: Double) = when (metric) {
        Metric.CPU -> "${value.roundToInt()}%"
        Metric.RAM, Metric.DISK -> byteText(value)
        Metric.NET -> speedText(value)
        Metric.PING -> "${value.roundToInt()} ms"
    }
    val span = history?.let { Duration.between(it.start, it.end).toMillis() } ?: 1
    // 竖线停在真正有数据的时刻上。
    val spot = picked?.let { at -> series.firstNotNullOfOrNull { nearest(it, at, span)?.first } }

    Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Label(metric.label, Type.row, Modifier.weight(1f))
        if (spot != null) Label(spot.atZone(ZoneId.systemDefault()).format(if (hours > 24) dayClock else clock), Type.facts.digits, color = palette.text3)
        if (metric != Metric.NET) {
            val value = if (spot != null) series[0].let { nearest(it, spot, span) }?.let { text(it.second) } else valueOf(node, metric).first
            Label(value ?: "—", Type.row.digits)
        }
    }
    if (metric == Metric.NET) Row(Modifier.padding(bottom = 4.dp), Arrangement.spacedBy(14.dp)) {
        names.forEachIndexed { index, name ->
            val now = (if (index == 0) node.netIn else node.netOut)?.toDouble()
            val value = if (spot != null) series.getOrNull(index)?.let { nearest(it, spot, span)?.second } else now
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Dot(colors[index])
                Label("$name ${value?.let(::text) ?: "—"}", Type.facts.digits, color = palette.text2)
            }
        }
    }
    when {
        history == null && error != null -> Column(Modifier.fillMaxWidth().height(150.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Label(error, Type.facts, color = palette.text3, lines = 3)
            AppButton("重试", compact = true, onClick = onRetry)
        }
        history == null -> Box(Modifier.fillMaxWidth().height(150.dp), Alignment.Center) { Loading() }
        series.all { it.isEmpty() } -> Box(Modifier.fillMaxWidth().height(150.dp), Alignment.Center) { Label("这段时间没有数据", Type.facts, color = palette.text3) }
        else -> {
            val peak = series.flatten().maxOf { it.second }
            val top = when (metric) {
                Metric.CPU -> 100.0
                Metric.RAM -> node.ramTotal.toDouble().coerceAtLeast(peak)
                Metric.DISK -> node.diskTotal.toDouble().coerceAtLeast(peak)
                Metric.NET -> niceTop(peak, 1024.0)
                Metric.PING -> niceTop(peak)
            }.coerceAtLeast(1.0)
            val summary = names.mapIndexed { index, name ->
                val values = series[index].map { it.second }
                if (values.isEmpty()) "$name 没有数据" else "$name 最低 ${text(values.min())}，最高 ${text(values.max())}，平均 ${text(values.average())}"
            }.joinToString("；")
            val format = DateTimeFormatter.ofPattern(if (hours > 24) "M/d" else "HH:mm")
            TimeChart(
                series.mapIndexed { index, points -> ChartLine(colors[index], points) }, history.start, history.end, top, spot, summary,
                ::text, { it.atZone(ZoneId.systemDefault()).format(format) },
            ) { picked = it }
        }
    }
}
