package com.norhaven.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.sin

/** 示例服务器里的管理中心：接入的服务、节点、通知和来源。 */
class FakeHub(private val now: Instant) {
    /** 模拟没有更新的旧版服务器。 */
    var missing = false

    /** 2.6 以前的服务器，不能停用模块。 */
    var oldServer = false

    /** 服务读取失败的原因。 */
    var serviceError: String? = null
    val services = CopyOnWriteArrayList<JSONObject>()
    val nodes = CopyOnWriteArrayList<JSONObject>()
    val notices = CopyOnWriteArrayList<JSONObject>()
    val sources = CopyOnWriteArrayList<JSONObject>()
    val npm = FakeNpm(now)
    val store = FakeSubStore(now)
    val renewlet = FakeRenewlet()
    val komari = FakeKomari(now, nodes)
    val pit = FakeMailpit(now)
    val actions = CopyOnWriteArrayList<JSONObject>()

    /** 服务器能否保存账号登录信息；为空时模拟旧版。 */
    var encryption: Boolean? = true

    /** 正在等验证码的服务。 */
    private var waiting = "npm"

    /** 已接入的服务登录失效。 */
    var loginLost = false

    /** 用管理员账号登录 Komari。 */
    fun signKomari() {
        services.first { it.getString("kind") == "komari" }.put("method", "account").put("account", "admin")
    }

    private fun addKomari() {
        services += JSONObject("""{"id":"k1","kind":"komari","name":"Komari","baseUrl":"https://status.example.com","hasSecret":true,"account":"","method":"key"}""")
    }

    fun addNpm() {
        services += JSONObject("""{"id":"n1","kind":"npm","name":"反向代理","baseUrl":"https://npm.example.com","hasSecret":true,"account":"admin@example.com","method":"account"}""")
    }

    fun addSubStore() {
        services += JSONObject("""{"id":"s1","kind":"substore","name":"我的订阅","baseUrl":"https://sub.example.com","hasSecret":true,"account":"","method":"address","shareUrl":"https://sub.example.com"}""")
    }

    fun addRenewlet() {
        services += JSONObject("""{"id":"r1","kind":"renewlet","name":"Renewlet","baseUrl":"https://renew.example.com","hasSecret":true,"account":"me@example.com","method":"account","shareUrl":"https://renew.example.com"}""")
    }

    fun addMailpit() {
        services += JSONObject("""{"id":"p1","kind":"mailpit","name":"Mailpit","baseUrl":"http://mailpit:8025","hasSecret":true,"account":"","method":"open"}""")
        source("svc-p1", "mailpit", "Mailpit", "ring", null, 60)
    }

    /** Mailpit 收到新邮件时的提醒。 */
    fun addPitNotice(mail: String, title: String, body: String, code: String?) =
        add("svc-p1", title, body, 0).put("mail", JSONObject().put("id", mail).put("serviceId", "p1").put("code", code ?: JSONObject.NULL))

    /** 登录服务：密码错误、需要验证码和成功三种情况。 */
    private fun login(body: JSONObject): JSONObject {
        if (body.getString("kind") == "substore") {
            if (body.getString("baseUrl").endsWith("/wrong")) return error("没有找到 Sub-Store 后台，请填写带后台路径的完整地址")
            if (services.none { it.getString("kind") == "substore" }) addSubStore()
            return JSONObject().put("service", overview(services.first { it.getString("kind") == "substore" }.put("name", body.getString("name"))))
        }
        if (body.getString("password") == "wrong") return error(if (body.getString("kind") == "komari") "用户名或密码不正确" else "邮箱或密码不正确")
        waiting = body.getString("kind")
        if (body.getString("password") == "need-code") return JSONObject().put("ticket", "t1").put("seconds", 300).put("recovery", false)
        return entered(body)
    }

    private fun entered(body: JSONObject): JSONObject {
        loginLost = false
        renewlet.readonly("", "")
        val kind = body.optString("kind", waiting)
        if (services.none { it.getString("kind") == kind }) if (kind == "npm") addNpm() else if (kind == "komari") addKomari() else if (kind == "mailpit") addMailpit() else addRenewlet()
        if (kind == "komari") signKomari()
        val target = services.first { it.getString("kind") == kind }
        if (body.has("name")) target.put("name", body.getString("name")).put("baseUrl", body.getString("baseUrl"))
        return JSONObject().put("service", overview(target))
    }

