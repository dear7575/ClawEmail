package app.clawemail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clawemail.AppModel
import app.clawemail.SettingsPage
import app.clawemail.Spot
import app.clawemail.data.INTERVALS
import app.clawemail.data.Renewal
import app.clawemail.data.RenewletHome
import app.clawemail.data.STATUSES
import app.clawemail.data.WINDOWS
import app.clawemail.data.day
import app.clawemail.data.dayText
import app.clawemail.data.labelOf
import app.clawemail.data.money
import app.clawemail.data.monthDates
import app.clawemail.data.nearText
import app.clawemail.data.nextBilling
import app.clawemail.data.objects
import app.clawemail.data.on
import app.clawemail.data.segment
import app.clawemail.data.text
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Renewlet 的页面；[spot] 为空时是主页。 */
@Composable
fun RenewletPage(model: AppModel, spot: Spot?) {
    val panel = model.panel
    val back = panel::back
    val id = spot?.id.orEmpty()
    if (spot == null) return RenewletHomePage(model)
    val home = panel.renewlet.home
    // 从提醒直接进来时主页还在读取。
    if (home == null) return PageFrame(panel.service?.name.orEmpty(), back) {
        item { panel.renewlet.error?.let { EmptyState("读取失败", it, "重试", panel::reload) } ?: Loading() }
    }
    when (spot.page) {
        "item" -> RenewalPage(model, home, id, back)
        "edit" -> RenewalForm(model, home, id, back)
        "list" -> RenewalList(model, home, id, back)
        "calendar" -> CalendarPage(model, home, back)
        "stats" -> StatsPage(model, home, back)
        "lists" -> ListsPage(model, home, back)
        "settings" -> RenewletSettings(model, home, back)
        "channel" -> ChannelPage(model, id, back)
        "history" -> ReminderHistory(model, home, back)
        "tokens" -> TokensPage(model, back)
        "feeds" -> FeedsPage(model, back)
        "public" -> PublicPage(model, back)
    }
}

// ---------- 主页 ----------

private const val WEEK = 7L
private const val MONTH = 30L

/** 列表的筛选：编号、名称和包含哪些状态。 */
private val FILTERS = listOf(
    Triple("active", "使用中", setOf("active")), Triple("trial", "试用中", setOf("trial")), Triple("expired", "已到期", setOf("expired")), Triple("stopped", "已暂停或取消", setOf("paused", "cancelled")),
)

