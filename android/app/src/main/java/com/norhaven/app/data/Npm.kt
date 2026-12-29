package com.norhaven.app.data

import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** Nginx Proxy Manager 的几种站点。 */
enum class SiteKind(val path: String, val label: String, val short: String) {
    PROXY("proxy-hosts", "代理站点", "代理"),
    REDIRECT("redirection-hosts", "重定向", "重定向"),
    STREAM("streams", "端口转发", "端口"),
    DEAD("dead-hosts", "404 站点", "404"),
}

/** 一个站点；修改时要用到原来的全部字段，所以保留 [raw]。 */
class Site(val kind: SiteKind, val raw: JSONObject) {
    val id = raw.getInt("id")
    val key get() = "${kind.path}/$id"
    val domains = raw.strings("domain_names")
    val title = if (kind == SiteKind.STREAM) "端口 ${raw.optInt("incoming_port")}" else domains.firstOrNull() ?: "未命名站点"
    val enabled = raw.on("enabled")
    private val meta = raw.optJSONObject("meta")
    val failure: String? = if (enabled && meta != null && !meta.isNull("nginx_online") && !meta.on("nginx_online")) meta.text("nginx_err")?.trim()?.ifEmpty { null } ?: "配置没有生效" else null
    val running get() = enabled && failure == null
    val certificateId = raw.optInt("certificate_id")
    val accessListId = raw.optInt("access_list_id")

    /** 打开网站时使用的网址；通配域名和端口转发没有。 */
    val url = domains.firstOrNull { !it.startsWith("*") }?.takeIf { kind != SiteKind.STREAM }?.let { "${if (certificateId > 0) "https" else "http"}://$it" }

    val target = when (kind) {
        SiteKind.PROXY -> "${raw.text("forward_host")}:${raw.optInt("forward_port")}"
        SiteKind.REDIRECT -> "跳转到 ${raw.text("forward_domain_name")}"
        SiteKind.STREAM -> "${raw.text("forwarding_host")}:${raw.optInt("forwarding_port")}"
        SiteKind.DEAD -> "返回 404 页面"
    }

    /** 判断是否包含某个域名，支持 *.example.com。 */
    fun covers(host: String) = domains.any { it.equals(host, true) || (it.startsWith("*.") && host.endsWith(it.drop(1), true)) }
}

/** 一张证书。 */
class Cert(val raw: JSONObject) {
    val id = raw.getInt("id")
    val domains = raw.strings("domain_names")
    val title = raw.text("nice_name")?.ifBlank { null } ?: domains.firstOrNull() ?: "未命名证书"
    val automatic = raw.text("provider") == "letsencrypt"
    val expires: Instant? = parseTime(raw.text("expires_on"), ZoneOffset.UTC)

    fun daysLeft(now: Instant = Instant.now()): Long? = expires?.let { Math.floorDiv(Duration.between(now, it).seconds, 86_400L) }
}

/** 写成“2027 年 3 月 1 日”，今年的不写年份。 */
fun dateText(at: Instant?, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val day = at?.atZone(zone)?.toLocalDate() ?: return "未知"
    return (if (day.year == now.atZone(zone).year) "" else "${day.year} 年 ") + "${day.monthValue} 月 ${day.dayOfMonth} 日"
}

private val ACTIONS = mapOf("created" to "新增", "updated" to "修改", "deleted" to "删除", "enabled" to "启用", "disabled" to "停用", "renewed" to "续期")
private val OBJECTS = mapOf(
    "proxy-host" to "代理站点", "redirection-host" to "重定向", "dead-host" to "404 站点", "stream" to "端口转发", "certificate" to "证书",
    "access-list" to "访问控制", "user" to "用户", "setting" to "设置",
)

/** 操作日志里的一条，例如“停用代理站点”。 */
fun auditTitle(entry: JSONObject): String {
    val action = entry.text("action").orEmpty()
    val target = entry.text("object_type").orEmpty()
    return (ACTIONS[action] ?: action) + (OBJECTS[target] ?: target)
}

/** 操作日志里涉及的名称。 */
fun auditTarget(entry: JSONObject): String {
    val meta = entry.optJSONObject("meta") ?: return ""
    return meta.strings("domain_names").firstOrNull() ?: listOf("nice_name", "name", "email").firstNotNullOfOrNull { meta.text(it)?.ifBlank { null } }
        ?: meta.optInt("incoming_port").takeIf { it > 0 }?.let { "端口 $it" }.orEmpty()
}
