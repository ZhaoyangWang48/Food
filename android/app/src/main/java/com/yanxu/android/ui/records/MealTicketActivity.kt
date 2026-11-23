package com.yanxu.android.ui.records

import android.Manifest
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.unit.*
import androidx.compose.ui.platform.testTag
import com.yanxu.android.data.*
import com.yanxu.android.theme.Theme
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.time.LocalDate

class MealTicketActivity:ComponentActivity() {
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        ApiEndpoint.initialize(applicationContext)
        KitchenSecrets.configure(applicationContext)
        val mealId=intent.getLongExtra("mealId",-1)
        setContent{Theme{FarmPage{BusyState()}}}
        lifecycleScope.launch {
            try {
                val store=AccountSessionStore(applicationContext)
                val token=store.load() ?: throw ApiException(401,"请先登录宴序账号。")
                val session=AccountApi().restore(token)
                ApiEndpoint.setAccountScope(session.account.id)
                LocalApi.setAccountSession(session.token)
                setContent{Theme{TicketScreen(mealId){finish()}}}
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                LocalApi.setAccountSession(null)
                setContent{Theme{FarmPage{
                    Notice("登录状态已失效，请返回宴序重新登录。")
                    ActionButton("返回",{finish()},primary=false)
                }}}
            }
        }
    }
    companion object {fun open(context:Context,mealId:Long){context.startActivity(Intent(context,MealTicketActivity::class.java).putExtra("mealId",mealId))}}

    @Composable private fun TicketScreen(mealId:Long,close:()->Unit) {
        val scope=rememberCoroutineScope()
        val drafts=remember{getSharedPreferences(com.yanxu.android.data.ApiEndpoint.scopedName("ticket-drafts"),Context.MODE_PRIVATE)}
        var raw by rememberSaveable {mutableStateOf("")}
        var saved by rememberSaveable {mutableStateOf("")}
        var revision by rememberSaveable {mutableLongStateOf(0)}
        var mode by rememberSaveable {mutableStateOf("loading")}
        var error by remember {mutableStateOf("")}
        var notice by remember {mutableStateOf("")}
        var busy by remember {mutableStateOf(false)}
        var discard by remember {mutableStateOf(false)}
        var pendingBody by rememberSaveable {mutableStateOf("")}
        var pendingId by rememberSaveable {mutableStateOf("")}
        var reload by remember {mutableIntStateOf(0)}
        var image by remember {mutableStateOf<TicketRenderer.Rendered?>(null)}
        var imageKey by remember {mutableStateOf("")}
        val scroll=rememberScrollState()
        val reveal=remember {Animatable(0f)}
        val stampScale=remember {Animatable(1f)}
        val reduced=Settings.Global.getFloat(contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f
        val dirty=raw.isNotBlank()&&raw!=saved&&(mode=="edit"||mode=="stamp"||mode=="printing")
        fun leave(){if(busy)return;if(dirty)discard=true else close()}
        BackHandler{leave()}
        LaunchedEffect(reload){
            if(raw.isNotBlank()&&reload==0){if(mode=="saving")mode="stamp";return@LaunchedEffect}
            mode="loading";error=""
            try {
                val old=try{LocalApi.objectRequest("GET","/meals/$mealId/ticket")}catch(e:ApiException){if(e.status==404)null else throw e}
                if(old!=null){revision=old.getLong("revision");raw=old.getJSONObject("document").toString();saved=raw;mode="finished"}
                else{
                    val source=LocalApi.objectRequest("GET","/meals/$mealId/ticket/source")
                    val keys=source.list("people").map{it.getString("key")}
                    val options=JSONObject().put("people",JSONArray(keys)).put("namedPeople",JSONArray(keys)).put("dishes",JSONArray(source.list("dishes").map{it.getLong("id")}))
                        .put("date",if(source.isNull("serveDate"))"" else source.getString("serveDate")).put("message","").put("nextDish","").put("stamp","一起吃饭")
                    raw=JSONObject().put("source",source).put("options",options).put("templateVersion",1).toString();saved=raw;mode="edit"
                }
                val draft=runCatching{JSONObject(drafts.getString("$mealId",null) ?: "")}.getOrNull()
                if(draft!=null&&draft.optLong("revision")==revision){
                    val doc=JSONObject(raw);doc.put("options",draft.getJSONObject("options"));raw=doc.toString();mode="edit"
                    pendingId=draft.optString("pendingId");pendingBody=draft.optString("pendingBody");notice="已恢复本机未保存的编辑"
                }else if(draft!=null)notice="饭票已有更新，已打开最新保存版本；旧草稿未覆盖成品"
            }catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e);mode="error"}
        }
        val stamped=mode=="finished" || mode=="saving" || mode=="replay"
        LaunchedEffect(raw,stamped){
            if(raw.isBlank())return@LaunchedEffect
            val key="$raw|$stamped"
            try{val next=withContext(Dispatchers.Default){TicketRenderer.render(this@MealTicketActivity,JSONObject(raw),stamped)};image=next;imageKey=key}
            catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}
        }
        LaunchedEffect(mode){if(mode=="printing"){
            scroll.scrollTo(0);reveal.snapTo(0f);reveal.animateTo(1f,tween(if(reduced)0 else 4800,easing=LinearEasing));mode="stamp"
        }}
        fun storeDraft(){drafts.edit().putString("$mealId",JSONObject().put("revision",revision).put("options",JSONObject(raw).getJSONObject("options")).put("pendingId",pendingId).put("pendingBody",pendingBody).toString()).commit()}
        fun update(block:(JSONObject)->Unit){val doc=JSONObject(raw);block(doc.getJSONObject("options"));raw=doc.toString();storeDraft();error="";notice=""}
        fun selected(o:JSONObject,key:String)=o.getJSONArray(key).let{a->(0 until a.length()).map{a.get(it).toString()}}
        fun save(stamp:String){
            if(busy)return
            update{it.put("stamp",stamp)}
            busy=true;error="";mode="saving"
            scope.launch {
                try {
                    stampScale.snapTo(if(reduced)1f else 1.45f)
                    stampScale.animateTo(1f,spring(dampingRatio=.55f,stiffness=500f))
                    val options=JSONObject(raw).getJSONObject("options")
                    val signature="$revision:${options}"
                    if(signature!=pendingBody){pendingBody=signature;pendingId=UUID.randomUUID().toString()}
                    storeDraft()
                    val result=LocalApi.objectRequest("PUT","/meals/$mealId/ticket",JSONObject().put("expectedRevision",revision).put("requestId",pendingId).put("options",options))
                    revision=result.getLong("revision");raw=result.getJSONObject("document").toString();saved=raw;mode="finished";notice="饭票已保存在本餐记录中";pendingId="";pendingBody=""
                    drafts.edit().remove("$mealId").commit()
                }catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e);mode="stamp"}finally{busy=false}
            }
        }
        fun export(share:Boolean){
            if(busy||mode!="finished")return
            busy=true;error=""
            scope.launch {
                try {
                    check(imageKey=="$raw|true"){"饭票图片正在更新，请稍后重试"}
                    val bitmap=image?.bitmap ?: error("饭票图片尚未生成，请稍后重试")
                    val file=withContext(Dispatchers.IO){TicketExport.file(this@MealTicketActivity,mealId,revision,bitmap)}
                    if(share)TicketExport.share(this@MealTicketActivity,file)
                    else {withContext(Dispatchers.IO){TicketExport.save(this@MealTicketActivity,file)};notice="已保存到相册 · Pictures/宴序"}
                }catch(e:Exception){error=readableError(e)}finally{busy=false}
            }
        }
        val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->if(granted)export(false) else error="未获得相册写入权限，可以重试或使用分享饭票"}
        Surface(Modifier.fillMaxSize(),color=Color(0xFFF0E9D9)){
            Column(Modifier.safeDrawingPadding().imePadding().verticalScroll(scroll).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                TextButton(onClick={leave()},enabled=!busy){Text("返回餐后记录")}
                Text("像素饭票",style=MaterialTheme.typography.headlineLarge)
                if(error.isNotBlank()){Text(error,color=Color(0xFFA1402C));if(mode=="error")ActionButton("重新读取",{reload++})}
                if(notice.isNotBlank())Text(notice)
                if(mode=="loading")CircularProgressIndicator()
                if(raw.isNotBlank()&&mode!="loading"&&mode!="error"){
                    val doc=JSONObject(raw);val source=doc.getJSONObject("source");val o=doc.getJSONObject("options")
                    if(mode=="edit"){
                        Text(source.getString("title"),style=MaterialTheme.typography.titleLarge)
                        OutlinedTextField(o.getString("date"),{value->update{it.put("date",value)}},label={Text("用餐日期 YYYY-MM-DD")},singleLine=true,modifier=Modifier.fillMaxWidth())
                        Text("留下哪些人 · 点击头像切换称呼",style=MaterialTheme.typography.titleMedium)
                        source.list("people").forEach{p->val key=p.getString("key");val picked=key in selected(o,"people")
                            Row(Modifier.testTag("person-${p.getLong("id")}"),verticalAlignment=Alignment.CenterVertically){
                                Checkbox(picked,{yes->update{op->op.put("people",JSONArray(if(yes)selected(op,"people")+key else selected(op,"people")-key));op.put("namedPeople",JSONArray(if(yes)selected(op,"namedPeople")+key else selected(op,"namedPeople")-key))}})
                                PixelAsset(p.getString("assetKey"),p.getString("name"),Modifier.size(48.dp).clickable(enabled=picked){update{op->val names=selected(op,"namedPeople");op.put("namedPeople",JSONArray(if(key in names)names-key else names+key))}})
                                Column{Text(p.getString("name"));Text(if(key in selected(o,"namedPeople"))"显示称呼" else "仅显示头像",style=MaterialTheme.typography.bodySmall)}
                            }
                        }
                        Text("留下哪些菜",style=MaterialTheme.typography.titleMedium)
                        source.list("dishes").forEach{d->val id=d.getLong("id");Row(Modifier.testTag("dish-$id"),verticalAlignment=Alignment.CenterVertically){
                            Checkbox(id.toString() in selected(o,"dishes"),{yes->update{op->val ids=selected(op,"dishes").map{it.toLong()};op.put("dishes",JSONArray(if(yes)ids+id else ids-id))}});Text(d.getString("name"))
                        }}
                        OutlinedTextField(o.getString("message"),{v->if(v.codePointCount(0,v.length)<=100)update{it.put("message",v)}},label={Text("给这一顿写句话（选填）")},supportingText={Text("${o.getString("message").codePointCount(0,o.getString("message").length)} / 100")},modifier=Modifier.fillMaxWidth())
                        OutlinedTextField(o.getString("nextDish"),{v->if(v.codePointCount(0,v.length)<=30)update{it.put("nextDish",v)}},label={Text("下次想吃什么（选填，30字）")},modifier=Modifier.fillMaxWidth())
                        ActionButton("点击出票",{
                            val validDate=o.getString("date").matches(Regex("\\d{4}-\\d{2}-\\d{2}"))&&runCatching{LocalDate.parse(o.getString("date"))}.isSuccess
                            if(!validDate)error="请填写有效用餐日期 YYYY-MM-DD"
                            else if(selected(o,"people").isEmpty()&&selected(o,"dishes").isEmpty())error="至少留下一位人物或一道菜"
                            else{error="";mode="printing"}
                        },enabled=image!=null&&imageKey=="$raw|$stamped")
                        Text("饭票预览",style=MaterialTheme.typography.titleMedium)
                    }
                    if(mode=="printing"){
                        Column(Modifier.fillMaxWidth().background(Color(0xFF66513D)).padding(18.dp)){
                            Text("YANXU  /  记忆打印机",color=Color(0xFFFFF6DE));Spacer(Modifier.height(10.dp));Box(Modifier.fillMaxWidth().height(8.dp).background(Color(0xFF30271F)))
                        }
                        ActionButton("直接查看完整饭票",{mode="stamp"},primary=false)
                    }
                    image?.let{rendered->
                        BoxWithConstraints(Modifier.fillMaxWidth()){
                            val height=maxWidth*(rendered.bitmap.height/640f)
                            val fraction=if(mode=="printing"||mode=="replay")reveal.value else 1f
                            Image(rendered.bitmap.asImageBitmap(),"${source.getString("title")}的完整像素饭票",Modifier.fillMaxWidth().height(height*fraction).clipToBounds()
                                .pointerInput(mode,rendered.stampTop){detectTapGestures{point->
                                    val top=rendered.stampTop*size.width/640f
                                    if(mode=="stamp"&&point.y in top..(top+140*size.width/640f))scope.launch{scroll.animateScrollTo(scroll.maxValue)}
                                }}
                                .drawWithContent{
                                    drawContent()
                                    if(mode=="saving"){
                                        val ratio=size.width/640f;val top=rendered.stampTop*ratio
                                        drawRect(Color(0xFFFFF6DE),Offset(180*ratio,top),Size(280*ratio,140*ratio))
                                        withTransform({scale(stampScale.value,stampScale.value,Offset(size.width/2,top+70*ratio))}){
                                            drawImage(rendered.bitmap.asImageBitmap(),srcOffset=IntOffset(180,rendered.stampTop),srcSize=IntSize(280,140),dstOffset=IntOffset((180*ratio).toInt(),top.toInt()),dstSize=IntSize((280*ratio).toInt(),(140*ratio).toInt()))
                                        }
                                    }
                                },contentScale=androidx.compose.ui.layout.ContentScale.FillWidth,alignment=Alignment.TopCenter)
                        }
                    }
                    if(mode=="stamp"){
                        Text("选一枚章，亲手盖上",style=MaterialTheme.typography.titleLarge)
                        listOf("一起吃饭","家常好味","下次再聚").forEach{s->ActionButton(s,{save(s)},enabled=!busy)}
                        ActionButton("返回编辑",{mode="edit"},primary=false)
                    }
                    if(mode=="saving")CircularProgressIndicator()
                    if(mode=="finished"){
                        ActionButton("保存图片",{if(Build.VERSION.SDK_INT<=28&&checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)!=PackageManager.PERMISSION_GRANTED)permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)else export(false)},busy=busy)
                        ActionButton("分享饭票",{export(true)},primary=false,enabled=!busy)
                        ActionButton("再次编辑",{mode="edit";notice="";scope.launch{scroll.scrollTo(0)}},primary=false,enabled=!busy)
                        ActionButton("重播出票",{mode="replay";notice=""},primary=false,enabled=!busy)
                    }
                    if(mode=="replay"){
                        // Replay is local only: restore finished state without calling save.
                        LaunchedEffect(Unit){scroll.scrollTo(0);reveal.snapTo(0f);reveal.animateTo(1f,tween(if(reduced)0 else 4800,easing=LinearEasing));mode="finished"}
                        ActionButton("直接查看成品",{mode="finished"},primary=false)
                    }
                }
            }
        }
        if(discard)AlertDialog(onDismissRequest={discard=false},title={Text("放弃未保存的修改？")},text={Text("已保存的饭票仍保留在本餐记录中。")},confirmButton={TextButton(onClick={drafts.edit().remove("$mealId").commit();close()}){Text("放弃修改")}},dismissButton={TextButton(onClick={discard=false}){Text("继续编辑")}})
    }
}
