package com.bynapse.app

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import org.json.JSONObject
import kotlin.concurrent.thread

/** Write-only ADB pipe. No values go into commands, intents, logs or temporary files. */
class DemoAccessProvider : ContentProvider() {
    @Volatile private var receipt = ""
    private val access by lazy { DemoAccess(requireNotNull(context)) }

    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        check(Binder.getCallingUid() == Process.SHELL_UID && mode in setOf("w", "wt"))
        val token = requireNotNull(uri.lastPathSegment)
        require(token.matches(Regex("[a-f0-9]{32}")))
        val (reader, writer) = ParcelFileDescriptor.createPipe()
        thread {
            runCatching {
                val bytes = ParcelFileDescriptor.AutoCloseInputStream(reader).use { it.readNBytes(4097) }
                require(bytes.size in 1..4096)
                val data = JSONObject(bytes.decodeToString())
                if (data.optBoolean("clear")) {
                    access.clear()
                    check(access.configured().isEmpty())
                } else {
                    access.install(data)
                    check(access.configured() == DemoAccess.names.filter(data::has).toSet())
                }
                receipt = token
            }
        }
        return writer
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        check(Binder.getCallingUid() == Process.SHELL_UID && method == "receipt")
        return Bundle().apply { putString("saved", receipt) }
    }

    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
