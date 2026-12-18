package com.hayeco.flipspaces.platform.helper

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.shell.SelfSignedCert
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Unreleased (built-in shell helper): Pocket XR's ADB key, the one Wireless debugging is paired with. An RSA 2048 key
 * (ADB's own kind) and a self-signed certificate for TLS ([SelfSignedCert]). The private key is kept encrypted with an
 * AES key that never leaves Android's Keystore, in no-backup storage, so it is not copied to another phone.
 */
internal object AdbKeys {
    private const val TAG = "FlipSpaces/ShellHelper"
    private const val WRAP_ALIAS = "pocketxr_adb_key_wrap"
    private const val DIR = "adb"
    private const val KEY_FILE = "key.enc"
    private const val CERT_FILE = "cert.der"
    private const val GCM_IV = 12
    private const val GCM_TAG_BITS = 128

    @Volatile private var cached: Pair<PrivateKey, Certificate>? = null

    private fun dir(context: Context) = File(context.noBackupFilesDir, DIR)

    fun exists(context: Context): Boolean =
        File(dir(context), KEY_FILE).isFile && File(dir(context), CERT_FILE).isFile

    /** The key and certificate, made on first use. */
    @Synchronized
    fun load(context: Context): Pair<PrivateKey, Certificate> {
        cached?.let { return it }
        val keyFile = File(dir(context), KEY_FILE)
        val certFile = File(dir(context), CERT_FILE)
        val pair = if (keyFile.isFile && certFile.isFile) {
            val pkcs8 = unwrap(keyFile.readBytes())
            val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
            val cert = CertificateFactory.getInstance("X.509").generateCertificate(certFile.inputStream())
            key to cert
        } else {
            make(keyFile, certFile)
        }
        cached = pair
        return pair
    }

    private fun make(keyFile: File, certFile: File): Pair<PrivateKey, Certificate> {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048, SecureRandom()) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val der = SelfSignedCert.build(
            keys.public, keys.private, "Pocket XR",
            notBefore = Date(now - 86_400_000L),
            notAfter = Date(now + 30L * 365 * 86_400_000L),
            serial = BigInteger(63, SecureRandom()),
        )
        keyFile.parentFile?.mkdirs()
        keyFile.writeBytes(wrap(keys.private.encoded))
        certFile.writeBytes(der)
        Log.i(TAG, "new ADB key made")
        return keys.private to CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream())
    }

    /** Deletes the key and its Keystore wrapper; libadb's TLS context made with the old key is dropped too. */
    @Synchronized
    fun forget(context: Context) {
        cached = null
        dir(context).deleteRecursively()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(WRAP_ALIAS) }
        // libadb keeps one SSLContext per process, made with the first key it saw.
        runCatching {
            Class.forName("io.github.muntashirakon.adb.SslUtils").getDeclaredField("sslContext").apply { isAccessible = true }.set(null, null)
        }.onFailure { Log.w(TAG, "libadb's TLS context not reset: ${it.javaClass.simpleName}: ${it.message}") }
    }

    private fun wrapKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(WRAP_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    private fun wrap(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, wrapKey()) }
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun unwrap(stored: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(GCM_TAG_BITS, stored, 0, GCM_IV))
        return cipher.doFinal(stored, GCM_IV, stored.size - GCM_IV)
    }
}
