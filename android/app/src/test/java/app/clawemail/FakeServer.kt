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

/** 按真实接口格式返回示例数据的服务器。 */
class FakeServer(private val now: Instant = Instant.now()) : Dispatcher() {
    val requests = CopyOnWriteArrayList<String>()
    val mails = CopyOnWriteArrayList<JSONObject>()
    val duck = CopyOnWriteArrayList<JSONObject>()
    var password = PASSWORD
    var events = ""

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

    private fun addDuck(address: String, forward: String?, note: String?, minutesAgo: Long): JSONObject {
        val item = JSONObject().put("id", duck.size + 1L).put("address", address)
            .put("forwarding_mailbox_email", forward ?: JSONObject.NULL).put("note", note ?: JSONObject.NULL)
            .put("created_at", now.minus(minutesAgo, ChronoUnit.MINUTES).toString())
        duck += item
        return item
    }

    override fun dispatch(request: RecordedRequest): MockResponse {
        if (delayMs > 0) Thread.sleep(delayMs)
        garbage?.let { return MockResponse.Builder().body(it).build() }
        val path = request.url.encodedPath
        requests += "${request.method} $path${request.url.query?.let { "?$it" }.orEmpty()}"
        if (request.headers["x-admin-password"] != password) return json(JSONObject().put("error", "unauthorized"), 401)
        fun query(name: String) = request.url.queryParameter(name)
        val id = path.substringAfterLast('/').toLongOrNull()
        return when {
            path == "/api/events" -> MockResponse.Builder().addHeader("content-type", "text/event-stream").body(events).build()
            path == "/api/mails/stats" -> json(JSONObject().put("total", mails.size))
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
            path == "/api/mailboxes" -> page(
                listOf("info@mail.example" to "claw-1", "work@mail.example" to "claw-1", "test@pit.example" to "inbucket")
                    .map { JSONObject().put("email", it.first).put("connection_id", it.second) }, 3,
            )
            path == "/api/duck/accounts" -> page(
                listOf("main" to "主账号", "spare" to "备用账号").map { JSONObject().put("id", it.first).put("label", it.second).put("status", "active") }, 2,
            )
            path == "/api/duck/addresses" -> page(duck.sortedByDescending { it.getLong("id") == duck.size.toLong() && duck.size > 5 }, duck.size)
            path.endsWith("/addresses") && request.method == "POST" -> {
                val body = JSONObject(request.body!!.utf8())
                json(addDuck("fresh-pine-owl@duck.com", body.optString("forwardingMailboxEmail").ifEmpty { null }, body.getString("note"), 0), 201)
            }
            else -> json(JSONObject().put("error", "not found"), 404)
        }
    }

    private fun page(items: List<JSONObject>, total: Int) = json(JSONObject().put("items", JSONArray(items)).put("total", total))

    private fun json(body: JSONObject, code: Int = 200) =
        MockResponse.Builder().code(code).addHeader("content-type", "application/json").body(body.toString()).build()

    companion object {
        const val PASSWORD = "unit-test-only"
    }
}
