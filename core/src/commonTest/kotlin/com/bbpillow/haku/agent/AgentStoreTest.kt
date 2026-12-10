package com.bbpillow.haku.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class AgentStoreTest {
  private var n = 0
  private val fs = FakeFileSystem()
  private val store = AgentStore(fs, "/agents".toPath(), newId = { "a${++n}" })

  @Test
  fun startsWithTheTwoBuiltInFoldersAndTheDiarySelected() {
    assertEquals(listOf("ไดอารี่ส่วนตัว", "งานของคุณ"), store.all().map { it.agent.name })
    assertTrue(store.all().all { it.builtIn })
    assertEquals(AgentStore.DIARY, store.selectedId())
    assertTrue(AgentMemory.DiaryRead in store.get(AgentStore.DIARY)!!.agent.memory)
  }

  @Test
  fun userFoldersSurviveAReopenAfterTheBuiltInsSortedByName() {
    store.create(AgentRecord("ร้านกาแฟ", "โปรเจกต์ร้าน", memory = listOf(AgentMemory.Category(listOf("ธุรกิจ", "การตลาด")))))
    store.create(AgentRecord("ข้าวมันไก่", "อีกร้าน", instructions = "ตอบสั้น ๆ"))
    val reopened = AgentStore(fs, "/agents".toPath())
    assertEquals(listOf("ไดอารี่ส่วนตัว", "งานของคุณ", "ข้าวมันไก่", "ร้านกาแฟ"), reopened.all().map { it.agent.name })
    assertEquals(listOf(AgentMemory.Category(listOf("ธุรกิจ", "การตลาด"))), reopened.get("a1")!!.agent.memory)
    assertEquals("ตอบสั้น ๆ", reopened.get("a2")!!.agent.instructions)
  }

  @Test
  fun aBuiltInFolderRenamesAndRemoveResetsItInsteadOfDeleting() {
    store.put(AgentStore.WORK, store.get(AgentStore.WORK)!!.agent.copy(name = "งานร้าน"))
    assertEquals("งานร้าน", store.get(AgentStore.WORK)!!.agent.name)
    assertTrue(store.get(AgentStore.WORK)!!.builtIn)
    store.remove(AgentStore.WORK)
    assertEquals("งานของคุณ", store.get(AgentStore.WORK)!!.agent.name)
  }

  @Test
  fun removingTheSelectedFolderFallsBackToTheDiary() {
    val f = store.create(AgentRecord("ร้านกาแฟ", "โปรเจกต์ร้าน"))
    store.select(f.id)
    assertEquals(f.id, store.selectedId())
    store.remove(f.id)
    assertNull(store.get(f.id))
    assertEquals(AgentStore.DIARY, store.selectedId())
  }

  @Test
  fun aNameAlreadyInUseGetsANumber() {
    store.create(AgentRecord("ร้านกาแฟ", "a"))
    assertEquals("ร้านกาแฟ (2)", store.create(AgentRecord("ร้านกาแฟ", "b")).agent.name)
    assertEquals("ร้านกาแฟ (3)", store.create(AgentRecord("ร้านกาแฟ", "c")).agent.name)
    assertEquals("งานของคุณ (2)", store.create(AgentRecord("งานของคุณ", "d")).agent.name)
    assertEquals("ร้านกาแฟ (3)", AgentStore(fs, "/agents".toPath()).get("a3")!!.agent.name)
  }

  @Test
  fun unknownIdsAreIgnored() {
    store.put("nope", AgentRecord("x", "y"))
    store.select("nope")
    store.remove("../etc")
    assertEquals(2, store.all().size)
    assertEquals(AgentStore.DIARY, store.selectedId())
  }

  @Test
  fun aBrokenFileIsLeftOutNotFatal() {
    fs.createDirectories("/agents".toPath())
    fs.write("/agents/bad.md".toPath()) { writeUtf8("not an agent") }
    assertEquals(2, store.all().size)
  }
}
