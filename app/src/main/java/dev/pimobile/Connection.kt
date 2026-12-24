package dev.pimobile

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.OkHttpClient
import java.net.Proxy
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

// A private trust store contains only the server certificate. Keep OkHttp's IP/SAN checks.
fun pinnedClient(certificate:String=BuildConfig.CERT): OkHttpClient {
    val cert = CertificateFactory.getInstance("X.509").generateCertificate(
        Base64.decode(certificate, Base64.DEFAULT).inputStream()
    )
    val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
        load(null)
        setCertificateEntry("pi", cert)
    }
    val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
    factory.init(store)
    val manager = factory.trustManagers.single() as X509TrustManager
    val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }
    return OkHttpClient.Builder()
        .sslSocketFactory(tls.socketFactory, manager)
        .connectTimeout(10, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .build()
}

class Vault(context: Context,profile:String="default") {
    private val suffix=if(profile=="default") "" else "-"+profile
    private val alias="pi-mobile"+suffix
    val prefs = context.getSharedPreferences("pi"+suffix, Context.MODE_PRIVATE)
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return gen.generateKey()
    }
    fun clear() {
        prefs.edit().clear().apply()
        runCatching {KeyStore.getInstance("AndroidKeyStore").apply {load(null)}.deleteEntry(alias)}
    }
    fun save(token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val raw = cipher.iv + cipher.doFinal(token.toByteArray())
        prefs.edit().putString("auth", Base64.encodeToString(raw, Base64.NO_WRAP)).apply()
    }
    fun read(): String? = runCatching {
        val raw = Base64.decode(prefs.getString("auth", null) ?: return null, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
        String(cipher.doFinal(raw, 12, raw.size - 12))
    }.getOrNull()
}
