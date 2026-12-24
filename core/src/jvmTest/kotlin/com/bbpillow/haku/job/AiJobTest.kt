package com.bbpillow.haku.job

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.bbpillow.haku.network.external.A2aTaskMode
import com.bbpillow.haku.network.external.A2aTaskStartInput
import com.bbpillow.haku.network.external.A2aTaskState
import com.bbpillow.haku.network.external.A2aTaskSummaryRecord
import com.bbpillow.haku.surface.tasks.TasksPresenter
import com.bbpillow.haku.task.TaskRecord
import com.bbpillow.haku.task.TaskStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class AiJobTest {
  private val store = AiJobStore(BundledSQLiteDriver().open(":memory:"))
  private var now = 1_000L
  private var online = true
  private val delivered = mutableListOf<Pair<String, String>>()
  private val deliveredTasks = mutableListOf<String>()
  private var end = A2aTaskState.DONE
  private var starts = 0
  private var canRead = true
  private val sent = mutableListOf<A2aTaskStartInput>()
  private var whileRunning: () -> Unit = {}

  private fun job(id: String, prompt: String = "งาน $id") = AiJobRules.newJob(id, prompt, now++)!!

  private val runner = AiJobRunner(
    pcOnline = { online },
    db = { it(store) },
    memory = { it.categoryIds.joinToString().ifEmpty { null } },
    start = { sent += it; if (it.mode == A2aTaskMode.READ && !canRead) null else { starts++; it.clientTaskId } },
    refresh = { id -> whileRunning(); A2aTaskSummaryRecord(taskId = id, state = end, title = "t", createdAtMs = 0L) },
    resultText = { "ผล $it" },
    deliver = { j, text, taskId -> if (store.find(j.id) != null) { delivered += j.id to text; deliveredTasks += taskId; store.delete(j.id) } },
    clock = { now },
  )

  @Test fun atMostFiveJobsAndEveryFieldSurvivesTheStore() {
    repeat(5) { assertTrue(store.book(job("j$it"))) }
    assertFalse(store.book(job("j5")))
    val changed = store.find("j1")!!.copy(state = AiJobState.WITH_CHAT, pcFailed = true, claimedBy = "c", claimUntilMs = 9L, sourceKey = "k", categoryIds = setOf("c1", "c2"))
    store.update(changed)
    assertEquals(changed, store.find("j1"))
    store.delete("j1")
    store.update(changed)
    assertNull(store.find("j1"), "an update must not bring a cancelled job back")
    assertTrue(store.book(job("j5")))
    assertNull(AiJobRules.newJob("x", "  ", now))
    assertNull(AiJobRules.newJob("x", "a".repeat(AiJobRules.MAX_PROMPT_CHARS + 1), now))
  }

  @Test fun thePcDoesJobsInOrderAndTheResultEndsTheJob() = runBlocking {
    store.book(job("a")); store.book(job("b"))
    whileRunning = { assertEquals(AiJobState.ON_PC, store.all().first().state) }
    assertTrue(runner.runNext()); assertTrue(runner.runNext()); assertFalse(runner.runNext())
    assertEquals(listOf("a" to "ผล a", "b" to "ผล b"), delivered)
    assertEquals(listOf("a", "b"), deliveredTasks) // the fake PC names a task after its clientTaskId
    assertTrue(store.all().isEmpty())
  }

  @Test fun offlineLeavesTheJobAndAFailureLeavesItForAChatOnly() = runBlocking {
    store.book(job("a"))
    online = false
    store.update(store.find("a")!!.copy(state = AiJobState.ON_PC)) // the app was closed while the PC worked
    assertFalse(runner.runNext())
    assertEquals(AiJobState.WAITING, store.find("a")!!.state)
    online = true
    end = A2aTaskState.FAILED
    assertTrue(runner.runNext())
    assertEquals(true to AiJobState.WAITING, store.find("a")!!.let { it.pcFailed to it.state })
    assertFalse(runner.runNext())
    assertEquals(1, starts)
  }

  @Test fun aJobCancelledWhileThePcWorksLeavesNothing() = runBlocking {
    store.book(job("a"))
    whileRunning = { store.delete("a") }
    runner.runNext()
    assertTrue(delivered.isEmpty() && store.all().isEmpty())
  }

  @Test fun thePcLeavesAChatsJobAloneUntilTheClaimRunsOut() = runBlocking {
    store.book(job("a"))
    store.update(store.find("a")!!.copy(state = AiJobState.WITH_CHAT, claimedBy = "c", claimUntilMs = now + 10))
    assertFalse(runner.runNext())
    now += 10
    assertTrue(runner.runNext())
  }

  @Test fun theBookingCommandKeepsTheTextAfterIt() {
    assertEquals("ร่างอีเมล\nถึงลูกค้า", AiJobRules.query("@จอง ร่างอีเมล\nถึงลูกค้า"))
    assertEquals("", AiJobRules.query("/จองงาน"))
    assertNull(AiJobRules.query("@จองโต๊ะ 4 ที่"))
    assertNull(AiJobRules.query("จองโต๊ะ"))
  }

  @Test fun aJobReadsThePcFolderAndOnlyThePickedMemoryAndStillRunsWithoutAFolder() = runBlocking {
    store.book(job("a").copy(categoryIds = setOf("c1")))
    store.book(job("b"))
    assertTrue(runner.runNext())
    canRead = false
    assertTrue(runner.runNext())
    assertEquals(listOf("a" to A2aTaskMode.READ, "b" to A2aTaskMode.READ, "b" to A2aTaskMode.THINK), sent.map { it.clientTaskId to it.mode })
    assertEquals(listOf("c1", null, null), sent.map { it.attachment?.text })
    assertEquals(listOf("a", "b"), delivered.map { it.first })
  }

  @Test fun aTableFromTheFirstReleaseGetsTheNewColumn() {
    val db = BundledSQLiteDriver().open(":memory:")
    db.execSQL("CREATE TABLE ai_jobs(id TEXT PRIMARY KEY, title TEXT NOT NULL, prompt TEXT NOT NULL, created_ms INTEGER NOT NULL, source_key TEXT, state TEXT NOT NULL, pc_failed INTEGER NOT NULL, claimed_by TEXT, claim_until_ms INTEGER NOT NULL)")
    db.execSQL("INSERT INTO ai_jobs VALUES('a','t','p',1,NULL,'WAITING',0,NULL,0)")
    AiJobStore(db)
    assertEquals(emptySet(), AiJobStore(db).find("a")!!.categoryIds)
  }

  @Test fun theRunCommandIsNotBookedAsAJob() {
    for (typed in listOf("@job ทำงานที่จองไว้ใน Haku", "@จอง \"ทำงานที่จองไว้ใน haku\"", "/job “ทำงานที่จองไว้ใน  Haku”")) assertTrue(AiJobRules.isRunNow(typed), typed)
    for (typed in listOf("@job", "@job ทำงานที่จองไว้ใน Haku แล้วสรุป", "ทำงานที่จองไว้ใน Haku")) assertFalse(AiJobRules.isRunNow(typed), typed)
  }

  @Test fun aBookedJobShowsOnTheToDoListAsTheAisWork() {
    val tasks = TaskStore(BundledSQLiteDriver().open(":memory:"))
    tasks.put(TaskRecord("own", "งานใหม่", null, false, createdUtcMs = 1L))
    tasks.put(TaskRecord("old", "งานเดิม", null, false, createdUtcMs = 2L))
    tasks.put(TaskRecord("me", "งานฉัน", null, false, createdUtcMs = 3L))
    val own = AiJobRules.newJob("a", "p", 1L, sourceKey = AiJobRules.OWN_KEY + "own")!!
    val offered = AiJobRules.newJob("b", "p", 2L, sourceKey = AiJobRules.TASK_KEY + "old")!!
    assertEquals(listOf(true, false), listOf(own, offered).map { it.ownsTask })
    store.book(own)
    store.book(offered.copy(state = AiJobState.ON_PC))
    val rows = TasksPresenter(tasks, 420, { now }, { "x" }, aiJobs = store).load().allTableRows.associateBy { it.id }
    assertEquals(false to "AI ทำ", rows.getValue("own").let { it.aiRunning to it.assigneeText })
    assertEquals(true to false, rows.getValue("old").let { it.aiRunning to it.isMine })
    assertEquals(null to "ฉัน", rows.getValue("me").let { it.aiRunning to it.assigneeText })
    assertEquals(listOf("งานฉัน"), AiJobRules.suggest(tasks.all(), store.all(), emptySet(), 420).map { it.title })
    assertEquals(setOf("old", "me"), AiJobRules.userTasks(tasks.all(), store.all()).map { it.id }.toSet())
  }

  @Test fun suggestsOwnOpenTasksDueFirstAndNotTwice() {
    fun task(id: String, due: Long? = null, important: Boolean = false, to: String? = null, done: Long? = null) =
      TaskRecord(id, "งาน$id", due, important, createdUtcMs = 1L, doneUtcMs = done, assigneeName = to)
    val tasks = listOf(task("old"), task("imp", important = true), task("due", due = 86_400_000L), task("bee", to = "บี"), task("done", done = 2L), task("z"))
    val first = AiJobRules.suggest(tasks, emptyList(), emptySet(), 420)
    assertEquals(listOf("งานdue", "งานimp", "งานold"), first.map { it.title })
    assertTrue("งานdue" in first[0].prompt && first[0].reason.startsWith("กำหนด"))
    val booked = assertNotNull(AiJobRules.newJob("a", first[0].prompt, 1L, first[0].title, first[0].key))
    assertEquals("งานdue", booked.title)
    assertEquals(listOf("งานold", "งานz"), AiJobRules.suggest(tasks, listOf(booked), setOf(first[1].key), 420).map { it.title })
  }
}
