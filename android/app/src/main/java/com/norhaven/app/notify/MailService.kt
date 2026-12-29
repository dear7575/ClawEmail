package com.norhaven.app.notify

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.widget.Toast
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.norhaven.app.data.Api
import com.norhaven.app.data.ApiException
import com.norhaven.app.data.Session
import com.norhaven.app.data.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val TAG = "Norhaven"

/**
 * 与服务器保持连接。App 打开时用来实时刷新，离开后随即断开；
 * 只有选择“常驻连接”时才留在后台，并按系统要求显示常驻通知。
 */
class MailService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val retryNow = Channel<Unit>(Channel.CONFLATED)
    private val checkNow = Channel<Unit>(Channel.CONFLATED)
    private var worker: Job? = null
    private lateinit var wakeLock: PowerManager.WakeLock

    @Volatile
    private var stream: Call? = null

    @Volatile
    private var network: Network? = null

    /** 换到另一个网络后旧连接不会报错也收不到数据，需要主动重连。 */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val previous = this@MailService.network
            this@MailService.network = network
            if (previous != null && previous != network) stream?.cancel()
            retryNow.trySend(Unit)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "norhaven:mail")
            .apply { setReferenceCounted(false) }
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(networkCallback)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!staysInBackground(Store(this))) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            if (worker?.isActive != true) worker = scope.launch { run() }
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this,
                Notifier.KEEP_ALIVE_ID,
                Notifier.keepAlive(this, Hub.link.value == Link.ONLINE),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } catch (error: IllegalStateException) {
            // 系统在后台重启服务时可能拒绝，之后由定时检查或打开 App 恢复。
            Log.w(TAG, "系统暂不允许后台连接", error)
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker?.isActive != true) worker = scope.launch { run() }
        return START_STICKY
    }

    override fun onDestroy() {
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkCallback)
        scope.cancel()
        stream?.cancel()
        wakeLock.release()
        if (Hub.link.value != Link.DENIED) Hub.link.value = Link.OFF
        super.onDestroy()
    }

    private suspend fun run() {
        val session = Store(this).session()
        if (session == null) {
            stopSelf()
            return
        }
        scope.launch { updateKeepAlive() }
        scope.launch { checkLoop(session) }
        var failures = 0
        while (true) {
            Hub.link.value = Link.CONNECTING
            // 连接期间不让手机休眠，连上之后再放开。
            wakeLock.acquire(TimeUnit.SECONDS.toMillis(60))
            try {
                runInterruptible {
                    Api(session).listen(
                        onCall = { stream = it },
                        onOpen = {
                            failures = 0
                            Hub.link.value = Link.ONLINE
                            checkNow.trySend(Unit)
                        },
                        // 不止一条时交给随后的查询处理。
                        onNoticeRead = { id -> if (id != null) Notifier.cancelNotice(this, id) },
                        onMail = { readId ->
                            wakeLock.acquire(TimeUnit.SECONDS.toMillis(30))
                            Hub.changes.tryEmit(Unit)
                            if (readId != null) Notifier.cancelMail(this, readId) else checkNow.trySend(Unit)
                        },
                    )
                }
            } catch (error: ApiException) {
                if (error.code == 401) {
                    denied()
                    return
                }
                Log.i(TAG, "服务器暂时不可用：${error.code}")
            } catch (error: IOException) {
                Log.i(TAG, "连接已断开：${error.javaClass.simpleName}")
            }
            currentCoroutineContext().ensureActive()
            Hub.link.value = Link.CONNECTING
            val wait = RETRY_SECONDS[failures.coerceAtMost(RETRY_SECONDS.lastIndex)]
            failures++
            // 网络恢复时不必等满时间。
            withTimeoutOrNull(TimeUnit.SECONDS.toMillis(wait)) { retryNow.receive() }
        }
    }

    /** 短时间内到达的多封邮件合并成一次查询。 */
    private suspend fun checkLoop(session: Session) {
        for (ignored in checkNow) {
            delay(300)
            for (attempt in 1..3) {
                if (checkAll(this, session)) break
                delay(attempt * 3000L)
            }
        }
    }

    private suspend fun updateKeepAlive() {
        val manager = getSystemService(NotificationManager::class.java)
        Hub.link.map { it == Link.ONLINE }.distinctUntilChanged().collect {
            if (staysInBackground(Store(this))) manager.notify(Notifier.KEEP_ALIVE_ID, Notifier.keepAlive(this, it))
        }
    }

    private fun denied() {
        Hub.link.value = Link.DENIED
        Notifier.showSignedOut(this)
        stopSelf()
    }

    companion object {
        private val RETRY_SECONDS = longArrayOf(1, 3, 10, 30, 60, 120)
        private const val JOB_ID = 1

        private fun staysInBackground(store: Store) = store.notify && store.keepConnected

        /** 按当前设置和 App 是否在屏幕上，启动或停止连接。 */
        fun sync(context: Context) {
            val store = Store(context)
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val service = Intent(context, MailService::class.java)
            val signedIn = store.session() != null
            val background = signedIn && staysInBackground(store)
            if (!signedIn || !store.notify) scheduler.cancel(JOB_ID)
            else if (scheduler.getPendingJob(JOB_ID) == null) {
                scheduler.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(context, PollJob::class.java))
                        .setPeriodic(TimeUnit.MINUTES.toMillis(15))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true)
                        .build()
                )
            }
            if (!background && !(signedIn && Hub.visible)) {
                context.stopService(service)
                return
            }
            try {
                if (background) ContextCompat.startForegroundService(context, service) else context.startService(service)
            } catch (error: IllegalStateException) {
                Log.w(TAG, "系统暂不允许启动后台连接", error)
            }
        }
    }
}

