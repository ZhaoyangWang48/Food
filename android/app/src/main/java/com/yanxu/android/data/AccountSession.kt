package com.yanxu.android.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

internal data class SignedInAccount(val id: Long, val username: String)
internal class AccountSession(val account: SignedInAccount, val token: String, val endpoint: String)

internal class AccountApi(private val endpoint: String = ApiEndpoint.restBaseUrl) {
    suspend fun register(username: String, password: String): AccountSession =
        signIn("/register", JSONObject().put("username", username).put("password", password))

    suspend fun login(username: String, password: String): AccountSession =
        signIn("/login", JSONObject().put("username", username).put("password", password))

    suspend fun restore(token: String): AccountSession =
        AccountSession(readAccount(request("GET", "/me", token = token)), token, endpoint)

    suspend fun logout(token: String) {
        request("POST", "/logout", token = token)
    }

    private suspend fun signIn(path: String, body: JSONObject): AccountSession {
        val result = request("POST", path, body)
        val token = result.getString("token")
        require(token.matches(Regex("[A-Za-z0-9_-]{43}"))) { "登录服务返回的会话无效" }
        return AccountSession(readAccount(result.getJSONObject("account")), token, endpoint)
    }

    private fun readAccount(account: JSONObject): SignedInAccount {
        if (account.getString("role") != "USER") throw ApiException(403, "请使用普通账号登录宴序")
        if (account.getString("status") != "ACTIVE") throw ApiException(401, "账号暂不可用")
        return SignedInAccount(account.getLong("id"), account.getString("username"))
    }

    private suspend fun request(method: String, path: String, body: JSONObject? = null, token: String? = null): JSONObject =
        withContext(Dispatchers.IO) {
            val payload = if (method == "POST") (body?.toString() ?: "")
                .toRequestBody("application/json".toMediaType()) else null
            val request = Request.Builder().url(endpoint + "/accounts" + path).method(method, payload)
                .header("Accept", "application/json")
            token?.let { request.header("Authorization", "Bearer " + it) }
            val call = request.build()
            recoverInterruptedRead(method, { client.connectionPool.evictAll() }) {
                readResponse(call, path)
            }
        }

    private fun readResponse(request: Request, path: String): JSONObject =
        client.newCall(request).execute().use { response ->
            val text = response.body.string()
            if (!response.isSuccessful) {
                val message = serverErrorMessage(text)
                val fallback = when (response.code) {
                    401 -> if (path == "/login") "账号或密码错误" else "登录已失效，请重新登录"
                    409 -> "这个账号名已被使用"
                    403 -> "当前地址不允许登录，请检查连接设置"
                    429 -> "尝试次数过多，请稍后再试"
                    else -> "暂时无法登录，请稍后再试"
                }
                throw ApiException(response.code, message.ifBlank { fallback })
            }
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }

    private companion object {
        val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build()
    }
}

internal class AccountSessionStore(context: Context, private val endpoint: String = ApiEndpoint.restBaseUrl) {
    private val prefs = context.applicationContext.getSharedPreferences("account-session", Context.MODE_PRIVATE)

    suspend fun load(): String? = withContext(Dispatchers.IO) {
        val saved = prefs.getString(KEY, null) ?: return@withContext null
        try {
            val data = Base64.decode(saved, Base64.NO_WRAP)
            require(data.size > 12)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
            cipher.updateAAD(endpoint.toByteArray(Charsets.UTF_8))
            val token = cipher.doFinal(data, 12, data.size - 12).toString(Charsets.UTF_8)
            require(token.matches(Regex("[A-Za-z0-9_-]{43}")))
            token
        } catch (_: Exception) {
            prefs.edit().remove(KEY).commit()
            null
        }
    }

    suspend fun save(session: AccountSession): Unit = withContext(Dispatchers.IO) {
        require(session.endpoint == endpoint)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        require(cipher.iv.size == 12)
        cipher.updateAAD(endpoint.toByteArray(Charsets.UTF_8))
        val encoded = cipher.iv + cipher.doFinal(session.token.toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString(KEY, Base64.encodeToString(encoded, Base64.NO_WRAP)).commit())
    }

    suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        check(prefs.edit().remove(KEY).commit())
    }

    private fun secretKey(): SecretKey = synchronized(keyLock) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey) ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build())
            }.generateKey()
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val ALIAS = "yanxu-account-session-v1"
        const val KEY = "current-session"
        val keyLock = Any()
    }
}
