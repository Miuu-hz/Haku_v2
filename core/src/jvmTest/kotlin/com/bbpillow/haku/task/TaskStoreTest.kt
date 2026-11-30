package com.bbpillow.haku.task

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TaskStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  @Test fun roundTripWithNullAndNonNullDueAndDone() {
    val store = TaskStore(openDb())
    val task1 = TaskRecord(
      id = "t1",
      title = "Submit monthly report",
      dueUtcMs = null,
      important = false,
      createdUtcMs = 1700000000000L,
      doneUtcMs = null,
    )
    val task2 = TaskRecord(
      id = "t2",
      title = "Pay utility bill",
      dueUtcMs = 1700086400000L,
      important = true,
      createdUtcMs = 1700000001000L,
      doneUtcMs = 1700050000000L,
    )

    store.put(task1)
    store.put(task2)

    val loaded1 = store.find("t1")
    val loaded2 = store.find("t2")

    assertEquals(task1, loaded1)
    assertEquals(task2, loaded2)

    val all = store.all()
    assertEquals(listOf(task1, task2), all)
  }

  @Test fun putReplacesById() {
    val store = TaskStore(openDb())
    val original = TaskRecord(
      id = "t1",
      title = "Original title",
      dueUtcMs = 1000L,
      important = false,
      createdUtcMs = 500L,
    )
    store.put(original)
    assertEquals(original, store.find("t1"))

    val updated = TaskRecord(
      id = "t1",
      title = "Updated title",
      dueUtcMs = 2000L,
      important = true,
      createdUtcMs = 500L,
      doneUtcMs = 1500L,
    )
    store.put(updated)

    assertEquals(updated, store.find("t1"))
    assertEquals(listOf(updated), store.all())
  }

  @Test fun delete() {
    val store = TaskStore(openDb())
    val task1 = TaskRecord("t1", "Item 1", null, false, 100L)
    val task2 = TaskRecord("t2", "Item 2", null, false, 200L)
    store.put(task1)
    store.put(task2)

    store.delete("t1")
    assertNull(store.find("t1"))
    assertEquals(task2, store.find("t2"))
    assertEquals(listOf(task2), store.all())
  }

  @Test fun deleteDoneBeforeKeepsOpenTasksAndNewerDoneTasksAndReturnsCount() {
    val store = TaskStore(openDb())
    val cutoff = 2000L

    val openTask1 = TaskRecord("open1", "Open with due", dueUtcMs = 1000L, important = false, createdUtcMs = 100L, doneUtcMs = null)
    val openTask2 = TaskRecord("open2", "Open without due", dueUtcMs = null, important = true, createdUtcMs = 150L, doneUtcMs = null)
    val oldDone1 = TaskRecord("done1", "Done long ago", dueUtcMs = 500L, important = false, createdUtcMs = 200L, doneUtcMs = 1000L)
    val oldDone2 = TaskRecord("done2", "Done just before cutoff", dueUtcMs = 800L, important = false, createdUtcMs = 300L, doneUtcMs = 1999L)
    val boundaryDone = TaskRecord("done3", "Done exactly at cutoff", dueUtcMs = 1500L, important = false, createdUtcMs = 400L, doneUtcMs = 2000L)
    val newerDone = TaskRecord("done4", "Done after cutoff", dueUtcMs = 2500L, important = true, createdUtcMs = 500L, doneUtcMs = 2001L)

    listOf(openTask1, openTask2, oldDone1, oldDone2, boundaryDone, newerDone).forEach(store::put)

    val removedCount = store.deleteDoneBefore(cutoff)
    assertEquals(2, removedCount)

    assertNotNull(store.find("open1"))
    assertNotNull(store.find("open2"))
    assertNull(store.find("done1"))
    assertNull(store.find("done2"))
    assertNotNull(store.find("done3"))
    assertNotNull(store.find("done4"))

    val remaining = store.all()
    assertEquals(listOf(openTask1, openTask2, boundaryDone, newerDone), remaining)
  }

  @Test fun clear() {
    val store = TaskStore(openDb())
    store.put(TaskRecord("t1", "Item 1", null, false, 100L))
    store.put(TaskRecord("t2", "Item 2", null, true, 200L))
    store.putProposal(TaskProposalRecord("p1", "กาแฟ", "ซื้อเมล็ดกาแฟ", "น้องบี", "Messages", 300L))

    store.clear()
    assertTrue(store.all().isEmpty())
    assertNull(store.find("t1"))
    assertNull(store.find("t2"))
    assertTrue(store.proposals().isEmpty())
    assertNull(store.findProposal("p1"))
  }

  @Test fun migratesLegacySixColumnTableAndRoundTripsNewFields() {
    val db = openDb()
    db.execSQL(
      "CREATE TABLE tasks(" +
        "id TEXT PRIMARY KEY, " +
        "title TEXT NOT NULL, " +
        "due_ms INTEGER, " +
        "important INTEGER NOT NULL, " +
        "created_ms INTEGER NOT NULL, " +
        "done_ms INTEGER)",
    )
    db.execSQL(
      "INSERT INTO tasks(id, title, due_ms, important, created_ms, done_ms) " +
        "VALUES('legacy-open', 'งานค้างเดิม', 1700100000000, 1, 1700000000000, NULL)",
    )
    db.execSQL(
      "INSERT INTO tasks(id, title, due_ms, important, created_ms, done_ms) " +
        "VALUES('legacy-done', 'งานเสร็จเดิม', NULL, 0, 1700000001000, 1700050000000)",
    )

    val store = TaskStore(db)
    val open = store.find("legacy-open")
    val done = store.find("legacy-done")
    assertNotNull(open)
    assertNotNull(done)

    assertEquals("งานค้างเดิม", open.title)
    assertEquals(1700100000000L, open.dueUtcMs)
    assertTrue(open.important)
    assertEquals(1700000000000L, open.createdUtcMs)
    assertNull(open.doneUtcMs)
    assertEquals(TaskStatus.NOT_STARTED, open.status)
    assertEquals(false, open.hasDueTime)
    assertNull(open.reminderUtcMs)
    assertNull(open.assigneeName)
    assertNull(open.assigneePhone)
    assertNull(open.code)
    assertNull(open.sentChannel)
    assertNull(open.sentAppPackage)
    assertNull(open.sentUtcMs)
    assertNull(open.replyText)
    assertNull(open.replyUtcMs)
    assertNull(open.replyApp)
    assertNull(open.remindedBeforeDay)
    assertNull(open.remindedDueDay)
    assertNull(open.remindedCustomUtcMs)

    assertEquals("งานเสร็จเดิม", done.title)
    assertEquals(1700050000000L, done.doneUtcMs)
    assertEquals(TaskStatus.DONE, done.status)
    assertEquals(false, done.hasDueTime)
    assertNull(done.assigneeName)

    val updated = open.copy(
      status = TaskStatus.ACCEPTED,
      hasDueTime = true,
      reminderUtcMs = 1700090000000L,
      assigneeName = "น้องซี",
      assigneePhone = "+66812345678",
      code = "H7K2",
      sentChannel = "SMS/RCS",
      sentAppPackage = "messages",
      sentUtcMs = 1700010000000L,
      replyText = "รับทราบ เดี๋ยวส่งให้ค่ะ",
      replyUtcMs = 1700020000000L,
      replyApp = "Google Messages",
      remindedBeforeDay = "2026-11-19",
      remindedDueDay = "2026-11-20",
      remindedCustomUtcMs = 1700090000000L,
    )
    store.put(updated)
    assertEquals(updated, store.find("legacy-open"))
  }

  @Test fun deleteDoneBeforeDeletesOldDoneTasksWithStoredReplies() {
    val store = TaskStore(openDb())
    val now = 1_800_000_000_000L
    val thirtyDaysAgo = now - TaskRules.KEEP_DONE_MS
    val oldDone = TaskRecord(
      id = "old-done",
      title = "งานเก่า",
      dueUtcMs = null,
      important = false,
      createdUtcMs = thirtyDaysAgo - 10_000L,
      doneUtcMs = thirtyDaysAgo - 1L,
      status = TaskStatus.DONE,
      assigneeName = "น้องบี",
      code = "B2C3",
      replyText = "ข้อความตอบกลับเก่า",
      replyUtcMs = thirtyDaysAgo - 5_000L,
      replyApp = "LINE",
    )
    val recentDone = oldDone.copy(
      id = "recent-done",
      doneUtcMs = thirtyDaysAgo + 1L,
      replyText = "ข้อความตอบกลับใหม่",
    )
    store.put(oldDone)
    store.put(recentDone)

    val removed = store.deleteDoneBefore(thirtyDaysAgo)
    assertEquals(1, removed)
    assertNull(store.find("old-done"))
    assertNotNull(store.find("recent-done"))
  }

  @Test fun proposalsCapAtTwentyNewestAndDeleteCleanly() {
    val store = TaskStore(openDb())
    for (i in 1..25) {
      store.putProposal(
        TaskProposalRecord(
          id = "p-$i",
          tag = "tag$i",
          title = "งาน $i",
          sender = "ผู้ส่ง $i",
          appName = "Google Messages",
          createdUtcMs = 1000L + i,
        ),
      )
    }
    val all = store.proposals()
    assertEquals(TaskStore.MAX_PROPOSALS, all.size)
    assertEquals("p-25", all.first().id)
    assertEquals("p-6", all.last().id)
    assertNull(store.findProposal("p-1"))

    store.deleteProposal("p-25")
    assertNull(store.findProposal("p-25"))
    assertEquals(TaskStore.MAX_PROPOSALS - 1, store.proposals().size)
  }

  @Test fun reopenTaskStoreIsIdempotentAndPreservesAllRows() {
    val db = openDb()
    val first = TaskStore(db)
    val task = TaskRecord(
      id = "idem-1",
      title = "งานที่ต้องคงอยู่",
      dueUtcMs = 1700100000000L,
      important = true,
      createdUtcMs = 1700000000000L,
      status = TaskStatus.WAITING_REPLY,
      assigneeName = "น้องซี",
      code = "H7K2",
    )
    first.put(task)

    val reopened = TaskStore(db)
    assertEquals(task, reopened.find("idem-1"))
    assertEquals(listOf(task), reopened.all())
  }

  @Test fun mapRowNormalizesOpenDoneAndUnknownStatuses() {
    val db = openDb()
    val store = TaskStore(db)
    db.execSQL(
      "INSERT INTO tasks(id, title, due_ms, important, created_ms, done_ms, status) " +
        "VALUES('bad-done', 'Open with DONE status', NULL, 0, 1000, NULL, 'DONE')",
    )
    db.execSQL(
      "INSERT INTO tasks(id, title, due_ms, important, created_ms, done_ms, status) " +
        "VALUES('bad-unknown', 'Open with bogus status', NULL, 0, 2000, NULL, 'BOGUS_UNKNOWN')",
    )

    val row1 = store.find("bad-done")
    val row2 = store.find("bad-unknown")
    assertNotNull(row1)
    assertNotNull(row2)
    assertNull(row1.doneUtcMs)
    assertEquals(TaskStatus.NOT_STARTED, row1.status)
    assertNull(row2.doneUtcMs)
    assertEquals(TaskStatus.NOT_STARTED, row2.status)
  }

  @Test fun putProposalNormalizesTagCaseForUniqueness() {
    val store = TaskStore(openDb())
    store.putProposal(TaskProposalRecord("p-lower", "h7k2", "งานแรก", "ผู้ส่ง 1", "Google Messages", 1000L))
    store.putProposal(TaskProposalRecord("p-upper", "H7K2", "งานที่สอง", "ผู้ส่ง 2", "Google Messages", 2000L))

    val proposals = store.proposals()
    assertEquals(1, proposals.size)
    assertEquals("p-upper", proposals.single().id)
    assertEquals("H7K2", proposals.single().tag)
    assertEquals("งานที่สอง", proposals.single().title)
  }

  @Test fun acceptProposalWritesTaskAndDeletesProposalAtomically() {
    val store = TaskStore(openDb())
    store.putProposal(TaskProposalRecord("p-acc", "M9P4", "ฝากส่งเอกสาร", "พี่เอก", "Google Messages", 1000L))
    val task = TaskRecord(
      id = "t-acc",
      title = "ฝากส่งเอกสาร",
      dueUtcMs = null,
      important = false,
      createdUtcMs = 2000L,
      code = "M9P4",
    )

    store.acceptProposal("p-acc", task)
    assertNull(store.findProposal("p-acc"))
    assertTrue(store.proposals().isEmpty())
    assertEquals(task, store.find("t-acc"))
  }
}