    private fun overview(service: JSONObject): JSONObject {
        val item = JSONObject(service.toString()).put("error", serviceError ?: JSONObject.NULL).put("nodes", if (serviceError == null && service.getString("id") == "k1") JSONArray(nodes) else JSONArray())
        if (service.getString("kind") == "substore") return item.put("state", "ok").put("summary", "${store.rows("subs").size} 条订阅 · ${store.rows("collections").size} 个组合").put("issues", store.issues())
        if (service.getString("kind") == "mailpit") return item.put("state", "ok").put("summary", pit.summary).put("counts", pit.counts)
        if (service.getString("kind") == "renewlet") {
            item.put("state", "ok").put("summary", "6 项使用中 · 30 天内 5 项要付").put("issues", renewlet.issues())
            return if (loginLost) item.put("state", "login").put("error", "登录已到期，需要输入验证码") else item
        }
        if (service.getString("kind") == "komari") return if (loginLost && service.optString("method") == "account") item.put("state", "login").put("error", "登录已到期，需要输入验证码") else item
        return if (loginLost) item.put("state", "login").put("error", "登录已失效，请重新登录").put("issues", JSONArray())
        else item.put("state", "ok").put("summary", "${npm.rows("proxy-hosts").size + 2} 个站点 · ${npm.rows("certificates").size} 张证书").put("issues", npm.issues())
    }

    /** 模拟脚本返回的页面，由后端测试里的机器人生成。 */
    private val menu = JSONObject(FakeHub::class.java.getResource("/menu.json")!!.readText())
    val presses = CopyOnWriteArrayList<String>()
    var menuError: String? = null
    private var version = 1L

    private fun page(name: String, id: Long) = JSONObject(menu.getJSONObject(name).toString()).put("messageId", id).put("version", ++version)

    /** 第一个来源带上菜单，并有一条能处理的登录提醒。 */
    fun addMenu() {
        sources.first().put("menu", true).put("online", true).put("chatId", "10086")
        val alert = menu.getJSONObject("alert")
        val item = add("ssh", alert.getString("title"), "密钥指纹未登记，请核对", 1)
        item.put("page", page("alert", item.getLong("id")))
    }

    private fun press(body: JSONObject): JSONObject {
        menuError?.let { return error(it) }
        if (body.isNull("data")) return JSONObject().put("page", page("start", 1_800_000_000)).put("toast", JSONObject.NULL)
        val data = body.getString("data")
        presses += data
        val name = when (data.substringBefore(':')) {
            "add" -> "confirm"
            "yes", "ignore", "cancel" -> "done"
            "del" -> "removing"
            "drop" -> "removed"
            "run_backup_a", "run_backup_b" -> "started"
            else -> data.removePrefix("refresh_")
        }
        val id = body.getLong("messageId")
        notices.firstOrNull { it.getLong("id") == id }?.let { it.put("page", it.getJSONObject("page").put("buttons", menu.getJSONObject(name).getJSONArray("buttons"))) }
        return JSONObject().put("page", page(name, id)).put("toast", JSONObject.NULL)
    }

    init {
        addKomari()
        node("东京 02", "JP", "日常", 0, 0.0, 0.0, 0.0, null, online = false)
        node("香港 01", "HK", "日常", 42, 18.0, 0.61, 0.88, 36.0, 8_600_000, 1_990_000)
        node("洛杉矶 01", "US", "落地", 118, 6.0, 0.34, 0.47, 158.0, 2_700_000, 840_000)
        node("法兰克福 01", "DE", "落地", 9, 11.0, 0.52, 0.29, 203.0, 940_000, 310_000)
        node("新加坡 01", "SG", "日常", 76, 9.0, 0.45, 0.38, 62.0, 620_000, 104_000)
        node("首尔 01", "KR", "日常", 31, 14.0, 0.57, 0.42, 48.0, 100_000, 90_000)
        node("伦敦 01", "GB", "落地", 0, 97.0, 0.96, 0.33, null, 0, 0)
        node("圣何塞 01", "US", "落地", 220, 3.0, 0.21, 0.12, 149.0, 30_000, 12_000)
        komari.start()
        source("ssh", "script", "SSH 登录提醒", "ring", "1234567890:abcdefghijklmnopqrstuvwxyzABCDEFGHI", 14)
        source("backup", "script", "备份脚本", "list", "2234567890:abcdefghijklmnopqrstuvwxyzABCDEFGHI", 700)
        source("svc-k1", "komari", "Komari", "ring", null, 3)
        add("backup", "数据库备份完成", "1.2 GB，用时 48 秒", 1560, unread = false)
        add("svc-k1", "洛杉矶 01 恢复在线", "离线 2 分钟", 1500, unread = false)
        add("backup", "流量日报", "昨日共 91 GB", 700, unread = false)
        add("ssh", "SSH 登录提醒", "洛杉矶 01\ndeploy 登录成功\n来源 203.0.113.8", 172)
        add("ssh", "SSH 登录提醒", "香港 01\nroot 登录成功\n来源 203.0.113.8", 14)
        add("svc-k1", "东京 02 离线", "最后在线 21:03", 3, alert = true)
    }

