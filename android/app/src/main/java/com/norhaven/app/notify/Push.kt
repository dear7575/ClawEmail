package com.norhaven.app.notify

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.norhaven.app.data.Api
import com.norhaven.app.data.ApiException
import com.norhaven.app.data.Mail
import com.norhaven.app.data.Notice
import com.norhaven.app.data.toNoticeMail
import com.norhaven.app.data.Session
import com.norhaven.app.data.Store
import com.norhaven.app.data.readable
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONException
import org.json.JSONObject
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.MessagingReceiver
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

private const val TAG = "Norhaven"

/** 系统推送的状态，[error] 不为空时说明不可用的原因。 */
data class PushState(val ready: Boolean = false, val checking: Boolean = false, val error: String? = null)

/** 服务器向这台手机推送时使用的地址和公钥。 */
data class PushTarget(val url: String, val publicKey: String, val auth: String)

/** 推送用不了，[message] 直接显示给用户。 */
private class PushUnavailable(message: String) : IOException(message)

/** 向手机的谷歌服务申请推送地址，结果通过 [Push.onTarget] 或 [Push.onRejected] 返回。 */
interface PushRegistrar {
    fun register(context: Context, serverKey: String)
    fun unregister(context: Context)
}

private object GoogleRegistrar : PushRegistrar {
    override fun register(context: Context, serverKey: String) {
        // 直接使用手机自带的谷歌服务，不需要另外安装推送 App。
        if (context.packageName !in UnifiedPush.getDistributors(context)) {
            Push.onRejected("这台手机没有谷歌服务")
            return
        }
        UnifiedPush.saveDistributor(context, context.packageName)
        UnifiedPush.register(context, vapid = serverKey)
    }

    override fun unregister(context: Context) = UnifiedPush.unregister(context)
}

/**
 * 系统推送：新邮件和通知由谷歌推送服务送达，App 不需要常驻后台。
 *
 * 开启时会让服务器发一条测试消息，手机确实收到才算可用。内容端到端加密，推送服务无法读取。
 */
object Push {
    private val RECHECK_MS = TimeUnit.DAYS.toMillis(1)
    private val RETRY_MS = TimeUnit.HOURS.toMillis(1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    @Volatile
    private var target: CompletableDeferred<PushTarget>? = null

    @Volatile
    private var echo: CompletableDeferred<Unit>? = null

    /** 测试时替换。 */
    internal var registrar: PushRegistrar = GoogleRegistrar
    internal var waitMs = 30_000L

    val state = MutableStateFlow(PushState())

    /** 按当前设置开启推送；已经可用时每天复查一次，[force] 为真时立即重新检查。 */
    fun sync(context: Context, force: Boolean = false): Job {
        val app = context.applicationContext
        return scope.launch {
            mutex.withLock {
                val store = Store(app)
                val session = store.session()
                if (session == null || !store.notify || store.keepConnected) return@withLock
                if (store.pushReady) state.value = PushState(ready = true)
                val age = System.currentTimeMillis() - store.pushCheckedAt
                val due = age !in 0 until if (store.pushReady) RECHECK_MS else RETRY_MS
                // 还不可用时，每次打开 App 都再试一次。
                if (force || due || (!store.pushReady && Hub.visible)) enable(app, store, session)
            }
        }
    }

    /** 关闭推送并通知服务器；[session] 由调用方传入，因为退出登录时本机记录已清除。 */
    fun stop(context: Context, session: Session?): Job {
        val app = context.applicationContext
        return scope.launch {
            mutex.withLock {
                val store = Store(app)
                val id = store.pushId
                store.clearPush()
                state.value = PushState()
                runCatching { registrar.unregister(app) }.onFailure { Log.w(TAG, "注销推送地址失败", it) }
                try {
                    if (session != null && id != null) Api(session).deletePush(id)
                } catch (error: IOException) {
                    // 推送地址已注销，服务器下次发送时会自行移除这台设备。
                    Log.i(TAG, "未能通知服务器关闭推送：${error.javaClass.simpleName}")
                }
            }
        }
    }

    private suspend fun enable(context: Context, store: Store, session: Session) {
        val wasReady = store.pushReady
        if (!wasReady) state.value = PushState(checking = true)
        try {
            val api = Api(session)
            val key = api.pushKey()
            val waiting = CompletableDeferred<PushTarget>().also { target = it }
            try {
                registrar.register(context, key)
            } catch (error: Exception) {
                // 个别手机的系统密钥库会出错，不能因此让 App 崩溃。
                Log.w(TAG, "申请推送地址失败", error)
                throw PushUnavailable("这台手机无法开启系统推送")
            }
            val received = withTimeoutOrNull(waitMs) { waiting.await() } ?: throw PushUnavailable("手机连不上谷歌推送服务")
            connect(store, api, received)
        } catch (error: IOException) {
            Log.i(TAG, "系统推送检查未通过：${error.message}")
            // 之前可用、只是这次网络不通时不改变状态，下次再查。
            if (wasReady && error !is ApiException && error !is PushUnavailable) return
            store.pushReady = false
            store.pushCheckedAt = System.currentTimeMillis()
            state.value = PushState(error = (error as? PushUnavailable)?.message ?: error.readable())
        } finally {
            target = null
            echo = null
        }
    }

    private suspend fun connect(store: Store, api: Api, received: PushTarget) {
        val id = api.savePush(received, "安卓 App · ${Build.MODEL}".take(60))
        val previous = store.pushId
        store.pushId = id
        if (previous != null && previous != id) runCatching { api.deletePush(previous) }
        if (previous != id || !store.pushReady) {
            val waiting = CompletableDeferred<Unit>().also { echo = it }
            api.testPush(id)
            withTimeoutOrNull(waitMs) { waiting.await() } ?: throw PushUnavailable("服务器已发出测试，但手机没有收到")
        }
        markReady(store)
    }

    private fun markReady(store: Store) {
        store.pushReady = true
        store.pushCheckedAt = System.currentTimeMillis()
        state.value = PushState(ready = true)
    }

    // ---------- 谷歌服务的回调 ----------

    fun onTarget(context: Context, received: PushTarget) {
        if (target?.complete(received) == true) return
        // 推送地址偶尔会更换，需要告诉服务器新地址。
        val app = context.applicationContext
        scope.launch {
            mutex.withLock {
                val store = Store(app)
                val session = store.session() ?: return@withLock
                if (store.pushId == null) return@withLock
                try {
                    connect(store, Api(session), received)
                } catch (error: IOException) {
                    Log.i(TAG, "更换推送地址失败，下次检查时重试：${error.javaClass.simpleName}")
                    store.pushCheckedAt = 0
                } finally {
                    echo = null
                }
            }
        }
    }

    fun onRejected(reason: String) {
        target?.completeExceptionally(PushUnavailable(reason))
    }

    /** 处理服务器推来的内容。 */
    fun onContent(context: Context, content: ByteArray): Job? {
        val store = Store(context)
        if (store.session() == null || !store.notify) return null
        val data = try {
            JSONObject(String(content))
        } catch (_: JSONException) {
            return null
        }
        val mail = parseMail(data)
        val notice = parseNotice(data)
        if (mail == null && notice == null) {
            // 测试消息只用来确认能收到，不打扰用户。
            if (echo?.complete(Unit) != true && !store.keepConnected && store.pushId != null) markReady(store)
            return null
        }
        // 邮件模块停用或移除后，新邮件和邮件相关的通知都不提醒。
        if (!MailWatcher.isOn(store) && (mail != null || notice?.kind == "mail")) return null
        val app = context.applicationContext
        app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "norhaven:push").acquire(10_000)
        Hub.changes.tryEmit(Unit)
        return scope.launch { if (mail != null) MailWatcher.pushed(app, mail) else if (notice != null) NoticeWatcher.pushed(app, notice) }
    }

