package com.bbpillow.haku.skill

import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.CalendarAddArgs
import com.bbpillow.haku.action.ScriptRunOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScriptSkillsTest {
  private val now = 1_762_131_600_000L
  private val tz = 7 * 60

  @Test
  fun allBuiltInScriptSkillsUseScriptRunAndContainNoEval() {
    assertEquals(setOf("loan-payment", "split-bill"), ScriptSkills.ALL.map { it.name }.toSet())
    for (skill in ScriptSkills.ALL) {
      assertEquals(ScriptRunOutput.ACTION, skill.action)
      assertEquals(SkillSource.BUILT_IN, skill.source)
      assertTrue(skill.slots.size <= SkillRecord.MAX_SLOTS)
      val script = ScriptSkills.scriptFor(skill.name)
      assertNotNull(script)
      assertFalse(script.contains("eval("))
      assertFalse(script.contains("Function("))
    }
  }

  @Test
  fun scriptForUnknownReturnsNull() {
    assertNotNull(ScriptSkills.scriptFor("loan-payment"))
    assertNotNull(ScriptSkills.scriptFor("split-bill"))
    assertNull(ScriptSkills.scriptFor("unknown-script"))
    assertNull(ScriptSkills.scriptFor(""))
  }

  @Test
  fun prepareAsksForMissingSlots() {
    val missingLoan = assertIs<SkillCall.AskUser>(
      ScriptSkills.prepare(ScriptSkills.LOAN_PAYMENT, mapOf("principal" to "100000"), now, tz),
    )
    assertTrue(missingLoan.message.contains("ดอกเบี้ย"))
    assertTrue(missingLoan.message.contains("จำนวนงวด"))

    val missingSplit = assertIs<SkillCall.AskUser>(
      ScriptSkills.prepare(ScriptSkills.SPLIT_BILL, mapOf("total" to "500"), now, tz),
    )
    assertTrue(missingSplit.message.contains("จำนวนคน"))
  }

  @Test
  fun prepareBuildsScriptRunRequestWithValuesAndOptionalSlot() {
    val loanCall = assertIs<SkillCall.Propose>(
      ScriptSkills.prepare(
        ScriptSkills.LOAN_PAYMENT,
        mapOf("principal" to "100000", "annualRatePercent" to "5", "months" to "12", "extra" to "drop-me"),
        now,
        tz,
      ),
    )
    assertEquals(ScriptRunOutput.ACTION, loanCall.request.action)
    assertEquals(ActionOrigin.SKILL, loanCall.request.origin)
    assertEquals(
      mapOf(
        "principal" to "100000",
        "annualRatePercent" to "5",
        "months" to "12",
        ScriptRunOutput.KEY_SCRIPT to "loan-payment",
      ),
      loanCall.request.arguments,
    )
    assertTrue(loanCall.request.title.contains("100000"))
    assertTrue(loanCall.request.detail.contains("100000"))
    assertTrue(loanCall.request.detail.contains("12"))

    val splitNoService = assertIs<SkillCall.Propose>(
      ScriptSkills.prepare(
        ScriptSkills.SPLIT_BILL,
        mapOf("total" to "900", "people" to "3"),
        now,
        tz,
      ),
    )
    assertEquals(
      mapOf("total" to "900", "people" to "3", ScriptRunOutput.KEY_SCRIPT to "split-bill"),
      splitNoService.request.arguments,
    )

    val splitWithService = assertIs<SkillCall.Propose>(
      ScriptSkills.prepare(
        ScriptSkills.SPLIT_BILL,
        mapOf("total" to "1000", "people" to "4", "servicePercent" to "10"),
        now,
        tz,
      ),
    )
    assertEquals("10", splitWithService.request.arguments["servicePercent"])
    assertTrue(splitWithService.request.title.contains("10"))

    val nonScript = SkillRecord(
      name = "add-appointment",
      title = "เพิ่มนัด",
      description = "Add appointment",
      instructions = "Call calendar",
      slots = listOf(SkillSlot("title", "ชื่อนัด")),
      action = CalendarAddArgs.ACTION,
    )
    assertNull(ScriptSkills.prepare(nonScript, mapOf("title" to "นัด"), now, tz))
  }
}
