package app.clawemail.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** 后端给 Mailpit 邮箱使用的固定连接编号。 */
const val MAILPIT = "inbucket"

data class Mail(
    val id: Long,
    val connectionId: String?,
    val mailbox: String,
    val sender: String,
    val senderAddress: String,
    val recipient: String,
    val subject: String,
    val preview: String,
    val unread: Boolean,
    val at: Instant?,
    val code: String?,
) {
    val fromMailpit get() = connectionId == MAILPIT
}

data class Attachment(val partId: String, val name: String, val type: String, val size: Long?)

data class MailDetail(val mail: Mail, val text: String, val html: String?, val attachments: List<Attachment>)

data class MailPage(val items: List<Mail>, val total: Int)

data class Mailbox(
    val email: String,
    val connectionId: String?,
    val name: String?,
    val id: String = "",
    val status: String = "active",
    /** 0 仅个人，1 仅内部，2 开放外部；未知时为 null。 */
    val level: Int? = null,
    val receiveAll: Boolean? = null,
    val sendAll: Boolean? = null,
) {
    val fromMailpit get() = connectionId == MAILPIT

    /** 规则等信息变化后仍能认出是同一个邮箱。 */
    val key get() = "$connectionId:$email"
}

/** [mask] 为 Token 首尾几位。 */
data class DuckAccount(val id: String, val label: String, val usable: Boolean, val mask: String? = null, val error: String? = null)

data class DuckAddress(val id: Long, val address: String, val forwardTo: String?, val note: String?, val at: Instant?, val hasPassword: Boolean = false)

/** 一个已绑定的 Claw 账号。 */
data class Connection(
    val id: String,
    val name: String,
    val workspace: String?,
    val account: String?,
    val rootPrefix: String?,
    val domain: String?,
    val rootMailboxId: String?,
    val apiKey: String?,
    val online: Boolean,
    val disconnected: Boolean,
    /** 能否管理邮箱：同步、新建和修改通讯规则。 */
    val manageable: Boolean,
) {
    val rootEmail get() = if (rootPrefix != null && domain != null) "$rootPrefix@$domain" else null

    fun isRoot(box: Mailbox) = box.connectionId == id && (box.id == rootMailboxId || box.email == rootEmail)
}

data class Listener(val connectionId: String?, val email: String, val status: String, val error: String?) {
    val live get() = status == "running" || status == "open"
    val failed get() = status == "error" || status == "closed"
}

data class SyncSettings(val interval: String, val log: String, val reconnect: String)

data class NetworkSettings(val proxy: String, val timeoutMs: Int)

data class MailpitSettings(val url: String, val user: String, val hasPassword: Boolean)

data class TelegramSettings(
    val enabled: Boolean,
    val chatId: String,
    val tokenPreview: String?,
    val hasToken: Boolean,
    val html: Boolean,
    val webhook: String,
    val commands: Boolean,
) {
    val ready get() = enabled && hasToken && chatId.isNotEmpty()
}

data class PushDevice(val id: String, val label: String, val createdAt: Instant?, val lastSentAt: Instant?)

data class MailboxSummary(val email: String, val total: Int, val unread: Int, val subject: String?)

data class MailStats(val total: Int, val unread: Int, val duck: Int, val days: List<DayCount>)

data class DayCount(val date: LocalDate, val count: Int)

data class DuckPage(val items: List<DuckAddress>, val total: Int)

fun JSONObject.text(name: String): String? = if (isNull(name)) null else optString(name)

fun <T> JSONArray.mapObjects(block: (JSONObject) -> T): List<T> = (0 until length()).map { block(getJSONObject(it)) }

fun JSONObject.toMail(): Mail {
    val source = text("source").orEmpty()
    val (name, address) = parseSender(source)
    return Mail(
        id = getLong("id"),
        connectionId = text("connection_id"),
        mailbox = text("mailbox_email").orEmpty(),
        sender = name,
        senderAddress = address,
        recipient = text("address")?.ifBlank { null } ?: text("mailbox_email").orEmpty(),
        subject = text("subject")?.trim()?.ifEmpty { null } ?: "（无主题）",
        preview = text("text").orEmpty().replace(Regex("\\s+"), " ").trim(),
        unread = isNull("read_at"),
        at = parseTime(text("received_at"), ZoneId.systemDefault()) ?: parseTime(text("created_at"), ZoneOffset.UTC),
        code = text("verification_code"),
    )
}

/** 把“名称 <地址>”拆开；没有名称时用地址 @ 前的部分。 */
fun parseSender(source: String): Pair<String, String> {
    val match = Regex("^\\s*(.*?)\\s*<([^<>]+)>\\s*$").find(source)
    val address = (match?.groupValues?.get(2) ?: source).trim()
    val name = match?.groupValues?.get(1)?.trim()?.trim('"')?.trim().orEmpty()
    return (name.ifEmpty { address.substringBefore('@') }.ifEmpty { "未知发件人" }) to address
}

/** 解析服务器时间；不带时区的时间按 [naive] 处理，与网页版一致。 */
fun parseTime(value: String?, naive: ZoneId): Instant? {
    val raw = value?.trim()?.ifEmpty { null } ?: return null
    val iso = raw.replaceFirst(' ', 'T').replace(Regex("([+-]\\d{2})(\\d{2})$"), "$1:$2")
    return runCatching { OffsetDateTime.parse(iso).toInstant() }
        .recoverCatching { LocalDateTime.parse(iso).atZone(naive).toInstant() }
        .recoverCatching { Instant.from(DateTimeFormatter.RFC_1123_DATE_TIME.parse(raw)) }
        .getOrNull()
}

/** 列表里的时间：一小时内显示多久以前，今天显示时刻，再早显示日期。 */
fun shortTime(at: Instant?, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    if (at == null) return ""
    val minutes = ChronoUnit.MINUTES.between(at, now)
    if (minutes in 0..59) return if (minutes == 0L) "刚刚" else "$minutes 分钟前"
    val time = at.atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    return when {
        time.toLocalDate() == today -> time.format(DateTimeFormatter.ofPattern("HH:mm"))
        time.toLocalDate() == today.minusDays(1) -> time.format(DateTimeFormatter.ofPattern("'昨天' HH:mm"))
        time.year == today.year -> time.format(DateTimeFormatter.ofPattern("MM-dd"))
        else -> time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))
    }
}

fun fullTime(at: Instant?, zone: ZoneId = ZoneId.systemDefault()): String =
    at?.atZone(zone)?.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")).orEmpty()

/** 列表分组标题。 */
fun dayLabel(at: Instant?, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val day = at?.atZone(zone)?.toLocalDate() ?: return "更早"
    return when {
        !day.isBefore(today) -> "今天"
        day == today.minusDays(1) -> "昨天"
        day.isAfter(today.minusDays(7)) -> "最近 7 天"
        else -> "更早"
    }
}

/** 六位或八位数字码中间留空，更容易看清；复制时始终使用原码。 */
fun prettyCode(code: String): String =
    if (code.all(Char::isDigit) && code.length in listOf(6, 8)) code.chunked(code.length / 2).joinToString(" ") else code
