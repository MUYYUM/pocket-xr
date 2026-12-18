package com.hayeco.flipspaces.platform.helper

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import com.hayeco.flipspaces.Log

/**
 * Unreleased (built-in shell helper): where [HelperMain] hands Pocket XR its binder, as Shizuku's server does with
 * ShizukuProvider. The manifest guards it with INTERACT_ACROSS_USERS_FULL, which only the shell and the system hold;
 * here only the shell's uid (2000) is taken.
 */
class ShellHelperProvider : ContentProvider() {
    companion object {
        private const val TAG = "FlipSpaces/ShellHelper"
        const val METHOD_HELPER = "helper"
        const val EXTRA_BINDER = "binder"
        const val EXTRA_REPLY = "reply"
        private const val SHELL_UID = 2000

        fun authority(packageName: String) = "$packageName.shellhelper"
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != METHOD_HELPER) return null
        val caller = Binder.getCallingUid()
        if (caller != SHELL_UID || caller == Process.myUid()) {
            Log.w(TAG, "provider: a helper binder from uid $caller refused")
            return Bundle().apply { putString(EXTRA_REPLY, "refused") }
        }
        val binder = extras?.getBinder(EXTRA_BINDER)
        if (binder == null) {
            Log.w(TAG, "provider: the helper's call had no binder")
            return Bundle().apply { putString(EXTRA_REPLY, "no binder") }
        }
        val reply = BuiltInShell.received(context!!.applicationContext, binder)
        return Bundle().apply { putString(EXTRA_REPLY, reply) }
    }

    override fun onCreate(): Boolean = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
