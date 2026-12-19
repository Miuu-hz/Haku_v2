package com.bbpillow.haku.surface.chat

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.PendingOfferRecord
import com.bbpillow.haku.action.PendingOfferStore
import com.bbpillow.haku.agent.AgentStore
import com.bbpillow.haku.capture.CaptureEvent
import com.bbpillow.haku.capture.CaptureEventStore
import com.bbpillow.haku.capture.CaptureSource
import com.bbpillow.haku.capture.PlaceStore
import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.language.TextPipeline
import com.bbpillow.haku.language.WordSegmenter
import com.bbpillow.haku.language.WordToken
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryStore
import com.bbpillow.haku.memory.index.IndexRecordInput
import com.bbpillow.haku.memory.index.SearchHitOutput
import com.bbpillow.haku.memory.index.SearchQueryInput
import com.bbpillow.haku.memory.index.SearchRepository
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus
import com.bbpillow.haku.task.TaskStore
import com.bbpillow.haku.thinking.GenerateInput
import com.bbpillow.haku.thinking.LocalModel
import com.bbpillow.haku.thinking.LocalModelClient
import com.bbpillow.haku.thinking.ModelConfig
import com.bbpillow.haku.thinking.intent.IntentScope
import com.bbpillow.haku.thinking.intent.IntentService
import com.bbpillow.haku.thinking.intent.IntentionInput
import com.bbpillow.haku.thinking.prep.NotificationCueRecord
import com.bbpillow.haku.thinking.prep.NotificationCueStore
import com.bbpillow.haku.thinking.prep.PrepSourceKind
import com.bbpillow.haku.thinking.prep.ReplyContextResolver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

private class NoopSearch : SearchRepository {
  override fun index(input: IndexRecordInput) {}
  override fun indexAll(inputs: List<IndexRecordInput>) {}
  override fun remove(id: String) = false
  override fun removeGroup(level: MemoryLevel, group: String) = 0
  override fun clear() {}
  override fun compact() {}
  override fun count() = 0
  override fun search(query: SearchQueryInput): List<SearchHitOutput> = emptyList()
}

private class ScriptedChatModel(private val replies: MutableList<String>) : LocalModel {
  val prompts = mutableListOf<String>()
  override suspend fun load(config: ModelConfig) {}
  override fun generate(input: GenerateInput): Flow<String> = flow {
    prompts += input.prompt
    emit(replies.removeFirstOrNull() ?: "")
  }
  override fun cancel() {}
  override suspend fun unload() {}
}

class ProactiveReplyHistoryTest {
  private val opened = mutableListOf<SQLiteConnection>()
  private val tz = 7 * 60
  private fun utc(iso: String) = requireNotNull(MemoryFormat.parseUtc(iso))

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  private fun pipeline(): TextPipeline {
    val seg = object : WordSegmenter {
      override fun segment(text: String, languageCode: String): List<WordToken> =
        Regex("""\S+""").findAll(text).map { WordToken(it.value, it.range.first, it.range.last + 1) }.toList()
    }
    return TextPipeline(seg)
  }

  @Test fun appendProactivePinsSessionStoresRefsAtomicallyDeletesCuesTracksHasRefsAndChecksWindow() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val cues = NotificationCueStore(db)
    val t1 = 1_700_000_000_000L
    cues.put(NotificationCueRecord("cue-1", "jp.naver.line.android", "LINE", "พี่เอ", "ช่วยส่งใบเสนอราคา", "2026-10-30", t1 - 10_000L, t1 + 86_400_000L))
    cues.put(NotificationCueRecord("cue-keep", "jp.naver.line.android", "LINE", "พี่บี", "ตรวจสัญญา", "2026-10-30", t1 - 5_000L, t1 + 86_400_000L))

    val refs = listOf(
      TurnSourceRef(PrepSourceKind.CALENDAR, "cal-1", "ปฏิทิน", "ศ 30 ต.ค. 09:00–10:00 “ประชุมทีม”", "2026-10-30"),
      TurnSourceRef(PrepSourceKind.CUE, "cue-1", "LINE", "จาก LINE (พี่เอ): ช่วยส่งใบเสนอราคา", "2026-10-30"),
    )

    // Rollback check if onWrittenInTx throws: neither turn/refs nor cue deletion commits
    assertFailsWith<IllegalStateException> {
      store.appendProactive(
        atMs = t1,
        answer = ChatAnswerOutput("เตรียมงานพรุ่งนี้", "สรุปงานพรุ่งนี้ครับ", emptyList(), ChatAnswerSource.RETRIEVAL),
        refs = refs,
        onWrittenInTx = {
          cues.deleteByIdsInCurrentTx(listOf("cue-1"))
          error("simulated tx failure")
        },
      )
    }
    assertNotNull(cues.find("cue-1"))
    assertTrue(store.answers(ChatHistoryStore.PROACTIVE_PREP_SESSION_ID).isEmpty())

