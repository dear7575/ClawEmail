package com.norhaven.app

import com.norhaven.app.data.objects
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder

/** 示例服务器里的 Renewlet；主页内容由后端代码生成。 */
class FakeRenewlet {
    val home = JSONObject(FakeRenewlet::class.java.getResource("/renewlet.json")!!.readText())
    val requests = mutableListOf<String>()

    /** 不为空时读取失败。 */
    var failure: String? = null
    val bodies = mutableMapOf<String, JSONObject>()
    private var feed = false
    private var public = JSONObject("""{"enabled":false,"showPrices":false,"hideExpired":false,"hideLifetime":true}""")
    private val tokens = mutableListOf(JSONObject("""{"id":"t1","name":"Norhaven","tokenPrefix":"rlt_ab12","own":true}"""))
    val settings = JSONObject(
        """{"defaultCurrency":"CNY","monthlyBudget":"100","exchangeRateProvider":"frankfurter","notificationTimeLocal":"08:00","timezone":"Asia/Shanghai","notificationReminderDays":3,"showExpired":true,
        "enabledChannels":["telegram"],"telegramChatId":"10086","telegramMessageFormat":"plain","dingtalkKeyword":"","dingtalkMessageType":"markdown","dingtalkTitleTemplate":"","dingtalkContentTemplate":""}""",
    )
    val items get() = home.objects("subscriptions")

    fun readonly(reason: String, note: String) = home.put("readonly", reason).put("note", note)

    fun issues() = JSONArray().put(JSONObject("""{"key":"renew-vps","title":"香港 VPS 明天到期","note":"$8，需要手动续费","target":"item/vps","bad":false}"""))

    private fun job(id: String, status: String, items: String, extra: String) =
        JSONObject("""{"id":"$id","scheduledLocalDate":"2026-12-2$id","scheduledLocalTime":"08:00","status":"$status","attempts":1,"lastError":null,"result":{"message":{"title":"续费提醒","content":"香港 VPS 明天到期","items":[$items]},"channels":$extra}}""")

    /** 返回文字表示失败。 */
    fun answer(method: String, path: String, body: JSONObject, query: (String) -> String?): Any {
        val part = path.split('/').map { URLDecoder.decode(it, "UTF-8") }
        val route = "$method ${part.joinToString("/")}"
        requests += route
        bodies[route] = body
        failure?.let { return it }
        return when {
            path == "home" -> home
            path == "settings" -> JSONObject().put("settings", settings.also { all -> if (method == "PUT") body.keys().forEach { if (it != "secretUpdates") all.put(it, body.get(it)) } })
                .put("secretStatus", JSONObject("""{"telegramBotToken":{"configured":true},"dingtalkSecret":{"configured":true}}"""))
            path == "custom-config" -> home.getJSONObject("config").also { all -> body.keys().forEach { all.put(it, body.get(it)) } }
            path == "notifications/overview" -> JSONObject("""{"summary":{"nextCheck":{"scheduledLocalDate":"2026-12-29","scheduledLocalTime":"08:00"},"nextContentBatch":{"scheduledLocalDate":"2026-12-29","scheduledLocalTime":"08:00","items":[{"name":"香港 VPS"}]},"blockers":[]}}""")
            path == "notifications/history" -> {
                val ok = job("8", "sent", """{"name":"香港 VPS"}""", """{"succeeded":["telegram"],"failed":[]}""")
                val bad = job("7", "failed", """{"name":"旧域名"}""", """{"succeeded":[],"failed":[{"channel":"telegram","error":"Unauthorized"}]}""")
                val jobs = listOf(ok, bad).filter { query("status") == "all" || it.getString("status") == query("status") }
                JSONObject().put("jobs", JSONArray(jobs)).put("hasMore", false)
            }
            path == "notifications/run" -> JSONObject("""{"sent":true,"summary":{"succeeded":["telegram"],"failed":[]}}""")
            path == "notifications/test" -> if (body.getString("channel") == "telegram") JSONObject() else "Renewlet：没有填写机器人地址"
            part[0] == "api-tokens" -> when (method) {
                "GET" -> JSONArray(tokens)
                "POST" -> JSONObject().put("plainToken", "rlt_new-token").also { tokens += JSONObject("""{"id":"t2","tokenPrefix":"rlt_cd34","own":false}""").put("name", body.getString("name")) }
                else -> JSONObject().also { tokens.removeIf { it.getString("id") == part[1] } }
            }
            path == "public-status-page" -> {
                if (method == "PATCH") body.keys().forEach { public.put(it, body.get(it)) } else if (method != "GET") public.put("enabled", method == "POST").put("pageUrl", "https://renew.example.com/status/abc")
                JSONObject().put("publicStatusPage", public)
            }
            path == "subscriptions/calendar-feeds" -> JSONObject("""{"calendarFeeds":{"items":[{"id":"f1","subscription":{"id":"vps","name":"香港 VPS","status":"active"}}],"hasMore":false}}""")
            "calendar-feed" in part -> {
                if (method != "GET") feed = method == "POST"
                JSONObject().put("calendarFeed", JSONObject().put("enabled", feed).apply { if (feed) put("feedUrl", "https://renew.example.com/calendar/${if (part.last() == "rotate") "new" else "old"}.ics") })
            }
            path == "subscriptions/export" -> JSONObject().put("subscriptions", JSONArray(items))
            path == "subscriptions" -> JSONObject().put("subscription", body)
            else -> change(method, part, body)
        }
    }

    private fun change(method: String, part: List<String>, body: JSONObject): Any {
        val item = items.firstOrNull { it.getString("id") == part[1] } ?: return "没有找到，可能已被删除"
        if (method == "DELETE") home.put("subscriptions", JSONArray(items.filter { it !== item }))
        else {
            body.keys().forEach { if (!it.startsWith("expected") && it != "mode") item.put(it, body.get(it)) }
            if (part.last() == "renew") item.put("renewTo", "2027-02-28").put("dates", JSONArray(listOf(body.getString("nextBillingDate"))))
        }
        return JSONObject().put("subscription", item)
    }
}
