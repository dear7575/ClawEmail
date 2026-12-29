package app.clawemail

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** 按真实接口格式返回示例数据的服务器。 */
class FakeServer(private val now: Instant = Instant.now()) : Dispatcher() {
    val hub = FakeHub(now)
    val requests = CopyOnWriteArrayList<String>()
    val mails = CopyOnWriteArrayList<JSONObject>()
    val duck = CopyOnWriteArrayList<JSONObject>()
    var password = PASSWORD
    var events = ""

    /** 已登记的推送设备，以及服务器发送测试推送时的行为。 */
    val pushDevices = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
    var pushError: String? = null
    var onPushTest: () -> Unit = {}

    /** 收到的最近一次请求内容，按“方法 路径”记录。 */
    val bodies = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()

    val mailboxes = CopyOnWriteArrayList<JSONObject>()
    val connections = CopyOnWriteArrayList<JSONObject>()
    val accounts = CopyOnWriteArrayList<JSONObject>()
    val passwords = java.util.concurrent.ConcurrentHashMap<Long, String>()
    val devices = CopyOnWriteArrayList<JSONObject>()
    val sync = JSONObject("""{"inboxSyncInterval":"60","logMode":"quiet","reconnectMode":"standard"}""")
    val network = JSONObject("""{"proxyUrl":"","timeoutMs":15000}""")
    val mailpit = JSONObject("""{"baseUrl":"http://mailpit:8025","username":"","hasPassword":false}""")
    val telegram = JSONObject("""{"enabled":true,"chatId":"10086","botTokenPreview":"1234...abcd","hasBotToken":true,"messageFormat":"html","webhookBaseUrl":"https://mail.example","commandsInstalled":false}""")

    /** 指定路径返回的错误内容。 */
    val failures = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()

    /** 模拟响应慢的服务器。 */
    var delayMs = 0L

    /** 不为空时所有请求都返回这段内容，模拟地址填错或返回异常。 */
    var garbage: String? = null

    private val server = MockWebServer().also {
        it.dispatcher = this
        it.start()
    }

    val url get() = server.url("/").toString().trimEnd('/')

    init {
        mailboxes += mailbox("info@mail.example", "claw-1", "root", 2)
        mailboxes += mailbox("info.work@mail.example", "claw-1", "work", 1)
        mailboxes += mailbox("test@pit.example", "inbucket", "pit", null)
        connections += JSONObject("""{"id":"claw-1","connected":true,"hasDashboardCookie":true,"status":"active","label":"主连接","userEmail":"me@163.com","workspaceName":"个人空间","parentMailboxId":"root","rootPrefix":"info","domain":"mail.example","apiKeyPrefix":"ck_12","apiKeySuffix":"9f3e"}""")
        connections += JSONObject("""{"id":"claw-2","connected":false,"hasDashboardCookie":false,"status":"disconnected","label":null,"userEmail":"old@163.com","rootPrefix":"old","domain":"mail.example"}""")
        accounts += JSONObject("""{"id":"main","label":"主账号","status":"active","token_prefix":"abcd","token_suffix":"wxyz","last_error":null}""")
        accounts += JSONObject("""{"id":"spare","label":"备用账号","status":"active","token_prefix":"efgh","token_suffix":"stuv","last_error":"Token 已失效"}""")
        devices += JSONObject().put("id", "old-chrome").put("label", "Windows · Chrome").put("createdAt", now.toString()).put("lastSentAt", now.toString())
        add("云杉笔记 <no-reply@spruce.example>", "登录验证码", 0, code = "640271")
        add("Sandbox ID <id@sandbox.example>", "Your verification code", 6, code = "8830")
        add("GitHub <noreply@github.example>", "PR 已合并：新增系统通知", 29)
        add("物流助手 <express@parcel.example>", "您的包裹已到达驿站，请及时领取", 121)
        add("周报机器人 <bot@weekly.example>", "第 52 周运行情况汇总", 400, unread = false, connection = "inbucket")
        add("账单通知 <bill@bank.example>", "12 月电子账单已生成", 1500, unread = false)
        add("Notion <team@notion.example>", "You have 2 new comments", 1700, unread = false)
        add("GitHub <noreply@github.example>", "镜像构建成功：main", 1900, unread = false, connection = "inbucket")
        add("云杉笔记 <no-reply@spruce.example>", "欢迎加入云杉笔记", 2900, unread = false)
        listOf("maple-river-tide" to "切换邮箱", "quiet-lantern-fox" to "手机号注册", "amber-stone-kite" to null, "velvet-orbit-pine" to "手机接码", "silver-meadow-jay" to "试用")
            .forEachIndexed { index, (name, note) -> addDuck("$name@duck.com", "info@mail.example", note, index * 1500L) }
    }

