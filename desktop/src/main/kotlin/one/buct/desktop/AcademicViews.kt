package one.buct.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.buct.course.academic.AcademicGrade
import com.buct.course.academic.AcademicScheduleEntry
import com.buct.course.model.BuctGpaScale
import com.buct.course.schedule.ScheduleWeeks
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.nio.file.Files
import javax.swing.JFileChooser

internal val weekdays=listOf("一","二","三","四","五","六","日")
@Composable private fun Metric(title:String,value:String,note:String,modifier:Modifier=Modifier,onClick:(()->Unit)?=null){
    CardBox(modifier.then(if(onClick!=null)Modifier.clickable(onClick=onClick)else Modifier)){
        Label(title,12,Theme.current.secondary,lines=1);Label(value,24,weight=FontWeight.Bold,lines=1)
        Label(note,11,Theme.current.secondary,lines=2)
    }
}
@Composable internal fun Dashboard(wide:Boolean,courses:List<AcademicScheduleEntry>?,grades:List<AcademicGrade>?,tasks:List<LocalTask>,week:Int,
    date:LocalDate,monday:LocalDate?,next:AcademicScheduleEntry?,navigate:(View)->Unit,newTask:()->Unit,mini:()->Unit,toggle:(String)->Unit){
    var selected by remember{mutableStateOf(date)}
    var month by remember{mutableStateOf(YearMonth.from(date))}
    val p=Theme.current
    fun lessonsFor(d:LocalDate):List<AcademicScheduleEntry>{
        val w=monday?.let{Math.floorDiv(java.time.temporal.ChronoUnit.DAYS.between(it,d),7L).toInt()+1}?:week
        return courses.orEmpty().filter{it.day==d.dayOfWeek.value && ScheduleWeeks.parse(it.weeks).visibleIn(w)}.sortedBy{it.startPeriod}
    }
    @Composable fun agenda(){
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Metric("今日课程",if(courses==null||monday==null)"—" else "${lessonsFor(date).size} 门",next?.name?:if(monday==null)"请先校准教学周" else "查看周课表",Modifier.weight(1f)){navigate(View.SCHEDULE)}
            Metric("本学期成绩",grades?.let{"${it.size} 门"}?:"—","查看成绩明细",Modifier.weight(1f)){navigate(View.GRADES)}
            Metric("本机待办","${tasks.count{!it.done}} 项",tasks.filter{!it.done}.minByOrNull{it.due}?.due?.toString()?:"暂无未完成事项",Modifier.weight(1f)){navigate(View.TASKS)}
        }
        CardBox(Modifier.fillMaxWidth()){
            Section("事项与日程"){Action("新建待办",newTask)}
            Tag("${selected.monthValue} 月 ${selected.dayOfMonth} 日 · 周${weekdays[selected.dayOfWeek.value-1]}",true)
            if(monday!=null)lessonsFor(selected).forEach { c->DataLine("第${c.startPeriod}–${c.endPeriod}节",c.name,c.location) }
            tasks.filter{it.due==selected}.forEach{t->Row(verticalAlignment=Alignment.CenterVertically){
                Checkbox(t.done,{toggle(t.id)});Label(t.title,14,modifier=Modifier.weight(1f));Tag(if(t.done)"已完成" else "待完成")
            }}
            if((monday==null||lessonsFor(selected).isEmpty())&&tasks.none{it.due==selected})Empty(if(monday==null)"尚未校准课表日期，可在周课表中设置学期首日。" else "当天没有已记录的课程或待办。")
        }
        CardBox(Modifier.fillMaxWidth()){
            Section("即将截止"){Action("全部待办",{navigate(View.TASKS)})}
            val todo=tasks.filter{!it.done}.sortedBy{it.due}.take(5)
            if(todo.isEmpty())Empty("暂无待办事项")
            todo.forEach{DataLine(it.due.format(DateTimeFormatter.ofPattern("MM/dd")),it.title,"本机待办")}
        }
    }
    @Composable fun calendar(){
        CardBox(Modifier.fillMaxWidth()){
            Row(verticalAlignment=Alignment.CenterVertically){Label("${month.year} 年 ${month.monthValue} 月",15,weight=FontWeight.SemiBold,modifier=Modifier.weight(1f));Action("‹",{month=month.minusMonths(1)});Spacer(Modifier.width(4.dp));Action("›",{month=month.plusMonths(1)})}
            Row{weekdays.forEach{Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Label(it,11,p.secondary)}}}
            val start=month.atDay(1).minusDays((month.atDay(1).dayOfWeek.value-1).toLong())
            for(row in 0..5)Row{
                for(col in 0..6){
                    val day=start.plusDays((row*7+col).toLong());val active=day==selected
                    Box(Modifier.weight(1f).height(29.dp).clip(RoundedCornerShape(5.dp)).background(if(active)p.accent else Color.Transparent).clickable{selected=day}.padding(2.dp),contentAlignment=Alignment.Center){
                        Label(day.dayOfMonth.toString(),12,if(active)Color.White else if(day.month==month.month)p.text else p.secondary.copy(alpha=.68f))
                    }
                }
            }
        }
        CardBox(Modifier.fillMaxWidth()){
            Section("日程小窗")
            Label(next?.let{"${it.name} · ${it.location}"}?: "独立显示下一堂课或最近的待办。",13,p.secondary)
            Action("打开小窗",mini)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        if(wide)Row(horizontalArrangement=Arrangement.spacedBy(16.dp)){
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(14.dp)){agenda()}
            Column(Modifier.width(272.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){calendar()}
        }else {agenda();calendar()}
    }
}

