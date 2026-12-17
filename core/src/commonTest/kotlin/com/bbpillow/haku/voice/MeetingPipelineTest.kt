package com.bbpillow.haku.voice

import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.index.IndexRecordInput
import com.bbpillow.haku.memory.index.SearchHitOutput
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.SearchRepository
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.FractionalIndex
import com.bbpillow.haku.page.PageIndexer
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.PageRepository
import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.surface.meeting.formatMeetingDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakePageRepo(
  private val failOnPutBlocks: Boolean = false,
) : PageRepository {
  private val pageMap = linkedMapOf<String, PageRecord>()
  private val revisions = linkedMapOf<String, Long>()
  private val categoryMap = linkedMapOf<String, CategoryRecord>()
  private val blockMap = linkedMapOf<String, MutableList<BlockRecord>>()

  override fun page(id: String): PageRecord? = pageMap[id]

  override fun pages(categoryId: String?): List<PageRecord> =
    pageMap.values
      .filter { categoryId == null || it.categoryId == categoryId }
      .sortedWith(compareByDescending<PageRecord> { it.updatedUtcMs }.thenBy { it.id })

  override fun uncategorizedPages(): List<PageRecord> =
    pageMap.values
      .filter { it.categoryId == null }
      .sortedWith(compareByDescending<PageRecord> { it.updatedUtcMs }.thenBy { it.id })

  override fun recent(limit: Int): List<PageRecord> =
    if (limit <= 0) emptyList() else pageMap.values.take(limit)

  override fun blocks(pageId: String): List<BlockRecord> =
    blockMap[pageId].orEmpty().sortedWith(compareBy<BlockRecord> { it.sort }.thenBy { it.id })

  override fun putPage(page: PageRecord) {
    PageRules.validatePage(page)
    pageMap[page.id] = page
    revisions[page.id] = (revisions[page.id] ?: 0L) + 1L
  }

  override fun putBlocks(pageId: String, ops: List<BlockWriteOp>) {
    if (failOnPutBlocks) throw IllegalStateException("putBlocks failed")
    require(pageId.isNotBlank())
    if (ops.isEmpty()) return
    val list = blockMap.getOrPut(pageId) { mutableListOf() }
    for (op in ops) {
      when (op) {
        is BlockWriteOp.Upsert -> {
          require(op.block.pageId == pageId)
          PageRules.validateBlock(op.block)
          list.removeAll { it.id == op.block.id }
          list.add(op.block)
        }
        is BlockWriteOp.Delete -> list.removeAll { it.id == op.blockId }
      }
    }
    PageRules.validateBlockCount(list.size)
    if (pageId in pageMap) {
      revisions[pageId] = (revisions[pageId] ?: 1L) + 1L
    }
  }

  override fun deletePage(id: String) {
    blockMap.remove(id)
    pageMap.remove(id)
    revisions.remove(id)
  }

  override fun category(id: String): CategoryRecord? = categoryMap[id]

  override fun categories(): List<CategoryRecord> =
    categoryMap.values.sortedWith(compareBy<CategoryRecord> { it.sort }.thenBy { it.id })

  override fun childCategories(parentId: String?): List<CategoryRecord> =
    categoryMap.values
      .filter { it.parentId == parentId }
      .sortedWith(compareBy<CategoryRecord> { it.sort }.thenBy { it.id })

  override fun putCategory(category: CategoryRecord) {
    PageRules.validateCategory(category)
    categoryMap[category.id] = category
  }

  override fun deleteCategory(id: String) {
    categoryMap.remove(id)
  }

  override fun clear() {
    blockMap.clear()
    pageMap.clear()
    revisions.clear()
    categoryMap.clear()
  }

  override fun revision(pageId: String): Long? = if (pageId in pageMap) revisions[pageId] ?: 1L else null

  override fun markOpened(pageId: String, ms: Long) {
    pageMap[pageId]?.let { pageMap[pageId] = it.copy(openedUtcMs = ms) }
  }

  override fun commit(expectedRevision: Long, page: PageRecord, ops: List<BlockWriteOp>): Long? {
    val current = revision(page.id) ?: return null
    if (current != expectedRevision) return null
    if (failOnPutBlocks && ops.isNotEmpty()) throw IllegalStateException("putBlocks failed")
    PageRules.validatePage(page)
    val nextBlocks = blockMap[page.id].orEmpty().toMutableList()
    for (op in ops) {
      when (op) {
        is BlockWriteOp.Upsert -> {
          require(op.block.pageId == page.id)
          PageRules.validateBlock(op.block)
          nextBlocks.removeAll { it.id == op.block.id }
          nextBlocks.add(op.block)
        }
        is BlockWriteOp.Delete -> nextBlocks.removeAll { it.id == op.blockId }
      }
    }
    PageRules.validateBlockCount(nextBlocks.size)
    pageMap[page.id] = page
    blockMap[page.id] = nextBlocks
    val nextRev = current + 1L
    revisions[page.id] = nextRev
    return nextRev
  }
}

private class FakeSearchRepo(
  private val failOnIndexAll: Boolean = false,
) : SearchRepository {
  val records = linkedMapOf<String, IndexRecordInput>()

  override fun index(input: IndexRecordInput) {
    records[input.id] = input
  }

  override fun indexAll(inputs: List<IndexRecordInput>) {
    if (failOnIndexAll) {
      inputs.firstOrNull()?.let { records[it.id] = it }
      throw IllegalStateException("indexAll failed")
    }
    inputs.forEach { records[it.id] = it }
  }

  override fun remove(id: String): Boolean = records.remove(id) != null

  override fun removeGroup(level: MemoryLevel, group: String): Int {
    val keys = records.entries
      .filter { it.value.memory?.ref?.level == level && it.value.memory?.ref?.group == group }
      .map { it.key }
    keys.forEach { records.remove(it) }
    return keys.size
  }

  override fun clear() = records.clear()
  override fun compact() = Unit
  override fun count(): Int = records.size
  override fun search(query: SearchQueryInput): List<SearchHitOutput> = emptyList()
}

