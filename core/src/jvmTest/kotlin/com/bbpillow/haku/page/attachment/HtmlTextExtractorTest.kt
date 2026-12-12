package com.bbpillow.haku.page.attachment

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HtmlTextExtractorTest {

  private fun zip(vararg entries: Pair<String, String>): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { z ->
      for ((name, body) in entries) {
        z.putNextEntry(ZipEntry(name))
        z.write(body.toByteArray(Charsets.UTF_8))
        z.closeEntry()
      }
    }
    return out.toByteArray()
  }

  @Test fun dropsHeadScriptStyleNoscriptAndComments() {
    val html = """
      <!DOCTYPE html>
      <html>
      <head>
        <title>Hidden Title</title>
        <STYLE>.x { color: red; }</STYLE>
        <script>console.log("secret js")</script>
      </head>
      <body>
        <!-- single line comment -->
        <!--
          multi-line comment with <p>fake</p>
        -->
        <header>Page Header</header>
        <script src="app.js" />
        <SCRIPT type="text/javascript">var a = 1 < 2;</SCRIPT>
        <style>p { display: none; }</style>
        <noscript>Please enable JavaScript</noscript>
        <p>Main Body</p>
      </body>
      </html>
    """.trimIndent()

    val r = assertIs<ExtractResult.Text>(HtmlTextExtractor.extract("a.html", "text/html", html.encodeToByteArray()))
    assertTrue("Page Header" in r.text, r.text)
    assertTrue("Main Body" in r.text, r.text)
    assertFalse("Hidden Title" in r.text, r.text)
    assertFalse("secret js" in r.text, r.text)
    assertFalse("console.log" in r.text, r.text)
    assertFalse("display: none" in r.text, r.text)
    assertFalse("enable JavaScript" in r.text, r.text)
    assertFalse("comment" in r.text, r.text)
    assertFalse("fake" in r.text, r.text)
  }

  @Test fun convertsBlockTagsToNewlinesAndCellsToTabsAndCollapsesWhitespace() {
    val html = """
      <html><body>
        <h1>Heading   One</h1>
        <p>First    paragraph</p>
        <div>Line A<br>Line B</div>
        <ul>
          <li>Item 1</li>
          <li>Item 2</li>
        </ul>
        <table>
          <tr><th>Product</th><th>Price</th></tr>
          <tr><td>Pillow</td><td>890</td></tr>
        </table>
        <section>Sec</section><br><br><br><article>Art</article>
        <blockquote>Quote</blockquote>
        <footer>End</footer>
      </body></html>
    """.trimIndent()

    val r = assertIs<ExtractResult.Text>(HtmlTextExtractor.extract("doc.htm", "", html.encodeToByteArray()))
    assertTrue("Heading One\n" in r.text, r.text)
    assertTrue("First paragraph\n" in r.text, r.text)
    assertTrue("Line A\nLine B" in r.text, r.text)
    assertTrue("Item 1" in r.text && "Item 2" in r.text, r.text)
    assertTrue("Product\tPrice" in r.text, r.text)
    assertTrue("Pillow\t890" in r.text, r.text)
    assertTrue("Quote" in r.text && "End" in r.text, r.text)
    assertFalse("\n\n\n" in r.text, r.text)
    assertFalse("  " in r.text, r.text)
  }

  @Test fun decodesNamedDecimalAndHexEntities() {
    val html = """
      <p>&amp; &lt;tag&gt; &quot;q&quot; &apos;s&apos; a&nbsp;b &ndash; &mdash; &hellip;</p>
      <p>&amp;lt;escaped&amp;gt;</p>
      <p>&#3585;&#3586; &#x0E04;&#X0E23; &#x1F600;</p>
      <p>bad: &#0; &#xD800; &#99999999;</p>
    """.trimIndent()

    val r = assertIs<ExtractResult.Text>(HtmlTextExtractor.extract("e.html", "text/html", html.encodeToByteArray()))
    assertTrue("""& <tag> "q" 's' a b – — …""" in r.text, r.text)
    assertTrue("&lt;escaped&gt;" in r.text, r.text)
    assertTrue("กข คร 😀" in r.text, r.text)
    assertTrue("bad:" in r.text, r.text)
  }

  @Test fun preservesThaiUtf8Text() {
    val thai = "บันทึกการประชุม: ทดสอบสระและวรรณยุกต์ เช่น น้ำดื่ม ก๋วยเตี๋ยว ปฏิทิน ๑๒๓"
    val html = "<html><body><p>$thai</p></body></html>"

    val r = assertIs<ExtractResult.Text>(HtmlTextExtractor.extract("th.html", "application/xhtml+xml", html.encodeToByteArray()))
    assertEquals(thai, r.text)
  }

  @Test fun detectsMetaCharsetAndFallsBackToUtf8() {
    val tisBytes = """<html><head><meta charset="tis-620"></head><body><p>สวัสดีไทย</p></body></html>"""
      .toByteArray(Charset.forName("TIS-620"))
    val tisRes = assertIs<ExtractResult.Text>(HtmlTextExtractor.extract("tis.html", "text/html", tisBytes))
    assertEquals("สวัสดีไทย", tisRes.text)

    val win874Bytes = """<html><head><meta http-equiv="Content-Type" content="text/html; charset=windows-874"></head><body><p>ราคา 500 บาท</p></body></html>"""
      .toByteArray(Charset.forName("windows-874"))
    val winRes = assertIs<ExtractResult.Text>(HtmlTextExtractor.extract("w.htm", "", win874Bytes))
    assertEquals("ราคา 500 บาท", winRes.text)

    val unknownBytes = "\uFEFF<html><head><meta charset=\"nonexistent-xyz-123\"></head><body><p>ไทย UTF8</p></body></html>"
      .toByteArray(Charsets.UTF_8)
    val fallbackRes = assertIs<ExtractResult.Text>(HtmlTextExtractor.extract("u.html", "text/html; charset=utf-8", unknownBytes))
    assertEquals("ไทย UTF8", fallbackRes.text)

    val emptyCharsetBytes = "<html><head><meta charset=\"\"></head><body><p>OK</p></body></html>".toByteArray(Charsets.UTF_8)
    assertEquals("OK", assertIs<ExtractResult.Text>(HtmlTextExtractor.extract("e.html", "", emptyCharsetBytes)).text)

    assertIs<ExtractResult.Unsupported>(HtmlTextExtractor.extract("note.txt", "text/plain", "<p>hi</p>".encodeToByteArray()))
  }

  @Test fun defaultsRoutesHtmlBeforePlainTextWhileKeepingTxtInPlainText() {
    val defaults = OfficeTextExtractors.defaults()

    val htmlRes = assertIs<ExtractResult.Text>(
      defaults.extract("page.html", "text/html; charset=utf-8", "<p>Hello <b>World</b></p>".encodeToByteArray()),
    )
    assertEquals("Hello World", htmlRes.text)

    val htmRes = assertIs<ExtractResult.Text>(
      defaults.extract("page.htm", "application/octet-stream", "<div>Hi</div>".encodeToByteArray()),
    )
    assertEquals("Hi", htmRes.text)

    val txtRaw = "<p>Literal tags</p>"
    val txtRes = assertIs<ExtractResult.Text>(
      defaults.extract("note.txt", "text/plain", txtRaw.encodeToByteArray()),
    )
    assertEquals(txtRaw, txtRes.text)

    val mdRes = assertIs<ExtractResult.Text>(
      defaults.extract("readme.md", "text/markdown", "# Title".encodeToByteArray()),
    )
    assertEquals("# Title", mdRes.text)
  }

  @Test fun truncatesAtMaxExtractedChars() {
    val body = "ก".repeat(AttachmentLimits.MAX_EXTRACTED_CHARS + 500)
    val html = "<html><body><p>$body</p></body></html>".encodeToByteArray()

    val r = assertIs<ExtractResult.Text>(HtmlTextExtractor.extract("big.html", "text/html", html))
    assertEquals(AttachmentLimits.MAX_EXTRACTED_CHARS, r.text.length)
    assertTrue(r.truncated)
  }

  @Test fun officeExtractorsRejectDoctypeAndAcceptMimeParameters() {
    val xxeDocx = zip(
      "word/document.xml" to """<?xml version="1.0"?><!doctype root [<!ENTITY e SYSTEM "file:///etc/passwd">]><w:document><w:body><w:p><w:r><w:t>&e;</w:t></w:r></w:p></w:body></w:document>""",
    )
    assertIs<ExtractResult.Failed>(OfficeTextExtractors.docx.extract("a.docx", "", xxeDocx))

    val xxeXlsx = zip(
      "xl/worksheets/sheet1.xml" to """<?xml version="1.0"?><!DOCTYPE worksheet><worksheet><sheetData/></worksheet>""",
    )
    assertIs<ExtractResult.Failed>(OfficeTextExtractors.xlsx.extract("a.xlsx", "", xxeXlsx))

    val validDocx = zip(
      "word/document.xml" to """<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>MimeParamOK</w:t></w:r></w:p></w:body></w:document>""",
    )
    val res = assertIs<ExtractResult.Text>(
      OfficeTextExtractors.docx.extract(
        "noext",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document; charset=utf-8",
        validDocx,
      ),
    )
    assertEquals("MimeParamOK", res.text)
  }

  @Test fun hostileUnclosedTagsFinishFast() {
    val html = "<a".repeat(200_000).encodeToByteArray()

    val r = assertIs<ExtractResult.Text>(HtmlTextExtractor.extract("unclosed.html", "text/html", html))
    assertEquals(AttachmentLimits.MAX_EXTRACTED_CHARS, r.text.length)
    assertTrue(r.truncated)
    assertTrue(r.text.startsWith("<a<a"))
  }

  @Test fun hostileRepeatedUnclosedHeadFinishesFastAndExtractsBody() {
    val html = ("<head>".repeat(100_000) + "<p>ok</p>").encodeToByteArray()

    val r = assertIs<ExtractResult.Text>(HtmlTextExtractor.extract("heads.html", "text/html", html))
    assertEquals("ok", r.text)
    assertFalse(r.truncated)
  }

  @Test fun largeHtmlOverMaxDecodedCharsCapsCleanlyWithTruncatedTrue() {
    val html = ("<p>head</p>" + " ".repeat(2_050_000) + "<p>tail</p>").encodeToByteArray()

    val r = assertIs<ExtractResult.Text>(HtmlTextExtractor.extract("huge-ws.html", "text/html", html))
    assertEquals("head", r.text)
    assertTrue(r.truncated)
  }
}
