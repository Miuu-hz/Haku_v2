package com.bbpillow.haku.expense

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExpenseParserTest {
  @Test
  fun expenseParserHandlesThaiDigitsCommasAndSatang() {
    assertEquals(ExpenseKind.EXPENSE to 8550L, ExpenseParser.parse("85.50"))
    assertEquals(ExpenseKind.EXPENSE to 8550L, ExpenseParser.parse("85.5"))
    assertEquals(ExpenseKind.EXPENSE to 8505L, ExpenseParser.parse("85.05"))
    assertEquals(ExpenseKind.EXPENSE to 120000L, ExpenseParser.parse("1,200"))
    assertEquals(ExpenseKind.EXPENSE to 8550L, ExpenseParser.parse("๘๕.๕๐"))
    assertEquals(ExpenseKind.EXPENSE to 120050L, ExpenseParser.parse("๑,๒๐๐.๕๐"))
    assertEquals(ExpenseKind.EXPENSE to 50L, ExpenseParser.parse("0.50"))
    assertEquals(ExpenseKind.INCOME to 3000000L, ExpenseParser.parse("รายรับ เงินเดือน ๓๐,๐๐๐ บาท"))
    assertEquals(ExpenseKind.INCOME to 500000L, ExpenseParser.parse("รายรับ ค่าจ้าง 5,000 บาท"))
    assertEquals(ExpenseKind.EXPENSE to 8500L, ExpenseParser.parse("รายจ่าย ค่ากาแฟ 85 บาท"))
    assertEquals(ExpenseKind.EXPENSE to 12000L, ExpenseParser.parse("กาแฟ 2 แก้ว 120 บาท"))
  }

  @Test
  fun rejectsZeroNegativeAndUnparseableAmounts() {
    assertNull(ExpenseParser.parse(""))
    assertNull(ExpenseParser.parse("   "))
    assertNull(ExpenseParser.parse("ค่ากาแฟ"))
    assertNull(ExpenseParser.parse("0"))
    assertNull(ExpenseParser.parse("0.00"))
    assertNull(ExpenseParser.parse("๐"))
    assertNull(ExpenseParser.parse("-85"))
    assertNull(ExpenseParser.parse("-85.50"))
    assertNull(ExpenseParser.parse("12.345"))
    assertNull(ExpenseParser.parse("12.3.4"))
    assertNull(ExpenseParser.parse("1,20"))
  }

  @Test
  fun formatsBahtWithoutTrailingZerosWhenWhole() {
    assertEquals("85", ExpenseParser.formatBaht(8500L))
    assertEquals("85.50", ExpenseParser.formatBaht(8550L))
    assertEquals("0.05", ExpenseParser.formatBaht(5L))
  }

  @Test
  fun incomeWordInsideAnotherWordIsStillAnExpense() {
    for (t in listOf("จ่ายค่าอาหารสำหรับแมว 250", "ค่าปรับจราจร 500", "ซื้อน้ำยาปรับผ้านุ่ม 99", "รับประทานอาหาร 120", "ของขวัญสำหรับแม่ 300", "15000 จ่ายเงินเดือน")) {
      assertEquals(ExpenseKind.EXPENSE, ExpenseParser.parse(t)?.first, t)
    }
    for (t in listOf("รับ 500", "รับเงินเดือน 30000", "ได้เงินคืน 200", "+500 คืนเงินเพื่อน", "รายรับ 500")) {
      assertEquals(ExpenseKind.INCOME, ExpenseParser.parse(t)?.first, t)
    }
  }
}