@Composable
private fun RenewletHomePage(model: AppModel) {
    val panel = model.panel
    val renewlet = panel.renewlet
    val service = panel.service
    Repeat(service?.id, panel.version, everyMs = 120_000) { renewlet.load() }
    val home = renewlet.home
    PageFrame(service?.name.orEmpty(), panel::close, action = if (home?.editable == true) ({ RoundButton(Glyph.Plus, "新增") { panel.go("edit") } }) else null) {
        if (home == null) {
            item { renewlet.error?.let { EmptyState("读取失败", it, "重试", panel::reload) } ?: Loading() }
            return@PageFrame
        }
        renewlet.error?.let { block(14.dp) { Label(it, Type.facts, Modifier.padding(horizontal = 6.dp), palette.danger, lines = 3) } }
        if (!home.editable) block(14.dp) { ReadonlyCard(model, home) }
        if (home.items.isEmpty()) {
            item { EmptyState("还没有续费项目", if (home.editable) "点右上角的加号，添加域名、服务器或会员。" else null) }
        } else {
            block(14.dp) { DueCard(home) }
            val coming = home.items.filter { it.due != null && (it.running || it.status == "expired") }.sortedBy { it.due }
            val late = coming.filter { it.due!!.isBefore(home.today) }
            val soon = coming.filter { ChronoUnit.DAYS.between(home.today, it.due) in 0 until WEEK }
            val later = coming.filter { ChronoUnit.DAYS.between(home.today, it.due) in WEEK..MONTH }
            listOf("已过期" to late, "7 天内" to soon, "之后" to later).forEach { (title, list) -> if (list.isNotEmpty()) rows(model, home, title, list) }
            if (late.isEmpty() && soon.isEmpty() && later.isEmpty()) block(18.dp) { Label("未来 30 天没有要续费的。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.text3) }
        }
        block {
            Group("全部") {
                FILTERS.map { (id, title, states) -> Triple(id, title, home.items.count { it.status in states }) }.filter { it.third > 0 || it.first == "active" }.forEach { (id, title, count) ->
                    SettingRow(title, value = "$count", go = Go.NEXT) { panel.go("list", id) }
                    Divider(14.dp)
                }
                SettingRow("搜索", go = Go.NEXT) { panel.go("list") }
            }
        }
        block {
            Group {
                SettingRow("日历", Glyph.Calendar, note = "以后 12 个月每天要付的", go = Go.NEXT) { panel.go("calendar") }
                Divider()
                SettingRow("花费统计", Glyph.Chart, value = "每月 ${money(home.stats.optJSONObject("total")?.optDouble("monthly") ?: 0.0, home.currency)}", go = Go.NEXT) { panel.go("stats") }
            }
        }
        // 只读 Token 读不到下面这些。
        if (home.editable) {
            block {
                Group {
                    SettingRow("分类、付款方式和货币", Glyph.Tag, go = Go.NEXT) { panel.go("lists") }
                    Divider()
                    SettingRow("设置和提醒渠道", Glyph.Tune, go = Go.NEXT) { panel.go("settings") }
                    Divider()
                    SettingRow("提醒记录", Glyph.History, go = Go.NEXT) { panel.go("history") }
                }
            }
            block {
                Group {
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
    }
}

@Composable
private fun ReadonlyCard(model: AppModel, home: RenewletHome) = Card {
    Row(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp)) {
        Glyph(Glyph.Alert, 20.dp, tint = palette.warning)
        Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
            Label("暂时只能查看", Type.row)
            Label(home.note, Type.facts, color = palette.text2, lines = 4)
        }
    }
    if (home.readonly != "changed") {
        Divider(0.dp)
        Box(Modifier.fillMaxWidth(), Alignment.Center) {
            TextAction(if (home.readonly == "login") "重新登录" else "改用账号登录") {
                model.hub.editingService = model.panel.service?.id
                model.panel.close()
                model.settings = SettingsPage.SERVICES
            }
        }
    }
}

@Composable
private fun DueCard(home: RenewletHome) = Card {
    val sums = home.due.objects("sums").map { money(it.optDouble("amount"), it.text("currency").orEmpty()) }
    val total = home.due.opt("total") as? Number
    val converted = sums.size > 1 && total != null
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(3.dp)) {
        Label("未来 30 天要付", Type.facts, color = palette.text3)
        Label(if (sums.isEmpty()) money(0.0, home.currency) else if (converted) "约 ${money(total.toDouble(), home.currency)}" else sums.joinToString(" ＋ "), Type.hello.copy(fontSize = 26.sp, lineHeight = 32.sp).digits, lines = 2)
        if (converted) Label("${sums.joinToString(" ＋ ")}，按当天汇率换算", Type.facts.digits, color = palette.text3, lines = 3)
        else if (sums.size > 1) Label("暂时读不到汇率，没有换算", Type.facts, color = palette.text3)
    }
}

private fun LazyListScope.rows(model: AppModel, home: RenewletHome, title: String, items: List<Renewal>) = block(18.dp) {
    Group(title) {
        items.forEachIndexed { index, item ->
            if (index > 0) Divider(60.dp)
            RenewalRow(home, item) { model.panel.go("item", item.id) }
        }
    }
}

@Composable
fun RenewalRow(home: RenewletHome, item: Renewal, date: LocalDate? = item.due, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().tap(role = null, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    RenewalTile(item, 34)
    Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
        Label(item.name, Type.row)
        Label(item.way, Type.facts, color = palette.text3)
    }
    Column(Modifier.widthIn(max = 160.dp), Arrangement.spacedBy(2.dp), Alignment.End) {
        Label(item.cost, Type.row.digits)
        if (date != null) Label(nearText(date, home.today), Type.facts.digits, color = dueColor(item, date, home.today) ?: palette.text3)
    }
}

@Composable
private fun RenewalTile(item: Renewal, size: Int) = LetterTile(item.name.firstOrNull(Char::isLetterOrDigit)?.uppercase() ?: "#", item.name, size.dp)

/** 需要自己去续费的才变色。 */
@Composable
private fun dueColor(item: Renewal, date: LocalDate, today: LocalDate) = when {
    !item.running && item.status != "expired" -> null
    date.isBefore(today) -> palette.danger
    !item.automatic && ChronoUnit.DAYS.between(today, date) <= 3 -> palette.warning
    else -> null
}

// ---------- 全部项目 ----------

@Composable
private fun RenewalList(model: AppModel, home: RenewletHome, start: String, onBack: () -> Unit) {
    var filter by rememberSaveable { mutableStateOf(start) }
    var category by rememberSaveable { mutableStateOf("") }
    var word by rememberSaveable { mutableStateOf("") }
    val states = FILTERS.firstOrNull { it.first == filter }?.third
    val base = home.items.filter { (states == null || it.status in states) && it.matches(word) }
    val used = home.categories.filter { (id, _) -> base.any { it.category == id } }
    val shown = base.filter { category.isEmpty() || it.category == category }.sortedWith(compareByDescending<Renewal> { it.pinned }.thenBy { it.due ?: LocalDate.MAX })
    PageFrame("全部项目", onBack) {
        block(14.dp) { Field(word, { word = it }, "搜索名称、备注或标签", leading = Glyph.Search, clearable = true) }
        chips(listOf("" to "全部") + FILTERS.map { it.first to it.second }, filter) { filter = it; category = "" }
        if (used.size > 1) chips(listOf("" to "全部分类") + used, category, 8) { category = it }
        if (shown.isEmpty()) item { EmptyState("没有找到") } else block(14.dp) {
            Group {
                shown.forEachIndexed { index, item ->
                    if (index > 0) Divider(60.dp)
                    RenewalRow(home, item) { model.panel.go("item", item.id) }
                }
            }
        }
    }
}

/** 可以左右滑动的一排筛选。 */
fun LazyListScope.chips(options: List<Pair<String, String>>, picked: String, top: Int = 12, onPick: (String) -> Unit) = item {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = top.dp), Arrangement.spacedBy(8.dp)) {
        options.forEach { (id, text) -> Chip(text, picked == id) { onPick(id) } }
    }
}

