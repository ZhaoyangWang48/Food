package com.yanxu.android

import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.yanxu.android.data.ApiEndpoint
import com.yanxu.android.data.LocalApi
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.theme.useWarmSystemBars
import androidx.compose.runtime.saveable.rememberSaveable
import com.yanxu.android.ui.components.*

private const val LOCAL_NETWORK_PERMISSION="android.permission.ACCESS_LOCAL_NETWORK"

class MainActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        ApiEndpoint.initialize(applicationContext)
        useWarmSystemBars()
        setContent { FarmhouseTheme {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { LocalNetworkGate() }
        } }
    }
}

@Composable private fun LocalNetworkGate(){
    val context=LocalContext.current
    var showServerSettings by rememberSaveable { mutableStateOf(false) }
    var serverAddress by rememberSaveable { mutableStateOf(ApiEndpoint.restBaseUrl.removeSuffix("/api/v1")) }
    var addressError by rememberSaveable { mutableStateOf<String?>(null) }
    var granted by remember{mutableStateOf(Build.VERSION.SDK_INT<37||context.checkSelfPermission(LOCAL_NETWORK_PERMISSION)==PackageManager.PERMISSION_GRANTED)}
    val owner=LocalLifecycleOwner.current
    DisposableEffect(owner){
        val observer=LifecycleEventObserver{_,event->
            if(event==Lifecycle.Event.ON_RESUME)granted=Build.VERSION.SDK_INT<37||context.checkSelfPermission(LOCAL_NETWORK_PERMISSION)==PackageManager.PERMISSION_GRANTED
        }
        owner.lifecycle.addObserver(observer)
        onDispose{owner.lifecycle.removeObserver(observer)}
    }
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted=it}
    if(granted)com.yanxu.android.ui.account.AccountGate(
        onServerSettings = { showServerSettings = true },
    ) { session, logout, expired ->
        ApiEndpoint.setAccountScope(session.account.id)
        LocalApi.setAccountSession(session.token)
        key(session.endpoint,session.account.id) { MainNavigation(session.account.username, logout, expired) }
    }
    else PageColumn(Modifier.safeDrawingPadding()){
        Text("连接宴序", style = MaterialTheme.typography.headlineMedium)
        FarmPanel(Modifier.fillMaxWidth()) {
            Text("允许本地网络访问后，即可打开你的聚餐")
            FarmButton("允许本地网络访问", { launcher.launch(LOCAL_NETWORK_PERMISSION) })
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
            }) { Text("打开应用权限设置") }
            TextButton(onClick = { showServerSettings = true }) { Text("连接设置") }
        }
    }
    if (showServerSettings) AlertDialog(
        onDismissRequest = { showServerSettings = false },
        title = { Text("连接设置") },
        text = {
            OutlinedTextField(serverAddress, { serverAddress = it; addressError = null },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("宴序地址") }, singleLine = true, isError = addressError != null,
                shape = MaterialTheme.shapes.small,
                supportingText = if (addressError == null) null else ({ Text(addressError.orEmpty()) }))
        },
        confirmButton = { TextButton(onClick = {
            runCatching { check(ApiEndpoint.saveForNextLaunch(context, serverAddress)) { "暂时无法保存地址，请重试" } }
                .onSuccess {
                    showServerSettings = false
                    android.widget.Toast.makeText(context, "地址已保存，重新打开宴序后生效", android.widget.Toast.LENGTH_LONG).show()
                }
                .onFailure { addressError = com.yanxu.android.data.userMessage(it.message, "请检查地址") }
        }) { Text("保存") } },
        dismissButton = { TextButton(onClick = { showServerSettings = false }) { Text("取消") } },
    )
}
