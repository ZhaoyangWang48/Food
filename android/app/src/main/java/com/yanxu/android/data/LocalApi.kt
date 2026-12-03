package com.yanxu.android.data

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MultipartBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class ApiException(val status:Int,message:String,val code:String?=null):
    IllegalStateException(userMessage(message, "服务暂时无法完成请求，请稍后再试"))

/** Debug API endpoint is configurable at build time; HTTP is allowed only in debug. */
object LocalApi {
    private val baseUrl get() = ApiEndpoint.restBaseUrl
    @Volatile private var accountToken: String? = null
    private val rejectedToken = MutableStateFlow<String?>(null)
    internal val rejectedAccountSession = rejectedToken.asStateFlow()

    @Synchronized fun setAccountSession(token: String?) {
        if (token != accountToken) rejectedToken.value = null
        accountToken = token
    }

    @Synchronized private fun reportAccountRejection(authorization: String?) {
        val current = accountToken ?: return
        if (authorization == "Bearer $current") rejectedToken.value = current
    }
    internal fun accountTokenForSocket(): String? = accountToken
    private val client=OkHttpClient.Builder()
        .addInterceptor { chain ->
            val request = chain.request()
            val response = chain.proceed(request)
            if (response.code == 401 && response.header("WWW-Authenticate") == "Bearer realm=\"yanxu-account\"") {
                reportAccountRejection(request.header("Authorization"))
            }
            response
        }
        .connectTimeout(8,TimeUnit.SECONDS).readTimeout(15,TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build()

    private val visionClient by lazy { client.newBuilder().callTimeout(55, TimeUnit.SECONDS).readTimeout(50, TimeUnit.SECONDS).build() }

    suspend fun objectRequest(method: String, path: String, body: JSONObject? = null, secret: String? = null): JSONObject =
        request(method, path, body, secret) as JSONObject

    suspend fun arrayRequest(path: String): JSONArray = request("GET", path, null) as JSONArray

    /** Probe a candidate without credentials and without switching the active transport. */
    suspend fun checkConnection(candidate: String) = withContext(Dispatchers.IO) {
        val url = ApiEndpoint.normalize(candidate)
        val request = Request.Builder().url(url.removeSuffix("/api/v1") + "/api/status").header("Accept", "application/json").get().build()
        recoverInterruptedRead("GET", { client.connectionPool.evictAll() }) {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw ApiException(response.code, "服务返回 HTTP ${response.code}，请检查地址和服务")
                val text = response.body.string()
                val status = try { JSONObject(text).optString("status") } catch (_: org.json.JSONException) { "" }
                check(status == "ready") { "服务尚未就绪或地址不是宴序服务，请检查端口和服务状态" }
            }
        }
        Unit
    }


