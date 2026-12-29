package com.norhaven.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/** 登录后的 Komari；内容按服务器转换后的格式。 */
class FakeKomari(private val now: Instant, private val shown: MutableList<JSONObject>) {
    val nodes = CopyOnWriteArrayList<JSONObject>()
    val tasks = CopyOnWriteArrayList<JSONObject>()
    val sessions = CopyOnWriteArrayList<JSONObject>()
    val requests = CopyOnWriteArrayList<String>()
    val bodies = HashMap<String, JSONObject>()
    var failure: String? = null
    val traffic = JSONObject("""{"mode":"monthly","reset_day":1,"interval_days":30,"anchor_date":"2026-12-01","timezone":"Asia/Shanghai","traffic_limit_type":"sum"}""")
        .put("traffic_limit", 1L shl 40).put("effective_up", 64L shl 30).put("effective_down", 548L shl 30).put("cycle_end_at", now.plus(Duration.ofDays(4)).toString())
    val settings = JSONObject(
        """{"sitename":"我的服务器","description":"运行状态","private_site":false,"send_ip_addr_to_guest":false,"cors_origin_check_enabled":true,"cors_allowed_origins":"","geo_ip_enabled":true,"geo_ip_provider":"ipinfo",
        "script_domain":"","notification_enabled":true,"notification_method":"webhook","expire_notification_enabled":true,"expire_notification_lead_days":7,"login_notification":true,"traffic_limit_percentage":80.0}""",
    )
    val webhook = JSONObject("""{"method":"POST","content_type":"application/json","username":"","filled":["url","body"]}""")
    val offline = CopyOnWriteArrayList<JSONObject>()

