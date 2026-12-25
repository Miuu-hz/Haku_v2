package com.bbpillow.haku.network.external

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `check_items`: which ids may still be read, without consent and without saying why the others may not. */
class ExternalCheckItemsTest {
  private val t = CloudScopeRig()
  private val g = t.gateway()
  private val open = "PAGE|p-open|page"

  @AfterTest fun close() = t.close()

  private fun check(vararg ids: String) = t.desktop(g, "check_items", ExternalToolArgs(itemIds = ids.toList()))

  private fun readable(vararg ids: String) = ids.joinToString(",", "{\"readable\":[", "]}") { "\"$it\"" }

  @Test fun onlyOpenIdsInAskedOrderWithoutDuplicates() {
    val out = check(t.dailyItem, t.lockedPageItem, open, t.dailyItem, t.missingPageItem, "junk", open)
    assertEquals(ExternalOutcome.OK, out.outcome)
    assertEquals(readable(t.dailyItem, open), out.text)
  }

  @Test fun lockedDeletedHiddenAndUnknownAllAnswerTheSame() {
    val none = readable()
    assertEquals(none, check(t.lockedPageItem).text)
    assertEquals(none, check(t.missingPageItem).text)
    assertEquals(none, check("PAGE|sum-locked|page").text)
    assertEquals(readable(open), check(open).text)
    t.rig.pages.putPage(t.rig.pages.page("p-open")!!.copy(hideTitle = true))
    assertEquals(none, check(open).text)
    t.rig.pages.putPage(t.rig.pages.page("p-open")!!.copy(hideTitle = false))
    t.rig.pages.deletePage("p-open")
    assertEquals(none, check(open).text)
  }

  @Test fun aLockTakesEffectOnTheNextCall() {
    assertEquals(readable(open), check(open).text)
    t.setLocked("p-open", true)
    assertEquals(readable(), check(open).text)
    t.setLocked("p-open", false)
    assertEquals(readable(open), check(open).text)
  }

  @Test fun idsOutsideTheProjectScopeAreAbsent() {
    t.rig.store.putProject(ExternalProjectRecord("core", "core", setOf("you"), ExternalAccess.READ, 1L))
    t.rig.store.putConnection(ExternalConnectionRecord(t.desktopId, "desk", setOf("all", "core"), 1L))
    val out = t.desktop(g, "check_items", ExternalToolArgs(project = "core", itemIds = listOf(open, t.dailyItem, t.coreItem)))
    assertEquals(readable(t.coreItem), out.text)
  }

  @Test fun needsNoGrantSpendsNoneAndLeavesNoLogRow() {
    assertEquals(ExternalOutcome.OK, check(open).outcome)
    assertTrue(t.rig.store.consentRequests().isEmpty())
    t.rig.store.putGrant(
      ExternalGrantRecord(t.desktopId, "all", t.rig.now + t.hour, once = true, scope = ExternalGrantRecord.SCOPE_READ),
    )
    assertEquals(ExternalOutcome.OK, check(open).outcome)
    assertTrue(t.rig.store.log(10).isEmpty())
    assertEquals(ExternalOutcome.OK, t.desktop(g, "read_item", ExternalToolArgs(itemId = open)).outcome)
  }

  @Test fun badArgumentsAreRefusedAndLogged() {
    val bad = listOf(
      null,
      emptyList(),
      List(51) { "x$it" },
      listOf(open, ""),
      listOf("x".repeat(201)),
    )
    for (ids in bad) {
      assertEquals(ExternalOutcome.BAD_REQUEST, t.desktop(g, "check_items", ExternalToolArgs(itemIds = ids)).outcome, "$ids")
    }
    assertEquals(bad.size, t.rig.store.log(10).size)
    assertEquals(ExternalOutcome.OK, check(*Array(50) { "x".repeat(200) }).outcome)
  }

  @Test fun revokedDetachedAndCloudCallersAreRefused() {
    val args = ExternalToolArgs(itemIds = listOf(open))
    assertEquals(ExternalOutcome.DENIED, t.chat(g, "check_items", args).outcome)
    assertEquals(ExternalOutcome.DENIED, t.desktop(g, "check_items", args.copy(project = "nope")).outcome)
    t.rig.store.revokeConnection(t.desktopId)
    assertEquals(ExternalOutcome.REVOKED, t.desktop(g, "check_items", args).outcome)
  }
}
