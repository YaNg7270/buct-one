package one.buct.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import one.buct.desktop.campus.*
import one.buct.desktop.imports.BoundedTaskImport
import java.time.LocalDate
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@Composable internal fun TasksView(tasks:List<LocalTask>,repo:CampusRepository,add:()->Unit,toggle:(String)->Unit,
    importTasks:(List<LocalTask>)->Boolean,notify:(String)->Unit){
    val scope=rememberCoroutineScope()
    var panel by remember{mutableStateOf(false)}
    var hideDone by remember{mutableStateOf(false)}
    var pending by remember{mutableStateOf<List<LocalTask>?>(null)}
    var reading by remember{mutableStateOf(false)}
    Column(Modifier.fillMaxSize().padding(18.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Action("本机待办",{panel=false},primary=!panel);Action("北化在线待办",{panel=true},primary=panel)
        }
        if(panel){CampusBrowser(repo,CampusModule.TASKS);return@Column}
        CardBox(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())){
            Section("我的待办"){
                Row(horizontalArrangement=Arrangement.spacedBy(7.dp)){
                    Action(if(hideDone)"显示已完成" else "隐藏已完成",{hideDone=!hideDone})
                    Action(if(reading)"正在读取…" else "导入表格",{
                        val picker=JFileChooser().apply{fileFilter=FileNameExtensionFilter("任务表格","xlsx","csv","tsv")}
                        if(picker.showOpenDialog(null)==JFileChooser.APPROVE_OPTION){
                            reading=true
                            scope.launch{
                                try{
                                    val next=withContext(Dispatchers.IO){BoundedTaskImport.read(picker.selectedFile.toPath())}
                                    if(next.isEmpty())notify("没有识别到含有效日期的作业或考试记录") else pending=next
                                }catch(e:CancellationException){throw e}
                                catch(e:Exception){notify(e.message?:"导入文件失败")}
                                finally{reading=false}
                            }
                        }
                    },enabled=!reading)
                    Action("新建待办",add,true)
                }
            }
            val shown=tasks.filter{!hideDone||!it.done}.sortedWith(compareBy({it.done},{it.due}))
            if(shown.isEmpty())Empty("暂无符合条件的待办。")
            shown.forEach{t->
                Divider(color=Theme.current.border)
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Checkbox(t.done,{toggle(t.id)})
                    Column(Modifier.weight(1f)){Label(t.title,14,weight=FontWeight.Medium);Label(t.due.toString(),12,Theme.current.secondary)}
                    Tag(if(t.done)"已完成" else if(t.due<LocalDate.now(campusZone))"已逾期" else "待完成",!t.done)}
            }
        }
    }
    pending?.let{items->
        val newCount=items.count{r->tasks.none{it.id==r.id}}
        AlertDialog(onDismissRequest={pending=null},title={Label("检查导入记录",18,weight=FontWeight.Bold)},
            text={Column(Modifier.heightIn(max=320.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(7.dp)){
                Label("可新增 $newCount 条；相同导入记录将自动跳过。")
                items.forEach{Label("${it.due}   ${it.title}",12,Theme.current.secondary)}
            }},confirmButton={TextButton(onClick={if(importTasks(items)){pending=null;notify("已导入 $newCount 条本机待办")}}){Text("确认导入")}},
            dismissButton={TextButton(onClick={pending=null}){Text("取消")}})
    }
}
@Composable internal fun SettingsView(mode:String,reduced:Boolean,tray:Boolean,setMode:(String)->Unit,setReduced:(Boolean)->Unit,setTray:(Boolean)->Unit,
    mini:()->Unit,switch:()->Unit,logout:()->Unit,demo:Boolean){
    var confirm by remember {mutableStateOf(false)}
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        CardBox(Modifier.fillMaxWidth()){
            Section("外观")
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){mapOf("system" to "跟随 Windows","light" to "浅色","dark" to "深色").forEach{(id,text)->Action(text,{setMode(id)},mode==id)}}
            Row(verticalAlignment=Alignment.CenterVertically){Switch(reduced,setReduced);Spacer(Modifier.width(10.dp));Label("减少动效（同时尊重 Windows 系统设置）")}
        }
        CardBox(Modifier.fillMaxWidth()){
            Section("桌面与提醒")
            Row(verticalAlignment=Alignment.CenterVertically){Switch(tray,setTray);Spacer(Modifier.width(10.dp));Label("关闭窗口后继续在托盘运行，提醒当天到期待办")}
            Action("打开日程小窗",mini)
        }
        CardBox(Modifier.fillMaxWidth()){
            Section("账号与数据")
            Label(if(demo)"当前使用虚构数据；登录后进入个人工作区。" else "登录会话与离线数据使用当前 Windows 用户的 DPAPI 保护。",13,Theme.current.secondary)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Action(if(demo)"登录学校账号" else "切换账号",switch,true)
                if(!demo)Action("退出并清除此账号的已记住会话",{confirm=true})}
        }
        Label("BUCT One Desktop · 0.3.6",12,Theme.current.secondary)
    }
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Label("退出当前账号？",18,weight=FontWeight.Bold)},text={Label("此设备将清除已记住的登录会话。已缓存的学习数据仍按账号隔离。")},
        confirmButton={TextButton(onClick={confirm=false;logout()}){Text("退出账号")}},dismissButton={TextButton(onClick={confirm=false}){Text("取消")}})
}

