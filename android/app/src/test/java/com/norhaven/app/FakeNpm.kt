package com.norhaven.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/** 示例服务器后面的 Nginx Proxy Manager；内容按它自己接口的格式。 */
class FakeNpm(private val now: Instant) {
    /** 按路径保存的各种列表，例如 proxy-hosts。 */
    val rows = HashMap<String, CopyOnWriteArrayList<JSONObject>>()
    val requests = CopyOnWriteArrayList<String>()
    val bodies = HashMap<String, JSONObject>()

    /** 模拟较慢的操作：先返回编号，再查结果。 */
    val jobs = HashMap<String, Any>()
    var failure: String? = null
    var logs = true
    var setting = JSONObject("""{"id":"default-site","value":"congratulations","meta":{}}""")

    init {
        cert(1, "示例主证书", listOf("*.example.com", "example.com"), 3)
        cert(2, "blog.example.net", listOf("blog.example.net"), 62)
        cert(3, "内网证书", listOf("nas.home.test"), 300, "other")
        access(1, "仅自己")
        proxy("blog.example.net", "10.0.0.2", 2368, 2)
        proxy("cloud.example.com", "10.0.0.3", 8443, 1, scheme = "https", access = 1)
        proxy("files.example.com", "10.0.0.4", 5244, 1, enabled = false)
        proxy("git.example.com", "10.0.0.5", 3000, 1, error = "nginx: [emerg] host not found in upstream \"git-server\"")
        proxy("localhost", "norhaven", 3000, 1)
        proxy("music.example.com", "10.0.0.6", 4533, 1)
        rows("proxy-hosts")[1].put("locations", JSONArray("""[{"path":"/api","forward_scheme":"http","forward_host":"10.0.0.9","forward_port":9000,"advanced_config":""}]"""))
        rows("redirection-hosts") += JSONObject("""{"id":1,"domain_names":["old.example.com"],"forward_scheme":"auto","forward_http_code":301,"forward_domain_name":"blog.example.net","preserve_path":true,"certificate_id":1,"ssl_forced":true,"http2_support":true,"hsts_enabled":false,"hsts_subdomains":false,"block_exploits":true,"advanced_config":"","enabled":true,"meta":{"nginx_online":true}}""")
        rows("streams") += JSONObject("""{"id":1,"incoming_port":2222,"forwarding_host":"10.0.0.2","forwarding_port":22,"tcp_forwarding":true,"udp_forwarding":false,"certificate_id":0,"enabled":true,"meta":{"nginx_online":true}}""")
        rows("dead-hosts")
        rows("users") += JSONObject("""{"id":1,"name":"小北","nickname":"小北","email":"admin@example.com","is_disabled":false,"roles":["admin"]}""")
        rows("users") += JSONObject("""{"id":2,"name":"访客","nickname":"访客","email":"guest@example.com","is_disabled":false,"roles":[],"permissions":{"id":2,"visibility":"user","proxy_hosts":"view","redirection_hosts":"hidden","dead_hosts":"hidden","streams":"hidden","access_lists":"hidden","certificates":"view"}}""")
        rows("audit-log") += JSONObject("""{"id":9,"object_type":"proxy-host","object_id":3,"action":"disabled","meta":{"domain_names":["files.example.com"]},"user":{"name":"小北","nickname":"小北"}}""").put("created_on", now.minusSeconds(600).toString())
        rows("audit-log") += JSONObject("""{"id":8,"object_type":"certificate","object_id":2,"action":"created","meta":{"nice_name":"blog.example.net"},"user":{"name":"小北","nickname":""}}""").put("created_on", now.minus(Duration.ofDays(2)).toString())
    }

    fun rows(name: String) = rows.getOrPut(name) { CopyOnWriteArrayList() }

    private fun proxy(domain: String, host: String, port: Int, cert: Int, scheme: String = "http", access: Int = 0, enabled: Boolean = true, error: String? = null) {
        val list = rows("proxy-hosts")
        list += JSONObject().put("id", list.size + 1).put("domain_names", JSONArray(listOf(domain))).put("forward_scheme", scheme).put("forward_host", host).put("forward_port", port)
            .put("certificate_id", cert).put("ssl_forced", cert > 0).put("http2_support", true).put("hsts_enabled", false).put("hsts_subdomains", false).put("access_list_id", access)
            .put("caching_enabled", false).put("block_exploits", true).put("allow_websocket_upgrade", true).put("advanced_config", "").put("locations", JSONArray()).put("enabled", enabled)
            .put("created_on", "2026-01-01T00:00:00.000Z").put("owner_user_id", 1).put("meta", JSONObject().put("nginx_online", error == null).put("nginx_err", error ?: JSONObject.NULL))
    }

