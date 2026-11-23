package com.yanxu.android.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.FarmButton
import com.yanxu.android.ui.components.FarmHeader
import com.yanxu.android.ui.components.FarmPanel

@Composable
internal fun AccountLoginPage(
    busy: Boolean,
    reset: Int = 0,
    error: String?,
    onLogin: (username: String, password: String) -> Unit,
    onRegister: (username: String, password: String) -> Unit,
    onServerSettings: () -> Unit,
) {
    var registering by rememberSaveable { mutableStateOf(false) }
    var username by remember(reset) { mutableStateOf("") }
    var password by remember(reset) { mutableStateOf("") }
    var confirmation by remember(reset) { mutableStateOf("") }
    val validName = Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]{2,39}").matches(username.trim())
    val enabled = !busy && validName && if (registering) password.length in 12..128 && confirmation == password
        else password.isNotEmpty() && password.length <= 128

    fun submit() {
        if (!enabled) return
        if (registering) onRegister(username.trim(), password) else onLogin(username.trim(), password)
    }

    FarmhouseTheme {
        Column(Modifier.fillMaxSize().background(FarmColors.Paper)) {
            FarmHeader("宴序", decorate = true)
            BoxWithConstraints(
                Modifier.weight(1f).fillMaxWidth().imePadding().navigationBarsPadding(),
            ) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    FarmPanel(Modifier.widthIn(max = 440.dp).fillMaxWidth(), padding = 20.dp) {
                        Text(if (registering) "创建账号" else "登录宴序", style = MaterialTheme.typography.titleLarge)
                        val fieldColors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = FarmColors.Surface, focusedContainerColor = FarmColors.Surface,
                            unfocusedBorderColor = FarmColors.Border, focusedBorderColor = FarmColors.Olive,
                        )
                        OutlinedTextField(username, { if (it.length <= 40) username = it },
                            Modifier.fillMaxWidth().testTag("account-username"), enabled = !busy,
                            label = { Text("账号") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next), colors = fieldColors)
                        OutlinedTextField(password, { if (it.length <= 128) password = it },
                            Modifier.fillMaxWidth().testTag("account-password"), enabled = !busy,
                            label = { Text(if (registering) "密码（12–128 位）" else "密码") },
                            singleLine = true, visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (registering) ImeAction.Next else ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { submit() }), colors = fieldColors)
                        if (registering) {
                            OutlinedTextField(confirmation, { if (it.length <= 128) confirmation = it },
                                Modifier.fillMaxWidth().testTag("account-password-confirm"), enabled = !busy,
                                label = { Text("确认密码") }, singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                                keyboardActions = KeyboardActions(onDone = { submit() }), colors = fieldColors)
                        }
                        error?.let {
                            Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = FarmColors.Error)
                        }
                        FarmButton(if (registering) "注册并登录" else "登录", ::submit,
                            Modifier.testTag("account-submit"), enabled = enabled, busy = busy)
                        TextButton(enabled = !busy, modifier = Modifier.testTag("account-mode-toggle"), onClick = {
                            registering = !registering
                            password = ""
                            confirmation = ""
                        }) { Text(if (registering) "已有账号？返回登录" else "注册新账号") }
                    }
                    TextButton(enabled = !busy, onClick = onServerSettings) { Text("连接设置") }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AccountLoginPreview() {
    AccountLoginPage(busy = false, error = null, onLogin = { _, _ -> }, onRegister = { _, _ -> }, onServerSettings = {})
}
