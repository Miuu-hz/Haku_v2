package com.bbpillow.haku.platform.backup

import android.net.Uri
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.bbpillow.haku.HakuApplication
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.page.BlockWriteOp
import com.bbpillow.haku.page.PageKind
import com.bbpillow.haku.page.PageRecord
import com.bbpillow.haku.page.attachment.AttachmentMeta
import com.bbpillow.haku.page.attachment.SaveResult
import com.bbpillow.haku.page.attachment.attachmentMeta
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Backup → new phone → restore, with attachments. EMULATOR ONLY: step 2 replaces all app data.
 * Run the steps one by one (`am instrument -e class …#step1…`); between 1 and 2 copy files/t.hakubak out, `pm clear`, copy it back.
 * The process restart between 2 and 3 is what applies the restore.
 */
@RunWith(AndroidJUnit4::class)
class BackupAttachmentsDeviceTest {
  private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as HakuApplication
  private val file = File(app.filesDir, "t.hakubak")
  private val code = "test-passphrase-1234"
  private val small = "ข้อความในไฟล์แนบ ราคานม 54 บาท".encodeToByteArray()
  private val big = Random(7).nextBytes(19 * 1024 * 1024)

  @Before fun emulatorOnly() = assumeTrue(Build.HARDWARE == "ranchu")

  @Test fun step1_seedAndBackup() = runBlocking {
    app.graph.io {
      pages.putPage(PageRecord("bk-page", PageKind.NOTE, "หน้าทดสอบสำรอง", createdUtcMs = 1L, updatedUtcMs = 1L))
      val ops = listOf(Triple("note.txt", "text/plain", small), Triple("big.bin", "application/octet-stream", big)).mapIndexed { i, (name, mime, bytes) ->
        val id = (pages.attachments!!.save("bk-page", name, mime, bytes) as SaveResult.Saved).attachmentId
        BlockWriteOp.Upsert(
          BlockRecord("bk-$i", "bk-page", sort = 1024.0 * (i + 1), type = BlockType.FILE, props = AttachmentMeta(id, name, mime, bytes.size.toLong()).encode(), updatedUtcMs = 1L),
        )
      }
      pages.putBlocks("bk-page", ops)
    }
    val out = app.graph.backup.createBackup(Uri.fromFile(file), code)
    assertEquals(2, out.attachmentFileCount)
    assertEquals(0, out.unreadableFileCount)
  }

  @Test fun step2_stageRestoreOnANewPhone() = runBlocking {
    app.graph.io { assertEquals(null, pages.page("bk-page")) }
    assertEquals(BackupRestoreStageOutput.Staged, app.graph.backup.stageRestore(Uri.fromFile(file), code))
  }

  @Test fun step3_attachmentsAreBack() = runBlocking {
    app.graph.purgeAttachmentsAtStart()
    app.graph.io {
      val metas = pages.blocks("bk-page").mapNotNull { it.attachmentMeta() }.associateBy { it.name }
      assertArrayEquals(small, pages.attachments!!.read("bk-page", metas.getValue("note.txt").attachmentId))
      assertEquals(small.decodeToString(), pages.attachments!!.text("bk-page", metas.getValue("note.txt").attachmentId))
      assertArrayEquals(big, pages.attachments!!.read("bk-page", metas.getValue("big.bin").attachmentId))
    }
  }
}
