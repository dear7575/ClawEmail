package com.norhaven.app.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/** Sub-Store 里能分享的三种内容；[path] 是列表，[one] 是单项，[share] 用在链接里，[source] 是同步任务里的叫法。 */
enum class StoreKind(val path: String, val one: String, val share: String, val source: String, val label: String) {
    SUB("subs", "sub", "sub", "subscription", "订阅"),
    COLLECTION("collections", "collection", "col", "collection", "组合订阅"),
    FILE("files", "file", "file", "file", "文件"),
    ;

    companion object {
        fun of(one: String) = entries.first { it.one == one }
    }
}

/** 订阅、组合订阅或文件；[raw] 是服务返回的原始内容。 */
class StoreItem(val kind: StoreKind, val raw: JSONObject) {
    val name = raw.getString("name")
    val title = shownName(raw)
    val tags = raw.strings("tag")
    val remark = raw.text("remark").orEmpty()

    /** 组合订阅直接选中的订阅。 */
    val members = raw.strings("subscriptions")

    /** 组合订阅里：直接选中的，加上按标签选中的。 */
    fun uses(sub: StoreItem) = sub.name in members || raw.strings("subscriptionTags").any { it in sub.tags }
    val isLocal get() = raw.text("source") == "local"
}

/** 名称后来才有 displayName，旧数据写成 display-name。 */
fun shownName(raw: JSONObject): String = listOf("displayName", "display-name", "name").firstNotNullOfOrNull { raw.text(it)?.ifBlank { null } }.orEmpty()

/** 一条订阅的流量；[total] 为 0 时只有到期时间。 */
class Flow(raw: JSONObject) {
    val upload = raw.optLong("upload")
    val download = raw.optLong("download")
    val total = raw.optLong("total")
    val expires = raw.optLong("expires").takeIf { it > 0 }?.let(Instant::ofEpochSecond)
    val resetDays = raw.opt("resetDays") as? Int
    val plan = raw.text("plan").orEmpty()
    val site = raw.text("site").orEmpty()
    val error = raw.text("error")

    /** 机场没有提供流量信息。 */
    val none = raw.optBoolean("none")
    val known = !none && error == null
    val used = upload + download
    val left = (total - used).coerceAtLeast(0)
    val share = if (total > 0) (used.toDouble() / total).coerceIn(0.0, 1.0) else null
}

/** 已分享的链接。 */
class Share(val raw: JSONObject) {
    val token = raw.getString("token")
    val name = raw.getString("name")
    val kind = StoreKind.entries.firstOrNull { it.share == raw.text("type") } ?: StoreKind.SUB
    val title = shownName(raw)
    val created = raw.optLong("createdAt").takeIf { it > 0 }?.let(Instant::ofEpochMilli)
    val expires = raw.optLong("exp").takeIf { it > 0 }?.let(Instant::ofEpochMilli)
    private val count = raw.optInt("count").takeIf { raw.text("mode") == "count" }

    /** 限制次数时还能用几次。 */
    val timesLeft = count?.let { (it - raw.optInt("usedCount")).coerceAtLeast(0) }
    val lasting = expires == null && count == null
    fun ended(now: Instant = Instant.now()) = expires?.isBefore(now) == true || timesLeft == 0
}

/** 客户端名称和链接里的写法；空的表示按请求的软件自动识别。 */
val CLIENTS = listOf(
    "" to "自动识别", "ClashMeta" to "Mihomo", "sing-box" to "sing-box", "Surge" to "Surge", "Loon" to "Loon", "ShadowRocket" to "Shadowrocket",
    "Stash" to "Stash", "QX" to "Quantumult X", "Egern" to "Egern", "Surfboard" to "Surfboard", "SurgeMac" to "Surge Mac", "V2Ray" to "V2Ray",
    "URI" to "URI", "JSON" to "JSON",
)

/** 分享链接；不包含 Sub-Store 的后台路径。 */
fun shareLink(site: String, kind: StoreKind, name: String, token: String, client: String = ""): String =
    "${site.trimEnd('/')}/share/${kind.share}/${segment(name)}?token=${segment(token)}" + if (client.isEmpty()) "" else "&target=${segment(client)}"

// ---------- 节点操作 ----------

/** 一种节点操作：[id] 是服务里的名称。 */
class Operation(val id: String, val label: String, val note: String)

const val QUICK = "Quick Setting Operator"

