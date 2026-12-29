package com.norhaven.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/** 示例服务器后面的 Sub-Store；内容按它自己接口的格式。 */
class FakeSubStore(private val now: Instant) {
    val rows = HashMap<String, CopyOnWriteArrayList<JSONObject>>()
    val requests = CopyOnWriteArrayList<String>()
    val bodies = HashMap<String, Any>()
    var failure: String? = null
    var settings = JSONObject("""{"githubUser":"beigang","defaultUserAgent":"clash.meta","defaultTimeout":"8000","hasGistToken":true,"hasAgeKey":false}""")
    var logs = JSONArray()

    init {
        rows("subs") += JSONObject("""{"name":"main","displayName":"主力","source":"remote","url":"https://airport.example.com/sub?token=abc","tag":["常用"],"remark":"年付套餐","process":[
            {"id":"q","type":"Quick Setting Operator","args":{"useless":"ENABLED","udp":"ENABLED"}},
            {"id":"a","type":"Regex Filter","args":{"keep":false,"regex":["剩余|到期","官网"]}},
            {"id":"b","type":"Regex Rename Operator","args":[{"expr":"^香港","now":"HK"},{"expr":"IPLC","now":""}]},
            {"id":"c","type":"Script Operator","args":{"mode":"link","content":"https://example.com/rename.js#flag=true","arguments":{}},"disabled":true},
            {"id":"d","type":"New Operator","args":{"level":3}}]}""")
        rows("subs") += JSONObject("""{"name":"backup","displayName":"备用","source":"remote","url":"https://spare.example.com/sub","tag":["常用"],"process":[]}""")
        rows("subs") += JSONObject("""{"name":"pack","display-name":"流量包","source":"remote","url":"https://pack.example.com/sub","process":[]}""")
        rows("subs") += JSONObject("""{"name":"own","displayName":"自建节点","source":"local","content":"trojan://pw@home.example.com:443#自建","process":[]}""")
        rows("collections") += JSONObject("""{"name":"all","displayName":"全部节点","subscriptions":["main","backup"],"subscriptionTags":[],"process":[]}""")
        rows("collections") += JSONObject("""{"name":"daily","displayName":"常用节点","subscriptions":[],"subscriptionTags":["常用"],"process":[]}""")
        rows("files") += JSONObject("""{"name":"mihomo.yaml","displayName":"Mihomo 配置","type":"mihomoConfig","sourceType":"collection","sourceName":"all","source":"local","process":[]}""")
        rows("artifacts") += JSONObject("""{"name":"clash.yaml","displayName":"家里路由器","type":"collection","source":"all","platform":"ClashMeta","sync":true,"url":"https://gist.example.com/raw/clash.yaml"}""").put("updated", now.minus(Duration.ofHours(6)).toEpochMilli())
        rows("tokens") += JSONObject("""{"type":"col","name":"all","token":"lasting-token","mode":"duration","expiresUnit":"lifetime"}""").put("createdAt", now.minus(Duration.ofDays(20)).toEpochMilli())
        rows("tokens") += JSONObject("""{"type":"sub","name":"main","token":"old-token","mode":"duration"}""").put("createdAt", now.minus(Duration.ofDays(40)).toEpochMilli()).put("exp", now.minus(Duration.ofDays(10)).toEpochMilli())
        rows("archives") += JSONObject("""{"id":"1-a","itemType":"sub","name":"old","snapshot":{"name":"old","displayName":"去年的机场"}}""").put("archivedAt", now.minus(Duration.ofDays(3)).toEpochMilli())
    }

    fun rows(name: String) = rows.getOrPut(name) { CopyOnWriteArrayList() }

    private fun flow(used: Long, total: Long, days: Long?) = JSONObject().put("upload", used * GB / 20).put("download", used * GB - used * GB / 20).put("total", total * GB)
        .put("expires", days?.let { now.plus(Duration.ofDays(it)).plusSeconds(3600).epochSecond } ?: JSONObject.NULL).put("resetDays", if (days == null) JSONObject.NULL else 12)
        .put("plan", if (used > 500) "Pro 年付" else "").put("site", if (used > 500) "https://airport.example.com" else "")

    private val flows
        get() = JSONObject().put("main", flow(688, 1000, 62)).put("backup", flow(42, 200, 4)).put("pack", flow(92, 100, null))