/** 邮件和通知各查各的，一边失败不影响另一边；都成功时返回真。 */
internal suspend fun checkAll(context: Context, session: Session): Boolean {
    var fine = true
    for (check in listOf(MailWatcher::check, NoticeWatcher::check)) {
        try {
            check(context, session)
        } catch (error: IOException) {
            Log.i(TAG, "查询新消息失败：${error.javaClass.simpleName}")
            fine = false
        }
    }
    return fine
}

/** 兜底：定时查一次新邮件和通知，并检查推送或连接是否正常。 */
class PollJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartJob(params: JobParameters): Boolean {
        if (Hub.link.value == Link.ONLINE || Hub.link.value == Link.DENIED) return false
        val session = Store(this).session() ?: return false
        MailService.sync(this)
        Push.sync(this)
        scope.launch {
            checkAll(this@PollJob, session)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        scope.cancel()
        return false
    }
}

/** 开机或更新 App 后恢复后台连接。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Notifier.createChannels(context)
            MailService.sync(context)
            Push.sync(context)
        }
    }
}

/** 几分钟后把验证码从岛上撤下。 */
class IslandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = 
        Notifier.leaveIsland(context, intent.getLongExtra(EXTRA_MAIL, 0), intent.getBooleanExtra(EXTRA_NOTICE, false))

    companion object {
        private val STAY_MS = TimeUnit.MINUTES.toMillis(5)

        fun schedule(context: Context, mailId: Long, notice: Boolean = false) {
            val intent = Intent(context, IslandReceiver::class.java)
                .setData(Uri.parse("norhaven:island/${if (notice) "notice/" else ""}$mailId")).putExtra(EXTRA_MAIL, mailId).putExtra(EXTRA_NOTICE, notice)
            val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            context.getSystemService(AlarmManager::class.java)
                .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + STAY_MS, pending)
        }
    }
}

/** 通知上的“复制验证码”。 */
class CopyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = intent.getStringExtra(EXTRA_CODE) ?: return
        copyText(context, code, secret = true)
        val notice = intent.getLongExtra(EXTRA_NOTICE, 0)
        if (notice > 0) Notifier.cancelNotice(context, notice) else Notifier.cancelMail(context, intent.getLongExtra(EXTRA_MAIL, 0))
        Toast.makeText(context, "已复制 $code", Toast.LENGTH_SHORT).show()
    }
}
