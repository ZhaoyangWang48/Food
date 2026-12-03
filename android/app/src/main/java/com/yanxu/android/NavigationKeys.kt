package com.yanxu.android
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable
@Serializable data object Main:NavKey
@Serializable data class Detail(val page:String,val mealId:Long?=null,val itemId:Long?=null,val requestInitialAi:Boolean=false):NavKey