@Composable internal fun DataLine(left:String,main:String,right:String){
    Divider(color=Theme.current.border)
    Row(Modifier.fillMaxWidth().heightIn(min=30.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Label(left,12,Theme.current.secondary,modifier=Modifier.widthIn(min=54.dp),lines=2)
        Label(main,13,weight=FontWeight.Medium,modifier=Modifier.weight(1f),lines=2)
        if(right.isNotBlank())Label(right,12,Theme.current.secondary,modifier=Modifier.widthIn(max=130.dp),lines=2)
    }
}

@Composable internal fun ScheduleView(courses:List<AcademicScheduleEntry>?,week:Int,setWeek:(Int)->Unit,monday:LocalDate?,setMonday:()->Unit,wide:Boolean,report:(String)->Unit,edit:()->Unit){
    val p=Theme.current
    var allDays by remember{mutableStateOf(true)}
    var selected by remember(week,courses){mutableStateOf<AcademicScheduleEntry?>(null)}
    val active=courses.orEmpty().filter{ScheduleWeeks.parse(it.weeks).visibleIn(week)}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
            Action("‹",{setWeek(week-1)},enabled=week>1);Label("第 $week 周",17,weight=FontWeight.Bold);Action("›",{setWeek(week+1)},enabled=week<25)
            Spacer(Modifier.weight(1f));Action(if(allDays)"工作日" else "全周",{allDays=!allDays});Action("自定义课程",edit);Action("校准日期",setMonday)
            Action("导出 ICS",{
                if(monday==null){report("请先设置第一教学周的周一");return@Action}
                val chooser=JFileChooser().apply{selectedFile=java.io.File("北化课表.ics")}
                if(chooser.showSaveDialog(null)==JFileChooser.APPROVE_OPTION){
                    val target=chooser.selectedFile
                    if(!target.exists() || javax.swing.JOptionPane.showConfirmDialog(null,"替换已有日历文件？","导出课表",javax.swing.JOptionPane.YES_NO_OPTION)==javax.swing.JOptionPane.YES_OPTION)
                        runCatching{Files.writeString(target.toPath(),exportCalendar(courses.orEmpty(),monday))}.onSuccess{report("已导出日历")}.onFailure{report(it.message?:"导出失败")}
                }
            },enabled=!courses.isNullOrEmpty())
        }
        if(courses==null){Empty("尚未同步本学期课表，请点击上方“同步教务”。");return@Column}
        val days=if(allDays)7 else 5
        val first=monday?.plusWeeks((week-1).toLong())
        @Composable fun grid(mod:Modifier){
            CardBox(mod){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Spacer(Modifier.width(45.dp));for(d in 1..days)Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Label("周${weekdays[d-1]}"+(first?.plusDays((d-1).toLong())?.let{" · ${it.dayOfMonth}"}?:""),12,p.secondary)}
                }
                for(period in 1..12){
                    Divider(color=p.border)
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)){
                        Column(Modifier.width(42.dp)){Label("$period",12,weight=FontWeight.SemiBold);Label(periodStarts[period-1],10,p.secondary)}
                        for(day in 1..days){
                            val group=active.filter{it.day==day&&it.startPeriod==period}
                            Column(Modifier.weight(1f).heightIn(min=29.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                                group.forEach{c->Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).background(if(selected==c)p.accent else p.tint).clickable{selected=c}.padding(5.dp)){
                                    Label(c.name,12,if(selected==c)Color.White else p.accent,FontWeight.SemiBold,lines=3)
                                    Label("${c.startPeriod}–${c.endPeriod}节",10,if(selected==c)Color.White else p.secondary)
                                }}
                            }
                        }
                    }
                }
            }
        }
        @Composable fun detail(mod:Modifier){CardBox(mod){
            Section("课程详情");val c=selected
            if(c==null)Label("点击课表中的课程查看教师、教室和周次。",13,p.secondary,lines=4)
            else{Label(c.name,18,weight=FontWeight.Bold);Label(c.teacher.ifBlank{"教师待定"});Label(c.location.ifBlank{"地点待定"});Tag("第 ${c.startPeriod}–${c.endPeriod} 节",true);Label(c.weeks,12,p.secondary)}
        }}
        if(wide)Row(horizontalArrangement=Arrangement.spacedBy(14.dp)){grid(Modifier.weight(1f));detail(Modifier.width(195.dp))}
        else{grid(Modifier.fillMaxWidth());detail(Modifier.fillMaxWidth())}
    }
}