    /** 示例节点写好以后再建立管理用的资料。 */
    fun start() {
        shown.forEach { node ->
            nodes += JSONObject("""{"tags":"","remark":"","public_remark":"","hidden":false,"price":0,"billing_cycle":30,"currency":"$","auto_renewal":false,"expired_at":null}""").put("uuid", node.getString("id")).put("name", node.getString("name")).put("group", node.getString("group"))
        }
        nodes[2].put("tags", "备份;中转").put("public_remark", "三网直连").put("price", 8.5).put("auto_renewal", true).put("expired_at", "2027-01-29T08:30:00Z")
        offline += JSONObject("""{"client":"n2","enable":true,"grace_period":300}""")
        task("上海电信", "icmp", "sh-ct.example.com", 142.2, 0.0)
        task("上海联通", "icmp", "sh-cu.example.com", 156.0, 0.4)
        task("上海移动", "icmp", "sh-cm.example.com", 171.0, 12.0)
        task("Cloudflare", "tcp", "one.example.net:443", 9.0, 0.0)
        task("自己的博客", "http", "https://blog.example.net", null, null, listOf("n2", "n3"))
        session("a1", "Norhaven", "203.0.113.8", 0, true)
        session("b2", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/140.0 Safari/537.36", "203.0.113.20", 720)
        session("c3", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) Version/18.0 Safari/605.1.15", "203.0.113.45", 11_000)
    }

    private fun task(name: String, type: String, target: String, average: Double?, loss: Double?, clients: List<String> = nodes.map { it.getString("uuid") }) {
        tasks += JSONObject().put("id", tasks.size + 1).put("name", name).put("type", type).put("target", target).put("interval", 60).put("clients", JSONArray(clients)).put("default_on", true)
            .put("avg", average ?: JSONObject.NULL).put("loss", loss ?: JSONObject.NULL)
    }

    private fun session(id: String, agent: String, ip: String, minutes: Long, current: Boolean = false) {
        sessions += JSONObject().put("id", id).put("current", current).put("agent", agent).put("ip", ip).put("method", "password").put("at", now.minusSeconds(minutes * 60).toString())
    }

    private fun merge(target: JSONObject, body: JSONObject) = target.also { body.keys().forEach { name -> it.put(name, body.get(name)) } }

    fun answer(method: String, path: String, body: JSONObject, query: (String) -> String?): Any {
        if (method != "GET") {
            requests += "$method $path"
            bodies["$method $path"] = body
        }
        failure?.let { return it }
        val part = path.split('/')
        val route = "$method $path"
        return when {
            route == "GET nodes" -> JSONArray(nodes)
            route == "POST nodes" -> {
                val id = "n${nodes.size + 1}"
                nodes += JSONObject().put("uuid", id).put("name", body.getString("name"))
                shown += JSONObject().put("id", id).put("name", body.getString("name")).put("online", false)
                JSONObject().put("uuid", id)
            }
            path.endsWith("/order") -> {
                val ids = body.getJSONArray("ids").let { list -> (0 until list.length()).map { list.get(it) } }
                val (rows, key) = if (part[0] == "tasks") tasks to "id" else nodes to "uuid"
                val sorted = ids.map { id -> rows.first { it.get(key) == id } }
                rows.clear()
                rows += sorted
                JSONObject()
            }
            path.endsWith("/install") -> JSONObject().put("linux", "wget -qO- https://raw.githubusercontent.com/k/install.sh | sudo bash -s -- -e https://status.example.com -t agent-key{options}")
                .put("macos", "zsh <(curl -sL https://raw.githubusercontent.com/k/install.sh) -e https://status.example.com -t agent-key{options}")
                .put("windows", "powershell.exe \"iwr 'https://raw.githubusercontent.com/k/install.ps1'; & '.\\install.ps1' '-e' 'https://status.example.com' '-t' 'agent-key'{options}\"")
            path.endsWith("/traffic") -> merge(traffic, body)
            path.endsWith("/calibrate") -> traffic.put("effective_up", body.getLong("target_up")).put("effective_down", body.getLong("target_down"))
            path.endsWith("/reset") -> traffic.put("effective_up", 0).put("effective_down", 0)
            method == "PATCH" && part[0] == "nodes" -> merge(nodes.first { it.getString("uuid") == part[1] }, body)
            method == "DELETE" && part[0] == "nodes" -> JSONObject().also { nodes.removeIf { it.getString("uuid") == part[1] }; shown.removeIf { it.getString("id") == part[1] } }
            route == "GET tasks" -> JSONArray(tasks)
            route == "POST tasks" -> JSONObject().also { tasks += JSONObject(body.toString()).put("id", tasks.size + 1).put("avg", JSONObject.NULL).put("loss", JSONObject.NULL) }
            method == "PUT" && part[0] == "tasks" -> merge(tasks.first { "${it.getInt("id")}" == part[1] }, body)
            method == "DELETE" && part[0] == "tasks" -> JSONObject().also { tasks.removeIf { "${it.getInt("id")}" == part[1] } }
            path == "settings" -> merge(settings, body)
            route == "GET notifications" -> JSONObject().put("settings", settings).put("channels", JSONArray(listOf("javascript", "webhook"))).put("webhook", webhook).put("offline", JSONArray(offline))
            path == "notifications/webhook" -> webhook
            path == "notifications/test" -> JSONObject()
            path.startsWith("notifications/offline/") -> JSONObject().also { offline.removeIf { it.getString("client") == part[2] }; offline += JSONObject(body.toString()).put("client", part[2]) }
            route == "GET sessions" -> JSONArray(sessions)
            path == "sessions" -> JSONObject().also { sessions.removeIf { !it.getBoolean("current") } }
            path.startsWith("sessions/") -> JSONObject().also { sessions.removeIf { it.getString("id") == part[1] } }
            path == "logs" -> {
                val texts = listOf("Edit client: n3 (洛杉矶 01)", "Update settings: sitename", "Create ping task: #5 自己的博客", "Delete all sessions: count=2") + List(56) { "Login failed (password): username=guest$it" }
                val hits = texts.filter { (query("q") ?: "") in it }
                val page = query("page")?.toInt() ?: 1
                JSONObject().put("total", hits.size).put("items", JSONArray(hits.withIndex().drop((page - 1) * 50).take(50).map { (index, text) ->
                    JSONObject().put("id", index).put("text", text).put("ip", "203.0.113.8").put("type", "info").put("at", now.minusSeconds(index * 900L + 60).toString())
                }))
            }
            route == "GET database" -> JSONObject().put("size", 186L shl 20).put("type", "sqlite")
            path == "database/vacuum" || path == "records" -> JSONObject()
            else -> "没有这个接口：$route"
        }
    }
}
