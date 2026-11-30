package com.bbpillow.haku.surface.onboarding

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class ProfileSettingsTest {
  private val fs = FakeFileSystem()
  private val file = "/profile/profile.txt".toPath()
  private val store = ProfileStore(fs, file)

  @Test fun missingKeysGiveDefaults() {
    fs.createDirectories("/profile".toPath())
    fs.write(file) { writeUtf8("onboarded=true\nbrief_morning=true\n") }

    val loaded = store.load()

    assertEquals(4, loaded.briefMaxPerDay)
    assertNull(loaded.quietFromMinute)
    assertNull(loaded.quietToMinute)
    assertEquals(emptyList(), loaded.mutedKinds)
  }

  @Test fun settingsRoundTrip() {
    val saved = ProfileRecord(
      briefMaxPerDay = 2,
      quietFromMinute = 22 * 60,
      quietToMinute = 7 * 60 + 30,
      mutedKinds = listOf("TRAVEL", "HEALTH"),
    )

    store.save(saved)

    assertEquals(saved, store.load())
    assertEquals("quiet_from=22:00", fileLine("quiet_from"))
    assertEquals("quiet_to=07:30", fileLine("quiet_to"))
  }

  @Test fun offQuietHoursAreEmptyInFile() {
    store.save(ProfileRecord())
    assertEquals("quiet_from=", fileLine("quiet_from"))
    assertEquals("muted_kinds=", fileLine("muted_kinds"))
    assertEquals(ProfileRecord(), store.load())
  }

  @Test fun kindWithCommaOrNewlineIsDroppedNotWrittenIntoTheCsv() {
    store.save(ProfileRecord(mutedKinds = listOf("A,B", "C", "D\nE", " ")))
    assertEquals(listOf("C"), store.load().mutedKinds)
  }

  @Test fun badValuesFallBackToDefaults() {
    fs.createDirectories("/profile".toPath())
    fs.write(file) { writeUtf8("brief_max_per_day=-3\nquiet_from=25:00\nquiet_to=abc\n") }

    val loaded = store.load()

    assertEquals(4, loaded.briefMaxPerDay)
    assertNull(loaded.quietFromMinute)
    assertNull(loaded.quietToMinute)
  }

  private fun fileLine(key: String): String? =
    fs.read(file) { readUtf8() }.lines().firstOrNull { it.startsWith("$key=") }
}
