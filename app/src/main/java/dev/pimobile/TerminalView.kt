package dev.pimobile

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import org.json.JSONObject
import androidx.compose.ui.text.TextRange
import kotlin.math.abs
import kotlin.math.ceil

internal fun terminalText(frame:JSONObject):String=terminalSource(frame).text

internal fun terminalSource(frame:JSONObject,rowHit:Int=-1,colHit:Int=-1):CopySource {
    val lines=frame.getJSONArray("lines")
    val wrapped=frame.optJSONArray("wrapped")
    val continuation=BooleanArray(lines.length())
    if(wrapped!=null) repeat(wrapped.length()) {
        val index=wrapped.optInt(it)
        if(index in continuation.indices) continuation[index]=true
    }
    var hit=-1
    val text=buildString {
        repeat(lines.length()) { y ->
            if(y>0 && !continuation[y]) append('\n')
            var col=0
            val row=lines.getJSONArray(y)
            repeat(row.length()) { i ->
                val run=row.getJSONArray(i)
                val x=run.getInt(0)
                repeat((x-col).coerceAtLeast(0)) { append(' ') }
                val part=run.getString(1)
                if(y==rowHit && colHit>=x && colHit<x+run.getInt(5))
                    hit=length+if(part.length==run.getInt(5)) colHit-x else 0
                append(part)
                col=x+run.getInt(5)
            }
            if(y+1<continuation.size && continuation[y+1]) {
                repeat((frame.optInt("cols",col)-col).coerceIn(0,320)){append(' ')}
            }
        }
    }.trimEnd()
    if(hit !in text.indices || text[hit].isWhitespace()) return CopySource(text)
    var start=hit
    var end=hit+1
    while(start>0 && !text[start-1].isWhitespace()) start--
    while(end<text.length && !text[end].isWhitespace()) end++
    return CopySource(text,TextRange(start,end))
}

