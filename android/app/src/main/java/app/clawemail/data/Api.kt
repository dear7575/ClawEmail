package app.clawemail.data

import app.clawemail.notify.PushTarget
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
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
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

    suspend fun reply(id: Long, body: String, toAll: Boolean, html: Boolean) {
        call("POST", "/api/reply", body = JSONObject().put("mailId", id).put("body", body).put("toAll", toAll).put("html", html)) {}
    }

    suspend fun mailboxes(): List<Mailbox> = call("GET", "/api/mailboxes") { body ->
        body.getJSONArray("items").mapObjects { it.toMailbox() }.filter { it.status != "deleted" }
    }

    /** 让服务器从 Claw 重新读取这个连接的邮箱。 */
    suspend fun syncMailboxes(connectionId: String) {
        call("GET", "/api/mailboxes", mapOf("sync" to "true", "connectionId" to connectionId)) {}
    }

    suspend fun createMailbox(connectionId: String, suffix: String): Mailbox =
        call("POST", "/api/mailboxes", body = JSONObject().put("connectionId", connectionId).put("suffix", suffix)) { it.toMailbox() }

    suspend fun deleteMailbox(id: String) {
        call("DELETE", "/api/mailboxes/${segment(id)}") {}
    }

    suspend fun saveRules(id: String, level: Int, receiveAll: Boolean, sendAll: Boolean) {
        val body = JSONObject().put("commLevel", level)
        if (level == 2) body.put("extReceiveType", if (receiveAll) 1 else 0).put("extSendType", if (sendAll) 1 else 0)
        call("POST", "/api/mailboxes/${segment(id)}/comm-settings", body = body) {}
    }

    /** 各邮箱的邮件数和最近主题，一次最多 100 个。 */
    suspend fun mailboxSummaries(connectionId: String, emails: List<String>): List<MailboxSummary> = onIo {
        val url = url("/api/mails/mailbox-summary") {
            addQueryParameter("connectionId", connectionId)
            emails.forEach { addQueryParameter("mailbox", it) }
        }
        read(slow, request("GET", url)) { body ->
            body.getJSONArray("items").mapObjects { MailboxSummary(it.getString("email"), it.optInt("total"), it.optInt("unread"), it.text("latest_subject")) }
        }
    }

    // ---------- 写信和批量操作 ----------

    suspend fun send(from: String, to: List<String>, cc: List<String>, bcc: List<String>, subject: String, text: String, html: Boolean) {
        val body = JSONObject().put("from", from).put("to", JSONArray(to)).put("html", html)
        if (cc.isNotEmpty()) body.put("cc", JSONArray(cc))
        if (bcc.isNotEmpty()) body.put("bcc", JSONArray(bcc))
        if (subject.isNotBlank()) body.put("subject", subject.trim())
        if (text.isNotEmpty()) body.put("body", text)
        call("POST", "/api/send", body = body) {}
    }

    /** 返回标记的封数。 */
    suspend fun markRead(keyword: String, connectionId: String?, mailbox: String?): Int =
        call("POST", "/api/mails/mark-read", range(keyword, connectionId, mailbox)) { it.optInt("updated") }

    /** 从邮箱服务器上删除范围内的全部邮件，返回成功和失败的封数。 */
    suspend fun clear(keyword: String, connectionId: String?, mailbox: String?): Pair<Int, Int> =
        call("DELETE", "/api/mails", range(keyword, connectionId, mailbox), client = long) { it.optInt("deleted") to it.optInt("failed") }

    private fun range(keyword: String, connectionId: String?, mailbox: String?) =
        mapOf("keyword" to keyword.trim().ifEmpty { null }, "connectionId" to connectionId, "mailbox" to mailbox)

    /** 最近 [days] 天每天收到几封，最后一天是今天。 */
    suspend fun daily(days: Int): List<DayCount> {
        val offset = ZoneId.systemDefault().rules.getOffset(Instant.now()).totalSeconds / 60
        return call("GET", "/api/mails/daily", mapOf("days" to "$days", "utcOffset" to "$offset")) { body ->
            body.getJSONArray("items").mapObjects { DayCount(LocalDate.parse(it.getString("date")), it.optInt("count")) }
        }
    }

    suspend fun stats(): MailStats {
        val days = daily(14)
        val duck = duckAddresses(null, "", 1, 0).total
        return call("GET", "/api/mails/stats") { MailStats(it.optInt("total"), it.optInt("unread"), duck, days) }
    }

    // ---------- Claw 连接 ----------

    suspend fun connections(): List<Connection> = call("GET", "/api/connections") { body ->
        body.getJSONArray("items").mapObjects { it.toConnection() }.filter { it.id.isNotEmpty() }
    }

    suspend fun listeners(): List<Listener> = call("GET", "/api/listeners") { body ->
        body.getJSONArray("items").mapObjects { Listener(it.text("connectionId"), it.getString("email"), it.text("status").orEmpty(), it.text("error")?.ifBlank { null }) }
    }

    suspend fun sendLoginCode(email: String) {
        call("POST", "/api/connections/send-code", body = JSONObject().put("email", email)) {}
    }

    /** 绑定成功返回同步到的邮箱数。 */
    suspend fun bind(email: String, code: String): Int =
        call("POST", "/api/connections/verify-code", body = JSONObject().put("email", email).put("code", code)) { it.optInt("syncedMailboxes") }

    suspend fun refreshConnection(id: String): Int = call("POST", "/api/connections/${segment(id)}/refresh") { it.optInt("syncedMailboxes") }

    suspend fun disconnect(id: String) {
        call("POST", "/api/connections/${segment(id)}/logout") {}
    }

    suspend fun deleteConnection(id: String) {
        call("POST", "/api/connections/${segment(id)}/delete") {}
    }

    // ---------- 服务器设置 ----------

    suspend fun syncSettings(): SyncSettings = call("GET", "/api/listener-settings", parse = ::syncSettings)

    suspend fun save(value: SyncSettings): SyncSettings = call(
        "PUT", "/api/listener-settings",
        body = JSONObject().put("inboxSyncInterval", value.interval).put("logMode", value.log).put("reconnectMode", value.reconnect), parse = ::syncSettings,
    )

    private fun syncSettings(body: JSONObject) = SyncSettings(body.getString("inboxSyncInterval"), body.getString("logMode"), body.getString("reconnectMode"))

    suspend fun network(): NetworkSettings = call("GET", "/api/system/network-settings", parse = ::network)

    suspend fun save(value: NetworkSettings): NetworkSettings =
        call("PUT", "/api/system/network-settings", body = JSONObject().put("proxyUrl", value.proxy).put("timeoutMs", value.timeoutMs), parse = ::network)

    private fun network(body: JSONObject) = NetworkSettings(body.text("proxyUrl").orEmpty(), body.getInt("timeoutMs"))

    suspend fun mailpit(): MailpitSettings = call("GET", "/api/inbucket/settings", parse = ::mailpit)

    /** [password] 为空时保留原来的密码。 */
    suspend fun saveMailpit(url: String, user: String, password: String): MailpitSettings {
        val body = JSONObject().put("baseUrl", url.trim()).put("username", user.trim())
        if (password.isNotEmpty()) body.put("password", password)
        return call("PUT", "/api/inbucket/settings", body = body, parse = ::mailpit)
    }

    private fun mailpit(body: JSONObject) = MailpitSettings(body.text("baseUrl").orEmpty(), body.text("username").orEmpty(), body.optBoolean("hasPassword"))

    suspend fun telegram(): TelegramSettings = call("GET", "/api/telegram/settings", parse = ::telegram)

    /** [token] 为空时保留原来的 Token。 */
    suspend fun saveTelegram(value: TelegramSettings, token: String): TelegramSettings {
        val body = JSONObject().put("enabled", value.enabled).put("chatId", value.chatId.trim())
            .put("messageFormat", if (value.html) "html" else "plain").put("webhookBaseUrl", value.webhook.trim())
        if (token.isNotBlank()) body.put("botToken", token.trim())
        return call("PUT", "/api/telegram/settings", body = body, parse = ::telegram)
    }

    private fun telegram(body: JSONObject) = TelegramSettings(
        enabled = body.optBoolean("enabled"),
        chatId = body.text("chatId").orEmpty(),
        tokenPreview = body.text("botTokenPreview"),
        hasToken = body.optBoolean("hasBotToken"),
        html = body.text("messageFormat") != "plain",
        webhook = body.text("webhookBaseUrl").orEmpty(),
        commands = body.optBoolean("commandsInstalled"),
    )

    suspend fun setTelegramCommands(on: Boolean) {
        if (on) call("POST", "/api/telegram/commands/install") {} else call("DELETE", "/api/telegram/commands") {}
    }

    suspend fun sendTelegram(text: String) {
        call("POST", "/api/telegram/send", body = JSONObject().put("text", text)) {}
    }

    // ---------- Duck ----------

    suspend fun duckAccounts(): List<DuckAccount> = call("GET", "/api/duck/accounts") { body ->
        body.getJSONArray("items").mapObjects {
            val mask = it.text("token_prefix")?.let { head -> "$head···${it.text("token_suffix") ?: "****"}" }
            DuckAccount(it.getString("id"), it.getString("label"), it.text("status") != "disabled", mask, it.text("last_error")?.ifBlank { null })
        }
    }

    suspend fun addDuckAccount(label: String, token: String) {
        call("POST", "/api/duck/accounts", body = JSONObject().put("label", label.trim()).put("token", token.trim())) {}
    }

    suspend fun updateDuckToken(id: String, token: String) {
        call("PATCH", "/api/duck/accounts/${segment(id)}", body = JSONObject().put("token", token.trim())) {}
    }

    suspend fun deleteDuckAccount(id: String) {
        call("DELETE", "/api/duck/accounts/${segment(id)}") {}
    }

    suspend fun duckPassword(id: Long): String = call("GET", "/api/duck/addresses/$id/openai-password") { it.getString("password") }

    /** 保存目标邮箱、备注和 OpenAI 密码，留空表示清除。 */
    suspend fun saveDuckAddress(id: Long, forwardTo: String?, note: String, password: String): DuckAddress {
        val body = JSONObject().put("forwardingMailboxEmail", forwardTo ?: JSONObject.NULL).put("note", note.trim().ifEmpty { null } ?: JSONObject.NULL)
        call("PATCH", "/api/duck/addresses/$id", body = body) {}
        return call("PATCH", "/api/duck/addresses/$id/openai-password", body = JSONObject().put("password", password.ifEmpty { null } ?: JSONObject.NULL)) { it.toDuckAddress() }
    }

    suspend fun deleteDuckAddress(id: Long) {
        call("DELETE", "/api/duck/addresses/$id") {}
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
        return call("POST", "/api/duck/accounts/${segment(accountId)}/addresses", body = body) { it.toDuckAddress() }
    }

    // ---------- 服务和通知 ----------

    /** 接入的服务和它们的节点。 */
    suspend fun hubOverview(): Overview = call("GET", "/api/hub/overview") { body ->
        Overview(body.getJSONArray("items").mapObjects { it.toHubService() }, if (body.has("encryption")) body.getBoolean("encryption") else null)
    }

    /** 用账号或密钥登录服务；[id] 不为空时重新登录已有的服务。 */
    suspend fun loginService(id: String?, form: LoginForm): LoginReply = call(
        "POST", "/api/hub/services/login",
        body = JSONObject().put("id", id ?: JSONObject.NULL).put("kind", form.kind).put("name", form.name.trim()).put("baseUrl", form.url.trim())
            .put("account", form.account.trim()).put("password", form.password).put("token", form.token.trim())
            .apply { if (form.shareUrl != null) put("shareUrl", form.shareUrl.trim()) },
    ) { it.toLoginReply() }

    suspend fun enterServiceCode(ticket: String, code: String): LoginReply =
        call("POST", "/api/hub/services/login/${segment(ticket)}", body = JSONObject().put("code", code.trim())) { it.toLoginReply() }

    suspend fun serviceActions(id: String): List<ServiceAction> =
        call("GET", "/api/hub/services/${segment(id)}/actions") { body -> body.getJSONArray("items").mapObjects { it.toServiceAction() } }

    /** 调用服务自己的接口，登录信息由服务器带上；[path] 里的名称要先编码，[body] 是 JSON 对象或列表。较慢的操作会等到完成。 */
    suspend fun outside(id: String, method: String, path: String, body: Any? = null, query: Map<String, String?> = emptyMap()): Any? {
        var reply = call(method, "/api/hub/services/${segment(id)}/api/$path", query, body ?: if (method == "PUT" || method == "PATCH") JSONObject() else null) { it }
        while (reply.has("job")) {
            val job = reply.getString("job")
            reply = call("GET", "/api/hub/jobs/${segment(job)}") { it }
        }
        return reply.opt("data")
    }

    /** 验证能否连上，返回读到的节点数。 */
    suspend fun testService(url: String, secret: String): Int = call("POST", "/api/hub/services/test", body = service(url, secret)) { it.getInt("nodes") }

    /** [id] 为空时新建；[secret] 为 null 时保留原来的密钥。 */
    suspend fun saveService(id: String?, name: String, url: String, secret: String?): HubService {
        val body = service(url, secret).put("name", name.trim())
        return if (id == null) call("POST", "/api/hub/services", body = body) { it.toHubService() }
        else call("PUT", "/api/hub/services/${segment(id)}", body = body) { it.toHubService() }
    }

    private fun service(url: String, secret: String?) = JSONObject().put("baseUrl", url.trim()).apply { if (secret != null) put("secret", secret.trim()) }

    /** 停用后服务器不再读取它，也不提醒；旧版服务器没有这个接口。 */
    suspend fun enableService(id: String, on: Boolean): Boolean = try {
        call("PATCH", "/api/hub/services/${segment(id)}", body = JSONObject().put("enabled", on)) { it.optBoolean("enabled", true) == on }
    } catch (error: ApiException) {
        if (error.code == 404 || error.code == 405) false else throw error
    }

    suspend fun deleteService(id: String) {
        call("DELETE", "/api/hub/services/${segment(id)}") {}
    }

    suspend fun nodeHistory(node: Node, hours: Int): NodeHistory =
        call("GET", "/api/hub/services/${segment(node.serviceId)}/nodes/${segment(node.id)}/history", mapOf("hours" to "$hours")) { it.toHistory() }

    /** [after] 只取编号更大的通知，用来补上没推送到的。 */
    suspend fun notices(limit: Int, offset: Int = 0, after: Long? = null, unread: Boolean = false, alert: Boolean = false, sourceId: String? = null, keyword: String = ""): NoticePage =
        call("GET", "/api/notices", mapOf(
            "limit" to "$limit",
            "offset" to "$offset",
            "after" to after?.toString(),
            "unread" to if (unread) "true" else null,
            "alert" to if (alert) "true" else null,
            "sourceId" to sourceId,
            "keyword" to keyword.trim().ifEmpty { null },
        )) { body -> NoticePage(body.getJSONArray("items").mapObjects { it.toNotice() }, body.optInt("total"), body.optInt("unread")) }

    /** 标记已读；两项都为空时表示全部，返回标记的条数。 */
    suspend fun readNotices(id: Long? = null, sourceId: String? = null): Int =
        call("POST", "/api/notices/read", body = JSONObject().put("id", id ?: JSONObject.NULL).put("sourceId", sourceId ?: JSONObject.NULL)) { it.optInt("updated") }

    suspend fun deleteNotice(id: Long) {
        call("DELETE", "/api/notices/$id") {}
    }

    suspend fun noticeSources(): List<NoticeSource> = call("GET", "/api/notice-sources") { body -> body.getJSONArray("items").mapObjects { it.toNoticeSource() } }

    suspend fun addSource(name: String): NoticeSource = call("POST", "/api/notice-sources", body = JSONObject().put("name", name.trim())) { it.toNoticeSource() }

    suspend fun saveSource(value: NoticeSource): NoticeSource = call(
        "PATCH", "/api/notice-sources/${segment(value.id)}",
        body = JSONObject().put("name", value.name).put("level", value.level.value).put("forwardTelegram", value.telegram).put("nightMute", value.nightMute)
            .apply { if (value.chatId != null) put("chatId", value.chatId) },
    ) { it.toNoticeSource() }

    /** 停用后脚本照常能发，但服务器不保存也不提醒。 */
    suspend fun enableSource(id: String, on: Boolean): NoticeSource =
        call("PATCH", "/api/notice-sources/${segment(id)}", body = JSONObject().put("enabled", on)) { it.toNoticeSource() }

    /** 打开脚本的菜单首页。 */
    suspend fun openMenu(id: String): MenuReply = call("POST", "/api/notice-sources/${segment(id)}/menu", body = JSONObject()) { it.toMenuReply() }

    /** 按下页面上的按钮。 */
    suspend fun pressMenu(id: String, messageId: Long, data: String): MenuReply =
        call("POST", "/api/notice-sources/${segment(id)}/menu", body = JSONObject().put("messageId", messageId).put("data", data)) { it.toMenuReply() }

    /** 页面的最新内容，服务器已经不记得时为空。 */
    suspend fun menuPage(id: String, messageId: Long): MenuPage? = call("GET", "/api/notice-sources/${segment(id)}/menu/$messageId") { it.toMenuReply().page }

    suspend fun renewToken(id: String): NoticeSource = call("POST", "/api/notice-sources/${segment(id)}/token") { it.toNoticeSource() }

    suspend fun testSource(id: String) {
        call("POST", "/api/notice-sources/${segment(id)}/test") {}
    }

    suspend fun deleteSource(id: String) {
        call("DELETE", "/api/notice-sources/${segment(id)}") {}
    }

    /** 服务器推送用的公钥，申请推送地址时需要。 */
    suspend fun pushKey(): String = call("GET", "/api/push") { it.getString("publicKey") }

    suspend fun pushDevices(): List<PushDevice> = call("GET", "/api/push") { body ->
        body.getJSONArray("devices").mapObjects {
            PushDevice(it.getString("id"), it.getString("label"), parseTime(it.text("createdAt"), ZoneOffset.UTC), parseTime(it.text("lastSentAt"), ZoneOffset.UTC))
        }
    }

    /** 登记这台手机，返回设备编号。 */
    suspend fun savePush(target: PushTarget, label: String): String {
        val keys = JSONObject().put("p256dh", target.publicKey).put("auth", target.auth)
        val body = JSONObject().put("endpoint", target.url).put("keys", keys).put("label", label)
        return call("POST", "/api/push/subscriptions", body = body) { it.getString("id") }
    }

    suspend fun deletePush(id: String) {
        call("DELETE", "/api/push/subscriptions/$id") {}
    }

    /** 让服务器立即推送一条测试消息；服务器连不上推送服务时会抛出带原因的异常。 */
    suspend fun testPush(id: String) {
        call("POST", "/api/push/subscriptions/$id/test", body = JSONObject()) {}
    }

    suspend fun download(mailId: Long, partId: String, target: OutputStream) = onIo {
        val request = request("GET", url("/api/mails/$mailId/attachments") { addPathSegment(partId) })
        execute(slow.newCall(request)).use { it.body.byteStream().copyTo(target) }
        Unit
    }

    /**
     * 与服务器保持连接，直到断开。会阻塞当前线程，调用 [Call.cancel] 可提前结束。
     *
     * [onMail] 收到新邮件、新通知或状态变化；参数为在别处被读过的邮件编号，没有则为 null。
     * [onNoticeRead] 通知在别处被读过；参数为 null 表示不止一条。
     */
    fun listen(onCall: (Call) -> Unit, onOpen: () -> Unit, onNoticeRead: (id: Long?) -> Unit = {}, onMail: (readId: Long?) -> Unit) {
        val call = stream.newCall(request("GET", url("/api/events")))
        onCall(call)
        execute(call).use { response ->
            onOpen()
            val source = response.body.source()
            while (true) {
                val line = source.readUtf8Line() ?: return
                if (!line.startsWith("data:")) continue
                val data = runCatching { JSONObject(line.removePrefix("data:").trim()) }.getOrNull() ?: continue
                val type = data.optString("type")
                if (type == "notice_read") onNoticeRead(data.optJSONObject("data")?.optLong("noticeId")?.takeIf { it > 0 })
                onMail(if (type == "mark_read") data.optJSONObject("data")?.optLong("id")?.takeIf { it > 0 } else null)
            }
        }
    }

    private suspend fun <T> call(
        method: String,
        path: String,
        query: Map<String, String?> = emptyMap(),
        body: Any? = null,
        client: OkHttpClient = slow,
        parse: (JSONObject) -> T,
    ): T = onIo {
        read(client, request(method, url(path) { query.forEach { (key, value) -> if (value != null) addQueryParameter(key, value) } }, body), parse)
    }

    private fun <T> read(client: OkHttpClient, request: Request, parse: (JSONObject) -> T): T = execute(client.newCall(request)).use { response ->
        try {
            parse(JSONObject(response.body.string()))
        } catch (_: JSONException) {
            throw ApiException(response.code, "这个地址返回的不是邮件服务器的内容，请检查服务器地址")
        }
    }

    private fun url(path: String, block: HttpUrl.Builder.() -> Unit = {}): HttpUrl =
        (session.baseUrl + path).toHttpUrlOrNull()?.newBuilder()?.apply(block)?.build()
            ?: throw ApiException(0, "服务器地址无效")

    private fun request(method: String, url: HttpUrl, body: Any? = null): Request = Request.Builder()
        .url(url)
        .header("x-admin-password", session.password)
        .method(method, (body ?: if (method == "POST") JSONObject() else null)?.toString()?.toRequestBody(JSON))
        .build()

    private fun execute(call: Call): Response {
        val response = call.execute()
        if (response.isSuccessful) return response
        response.use {
            val body = runCatching { JSONObject(it.body.string()) }.getOrNull()
            val detail = body?.opt("error") as? String
            throw ApiException(it.code, when {
                it.code == 401 -> "密码不正确"
                it.code == 503 && detail == "backend unavailable" -> "服务器正在启动或暂时不可用，请稍后再试"
                it.code == 422 || detail == "invalid input" -> invalid((body?.optJSONArray("detail") ?: body?.optJSONArray("details"))?.optJSONObject(0))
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

        // 清空邮件要逐封从邮箱服务器删除，可能需要几分钟。
        private val long = base.newBuilder().readTimeout(10, TimeUnit.MINUTES).build()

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

/** 服务器校验没有通过的那一项；没有中文说明时按字段给出提示。 */
private fun invalid(detail: JSONObject?): String {
    val message = detail?.optString("msg").orEmpty().removePrefix("Value error, ")
    if (message.any { it.code > 0x2E80 }) return message
    val field = detail?.optJSONArray("loc")?.let { loc -> (0 until loc.length()).map { loc.optString(it) } }.orEmpty()
    return when {
        "proxyUrl" in field -> "代理地址格式不正确，要以 http:// 或 https:// 开头"
        "baseUrl" in field || "webhookBaseUrl" in field -> "地址格式不正确，要以 http:// 或 https:// 开头"
        field.any { it == "to" || it == "cc" || it == "bcc" } -> "收件地址格式不正确"
        "token" in field || "botToken" in field -> "Token 格式不正确"
        else -> "填写的内容不符合要求，请检查后重试"
    }
}

private fun JSONObject.toMailbox() = Mailbox(
    email = getString("email"),
    connectionId = text("connection_id"),
    name = text("display_name"),
    id = text("id").orEmpty(),
    status = text("status")?.ifBlank { null } ?: "active",
    level = if (isNull("comm_level")) null else optInt("comm_level"),
    receiveAll = if (isNull("ext_receive_type")) null else optInt("ext_receive_type") == 1,
    sendAll = if (isNull("ext_send_type")) null else optInt("ext_send_type") == 1,
)

private fun JSONObject.toConnection() = Connection(
    id = text("id").orEmpty(),
    name = listOf("label", "userEmail", "workspaceName").firstNotNullOfOrNull { text(it)?.ifBlank { null } } ?: "未命名连接",
    workspace = (text("workspaceName") ?: text("workspaceId"))?.ifBlank { null },
    account = text("userEmail")?.ifBlank { null },
    rootPrefix = text("rootPrefix")?.ifBlank { null },
    domain = text("domain")?.ifBlank { null },
    rootMailboxId = text("parentMailboxId"),
    apiKey = text("apiKeyPrefix")?.let { "$it···${text("apiKeySuffix").orEmpty()}" },
    online = optBoolean("connected"),
    disconnected = text("status") == "disconnected",
    manageable = optBoolean("hasDashboardCookie"),
)

private fun JSONObject.toDuckAddress() = DuckAddress(
    id = getLong("id"),
    address = getString("address"),
    forwardTo = text("forwarding_mailbox_email")?.ifBlank { null },
    note = text("note")?.ifBlank { null },
    at = parseTime(text("created_at"), ZoneOffset.UTC),
    hasPassword = optBoolean("has_openai_password"),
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

/** 编码网址路径里的一段。 */
fun segment(id: String): String = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