class MeetingPipelineTest {
  private val rate = Wav.SAMPLE_RATE
  private val tzBangkok = 420 // UTC+7
  private val startedMs = requireNotNull(MemoryFormat.parseUtc("2026-12-10T07:30:00.000Z")) // 14:30 +07:00
  private var nextId = 0

  private fun newId(): String = "id-${++nextId}"

  private fun tone(sec: Double): ShortArray =
    ShortArray((sec * rate).toInt()) { (8000 * sin(2 * PI * 440 * it / rate)).toInt().toShort() }

  private fun silence(sec: Double): ShortArray = ShortArray((sec * rate).toInt())

  private fun inputOf(samples: ShortArray, pageId: String = "page-1", categoryId: String? = null) =
    MeetingPipelineInput(
      samples = samples,
      sampleRate = rate,
      startedUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      pageId = pageId,
      categoryId = categoryId,
    )

  private fun isTopicPrompt(p: String) = p.startsWith("ข้อความด้านล่างเป็นบทสนทนา")

  @Test
  fun emptyAudioReturnsNoSpeechWithoutLoadingModel() = runTest {
    var beforeCalled = false
    var transcribeCalled = false
    var generateCalled = false
    val pipeline = MeetingPipeline(
      transcribe = { transcribeCalled = true; "ข้อความ" },
      generateText = { generateCalled = true; "หัวข้อ" },
      newBlockId = ::newId,
      onBeforeTranscribe = { beforeCalled = true },
    )

    val out = pipeline.run(inputOf(ShortArray(0)))
    assertEquals(MeetingPipelineOutput.NoSpeech, out)
    assertFalse(beforeCalled)
    assertFalse(transcribeCalled)
    assertFalse(generateCalled)
  }

  @Test
  fun allSilentAudioReturnsNoSpeechWithoutLoadingModel() = runTest {
    var beforeCalled = false
    var transcribeCalled = false
    var generateCalled = false
    val pipeline = MeetingPipeline(
      transcribe = { transcribeCalled = true; "ข้อความ" },
      generateText = { generateCalled = true; "หัวข้อ" },
      newBlockId = ::newId,
      onBeforeTranscribe = { beforeCalled = true },
    )

    val out = pipeline.run(inputOf(silence(20.0)))
    assertEquals(MeetingPipelineOutput.NoSpeech, out)
    assertFalse(beforeCalled)
    assertFalse(transcribeCalled)
    assertFalse(generateCalled)
  }

  @Test
  fun silentSpansSkippedSpeechEncodedAs16kWavAndProgressOrdered() = runTest {
    val audio = tone(8.0) + silence(13.0) + tone(8.0)
    val allSpans = SilenceChunker.split(audio, rate, maxSec = MeetingPipeline.MAX_CLIP_SEC)
    val speechSpans = allSpans.filter { !it.silent }
    assertTrue(allSpans.size > speechSpans.size, "expected at least one silent span to be skipped")
    assertTrue(speechSpans.isNotEmpty())

    val events = mutableListOf<MeetingProgressEvent>()
    val decodedWavs = mutableListOf<Pcm16>()
    val pipeline = MeetingPipeline(
      transcribe = { wav ->
        decodedWavs += Wav.decode(wav)
        "ข้อความ ${decodedWavs.size}"
      },
      generateText = { p -> if (isTopicPrompt(p)) "ประชุมทีม" else "- สรุปงาน" },
      newBlockId = ::newId,
    )

    val out = pipeline.run(inputOf(audio)) { events += it }
    assertIs<MeetingPipelineOutput.SavedDraft>(out)
    assertEquals(speechSpans.size, decodedWavs.size)
    assertTrue(decodedWavs.all { it.sampleRate == 16000 && it.samples.isNotEmpty() })

    val expectedEvents = buildList {
      add(MeetingProgressEvent.Chunking)
      for (i in 0..speechSpans.size) add(MeetingProgressEvent.Transcribing(i, speechSpans.size))
      add(MeetingProgressEvent.Summarizing)
    }
    assertEquals(expectedEvents, events)
  }

  @Test
  fun oneClipFailsOthersSucceed() = runTest {
    // 0.3s silence gaps force deterministic cuts at ~10.15s and ~21.15s -> 3 speech spans.
    val audio = tone(10.0) + silence(0.3) + tone(10.7) + silence(0.3) + tone(8.7)
    val speechCount = SilenceChunker.split(audio, rate, maxSec = MeetingPipeline.MAX_CLIP_SEC).count { !it.silent }
    assertEquals(3, speechCount)

    var call = 0
    val pipeline = MeetingPipeline(
      transcribe = {
        call++
        if (call == 2) throw IllegalStateException("asr error")
        "ช่วงที่ $call"
      },
      generateText = { p -> if (isTopicPrompt(p)) "อัปเดตงาน" else "- สรุป" },
      newBlockId = ::newId,
    )

    val out = assertIs<MeetingPipelineOutput.SavedDraft>(pipeline.run(inputOf(audio)))
    assertEquals(3, out.totalClips)
    assertEquals(1, out.failedClips)
    val transcriptTexts = out.blocks.dropWhile { it.text != "ถอดความ" }.drop(1).joinToString(" ") { it.text }
    assertTrue(transcriptTexts.contains("ช่วงที่ 1"))
    assertTrue(transcriptTexts.contains("ช่วงที่ 3"))
  }

