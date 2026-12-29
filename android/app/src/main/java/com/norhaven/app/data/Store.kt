package com.norhaven.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 本机设置。密码用系统密钥库里的密钥加密，密钥无法导出，也不参与备份。 */
class Store(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("norhaven", Context.MODE_PRIVATE)

    var notify by flag("notify", true)
    var codeOnLockScreen by flag("codeOnLockScreen", true)
    var autoCopy by flag("autoCopy", false)
    var fingerprint by flag("fingerprint", false)

    /** 选用的图标，如 H-dark；1.x 只存了深浅，A 是 2.0 默认的一款。 */
    var icon: String
        get() = prefs.getString("icon", null) ?: if (prefs.getBoolean("lightIcon", false)) "A-light" else "A-dark"
        set(value) = prefs.edit { putString("icon", value) }

    /** 模块的顺序和隐藏了哪些，格式见 ModuleOrder。 */
    var modules: String?
        get() = prefs.getString("modules", null)
        set(value) = prefs.edit { putString("modules", value) }

    /** 邮件模块是在用、停用还是已移除，格式见 MailUse；为 null 时在用。 */
    var mail: String?
        get() = prefs.getString("mail", null)
        set(value) = prefs.edit { putString("mail", value) }

    /** 总览上卡片的顺序和隐藏了哪些，格式与 [modules] 相同；为 null 时跟随模块。 */
    var board: String?
        get() = prefs.getString("board", null)
        set(value) = prefs.edit { putString("board", value) }

    /** 总览上各张卡片显示几条，例如 mail=3,notices=2。 */
    var boardCounts: String?
        get() = prefs.getString("boardCounts", null)
        set(value) = prefs.edit { putString("boardCounts", value) }

    /** 打开 App 时先显示的模块，为 null 时是总览。 */
    var start: String?
        get() = prefs.getString("start", null)
        set(value) = prefs.edit { putString("start", value) }

    /** 为真时与服务器保持连接（有常驻通知），为假时使用系统推送。 */
    var keepConnected by flag("keepConnected", false)

    /** 点按时震动。 */
    var feel by flag("feel", true)

    /** 新验证码显示在状态栏胶囊（岛）上。 */
    var island by flag("island", true)

    /** 系统推送已验证可用。 */
    var pushReady by flag("pushReady", false)

    var pushCheckedAt: Long
        get() = prefs.getLong("pushCheckedAt", 0)
        set(value) = prefs.edit { putLong("pushCheckedAt", value) }

    /** 服务器上登记的设备编号。 */
    var pushId: String?
        get() = prefs.getString("pushId", null)
        set(value) = prefs.edit { putString("pushId", value) }

    fun clearPush() = prefs.edit {
        remove("pushId")
        remove("pushReady")
        remove("pushCheckedAt")
    }

    /** 最近已提醒过的邮件，避免推送和查询重复提醒。 */
    var notified: List<Long>
        get() = prefs.getString("notified", null).orEmpty().split(',').mapNotNull { it.toLongOrNull() }
        set(value) = prefs.edit { putString("notified", value.takeLast(100).joinToString(",")) }

    /** 最近已提醒过的通知，作用与 [notified] 相同。 */
    var notifiedNotices: List<Long>
        get() = prefs.getString("notifiedNotices", null).orEmpty().split(',').mapNotNull { it.toLongOrNull() }
        set(value) = prefs.edit { putString("notifiedNotices", value.takeLast(100).joinToString(",")) }

    /** 已处理过的最大通知编号，-1 表示还没有记录。 */
    var lastNoticeId: Long
        get() = prefs.getLong("lastNoticeId", -1)
        set(value) = prefs.edit { putLong("lastNoticeId", value) }

    /** 最近收到的推送，新的在前；用来判断提醒丢在哪一步。 */
    val pushLog: List<PushRecord>
        get() = prefs.getString("pushLog", null).orEmpty().lines().mapNotNull { line ->
            val part = line.split('|', limit = 3)
            if (part.size == 3) PushRecord(part[0].toLongOrNull() ?: 0, part[1].toLongOrNull() ?: 0, part[2]) else null
        }

    /** [mailId] 为 0 表示不知道是哪封邮件。 */
    fun logPush(mailId: Long, result: String) = synchronized(Store::class.java) {
        val lines = listOf("${System.currentTimeMillis()}|$mailId|$result") + prefs.getString("pushLog", null).orEmpty().lines().filter(String::isNotEmpty)
        prefs.edit { putString("pushLog", lines.take(20).joinToString("\n")) }
    }

    /** system、light 或 dark。 */
    var theme: String
        get() = prefs.getString("theme", null) ?: "system"
        set(value) = prefs.edit { putString("theme", value) }

    /** 已处理过的最大邮件编号，编号更大的才算新邮件；-1 表示还没有记录。 */
    var lastMailId: Long
        get() = prefs.getLong("lastMailId", -1)
        set(value) = prefs.edit { putLong("lastMailId", value) }

    /** 读取已保存的登录信息；密钥失效时返回 null，需要重新登录。 */
    fun session(): Session? {
        val url = prefs.getString("server", null) ?: return null
        val secret = prefs.getString("password", null) ?: return null
        return runCatching { Session(url, decrypt(secret)) }.getOrNull()
    }

    fun saveSession(session: Session) {
        val secret = encrypt(session.password)
        prefs.edit {
            putString("server", session.baseUrl)
            putString("password", secret)
            putLong("lastMailId", -1)
            putLong("lastNoticeId", -1)
            remove("notified")
            remove("notifiedNotices")
            remove("pushLog")
        }
    }

    /** 上次使用的服务器地址，重新登录时预先填好。 */
    fun lastServer(): String = prefs.getString("server", null).orEmpty()

    fun clearSession() = prefs.edit {
        remove("password")
        remove("lastMailId")
        remove("lastNoticeId")
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_LENGTH))
        return String(cipher.doFinal(bytes, IV_LENGTH, bytes.size - IV_LENGTH))
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build()
            )
            generateKey()
        }
    }

    private fun flag(name: String, default: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getBoolean(name, default)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) =
            prefs.edit { putBoolean(name, value) }
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "norhaven-session"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
    }
}

/** 一条推送的接收结果。 */
data class PushRecord(val at: Long, val mailId: Long, val result: String)
