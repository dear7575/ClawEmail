package com.norhaven.app

import android.Manifest
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import com.norhaven.app.notify.EXTRA_MAIL
import com.norhaven.app.notify.EXTRA_NOTICE
import com.norhaven.app.notify.EXTRA_PIT
import com.norhaven.app.notify.EXTRA_SERVICE
import com.norhaven.app.notify.Hub
import com.norhaven.app.notify.MailService
import com.norhaven.app.notify.Notifier
import com.norhaven.app.notify.Push
import com.norhaven.app.ui.AppScreen
import com.norhaven.app.ui.ClawTheme
import com.norhaven.app.ui.SystemState
import com.norhaven.app.ui.isDark

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()
    private var theme by mutableStateOf("system")
    private var system by mutableStateOf(SystemState())
    private var shortcut by mutableStateOf<Shortcut?>(null)
    private var leftAt = 0L
    private var prompting = false

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        refreshSystem()
        if (granted) MailService.sync(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Notifier.createChannels(this)
        theme = model.store.theme
        if (savedInstanceState == null) openFrom(intent)
        applySecure()
        setContent {
            val dark = isDark(theme)
            LaunchedEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                val style = if (dark) SystemBarStyle.dark(transparent) else SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(style, style)
            }
            LaunchedEffect(model.session != null) { if (model.session != null) requestNotifications() }
            LaunchedEffect(model.session != null, model.icon, model.shortcuts) { if (model.session != null) Shortcut.publish(this@MainActivity, model.icon, model.shortcuts) else Shortcut.clear(this@MainActivity) }
            // 开了指纹解锁时，解锁后再执行。
            LaunchedEffect(shortcut, model.locked) {
                shortcut?.takeIf { !model.locked }?.let {
                    model.run(it)
                    shortcut = null
                }
            }
            ClawTheme(dark) {
                AppScreen(
                    model = model,
                    system = system,
                    theme = theme,
                    onTheme = {
                        theme = it
                        model.store.theme = it
                    },
                    onUnlock = ::unlock,
                    onFingerprint = ::setFingerprint,
                    onIcon = {
                        model.chooseIcon(it)
                        it.apply(this)
                    },
                    onAllowNotifications = ::openNotificationSettings,
                    onAllowBackground = ::openBatterySettings,
                    onAllowIsland = ::openIslandSettings,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openFrom(intent)
    }

    override fun onStart() {
        super.onStart()
        val away = SystemClock.elapsedRealtime() - leftAt
        if (leftAt > 0 && away > LOCK_AFTER_MS && model.session != null && model.store.fingerprint) model.locked = true
        refreshSystem()
        if (leftAt > 0) model.reload()
        // 在屏幕上时保持连接以便实时刷新，离开后断开。
        Hub.visible = true
        MailService.sync(this)
        Push.sync(this)
        if (model.locked) unlock()
    }

    override fun onStop() {
        leftAt = SystemClock.elapsedRealtime()
        if (!isChangingConfigurations) {
            Hub.visible = false
            MailService.sync(this)
        }
        super.onStop()
    }

    private fun openFrom(intent: Intent) {
        val id = intent.getLongExtra(EXTRA_MAIL, 0)
        if (model.session == null) return
        if (id > 0) model.mail.open(id)
        val notice = intent.getLongExtra(EXTRA_NOTICE, 0)
        if (notice > 0) model.hub.open(notice)
        intent.getStringExtra(EXTRA_SERVICE)?.let { model.openMailpit(it, intent.getStringExtra(EXTRA_PIT).orEmpty()) }
        // 从最近任务回来时系统会带上原来的内容，不重复执行。
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) Shortcut.of(intent)?.let { shortcut = it }
    }

    private fun refreshSystem() {
        system = SystemState(
            notificationsAllowed = NotificationManagerCompat.from(this).areNotificationsEnabled(),
            backgroundAllowed = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
            islandSupported = Build.VERSION.SDK_INT >= 36,
            islandAllowed = Notifier.islandAllowed(this),
            canLock = getSystemService(KeyguardManager::class.java).isDeviceSecure,
        )
    }

    private fun requestNotifications() {
        if (!model.store.notify || NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun openNotificationSettings() {
        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun openIslandSettings() {
        try {
            startActivity(Intent("android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS").putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        } catch (_: ActivityNotFoundException) {
            openNotificationSettings()
        }
    }

    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    // ---------- 指纹解锁 ----------

    private fun unlock() = authenticate("解锁 Norhaven") { model.locked = false }

    /** 开关都要先验证，防止别人拿到手机后直接关掉。 */
    private fun setFingerprint(on: Boolean, done: () -> Unit) = authenticate(if (on) "开启指纹解锁" else "关闭指纹解锁") {
        model.store.fingerprint = on
        applySecure()
        done()
    }

    private fun authenticate(title: String, onSuccess: () -> Unit) {
        // 手机后来取消了锁屏密码时无法验证，直接放行，否则会再也打不开。
        if (!getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            onSuccess()
            return
        }
        // 部分手机用单独页面输入锁屏密码，返回时不能再弹一次。
        if (prompting) return
        prompting = true
        val builder = BiometricPrompt.Builder(this).setTitle(title)
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        builder.build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                prompting = false
                onSuccess()
            }

            override fun onAuthenticationError(code: Int, message: CharSequence?) {
                prompting = false
            }
        })
    }

    /** 开启指纹解锁后，最近任务里不显示内容。 */
    private fun applySecure() {
        if (model.store.fingerprint) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private companion object {
        const val LOCK_AFTER_MS = 60_000L
    }
}
