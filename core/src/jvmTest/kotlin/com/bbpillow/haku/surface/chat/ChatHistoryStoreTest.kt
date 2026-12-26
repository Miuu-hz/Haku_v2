package com.bbpillow.haku.surface.chat

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.bbpillow.haku.agent.AgentStore
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.thinking.ChatExchange
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatHistoryStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  private fun count(db: SQLiteConnection, table: String): Long =
    db.prepare("SELECT count(*) FROM $table").use { it.step(); it.getLong(0) }

  @Test fun appendThenAnswersRoundTripsAllFieldsAndCitationsInOrderWithNullDay() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val answer = ChatAnswerOutput(
      question = "เมื่อวานไปไหนมา",
      text = "ไปสยามมาครับ",
      citations = listOf(
        ChatCitation("ไดอารี", "2026-11-03", "10:00 ไปสยาม", 1700000000000L, MemoryRef(MemoryLevel.DAILY, "2026-11-03", "m1")),
        ChatCitation("ความจำ", null, "ชอบไปสยาม", 1690000000000L, MemoryRef(MemoryLevel.CORE, "places", "m2")),
      ),
      source = ChatAnswerSource.MODEL,
      stopped = true,
    )
    store.append(sessionId = 1L, atMs = 1000L, answer = answer)

    val restored = store.answers(1L)
    assertEquals(1, restored.size)
    val actual = restored.single()
    assertEquals("เมื่อวานไปไหนมา", actual.question)
    assertEquals("ไปสยามมาครับ", actual.text)
    assertEquals(ChatAnswerSource.MODEL, actual.source)
    assertTrue(actual.stopped)
    assertEquals(2, actual.citations.size)

    assertEquals("ไดอารี", actual.citations[0].label)
    assertEquals("2026-11-03", actual.citations[0].day)
    assertEquals("10:00 ไปสยาม", actual.citations[0].text)
    assertEquals(1700000000000L, actual.citations[0].atEpochMs)
    assertEquals(MemoryRef(MemoryLevel.DAILY, "2026-11-03", "m1"), actual.citations[0].source)

    assertEquals("ความจำ", actual.citations[1].label)
    assertEquals(null, actual.citations[1].day)
    assertEquals("ชอบไปสยาม", actual.citations[1].text)
    assertEquals(1690000000000L, actual.citations[1].atEpochMs)
    assertEquals(MemoryRef(MemoryLevel.CORE, "places", "m2"), actual.citations[1].source)
  }

  @Test fun secondAnswerKeepsTitleAndMovesLastAtMs() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val ans1 = ChatAnswerOutput("คำถามแรก", "ตอบ 1", emptyList(), ChatAnswerSource.GENERAL)
    val ans2 = ChatAnswerOutput("คำถามที่สอง", "ตอบ 2", emptyList(), ChatAnswerSource.GENERAL)
    store.append(11L, 1000L, ans1)
    store.append(11L, 2500L, ans2)

    val session = store.sessions().single()
    assertEquals(11L, session.id)
    assertEquals("คำถามแรก", session.title)
    assertEquals(2500L, session.lastAtMs)
    assertEquals(2, session.turns)
  }

  @Test fun blankTextIsNotSaved() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val blank = ChatAnswerOutput("คำถาม", "   ", emptyList(), ChatAnswerSource.GENERAL)
    store.append(1L, 1000L, blank)

    assertTrue(store.sessions().isEmpty())
    assertTrue(store.answers(1L).isEmpty())
    assertEquals(0L, count(db, "chat_sessions"))
    assertEquals(0L, count(db, "chat_turns"))
  }

  @Test fun sessionsNewestFirstWithRightTurnCount() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val ans = ChatAnswerOutput("Q", "A", emptyList(), ChatAnswerSource.GENERAL)
    store.append(1L, 1000L, ans)
    store.append(2L, 2000L, ans)
    store.append(2L, 3500L, ans)
    store.append(3L, 2500L, ans)

    val sessions = store.sessions()
    assertEquals(listOf(2L, 3L, 1L), sessions.map { it.id })
    assertEquals(listOf(2, 1, 1), sessions.map { it.turns })
    assertEquals(listOf(3500L, 2500L, 1000L), sessions.map { it.lastAtMs })
  }

  @Test fun deleteRemovesTurnsAndCitations() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val ans = ChatAnswerOutput(
      "Q",
      "A",
      listOf(ChatCitation("L", null, "T", 100L, MemoryRef(MemoryLevel.STANDING, "g", "m"))),
      ChatAnswerSource.GENERAL,
    )
    store.append(1L, 1000L, ans)
    assertEquals(1L, count(db, "chat_sessions"))
    assertEquals(1L, count(db, "chat_turns"))
    assertEquals(1L, count(db, "chat_citations"))

    store.delete(1L)
    assertEquals(0L, count(db, "chat_sessions"))
    assertEquals(0L, count(db, "chat_turns"))
    assertEquals(0L, count(db, "chat_citations"))
  }

  @Test fun purgeRemovesUnpinnedPastRetentionKeepsInsideAndKeepsPinned() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val ans = ChatAnswerOutput(
      "Q",
      "A",
      listOf(ChatCitation("L", null, "T", 100L, MemoryRef(MemoryLevel.STANDING, "g", "m"))),
      ChatAnswerSource.GENERAL,
    )
    val now = 100 * ChatHistoryStore.RETENTION_MS

    // Chat 1: unpinned, just past 7 days (lastAtMs < cutoff)
    val past7Days = now - ChatHistoryStore.RETENTION_MS - 1L
    store.append(11L, past7Days, ans)

    // Chat 2: unpinned, just inside 7 days (lastAtMs >= cutoff)
    val inside7Days = now - ChatHistoryStore.RETENTION_MS + 1000L
    store.append(2L, inside7Days, ans)

    // Chat 3: pinned, old (past 7 days)
    val oldPinned = now - ChatHistoryStore.RETENTION_MS - 5000L
    store.append(3L, oldPinned, ans)
    store.setPinned(3L, true)

    val purged = store.purge(now)
    assertEquals(1, purged)

    val remainingIds = store.sessions().map { it.id }.toSet()
    assertFalse(remainingIds.contains(11L))
    assertTrue(remainingIds.contains(2L))
    assertTrue(remainingIds.contains(3L))

    // Verify Chat 1's turns and citations are removed
    assertEquals(2L, count(db, "chat_sessions"))
    assertEquals(2L, count(db, "chat_turns"))
    assertEquals(2L, count(db, "chat_citations"))
  }

  @Test fun appendPurgesOldChats() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val ans = ChatAnswerOutput("Q", "A", emptyList(), ChatAnswerSource.GENERAL)
    val oldMs = 1000L
    store.append(11L, oldMs, ans)
    assertEquals(1, store.sessions().size)

    val newMs = oldMs + ChatHistoryStore.RETENTION_MS + 1000L
    store.append(2L, newMs, ans)

    val remaining = store.sessions().map { it.id }
    assertEquals(listOf(2L), remaining)
  }

  @Test fun setPinnedFalseLetsPurgeTakeIt() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val ans = ChatAnswerOutput("Q", "A", emptyList(), ChatAnswerSource.GENERAL)
    val now = 100 * ChatHistoryStore.RETENTION_MS
    val oldMs = now - ChatHistoryStore.RETENTION_MS - 1L
    store.append(1L, oldMs, ans)
    store.setPinned(1L, true)

    assertEquals(0, store.purge(now))
    assertEquals(1, store.sessions().size)

    store.setPinned(1L, false)
    assertEquals(1, store.purge(now))
    assertTrue(store.sessions().isEmpty())
  }

  @Test fun clearEmptiesAllThreeTables() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val ans = ChatAnswerOutput(
      "Q",
      "A",
      listOf(ChatCitation("L", null, "T", 100L, MemoryRef(MemoryLevel.STANDING, "g", "m"))),
      ChatAnswerSource.GENERAL,
    )
    store.append(1L, 1000L, ans)
    store.append(2L, 2000L, ans)

    store.clear()
    assertEquals(0L, count(db, "chat_sessions"))
    assertEquals(0L, count(db, "chat_turns"))
    assertEquals(0L, count(db, "chat_citations"))
    assertTrue(store.sessions().isEmpty())
  }

  @Test fun toSessionGivesSameStateAsCallingAfterOneByOneWithGeneralExchangesInGeneral() {
    val ans1 = ChatAnswerOutput("Q1", "A1", emptyList(), ChatAnswerSource.GENERAL)
    val ans2 = ChatAnswerOutput("Q2", "A2", emptyList(), ChatAnswerSource.MODEL)
    val ans3 = ChatAnswerOutput("Q3", "A3", emptyList(), ChatAnswerSource.GENERAL)
    val answers = listOf(ans1, ans2, ans3)

    val manualSession = ChatSessionState(42L).after(ans1).after(ans2).after(ans3)
    val session = answers.toSession(42L)

    assertEquals(manualSession, session)
    assertEquals(2, session.turns)
    assertEquals(listOf(ChatExchange("Q1", "A1"), ChatExchange("Q3", "A3")), session.general)
  }

  @Test fun sqlCharactersInQuestionAreStoredAsText() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val sqlInjection = "'; DROP TABLE chat_turns; --"
    val ans = ChatAnswerOutput(sqlInjection, "ปลอดภัยดีครับ", emptyList(), ChatAnswerSource.GENERAL)
    store.append(1L, 1000L, ans)

    val restored = store.answers(1L).single()
    assertEquals(sqlInjection, restored.question)
    assertEquals("ปลอดภัยดีครับ", restored.text)
    assertEquals(1L, count(db, "chat_turns"))
  }

  @Test fun unknownSourceOrMemoryLevelRowIsSkipped() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val ans = ChatAnswerOutput(
      "Q",
      "A",
      listOf(ChatCitation("L", null, "T", 100L, MemoryRef(MemoryLevel.CORE, "g", "m"))),
      ChatAnswerSource.GENERAL,
    )
    store.append(1L, 1000L, ans)

    // Corrupt the citation's level in DB
    db.execSQL("UPDATE chat_citations SET level = 'UNKNOWN_LEVEL'")
    val answerWithSkippedCitation = store.answers(1L).single()
    assertTrue(answerWithSkippedCitation.citations.isEmpty())

    // Corrupt turn source in DB
    db.execSQL("UPDATE chat_turns SET source = 'UNKNOWN_SOURCE'")
    assertTrue(store.answers(1L).isEmpty())
  }

  @Test fun titleIsTruncatedToTitleChars() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val longQuestion = "a".repeat(100)
    store.append(11L, 1000L, ChatAnswerOutput(longQuestion, "A", emptyList(), ChatAnswerSource.GENERAL))
    val session = store.sessions().single()
    assertEquals("a".repeat(ChatHistoryStore.TITLE_CHARS), session.title)
    assertEquals(ChatHistoryStore.TITLE_CHARS, session.title.length)
  }

  @Test fun turnsReturnsOldestFirstWithTimestampsAndEmptyForUnknownSession() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    store.append(1L, 1_000L, ChatAnswerOutput("คำถาม 1", "คำตอบ 1", emptyList(), ChatAnswerSource.GENERAL))
    store.append(1L, 2_500L, ChatAnswerOutput("คำถาม 2", "คำตอบ 2", emptyList(), ChatAnswerSource.MODEL))

    val turns = store.turns(1L)
    assertEquals(
      listOf(
        ChatTurnRecord(1_000L, "คำถาม 1", "คำตอบ 1"),
        ChatTurnRecord(2_500L, "คำถาม 2", "คำตอบ 2"),
      ),
      turns,
    )
    assertTrue(store.turns(999L).isEmpty())
  }

  @Test fun legacyDbMigrationAddsFolderIdAndIndexAndAssignsDiary() {
    val db = openDb()
    db.execSQL(
      "CREATE TABLE chat_sessions(" +
        "id INTEGER PRIMARY KEY, " +
        "title TEXT NOT NULL, " +
        "last_at_ms INTEGER NOT NULL, " +
        "pinned INTEGER NOT NULL DEFAULT 0)",
    )
    db.execSQL("INSERT INTO chat_sessions(id, title, last_at_ms, pinned) VALUES(1, 'แชทเก่า 1', 1000, 0)")
    db.execSQL("INSERT INTO chat_sessions(id, title, last_at_ms, pinned) VALUES(2, 'แชทเก่า 2', 2000, 1)")

    val store = ChatHistoryStore(db)

    val columns = db.prepare("PRAGMA table_info(chat_sessions)").use { st ->
      buildSet { while (st.step()) add(st.getText(1)) }
    }
    assertTrue("folder_id" in columns)

    val indexes = db.prepare("PRAGMA index_list(chat_sessions)").use { st ->
      buildSet { while (st.step()) add(st.getText(1)) }
    }
    assertTrue("idx_chat_sessions_folder_last" in indexes)

    val diarySessions = store.sessions(AgentStore.DIARY)
    assertEquals(listOf(2L, 1L), diarySessions.map { it.id })
    assertTrue(diarySessions.all { it.folderId == AgentStore.DIARY })
    assertTrue(store.sessions(AgentStore.WORK).isEmpty())
  }

  @Test fun migrationIsIdempotentAndPreservesFolderIds() {
    val db = openDb()
    val ans = ChatAnswerOutput("Q", "A", emptyList(), ChatAnswerSource.GENERAL)
    val first = ChatHistoryStore(db)
    first.append(1L, 1000L, ans, folderId = AgentStore.DIARY)
    first.append(2L, 2000L, ans, folderId = AgentStore.WORK)
    first.append(3L, 3000L, ans, folderId = "f1")

    val reopened = ChatHistoryStore(db)
    val byId = reopened.sessions(null).associateBy { it.id }
    assertEquals(AgentStore.DIARY, byId[1L]?.folderId)
    assertEquals(AgentStore.WORK, byId[2L]?.folderId)
    assertEquals("f1", byId[3L]?.folderId)
  }

  @Test fun sessionsFiltersByFolderAndNullReturnsAllNewestFirst() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val ans = ChatAnswerOutput("Q", "A", emptyList(), ChatAnswerSource.GENERAL)
    store.append(1L, 1000L, ans, folderId = AgentStore.DIARY)
    store.append(2L, 3000L, ans, folderId = AgentStore.WORK)
    store.append(3L, 2000L, ans, folderId = "f1")

    val work = store.sessions(AgentStore.WORK)
    assertEquals(listOf(2L), work.map { it.id })
    assertEquals(AgentStore.WORK, work.single().folderId)

    val f1 = store.sessions("f1")
    assertEquals(listOf(3L), f1.map { it.id })
    assertEquals("f1", f1.single().folderId)

    val all = store.sessions(null)
    assertEquals(listOf(2L, 3L, 1L), all.map { it.id })
    assertEquals(listOf(AgentStore.WORK, "f1", AgentStore.DIARY), all.map { it.folderId })
  }

  @Test fun subsequentAppendKeepsOriginalSessionFolder() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    store.append(1L, 1000L, ChatAnswerOutput("Q1", "A1", emptyList(), ChatAnswerSource.GENERAL), folderId = AgentStore.WORK)
    store.append(1L, 2500L, ChatAnswerOutput("Q2", "A2", emptyList(), ChatAnswerSource.GENERAL), folderId = "other")

    assertTrue(store.sessions("other").isEmpty())
    val session = store.sessions(AgentStore.WORK).single()
    assertEquals(AgentStore.WORK, session.folderId)
    assertEquals(2500L, session.lastAtMs)
    assertEquals(2, session.turns)
  }

  @Test fun pinAndDeleteAffectOnlyTargetSessionAcrossFolders() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val ans = ChatAnswerOutput(
      "Q",
      "A",
      listOf(ChatCitation("L", null, "T", 100L, MemoryRef(MemoryLevel.STANDING, "g", "m"))),
      ChatAnswerSource.GENERAL,
    )
    store.append(11L, 1000L, ans, folderId = AgentStore.DIARY)
    store.append(2L, 2000L, ans, folderId = AgentStore.WORK)
    store.append(3L, 3000L, ans, folderId = "f1")

    store.setPinned(2L, true)
    assertFalse(store.sessions(AgentStore.DIARY).single().pinned)
    assertTrue(store.sessions(AgentStore.WORK).single().pinned)
    assertFalse(store.sessions("f1").single().pinned)

    store.delete(2L)
    assertTrue(store.sessions(AgentStore.WORK).isEmpty())
    assertEquals(listOf(11L), store.sessions(AgentStore.DIARY).map { it.id })
    assertEquals(listOf(3L), store.sessions("f1").map { it.id })
    assertEquals(2L, count(db, "chat_turns"))
    assertEquals(2L, count(db, "chat_citations"))
  }

  @Test fun deleteFolderRemovesAllFolderSessionsTurnsCitationsAndLeavesOthers() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val ansWithCitation = ChatAnswerOutput(
      "Q",
      "A",
      listOf(ChatCitation("L", null, "T", 100L, MemoryRef(MemoryLevel.STANDING, "g", "m"))),
      ChatAnswerSource.GENERAL,
    )
    store.append(1L, 1000L, ansWithCitation, folderId = AgentStore.DIARY)
    store.append(2L, 2000L, ansWithCitation, folderId = AgentStore.WORK)
    store.append(3L, 3000L, ansWithCitation, folderId = "f1")
    store.append(4L, 4000L, ansWithCitation, folderId = "f1")
    store.setPinned(4L, true)

    assertEquals(2, store.deleteFolder("f1"))
    assertTrue(store.sessions("f1").isEmpty())
    assertTrue(store.answers(3L).isEmpty())
    assertTrue(store.answers(4L).isEmpty())

    assertEquals(listOf(1L), store.sessions(AgentStore.DIARY).map { it.id })
    assertEquals(listOf(2L), store.sessions(AgentStore.WORK).map { it.id })
    assertEquals(1, store.answers(1L).size)
    assertEquals(1, store.answers(2L).size)
    assertEquals(2L, count(db, "chat_sessions"))
    assertEquals(2L, count(db, "chat_turns"))
    assertEquals(2L, count(db, "chat_citations"))

    assertEquals(0, store.deleteFolder("no-such-folder"))
  }

  @Test fun purgeSpansAllFoldersAndKeepsPinnedInEveryFolder() {
    val db = openDb()
    val store = ChatHistoryStore(db)
    val ans = ChatAnswerOutput(
      "Q",
      "A",
      listOf(ChatCitation("L", null, "T", 100L, MemoryRef(MemoryLevel.STANDING, "g", "m"))),
      ChatAnswerSource.GENERAL,
    )
    val now = 100 * ChatHistoryStore.RETENTION_MS
    val expired = now - ChatHistoryStore.RETENTION_MS - 1L

    store.append(11L, expired, ans, folderId = AgentStore.DIARY)
    store.append(2L, expired, ans, folderId = AgentStore.DIARY)
    store.setPinned(2L, true)

    store.append(3L, expired, ans, folderId = AgentStore.WORK)
    store.append(4L, expired, ans, folderId = AgentStore.WORK)
    store.setPinned(4L, true)

    store.append(5L, expired, ans, folderId = "f1")
    store.append(6L, expired, ans, folderId = "f1")
    store.setPinned(6L, true)

    assertEquals(3, store.purge(now))
    assertEquals(listOf(6L, 4L, 2L), store.sessions(null).map { it.id })
    assertEquals(listOf(2L), store.sessions(AgentStore.DIARY).map { it.id })
    assertEquals(listOf(4L), store.sessions(AgentStore.WORK).map { it.id })
    assertEquals(listOf(6L), store.sessions("f1").map { it.id })
    assertEquals(3L, count(db, "chat_sessions"))
    assertEquals(3L, count(db, "chat_turns"))
    assertEquals(3L, count(db, "chat_citations"))
  }

  @Test
  fun theMainChatIsPinnedAndReadsBackBySourceAndTime() {
    val store = ChatHistoryStore(openDb())
    val main = ChatHistoryStore.MAIN_SESSION_ID
    val day = 86_400_000L
    val now = 100 * day
    fun say(q: String, source: ChatAnswerSource = ChatAnswerSource.GENERAL) = ChatAnswerOutput(q, "ตอบ $q", emptyList(), source)
    store.append(main, now - ChatHistoryStore.RETENTION_MS - day, say("เก่า"))
    store.append(main, now - day, say("ใหม่", ChatAnswerSource.PC))
    val last = store.append(main, now, say("ล่าสุด"))

    assertEquals(listOf("เก่า", "ใหม่", "ล่าสุด"), store.answers(main).map { it.question })
    assertEquals(ChatAnswerSource.PC, store.answers(main)[1].source)
    assertEquals(listOf("ล่าสุด"), store.answers(main, sinceMs = now - 1).map { it.question })
    assertEquals(ChatHistoryStore.MAIN_TITLE, store.sessions().single { it.id == main }.title)
    assertTrue(store.sessions().single { it.id == main }.pinned)
    val (older, newer) = ChatHistoryStore.unseen(setOf(last), store.answers(main))
    assertEquals(listOf("เก่า", "ใหม่"), older.map { it.question })
    assertTrue(newer.isEmpty())
    assertEquals(0, store.purge(now + 2 * ChatHistoryStore.RETENTION_MS))
    assertEquals(3, store.answers(main).size)
    assertEquals(1, store.sessions().size)
  }

  @Test
  fun aNewTopicEmptiesTheModelContextAndResultsFromOutsideNeverEnterIt() {
    val chat = listOf(ChatAnswerOutput("q", "a", emptyList(), ChatAnswerSource.GENERAL)).toSession(ChatHistoryStore.MAIN_SESSION_ID)
    assertEquals(chat, chat.after(ChatAnswerOutput("", "ผลจากคอม", emptyList(), ChatAnswerSource.PC)))
    val fresh = chat.newTopic(nowMs = 5L)
    assertTrue(fresh.general.isEmpty())
    assertEquals(5L, fresh.topicId)
    assertEquals(5L, fresh.threadKey)
    assertTrue(fresh.thread("").toString() != chat.thread("").toString())
  }
}
