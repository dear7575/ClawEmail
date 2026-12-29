package com.norhaven.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.norhaven.app.AppModel
import com.norhaven.app.data.CYCLES
import com.norhaven.app.data.INTERVALS
import com.norhaven.app.data.RenewletHome
import com.norhaven.app.data.STATUSES
import com.norhaven.app.data.TERM_UNITS
import com.norhaven.app.data.WINDOWS
import com.norhaven.app.data.day
import com.norhaven.app.data.dayText
import com.norhaven.app.data.money
import com.norhaven.app.data.newRenewal
import com.norhaven.app.data.on
import com.norhaven.app.data.orEmpty
import com.norhaven.app.data.plannedDate
import com.norhaven.app.data.renewalBody
import com.norhaven.app.data.renewalProblem
import com.norhaven.app.data.segment
import com.norhaven.app.data.strings
import com.norhaven.app.data.text
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Currency
import java.util.Locale
import java.util.UUID

/** 例如“USD 美元”。 */
fun currencyOptions(codes: List<String>, current: String): List<Pair<String, String>> = (codes + current).filter { it.isNotEmpty() }.distinct().map { code ->
    val name = runCatching { Currency.getInstance(code).getDisplayName(Locale.SIMPLIFIED_CHINESE) }.getOrNull()
    code to if (name == null || name == code) code else "$code $name"
}

