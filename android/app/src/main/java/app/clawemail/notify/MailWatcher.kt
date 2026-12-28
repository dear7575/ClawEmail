package app.clawemail.notify

import android.content.Context
import app.clawemail.data.Api
import app.clawemail.data.Mail
import app.clawemail.data.Session
import app.clawemail.data.Store
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.Instant

/** 找出上次检查之后到达的邮件并提醒。每次连上服务器都会执行，断线期间的邮件不会漏掉。 */
object MailWatcher {
    private const val MAX_SHOWN = 5
    private val mutex = Mutex()

    suspend fun check(context: Context, session: Session) = mutex.withLock {
        val store = Store(context)
        val mails = Api(session).mails(limit = 50).items
        val last = store.lastMailId
        val fresh = selectNew(mails, last, Instant.now())
        store.lastMailId = maxOf(last, mails.maxOfOrNull { it.id } ?: 0)
        if (fresh.isEmpty()) return@withLock
        Notifier.showMails(context, fresh)
        if (store.autoCopy) fresh.lastOrNull { it.code != null }?.code?.let { copyText(context, it, secret = true) }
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