    private fun node(name: String, region: String, group: String, days: Long, cpu: Double, ram: Double, disk: Double, ping: Double?, down: Long = 0, up: Long = 0, online: Boolean = true) {
        val total = 8L shl 30
        val space = 80L shl 30
        nodes += JSONObject().put("id", "n${nodes.size + 1}").put("name", name).put("region", region).put("group", group).put("os", "Debian 13").put("cores", 4)
            .put("online", online).put("lastSeen", now.minusSeconds(if (online) 2 else 190).toString()).put("uptime", days * 86_400 + 7_300)
            .put("cpu", cpu).put("ram", (total * ram).toLong()).put("ramTotal", total).put("disk", (space * disk).toLong()).put("diskTotal", space)
            .put("netIn", down).put("netOut", up).put("ping", ping ?: JSONObject.NULL).put("loss", if (ping == null) JSONObject.NULL else 0)
            .put("trafficUsed", 612L shl 30).put("trafficLimit", 1L shl 40).put("trafficResetAt", now.plus(Duration.ofDays(4)).toString())
    }

    private fun source(id: String, kind: String, name: String, level: String, token: String?, minutesAgo: Long) {
        sources += JSONObject().put("id", id).put("kind", kind).put("name", name).put("level", level).put("forwardTelegram", false).put("nightMute", false)
            .put("token", token ?: JSONObject.NULL).put("lastAt", now.minusSeconds(minutesAgo * 60).toString())
    }

    fun add(source: String, title: String, body: String, minutesAgo: Long, unread: Boolean = true, alert: Boolean = false): JSONObject {
        val from = sources.first { it.getString("id") == source }
        val level = from.getString("level")
        val item = JSONObject().put("id", (notices.maxOfOrNull { it.getLong("id") } ?: 0) + 1).put("sourceId", source).put("sourceName", from.getString("name")).put("kind", from.getString("kind"))
            .put("title", title).put("body", body).put("alert", alert).put("unread", unread).put("createdAt", now.minusSeconds(minutesAgo * 60).toString())
            .put("remind", level != "list").put("silent", level == "silent").put("nightMute", from.getBoolean("nightMute"))
        notices += item
        return item
    }

    private fun outside(method: String, service: String, path: String, body: JSONObject, raw: String, query: (String) -> String?): Any =
        when (services.first { it.getString("id") == service }.getString("kind")) {
            "komari" -> komari.answer(method, path, body, query)
            "npm" -> npm.answer(method, path, body, query)
            "renewlet" -> renewlet.answer(method, path, body, query)
            "mailpit" -> pit.answer(method, path, body, query)
            else -> store.answer(method, path, if (raw.startsWith("[")) JSONArray(raw) else body, query)
        }

