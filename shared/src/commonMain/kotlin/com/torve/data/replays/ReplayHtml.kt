package com.torve.data.replays

/** Small bounded HTML reader. Script contents are data; no JavaScript runs. */
internal object ReplayHtml {
    class Node(val tag: String, val attrs: Map<String, String> = emptyMap(), private val checkpoint: () -> Unit = {}) {
        val children = mutableListOf<Node>()
        var raw = ""
        private var classes: Set<String>? = null
        operator fun get(name: String) = attrs[name].orEmpty()
        fun hasClass(name: String): Boolean {
            checkpoint()
            val value = get("class")
            if (value.isEmpty()) return false
            return name in (classes ?: whitespace.split(value).toSet().also { classes = it })
        }
        fun all(): Sequence<Node> = sequence {
            val pending = ArrayDeque<Node>(); pending.addLast(this@Node)
            var visited = 0
            while (pending.isNotEmpty()) {
                if (visited++ and 63 == 0) checkpoint()
                val node = pending.removeLast(); yield(node)
                for (i in node.children.lastIndex downTo 0) pending.addLast(node.children[i])
            }
        }
        fun text(): String {
            val result = StringBuilder()
            val pending = ArrayDeque<Node>(); pending.addLast(this)
            var visited = 0
            while (pending.isNotEmpty()) {
                if (visited++ and 63 == 0) checkpoint()
                val node = pending.removeLast()
                if (node.tag in rawTags) continue
                if (node.raw.isNotEmpty()) { if (result.isNotEmpty()) result.append(' '); result.append(node.raw) }
                for (i in node.children.lastIndex downTo 0) pending.addLast(node.children[i])
            }
            return whitespace.replace(unescape(result.toString()), " ").trim()
        }
    }
    private val whitespace = Regex("\\s+")
    private val entity = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|amp|quot|apos|lt|gt|nbsp);")
    private val rawTags = setOf("script", "style")
    private val void = setOf("img", "meta", "link", "input", "br", "hr", "source", "area", "embed", "wbr", "track")
    fun parse(html: String, checkpoint: () -> Unit = {}): Node {
        require(html.length <= 2_000_000) { "The website page is too large." }
        val root = Node("document", checkpoint = checkpoint); val stack = mutableListOf(root)
        var offset = 0; var nodes = 0; var textStart = 0
        fun appendText(end: Int) {
            val node = stack.last()
            val count = minOf(end - textStart, 32_768 - node.raw.length)
            if (count > 0) node.raw += html.substring(textStart, textStart + count)
        }
        while (offset < html.length && nodes < 30_000) {
            if (offset and 1023 == 0) checkpoint()
            if (html[offset] != '<') { offset++; continue }
            val start = offset++
            if (html.startsWith("<!--", start)) {
                appendText(start)
                while (offset < html.length && !html.startsWith("-->", offset)) {
                    if (offset and 1023 == 0) checkpoint()
                    offset++
                }
                offset = minOf(html.length, offset + 3); textStart = offset
                continue
            }
            val closing = offset < html.length && html[offset] == '/'
            if (closing) offset++
            if (offset >= html.length || !html[offset].isAsciiLetter()) continue
            val nameStart = offset++
            while (offset < html.length && html[offset].isTagName()) {
                if (offset and 1023 == 0) checkpoint()
                offset++
            }
            val tag = html.substring(nameStart, offset).lowercase()
            val attrsStart = offset
            var quote: Char? = null
            while (offset < html.length) {
                if (offset and 1023 == 0) checkpoint()
                val ch = html[offset]
                if (quote != null) { if (ch == quote) quote = null }
                else if (ch == '\'' || ch == '"') quote = ch
                else if (ch == '>') break
                offset++
            }
            if (offset == html.length) break
            val end = offset++
            appendText(start); textStart = offset
            if (closing) {
                val index = stack.indexOfLast { it.tag == tag }
                if (index > 0) while (stack.size > index) stack.removeAt(stack.lastIndex)
                continue
            }
            val attrs = attributes(html, attrsStart, end, checkpoint)
            if (nodes and 63 == 0) checkpoint()
            val node = Node(tag, attrs, checkpoint); stack.last().children += node; nodes++
            if (tag in rawTags) {
                val content = offset
                val closeTag = "</$tag"
                while (offset < html.length && !(html.startsWith(closeTag, offset, ignoreCase = true) &&
                        html.getOrNull(offset + tag.length + 2)?.let { it.isWhitespace() || it == '>' } == true)) {
                    if (offset and 1023 == 0) checkpoint()
                    offset++
                }
                node.raw = html.substring(content, offset)
                while (offset < html.length && html[offset] != '>') {
                    if (offset and 1023 == 0) checkpoint()
                    offset++
                }
                offset = minOf(html.length, offset + 1); textStart = offset
            } else {
                var tail = end - 1
                while (tail >= attrsStart && html[tail].isWhitespace()) tail--
                if (tag !in void && html.getOrNull(tail) != '/' && stack.size < 64) stack += node
            }
        }
        if (nodes < 30_000) appendText(html.length)
        return root
    }
    // Scan the original string once. Android's regex matcher makes a native copy
    // of its entire input; a new matcher per tag exhausted Fire OS's native heap.
    private fun attributes(html: String, start: Int, end: Int, checkpoint: () -> Unit): Map<String, String> {
        val result = linkedMapOf<String, String>(); var at = start; var count = 0
        while (at < end && count < 80) {
            if (at and 1023 == 0) checkpoint()
            val ch = html[at]
            if (!(ch.isAsciiLetter() || ch == '_' || ch == ':')) { at++; continue }
            val nameStart = at++
            while (at < end && (html[at].isTagName() || html[at] == '.')) {
                if (at and 1023 == 0) checkpoint()
                at++
            }
            val nameEnd = at
            while (at < end && html[at].isWhitespace()) at++
            if (at >= end || html[at] != '=') continue
            at++
            while (at < end && html[at].isWhitespace()) at++
            val quote = html.getOrNull(at)?.takeIf { it == '\'' || it == '"' }
            if (quote != null) at++
            val valueStart = at
            while (at < end && if (quote != null) html[at] != quote else !html[at].isWhitespace()) {
                if (at and 1023 == 0) checkpoint()
                at++
            }
            // Bound individual values before decoding, as well as the page/tree.
            result[html.substring(nameStart, nameEnd).take(128).lowercase()] =
                unescape(html.substring(valueStart, minOf(at, valueStart + 32_768)))
            count++
            if (quote != null && at < end) at++
        }
        return result
    }
    private fun Char.isAsciiLetter() = this in 'A'..'Z' || this in 'a'..'z'
    private fun Char.isTagName() = isAsciiLetter() || this in '0'..'9' || this == ':' || this == '_' || this == '-'
    fun unescape(value: String): String = if ('&' !in value) value else entity.replace(value) {
        when (val name = it.groupValues[1]) {
            "amp" -> "&"; "quot" -> "\""; "apos" -> "'"; "lt" -> "<"; "gt" -> ">"; "nbsp" -> " "
            else -> {
                val code = if (name.startsWith("#x")) name.drop(2).toIntOrNull(16) else name.drop(1).toIntOrNull()
                when { code == null || code !in 1..0x10ffff -> it.value
                    code <= 0xffff -> code.toChar().toString()
                    else -> { val n = code - 0x10000; "${(0xd800 + (n shr 10)).toChar()}${(0xdc00 + (n and 1023)).toChar()}" }
                }
            }
        }
    }
}
