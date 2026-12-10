package com.bbpillow.haku.network.external

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExternalMemoryStoreTest {
  private val db: SQLiteConnection = BundledSQLiteDriver().open(":memory:")
  private val store = ExternalMemoryStore(db)

  @AfterTest fun close() = db.close()

  @Test fun roundTripsEveryTable() {
    val p = ExternalProjectRecord("p1", "งานบ้าน'; DROP TABLE ext_projects; --", setOf("you", "topics"), ExternalAccess.READ_PROPOSE, 5L)
    store.putProject(p)
    assertEquals(p, store.project("p1"))
    assertEquals(listOf(p), store.projects())

    val c = ExternalConnectionRecord("c1", "Claude", setOf("p1", "p2"), 6L)
    store.putConnection(c)
    assertEquals(c, store.connection("c1"))
    store.revokeConnection("c1")
    assertTrue(store.connection("c1")!!.revoked)
    store.putConnection(ExternalConnectionRecord("c2", "empty", emptySet(), 7L))
    assertEquals(emptySet(), store.connection("c2")!!.projectIds)

    store.putGrant(ExternalGrantRecord("c1", "p1", 100L, once = true))
    assertNull(store.activeGrant("c1", "p1", 100L), "until must be after now")
    assertEquals(true, store.activeGrant("c1", "p1", 99L)!!.once)
    store.consumeOnceGrant("c1", "p1")
    assertNull(store.activeGrant("c1", "p1", 0L))
    store.putGrant(ExternalGrantRecord("c1", "p1", 100L, once = false))
    store.consumeOnceGrant("c1", "p1")
    assertEquals(false, store.activeGrant("c1", "p1", 0L)!!.once, "a timed grant is not consumed")

    val r = ExternalConsentRequestRecord("r1", "c1", "p1", "search", "s", 9L)
    store.addConsentRequest(r)
    assertEquals(listOf(r), store.consentRequests())
    store.removeConsentRequest("r1")
    assertTrue(store.consentRequests().isEmpty())

    val n = ExternalNoteRecord("n1", "c1", "p1", "ข้อความ", 10L)
    store.addNote(n)
    assertEquals(listOf(n), store.notes())
    store.deleteNote("n1")
    assertTrue(store.notes().isEmpty())

    store.deleteProject("p1")
    assertNull(store.project("p1"))
  }

  @Test fun logKeepsNewest1000NewestFirstAndNullProject() {
    store.appendLog(ExternalAccessLogRecord(0L, "c", null, "list_projects", ExternalOutcome.OK, 3))
    assertNull(store.log(10).single().projectId)
    for (i in 1..1_005) store.appendLog(ExternalAccessLogRecord(i.toLong(), "c", "p", "search", ExternalOutcome.DENIED, 0))
    val all = store.log(5_000)
    assertEquals(1_000, all.size)
    assertEquals(1_005L, all.first().atEpochMs)
    assertEquals(6L, all.last().atEpochMs)
    assertEquals(3, store.log(3).size)
  }

  @Test fun `revoke drops grants so a re-added connection must ask again`() {
    store.putProject(ExternalProjectRecord("p1", "n", setOf("you"), ExternalAccess.READ, 1L))
    store.putConnection(ExternalConnectionRecord("c1", "l", setOf("p1"), 1L))
    store.putGrant(ExternalGrantRecord("c1", "p1", 99L, false))
    assertTrue(store.activeGrant("c1", "p1", 0L) != null)
    store.revokeConnection("c1")
    store.putConnection(ExternalConnectionRecord("c1", "l", setOf("p1"), 2L))
    assertNull(store.activeGrant("c1", "p1", 0L))
  }

  @Test fun clearWipesEverything() {
    store.putProject(ExternalProjectRecord("p1", "n", setOf("you"), ExternalAccess.READ, 1L))
    store.putConnection(ExternalConnectionRecord("c1", "l", setOf("p1"), 1L))
    store.putGrant(ExternalGrantRecord("c1", "p1", 99L, false))
    store.addConsentRequest(ExternalConsentRequestRecord("r", "c1", "p1", "search", "s", 1L))
    store.appendLog(ExternalAccessLogRecord(1L, "c1", "p1", "search", ExternalOutcome.OK, 1))
    store.addNote(ExternalNoteRecord("n", "c1", "p1", "t", 1L))
    store.clear()
    assertTrue(store.projects().isEmpty() && store.connections().isEmpty() && store.consentRequests().isEmpty())
    assertTrue(store.log(10).isEmpty() && store.notes().isEmpty())
    assertNull(store.activeGrant("c1", "p1", 0L))
  }
}