/** 点开后用日历选择的日期；[onPick] 传回空值表示清除。 */
@Composable
fun DateField(title: String, value: String, clearable: Boolean = false, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    FieldGroup(title) { PickField(value.ifEmpty { "请选择" }) { open = true } }
    if (open) DateDialog(value, clearable, { open = false }, onPick)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateDialog(value: String, clearable: Boolean, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    // 日历控件按 UTC 零点计算。
    val state = rememberDatePickerState((day(value) ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    val colors = DatePickerDefaults.colors(containerColor = palette.card)
    DatePickerDialog(
        onDismiss, {
            TextAction("确定") {
                state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                onDismiss()
            }
        }, dismissButton = {
            if (clearable && value.isNotEmpty()) TextAction("清除", palette.text2) { onPick(null); onDismiss() }
            else TextAction("取消", palette.text2, onClick = onDismiss)
        }, colors = colors,
    ) { DatePicker(state, colors = colors, title = null, headline = null, showModeToggle = false) }
}

/** 并排的两项输入。 */
@Composable
fun Side(first: @Composable () -> Unit, second: @Composable () -> Unit) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Box(Modifier.weight(1.25f)) { first() }
    Box(Modifier.weight(1f)) { second() }
}

/** 新增或修改续费项目；[id] 为空时是新增。 */
@Composable
fun RenewalForm(model: AppModel, home: RenewletHome, id: String, onBack: () -> Unit) {
    // 定时刷新不影响正在填写的内容。
    val old = remember(id) { model.panel.renewlet.item(id)?.raw }
    if (id.isNotEmpty() && old == null) return PageFrame("编辑", onBack) { item { EmptyState("这个项目已被删除") } }
    val draft = rememberDraft(id) {
        JSONObject((old ?: newRenewal(home)).toString()).apply {
            put("tagText", strings("tags").joinToString("，"))
            put("fixedTerm", text("oneTimeTermCount") != null)
            val sharing = optJSONObject("costSharing") ?: JSONObject()
            put("shared", sharing.on("enabled")).put("splitMode", sharing.text("splitMode") ?: "equal").put("members", sharing.optJSONArray("members").orEmpty())
            put("collect", sharing.optJSONObject("collectionReminder")?.on("enabled") == true).put("collectDays", sharing.optJSONObject("collectionReminder")?.optInt("reminderDays", -1) ?: -1)
        }
    }

    /** 当前填写的内容，写成 Renewlet 的字段。 */
    fun current() = draft.json().apply {
        put("tags", JSONArray(draft.text("tagText").split(Regex("[,，、\\n]+")).map { it.trim() }.filter { it.isNotEmpty() }))
        if (!draft.on("fixedTerm")) put("oneTimeTermCount", JSONObject.NULL)
        put(
            "costSharing", JSONObject().put("enabled", draft.on("shared")).put("splitMode", draft.text("splitMode")).put("members", JSONArray(draft.list("members")))
                .put("collectionReminder", JSONObject().put("enabled", draft.on("collect")).put("reminderDays", draft.number("collectDays") ?: -1)),
        )
        plannedDate(this, home.today)?.let { put("nextBillingDate", it.toString()) }
    }

    val cycle = draft.text("billingCycle")
    val once = cycle == "one-time"
    val fixed = draft.on("fixedTerm")
    var more by rememberSaveable { mutableStateOf(false) }
    PageFrame(if (old == null) "新增" else "编辑", onBack) {
        block(14.dp) {
            Form {
                draft.Text("名称", "name", "例如 香港 VPS", max = 120)
                Side({ draft.Text("价格", "price", "0.00", KeyboardType.Decimal, max = 14) }) { Choose("货币", currencyOptions(home.currencies, draft.text("currency")), draft.text("currency"), Glyph.Database) { draft["currency"] = it } }
                val planned = if (once || draft.on("autoCalculateNextBillingDate")) plannedDate(current(), home.today) else null
                Side({
                    if (once) DateField("购买时间", draft.text("startDate")) { draft["startDate"] = it }
                    else if (draft.on("autoCalculateNextBillingDate")) DateField("开始时间", draft.text("startDate")) { draft["startDate"] = it }
                    else DateField("下次续费", draft.text("nextBillingDate")) { draft["nextBillingDate"] = it }
                }) { Choose("周期", CYCLES, cycle, Glyph.Sync) { draft["billingCycle"] = it } }
                if (cycle == "custom") Side({ draft.Text("每多少付一次", "customDays", "例如 45", KeyboardType.Number, max = 4) }) { Choose("单位", TERM_UNITS, draft.text("customCycleUnit").ifEmpty { "day" }) { draft["customCycleUnit"] = it } }
                if (once) {
                    Segments(listOf("no" to "永久可用", "yes" to "有使用期限"), if (fixed) "yes" else "no") { draft["fixedTerm"] = it == "yes" }
                    if (fixed) Side({ draft.Text("能用多久", "oneTimeTermCount", "例如 1", KeyboardType.Number, max = 4) }) { Choose("单位", TERM_UNITS, draft.text("oneTimeTermUnit").ifEmpty { "year" }) { draft["oneTimeTermUnit"] = it } }
                }
                if (planned != null && (!once || fixed)) Label("${if (once) "到期时间" else "下次续费"}：${dayText(planned, home.today)}", Type.facts.digits, Modifier.padding(horizontal = 6.dp), palette.text3)
                draft.Text("官网", "website", "https://", KeyboardType.Uri)
            }
        }
        block(12.dp) {
            val trial = draft.text("status") == "trial"
            Options(null, null,
                { ChooseRow("状态", STATUSES, draft.text("status"), Glyph.Tune) { draft["status"] = it } },
                if (trial) ({ Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) { DateField("试用结束", draft.text("trialEndDate"), true) { draft["trialEndDate"] = it } } }) else null,
                if (once) null else ({ draft.Switch("自动续费", "autoRenew", "到日子后自动推到下个周期") }),
                if (once && !fixed) null else ({ ReminderRow("提前提醒", home, draft, "reminderDays") }),
                { ChooseRow("付款方式", listOf("" to "没有填写") + home.payments, draft.text("paymentMethod"), Glyph.Database) { draft["paymentMethod"] = it } },
                { ChooseRow("分类", home.categories, draft.text("category"), Glyph.Tag) { draft["category"] = it } },
            )
        }
        block { Form { draft.Long("备注", "notes", "可以留空", height = 80.dp) } }
        block {
            Group {
                SettingRow("更多", Glyph.Tune, note = if (more) null else "标签、重复提醒、余额、和别人分摊", trailing = { Glyph(if (more) Glyph.Down else Glyph.Forward, 16.dp, tint = palette.faint) }) { more = !more }
                if (more) {
                    Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp), Arrangement.spacedBy(14.dp)) {
                        draft.Text("标签", "tagText", "多个用逗号分隔")
                        if (!once && !draft.on("autoCalculateNextBillingDate")) DateField("开始时间", draft.text("startDate"), true) { draft["startDate"] = it }
                        Side({ draft.Text("账户余额", "balance", "没有可以留空", KeyboardType.Decimal, max = 14) }) {
                            val code = draft.text("balanceCurrency").ifEmpty { draft.text("currency") }
                            Choose("余额货币", currencyOptions(home.currencies, code), code, Glyph.Database) { draft["balanceCurrency"] = it }
                        }
                    }
                    Divider(14.dp)
                    if (!once) {
                        draft.Switch("按开始时间推算下次续费", "autoCalculateNextBillingDate", "不用自己填下次日期")
                        Divider(14.dp)
                    }
                    draft.Switch("到期前重复提醒", "repeatReminderEnabled")
                    if (draft.on("repeatReminderEnabled")) {
                        Divider(14.dp)
                        ChooseRow("从什么时候开始", WINDOWS, draft.text("repeatReminderWindow"), Glyph.Bell) { draft["repeatReminderWindow"] = it }
                        Divider(14.dp)
                        ChooseRow("间隔", INTERVALS, draft.text("repeatReminderInterval"), Glyph.Bell) { draft["repeatReminderInterval"] = it }
                    }
                    Divider(14.dp)
                    draft.Switch("排在最前面", "pinned")
                    Divider(14.dp)
                    draft.Switch("不在公开状态页显示", "publicHidden")
                    Divider(14.dp)
                    draft.Switch("和别人分摊", "shared", "统计里可以只看自己付的部分")
                }
            }
        }
        if (more && draft.on("shared")) block { Members(draft, home, once && !fixed) }
        block {
            SubmitButton("保存", onDone = onBack) {
                val now = current()
                val body = renewalBody(old, now)
                renewalProblem(now) ?: if (old == null) model.panel.send("POST", "subscriptions", body, "已添加")
                else if (body.length() == 0) null else model.panel.send("PATCH", "subscriptions/${segment(id)}", body, "已保存")
            }
        }
    }
}

