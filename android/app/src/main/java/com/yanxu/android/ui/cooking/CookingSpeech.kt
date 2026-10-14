package com.yanxu.android.ui.cooking

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yanxu.android.data.*
import kotlinx.coroutines.delay
import java.util.Locale

/** Optional, foreground-only system speech. It never advances a task or changes inventory. */
@Composable fun cookingSpeechStatus(mealId:Long,enabled:Boolean,current:CookingTask?,next:CookingTask?,running:List<CookingTask>,fetchedAt:Long):String? {
    val context=LocalContext.current
    val owner=LocalLifecycleOwner.current
    var engine by remember{mutableStateOf<TextToSpeech?>(null)}
    var ready by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    var spoken by rememberSaveable(mealId){mutableStateOf("")}
    var alerted by rememberSaveable(mealId){mutableStateOf("")}
    val nowCurrent by rememberUpdatedState(current)
    val nowNext by rememberUpdatedState(next)
    val nowRunning by rememberUpdatedState(running)
    val nowFetched by rememberUpdatedState(fetchedAt)
    DisposableEffect(enabled,owner){
        ready=false;error=null
        if(!enabled){onDispose{}}
        else{
            var disposed=false
            val reader=TextToSpeech(context){status->Handler(Looper.getMainLooper()).post{
                if(!disposed){
                    val language=if(status==TextToSpeech.SUCCESS)engine?.setLanguage(Locale.SIMPLIFIED_CHINESE) else null
                    ready=language!=null&&language>=TextToSpeech.LANG_AVAILABLE
                    if(!ready)error="这台设备的中文朗读暂不可用，可在系统文字转语音设置中添加中文语音。"
                }
            }}
            engine=reader
            val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_PAUSE)reader.stop()}
            owner.lifecycle.addObserver(observer)
            onDispose{disposed=true;owner.lifecycle.removeObserver(observer);reader.stop();reader.shutdown();engine=null;ready=false}
        }
    }
    LaunchedEffect(enabled,ready,owner){
        if(enabled&&ready)owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
            while(true){
                val task=nowCurrent
                val key=task?.let{"${it.id}:${it.state}"}.orEmpty()
                if(task!=null&&key!=spoken){
                    val text="${if(task.state=="RUNNING")"当前"else"接下来"}，${task.dish}，${task.title}。${task.completionCriteria}${nowNext?.let{"。下一步，${it.dish}，${it.title}"}.orEmpty()}"
                    if(engine?.speak(text,TextToSpeech.QUEUE_FLUSH,null,"step-$key")==TextToSpeech.SUCCESS)spoken=key
                    else error="朗读未开始，请检查系统语音与媒体音量。"
                }
                nowRunning.filter{it.state=="RUNNING"&&remainingSeconds(it.remaining,nowFetched,SystemClock.elapsedRealtime())==0L}.forEach{due->
                    val dueKey="|${due.id}|"
                    if(!alerted.contains(dueKey)){
                        if(engine?.speak("${due.dish}的${due.title}，计时已到，请检查。${due.completionCriteria}",TextToSpeech.QUEUE_ADD,null,"due-${due.id}")==TextToSpeech.SUCCESS)alerted+=dueKey
                    }
                }
                delay(1000)
            }
        }
    }
    return if(enabled)error else null
}
