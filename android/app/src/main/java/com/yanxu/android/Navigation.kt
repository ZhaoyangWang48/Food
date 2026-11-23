package com.yanxu.android
import androidx.compose.runtime.Composable
import com.yanxu.android.ui.main.MainScreen
@Composable fun MainNavigation(accountName:String,onLogout:()->Unit,onExpired:()->Unit){ MainScreen(accountName=accountName,onLogout=onLogout,onExpired=onExpired) }
