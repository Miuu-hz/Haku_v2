package com.bbpillow.haku.surface.chat

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.thinking.prep.PrepSourceKind
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ChatTopicsTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  private fun count(db: SQLiteConnection, table: String): Long =
    db.prepare("SELECT count(*) FROM $table").use { it.step(); it.getLong(0) }

  @Test fun aConfirmedToolResultReplacesTheSavedAnswerAndBlankTextDoesNot() {
    val store = ChatHistoryStore(openDb())
    val main = ChatHistoryStore.MAIN_SESSION_ID
    val id = store.append(main, 1_000L, ChatAnswerOutput("@ERP ยอดขาย", "ดูรายละเอียดในการ์ด", emptyList(), ChatAnswerSource.MODEL), topicId = 1_000L)
    assertEquals("ยอดขาย", store.topics(main).single().title)
    store.setAnswerText(id, "48,200 บาท")
    store.setAnswerText(id, " ")
    assertEquals(listOf("48,200 บาท"), store.answers(main, topicId = 1_000L).map { it.text })
  }

  @Test fun twoTopicsKeepTurnsApartAndOrderByLastActivity() {
    val store = ChatHistoryStore(openDb())
    val main = ChatHistoryStore.MAIN_SESSION_ID
    store.append(main, 1_000L, ChatAnswerOutput("เรื่องหนึ่ง", "ตอบ 1", emptyList(), ChatAnswerSource.GENERAL), topicId = 1_000L)
    store.append(main, 2_000L, ChatAnswerOutput("เรื่องสอง", "ตอบ 2", emptyList(), ChatAnswerSource.MODEL), topicId = 2_000L)
    store.append(main, 2_500L, ChatAnswerOutput("ต่อเรื่องสอง", "ตอบ 2.1", emptyList(), ChatAnswerSource.RETRIEVAL), topicId = 2_000L)

    val t1 = store.answers(main, topicId = 1_000L)
    val t2 = store.answers(main, topicId = 2_000L)
    assertEquals(listOf("เรื่องหนึ่ง"), t1.map { it.question })
    assertEquals(listOf(1_000L), t1.map { it.topicId })
    assertEquals(listOf("เรื่องสอง", "ต่อเรื่องสอง"), t2.map { it.question })
    assertEquals(listOf(2_000L, 2_000L), t2.map { it.topicId })
    assertEquals(3, store.answers(main).size)

    val topics = store.topics(main)
    assertEquals(listOf(1_000L, 2_000L), topics.map { it.id })
    assertEquals(listOf(1, 2), topics.map { it.turns })
    assertEquals(listOf(1_000L, 2_500L), topics.map { it.lastAtMs })
    assertEquals(listOf(ChatAnswerSource.GENERAL, ChatAnswerSource.RETRIEVAL), topics.map { it.lastSource })
    assertFalse(topics.any { it.hakuFirst })
  }

  @Test fun continuingOlderTopicMovesItLast() {
    val store = ChatHistoryStore(openDb())
    val main = ChatHistoryStore.MAIN_SESSION_ID
    store.append(main, 1_000L, ChatAnswerOutput("เรื่องเก่า", "ตอบ 1", emptyList(), ChatAnswerSource.GENERAL), topicId = 1_000L)
    store.append(main, 2_000L, ChatAnswerOutput("เรื่องใหม่", "ตอบ 2", emptyList(), ChatAnswerSource.GENERAL), topicId = 2_000L)

    store.append(main, 3_000L, ChatAnswerOutput("กลับมาเรื่องเก่า", "ตอบ 1.1", emptyList(), ChatAnswerSource.MODEL), topicId = 1_000L)

    val topics = store.topics(main)
    assertEquals(listOf(2_000L, 1_000L), topics.map { it.id })
    assertEquals(2, topics.last().turns)
    assertEquals(3_000L, topics.last().lastAtMs)
    assertEquals(ChatAnswerSource.MODEL, topics.last().lastSource)
    assertEquals("เรื่องเก่า", topics.last().title)
  }

  @Test fun hakuSpeakingFirstTopicAndTitle() {
    val store = ChatHistoryStore(openDb())
    val main = ChatHistoryStore.MAIN_SESSION_ID
    store.appendProactive(
      atMs = 5_000L,
      answer = ChatAnswerOutput("", "\n## **สรุปเช้านี้**\nมีประชุมตอน 10:00", emptyList(), ChatAnswerSource.RETRIEVAL),
      refs = emptyList(),
    )
    // A user follow-up inside the same proactive topic keeps hakuFirst and the proactive title.
    store.append(main, 5_500L, ChatAnswerOutput("ขอดูรายละเอียด", "รายละเอียดครับ", emptyList(), ChatAnswerSource.MODEL), topicId = 5_000L)

    val topic = store.topics(main).single()
    assertEquals(5_000L, topic.id)
    assertTrue(topic.hakuFirst)
    assertEquals("Haku ทัก · สรุปเช้านี้", topic.title)
    assertEquals(2, topic.turns)
    assertEquals(ChatAnswerSource.MODEL, topic.lastSource)

    // PC turn with blank question is not hakuFirst and uses the first non-blank answer line without "**".
    store.append(main, 6_000L, ChatAnswerOutput("", "**ผลจากคอม**\nเสร็จแล้ว", emptyList(), ChatAnswerSource.PC), topicId = 6_000L)
    val pcTopic = store.topics(main).last()
    assertFalse(pcTopic.hakuFirst)
    assertEquals("ผลจากคอม", pcTopic.title)
  }

  @Test fun pcCommandPrefixIsStrippedFromTopicTitle() {
    val store = ChatHistoryStore(openDb())
    val main = ChatHistoryStore.MAIN_SESSION_ID
    store.append(main, 1_000L, ChatAnswerOutput("@pc   สรุปรายงานประชุม\nรายละเอียดเพิ่มเติม", "กำลังทำให้ครับ", emptyList(), ChatAnswerSource.PC), topicId = 1_000L)

    val topic = store.topics(main).single()
    assertEquals("สรุปรายงานประชุม", topic.title)
    assertFalse(topic.hakuFirst)
  }

  @Test fun oldDatabaseWithoutTopicIdMigratesToTopicZeroWithOldTopicTitle() {
    val db = openDb()
    db.execSQL(
      "CREATE TABLE chat_sessions(" +
        "id INTEGER PRIMARY KEY, " +
        "title TEXT NOT NULL, " +
        "last_at_ms INTEGER NOT NULL, " +
        "pinned INTEGER NOT NULL DEFAULT 0)",
    )
    db.execSQL(
      "CREATE TABLE chat_turns(" +
        "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
        "session_id INTEGER NOT NULL, " +
        "at_ms INTEGER NOT NULL, " +
        "question TEXT NOT NULL, " +
        "answer TEXT NOT NULL, " +
        "source TEXT NOT NULL, " +
        "stopped INTEGER NOT NULL DEFAULT 0)",
    )
    db.execSQL("INSERT INTO chat_sessions(id, title, last_at_ms, pinned) VALUES(1, 'แชทกับ Haku', 1500, 1)")
    db.execSQL("INSERT INTO chat_turns(session_id, at_ms, question, answer, source) VALUES(1, 1000, 'คำถามเก่า', 'คำตอบเก่า', 'GENERAL')")
    db.execSQL("INSERT INTO chat_turns(session_id, at_ms, question, answer, source) VALUES(1, 1500, 'คำถามไม่รู้จัก source', 'คำตอบ', 'FUTURE_SOURCE')")

    val store = ChatHistoryStore(db)
    val answers = store.answers(ChatHistoryStore.MAIN_SESSION_ID)
    assertEquals(1, answers.size)
    assertEquals(0L, answers.single().topicId)

    val topic = store.topics(ChatHistoryStore.MAIN_SESSION_ID).single()
    assertEquals(0L, topic.id)
    assertEquals(ChatHistoryStore.OLD_TOPIC_TITLE, topic.title)
    assertEquals(2, topic.turns)
    assertEquals(1500L, topic.lastAtMs)
    assertEquals(ChatAnswerSource.GENERAL, topic.lastSource)
  }

  @Test fun deleteTopicKeepsOtherTopicWithCitationsAndDeletesSessionWhenLast() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val main = ChatHistoryStore.MAIN_SESSION_ID
    val cite1 = ChatCitation("ไดอารี", "2026-11-01", "บันทึก 1", 100L, MemoryRef(MemoryLevel.DAILY, "2026-11-01", "m1"))
    val cite2 = ChatCitation("ไดอารี", "2026-11-02", "บันทึก 2", 200L, MemoryRef(MemoryLevel.DAILY, "2026-11-02", "m2"))

    val refTurn = store.appendProactive(
      atMs = 1_000L,
      answer = ChatAnswerOutput("", "ทักเรื่อง 1", listOf(cite1), ChatAnswerSource.RETRIEVAL),
      refs = listOf(TurnSourceRef(PrepSourceKind.TASK, "t1", "งาน", "ส่งงาน")),
    )
    store.append(main, 2_000L, ChatAnswerOutput("เรื่อง 2", "ตอบเรื่อง 2", listOf(cite2), ChatAnswerSource.MODEL), topicId = 2_000L)

    store.deleteTopic(main, 1_000L)
    assertTrue(store.refsForTurn(refTurn).isEmpty())
    assertTrue(store.answers(main, topicId = 1_000L).isEmpty())
    assertEquals(1L, count(db, "chat_sessions"))
    assertEquals(1L, count(db, "chat_turns"))
    assertEquals(1L, count(db, "chat_citations"))

    val remaining = store.answers(main)
    assertEquals(1, remaining.size)
    assertEquals(2_000L, remaining.single().topicId)
    assertEquals(listOf(cite2), remaining.single().citations)

    store.deleteTopic(main, 2_000L)
    assertTrue(store.sessions().isEmpty())
    assertTrue(store.topics(main).isEmpty())
    assertEquals(0L, count(db, "chat_sessions"))
    assertEquals(0L, count(db, "chat_turns"))
    assertEquals(0L, count(db, "chat_citations"))
  }

  @Test fun threadIdsDifferBetweenTwoTopics() {
    val base = ChatSessionState(ChatHistoryStore.MAIN_SESSION_ID)
    val topic1 = base.newTopic(nowMs = 1_000L)
    val topic2 = topic1.newTopic(nowMs = 2_000L)

    assertEquals(ChatHistoryStore.MAIN_SESSION_ID, base.threadKey)
    assertEquals(1_000L, topic1.threadKey)
    assertEquals(2_000L, topic2.threadKey)
    assertFalse(base.readOnly)
    assertTrue(base.copy(readOnly = true).readOnly)
    assertNotEquals(base.thread("sys").id, topic1.thread("sys").id)
    assertNotEquals(topic1.thread("sys").id, topic2.thread("sys").id)
  }
}