val NODE_OPERATIONS = listOf(
    Operation("Regex Filter", "正则过滤", "按名称保留或去掉节点"),
    Operation("Region Filter", "区域过滤", "按地区保留或去掉节点"),
    Operation("Type Filter", "协议过滤", "按协议保留或去掉节点"),
    Operation("Regex Rename Operator", "正则命名", "批量修改节点名称"),
    Operation("Regex Delete Operator", "正则删除", "从名称里删掉一些文字"),
    Operation("Flag Operator", "旗帜操作", "加上或去掉国旗"),
    Operation("Sort Operator", "节点排序", "按名称排序或打乱"),
    Operation("Regex Sort Operator", "正则排序", "按写好的顺序排列"),
    Operation("Handle Duplicate Operator", "节点去重", "处理同名的节点"),
    Operation("Resolve Domain Operator", "域名解析", "把节点域名换成 IP"),
    Operation("Script Filter", "脚本过滤", "用脚本决定留下哪些节点"),
    Operation("Script Operator", "脚本操作", "用脚本处理节点"),
    Operation("Response Transformer", "修改响应", "用脚本修改返回的内容和响应头"),
)

val FILE_OPERATIONS = listOf(
    Operation("Script Operator", "脚本操作", "用脚本处理文件内容"),
    Operation("Response Transformer", "修改响应", "用脚本修改返回的内容和响应头"),
)

val ADD_PROXIES = Operation("Add Proxies From Subscription Operator", "从订阅添加节点", "把订阅里的节点写进配置")

fun operationLabel(type: String): String = (NODE_OPERATIONS + ADD_PROXIES).firstOrNull { it.id == type }?.label ?: type

val SCRIPTS = setOf("Script Filter", "Script Operator", "Response Transformer")
private val LINED = mapOf("Regex Filter" to "regex", "Regex Sort Operator" to "expressions")
private const val ARROW = "=>"

private fun lines(list: JSONArray): String = (0 until list.length()).joinToString("\n") { list.optString(it) }
private fun lines(text: String) = JSONArray(text.lines().filter { it.isNotEmpty() })

/** 把操作的参数整理成表单；认不出的内容放在 json 里，可以直接修改。 */
fun operationForm(type: String, args: Any?): JSONObject {
    val form = (args as? JSONObject)?.let { JSONObject(it.toString()) } ?: JSONObject()
    fun default(name: String, value: Any) = form.apply { if (isNull(name)) put(name, value) }
    when (type) {
        in LINED -> {
            val name = LINED.getValue(type)
            form.put("lines", lines(form.optJSONArray(name) ?: args as? JSONArray ?: JSONArray()))
            if (type == "Regex Filter") default("keep", true) else default("order", "asc")
        }
        "Region Filter", "Type Filter" -> {
            if (args is JSONArray) form.put("value", args)
            default("value", JSONArray())
            default("keep", true)
        }
        "Regex Delete Operator" -> form.put("lines", lines(args as? JSONArray ?: JSONArray()))
        "Regex Rename Operator" -> form.put("lines", (args as? JSONArray).orEmpty().objects().joinToString("\n") { "${it.optString("expr")} $ARROW ${it.optString("now")}" })
        "Sort Operator" -> form.put("value", args as? String ?: "asc")
        "Flag Operator" -> default("mode", "add").apply { default("tw", "cn") }
        "Handle Duplicate Operator" -> {
            default("action", "rename")
            default("template", "0 1 2 3 4 5 6 7 8 9")
            default("link", "-")
            default("position", "back")
        }
        "Resolve Domain Operator" -> {
            default("provider", "Google")
            default("type", "IPv4")
            default("filter", "disabled")
            default("cache", "enabled")
            default("tlsSkipCertVerify", "disabled")
        }
        in SCRIPTS -> {
            default("mode", "link")
            default("content", "")
            form.put("params", form.optJSONObject("arguments")?.let { all -> all.keys().asSequence().joinToString("\n") { "$it=${all.opt(it)}" } }.orEmpty())
        }
        ADD_PROXIES.id -> {
            default("sourceType", "subscription")
            default("sourceName", "")
            default("position", "replace")
        }
        else -> return JSONObject().put("json", (args as? JSONObject)?.toString(2) ?: (args as? JSONArray)?.toString(2) ?: args?.toString().orEmpty())
    }
    return form
}

