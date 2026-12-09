package com.bbpillow.haku.skill

import kotlin.test.Test
import kotlin.test.assertEquals

class McpArgTypesTest {
  private fun int(s: String) = McpArgTypes.coerce(s, McpArgType.INTEGER)
  private fun num(s: String) = McpArgTypes.coerce(s, McpArgType.NUMBER)
  private fun bool(s: String) = McpArgTypes.coerce(s, McpArgType.BOOLEAN)

  @Test fun `จำนวนเต็มเป็นตัวเลข`() {
    assertEquals(McpArgValue.Whole(5), int("5"))
    assertEquals(McpArgValue.Whole(5), int("  5 "))
    assertEquals(McpArgValue.Whole(-12), int("-12"))
  }

  @Test fun `เลขไทยและคั่นหลักพัน`() {
    assertEquals(McpArgValue.Whole(123), int("๑๒๓"))
    assertEquals(McpArgValue.Whole(1000), int("1,000"))
    assertEquals(McpArgValue.Whole(1234567), int("1,234,567"))
    assertEquals(McpArgValue.Whole(2500), int("๒,๕๐๐"))
  }

  @Test fun `แปลงไม่ได้คงเป็นข้อความเดิม`() {
    for (s in listOf("", "  ", "abc", "5.5", "1,00", "12a", "99999999999999999999")) {
      assertEquals(McpArgValue.Text(s), int(s), s)
    }
    assertEquals(McpArgValue.Text("abc"), num("abc"))
    assertEquals(McpArgValue.Text("1.2.3"), num("1.2.3"))
    assertEquals(McpArgValue.Text(""), num(""))
  }

  @Test fun `ตัวเลขรับทศนิยม`() {
    assertEquals(McpArgValue.Decimal(2.5), num("2.5"))
    assertEquals(McpArgValue.Decimal(1234.5), num("1,234.5"))
    assertEquals(McpArgValue.Decimal(0.5), num("๐.๕"))
    assertEquals(McpArgValue.Decimal(0.5), num(".5"))
    assertEquals(McpArgValue.Whole(7), num("7"))
  }

  @Test fun `จริงเท็จ`() {
    for (s in listOf("true", "TRUE", "Yes", " ใช่ ", "จริง")) assertEquals(McpArgValue.Flag(true), bool(s), s)
    for (s in listOf("false", "False", "NO", "ไม่", "เท็จ")) assertEquals(McpArgValue.Flag(false), bool(s), s)
    for (s in listOf("", "maybe", "1", "ไม่ใช่")) assertEquals(McpArgValue.Text(s), bool(s), s)
  }

  @Test fun `ข้อความคงเดิมแม้หน้าตาเป็นเลข`() {
    assertEquals(McpArgValue.Text("5"), McpArgTypes.coerce("5", McpArgType.TEXT))
    assertEquals(McpArgValue.Text("true"), McpArgTypes.coerce("true", McpArgType.TEXT))
  }

  @Test fun `typeOfอ่านชนิดจาก_schema`() {
    assertEquals(McpArgType.INTEGER, McpArgTypes.typeOf(listOf("integer")))
    assertEquals(McpArgType.NUMBER, McpArgTypes.typeOf(listOf("Number")))
    assertEquals(McpArgType.BOOLEAN, McpArgTypes.typeOf(listOf("boolean")))
    assertEquals(McpArgType.TEXT, McpArgTypes.typeOf(listOf("string")))
    assertEquals(McpArgType.TEXT, McpArgTypes.typeOf(emptyList()))
    assertEquals(McpArgType.TEXT, McpArgTypes.typeOf(listOf("array")))
  }

  @Test fun `typeOfข้าม_null_ใช้ชนิดแรกที่เหลือ`() {
    assertEquals(McpArgType.INTEGER, McpArgTypes.typeOf(listOf("integer", "null")))
    assertEquals(McpArgType.BOOLEAN, McpArgTypes.typeOf(listOf("null", "boolean")))
    assertEquals(McpArgType.TEXT, McpArgTypes.typeOf(listOf("null")))
  }

  @Test fun `coerceAllช่องที่ไม่อยู่ใน_schema_คงเป็นข้อความ`() {
    val out = McpArgTypes.coerceAll(
      mapOf("qty" to "3", "note" to "5", "unknown" to "7", "flag" to "ใช่"),
      mapOf("qty" to McpArgType.INTEGER, "note" to McpArgType.TEXT, "flag" to McpArgType.BOOLEAN),
    )
    assertEquals(McpArgValue.Whole(3), out["qty"])
    assertEquals(McpArgValue.Text("5"), out["note"])
    assertEquals(McpArgValue.Text("7"), out["unknown"])
    assertEquals(McpArgValue.Flag(true), out["flag"])
  }

  @Test fun `schemaไม่มีช่องเลย_ทุกค่าคงเดิม`() {
    val out = McpArgTypes.coerceAll(mapOf("a" to "1"), emptyMap())
    assertEquals(mapOf("a" to McpArgValue.Text("1")), out)
    assertEquals(emptyMap(), McpArgTypes.coerceAll(emptyMap(), mapOf("a" to McpArgType.INTEGER)))
  }
}
