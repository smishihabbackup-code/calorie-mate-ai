package com.arish.admin

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.webkit.CookieManager
import com.arish.admin.core.AdminApi
import com.arish.admin.core.Credentials
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class ArishApp : Application() {
    val store by lazy { Store(this) }
    val api by lazy { AdminApi(BuildConfig.SITE, WebViewCookies) { store.credentials } }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "New orders", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    companion object { const val CHANNEL = "orders" }
}

/** One cookie store for both the app's own requests and its web pages, so one sign-in covers both. */
object WebViewCookies : CookieJar {
    override fun loadForRequest(url: HttpUrl): List<Cookie> =
        CookieManager.getInstance().getCookie(url.toString())?.split(";")
            ?.mapNotNull { Cookie.parse(url, it.trim()) }.orEmpty()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val m = CookieManager.getInstance()
        cookies.forEach { m.setCookie(url.toString(), it.toString()) }
    }

    fun clear() = CookieManager.getInstance().removeAllCookies(null)
}

/** Settings. The password is encrypted with a key that never leaves the phone's Keystore. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("arish", Context.MODE_PRIVATE)

    var credentials: Credentials?
        get() {
            val user = prefs.getString("user", null) ?: return null
            val pass = prefs.getString("pass", null) ?: return null
            return runCatching { Credentials(user, decrypt(pass)) }.getOrNull()
        }
        set(v) {
            val e = prefs.edit()
            if (v == null) e.remove("user").remove("pass") else e.putString("user", v.username).putString("pass", encrypt(v.password))
            e.apply()
        }

    var lastSeenOrder: Int
        get() = prefs.getInt("lastOrder", 0)
        set(v) = prefs.edit().putInt("lastOrder", v).apply()

    var notify: Boolean
        get() = prefs.getBoolean("notify", true)
        set(v) = prefs.edit().putBoolean("notify", v).apply()

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
            )
        }.generateKey()
    }

    private fun encrypt(s: String): String {
        val c = Cipher.getInstance(AES).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(s.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(s: String): String {
        val b = Base64.decode(s, Base64.NO_WRAP)
        val c = Cipher.getInstance(AES).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12)) }
        return String(c.doFinal(b, 12, b.size - 12))
    }

    private companion object { const val ALIAS = "arish-admin"; const val AES = "AES/GCM/NoPadding" }
}
