package app.clawemail.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

data class Session(val baseUrl: String, val password: String) {
    val host get() = baseUrl.toHttpUrlOrNull()?.host ?: baseUrl
}

/** 服务器返回的错误，[message] 可直接显示给用户。 */
class ApiException(val code: Int, message: String) : IOException(message)

/**
 * 整理用户输入的服务器地址，只保留协议、域名和端口。
 * 密码随每次请求发送，因此正式版只接受 https。
 */
fun normalizeServer(input: String, allowHttp: Boolean): String? {
    val raw = input.trim().ifEmpty { return null }
    val url = (if ("://" in raw) raw else "https://$raw").toHttpUrlOrNull() ?: return null
    if (!url.isHttps && !allowHttp) return null
    return HttpUrl.Builder().scheme(url.scheme).host(url.host).port(url.port).build().toString().trimEnd('/')
}

class Api(private val session: Session) {

    suspend fun check() {
        call("GET", "/api/mails/stats") {}
    }

    suspend fun mails(
        limit: Int,
        offset: Int = 0,
        unread: Boolean = false,
        keyword: String = "",
        connectionId: String? = null,
        mailbox: String? = null,
        sync: Boolean = false,
    ): MailPage = call("GET", "/api/mails", mapOf(
            "limit" to "$limit",
            "offset" to "$offset",
            "codes" to "true",
            "unread" to if (unread) "true" else null,
            "keyword" to keyword.trim().ifEmpty { null },
            "connectionId" to connectionId,
            "mailbox" to mailbox,
            "sync" to if (sync) "true" else null,
        )) { body -> MailPage(body.getJSONArray("items").mapObjects { it.toMail() }, body.optInt("total")) }

    /** 读取邮件详情，服务器会同时把它标记为已读。 */
    suspend fun mail(id: Long): MailDetail = call("GET", "/api/mails/$id") { body ->
        MailDetail(
            mail = body.toMail(),
            text = body.text("text").orEmpty().trim(),
            html = body.text("html")?.ifBlank { null },
            attachments = body.optJSONArray("attachments")?.mapObjects {
                Attachment(
                    partId = it.getString("provider_part_id"),
                    name = it.text("filename")?.ifBlank { null } ?: "附件",
                    type = it.text("content_type") ?: "application/octet-stream",
                    size = if (it.isNull("size")) null else it.getLong("size"),
                )
            }.orEmpty(),
        )
    }

    suspend fun deleteMail(id: Long) {
        call("DELETE", "/api/mails/$id") {}
    }

    suspend fun reply(id: Long, body: String) {
        call("POST", "/api/reply", body = JSONObject().put("mailId", id).put("body", body)) {}
    }

    suspend fun mailboxes(): List<Mailbox> = call("GET", "/api/mailboxes") { body ->
        body.getJSONArray("items").mapObjects { Mailbox(it.getString("email"), it.text("connection_id"), it.text("display_name")) }
    }

    suspend fun duckAccounts(): List<DuckAccount> = call("GET", "/api/duck/accounts") { body ->
        body.getJSONArray("items").mapObjects { DuckAccount(it.getString("id"), it.getString("label"), it.text("status") != "disabled") }
    }

    suspend fun duckAddresses(accountId: String?, keyword: String, limit: Int, offset: Int): DuckPage =
        call("GET", "/api/duck/addresses", mapOf(
            "accountId" to accountId,
            "keyword" to keyword.trim().ifEmpty { null },
            "limit" to "$limit",
            "offset" to "$offset",
        )) { body -> DuckPage(body.getJSONArray("items").mapObjects { it.toDuckAddress() }, body.optInt("total")) }

    suspend fun createDuckAddress(accountId: String, forwardTo: String?, note: String): DuckAddress {
        val body = JSONObject().put("note", note.trim())
        if (forwardTo != null) body.put("forwardingMailboxEmail", forwardTo)
        return call("POST", "/api/duck/accounts/$accountId/addresses", body = body) { it.toDuckAddress() }
    }

    suspend fun download(mailId: Long, partId: String, target: OutputStream) = onIo {
        val request = request("GET", url("/api/mails/$mailId/attachments") { addPathSegment(partId) })
        execute(slow.newCall(request)).use { it.body.byteStream().copyTo(target) }
        Unit
    }

