package com.yanxu.android.ui.records
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@Composable fun PhotoScreen(vm:FoodViewModel){
    val meal=vm.state.meal?:return;val context=LocalContext.current
    var photos by remember{mutableStateOf(emptyList<JSONObject>())}
    var totals by remember{mutableStateOf<JSONObject?>(null)}
    var selected by rememberSaveable{mutableStateOf<Long?>(null)}
    var recipe by rememberSaveable(selected){mutableStateOf("")}
    var servings by rememberSaveable(selected){mutableStateOf("")}
    var analysis by remember{mutableStateOf<JSONObject?>(null)}
    var refresh by remember{mutableIntStateOf(0)}
    var tab by rememberSaveable{mutableIntStateOf(0)}
    var error by remember{mutableStateOf<String?>(null)}
    var loading by remember{mutableStateOf(true)}
    var storageUnavailable by remember { mutableStateOf(false) }
    var delete by remember{mutableStateOf(false)}
    var permission by remember{mutableStateOf(false)}
    var sources by remember{mutableStateOf<List<JSONObject>?>(null)}
    val reportDirty=LocalEditorDirty.current
    val registerSave = LocalEditorSave.current
    var modified by rememberSaveable{mutableStateOf(false)}
    var pendingPhoto by rememberSaveable{mutableStateOf<Long?>(null)}
    LaunchedEffect(modified){reportDirty(modified)}
    val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)vm.action("照片已上传",onSuccess={refresh++}){LocalApi.uploadPhoto(context,meal.id,uri)}}
    LaunchedEffect(meal.id, refresh) {
        loading = true
        try {
            photos = LocalApi.arrayRequest("/meals/${meal.id}/photos").objects()
            totals = LocalApi.objectRequest("GET", "/meals/${meal.id}/nutrition")
            storageUnavailable = false
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            storageUnavailable = e is ApiException && e.status == 404
            error = if (storageUnavailable) "当前连接未启用照片服务。" else readableError(e)
        } finally {
            loading = false
        }
    }
    LaunchedEffect(selected, totals) {
        if (!modified) {
            val entry = totals?.list("entries")?.find { it.optLong("photoId") == selected }
            analysis = null
            recipe = entry?.str("recipeId").orEmpty()
            servings = entry?.str("consumedServings").orEmpty()
        }
    }
    val canSave = selected != null && recipe.toLongOrNull() != null && servings.toBigDecimalOrNull()?.signum() == 1 && !storageUnavailable
    fun saveFoodEntry(nextPhoto: Long? = null) {
        val id = selected ?: return
        vm.action("食用记录已确认", onSuccess = {
            modified = false
            reportDirty(false)
            refresh++
            if (nextPhoto != null) {
                pendingPhoto = null
                selected = nextPhoto
            }
        }) {
            LocalApi.objectRequest("PUT", "/meals/${meal.id}/photos/$id/food-entry",
                JSONObject().put("recipeId", recipe.toLong()).put("consumedServings", positiveNumber(servings, "食用份数")))
        }
    }
    val saveLatest by rememberUpdatedState(newValue = { saveFoodEntry() })
    DisposableEffect(registerSave, modified, canSave) {
        if (modified && canSave) registerSave { saveLatest() }
        onDispose { if (modified && canSave) registerSave(null) }
    }
    FarmPage {
        Text(meal.title,style=MaterialTheme.typography.headlineSmall,
            maxLines=2,overflow=TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FarmChoice("照片记录", tab == 0, { tab = 0 }, Modifier.weight(1f))
            FarmChoice("营养参考", tab == 1, { tab = 1 }, Modifier.weight(1f))
        }
        (error?:vm.state.error)?.let{Notice(it){refresh++}}
        if(loading)BusyState()
        if(tab==0){
            key(meal.id) {
                val uploaded = vm.cameraUpload?.takeIf { it.mealId == meal.id }
                MealCameraCapture(
                    enabled = !loading && error == null && !modified,
                    busy = vm.state.submitting,
                    uploadError = vm.state.error,
                    uploadedUri = uploaded?.uri,
                    onUploadAcknowledged = {
                        uploaded?.let {
                            selected = it.photoId
                            refresh++
                            vm.acknowledgeCameraUpload(it)
                        }
                    },
                ) { uri -> vm.uploadCapturedPhoto(meal.id, uri) }
            }
            FarmButton("选择照片上传", { permission = true }, enabled = !loading && error == null,
                busy = vm.state.submitting, icon = Glyph.Camera)
            if (photos.isEmpty() && !loading && error == null) Text("还没有照片，可记录本餐成菜。", color = FarmColors.Quiet)
            LazyRow(horizontalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(vertical=8.dp)){
                itemsIndexed(photos,key={_,photo->photo.getLong("id")}){i,photo->
                    val id=photo.getLong("id")
                    val shape=RoundedCornerShape(12.dp)
                    Column(Modifier.width(156.dp).clip(shape).background(if(selected==id)FarmColors.Selected else FarmColors.Surface)
                        .border(if(selected==id)2.dp else 1.dp,if(selected==id)FarmColors.Olive else FarmColors.Border,shape)
                        .clickable(role=Role.Button){if(modified)pendingPhoto=id else selected=id}
                        .semantics{this.selected=selected==id}.padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                        PrivatePhoto(meal.id,id,thumbnail=true)
                        Text("照片 ${i+1}",style=MaterialTheme.typography.titleSmall)
                        if(photo.str("createdAt").isNotBlank())Text(displayTime(photo.str("createdAt")),style=MaterialTheme.typography.bodySmall,color=FarmColors.Quiet)
                        val entry=totals?.list("entries")?.find{it.optLong("photoId")==id}
                        Text(if(entry==null)"尚未确认食用记录" else meal.items.find{it.recipeId==entry.optLong("recipeId")}?.name?:"已确认食用记录",style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
            selected?.let{id->
                PrivatePhoto(meal.id,id)
                FarmPanel(Modifier.fillMaxWidth()){
                    Text("人工确认",style=MaterialTheme.typography.titleLarge)
                    Text("同一份食物请只确认一张代表照片，以免重复累计。",style=MaterialTheme.typography.bodyMedium,color=FarmColors.Quiet)
                    ChoiceField("本餐菜品",recipe,meal.items.map{it.recipeId.toString() to it.name}){recipe=it;modified=true}
                    InputField("实际食用份数（菜谱份数）",servings,{servings=it;modified=true},numeric=true)
                    FarmButton("确认菜品与份数", { saveFoodEntry() }, enabled = canSave, busy = vm.state.submitting)
                    ActionButton("分析照片",{vm.action("照片分析状态已更新"){analysis=LocalApi.objectRequest("POST","/meals/${meal.id}/photos/$id/analyze")}},primary=false,busy=vm.state.submitting)
                    Text("此操作会调用已配置的模型，仅分析可见线索，不能判断食品安全。",style=MaterialTheme.typography.bodyMedium,color=FarmColors.Quiet)
                    ActionButton("查询分析状态",{vm.action("分析状态已更新",refreshBeforeSuccess=false){analysis=LocalApi.objectRequest("GET","/meals/${meal.id}/photos/$id/analysis")}},primary=false,busy=vm.state.submitting)
                    analysis?.let{a->Text("分析：${statusLabel(a.str("status"))}");Text("AI 候选：${meal.items.find{it.recipeId==a.optLong("candidateRecipeId")}?.name?:"尚无候选"}");a.textList("observations").forEach{Text(it)};a.textList("needsReview").forEach{Text("需核对：$it")}}
                    TextButton(onClick={delete=true}){Text("删除照片及相关记录")}
                }
            }
        }else{
            totals?.let{t->FarmPanel(Modifier.fillMaxWidth()){
                Text("已知能量小计",style=MaterialTheme.typography.titleLarge)
                Text("${numberText(t.str("knownKcalSubtotal"))} kcal",style=MaterialTheme.typography.headlineLarge)
                Text("未知 ${t.optInt("unknownEntryCount")} 项 · 基于已人工确认的菜谱份数",style=MaterialTheme.typography.bodyMedium,color=FarmColors.Quiet)
                t.list("entries").forEach{entry->val n=entry.optJSONObject("nutrition");HorizontalDivider(color=FarmColors.Border);Text(meal.items.find{it.recipeId==entry.optLong("recipeId")}?.name?:"已确认菜品",style=MaterialTheme.typography.titleMedium);Text("${entry.str("consumedServings")} 份 · ${if(n?.str("status")=="UNKNOWN")"营养未知"else"${n?.str("kcal").orEmpty()} kcal"}");if(n!=null&&n.str("status")!="UNKNOWN")Text("蛋白质 ${numberText(n.str("proteinGrams"))} g · 脂肪 ${numberText(n.str("fatGrams"))} g · 碳水化合物 ${numberText(n.str("carbsGrams"))} g",style=MaterialTheme.typography.bodyMedium);if(n?.optBoolean("approximate")==true)Text("含近似匹配原料",style=MaterialTheme.typography.bodyMedium);n?.textList("sources")?.forEach{Text("依据：$it",style=MaterialTheme.typography.bodyMedium)};n?.textList("missingIngredients")?.forEach{Text(it,style=MaterialTheme.typography.bodyMedium)}}
                Text("配方估算不含实际烹饪损耗、隐含油盐与剩菜，不等于个人实际摄入。",style=MaterialTheme.typography.bodyMedium,color=FarmColors.Quiet)
            }}
            ActionButton("查看营养数据来源",{vm.action("来源已读取",refreshBeforeSuccess=false){sources=LocalApi.arrayRequest("/nutrition/ingredients").objects()}},primary=false,busy=vm.state.submitting)
            sources?.let{rows->SoftSurface(Modifier.fillMaxWidth()){rows.forEach{Text(it.str("ingredientName"),style=MaterialTheme.typography.titleMedium);Text(listOf(it.str("sourceSystem"),it.str("sourceRelease"),it.str("sourceFoodId"),it.str("sourceDescription"),it.str("sourceNote")).filter(String::isNotBlank).joinToString(" · "),style=MaterialTheme.typography.bodyMedium)}}}
        }
    }
    pendingPhoto?.let { target ->
        FarmUnsavedDialog("这张照片有未保存的食用记录。",
            onContinue = { pendingPhoto = null },
            onDiscard = { modified = false; selected = target; pendingPhoto = null },
            onSave = if (canSave) ({ saveFoodEntry(target) }) else null,
            busy = vm.state.submitting, error = vm.state.error)
    }
    if(permission)ConfirmDialog("选择本餐照片","照片将上传至当前连接的业务服务。上传不会自动调用模型；请仅上传你有权使用的照片。","选择照片",onDismiss={permission=false},onConfirm={permission=false;picker.launch(arrayOf("image/jpeg","image/png"))})
    if(delete&&selected!=null)ConfirmDialog("删除照片及相关记录？","同时撤销这张照片的分析和食用确认，营养小计会重新计算。","删除照片",vm.state.submitting,{delete=false},{vm.action("照片及相关记录已删除",onSuccess={delete=false;selected=null;modified=false;refresh++}){LocalApi.objectRequest("DELETE","/meals/${meal.id}/photos/$selected")}},error=vm.state.error)
}
private object MealPhotoCache{
    private val cache=object:LruCache<String,android.graphics.Bitmap>(12*1024*1024){override fun sizeOf(key:String,value:android.graphics.Bitmap)=value.allocationByteCount}
    private val downloads=Semaphore(3)
    suspend fun load(mealId:Long,id:Long):android.graphics.Bitmap=withContext(Dispatchers.IO){
        val key="$mealId/$id"
        cache.get(key)?:downloads.withPermit{
            cache.get(key)?:run{
                val bytes=LocalApi.photoBytes(mealId,id)
                val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                require(bounds.outWidth>0&&bounds.outHeight>0){"照片无法解码"}
                var sample=1
                while(maxOf(bounds.outWidth,bounds.outHeight)/sample>1024)sample*=2
                val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample})?:error("照片无法解码")
                cache.put(key,bitmap);bitmap
            }
        }
    }
}
@Composable private fun PrivatePhoto(mealId:Long,id:Long,thumbnail:Boolean=false){
    val key="$mealId/$id"
    var result by remember(key){mutableStateOf<Pair<String,android.graphics.Bitmap>?>(null)}
    var failure by remember(key){mutableStateOf<String?>(null)}
    var retry by remember(key){mutableIntStateOf(0)}
    LaunchedEffect(key,retry){
        try{result=key to MealPhotoCache.load(mealId,id);failure=null}
        catch(e:CancellationException){throw e}
        catch(e:Exception){failure=readableError(e)}
    }
    val bitmap=result?.takeIf{it.first==key}?.second
    val imageModifier=if(thumbnail)Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(12.dp))else Modifier.fillMaxWidth().heightIn(max=420.dp)
    if(bitmap!=null)Image(bitmap.asImageBitmap(),if(thumbnail)"本餐照片缩略图"else"本餐照片",imageModifier,contentScale=if(thumbnail)ContentScale.Crop else ContentScale.Fit)
    else if(failure!=null){if(thumbnail)TextButton(onClick={retry++}){Text("重试图片")}else Notice(failure!!){retry++}}
    else Box(imageModifier,contentAlignment=androidx.compose.ui.Alignment.Center){BusyState()}
}
