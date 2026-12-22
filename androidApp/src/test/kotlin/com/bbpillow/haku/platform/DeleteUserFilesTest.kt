package com.bbpillow.haku.platform

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DeleteUserFilesTest {
  private val root = Files.createTempDirectory("haku-wipe").toFile()
  private val filesDir = File(root, "files")
  private val noBackup = File(root, "no_backup")

  @AfterTest fun clean() {
    root.deleteRecursively()
  }

  private fun File.seed() = apply {
    parentFile?.mkdirs()
    writeText("x")
  }

  @Test fun removesPersonalContentAndKeepsTheRest() {
    val gone = listOf(
      "agents/a1/AGENT.md", "attachments/page/1.bin", "memory/days/d.md", "summaries/d.md", "profile.txt", "external-ai/key",
    ).map { File(filesDir, it).seed() } +
      listOf("haku.db", "haku.db-wal", "haku.dbkey", "d11.sealed", "backup.code", "restore-stage/files/profile.txt")
        .map { File(noBackup, it).seed() }
    val kept = listOf(File(noBackup, "meetings/pending.pcm").seed(), File(noBackup, "androidx.work.workdb").seed())

    deleteUserFiles(filesDir, noBackup)

    gone.forEach { assertFalse(it.exists(), it.path) }
    kept.forEach { assertTrue(it.exists(), it.path) }
  }
}
