package com.bbpillow.haku.page.attachment

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class OfficeTextExtractorsTest {

  private fun zipBytes(entryName: String, body: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { z ->
      z.putNextEntry(ZipEntry(entryName))
      z.write(body)
      z.closeEntry()
    }
    return out.toByteArray()
  }

  @Test fun rejectsDoctypeAfterLargePrologComments() {
    val comment = "<!-- " + "a".repeat(9_000) + " -->"
    val xml = """<?xml version="1.0"?>$comment<!DOCTYPE root [<!ENTITY e SYSTEM "file:///etc/passwd">]><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>&e;</w:t></w:r></w:p></w:body></w:document>"""
    val docx = zipBytes("word/document.xml", xml.encodeToByteArray())

    assertIs<ExtractResult.Failed>(OfficeTextExtractors.docx.extract("xxe-comment.docx", "", docx))
  }

  @Test fun rejectsUtf16LeAndBeWithoutBomContainingDoctype() {
    val xml = """<?xml version="1.0"?><!DOCTYPE d [<!ENTITY e "x">]><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>ok</w:t></w:r></w:p></w:body></w:document>"""

    val leNoBom = xml.toByteArray(Charsets.UTF_16LE)
    val beNoBom = xml.toByteArray(Charsets.UTF_16BE)

    assertIs<ExtractResult.Failed>(OfficeTextExtractors.docx.extract("utf16le.docx", "", zipBytes("word/document.xml", leNoBom)))
    assertIs<ExtractResult.Failed>(OfficeTextExtractors.docx.extract("utf16be.docx", "", zipBytes("word/document.xml", beNoBom)))
  }

  @Test fun rejectsUtf32LeAndBeContainingDoctype() {
    val xml = """<?xml version="1.0"?><!doctype d><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>ok</w:t></w:r></w:p></w:body></w:document>"""
    val utf32Le = Charset.forName("UTF-32LE")
    val utf32Be = Charset.forName("UTF-32BE")

    val leNoBom = xml.toByteArray(utf32Le)
    val beNoBom = xml.toByteArray(utf32Be)
    val leWithBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00) + leNoBom
    val beWithBom = byteArrayOf(0x00, 0x00, 0xFE.toByte(), 0xFF.toByte()) + beNoBom

    for (payload in listOf(leNoBom, beNoBom, leWithBom, beWithBom)) {
      assertIs<ExtractResult.Failed>(OfficeTextExtractors.docx.extract("utf32.docx", "", zipBytes("word/document.xml", payload)))
    }
  }

  @Test fun extractsValidDocxWithLargePrologCommentsAndNoDoctype() {
    val comment = "<!-- " + "c".repeat(9_000) + " <!DOCTYPE ignored-in-comment> -->"
    val xml = """<?xml version="1.0" encoding="UTF-8"?>$comment<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>PrologOK</w:t></w:r></w:p></w:body></w:document>"""
    val docx = zipBytes("word/document.xml", xml.encodeToByteArray())

    val r = assertIs<ExtractResult.Text>(OfficeTextExtractors.docx.extract("valid-prolog.docx", "", docx))
    assertEquals("PrologOK", r.text)
  }
}
