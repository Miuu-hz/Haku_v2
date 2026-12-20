package com.bbpillow.haku.network.external

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The two personal-memory switches of the AI chat link: off unless turned on, read at every call, desktop untouched. */
class ExternalCloudMemoryScopeTest {
  private var t = CloudScopeRig()

  @AfterTest fun close() = t.close()

  private fun seen(g: ExternalMemoryGateway) =
    t.sweep { tool, args -> t.chat(g, tool, args) }.joinToString("\n") { it.third.text }

  private fun check(options: CloudMemoryOptions) {
    t.rig.store.putCloudMemory(options)
    t.grantHour()
    val text = seen(t.gateway())
    assertEquals(options.core, t.coreMarker in text, "core $options")
    assertEquals(options.daily, t.dailyMarker in text, "daily $options")
    assertTrue(t.openMarker in text)
  }

  @Test fun bothOffIsTheDefaultAndHidesBothFromEveryTool() {
    assertEquals(CloudMemoryOptions.OFF, t.rig.store.cloudMemory())
    check(CloudMemoryOptions.OFF)
    val g = t.gateway()
    // by id: same answer as an id that does not exist
    for (id in listOf(t.coreItem, t.dailyItem)) {
      val hidden = t.chat(g, "read_item", ExternalToolArgs(itemId = id))
      val unknown = t.chat(g, "read_item", ExternalToolArgs(itemId = t.missingPageItem))
      assertEquals(unknown.outcome, hidden.outcome)
      assertEquals(unknown.text, hidden.text)
    }
    // the categories are absent, and nothing says how many were hidden
    val cats = t.chat(g, "list_items", ExternalToolArgs()).text
    assertFalse("core:" in cats || "daily" in cats, cats)
    for (c in listOf("core:you", "daily", "daily:1970-01-01")) {
      val out = t.chat(g, "list_items", ExternalToolArgs(category = c))
      assertEquals(ExternalOutcome.NOT_FOUND, out.outcome, c)
    }
  }

  @Test fun eachOnAloneAndBothOn() {
    check(CloudMemoryOptions(core = true, daily = false))
    check(CloudMemoryOptions(core = false, daily = true))
    check(CloudMemoryOptions(core = true, daily = true))
  }

  @Test fun turningOffStopsAPagedReadAndAnActiveHourGrantAtOnce() {
    t.rig.store.putCloudMemory(CloudMemoryOptions(core = true, daily = true))
    t.rig.store.putGrant(ExternalGrantRecord(t.chatConn, "all", t.rig.now + t.hour, once = true, scope = ExternalGrantRecord.SCOPE_READ, allowedTool = "read_item"))
    val g = t.gateway()
    val first = t.chat(g, "read_item", ExternalToolArgs(itemId = t.coreItem, offset = 0, limit = 20))
    assertEquals(ExternalOutcome.OK, first.outcome)
    t.rig.store.putCloudMemory(CloudMemoryOptions(core = false, daily = true))
    val next = Regex("next=(\\d+)").find(first.text)!!.groupValues[1].toInt()
    val cont = t.chat(g, "read_item", ExternalToolArgs(itemId = t.coreItem, offset = next, limit = 20))
    assertEquals(ExternalOutcome.NOT_FOUND, cont.outcome)

    t.rig.store.putCloudMemory(CloudMemoryOptions(core = true, daily = true))
    t.grantHour()
    assertTrue(t.coreMarker in t.chat(g, "read_item", ExternalToolArgs(itemId = t.coreItem)).text)
    t.rig.store.putCloudMemory(CloudMemoryOptions(core = false, daily = false))
    assertFalse(t.coreMarker in seen(g))
    assertFalse(t.dailyMarker in seen(g))
  }

  @Test fun turningOnDoesNotSkipConsent() {
    t.rig.store.putCloudMemory(CloudMemoryOptions(core = true, daily = true))
    val out = t.chat(t.gateway(), "read_item", ExternalToolArgs(itemId = t.coreItem))
    assertEquals(ExternalOutcome.NEEDS_CONSENT, out.outcome)
    assertFalse(t.coreMarker in out.text)
  }

  @Test fun unreadableSettingsMeanOff() {
    t.close()
    t = CloudScopeRig { store ->
      store.putCloudMemory(CloudMemoryOptions(core = true, daily = true))
      object : ExternalMemoryRepository by store {
        override fun cloudMemory(): CloudMemoryOptions = throw IllegalStateException("unreadable")
      }
    }
    t.grantHour()
    val text = seen(t.gateway())
    assertFalse(t.coreMarker in text)
    assertFalse(t.dailyMarker in text)
    assertTrue(t.openMarker in text)
  }

  @Test fun desktopSlotKeepsItsFullScopeWhateverTheSwitchesSay() {
    t.rig.store.putCloudMemory(CloudMemoryOptions.OFF)
    t.grantHour()
    val g = t.gateway()
    val text = t.sweep { tool, args -> t.desktop(g, tool, args) }.joinToString("\n") { it.third.text }
    assertTrue(t.coreMarker in text)
    assertTrue(t.dailyMarker in text)
  }

  @Test fun forgetAllResetsToOffAndANewPairingDoesNotTurnThemOn() {
    t.rig.store.putCloudMemory(CloudMemoryOptions(core = true, daily = true))
    assertEquals(CloudMemoryOptions(core = true, daily = true), t.rig.store.cloudMemory())
    t.rig.store.putPcLink(
      PcLinkRecord("0102030405060708090a0b0c0d0e0f10", "d", "n", "AAAAAAAAAAAAAAAAAAAAAA", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", 1L),
      PcLinkSlot.AI_CHAT,
    )
    assertEquals(CloudMemoryOptions(core = true, daily = true), t.rig.store.cloudMemory())
    t.rig.store.clear()
    assertEquals(CloudMemoryOptions.OFF, t.rig.store.cloudMemory())
  }
}
