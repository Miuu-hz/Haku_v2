package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.action.ActionDecision
import com.bbpillow.haku.action.ActionHandler
import com.bbpillow.haku.action.ActionResultOutput
import com.bbpillow.haku.action.ActionStatus
import com.bbpillow.haku.action.AuditRecord
import com.bbpillow.haku.action.CheckInActionHandler
import com.bbpillow.haku.action.DefaultActionGate
import com.bbpillow.haku.action.PermissionLevel
import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryFormat
import com.bbpillow.haku.memory.MemoryRecord
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.MemoryRepository
import com.bbpillow.haku.memory.NoteInput
import com.bbpillow.haku.memory.PromotionTarget
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.thinking.device.DeviceActionIds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

private class StubDeviceHandler(
  override val action: String,
  override val level: PermissionLevel,
  private val result: ActionResultOutput = ActionResultOutput(ok = true, message = "ทำแล้ว: $action"),
) : ActionHandler {
  var runs = 0
  val lastArgs = mutableListOf<Map<String, String>>()

  override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
    runs++
    lastArgs += arguments
    return result
  }
}

private class FakeCheckInMemory : MemoryRepository {
  val daily = mutableListOf<DailyEventInput>()

  override fun appendDaily(input: DailyEventInput): MemoryRecord {
    daily += input
    return MemoryRecord("d-${daily.size}", input.text, input.provenance, input.atEpochMs)
  }

  override fun readDay(day: String): List<MemoryRecord> = emptyList()
  override fun deleteDaily(day: String, id: String): Boolean = false
  override fun listDays(): List<String> = emptyList()
  override fun find(ref: MemoryRef): MemoryRecord? = null
  override fun promote(from: MemoryRef, to: PromotionTarget): MemoryRecord? = null
  override fun writeCoreFact(input: CoreFactInput): MemoryRecord = error("unused")
  override fun updateCoreFact(category: String, id: String, newText: String): MemoryRecord? = null
  override fun deleteCoreFact(category: String, id: String): Boolean = false
  override fun readCategory(category: String): List<MemoryRecord> = emptyList()
  override fun listCategories() = emptyList<com.bbpillow.haku.memory.CategorySummary>()
  override fun deleteCategory(category: String): Boolean = false
  override fun addStanding(input: NoteInput): MemoryRecord = error("unused")
  override fun readStanding(): List<MemoryRecord> = emptyList()
  override fun deleteStanding(id: String): Boolean = false
  override fun addIntention(input: NoteInput): MemoryRecord = error("unused")
  override fun readIntentions(): List<MemoryRecord> = emptyList()
  override fun updateIntention(id: String, newText: String): MemoryRecord? = null
  override fun deleteIntention(id: String): Boolean = false
  override fun writeDreamReport(day: String, text: String) {}
  override fun readDreamReport(day: String): String? = null
  override fun listDreamDays(): List<String> = emptyList()
  override fun deleteAll() { daily.clear() }
}

