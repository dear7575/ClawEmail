package com.norhaven.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** Komari 里的一台服务器；数值为 null 表示没有读到。 */
data class Node(
    val serviceId: String,
    val id: String,
    val name: String,
    /** 两位国家或地区代码，未知时为空。 */
    val region: String,
    val group: String,
    val os: String,
    val cores: Int,
    val online: Boolean,
    val lastSeen: Instant?,
    val uptime: Long,
    val cpu: Double?,
    val ram: Long?,
    val ramTotal: Long,
    val disk: Long?,
    val diskTotal: Long,
    val netIn: Long?,
    val netOut: Long?,
    val ping: Double?,
    val loss: Double?,
    val trafficUsed: Long,
    /** 0 表示不限流量。 */
    val trafficLimit: Long,
    val trafficResetAt: Instant?,
) {
    /** 不同服务里的节点编号可能相同。 */
    val key get() = "$serviceId/$id"
    val ramShare get() = share(ram, ramTotal)
    val diskShare get() = share(disk, diskTotal)
    val area get() = areaOf(region)

    private fun share(used: Long?, total: Long) = if (used == null || total <= 0) null else (used.toDouble() / total).coerceIn(0.0, 1.0)
}

/** 接入的一个服务；[nodes] 为 null 表示还没读到状态。 */
data class HubService(
    val id: String, val kind: String, val name: String, val baseUrl: String, val hasSecret: Boolean, val error: String? = null, val nodes: List<Node>? = null,
    /** ok、down（连不上）或 login（要重新登录）。 */
    val state: String = "ok",
    /** 概况，例如“18 个站点运行中”；Komari 没有这一项。 */
    val summary: String = "",
    val issues: List<Issue> = emptyList(),
    val account: String = "",
    /** 登录方式，例如 account 或 token。 */
    val method: String = "",
    /** Sub-Store 分享链接用的地址。 */
    val shareUrl: String = "",
    /** 停用后服务器不读取也不提醒，登录信息还留着。 */
    val enabled: Boolean = true,
) {
    val isKomari get() = kind == "komari"
    val needsLogin get() = state == "login"
    /** Komari 用管理员账号登录了，而不是只查看。 */
    val signed get() = isKomari && method == "account"
    /** 登录到期，但还能用只读方式查看。 */
    val viewable get() = !needsLogin || summary.isNotEmpty()
    /** 它的通知归在这个来源下。 */
    val sourceId get() = "svc-$id"
    val host get() = baseUrl.substringAfter("://")
}

data class NodeHistory(val start: Instant, val end: Instant, val load: List<LoadPoint>, val ping: List<Pair<Instant, Double>>)

data class LoadPoint(val at: Instant, val cpu: Double?, val ram: Double?, val disk: Double?, val netIn: Double?, val netOut: Double?)

data class Notice(
    val id: Long,
    val sourceId: String?,
    val source: String,
    val kind: String,
    val title: String,
    val body: String,
    val alert: Boolean,
    val unread: Boolean,
    val at: Instant?,
    val remind: Boolean = true,
    val silent: Boolean = false,
    val nightMute: Boolean = false,
    /** 带表格或按钮的原始排版，普通文字通知没有。 */
    val page: MenuPage? = null,
    /** 提醒的是 Mailpit 的新邮件；这种不出现在通知列表里。 */
    val mail: NoticeMail? = null,
)

/** [id] 为空表示一次到了好几封。 */
data class NoticeMail(val id: String, val serviceId: String, val code: String?)

data class NoticePage(val items: List<Notice>, val total: Int, val unread: Int)

/** 一条通知怎样提醒。 */
enum class NoticeLevel(val value: String, val label: String, val note: String) {
    RING("ring", "响铃", "有声音和横幅"),
    SILENT("silent", "静音", "通知栏里显示，没有声音"),
    LIST("list", "只进列表", "手机不提醒，打开 App 才看到"),
    ;

    companion object {
        fun of(value: String?) = entries.firstOrNull { it.value == value } ?: RING
    }
}

/** 通知来源；[token] 只有脚本和其他软件才有。 */
data class NoticeSource(val id: String, val kind: String, val name: String, val level: NoticeLevel, val telegram: Boolean, val nightMute: Boolean, val token: String?, val lastAt: Instant?, val chatId: String? = null, val menu: Boolean = false, val online: Boolean = false, val enabled: Boolean = true) {
    val fromScript get() = kind == "script"
}

fun JSONObject.toHubService(): HubService {
    val id = getString("id")
    return HubService(
        id = id,
        kind = text("kind") ?: "komari",
        name = getString("name"),
        baseUrl = text("baseUrl").orEmpty(),
        hasSecret = optBoolean("hasSecret"),
        error = text("error")?.ifBlank { null },
        nodes = optJSONArray("nodes")?.mapObjects { it.toNode(id) },
        state = text("state") ?: "ok",
        summary = text("summary").orEmpty(),
        issues = objects("issues").map { it.toIssue() },
        account = text("account").orEmpty(),
        method = text("method").orEmpty(),
        shareUrl = text("shareUrl").orEmpty(),
        enabled = optBoolean("enabled", true),
    )
}