@Composable
private fun ReminderRow(title: String, home: RenewletHome, draft: Draft, name: String, off: Boolean = true) {
    val days = draft.number(name) ?: -1
    val options = (listOf(-1, -2, 0, 1, 2, 3, 5, 7, 14, 30, days) - (if (off) emptySet() else setOf(-2))).distinct()
    ChooseRow(title, options.map { "$it" to home.reminderText(it) }, "$days", Glyph.Bell) { draft[name] = it.toInt() }
}

/** 分摊的人；自己不在名单里，剩下的部分由自己付。 */
@Composable
private fun Members(draft: Draft, home: RenewletHome, buyout: Boolean) {
    val members = draft.list("members")
    val custom = draft.text("splitMode") == "custom"
    // 正在编辑第几个人；等于人数时是新增。
    var editing by remember { mutableStateOf<Int?>(null) }
    Group("一起分摊的人", if (custom) "剩下的由自己付。" else "加上自己平均分。") {
        Column(Modifier.padding(14.dp)) { Segments(listOf("equal" to "平均分", "custom" to "各自填写"), draft.text("splitMode")) { draft["splitMode"] = it } }
        members.forEachIndexed { index, member ->
            val amount = member.text("customAmount")?.toDoubleOrNull()
            SettingRow(member.text("name").orEmpty(), Glyph.User, value = if (custom) amount?.let { money(it, member.text("currency") ?: draft.text("currency")) } ?: "未填写" else null, go = Go.NEXT) { editing = index }
            Divider()
        }
        SettingRow("添加一个人", Glyph.Plus) { editing = members.size }
        if (!buyout) {
            Divider()
            draft.Switch("提醒我去收款", "collect", "按各自的加入时间推算")
            if (draft.on("collect")) {
                Divider(14.dp)
                ReminderRow("提前多久", home, draft, "collectDays", off = false)
            }
        }
    }
    editing?.let { index ->
        FormSheet(if (index < members.size) "分摊的人" else "添加一个人", { editing = null }) {
            val one = rememberDraft(index) { members.getOrNull(index) ?: JSONObject().put("id", UUID.randomUUID().toString()) }
            fun store(list: List<JSONObject>) {
                draft["members"] = JSONArray(list)
                editing = null
            }
            one.Text("名称", "name", "例如 小王", max = 80)
            if (custom) Side({ one.Text("金额", "customAmount", "0.00", KeyboardType.Decimal, max = 14) }) {
                val code = one.text("currency").ifEmpty { draft.text("currency") }
                Choose("货币", currencyOptions(home.currencies, code), code, Glyph.Database) { one["currency"] = it }
            }
            DateField("加入时间（可选）", one.text("joinedDate"), true) { one["joinedDate"] = it }
            one.Text("备注（可选）", "note", "备注", max = 500)
            SubmitButton("完成", enabled = one.text("name").isNotBlank()) {
                store(members.toMutableList().apply { if (index < size) set(index, one.json()) else add(one.json()) })
                null
            }
            if (index < members.size) SubmitButton("移除", ButtonKind.DANGER) {
                store(members.filterIndexed { at, _ -> at != index })
                null
            }
        }
    }
}