    suspend fun uploadPhoto(context: Context, mealId: Long, uri: Uri): JSONObject = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                require(output.size() <= 8 * 1024 * 1024) { "照片不得超过8MB" }
            }
            output.toByteArray()
        } ?: error("无法读取所选照片")
        val mime = context.contentResolver.getType(uri)?.takeIf { it == "image/png" || it == "image/jpeg" } ?: "image/jpeg"
        val body=MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file","meal-photo",bytes.toRequestBody(mime.toMediaType())).build()
        val builder=Request.Builder().url("$baseUrl/meals/$mealId/photos").post(body)
        accountToken?.let { builder.header("Authorization", "Bearer $it") }
        KitchenSecrets.secretFor(mealId)?.let { builder.header("X-Yanxu-Kitchen-Secret", it) }
        val request=builder.build()
        client.newCall(request).execute().use{response->
            val text=response.body.string()
            if(!response.isSuccessful)throw ApiException(response.code,serverErrorMessage(text).ifBlank{"照片上传失败 HTTP ${response.code}"})
            JSONObject(text)
        }
    }

    suspend fun analyzePurchasePhoto(context: Context, mealId: Long, lineId: Long, uri: Uri): JSONObject =
        withContext(Dispatchers.IO) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(out.size() + count <= 2 * 1024 * 1024) { "照片超过 2 MB，请重新拍摄" }
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            } ?: error("无法读取拍摄的照片")
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", "purchase.jpg", bytes.toRequestBody("image/jpeg".toMediaType())).build()
            val request = Request.Builder()
                .url(baseUrl + "/meals/" + mealId + "/shopping/lines/" + lineId + "/appearance")
                .header("Accept", "application/json").post(body)
            accountToken?.let { request.header("Authorization", "Bearer " + it) }
            KitchenSecrets.secretFor(mealId)?.let { request.header("X-Yanxu-Kitchen-Secret", it) }
            visionClient.newCall(request.build()).execute().use { response ->
                val text = response.body.string()
                if (!response.isSuccessful) throw ApiException(response.code,
                    serverErrorMessage(text).ifBlank { "采购照片分析暂时不可用，请稍后再试" })
                JSONObject(text)
            }
        }

    /** Private image bytes use the same transport and remain bounded like uploads. */
    suspend fun photoBytes(mealId: Long, photoId: Long, thumbnail: Boolean = false): ByteArray = withContext(Dispatchers.IO) {
        val path = "/meals/$mealId/photos/$photoId" + if (thumbnail) "/thumbnail" else ""
        val builder = Request.Builder().url(baseUrl + path).get()
        accountToken?.let { builder.header("Authorization", "Bearer $it") }
        KitchenSecrets.secretFor(mealId)?.let { builder.header("X-Yanxu-Kitchen-Secret", it) }
        val request=builder.build()
        recoverInterruptedRead("GET", { client.connectionPool.evictAll() }) {
            client.newCall(request).execute().use{response->
                if(!response.isSuccessful)throw ApiException(response.code,"照片读取失败 HTTP ${response.code}")
                require(response.body.contentLength()<=8L*1024*1024){"照片超过读取上限"}
                response.body.byteStream().use{input->
                    val output=ByteArrayOutputStream()
                    val buffer=ByteArray(8192)
                    while(true){val count=input.read(buffer);if(count<0)break;output.write(buffer,0,count);require(output.size()<=8*1024*1024){"照片超过读取上限"}}
                    output.toByteArray()
                }
            }
        }
    }

    private suspend fun request(method: String, path: String, body: JSONObject?, secret: String? = null): Any = withContext(Dispatchers.IO) {
        // Use the already-bundled client for JSON and uploads instead of the platform's
        // legacy chunked reader. Unknown mutation results still belong to the operation journal.
        val payload=if(body!=null||method in setOf("POST","PUT","PATCH"))
            (body?.toString().orEmpty()).toRequestBody("application/json; charset=utf-8".toMediaType())else null
        val mealId = Regex("^/meals/([0-9]+)(?:/|$)").find(path)?.groupValues?.get(1)?.toLongOrNull()
        val credential = secret ?: mealId?.let { KitchenSecrets.secretFor(it) }
        val builder=Request.Builder().url(baseUrl+path).header("Accept","application/json").method(method,payload)
        accountToken?.let { builder.header("Authorization", "Bearer $it") }
        if (secret != null) builder.header("X-Yanxu-Kitchen-Secret", secret)
        else if (credential != null && mealId != null) builder.header("X-Yanxu-Kitchen-Secret", credential)
        val request=builder.build()
        val transport = if (method == "POST" && Regex("^/meals/[0-9]+/photos/[0-9]+/analyze$").matches(path))
            visionClient else client
        recoverInterruptedRead(method, { client.connectionPool.evictAll() }) {
            transport.newCall(request).execute().use{response->
                val text=response.body.string()
                if(!response.isSuccessful)throw ApiException(response.code,serverErrorMessage(text).ifBlank{"服务暂时不可用 HTTP ${response.code}"},
                    runCatching{JSONObject(text).str("code").ifBlank{null}}.getOrNull())
                when {
                    text.trimStart().startsWith("[") -> JSONArray(text)
                    text.isBlank() -> JSONObject()
                    else -> JSONObject(text)
                }
            }
        }
    }
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
fun JSONObject.list(name: String): List<JSONObject> = optJSONArray(name)?.objects().orEmpty()
fun JSONObject.str(name: String): String = if (isNull(name)) "" else optString(name)
fun JSONObject.decimal(name: String): String = if (isNull(name)) "" else get(name).toString()

/** Spring validation and business responses can use different human-readable fields. */
internal fun serverErrorMessage(text:String):String {
    val body=runCatching{JSONObject(text)}.getOrNull()?:return ""
    return listOf("message","detail","error").firstNotNullOfOrNull{key->
        userMessage(body.opt(key) as? String, "").takeIf { it.isNotEmpty() }
    }.orEmpty()
}
