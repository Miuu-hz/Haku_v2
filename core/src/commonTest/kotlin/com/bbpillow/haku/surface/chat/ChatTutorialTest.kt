package com.bbpillow.haku.surface.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatTutorialTest {
  @Test
  fun pagesAreCompleteAndCommandsMatchHelp() {
    val pages = ChatTutorial.PAGES
    assertEquals(pages.size, pages.map { it.id }.toSet().size)
    val examples = ChatHelp.TOPICS.flatMap { it.examples }.map { it.text }
    pages.forEach { page ->
      assertTrue(listOfNotNull(page.id, page.title, page.body, page.command).none { it.isBlank() }, "Blank text on ${page.id}")
      page.command?.takeIf { it.startsWith("@") }?.let { assertTrue(it in examples, "Not a help example: $it") }
    }
  }

  @Test
  fun indexOfFindsPageAndFallsBackToFirst() {
    assertEquals(1, ChatTutorial.indexOf("pc"))
    assertEquals(0, ChatTutorial.indexOf("nope"))
  }
}
