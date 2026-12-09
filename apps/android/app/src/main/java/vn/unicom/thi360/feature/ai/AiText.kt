package vn.unicom.thi360.feature.ai

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import vn.unicom.thi360.feature.richcontent.formula.FormulaEngine
import vn.unicom.thi360.feature.richcontent.model.FormulaDisplay
import vn.unicom.thi360.feature.richcontent.model.RichBlock
import vn.unicom.thi360.feature.richcontent.model.RichContentMode
import vn.unicom.thi360.feature.richcontent.model.RichDocument
import vn.unicom.thi360.feature.richcontent.model.RichInline
import vn.unicom.thi360.feature.richcontent.parser.RichHtmlParser
import vn.unicom.thi360.feature.richcontent.ui.RichContentView

@Immutable
sealed interface AiTextSegment {
    @Immutable
    data class Text(val value: String) : AiTextSegment

    @Immutable
    data class Math(
        val latex: String,
        val displayMode: Boolean,
        val raw: String,
    ) : AiTextSegment
}

fun parseAiTextSegments(text: String): List<AiTextSegment> {
    if (text.isEmpty()) return emptyList()
    val segments = mutableListOf<AiTextSegment>()
    var cursor = 0

    while (cursor < text.length) {
        val openInline = text.indexOf("\\(", cursor)
        val openBlock = text.indexOf("\\[", cursor)
        val index = when {
            openInline == -1 -> openBlock
            openBlock == -1 -> openInline
            else -> minOf(openInline, openBlock)
        }

        if (index == -1) {
            segments.add(AiTextSegment.Text(text.substring(cursor)))
            break
        }

        val displayMode = text[index + 1] == '['
        val close = if (displayMode) "\\]" else "\\)"
        val end = text.indexOf(close, index + 2)

        if (end == -1) {
            segments.add(AiTextSegment.Text(text.substring(cursor)))
            break
        }

        if (index > cursor) {
            segments.add(AiTextSegment.Text(text.substring(cursor, index)))
        }
        segments.add(
            AiTextSegment.Math(
                latex = text.substring(index + 2, end),
                displayMode = displayMode,
                raw = text.substring(index, end + 2),
            ),
        )
        cursor = end + 2
    }

    return segments
}

fun buildAiRichDocument(text: String): RichDocument {
    val segments = parseAiTextSegments(text)
    if (segments.isEmpty()) return RichDocument(blocks = emptyList())

    val blocks = mutableListOf<RichBlock>()
    val currentInlines = mutableListOf<RichInline>()

    fun flushParagraph() {
        if (currentInlines.isNotEmpty()) {
            blocks.add(RichBlock.Paragraph(currentInlines.toList()))
            currentInlines.clear()
        }
    }

    for (segment in segments) {
        when (segment) {
            is AiTextSegment.Text -> {
                val lines = segment.value.split('\n')
                lines.forEachIndexed { lineIndex, line ->
                    if (lineIndex > 0) {
                        currentInlines.add(RichInline.LineBreak)
                    }
                    if (line.isNotEmpty()) {
                        currentInlines.add(RichInline.Text(line))
                    }
                }
            }

            is AiTextSegment.Math -> {
                val notation = RichHtmlParser.detectNotation(segment.latex)
                if (segment.displayMode) {
                    flushParagraph()
                    blocks.add(
                        RichBlock.FormulaBlock(
                            RichInline.Formula(
                                source = segment.latex,
                                display = FormulaDisplay.Block,
                                notation = notation,
                            ),
                        ),
                    )
                } else {
                    currentInlines.add(
                        RichInline.Formula(
                            source = segment.latex,
                            display = FormulaDisplay.Inline,
                            notation = notation,
                        ),
                    )
                }
            }
        }
    }
    flushParagraph()
    return RichDocument(blocks = blocks)
}

@Composable
fun AiText(
    text: String,
    modifier: Modifier = Modifier,
    formulaEngine: FormulaEngine? = null,
    textSizeSp: Float = 14f,
) {
    val document = remember(text) { buildAiRichDocument(text) }
    if (document.blocks.isEmpty()) return

    RichContentView(
        document = document,
        assets = null,
        mode = RichContentMode.Review,
        formulaEngine = formulaEngine,
        textSizeSp = textSizeSp,
        modifier = modifier.testTag(AiTestTags.AI_TEXT),
    )
}
