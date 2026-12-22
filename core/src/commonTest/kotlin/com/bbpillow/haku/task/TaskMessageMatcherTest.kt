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

  @Test fun matchPriorityPrefersWaitingOverAcceptedAndNewerSentMs() {
    val acceptedNewer = delegatedTask(
      id = "acc",
      code = "A2B3",
      status = TaskStatus.ACCEPTED,
      sentUtcMs = baseTime - 1_000L,
    )
    val waitingOlder = delegatedTask(
      id = "wait-old",
      code = "C4D5",
      status = TaskStatus.WAITING_REPLY,
      sentUtcMs = baseTime - 10_000L,
    )
    val waitingNewer = delegatedTask(
      id = "wait-new",
      code = "E6F7",
      status = TaskStatus.WAITING_REPLY,
      sentUtcMs = baseTime - 5_000L,
    )

    val matchWaiting = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "น้องซี",
        body = "โอเคค่ะ",
        postedUtcMs = baseTime,
      ),
      listOf(acceptedNewer, waitingOlder, waitingNewer),
    )
    assertEquals("wait-new", assertIs<TaskMatchOutput.ReplyMatched>(matchWaiting).taskId)

    val matchWaitingVsAccepted = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "น้องซี",
        body = "โอเคค่ะ",
        postedUtcMs = baseTime,
      ),
      listOf(acceptedNewer, waitingOlder),
    )
    assertEquals("wait-old", assertIs<TaskMatchOutput.ReplyMatched>(matchWaitingVsAccepted).taskId)
  }

  @Test fun ruleBIgnoresNegativeAgeAndRuleABeatsRuleB() {
    val task1 = delegatedTask(id = "t1", assignee = "พี่เอก", code = "H7K2", sentUtcMs = baseTime - 5_000L)
    val task2 = delegatedTask(id = "t2", assignee = "น้องซี", code = "M9P4", sentUtcMs = baseTime - 1_000L)

    // Negative age -> ignored
    val futureSent = delegatedTask(id = "t-future", sentUtcMs = baseTime + 1_000L)
    assertEquals(
      TaskMatchOutput.Ignored,
      TaskMessageMatcher.match(
        TaskNotificationInput("com.google.android.apps.messaging", "Google Messages", "น้องซี", "ได้ค่ะ", baseTime),
        listOf(futureSent),
      ),
    )

    // Rule (a) #H7K2 on task1 beats Rule (b) sender "น้องซี" on task2
    val matched = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "น้องซี",
        body = "ส่งแล้วค่ะ #H7K2",
        postedUtcMs = baseTime,
      ),
      listOf(task1, task2),
    )
    assertEquals("t1", assertIs<TaskMatchOutput.ReplyMatched>(matched).taskId)
  }

  @Test fun liveStreamBroadcastIsIgnoredEvenFromMatchingSenderWithCodeOrTag() {
    val task = delegatedTask(assignee = "น้องซี", code = "H7K2")
    val withCode = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "น้องซี",
        body = "เจอกันในไลฟ์คืนนี้ #H7K2",
        postedUtcMs = baseTime,
      ),
      listOf(task),
    )
    assertEquals(TaskMatchOutput.Ignored, withCode)

    val withTag = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "น้องซี",
        body = "เจอกันในไลฟ์คืนนี้ #กาแฟ",
        postedUtcMs = baseTime,
      ),
      listOf(task),
    )
    assertEquals(TaskMatchOutput.Ignored, withTag)
  }

  @Test fun ruleBMatchesGroupSuffixedSenderAndSharePackageAndRuleAMatchesPhoneOnlyTask() {
    val shareTask = delegatedTask(
      id = "t-share",
      assignee = "น้องซี",
      sentChannel = "LINE",
      sentAppPackage = "share",
    )
    val groupReply = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.facebook.orca",
        appName = "Messenger",
        sender = "คุณน้องซี (ร้านป้าย)",
        body = "รับทราบค่ะ",
        postedUtcMs = baseTime,
      ),
      listOf(shareTask),
    )
    assertEquals("t-share", assertIs<TaskMatchOutput.ReplyMatched>(groupReply).taskId)

    val phoneOnlyTask = TaskRecord(
      id = "t-phone",
      title = "ตามใบส่งของ",
      dueUtcMs = null,
      important = false,
      createdUtcMs = baseTime - 5_000L,
      status = TaskStatus.WAITING_REPLY,
      assigneeName = null,
      assigneePhone = "0812345678",
      code = "H7K2",
      sentChannel = "SMS/RCS",
      sentAppPackage = "messages",
      sentUtcMs = baseTime - 2_000L,
    )
    val phoneReply = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "0812345678",
        body = "ส่งแล้ว #H7K2",
        postedUtcMs = baseTime,
      ),
      listOf(phoneOnlyTask),
    )
    assertEquals("t-phone", assertIs<TaskMatchOutput.ReplyMatched>(phoneReply).taskId)
  }

  @Test fun ruleCIgnoresUrlFragmentsFallsBackToTagTitleAndCapsSender() {
    val urlFragment = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = "ขนส่ง",
        body = "ดูพัสดุ https://example.com/track#abc12",
        postedUtcMs = baseTime,
      ),
      emptyList(),
    )
    assertEquals(TaskMatchOutput.Ignored, urlFragment)

    val longSender = "ผ".repeat(80)
    val tagOnly = TaskMessageMatcher.match(
      TaskNotificationInput(
        packageName = "com.google.android.apps.messaging",
        appName = "Google Messages",
        sender = longSender,
        body = "#กาแฟ",
        postedUtcMs = baseTime,
      ),
      emptyList(),
    )
    val proposal = assertIs<TaskMatchOutput.NewTaskProposal>(tagOnly)
    assertEquals("กาแฟ", proposal.tag)
    assertEquals("กาแฟ", proposal.title)
    assertEquals(TaskRules.MAX_ASSIGNEE_CHARS, proposal.sender.length)
  }

  private fun smsFrom(sender: String, body: String) = TaskNotificationInput(
    packageName = "com.google.android.apps.messaging",
    appName = "Google Messages",
    sender = sender,
    body = body,
    postedUtcMs = baseTime,
  )

  @Test fun ruleBSecondMessageFromSameSenderDoesNotReplaceStoredReply() {
    val answered = delegatedTask(status = TaskStatus.ACCEPTED).copy(replyText = "ได้ค่ะ", replyUtcMs = baseTime - 1_000L)
    assertIs<TaskMatchOutput.Ignored>(TaskMessageMatcher.match(smsFrom("น้องซี", "ขอบคุณค่ะ"), listOf(answered)))
  }

  @Test fun ruleBIgnoresTaskWhoseStatusTheUserSetAwayFromWaitingReply() {
    val inProgress = delegatedTask(status = TaskStatus.IN_PROGRESS)
    assertIs<TaskMatchOutput.Ignored>(TaskMessageMatcher.match(smsFrom("น้องซี", "ทำอยู่ค่ะ"), listOf(inProgress)))
  }

  @Test fun ruleBMayMatchAgainOnlyWhenWaitingReplyAndNoReplyLikeAfterRejectReply() {
    val afterReject = delegatedTask(status = TaskStatus.WAITING_REPLY)
    assertIs<TaskMatchOutput.ReplyMatched>(TaskMessageMatcher.match(smsFrom("น้องซี", "เรื่องอื่นค่ะ"), listOf(afterReject)))
  }

  @Test fun ruleAHashCodeStillUpdatesAnAlreadyAnsweredOpenTask() {
    val answered = delegatedTask(status = TaskStatus.ACCEPTED).copy(replyText = "ได้ค่ะ")
    val out = TaskMessageMatcher.match(smsFrom("ใครก็ได้", "เลื่อนเป็นวันศุกร์ #H7K2"), listOf(answered))
    assertIs<TaskMatchOutput.ReplyMatched>(out)
  }

  @Test fun mailPackagesAreIgnoredEvenWithMatchingCodeOrAssignee() {
    val task = delegatedTask(
      assignee = "น้องซี",
      code = "H7K2",
      sentChannel = "share",
      sentAppPackage = "share",
    )
    val mailPackages = listOf(
      "com.google.android.gm" to "Gmail",
      "com.microsoft.office.outlook" to "Outlook",
      "com.samsung.android.email.provider" to "Samsung Email",
    )
    for ((pkg, appName) in mailPackages) {
      assertEquals(
        TaskMatchOutput.Ignored,
        TaskMessageMatcher.match(
          TaskNotificationInput(pkg, appName, "น้องซี", "รับทราบค่ะ #H7K2", baseTime),
          listOf(task),
        ),
        pkg,
      )
    }
  }

  @Test fun mailWithCodeOfMailTaskMatchesReply() {
    val mailTask = delegatedTask(
      id = "t-mail",
      assignee = "น้องซี",
      code = "H7K2",
      sentChannel = "MAIL",
      sentAppPackage = "mail",
    )

    val byBracket = TaskMessageMatcher.match(
      TaskNotificationInput("com.google.android.gm", "Gmail", "ใครก็ได้", "Re: ไปนัด [H7K2]\nได้เลยครับ", baseTime),
      listOf(mailTask),
    )
    val replyBracket = assertIs<TaskMatchOutput.ReplyMatched>(byBracket)
    assertEquals("t-mail", replyBracket.taskId)
    assertEquals("Gmail", replyBracket.replyApp)

    val byHashCaseInsensitive = TaskMessageMatcher.match(
      TaskNotificationInput("com.microsoft.office.outlook", "Outlook", "ใครก็ได้", "รับทราบค่ะ #h7k2", baseTime),
      listOf(mailTask),
    )
    val replyHash = assertIs<TaskMatchOutput.ReplyMatched>(byHashCaseInsensitive)
    assertEquals("t-mail", replyHash.taskId)
    assertEquals("Outlook", replyHash.replyApp)
  }

  @Test fun mailWithCodeOfSmsTaskIsIgnored() {
    val smsTask = delegatedTask(
      id = "t-sms",
      assignee = "น้องซี",
      code = "H7K2",
      sentChannel = "SMS",
      sentAppPackage = "messages",
    )
    assertEquals(
      TaskMatchOutput.Ignored,
      TaskMessageMatcher.match(
        TaskNotificationInput("com.google.android.gm", "Gmail", "น้องซี", "Re: ไปนัด [H7K2]\nโอเคครับ", baseTime),
        listOf(smsTask),
      ),
    )
  }

  @Test fun mailWithoutCodeOrWithUnmatchedTagOrDoneMailTaskIsIgnored() {
    val mailTask = delegatedTask(
      id = "t-mail",
      assignee = "น้องซี",
      code = "H7K2",
      sentChannel = "MAIL",
      sentAppPackage = "mail",
    )
    val doneMailTask = mailTask.copy(id = "t-mail-done", code = "M9P4", doneUtcMs = baseTime - 1_000L)

    // Matching sender but no code -> Ignored
    assertEquals(
      TaskMatchOutput.Ignored,
      TaskMessageMatcher.match(
        TaskNotificationInput("com.google.android.gm", "Gmail", "น้องซี", "ได้เลยครับ เดี๋ยวไปตามนัด", baseTime),
        listOf(mailTask),
      ),
    )
    // Unmatched #tag -> Ignored (never NewTaskProposal)
    assertEquals(
      TaskMatchOutput.Ignored,
      TaskMessageMatcher.match(
        TaskNotificationInput("com.google.android.gm", "Gmail", "พี่เอก", "ฝากดูเอกสาร #งานใหม่", baseTime),
        listOf(mailTask),
      ),
    )
    // Done MAIL task code -> Ignored
    assertEquals(
      TaskMatchOutput.Ignored,
      TaskMessageMatcher.match(
        TaskNotificationInput("com.samsung.android.email.provider", "Samsung Email", "ใครก็ได้", "Re: งาน [M9P4]", baseTime),
        listOf(doneMailTask),
      ),
    )
  }
}
