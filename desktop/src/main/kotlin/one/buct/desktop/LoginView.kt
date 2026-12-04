package one.buct.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import one.buct.desktop.identity.DesktopIdentity
import one.buct.desktop.identity.LoginStep
import org.jetbrains.skia.Image

@Composable internal fun LoginView(identity:DesktopIdentity,logged:(String)->Unit,demo:()->Unit,graduate:()->Unit) {
    val p=Theme.current
    val scope=rememberCoroutineScope()
    var account by remember{mutableStateOf("")};var password by remember{mutableStateOf("")}
    var code by remember{mutableStateOf("")};var rememberMe by remember{mutableStateOf(false)}
    var step by remember{mutableStateOf<LoginStep?>(null)};var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf("")}
    val previous=remember{runCatching{identity.accounts()}.getOrDefault(emptyList())}
    DisposableEffect(Unit){onDispose{identity.cancelLogin()}}
    fun submit() {
        if(busy)return
        val current=step;val input=code;val user=account.trim()
        if(current==null && (user.isBlank()||password.isEmpty())){error="请输入学号和密码";return}
        if(current!=null && input.isBlank()){error="请输入验证码";return}
        val secret=password.toCharArray()
        password="";busy=true;error=""
        scope.launch {
            try {
                val next=withContext(Dispatchers.IO){
                    when(current){
                        null -> identity.login(user,secret,rememberMe)
                        is LoginStep.PasswordCaptcha -> identity.submitCaptcha(input)
                        is LoginStep.SmsCaptcha -> identity.sendSms(input)
                        is LoginStep.SmsCode -> identity.submitSms(input)
                        is LoginStep.SignedIn -> current
                    }
                }
                if(next is LoginStep.SignedIn) logged(next.account) else {step=next;code=""}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=e.message?:"登录暂未完成"}
            finally{secret.fill('\u0000');busy=false}
        }
    }
    Row(Modifier.fillMaxSize().background(p.canvas).padding(36.dp),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically){
        Column(Modifier.widthIn(max=390.dp).weight(0.95f).padding(end=30.dp),verticalArrangement=Arrangement.spacedBy(18.dp)){
            Brand()
            Label("校园工作台",32,weight=FontWeight.Bold)
            Label("在电脑上查看课表、成绩和作业，接续上次保存在本机的校园日程。",15,p.secondary,lines=4)
            Action("体验演示工作台",{identity.cancelLogin();demo()},enabled=!busy)
            Action("进入研究生教务",{identity.cancelLogin();graduate()},enabled=!busy)
            Action("使用学校网页与 Windows Hello",{
                runCatching { one.buct.desktop.identity.OfficialSchoolPage.WINDOWS_HELLO.open() }
                    .onFailure { error="无法打开系统浏览器" }
            },enabled=!busy)
        }
        CardBox(Modifier.weight(1f).widthIn(max=430.dp).verticalScroll(rememberScrollState())){
            Label(if(step==null)"统一身份认证" else "身份验证",21,weight=FontWeight.SemiBold)
            if(step==null){
                Input(account,{account=it},"学号 / 账号",Modifier.fillMaxWidth())
                Input(password,{password=it},"密码",Modifier.fillMaxWidth(),true)
                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(rememberMe,{rememberMe=it});Label("在此 Windows 用户下记住会话",12,p.secondary)}
            }else{
                val image=when(val s=step){is LoginStep.PasswordCaptcha->s.image;is LoginStep.SmsCaptcha->s.image;else->null}
                if(image!=null){
                    val bitmap=remember(image){runCatching {Image.makeFromEncoded(image).toComposeImageBitmap()}.getOrNull()}
                    if(bitmap!=null) androidx.compose.foundation.Image(bitmap,"学校图形验证码",Modifier.height(58.dp))
                    else Label("验证码图像无法显示，请返回重新登录",12,p.secondary)
                }
                Input(code,{code=it},if(step is LoginStep.SmsCode)"短信验证码" else "图形验证码",Modifier.fillMaxWidth())
                if(step is LoginStep.SmsCode) Label("验证码接收号码：${(step as LoginStep.SmsCode).phoneHint}",12,p.secondary)
            }
            if(error.isNotBlank())Label(error,13,color=p.secondary,lines=5)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Action(if(busy)"正在连接…" else if(step==null)"登录" else "继续",{submit()},true,!busy)
                if(step!=null)Action("重新登录",{identity.cancelLogin();step=null;code="";error=""},enabled=!busy)
            }
            if(step==null && previous.isNotEmpty()){
                Divider(color=p.border);Label("本机已记住的账号",12,p.secondary)
                previous.forEach { name->Action("使用 $name",{
                    if(!busy){busy=true;scope.launch{
                        val ok=withContext(Dispatchers.IO){runCatching {identity.restore(name)}.getOrDefault(false)}
                        busy=false;if(ok)logged(name) else {account=name;error="上次会话已过期，请重新登录"}
                    }}
                },enabled=!busy) }
            }
        }
    }
}
@Composable internal fun Brand(){
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
        Box(Modifier.size(34.dp).background(Theme.current.accent,RoundedCornerShape(9.dp)),contentAlignment=Alignment.Center){Label("北",18,androidx.compose.ui.graphics.Color.White,FontWeight.Bold)}
        Column{Label("北化一站",17,weight=FontWeight.Bold);Label("BUCT ONE",10,Theme.current.secondary,FontWeight.Medium)}
    }
}

