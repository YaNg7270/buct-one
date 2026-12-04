package one.buct.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.*
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import one.buct.desktop.identity.DesktopIdentity
import java.awt.*
import java.awt.image.BufferedImage
import java.nio.file.Path
import java.util.prefs.Preferences
import javax.swing.SwingUtilities

internal enum class View(val title:String,val icon:String) {
    HOME("工作台","home"), SCHEDULE("周课表","time"), GRADES("成绩","grade"), TASKS("作业与待办","tasks"),
    MAIL("校园邮箱","mail"), SERVICES("校园服务","services"), SETTINGS("设置","system")
}
internal interface AnimationSetting : StdCallLibrary {
    fun SystemParametersInfoW(action:Int,param:Int,value:com.sun.jna.Pointer,flags:Int):Boolean
}
internal fun windowsReducedMotion():Boolean=runCatching {
    val result=Memory(4)
    val user32=Native.load("user32",AnimationSetting::class.java)
    user32.SystemParametersInfoW(0x1042,0,result,0) && result.getInt(0)==0
}.getOrDefault(false)
internal fun windowsDark():Boolean=runCatching {
    Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER,
        "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize","AppsUseLightTheme")==0
}.getOrDefault(false)
private fun logo():BufferedImage {
    val img=BufferedImage(48,48,BufferedImage.TYPE_INT_ARGB)
    val g=img.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON)
    g.color=java.awt.Color(33,88,177);g.fillRoundRect(1,1,46,46,13,13)
    g.color=java.awt.Color.WHITE;g.fillRoundRect(10,11,7,26,3,3);g.fillRoundRect(19,17,7,20,3,3);g.fillRoundRect(28,9,7,28,3,3)
    g.dispose();return img
}

fun main(args:Array<String>)=application {
    val appDir=remember { Path.of(System.getenv("LOCALAPPDATA")?:System.getProperty("user.home"),"BuctOneDesktop") }
    val identity=remember { DesktopIdentity(appDir) }
    val launchedDemo = "--demo" in args
    val prefs=remember { Preferences.userRoot().node(if(launchedDemo) "one/buct/desktop/demo" else "one/buct/desktop") }
    val previewTheme = if (launchedDemo) args.firstOrNull { it.startsWith("--theme=") }
        ?.substringAfter('=')?.takeIf { it in setOf("dark","light","system") } else null
    var mode by remember { mutableStateOf(previewTheme ?: prefs.get("theme","system")) }
    var reduced by remember { mutableStateOf(launchedDemo && "--reduce-motion" in args || prefs.getBoolean("reduced",false)) }
    val sysQuiet=remember {windowsReducedMotion()}
    var trayOnClose by remember { mutableStateOf(prefs.getBoolean("closeToTray",false)) }
    var visible by remember {mutableStateOf(true)}
    var pop by remember {mutableStateOf(false)}
    var signed by remember { mutableStateOf<String?>(null) }
    var graduateHome by remember { mutableStateOf(false) }
    var demo by remember {mutableStateOf(args.contains("--demo"))}
    val prefsRoot=remember { appDir }
    val localizedFont=remember {
        val file=java.io.File(System.getenv("WINDIR")?:"C:/Windows","Fonts/msyh.ttc")
        runCatching { if(file.exists()) FontFamily(Font(file)) else null }.getOrNull()
    }
    val workArea = remember { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }
    val windowState=rememberWindowState(
        width=minOf(1240,workArea.width).dp,
        height=minOf(800,workArea.height).dp
    )
    var tray by remember {mutableStateOf<TrayIcon?>(null)}
    if (SystemTray.isSupported()) DisposableEffect(Unit) {
        val popup=PopupMenu()
        popup.add(MenuItem("打开北化一站").apply { addActionListener { visible=true; windowState.isMinimized=false } })
        popup.add(MenuItem("打开日程小窗").apply { addActionListener { pop=true } })
        popup.addSeparator()
        popup.add(MenuItem("退出").apply { addActionListener { exitApplication() } })
        val icon=TrayIcon(logo(),"北化一站",popup).apply {isImageAutoSize=true;addActionListener{visible=true;windowState.isMinimized=false}}
        runCatching {SystemTray.getSystemTray().add(icon);tray=icon}
        onDispose {SystemTray.getSystemTray().remove(icon)}
    }
    val dark=mode=="dark" || mode=="system" && windowsDark()
    var miniText by remember(signed,demo){mutableStateOf("打开工作台查看课表与待办")}
    CompositionLocalProvider(Theme provides palette(dark),UiFont provides localizedFont,QuietMotion provides (reduced||sysQuiet)) {
        MaterialTheme(colors=if(dark) darkColors(primary=Theme.current.accent,surface=Theme.current.surface,background=Theme.current.canvas) else lightColors(primary=Theme.current.accent,surface=Theme.current.surface,background=Theme.current.canvas)) {
            Window(visible=visible,onCloseRequest={ if(trayOnClose&&tray!=null) visible=false else exitApplication() },
                state=windowState,title="北化一站 · BUCT One") {
                LaunchedEffect(Unit){
                    window.minimumSize=Dimension(minOf(780,workArea.width),minOf(560,workArea.height))
                    window.iconImage=logo()
                }
                if(graduateHome) {
                    var term by remember {mutableStateOf(Term.today())}
                    var pickTerm by remember {mutableStateOf(false)}
                    Column(Modifier.fillMaxSize().background(Theme.current.canvas).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Brand();Spacer(Modifier.weight(1f))
                            Action(term.label,{pickTerm=true});Action("返回登录选择",{graduateHome=false})
                        }
                        GraduateTool(appDir,"standalone-graduate",term,false)
                    }
                    if(pickTerm)TermDialog(term,{pickTerm=false}){term=it;pickTerm=false}
                } else if(signed==null&&!demo) LoginView(identity,{signed=it;demo=false},{demo=true},{graduateHome=true})
                else key(signed,demo) {
                    Workspace(prefsRoot,identity,signed,demo,args,mode,reduced,trayOnClose,
                        setMode={mode=it;prefs.put("theme",it)}, setReduced={reduced=it;prefs.putBoolean("reduced",it)},
                        setTray={trayOnClose=it;prefs.putBoolean("closeToTray",it)}, openMini={pop=true},updateMini={miniText=it},
                        notify={body->tray?.displayMessage("北化一站",body,TrayIcon.MessageType.INFO)},
                        switchUser={identity.deactivate();signed=null;demo=false;pop=false},
                        logout={signed?.let(identity::signOut);signed=null;demo=false;pop=false})
                }
            }
            if(pop) Window(onCloseRequest={pop=false},title="北化一站 · 日程",state=rememberWindowState(width=370.dp,height=230.dp),alwaysOnTop=true) {
                Column(Modifier.fillMaxSize().background(Theme.current.surface).padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    Tag(if(demo)"演示日程" else "我的日程",true)
                    Label(miniText,17,weight=FontWeight.SemiBold,lines=5)
                    Action("打开工作台",{visible=true;windowState.isMinimized=false})
                }
            }
        }
    }
}

