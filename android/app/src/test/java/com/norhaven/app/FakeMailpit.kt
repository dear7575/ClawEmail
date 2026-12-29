package com.norhaven.app

import com.norhaven.app.data.strings
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/** 示例服务器里的 Mailpit，回应的是服务器整理过的内容。 */
class FakeMailpit(private val now: Instant) {
    val mails = CopyOnWriteArrayList<JSONObject>()
    val requests = CopyOnWriteArrayList<String>()
    val bodies = mutableMapOf<String, JSONObject>()

    /** 不为空时读取失败。 */
    var failure: String? = null

    init {
        add("a1", "云杉笔记", "no-reply@spruce.example", "shop@pit.example", "登录验证码", 2, "640271")
        add("a2", "Sandbox ID", "id@sandbox.example", "dev@pit.example", "Your verification code", 18, "8830")
        add("a3", "物流助手", "express@parcel.example", "shop@pit.example", "您的包裹已到达驿站", 25, files = """[{"id":"2","name":"取件说明.pdf","size":48200}]""")
        add("a4", "周报机器人", "bot@weekly.example", "report@pit.example", "第 52 周运行情况汇总", 1500, unread = false, html = "<p>一切正常</p>")
        add("a5", "GitHub", "noreply@github.example", "dev@pit.example", "镜像构建成功：main", 1700, unread = false)
        repeat(60) { add("old$it", "测试 $it", "t$it@many.example", "load@pit.example", "旧邮件 $it", 9000L + it, unread = false) }
    }

    fun add(id: String, name: String, from: String, to: String, subject: String, minutesAgo: Long, code: String? = null, unread: Boolean = true, files: String = "[]", html: String? = null): JSONObject {
        val mail = JSONObject().put("id", id).put("from", JSONObject().put("name", name).put("address", from)).put("to", JSONArray().put(to)).put("subject", subject)
            .put("preview", "你好").put("at", now.minusSeconds(minutesAgo * 60).toString()).put("unread", unread).put("attachments", JSONArray(files).length()).put("code", code ?: JSONObject.NULL)
            .put("text", "你好，\n\n请在登录页面输入上面的验证码完成验证。\n\n如果这不是你本人的操作，可以忽略这封邮件。").put("html", html ?: JSONObject.NULL).put("files", JSONArray(files))
        mails += mail
        return mail
    }

    private val sorted get() = mails.sortedByDescending { it.getString("at") }
    private fun JSONObject.unread() = getBoolean("unread")
    private fun JSONObject.to() = strings("to")

    val counts get() = JSONObject().put("unread", mails.count { it.unread() }).put("total", mails.size)
    val summary get() = mails.count { it.unread() }.let { if (it > 0) "$it 封未读" else "没有未读" }

    /** 返回文字表示失败。 */
    fun answer(method: String, path: String, body: JSONObject, query: (String) -> String?): Any {
        val route = "$method ${URLDecoder.decode(path, "UTF-8")}"
        requests += route
        bodies[route] = body
        failure?.let { return it }
        return when {
            route == "GET home" -> {
                val since = Instant.parse(query("since"))
                val addresses = sorted.flatMap { it.to() }.distinct().map { address ->
                    val own = sorted.filter { address in it.to() }
                    JSONObject().put("address", address).put("total", own.size).put("unread", own.count { it.unread() }).put("subject", own.first().getString("subject")).put("at", own.first().getString("at"))
                }
                JSONObject().put("total", mails.size).put("unread", mails.count { it.unread() }).put("today", mails.count { Instant.parse(it.getString("at")) >= since }).put("scanned", mails.size)
                    .put("codes", JSONArray(sorted.filter { !it.isNull("code") && it.unread() }.take(5))).put("addresses", JSONArray(addresses))
            }
            route == "GET messages" -> {
                val found = sorted.filter { mail ->
                    (query("filter") != "unread" || mail.unread()) && (query("filter") != "code" || !mail.isNull("code")) &&
                        (query("address") == null || query("address") in mail.to()) && (query("keyword") == null || query("keyword")!! in mail.getString("subject"))
                }
                val start = query("start")?.toInt() ?: 0
                JSONObject().put("items", JSONArray(found.drop(start).take(PAGE))).put("next", if (found.size > start + PAGE) start + PAGE else JSONObject.NULL)
            }
            route.startsWith("GET message/") -> mails.firstOrNull { it.getString("id") == route.substringAfterLast('/') }?.put("unread", false) ?: "这封邮件已经不在 Mailpit 里了"
            route == "POST messages/read" -> JSONObject().also { mails.forEach { it.put("unread", false) } }
            else -> {
                val before = mails.size
                mails.removeIf { body.optBoolean("all") || it.getString("id") in body.strings("ids") || body.optString("address") in it.to() }
                JSONObject().put("deleted", before - mails.size)
            }
        }
    }

    companion object {
        const val PAGE = 50
    }
}