    fun add(source: String, subject: String, minutesAgo: Long, unread: Boolean = true, code: String? = null, connection: String = "claw-1"): JSONObject {
        val at = now.minus(minutesAgo, ChronoUnit.MINUTES).toString()
        val mail = JSONObject()
            .put("id", mails.size + 1L).put("connection_id", connection).put("mailbox_email", "info@mail.example")
            .put("source", source).put("address", "info@mail.example").put("subject", subject)
            .put("text", "你好，\n\n你正在登录云杉笔记。请在登录页面输入上面的验证码完成验证。\n\n如果这不是你本人的操作，可以忽略这封邮件，你的账号仍然安全。\n\n云杉笔记团队")
            .put("html", JSONObject.NULL).put("read_at", if (unread) JSONObject.NULL else at)
            .put("received_at", at).put("created_at", at).put("verification_code", code ?: JSONObject.NULL)
        mails += mail
        return mail
    }

    fun addDuck(address: String, forward: String?, note: String?, minutesAgo: Long): JSONObject {
        val item = JSONObject().put("id", duck.size + 1L).put("address", address)
            .put("forwarding_mailbox_email", forward ?: JSONObject.NULL).put("note", note ?: JSONObject.NULL)
            .put("created_at", now.minus(minutesAgo, ChronoUnit.MINUTES).toString())
        duck += item
        return item
    }

    private fun mailbox(email: String, connection: String, id: String, level: Int?) = JSONObject()
        .put("id", id).put("connection_id", connection).put("email", email).put("prefix", email.substringBefore('@')).put("status", "active")
        .put("comm_level", level ?: JSONObject.NULL).put("ext_receive_type", if (level == 2) 1 else JSONObject.NULL).put("ext_send_type", if (level == 2) 0 else JSONObject.NULL)

    private fun merge(target: JSONObject, body: JSONObject): MockResponse {
        body.keys().forEach { if (target.has(it)) target.put(it, body.get(it)) }
        return json(target)
    }

    private val success get() = json(JSONObject().put("success", true))