    internal fun parseNotice(data: JSONObject): Notice? {
        val id = data.optLong("noticeId").takeIf { it > 0 } ?: return null
        val source = data.optString("sourceName")
        return Notice(
            id = id,
            sourceId = null,
            source = source,
            kind = data.optString("kind"),
            title = data.optString("title"),
            // 没有正文时服务器会填上来源名称。
            body = data.optString("body").takeIf { it != source }.orEmpty(),
            alert = data.optBoolean("alert"),
            unread = true,
            at = Instant.now(),
            silent = data.optBoolean("silent"),
            nightMute = data.optBoolean("nightMute"),
            mail = data.optJSONObject("mail")?.toNoticeMail(),
        )
    }

    /** 推送内容里已带有验证码、发件人和主题，不用联网查询就能显示。 */
    internal fun parseMail(data: JSONObject): Mail? {
        val id = data.optLong("mailId").takeIf { it > 0 } ?: return null
        return mailOf(id, data.optString("title"), data.optString("body"), if (data.isNull("code")) null else data.optString("code").ifBlank { null })
    }

    /** 服务器写的标题是“验证码 123456 · 发件人”或发件人，正文是主题和收件地址。 */
    internal fun mailOf(id: Long, title: String, body: String, code: String?): Mail {
        val lines = body.split('\n', limit = 2)
        val sender = if (code == null) title else title.removePrefix("验证码 $code · ")
        return Mail(
            id = id,
            connectionId = null,
            mailbox = "",
            sender = sender,
            senderAddress = sender,
            recipient = lines.getOrNull(1).orEmpty().removePrefix("发给 "),
            subject = lines.first(),
            preview = "",
            unread = true,
            at = Instant.now(),
            code = code,
        )
    }
}

/**
 * 接收谷歌服务的回调。
 *
 * 不用推送组件自带的转发服务：它在 5 秒后断开，App 被系统冻结过时，断开可能与下一条推送撞在一起而丢失提醒。
 * 这里直接处理，通知显示之后才告诉系统已处理完，期间 App 不会被冻结。
 */
class PushReceiver : MessagingReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending: PendingResult? = goAsync()
        worker.execute {
            try {
                super.onReceive(context, intent)
            } catch (error: Exception) {
                Log.w(TAG, "处理推送失败", error)
                Store(context).logPush(0, "处理失败：${error.javaClass.simpleName}")
            } finally {
                pending?.finish()
            }
        }
    }

    override fun onNewEndpoint(context: Context, endpoint: PushEndpoint, instance: String) {
        val keys = endpoint.pubKeySet ?: return
        Push.onTarget(context, PushTarget(endpoint.url, keys.pubKey, keys.auth))
    }

    override fun onMessage(context: Context, message: PushMessage, instance: String) {
        // 只接受用本机密钥解开的内容，其他 App 无法伪造通知。
        if (!message.decrypted) {
            Store(context).logPush(0, "收到但无法解密")
            return
        }
        val job = Push.onContent(context, message.content) ?: return
        // 系统最多给 10 秒，留出余量。
        runBlocking { withTimeoutOrNull(8000) { job.join() } }
    }

    override fun onRegistrationFailed(context: Context, reason: FailedReason, instance: String) = Push.onRejected(
        when (reason) {
            FailedReason.NETWORK -> "手机没有联网"
            FailedReason.ACTION_REQUIRED -> "这台手机没有谷歌服务"
            else -> "手机连不上谷歌推送服务"
        }
    )

    override fun onUnregistered(context: Context, instance: String) {
        Store(context).pushReady = false
    }

    private companion object {
        val worker: ExecutorService = Executors.newSingleThreadExecutor()
    }
}
