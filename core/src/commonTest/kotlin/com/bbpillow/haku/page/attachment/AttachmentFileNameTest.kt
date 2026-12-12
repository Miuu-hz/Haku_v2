package com.bbpillow.haku.page.attachment

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AttachmentFileNameTest {
  @Test fun stripsPathTraversalAndSeparators() {
    assertEquals("report.pdf", AttachmentFileName.sanitize("../../secret/report.pdf"))
    assertEquals("c.txt", AttachmentFileName.sanitize("""a\b\c.txt"""))
    assertEquals("c.txt", AttachmentFileName.sanitize("""a/b\c.txt"""))
    assertEquals("filetxt", AttachmentFileName.sanitize("..file..txt"))
  }

  @Test fun stripsControlAndUnicodeFormatCharactersIncludingBidiOverride() {
    assertEquals("invoice_fdp.exe", AttachmentFileName.sanitize("invoice_\u202Efdp.exe"))
    assertEquals("note.txt", AttachmentFileName.sanitize("\u200Bno\u0000te\u001F\uFEFF.txt"))
  }

  @Test fun capsLengthWhilePreservingExtensionAndHandlesPathologicalExtension() {
    val longDocx = "a".repeat(150) + ".docx"
    val sanitizedDocx = AttachmentFileName.sanitize(longDocx)
    assertTrue(sanitizedDocx.length <= AttachmentFileName.MAX_LENGTH)
    assertTrue(sanitizedDocx.endsWith(".docx"))

    val pathologicalExt = "a." + "x".repeat(120)
    val sanitizedPathological = AttachmentFileName.sanitize(pathologicalExt)
    assertTrue(sanitizedPathological.length <= AttachmentFileName.MAX_LENGTH)

    val surrogateStem = "a".repeat(94) + "\uD83D\uDE00" + ".docx"
    val sanitizedSurrogate = AttachmentFileName.sanitize(surrogateStem)
    assertTrue(sanitizedSurrogate.length <= AttachmentFileName.MAX_LENGTH)
    assertTrue(sanitizedSurrogate.endsWith(".docx"))
    assertFalse(sanitizedSurrogate.removeSuffix(".docx").last().isHighSurrogate())
  }

  @Test fun blankOrDotsOnlyFallsBackToDefaultName() {
    assertEquals(AttachmentFileName.FALLBACK_NAME, AttachmentFileName.sanitize("..."))
    assertEquals(AttachmentFileName.FALLBACK_NAME, AttachmentFileName.sanitize("\u202E"))
    assertEquals(AttachmentFileName.FALLBACK_NAME, AttachmentFileName.sanitize("   "))
    assertEquals(AttachmentFileName.FALLBACK_NAME, AttachmentFileName.sanitize("dir/"))
  }
}