  @Test
  fun allClipsFailReturnsFailedAllClipsFailed() = runTest {
    val pipeline = MeetingPipeline(
      transcribe = { throw RuntimeException("model crash") },
      generateText = { error("should not summarize") },
      newBlockId = ::newId,
    )

    val out = pipeline.run(inputOf(tone(5.0)))
    assertEquals(MeetingPipelineOutput.Failed(MeetingFailureReason.ALL_CLIPS_FAILED), out)
  }

  @Test
  fun allClipsEchoesReturnsNoSpeech() = runTest {
    val audio = tone(10.0) + silence(0.3) + tone(8.0)
    var idx = 0
    val responses = listOf(
      "ถอดเสียงพูดภาษาไทยในไฟล์เสียงนี้เป็นข้อความ ตอบเฉพาะข้อความที่ได้ยิน",
      "ตอบ เฉพาะ ข้อความ ที่ ได้ ยิน",
    )
    var generateCalled = false
    val pipeline = MeetingPipeline(
      transcribe = { responses[idx++ % responses.size] },
      generateText = { generateCalled = true; "หัวข้อ" },
      newBlockId = ::newId,
    )

    val out = pipeline.run(inputOf(audio))
    assertEquals(MeetingPipelineOutput.NoSpeech, out)
    assertFalse(generateCalled)
  }

  @Test
  fun allClipsRefusalsReturnsAllClipsFailed() = runTest {
    val audio = tone(10.0) + silence(0.3) + tone(8.0)
    var idx = 0
    val responses = listOf(
      "ขออภัยครับ ผมไม่สามารถถอดเสียงนี้ได้",
      "As an AI language model, I can't listen to audio",
    )
    var generateCalled = false
    val pipeline = MeetingPipeline(
      transcribe = { responses[idx++ % responses.size] },
      generateText = { generateCalled = true; "หัวข้อ" },
      newBlockId = ::newId,
    )

    val out = pipeline.run(inputOf(audio))
    assertEquals(MeetingPipelineOutput.Failed(MeetingFailureReason.ALL_CLIPS_FAILED), out)
    assertFalse(generateCalled)
  }

  @Test
  fun refusalClipsDroppedBeforeTranscriptAndSummaryAndCountedAsFailed() = runTest {
    val audio = tone(10.0) + silence(0.3) + tone(10.7) + silence(0.3) + tone(8.7)
    var call = 0
    val prompts = mutableListOf<String>()
    val pipeline = MeetingPipeline(
      transcribe = {
        call++
        when (call) {
          1 -> "วันนี้อัปเดตความคืบหน้างานออกแบบหน้าจอ"
          2 -> "ผมไม่สามารถถอดเสียงพูดจากไฟล์เสียงได้ครับ"
          else -> "ส่วนระบบเครือข่ายจะทดสอบพรุ่งนี้"
        }
      },
      generateText = { p ->
        prompts += p
        if (isTopicPrompt(p)) "อัปเดตงานออกแบบ" else "- สรุปงาน"
      },
      newBlockId = ::newId,
    )

    val out = assertIs<MeetingPipelineOutput.SavedDraft>(pipeline.run(inputOf(audio)))
    assertEquals(3, out.totalClips)
    assertEquals(1, out.failedClips)
    assertTrue(prompts.none { it.contains("ไม่สามารถถอดเสียง") })
    assertTrue(out.blocks.none { it.text.contains("ไม่สามารถถอดเสียง") })
    val transcript = out.blocks.dropWhile { it.text != "ถอดความ" }.drop(1).joinToString(" ") { it.text }
    assertEquals("วันนี้อัปเดตความคืบหน้างานออกแบบหน้าจอ ส่วนระบบเครือข่ายจะทดสอบพรุ่งนี้", transcript)
  }

  @Test
  fun wordCorrectionPassIsOffAndRawCleanedPreservedVerbatim() = runTest {
    val prompts = mutableListOf<String>()
    val pipeline = MeetingPipeline(
      transcribe = { "เปิดแอปหากู้ แล้วดูสมุดพก ${MeetingPipeline.TRANSCRIBE_PROMPT}" },
      generateText = { p ->
        prompts += p
        if (isTopicPrompt(p)) "ประชุมแอป" else "- สรุปการประชุม"
      },
      newBlockId = ::newId,
    )

    val out = assertIs<MeetingPipelineOutput.SavedDraft>(pipeline.run(inputOf(tone(4.0))))
    assertEquals(2, prompts.size)
    assertTrue(prompts.none { it.contains("คุณช่วยแก้คำที่ถอดเสียงผิด") })
    val transcript = out.blocks.last().text
    assertEquals("เปิดแอปหากู้ แล้วดูสมุดพก", transcript)
  }

