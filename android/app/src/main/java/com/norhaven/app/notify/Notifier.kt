package com.norhaven.app.notify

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
import com.norhaven.app.MainActivity
import com.norhaven.app.AppIcon
import com.norhaven.app.data.Mail
import com.norhaven.app.data.Notice
import com.norhaven.app.data.Store
import com.norhaven.app.data.isNight
import com.norhaven.app.data.prettyCode
import java.time.Instant
import java.time.LocalTime

const val EXTRA_MAIL = "mail"
const val EXTRA_CODE = "code"
const val EXTRA_NOTICE = "notice"

/** Mailpit 的邮件：在哪个服务里，以及它的编号。 */
const val EXTRA_SERVICE = "service"
const val EXTRA_PIT = "pit"

/** 复制到剪贴板；[secret] 为真时系统预览里不显示内容。 */
fun copyText(context: Context, text: String, secret: Boolean = false) {
    val clip = ClipData.newPlainText("Norhaven", text)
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
    private const val NOTICE_SUMMARY_ID = 4
    private const val MAIL_TAG = "mail"
    private const val NOTICE_TAG = "notice"
    private const val SAMPLE_MAIL = Int.MAX_VALUE.toLong()
    private const val MAIL = "mail"
    private const val ALERT = "alert"
    private const val NOTICE = "notice"
    private const val QUIET = "notice-quiet"
    private const val KEEP_ALIVE = "keep-alive"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(MAIL, "新邮件", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "收到新邮件和验证码时提醒"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(ALERT, "告警", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "节点离线、服务连不上等需要尽快处理的情况"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(NOTICE, "普通通知", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "脚本和其他软件发来的通知"
            }
        )
        manager.createNotificationChannel(
            NotificationChannel(QUIET, "静音通知", NotificationManager.IMPORTANCE_LOW).apply {
                description = "设为静音的来源，以及夜间静音时收到的通知"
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
        .setSmallIcon(icon(context))
        .setContentTitle(if (online) "正在等待新消息" else "正在连接服务器")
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
                .setSmallIcon(icon(context))
                .setContentTitle("新邮件")
                .setGroup(MAIL)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setAutoCancel(true)
                .setContentIntent(open(context, null))
                .build()
        )
    }

    /** [from] 不为空时是 Mailpit 的邮件，提醒方式跟着它的来源，编号用通知的编号。 */
    fun mail(context: Context, mail: Mail, codeOnLockScreen: Boolean, island: Boolean = canUseIsland(context), from: Notice? = null): Notification {
        val title = mail.code?.let { "验证码 ${prettyCode(it)}" } ?: mail.sender
        val line = if (mail.code != null) "${mail.sender} · ${mail.subject}" else mail.subject
        val channel = if (from == null) MAIL else channelOf(from)
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(icon(context))
            .setColor(0xFFC2541F.toInt())
            .setContentTitle(title)
            .setContentText(line)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$line\n发给 ${mail.recipient}"))
            .setWhen(mail.at?.toEpochMilli() ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setPriority(if (channel == QUIET) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
            .setGroup(if (from == null) MAIL else NOTICE)
            .setAutoCancel(true)
            .setSubText(from?.source)
            .setContentIntent(if (from == null) open(context, mail.id) else openPit(context, from))
        if (codeOnLockScreen) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        } else {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(
                NotificationCompat.Builder(context, channel)
                    .setSmallIcon(icon(context))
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
                .setData(Uri.parse("norhaven:copy/${if (from == null) "" else "notice/"}${mail.id}"))
                .putExtra(EXTRA_CODE, mail.code)
                .putExtra(if (from == null) EXTRA_MAIL else EXTRA_NOTICE, mail.id)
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

    @SuppressLint("MissingPermission")
    fun showNotices(context: Context, notices: List<Notice>) {
        val manager = NotificationManagerCompat.from(context)
        if (notices.isEmpty() || !manager.areNotificationsEnabled()) return
        notices.forEach {
            manager.notify(NOTICE_TAG, it.id.toInt(), notice(context, it))
            if (it.mail?.code != null && canUseIsland(context)) IslandReceiver.schedule(context, it.id, notice = true)
        }
        manager.notify(
            NOTICE_SUMMARY_ID,
            NotificationCompat.Builder(context, QUIET)
                .setSmallIcon(icon(context))
                .setContentTitle("新通知")
                .setGroup(NOTICE)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setAutoCancel(true)
                .setContentIntent(open(context, null))
                .build()
        )
    }

    /** 静音的来源不响；夜间静音按手机当地时间判断，告警除外。 */
    fun channelOf(notice: Notice, hour: Int = LocalTime.now().hour) = when {
        notice.silent -> QUIET
        notice.alert -> ALERT
        notice.nightMute && isNight(hour) -> QUIET
        notice.mail != null -> MAIL
        else -> NOTICE
    }

    fun notice(context: Context, notice: Notice): Notification {
        if (!notice.mail?.id.isNullOrEmpty()) return mail(context, Push.mailOf(notice.id, notice.title, notice.body, notice.mail.code).copy(at = notice.at), Store(context).codeOnLockScreen, from = notice)
        val channel = channelOf(notice)
        return NotificationCompat.Builder(context, channel)
            .setSmallIcon(icon(context))
            .setColor(if (notice.alert) 0xFFDC3F3A.toInt() else 0xFFC2541F.toInt())
            .setContentTitle(notice.title)
            .setContentText(notice.body.ifEmpty { notice.source })
            .setStyle(NotificationCompat.BigTextStyle().bigText(notice.body.ifEmpty { notice.source }))
            .setSubText(notice.source.takeIf { it != notice.title })
            .setWhen(notice.at?.toEpochMilli() ?: System.currentTimeMillis())
            .setShowWhen(true)
            .setPriority(if (channel == QUIET) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_HIGH)
            .setGroup(NOTICE)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(if (notice.mail != null) openPit(context, notice) else open(context, noticeId = notice.id))
            .build()
    }

    /** 通知栏图标，与选用的桌面图标是同一款。 */
    private fun icon(context: Context) = AppIcon.of(Store(context).icon).logo.notify

    /** 手机支持并允许在状态栏胶囊（岛）上显示。 */
    fun canUseIsland(context: Context) = Store(context).island && islandAllowed(context)

    fun islandAllowed(context: Context) =
        Build.VERSION.SDK_INT >= 36 && NotificationManagerCompat.from(context).canPostPromotedNotifications()

    /** 验证码过了有效时间，从岛上撤下，保留为普通通知。 */
    fun leaveIsland(context: Context, id: Long, notice: Boolean = false) {
        val tag = if (notice) NOTICE_TAG else MAIL_TAG
        val manager = context.getSystemService(NotificationManager::class.java)
        val shown = manager.activeNotifications.firstOrNull { it.tag == tag && it.id == id.toInt() }?.notification ?: return
        shown.flags = (shown.flags and Notification.FLAG_ONGOING_EVENT.inv()) or Notification.FLAG_ONLY_ALERT_ONCE
        shown.extras.remove(NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING)
        manager.notify(tag, id.toInt(), shown)
    }

    /** 显示一条示例验证码，用来查看通知和岛的效果。 */
    fun showSample(context: Context) = showMails(context, listOf(
        Mail(
            id = SAMPLE_MAIL, connectionId = null, mailbox = "", sender = "Norhaven", senderAddress = "", recipient = "你的邮箱",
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
                .setSmallIcon(icon(context))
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

    fun noticesAllowed(context: Context, notice: Notice): Boolean {
        val manager = NotificationManagerCompat.from(context)
        return manager.areNotificationsEnabled() && manager.getNotificationChannel(channelOf(notice))?.importance != NotificationManager.IMPORTANCE_NONE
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

    fun cancelMails(context: Context) = clear(context, MAIL_TAG, SUMMARY_ID)

    /** 还留在通知栏里的通知编号。 */
    fun activeNotices(context: Context): Set<Long> =
        context.getSystemService(NotificationManager::class.java).activeNotifications.filter { it.tag == NOTICE_TAG }.mapTo(HashSet()) { it.id.toLong() }

    fun cancelNotice(context: Context, id: Long) {
        NotificationManagerCompat.from(context).cancel(NOTICE_TAG, id.toInt())
        if (activeNotices(context).none { it != id }) NotificationManagerCompat.from(context).cancel(NOTICE_SUMMARY_ID)
    }

    fun cancelNotices(context: Context) = clear(context, NOTICE_TAG, NOTICE_SUMMARY_ID)

    private fun clear(context: Context, tag: String, summary: Int) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.tag == tag }.forEach { manager.cancel(tag, it.id) }
        manager.cancel(summary)
    }

    fun cancelAll(context: Context) = NotificationManagerCompat.from(context).cancelAll()

    private fun openPit(context: Context, notice: Notice): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).setData(Uri.parse("norhaven:pit/${notice.id}"))
            .putExtra(EXTRA_SERVICE, notice.mail?.serviceId).putExtra(EXTRA_PIT, notice.mail?.id)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun open(context: Context, mailId: Long? = null, noticeId: Long? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (mailId != null && mailId != SAMPLE_MAIL) intent.setData(Uri.parse("norhaven:mail/$mailId")).putExtra(EXTRA_MAIL, mailId)
        if (noticeId != null) intent.setData(Uri.parse("norhaven:notice/$noticeId")).putExtra(EXTRA_NOTICE, noticeId)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