/** 把表单换回操作的参数；填写有误时抛出异常。 */
fun operationArgs(type: String, form: JSONObject): Any {
    val text = form.optString("lines")
    val args = JSONObject(form.toString()).apply { listOf("lines", "params").forEach(::remove) }
    return when (type) {
        in LINED -> args.put(LINED.getValue(type), lines(text))
        "Regex Delete Operator" -> lines(text)
        "Regex Rename Operator" -> JSONArray(
            text.lines().filter { it.isNotBlank() }.map { line ->
                val at = line.lastIndexOf(ARROW)
                require(at > 0) { "每行要写成“原来的 => 新的”" }
                JSONObject().put("expr", line.take(at).removeSuffix(" ")).put("now", line.drop(at + ARROW.length).removePrefix(" "))
            },
        )
        "Sort Operator" -> form.getString("value")
        "Region Filter", "Type Filter", "Flag Operator", "Resolve Domain Operator", "Handle Duplicate Operator", ADD_PROXIES.id -> args
        in SCRIPTS -> {
            val params = JSONObject()
            form.optString("params").lines().filter { it.isNotBlank() }.forEach { line -> params.put(line.substringBefore('=').trim(), line.substringAfter('=', "true").trim()) }
            args.put("arguments", params)
        }
        else -> form.optString("json").trim().let { raw ->
            when {
                raw.startsWith("{") -> runCatching { JSONObject(raw) }.getOrNull()
                raw.startsWith("[") -> runCatching { JSONArray(raw) }.getOrNull()
                else -> raw
            } ?: throw IllegalArgumentException("参数的格式不正确")
        }
    }
}

/** 列表里显示的一行简介。 */
fun operationNote(item: JSONObject): String {
    val args = item.opt("args")
    val form = args as? JSONObject
    val keep = if (form?.optBoolean("keep", true) == false) "去掉" else "保留"
    return when (item.text("type")) {
        "Regex Filter" -> "$keep ${form?.strings("regex")?.joinToString("、").orEmpty()}"
        "Region Filter" -> "$keep ${form?.strings("value")?.joinToString("、") { region -> REGIONS.firstOrNull { it.first == region }?.second ?: region }.orEmpty()}"
        "Type Filter" -> "$keep ${form?.strings("value")?.joinToString("、").orEmpty()}"
        "Regex Delete Operator" -> (args as? JSONArray)?.let { lines(it).replace("\n", "、") }.orEmpty()
        "Regex Rename Operator" -> "${(args as? JSONArray)?.length() ?: 0} 条规则"
        "Regex Sort Operator" -> "${form?.optJSONArray("expressions")?.length() ?: 0} 条规则"
        "Sort Operator" -> SORTS.firstOrNull { it.first == args }?.second.orEmpty()
        "Flag Operator" -> if (form?.text("mode") == "remove") "去掉国旗" else "加上国旗"
        "Handle Duplicate Operator" -> if (form?.text("action") == "delete") "删除重复的" else "加上编号"
        "Resolve Domain Operator" -> listOfNotNull(form?.text("provider"), form?.text("type")).joinToString(" · ")
        in SCRIPTS -> if (form?.text("mode") == "script") "直接写的脚本" else form?.text("content").orEmpty().substringBefore('#')
        ADD_PROXIES.id -> form?.text("sourceName").orEmpty()
        else -> ""
    }
}

fun newOperation(type: String): JSONObject = JSONObject().put("id", UUID.randomUUID().toString()).put("type", type)

val SORTS = listOf("asc" to "从 A 到 Z", "desc" to "从 Z 到 A", "random" to "随机打乱")
val REGIONS = listOf("HK" to "香港", "TW" to "台湾", "SG" to "新加坡", "JP" to "日本", "UK" to "英国", "US" to "美国", "DE" to "德国", "KR" to "韩国")
val PROTOCOLS = listOf(
    "ss", "ssr", "vmess", "vless", "trojan", "hysteria", "hysteria2", "tuic", "anytls", "wireguard", "snell", "http", "socks5", "ssh", "juicity", "mieru",
    "sudoku", "masque", "h2-connect", "external", "direct",
)

/** 常用设置：名称、说明和可选的值，第一个表示不处理。 */
class QuickOption(val key: String, val label: String, val values: List<Pair<String, String>>)

private val TOGGLE = listOf("DEFAULT" to "默认", "ENABLED" to "开启", "DISABLED" to "关闭")
private val AUTO = listOf("DEFAULT" to "默认", "auto" to "自动", "on" to "开启", "off" to "关闭")
val QUICK_OPTIONS = listOf(
    QuickOption("useless", "无效的节点", listOf("DISABLED" to "保留", "ENABLED" to "去掉")),
    QuickOption("udp", "UDP 转发", TOGGLE),
    QuickOption("scert", "跳过证书验证", TOGGLE),
    QuickOption("tfo", "TCP Fast Open", TOGGLE),
    QuickOption("vmess aead", "VMess AEAD", TOGGLE),
    QuickOption("reuse", "连接复用", TOGGLE),
    QuickOption("block-quic", "阻止 QUIC", AUTO),
    QuickOption("ecn", "ECN", AUTO),
    QuickOption("ip-version", "IP 版本", listOf("DEFAULT" to "默认", "dual" to "双栈", "v4-only" to "只用 IPv4", "v6-only" to "只用 IPv6", "prefer-v4" to "优先 IPv4", "prefer-v6" to "优先 IPv6")),
)