// ---------- 详情 ----------

@Composable
private fun RenewalPage(model: AppModel, home: RenewletHome, id: String, onBack: () -> Unit) {
    val panel = model.panel
    val item = panel.renewlet.item(id)
    val openUrl = rememberOpenUrl(model)
    var renewing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var feed by remember { mutableStateOf(false) }
    PageFrame(item?.name ?: "续费项目", onBack, action = if (item != null && home.editable) ({ RoundButton(Glyph.Edit, "编辑") { panel.go("edit", id) } }) else null) {
        if (item == null) {
            item { EmptyState("这个项目已被删除") }
            return@PageFrame
        }
        val today = home.today
        block(14.dp) {
            Card {
                Row(Modifier.padding(14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                    RenewalTile(item, 50)
                    Column(Modifier.weight(1f), Arrangement.spacedBy(3.dp)) {
                        val due = item.due
                        val stopped = item.status == "paused" || item.status == "cancelled"
                        Label(
                            when {
                                due == null || stopped -> labelOf(STATUSES, item.status)
                                due.isBefore(today) -> "已过期 ${ChronoUnit.DAYS.between(due, today)} 天"
                                else -> ChronoUnit.DAYS.between(today, due).let { if (it > 2) "$it 天后" else nearText(due, today) } + if (item.automatic) "续费" else "到期"
                            },
                            Type.row.copy(fontSize = 17.sp),
                        )
                        Label(listOfNotNull(due?.let { dayText(it, today) }, item.way.takeIf { !stopped }).joinToString(" · "), Type.facts.digits, color = due?.let { dueColor(item, it, today) } ?: palette.text3)
                    }
                }
            }
        }
        val renewable = home.editable && item.renewTo != null
        val site = panel.isWeb(item.website)
        if (renewable || site) block(12.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (renewable) AppButton("已续费", Modifier.weight(1.6f), ButtonKind.SOLID, Glyph.Check) { renewing = true }
                if (site) AppButton("打开官网", Modifier.weight(1f), ButtonKind.PLAIN, Glyph.Outside) { openUrl(item.website) }
            }
        }
        block(12.dp) {
            val raw = item.raw
            Facts(null, listOfNotNull(
                Fact("价格", item.priceText),
                item.sharing?.let { Fact("自己付", "${money(raw.optDouble("share"), item.currency)}，和 ${it.objects("members").size} 人分摊") },
                raw.text("balance")?.toDoubleOrNull()?.let { Fact("账户余额", money(it, raw.text("balanceCurrency") ?: item.currency)) },
                item.payment.ifEmpty { null }?.let { Fact("付款方式", labelOf(home.payments, it)) },
                day(raw.text("startDate"))?.let { Fact(if (item.once) "购买时间" else "开始时间", dayText(it, today)) },
                day(raw.text("trialEndDate"))?.takeIf { item.status == "trial" }?.let { Fact("试用结束", dayText(it, today)) },
                Fact("分类", labelOf(home.categories, item.category)),
                item.tags.ifEmpty { null }?.let { Fact("标签", it.joinToString("、")) },
            ))
        }
        if (!item.buyout) block {
            Facts("提醒", listOfNotNull(
                Fact("提前提醒", home.reminderText(item.raw.optInt("reminderDays", -1))),
                Fact("重复提醒", if (item.raw.on("repeatReminderEnabled")) "${labelOf(WINDOWS, item.raw.text("repeatReminderWindow"))}，${labelOf(INTERVALS, item.raw.text("repeatReminderInterval"))}" else "关"),
                if (home.editable) Fact("日历订阅", "") { feed = true } else null,
            ))
        }
        item.sharing?.let { sharing ->
            block {
                Facts("一起分摊的人", sharing.objects("members").map { member ->
                    Fact(member.text("name").orEmpty(), if (sharing.text("splitMode") == "custom") money(member.text("customAmount")?.toDoubleOrNull() ?: 0.0, member.text("currency") ?: item.currency) else "平摊")
                })
            }
        }
        if (item.notes.isNotBlank()) block { Group("备注", padding = CardPadding) { SelectionContainer { Label(item.notes, Type.body, lines = 200) } } }
        if (home.editable) block { AppButton("删除", Modifier.fillMaxWidth(), ButtonKind.DANGER, Glyph.Trash, feel = Feel.HEAVY) { deleting = true } }
    }
    if (item == null) return
    if (renewing) RenewSheet(model, home, item) { renewing = false }
    if (feed) FeedSheet(model, item.name, "subscriptions/${segment(id)}/calendar-feed") { feed = false }
    if (deleting) ConfirmDialog("删除${item.name}？", "会从 Renewlet 里一起删除，不能恢复。如果只是不再续费，可以在编辑里改成“已取消”，记录会保留。", "删除", { deleting = false }) {
        panel.send("DELETE", "subscriptions/${segment(id)}", done = "已删除${item.name}").also { if (it == null) onBack() }
    }
}

