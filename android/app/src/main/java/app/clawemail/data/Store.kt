package app.clawemail.data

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
    private val prefs = context.applicationContext.getSharedPreferences("clawemail", Context.MODE_PRIVATE)

    var notify by flag("notify", true)
    var codeOnLockScreen by flag("codeOnLockScreen", true)
    var autoCopy by flag("autoCopy", false)
    var fingerprint by flag("fingerprint", false)
    var lightIcon by flag("lightIcon", false)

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
        }
    }

    /** 上次使用的服务器地址，重新登录时预先填好。 */
    fun lastServer(): String = prefs.getString("server", null).orEmpty()

    fun clearSession() = prefs.edit {
        remove("password")
        remove("lastMailId")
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
        const val KEY_ALIAS = "clawemail-session"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_LENGTH = 12
    }
}
