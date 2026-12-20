package com.bbpillow.haku.network.external

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Pages locked in the app stay out of AI chats exactly as for Haku Desktop, through the real gateway with a live grant. */
class ExternalLockedPageGateTest {
  private val t = CloudScopeRig()

  @AfterTest fun close() = t.close()

  private fun all(replies: List<Triple<String, ExternalToolArgs, ExternalToolOutput>>) = replies.joinToString("\n") { it.third.text }

  @Test fun noCloudToolRevealsAnythingOfALockedPage() {
    t.grantHour()
    val g = t.gateway()
    val text = all(t.sweep { tool, args -> t.chat(g, tool, args) })
    for (m in t.lockedMarkers) assertFalse(m in text, "locked marker leaked: $m")
    assertTrue(t.openMarker in text, "the open page must still be reachable, or this test proves nothing")
  }

  @Test fun lockedIdAnswersLikeAnUnknownIdOnEveryIdTool() {
    t.grantHour()
    val g = t.gateway()
    fun same(tool: ExternalTool, locked: ExternalToolArgs, missing: ExternalToolArgs, lockedId: String, missingId: String) {
      val a = t.chat(g, tool.toolName, locked)
      val b = t.chat(g, tool.toolName, missing)
      assertEquals(a.outcome, b.outcome, tool.toolName)
      assertEquals(a.text.replace(lockedId, "ID"), b.text.replace(missingId, "ID"), tool.toolName)
    }
    same(ExternalTool.READ_ITEM, ExternalToolArgs(itemId = t.lockedPageItem), ExternalToolArgs(itemId = t.missingPageItem), t.lockedPageItem, t.missingPageItem)
    same(ExternalTool.LIST_ATTACHMENTS, ExternalToolArgs(itemId = t.lockedPageItem), ExternalToolArgs(itemId = t.missingPageItem), t.lockedPageItem, t.missingPageItem)
    same(
      ExternalTool.READ_ATTACHMENT_TEXT,
      ExternalToolArgs(itemId = t.lockedPageItem, attachmentId = t.lockedAttachmentId),
      ExternalToolArgs(itemId = t.missingPageItem, attachmentId = t.lockedAttachmentId),
      t.lockedPageItem, t.missingPageItem,
    )
    same(
      ExternalTool.PROPOSE_NOTE,
      ExternalToolArgs(text = "hello", targetPageId = t.lockedPageItem),
      ExternalToolArgs(text = "hello", targetPageId = t.missingPageItem),
      t.lockedPageItem, t.missingPageItem,
    )
    assertTrue(t.rig.store.notes().isEmpty(), "no proposal may be stored for a locked or missing page")
  }

  @Test fun aPageLockedAfterConsentIsRefusedAtOnceAlsoInTheMiddleOfAPagedRead() {
    // a once-grant starts a paged read; the continuation then needs no grant
    t.rig.store.putGrant(ExternalGrantRecord(t.chatConn, "all", t.rig.now + t.hour, once = true, scope = ExternalGrantRecord.SCOPE_READ, allowedTool = "read_item"))
    t.setLocked("p-locked", false)
    val g = t.gateway()
    val first = t.chat(g, "read_item", ExternalToolArgs(itemId = t.lockedPageItem, offset = 0, limit = 20))
    assertEquals(ExternalOutcome.OK, first.outcome)
    val next = Regex("next=(\\d+)").find(first.text)!!.groupValues[1].toInt()
    // continuing works while the page is open ...
    assertEquals(ExternalOutcome.OK, t.chat(g, "read_item", ExternalToolArgs(itemId = t.lockedPageItem, offset = next, limit = 20)).outcome)
    val next2 = next + 20
    // ... and is refused as soon as it is locked
    t.setLocked("p-locked", true)
    val refused = t.chat(g, "read_item", ExternalToolArgs(itemId = t.lockedPageItem, offset = next2, limit = 20))
    assertEquals(ExternalOutcome.NOT_FOUND, refused.outcome)
    assertFalse("LTEXTmk" in refused.text)

    // the same with a live 1-hour grant: a locked id answers like an id that does not exist
    t.grantHour()
    val unknown = t.chat(g, "read_item", ExternalToolArgs(itemId = t.missingPageItem, offset = next2, limit = 20))
    assertEquals(unknown.outcome, refused.outcome)
    assertEquals(unknown.text.replace(t.missingPageItem, "ID"), refused.text.replace(t.lockedPageItem, "ID"))
    t.setLocked("p-locked", false)
    assertTrue("LTEXTmk" in t.chat(g, "read_item", ExternalToolArgs(itemId = t.lockedPageItem)).text)
    t.setLocked("p-locked", true)
    assertFalse("LTEXTmk" in t.chat(g, "read_item", ExternalToolArgs(itemId = t.lockedPageItem)).text)
    assertFalse("LTEXTmk" in all(t.sweep { tool, args -> t.chat(g, tool, args) }))
  }

  @Test fun unlockingLetsThePageThroughAgain() {
    t.grantHour()
    val g = t.gateway()
    assertFalse("LTEXTmk" in t.chat(g, "read_item", ExternalToolArgs(itemId = t.lockedPageItem)).text)
    t.setLocked("p-locked", false)
    val out = t.chat(g, "read_item", ExternalToolArgs(itemId = t.lockedPageItem))
    assertEquals(ExternalOutcome.OK, out.outcome)
    assertTrue("LTEXTmk" in out.text)
    assertTrue("LTITLEmk" in all(t.sweep { tool, args -> t.chat(g, tool, args) }))
  }

  @Test fun theDesktopSlotGivesTheSameLockedResults() {
    t.grantHour()
    val g = t.gateway()
    val desktop = t.sweep { tool, args -> t.desktop(g, tool, args) }
    for (m in t.lockedMarkers) assertFalse(m in all(desktop), "locked marker leaked to desktop: $m")
    assertTrue(t.openMarker in all(desktop))
    val chat = t.sweep { tool, args -> t.chat(g, tool, args) }
    // same outcome for every call that is about a locked or missing page
    for ((d, c) in desktop.zip(chat)) {
      val id = d.second.itemId ?: d.second.targetPageId
      if (id == t.lockedPageItem || id == t.missingPageItem) assertEquals(d.third.outcome, c.third.outcome, "${d.first} $id")
    }
  }
}
