package com.bbpillow.haku.action

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.ByteString.Companion.toByteString

class ScriptResultParserTest {
  private fun hasThai(message: String): Boolean = message.any { it in '\u0E00'..'\u0E7F' }

  private fun pngBytesWithHeader(extraLength: Int = 8): ByteArray {
    val header = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    return ByteArray(header.size + extraLength) { i ->
      if (i < header.size) header[i] else (i and 0xFF).toByte()
    }
  }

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
  fun validPngEnvelopeVerifiesMagicBytes() {
    val rawPng = pngBytesWithHeader(16)
    val b64 = rawPng.toByteString().base64()

    val withCaption = ScriptResultParser.parseJsonEnvelope(
      """{"type":"png","data":"$b64","caption":"  กราฟรายจ่าย  "}""",
    )
    val png = assertIs<ScriptRunOutput.Png>(withCaption)
    assertTrue(rawPng.contentEquals(png.bytes))
    assertEquals("กราฟรายจ่าย", png.caption)

    val noCaption = ScriptResultParser.parseJsonEnvelope("""{"type":"png","data":"$b64"}""")
    val pngNoCaption = assertIs<ScriptRunOutput.Png>(noCaption)
    assertTrue(rawPng.contentEquals(pngNoCaption.bytes))
    assertEquals("", pngNoCaption.caption)
  }

  @Test
  fun corruptOrFakePngHeaderRejected() {
    val jpegB64 = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0, 0, 0)
      .toByteString().base64()
    val fakeHeader = assertIs<ScriptRunOutput.Error>(
      ScriptResultParser.parseJsonEnvelope("""{"type":"png","data":"$jpegB64"}"""),
    )
    assertTrue(hasThai(fakeHeader.message))

    val shortHeaderB64 = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47).toByteString().base64()
    val tooShort = assertIs<ScriptRunOutput.Error>(
      ScriptResultParser.parseJsonEnvelope("""{"type":"png","data":"$shortHeaderB64"}"""),
    )
    assertTrue(hasThai(tooShort.message))

    val badBase64 = assertIs<ScriptRunOutput.Error>(
      ScriptResultParser.parseJsonEnvelope("""{"type":"png","data":"not-valid-base64!!!"}"""),
    )
    assertTrue(hasThai(badBase64.message))

    val emptyData = assertIs<ScriptRunOutput.Error>(
      ScriptResultParser.parseJsonEnvelope("""{"type":"png","data":""}"""),
    )
    assertTrue(hasThai(emptyData.message))
  }

  @Test
  fun oversizedScriptArgsOrOutputRejected() {
    assertNull(ScriptResultParser.validateInput(ScriptRunInput("return 1;", "{}")))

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
    val bigArgsErr = ScriptResultParser.validateInput(ScriptRunInput("return 1;", bigArgs))
    assertNotNull(bigArgsErr)
    assertTrue(hasThai(bigArgsErr))

    val oversizedPng = pngBytesWithHeader(ScriptLimits.MAX_PNG_BYTES + 1 - 8)
    val oversizedPngB64 = oversizedPng.toByteString().base64()
    val pngErr = assertIs<ScriptRunOutput.Error>(
      ScriptResultParser.parseJsonEnvelope("""{"type":"png","data":"$oversizedPngB64"}"""),
    )
    assertTrue(hasThai(pngErr.message))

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
      """{"type":"html","html":"<b>hi</b>"}""",
      """{"type":"text"}""",
      """{"type":"text","text":123}""",
      """{"type":"png","data":"iVBORw0KGgoAAAANSUhEUg==","caption":123}""",
      """{"type":"error","message":"ReferenceError"}""",
    )
    for (raw in cases) {
      val err = assertIs<ScriptRunOutput.Error>(ScriptResultParser.parseJsonEnvelope(raw), "Expected Error for: $raw")
      assertTrue(hasThai(err.message), "Expected Thai error message for: $raw, got: ${err.message}")
    }
  }
}
