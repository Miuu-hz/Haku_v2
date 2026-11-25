package com.bbpillow.haku.expense

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExpenseStoreTest {
  private val opened = mutableListOf<SQLiteConnection>()

  @AfterTest fun close() = opened.forEach { it.close() }

  private fun openDb(): SQLiteConnection = BundledSQLiteDriver().open(":memory:").also(opened::add)

  @Test
  fun expenseStoreRoundTripRangeAndClear() {
    val store = ExpenseStore(openDb())
    val e1 = ExpenseRecord("e1", ExpenseKind.EXPENSE, 8550L, "ค่ากาแฟ", 1_000L)
    val e2 = ExpenseRecord("e2", ExpenseKind.INCOME, 3_000_000L, "เงินเดือน", 2_000L)
    val e3 = ExpenseRecord("e3", ExpenseKind.EXPENSE, 120_000L, "ค่าเน็ต", 3_000L)

    store.add(e3)
    store.add(e1)
    store.add(e2)

    // Inclusive start, exclusive end, sorted by atUtcMs ascending
    assertEquals(listOf(e1, e2), store.range(1_000L, 3_000L))
    assertEquals(listOf(e1, e2, e3), store.range(0L, 4_000L))
    assertTrue(store.range(3_001L, 5_000L).isEmpty())

    store.clear()
    assertTrue(store.range(0L, 10_000L).isEmpty())
  }
}