    /** 不属于这些接口时返回 null；内容带 error 时表示失败。 */
    fun answer(route: String, body: JSONObject, raw: String, query: (String) -> String?): JSONObject? {
        val (method, path) = route.split(' ')
        if (!Regex("/api/(hub|notices|notice-sources)(/.*)?").matches(path)) return null
        if (missing) return error("Not Found")
        val part = path.split('/')
        val ok = JSONObject().put("success", true)
        return when {
            route == "GET /api/hub/overview" -> items(services.map(::overview)).also { if (encryption != null) it.put("encryption", encryption) }
            route == "POST /api/hub/services/login" -> login(body)
            path.startsWith("/api/hub/services/login/") -> if (body.getString("code") == "123456") entered(JSONObject()) else error("验证码不正确")
            path.startsWith("/api/hub/jobs/") -> JSONObject().put("data", npm.jobs.getValue(part[4]))
            "/files/" in path -> ok
            path.endsWith("/actions") -> items(actions)
            "/api/" in path.substringAfter("/services/", "") -> when (val reply = outside(method, part[4], path.substringAfter("/services/").substringAfter("/api/"), body, raw, query)) {
                is String -> error(reply)
                is JSONObject -> if (reply.has("job")) reply else JSONObject().put("data", reply)
                else -> JSONObject().put("data", reply)
            }
            route == "POST /api/hub/services/test" -> if ("bad" in body.getString("baseUrl")) error("连不上这个地址") else JSONObject().put("nodes", 8)
            route == "POST /api/hub/services" -> if ("bad" in body.getString("baseUrl")) error("连不上这个地址") else
                JSONObject().put("id", "k${services.size + 1}").put("kind", "komari").put("name", body.getString("name")).put("baseUrl", body.getString("baseUrl")).put("hasSecret", body.getString("secret").isNotEmpty()).also { services += it }
            path.startsWith("/api/hub/services/") && method == "PATCH" -> if (oldServer) error("Method Not Allowed") else services.first { it.getString("id") == part[4] }.put("enabled", body.getBoolean("enabled"))
            path.endsWith("/history") -> history(query("hours")!!.toInt())
            path.startsWith("/api/hub/services/") && method == "PUT" -> services.first { it.getString("id") == part[4] }.put("name", body.getString("name")).put("baseUrl", body.getString("baseUrl"))
                .also { if (body.has("secret") && it.getString("kind") == "komari") it.put("method", if (body.getString("secret").isEmpty()) "guest" else "key").put("account", "") }
            path.startsWith("/api/hub/services/") && method == "DELETE" -> ok.also { services.removeIf { it.getString("id") == part[4] } }
            route == "GET /api/notices" -> {
                val all = notices.filter {
                    (query("mails") == "true" || it.isNull("mail")) && (query("unread") != "true" || it.getBoolean("unread")) && (query("alert") != "true" || it.getBoolean("alert")) &&
                        (query("after") == null || it.getLong("id") > query("after")!!.toLong()) && (query("sourceId") == null || it.getString("sourceId") == query("sourceId")) &&
                        (query("keyword") == null || query("keyword")!! in it.getString("title") + it.getString("body"))
                }.sortedByDescending { it.getLong("id") }
                items(all.drop(query("offset")!!.toInt()).take(query("limit")!!.toInt())).put("total", all.size).put("unread", notices.count { it.getBoolean("unread") && it.isNull("mail") })
            }
            route == "POST /api/notices/read" -> {
                val hit = notices.filter { it.getBoolean("unread") && (body.isNull("id") || it.getLong("id") == body.getLong("id")) && (body.isNull("sourceId") || it.getString("sourceId") == body.getString("sourceId")) }
                hit.forEach { it.put("unread", false) }
                JSONObject().put("updated", hit.size)
            }
            path.startsWith("/api/notices/") -> ok.also { notices.removeIf { "${it.getLong("id")}" == part[3] } }
            route == "GET /api/notice-sources" -> items(sources)
            route == "POST /api/notice-sources" -> {
                source("new", "script", body.getString("name"), "ring", "3234567890:abcdefghijklmnopqrstuvwxyzABCDEFGHI", 0)
                sources.last().put("lastAt", JSONObject.NULL)
            }
            path.endsWith("/menu") -> press(body)
            "/menu/" in path -> JSONObject().put("page", JSONObject.NULL)
            // 旧版不认识这个字段，原样返回。
            method == "PATCH" && body.has("enabled") && oldServer -> sources.first { it.getString("id") == part[3] }
            method == "PATCH" -> sources.first { it.getString("id") == part[3] }.also { target -> body.keys().forEach { target.put(it, body.get(it)) } }
            path.endsWith("/token") -> sources.first { it.getString("id") == part[3] }.put("token", "9999999999:abcdefghijklmnopqrstuvwxyzABCDEFGHI")
            path.endsWith("/test") -> ok.also { add(part[3], "测试通知", "通知会这样显示。", 0) }
            method == "DELETE" -> ok.also { sources.removeIf { it.getString("id") == part[3] } }
            else -> error("Not Found")
        }
    }

    /** 有起伏的曲线，中间空出一段表示当时没有数据。 */
    private fun history(hours: Int): JSONObject {
        val end = now.epochSecond
        val start = end - hours * 3600L
        val step = hours * 3600.0 / 120
        val spots = (0 until 120).filter { it !in 70..78 }
        fun at(index: Int) = (start + (index + 0.5) * step).toLong()
        return JSONObject().put("start", start).put("end", end).put("load", JSONArray(spots.map {
            JSONObject().put("t", at(it)).put("cpu", 18 + 12 * sin(it / 9.0) + if (it in 48..56) 32 else 0).put("ram", (4.5 + 0.4 * sin(it / 20.0)) * (1L shl 30))
                .put("disk", 70.0 * (1L shl 30)).put("netIn", (5 + 3 * sin(it / 7.0)) * 1_000_000).put("netOut", (1.6 + sin(it / 5.0)) * 1_000_000)
        })).put("ping", JSONArray(spots.map { JSONObject().put("t", at(it)).put("value", 36 + 6 * sin(it / 4.0)) }))
    }

    private fun items(list: List<JSONObject>) = JSONObject().put("items", JSONArray(list))

    private fun error(text: String) = JSONObject().put("error", text).put("status", if (text == "Not Found") 404 else 502)
}