    /**
     * 与服务器保持连接，直到断开。会阻塞当前线程，调用 [Call.cancel] 可提前结束。
     *
     * [onMail] 收到新邮件或状态变化；参数为在别处被读过的邮件编号，没有则为 null。
     */
    fun listen(onCall: (Call) -> Unit, onOpen: () -> Unit, onMail: (readId: Long?) -> Unit) {
        val call = stream.newCall(request("GET", url("/api/events")))
        onCall(call)
        execute(call).use { response ->
            onOpen()
            val source = response.body.source()
            while (true) {
                val line = source.readUtf8Line() ?: return
                if (!line.startsWith("data:")) continue
                val data = runCatching { JSONObject(line.removePrefix("data:").trim()) }.getOrNull() ?: continue
                val read = data.optString("type") == "mark_read"
                onMail(if (read) data.optJSONObject("data")?.optLong("id")?.takeIf { it > 0 } else null)
            }
        }
    }

    private suspend fun <T> call(
        method: String,
        path: String,
        query: Map<String, String?> = emptyMap(),
        body: JSONObject? = null,
        parse: (JSONObject) -> T,
    ): T = onIo {
        val request = request(method, url(path) { query.forEach { (key, value) -> if (value != null) addQueryParameter(key, value) } }, body)
        execute(slow.newCall(request)).use { response ->
            try {
                parse(JSONObject(response.body.string()))
            } catch (_: JSONException) {
                throw ApiException(response.code, "这个地址返回的不是 ClawEmail 的内容，请检查服务器地址")
            }
        }
    }

    private fun url(path: String, block: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
        (session.baseUrl + path).toHttpUrlOrNull()?.newBuilder()?.apply(block)?.build()
            ?: throw ApiException(0, "服务器地址无效")

    private fun request(method: String, url: HttpUrl, body: JSONObject? = null): Request = Request.Builder()
        .url(url)
        .header("x-admin-password", session.password)
        .method(method, body?.toString()?.toRequestBody(JSON))
        .build()

    private fun execute(call: Call): Response {
        val response = call.execute()
        if (response.isSuccessful) return response
        response.use {
            val detail = runCatching { JSONObject(it.body.string()).opt("error") as? String }.getOrNull()
            throw ApiException(it.code, when {
                it.code == 401 -> "密码不正确"
                it.code == 503 && detail == "backend unavailable" -> "服务器正在启动或暂时不可用，请稍后再试"
                !detail.isNullOrBlank() -> detail
                else -> "服务器返回错误（${it.code}）"
            })
        }
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        // 不跟随跳转，避免把密码带到其他网站。
        private val base = OkHttpClient.Builder()
            .followRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .build()

        // 同步邮箱、生成地址要等上游响应，读取时间放宽。
        private val slow = base.newBuilder().readTimeout(90, TimeUnit.SECONDS).build()

        // 服务器每 50 秒发一次心跳，两次都没收到就视为连接已断。
        private val stream = base.newBuilder().readTimeout(110, TimeUnit.SECONDS).build()

        private suspend fun <T> onIo(block: () -> T): T = try {
            runInterruptible(Dispatchers.IO, block)
        } catch (error: IOException) {
            // 主动取消请求也会抛出网络异常，此时应按取消处理，不能提示连接失败。
            currentCoroutineContext().ensureActive()
            throw error
        }
    }
}

private fun JSONObject.toDuckAddress() = DuckAddress(
    id = getLong("id"),
    address = getString("address"),
    forwardTo = text("forwarding_mailbox_email")?.ifBlank { null },
    note = text("note")?.ifBlank { null },
    at = parseTime(text("created_at"), java.time.ZoneOffset.UTC),
)

/** 把异常转成能看懂的提示。 */
fun Throwable.readable(): String = when (this) {
    is ApiException -> message.orEmpty()
    is java.net.UnknownHostException -> "找不到服务器，请检查地址和网络"
    is java.net.SocketTimeoutException -> "服务器响应超时，请稍后再试"
    is javax.net.ssl.SSLException -> "无法建立安全连接，请检查服务器的 HTTPS 证书"
    is IOException -> "连接不上服务器，请检查网络"
    else -> message ?: "操作失败"
}
