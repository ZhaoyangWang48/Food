package com.yanxu.android.ui.records
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.util.UUID

@Composable fun AiReviewScreen(vm:FoodViewModel){
    val meal=vm.state.meal?:return
    val prefs=LocalContext.current.getSharedPreferences(ApiEndpoint.scopedName("food-ai-drafts"),0)
    val scope=rememberCoroutineScope()
    val prefix="meal-${meal.id}-"
    var workflow by rememberSaveable{mutableIntStateOf(prefs.getInt(prefix+"workflow",0))}
    var prompt by rememberSaveable{mutableStateOf(prefs.getString(prefix+"text","").orEmpty())}
    var operationKey by rememberSaveable{mutableStateOf(prefs.getString(prefix+"key","").orEmpty())}
    var draftId by rememberSaveable{mutableStateOf(prefs.getLong(prefix+"id",0))}
    var draft by remember{mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    var recipes by remember{mutableStateOf(emptyList<JSONObject>())}
    var occasion by rememberSaveable{mutableStateOf("")}
    var serveAt by rememberSaveable{mutableStateOf("")}
    var budget by rememberSaveable{mutableStateOf("")}
    var hydratedDraft by rememberSaveable { mutableLongStateOf(0L) }
    var reviewEdited by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit){try{recipes=LocalApi.arrayRequest("/recipes").objects()}catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}}
    LaunchedEffect(draftId){if(draftId>0)try{do{
        draft=LocalApi.objectRequest("GET","/meals/${meal.id}/ai/drafts/$draftId")
        if(draft?.str("status")=="RUNNING")delay(2000)
    }while(draft?.str("status")=="RUNNING")}catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}}
    LaunchedEffect(draftId, draft?.str("status")) {
        val loaded = draft ?: return@LaunchedEffect
        val result = loaded.optJSONObject("result") ?: return@LaunchedEffect
        if (loaded.str("workflow") == "SCENARIO" && hydratedDraft != draftId) {
            occasion = result.str("occasion")
            serveAt = result.str("serveAt")
            budget = result.str("budgetAmount")
            hydratedDraft = draftId
        }
    }
    fun request(){if(busy)return;busy=true;error=null
        if(operationKey.isBlank()){operationKey=UUID.randomUUID().toString();prefs.edit().putString(prefix+"key",operationKey).putString(prefix+"text",prompt).putInt(prefix+"workflow",workflow).apply()}
        scope.launch{try{
            val submitted=LocalApi.objectRequest("POST","/meals/${meal.id}/ai/${if(workflow==0)"scenario-drafts"else"menu-drafts"}",JSONObject().put("operationKey",operationKey).put("text",prompt))
            draft=submitted;draftId=submitted.getLong("id");prefs.edit().putLong(prefix+"id",draftId).apply()
        }catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}finally{busy=false}}
    }
    val suggestion = draft
    val markDirty = LocalEditorDirty.current
    val editing = reviewEdited || (operationKey.isBlank() && prompt.isNotBlank())
    LaunchedEffect(editing) { markDirty(editing) }
    FarmPage(footer = if (meal.status != "DRAFT") null else when {
        suggestion == null -> { {
            FarmButton(if (operationKey.isBlank()) "生成建议" else "恢复原请求", ::request,
                busy = busy, enabled = prompt.isNotBlank() && (workflow != 1 || meal.restrictionsConfirmed), icon = Glyph.Chef)
        } }
        suggestion.str("status") == "READY" -> { {
            FarmButton("确认采用建议", { vm.action("建议已采用", onSuccess = {
                draft = JSONObject(suggestion.toString()).put("status", "APPLIED")
                reviewEdited = false
            }) {
                val scenario = suggestion.str("workflow") == "SCENARIO"
                val body = JSONObject().put("expectedVersion", meal.version)
                if (scenario) {
                    require(occasion.isNotBlank()) { "请填写场景" }
                    body.put("occasion", occasion).put("serveAt", serveAt.ifBlank { null } ?: JSONObject.NULL)
                        .put("budgetAmount", nonNegativeNumber(budget, "预算") ?: JSONObject.NULL)
                }
                LocalApi.objectRequest("POST", "/meals/${meal.id}/ai/drafts/$draftId/${if (scenario) "apply-scenario" else "apply-menu"}", body)
            } }, busy = vm.state.submitting, enabled = suggestion.optLong("mealVersion") == meal.version, icon = Glyph.Check)
        } }
        else -> null
    }) {
        if(suggestion==null) Box(Modifier.fillMaxWidth(),contentAlignment=androidx.compose.ui.Alignment.Center) { Artwork(Art.Prep,Modifier.size(156.dp)) }
        Text(if(suggestion==null) "今天想怎么安排？" else "核对本餐建议",style=MaterialTheme.typography.headlineSmall)
        Text("${meal.title} · 建议确认后才会应用",style=MaterialTheme.typography.bodyMedium,color=FarmColors.Quiet)
        if(operationKey.isBlank()) {
            Segments(listOf("辅助填写场景","菜单建议"),workflow,{workflow=it})
            if (prompt.isBlank()) FarmRow("沿用本餐场合", Glyph.Home, { prompt = meal.occasion }, meal.occasion)
        }
        InputField("本餐要求",prompt,{prompt=it},multiline=true,enabled=operationKey.isBlank())
        (error?:vm.state.error)?.let{Notice(it)}
        if(meal.status!="DRAFT")Notice("仅准备中的聚餐可以应用场景与菜单建议。")
        else if (workflow == 1 && !meal.restrictionsConfirmed) Notice("核对本餐人员与限制后，即可生成菜单建议。")
        draft?.let{d->
            val state=d.str("status")
            FarmPanel(Modifier.fillMaxWidth()){
                Text(when(state){"READY"->"建议待审阅";"RUNNING"->"正在处理";else->statusLabel(state)},style=MaterialTheme.typography.titleLarge)
                if(state=="RUNNING")CircularProgressIndicator(Modifier.size(24.dp),color=FarmColors.Olive)
                if(d.str("errorCode").isNotBlank())Text(when(d.str("errorCode")){"INTERRUPTED"->"处理已中断，可查看原请求状态后重新发起。";"AI_DISABLED"->"当前服务未开启辅助模型，可继续手动填写。";else->"建议未能生成，请查询状态或继续手动填写。"})
                if(state=="READY"&&d.optLong("mealVersion")!=meal.version)Notice("本餐已变化，这份建议已过期。请重新审阅新的建议。")
                d.optJSONObject("result")?.let{result->
                    if(d.str("workflow")=="SCENARIO"){
                        Text("原场景：${meal.occasion}",style=MaterialTheme.typography.bodyMedium)
                        InputField("建议场景",occasion,{occasion=it; reviewEdited = true},enabled=state=="READY")
                        Text("原开饭时间：${displayTime(meal.serveAt)}",style=MaterialTheme.typography.bodyMedium)
                        if (state=="READY") DateTimeField(serveAt){serveAt=it; reviewEdited = true}
                        else Text(displayTime(serveAt), color = FarmColors.Quiet)
                        Text("原预算：${meal.budget?:"未设置"}",style=MaterialTheme.typography.bodyMedium)
                        InputField("建议预算（元，可不填）",budget,{budget=it; reviewEdited = true},numeric=true,enabled=state=="READY")
                    }else result.list("recommendations").forEach{item->
                        Text(recipes.find{it.getLong("id")==item.optLong("recipeId")}?.str("name")?:"菜谱资料待刷新",style=MaterialTheme.typography.titleMedium)
                        Text("${numberText(item.str("servings"))} 份 · ${item.str("reason")}",style=MaterialTheme.typography.bodyMedium)
                    }
                    result.textList("needsConfirmation").forEach{Text(it,style=MaterialTheme.typography.bodyMedium)}
                }
                if(state!="RUNNING")FarmButton("填写新的要求",{operationKey="";prompt="";draftId=0;draft=null;reviewEdited=false;prefs.edit().remove(prefix+"key").remove(prefix+"id").remove(prefix+"text").apply()},primary=false)
                FarmButton("刷新建议状态",{scope.launch{try{draft=LocalApi.objectRequest("GET","/meals/${meal.id}/ai/drafts/$draftId");error=null}catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}}},primary=false)
            }
        }
    }
}