  @Test
  fun emptyOrThrowingTopicFallsBackToThaiDateTimeTitle() = runTest {
    val blankTopicPipeline = MeetingPipeline(
      transcribe = { "สวัสดีทุกคน" },
      generateText = { p -> if (isTopicPrompt(p)) "   \n  " else "- สรุป" },
      newBlockId = ::newId,
    )
    val blankOut = assertIs<MeetingPipelineOutput.SavedDraft>(blankTopicPipeline.run(inputOf(tone(4.0))))
    assertEquals("ประชุม 10 ธ.ค. 14:30", blankOut.page.title)

    val throwingTopicPipeline = MeetingPipeline(
      transcribe = { "สวัสดีทุกคน" },
      generateText = { p -> if (isTopicPrompt(p)) throw IllegalStateException("topic failed") else "- สรุป" },
      newBlockId = ::newId,
    )
    val throwOut = assertIs<MeetingPipelineOutput.SavedDraft>(throwingTopicPipeline.run(inputOf(tone(4.0))))
    assertEquals("ประชุม 10 ธ.ค. 14:30", throwOut.page.title)
  }

  @Test
  fun topicSanitationCollapsesWhitespaceAndPreservesThaiGraphemesWithinMaxLength() {
    // Each "กั้" is 3 UTF-16 code units (base + vowel + tone mark), 50 clusters = 150 chars > 120.
    val rawTopic = "  ประชุม\tแผน   " + "กั้".repeat(50)
    val sanitized = MeetingPageBuilder.sanitizeTitle(rawTopic, startedMs, tzBangkok)
    assertFalse(sanitized.contains('\n'))
    assertFalse(sanitized.contains('\r'))
    assertTrue(sanitized.length <= PageRules.MAX_TITLE_CHARS)
    assertTrue(sanitized.startsWith("ประชุม แผน "))
    // Ending must not split a combining mark off its base consonant.
    assertTrue(sanitized.endsWith("กั้"))
    PageRules.validatePage(
      PageRecord(
        id = "p1",
        kind = PageKind.MEETING,
        title = sanitized,
        createdUtcMs = startedMs,
        updatedUtcMs = startedMs,
      ),
    )
  }

  @Test
  fun sanitizeTitleStripsLabelsMarkdownQuotesAndCutsContextOrNewline() {
    val cases = listOf(
      "หัวข้อ: การนำเสนอแผนงานประจำไตรมาส บริบท: การสนทนาในทีมผลิตภัณฑ์" to "การนำเสนอแผนงานประจำไตรมาส",
      "**หัวข้อ:** \"แผนงาน\"\nบริบท: ทีม" to "แผนงาน",
      "# Topic: Q4 Review Context: Eng sync" to "Q4 Review",
      "- Title: 'Roadmap 2027' | Context : Weekly sync" to "Roadmap 2027",
      "> **ชื่อเรื่อง：** “สรุปประชุม”\r\nรายละเอียดเพิ่มเติม" to "สรุปประชุม",
      "  \n\n  Subject: `Release` **บริบท:** details" to "Release",
      "หัวข้อ:\nบริบท: ทีม" to MeetingPageBuilder.fallbackTitle(startedMs, tzBangkok),
    )
    for ((raw, expected) in cases) {
      val sanitized = MeetingPageBuilder.sanitizeTitle(raw, startedMs, tzBangkok)
      assertEquals(expected, sanitized, "raw: $raw")
      PageRules.validatePage(
        PageRecord(
          id = "p-clean",
          kind = PageKind.MEETING,
          title = sanitized,
          createdUtcMs = startedMs,
          updatedUtcMs = startedMs,
        ),
      )
    }
  }

  @Test
  fun emptyOrThrowingSummaryOmitsSummaryHeading() = runTest {
    val emptySummaryPipeline = MeetingPipeline(
      transcribe = { "เนื้อหาประชุม" },
      generateText = { p -> if (isTopicPrompt(p)) "เรื่องทั่วไป" else "   \n  " },
      newBlockId = ::newId,
    )
    val emptyOut = assertIs<MeetingPipelineOutput.SavedDraft>(emptySummaryPipeline.run(inputOf(tone(4.0))))
    assertEquals(listOf(BlockType.H2, BlockType.TEXT), emptyOut.blocks.map { it.type })
    assertEquals("ถอดความ", emptyOut.blocks[0].text)
    assertEquals("เนื้อหาประชุม", emptyOut.blocks[1].text)

    val throwingSummaryPipeline = MeetingPipeline(
      transcribe = { "เนื้อหาประชุม" },
      generateText = { p -> if (isTopicPrompt(p)) "เรื่องทั่วไป" else throw RuntimeException("sum fail") },
      newBlockId = ::newId,
    )
    val throwOut = assertIs<MeetingPipelineOutput.SavedDraft>(throwingSummaryPipeline.run(inputOf(tone(4.0))))
    assertEquals(listOf(BlockType.H2, BlockType.TEXT), throwOut.blocks.map { it.type })
    assertEquals("ถอดความ", throwOut.blocks[0].text)
  }

  @Test
  fun pageMetadataBlockOrderAndFractionalSorts() {
    val (page, blocks) = MeetingPageBuilder.build(
      pageId = "m1",
      categoryId = "cat-1",
      topic = "วางแผนไตรมาส",
      summary = "- ข้อแรก\n\n- ข้อสอง",
      cleanedClips = listOf("ช่วงหนึ่ง", "ช่วงสอง"),
      startedUtcMs = startedMs,
      createdUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      newBlockId = ::newId,
    )

    assertEquals(PageKind.MEETING, page.kind)
    assertFalse(page.aiExternal)
    assertEquals("cat-1", page.categoryId)
    assertEquals("วางแผนไตรมาส", page.title)

    assertEquals(
      listOf(BlockType.H2, BlockType.TEXT, BlockType.TEXT, BlockType.H2, BlockType.TEXT),
      blocks.map { it.type },
    )
    assertEquals(listOf("สรุป", "- ข้อแรก", "- ข้อสอง", "ถอดความ", "ช่วงหนึ่ง ช่วงสอง"), blocks.map { it.text })
    assertEquals(listOf(1024.0, 2048.0, 3072.0, 4096.0, 5120.0), blocks.map { it.sort })
    blocks.forEach { block ->
      assertTrue(block.sort.isFinite())
      PageRules.validateBlock(block)
    }
    PageRules.validateBlockCount(blocks.size)
  }

