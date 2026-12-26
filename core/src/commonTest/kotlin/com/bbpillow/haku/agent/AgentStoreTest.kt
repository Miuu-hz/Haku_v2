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
  fun startsWithTheDiaryBuiltInFolderAndSelected() {
    assertEquals(listOf("ไดอารี่ส่วนตัว"), store.all().map { it.agent.name })
    assertTrue(store.all().all { it.builtIn })
    assertEquals(AgentStore.DIARY, store.selectedId())
    assertTrue(AgentMemory.DiaryRead in store.get(AgentStore.DIARY)!!.agent.memory)
  }

  @Test
  fun userFoldersSurviveAReopenAfterTheBuiltInsSortedByName() {
    store.create(AgentRecord("ร้านกาแฟ", "โปรเจกต์ร้าน", memory = listOf(AgentMemory.Category(listOf("ธุรกิจ", "การตลาด")))))
    store.create(AgentRecord("ข้าวมันไก่", "อีกร้าน", instructions = "ตอบสั้น ๆ"))
    val reopened = AgentStore(fs, "/agents".toPath())
    assertEquals(listOf("ไดอารี่ส่วนตัว", "ข้าวมันไก่", "ร้านกาแฟ"), reopened.all().map { it.agent.name })
    assertEquals(listOf(AgentMemory.Category(listOf("ธุรกิจ", "การตลาด"))), reopened.get("a1")!!.agent.memory)
    assertEquals("ตอบสั้น ๆ", reopened.get("a2")!!.agent.instructions)
  }

  @Test
  fun aBuiltInFolderRenamesAndRemoveResetsItInsteadOfDeleting() {
    store.put(AgentStore.DIARY, store.get(AgentStore.DIARY)!!.agent.copy(name = "สมุดบันทึก"))
    assertEquals("สมุดบันทึก", store.get(AgentStore.DIARY)!!.agent.name)
    assertTrue(store.get(AgentStore.DIARY)!!.builtIn)
    store.remove(AgentStore.DIARY)
    assertEquals("ไดอารี่ส่วนตัว", store.get(AgentStore.DIARY)!!.agent.name)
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
    assertEquals("ไดอารี่ส่วนตัว (2)", store.create(AgentRecord("ไดอารี่ส่วนตัว", "d")).agent.name)
    assertEquals("ร้านกาแฟ (3)", AgentStore(fs, "/agents".toPath()).get("a3")!!.agent.name)
  }

  @Test
  fun unknownIdsAreIgnored() {
    store.put("nope", AgentRecord("x", "y"))
    store.select("nope")
    store.remove("../etc")
    assertEquals(1, store.all().size)
    assertEquals(AgentStore.DIARY, store.selectedId())
  }

  @Test
  fun aBrokenFileIsLeftOutNotFatal() {
    fs.createDirectories("/agents".toPath())
    fs.write("/agents/bad.md".toPath()) { writeUtf8("not an agent") }
    assertEquals(1, store.all().size)
  }

  @Test
  fun selectedWorkWithLeftoverWorkFileFallsBackToDiaryWithoutDeletingFile() {
    val root = "/agents".toPath()
    fs.createDirectories(root)
    val workFile = root / "${AgentStore.WORK}.md"
    fs.write(workFile) { writeUtf8(AgentFormat.write(AgentRecord("งานของคุณ", "เดิม"))) }
    fs.write(root / "selected") { writeUtf8(AgentStore.WORK) }

    assertEquals(listOf(AgentStore.DIARY), store.all().map { it.id })
    assertNull(store.get(AgentStore.WORK))
    assertEquals(AgentStore.DIARY, store.selectedId())
    assertTrue(fs.exists(workFile))
  }
}
