package one.buct.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.buct.course.academic.AcademicScheduleEntry
import com.buct.course.schedule.ScheduleWeeks
import java.util.UUID

@Composable internal fun PersonalCourses(rows:List<AcademicScheduleEntry>,close:()->Unit,save:(List<AcademicScheduleEntry>)->Unit){
    var name by remember{mutableStateOf("")};var place by remember{mutableStateOf("")};var teacher by remember{mutableStateOf("")}
    var day by remember{mutableIntStateOf(1)};var first by remember{mutableIntStateOf(1)};var last by remember{mutableIntStateOf(2)}
    var weeks by remember{mutableStateOf("1-16")};var error by remember{mutableStateOf("")}
    var remove by remember{mutableStateOf<AcademicScheduleEntry?>(null)}
    AlertDialog(onDismissRequest=close,title={Label("自定义课程",18,weight=FontWeight.Bold)},
        text={Column(Modifier.widthIn(min=340.dp,max=460.dp).heightIn(max=480.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            rows.forEach{r->Row(verticalAlignment=Alignment.CenterVertically){
                Label("${r.name} · 周${weekdays[r.day-1]} ${r.startPeriod}–${r.endPeriod} 节",13,modifier=Modifier.weight(1f))
                Action("移除",{remove=r})
            }}
            Input(name,{name=it},"课程名称",Modifier.fillMaxWidth())
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Input(place,{place=it},"上课地点",Modifier.weight(1f));Input(teacher,{teacher=it},"教师",Modifier.weight(1f))}
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(5.dp)){
                Label("星期");weekdays.forEachIndexed{i,v->Action(v,{day=i+1},day==i+1)}
            }
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                Action("−",{first--;if(last<first)last=first},enabled=first>1);Label("第 $first 节");Action("+",{first++;if(last<first)last=first},enabled=first<12)
                Spacer(Modifier.width(4.dp));Action("−",{last--},enabled=last>first);Label("至 $last 节");Action("+",{last++},enabled=last<12)
            }
            Input(weeks,{weeks=it},"教学周，例如 1-16 或 1-16(单)",Modifier.fillMaxWidth())
            if(error.isNotBlank())Label(error,12,Theme.current.secondary)
        }},confirmButton={TextButton(onClick={
            if(name.isBlank()||!ScheduleWeeks.parse(weeks).valid){error="请填写课程名称和有效教学周";return@TextButton}
            val row=AcademicScheduleEntry(name.trim(),teacher.trim(),place.trim(),day,first,last,weeks.trim(),"local-"+UUID.randomUUID())
            runCatching{save(rows+row)}.onSuccess{name="";error="已加入本学期课表"}.onFailure{error="保存失败，请检查本机存储"}
        }){Text("添加课程")}},dismissButton={TextButton(onClick=close){Text("完成")}})
    remove?.let{target->AlertDialog(onDismissRequest={remove=null},title={Label("移除自定义课程？",18,weight=FontWeight.Bold)},text={Label(target.name)},
        confirmButton={TextButton(onClick={runCatching{save(rows.filterNot{it.sourceId==target.sourceId})}.onFailure{error="移除失败"};remove=null}){Text("移除")}},
        dismissButton={TextButton(onClick={remove=null}){Text("保留")}})}
}