  @Test
  fun longTranscriptChunksWithoutSplittingGraphemesOrLosingContent() {
    // Single clip > 5,000 chars: 2,500 "กั้" clusters = 7,500 UTF-16 chars, no spaces.
    val longThaiClip = "กั้".repeat(2500)
    val extraClip = "จบท้าย"
    val (_, blocks) = MeetingPageBuilder.build(
      pageId = "m-long",
      categoryId = null,
      topic = "ประชุมยาว",
      summary = "",
      cleanedClips = listOf(longThaiClip, extraClip),
      startedUtcMs = startedMs,
      createdUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      newBlockId = ::newId,
    )

    assertEquals(BlockType.H2, blocks.first().type)
    val textBlocks = blocks.drop(1)
    assertTrue(textBlocks.size >= 3)
    textBlocks.forEach { block ->
      assertEquals(BlockType.TEXT, block.type)
      assertTrue(block.text.length <= PageRules.MAX_BLOCK_TEXT_CHARS)
      PageRules.validateBlock(block)
    }
    PageRules.validateBlockCount(blocks.size)
    // Every chunk of the long Thai clip must end cleanly on a complete "กั้" cluster.
    assertTrue(textBlocks.dropLast(1).all { it.text.startsWith("กั้") && it.text.endsWith("กั้") })
    assertEquals(longThaiClip, textBlocks.dropLast(1).joinToString("") { it.text })
    assertEquals(extraClip, textBlocks.last().text)
  }

  @Test
  fun decodePcm16LeRoundTripsSamplesAndIgnoresOddTrailingByte() {
    val samples = shortArrayOf(0, 1, -1, 1234, -1234, Short.MAX_VALUE, Short.MIN_VALUE)
    val bytes = ByteArray(samples.size * 2 + 1)
    samples.forEachIndexed { i, s ->
      bytes[i * 2] = (s.toInt() and 0xFF).toByte()
      bytes[i * 2 + 1] = ((s.toInt() ushr 8) and 0xFF).toByte()
    }
    bytes[bytes.lastIndex] = 0x7F // dangling odd byte must be ignored

    assertContentEquals(samples, MeetingPageBuilder.decodePcm16Le(bytes))
  }

  @Test
  fun saverCreatesAndReusesMeetingCategoryAndIndexesPage() {
    val pages = FakePageRepo()
    val search = FakeSearchRepo()
    val indexer = PageIndexer(pages, search)

    val (p1, b1) = MeetingPageBuilder.build(
      pageId = "meet-1",
      categoryId = null,
      topic = "ประชุมรอบแรก",
      summary = "- หัวข้อ A",
      cleanedClips = listOf("รายละเอียดแรก"),
      startedUtcMs = startedMs,
      createdUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      newBlockId = ::newId,
    )
    val saved1 = MeetingPageSaver.save(
      pages = pages,
      indexer = indexer,
      draft = MeetingPipelineOutput.SavedDraft(p1, b1, totalClips = 1, failedClips = 0),
      nowUtcMs = startedMs,
      newId = ::newId,
    )

    val categories = pages.categories()
    assertEquals(1, categories.size)
    assertEquals(MeetingPageSaver.DEFAULT_CATEGORY_NAME, categories.single().name)
    assertEquals(categories.single().id, saved1.categoryId)
    assertEquals(saved1, pages.page("meet-1"))
    assertEquals(b1.size, pages.blocks("meet-1").size)
    assertTrue(search.records.isNotEmpty())
    assertTrue(search.records.values.all {
      val mem = it.memory
      mem != null && mem.ref.level == MemoryLevel.PAGE && mem.ref.group == "meet-1" && !mem.aiExternal
    })

    val (p2, b2) = MeetingPageBuilder.build(
      pageId = "meet-2",
      categoryId = null,
      topic = "ประชุมรอบสอง",
      summary = "",
      cleanedClips = listOf("รายละเอียดสอง"),
      startedUtcMs = startedMs + 60_000L,
      createdUtcMs = startedMs + 60_000L,
      tzOffsetMinutes = tzBangkok,
      newBlockId = ::newId,
    )
    val saved2 = MeetingPageSaver.save(
      pages = pages,
      indexer = indexer,
      draft = MeetingPipelineOutput.SavedDraft(p2, b2, totalClips = 1, failedClips = 0),
      nowUtcMs = startedMs + 60_000L,
      newId = ::newId,
    )

    assertEquals(1, pages.categories().size, "existing 'ประชุม' category must be reused")
    assertEquals(categories.single().id, saved2.categoryId)
    assertTrue(search.records.values.any { it.memory?.ref?.group == "meet-2" })
  }

  @Test
  fun formatMeetingDurationFormatsMinutesAndHours() {
    assertEquals("00:00", formatMeetingDuration(0L))
    assertEquals("01:05", formatMeetingDuration(65L))
    assertEquals("1:01:01", formatMeetingDuration(3661L))
  }

