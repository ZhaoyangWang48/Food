package com.yanxu.android.ui.main
import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yanxu.android.data.*
import kotlinx.coroutines.*

internal data class CameraUpload(val mealId: Long, val uri: Uri, val photoId: Long)
data class FoodState(val loading:Boolean=true,val meals:List<MealData> = emptyList(),val meal:MealData?=null,val shopping:ShoppingData?=null,val schedule:ScheduleData?=null,val fetchedAt:Long=0,val error:String?=null,val submitting:Boolean=false,val receipt:String?=null)
class FoodViewModel @JvmOverloads constructor(app:Application,val repository:FoodRepository=FoodRepository()):AndroidViewModel(app) {
    private val prefs=app.getSharedPreferences(ApiEndpoint.scopedName("food-ui"),0)
    private val endpointInitialized=ApiEndpoint.initialize(app)
    private val selectedKey=ApiEndpoint.scopedName("current-meal")
    var state by mutableStateOf(FoodState());private set
    var reduceMotion by mutableStateOf(prefs.getBoolean("reduce-motion",false));private set
    var haptics by mutableStateOf(prefs.getBoolean("haptics",true));private set
    var speech by mutableStateOf(prefs.getBoolean("cooking-speech",false));private set
    private var selectedId:Long?=prefs.getLong(selectedKey,-1).takeIf{it>0}
    private var selectionRevision=0L
    private val cookingControllers=mutableMapOf<Long,CookingOperationController>()
    fun cookingActions(mealId:Long)=cookingControllers.getOrPut(mealId){CookingOperationController(mealId,repository,prefs,viewModelScope){refreshCooking(mealId)}}

    internal var cameraUpload by mutableStateOf<CameraUpload?>(null)
        private set

    internal fun uploadCapturedPhoto(mealId: Long, uri: Uri) {
        action("照片已上传", refreshBeforeSuccess = false) {
            val photoId = LocalApi.uploadPhoto(getApplication(), mealId, uri).getLong("id")
            cameraUpload = CameraUpload(mealId, uri, photoId)
        }
    }

    internal fun acknowledgeCameraUpload(upload: CameraUpload) {
        if (cameraUpload == upload) cameraUpload = null
    }

    private val reads=RefreshQueue(viewModelScope){load()}
    init{KitchenSecrets.configure(app);refresh()}
    fun preferences(reduce:Boolean=reduceMotion,touch:Boolean=haptics,readSteps:Boolean=speech){reduceMotion=reduce;haptics=touch;speech=readSteps;prefs.edit().putBoolean("reduce-motion",reduce).putBoolean("haptics",touch).putBoolean("cooking-speech",readSteps).apply()}
    fun select(id:Long){selectionRevision++;selectedId=id;prefs.edit().putLong(selectedKey,id).apply();state=state.copy(meal=null,shopping=null,schedule=null,loading=true,error=null,receipt=null);refresh()}
    fun refresh() {reads.request()}
    private fun refreshCooking(id:Long) {
        val revision=selectionRevision
        viewModelScope.launch {
            try {
                val (meal,schedule)=coroutineScope {
                    val m=async { repository.meal(id) }
                    val s=async { repository.schedule(id) }
                    m.await() to s.await()
                }
                if(selectionRevision==revision && selectedId==id && meal.id==id && schedule.mealId==id && meal.version==schedule.mealVersion &&
                    meal.version >= (state.meal?.version ?: -1) && schedule.mealVersion >= (state.schedule?.mealVersion ?: -1)) {
                    state=state.copy(meal=meal,schedule=schedule,fetchedAt=SystemClock.elapsedRealtime(),error=null)
                }
            } catch(e:CancellationException){throw e} catch(_:Exception) { /* Full refresh below handles errors. */ }
            finally { if(selectionRevision==revision && selectedId==id) refresh() }
        }
    }
    private suspend fun load() {
        val requested=selectedId
        val revision=selectionRevision
        try {
            val meals=repository.meals()
            val id=requested?.takeIf{key->meals.any{it.id==key}}?:meals.filter{it.status !in listOf("COMPLETED","CANCELLED")}.singleOrNull()?.id
            if(selectionRevision!=revision)return
            state=state.copy(meals=meals)
            val meal=id?.let{repository.meal(it)}
            if(selectionRevision!=revision)return
            val shopping=id?.let{repository.shopping(it)}
            if(selectionRevision!=revision)return
            val schedule=id?.let{repository.schedule(it)}
            if(selectionRevision==revision){
                selectedId=id
                prefs.edit().apply{if(id!=null)putLong(selectedKey,id)else remove(selectedKey)}.apply()
                val newerCurrent = state.meal?.takeIf { it.id == id && meal != null && it.version > meal.version }
                val keepSchedule = newerCurrent != null || (state.schedule?.mealId == id && schedule != null && state.schedule!!.mealVersion > schedule.mealVersion)
                state=state.copy(loading=false,meals=meals,meal=newerCurrent ?: meal,shopping=shopping,
                    schedule=if(keepSchedule) state.schedule else schedule,
                    fetchedAt=if(keepSchedule) state.fetchedAt else SystemClock.elapsedRealtime(),error=null)
            }
        } catch(e:CancellationException){throw e} catch(e:Exception){
            if(selectionRevision==revision)state=state.copy(loading=false,error=if(e is java.net.SocketTimeoutException)"读取超时，当前保留上次确认的内容。请重新连接"else readableError(e))
        }
    }
    fun action(receipt:String="已保存",onSuccess:()->Unit={},refreshBeforeSuccess:Boolean=true,block:suspend()->Unit) {
        if(state.submitting)return
        state=state.copy(submitting=true,error=null,receipt=null)
        viewModelScope.launch {
            val saved = try {
                block()
                if (refreshBeforeSuccess) reads.request().await()
                state = state.copy(receipt = receipt)
                true
            }
            catch(e:CancellationException){throw e}
            catch(e:Exception){val message=readableError(e);reads.request().await();state=state.copy(error=message);false}
            finally{state=state.copy(submitting=false)}
            if (saved) onSuccess()
        }
    }
    fun clearReceipt(){state=state.copy(receipt=null)}
}
fun readableError(e:Throwable):String=when(e){
    is java.net.ConnectException->"无法连接聚餐服务。请检查服务器是否运行，并在“我的 → 连接与版本”检查地址"
    is java.net.UnknownHostException->"无法解析服务地址。请检查网络与‘我的 → 连接与版本’中的地址"
    is SecurityException->"本地网络访问未获允许。请在系统应用设置中允许‘附近的设备’，返回软件后重试"
    is java.net.ProtocolException,is java.io.EOFException->"服务响应未完整读取。请重新连接核实当前状态，避免重复提交上次操作"
    is java.net.SocketTimeoutException->"请求超时，结果待确认。请先刷新正式状态，输入已保留"
    is java.io.IOException->if(e.message?.contains("unexpected end of stream",ignoreCase=true)==true)"服务连接已中断，请重新连接"else userMessage(e.message, "服务连接中断，请重试")
    else->userMessage(e.message, "操作未完成，请重试")
}

