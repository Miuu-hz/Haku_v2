package com.bbpillow.haku.page.attachment

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DocTextExtractorTest {

  companion object {
    private const val ENCRYPTED_MSG = "ไฟล์ Word นี้ถูกเข้ารหัส อ่านข้อความไม่ได้"

    private val EXPECTED_TH = listOf(
      "บันทึกประชุมโครงการหมอน",
      "ยอดขายเดือนพฤศจิกายน 128,500 บาท",
      "Meeting notes: launch on 15 January",
    )
    private val EXPECTED_TABLE = listOf(
      "ตารางราคา",
      "สินค้า",
      "ราคา",
      "หมอนยางพารา",
      "890",
    )
    private val EXPECTED_BIG = listOf(
      "ย่อหน้าที่ 1 ข้อความทดสอบภาษาไทย",
      "ย่อหน้าที่ 300 ",
      "END-OF-BIG-DOC",
      "ลิงก์ตัวอย่าง",
    )
  }

  private fun loadFixture(fileName: String): ByteArray {
    val stream = DocTextExtractorTest::class.java.getResourceAsStream("/attachment/$fileName")
      ?: error("Missing test fixture /attachment/$fileName")
    return stream.use { it.readBytes() }
  }

  // --- Synthetic CFB + MS-DOC builder helpers ---

  private fun writeUInt16LE(buf: ByteArray, off: Int, value: Int) {
    buf[off] = (value and 0xFF).toByte()
    buf[off + 1] = ((value ushr 8) and 0xFF).toByte()
  }

  private fun writeInt32LE(buf: ByteArray, off: Int, value: Int) {
    buf[off] = (value and 0xFF).toByte()
    buf[off + 1] = ((value ushr 8) and 0xFF).toByte()
    buf[off + 2] = ((value ushr 16) and 0xFF).toByte()
    buf[off + 3] = ((value ushr 24) and 0xFF).toByte()
  }

  private fun padTo(data: ByteArray, multiple: Int): ByteArray {
    if (data.isEmpty()) return ByteArray(0)
    val rem = data.size % multiple
    if (rem == 0) return data
    return data.copyOf(data.size + (multiple - rem))
  }

  private fun buildDirEntry(name: String, type: Int, sectStart: Int, size: Int): ByteArray {
    val entry = ByteArray(128)
    val nameBytes = name.toByteArray(Charsets.UTF_16LE)
    nameBytes.copyInto(entry, 0, 0, minOf(nameBytes.size, 62))
    val cb = minOf(nameBytes.size + 2, 64)
    writeUInt16LE(entry, 0x40, cb)
    entry[0x42] = type.toByte()
    writeInt32LE(entry, 0x74, sectStart)
    writeInt32LE(entry, 0x78, size)
    return entry
  }

  private fun buildCfb(streams: List<Pair<String, ByteArray>>): ByteArray {
    val sectorSize = 512
    val miniSectorSize = 64
    val miniCutoff = 4096
    val freeSect = -1
    val endOfChain = -2
    val fatSect = -3

    val miniStreamOut = ByteArrayOutputStream()
    val miniFatInts = mutableListOf<Int>()
    val miniStarts = mutableMapOf<String, Int>()

    for ((name, data) in streams) {
      if (data.size < miniCutoff) {
        if (data.isEmpty()) {
          miniStarts[name] = endOfChain
        } else {
          val startMini = miniFatInts.size
          miniStarts[name] = startMini
          val padded = padTo(data, miniSectorSize)
          miniStreamOut.write(padded)
          val count = padded.size / miniSectorSize
          for (k in 0 until count) {
            miniFatInts.add(if (k + 1 < count) startMini + k + 1 else endOfChain)
          }
        }
      }
    }

    val rootMiniBytes = miniStreamOut.toByteArray()
    val miniFatBytes = if (miniFatInts.isEmpty()) {
      ByteArray(0)
    } else {
      val raw = ByteArray(((miniFatInts.size * 4 + sectorSize - 1) / sectorSize) * sectorSize) { 0xFF.toByte() }
      for (i in miniFatInts.indices) writeInt32LE(raw, i * 4, miniFatInts[i])
      raw
    }

    val fatEntries = mutableListOf<Int>()
    val sectors = mutableListOf<ByteArray>()

    fun allocNormal(data: ByteArray): Int {
      if (data.isEmpty()) return endOfChain
      val padded = padTo(data, sectorSize)
      val count = padded.size / sectorSize
      val start = sectors.size
      for (i in 0 until count) {
        sectors.add(padded.copyOfRange(i * sectorSize, (i + 1) * sectorSize))
        fatEntries.add(if (i + 1 < count) start + i + 1 else endOfChain)
      }
      return start
    }

    val rootSectStart = allocNormal(rootMiniBytes)
    val miniFatSectStart = allocNormal(miniFatBytes)
    val csectMiniFat = if (miniFatBytes.isEmpty()) 0 else miniFatBytes.size / sectorSize

    val normalStarts = mutableMapOf<String, Int>()
    for ((name, data) in streams) {
      if (data.size >= miniCutoff) {
        normalStarts[name] = allocNormal(data)
      }
    }

    val dirOut = ByteArrayOutputStream()
    dirOut.write(buildDirEntry("Root Entry", type = 5, sectStart = rootSectStart, size = rootMiniBytes.size))
    for ((name, data) in streams) {
      val sect = if (data.size < miniCutoff) miniStarts.getValue(name) else normalStarts.getValue(name)
      dirOut.write(buildDirEntry(name, type = 2, sectStart = sect, size = data.size))
    }
    val dirSectStart = allocNormal(dirOut.toByteArray())

    val entriesPerFat = sectorSize / 4
    var numFat = maxOf(1, (fatEntries.size + entriesPerFat - 1) / entriesPerFat)
    while ((fatEntries.size + numFat + entriesPerFat - 1) / entriesPerFat > numFat) {
      numFat++
    }
    val fatSectorIds = (0 until numFat).map { sectors.size + it }
    repeat(numFat) { fatEntries.add(fatSect) }
    while (fatEntries.size < numFat * entriesPerFat) fatEntries.add(freeSect)

    for (f in 0 until numFat) {
      val buf = ByteArray(sectorSize)
      for (j in 0 until entriesPerFat) {
        writeInt32LE(buf, j * 4, fatEntries[f * entriesPerFat + j])
      }
      sectors.add(buf)
    }

    val header = ByteArray(sectorSize)
    val magic = byteArrayOf(
      0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(),
      0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte(),
    )
    magic.copyInto(header, 0)
    writeUInt16LE(header, 0x18, 0x003E)
    writeUInt16LE(header, 0x1A, 0x0003)
    writeUInt16LE(header, 0x1C, 0xFFFE)
    writeUInt16LE(header, 0x1E, 9)
    writeUInt16LE(header, 0x20, 6)
    writeInt32LE(header, 0x2C, numFat)
    writeInt32LE(header, 0x30, dirSectStart)
    writeInt32LE(header, 0x38, miniCutoff)
    writeInt32LE(header, 0x3C, miniFatSectStart)
    writeInt32LE(header, 0x40, csectMiniFat)
    writeInt32LE(header, 0x44, endOfChain)
    writeInt32LE(header, 0x48, 0)
    for (i in 0 until 109) {
      writeInt32LE(header, 0x4C + i * 4, if (i < fatSectorIds.size) fatSectorIds[i] else freeSect)
    }

    val result = ByteArrayOutputStream()
    result.write(header)
    for (s in sectors) result.write(s)
    return result.toByteArray()
  }

  private fun buildDocFile(
    pieces: List<Pair<String, Boolean>>,
    encrypted: Boolean = false,
    use1Table: Boolean = true,
    includePrc: Boolean = true,
    minWordDocSize: Int = 512,
    minTableSize: Int = 0,
    nFib: Int = 0x00C1,
  ): ByteArray {
    val cp1252 = Charset.forName("windows-1252")
    val textStartOffset = maxOf(512, minWordDocSize)
    val wordOut = ByteArrayOutputStream()
    wordOut.write(ByteArray(textStartOffset))

    val cps = mutableListOf(0)
    val fcs = mutableListOf<Int>()
    var curCp = 0

    for ((text, compressed) in pieces) {
      val byteOff = wordOut.size()
      val pieceBytes = if (compressed) text.toByteArray(cp1252) else text.toByteArray(Charsets.UTF_16LE)
      wordOut.write(pieceBytes)
      curCp += text.length
      cps.add(curCp)
      val fc = if (compressed) (byteOff * 2) or 0x40000000 else byteOff
      fcs.add(fc)
    }

    val clxOut = ByteArrayOutputStream()
    if (includePrc) {
      clxOut.write(0x01)
      clxOut.write(0x02)
      clxOut.write(0x00)
      clxOut.write(0xAA)
      clxOut.write(0xBB)
    }
    val lcbPcd = 4 * cps.size + 8 * fcs.size
    clxOut.write(0x02)
    val lcbBytes = ByteArray(4)
    writeInt32LE(lcbBytes, 0, lcbPcd)
    clxOut.write(lcbBytes)
    val cpBuf = ByteArray(4)
    for (cp in cps) {
      writeInt32LE(cpBuf, 0, cp)
      clxOut.write(cpBuf)
    }
    val pcdBuf = ByteArray(8)
    for (fc in fcs) {
      pcdBuf.fill(0)
      writeInt32LE(pcdBuf, 2, fc)
      clxOut.write(pcdBuf)
    }

    val clxBytes = clxOut.toByteArray()
    val tableBytes = if (clxBytes.size < minTableSize) clxBytes.copyOf(minTableSize) else clxBytes

    val wordBytes = wordOut.toByteArray()
    writeUInt16LE(wordBytes, 0x0000, 0xA5EC)
    writeUInt16LE(wordBytes, 0x0002, nFib)
    var flags = 0
    if (encrypted) flags = flags or 0x0100
    if (use1Table) flags = flags or 0x0200
    writeUInt16LE(wordBytes, 0x000A, flags)
    writeInt32LE(wordBytes, 0x01A2, 0)
    writeInt32LE(wordBytes, 0x01A6, clxBytes.size)

    val tableName = if (use1Table) "1Table" else "0Table"
    return buildCfb(listOf("WordDocument" to wordBytes, tableName to tableBytes))
  }

  // --- Tests ---

  @Test fun matchesDocAndApplicationMswordOnly() {
    assertIs<ExtractResult.Unsupported>(DocTextExtractor.extract("a.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", byteArrayOf(1)))
    assertIs<ExtractResult.Unsupported>(DocTextExtractor.extract("a.txt", "text/plain", byteArrayOf(1)))

    val validDoc = buildDocFile(listOf("OK\r" to true))
    assertEquals("OK", assertIs<ExtractResult.Text>(DocTextExtractor.extract("note.DOC", "", validDoc)).text)
    assertEquals("OK", assertIs<ExtractResult.Text>(DocTextExtractor.extract("noext", "application/msword; charset=binary", validDoc)).text)
  }

  @Test fun extractsUtf16ThaiAndCompressedCp1252PiecesAndPrcSkip() {
    val cp1252Text = "\u201CHello\u201D \u2018world\u2019 \u2013 \u2014 "
    val thaiText = "สวัสดีภาษาไทย\r"
    val doc = buildDocFile(
      pieces = listOf(
        cp1252Text to true,
        thaiText to false,
      ),
      includePrc = true,
    )

    val r = assertIs<ExtractResult.Text>(DocTextExtractor.extract("mini.doc", "application/msword", doc))
    assertEquals("“Hello” ‘world’ – — สวัสดีภาษาไทย", r.text)
  }

  @Test fun stripsNestedFieldCodesAndConvertsTableCellsAndControlChars() {
    val docText = buildString {
      append("Before ")
      // Nested field inside instruction + simple field inside result
      append('\u0013')
      append(" IF ")
      append('\u0013').append(" PAGE ").append('\u0014').append("99").append('\u0015')
      append(" = 1 ")
      append('\u0014')
      append("Keep ")
      append('\u0013').append(" HYPERLINK \"http://bad.example\" ").append('\u0014').append("LinkText").append('\u0015')
      append('\u0015')
      // Field with no separator (should be completely dropped)
      append('\u0013').append(" XE \"index\" ").append('\u0015')
      append('\u000D')
      // Table cells & row markers + soft break + form feed + stray control char 0x01
      append("ColA").append('\u0007').append("ColB").append('\u0007').append('\u0007')
      append("Line1").append('\u000B').append("Line2").append('\u000C').append("Page2").append('\u0001').append('\u000D')
    }
    val doc = buildDocFile(pieces = listOf(docText to false))

    val r = assertIs<ExtractResult.Text>(DocTextExtractor.extract("fields.doc", "", doc))
    assertEquals("Before Keep LinkText\nColA\tColB\nLine1\nLine2\nPage2", r.text)
  }

  @Test fun extractsNormalFatStreamsAndDefaultsRouting() {
    val doc = buildDocFile(
      pieces = listOf("Normal FAT 0Table ทดสอบ\r" to false),
      use1Table = false,
      minWordDocSize = 4608,
      minTableSize = 4608,
    )

    val defaults = OfficeTextExtractors.defaults()
    val r = assertIs<ExtractResult.Text>(defaults.extract("bigstreams.doc", "application/msword", doc))
    assertEquals("Normal FAT 0Table ทดสอบ", r.text)
  }

  @Test fun encryptedWordReturnsThaiFailureMessage() {
    val encryptedDoc = buildDocFile(pieces = listOf("secret\r" to true), encrypted = true)

    val r = assertIs<ExtractResult.Failed>(DocTextExtractor.extract("locked.doc", "application/msword", encryptedDoc))
    assertEquals(ENCRYPTED_MSG, r.reason)
  }

  @Test fun malformedFilesReturnFailedQuicklyWithoutHangingOrOom() {
    val empty = ByteArray(0)
    val shortHeader = ByteArray(100)
    val badMagic = ByteArray(512) { 0x41 }

    // FAT loop: sector 0 points back to sector 0
    val fatLoopDoc = buildDocFile(pieces = listOf("loop\r" to true)).also { bytes ->
      // First FAT sector is listed at header 0x4C; overwrite FAT[0] with 0 so sector 0 loops to itself.
      val firstFatSect = (bytes[0x4C].toInt() and 0xFF) or ((bytes[0x4D].toInt() and 0xFF) shl 8)
      val fatOff = (firstFatSect + 1) * 512
      writeInt32LE(bytes, fatOff, 0)
    }

    // Mini-FAT loop: mini-sector 0 points back to mini-sector 0
    val miniFatLoop = buildDocFile(pieces = listOf("a".repeat(200) to true)).also { bytes ->
      val miniFatSect = (bytes[0x3C].toInt() and 0xFF) or ((bytes[0x3D].toInt() and 0xFF) shl 8)
      val miniFatOff = (miniFatSect + 1) * 512
      writeInt32LE(bytes, miniFatOff, 0)
    }

    // Bad wIdent in FIB (both streams >= 4096 so WordDocument starts at sector 0, offset 512)
    val badIdentNormal = buildDocFile(
      pieces = listOf("x\r" to true),
      minWordDocSize = 4608,
      minTableSize = 4608,
    ).also { bytes ->
      writeUInt16LE(bytes, 512, 0x1234)
    }

    // OOB fcClx and huge lcbClx
    val oobClx = buildDocFile(
      pieces = listOf("x\r" to true),
      minWordDocSize = 4608,
      minTableSize = 4608,
    ).also { bytes ->
      writeInt32LE(bytes, 512 + 0x01A2, 999_999)
    }
    val hugeClx = buildDocFile(
      pieces = listOf("x\r" to true),
      minWordDocSize = 4608,
      minTableSize = 4608,
    ).also { bytes ->
      writeInt32LE(bytes, 512 + 0x01A6, 0x7FFF_FFFF)
    }

    // Huge csectFat / csectDif in header
    val hugeFatCount = buildDocFile(pieces = listOf("x\r" to true)).also { bytes ->
      writeInt32LE(bytes, 0x2C, 0x7FFF_FFFF)
      writeInt32LE(bytes, 0x48, 0x7FFF_FFFF)
      writeInt32LE(bytes, 0x44, 0)
    }

    for (bad in listOf(empty, shortHeader, badMagic, fatLoopDoc, miniFatLoop, badIdentNormal, oobClx, hugeClx, hugeFatCount)) {
      assertIs<ExtractResult.Failed>(DocTextExtractor.extract("bad.doc", "application/msword", bad))
    }
  }

  @Test fun sampleThFixtureExtractsThaiAndEnglish() {
    val bytes = loadFixture("sample-th.doc")
    val r = assertIs<ExtractResult.Text>(DocTextExtractor.extract("sample-th.doc", "application/msword", bytes))
    for (expected in EXPECTED_TH) {
      assertTrue(expected in r.text, "Expected '$expected' in:\n${r.text}")
    }
  }

  @Test fun sampleTableFixtureExtractsTabSeparatedRows() {
    val bytes = loadFixture("sample-table.doc")
    val r = assertIs<ExtractResult.Text>(DocTextExtractor.extract("sample-table.doc", "application/msword", bytes))
    for (expected in EXPECTED_TABLE) {
      assertTrue(expected in r.text, "Expected '$expected' in:\n${r.text}")
    }
    assertTrue("หมอนยางพารา\t890" in r.text, "Expected tab-separated row in:\n${r.text}")
  }

  @Test fun sampleBigFixtureExtractsAllParagraphsAndStripsHyperlinkInstructions() {
    val bytes = loadFixture("sample-big.doc")
    val r = assertIs<ExtractResult.Text>(DocTextExtractor.extract("sample-big.doc", "application/msword", bytes))
    for (expected in EXPECTED_BIG) {
      assertTrue(expected in r.text, "Expected '$expected' in:\n${r.text}")
    }
    assertFalse("HYPERLINK" in r.text, "Field instruction HYPERLINK should be stripped")
    assertFalse("example.com" in r.text, "Field instruction URL should be stripped")
  }

  @Test fun sampleLockedFixtureReturnsThaiEncryptedError() {
    val bytes = loadFixture("sample-locked.doc")
    val r = assertIs<ExtractResult.Failed>(DocTextExtractor.extract("sample-locked.doc", "application/msword", bytes))
    assertEquals(ENCRYPTED_MSG, r.reason)
  }

  @Test fun overlappingPieceAmplificationFailsFast() {
    val wordBytes = ByteArray(4096)
    writeUInt16LE(wordBytes, 0x0000, 0xA5EC)
    writeUInt16LE(wordBytes, 0x0002, 0x00C1)
    writeUInt16LE(wordBytes, 0x000A, 0x0200)
    // Fill target region with stray control chars (0x01) so output stays empty while decoding pieces.
    for (k in 512 until 1512) wordBytes[k] = 0x01

    val pieceCount = 5_000
    val pieceSpan = 1_000
    val lcbPcd = 4 * (pieceCount + 1) + 8 * pieceCount
    val clxOut = ByteArrayOutputStream()
    clxOut.write(0x02)
    val intBuf = ByteArray(4)
    writeInt32LE(intBuf, 0, lcbPcd)
    clxOut.write(intBuf)
    for (i in 0..pieceCount) {
      writeInt32LE(intBuf, 0, i * pieceSpan)
      clxOut.write(intBuf)
    }
    val fc = (512 * 2) or 0x40000000
    val pcdBuf = ByteArray(8)
    for (i in 0 until pieceCount) {
      pcdBuf.fill(0)
      writeInt32LE(pcdBuf, 2, fc)
      clxOut.write(pcdBuf)
    }
    val clxBytes = clxOut.toByteArray()
    writeInt32LE(wordBytes, 0x01A2, 0)
    writeInt32LE(wordBytes, 0x01A6, clxBytes.size)

    val doc = buildCfb(listOf("WordDocument" to wordBytes, "1Table" to clxBytes))
    val r = assertIs<ExtractResult.Failed>(DocTextExtractor.extract("bomb.doc", "application/msword", doc))
    assertEquals("piece decode budget exceeded", r.reason)
  }

  @Test fun deepFieldNestingFailsFastAndManyPairsStayLinear() {
    val tooDeep = "\u0013".repeat(65) + "secret" + "\u0015".repeat(65)
    val deepDoc = buildDocFile(pieces = listOf(tooDeep to true))
    val deepRes = assertIs<ExtractResult.Failed>(DocTextExtractor.extract("deep.doc", "application/msword", deepDoc))
    assertEquals("field nesting too deep", deepRes.reason)

    val manyPairs = "\u0013INSTR\u0014x\u0015".repeat(10_000)
    val pairsDoc = buildDocFile(pieces = listOf(manyPairs to true))
    val pairsRes = assertIs<ExtractResult.Text>(DocTextExtractor.extract("pairs.doc", "application/msword", pairsDoc))
    assertEquals("x".repeat(10_000), pairsRes.text)
  }

  @Test fun validNestedFieldWithoutInnerSeparatorKeepsOuterResultAndDropsInnerInstruction() {
    val text = "Start \u0013OUTER \u0014KeepA \u0013INNER_NO_SEP\u0015 KeepB\u0015 End\r"
    val doc = buildDocFile(pieces = listOf(text to true))
    val r = assertIs<ExtractResult.Text>(DocTextExtractor.extract("nested.doc", "application/msword", doc))
    assertEquals("Start KeepA  KeepB End", r.text)
  }

  @Test fun word6And95FibReturnsThaiOlderVersionError() {
    val oldDoc = buildDocFile(pieces = listOf("old\r" to true), nFib = 0x0065)
    val r = assertIs<ExtractResult.Failed>(DocTextExtractor.extract("old.doc", "application/msword", oldDoc))
    assertEquals("รูปแบบไฟล์ .doc รุ่นเก่าเกินไป อ่านไม่ได้", r.reason)
  }
}
