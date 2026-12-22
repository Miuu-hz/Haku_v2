package com.bbpillow.haku.platform.notify

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class AppointmentOfferIdTest {
  /** Reads the sources (most ids are private): the offer's number must appear in no other file of the app. */
  @Test fun offerNotificationIdIsUsedByNoOtherFile() {
    val number = Regex("""\b${AppointmentOfferNotifier.NOTIFICATION_ID}\b""")
    val users = File("src/main/kotlin").walkTopDown()
      .filter { it.extension == "kt" && number.containsMatchIn(it.readText()) }
      .map { it.name }
      .toList()

    assertEquals(listOf("AppointmentOfferNotifier.kt"), users)
  }
}