    // Normal atomic commit: turn + refs written AND cue-1 deleted in one transaction
    val turnId = store.appendProactive(
      atMs = t1,
      answer = ChatAnswerOutput("เตรียมงานพรุ่งนี้", "สรุปงานพรุ่งนี้ครับ", emptyList(), ChatAnswerSource.RETRIEVAL),
      refs = refs,
      onWrittenInTx = { cues.deleteByIdsInCurrentTx(listOf("cue-1")) },
    )
    assertTrue(turnId > 0L)
    assertNull(cues.find("cue-1"))
    assertNotNull(cues.find("cue-keep"))

    // Also append a turn with NO refs in the same session to verify hasRefs = false vs true
    store.append(ChatHistoryStore.PROACTIVE_PREP_SESSION_ID, t1 + 1000L, ChatAnswerOutput("ถามทั่วไป", "คำตอบทั่วไปครับ", emptyList(), ChatAnswerSource.GENERAL))

    // hasProactiveTurnInWindow checks [fromUtcMs, toUtcMs)
    assertTrue(store.hasProactiveTurnInWindow(t1, t1 + 1L))
    assertFalse(store.hasProactiveTurnInWindow(t1 - 1000L, t1))

    // Pinned so purge far in the future never deletes proactive session
    assertEquals(0, store.purge(t1 + 30L * ChatHistoryStore.RETENTION_MS))
    val session = store.sessions().single { it.id == ChatHistoryStore.PROACTIVE_PREP_SESSION_ID }
    assertTrue(session.pinned)
    assertEquals(ChatHistoryStore.PROACTIVE_PREP_TITLE, session.title)
    assertEquals(AgentStore.DIARY, session.folderId)

    val answers = store.answers(ChatHistoryStore.PROACTIVE_PREP_SESSION_ID)
    assertEquals(2, answers.size)
    assertEquals(turnId, answers[0].turnId)
    assertTrue(answers[0].hasRefs)
    assertFalse(answers[1].hasRefs)
    assertEquals(refs, store.refsForTurn(turnId))

    // Delete cascades chat_turn_refs
    store.delete(ChatHistoryStore.PROACTIVE_PREP_SESSION_ID)
    assertTrue(store.refsForTurn(turnId).isEmpty())
    val remainingRefRows = db.prepare("SELECT count(*) FROM chat_turn_refs").use { it.step(); it.getLong(0) }
    assertEquals(0L, remainingRefRows)

    // deleteFolder and clear also cascade chat_turn_refs
    val workAns = ChatAnswerOutput("งาน", "สรุปงานครับ", emptyList(), ChatAnswerSource.RETRIEVAL)
    val clearTurnId = store.appendProactive(atMs = t1, answer = workAns, refs = refs)
    assertEquals(2, store.refsForTurn(clearTurnId).size)
    assertEquals(1, store.deleteFolder(AgentStore.DIARY))
    assertTrue(store.refsForTurn(clearTurnId).isEmpty())

