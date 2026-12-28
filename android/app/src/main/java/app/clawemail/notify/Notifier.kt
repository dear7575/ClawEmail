package app.clawemail.notify

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.clawemail.MainActivity
import app.clawemail.R
import app.clawemail.data.Mail
import app.clawemail.data.Store
import app.clawemail.data.prettyCode
import java.time.Instant

const val EXTRA_MAIL = "mail"
const val EXTRA_CODE = "code"

/** 复制到剪贴板；[secret] 为真时系统预览里不显示内容。 */
fun copyText(context: Context, text: String, secret: Boolean = false) {
    val clip = ClipData.newPlainText("ClawEmail", text)
    if (secret) {
        clip.description.extras = PersistableBundle().apply {
            // 常量自安卓 13 提供，旧系统会忽略。
            @SuppressLint("InlinedApi")
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

object Notifier {
    const val KEEP_ALIVE_ID = 1
    private const val SIGNED_OUT_ID = 2
    private const val SUMMARY_ID = 3
    private const val MAIL_TAG = "mail"
    private const val SAMPLE_MAIL = Int.MAX_VALUE.toLong()
    private const val MAIL = "mail"
    private const val KEEP_ALIVE = "keep-alive"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(MAIL, "新邮件", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "收到新邮件和验证码时提醒"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(KEEP_ALIVE, "保持连接", NotificationManager.IMPORTANCE_MIN).apply {
                description = "系统要求后台连接时显示的常驻通知，可以在这里隐藏"
                setShowBadge(false)
            }
        )
    }

    fun keepAlive(context: Context, online: Boolean): Notification = NotificationCompat.Builder(context, KEEP_ALIVE)
        .setSmallIcon(R.drawable.ic_notify)
        .setContentTitle(if (online) "正在等待新邮件" else "正在连接服务器")
        .setContentIntent(open(context, null))
        .setOngoing(true)
        .setSilent(true)
        .setShowWhen(false)
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
        .build()

    @SuppressLint("MissingPermission")
    fun showMails(context: Context, mails: List<Mail>) {
        val manager = NotificationManagerCompat.from(context)
        if (mails.isEmpty() || !manager.areNotificationsEnabled()) return
        val showCode = Store(context).codeOnLockScreen
        mails.forEach {
            manager.notify(MAIL_TAG, it.id.toInt(), mail(context, it, showCode))
            if (it.code != null && canUseIsland(context)) IslandReceiver.schedule(context, it.id)
        }
        manager.notify(
            SUMMARY_ID,
            NotificationCompat.Builder(context, MAIL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("新邮件")
                .setGroup(MAIL)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setAutoCancel(true)
                .setContentIntent(open(context, null))
                .build()
        )
    }

    fun mail(context: Context, mail: Mail, codeOnLockScreen: Boolean, island: Boolean = canUseIsland(context)): Notification {
        val title = mail.code?.let { "验证码 ${prettyCode(it)}" } ?: mail.sender
        val line = if (mail.code != null) "${mail.sender} · ${mail.subject}" else mail.subject
        val builder = NotificationCompat.Builder(context, MAIL)
            .setSmallIcon(R.drawable.ic_notify)
            .setColor(0xFFC2541F.toInt())
            .setContentTitle(title)
            .setContentText(line)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$line\n发给 ${mail.recipient}"))
            .setWhen(mail.at?.toEpochMilli() ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
            .setGroup(MAIL)
            .setAutoCancel(true)
            .setContentIntent(open(context, mail.id))
        if (codeOnLockScreen) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        } else {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(
                NotificationCompat.Builder(context, MAIL)
                    .setSmallIcon(R.drawable.ic_notify)
                    .setContentTitle(if (mail.code != null) "收到新验证码" else "收到新邮件")
                    .setContentText("解锁后查看")
                    .build()
            )
        }
        if (mail.code != null) {
            if (island) {
                // 安卓 16 的实时通知：状态栏胶囊里直接显示验证码，各品牌的“岛”也使用这个接口。
                builder.setOngoing(true).setRequestPromotedOngoing(true)
                    .setShortCriticalText(if (codeOnLockScreen) prettyCode(mail.code) else "验证码")
            }
            val copy = Intent(context, CopyReceiver::class.java)
                .setData(Uri.parse("clawemail:copy/${mail.id}"))
                .putExtra(EXTRA_CODE, mail.code)
                .putExtra(EXTRA_MAIL, mail.id)
            builder.addAction(
                NotificationCompat.Action.Builder(
                    0,
                    "复制验证码",
                    PendingIntent.getBroadcast(context, 0, copy, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE),
                ).setAuthenticationRequired(!codeOnLockScreen).build()
            )
        }
        return builder.build()
    }

    /** 手机支持并允许在状态栏胶囊（岛）上显示。 */
    fun canUseIsland(context: Context) = Store(context).island && islandAllowed(context)

    fun islandAllowed(context: Context) =
        Build.VERSION.SDK_INT >= 36 && NotificationManagerCompat.from(context).canPostPromotedNotifications()

    /** 验证码过了有效时间，从岛上撤下，保留为普通通知。 */
    fun leaveIsland(context: Context, id: Long) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val shown = manager.activeNotifications.firstOrNull { it.tag == MAIL_TAG && it.id == id.toInt() }?.notification ?: return
        shown.flags = (shown.flags and Notification.FLAG_ONGOING_EVENT.inv()) or Notification.FLAG_ONLY_ALERT_ONCE
        shown.extras.remove(NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING)
        manager.notify(MAIL_TAG, id.toInt(), shown)
    }

    /** 显示一条示例验证码，用来查看通知和岛的效果。 */
    fun showSample(context: Context) = showMails(context, listOf(
        Mail(
            id = SAMPLE_MAIL, connectionId = null, mailbox = "", sender = "ClawEmail", senderAddress = "", recipient = "你的邮箱",
            subject = "这是一条示例验证码", preview = "", unread = true, at = Instant.now(), code = "640271",
        )
    ))

    @SuppressLint("MissingPermission")
    fun showSignedOut(context: Context) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        manager.notify(
            SIGNED_OUT_ID,
            NotificationCompat.Builder(context, MAIL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("需要重新登录")
                .setContentText("服务器密码已更改，登录后才能继续收到通知")
                .setAutoCancel(true)
                .setContentIntent(open(context, null))
                .build()
        )
    }

    /** 系统允许通知，且没有单独关掉“新邮件”这一类。 */
    fun allowed(context: Context): Boolean {
        val manager = NotificationManagerCompat.from(context)
        return manager.areNotificationsEnabled() && manager.getNotificationChannel(MAIL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun isShown(context: Context, id: Long) =
        context.getSystemService(NotificationManager::class.java).activeNotifications.any { it.tag == MAIL_TAG && it.id == id.toInt() }

    /** 收起已经读过的邮件的提醒。 */
    fun cancelRead(context: Context, ids: Set<Long>) {
        val active = context.getSystemService(NotificationManager::class.java).activeNotifications
        active.filter { it.tag == MAIL_TAG && it.id.toLong() in ids }.forEach { cancelMail(context, it.id.toLong()) }
    }

    fun cancelMail(context: Context, id: Long) {
        NotificationManagerCompat.from(context).cancel(MAIL_TAG, id.toInt())
        // 最后一封取消后，把分组标题也收起来。
        val active = context.getSystemService(NotificationManager::class.java).activeNotifications
        if (active.none { it.tag == MAIL_TAG && it.id != id.toInt() }) NotificationManagerCompat.from(context).cancel(SUMMARY_ID)
    }

    fun cancelAll(context: Context) = NotificationManagerCompat.from(context).cancelAll()

    private fun open(context: Context, mailId: Long?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (mailId != null && mailId != SAMPLE_MAIL) intent.setData(Uri.parse("clawemail:mail/$mailId")).putExtra(EXTRA_MAIL, mailId)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
