package com.bbpillow.haku.network.external

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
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

  @Test fun `read and propose grants on same connection and project are isolated and revoke drops both`() {
    store.putProject(ExternalProjectRecord("p1", "n", setOf("you"), ExternalAccess.READ_PROPOSE, 1L))
    store.putConnection(ExternalConnectionRecord("c1", "l", setOf("p1"), 1L))

    store.putGrant(
      ExternalGrantRecord("c1", "p1", 100L, once = true, scope = ExternalGrantRecord.SCOPE_READ, allowedTool = "list_items"),
    )
    store.putGrant(
      ExternalGrantRecord("c1", "p1", 200L, once = true, scope = ExternalGrantRecord.SCOPE_PROPOSE, allowedTool = "propose_note"),
    )

    val readGrant = store.activeGrant("c1", "p1", 50L, ExternalGrantRecord.SCOPE_READ)!!
    assertEquals(ExternalGrantRecord.SCOPE_READ, readGrant.scope)
    assertEquals("list_items", readGrant.allowedTool)
    assertEquals(100L, readGrant.untilEpochMs)

    val proposeGrant = store.activeGrant("c1", "p1", 50L, ExternalGrantRecord.SCOPE_PROPOSE)!!
    assertEquals(ExternalGrantRecord.SCOPE_PROPOSE, proposeGrant.scope)
    assertEquals("propose_note", proposeGrant.allowedTool)
    assertEquals(200L, proposeGrant.untilEpochMs)

    store.consumeOnceGrant("c1", "p1", ExternalGrantRecord.SCOPE_READ)
    assertNull(store.activeGrant("c1", "p1", 50L, ExternalGrantRecord.SCOPE_READ))
    assertEquals(proposeGrant, store.activeGrant("c1", "p1", 50L, ExternalGrantRecord.SCOPE_PROPOSE))

    store.putGrant(ExternalGrantRecord("c1", "p1", 300L, once = false, scope = ExternalGrantRecord.SCOPE_READ, allowedTool = null))
    assertNull(store.activeGrant("c1", "p1", 50L, ExternalGrantRecord.SCOPE_READ)!!.allowedTool)
    store.revokeConnection("c1")
    assertNull(store.activeGrant("c1", "p1", 50L, ExternalGrantRecord.SCOPE_READ))
    assertNull(store.activeGrant("c1", "p1", 50L, ExternalGrantRecord.SCOPE_PROPOSE))
  }

  @Test fun `init drops legacy ext_grants missing scope column fail-closed`() {
    val legacyDb = BundledSQLiteDriver().open(":memory:")
    try {
      legacyDb.execSQL(
        "CREATE TABLE ext_grants(connection_id TEXT NOT NULL, project_id TEXT NOT NULL, until_ms INTEGER NOT NULL, once INTEGER NOT NULL, PRIMARY KEY(connection_id, project_id))",
      )
      legacyDb.execSQL("INSERT INTO ext_grants(connection_id, project_id, until_ms, once) VALUES('c1', 'p1', 999999, 0)")

      val upgraded = ExternalMemoryStore(legacyDb)
      assertNull(upgraded.activeGrant("c1", "p1", 0L, ExternalGrantRecord.SCOPE_READ))
      upgraded.putGrant(ExternalGrantRecord("c1", "p1", 100L, once = false, scope = ExternalGrantRecord.SCOPE_PROPOSE))
      assertEquals(ExternalGrantRecord.SCOPE_PROPOSE, upgraded.activeGrant("c1", "p1", 50L, ExternalGrantRecord.SCOPE_PROPOSE)!!.scope)
    } finally {
      legacyDb.close()
    }
  }

  @Test fun `migrates legacy ext_consent_requests missing page_id and queries unlock grants by prefix`() {
    val legacyDb = BundledSQLiteDriver().open(":memory:")
    try {
      legacyDb.execSQL(
        "CREATE TABLE ext_consent_requests(id TEXT PRIMARY KEY, connection_id TEXT NOT NULL, " +
          "project_id TEXT NOT NULL, tool TEXT NOT NULL, summary TEXT NOT NULL, at_ms INTEGER NOT NULL)",
      )
      legacyDb.execSQL(
        "INSERT INTO ext_consent_requests(id, connection_id, project_id, tool, summary, at_ms) " +
          "VALUES('old-req', 'c1', 'p1', 'search', 'old summary', 100)",
      )

      val upgraded = ExternalMemoryStore(legacyDb)
      val oldReq = upgraded.consentRequests().single()
      assertEquals("old-req", oldReq.id)
      assertNull(oldReq.pageId)

      val newReq = ExternalConsentRequestRecord("new-req", "c1", "p1", "request_unlock", "sum", 200L, pageId = "p-secret")
      upgraded.addConsentRequest(newReq)
      assertEquals("p-secret", upgraded.consentRequests().last().pageId)

      // Cloud locked_titles persists in ext_settings
      assertEquals(CloudMemoryOptions.OFF, upgraded.cloudMemory())
      upgraded.putCloudMemory(CloudMemoryOptions(lockedTitles = true))
      assertEquals(CloudMemoryOptions(lockedTitles = true), upgraded.cloudMemory())

      // activeGrantsByScopePrefix uses exact prefix (no LIKE wildcard traps) and checks expiry
      upgraded.putGrant(ExternalGrantRecord("c1", "p1", 500L, once = false, scope = "unlock:p1"))
      upgraded.putGrant(ExternalGrantRecord("c1", "p1", 200L, once = false, scope = "unlock:expired"))
      upgraded.putGrant(ExternalGrantRecord("c1", "p1", 500L, once = false, scope = "unlock_other:p2"))
      upgraded.putGrant(ExternalGrantRecord("c1", "p1", 500L, once = false, scope = ExternalGrantRecord.SCOPE_READ))

      val active = upgraded.activeGrantsByScopePrefix("c1", "p1", 300L, ExternalGrantRecord.SCOPE_UNLOCK_PREFIX)
      assertEquals(listOf("unlock:p1"), active.map { it.scope })
    } finally {
      legacyDb.close()
    }
  }
}
