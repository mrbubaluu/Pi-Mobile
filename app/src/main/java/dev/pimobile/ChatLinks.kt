package dev.pimobile

import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Region
import android.net.Uri
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.method.ArrowKeyMovementMethod
import android.text.style.URLSpan
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import android.widget.Toast
import io.noties.markwon.core.spans.CodeBlockSpan
import io.noties.markwon.core.spans.CodeSpan
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val webAddress = Regex("""(?i)\bhttps?://[^\s<>"`«»“”]+""")

private fun isWebLink(url: String): Boolean {
    if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) return false
    if (url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return false
    val parsed = url.toHttpUrlOrNull() ?: return false
    return parsed.username.isEmpty() && parsed.password.isEmpty() && !Uri.parse(url).host.isNullOrEmpty()
}

internal fun webLinks(text: CharSequence, add: (String, Int, Int) -> Unit) {
    val opening = "([{"
    val closing = ")]}"
    val balances = IntArray(opening.length)
    for (match in webAddress.findAll(text)) {
        val raw = match.value
        balances.fill(0)
        for (char in raw) {
            val open = opening.indexOf(char)
            val close = closing.indexOf(char)
            if (open >= 0) balances[open]--
            if (close >= 0) balances[close]++
        }
        var end = raw.length
        while (end > 0) {
            val last = raw[end - 1]
            val close = closing.indexOf(last)
            if (close >= 0 && balances[close] > 0) balances[close]--
            else if (last !in ".,;:!?'…") break
            end--
        }
        val url = raw.substring(0, end)
        if (isWebLink(url)) add(url, match.range.first, match.range.first + end)
    }
}

private fun openWebLink(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url).normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE)
    runCatching { context.startActivity(intent) }.onFailure {
        Toast.makeText(context, "No se pudo abrir el enlace. Comprueba el navegador.", Toast.LENGTH_LONG).show()
    }
}

private class ChatLink(url: String) : URLSpan(url) {
    override fun onClick(widget: View) = openWebLink(widget.context, url)
}

/** Keep Markdown destinations even when the visible label looks like a different URL. */
internal fun linkedProse(source: Spanned): Spanned {
    val text = SpannableString(source)
    webLinks(source) { url, start, end ->
        if (source.getSpans(start, end, URLSpan::class.java).isEmpty() &&
            source.getSpans(start, end, CodeSpan::class.java).isEmpty() &&
            source.getSpans(start, end, CodeBlockSpan::class.java).isEmpty()) {
            text.setSpan(ChatLink(url), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    for (span in source.getSpans(0, source.length, URLSpan::class.java)) {
        text.removeSpan(span)
        if (isWebLink(span.url)) text.setSpan(ChatLink(span.url), source.getSpanStart(span),
            source.getSpanEnd(span), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    return text
}

internal fun linkedPlainText(text: String): Spanned? {
    if (!text.contains("://")) return null
    val linked = linkedProse(SpannableString(text))
    return linked.takeIf { it.getSpans(0, it.length, URLSpan::class.java).isNotEmpty() }
}

/** Preserve selectable TextView's movement method, adding only short taps on a link. */
internal class ChatLinkMovement(context: Context) : ArrowKeyMovementMethod() {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var pressed: URLSpan? = null

    private fun hit(view: TextView, text: Spannable, event: MotionEvent): URLSpan? {
        val layout = view.layout ?: return null
        val x = event.x - view.totalPaddingLeft + view.scrollX
        val y = event.y - view.totalPaddingTop + view.scrollY
        if (y < 0 || y >= layout.height) return null
        val line = layout.getLineForVertical(y.toInt())
        if (x < layout.getLineLeft(line) || x > layout.getLineRight(line)) return null
        val offset = layout.getOffsetForHorizontal(line, x)
        // The nearest cursor position can be on either side of a glyph. Check the
        // actual span bounds so touching adjacent prose does not open the link.
        val point = Region(x.toInt(), y.toInt(), x.toInt() + 1, y.toInt() + 1)
        val path = Path()
        return text.getSpans(offset, offset, URLSpan::class.java).firstOrNull { span ->
            layout.getSelectionPath(text.getSpanStart(span), text.getSpanEnd(span), path)
            Region().setPath(path, point)
        }
    }

    override fun onTouchEvent(widget: TextView, buffer: Spannable, event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            startX = event.x
            startY = event.y
            pressed = if (widget.hasSelection()) null else hit(widget, buffer, event)
        } else if (action == MotionEvent.ACTION_CANCEL || event.pointerCount > 1 ||
            kotlin.math.abs(event.x - startX) > slop || kotlin.math.abs(event.y - startY) > slop ||
            event.eventTime - event.downTime >= ViewConfiguration.getLongPressTimeout()) {
            pressed = null
        }
        val handled = super.onTouchEvent(widget, buffer, event)
        if (action == MotionEvent.ACTION_UP) {
            val link = pressed
            pressed = null
            if (link != null && link === hit(widget, buffer, event)) {
                link.onClick(widget)
                return true
            }
        }
        return handled
    }
}
