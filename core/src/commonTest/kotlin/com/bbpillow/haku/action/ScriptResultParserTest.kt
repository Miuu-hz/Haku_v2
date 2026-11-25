package com.bbpillow.haku.action

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScriptResultParserTest {
  private fun hasThai(message: String): Boolean = message.any { it in '\u0E00'..'\u0E7F' }

  @Test
  fun validTextEnvelopeParsesAndTrimsToCap() {
    val simple = ScriptResultParser.parseJsonEnvelope("""{"type":"text","text":"  คำตอบคือ 42\nบรรทัดสอง  "}""")
    val parsed = assertIs<ScriptRunOutput.Text>(simple)
    assertEquals("คำตอบคือ 42\nบรรทัดสอง", parsed.text)

    val oversizedText = "ก".repeat(ScriptLimits.MAX_TEXT_CHARS + 500)
    val capped = ScriptResultParser.parseJsonEnvelope("""{"type":"text","text":"$oversizedText"}""")
    val trimmed = assertIs<ScriptRunOutput.Text>(capped)
    assertEquals(ScriptLimits.MAX_TEXT_CHARS, trimmed.text.length)
  }

  @Test
  fun validChartEnvelopeParsesAndClampsLengths() {
    val raw = """
      {
        "type": "chart",
        "title": "  สรุปยอดผ่อนต่อเดือน  ",
        "bars": [
          {"label": "  เงินต้น  ", "value": 100000},
          {"label": "ดอกเบี้ยรวม", "value": 5499.04}
        ],
        "note": "  ผ่อนเดือนละ 8,791.59 บาท  "
      }
    """.trimIndent()
    val chart = assertIs<ScriptRunOutput.Chart>(ScriptResultParser.parseJsonEnvelope(raw))
    assertEquals("สรุปยอดผ่อนต่อเดือน", chart.title)
    assertEquals(
      listOf(ChartBar("เงินต้น", 100000.0), ChartBar("ดอกเบี้ยรวม", 5499.04)),
      chart.bars,
    )
    assertEquals("ผ่อนเดือนละ 8,791.59 บาท", chart.note)

    val longTitle = "ห".repeat(ScriptLimits.MAX_CHART_TITLE_CHARS + 20)
    val longLabel = "ป".repeat(ScriptLimits.MAX_CHART_LABEL_CHARS + 20)
    val longNote = "น".repeat(ScriptLimits.MAX_CHART_NOTE_CHARS + 50)
    val clamped = assertIs<ScriptRunOutput.Chart>(
      ScriptResultParser.parseJsonEnvelope(
        """{"type":"chart","title":"$longTitle","bars":[{"label":"$longLabel","value":0}],"note":"$longNote"}""",
      ),
    )
    assertEquals(ScriptLimits.MAX_CHART_TITLE_CHARS, clamped.title.length)
    assertEquals(ScriptLimits.MAX_CHART_LABEL_CHARS, clamped.bars.single().label.length)
    assertEquals(ScriptLimits.MAX_CHART_NOTE_CHARS, clamped.note.length)
  }

  @Test
  fun tooManyBarsNanOrEmptyChartRejected() {
    val tooManyBars = (1..(ScriptLimits.MAX_CHART_BARS + 1)).joinToString(",") { i ->
      """{"label":"b$i","value":$i}"""
    }
    val cases = listOf(
      """{"type":"chart","title":"กราฟ","bars":[$tooManyBars]}""",
      """{"type":"chart","title":"กราฟ","bars":[]}""",
      """{"type":"chart","title":"กราฟ","bars":[{"label":"x","value":NaN}]}""",
      """{"type":"chart","title":"กราฟ","bars":[{"label":"x","value":Infinity}]}""",
      """{"type":"chart","title":"กราฟ","bars":[{"label":"x","value":null}]}""",
      """{"type":"chart","title":"กราฟ","bars":[{"label":"x","value":1e309}]}""",
      """{"type":"chart","title":"","bars":[{"label":"x","value":1}]}""",
      """{"type":"chart","title":"กราฟ","bars":[{"label":"","value":1}]}""",
    )
    for (raw in cases) {
      val err = assertIs<ScriptRunOutput.Error>(ScriptResultParser.parseJsonEnvelope(raw), "Expected Error for: $raw")
      assertTrue(hasThai(err.message), "Expected Thai error for: $raw, got: ${err.message}")
    }
  }

  @Test
  fun oversizedScriptOrArgsRejected() {
    assertNull(ScriptResultParser.validateInput(ScriptRunInput("return '1';", "{}")))

    val emptyScriptErr = ScriptResultParser.validateInput(ScriptRunInput("   ", "{}"))
    assertNotNull(emptyScriptErr)
    assertTrue(hasThai(emptyScriptErr))

    val bigScript = "a".repeat(ScriptLimits.MAX_SCRIPT_BYTES + 1)
    val bigScriptErr = ScriptResultParser.validateInput(ScriptRunInput(bigScript, "{}"))
    assertNotNull(bigScriptErr)
    assertTrue(hasThai(bigScriptErr))

    val bigThaiScript = "ก".repeat(ScriptLimits.MAX_SCRIPT_BYTES / 3 + 10)
    val bigThaiScriptErr = ScriptResultParser.validateInput(ScriptRunInput(bigThaiScript, "{}"))
    assertNotNull(bigThaiScriptErr)
    assertTrue(hasThai(bigThaiScriptErr))

    val bigArgs = "x".repeat(ScriptLimits.MAX_ARGS_BYTES + 1)
    val bigArgsErr = ScriptResultParser.validateInput(ScriptRunInput("return '1';", bigArgs))
    assertNotNull(bigArgsErr)
    assertTrue(hasThai(bigArgsErr))

    val hugeEnvelope = "a".repeat(ScriptResultParser.MAX_RAW_ENVELOPE_CHARS + 1)
    val envelopeErr = assertIs<ScriptRunOutput.Error>(ScriptResultParser.parseJsonEnvelope(hugeEnvelope))
    assertTrue(hasThai(envelopeErr.message))
  }

  @Test
  fun malformedOrUnknownTypeReturnsThaiError() {
    val cases = listOf(
      "",
      "   ",
      "{not json",
      """[1, 2, 3]""",
      """{"type":"text","text":"ok",}""",
      """{"type":"text","text":"ok"} trailing""",
      """{"text":"missing type"}""",
      """{"type":"png","data":"iVBORw0KGgo="}""",
      """{"type":"html","html":"<b>hi</b>"}""",
      """{"type":"text"}""",
      """{"type":"text","text":123}""",
      """{"type":"error","message":"ReferenceError"}""",
    )
    for (raw in cases) {
      val err = assertIs<ScriptRunOutput.Error>(ScriptResultParser.parseJsonEnvelope(raw), "Expected Error for: $raw")
      assertTrue(hasThai(err.message), "Expected Thai error message for: $raw, got: ${err.message}")
    }
  }

  @Test
  fun encodeDecodeRoundTripForChartTextAndFallback() {
    val chart = ScriptRunOutput.Chart(
      title = "สรุปยอด \"เงินกู้\"\nทั้งหมด",
      bars = listOf(ChartBar("เงินต้น", 100000.0), ChartBar("ดอกเบี้ย", 5499.5)),
      note = "ผ่อนเดือนละ 8,791.63 บาท",
    )
    val encodedChart = chart.encode()
    assertEquals(chart, ScriptRunOutput.decode(encodedChart))

    val text = ScriptRunOutput.Text("ยอดรวม 1,100 บาท · หาร 2 คน ตกคนละ 550 บาท")
    assertEquals(text, ScriptRunOutput.decode(text.encode()))

    val fallback = chartAsText(chart)
    assertTrue(fallback.contains("เงินต้น: 100,000"))
    assertTrue(fallback.contains("ดอกเบี้ย: 5,499.5"))
    assertTrue(fallback.contains("ผ่อนเดือนละ 8,791.63 บาท"))
  }

  @Test
  fun plainTextStartingWithBraceStaysText() {
    val samples = listOf(
      """{"hello": "world"}""",
      "{ไม่ใช่ JSON",
      """{"type":"text","text":"hi"}""",
      """{"type":"chart","title":"ไม่มีแท่ง","bars":[]}""",
      """{"type":"chart","title":"เกิน","bars":[{"label":"a","value":null}]}""",
    )
    for (sample in samples) {
      assertEquals(ScriptRunOutput.Text(sample), ScriptRunOutput.decode(sample))
    }
  }
}