    fun issues(): JSONArray = JSONArray("""[{"key":"flow-pack-low","title":"流量包 流量只剩 8%","note":"还剩 8 GB，共 100 GB","target":"sub/pack","bad":false}]""")

    /** 返回服务自己的内容；出错时是文字。[body] 可能是对象或列表。 */
    fun answer(method: String, path: String, body: Any, query: (String) -> String?): Any {
        val part = path.split('/').map { URLDecoder.decode(it, "UTF-8") }
        val route = "$method ${part.joinToString("/")}"
        requests += route
        bodies[route] = body
        failure?.let { return it }
        when (part[0]) {
            "flows" -> return flows
            "settings" -> return settings.also { all -> if (method == "PATCH") (body as JSONObject).keys().forEach { all.put(it, body.get(it)) } }
            "logs" -> return JSONObject().put("logs", logs).put("total", logs.length()).put("maxCount", settings.optInt("logsMaxCount"))
            "tags" -> return if (part.size > 1) JSONObject() else JSONObject("""{"tags":[{"name":"常用","count":2}],"tagOrder":[],"customTags":[]}""")
            "preview" -> return if (part[1] == "file") JSONObject().put("original", "proxies: []").put("processed", "proxies:\n  - name: 香港 01\n    type: trojan\nrules:\n  - MATCH,DIRECT") else preview()
            "sync" -> return JSONObject()
            "sort" -> return JSONObject().also { rows(part[1]).sortBy { row -> (0 until (body as JSONArray).length()).first { body.getString(it) == row.getString("name") } } }
            "token" -> return if (method == "POST") JSONObject().put("token", "new-token").also { rows("tokens") += JSONObject((body as JSONObject).getJSONObject("payload").toString()).put("token", "new-token").put("createdAt", now.toEpochMilli()) }
            else true.also { rows("tokens").removeIf { it.getString("token") == part[1] } }
            "utils" -> return when (part[1]) {
                "env" -> JSONObject("""{"version":"2.46.1","backend":"Node","feature":{"share":true}}""")
                "node-info" -> JSONObject("""{"info":{"country":"日本","city":"东京","isp":"Example Cloud","query":"203.0.113.8"}}""")
                else -> true
            }
        }
        if (part[0] == "sub" && part.getOrNull(1) == "flow") return flows.optJSONObject(part[2]) ?: JSONObject("""{"none":true}""")
        if (part[0] == "archives" && part.size > 1) return true.also { rows("archives").removeIf { it.getString("id") == part[1] } }
        val list = rows(ONES[part[0]] ?: part[0])
        if (part.size == 1) return if (method == "GET") JSONArray(list) else when {
            list.any { it.optString("name") == (body as JSONObject).getString("name") } -> "已经有同名的了，请换一个名称"
            else -> body.also { list += it as JSONObject }
        }
        val one = list.firstOrNull { it.getString("name") == part[1] } ?: return "没有找到，可能已被删除"
        return when (method) {
            "DELETE" -> true.also { list.remove(one) }.also { bodies[route] = JSONObject().put("mode", query("mode") ?: "") }
            "PATCH" -> one.also { (body as JSONObject).keys().forEach { name -> one.put(name, body.get(name)) } }
            else -> one
        }
    }

    private fun preview(): JSONObject {
        fun node(name: String, type: String, host: String, network: String = "tcp") = JSONObject().put("name", name).put("type", type).put("server", host).put("port", 443).put("tls", true).put("udp", true).put("network", network)
        val names = listOf("🇭🇰 HK 01" to "vless", "🇭🇰 HK 02" to "vless", "🇯🇵 日本 01" to "hysteria2", "🇯🇵 日本 02" to "trojan", "🇸🇬 新加坡 01" to "trojan", "🇺🇸 美国 01" to "vmess", "🇺🇸 美国 02" to "ss", "🇩🇪 德国 01" to "tuic", "🇰🇷 韩国 01" to "anytls")
        val shown = names.mapIndexed { index, (name, type) -> node(name, type, "n${index + 1}.example.com", if (type == "vmess") "ws" else "tcp") }
        return JSONObject().put("processed", JSONArray(shown)).put("original", JSONArray(shown + node("剩余流量：312 GB", "ss", "127.0.0.1") + node("官网", "ss", "127.0.0.1")))
    }

    private companion object {
        const val GB = 1L shl 30
        val ONES = mapOf("sub" to "subs", "collection" to "collections", "file" to "files", "wholeFile" to "files", "artifact" to "artifacts")
    }
}
