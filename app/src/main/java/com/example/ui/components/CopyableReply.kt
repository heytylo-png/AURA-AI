package com.example.ui.components

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Splits a reply into the parts that get their own Copy button: fenced code blocks, and the
 * text between two divider lines ("────────", "---", "***"). Everything else is plain prose.
 */
object CopyBlocks {

    sealed interface Segment
    /** Ordinary Markdown, shown as before. */
    data class Prose(val markdown: String) : Segment
    /** A ``` block: [code] is copied exactly as written. */
    data class Code(val code: String, val language: String) : Segment
    /** The text between two divider lines, itself split into prose and code. */
    data class Section(val markdown: String, val parts: List<Segment>) : Segment {
        val copyText: String get() = MarkdownRenderer.copyText(markdown)
    }

    private val DIVIDER = Regex("""^\s*(?:[─━═]{3,}|([-*_])(\s*\1){2,})\s*$""")

    private fun isFence(line: String) = line.trimStart().startsWith("```")

    fun isDivider(line: String) = DIVIDER.matches(line)

    /** Text worth copying from a whole reply: clean prose, code exactly as written. */
    fun copyAll(markdown: String): String = MarkdownRenderer.copyText(markdown)

    fun segments(markdown: String): List<Segment> {
        val lines = markdown.replace("\r\n", "\n").split("\n")
        // Divider lines outside code blocks.
        val dividers = mutableListOf<Int>()
        var inFence = false
        lines.forEachIndexed { i, line ->
            if (isFence(line)) inFence = !inFence
            else if (!inFence && isDivider(line)) dividers += i
        }
        if (dividers.size < 2) return codeSplit(lines)

        val out = mutableListOf<Segment>()
        out += codeSplit(lines.subList(0, dividers.first() + 1))
        for (k in 0 until dividers.lastIndex) {
            val inner = lines.subList(dividers[k] + 1, dividers[k + 1])
            if (inner.any { it.isNotBlank() }) {
                val trimmed = inner.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
                out += Section(trimmed.joinToString("\n"), codeSplit(trimmed))
            }
            out += Prose(lines[dividers[k + 1]])
        }
        out += codeSplit(lines.subList(dividers.last() + 1, lines.size))
        return mergeProse(out)
    }

    /** Prose and ``` blocks. A block that never closes runs to the end. */
    private fun codeSplit(lines: List<String>): List<Segment> {
        val out = mutableListOf<Segment>()
        val prose = mutableListOf<String>()
        var code: MutableList<String>? = null
        var language = ""
        for (line in lines) {
            val current = code
            if (isFence(line)) {
                if (current == null) {
                    if (prose.isNotEmpty()) out += Prose(prose.joinToString("\n"))
                    prose.clear()
                    language = line.trim().removePrefix("```").trim()
                    code = mutableListOf()
                } else {
                    out += Code(current.joinToString("\n"), language)
                    code = null
                }
            } else if (current != null) {
                current += line
            } else {
                prose += line
            }
        }
        code?.let { out += Code(it.joinToString("\n"), language) }
        if (prose.isNotEmpty()) out += Prose(prose.joinToString("\n"))
        return mergeProse(out)
    }

    private fun mergeProse(segments: List<Segment>): List<Segment> {
        val out = mutableListOf<Segment>()
        for (s in segments) {
            val last = out.lastOrNull()
            if (s is Prose && last is Prose) out[out.lastIndex] = Prose(last.markdown + "\n" + s.markdown)
            else out += s
        }
        // Blank prose between blocks only adds empty lines.
        return out.filterNot { it is Prose && it.markdown.isBlank() }
    }
}

/** Puts [text] on the clipboard; older Android versions get a "Copied" toast (newer show their own). */
@Composable
fun rememberCopier(): (String) -> Unit {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    return remember(clipboard, context) {
        { text ->
            clipboard.setText(AnnotatedString(text))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

/** True for two seconds after [trigger] changes away from 0, to show "Copied". */
@Composable
private fun copiedFlag(trigger: Int): Boolean {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(trigger) {
        if (trigger == 0) return@LaunchedEffect
        shown = true
        delay(2000)
        shown = false
    }
    return shown
}

/** A 48 dp "Copy" button that says "Copied" for a moment after it is tapped. */
@Composable
fun CopyButton(
    description: String,
    text: () -> String,
    modifier: Modifier = Modifier,
    labelled: Boolean = true
) {
    val copy = rememberCopier()
    var taps by remember { mutableStateOf(0) }
    val copied = copiedFlag(taps)
    val icon = if (copied) Icons.Default.Check else Icons.Default.ContentCopy
    val spoken = if (copied) "Copied" else description
    val onClick: () -> Unit = {
        copy(text())
        taps++
    }
    val semantics = Modifier.semantics {
        contentDescription = spoken
        liveRegion = LiveRegionMode.Polite
    }
    if (labelled) {
        TextButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp).then(semantics)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (copied) "Copied" else "Copy", style = MaterialTheme.typography.labelMedium)
        }
    } else {
        IconButton(onClick = onClick, modifier = modifier.size(48.dp).then(semantics)) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * An AI reply with a Copy button on each code block and each divider section.
 * [tagPrefix] makes the buttons findable in tests ("<prefix>_code_0", "<prefix>_section_0").
 */
@Composable
fun CopyableMarkdown(
    text: String,
    style: TextStyle,
    color: Color,
    codeBackground: Color,
    tagPrefix: String = "reply",
    modifier: Modifier = Modifier
) {
    val segments = remember(text) { CopyBlocks.segments(text) }
    // Nothing to give its own button: exactly as before.
    if (segments.none { it !is CopyBlocks.Prose }) {
        MarkdownText(text = text, modifier = modifier, style = style, color = color, codeBackground = codeBackground)
        return
    }
    var codeIndex = 0
    var sectionIndex = 0
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (segment in segments) {
            when (segment) {
                is CopyBlocks.Prose ->
                    MarkdownText(text = segment.markdown, style = style, color = color, codeBackground = codeBackground)
                is CopyBlocks.Code ->
                    CodeBlock(segment, style, color, codeBackground, "${tagPrefix}_code_${codeIndex++}")
                is CopyBlocks.Section -> {
                    val tag = "${tagPrefix}_section_${sectionIndex++}"
                    Column {
                        for (part in segment.parts) {
                            when (part) {
                                is CopyBlocks.Code ->
                                    CodeBlock(part, style, color, codeBackground, "${tagPrefix}_code_${codeIndex++}")
                                is CopyBlocks.Prose ->
                                    MarkdownText(text = part.markdown, style = style, color = color, codeBackground = codeBackground)
                                is CopyBlocks.Section -> Unit
                            }
                        }
                        CopyButton(
                            description = "Copy section",
                            text = { segment.copyText },
                            modifier = Modifier.align(Alignment.End).testTag(tag)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeBlock(code: CopyBlocks.Code, style: TextStyle, color: Color, background: Color, tag: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(background)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                code.language,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            CopyButton(
                description = if (code.language.isBlank()) "Copy code block" else "Copy ${code.language} code block",
                text = { code.code },
                modifier = Modifier.testTag(tag)
            )
        }
        Text(
            code.code,
            style = style.copy(fontFamily = FontFamily.Monospace),
            color = color,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
        )
    }
}
