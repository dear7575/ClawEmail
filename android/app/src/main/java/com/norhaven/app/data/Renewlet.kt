package com.norhaven.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.Locale

private val SYMBOLS = mapOf("CNY" to "¥", "USD" to "$", "EUR" to "€", "GBP" to "£", "JPY" to "JP¥", "HKD" to "HK$", "TWD" to "NT$", "KRW" to "₩", "SGD" to "S$")

/** 金额的写法：没有常用符号的写货币代码，整数不带小数。 */
fun money(amount: Double, currency: String): String {
    val text = String.format(Locale.US, "%,.2f", amount).removeSuffix(".00")
    return SYMBOLS[currency]?.let { it + text } ?: "$text $currency"
}

val CYCLES = listOf("weekly" to "每周", "monthly" to "每月", "quarterly" to "每季度", "semi-annual" to "每半年", "annual" to "每年", "custom" to "自定义", "one-time" to "只付一次")
val TERM_UNITS = listOf("day" to "天", "week" to "周", "month" to "个月", "year" to "年")
val STATUSES = listOf("active" to "使用中", "trial" to "试用中", "expired" to "已到期", "paused" to "已暂停", "cancelled" to "已取消")
val INTERVALS = listOf("1h" to "每 1 小时", "3h" to "每 3 小时", "6h" to "每 6 小时", "12h" to "每 12 小时", "24h" to "每天")
val WINDOWS = listOf("24h" to "到期前 1 天", "48h" to "到期前 2 天", "72h" to "到期前 3 天", "full" to "整个提醒期")

fun labelOf(options: List<Pair<String, String>>, value: String?): String = options.firstOrNull { it.first == value }?.second ?: value.orEmpty()

fun day(text: String?): LocalDate? = text?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

/** 写成“2027 年 1 月 6 日”，今年和半年以内的不写年份。 */
fun dayText(day: LocalDate?, today: LocalDate): String = if (day == null) "未设置" else (if (day.year == today.year || day in today..today.plusMonths(6)) "" else "${day.year} 年 ") + "${day.monthValue} 月 ${day.dayOfMonth} 日"

/** 离今天近的日期写成“明天”“周五”。 */
fun nearText(day: LocalDate?, today: LocalDate): String {
    val left = ChronoUnit.DAYS.between(today, day ?: return "")
    return when (left) {
        in Long.MIN_VALUE..-1L -> "过期 ${-left} 天"
        0L -> "今天"
        1L -> "明天"
        2L -> "后天"
        in 3L..6L -> "周" + "一二三四五六日"[day.dayOfWeek.value - 1]
        else -> dayText(day, today)
    }
}

/** 往后推 [count] 个周期；月底没有这一天时用当月最后一天。 */
fun addTerm(day: LocalDate, count: Long, unit: String): LocalDate = when (unit) {
    "day" -> day.plusDays(count)
    "week" -> day.plusWeeks(count)
    "month" -> day.plusMonths(count)
    else -> day.plusYears(count)
}

private fun period(cycle: String, count: Int?, unit: String): Pair<Long, String>? = when (cycle) {
    "weekly" -> 1L to "week"
    "monthly" -> 1L to "month"
    "quarterly" -> 3L to "month"
    "semi-annual" -> 6L to "month"
    "annual" -> 12L to "month"
    "custom" -> if (count != null && count > 0) count.toLong() to unit else null
    else -> null
}

/** 从 [start] 按周期推算不早于 [today] 的第一个续费日期，规则与 Renewlet 相同。 */
fun nextBilling(start: LocalDate, cycle: String, count: Int?, unit: String, today: LocalDate): LocalDate? {
    val (step, by) = period(cycle, count, unit) ?: return null
    // 每次都从起点算，避免月底的日期越推越早。
    val passed = when (by) {
        "day" -> ChronoUnit.DAYS.between(start, today)
        "week" -> ChronoUnit.WEEKS.between(start, today)
        "month" -> ChronoUnit.MONTHS.between(start, today)
        else -> ChronoUnit.YEARS.between(start, today)
    }
    val from = maxOf(1, passed / step)
    return (from..from + 2).map { addTerm(start, it * step, by) }.firstOrNull { !it.isBefore(today) }
}

