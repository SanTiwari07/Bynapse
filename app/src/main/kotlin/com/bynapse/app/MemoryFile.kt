package com.bynapse.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps memory on disk, encrypted with a key that never leaves the phone's keystore. */
class MemoryFile(context: Context, name: String = "memory.enc") {
    private val file = File(context.noBackupFilesDir, name)

    fun read(): String? = readBytes()?.decodeToString()

    fun readBytes(): ByteArray? {
        if (!file.exists()) return null
        val bytes = file.readBytes()
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
        return cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
    }

    fun write(text: String) = writeBytes(text.toByteArray())

    fun writeBytes(data: ByteArray) {
        val cipher = Cipher.getInstance(AES_GCM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val temporary = File(file.path + ".tmp")
        temporary.writeBytes(cipher.iv + cipher.doFinal(data))
        check(temporary.renameTo(file)) { "could not save memory" }
    }

    private fun key(): SecretKey = synchronized(MemoryFile::class.java) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }

    private companion object {
        const val ALIAS = "bynapse-memory"
        const val AES_GCM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