    /** 邮箱、连接和服务器设置的接口；不属于这些时返回 null。 */
    private fun manage(route: String, body: JSONObject, query: (String) -> String?): MockResponse? {
        val part = route.substringAfter(' ').split('/')
        val key = part.getOrNull(3).orEmpty()
        return when (route) {
            "GET /api/connections" -> page(connections, connections.size)
            "GET /api/listeners" -> page(listOf(JSONObject("""{"connectionId":"claw-1","email":"info@mail.example","status":"open","error":null}"""), JSONObject("""{"connectionId":"claw-1","email":"info.work@mail.example","status":"error","error":"登录已过期"}""")), 2)
            "POST /api/connections/send-code" -> success
            "POST /api/connections/verify-code" -> {
                connections += JSONObject("""{"id":"claw-3","connected":true,"hasDashboardCookie":true,"status":"active","userEmail":"${body.getString("email")}"}""")
                json(JSONObject().put("syncedMailboxes", 2))
            }
            "GET /api/listener-settings" -> json(sync)
            "PUT /api/listener-settings" -> merge(sync, body)
            "GET /api/system/network-settings" -> json(network)
            "PUT /api/system/network-settings" -> merge(network, body)
            "GET /api/inbucket/settings" -> json(mailpit)
            "PUT /api/inbucket/settings" -> {
                if (body.has("password")) mailpit.put("hasPassword", true)
                merge(mailpit, body)
            }
            "GET /api/telegram/settings" -> json(telegram)
            "PUT /api/telegram/settings" -> merge(telegram, body)
            "POST /api/telegram/commands/install" -> success.also { telegram.put("commandsInstalled", true) }
            "DELETE /api/telegram/commands" -> success.also { telegram.put("commandsInstalled", false) }
            "POST /api/telegram/send", "POST /api/send", "POST /api/reply" -> success
            "GET /api/push" -> json(JSONObject().put("publicKey", "k".repeat(87)).put("devices", JSONArray(devices)))
            "GET /api/mails/daily" -> json(JSONObject().put("items", JSONArray(((query("days")?.toInt() ?: 14) - 1 downTo 0).map { JSONObject().put("date", java.time.LocalDate.now().minusDays(it.toLong()).toString()).put("count", listOf(4, 9, 0, 14, 6, 21, 11)[it % 7]) })))
            "GET /api/mails/stats" -> json(JSONObject().put("total", mails.size).put("unread", mails.count { it.isNull("read_at") }))
            "GET /api/mails/mailbox-summary" -> page(listOf(JSONObject().put("email", "test@pit.example").put("total", 12).put("unread", 3).put("latest_subject", "第 52 周运行情况汇总")), 1)
            "POST /api/mails/mark-read" -> {
                val unread = mails.filter { it.isNull("read_at") && (query("connectionId") ?: it.getString("connection_id")) == it.getString("connection_id") }
                unread.forEach { it.put("read_at", now.toString()) }
                json(JSONObject().put("updated", unread.size))
            }
            "DELETE /api/mails" -> {
                val count = mails.size
                mails.removeIf { it.getString("connection_id") == (query("connectionId") ?: it.getString("connection_id")) }
                json(JSONObject().put("deleted", count - mails.size).put("failed", 0))
            }
            "GET /api/mailboxes" -> page(mailboxes.filter { query("connectionId") == null || it.getString("connection_id") == query("connectionId") }, mailboxes.size)
            "POST /api/mailboxes" -> json(mailbox("info.${body.getString("suffix")}@mail.example", body.getString("connectionId"), "new", 1).also { mailboxes += it }, 201)
            "POST /api/mailboxes/$key/comm-settings" -> {
                val box = mailboxes.first { it.getString("id") == key }.put("comm_level", body.getInt("commLevel"))
                if (body.has("extReceiveType")) box.put("ext_receive_type", body.getInt("extReceiveType")).put("ext_send_type", body.getInt("extSendType"))
                json(box)
            }
            "DELETE /api/mailboxes/$key" -> success.also { mailboxes.removeIf { it.getString("id") == key } }
            "POST /api/connections/$key/refresh" -> json(JSONObject().put("syncedMailboxes", 2))
            "POST /api/connections/$key/logout" -> success.also { connections.first { it.getString("id") == key }.put("connected", false).put("status", "disconnected") }
            "POST /api/connections/$key/delete" -> success.also { connections.removeIf { it.getString("id") == key } }
            else -> null
        }
    }

    /** Duck 账号和地址的增删改。 */
    private fun manageDuck(method: String, path: String, body: JSONObject): MockResponse? {
        val part = path.split('/')
        val address = duck.firstOrNull { "${it.getLong("id")}" == part.getOrNull(4) }
        return when {
            path == "/api/duck/accounts" && method == "GET" -> page(accounts, accounts.size)
            path == "/api/duck/accounts" -> json(JSONObject().put("id", "added").put("label", body.getString("label")).put("status", "active").also { accounts += it }, 201)
            path.startsWith("/api/duck/accounts/") && part.size == 5 && method == "PATCH" -> json(accounts.first { it.getString("id") == part[4] }.put("last_error", JSONObject.NULL))
            path.startsWith("/api/duck/accounts/") && part.size == 5 && method == "DELETE" -> success.also { accounts.removeIf { it.getString("id") == part[4] } }
            address == null || !path.startsWith("/api/duck/addresses/") -> null
            path.endsWith("/openai-password") && method == "GET" -> json(JSONObject().put("password", passwords[address.getLong("id")].orEmpty()))
            path.endsWith("/openai-password") -> {
                if (body.isNull("password")) passwords.remove(address.getLong("id")) else passwords[address.getLong("id")] = body.getString("password")
                json(address.put("has_openai_password", !body.isNull("password")))
            }
            method == "PATCH" -> json(address.put("forwarding_mailbox_email", body.get("forwardingMailboxEmail")).put("note", body.get("note")))
            method == "DELETE" -> success.also { duck.remove(address) }
            else -> null
        }
    }

    /** 收到过多少请求，还有几个没有回应；界面测试用来等内容读完。 */
    val received = AtomicInteger()
    val pending = AtomicInteger()