  @Test
  fun cancellationExceptionPropagatesFromTranscribeAndGenerateText() = runTest {
    val cancelOnTranscribe = MeetingPipeline(
      transcribe = { throw CancellationException("cancelled asr") },
      generateText = { "" },
      newBlockId = ::newId,
    )
    assertFailsWith<CancellationException> {
      cancelOnTranscribe.run(inputOf(tone(4.0)))
    }

    val cancelOnGenerate = MeetingPipeline(
      transcribe = { "สวัสดี" },
      generateText = { throw CancellationException("cancelled llm") },
      newBlockId = ::newId,
    )
    assertFailsWith<CancellationException> {
      cancelOnGenerate.run(inputOf(tone(4.0)))
    }
  }

  @Test
  fun segmentedProcessingCarriesUnfinishedSpanAcrossBoundary() = runTest {
    val audio = tone(10.0) + silence(0.3) + tone(10.7) + silence(0.3) + tone(8.7)
    val wholeSpans = SilenceChunker.split(audio, rate, maxSec = MeetingPipeline.MAX_CLIP_SEC)
      .filter { !it.silent }
    assertEquals(3, wholeSpans.size)

    val delegate = ArrayPcmSampleSource(audio)
    val pass1MaxSamples = mutableListOf<Int>()
    val pass2MaxSamples = mutableListOf<Int>()
    var inPass2 = false
    val spySource = object : PcmSampleSource {
      override val sampleCount: Long get() = delegate.sampleCount
      override suspend fun read(startSample: Long, maxSamples: Int): ShortArray {
        if (inPass2) pass2MaxSamples += maxSamples else pass1MaxSamples += maxSamples
        return delegate.read(startSample, maxSamples)
      }
    }

    val decodedClips = mutableListOf<Pcm16>()
    val pipeline = MeetingPipeline(
      transcribe = { wav ->
        decodedClips += Wav.decode(wav)
        "คลิป ${decodedClips.size}"
      },
      generateText = { p -> if (isTopicPrompt(p)) "ประชุมแบ่งช่วง" else "- สรุป" },
      newBlockId = ::newId,
      onBeforeTranscribe = { inPass2 = true },
    )

    val segmentSize = 15 * rate
    val input = MeetingPipelineInput(
      source = spySource,
      sampleRate = rate,
      startedUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      pageId = "seg-1",
      segmentSamples = segmentSize,
    )
    val out = assertIs<MeetingPipelineOutput.SavedDraft>(pipeline.run(input))

    assertEquals(3, out.totalClips)
    assertEquals(0, out.failedClips)
    assertEquals(3, decodedClips.size)
    wholeSpans.forEachIndexed { idx, span ->
      assertContentEquals(audio.copyOfRange(span.start, span.end), decodedClips[idx].samples)
    }
    assertTrue(pass1MaxSamples.isNotEmpty() && pass1MaxSamples.all { it <= segmentSize })
    assertTrue(pass2MaxSamples.size == 3 && pass2MaxSamples.all { it <= 28 * rate })
    val transcript = out.blocks.dropWhile { it.text != "ถอดความ" }.drop(1).joinToString(" ") { it.text }
    assertTrue(transcript.contains("คลิป 1"))
    assertTrue(transcript.contains("คลิป 2"))
    assertTrue(transcript.contains("คลิป 3"))
  }

  @Test
  fun segmentedProcessingWithSmallSegmentsAccumulatesCarryWithoutCuttingMidSpeech() = runTest {
    val audio = tone(10.0) + silence(0.3) + tone(10.7)
    val decodedClips = mutableListOf<Pcm16>()
    val pipeline = MeetingPipeline(
      transcribe = { wav ->
        decodedClips += Wav.decode(wav)
        "ส่วน ${decodedClips.size}"
      },
      generateText = { p -> if (isTopicPrompt(p)) "ประชุมสั้น" else "- สรุป" },
      newBlockId = ::newId,
    )

    val input = MeetingPipelineInput(
      samples = audio,
      sampleRate = rate,
      startedUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      pageId = "seg-small",
      segmentSamples = 5 * rate,
    )
    val out = assertIs<MeetingPipelineOutput.SavedDraft>(pipeline.run(input))

    assertEquals(2, out.totalClips)
    assertEquals(2, decodedClips.size)
    assertTrue(decodedClips.all { it.samples.isNotEmpty() })
    assertEquals(audio.size, decodedClips.sumOf { it.samples.size })
    val cutSample = decodedClips[0].samples.size
    assertTrue(cutSample in (10.0 * rate).toInt()..(10.3 * rate).toInt(), "cut $cutSample outside 0.3s silence gap")
    assertTrue(audio.copyOfRange(cutSample - 40, cutSample + 40).all { it.toInt() == 0 })
  }

