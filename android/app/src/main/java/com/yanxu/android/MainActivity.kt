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
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.yanxu.android.theme.Theme
import com.yanxu.android.ui.components.*

private const val LOCAL_NETWORK_PERMISSION="android.permission.ACCESS_LOCAL_NETWORK"

class MainActivity:ComponentActivity(){
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        com.yanxu.android.data.ApiEndpoint.initialize(applicationContext)
        // The product keeps its light canvas even when Android is in dark mode.
        val bars=SystemBarStyle.light(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle=bars,navigationBarStyle=bars)
        setContent{Theme{Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background){LocalNetworkGate()}}}
    }
}

@Composable private fun LocalNetworkGate(){
    val context=LocalContext.current
    var showServerSettings by remember { mutableStateOf(false) }
    var serverAddress by remember { mutableStateOf(com.yanxu.android.data.ApiEndpoint.restBaseUrl.removeSuffix("/api/v1")) }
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
        com.yanxu.android.data.ApiEndpoint.setAccountScope(session.account.id)
        com.yanxu.android.data.LocalApi.setAccountSession(session.token)
        key(session.endpoint,session.account.id) { MainNavigation(session.account.username, logout, expired) }
    }
    else PageColumn(Modifier.safeDrawingPadding()){
        Text("连接本地服务",style=MaterialTheme.typography.headlineLarge)
        SoftSurface(Modifier.fillMaxWidth()){
            Text("请允许访问你配置的局域网服务，以读取和保存聚餐资料。")
            ActionButton("允许本地网络访问",{launcher.launch(LOCAL_NETWORK_PERMISSION)})
            ActionButton("打开应用权限设置",{context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${context.packageName}")))},primary=false)
            Text("若此前拒绝过权限，请在应用权限中允许‘附近的设备’，返回后会自动重新检查。")
        }
    if (showServerSettings) AlertDialog(
        onDismissRequest = { showServerSettings = false },
        title = { Text("连接设置") },
        text = { OutlinedTextField(serverAddress, { serverAddress = it }, label = { Text("宴序服务地址") }, singleLine = true) },
        confirmButton = { TextButton(onClick = {
            runCatching { com.yanxu.android.data.ApiEndpoint.saveForNextLaunch(context, serverAddress) }
                .onSuccess { showServerSettings = false; android.widget.Toast.makeText(context, "服务地址已保存，请重新打开应用。", android.widget.Toast.LENGTH_LONG).show() }
                .onFailure { android.widget.Toast.makeText(context, it.message ?: "地址无效", android.widget.Toast.LENGTH_LONG).show() }
        }) { Text("保存") } },
        dismissButton = { TextButton(onClick = { showServerSettings = false }) { Text("取消") } },
    )
    }
}
