package com.arish.admin

import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Date
import java.util.Enumeration
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** The JVM has no Android Keystore; this stands in for it in tests only. */
object FakeKeystore {
    var key: SecretKey? = null
    fun install() {
        if (Security.getProvider("AndroidKeyStore") != null) return
        Security.addProvider(object : Provider("AndroidKeyStore", 1.0, "test") {
            init { put("KeyStore.AndroidKeyStore", Ks::class.java.name); put("KeyGenerator.AES", Gen::class.java.name) }
        })
    }
    class Gen : KeyGeneratorSpi() {
        override fun engineInit(r: SecureRandom?) {}
        override fun engineInit(p: AlgorithmParameterSpec?, r: SecureRandom?) {}
        override fun engineInit(n: Int, r: SecureRandom?) {}
        override fun engineGenerateKey(): SecretKey = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES").also { key = it }
    }
    class Ks : KeyStoreSpi() {
        override fun engineGetKey(a: String?, p: CharArray?): Key? = key
        override fun engineLoad(s: InputStream?, p: CharArray?) {}
        override fun engineGetCertificateChain(a: String?): Array<Certificate>? = null
        override fun engineGetCertificate(a: String?): Certificate? = null
        override fun engineGetCreationDate(a: String?): Date? = null
        override fun engineSetKeyEntry(a: String?, k: Key?, p: CharArray?, c: Array<out Certificate>?) {}
        override fun engineSetKeyEntry(a: String?, k: ByteArray?, c: Array<out Certificate>?) {}
        override fun engineSetCertificateEntry(a: String?, c: Certificate?) {}
        override fun engineDeleteEntry(a: String?) {}
        override fun engineAliases(): Enumeration<String> = java.util.Collections.emptyEnumeration()
        override fun engineContainsAlias(a: String?) = key != null
        override fun engineSize() = 0
        override fun engineIsKeyEntry(a: String?) = true
        override fun engineIsCertificateEntry(a: String?) = false
        override fun engineGetCertificateAlias(c: Certificate?): String? = null
        override fun engineStore(s: OutputStream?, p: CharArray?) {}
    }
}
