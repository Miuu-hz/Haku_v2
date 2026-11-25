package com.bbpillow.haku.skill

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class SkillStoreTest {
  private val validMd = """
    ---
    name: quick-cal
    description: Add a quick event
    title: นัดด่วน
    aliases: ด่วน
    action: calendar.add
    slots: title=ชื่อนัด; when=วันเวลา
    ---
    กรอกชื่อนัดและวันเวลาจากข้อความผู้ใช้
  """.trimIndent()

  @Test
  fun skillStoreRoundTripToggleDeleteAndClear() {
    val store = SkillStore(FakeFileSystem(), "/skills".toPath())
    val parsed = SkillImportValidator.parseAndValidate(
      md = validMd,
      reservedNames = setOf("add-appointment"),
      allowedActions = setOf("calendar.add"),
    )
    assertEquals(SkillSource.IMPORTED, parsed.source)
    assertTrue(parsed.enabled)

    store.put(parsed)
    val loaded = store.all()
    assertEquals(1, loaded.size)
    assertEquals(parsed, loaded.single())

    store.setEnabled("quick-cal", false)
    assertFalse(store.all().single().enabled)

    store.setEnabled("quick-cal", true)
    assertTrue(store.all().single().enabled)

    store.remove("quick-cal")
    assertTrue(store.all().isEmpty())

    store.put(parsed)
    store.put(parsed.copy(name = "quick-cal-2", title = "นัดด่วน 2"))
    assertEquals(2, store.all().size)
    store.clear()
    assertTrue(store.all().isEmpty())
  }

  @Test
  fun skillImportRejectsCollisionOversizedAndInvalidFrontmatter() {
    val reserved = setOf("add-appointment")
    val allowed = setOf("calendar.add")

    // Built-in name collision
    assertFailsWith<IllegalArgumentException> {
      SkillImportValidator.parseAndValidate(validMd.replace("quick-cal", "add-appointment"), reserved, allowed)
    }

    // Disallowed action
    assertFailsWith<IllegalArgumentException> {
      SkillImportValidator.parseAndValidate(validMd.replace("calendar.add", "shell.exec"), reserved, allowed)
    }

    // > 3 slots
    assertFailsWith<IllegalArgumentException> {
      SkillImportValidator.parseAndValidate(
        validMd.replace("when=วันเวลา", "when=วันเวลา; place?=สถานที่; note?=หมายเหตุ"),
        reserved,
        allowed,
      )
    }

    // > 600 char instructions
    assertFailsWith<IllegalArgumentException> {
      SkillImportValidator.parseAndValidate(
        validMd.replace("กรอกชื่อนัดและวันเวลาจากข้อความผู้ใช้", "ก".repeat(SkillRecord.MAX_INSTRUCTION_CHARS + 1)),
        reserved,
        allowed,
      )
    }

    // Invalid / missing frontmatter
    assertFailsWith<IllegalArgumentException> {
      SkillImportValidator.parseAndValidate("not frontmatter", reserved, allowed)
    }
    assertFailsWith<IllegalArgumentException> {
      SkillImportValidator.parseAndValidate("---\nname: only-name\n---\nbody", reserved, allowed)
    }
  }

  @Test
  fun skillUrlFetcherRejectsHttpAndRedirects() {
    // Rejects http://
    assertFailsWith<IllegalArgumentException> {
      SkillImportValidator.validateUrl("http://example.com/SKILL.md")
    }
    // Rejects userinfo in host
    assertFailsWith<IllegalArgumentException> {
      SkillImportValidator.validateUrl("https://user:pass@example.com/SKILL.md")
    }
    assertNull(SkillImportValidator.extractHost("http://example.com/SKILL.md"))

    // Accepts valid https:// URL
    assertEquals("https://example.com/SKILL.md", SkillImportValidator.validateUrl("  https://example.com/SKILL.md  "))
    assertEquals("example.com", SkillImportValidator.extractHost("https://example.com/SKILL.md"))

    // Rejects HTTP 3xx redirects
    assertTrue(SkillImportValidator.isRedirectStatus(301))
    assertTrue(SkillImportValidator.isRedirectStatus(302))
    assertTrue(SkillImportValidator.isRedirectStatus(307))
    assertTrue(SkillImportValidator.isRedirectStatus(308))
    assertFalse(SkillImportValidator.isRedirectStatus(200))
  }

  @Test
  fun importCannotTakeABuiltInNameAliasOrToolName() {
    fun import(md: String) = SkillImportValidator.parseAndValidate(md, setOf("record-expense", "รายจ่าย", "ai"), setOf("calendar.add"))
    assertFailsWith<IllegalArgumentException> { import(validMd.replace("name: quick-cal", "name: ai")) }
    assertFailsWith<IllegalArgumentException> { import(validMd.replace("aliases: ด่วน", "aliases: ด่วน, รายจ่าย")) }
    assertFailsWith<IllegalArgumentException> { import(validMd.replace("title: นัดด่วน", "title: Record_Expense")) }
    assertFalse(import(validMd.replace("action:", "readonly: true\naction:")).readOnly)
  }
}