    val secondClearTurnId = store.appendProactive(atMs = t1, answer = workAns, refs = refs)
    assertEquals(2, store.refsForTurn(secondClearTurnId).size)
    store.clear()
    assertTrue(store.refsForTurn(secondClearTurnId).isEmpty())
  }

  @Test fun replyContextResolverResolvesCueFromSummaryAndGatesZeroRefRepliesCleanly() = runTest {
    val db = openDb()
    val fs = FakeFileSystem()
    val chats = ChatHistoryStore(db)
    val tasks = TaskStore(db)
    val offers = PendingOfferStore(db)
    val cues = NotificationCueStore(db)
    val events = CaptureEventStore(db)
    val places = PlaceStore(db)
    val memory = MemoryStore(fs, "/mem".toPath())
    val pipe = pipeline()
    val intents = IntentService(memory, places, pipe)

    val now = utc("2026-10-29T07:00:00.000Z")
    events.append(CaptureEvent("cal-1", utc("2026-10-30T02:00:00.000Z"), CaptureSource.CalendarEntry("ประชุมทีม"), endUtcMs = utc("2026-10-30T03:00:00.000Z")))
    tasks.put(TaskRecord("task-1", "ส่งใบเสนอราคา", TaskRules.dueOfDay("2026-10-30", tz), important = true, createdUtcMs = now, status = TaskStatus.IN_PROGRESS))
    offers.put(PendingOfferRecord("off-1", "k1", "นัดหมอฟัน", "ศ 30 ต.ค. · 14:00–15:00", utc("2026-10-30T07:00:00.000Z"), utc("2026-10-30T08:00:00.000Z"), false, ActionOrigin.NOTIFICATION_RULE, "LINE", null, now, utc("2026-10-30T08:00:00.000Z")))
    val savedIntention = assertNotNull(intents.add(IntentionInput("ประชุม", "พกสมุดจด", IntentScope.APPOINTMENT), now))
    cues.put(NotificationCueRecord("cue-1", "jp.naver.line.android", "LINE", "พี่เอ", "ช่วยอนุมัติเอกสาร", "2026-10-30", now - 10_000L, now + 86_400_000L))

    val refs = listOf(
      TurnSourceRef(PrepSourceKind.CALENDAR, "cal-1", "ปฏิทิน", "ศ 30 ต.ค. 09:00–10:00 “ประชุมทีม”", "2026-10-30"),
      TurnSourceRef(PrepSourceKind.TASK, "task-1", "งาน", "“ส่งใบเสนอราคา”", "2026-10-30"),
      TurnSourceRef(PrepSourceKind.OFFER, "off-1", "นัดรอตัดสิน (LINE)", "ศ 30 ต.ค. · 14:00–15:00 “นัดหมอฟัน”", "2026-10-30"),
      TurnSourceRef(PrepSourceKind.INTENTION, savedIntention.id, "สิ่งที่ตั้งใจไว้", "เมื่อมีนัด “ประชุม”: “พกสมุดจด”", "2026-10-30"),
      TurnSourceRef(PrepSourceKind.CUE, "cue-1", "LINE", "จาก LINE (พี่เอ): ช่วยอนุมัติเอกสาร · ศ 30 ต.ค.", "2026-10-30"),
    )
    val turnId = chats.appendProactive(
      atMs = now,
      answer = ChatAnswerOutput("เตรียมงานพรุ่งนี้", "สรุปงานพรุ่งนี้ครับ", emptyList(), ChatAnswerSource.RETRIEVAL),
      refs = refs,
      onWrittenInTx = { cues.deleteByIdsInCurrentTx(listOf("cue-1")) },
    )
    // Cue is deleted from NotificationCueStore, yet ReplyContextResolver still resolves it from ref.summary
    assertNull(cues.find("cue-1"))

    // Also store a turn with zero refs
    chats.append(99L, now, ChatAnswerOutput("สูตรต้มยำทำยังไง", "ใส่ตะไคร้ครับ", emptyList(), ChatAnswerSource.GENERAL))
    val noRefTurnId = assertNotNull(chats.answers(99L).single().turnId)

    val resolver = ReplyContextResolver(chats, tz, tasks, intents, offers, events)
    val resolved = resolver.resolve(turnId, now)
    assertEquals(5, resolved.size)
    assertTrue(resolved.any { "กำลังทำ" in it.text }) // live task status
    assertTrue(resolved.any { "ช่วยอนุมัติเอกสาร" in it.text }) // resolved from ref.summary

    val model = ScriptedChatModel(
      mutableListOf(
        "พรุ่งนี้มีนัด “ประชุมทีม” เวลา 09:00 ถึง 10:00 และงาน “ส่งใบเสนอราคา” กำลังทำอยู่ครับ",
        "พรุ่งนี้มีนัด 23:55 ที่สนามบินครับ", // hallucinated -> must be rejected by SummaryChecker
      ),
    )
    val presenter = ChatPresenter(
      memory = memory,
      search = NoopSearch(),
      pipeline = pipe,
      tzOffsetMinutes = tz,
      replyResolver = resolver::resolve,
    )
    val style = DiaryStyle(EndingParticle.KRAP)

    val retrieval = presenter.retrieve(ChatQuestionInput("นัดแรกกี่โมง", now, style, replyToTurnId = turnId))
    assertEquals(ChatRoute.DIARY, retrieval.route)
    assertTrue(retrieval.hasReplyContext)
    assertTrue(presenter.sendsRecords(retrieval))
    assertEquals(5, retrieval.citations.size)

    val goodAnswer = presenter.answer(retrieval, LocalModelClient(model))
    assertEquals(ChatAnswerSource.MODEL, goodAnswer.source, goodAnswer.rejectedReasons.toString())
    assertTrue("09:00" in goodAnswer.text)

    val badRetrieval = presenter.retrieve(ChatQuestionInput("มีนัดอะไรอีกไหม", now, style, replyToTurnId = turnId))
    val rejectedAnswer = presenter.answer(badRetrieval, LocalModelClient(model))
    assertEquals(ChatAnswerSource.RETRIEVAL, rejectedAnswer.source)
    assertTrue("invented-time" in rejectedAnswer.rejectedReasons)
    assertTrue(rejectedAnswer.citations.isNotEmpty())

    // Fail-closed when allowDiary = false and turn has refs
    val gated = presenter.retrieve(ChatQuestionInput("นัดแรกกี่โมง", now, style, allowDiary = false, replyToTurnId = turnId))
    assertEquals(ChatRoute.DIARY, gated.route)
    assertTrue(gated.citations.isEmpty())
    assertEquals(ChatPresenter.DIARY_GATED + "ครับ", gated.fallback.text)

    // Replying to a turn with 0 refs behaves as a normal question (both allowDiary=true and allowDiary=false)
    val zeroRefGeneral = presenter.retrieve(ChatQuestionInput("สูตรต้มยำกุ้งทำยังไง", now, style, replyToTurnId = noRefTurnId))
    assertEquals(ChatRoute.GENERAL, zeroRefGeneral.route)
    assertFalse(zeroRefGeneral.hasReplyContext)

    val zeroRefGatedFolder = presenter.retrieve(ChatQuestionInput("สูตรต้มยำกุ้งทำยังไง", now, style, allowDiary = false, replyToTurnId = noRefTurnId))
    assertEquals(ChatRoute.GENERAL, zeroRefGatedFolder.route)
  }
}
