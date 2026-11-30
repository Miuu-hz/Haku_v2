package com.bbpillow.haku.task

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TaskMessageMatcherTest {
  private val baseTime = 1_790_000_000_000L

  private fun delegatedTask(
    id: String = "t1",
    assignee: String = "น้องซี",
    code: String = "H7K2",
    sentChannel: String? = "SMS/RCS",
    sentAppPackage: String? = "messages",
    sentUtcMs: Long? = baseTime - 3 * 86_400_000L,
    doneUtcMs: Long? = null,
    status: TaskStatus = if (doneUtcMs != null) TaskStatus.DONE else TaskStatus.WAITING_REPLY,
  ) = TaskRecord(
    id = id,
    title = "ส่งใบเสนอราคา",
    dueUtcMs = baseTime + 5 * 86_400_000L,
    important = true,
    createdUtcMs = baseTime - 4 * 86_400_000L,
    doneUtcMs = doneUtcMs,
    status = status,
    assigneeName = assignee,
    code = code,
    sentChannel = sentChannel,
    sentAppPackage = sentAppPackage,
    sentUtcMs = sentUtcMs,
  )

  @Test fun ruleAMatchesHashCodeCaseInsensitivelyAcrossEnabledApps() {
    val task = delegatedTask(sentChannel = "SMS/RCS", sentAppPackage = "messages")
    val match = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "jp.naver.line.android",
        appName = "LINE",
        sender = "เพื่อนร่วมงานคนอื่น",
        body = "รับทราบครับ #h7k2 เดี๋ยวส่งวันศุกร์",
        postedUtcMs = baseTime,
      ),
      listOf(task),
    )

    val reply = assertIs<TaskMatchOutput.ReplyMatched>(match)
    assertEquals("t1", reply.taskId)
    assertEquals("รับทราบครับ #h7k2 เดี๋ยวส่งวันศุกร์", reply.replyText)
    assertEquals(baseTime, reply.replyUtcMs)
    assertEquals("LINE", reply.replyApp)
  }

  @Test fun ruleBMatchesAssigneeAndNormalizedKunPrefixInSmsApp() {
    val smsTask = delegatedTask(sentChannel = "SMS", sentAppPackage = null)
    val rcsTask = delegatedTask(id = "t2", sentChannel = "RCS", sentAppPackage = null)

    val direct = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "น้องซี",
        body = "ได้ค่ะ เดี๋ยวจัดการให้",
        postedUtcMs = baseTime,
      ),
      listOf(smsTask),
    )
    assertEquals("t1", assertIs<TaskMatchOutput.ReplyMatched>(direct).taskId)

    val withKun = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.samsung.android.messaging",
        appName = "Samsung Messages",
        sender = "คุณน้องซี",
        body = "โอเคค่ะ",
        postedUtcMs = baseTime,
      ),
      listOf(rcsTask),
    )
    assertEquals("t2", assertIs<TaskMatchOutput.ReplyMatched>(withKun).taskId)
  }

  @Test fun ruleBRejectsCrossAppReplyForSmsTask() {
    val smsTask = delegatedTask(sentChannel = "SMS", sentAppPackage = null)
    val result = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "jp.naver.line.android",
        appName = "LINE",
        sender = "น้องซี",
        body = "ได้ค่ะ เดี๋ยวจัดการให้",
        postedUtcMs = baseTime,
      ),
      listOf(smsTask),
    )
    assertEquals(TaskMatchOutput.Ignored, result)
  }

  @Test fun ruleBMatchesShareSheetLineDefaultAcrossEnabledApps() {
    val sharedTask = delegatedTask(sentChannel = "LINE", sentAppPackage = null)
    val result = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.facebook.orca",
        appName = "Messenger",
        sender = "น้องซี",
        body = "รับงานแล้วนะ",
        postedUtcMs = baseTime,
      ),
      listOf(sharedTask),
    )
    val reply = assertIs<TaskMatchOutput.ReplyMatched>(result)
    assertEquals("t1", reply.taskId)
    assertEquals("Messenger", reply.replyApp)
  }

  @Test fun ruleBEnforcesExactFourteenDayWindow() {
    val sentAt = 1_790_000_000_000L
    val task = delegatedTask(sentUtcMs = sentAt)

    val atBoundary = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "น้องซี",
        body = "รับทราบค่ะ",
        postedUtcMs = sentAt + TaskRules.REPLY_WINDOW_MS,
      ),
      listOf(task),
    )
    assertIs<TaskMatchOutput.ReplyMatched>(atBoundary)

    val pastBoundary = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "น้องซี",
        body = "รับทราบค่ะ",
        postedUtcMs = sentAt + TaskRules.REPLY_WINDOW_MS + 1L,
      ),
      listOf(task),
    )
    assertEquals(TaskMatchOutput.Ignored, pastBoundary)
  }

  @Test fun ruleCCreatesProposalForUnmatchedTagInSmsAppsOnly() {
    val smsThai = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "พี่เอก",
        body = "ฝากเช็กสต็อกเมล็ดกาแฟด้วยครับ #กาแฟ",
        postedUtcMs = baseTime,
      ),
      emptyList(),
    )
    val proposal1 = assertIs<TaskMatchOutput.NewTaskProposal>(smsThai)
    assertEquals("กาแฟ", proposal1.tag)
    assertEquals("ฝากเช็กสต็อกเมล็ดกาแฟด้วยครับ", proposal1.title)
    assertEquals("พี่เอก", proposal1.sender)
    assertEquals("Google Messages", proposal1.appName)

    val samsungCode = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.samsung.android.messaging",
        appName = "Samsung Messages",
        sender = "พี่เอก",
        body = "ฝากส่งเอกสารด้วย #M9P4",
        postedUtcMs = baseTime,
      ),
      emptyList(),
    )
    val proposal2 = assertIs<TaskMatchOutput.NewTaskProposal>(samsungCode)
    assertEquals("M9P4", proposal2.tag)
    assertEquals("ฝากส่งเอกสารด้วย", proposal2.title)

    // Never propose from LINE / Messenger / social apps
    for (pkg in listOf("jp.naver.line.android", "com.facebook.orca", "com.instagram.android")) {
      val social = TaskMessageMatcher.match(
        TaskNotificationInput(
          packageName = pkg,
          appName = pkg,
          sender = "พี่เอก",
          body = "ฝากเช็กสต็อกเมล็ดกาแฟด้วยครับ #กาแฟ",
          postedUtcMs = baseTime,
        ),
        emptyList(),
      )
      assertEquals(TaskMatchOutput.Ignored, social)
    }
  }

  @Test fun ruleCDoesNotProposeForDoneTaskCodeOrPureNumbers() {
    val doneTask = delegatedTask(code = "H7K2", doneUtcMs = baseTime - 1000L)
    val lateDoneReply = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "ใครสักคน",
        body = "ขอบคุณครับ #H7K2",
        postedUtcMs = baseTime,
      ),
      listOf(doneTask),
    )
    assertEquals(TaskMatchOutput.Ignored, lateDoneReply)

    val numericHash = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "ร้านค้า",
        body = "ออเดอร์ #123456 จัดส่งแล้ว",
        postedUtcMs = baseTime,
      ),
      emptyList(),
    )
    assertEquals(TaskMatchOutput.Ignored, numericHash)
  }

  @Test fun ruleDIgnoresOrdinaryMessagesBroadcastsOwnAppAndUnlistedPackages() {
    val task = delegatedTask()
    val inputs = listOf(
      TaskNotificationInput("jp.naver.line.android", "LINE", "คนอื่น", "กินข้าวหรือยัง", baseTime),
      TaskNotificationInput("com.google.android.apps.messaging", "Google Messages", "คนอื่น", "วันนี้ว่างไหม", baseTime),
      TaskNotificationInput("com.instagram.android", "Instagram", "ร้านดัง", "เจอกันในไลฟ์คืนนี้", baseTime),
      TaskNotificationInput("com.bbpillow.haku", "Haku", "น้องซี", "รับทราบ #H7K2", baseTime),
      TaskNotificationInput("com.example.unknown", "Unknown", "น้องซี", "รับทราบ #H7K2", baseTime),
    )
    for (input in inputs) {
      assertEquals(TaskMatchOutput.Ignored, TaskMessageMatcher.match(input, listOf(task)))
    }
  }

  @Test fun replyTextIsCollapsedAndCappedAt200CharsWithoutLoneHighSurrogate() {
    val task = delegatedTask()
    val longBody = "รับทราบ #H7K2\n" + "ข".repeat(186) + "\uD83D\uDE00" + "ข้อความต่อท้ายยาวมาก".repeat(10)
    assertTrue(longBody.length > 250)

    val result = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "jp.naver.line.android",
        appName = "LINE",
        sender = "น้องซี",
        body = longBody,
        postedUtcMs = baseTime,
      ),
      listOf(task),
    )
    val reply = assertIs<TaskMatchOutput.ReplyMatched>(result)
    assertTrue(reply.replyText.length <= TaskRules.MAX_REPLY_CHARS)
    assertFalse('\n' in reply.replyText)
    assertFalse(reply.replyText.last().isHighSurrogate())
  }
}
