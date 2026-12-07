package com.bbpillow.haku.agent

import com.bbpillow.haku.page.CategoryRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AgentFormatTest {
  private val hakuFile = """
    ---
    name: งานของคุณ
    description: เลขางาน สรุปเอกสาร ประชุม และข้อมูลจาก ERP
    tools: [calendar.add, mcp:erp.sales_by_customer, web.search]   # รายการอนุญาต
    model: default            # หรือ host:pc
    icon: briefcase
    memory: [own, diary:read, category:ธุรกิจ/บริหาร, category:ธุรกิจ/การตลาด] # เขียนลงแฟ้มตัวเอง
    min_context: 8192
    ---
    ตอบเป็นภาษาไทยสั้นๆ ตัวเลขเงินใส่หน่วยบาท
  """.trimIndent()

  @Test fun theFormatInThePlanReadsBackWithEveryField() {
    val a = AgentFormat.parse(hakuFile).agent
    assertEquals("งานของคุณ", a.name)
    assertEquals(listOf("calendar.add", "mcp:erp.sales_by_customer", "web.search"), a.tools)
    assertEquals("default", a.model)
    assertEquals("briefcase", a.icon)
    assertEquals(
      listOf(AgentMemory.Own, AgentMemory.DiaryRead, AgentMemory.Category(listOf("ธุรกิจ", "บริหาร")), AgentMemory.Category(listOf("ธุรกิจ", "การตลาด"))),
      a.memory,
    )
    assertEquals(8192, a.minContext)
    assertEquals("ตอบเป็นภาษาไทยสั้นๆ ตัวเลขเงินใส่หน่วยบาท", a.instructions)
    assertTrue(a.instructionTokens > 0)
  }

  @Test fun writeThenParseGivesTheSameFolder() {
    val a = AgentFormat.parse(hakuFile).agent
    assertEquals(a, AgentFormat.parse(AgentFormat.write(a)).agent)
  }

  @Test fun aClaudeCodeAgentImportsAndSaysWhatItLeftOut() {
    val cli = """
      ---
      name: code-reviewer
      description: Reviews code
      tools: Read, Grep, Bash, calendar.add, mcp:github.search
      model: sonnet
      color: red
      ---
      You are a reviewer.
    """.trimIndent()
    val imported = AgentFormat.parse(cli, hakuTools = setOf("calendar.add", "web.search"))
    assertEquals(listOf("calendar.add", "mcp:github.search"), imported.agent.tools)
    assertEquals(listOf("Read", "Grep", "Bash"), imported.droppedTools)
    assertEquals(listOf("color"), imported.skipped)
    assertEquals("default", imported.agent.model)
    assertEquals(listOf(AgentMemory.Own), imported.agent.memory)
  }

  @Test fun anUnknownMemoryEntryIsSkippedAndListed() {
    val md = "---\nname: a\ndescription: b\nmemory: [own, email:all, category:]\n---\n"
    val imported = AgentFormat.parse(md)
    assertEquals(listOf(AgentMemory.Own), imported.agent.memory)
    assertEquals(listOf("memory: email:all", "memory: category:"), imported.skipped)
  }

  @Test fun aFileWithoutNameOrFrontmatterIsRefused() {
    assertFailsWith<IllegalArgumentException> { AgentFormat.parse("name: a") }
    assertFailsWith<IllegalArgumentException> { AgentFormat.parse("---\ndescription: b\n---\n") }
  }

  @Test fun categoryPathsResolveByNameFromTheTopAndReportTheOnesThatAreGone() {
    val cats = listOf(
      CategoryRecord("biz", name = "ธุรกิจ", sort = 1.0, createdUtcMs = 0),
      CategoryRecord("mgmt", parentId = "biz", name = "บริหาร", sort = 1.0, createdUtcMs = 0),
      CategoryRecord("life", name = "ชีวิต", sort = 2.0, createdUtcMs = 0),
      // same name under another parent must not be picked for ธุรกิจ/บริหาร
      CategoryRecord("life-mgmt", parentId = "life", name = "บริหาร", sort = 1.0, createdUtcMs = 0),
    )
    val memory = AgentFormat.parse(hakuFile).agent.memory + AgentMemory.Category(listOf("ชีวิต"))
    val (ids, missing) = AgentFormat.resolveCategories(memory, cats)
    assertEquals(setOf("mgmt", "life"), ids)
    assertEquals(listOf("ธุรกิจ/การตลาด"), missing)
    // a sub-category alone is not a top-level path
    assertEquals(emptySet(), AgentFormat.resolveCategories(listOf(AgentMemory.Category(listOf("บริหาร"))), cats).first)
  }

  @Test
  fun importRefusesAStandingPromptTooLongForThePhone() {
    val head = "---\nname: ยาว\ndescription: d\n---\n"
    val e = assertFailsWith<IllegalArgumentException> { AgentFormat.import(head + "ตอบสั้น ๆ เป็นภาษาไทย ".repeat(400), emptySet()) }
    assertTrue("โทเค็น" in e.message.orEmpty())
    assertEquals("ยาว", AgentFormat.import(head + "ตอบสั้น ๆ", emptySet()).agent.name)
  }

  @Test
  fun importNoteListsWhatWasLeftOut() {
    val imported = AgentImport(AgentRecord("ร้านกาแฟ", "d"), droppedTools = listOf("Read", "Bash"), skipped = listOf("color"))
    assertEquals(
      "เพิ่มแฟ้ม \"ร้านกาแฟ\" แล้ว · ตัดเครื่องมือที่ Haku ไม่มี: Read, Bash · ข้าม: color · ยังไม่มีหมวด: ธุรกิจ/การตลาด",
      AgentFormat.importNote(imported, listOf("ธุรกิจ/การตลาด")),
    )
    assertEquals("เพิ่มแฟ้ม \"ร้านกาแฟ\" แล้ว", AgentFormat.importNote(imported.copy(droppedTools = emptyList(), skipped = emptyList()), emptyList()))
  }

  @Test
  fun exportFileNameKeepsThaiStripsUnsafeCharsAndCapsLength() {
    assertEquals("ไดอารี่ส่วนตัว.md", AgentFormat.exportFileName("ไดอารี่ส่วนตัว"))

    val sanitized = AgentFormat.exportFileName("เลขา/ร้าน:2026?*\"<>|")
    assertTrue(sanitized.endsWith(".md"))
    assertTrue(sanitized.none { it in "/\\:*?\"<>|" || it.isISOControl() })
    assertEquals("เลขา-ร้าน-2026.md", sanitized)

    assertEquals("agent.md", AgentFormat.exportFileName("../.."))
    assertEquals("agent.md", AgentFormat.exportFileName("   "))
    assertEquals("reviewer.md", AgentFormat.exportFileName("reviewer.md"))
    assertEquals("reviewer.md", AgentFormat.exportFileName("reviewer.MD"))

    val longName = "ผู้ช่วยสรุปเอกสารงานประจำวันและการประชุมทั้งหมดในบริษัท"
    assertTrue(longName.length > 50)
    val capped = AgentFormat.exportFileName(longName)
    assertTrue(capped.endsWith(".md"))
    assertTrue(capped.removeSuffix(".md").length <= 50)
  }
}