@Composable internal fun TaskDialog(cancel:()->Unit,save:(String,LocalDate)->Unit){
    var title by remember{mutableStateOf("")};var due by remember{mutableStateOf(LocalDate.now(campusZone).toString())};var error by remember{mutableStateOf("")}
    AlertDialog(onDismissRequest=cancel,title={Label("新建本机待办",18,weight=FontWeight.Bold)},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){Input(title,{title=it},"事项名称");Input(due,{due=it},"截止日期 · YYYY-MM-DD");if(error.isNotBlank())Label(error,12)}},
        confirmButton={TextButton(onClick={val day=runCatching{LocalDate.parse(due.trim())}.getOrNull()
            if(title.isBlank()||day==null)error="请填写事项名称和有效日期" else save(title.trim(),day)}){Text("保存")}},dismissButton={TextButton(onClick=cancel){Text("取消")}})
}
@Composable internal fun DateDialog(title:String,date:LocalDate,cancel:()->Unit,save:(LocalDate)->Unit){
    var input by remember{mutableStateOf(date.toString())};var error by remember{mutableStateOf("")}
    AlertDialog(onDismissRequest=cancel,title={Label(title,18,weight=FontWeight.Bold)},text={Column{Input(input,{input=it},"YYYY-MM-DD");if(error.isNotBlank())Label(error,12)}},
        confirmButton={TextButton(onClick={runCatching{save(LocalDate.parse(input.trim()))}.onFailure{error=it.message?:"请输入有效日期"}}){Text("确定")}},
        dismissButton={TextButton(onClick=cancel){Text("取消")}})
}
@Composable internal fun TermDialog(current:Term,cancel:()->Unit,choose:(Term)->Unit){
    var year by remember{mutableIntStateOf(current.year)};var sem by remember{mutableIntStateOf(current.semester)}
    AlertDialog(onDismissRequest=cancel,title={Label("选择学期",18,weight=FontWeight.Bold)},
        text={Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){Action("‹",{year--},enabled=year>2000);Label("$year–${year+1} 学年");Action("›",{year++},enabled=year<LocalDate.now().year+1)}
            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf("第一学期","第二学期","小学期").forEachIndexed{i,v->Action(v,{sem=i+1},primary=sem==i+1)}}
        }},confirmButton={TextButton(onClick={choose(Term(year,sem))}){Text("确定")}},dismissButton={TextButton(onClick=cancel){Text("取消")}})
}