    override fun dispatch(request: RecordedRequest): MockResponse {
        received.incrementAndGet()
        pending.incrementAndGet()
        return try {
            answer(request).run { if (LAG > 0) newBuilder().bodyDelay(LAG, TimeUnit.MILLISECONDS).build() else this }
        } finally {
            pending.decrementAndGet()
        }
    }

    private fun answer(request: RecordedRequest): MockResponse {
        if (delayMs + LAG > 0) Thread.sleep(delayMs + Random.nextLong(LAG + 1))
        garbage?.let { return MockResponse.Builder().body(it).build() }
        val path = request.url.encodedPath
        requests += "${request.method} $path${request.url.query?.let { "?$it" }.orEmpty()}"
        if (request.headers["x-admin-password"] != password) return json(JSONObject().put("error", "unauthorized"), 401)
        fun query(name: String) = request.url.queryParameter(name)
        val id = path.substringAfterLast('/').toLongOrNull()
        val route = "${request.method} $path"
        val raw = request.body?.utf8().orEmpty()
        val body = raw.takeIf { it.startsWith("{") }?.let(::JSONObject)
        if (body != null) bodies[route] = body
        failures[route]?.let { return json(it, if (it.has("detail")) 422 else 400) }
        hub.answer(route, body ?: JSONObject(), raw, ::query)?.let { return json(it, it.optInt("status", 200)) }
        (manage(route, body ?: JSONObject(), ::query) ?: manageDuck(request.method, path, body ?: JSONObject()))?.let { return it }
        return when {
            path == "/api/events" -> MockResponse.Builder().addHeader("content-type", "text/event-stream").body(events).build()
            path == "/api/push/subscriptions" -> {
                body!!
                pushDevices["id-" + body.getString("endpoint").substringAfterLast('/')] = body
                json(JSONObject().put("id", "id-" + body.getString("endpoint").substringAfterLast('/')))
            }
            path.startsWith("/api/push/subscriptions/") && request.method == "DELETE" -> {
                pushDevices.remove(path.substringAfterLast('/'))
                devices.removeIf { it.getString("id") == path.substringAfterLast('/') }
                json(JSONObject().put("success", true))
            }
            path.startsWith("/api/push/subscriptions/") && path.endsWith("/test") -> {
                pushError?.let { return json(JSONObject().put("error", it), 502) }
                onPushTest()
                json(JSONObject().put("success", true))
            }
            path == "/api/mails" -> {
                val all = mails.filter {
                    (query("unread") != "true" || it.isNull("read_at")) &&
                        (query("connectionId") == null || it.getString("connection_id") == query("connectionId")) &&
                        (query("keyword") == null || query("keyword")!! in it.getString("subject"))
                }.sortedByDescending { it.getString("received_at") }
                val offset = query("offset")!!.toInt()
                page(all.drop(offset).take(query("limit")!!.toInt()), all.size)
            }
            id != null && path.startsWith("/api/mails/") && request.method == "DELETE" -> {
                mails.removeIf { it.getLong("id") == id }
                json(JSONObject().put("success", true))
            }
            id != null && path.startsWith("/api/mails/") -> {
                val mail = mails.firstOrNull { it.getLong("id") == id } ?: return json(JSONObject().put("error", "mail not found"), 404)
                mail.put("read_at", now.toString())
                json(JSONObject(mail.toString()).put("attachments", JSONArray()))
            }
            path == "/api/duck/addresses" -> page(
                duck.sortedByDescending { it.getString("created_at") }.drop(query("offset")!!.toInt()).take(query("limit")!!.toInt()), duck.size,
            )
            path.endsWith("/addresses") && request.method == "POST" -> {
                body!!
                json(addDuck("fresh-pine-owl@duck.com", body.optString("forwardingMailboxEmail").ifEmpty { null }, body.getString("note"), 0), 201)
            }
            else -> json(JSONObject().put("error", "not found"), 404)
        }
    }

    private fun page(items: List<JSONObject>, total: Int) = json(JSONObject().put("items", JSONArray(items)).put("total", total))

    private fun json(body: JSONObject, code: Int = 200) =
        MockResponse.Builder().code(code).addHeader("content-type", "application/json").body(body.toString()).build()

    companion object {
        /** 每次回应随机等一会儿，内容再等这么久才发出；用来在本机模拟构建机器，回应的先后也会打乱。 */
        private val LAG = System.getenv("TEST_LAG_MS")?.toLongOrNull() ?: 0L
        const val PASSWORD = "unit-test-only"
    }
}
