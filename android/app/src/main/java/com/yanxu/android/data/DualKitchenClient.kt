package com.yanxu.android.data

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.WebSocket
import org.json.JSONObject
import java.util.UUID

/** Each mutation is journalled before sending; a replay first checks the server receipt. */
class DualKitchenClient(context: Context, private val scope: CoroutineScope, initialMealId: Long?) {
    init { KitchenSecrets.configure(context) }
    var mealId by mutableStateOf(initialMealId ?: KitchenSecrets.lastMeal()); private set
    var room by mutableStateOf<JSONObject?>(null); private set
    var busy by mutableStateOf(false); private set
    var connected by mutableStateOf(false); private set
    var pending by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var inviteCode by mutableStateOf<String?>(null); private set
    private var inviteExpiryElapsed = 0L
    fun inviteTimeRemaining() = (inviteExpiryElapsed - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    private fun acceptInvite(result: JSONObject) {
        val kitchen = result.getJSONObject("kitchen")
        val validity = (result.getLong("expiresAtEpochMillis") - kitchen.getLong("serverNowEpochMillis")).coerceAtLeast(0L)
        inviteExpiryElapsed = SystemClock.elapsedRealtime() + validity
        inviteCode = result.getString("inviteCode")
        apply(kitchen)
    }
    var fetchedAt by mutableStateOf(0L); private set
    private var socket: WebSocket? = null
    private var socketGeneration = 0
    init { pending = mealId?.let { KitchenSecrets.load("pending:$it") != null } == true }
    fun secret() = mealId?.let { KitchenSecrets.secretFor(it) }
    private fun apply(value: JSONObject) {
        if (value.optLong("mealId") != mealId) return
        val current = room
        if (current == null || value.optLong("revision") >= current.optLong("revision")) { room = value; fetchedAt = SystemClock.elapsedRealtime() }
    }
    // A background refresh must not erase a business rejection before the user can act on it.
    private var stickyFailure = false
    private fun clearFailure() { stickyFailure = false; error = null }
    private fun showFailure(e: Exception, sticky: Boolean = false) {
        if (!stickyFailure || sticky) {
            error = userMessage(e.message, "连接暂时不可用，请检查后重试")
            stickyFailure = sticky
        }
    }
    private fun knownFailure(e: Exception) = e is ApiException && e.status in 400..499 && e.status !in listOf(408, 429)
    fun refresh() {
        val id = mealId ?: return; val token = secret() ?: return
        scope.launch {
            try {
                val value = LocalApi.objectRequest("GET", "/meals/$id/kitchen/recovery", secret = token)
                if (mealId == id) {
                    apply(value)
                    if (!stickyFailure) error = null
                }
            }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (mealId == id) showFailure(e) }
        }
    }
    fun create(id: Long, mealVersion: Long, name: String, avatar: String) {
        if (busy || pending) return
        busy = true; clearFailure()
        scope.launch {
            try {
                val token = KitchenSecrets.secretFor(id) ?: KitchenSecrets.newSecret().also { KitchenSecrets.saveMember(id, it) }
                val identity = JSONObject().put("displayName", name).put("avatarKey", avatar).put("deviceSecret", token)
                val result = LocalApi.objectRequest("POST", "/meals/$id/kitchen", JSONObject().put("expectedMealVersion", mealVersion).put("identity", identity))
                mealId = id; acceptInvite(result)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { showFailure(e, sticky = true) }
            finally { busy = false }
        }
    }
    fun renewInvite() {
        val id = mealId ?: return
        val token = secret() ?: return
        if (busy || pending) return
        busy = true
        clearFailure()
        scope.launch {
            try {
                val result = LocalApi.objectRequest("POST", "/meals/$id/kitchen/invite", JSONObject(), token)
                acceptInvite(result)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { inviteCode = null; showFailure(e, sticky = true) }
            finally { busy = false }
        }
    }
    fun join(code: String, name: String, avatar: String) {
        if (busy || pending) return
        val stored = KitchenSecrets.load("pending-join")
        val request = stored?.let(::JSONObject) ?: JSONObject().put("code", code)
            .put("identity", JSONObject().put("displayName", name).put("avatarKey", avatar).put("deviceSecret", KitchenSecrets.newSecret()))
        busy = true; clearFailure()
        scope.launch {
            try {
                KitchenSecrets.save("pending-join", request.toString())
                val result = LocalApi.objectRequest("POST", "/kitchens/join", request)
                val id = result.getLong("mealId"); val token = request.getJSONObject("identity").getString("deviceSecret")
                KitchenSecrets.saveMember(id, token); KitchenSecrets.remove("pending-join")
                mealId = id; room = null; apply(result); pending = KitchenSecrets.load("pending:$id") != null
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (knownFailure(e)) KitchenSecrets.remove("pending-join"); showFailure(e, sticky = true) }
            finally { busy = false }
        }
    }
    fun hasPendingJoin() = KitchenSecrets.load("pending-join") != null
    fun resumeLast() { val id = KitchenSecrets.lastMeal() ?: return; mealId = id; pending = KitchenSecrets.load("pending:$id") != null; refresh() }
    fun joinAnother() { close(); mealId = null; room = null; inviteCode = null; pending = false; clearFailure() }
    fun clearClosedRoom(id: Long) {
        KitchenSecrets.forgetMember(id)
        close()
    }
    fun submit(suffix: String, body: JSONObject) = submit(suffix, body) {}

    fun leaveKitchen(revision: Long, onLeft: () -> Unit) {
        submit("leave", JSONObject().put("expectedStructureRevision", revision)) { onLeft() }
    }

    /** Adoption and opening remain separate journaled operations. Recovery only replays the last submitted operation. */
    fun startCooking(revision: Long) {
        fun body(expected: Long) = JSONObject().put("expectedStructureRevision", expected)
        when (room?.str("state")) {
            "CONFIRMED" -> submit("start", body(revision))
            "PROPOSED" -> submit("adopt", body(revision)) { adopted ->
                if (adopted.str("state") == "CONFIRMED") {
                    submit("start", body(adopted.getLong("structureRevision")))
                }
            }
        }
    }

    private fun submit(suffix: String, body: JSONObject, onSuccess: (JSONObject) -> Unit) {
        val id = mealId ?: return; val token = secret() ?: return
        if (busy || pending) return
        val op = UUID.randomUUID().toString(); body.put("operationKey", op)
        val journal = JSONObject().put("suffix", suffix).put("body", body).put("operationKey", op)
        KitchenSecrets.save("pending:$id", journal.toString()); pending = true; busy = true; clearFailure()
        scope.launch { execute(id, token, journal, false)?.let(onSuccess) }
    }
    fun recover() {
        val id = mealId ?: return; val token = secret() ?: return
        if (busy) return
        val journal = KitchenSecrets.load("pending:$id")?.let(::JSONObject) ?: return
        pending = true; busy = true; clearFailure()
        scope.launch { execute(id, token, journal, true) }
    }
    private suspend fun execute(id: Long, token: String, journal: JSONObject, lookup: Boolean): JSONObject? =
        try {
            val value = if (lookup) try {
                LocalApi.objectRequest("GET", "/meals/$id/kitchen/operations/${journal.getString("operationKey")}", secret = token)
            } catch (e: ApiException) {
                if (e.status == 404) LocalApi.objectRequest("POST", "/meals/$id/kitchen/${journal.getString("suffix")}", journal.getJSONObject("body"), token) else throw e
            } else LocalApi.objectRequest("POST", "/meals/$id/kitchen/${journal.getString("suffix")}", journal.getJSONObject("body"), token)
            KitchenSecrets.remove("pending:$id"); pending = false; apply(value); clearFailure(); refresh()
            value
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (knownFailure(e)) { KitchenSecrets.remove("pending:$id"); pending = false; refresh() }
            showFailure(e, sticky = true)
            null
        } finally { busy = false }
    fun connect() {
        val id = mealId ?: return; val token = secret() ?: return
        val generation = ++socketGeneration
        socket?.cancel(); connected = false
        socket = CookingEvents.connect(id,
            onEvent = { if (generation == socketGeneration) refresh() },
            onDisconnect = { scope.launch { if (generation == socketGeneration) connected = false } },
            secret = token,
            onConnected = { scope.launch { if (generation == socketGeneration) { connected = true; refresh() } } },
        )
    }
    fun close() { socketGeneration++; connected = false; socket?.close(1000, "left kitchen screen"); socket = null }
}
