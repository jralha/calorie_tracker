package app.calorielog.ui.chat

/**
 * The part of Markdown that Gemini's replies use: bold, italic, code, headings, lists, links and
 * tables. The result is plain text plus the stretches of it to style. Anything that is not clearly
 * formatting is left as written.
 */
object Markdown {
    enum class Style { BOLD, ITALIC, CODE, HEADING, LINK }

    data class Span(val start: Int, val end: Int, val style: Style, val url: String? = null)

    data class Parsed(val text: String, val spans: List<Span>)

    private val RULE = Regex("""\s*([-*_])(\s*\1){2,}\s*""")
    private val HEADING = Regex("""\s{0,3}#{1,6}\s+(.*)""")
    private val BULLET = Regex("""(\s*)[*+-]\s+(.*)""")
    private val TABLE_ROW = Regex("""\s*\|.*\|\s*""")
    private val TABLE_SEPARATOR = Regex("""\s*\|?(\s*:?-+:?\s*\|)+(\s*:?-+:?\s*)?""")
    private val LINK = Regex("""\[([^\]]+)]\((https?://[^\s)]+)\)""")
    private val BARE_URL = Regex("""https?://[^\s)\]]+""")

    fun parse(source: String): Parsed {
        val output = Output()
        val lines = source.replace("\r\n", "\n").split("\n")
        var fenced = false
        lines.forEachIndexed { index, line ->
            when {
                line.trimStart().startsWith("```") -> fenced = !fenced
                fenced -> output.line { styled(Style.CODE) { text.append(line) } }
                RULE.matches(line) || TABLE_SEPARATOR.matches(line) -> Unit
                TABLE_ROW.matches(line) -> {
                    val cells = line.trim().removeSurrounding("|").split("|").joinToString(" · ") { it.trim() }
                    val isHeader = lines.getOrNull(index + 1)?.let(TABLE_SEPARATOR::matches) == true
                    output.line { if (isHeader) styled(Style.BOLD) { inline(cells) } else inline(cells) }
                }
                else -> {
                    val heading = HEADING.matchEntire(line)
                    val bullet = BULLET.matchEntire(line)
                    output.line {
                        when {
                            heading != null -> styled(Style.HEADING) { inline(heading.groupValues[1]) }
                            bullet != null -> {
                                text.append(bullet.groupValues[1]).append("• ")
                                inline(bullet.groupValues[2])
                            }
                            else -> inline(line)
                        }
                    }
                }
            }
        }
        return Parsed(output.text.toString(), output.spans)
    }

    private class Output {
        val text = StringBuilder()
        val spans = mutableListOf<Span>()
        private var lineCount = 0

        fun line(write: Output.() -> Unit) {
            if (lineCount++ > 0) text.append('\n')
            write()
        }

        fun styled(style: Style, url: String? = null, write: Output.() -> Unit) {
            val start = text.length
            write()
            if (text.length > start) spans += Span(start, text.length, style, url)
        }

        fun inline(source: String) {
            var i = 0
            while (i < source.length) i = token(source, i)
        }

        /** Writes whatever starts at [i] and returns where the next thing starts. */
        private fun token(s: String, i: Int): Int {
            val c = s[i]
            if (c == '`') {
                val end = s.indexOf('`', i + 1)
                if (end > i + 1) {
                    styled(Style.CODE) { text.append(s, i + 1, end) }
                    return end + 1
                }
            }
            if (c == '[') {
                LINK.matchAt(s, i)?.let { match ->
                    styled(Style.LINK, match.groupValues[2]) { inline(match.groupValues[1]) }
                    return match.range.last + 1
                }
            }
            if (c == 'h') {
                BARE_URL.matchAt(s, i)?.let { match ->
                    text.append(match.value)
                    return match.range.last + 1
                }
            }
            if (c == '*' || c == '_') {
                for (width in 3 downTo 1) {
                    val end = closing(s, i, c, width)
                    if (end < 0) continue
                    val inner = s.substring(i + width, end)
                    when (width) {
                        3 -> styled(Style.BOLD) { styled(Style.ITALIC) { inline(inner) } }
                        2 -> styled(Style.BOLD) { inline(inner) }
                        else -> styled(Style.ITALIC) { inline(inner) }
                    }
                    return end + width
                }
            }
            text.append(c)
            return i + 1
        }

        /**
         * Where the formatting opened at [start] by [width] copies of [mark] closes, or -1. The text
         * between must not begin or end with a space. Single marks and underscores must also stand at
         * the edge of a word, so that `2*3*4` and `protein_g` stay as written.
         */
        private fun closing(s: String, start: Int, mark: Char, width: Int): Int {
            val delimiter = mark.toString().repeat(width)
            if (!s.startsWith(delimiter, start)) return -1
            val first = s.getOrNull(start + width) ?: return -1
            if (first.isWhitespace() || first == mark) return -1
            val wholeWords = width == 1 || mark == '_'
            val before = s.getOrNull(start - 1)
            if (wholeWords && before != null && (before.isLetterOrDigit() || before == mark)) return -1

            var end = s.indexOf(delimiter, start + width + 1)
            while (end >= 0) {
                // In a longer run of marks, the closing ones are the last.
                if (width > 1) while (s.getOrNull(end + width) == mark) end++
                val after = s.getOrNull(end + width)
                val last = s[end - 1]
                val fits = !last.isWhitespace() &&
                    (!wholeWords || after == null || !(after.isLetterOrDigit() || after == mark)) &&
                    (width != 1 || last != mark)
                if (fits) return end
                end = s.indexOf(delimiter, end + 1)
            }
            return -1
        }
    }
}