/** 一个续费项目。 */
class Renewal(val raw: JSONObject) {
    val id: String = raw.getString("id")
    val name: String = raw.text("name").orEmpty()
    val price: Double = raw.text("price")?.toDoubleOrNull() ?: 0.0
    val currency: String = raw.text("currency").orEmpty()
    val cycle: String = raw.text("billingCycle").orEmpty()
    /** 实际状态：过了日期还没续费的算作已到期。 */
    val status: String = raw.text("effective") ?: raw.text("status").orEmpty()
    val automatic = raw.on("autoRenew")
    /** 一次买断，没有到期时间。 */
    val buyout = raw.on("buyout")
    val once = cycle == "one-time"
    val due: LocalDate? = day(raw.text("nextBillingDate")).takeIf { !buyout }
    /** 点“已续费”后的日期；不能手动续费时为空。 */
    val renewTo: LocalDate? = day(raw.text("renewTo"))
    val dates: List<LocalDate> = raw.strings("dates").mapNotNull(::day)
    val category: String = raw.text("category").orEmpty()
    val payment: String = raw.text("paymentMethod").orEmpty()
    val website: String = raw.text("website").orEmpty()
    val notes: String = raw.text("notes").orEmpty()
    val tags = raw.strings("tags")
    val pinned = raw.on("pinned")
    val running get() = status == "active" || status == "trial"
    val sharing: JSONObject? = raw.optJSONObject("costSharing")?.takeIf { it.on("enabled") }

    val cost get() = money(price, currency)
    val cycleText: String
        get() {
            val unit = labelOf(TERM_UNITS, raw.text("customCycleUnit"))
            return when (cycle) {
                "custom" -> "每 ${raw.optInt("customDays")} $unit"
                "one-time" -> if (buyout) "买断" else "一次付 ${raw.optInt("oneTimeTermCount")} ${labelOf(TERM_UNITS, raw.text("oneTimeTermUnit"))}"
                else -> labelOf(CYCLES, cycle)
            }
        }
    /** 例如“$8 / 月”。 */
    val priceText get() = if (once) "$cost，$cycleText" else "$cost / ${cycleText.removePrefix("每").trim()}"

    /** 怎么续费。 */
    val way: String
        get() = when {
            status == "paused" || status == "cancelled" -> labelOf(STATUSES, status)
            buyout -> "买断"
            once -> "到期后不再续费"
            status == "trial" -> "试用结束后收费"
            automatic -> "自动续费"
            else -> "需要手动续费"
        }

    fun matches(word: String) = word.isBlank() || (listOf(name, website, notes) + tags).any { it.contains(word.trim(), ignoreCase = true) }
}

/** 分类、付款方式或货币里的一项。 */
fun itemLabel(item: JSONObject): String = item.optJSONObject("labels")?.text("zh-CN") ?: item.text("value").orEmpty()

/** 主页的全部内容。 */
class RenewletHome(val raw: JSONObject) {
    val items = raw.objects("subscriptions").map(::Renewal)
    /** 只能查看的原因：token、login 或 changed；为空时可以修改。 */
    val readonly = raw.text("readonly").orEmpty()
    val note = raw.text("note").orEmpty()
    val today: LocalDate = day(raw.text("today")) ?: LocalDate.now()
    val currency = raw.text("currency").orEmpty()
    val reminderDays = raw.optInt("reminderDays", 3)
    val config: JSONObject = raw.optJSONObject("config") ?: JSONObject()
    val due: JSONObject = raw.optJSONObject("due") ?: JSONObject()
    val stats: JSONObject = raw.optJSONObject("stats") ?: JSONObject()
    val editable get() = readonly.isEmpty()

    fun options(list: String): List<Pair<String, String>> = config.objects(list).map { it.getString("value") to itemLabel(it) }
    val categories = options("categories")
    val payments = options("paymentMethods")
    /** 停用的货币不出现在选项里。 */
    val currencies = config.objects("currencies").filter { it.optBoolean("enabled", true) }.map { it.getString("value") }

    fun reminderText(days: Int) = when (days) {
        -2 -> "不提醒"
        -1 -> "跟随总设置（$reminderDays 天）"
        0 -> "当天"
        else -> "$days 天"
    }
}

