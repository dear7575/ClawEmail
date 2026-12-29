package com.norhaven.app.notify

import android.content.Context
import com.norhaven.app.MailUse
import com.norhaven.app.data.Api
import com.norhaven.app.data.Mail
import com.norhaven.app.data.Session
import com.norhaven.app.data.Store
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 找出上次检查之后到达的邮件并提醒。每次连上服务器都会执行，断线期间的邮件不会漏掉。 */
object MailWatcher {
    private const val MAX_SHOWN = 5
    private val mutex = Mutex()

    suspend fun check(context: Context, session: Session) {
        if (!isOn(Store(context))) return
        // 联网查询不占用锁，否则网络慢时会拖住刚推送来的提醒。
        val mails = Api(session).mails(limit = 50).items
        mutex.withLock {
            val store = Store(context)
            val last = store.lastMailId
            val fresh = selectNew(mails, last, Instant.now())
            // 查询期间可能刚停用。
            if (!isOn(store)) return@withLock
            store.lastMailId = maxOf(last, mails.maxOfOrNull { it.id } ?: 0)
            // 在网页上读过的邮件，手机上的提醒也一起收起。
            Notifier.cancelRead(context, mails.filter { !it.unread }.mapTo(HashSet()) { it.id })
            show(context, store, fresh)
        }
    }

    /** 停用或移除邮件模块后，不读取也不提醒。 */
    fun isOn(store: Store) = MailUse.of(store.mail) == MailUse.ON

    /** 系统推送送来的邮件；与查询共用提醒记录，同一封只提醒一次。 */
    suspend fun pushed(context: Context, mail: Mail) {
        val store = Store(context)
        val fresh = mutex.withLock { show(context, store, listOf(mail)) }
        val result = when {
            !Notifier.allowed(context) -> "收到，但系统不允许通知"
            !fresh -> "收到，之前已提醒过"
            else -> {
                // 系统登记通知需要一点时间。
                delay(400)
                if (Notifier.isShown(context, mail.id)) "已显示" else "收到，但系统没有显示"
            }
        }
        store.logPush(mail.id, result)
    }

    /** 返回是否有需要提醒的新邮件。 */
    private fun show(context: Context, store: Store, mails: List<Mail>): Boolean {
        if (!store.notify) return false
        val known = store.notified
        val fresh = mails.filter { it.id !in known }
        if (fresh.isEmpty()) return false
        store.notified = known + fresh.map { it.id }
        Notifier.showMails(context, fresh)
        if (store.autoCopy) fresh.lastOrNull { it.code != null }?.code?.let { copyText(context, it, secret = true) }
        return true
    }

    /** 首次登录不提醒已有邮件；刚接入邮箱时同步进来的旧邮件也不提醒。按到达先后返回，最多 [MAX_SHOWN] 封。 */
    fun selectNew(mails: List<Mail>, lastId: Long, now: Instant): List<Mail> {
        if (lastId < 0) return emptyList()
        val since = now.minus(Duration.ofDays(1))
        return mails
            .filter { it.id > lastId && it.unread && (it.at == null || it.at.isAfter(since)) }
            .sortedBy { it.at ?: now }
            .takeLast(MAX_SHOWN)
    }
}
