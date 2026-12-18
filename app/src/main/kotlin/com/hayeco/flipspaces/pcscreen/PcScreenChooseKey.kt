package com.hayeco.flipspaces.pcscreen

import android.content.Context
import android.content.Intent
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * PC screens are exported (the panel host starts them), so any app could open one. A computer chosen on the XR home
 * ([PcScreenSlots.EXTRA_CHOOSE]) is only taken when the intent also carries this install's own key, kept in the app's
 * private files: only Pocket XR's own XR home can give it, and each PC screen's process reads the same file.
 */
object PcScreenChooseKey {
    const val EXTRA_KEY = "com.hayeco.flipspaces.pcscreen.CHOOSE_KEY"
    private const val FILE = "pcscreen_choose.key"
    private val lock = Any()

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)

    /** This install's key, made the first time. The XR home's side. */
    fun getOrCreate(context: Context): String = synchronized(lock) {
        read(context)?.let { return it }
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val key = bytes.joinToString("") { "%02x".format(it) }
        val f = file(context)
        val tmp = File(f.parentFile, "$FILE.tmp")
        tmp.writeText(key)
        if (!tmp.renameTo(f)) {
            tmp.delete()
            return read(context) ?: key
        }
        key
    }

    /** The saved key, or null when none was made yet. A PC screen's side: it never makes one. */
    fun read(context: Context): String? =
        runCatching { file(context).readText().trim() }.getOrNull()?.takeIf { it.length == 64 }

    /** Puts [address] and the key on an intent to a PC screen. */
    fun put(context: Context, intent: Intent, address: String): Intent =
        intent.putExtra(PcScreenSlots.EXTRA_CHOOSE, address).putExtra(EXTRA_KEY, getOrCreate(context))

    /** The chosen address if [intent] carries this install's key with it; null otherwise (or with no choice at all). */
    fun chosen(context: Context, intent: Intent?): String? {
        val address = intent?.getStringExtra(PcScreenSlots.EXTRA_CHOOSE) ?: return null
        return if (matches(read(context), intent.getStringExtra(EXTRA_KEY))) address else null
    }

    /** Constant-time compare; false when either is missing. */
    fun matches(expected: String?, given: String?): Boolean {
        if (expected.isNullOrEmpty() || given.isNullOrEmpty()) return false
        return MessageDigest.isEqual(expected.toByteArray(), given.toByteArray())
    }
}
