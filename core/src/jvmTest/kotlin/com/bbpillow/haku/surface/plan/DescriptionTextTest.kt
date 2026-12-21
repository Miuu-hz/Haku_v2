package com.bbpillow.haku.surface.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DescriptionTextTest {
  @Test
  fun emptyOutlookBodyBecomesNull() {
    val raw = """
      <html>
      <head>
      <meta http-equiv="Content-Type" content="text/html; charset=utf-8">
      <style></style>
      </head>
      <body>
      <font face="Times New Roman" size="3"><span style="font-size:12pt;"><a name="BM_BEGIN"></a></span></font>
      </body>
      </html>
    """.trimIndent()
    assertNull(plainDescription(raw))
  }

  @Test
  fun htmlBodyKeepsTextAndLineBreaks() {
    val raw = "<html><body><p>ห้องประชุม&nbsp;2</p><div>ลิงก์ &amp; เอกสาร<br>บรรทัดสาม &#3585;</div></body></html>"
    assertEquals("ห้องประชุม 2\nลิงก์ & เอกสาร\nบรรทัดสาม ก", plainDescription(raw))
  }

  @Test
  fun plainTextPassesThroughEvenWithAngleBrackets() {
    assertEquals("a < b and c > d", plainDescription("  a < b and c > d  "))
  }

  @Test
  fun blankIsNull() {
    assertNull(plainDescription("   "))
    assertNull(plainDescription(null))
  }
}
