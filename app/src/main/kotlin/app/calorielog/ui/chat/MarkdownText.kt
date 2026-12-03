package app.calorielog.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

/** An agent reply with its formatting shown rather than spelled out. */
@Composable
fun MarkdownText(source: String) {
    val linkColor = MaterialTheme.colorScheme.primary
    val text = remember(source, linkColor) {
        val parsed = Markdown.parse(source)
        val link = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
        buildAnnotatedString {
            append(parsed.text)
            parsed.spans.forEach { span ->
                when (span.style) {
                    Markdown.Style.BOLD, Markdown.Style.HEADING ->
                        addStyle(SpanStyle(fontWeight = FontWeight.Bold), span.start, span.end)
                    Markdown.Style.ITALIC -> addStyle(SpanStyle(fontStyle = FontStyle.Italic), span.start, span.end)
                    Markdown.Style.CODE -> addStyle(SpanStyle(fontFamily = FontFamily.Monospace), span.start, span.end)
                    Markdown.Style.LINK -> addLink(LinkAnnotation.Url(span.url.orEmpty(), link), span.start, span.end)
                }
            }
        }
    }
    Text(text)
}
