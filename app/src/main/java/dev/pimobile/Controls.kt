package dev.pimobile

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign

// Keep only the current page composed: outgoing pages must not retain active back handlers or actions.
@Composable
internal fun MenuEntrance(content:@Composable ()->Unit) {
    val progress=remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(200, easing=FastOutSlowInEasing)) }
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha=progress.value
        translationX=12.dp.toPx() * (1f-progress.value)
    }) { content() }
}

@Composable
fun Page(title:String,back:()->Unit,close:(()->Unit)?=null,enabled:Boolean=true,body:@Composable ColumnScope.()->Unit) {
    Box(Modifier.fillMaxSize().background(Bg),contentAlignment=Alignment.TopCenter) {
        Column(Modifier.widthIn(max=620.dp).fillMaxSize().padding(horizontal=16.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min=76.dp).padding(vertical=10.dp),
                verticalAlignment=Alignment.CenterVertically) {
                BubbleButton(icons.ChevronLeft,"Volver",enabled,back)
                Text(title,color=Ink,textAlign=TextAlign.Center,fontSize=20.sp,fontWeight=FontWeight.SemiBold,
                    letterSpacing=(-.4).sp,lineHeight=25.sp,maxLines=2,overflow=TextOverflow.Ellipsis,
                    modifier=Modifier.weight(1f).padding(horizontal=9.dp))
                if(close!=null) BubbleButton(icons.Close,"Cerrar",enabled,close) else Spacer(Modifier.size(48.dp))
            }
            body()
        }
    }
}

@Composable
fun Group(content:@Composable ColumnScope.()->Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(23.dp)).background(Surface)
        .padding(vertical=4.dp),content=content)
}

@Composable
fun Option(icon:ImageVector,label:String,hint:String="",selected:Boolean=false,tone:Color=Ink,click:()->Unit) {
    val background by animateColorAsState(if(selected) DarkMint else Color.Transparent,
        tween(160), label="Selección de opción")
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
        .background(background)
        .clickable(onClick=click).heightIn(min=56.dp).padding(horizontal=16.dp,vertical=12.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Icon(icon,null,tint=if(selected) Mint else tone,modifier=Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(horizontal=14.dp)) {
            Text(label,color=if(selected) Mint else tone,fontWeight=FontWeight.Medium,
                fontSize=15.sp,lineHeight=20.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
            if(hint.isNotBlank()) Text(hint,color=Muted,fontSize=13.sp,lineHeight=18.sp,
                modifier=Modifier.padding(top=2.dp),maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        Icon(if(selected) icons.Check else icons.ChevronRight,null,
            tint=if(selected) Mint else Muted.copy(.68f),modifier=Modifier.size(19.dp))
    }
}

@Composable
fun Section(text:String) {
    Text(text,fontSize=14.sp,lineHeight=20.sp,fontWeight=FontWeight.Medium,color=Muted,
        modifier=Modifier.padding(start=10.dp,end=10.dp,top=18.dp,bottom=9.dp))
}

@Composable
fun Toggle(title:String,checked:Boolean,onChange:(Boolean)->Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked,role=Role.Switch,onValueChange=onChange)
        .padding(horizontal=16.dp,vertical=8.dp).heightIn(min=40.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(title,Modifier.weight(1f).padding(end=12.dp),fontSize=15.sp,lineHeight=20.sp,color=Ink)
        Switch(checked,null,colors=SwitchDefaults.colors(
            checkedThumbColor=Bg,checkedTrackColor=Mint,checkedBorderColor=Mint,
            uncheckedThumbColor=Ink,uncheckedTrackColor=Edge,uncheckedBorderColor=Edge))
    }
}

@Composable
fun Field(label:String,value:String,secret:Boolean=false,multi:Boolean=false,numeric:Boolean=false,
          placeholder:String="",icon:ImageVector?=null,uri:Boolean=false,change:(String)->Unit) {
    var focus by remember { mutableStateOf(false) }
    var reveal by remember { mutableStateOf(false) }
    val shape=RoundedCornerShape(17.dp)
    Column(Modifier.fillMaxWidth()) {
        if(label.isNotBlank()) Text(label,color=if(focus) Mint else Ink,fontSize=14.sp,lineHeight=19.sp,
            fontWeight=FontWeight.Medium,modifier=Modifier.padding(start=5.dp,bottom=7.dp))
        BasicTextField(value,change,modifier=Modifier.fillMaxWidth().onFocusChanged {
            focus=it.isFocused
            if(!focus) reveal=false
        }.clip(shape).background(Surface).border(1.dp,if(focus) Mint else Edge,shape),
            singleLine=!multi,maxLines=if(multi)6 else 1,textStyle=TextStyle(color=Ink,fontSize=16.sp,lineHeight=22.sp),
            cursorBrush=SolidColor(Mint),
            visualTransformation=if(secret && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions=KeyboardOptions(autoCorrectEnabled=false,keyboardType=when {
                secret->KeyboardType.Password
                numeric->KeyboardType.Number
                uri->KeyboardType.Uri
                else->KeyboardType.Text
            }),
            decorationBox={field->
                Row(Modifier.heightIn(min=54.dp).padding(start=16.dp,end=if(secret) 4.dp else 15.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    if(icon!=null) {
                        Icon(icon,null,tint=if(focus) Mint else Muted,modifier=Modifier.size(20.dp))
                        Spacer(Modifier.width(11.dp))
                    }
                    Box(Modifier.weight(1f).padding(vertical=12.dp),contentAlignment=Alignment.CenterStart) {
                        if(value.isEmpty()) Text(placeholder,color=Muted,fontSize=15.sp,lineHeight=21.sp,
                            maxLines=if(multi) 2 else 1,overflow=TextOverflow.Ellipsis)
                        field()
                    }
                    if(secret) Action(if(reveal) icons.VisibilityOff else icons.Visibility,
                        if(reveal) "Ocultar clave" else "Mostrar clave",Muted){reveal=!reveal}
                }
            })
    }
}

@Composable
fun Search(label:String,query:String,change:(String)->Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom=12.dp).bubble().heightIn(min=52.dp).padding(start=16.dp,end=6.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Icon(icons.Search,null,tint=Muted,modifier=Modifier.size(21.dp))
        BasicTextField(query,change,modifier=Modifier.weight(1f).padding(horizontal=10.dp,vertical=12.dp),
            singleLine=true,textStyle=TextStyle(color=Ink,fontSize=16.sp),cursorBrush=SolidColor(Mint),
            decorationBox={field->
                Box(contentAlignment=Alignment.CenterStart) {
                    if(query.isEmpty()) Text(label,color=Muted,fontSize=15.sp)
                    field()
                }
            })
        if(query.isNotBlank()) Action(icons.Close,"Limpiar búsqueda",Muted){change("")}
    }
}

@Composable
fun Intro(icon:ImageVector,title:String,detail:String) {
    Row(Modifier.fillMaxWidth().padding(horizontal=4.dp,vertical=9.dp),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).background(DarkMint,CircleShape),contentAlignment=Alignment.Center) {
            Icon(icon,null,tint=Mint,modifier=Modifier.size(23.dp))
        }
        Column(Modifier.weight(1f).padding(start=14.dp)) {
            Text(title,color=Ink,fontWeight=FontWeight.SemiBold,fontSize=17.sp,lineHeight=22.sp)
            Text(detail,color=Muted,fontSize=14.sp,lineHeight=19.sp,modifier=Modifier.padding(top=3.dp))
        }
    }
}
