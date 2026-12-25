package com.bbpillow.haku.mail

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImportantMailStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  private fun mail(
    id: String,
    sender: String = "Alice",
    subject: String = "Invoice",
    preview: String = "Please review",
    dueDay: String? = null,
    urgent: Boolean = false,
    capturedUtcMs: Long = 1_700_000_000_000L,
    expiresUtcMs: Long = capturedUtcMs + 3L * 86_400_000L,
    category: MailCategory = MailCategory.GENERAL,
    classifiedByModel: Boolean = false,
  ) = ImportantMailRecord(
    id = id,
    packageName = "com.google.android.gm",
    appName = "Gmail",
    sender = sender,
    subject = subject,
    preview = preview,
    dueDay = dueDay,
    urgent = urgent,
    capturedUtcMs = capturedUtcMs,
    expiresUtcMs = expiresUtcMs,
    category = category,
    classifiedByModel = classifiedByModel,
  )

  @Test fun repostWithSameDeterministicIdDoesNotDuplicate() {
    val db = openDb()
    val store = ImportantMailStore(db)
    val id = ImportantMailRule.mailId("com.google.android.gm", "Alice", "Q4 Invoice", 1_700_000_000_000L)
    val first = mail(id = id, subject = "Q4 Invoice", preview = "")
    val repost = mail(id = id, subject = "Q4 Invoice", preview = "Updated preview")

    assertTrue(store.put(first))
    assertTrue(store.put(repost))

    val active = store.active(1_700_000_000_000L)
    assertEquals(1, active.size)
    assertEquals("Updated preview", active.single().preview)
    val count = db.prepare("SELECT count(*) FROM important_mails").use { it.step(); it.getLong(0) }
    assertEquals(1L, count)
  }

  @Test fun dismissSurvivesRepost() {
    val store = ImportantMailStore(openDb())
    val id = ImportantMailRule.mailId("com.google.android.gm", "Alice", "Approve budget", 1_700_000_000_000L)
    val record = mail(id = id, subject = "Approve budget")

    assertTrue(store.put(record))
    assertNotNull(store.find(id))

    store.dismiss(id)
    assertNull(store.find(id))
    assertTrue(store.active(1_700_000_000_000L).isEmpty())

    // Re-posted notification with the same deterministic id must stay dismissed.
    assertFalse(store.put(record.copy(preview = "Re-posted snippet")))
    assertNull(store.find(id))
    assertTrue(store.active(1_700_000_000_000L).isEmpty())
  }

  @Test fun expiresAfterSevenDaysAndOnPurge() {
    val store = ImportantMailStore(openDb())
    val t0 = 1_700_000_000_000L
    val shortLived = mail(id = "short", capturedUtcMs = t0, expiresUtcMs = t0 + 1_000L)
    val farFuture = mail(id = "far", capturedUtcMs = t0, expiresUtcMs = t0 + 30L * 86_400_000L)

    store.put(shortLived)
    store.put(farFuture)

    // Store clamps expiry to 7 days from capture.
    val storedFar = assertNotNull(store.find("far"))
    assertEquals(t0 + ImportantMailStore.MAX_AGE_MS, storedFar.expiresUtcMs)

    assertEquals(listOf("far", "short").toSet(), store.active(t0).map { it.id }.toSet())
    assertEquals(1, store.purgeExpired(t0 + 1_000L))
    assertNull(store.find("short"))
    assertNotNull(store.find("far"))

    // After 7 days, the clamped mail also expires and purges.
    assertTrue(store.active(t0 + ImportantMailStore.MAX_AGE_MS).isEmpty())
    assertEquals(1, store.purgeExpired(t0 + ImportantMailStore.MAX_AGE_MS))
    assertNull(store.find("far"))
  }

  @Test fun capsAtFiftyNewestRowsAndClearRemovesAll() {
    val db = openDb()
    val store = ImportantMailStore(db)
    val t0 = 1_700_000_000_000L

    repeat(ImportantMailStore.MAX_KEPT + 10) { i ->
      store.put(
        mail(
          id = "m-$i",
          subject = "Mail $i",
          capturedUtcMs = t0 + i,
          expiresUtcMs = t0 + 86_400_000L + i,
        ),
      )
    }

    val active = store.active(t0)
    assertEquals(ImportantMailStore.MAX_KEPT, active.size)
    assertNull(store.find("m-0"))
    assertNull(store.find("m-9"))
    assertNotNull(store.find("m-10"))
    assertNotNull(store.find("m-${ImportantMailStore.MAX_KEPT + 9}"))

    store.clear()
    assertTrue(store.active(t0).isEmpty())
    val count = db.prepare("SELECT count(*) FROM important_mails").use { it.step(); it.getLong(0) }
    assertEquals(0L, count)
  }

  @Test fun modelCategorySurvivesRepost() {
    val store = ImportantMailStore(openDb())
    val t0 = 1_700_000_000_000L
    val id = ImportantMailRule.mailId("com.google.android.gm", "Alice", "Please confirm", t0)
    store.put(mail(id = id, subject = "Please confirm", preview = "v1", category = MailCategory.GENERAL))
    store.setCategories(mapOf(id to MailCategory.REPLY))

    assertTrue(store.put(mail(id = id, subject = "Please confirm", preview = "v2", category = MailCategory.WORK, classifiedByModel = false)))
    val found = assertNotNull(store.find(id))
    assertEquals("v2", found.preview)
    assertEquals(MailCategory.REPLY, found.category)
    assertTrue(found.classifiedByModel)
  }

  @Test fun unknownCategoryTextReadsAsGeneral() {
    val db = openDb()
    val store = ImportantMailStore(db)
    val t0 = 1_700_000_000_000L
    store.put(mail(id = "bad-cat", capturedUtcMs = t0))
    db.prepare("UPDATE important_mails SET category = 'NOT_A_CATEGORY' WHERE id = 'bad-cat'").use { it.step() }

    val loaded = assertNotNull(store.find("bad-cat"))
    assertEquals(MailCategory.GENERAL, loaded.category)
  }

  @Test fun capDeletesNewsFirstThenOldest() {
    val store = ImportantMailStore(openDb())
    val t0 = 1_700_000_000_000L
    val cap = ImportantMailStore.MAX_KEPT

    repeat(cap) { i ->
      store.put(mail(id = "work-$i", capturedUtcMs = t0 + i, category = MailCategory.WORK))
    }
    // Insert newer NEWS rows; cap must evict NEWS before older WORK rows.
    repeat(5) { i ->
      store.put(mail(id = "news-$i", capturedUtcMs = t0 + cap + i, category = MailCategory.NEWS))
    }
    repeat(cap) { i ->
      assertNotNull(store.find("work-$i"), "work-$i should survive newer NEWS")
    }
    repeat(5) { i ->
      assertNull(store.find("news-$i"), "news-$i should be evicted first")
    }

    // Inserting one more WORK row evicts the oldest WORK row.
    store.put(mail(id = "work-new", capturedUtcMs = t0 + cap + 100, category = MailCategory.WORK))
    assertNull(store.find("work-0"))
    assertNotNull(store.find("work-new"))
  }

  @Test fun ofDayRespectsHalfOpenBoundariesAndExcludesDismissed() {
    val store = ImportantMailStore(openDb())
    val start = 1_700_000_000_000L
    val end = start + 86_400_000L

    store.put(mail(id = "before", capturedUtcMs = start - 1))
    store.put(mail(id = "at-start", capturedUtcMs = start))
    store.put(mail(id = "mid-urgent", capturedUtcMs = start + 1_000L, urgent = true))
    store.put(mail(id = "dismissed", capturedUtcMs = start + 2_000L))
    store.put(mail(id = "at-end", capturedUtcMs = end))
    store.dismiss("dismissed")

    val day = store.ofDay(start, end)
    assertEquals(listOf("mid-urgent", "at-start"), day.map { it.id })
  }

  @Test fun unclassifiedExcludesDismissedByModelAndNewsAndOrdersNewestFirst() {
    val store = ImportantMailStore(openDb())
    val t0 = 1_700_000_000_000L

    store.put(mail(id = "old", capturedUtcMs = t0 + 1, category = MailCategory.GENERAL))
    store.put(mail(id = "news", capturedUtcMs = t0 + 2, category = MailCategory.NEWS))
    store.put(mail(id = "dismissed", capturedUtcMs = t0 + 3, category = MailCategory.WORK))
    store.put(mail(id = "modeled", capturedUtcMs = t0 + 4, category = MailCategory.WORK))
    store.put(mail(id = "new1", capturedUtcMs = t0 + 5, category = MailCategory.DOCUMENT))
    store.put(mail(id = "new2", capturedUtcMs = t0 + 6, category = MailCategory.GENERAL))
    store.dismiss("dismissed")
    store.setCategories(mapOf("modeled" to MailCategory.REPLY))

    assertEquals(listOf("new2", "new1", "old"), store.unclassified(10).map { it.id })
    assertEquals(listOf("new2", "new1"), store.unclassified(2).map { it.id })
    assertTrue(store.unclassified(0).isEmpty())
  }

  @Test fun dismissErasesContentKeepsTombstoneExcludesFromAllAndRepostDoesNotRefill() {
    val db = openDb()
    val store = ImportantMailStore(db)
    val t0 = 1_700_000_000_000L
    val id = ImportantMailRule.mailId("com.google.android.gm", "Alice", "Secret contract", t0)
    val kept = mail(id = "kept", sender = "Bob", subject = "Keep me", preview = "Body", capturedUtcMs = t0, expiresUtcMs = t0 - 1L)
    val dismissed = mail(
      id = id,
      sender = "Alice",
      subject = "Secret contract",
      preview = "Confidential terms",
      dueDay = "2026-12-30",
      capturedUtcMs = t0 + 1L,
      expiresUtcMs = t0 + 3L * 86_400_000L,
    )
    assertTrue(store.put(kept))
    assertTrue(store.put(dismissed))

    store.dismiss(id)

    // all() excludes dismissed rows while still returning non-dismissed (even expired) rows for export
    assertEquals(listOf("kept"), store.all().map { it.id })

    // Raw DB tombstone keeps id, dismissed=1, expires_ms, but erases sender, subject, preview, due_day
    val row = db.prepare("SELECT sender, subject, preview, due_day, dismissed, expires_ms FROM important_mails WHERE id = ?").use { st ->
      st.bindText(1, id)
      assertTrue(st.step())
      listOf(st.getText(0), st.getText(1), st.getText(2), if (st.isNull(3)) null else st.getText(3), st.getLong(4), st.getLong(5))
    }
    assertEquals(listOf("", "", "", null, 1L, t0 + 3L * 86_400_000L), row)

    // Repost with same deterministic id is rejected and never refills erased fields
    assertFalse(store.put(dismissed.copy(preview = "Re-posted body")))
    assertEquals(listOf("kept"), store.all().map { it.id })
    val afterRepost = db.prepare("SELECT sender, subject, preview, due_day, dismissed FROM important_mails WHERE id = ?").use { st ->
      st.bindText(1, id)
      assertTrue(st.step())
      listOf(st.getText(0), st.getText(1), st.getText(2), if (st.isNull(3)) null else st.getText(3), st.getLong(4))
    }
    assertEquals(listOf("", "", "", null, 1L), afterRepost)
  }

  @Test fun initErasesContentOfLegacyDismissedRowsIdempotently() {
    val db = openDb()
    val store1 = ImportantMailStore(db)
    val t0 = 1_700_000_000_000L
    store1.put(mail(id = "legacy-dismissed", sender = "Alice", subject = "Old subject", preview = "Old preview", dueDay = "2026-12-30", capturedUtcMs = t0))
    store1.put(mail(id = "active-mail", sender = "Bob", subject = "Active", preview = "Keep", capturedUtcMs = t0 + 1L))
    // Simulate a pre-fix dismissed row that still holds sender/subject/preview/due_day
    db.prepare("UPDATE important_mails SET dismissed = 1 WHERE id = 'legacy-dismissed'").use { it.step() }

    ImportantMailStore(db)
    ImportantMailStore(db) // safe to run every start

    val wiped = db.prepare("SELECT sender, subject, preview, due_day, dismissed FROM important_mails WHERE id = 'legacy-dismissed'").use { st ->
      assertTrue(st.step())
      listOf(st.getText(0), st.getText(1), st.getText(2), if (st.isNull(3)) null else st.getText(3), st.getLong(4))
    }
    assertEquals(listOf("", "", "", null, 1L), wiped)
    assertEquals(listOf("active-mail"), store1.all().map { it.id })
  }
}
