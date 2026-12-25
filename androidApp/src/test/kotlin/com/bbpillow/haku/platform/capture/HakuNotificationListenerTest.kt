package com.bbpillow.haku.platform.capture

import kotlin.test.Test
import kotlin.test.assertEquals

class HakuNotificationListenerTest {
  @Test
  fun usesMessagingStyleSenderWhenPresentAndNotBlank() {
    assertEquals(
      "คุณบี",
      HakuNotificationListener.resolveTaskSender(personName = "คุณบี", title = "กลุ่มร้านป้าย"),
    )
  }

  @Test
  fun fallsBackToTitleWhenPersonNameMissingOrBlank() {
    assertEquals(
      "คุณบี",
      HakuNotificationListener.resolveTaskSender(personName = null, title = "คุณบี"),
    )
    assertEquals(
      "คุณบี",
      HakuNotificationListener.resolveTaskSender(personName = "   ", title = "คุณบี"),
    )
  }
}
