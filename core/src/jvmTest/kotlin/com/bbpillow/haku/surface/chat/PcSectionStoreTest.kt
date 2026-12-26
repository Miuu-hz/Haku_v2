package com.bbpillow.haku.surface.chat

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.bbpillow.haku.action.PcTaskFollow
import com.bbpillow.haku.agent.AgentStore
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.network.external.PcSectionTurn
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PcSectionStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  private fun hex32(tag: Int): String = tag.toString(16).padStart(32, '0')

  private fun seedTopicTurn(store: ChatHistoryStore, sessionId: Long, topicId: Long, atMs: Long = 1_000L, folderId: String = AgentStore.DIARY) {
    store.append(
      sessionId = sessionId,
      atMs = atMs,
      answer = ChatAnswerOutput("คำถามเริ่มต้น", "ส่งให้คอมแล้ว", emptyList(), ChatAnswerSource.GENERAL),
      folderId = folderId,
      topicId = topicId,
    )
  }

  private fun turn(
    seq: Long,
    taskId: String = "task-$seq",
    fromPc: Boolean = false,
    state: A2aTaskState = A2aTaskState.DONE,
    title: String = "งาน $seq",
    prompt: String = "คำสั่งจากคอม $seq",
    resultText: String? = "ผลลัพธ์ $seq",
    errorMessage: String? = null,
    finishedAtMs: Long = 2_000L + seq,
  ) = PcSectionTurn(
    seq = seq,
    taskId = taskId,
    clientTaskId = null,
    fromPc = fromPc,
    state = state,
    title = title,
    prompt = prompt,
    resultText = resultText,
    errorMessage = errorMessage,
    finishedAtMs = finishedAtMs,
  )

  @Test fun aTombstoneComesBackAfterConfirmationAndGoesWhenConfirmedAgain() {
    val store = ChatHistoryStore(openDb())
    val id = hex32(1)
    seedTopicTurn(store, sessionId = 1L, topicId = 500L)
    store.ensurePcSection(1L, 500L, id)
    store.deleteTopic(1L, 500L)
    store.pcSectionsForgotten(listOf(id))

    store.reforgetPcSection(id)
    store.reforgetPcSection(id)
    assertEquals(listOf(id), store.forgottenPcSections())
    assertTrue(store.pcSections().isEmpty())

    store.pcSectionsForgotten(listOf(id))
    assertTrue(store.forgottenPcSections().isEmpty())
  }

  @Test fun ensurePcSectionIsStableAndPcSectionsAreNewestFirst() {
    val store = ChatHistoryStore(openDb())
    val first = store.ensurePcSection(1L, 100L, hex32(1))
    val second = store.ensurePcSection(1L, 100L, hex32(2))
    assertEquals(first, second)
    assertEquals(first, store.pcSection(1L, 100L))
    assertNull(store.pcSection(1L, 200L))

    for (i in 2..60) {
      store.ensurePcSection(1L, i * 100L, hex32(i))
    }
    val list = store.pcSections()
    assertEquals(60, list.size)
    assertEquals(hex32(60), list.first().sectionId)
    assertEquals(hex32(1), list.last().sectionId)
  }

  @Test fun applyPcTurnAppliedTwiceAddsOneTurnUpdatesCursorAndTracksLastDoneTaskId() {
    val store = ChatHistoryStore(openDb())
    val secId = hex32(1)
    seedTopicTurn(store, sessionId = 1L, topicId = 500L)
    store.ensurePcSection(1L, 500L, secId)

    val t1 = turn(seq = 5L, taskId = "task-5", fromPc = false, state = A2aTaskState.DONE)
    val applied1 = assertNotNull(store.applyPcTurn(secId, t1, atMs = 2_000L))
    assertEquals(1L, applied1.sessionId)
    assertEquals(500L, applied1.topicId)
    assertEquals("", applied1.answer.question)
    assertEquals(PcTaskFollow.message(t1), applied1.answer.text)
    assertEquals(ChatAnswerSource.PC, applied1.answer.source)
    assertNotNull(applied1.answer.turnId)

    // Reapplying same or older seq adds nothing and returns null
    assertNull(store.applyPcTurn(secId, t1, atMs = 2_100L))
    assertNull(store.applyPcTurn(secId, t1.copy(seq = 4L), atMs = 2_200L))
    assertEquals(2, store.answers(1L, topicId = 500L).size)
    assertEquals(5L, store.pcSection(1L, 500L)?.lastSeq)
    assertEquals("task-5", store.pcSection(1L, 500L)?.lastTaskId)

    // Failed turn advances seq but preserves last DONE taskId
    val t2 = turn(seq = 6L, taskId = "task-6", fromPc = false, state = A2aTaskState.FAILED, resultText = null, errorMessage = "ล้มเหลว")
    assertNotNull(store.applyPcTurn(secId, t2, atMs = 3_000L))
    assertEquals(6L, store.pcSection(1L, 500L)?.lastSeq)
    assertEquals("task-5", store.pcSection(1L, 500L)?.lastTaskId)

    // Unknown section returns null
    assertNull(store.applyPcTurn(hex32(999), turn(seq = 1L), atMs = 3_000L))
  }

  @Test fun anOldTopicIsStillKnownWhenManyAreNewer() {
    val store = ChatHistoryStore(openDb())
    for (i in 1..60) store.ensurePcSection(1L, i.toLong(), hex32(i))
    assertEquals(60, store.pcSections().size)
    assertTrue(store.hasPcSection(hex32(1)))
    store.deleteTopic(1L, 1L)
    assertTrue(!store.hasPcSection(hex32(1)))
  }

  @Test fun fromPcTurnKeepsPromptAsQuestion() {
    val store = ChatHistoryStore(openDb())
    val secId = hex32(7)
    seedTopicTurn(store, sessionId = 1L, topicId = 700L)
    store.ensurePcSection(1L, 700L, secId)

    val t = turn(seq = 10L, fromPc = true, prompt = "ช่วยเช็กไฟล์บนคอมที", resultText = "เช็กแล้ว")
    val applied = assertNotNull(store.applyPcTurn(secId, t, atMs = 4_000L))
    assertEquals("@pc ช่วยเช็กไฟล์บนคอมที", applied.answer.question)

    val saved = store.answers(1L, topicId = 700L).last()
    assertEquals("@pc ช่วยเช็กไฟล์บนคอมที", saved.question)
    assertEquals(applied.answer.turnId, saved.turnId)
    assertEquals(ChatAnswerSource.PC, saved.source)
  }

  @Test fun deletedTopicAndDeletedTurnsNeverComeBack() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val secDeleted = hex32(1)
    seedTopicTurn(store, sessionId = 1L, topicId = 100L)
    seedTopicTurn(store, sessionId = 1L, topicId = 200L)
    store.ensurePcSection(1L, 100L, secDeleted)

    store.deleteTopic(1L, 100L)
    assertNull(store.pcSection(1L, 100L))
    assertEquals(listOf(secDeleted), store.forgottenPcSections())
    assertNull(store.applyPcTurn(secDeleted, turn(seq = 1L), atMs = 5_000L))
    assertTrue(store.answers(1L, topicId = 100L).isEmpty())

    // Even if forgotten=0, a topic with no turns moves only the cursor and does not resurrect the chat
    val secNoTurns = hex32(2)
    store.ensurePcSection(99L, 300L, secNoTurns)
    assertNull(store.applyPcTurn(secNoTurns, turn(seq = 8L), atMs = 5_000L))
    assertEquals(8L, store.pcSection(99L, 300L)?.lastSeq)
    assertTrue(store.answers(99L).isEmpty())
    assertTrue(store.sessions().none { it.id == 99L })
  }

  @Test fun deleteFolderPurgeClearAndForgetLifecycle() {
    val store = ChatHistoryStore(openDb())
    val now = 100 * ChatHistoryStore.RETENTION_MS
    val expired = now - ChatHistoryStore.RETENTION_MS - 1L

    seedTopicTurn(store, sessionId = 10L, topicId = 1L, atMs = now)
    seedTopicTurn(store, sessionId = 11L, topicId = 1L, atMs = now, folderId = "work")
    seedTopicTurn(store, sessionId = 12L, topicId = 1L, atMs = expired)
    val sPurge = store.ensurePcSection(12L, 1L, hex32(12)).sectionId // before the next append, which purges too
    seedTopicTurn(store, sessionId = 13L, topicId = 1L, atMs = now)

    val sDel = store.ensurePcSection(10L, 1L, hex32(10)).sectionId
    val sFolder = store.ensurePcSection(11L, 1L, hex32(11)).sectionId
    val sKeep = store.ensurePcSection(13L, 1L, hex32(13)).sectionId

    store.delete(10L)
    store.deleteFolder("work")
    store.purge(now)

    assertEquals(listOf(sKeep), store.pcSections().map { it.sectionId })
    assertEquals(setOf(sDel, sFolder, sPurge), store.forgottenPcSections().toSet())

    store.pcSectionsForgotten(listOf(sDel, sFolder))
    assertEquals(listOf(sPurge), store.forgottenPcSections())

    store.clear()
    assertEquals(setOf(sPurge, sKeep), store.forgottenPcSections().toSet())
    assertTrue(store.pcSections().isEmpty())

    store.clearPcSections()
    assertTrue(store.forgottenPcSections().isEmpty())
  }

  @Test fun upgradesLegacyDatabaseCreatedWithoutPcSectionsTable() {
    val db = openDb()
    db.execSQL(
      "CREATE TABLE chat_sessions(id INTEGER PRIMARY KEY, title TEXT NOT NULL, last_at_ms INTEGER NOT NULL, pinned INTEGER NOT NULL DEFAULT 0, folder_id TEXT NOT NULL DEFAULT '${AgentStore.DIARY}')",
    )
    db.execSQL(
      "CREATE TABLE chat_turns(id INTEGER PRIMARY KEY AUTOINCREMENT, session_id INTEGER NOT NULL, at_ms INTEGER NOT NULL, question TEXT NOT NULL, answer TEXT NOT NULL, source TEXT NOT NULL, stopped INTEGER NOT NULL DEFAULT 0, topic_id INTEGER NOT NULL DEFAULT 0)",
    )
    db.execSQL(
      "CREATE TABLE chat_citations(turn_id INTEGER NOT NULL, position INTEGER NOT NULL, label TEXT NOT NULL, day TEXT, text TEXT NOT NULL, at_ms INTEGER NOT NULL, level TEXT NOT NULL, grp TEXT NOT NULL, mem_id TEXT NOT NULL)",
    )
    db.execSQL(
      "CREATE TABLE chat_turn_refs(turn_id INTEGER NOT NULL, position INTEGER NOT NULL, kind TEXT NOT NULL, ref_id TEXT NOT NULL, label TEXT NOT NULL, summary TEXT NOT NULL, day TEXT)",
    )
    db.execSQL("INSERT INTO chat_sessions(id, title, last_at_ms, pinned, folder_id) VALUES(1, 'แชทเดิม', 1000, 1, '${AgentStore.DIARY}')")
    db.execSQL("INSERT INTO chat_turns(session_id, at_ms, question, answer, source, stopped, topic_id) VALUES(1, 1000, 'ถาม', 'ตอบ', 'GENERAL', 0, 50)")

    val upgraded = ChatHistoryStore(db)
    val secId = hex32(42)
    val ensured = upgraded.ensurePcSection(1L, 50L, secId)
    assertEquals(secId, ensured.sectionId)
    val applied = assertNotNull(upgraded.applyPcTurn(secId, turn(seq = 1L, resultText = "พร้อม"), atMs = 2_000L))
    assertEquals(2, upgraded.answers(1L, topicId = 50L).size)
    assertEquals(applied.answer.turnId, upgraded.answers(1L, topicId = 50L).last().turnId)
  }
}
