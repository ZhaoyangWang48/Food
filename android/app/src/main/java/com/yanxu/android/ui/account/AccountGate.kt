package com.yanxu.android.ui.account

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.compose.runtime.CompositionLocalProvider
import com.yanxu.android.data.AccountApi
import com.yanxu.android.data.AccountSession
import com.yanxu.android.data.AccountSessionStore
import com.yanxu.android.data.ApiEndpoint
import com.yanxu.android.data.ApiException
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.FarmButton
import com.yanxu.android.ui.components.FarmHeader
import com.yanxu.android.ui.components.FarmPage
import com.yanxu.android.ui.components.BusyState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The caller owns the signed-in graph and must scope its view models and requests to the supplied session.
 * Do not enable for a backend without private route enforcement.
 */
@Composable
internal fun AccountGate(
    onServerSettings: () -> Unit,
    signedIn: @Composable (AccountSession, onLogout: () -> Unit, onExpired: () -> Unit) -> Unit,
) {
    val application = LocalContext.current.applicationContext as Application
    val endpoint = ApiEndpoint.restBaseUrl
    val api = remember(endpoint) { AccountApi(endpoint) }
    val store = remember(application, endpoint) { AccountSessionStore(application, endpoint) }
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    var session by remember(endpoint) { mutableStateOf<AccountSession?>(null) }
    var checking by remember(endpoint) { mutableStateOf(true) }
    var submitting by remember(endpoint) { mutableStateOf(false) }
    var retryRequired by remember(endpoint) { mutableStateOf(false) }
    var error by remember(endpoint) { mutableStateOf<String?>(null) }
    var clearInput by remember(endpoint) { mutableIntStateOf(0) }
    var generation by remember(endpoint) { mutableLongStateOf(0) }

    fun message(exception: Exception) =
        (exception as? ApiException)?.message ?: "无法连接宴序服务，请检查连接后重试"

    fun denyCurrent(notice: String?, revoke: Boolean) {
        val previous = session
        session = null
        com.yanxu.android.data.LocalApi.setAccountSession(null)
        ApiEndpoint.setAccountScope(null)
        generation++
        val jobGeneration = generation
        checking = false
        submitting = true
        retryRequired = false
        error = notice
        clearInput++
        scope.launch {
            try {
                try {
                    store.clear()
                } finally {
                    if (revoke && previous != null) api.logout(previous.token)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Clearing credentials locally and invalidating the in-memory graph are independent of network logout.
            } finally {
                if (jobGeneration == generation) submitting = false
            }
        }
    }

    fun verify() {
        if (submitting) return
        val previous = session
        val jobGeneration = ++generation
        checking = true
        retryRequired = false
        error = null
        scope.launch {
            try {
                val token = previous?.token ?: store.load()
                val restored = token?.let { api.restore(it) }
                if (jobGeneration == generation) session = restored
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (jobGeneration == generation) {
                    if (e is ApiException && e.status in setOf(401, 403)) {
                        denyCurrent("登录已失效，请重新登录", revoke = false)
                    } else {
                        retryRequired = true
                        error = message(e)
                    }
                }
            } finally {
                if (jobGeneration == generation) checking = false
            }
        }
    }

    fun submit(action: suspend () -> AccountSession) {
        if (submitting || checking) return
        val jobGeneration = ++generation
        submitting = true
        error = null
        scope.launch {
            try {
                val authenticated = action()
                if (jobGeneration != generation) return@launch
                try {
                    store.save(authenticated)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Keep the session in memory if private storage is unavailable on this device.
                }
                if (jobGeneration == generation) session = authenticated
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (jobGeneration == generation) error = message(e)
            } finally {
                if (jobGeneration == generation) {
                    clearInput++
                    submitting = false
                }
            }
        }
    }

    val onForeground by rememberUpdatedState(newValue = { verify() })
    DisposableEffect(owner, endpoint) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) onForeground()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val current = session
    LaunchedEffect(current?.token) {
        if (current != null) com.yanxu.android.data.LocalApi.rejectedAccountSession.collect { token ->
            if (token == current.token && session?.token == token) {
                denyCurrent("登录已失效，请重新登录", revoke = false)
            }
        }
    }
    when {
        current == null && (checking || retryRequired) -> FarmhouseTheme {
            Column(Modifier.fillMaxSize().background(FarmColors.Paper)) {
                FarmHeader("宴序", decorate = true)
                FarmPage {
                    if (checking) BusyState()
                    else {
                        Text(error.orEmpty(), style = MaterialTheme.typography.bodyLarge)
                        FarmButton("重新连接", ::verify)
                        FarmButton("连接设置", onServerSettings, primary = false)
                    }
                }
            }
        }
        current != null -> key(current.endpoint, current.account.id, current.token) {
            val graphOwner = remember(application) { AccountGraphOwner(application) }
            DisposableEffect(graphOwner) { onDispose { graphOwner.viewModelStore.clear() } }
            CompositionLocalProvider(LocalViewModelStoreOwner provides graphOwner) {
                signedIn(current, { denyCurrent(null, revoke = true) }, {
                    if (session === current) denyCurrent("登录已失效，请重新登录", revoke = false)
                })
            }
            if (checking || retryRequired) FarmhouseTheme {
                Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
                    com.yanxu.android.ui.components.FarmPanel(Modifier.fillMaxWidth()) {
                        if (checking) BusyState() else {
                            Text(error.orEmpty(), style = MaterialTheme.typography.bodyLarge)
                            FarmButton("重新连接", ::verify)
                            FarmButton("退出登录", { denyCurrent(null, revoke = true) }, primary = false)
                        }
                    }
                }
            }
        }
        else -> AccountLoginPage(
            busy = submitting, reset = clearInput, error = error,
            onLogin = { username, password -> submit { api.login(username, password) } },
            onRegister = { username, password -> submit { api.register(username, password) } },
            onServerSettings = onServerSettings,
        )
    }
}

private class AccountGraphOwner(application: Application) :
    ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
    override val viewModelStore = ViewModelStore()
    override val defaultViewModelProviderFactory =
        ViewModelProvider.AndroidViewModelFactory.getInstance(application)
}