  @Test
  fun segmentedProcessingSkipsSilentSegmentsBeforeLoadingModel() = runTest {
    val audio = silence(15.0) + tone(5.0) + silence(15.0)
    val delegate = ArrayPcmSampleSource(audio)
    val pass2Reads = mutableListOf<Pair<Long, Int>>()
    var beforeCalls = 0
    var inPass2 = false
    val spySource = object : PcmSampleSource {
      override val sampleCount: Long get() = delegate.sampleCount
      override suspend fun read(startSample: Long, maxSamples: Int): ShortArray {
        if (inPass2) pass2Reads += startSample to maxSamples
        return delegate.read(startSample, maxSamples)
      }
    }

    var transcribeCalls = 0
    val decodedClips = mutableListOf<Pcm16>()
    val pipeline = MeetingPipeline(
      transcribe = { wav ->
        transcribeCalls++
        decodedClips += Wav.decode(wav)
        "มีเสียงพูด"
      },
      generateText = { p -> if (isTopicPrompt(p)) "หัวข้อ" else "- สรุป" },
      newBlockId = ::newId,
      onBeforeTranscribe = {
        beforeCalls++
        inPass2 = true
      },
    )

    val input = MeetingPipelineInput(
      source = spySource,
      sampleRate = rate,
      startedUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      pageId = "seg-silent",
      segmentSamples = 12 * rate,
    )
    val out = assertIs<MeetingPipelineOutput.SavedDraft>(pipeline.run(input))

    assertEquals(1, beforeCalls)
    assertEquals(1, transcribeCalls)
    assertEquals(1, out.totalClips)
    assertEquals(1, pass2Reads.size)
    assertEquals(decodedClips.single().samples.size, pass2Reads.single().second)
    assertTrue(pass2Reads.single().second < audio.size)
  }

  @Test
  fun partialClipFailureWithRemainingClipsEmptyReturnsAllClipsFailed() = runTest {
    val audio = tone(10.0) + silence(0.3) + tone(10.7) + silence(0.3) + tone(8.7)
    var call = 0
    val pipeline = MeetingPipeline(
      transcribe = {
        call++
        when (call) {
          1 -> throw IllegalStateException("asr error")
          2 -> "ขออภัยค่ะ ฉันไม่สามารถถอดเสียงพูดภาษาไทยจากไฟล์เสียงได้"
          else -> "   "
        }
      },
      generateText = { error("should not generate summary/topic when all clips empty") },
      newBlockId = ::newId,
    )

    val out = pipeline.run(inputOf(audio))
    assertEquals(MeetingPipelineOutput.Failed(MeetingFailureReason.ALL_CLIPS_FAILED), out)
  }

  @Test
  fun transcriptClipsPackAcrossTargetBlockSize() {
    val clip = "ก".repeat(600)
    val (_, blocks) = MeetingPageBuilder.build(
      pageId = "pack-1",
      categoryId = null,
      topic = "จัดกลุ่มข้อความ",
      summary = "",
      cleanedClips = List(4) { clip },
      startedUtcMs = startedMs,
      createdUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      newBlockId = ::newId,
    )

    val textBlocks = blocks.drop(1)
    assertEquals(2, textBlocks.size)
    assertEquals("$clip $clip", textBlocks[0].text)
    assertEquals("$clip $clip", textBlocks[1].text)
    assertEquals(1201, textBlocks[0].text.length)
    assertEquals(1201, textBlocks[1].text.length)
  }

  @Test
  fun splitAtBoundaryPrefersWhitespaceOverMidWordSplit() {
    val part1 = "ก".repeat(4500)
    val part2 = "ข".repeat(1500)
    val clip = "$part1 $part2"
    val (_, blocks) = MeetingPageBuilder.build(
      pageId = "ws-split",
      categoryId = null,
      topic = "ตัดที่ช่องว่าง",
      summary = "",
      cleanedClips = listOf(clip),
      startedUtcMs = startedMs,
      createdUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      newBlockId = ::newId,
    )

    val textBlocks = blocks.drop(1)
    assertEquals(2, textBlocks.size)
    assertEquals("$part1 ", textBlocks[0].text)
    assertEquals(part2, textBlocks[1].text)
    textBlocks.forEach { PageRules.validateBlock(it) }
    assertEquals(clip, textBlocks.joinToString("") { it.text })
  }

  @Test
  fun blockCountCappedAtMaxBlocksPerPage() {
    val hugeSummary = List(2100) { "- ข้อ $it" }.joinToString("\n")
    val (_, blocks) = MeetingPageBuilder.build(
      pageId = "cap-1",
      categoryId = null,
      topic = "สรุปยาวมาก",
      summary = hugeSummary,
      cleanedClips = listOf("ข้อความ"),
      startedUtcMs = startedMs,
      createdUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      newBlockId = ::newId,
    )

    assertEquals(PageRules.MAX_BLOCKS_PER_PAGE, blocks.size)
    PageRules.validateBlockCount(blocks.size)
    assertEquals(FractionalIndex.rebalance(PageRules.MAX_BLOCKS_PER_PAGE), blocks.map { it.sort })
  }

  @Test
  fun oversizedSingleGraphemeClusterNeverExceedsPageRulesLimits() {
    val rawTitle = "ก" + "\u0E31".repeat(200)
    val rawClip = "ก" + "\u0E31".repeat(6000)

    val sanitized = MeetingPageBuilder.sanitizeTitle(rawTitle, startedMs, tzBangkok)
    assertTrue(sanitized.length <= PageRules.MAX_TITLE_CHARS)
    PageRules.validatePage(
      PageRecord(
        id = "cluster-page",
        kind = PageKind.MEETING,
        title = sanitized,
        createdUtcMs = startedMs,
        updatedUtcMs = startedMs,
      ),
    )

    val (page, blocks) = MeetingPageBuilder.build(
      pageId = "cluster-page",
      categoryId = null,
      topic = rawTitle,
      summary = "",
      cleanedClips = listOf(rawClip),
      startedUtcMs = startedMs,
      createdUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      newBlockId = ::newId,
    )
    PageRules.validatePage(page)
    val textBlocks = blocks.drop(1)
    assertTrue(textBlocks.size >= 2)
    textBlocks.forEach { block ->
      assertTrue(block.text.length <= PageRules.MAX_BLOCK_TEXT_CHARS)
      PageRules.validateBlock(block)
    }
    assertEquals(rawClip, textBlocks.joinToString("") { it.text })
  }