    private fun cert(id: Int, name: String, domains: List<String>, days: Long, provider: String = "letsencrypt") {
        rows("certificates") += JSONObject().put("id", id).put("provider", provider).put("nice_name", name).put("domain_names", JSONArray(domains))
            .put("expires_on", now.plus(Duration.ofDays(days)).plusSeconds(3600).toString()).put("meta", if (provider == "other") JSONObject() else JSONObject().put("dns_challenge", id == 1).put("dns_provider", "cloudflare"))
    }

    private fun access(id: Int, name: String) {
        rows("access-lists") += JSONObject("""{"satisfy_any":true,"pass_auth":false,"items":[{"username":"me","hint":"p*****"}],"clients":[{"address":"192.168.0.0/24","directive":"allow"}]}""").put("id", id).put("name", name)
    }

    fun issues(): JSONArray = JSONArray().apply {
        put(JSONObject("""{"key":"cert:1","title":"示例主证书 证书还剩 3 天","note":"自动续期可能没有成功","target":"certificates/1","bad":true}"""))
        rows("proxy-hosts").filter { it.getBoolean("enabled") && !it.getJSONObject("meta").getBoolean("nginx_online") }.forEach {
            put(JSONObject().put("key", "host:${it.getInt("id")}").put("title", "${it.getJSONArray("domain_names").getString(0)} 配置出错").put("note", it.getJSONObject("meta").getString("nginx_err")).put("target", "proxy-hosts/${it.getInt("id")}").put("bad", true))
        }
    }

    /** 返回服务自己的内容；出错时是文字。 */
    fun answer(method: String, path: String, body: JSONObject, query: (String) -> String?): Any {
        requests += "$method $path"
        bodies["$method $path"] = body
        failure?.let { return it }
        if (path == "nginx/certificates/dns-providers") return JSONArray("""[{"id":"cloudflare","name":"Cloudflare","credentials":"dns_cloudflare_api_token=0123456789"},{"id":"dnspod","name":"DNSPod","credentials":"dns_dnspod_email=you@example.com"}]""")
        if (path == "nginx/certificates/validate") return JSONObject()
        if (path == "settings/default-site") return if (method == "GET") setting else JSONObject().put("id", "default-site").put("value", body.getString("value")).put("meta", body.getJSONObject("meta")).also { setting = it }
        if (path == "logs/tail") return if (logs) JSONObject().put("lines", JSONArray(listOf("[28/Dec/2026:09:00:00 +0000] - 200 200 - GET https blog.example.net \"/\"", "[28/Dec/2026:09:00:05 +0000] - 404 404 - GET https blog.example.net \"/x\"")))
        else "Nginx Proxy Manager 没有这个接口"
        val part = path.removePrefix("nginx/").split('/')
        val list = rows(part[0])
        if (part.size == 1) return if (method == "GET") JSONArray(list) else created(part[0], list, body)
        val id = if (part[1] == "me") 1 else part[1].toInt()
        val one = list.first { it.getInt("id") == id }
        return when {
            part.size == 3 -> true.also {
                when (part[2]) {
                    "enable", "disable" -> one.put("enabled", part[2] == "enable")
                    "renew", "upload" -> one.put("expires_on", now.plus(Duration.ofDays(90)).toString())
                    "permissions" -> one.put("permissions", body)
                }
            }
            method == "GET" -> one
            method == "DELETE" -> true.also { list.remove(one) }
            else -> one.also { body.keys().forEach { name -> one.put(name, body.get(name)) } }
        }
    }

    private fun created(name: String, list: MutableList<JSONObject>, body: JSONObject): Any {
        val made = JSONObject(body.toString()).put("id", (list.maxOfOrNull { it.getInt("id") } ?: 0) + 1).put("enabled", true)
        if (name.endsWith("hosts") || name == "streams") made.put("meta", JSONObject().put("nginx_online", true))
        if (name == "certificates") made.put("nice_name", body.optString("nice_name").ifEmpty { body.getJSONArray("domain_names").getString(0) }).put("expires_on", now.plus(Duration.ofDays(90)).toString())
        list += made
        if (name != "certificates") return made
        jobs["slow"] = made
        return JSONObject().put("job", "slow")
    }
}
