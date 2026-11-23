package com.yanxu.android.ui.components
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.displayTime
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.theme.LocalFarmhouse
import java.time.LocalDateTime

@Composable fun ChoiceField(label:String,value:String,options:List<Pair<String,String>>,onChange:(String)->Unit){
    var open by remember{mutableStateOf(false)}
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){Text(label,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary);ActionButton(options.find{it.first==value}?.second?:"请选择",{open=true},primary=false)}
    if(open)AlertDialog(onDismissRequest={open=false},title={Text(label)},text={Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState())){options.forEach{(key,title)->TextButton(onClick={onChange(key);open=false},modifier=Modifier.fillMaxWidth()){Text(title)}}}},confirmButton={TextButton(onClick={open=false}){Text("返回")}})
}

@Composable fun InputField(label:String,value:String,onChange:(String)->Unit,numeric:Boolean=false,multiline:Boolean=false,enabled:Boolean=true) {
    val farm = LocalFarmhouse.current
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
        Text(label,style=MaterialTheme.typography.bodyMedium,color=if(farm)FarmColors.Quiet else FoodColors.Secondary)
        OutlinedTextField(value,onChange,Modifier.fillMaxWidth().heightIn(min=56.dp).semantics{contentDescription=label},enabled=enabled,singleLine=!multiline,minLines=if(multiline)2 else 1,
            shape=androidx.compose.foundation.shape.RoundedCornerShape(if(farm)8.dp else 16.dp),keyboardOptions=if (numeric) KeyboardOptions(keyboardType=KeyboardType.Decimal) else KeyboardOptions(
                keyboardType=KeyboardType.Text, hintLocales=androidx.compose.ui.text.intl.LocaleList("zh-CN")
            ),
            colors=if(farm) OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor=FarmColors.Surface,focusedContainerColor=FarmColors.Surface,
                unfocusedBorderColor=FarmColors.Border,focusedBorderColor=FarmColors.Olive,
            ) else OutlinedTextFieldDefaults.colors(unfocusedContainerColor=FoodColors.Deep,focusedContainerColor=FoodColors.Surface,unfocusedBorderColor=FoodColors.Line,focusedBorderColor=FoodColors.Secondary))
    }
}
@Composable fun CheckRow(label:String,checked:Boolean,onChange:(Boolean)->Unit,description:String?=null,enabled:Boolean=true) {
    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).toggleable(value=checked,enabled=enabled,role=Role.Checkbox,onValueChange=onChange),verticalAlignment=Alignment.CenterVertically){Checkbox(checked,null,enabled=enabled);Column(Modifier.weight(1f)){Text(label,style=if(LocalFarmhouse.current) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyLarge);if(description!=null)Text(description,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)}}
}
@Composable fun RoundCheck(checked:Boolean,onChange:((Boolean)->Unit)?,label:String){
    Box(Modifier.size(48.dp).clip(CircleShape).then(if(onChange!=null)Modifier.toggleable(value=checked,role=Role.Checkbox,onValueChange=onChange)else Modifier).semantics{contentDescription=label;stateDescription=if(checked)"已勾选"else"未勾选"},contentAlignment=Alignment.Center){
        Box(Modifier.size(25.dp).background(if(checked)FoodColors.Secondary else FoodColors.Surface,CircleShape).border(1.5.dp,FoodColors.Muted,CircleShape),contentAlignment=Alignment.Center){if(checked)AppIcon(Glyph.Check,Modifier.size(16.dp),Color.White)}
    }
}
@Composable fun DateTimeField(value:String,onChange:(String)->Unit) {
    val context=LocalContext.current
    val date=runCatching{LocalDateTime.parse(value)}.getOrDefault(LocalDateTime.now().withSecond(0).withNano(0))
    Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
        Text("开饭时间",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        ActionButton(displayTime(value),{
            DatePickerDialog(context,{_,year,month,day->TimePickerDialog(context,{_,hour,minute->onChange(LocalDateTime.of(year,month+1,day,hour,minute).toString())},date.hour,date.minute,true).show()},date.year,date.monthValue-1,date.dayOfMonth).show()
        },primary=false,icon=Glyph.Clock)
        if(value.isNotBlank())TextButton(onClick={onChange("")}){Text("暂不设置时间")}
    }
}