/** 一个月的付款：日期对应当天要付的项目。 */
fun monthDates(items: List<Renewal>, month: YearMonth): Map<LocalDate, List<Renewal>> =
    items.flatMap { item -> item.dates.filter { YearMonth.from(it) == month }.map { it to item } }.groupBy({ it.first }, { it.second })

// ---------- 提醒渠道 ----------

/** 渠道里的一项设置；[kind] 为 text、long、secret、optional（可以不填的密钥）、switch，或用逗号分隔的可选值。 */
class ChannelField(val name: String, val title: String, val kind: String = "text", val hint: String = title)

class Channel(val id: String, val label: String, val fields: List<ChannelField>)

val CHANNELS = listOf(
    Channel("telegram", "Telegram", listOf(ChannelField("telegramBotToken", "Bot Token", "secret"), ChannelField("telegramChatId", "Chat ID"), ChannelField("telegramMessageFormat", "消息格式", "plain=纯文本,html=HTML"))),
    Channel("notifyx", "NotifyX", listOf(ChannelField("notifyxApiKey", "API Key", "secret"))),
    Channel("webhook", "Webhook", listOf(
        ChannelField("webhookUrl", "地址", "secret", "https://"), ChannelField("webhookMethod", "请求方式", "POST=POST,GET=GET"), ChannelField("webhookHeaders", "请求头", "optional", "JSON 格式，可以留空"), ChannelField("webhookPayload", "内容模板", "long", "留空则使用默认内容"),
    )),
    Channel("dingtalk", "钉钉机器人", listOf(
        ChannelField("dingtalkWebhookUrl", "机器人地址", "secret", "https://"), ChannelField("dingtalkSecret", "加签密钥", "optional", "没有可以留空"), ChannelField("dingtalkKeyword", "关键词", hint = "没有可以留空"), ChannelField("dingtalkMessageType", "消息格式", "markdown=Markdown,text=纯文本"),
        ChannelField("dingtalkTitleTemplate", "标题模板", hint = "留空则使用默认标题"), ChannelField("dingtalkContentTemplate", "内容模板", "long", "留空则使用默认内容"),
    )),
    Channel("wechat", "企业微信机器人", listOf(ChannelField("wechatWebhookUrl", "机器人地址", "secret", "https://"), ChannelField("wechatMessageType", "消息格式", "text=纯文本,markdown=Markdown"), ChannelField("wechatAtPhones", "提醒的手机号", hint = "多个用逗号分隔"), ChannelField("wechatAtAll", "提醒所有人", "switch"))),
    Channel("email", "邮件", listOf(
        ChannelField("smtpHost", "SMTP 服务器", hint = "smtp.example.com"), ChannelField("smtpPort", "端口", hint = "465"), ChannelField("smtpSecure", "使用 SSL", "switch"), ChannelField("smtpUser", "用户名"), ChannelField("smtpPassword", "密码", "secret"),
        ChannelField("smtpFrom", "发件人", hint = "me@example.com"), ChannelField("smtpReplyTo", "回复地址", hint = "可以留空"), ChannelField("recipientEmail", "收件人", hint = "多个用逗号分隔"), ChannelField("emailSubject", "邮件主题", hint = "留空则使用默认主题"), ChannelField("emailIntro", "开头的说明", "long", "可以留空"),
    )),
    Channel("bark", "Bark", listOf(ChannelField("barkServerUrl", "服务器", hint = "https://api.day.app"), ChannelField("barkDeviceKey", "设备 Key", "secret"), ChannelField("barkSilentPush", "静音推送", "switch"))),
    Channel("serverchan", "Server 酱", listOf(ChannelField("serverchanSendKey", "SendKey", "secret"))),
    Channel("discord", "Discord", listOf(ChannelField("discordWebhookUrl", "Webhook 地址", "secret", "https://"), ChannelField("discordBotUsername", "显示名称", hint = "可以留空"), ChannelField("discordBotAvatarUrl", "头像地址", hint = "可以留空"))),
    Channel("pushplus", "PushPlus", listOf(ChannelField("pushplusToken", "Token", "secret"))),
)

fun channelName(id: String) = CHANNELS.firstOrNull { it.id == id }?.label ?: id

/** 是不是读不到原文的密钥。 */
val ChannelField.secret get() = kind == "secret" || kind == "optional"