/** 确认续费后的日期；过期后可以改成从今天重新算。 */
@Composable
private fun RenewSheet(model: AppModel, home: RenewletHome, item: Renewal, onDismiss: () -> Unit) = FormSheet("${item.name} 已续费？", onDismiss) { busy ->
    val old = item.due ?: return@FormSheet
    var price by remember { mutableStateOf(item.raw.text("price").orEmpty()) }
    var restart by remember { mutableStateOf(false) }
    val raw = item.raw
    val fresh = nextBilling(home.today, item.cycle, raw.optInt("customDays"), raw.text("customCycleUnit").orEmpty(), home.today)
    val next = (if (restart) fresh else item.renewTo) ?: return@FormSheet
    Label("会更新 Renewlet 里的下次续费日期。", Type.body, Modifier.padding(horizontal = 6.dp), palette.text2, lines = 2)
    Card(radius = 16.dp) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("原来" to old, "改为" to next).forEachIndexed { index, (title, date) ->
                if (index > 0) Glyph(Glyph.Forward, 20.dp, tint = palette.text3)
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp), if (index == 0) Alignment.Start else Alignment.End) {
                    Label(title, Type.facts, color = palette.text3)
                    Label(dayText(date, home.today), Type.row.copy(fontSize = 17.sp).digits)
                }
            }
        }
    }
    if (old.isBefore(home.today)) Card(radius = 16.dp) { SwitchRow("从今天重新算", restart, note = "中断过一段时间，今天才重新开通时打开") { restart = it } }
    FieldGroup("这次的价格（${item.currency}）") { Field(price, { price = it.take(14) }, "价格", keyboard = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Decimal)) }
    SubmitButton("确认", enabled = price.toBigDecimalOrNull()?.let { it.signum() >= 0 } == true, busy = busy, onDone = onDismiss) {
        val body = JSONObject().put("expectedNextBillingDate", raw.getString("nextBillingDate")).put("expectedUpdatedAt", raw.text("updatedAt")).put("mode", if (restart) "restart" else "continue")
            .put("price", price.trim()).put("currency", item.currency).put("nextBillingDate", next.toString()).put("autoCalculateNextBillingDate", raw.on("autoCalculateNextBillingDate"))
        if (restart) body.put("startDate", home.today.toString())
        model.panel.send("POST", "subscriptions/${segment(item.id)}/renew", body, "下次续费：${dayText(next, home.today)}")
    }
}