private fun JSONObject.toNode(serviceId: String) = Node(
    serviceId = serviceId,
    id = getString("id"),
    name = getString("name"),
    region = text("region").orEmpty(),
    group = text("group").orEmpty(),
    os = text("os").orEmpty(),
    cores = optInt("cores"),
    online = optBoolean("online"),
    lastSeen = parseTime(text("lastSeen"), ZoneOffset.UTC),
    uptime = optLong("uptime"),
    cpu = number("cpu"),
    ram = number("ram")?.toLong(),
    ramTotal = optLong("ramTotal"),
    disk = number("disk")?.toLong(),
    diskTotal = optLong("diskTotal"),
    netIn = number("netIn")?.toLong(),
    netOut = number("netOut")?.toLong(),
    ping = number("ping"),
    loss = number("loss"),
    trafficUsed = optLong("trafficUsed"),
    trafficLimit = optLong("trafficLimit"),
    trafficResetAt = parseTime(text("trafficResetAt"), ZoneOffset.UTC),
)

fun JSONObject.toHistory() = NodeHistory(
    start = Instant.ofEpochSecond(getLong("start")),
    end = Instant.ofEpochSecond(getLong("end")),
    load = (optJSONArray("load") ?: JSONArray()).mapObjects {
        LoadPoint(Instant.ofEpochSecond(it.getLong("t")), it.number("cpu"), it.number("ram"), it.number("disk"), it.number("netIn"), it.number("netOut"))
    },
    ping = (optJSONArray("ping") ?: JSONArray()).mapObjects { it.number("value")?.let { value -> Instant.ofEpochSecond(it.getLong("t")) to value } }.filterNotNull(),
)

fun JSONObject.toNotice() = Notice(
    id = getLong("id"),
    sourceId = text("sourceId"),
    source = text("sourceName").orEmpty(),
    kind = text("kind") ?: "script",
    title = text("title").orEmpty(),
    body = text("body").orEmpty(),
    alert = optBoolean("alert"),
    unread = optBoolean("unread"),
    at = parseTime(text("createdAt"), ZoneOffset.UTC),
    remind = optBoolean("remind", true),
    silent = optBoolean("silent"),
    nightMute = optBoolean("nightMute"),
    page = optJSONObject("page")?.toMenuPage(),
    mail = optJSONObject("mail")?.toNoticeMail(),
)

fun JSONObject.toNoticeMail() = NoticeMail(text("id").orEmpty(), text("serviceId").orEmpty(), text("code")?.ifBlank { null })

fun JSONObject.toNoticeSource() = NoticeSource(
    id = getString("id"),
    kind = text("kind") ?: "script",
    name = getString("name"),
    level = NoticeLevel.of(text("level")),
    telegram = optBoolean("forwardTelegram"),
    nightMute = optBoolean("nightMute"),
    token = text("token")?.ifBlank { null },
    lastAt = parseTime(text("lastAt"), ZoneOffset.UTC),
    chatId = text("chatId"),
    menu = optBoolean("menu"),
    online = optBoolean("online"),
    enabled = optBoolean("enabled", true),
)

private fun JSONObject.number(name: String): Double? = if (isNull(name)) null else optDouble(name).takeIf { !it.isNaN() }

// ---------- 显示用的文字 ----------

private val UNITS = listOf("B", "KB", "MB", "GB", "TB", "PB")

/** 把字节数写成“8.2 GB”；十以上取整数，与 Komari 一样按 1024 换算。 */
fun byteText(bytes: Double): String {
    var value = bytes.coerceAtLeast(0.0)
    var unit = 0
    while (value >= 1023.5 && unit < UNITS.lastIndex) {
        value /= 1024
        unit++
    }
    val digits = if (unit == 0 || value >= 99.95) "%.0f".format(value) else "%.1f".format(value).removeSuffix(".0")
    return "$digits ${UNITS[unit]}"
}

fun speedText(bytes: Double) = "${byteText(bytes)}/s"

/** “4.9 / 8 GB”；两边单位不同时都写出来。 */
fun usageText(used: Long, total: Long): String {
    val left = byteText(used.toDouble())
    val right = byteText(total.toDouble())
    return if (left.substringAfter(' ') == right.substringAfter(' ')) "${left.substringBefore(' ')} / $right" else "$left / $right"
}

/** 只取最大的一个单位：“42 天”“3 小时”“12 分钟”。 */
fun spanText(span: Duration): String = when {
    span.toDays() > 0 -> "${span.toDays()} 天"
    span.toHours() > 0 -> "${span.toHours()} 小时"
    else -> "${span.toMinutes().coerceAtLeast(1)} 分钟"
}

// 只列常见的机房所在地，其余归为“其他”。
private val AREAS = listOf(
    "亚洲" to "CN HK MO TW JP KR KP SG MY TH VN PH ID IN PK BD LK NP MM KH LA BN MN KZ UZ KG TJ TM AE SA QA BH KW OM IR IQ IL TR JO LB GE AM AZ CY MV BT AF SY YE PS TL",
    "欧洲" to "DE FR GB UK NL RU SE NO FI DK IS IE BE LU CH AT IT ES PT PL CZ SK HU RO BG GR HR SI RS BA MK AL ME MD UA BY LT LV EE MT MC LI AD SM VA XK EU",
    "美洲" to "US CA MX BR AR CL CO PE VE EC BO PY UY CR PA GT HN SV NI CU DO PR JM TT BS BZ GL",
    "大洋洲" to "AU NZ FJ PG GU NC PF WS TO VU",
    "非洲" to "ZA EG NG KE MA DZ TN GH ET TZ UG SN CI CM AO MZ ZW ZM MU RW LY SD NA BW MG RE SC",
).flatMap { (area, codes) -> codes.split(' ').map { it to area } }.toMap()

const val OTHER_AREA = "其他"

/** 国家或地区代码所在的大洲。 */
fun areaOf(region: String): String = AREAS[region.uppercase()] ?: OTHER_AREA

/** 夜间静音的时段：晚上 11 点到早上 8 点。 */
fun isNight(hour: Int) = hour >= 23 || hour < 8
