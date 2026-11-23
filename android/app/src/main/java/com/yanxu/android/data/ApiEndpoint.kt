package com.yanxu.android.data

import android.content.Context
import com.yanxu.android.BuildConfig
import java.net.URI
import java.security.MessageDigest

/** An endpoint is pinned for the life of the process so in-flight operations cannot cross servers. */
object ApiEndpoint {
    private const val PREFS = "server-connection"
    private const val KEY = "base-url"
    @Volatile private var current: String? = null
    @Volatile private var signedInAccountId: Long? = null
    val restBaseUrl: String get() = current ?: BuildConfig.API_BASE_URL
    val isDefault: Boolean get() = restBaseUrl == BuildConfig.API_BASE_URL
    val scope: String get() = MessageDigest.getInstance("SHA-256").digest(restBaseUrl.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    fun setAccountScope(accountId: Long?) { signedInAccountId = accountId }
    fun scopedName(legacy: String): String {
        val serverScoped = if (isDefault) legacy else "$legacy-server-$scope"
        return signedInAccountId?.let { "$serverScoped-account-$it" } ?: serverScoped
    }

    @Synchronized fun initialize(context: Context) {
        if (current == null) current = context.applicationContext.getSharedPreferences(PREFS, 0).getString(KEY, null)
            ?.let { runCatching { normalize(it) }.getOrNull() } ?: BuildConfig.API_BASE_URL
    }
    fun saveForNextLaunch(context: Context, value: String): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, 0).edit().putString(KEY, normalize(value)).commit()

    fun normalize(input: String): String {
        val uri = try { URI(input.trim()) } catch (_: Exception) { throw IllegalArgumentException("请输入完整的服务器地址，例如 http://192.168.1.10:8087") }
        val scheme = uri.scheme?.lowercase()
        require(scheme == "https" || (BuildConfig.DEBUG && scheme == "http")) { "请输入完整的 ${if (BuildConfig.DEBUG) "http:// 或 https://" else "https://"} 服务器地址" }
        require(!uri.host.isNullOrBlank() && uri.userInfo == null && uri.query == null && uri.fragment == null && uri.port in -1..65535) { "服务器地址无效，请检查主机和端口" }
        val path = uri.path.orEmpty().trimEnd('/')
        require(path.isEmpty() || path == "/api/v1") { "地址只需填写主机、端口或 /api/v1" }
        val host = uri.host.lowercase().let { if (it.contains(':') && !it.startsWith('[')) "[$it]" else it }
        return "$scheme://$host${if (uri.port == -1) "" else ":${uri.port}"}/api/v1"
    }
    fun webSocketUrl(mealId: Long): String = webSocketUrl(restBaseUrl, mealId)
    internal fun webSocketUrl(restBaseUrl: String, mealId: Long): String {
        val origin = restBaseUrl.removeSuffix("/api/v1")
        val socketOrigin = when {
            origin.startsWith("https://") -> "wss://${origin.removePrefix("https://")}"
            origin.startsWith("http://") -> "ws://${origin.removePrefix("http://")}"
            else -> error("Unsupported API URL")
        }
        return "$socketOrigin/ws/meals/$mealId"
    }
}
