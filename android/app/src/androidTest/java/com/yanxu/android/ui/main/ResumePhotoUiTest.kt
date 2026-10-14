package com.yanxu.android.ui.main

import android.app.Application
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.*
import com.yanxu.android.theme.Theme
import com.yanxu.android.ui.records.PhotoScreen
import kotlinx.coroutines.runBlocking
import org.json.*
import org.junit.*

class ResumePhotoUiTest{
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val store=ViewModelStore()
    @After fun close(){ui.runOnUiThread{store.clear()}}
    @Test fun privatePhotoGalleryShowsThumbnailsSelectionAndDeletion(){
        Assume.assumeTrue("Isolated photos service only",ApiEndpoint.restBaseUrl.contains(":8084/"))
        val app=ui.activity.application as Application
        if(android.os.Build.VERSION.SDK_INT>=37)InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("pm grant ${app.packageName} android.permission.ACCESS_LOCAL_NETWORK").close()
        val vm=FoodViewModel(app).also{store.put("photos",it)}
        val ids=mutableListOf<Long>()
        val meal=runBlocking{LocalApi.objectRequest("POST","/meals",JSONObject().put("title","照片相册验收").put("occasion","家常便饭").put("guests",JSONArray().put(JSONObject().put("displayName","任意人员 1").put("ageGroup","未指定")))).getLong("id")}
        try{
            runBlocking{for(asset in listOf("recipe_photos/tomato_egg.jpg","recipe_photos/white_rice.jpg")){
                val file=java.io.File(app.cacheDir,asset.substringAfterLast('/'))
                app.assets.open(asset).use{input->file.outputStream().use{output->input.copyTo(output)}}
                try{ids+=LocalApi.uploadPhoto(app,meal,Uri.fromFile(file)).getLong("id")}finally{file.delete()}
            }}
            ui.runOnUiThread{vm.select(meal)};ui.waitUntil(20000){vm.state.meal?.id==meal&&!vm.state.loading}
            ui.setContent{Theme{PhotoScreen(vm)}}
            ui.waitUntil(20000){ui.onAllNodesWithContentDescription("本餐照片缩略图").fetchSemanticsNodes().size==2}
            ui.onNodeWithText("照片 1").performClick()
            ui.waitUntil(20000){ui.onAllNodesWithContentDescription("本餐照片").fetchSemanticsNodes().size==1}
            ui.onNodeWithText("删除照片及相关记录").performScrollTo().performClick()
            ui.onNodeWithText("删除照片").performClick()
            ui.waitUntil(20000){runBlocking{LocalApi.arrayRequest("/meals/$meal/photos").length()==1}}
            ui.waitUntil(20000){ui.onAllNodesWithContentDescription("本餐照片缩略图").fetchSemanticsNodes().size==1}
        }finally{runBlocking{ids.forEach{id->try{LocalApi.objectRequest("DELETE","/meals/$meal/photos/$id")}catch(e:ApiException){if(e.status!=404)throw e}}}}
    }
}