// A native view is also the IME target. The server owns the ANSI state, including
// the alternate screen. Android never interprets escape sequences as markup.
internal class TerminalView(context:Context):View(context) {
    var write:(String)->Unit={}
    var scroll:(Int)->Unit={}
    var measured:(Pair<Int,Int>)->Unit={}
    var focusInput:()->Unit={}
    var selectText:(CopySource)->Unit={}
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface=Typeface.MONOSPACE
    }
    private var frame:JSONObject?=null
    private var cell=1f
    private var step=1f
    private var baseline=0f
    private var size=0f

    init {
        isFocusableInTouchMode=true
        isClickable=true
        importantForAutofill=IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    }
    fun display(data:JSONObject?,fontPx:Float) {
        if(size!=fontPx) {
            size=fontPx
            paint.isFakeBoldText=false
            paint.textSize=fontPx
            cell=paint.measureText("M")
            step=ceil((paint.descent()-paint.ascent())*1.08f)
            baseline=(step-paint.descent()-paint.ascent())/2
            dimensions()
            invalidate()
        }
        if(frame!==data) {
            frame=data
            contentDescription=data?.let(::terminalText).orEmpty().ifBlank { "Terminal" }
            invalidate()
        }
    }
    private fun dimensions() {
        if(size>0 && width>0 && height>0) measured(
            (width/cell).toInt().coerceIn(12,320) to (height/step).toInt().coerceIn(3,160)
        )
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) = dimensions()
    override fun onDraw(canvas:Canvas) {
        val data=frame ?: return
        val rows=data.getJSONArray("lines")
        val left=((width-cell*data.getInt("cols"))/2).coerceAtLeast(0f)
        repeat(rows.length()) { y ->
            val runs=rows.getJSONArray(y)
            val top=y*step
            repeat(runs.length()) { i ->
                val run=runs.getJSONArray(i)
                val x=left+run.getInt(0)*cell
                val text=run.getString(1)
                val bg=run.getInt(3)
                val style=run.getInt(4)
                val length=run.getInt(5)
                if(bg!=0) {
                    paint.color=bg or 0xff000000.toInt()
                    canvas.drawRect(x,top,x+cell*length,top+step,paint)
                }
                paint.color=run.getInt(2) or 0xff000000.toInt()
                paint.alpha=if(style and 4!=0) 165 else 255
                paint.isFakeBoldText=style and 1!=0
                paint.isUnderlineText=style and 2!=0
                paint.textSkewX=if(style and 8!=0) -.18f else 0f
                paint.isStrikeThruText=style and 16!=0
                // Align box drawing, fallback fonts and double-width symbols on the same grid.
                if(text.length==length && text.all {it in ' '..'~'}) canvas.drawText(text,x,top+baseline,paint)
                else if(text.length==length && text.none {it.isSurrogate()}) {
                    for(index in text.indices) canvas.drawText(text,index,index+1,x+index*cell,top+baseline,paint)
                } else canvas.drawText(text,x,top+baseline,paint)
            }
        }
        val y=data.optInt("y",-1)
        if(y>=0) {
            val x=left+cell*data.optInt("x")
            paint.color=0xff87f0c3.toInt()
            canvas.drawRect(x,(y+1)*step-step*.14f,x+cell,(y+1)*step,paint)
        }
    }
    fun keyboard() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java).showSoftInput(this,InputMethodManager.SHOW_IMPLICIT)
    }
    private var start=0f
    private var startX=0f
    private var dragging=false
    private val hold=Runnable {
        val current=frame?:return@Runnable
        val left=((width-cell*current.getInt("cols"))/2).coerceAtLeast(0f)
        val source=terminalSource(current,(start/step).toInt(),((startX-left)/cell).toInt())
        if(source.text.isNotBlank()) {
            dragging=true
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            selectText(source)
        }
    }
    override fun onDetachedFromWindow() {
        removeCallbacks(hold)
        super.onDetachedFromWindow()
    }
    override fun onTouchEvent(event:MotionEvent):Boolean {
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                start=event.y;startX=event.x;dragging=false
                postDelayed(hold,ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                val slop=ViewConfiguration.get(context).scaledTouchSlop
                if(abs(event.y-start)>slop || abs(event.x-startX)>slop) {
                    removeCallbacks(hold)
                    dragging=true
                }
                val rows=((event.y-start)/step).toInt()
                if(dragging && rows!=0) {scroll(rows);start+=rows*step}
            }
            MotionEvent.ACTION_UP -> {removeCallbacks(hold);if(!dragging) performClick()}
            MotionEvent.ACTION_CANCEL -> removeCallbacks(hold)
        }
        return true
    }
    override fun performClick():Boolean {
        super.performClick()
        focusInput()
        keyboard()
        return true
    }
    override fun onCheckIsTextEditor()=true
    override fun onCreateInputConnection(out:EditorInfo):BaseInputConnection {
        out.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        out.imeOptions=EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        out.initialSelStart=0
        out.initialSelEnd=0
        return object:BaseInputConnection(this,true) {
            private var composing=""
            private fun replaceComposition(text:String) {
                val common=composing.commonPrefixWith(text).length
                val remove=composing.codePointCount(common,composing.length)
                val value="\u007f".repeat(remove)+text.substring(common).replace("\r\n","\r").replace('\n','\r')
                if(value.isNotEmpty()) write(value)
            }
            override fun setComposingText(text:CharSequence?,newCursorPosition:Int):Boolean {
                val next=text?.toString().orEmpty()
                replaceComposition(next)
                composing=next
                return true
            }
            override fun finishComposingText():Boolean { composing="";return true }
            override fun commitText(text:CharSequence?,newCursorPosition:Int):Boolean {
                replaceComposition(text?.toString().orEmpty())
                return finishComposingText()
            }
            override fun deleteSurroundingText(beforeLength:Int,afterLength:Int):Boolean {
                composing=""
                write("\u007f".repeat(beforeLength.coerceIn(0,512))+"\u001b[3~".repeat(afterLength.coerceIn(0,512)))
                return true
            }
            override fun deleteSurroundingTextInCodePoints(beforeLength:Int,afterLength:Int)=
                deleteSurroundingText(beforeLength,afterLength)
            override fun performEditorAction(actionCode:Int):Boolean {
                composing=""
                write("\r")
                return true
            }
        }
    }
    override fun onKeyDown(code:Int,event:KeyEvent):Boolean {
        val data=when(code) {
            KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER -> "\r"
            KeyEvent.KEYCODE_DEL -> "\u007f"
            KeyEvent.KEYCODE_FORWARD_DEL -> "\u001b[3~"
            KeyEvent.KEYCODE_TAB -> if(event.isShiftPressed) "\u001b[Z" else "\t"
            KeyEvent.KEYCODE_ESCAPE -> "\u001b"
            KeyEvent.KEYCODE_DPAD_UP -> "\u001b[A"
            KeyEvent.KEYCODE_DPAD_DOWN -> "\u001b[B"
            KeyEvent.KEYCODE_DPAD_LEFT -> "\u001b[D"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "\u001b[C"
            KeyEvent.KEYCODE_MOVE_HOME -> "\u001b[H"
            KeyEvent.KEYCODE_MOVE_END -> "\u001b[F"
            KeyEvent.KEYCODE_PAGE_UP -> "\u001b[5~"
            KeyEvent.KEYCODE_PAGE_DOWN -> "\u001b[6~"
            else -> when {
                event.isCtrlPressed && code in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z ->
                    (code-KeyEvent.KEYCODE_A+1).toChar().toString()
                event.unicodeChar>0 -> String(Character.toChars(event.unicodeChar))
                else -> return super.onKeyDown(code,event)
            }
        }
        write(data)
        return true
    }
}