/** 提交设置：密钥没有填写时保持不变，[values] 里“clear:名称”为真时清除。 */
fun channelBody(channel: Channel, values: JSONObject, enabled: List<String>?): JSONObject {
    val body = JSONObject()
    val secrets = JSONObject()
    channel.fields.forEach { field ->
        val value = values.opt(field.name)
        if (!field.secret) {
            if (value != null && value != JSONObject.NULL) body.put(field.name, if (value is String && field.kind != "long") value.trim() else value)
        } else if (values.on("clear:${field.name}")) secrets.put(field.name, JSONObject().put("action", "clear"))
        else (value as? String)?.trim()?.ifEmpty { null }?.let { secrets.put(field.name, JSONObject().put("action", "set").put("value", it)) }
    }
    if (secrets.length() > 0) body.put("secretUpdates", secrets)
    enabled?.let { body.put("enabledChannels", JSONArray(it)) }
    return body
}

val JOB_STATES = listOf("sent" to "已发送", "failed" to "失败", "skipped" to "没有要提醒的", "sending" to "正在发送", "pending" to "等待发送")

// ---------- 提交续费项目 ----------

/** 新项目的初始内容。 */
fun newRenewal(home: RenewletHome): JSONObject = JSONObject()
    .put("currency", home.currency.ifEmpty { "CNY" }).put("billingCycle", "monthly").put("status", "active").put("category", home.categories.firstOrNull { it.first == "other" }?.first ?: home.categories.firstOrNull()?.first ?: "other")
    .put("nextBillingDate", home.today.plusMonths(1).toString()).put("startDate", home.today.toString()).put("reminderDays", -1).put("repeatReminderInterval", "12h").put("repeatReminderWindow", "72h")

private val CYCLE_FIELDS = setOf("billingCycle", "customDays", "customCycleUnit", "oneTimeTermCount", "oneTimeTermUnit")
private val BALANCE_FIELDS = setOf("balance", "balanceCurrency")

/** 整理成接口要的写法：没有填写的写成 null，与当前周期无关的字段清空。 */
fun renewalFields(from: JSONObject): JSONObject {
    fun word(name: String) = from.text(name)?.trim()?.ifEmpty { null }
    fun count(name: String) = word(name)?.toIntOrNull()?.takeIf { it > 0 }
    val cycle = from.text("billingCycle")
    val body = JSONObject()
    fun put(name: String, value: Any?) = body.put(name, value ?: JSONObject.NULL)
    listOf("name", "price", "currency", "billingCycle", "category", "status", "repeatReminderInterval", "repeatReminderWindow", "nextBillingDate").forEach { put(it, word(it).orEmpty()) }
    listOf("paymentMethod", "startDate", "website", "notes").forEach { put(it, word(it)) }
    listOf("pinned", "publicHidden", "repeatReminderEnabled").forEach { put(it, from.on(it)) }
    listOf("autoRenew", "autoCalculateNextBillingDate").forEach { put(it, cycle != "one-time" && from.on(it)) }
    put("trialEndDate", word("trialEndDate").takeIf { from.text("status") == "trial" })
    put("reminderDays", word("reminderDays")?.toIntOrNull() ?: -1)
    val custom = count("customDays").takeIf { cycle == "custom" }
    put("customDays", custom)
    put("customCycleUnit", custom?.let { word("customCycleUnit") ?: "day" })
    val term = count("oneTimeTermCount").takeIf { cycle == "one-time" }
    put("oneTimeTermCount", term)
    put("oneTimeTermUnit", term?.let { word("oneTimeTermUnit") ?: "year" })
    put("tags", JSONArray(from.strings("tags").map { it.trim() }.filter { it.isNotEmpty() }.distinct()))
    put("balance", word("balance"))
    put("balanceCurrency", word("balance")?.let { word("balanceCurrency") ?: word("currency") })
    put("costSharing", from.optJSONObject("costSharing")?.let(::sharingFields))
    return body
}