// ---------- 日历 ----------

@Composable
private fun CalendarPage(model: AppModel, home: RenewletHome, onBack: () -> Unit) {
    val first = YearMonth.from(home.today)
    var offset by rememberSaveable { mutableIntStateOf(0) }
    var picked by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    val month = first.plusMonths(offset.toLong())
    val dates = remember(home, month) { monthDates(home.items, month) }
    PageFrame("日历", onBack) {
        block(14.dp) {
            Card {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    MonthButton(Glyph.Back, "上个月", offset > 0) { offset--; picked = null }
                    Label("${month.year} 年 ${month.monthValue} 月", Type.row.digits, Modifier.weight(1f), align = TextAlign.Center)
                    MonthButton(Glyph.Forward, "下个月", offset < 11) { offset++; picked = null }
                }
                Row(Modifier.padding(horizontal = 8.dp)) { "一二三四五六日".forEach { Label("$it", Type.tag, Modifier.weight(1f), palette.text3, align = TextAlign.Center) } }
                val lead = month.atDay(1).dayOfWeek.value - 1
                Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    for (week in 0 until (lead + month.lengthOfMonth() + 6) / 7) Row {
                        for (column in 0 until 7) {
                            val number = week * 7 + column - lead + 1
                            if (number !in 1..month.lengthOfMonth()) Box(Modifier.weight(1f)) else {
                                val date = month.atDay(number)
                                DayCell(date, dates[date].orEmpty().size, date == home.today, date == picked, Modifier.weight(1f)) { picked = if (picked == date) null else date }
                            }
                        }
                    }
                }
            }
        }
        val shown = dates.toSortedMap().filterKeys { picked == null || it == picked }
        if (shown.isEmpty()) item { EmptyState(if (picked == null) "这个月没有要付的" else "这一天没有要付的") }
        shown.forEach { (date, items) ->
            block(18.dp) {
                Group(dayText(date, home.today)) {
                    items.forEachIndexed { index, item ->
                        if (index > 0) Divider(60.dp)
                        RenewalRow(home, item, null) { model.panel.go("item", item.id) }
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthButton(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, enabled: Boolean, onClick: () -> Unit) =
    Box(Modifier.size(44.dp).clip(CircleShape).tap(enabled = enabled, onClick = onClick), Alignment.Center) { Glyph(icon, 18.dp, text, if (enabled) palette.icon else palette.track) }

@Composable
private fun DayCell(date: LocalDate, count: Int, today: Boolean, picked: Boolean, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.height(46.dp).clip(RoundedCornerShape(11.dp)).background(if (picked) palette.primary else androidx.compose.ui.graphics.Color.Transparent).tap(feel = Feel.TICK, onClick = onClick)
        .semantics(mergeDescendants = true) { selected = picked; contentDescription = "${date.monthValue} 月 ${date.dayOfMonth} 日" + if (count > 0) "，$count 项要付" else "" },
    Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
) {
    Label("${date.dayOfMonth}", Type.value.digits, color = if (today) palette.control else if (count > 0) palette.text else palette.text3)
    Row(Modifier.height(5.dp), Arrangement.spacedBy(2.dp)) { repeat(minOf(count, 3)) { Dot(palette.switchOn, 5.dp) } }
}

// ---------- 统计 ----------

@Composable
private fun StatsPage(model: AppModel, home: RenewletHome, onBack: () -> Unit) {
    val shared = home.items.any { it.sharing != null }
    var scope by rememberSaveable { mutableStateOf("total") }
    var kind by rememberSaveable { mutableStateOf("cash") }
    var picked by rememberSaveable { mutableIntStateOf(0) }
    val stats = home.stats.optJSONObject(scope) ?: JSONObject()
    fun cost(name: String) = money(stats.optDouble(name, 0.0), home.currency)
    PageFrame("花费统计", onBack) {
        if (shared) block(14.dp) { Segments(listOf("total" to "全部价格", "personal" to "只算自己的"), scope) { scope = it } }
        block(14.dp) {
            Card {
                Column(Modifier.padding(14.dp), Arrangement.spacedBy(3.dp)) {
                    Label("平均每月", Type.facts, color = palette.text3)
                    Label(cost("monthly"), Type.hello.copy(fontSize = 26.sp, lineHeight = 32.sp).digits)
                    val budget = stats.optDouble("budget", 0.0)
                    if (budget > 0) {
                        val share = stats.optDouble("monthly", 0.0) / budget
                        Column(Modifier.padding(top = 6.dp), Arrangement.spacedBy(6.dp)) {
                            UsageBar(share, 5.dp)
                            Label("每月预算 ${money(budget, home.currency)}，" + if (share > 1) "超出 ${money(stats.optDouble("monthly") - budget, home.currency)}" else "用了 ${percent(share)}", Type.facts.digits, color = if (share > 1) palette.danger else palette.text3)
                        }
                    }
                }
                Divider(14.dp)
                SettingRow("平均每年", value = cost("yearly"), valueColor = palette.text)
                Divider(14.dp)
                SettingRow("平均每天", value = cost("daily"), valueColor = palette.text)
                stats.optJSONObject("top")?.let { top ->
                    Divider(14.dp)
                    SettingRow("最贵的一项", value = "${top.text("name")} ${money(top.optDouble("amount"), home.currency)}", valueColor = palette.text, go = Go.NEXT) { model.panel.go("item", top.getString("id")) }
                }
                if (stats.optDouble("saved", 0.0) > 0) {
                    Divider(14.dp)
                    SettingRow("停掉后每月省下", value = cost("saved"), valueColor = palette.good)
                }
            }
        }
        if (stats.optInt("skipped") > 0) block(8.dp) { Label("有 ${stats.optInt("skipped")} 项暂时没有汇率，没有算在里面。", Type.facts, Modifier.padding(horizontal = 6.dp), palette.warning, lines = 2) }
        val trend = stats.objects("trend")
        if (trend.isNotEmpty()) block {
            Group("以后 12 个月", if (kind == "cash") "按实际付款的月份计算。" else "年付、季付等平摊到每个月。", CardPadding) {
                Segments(listOf("cash" to "实际付款", "spread" to "平摊"), kind) { kind = it }
                val month = trend[picked.coerceIn(trend.indices)]
                Row(Modifier.padding(top = 14.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(monthText(month.text("month")), Type.facts.digits, Modifier.weight(1f), palette.text3)
                    Label(money(month.optDouble(kind, 0.0), home.currency), Type.row.digits)
                }
                MonthBars(trend.map { monthText(it.text("month")) to it.optDouble(kind, 0.0) }, picked, home.currency) { picked = it }
                if (kind == "cash") month.objects("items").take(8).forEach { entry ->
                    Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
                        Label(entry.text("name").orEmpty() + if (entry.optInt("count") > 1) " × ${entry.optInt("count")}" else "", Type.facts, Modifier.weight(1f), palette.text2)
                        Label(money(entry.optDouble("amount"), home.currency), Type.facts.digits)
                    }
                }
            }
        }
        listOf("按分类" to ("categories" to home.categories), "按付款方式" to ("payments" to home.payments)).forEach { (title, source) ->
            val rows = stats.objects(source.first)
            if (rows.isNotEmpty()) block {
                Group(title, "每月平均花费。") {
                    val all = rows.sumOf { it.optDouble("amount") }
                    rows.forEachIndexed { index, row ->
                        if (index > 0) Divider(14.dp)
                        val share = row.optDouble("amount") / all
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), Arrangement.spacedBy(7.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Label(labelOf(source.second, row.text("value")).ifEmpty { "没有填写" }, Type.row, Modifier.weight(1f))
                                Label(percent(share), Type.facts.digits, color = palette.text3)
                                Label(money(row.optDouble("amount"), home.currency), Type.value.digits, color = palette.text)
                            }
                            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(if (palette.dark) palette.track else palette.field)) {
                                Box(Modifier.fillMaxWidth(share.coerceIn(0.02, 1.0).toFloat()).fillMaxHeight().clip(CircleShape).background(palette.switchOn))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun monthText(month: String?): String = month?.split('-')?.takeIf { it.size == 2 }?.let { "${it[0]} 年 ${it[1].toInt()} 月" }.orEmpty()

/** 每个月一根柱子，点按查看当月；选中的颜色更深。 */
@Composable
private fun MonthBars(months: List<Pair<String, Double>>, picked: Int, currency: String, onPick: (Int) -> Unit) {
    val top = months.maxOf { it.second }.coerceAtLeast(1.0)
    Row(Modifier.fillMaxWidth()) {
        months.forEachIndexed { index, (month, amount) ->
            val on = index == picked
            Column(
                Modifier.weight(1f).tap(feel = Feel.TICK, shade = false) { onPick(index) }.semantics(mergeDescendants = true) { selected = on; contentDescription = "$month ${money(amount, currency)}" },
                Arrangement.spacedBy(5.dp), Alignment.CenterHorizontally,
            ) {
                Box(Modifier.height(96.dp).fillMaxWidth().padding(horizontal = 4.dp), Alignment.BottomCenter) {
                    Box(Modifier.fillMaxWidth().height((96 * amount / top).coerceAtLeast(2.0).dp).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(if (amount <= 0) palette.track else if (on) palette.switchOn else palette.switchOn.copy(alpha = 0.38f)))
                }
                Label(month.substringAfter("年 ").removeSuffix(" 月"), Type.tag.digits, color = if (on) palette.text else palette.text3)
            }
        }
    }
}
