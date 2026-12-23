package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.skill.BuiltInSkills
import com.bbpillow.haku.skill.Mention
import com.bbpillow.haku.skill.MentionParser
import com.bbpillow.haku.thinking.device.DeviceCommandParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatHelpTest {
  @Test
  fun queryParsesHelpCommandsAndRejectsOthers() {
    assertEquals("", ChatHelp.query("/help"))
    assertEquals("", ChatHelp.query("  /HELP  "))
    assertEquals("pc", ChatHelp.query("/help pc"))
    assertEquals("pc", ChatHelp.query("/Help   pc  "))
    assertEquals("", ChatHelp.query("/ช่วย"))
    assertEquals("คอม", ChatHelp.query("/ช่วย คอม"))
    assertEquals("", ChatHelp.query("/วิธีใช้"))
    assertEquals("รายจ่าย", ChatHelp.query("/วิธีใช้ รายจ่าย"))

    assertEquals("", ChatHelp.query("@help "))
    assertNull(ChatHelp.query("/helpme"))
    assertNull(ChatHelp.query("/ช่วยด้วย"))
    assertNull(ChatHelp.query("help"))
    assertNull(ChatHelp.query("สวัสดี"))
    assertNull(ChatHelp.query(""))
  }

  @Test
  fun findMatchesByIdThaiKeywordAtPrefixAndFallsBackOnUnknown() {
    assertEquals(ChatHelp.TOPICS, ChatHelp.find(""))
    assertEquals(ChatHelp.TOPICS, ChatHelp.find("   "))

    val byId = ChatHelp.find("pc")
    assertEquals(listOf("pc"), byId.map { it.id })

    val byUpper = ChatHelp.find("PC")
    assertEquals(listOf("pc"), byUpper.map { it.id })

    val byAt = ChatHelp.find("@pc")
    assertEquals(listOf("pc"), byAt.map { it.id })

    val bySlash = ChatHelp.find("/pc")
    assertEquals(listOf("pc"), bySlash.map { it.id })

    val byThai = ChatHelp.find("รายจ่าย")
    assertEquals(listOf("expense"), byThai.map { it.id })

    val byThaiDevice = ChatHelp.find("ไฟฉาย")
    assertEquals(listOf("device"), byThaiDevice.map { it.id })

    val unknown = ChatHelp.find("ไม่มีหัวข้อนี้แน่นอน")
    assertEquals(ChatHelp.TOPICS, unknown)
  }

  @Test
  fun examplesAreCommandsTheAppUnderstands() {
    val appOnly = setOf("@pc", "@ai", "@job") // listed by the app module, not by core
    ChatHelp.TOPICS.flatMap { it.examples }.map { it.text }.filter { it[0] in "@/" && it.substringBefore(' ') !in appOnly }
      .forEach { assertIs<Mention.Skill>(MentionParser.parse(it, BuiltInSkills.ALL), it) }
    ChatHelp.TOPICS.single { it.id == "device" }.examples.forEach { assertNotNull(DeviceCommandParser.parse(it.text), it.text) }
  }

  @Test
  fun topicsHaveUniqueIdsAndAtLeastOneExample() {
    assertEquals(8, ChatHelp.TOPICS.size)
    assertEquals(
      listOf("pc", "job", "diary", "reminders", "expense", "device", "external", "prep"),
      ChatHelp.TOPICS.map { it.id },
    )
    val ids = ChatHelp.TOPICS.map { it.id }
    assertEquals(ids.size, ids.toSet().size)

    ChatHelp.TOPICS.forEach { topic ->
      assertTrue(topic.title.isNotBlank(), "Blank title on ${topic.id}")
      assertTrue(topic.summary.isNotBlank(), "Blank summary on ${topic.id}")
      assertTrue(topic.examples.isNotEmpty(), "No examples on ${topic.id}")
      topic.examples.forEach { ex ->
        assertTrue(ex.text.isNotBlank(), "Blank example text on ${topic.id}")
      }
    }
  }

  @Test
  fun asTextIncludesTitleSummaryNeedsAndEveryExample() {
    val text = ChatHelp.asText(ChatHelp.TOPICS)
    ChatHelp.TOPICS.forEach { topic ->
      assertTrue(topic.title in text, "Missing title for ${topic.id}")
      assertTrue(topic.summary in text, "Missing summary for ${topic.id}")
      topic.needs?.let { needs ->
        assertTrue(needs in text, "Missing needs for ${topic.id}")
      }
      topic.examples.forEach { ex ->
        assertTrue(ex.text in text, "Missing example '${ex.text}' for ${topic.id}")
      }
    }
  }
}
