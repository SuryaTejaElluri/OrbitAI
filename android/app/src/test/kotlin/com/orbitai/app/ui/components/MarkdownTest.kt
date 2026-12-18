package com.orbitai.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownTest {
  @Test
  fun `parses headings, lists, paragraphs and gaps`() {
    val md = "## Plan\n\n1. **Define scope**\n   - List what's left\n- Ship it\n\nGood luck!\n\n"
    assertEquals(
      listOf(
        MdBlock.Heading("Plan"),
        MdBlock.Gap,
        MdBlock.Bullet("1.", "**Define scope**", 0),
        MdBlock.Bullet("•", "List what's left", 1),
        MdBlock.Bullet("•", "Ship it", 0),
        MdBlock.Gap,
        MdBlock.Paragraph("Good luck!"),
      ),
      parseMarkdown(md),
    )
  }

  @Test
  fun `inline bold and code, unmatched markers stay literal`() {
    val text = inlineMarkdown("Use **bold** and `code` but 2 * 3 stays", Color.Black)
    assertEquals("Use bold and code but 2 * 3 stays", text.text)
    val bold = text.spanStyles.single { it.item.fontWeight == FontWeight.SemiBold }
    assertEquals("bold", text.text.substring(bold.start, bold.end))
  }
}