@Composable internal fun GradesView(data:List<AcademicGrade>?){
    val p=Theme.current;var search by remember{mutableStateOf("")};var filter by remember{mutableStateOf("全部")}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        if(data==null){Empty("本学期尚未同步成绩，请点击上方“同步教务”。");return@Column}
        val credits=data.filter{BuctGpaScale.isCreditEarned(it.score)}.sumOf{it.credits.toDoubleOrNull()?:0.0}
        Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Metric("加权平均绩点",weightedGpa(data)?.let{"%.2f".format(java.util.Locale.ROOT,it)}?:"—","按当前学期可计成绩计算",Modifier.weight(1f))
            Metric("已获学分","%.1f".format(java.util.Locale.ROOT,credits),"已通过课程",Modifier.weight(1f))
            Metric("已出成绩","${data.size} 门","本学期记录",Modifier.weight(1f))
        }
        CardBox(Modifier.fillMaxWidth()){
            Section("分数分布")
            Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                listOf(0..59,60..69,70..79,80..89,90..100).forEach{range->
                    val n=data.count{g->g.score.toDoubleOrNull()?.toInt()?.let{it in range}==true}
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                        Label("${range.first}–${range.last}  ·  $n 门",11,p.secondary)
                        LinearProgressIndicator(progress=if(data.isEmpty())0f else n.toFloat()/data.size,color=p.accent,backgroundColor=p.soft,modifier=Modifier.fillMaxWidth().height(5.dp))
                    }
                }
            }
        }
        GradePlanning(data)
        CardBox(Modifier.fillMaxWidth()){
            Section("成绩明细");Input(search,{search=it},"搜索课程或课程代码",Modifier.fillMaxWidth())
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){(listOf("全部")+data.map{it.type}.filter{it.isNotBlank()}.distinct().take(6)).forEach{t->Action(t,{filter=t},primary=t==filter)}}
            val rows=data.filter{(filter=="全部"||it.type==filter)&&(it.name.contains(search,true)||it.code.contains(search,true))}
            if(rows.isEmpty())Empty(if(data.isEmpty())"学校已返回本学期无成绩。" else "没有匹配的课程。")
            rows.forEach{g->DataLine(g.score,g.name,"${g.credits.ifBlank{"—"}} 学分  ·  ${g.type}")}
        }
    }
}

