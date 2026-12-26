package com.bbpillow.haku.surface.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatMarkdownTest {
  @Test
  fun deepHeadingsLoseTheirHashes() {
    assertEquals(listOf<MdBlock>(MdBlock.Heading(listOf(MdSpan("deep")))), ChatMarkdown.parse("###### deep"))
    assertTrue(ChatMarkdown.parse("####### seven").single() is MdBlock.Paragraph)
  }

  @Test
  fun testBoldInMiddleGivesThreeSpans() {
    val blocks = ChatMarkdown.parse("hello **bold** world")
    assertEquals(1, blocks.size)
    val p = blocks[0] as MdBlock.Paragraph
    assertEquals(3, p.spans.size)
    assertEquals(MdSpan("hello "), p.spans[0])
    assertEquals(MdSpan("bold", bold = true), p.spans[1])
    assertEquals(MdSpan(" world"), p.spans[2])
  }

  @Test
  fun testHeadingBulletsAndNumbered() {
    val text = """
      # หัวข้อ
      * bullet star
      - bullet dash
      2. item two
        * nested bullet
    """.trimIndent()
    val blocks = ChatMarkdown.parse(text)
    assertEquals(5, blocks.size)

    val heading = blocks[0] as MdBlock.Heading
    assertEquals(listOf(MdSpan("หัวข้อ")), heading.spans)

    val bStar = blocks[1] as MdBlock.ListItem
    assertEquals("•", bStar.marker)
    assertEquals(0, bStar.depth)
    assertEquals(listOf(MdSpan("bullet star")), bStar.spans)

    val bDash = blocks[2] as MdBlock.ListItem
    assertEquals("•", bDash.marker)
    assertEquals(0, bDash.depth)
    assertEquals(listOf(MdSpan("bullet dash")), bDash.spans)

    val numbered = blocks[3] as MdBlock.ListItem
    assertEquals("2.", numbered.marker)
    assertEquals(0, numbered.depth)
    assertEquals(listOf(MdSpan("item two")), numbered.spans)

    val nested = blocks[4] as MdBlock.ListItem
    assertEquals("•", nested.marker)
    assertEquals(1, nested.depth)
    assertEquals(listOf(MdSpan("nested bullet")), nested.spans)
  }

  @Test
  fun testFenceWithLanguageAndUnclosed() {
    val withLang = """
      ```kotlin
      val x = 42
      ```
    """.trimIndent()
    val blocks1 = ChatMarkdown.parse(withLang)
    assertEquals(1, blocks1.size)
    assertEquals(MdBlock.Code("val x = 42"), blocks1[0])

    val unclosed = """
      ```python
      print("stream")
    """.trimIndent()
    val blocks2 = ChatMarkdown.parse(unclosed)
    assertEquals(1, blocks2.size)
    assertEquals(MdBlock.Code("print(\"stream\")"), blocks2[0])
  }

  @Test
  fun testUnclosedMarkAndMathExpressionStayPlain() {
    val unclosed = ChatMarkdown.parse("**กุ้ง")
    assertEquals(1, unclosed.size)
    val p1 = unclosed[0] as MdBlock.Paragraph
    assertEquals(listOf(MdSpan("**กุ้ง")), p1.spans)

    val math = ChatMarkdown.parse("2 * 3 * 4")
    assertEquals(1, math.size)
    val p2 = math[0] as MdBlock.Paragraph
    assertEquals(listOf(MdSpan("2 * 3 * 4")), p2.spans)
  }

  @Test
  fun testBlankInputGivesEmptyList() {
    assertEquals(emptyList(), ChatMarkdown.parse(""))
    assertEquals(emptyList(), ChatMarkdown.parse("   "))
    assertEquals(emptyList(), ChatMarkdown.parse("\n\n  \t\n"))
  }

  @Test
  fun testThaiSample() {
    val sample = "**ส่วนผสม:**\n\n*   **กุ้ง:** 500 กรัม\n*   น้ำ 2 ลิตร"
    val blocks = ChatMarkdown.parse(sample)
    assertEquals(3, blocks.size)

    val p = blocks[0] as MdBlock.Paragraph
    assertEquals(listOf(MdSpan("ส่วนผสม:", bold = true)), p.spans)

    val item1 = blocks[1] as MdBlock.ListItem
    assertEquals("•", item1.marker)
    assertEquals(0, item1.depth)
    assertEquals(listOf(MdSpan("กุ้ง:", bold = true), MdSpan(" 500 กรัม")), item1.spans)

    val item2 = blocks[2] as MdBlock.ListItem
    assertEquals("•", item2.marker)
    assertEquals(0, item2.depth)
    assertEquals(listOf(MdSpan("น้ำ 2 ลิตร")), item2.spans)
  }

  @Test
  fun testMixedSampleKeepsAllWords() {
    val sample = """
      # แนะนำเมนู
      วันนี้มีอาหารพิเศษ **ต้มยำกุ้ง** รสจัดจ้านและ *สลัดผัก* สดใหม่
      ใช้โค้ด `HAKU20` เพื่อรับส่วนลด
      * สั่งได้ถึง `20:00`
      2. จัดส่งฟรีเมื่อสั่งครบ 500 บาท
    """.trimIndent()
    val blocks = ChatMarkdown.parse(sample)
    val allText = blocks.joinToString(" ") { block ->
      when (block) {
        is MdBlock.Heading -> block.spans.joinToString("") { it.text }
        is MdBlock.Paragraph -> block.spans.joinToString("") { it.text }
        is MdBlock.ListItem -> block.spans.joinToString("") { it.text }
        is MdBlock.Code -> block.text
        is MdBlock.Divider -> ""
        is MdBlock.Table -> (listOf(block.header) + block.rows).flatten().flatten().joinToString(" ") { it.text }
      }
    }
    val words = listOf("แนะนำเมนู", "วันนี้มีอาหารพิเศษ", "ต้มยำกุ้ง", "รสจัดจ้านและ", "สลัดผัก", "สดใหม่", "HAKU20", "20:00", "จัดส่งฟรีเมื่อสั่งครบ 500 บาท")
    for (word in words) {
      assertTrue(allText.contains(word), "Missing word '$word' in '$allText'")
    }
  }

  @Test
  fun testDividerBetweenParagraphs() {
    for (marker in listOf("***", "---", "___", "* * *")) {
      val text = "ก่อน\n$marker\nหลัง"
      val blocks = ChatMarkdown.parse(text)
      assertEquals(3, blocks.size, "Failed for marker: $marker")
      val p1 = blocks[0] as MdBlock.Paragraph
      assertEquals("ก่อน", p1.spans.joinToString("") { it.text })
      assertEquals(MdBlock.Divider, blocks[1])
      val p2 = blocks[2] as MdBlock.Paragraph
      assertEquals("หลัง", p2.spans.joinToString("") { it.text })
    }
  }

  @Test
  fun testBulletsBoldAndFenceNotConfusedWithDivider() {
    val bulletBlocks = ChatMarkdown.parse("- item")
    assertEquals(1, bulletBlocks.size)
    val item = bulletBlocks[0] as MdBlock.ListItem
    assertEquals("•", item.marker)
    assertEquals(listOf(MdSpan("item")), item.spans)

    val boldBlocks = ChatMarkdown.parse("**bold**")
    assertEquals(1, boldBlocks.size)
    val boldPara = boldBlocks[0] as MdBlock.Paragraph
    assertEquals(listOf(MdSpan("bold", bold = true)), boldPara.spans)

    val fenceText = "```\n***\n```"
    val fenceBlocks = ChatMarkdown.parse(fenceText)
    assertEquals(1, fenceBlocks.size)
    assertEquals(MdBlock.Code("***"), fenceBlocks[0])
  }

  @Test
  fun testMathDelimitersAndCommandsConverted() {
    val math1 = ChatMarkdown.parse("""$12 \times 3 = 36$""")
    assertEquals(1, math1.size)
    val p1 = math1[0] as MdBlock.Paragraph
    assertEquals(listOf(MdSpan("12 × 3 = 36")), p1.spans)

    val math2 = ChatMarkdown.parse("""$$\frac{1}{2}$$""")
    assertEquals(1, math2.size)
    val p2 = math2[0] as MdBlock.Paragraph
    assertEquals(listOf(MdSpan("1/2")), p2.spans)
  }

  @Test
  fun testMoneyAndInlineCodePreserved() {
    val money1 = ChatMarkdown.parse("ราคา $5 และ $10")
    assertEquals(1, money1.size)
    val p1 = money1[0] as MdBlock.Paragraph
    assertEquals(listOf(MdSpan("ราคา $5 และ $10")), p1.spans)

    val money2 = ChatMarkdown.parse("$5-$10")
    assertEquals(1, money2.size)
    val p2 = money2[0] as MdBlock.Paragraph
    assertEquals(listOf(MdSpan("$5-$10")), p2.spans)

    val code = ChatMarkdown.parse("`\$x = 1`")
    assertEquals(1, code.size)
    val p3 = code[0] as MdBlock.Paragraph
    assertEquals(listOf(MdSpan("\$x = 1", code = true)), p3.spans)
  }

  @Test
  fun testUnknownCommandKeptWithoutCrashing() {
    val blocks = ChatMarkdown.parse("""$\unknown = 1$""")
    assertEquals(1, blocks.size)
    val p = blocks[0] as MdBlock.Paragraph
    assertEquals(listOf(MdSpan("""\unknown = 1""")), p.spans)
  }

  @Test
  fun testPricesJoinedByAnOperatorKeepTheirDollars() {
    assertEquals(listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("$5+$10")))), ChatMarkdown.parse("$5+$10"))
    assertEquals(listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("$10/$20")))), ChatMarkdown.parse("$10/$20"))
  }

  @Test
  fun testHeadingMarksWithoutTextDrawNothing() {
    assertEquals(emptyList(), ChatMarkdown.parse("###"))
    assertEquals(listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("ก")))), ChatMarkdown.parse("ก\n###"))
  }

  @Test
  fun testMathReplacements() {
    val text = """$\div \cdot \pm \le \leq \ge \geq \neq \approx \% \sqrt{x} \text{hello} = 0$"""
    val blocks = ChatMarkdown.parse(text)
    assertEquals(1, blocks.size)
    val p = blocks[0] as MdBlock.Paragraph
    assertEquals(listOf(MdSpan("÷ · ± ≤ ≤ ≥ ≥ ≠ ≈ % √x hello = 0")), p.spans)
  }

  @Test
  fun testAdjacentPlainLinesJoinIntoOneParagraph() {
    val sample = "บรรทัดที่ 1\nบรรทัดที่ 2"
    val blocks = ChatMarkdown.parse(sample)
    assertEquals(1, blocks.size)
    val p = blocks[0] as MdBlock.Paragraph
    assertEquals("บรรทัดที่ 1\nบรรทัดที่ 2", p.spans.joinToString("") { it.text })
  }

  private fun para(t: String, partial: Boolean = true) = ChatMarkdown.parse(t, partial)

  @Test
  fun testPartialUnclosedBold() {
    assertEquals(listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("ตัว", bold = true)))), para("**ตัว"))
    assertEquals(
      listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("ข้อความ "), MdSpan("ตัวหนา", bold = true)))),
      para("ข้อความ **ตัวหนา"),
    )
    assertEquals(listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("ก")))), para("ก**"))
  }

  @Test
  fun testPartialCodeAndItalic() {
    assertEquals(listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("โค้ด", code = true)))), para("`โค้ด"))
    assertEquals(
      listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("a "), MdSpan("เอียง", italic = true)))),
      para("a *เอียง"),
    )
  }

  @Test
  fun testPartialListDividerMathUntouched() {
    assertEquals(listOf<MdBlock>(MdBlock.ListItem("•", 0, listOf(MdSpan("รายการ")))), para("* รายการ"))
    assertEquals(listOf<MdBlock>(MdBlock.Divider), para("***"))
    assertEquals(listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("2*3")))), para("$2*3$"))
    assertEquals(listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("\$2*3")))), para("\$2*3"))
    assertEquals(
      listOf<MdBlock>(MdBlock.ListItem("•", 0, listOf(MdSpan("หัว", bold = true)))),
      para("- **หัว"),
    )
  }

  @Test
  fun testPartialCodeFenceUntouched() {
    assertEquals(listOf<MdBlock>(MdBlock.Code("**x")), para("```\n**x"))
  }

  @Test
  fun testPartialOnlyLastBlock() {
    val blocks = para("**ก\n\nข **ค")
    assertEquals(MdBlock.Paragraph(listOf(MdSpan("**ก"))), blocks[0])
    assertEquals(MdBlock.Paragraph(listOf(MdSpan("ข "), MdSpan("ค", bold = true))), blocks[1])
  }

  @Test
  fun testNotPartialKeepsOld() {
    assertEquals(ChatMarkdown.parse("**ตัว"), ChatMarkdown.parse("**ตัว", partial = false))
    assertEquals(listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("**ตัว")))), ChatMarkdown.parse("**ตัว"))
    assertEquals(listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("`โค้ด")))), ChatMarkdown.parse("`โค้ด"))
  }

  @Test
  fun testPartialBalancedEqualsFinal() {
    val t = "สวัสดี **ตัวหนา** และ *เอียง* กับ `โค้ด`\n- ข้อ\n\n1. หนึ่ง"
    assertEquals(ChatMarkdown.parse(t), ChatMarkdown.parse(t, partial = true))
  }

  private fun row(vararg cells: String) = cells.map { if (it.isEmpty()) emptyList() else listOf(MdSpan(it)) }

  private fun table(header: List<List<MdSpan>>, vararg rows: List<List<MdSpan>>): MdBlock = MdBlock.Table(header, rows.toList())

  @Test
  fun testTable() {
    assertEquals(
      listOf(table(row("เมนู", "ราคา"), row("กุ้ง", "50"), listOf(listOf(MdSpan("ปลา", bold = true)), listOf(MdSpan("60"))))),
      ChatMarkdown.parse("| เมนู | ราคา |\n|---|:--:|\n| กุ้ง | 50 |\n| **ปลา** | 60 |"),
    )
  }

  @Test
  fun testTableWithoutOuterPipes() {
    assertEquals(listOf(table(row("a", "b"), row("1", "2"))), ChatMarkdown.parse("a | b\n--- | ---\n1 | 2"))
  }

  @Test
  fun testTableEscapedPipeAndCodePipe() {
    assertEquals(
      listOf(table(row("a", "b"), listOf(listOf(MdSpan("x|y")), listOf(MdSpan("p|q", code = true))))),
      ChatMarkdown.parse("|a|b|\n|-|-|\n| x\\|y | `p|q` |"),
    )
  }

  @Test
  fun testTableShortAndLongRows() {
    assertEquals(
      listOf(table(row("a", "b"), row("1", ""), row("1", "2"), row("", "2"))),
      ChatMarkdown.parse("|a|b|\n|-|-|\n|1|\n|1|2|3|\n||2|"),
    )
  }

  @Test
  fun testPipeWithoutDelimiterStaysParagraph() {
    assertEquals(listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("a | b\nc")))), ChatMarkdown.parse("a | b\nc"))
    // a delimiter with a different cell count does not start a table either
    assertEquals(listOf<MdBlock>(MdBlock.Paragraph(listOf(MdSpan("a | b\n|---|")))), ChatMarkdown.parse("a | b\n|---|"))
    assertEquals(listOf(MdBlock.Paragraph(listOf(MdSpan("a | b"))), MdBlock.Divider), ChatMarkdown.parse("a | b\n---"))
  }

  @Test
  fun testTextAroundTable() {
    val before = MdBlock.Paragraph(listOf(MdSpan("ก่อน")))
    val after = MdBlock.Paragraph(listOf(MdSpan("หลัง")))
    val t = table(row("a", "b"), row("1", "2"))
    assertEquals(listOf(before, t, after), ChatMarkdown.parse("ก่อน\n|a|b|\n|-|-|\n|1|2|\n\nหลัง"))
    assertEquals(listOf(before, t, after), ChatMarkdown.parse("ก่อน\n|a|b|\n|-|-|\n|1|2|\nหลัง"))
    assertEquals(listOf(t, MdBlock.Code("x|y")), ChatMarkdown.parse("|a|b|\n|-|-|\n|1|2|\n```\nx|y\n```"))
    assertEquals(listOf<MdBlock>(MdBlock.Code("|a|b|\n|-|-|")), ChatMarkdown.parse("```\n|a|b|\n|-|-|\n```"))
  }

  @Test
  fun testPartialEveryTablePrefixKeepsText() {
    val text = "ก่อน\n| เมนู | ราคา |\n|---|---|\n| **กุ้ง** | `50` |"
    for (end in 0..text.length) para(text.substring(0, end))
    assertEquals(ChatMarkdown.parse(text), para(text))
    assertEquals(listOf(table(row("a", "b"), listOf(listOf(MdSpan("1")), listOf(MdSpan("ค", bold = true))))), para("|a|b|\n|-|-|\n|1|**ค"))
  }
}
