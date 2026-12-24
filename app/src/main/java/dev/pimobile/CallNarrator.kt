package dev.pimobile

import org.json.JSONObject
import org.commonmark.node.*
import org.commonmark.parser.Parser

/** Interpret live patches only. History, reasoning, shell output and diffs aren't narration. */
internal class CallNarrator {
    private val markdown = Parser.builder().build()
    private var message = ""
    private var offset = 0
    private val completed = linkedSetOf<String>()
    private val boundary = Regex("[.!?](?=\\s)|\\n")

    fun update(row: JSONObject, previous: JSONObject?): String {
        val id = row.str("id")
        val running = row.optBoolean("running")
        return when (row.str("role")) {
            "assistant" -> {
                if (id != message) {
                    message = id
                    // If the call began in mid-answer, skip the part already on screen.
                    offset = previous?.str("text").orEmpty().length
                }
                val text = row.str("text")
                if (offset >= text.length) return ""
                val end = if (!running) text.length else {
                    val match = boundary.findAll(text, offset).lastOrNull() ?: return ""
                    match.range.last + 1
                }
                val piece = text.substring(offset, end)
                // Wait for the end of a fenced block; never treat its next line as prose.
                if (running && ("```" in piece || "~~~" in piece)) return ""
                offset = end
                prose(piece)
            }
            "tool" -> {
                if (running || !completed.add(id)) return ""
                if (completed.size > 128) completed.remove(completed.first())
                if (row.optBoolean("failed")) return "Una herramienta ha fallado. Revisa el chat."
                val file = runCatching { JSONObject(row.str("args")).str("path") }.getOrNull()
                    ?.substringAfterLast('/')?.take(64).orEmpty().ifBlank { "un archivo" }
                when (row.str("title")) {
                    "edit" -> "Pi ha modificado $file."
                    "write" -> "Pi ha escrito $file."
                    "read" -> "Pi ha leído $file."
                    "bash" -> "Ha terminado un comando."
                    else -> ""
                }
            }
            else -> ""
        }
    }

    private fun prose(source: String): String = buildString {
        markdown.parse(source).accept(object : AbstractVisitor() {
            override fun visit(text: Text) { append(text.literal).append(' ') }
            override fun visit(code: Code) { if (code.literal.length < 80) append(code.literal).append(' ') }
        })
    }.trim()
}
