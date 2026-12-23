package com.bbpillow.haku.network.external

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.bbpillow.haku.job.AiJobRules
import com.bbpillow.haku.job.AiJobState
import com.bbpillow.haku.job.AiJobStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExternalJobToolsTest {
  private val t = CloudScopeRig()
  private val jobs = AiJobStore(BundledSQLiteDriver().open(":memory:"))
  private val done = mutableListOf<Pair<String, String>>()
  private val g = ExternalMemoryGateway(t.repo, t.rig.source, { t.rig.now }, jobs = jobs, onJobDone = { job, text -> done += job.id to text })
  private fun chat(tool: String, id: String? = null, text: String? = null) = t.chat(g, tool, ExternalToolArgs(jobId = id, text = text))
  private fun desk(tool: String, id: String? = null, text: String? = null) = t.desktop(g, tool, ExternalToolArgs(jobId = id, text = text))

  @Test fun aChatListsTakesAndFinishesAJobWithoutAnotherPrompt() {
    assertEquals("No jobs are waiting.", chat("list_jobs").text)
    jobs.book(AiJobRules.newJob("a", "ร่างอีเมลถึงลูกค้า รายละเอียดเต็ม", 1L, title = "ร่างอีเมล")!!)
    val listed = chat("list_jobs").text
    assertTrue("[a] ร่างอีเมล" in listed)
    assertFalse("รายละเอียดเต็ม" in listed)
    assertEquals(ExternalOutcome.DENIED, chat("finish_job", "a", "ผล").outcome) // not taken yet
    assertTrue("ร่างอีเมลถึงลูกค้า รายละเอียดเต็ม" in chat("take_job", "a").text)
    assertEquals(AiJobState.WITH_CHAT, jobs.find("a")!!.state)
    assertEquals(ExternalOutcome.BAD_REQUEST, chat("finish_job", "a", " ").outcome)
    assertEquals(ExternalOutcome.OK, chat("finish_job", "a", "ผลงาน").outcome)
    assertEquals(listOf("a" to "ผลงาน"), done)
    assertEquals(ExternalOutcome.NOT_FOUND, chat("finish_job", "a", "ผลงาน").outcome) // a repeat does not save twice
    assertEquals(1, done.size)
  }

  @Test fun oneTakerAtATimeUntilTheClaimRunsOut() {
    jobs.book(AiJobRules.newJob("a", "งาน", 1L)!!)
    chat("take_job", "a")
    assertEquals(ExternalOutcome.DENIED, desk("take_job", "a").outcome)
    assertEquals("No jobs are waiting.", desk("list_jobs").text)
    t.rig.now += AiJobRules.CLAIM_MS
    assertEquals(ExternalOutcome.OK, desk("take_job", "a").outcome)
    assertEquals(ExternalOutcome.DENIED, chat("finish_job", "a", "ช้าไป").outcome)
    jobs.update(jobs.find("a")!!.copy(state = AiJobState.ON_PC, claimedBy = null))
    assertEquals(ExternalOutcome.DENIED, chat("take_job", "a").outcome)
    assertTrue(done.isEmpty())
  }

  @Test fun aTakenJobCarriesOnlyUnlockedPagesOfThePickedCategories() {
    val withRag = t.gateway()
    fun take(id: String) = t.chat(withRag, "take_job", ExternalToolArgs(jobId = id)).text
    t.jobs.book(AiJobRules.newJob("none", "sharedword", 1L)!!)
    t.jobs.book(AiJobRules.newJob("cat", "sharedword", 2L, categoryIds = setOf("cat-1"))!!)
    t.jobs.book(AiJobRules.newJob("gone", "sharedword", 3L, categoryIds = setOf("deleted"))!!)
    assertFalse(t.openMarker in take("none"))
    assertFalse(t.openMarker in take("gone"))
    val taken = take("cat")
    assertTrue(t.openMarker in taken, taken)
    for (secret in t.lockedMarkers + t.coreMarker + t.dailyMarker) assertFalse(secret in taken, secret)
    t.setLocked("p-open", true) // locked after booking: checked again each time
    assertFalse(t.openMarker in take("cat"))
  }
}