  @Test
  fun saverRespectsPresetCategoryNullCategoryNameAndIgnoresChildCategory() {
    val pages = FakePageRepo()
    val search = FakeSearchRepo()
    val indexer = PageIndexer(pages, search)

    // (a) Preset categoryId is kept; no default category is created.
    val (p1, b1) = MeetingPageBuilder.build(
      pageId = "preset-1",
      categoryId = "preset-cat",
      topic = "มีหมวดอยู่แล้ว",
      summary = "",
      cleanedClips = listOf("เนื้อหา"),
      startedUtcMs = startedMs,
      createdUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      newBlockId = ::newId,
    )
    val saved1 = MeetingPageSaver.save(
      pages = pages,
      indexer = indexer,
      draft = MeetingPipelineOutput.SavedDraft(p1, b1, totalClips = 1, failedClips = 0),
      nowUtcMs = startedMs,
      newId = ::newId,
    )
    assertEquals("preset-cat", saved1.categoryId)
    assertTrue(pages.categories().isEmpty())

    // (b) Null categoryId with null categoryName saves uncategorized without creating a category.
    val (p2, b2) = MeetingPageBuilder.build(
      pageId = "uncat-1",
      categoryId = null,
      topic = "ไม่ใส่หมวด",
      summary = "",
      cleanedClips = listOf("เนื้อหา"),
      startedUtcMs = startedMs,
      createdUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      newBlockId = ::newId,
    )
    val saved2 = MeetingPageSaver.save(
      pages = pages,
      indexer = indexer,
      draft = MeetingPipelineOutput.SavedDraft(p2, b2, totalClips = 1, failedClips = 0),
      categoryName = null,
      nowUtcMs = startedMs,
      newId = ::newId,
    )
    assertNull(saved2.categoryId)
    assertTrue(pages.categories().isEmpty())

    // (c) Child category named "ประชุม" is ignored; top-level category is created instead.
    val child = CategoryRecord(
      id = "child",
      parentId = "p0",
      name = MeetingPageSaver.DEFAULT_CATEGORY_NAME,
      sort = 1024.0,
      createdUtcMs = startedMs,
    )
    pages.putCategory(child)
    val created = MeetingPageSaver.findOrCreateCategory(pages, nowUtcMs = startedMs, newId = ::newId)
    assertNotEquals("child", created.id)
    assertNull(created.parentId)
    assertEquals(MeetingPageSaver.DEFAULT_CATEGORY_NAME, created.name)
  }

  @Test
  fun saverRollsBackPageWhenPutBlocksOrReindexFails() {
    // (a) putBlocks throws -> page is rolled back.
    val failingPages = FakePageRepo(failOnPutBlocks = true)
    val okSearch = FakeSearchRepo()
    val (p1, b1) = MeetingPageBuilder.build(
      pageId = "fail-blocks",
      categoryId = null,
      topic = "ล้มตอนเขียนบล็อก",
      summary = "",
      cleanedClips = listOf("เนื้อหา"),
      startedUtcMs = startedMs,
      createdUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      newBlockId = ::newId,
    )
    assertFailsWith<IllegalStateException> {
      MeetingPageSaver.save(
        pages = failingPages,
        indexer = PageIndexer(failingPages, okSearch),
        draft = MeetingPipelineOutput.SavedDraft(p1, b1, totalClips = 1, failedClips = 0),
        nowUtcMs = startedMs,
        newId = ::newId,
      )
    }
    assertNull(failingPages.page("fail-blocks"))

    // (b) indexAll throws -> page, blocks, and partial index entries are all rolled back.
    val okPages = FakePageRepo()
    val failingSearch = FakeSearchRepo(failOnIndexAll = true)
    val (p2, b2) = MeetingPageBuilder.build(
      pageId = "fail-index",
      categoryId = null,
      topic = "ล้มตอนทำดัชนี",
      summary = "- สรุป",
      cleanedClips = listOf("เนื้อหา"),
      startedUtcMs = startedMs,
      createdUtcMs = startedMs,
      tzOffsetMinutes = tzBangkok,
      newBlockId = ::newId,
    )
    assertFailsWith<IllegalStateException> {
      MeetingPageSaver.save(
        pages = okPages,
        indexer = PageIndexer(okPages, failingSearch),
        draft = MeetingPipelineOutput.SavedDraft(p2, b2, totalClips = 1, failedClips = 0),
        nowUtcMs = startedMs,
        newId = ::newId,
      )
    }
    assertNull(okPages.page("fail-index"))
    assertTrue(okPages.blocks("fail-index").isEmpty())
    assertTrue(failingSearch.records.values.none { it.memory?.ref?.group == "fail-index" })
  }

  @Test
  fun decodePcm16LeIntoWritesAtOffsetAndIgnoresOddByte() {
    val samples = shortArrayOf(1234, -5678)
    val bytes = ByteArray(5)
    samples.forEachIndexed { i, s ->
      bytes[i * 2] = (s.toInt() and 0xFF).toByte()
      bytes[i * 2 + 1] = ((s.toInt() ushr 8) and 0xFF).toByte()
    }
    bytes[4] = 0x7F // dangling odd byte

    val dest = ShortArray(4) { 99 }
    val written = MeetingPageBuilder.decodePcm16LeInto(bytes, bytes.size, dest, destOffset = 1)
    assertEquals(2, written)
    assertContentEquals(shortArrayOf(99, 1234, -5678, 99), dest)
  }
}