class DeviceCommandTest {
  @Test
  fun deviceCommandRoutesThroughActionGateLevels() = runTest {
    val memory = FakeCheckInMemory()
    val nowMs = 1_790_000_000_000L
    val notifyIds = listOf(
      DeviceActionIds.TORCH,
      DeviceActionIds.TIMER,
      DeviceActionIds.VOLUME,
      DeviceActionIds.OPEN_SETTINGS,
    )
    val confirmIds = listOf(
      DeviceActionIds.ALARM,
      DeviceActionIds.SILENT,
      DeviceActionIds.OPEN_APP,
      DeviceActionIds.DIAL,
      DeviceActionIds.SMS,
      DeviceActionIds.OPEN_LINK,
      DeviceActionIds.ADD_CONTACT,
      DeviceActionIds.COMPOSE_EMAIL,
      DeviceActionIds.SHOW_MAP,
    )
    val stubs = (notifyIds.map { StubDeviceHandler(it, PermissionLevel.NOTIFY) } +
      confirmIds.map { StubDeviceHandler(it, PermissionLevel.CONFIRM) }).associateBy { it.action }
    val checkInHandler = CheckInActionHandler(memory, nowPlace = { "ออฟฟิศ" }, clock = { nowMs })
    val audits = mutableListOf<AuditRecord>()
    var nextId = 1
    val gate = DefaultActionGate(
      handlers = stubs.values.toList() + checkInHandler,
      onAudit = { audits += it },
      clock = { nowMs },
      newId = { "act-${nextId++}" },
    )
    val handler = DeviceCommandHandler(gate)

    // NOTIFY commands run immediately and return Ran result message
    val notifyInputs = listOf(
      "เปิดไฟฉาย" to DeviceActionIds.TORCH,
      "จับเวลา 5 นาที" to DeviceActionIds.TIMER,
      "เพิ่มเสียง" to DeviceActionIds.VOLUME,
      "เปิดการตั้งค่า bluetooth" to DeviceActionIds.OPEN_SETTINGS,
    )
    for ((text, id) in notifyInputs) {
      val out = assertNotNull(handler.tryHandle(text), "Expected output for $text")
      assertEquals(ChatAnswerSource.RETRIEVAL, out.source)
      assertEquals(1, stubs.getValue(id).runs, "NOTIFY handler $id should run immediately")
    }
    assertTrue(gate.proposals.value.isEmpty(), "NOTIFY commands should not leave PENDING cards")

    // CONFIRM commands create PENDING cards and never run until confirmed
    val confirmInputs = listOf(
      "ตั้งปลุก 07:00" to DeviceActionIds.ALARM,
      "เปิดโหมดสั่น" to DeviceActionIds.SILENT,
      "เปิดแอป Line" to DeviceActionIds.OPEN_APP,
      "โทรหา 081-234-5678" to DeviceActionIds.DIAL,
      "ส่งข้อความหา 0812345678 ว่า สวัสดี" to DeviceActionIds.SMS,
      "เปิดลิงก์ https://example.com/path" to DeviceActionIds.OPEN_LINK,
      "เพิ่มเบอร์ สมชาย 0812345678" to DeviceActionIds.ADD_CONTACT,
      "เขียนอีเมลถึง a@b.com เรื่อง ประชุม" to DeviceActionIds.COMPOSE_EMAIL,
      "เปิดแผนที่ สยามพารากอน" to DeviceActionIds.SHOW_MAP,
    )
    for ((text, id) in confirmInputs) {
      val out = assertNotNull(handler.tryHandle(text), "Expected output for $text")
      val proposalId = assertNotNull(out.actionId)
      val proposal = gate.proposals.value.first { it.id == proposalId }
      assertEquals(ActionStatus.PENDING, proposal.status)
      assertEquals(PermissionLevel.CONFIRM, proposal.level)
      assertEquals(0, stubs.getValue(id).runs, "CONFIRM handler $id must not run before confirm")
    }

    // OpenLink card shows destination host
    val linkProposal = gate.proposals.value.first { it.request.action == DeviceActionIds.OPEN_LINK }
    assertTrue("example.com" in linkProposal.request.title)

    // CheckIn goes through CONFIRM and appends USER_TYPED daily line on confirm
    val checkInOut = assertNotNull(handler.tryHandle("เช็คอิน"))
    val checkInId = assertNotNull(checkInOut.actionId)
    assertTrue(memory.daily.isEmpty(), "CheckIn must not write before confirm")

    val confirmedCheckIn = assertNotNull(gate.confirm(checkInId))
    assertEquals(ActionStatus.DONE, confirmedCheckIn.status)
    assertEquals(1, memory.daily.size)
    assertEquals("เช็คอินที่ ออฟฟิศ", memory.daily.single().text)
    assertEquals(Provenance.USER_TYPED, memory.daily.single().provenance)
    assertEquals(nowMs, memory.daily.single().atEpochMs)

    // Disallowed link schemes or non-commands return null
    assertNull(handler.tryHandle("เปิดลิงก์ javascript:alert(1)"))
    assertNull(handler.tryHandle("เมื่อวานโทรหาแม่"))
    assertTrue(audits.isNotEmpty())
  }
}
