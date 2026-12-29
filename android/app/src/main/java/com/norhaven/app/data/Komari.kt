package com.norhaven.app.data

import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

const val GB = 1024.0 * 1024 * 1024

/** 付款周期，按天数保存；相近的天数会按整月续期。 */
val BILLING_CYCLES = listOf("30" to "每月", "92" to "每季度", "184" to "每半年", "365" to "每年", "730" to "每两年", "1095" to "每三年", "1825" to "每五年", "-1" to "一次性")

val CURRENCY_SIGNS = listOf("¥" to "¥ 人民币", "$" to "$ 美元", "€" to "€ 欧元", "£" to "£ 英镑", "₽" to "₽ 卢布", "₣" to "₣ 法郎", "₹" to "₹ 卢比", "₫" to "₫ 越南盾", "฿" to "฿ 泰铢")

/** 流量怎么算。 */
val TRAFFIC_TYPES = listOf("sum" to "上传和下载合计", "max" to "取较大的一项", "min" to "取较小的一项", "up" to "只算上传", "down" to "只算下载")

val TRAFFIC_MODES = listOf("agent" to "跟随节点", "monthly" to "每月", "fixed_days" to "固定天数", "manual" to "手动")

val GEO_PROVIDERS = listOf("empty" to "不使用", "mmdb" to "MaxMind", "ip-api" to "ip-api.com", "geojs" to "geojs.io", "ipinfo" to "ipinfo.io", "ip2location" to "IP2Location.io", "internetdata" to "InternetData")

/** 接入命令的安装选项。 */
val INSTALL_FLAGS = listOf(
    Triple("--disable-web-ssh", "禁用远程控制", "Komari 里不能再打开这台服务器的终端或执行命令"),
    Triple("--disable-auto-update", "不自动更新", "节点程序停在现在的版本"),
    Triple("--ignore-unsafe-cert", "忽略证书错误", "Komari 用自签名证书时才需要"),
)

fun trafficUsed(type: String, up: Double, down: Double): Double = when (type) {
    "sum" -> up + down
    "min" -> minOf(up, down)
    "up" -> up
    "down" -> down
    else -> maxOf(up, down)
}

/** 到期日期；Komari 用公元 1 年表示没有设置。 */
fun expiryDay(value: String?): LocalDate? = value?.let { runCatching { OffsetDateTime.parse(it).withOffsetSameInstant(ZoneOffset.UTC).toLocalDate() }.getOrNull() }?.takeIf { it.year > 2000 }

/** 一百年以后的日期表示长期有效。 */
fun expiryText(day: LocalDate?, today: LocalDate = LocalDate.now()): String = when {
    day == null -> "未设置"
    day.year > today.year + 100 -> "长期"
    else -> "${day.year} 年 ${day.monthValue} 月 ${day.dayOfMonth} 日"
}

/** 换了日期时，保留原来的时间。 */
fun expiryValue(day: LocalDate?, old: String?): Any {
    if (day == null) return JSONObject.NULL
    val before = old?.let { runCatching { OffsetDateTime.parse(it).withOffsetSameInstant(ZoneOffset.UTC) }.getOrNull() }?.takeIf { it.year > 2000 }
    return if (before == null) "${day}T00:00:00Z" else day.atTime(before.toLocalTime()).atOffset(ZoneOffset.UTC).toInstant().toString()
}

/** GB 数量的写法，去掉多余的 0。 */
fun gbText(bytes: Double): String = "%.2f".format(java.util.Locale.ROOT, bytes / GB).trimEnd('0').trimEnd('.')

/** 把安装选项放进服务器给的接入命令；[proxy] 是下载 GitHub 文件用的加速地址。 */
fun installCommand(template: String, windows: Boolean, flags: Collection<String>, proxy: String = ""): String {
    val mirror = proxy.trim().trimEnd('/').let { if (it.isEmpty() || "://" in it) it else "https://$it" }
    val args = flags + if (mirror.isEmpty()) emptyList() else listOf("--install-ghproxy", mirror)
    val options = args.joinToString("") { if (windows) " '$it'" else " $it" }
    val command = template.replace("{options}", options)
    return if (mirror.isEmpty()) command else command.replaceFirst("https://raw.githubusercontent.com", "$mirror/raw.githubusercontent.com")
}

/** 加速地址会成为命令的一部分，只能是普通网址。 */
fun isMirror(text: String) = text.isBlank() || Regex("(https?://)?[A-Za-z0-9.-]+(:\\d+)?(/[A-Za-z0-9._/-]*)?").matches(text.trim())

/** 接入命令里节点要连接的地址和密钥。 */
fun installTarget(linux: String): Pair<String, String> = Regex(" -e (\\S+) -t ([^\\s{]+)").find(linux)?.let { it.groupValues[1] to it.groupValues[2] } ?: ("" to "")

/** 登录设备的浏览器和系统。 */
fun deviceName(agent: String): String {
    if (agent.startsWith("Norhaven")) return "Norhaven"
    fun pick(vararg names: Pair<String, String>) = names.firstOrNull { it.first in agent }?.second
    val browser = pick("Edg" to "Edge", "OPR" to "Opera", "Firefox" to "Firefox", "FxiOS" to "Firefox", "CriOS" to "Chrome", "Chrome" to "Chrome", "Safari" to "Safari")
    val system = pick("Android" to "Android", "iPhone" to "iPhone", "iPad" to "iPad", "Windows" to "Windows", "Mac OS" to "macOS", "Linux" to "Linux")
    return listOfNotNull(browser, system).joinToString(" · ").ifEmpty { agent.take(40).ifEmpty { "未知设备" } }
}

/** Komari 的日志是英文，把常见的换成中文，认不出的照原样显示。 */
fun logText(text: String): String {
    for ((from, to) in LOG_WORDS) if (text.startsWith(from, true)) {
        val rest = text.drop(from.length).trimStart(':', ' ').replace(Regex("^count=(\\d+)")) { "${it.groupValues[1]} 项" }.replace(Regex("^\\((?:password|rate limit)\\): user(?:name)?="), "")
        return if (rest.isEmpty()) to else "$to：$rest"
    }
    return text
}

private val LOG_WORDS = listOf(
    "Create client" to "新增节点", "Edit client" to "修改节点", "Delete client" to "删除节点", "Order clients" to "调整节点顺序",
    "Update client traffic config" to "修改流量设置", "Calibrate client traffic" to "校准流量", "Reset client traffic cycle" to "重置流量",
    "Create ping task" to "新增监测", "Edit ping tasks" to "修改监测", "Delete ping tasks" to "删除监测", "Order ping tasks" to "调整监测顺序",
    "Update settings" to "修改设置", "Update notification channel config" to "修改通知方式",
    "Update offline notifications" to "修改离线通知", "Enable offline notifications" to "开启离线通知", "Disable offline notifications" to "关闭离线通知",
    "Delete all sessions" to "退出全部设备", "Delete session" to "退出设备",
    "Clear all load and ping records" to "清理监控记录", "Clear load records" to "清理负载记录",
    "Login blocked" to "登录被拦截", "Login failed" to "登录失败", "Remote exec" to "远程执行命令",
)
