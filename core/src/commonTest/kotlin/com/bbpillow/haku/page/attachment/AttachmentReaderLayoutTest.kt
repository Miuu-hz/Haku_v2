package com.bbpillow.haku.page.attachment

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AttachmentReaderLayoutTest {
  @Test fun plainAttachmentResolvesDirectRangeAndHighlightsAcrossMultipleParagraphs() {
    val fullText = "หัวข้อแรก เนื้อหาทั่วไป\n\nช่วงที่สอง มีคำสำคัญ PART_A\n\nช่วงที่สาม มีคำสำคัญ PART_B\n\nช่วงสุดท้าย"
    val start = fullText.indexOf("PART_A")
    val end = fullText.indexOf("PART_B") + "PART_B".length
    val chunkText = fullText.substring(start, end)

    val range = AttachmentReaderLayout.resolveRange(fullText, start, end, chunkText)
    assertEquals(start until end, range)

    val doc = AttachmentReaderLayout.splitParagraphs(fullText, range)
    assertEquals(1, doc.firstHighlightedIndex)
    assertTrue(doc.paragraphs[1].isHighlighted)
    assertTrue(doc.paragraphs[2].isHighlighted)
    assertFalse(doc.paragraphs[0].isHighlighted)
    assertFalse(doc.paragraphs[3].isHighlighted)

    val highlightedText = doc.paragraphs
      .filter { it.isHighlighted }
      .joinToString("") { it.text.substring(it.highlightStart!!, it.highlightEnd!!) }
    assertEquals(chunkText, highlightedText)
  }

  @Test fun markdownSectionRelativeZeroOffsetResolvesDeepInsideDocumentIncludingCrlf() {
    val prefix = (1..25).joinToString("\r\n\r\n") { i -> "## Section $i\r\nข้อความทั่วไปส่วนที่ $i" }
    val targetSectionCrlf = "## Target Section\r\nบรรทัดเป้าหมายสำคัญ 849271\r\nบรรทัดต่อมา"
    val suffix = "\r\n\r\n## Tail Section\r\nข้อความปิดท้าย"
    val fullText = "$prefix\r\n\r\n$targetSectionCrlf$suffix"

    // PageChunker stores section-relative charStart=0 for .md heading sections, and chunk text may use \n
    val chunkTextLf = targetSectionCrlf.replace("\r\n", "\n")
    val resolved = AttachmentReaderLayout.resolveRange(
      fullText = fullText,
      charStart = 0,
      charEnd = chunkTextLf.length,
      chunkText = chunkTextLf,
    )
    assertNotNull(resolved)
    assertEquals(targetSectionCrlf, fullText.substring(resolved))

    val doc = AttachmentReaderLayout.splitParagraphs(fullText, resolved)
    assertNotNull(doc.firstHighlightedIndex)
    assertTrue(doc.firstHighlightedIndex!! > 10, "expected deep paragraph index, got ${doc.firstHighlightedIndex}")
    val highlighted = doc.paragraphs
      .filter { it.isHighlighted }
      .joinToString("") { it.text.substring(it.highlightStart!!, it.highlightEnd!!) }
    assertEquals(targetSectionCrlf, highlighted)
  }

  @Test fun missingOrStaleChunkTextFallsBackToClampedOffsetsSafely() {
    val fullText = "บรรทัดสั้น ๆ เพียงเท่านี้"
    val clamped = AttachmentReaderLayout.resolveRange(fullText, charStart = 5, charEnd = 500, chunkText = "ข้อความเก่าที่ถูกลบ")
    assertEquals(5 until fullText.length, clamped)

    val outOfBounds = AttachmentReaderLayout.resolveRange(fullText, charStart = 999, charEnd = 1200, chunkText = null)
    assertNull(outOfBounds)

    val emptyDoc = AttachmentReaderLayout.splitParagraphs("", 0 until 5)
    assertTrue(emptyDoc.paragraphs.isEmpty())
    assertNull(emptyDoc.firstHighlightedIndex)
  }

  @Test fun large200kMultiLineAndSingleLineDocumentsSplitContiguouslyWithinLimit() {
    val line = "ข้อความมาตรฐานประจำวันในเอกสารแนบขนาดใหญ่เพื่อทดสอบการแบ่งย่อหน้า.\n"
    val multiLine = line.repeat(3_000) // ~207,000 chars
    assertTrue(multiLine.length >= 200_000)
    val targetLineStart = multiLine.indexOf(line, startIndex = 150_000)
    val multiRange = targetLineStart until (targetLineStart + line.length)
    val multiDoc = AttachmentReaderLayout.splitParagraphs(multiLine, multiRange)
    assertContiguousAndBounded(multiLine, multiDoc, multiRange)

    val singleLine = "ก".repeat(120_000) + "NEEDLE_200K" + "ข".repeat(80_000)
    assertTrue(singleLine.length >= 200_000)
    val needleStart = singleLine.indexOf("NEEDLE_200K")
    val singleRange = needleStart until (needleStart + "NEEDLE_200K".length)
    val singleDoc = AttachmentReaderLayout.splitParagraphs(singleLine, singleRange)
    assertContiguousAndBounded(singleLine, singleDoc, singleRange)
  }

  private fun assertContiguousAndBounded(fullText: String, doc: ReaderDocumentOutput, range: IntRange) {
    assertTrue(doc.paragraphs.isNotEmpty())
    assertEquals(0, doc.paragraphs.first().charStart)
    assertEquals(fullText.length, doc.paragraphs.last().charEnd)
    var expectedStart = 0
    for ((idx, p) in doc.paragraphs.withIndex()) {
      assertEquals(idx, p.index)
      assertEquals(expectedStart, p.charStart)
      assertTrue(p.text.length in 1..AttachmentReaderLayout.DEFAULT_MAX_PARAGRAPH_CHARS)
      assertEquals(fullText.substring(p.charStart, p.charEnd), p.text)
      expectedStart = p.charEnd
    }
    val hlIdx = assertNotNull(doc.firstHighlightedIndex)
    assertTrue(doc.paragraphs[hlIdx].isHighlighted)
    val reconstructed = doc.paragraphs
      .filter { it.isHighlighted }
      .joinToString("") { it.text.substring(it.highlightStart!!, it.highlightEnd!!) }
    assertEquals(fullText.substring(range), reconstructed)
  }

  @Test fun duplicateChunkTextPrefersOccurrenceNearestCharStartForLfAndCrlf() {
    val repeatedLf = "## Repeated\nบรรทัดซ้ำสำคัญ 777"
    val fullLf = "ส่วนต้น $repeatedLf\n" + "ข้อความคั่นกลางทั่วไป ".repeat(20) + repeatedLf + "\nส่วนท้าย"
    val firstStartLf = fullLf.indexOf(repeatedLf)
    val secondStartLf = fullLf.lastIndexOf(repeatedLf)
    assertTrue(secondStartLf > firstStartLf + 200)

    val nearSecondLf = AttachmentReaderLayout.resolveRange(
      fullText = fullLf,
      charStart = secondStartLf - 5,
      charEnd = secondStartLf + 10,
      chunkText = repeatedLf,
    )
    assertEquals(secondStartLf until (secondStartLf + repeatedLf.length), nearSecondLf)

    val nearFirstLf = AttachmentReaderLayout.resolveRange(
      fullText = fullLf,
      charStart = firstStartLf + 4,
      charEnd = firstStartLf + 12,
      chunkText = repeatedLf,
    )
    assertEquals(firstStartLf until (firstStartLf + repeatedLf.length), nearFirstLf)

    val repeatedCrlf = "## Repeated\r\nบรรทัดซ้ำสำคัญ 888\r\nต่อท้าย"
    val fullCrlf = "หัวข้อนำ\r\n$repeatedCrlf\r\n" + "ข้อมูลคั่นกลาง\r\n".repeat(25) + "$repeatedCrlf\r\nปิดท้าย"
    val firstStartCrlf = fullCrlf.indexOf(repeatedCrlf)
    val secondStartCrlf = fullCrlf.lastIndexOf(repeatedCrlf)
    assertTrue(secondStartCrlf > firstStartCrlf + 200)

    val needleLf = repeatedCrlf.replace("\r\n", "\n")
    val nearSecondCrlf = AttachmentReaderLayout.resolveRange(
      fullText = fullCrlf,
      charStart = secondStartCrlf - 3,
      charEnd = secondStartCrlf + 8,
      chunkText = needleLf,
    )
    assertEquals(secondStartCrlf until (secondStartCrlf + repeatedCrlf.length), nearSecondCrlf)

    val nearFirstCrlf = AttachmentReaderLayout.resolveRange(
      fullText = fullCrlf,
      charStart = firstStartCrlf + 2,
      charEnd = firstStartCrlf + 9,
      chunkText = needleLf,
    )
    assertEquals(firstStartCrlf until (firstStartCrlf + repeatedCrlf.length), nearFirstCrlf)
  }

  @Test fun zeroWidthRangeReturnsNullWhenChunkMissingOrNull() {
    val fullText = "ข้อความตัวอย่างสำหรับทดสอบช่วงศูนย์"
    assertNull(AttachmentReaderLayout.resolveRange(fullText, 10, 10, chunkText = null))
    assertNull(AttachmentReaderLayout.resolveRange(fullText, 10, 10, chunkText = "missing"))
  }
}
