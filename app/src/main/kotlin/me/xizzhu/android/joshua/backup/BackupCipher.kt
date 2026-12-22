package me.xizzhu.android.joshua.backup

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.RequiresApi
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal object BackupCipher {
    private const val MAGIC = "BibleFlourish-1"
    private const val NONCE = 12
    private val random = SecureRandom()

    fun randomBytes(count: Int) = ByteArray(count).also(random::nextBytes)
    fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    fun decode(value: String): ByteArray = Base64.decode(value, Base64.NO_WRAP)
    fun aes(bytes: ByteArray) = SecretKeySpec(bytes.also { require(it.size == 32) }, "AES")

    // Use the same portable KDF on all supported Android versions, including API 21.
    fun derive(password: CharArray, salt: ByteArray): SecretKey {
        require(salt.size == 16 && password.isNotEmpty())
        val spec = PBEKeySpec(password, salt, 1_300_000, 256)
        return try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).encoded
            try { aes(raw) } finally { raw.fill(0) }
        } finally {
            spec.clearPassword()
        }
    }

    fun seal(plain: ByteArray, key: SecretKey, purpose: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        require(cipher.iv.size == NONCE)
        val header = "$MAGIC:$purpose:"
        cipher.updateAAD(header.toByteArray())
        return header + encode(cipher.iv + cipher.doFinal(plain))
    }

    fun open(value: String, key: SecretKey, purpose: String): ByteArray {
        val header = "$MAGIC:$purpose:"
        require(value.startsWith(header))
        val data = decode(value.substring(header.length))
        require(data.size >= NONCE + 16)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, data, 0, NONCE))
        cipher.updateAAD(header.toByteArray())
        return cipher.doFinal(data, NONCE, data.size - NONCE)
    }

    fun export(plain: ByteArray, password: CharArray): String {
        require(password.size >= 12)
        val salt = randomBytes(16)
        return seal(plain, derive(password, salt), "backup:" + encode(salt))
    }

    fun import(value: String, password: CharArray): ByteArray {
        val salt = saltOf(value)
        return open(value, derive(password, salt), "backup:" + encode(salt))
    }

    fun saltOf(value: String): ByteArray {
        require(value.startsWith("$MAGIC:backup:"))
        return decode(value.substringAfter(":backup:").substringBefore(":")).also { require(it.size == 16) }
    }

    @RequiresApi(23)
    @Synchronized
    fun deviceKey(): SecretKey {
        val alias = "BibleFlourish.local.v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
}