private fun sharingFields(from: JSONObject): JSONObject? {
    val members = from.objects("members").map { member ->
        JSONObject().also { copy -> listOf("id", "name", "note", "joinedDate", "currency", "customAmount").forEach { name -> member.text(name)?.trim()?.ifEmpty { null }?.let { copy.put(name, it) } } }
    }
    if (members.isEmpty()) return null
    val remind = from.optJSONObject("collectionReminder")
    val enabled = from.on("enabled")
    val body = JSONObject().put("enabled", enabled).put("splitMode", from.text("splitMode") ?: "equal").put("members", JSONArray(members))
    if (enabled && remind?.on("enabled") == true) body.put("collectionReminder", JSONObject().put("enabled", true).put("reminderDays", remind.optInt("reminderDays", -1)))
    return body
}

/** 新增时提交全部内容；修改时只提交变化的，并带上读到时的版本，避免覆盖别处的修改。 */
fun renewalBody(old: JSONObject?, now: JSONObject): JSONObject {
    val fields = renewalFields(now)
    if (old == null) return fields.apply { if (isNull("balance")) BALANCE_FIELDS.forEach(::remove) }
    val before = renewalFields(old)
    val changed = fields.keys().asSequence().filter { fields.get(it).toString() != before.get(it).toString() }.toMutableSet()
    listOf(CYCLE_FIELDS, BALANCE_FIELDS).forEach { group -> if (changed.any { it in group }) changed += group }
    // 只改了写法的金额不算变化。
    if (now.text("price")?.toBigDecimalOrNull()?.compareTo(old.text("price")?.toBigDecimalOrNull() ?: (-1).toBigDecimal()) == 0) changed -= "price"
    val body = fields.only(*changed.toTypedArray())
    if (body.length() > 0) old.text("updatedAt")?.let { body.put("expectedUpdatedAt", it) }
    return body
}

/** 按付款周期推算的下次日期；需要自己填时为空。 */
fun plannedDate(from: JSONObject, today: LocalDate): LocalDate? {
    val start = day(from.text("startDate")) ?: return null
    val term = from.text("oneTimeTermCount")?.toIntOrNull()?.takeIf { it > 0 }
    return when {
        from.text("billingCycle") == "one-time" -> if (term == null) start else addTerm(start, term.toLong(), from.text("oneTimeTermUnit") ?: "year")
        from.on("autoCalculateNextBillingDate") -> nextBilling(start, from.text("billingCycle").orEmpty(), from.text("customDays")?.toIntOrNull(), from.text("customCycleUnit") ?: "day", today)
        else -> null
    }
}

/** 提交前的检查，返回要改的地方。 */
fun renewalProblem(from: JSONObject): String? {
    val sharing = from.optJSONObject("costSharing")?.takeIf { it.on("enabled") }
    val start = day(from.text("startDate"))
    fun whole(name: String) = from.text(name)?.trim()?.toIntOrNull()?.let { it in 1..3650 } == true
    fun amount(text: String?) = text?.trim()?.toBigDecimalOrNull()?.let { it.signum() >= 0 } == true
    return when {
        from.text("name").isNullOrBlank() -> "请填写名称"
        !amount(from.text("price")) -> "请填写价格，免费的填 0"
        from.text("billingCycle") == "custom" && !whole("customDays") -> "请填写多久付一次"
        from.text("billingCycle") == "one-time" && from.text("oneTimeTermCount") != null && !whole("oneTimeTermCount") -> "请填写能用多久"
        from.text("billingCycle") == "one-time" && start == null -> "请选择购买时间"
        from.on("autoCalculateNextBillingDate") && start == null -> "按开始时间推算时，请先选择开始时间"
        start != null && day(from.text("nextBillingDate"))?.isBefore(start) == true -> "下次续费不能早于开始时间"
        !from.text("website").isNullOrBlank() && !from.text("website")!!.trim().matches(Regex("https?://\\S+")) -> "官网地址要以 http:// 或 https:// 开头"
        !from.text("balance").isNullOrBlank() && !amount(from.text("balance")) -> "账户余额不正确"
        from.strings("tags").any { it.length > 40 } -> "每个标签最多 40 个字"
        sharing != null && sharing.objects("members").isEmpty() -> "请添加分摊的人，或关掉分摊"
        sharing?.text("splitMode") == "custom" && sharing.objects("members").any { !amount(it.text("customAmount")) } -> "请填写每个人分摊的金额"
        else -> null
    }
}
