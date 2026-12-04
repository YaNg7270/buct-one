package one.buct.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*

internal data class Palette(val canvas:Color,val surface:Color,val soft:Color,val border:Color,val text:Color,val secondary:Color,val accent:Color,val tint:Color,val good:Color)
internal fun palette(dark:Boolean) = if(dark) Palette(Color(0xff14171d),Color(0xff1c2028),Color(0xff242934),Color(0xff343b48),Color(0xfff1f5f9),Color(0xffb2bdcd),Color(0xff85b0ff),Color(0xff273750),Color(0xff75cfac))
else Palette(Color(0xfff3f5f8),Color.White,Color(0xffe9eef5),Color(0xffdce2ec),Color(0xff111827),Color(0xff4b5565),Color(0xff1b5fd9),Color(0xffe3edff),Color(0xff167350))
internal val Theme = staticCompositionLocalOf { palette(false) }
internal val QuietMotion = staticCompositionLocalOf { false }
internal val UiFont = staticCompositionLocalOf<FontFamily?> { null }
internal val shape = RoundedCornerShape(10.dp)

@Composable internal fun Label(value:String, size:Int=13, color:Color=Theme.current.text, weight:FontWeight=FontWeight.Normal, modifier:Modifier=Modifier, lines:Int=2) {
    Text(value,modifier,color=color,fontSize=size.sp,fontFamily=UiFont.current,fontWeight=weight,lineHeight=(size*1.45).sp,maxLines=lines,overflow=TextOverflow.Ellipsis)
}
@Composable internal fun CardBox(modifier:Modifier=Modifier,content:@Composable ColumnScope.()->Unit) {
    Column(modifier.clip(shape).background(Theme.current.surface).border(1.dp,Theme.current.border,shape).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
}
@Composable internal fun Action(label:String,onClick:()->Unit,primary:Boolean=false,enabled:Boolean=true,modifier:Modifier=Modifier) {
    val p=Theme.current
    var focus by remember {mutableStateOf(false)}
    val bg=if(!enabled)p.soft else if(primary)p.accent else p.surface
    val fg=if(!enabled)p.secondary else if(primary) { if(p.canvas.red<0.25f) Color(0xff102034) else Color.White } else p.text
    Box(modifier.heightIn(min=34.dp).clip(RoundedCornerShape(7.dp)).background(bg).border(if(focus)2.dp else 1.dp,if(focus)p.accent else if(primary&&enabled)bg else p.border,RoundedCornerShape(7.dp))
        .onFocusChanged{focus=it.isFocused}.clickable(enabled=enabled,role=Role.Button,onClick=onClick).padding(horizontal=12.dp,vertical=7.dp),contentAlignment=Alignment.Center){
        Label(label,12,fg,FontWeight.Medium,lines=1)
    }
}
@Composable internal fun Input(value:String,changed:(String)->Unit,hint:String,modifier:Modifier=Modifier,secret:Boolean=false) {
    val p=Theme.current
    OutlinedTextField(value,changed,modifier, singleLine=true, label={Label(hint,12,p.secondary)},
        textStyle=androidx.compose.ui.text.TextStyle(color=p.text,fontSize=14.sp,fontFamily=UiFont.current),
        visualTransformation=if(secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        colors=TextFieldDefaults.outlinedTextFieldColors(textColor=p.text,focusedBorderColor=p.accent,unfocusedBorderColor=p.border,cursorColor=p.accent))
}
@Composable internal fun Tag(value:String, active:Boolean=false) {
    val p=Theme.current
    Box(Modifier.clip(RoundedCornerShape(20.dp)).background(if(active)p.tint else p.soft).padding(horizontal=9.dp,vertical=3.dp)) { Label(value,11,if(active)p.accent else p.secondary,FontWeight.Medium) }
}
@Composable internal fun NavItem(name:String,symbol:String,selected:Boolean,action:()->Unit) {
    val p=Theme.current
    val bg by animateColorAsState(if(selected)p.tint else Color.Transparent, tween(if(QuietMotion.current)0 else 120))
    var focus by remember{mutableStateOf(false)}
    Row(Modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(7.dp)).background(bg)
        .border(if(focus)2.dp else 0.dp,if(focus)p.accent else Color.Transparent,RoundedCornerShape(7.dp)).onFocusChanged{focus=it.isFocused}
        .clickable(role=Role.Tab,onClick=action),verticalAlignment=Alignment.CenterVertically) {
        Spacer(Modifier.width(3.dp).height(17.dp).background(if(selected)p.accent else Color.Transparent,RoundedCornerShape(3.dp)))
        Spacer(Modifier.width(11.dp)); Mark(symbol,if(selected)p.accent else p.secondary); Spacer(Modifier.width(12.dp))
        Label(name,13,if(selected)p.accent else p.secondary,if(selected)FontWeight.SemiBold else FontWeight.Normal)
    }
}
@Composable internal fun Mark(kind:String,color:Color,modifier:Modifier=Modifier) {
    Canvas(modifier.size(18.dp)){
        val s=size.width/24f
        fun line(x:Int,y:Int,u:Int,v:Int)=drawLine(color,Offset(x*s,y*s),Offset(u*s,v*s),1.8f*s)
        fun box(x:Int,y:Int,w:Int,h:Int)=drawRect(color,Offset(x*s,y*s),Size(w*s,h*s),style=Stroke(1.6f*s))
        when(kind){
            "home"->{box(3,4,7,7);box(14,4,7,7);box(3,15,7,6);box(14,15,7,6)}
            "time"->{box(3,5,18,16);line(3,10,21,10);line(8,3,8,7);line(16,3,16,7);line(7,14,10,14);line(13,14,17,14)}
            "grade"->{line(3,20,21,20);box(5,12,3,5);box(11,8,3,9);box(17,4,3,13)}
            "mail"->{box(3,5,18,14);line(3,6,12,13);line(12,13,21,6)}
            "tasks"->{box(4,4,16,17);line(7,10,9,12);line(9,12,14,7);line(8,16,16,16)}
            "system"->{line(3,7,21,7);line(3,17,21,17);drawCircle(color,3*s,Offset(9*s,7*s));drawCircle(color,3*s,Offset(16*s,17*s))}
            else->{box(3,3,18,18);line(7,8,17,8);line(7,12,17,12);line(7,16,13,16)}
        }
    }
}
@Composable internal fun Section(title:String, end:@Composable ()->Unit={}) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Label(title,16,weight=FontWeight.SemiBold,modifier=Modifier.weight(1f));end()}
}
@Composable internal fun Empty(text:String){Box(Modifier.fillMaxWidth().padding(20.dp),contentAlignment=Alignment.Center){Label(text,13,Theme.current.secondary,lines=5)}}

