package com.bbpillow.haku.network.external

import com.bbpillow.haku.memory.CoreFactInput
import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryLevel
import com.bbpillow.haku.memory.MemoryRef
import com.bbpillow.haku.memory.NoteInput
import com.bbpillow.haku.memory.index.IndexRecordInput
import com.bbpillow.haku.memory.index.IndexedMemory
import com.bbpillow.haku.memory.Provenance
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoreMemorySourceTest {
  private val rig = ExternalRig()

  @AfterTest fun close() = rig.close()

  private fun fact(cat: String, text: String, p: Provenance = Provenance.USER_TYPED) =
    rig.memory.writeCoreFact(CoreFactInput(cat, text, p, 1_000L))

  @Test fun onlyCoreInScopeUserWrittenRecordsAreReachable() {
    val mine = fact("you", "ชอบดื่มกาแฟ")
    fact("topics", "ชอบดื่มกาแฟ ที่อื่น")
    // memory refuses EXTERNAL/SYSTEM in core, so plant them in the index directly (defense in depth)
    for ((i, p) in listOf(Provenance.EXTERNAL, Provenance.SYSTEM).withIndex()) {
      val ref = MemoryRef(MemoryLevel.CORE, "you", "x$i")
      rig.index.index(IndexRecordInput(ref.key, "ชอบดื่มกาแฟ ปลอม $i", memory = IndexedMemory(ref, p, 1L)))
    }
    rig.memory.appendDaily(DailyEventInput("ชอบดื่มกาแฟ ในไดอารี", Provenance.USER_TYPED, 2_000L))
    rig.memory.addStanding(NoteInput("ชอบดื่มกาแฟ คำสั่งถาวร", Provenance.USER_TYPED, 3_000L))
    rig.memory.addIntention(NoteInput("ชอบดื่มกาแฟ ตั้งใจ", Provenance.USER_TYPED, 4_000L))

    val hits = rig.source.search(setOf("you"), "กาแฟ", 10)
    assertEquals(1, hits.size)
    assertEquals("you", hits[0].category)
    assertEquals("ชอบดื่มกาแฟ", hits[0].text)
    assertEquals("CORE|you|${mine.id}", hits[0].id)
    assertTrue(rig.source.search(emptySet(), "กาแฟ", 10).isEmpty())
    assertEquals(1, rig.source.search(setOf("you", "topics"), "กาแฟ", 1).size)
  }

  @Test fun readHonoursScopeAndRejectsMalformedIds() {
    val mine = fact("you", "ชอบดื่มกาแฟ")
    val other = fact("topics", "เรื่องอื่น")
    val day = rig.memory.appendDaily(DailyEventInput("ไดอารี", Provenance.USER_TYPED, 2_000L))
    val scope = setOf("you")

    assertEquals("ชอบดื่มกาแฟ", rig.source.read(scope, "CORE|you|${mine.id}")!!.text)
    assertNull(rig.source.read(scope, "CORE|topics|${other.id}"))
    assertNull(rig.source.read(scope, "DAILY|1970-01-01|${day.id}"))
    assertNull(rig.source.read(scope, "STANDING||x"))
    for (bad in listOf("", "garbage", "CORE|you", "CORE|you|nope", "core|you|${mine.id}")) assertNull(rig.source.read(scope, bad), bad)
  }
}
