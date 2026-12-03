package com.yanxu.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Credentials and pending commands are encrypted with a device-specific Android Keystore key. */
object KitchenSecrets {
    private lateinit var app: Context
    private const val alias = "yanxu.dual.kitchen.v1"
    fun configure(context: Context) { app = context.applicationContext; ApiEndpoint.initialize(app) }
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    private fun prefix() = "${ApiEndpoint.restBaseUrl}|${ApiEndpoint.scopedName("account")}"
    private fun prefs() = app.getSharedPreferences(ApiEndpoint.scopedName("dual-kitchen-secure"), Context.MODE_PRIVATE)
    fun newSecret(): String = ByteArray(32).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    @Synchronized fun save(name: String, value: String) {
        check(::app.isInitialized) { "厨房身份存储尚未初始化" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encoded = Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        check(prefs().edit().putString("${prefix()}:$name", encoded).commit()) { "无法保存厨房恢复信息" }
    }
    @Synchronized fun load(name: String): String? {
        if (!::app.isInitialized) return null
        val raw = prefs().getString("${prefix()}:$name", null) ?: return null
        val bytes = Base64.decode(raw, Base64.NO_WRAP)
        require(bytes.size > 12) { "厨房恢复信息损坏" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12))) }
        return cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
    }
    fun remove(name: String) { if (::app.isInitialized) check(prefs().edit().remove("${prefix()}:$name").commit()) }
    fun saveMember(mealId: Long, secret: String) { save("meal:$mealId", secret); save("last-meal", mealId.toString()) }
    @Synchronized fun forgetMember(mealId: Long) {
        val editor = prefs().edit().remove("${prefix()}:meal:$mealId")
        if (lastMeal() == mealId) editor.remove("${prefix()}:last-meal")
        check(editor.commit()) { "无法清除已结束的厨房身份" }
    }
    fun secretFor(mealId: Long): String? = load("meal:$mealId")
    fun lastMeal(): Long? = load("last-meal")?.toLongOrNull()
}
