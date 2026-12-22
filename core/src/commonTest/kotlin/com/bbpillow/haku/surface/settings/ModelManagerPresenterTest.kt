package com.bbpillow.haku.surface.settings

import com.bbpillow.haku.capture.diary.AddressForm
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.surface.onboarding.ActiveModel
import com.bbpillow.haku.surface.onboarding.ModelChoice
import com.bbpillow.haku.surface.onboarding.ProfileRecord
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.thinking.GeminiNanoDownloadInput
import com.bbpillow.haku.thinking.GeminiNanoStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem

class ModelManagerPresenterTest {
  private val fs = FakeFileSystem()
  private val store = ProfileStore(fs, "/profile/profile.txt".toPath())
  private val presenter = ModelManagerPresenter(store)

  @Test fun catalogAndImportedStatesReflectDiskActiveAndDownloadProgress() {
    store.save(ProfileRecord(model = ActiveModel.Catalog(ModelChoice.E2B), onboarded = true))
    val installed = listOf(
      InstalledModelRecord(ModelChoice.E2B.fileName, ModelChoice.E2B.bytes, imported = false),
      InstalledModelRecord(ModelChoice.QWEN2_5_1_5B.fileName, ModelChoice.QWEN2_5_1_5B.bytes, imported = false),
      InstalledModelRecord("my-thai-gemma.litertlm", 1_500_000_000L, imported = true),
    )
    val downloading = DownloadProgressInput(ModelChoice.E4B, fraction = 0.42f, paused = true)

    val ui = presenter.load(ramGb = 8, installed = installed, download = downloading)
    assertEquals("Gemma 4 E2B", ui.activeModelLabel)
    assertEquals(5, ui.models.size)

    val e2b = ui.models.first { it.choice == ModelChoice.E2B }
    assertEquals(ModelStatus.ACTIVE, e2b.status)
    assertFalse(e2b.ramWarning)

    val e4b = ui.models.first { it.choice == ModelChoice.E4B }
    assertEquals(ModelStatus.DOWNLOADING, e4b.status)
    assertEquals(0.42f, e4b.downloadFraction)
    assertTrue(e4b.downloadPaused)
    assertTrue(e4b.ramWarning, "8 GB device < 12 GB minRamGb for E4B")

    val g3 = ui.models.first { it.choice == ModelChoice.QWEN2_5_1_5B }
    assertEquals(ModelStatus.DOWNLOADED, g3.status)
    assertFalse(g3.ramWarning)

    val imp = ui.models.first { it.isImported }
    assertEquals("my-thai-gemma", imp.title)
    assertEquals(ModelStatus.DOWNLOADED, imp.status)
    assertEquals("1.5 GB", imp.sizeLabel)
    assertFalse(imp.ramWarning)
  }

  @Test fun embeddingModelDownloadsButNeverBecomesTheActiveChatModel() {
    store.save(ProfileRecord(model = ActiveModel.Catalog(ModelChoice.E2B), onboarded = true))
    val emb = ModelChoice.EMBEDDING_GEMMA_2
    val installed = listOf(
      InstalledModelRecord(ModelChoice.E2B.fileName, ModelChoice.E2B.bytes),
      InstalledModelRecord(emb.fileName, emb.bytes),
    )

    val ui = presenter.setActive(ActiveModel.Catalog(emb), ramGb = 8, installed = installed)
    assertEquals(ActiveModel.Catalog(ModelChoice.E2B), store.load().model)
    assertEquals("Gemma 4 E2B", ui.activeModelLabel)
    assertEquals(ModelStatus.ACTIVE, ui.models.first { it.choice == emb }.status, "on disk = on, no 'use this' button")
    assertEquals(ModelStatus.NOT_DOWNLOADED, presenter.load(8, emptyList()).models.first { it.choice == emb }.status)

    store.save(ProfileRecord(model = ActiveModel.None, onboarded = true))
    presenter.activateIfNoneReady(ActiveModel.Catalog(emb), listOf(InstalledModelRecord(emb.fileName, emb.bytes)))
    assertEquals(ActiveModel.None, store.load().model)

    store.save(ProfileRecord(model = ActiveModel.Catalog(ModelChoice.E2B), onboarded = true))
    presenter.deleteModel(ActiveModel.Catalog(ModelChoice.E2B), 8, listOf(InstalledModelRecord(emb.fileName, emb.bytes)))
    assertEquals(ActiveModel.None, store.load().model, "deleting the chat model never falls back to the embedder")
  }

  @Test fun notDownloadedCatalogShowsRamWarningWhenDeviceRamBelowMin() {
    val ui = presenter.load(ramGb = 6, installed = emptyList(), download = null)
    assertEquals(ModelManagerPresenter.NO_MODEL_LABEL, ui.activeModelLabel)

    val e2b = ui.models.first { it.choice == ModelChoice.E2B }
    assertEquals(ModelStatus.NOT_DOWNLOADED, e2b.status)
    assertTrue(e2b.ramWarning, "6 GB < 8 GB")

    val e4b = ui.models.first { it.choice == ModelChoice.E4B }
    assertEquals(ModelStatus.NOT_DOWNLOADED, e4b.status)
    assertTrue(e4b.ramWarning, "6 GB < 12 GB")

    val g3 = ui.models.first { it.choice == ModelChoice.QWEN2_5_1_5B }
    assertEquals(ModelStatus.NOT_DOWNLOADED, g3.status)
    assertFalse(g3.ramWarning, "6 GB >= 6 GB")
  }

  @Test fun setActiveSwitchesBetweenCatalogAndImportedModels() {
    val installed = listOf(
      InstalledModelRecord(ModelChoice.E2B.fileName, ModelChoice.E2B.bytes, imported = false),
      InstalledModelRecord("custom.litertlm", 800_000_000L, imported = true),
    )
    val afterImportActive = presenter.setActive(
      target = ActiveModel.Imported("custom.litertlm"),
      ramGb = 12,
      installed = installed,
      download = null,
    )
    assertEquals("custom", afterImportActive.activeModelLabel)
    assertEquals(ActiveModel.Imported("custom.litertlm"), store.load().model)
    assertEquals(ModelStatus.ACTIVE, afterImportActive.models.first { it.isImported }.status)
    assertEquals(ModelStatus.DOWNLOADED, afterImportActive.models.first { it.choice == ModelChoice.E2B }.status)
  }

  @Test fun deletingActiveModelFallsBackToAnotherInstalledOrNone() {
    store.save(ProfileRecord(model = ActiveModel.Catalog(ModelChoice.E2B), onboarded = true))

    // 1) Delete active E2B while QWEN2_5_1_5B and an imported model remain -> falls back to QWEN2_5_1_5B
    val remainingAfterE2B = listOf(
      InstalledModelRecord(ModelChoice.QWEN2_5_1_5B.fileName, ModelChoice.QWEN2_5_1_5B.bytes, imported = false),
      InstalledModelRecord("local.litertlm", 900_000_000L, imported = true),
    )
    val state1 = presenter.deleteModel(
      deleted = ActiveModel.Catalog(ModelChoice.E2B),
      ramGb = 12,
      installedAfterDelete = remainingAfterE2B,
      download = null,
    )
    assertEquals(ActiveModel.Catalog(ModelChoice.QWEN2_5_1_5B), store.load().model)
    assertEquals("Qwen2.5 1.5B", state1.activeModelLabel)
    assertEquals(ModelStatus.ACTIVE, state1.models.first { it.choice == ModelChoice.QWEN2_5_1_5B }.status)

    // 2) Delete active QWEN2_5_1_5B while only imported model remains -> falls back to imported
    val remainingOnlyImported = listOf(
      InstalledModelRecord("local.litertlm", 900_000_000L, imported = true),
    )
    val state2 = presenter.deleteModel(
      deleted = ActiveModel.Catalog(ModelChoice.QWEN2_5_1_5B),
      ramGb = 12,
      installedAfterDelete = remainingOnlyImported,
      download = null,
    )
    assertEquals(ActiveModel.Imported("local.litertlm"), store.load().model)
    assertEquals("local", state2.activeModelLabel)
    assertEquals(ModelStatus.ACTIVE, state2.models.first { it.isImported }.status)

    // 3) Delete active imported model when nothing else is installed -> falls back to None
    val state3 = presenter.deleteModel(
      deleted = ActiveModel.Imported("local.litertlm"),
      ramGb = 12,
      installedAfterDelete = emptyList(),
      download = null,
    )
    assertEquals(ActiveModel.None, store.load().model)
    assertEquals(ModelManagerPresenter.NO_MODEL_LABEL, state3.activeModelLabel)
    assertNull(state3.models.firstOrNull { it.status == ModelStatus.ACTIVE })
  }

  @Test fun settingsUpdatesPersistStyleAndLock() {
    val installed = listOf(InstalledModelRecord(ModelChoice.E2B.fileName, ModelChoice.E2B.bytes, imported = false))
    presenter.setParticle(EndingParticle.KA, installed)
    presenter.setAddress(AddressForm.NICKNAME, installed)
    presenter.setNickname("แพรว", installed)
    val s = presenter.setLock(true, installed)

    assertEquals(EndingParticle.KA, s.style.particle)
    assertEquals(AddressForm.NICKNAME, s.style.address)
    assertEquals("แพรว", s.style.nickname)
    assertTrue(s.lockEnabled)
    assertEquals("Gemma 4 E2B", s.activeModelLabel)
    assertTrue(store.load().lockEnabled)
  }

  @Test fun partialPartFileShowsPausedDownloadWhenDownloaderIsNullOrOnAnotherModel() {
    val installed = listOf(
      InstalledModelRecord(ModelChoice.E2B.fileName, bytes = 0L, partBytes = ModelChoice.E2B.bytes / 2),
    )
    val whenNull = presenter.load(ramGb = 12, installed = installed, download = null)
    val e2bNull = whenNull.models.first { it.choice == ModelChoice.E2B }
    assertEquals(ModelStatus.DOWNLOADING, e2bNull.status)
    assertEquals(0.5f, e2bNull.downloadFraction)
    assertTrue(e2bNull.downloadPaused)
    assertEquals(ModelManagerPresenter.NO_MODEL_LABEL, whenNull.activeModelLabel)

    val otherDl = DownloadProgressInput(ModelChoice.E4B, fraction = 0.25f, paused = false)
    val whenOther = presenter.load(ramGb = 12, installed = installed, download = otherDl)
    val e2bOther = whenOther.models.first { it.choice == ModelChoice.E2B }
    assertEquals(ModelStatus.DOWNLOADING, e2bOther.status)
    assertEquals(0.5f, e2bOther.downloadFraction)
    assertTrue(e2bOther.downloadPaused)

    val e4bOther = whenOther.models.first { it.choice == ModelChoice.E4B }
    assertEquals(ModelStatus.DOWNLOADING, e4bOther.status)
    assertEquals(0.25f, e4bOther.downloadFraction)
    assertFalse(e4bOther.downloadPaused)
  }

  @Test fun zeroFractionDownloadErrorWithoutPartBytesStaysNotDownloadedAndShowsMessage() {
    val failed = DownloadProgressInput(ModelChoice.E2B, fraction = 0f, paused = true, error = "พื้นที่ไม่พอ")
    val ui = presenter.load(ramGb = 12, installed = emptyList(), download = failed)
    val e2b = ui.models.first { it.choice == ModelChoice.E2B }
    assertEquals(ModelStatus.NOT_DOWNLOADED, e2b.status)
    assertEquals(0f, e2b.downloadFraction)
    assertFalse(e2b.downloadPaused)
    assertEquals("พื้นที่ไม่พอ", ui.message)
  }

  @Test fun geminiNanoCardIsHiddenWhenUnavailableAndShownPerStatus() {
    val hiddenNull = presenter.load(ramGb = 8, installed = emptyList(), geminiNano = null)
    assertFalse(hiddenNull.models.any { it.ref == ActiveModel.GeminiNano })

    val hiddenUnavailable = presenter.load(
      ramGb = 8,
      installed = emptyList(),
      geminiNano = GeminiNanoDownloadInput(GeminiNanoStatus.UNAVAILABLE),
    )
    assertFalse(hiddenUnavailable.models.any { it.ref == ActiveModel.GeminiNano })

    val downloadable = presenter.load(
      ramGb = 8,
      installed = emptyList(),
      geminiNano = GeminiNanoDownloadInput(GeminiNanoStatus.DOWNLOADABLE),
    )
    val downloadableCard = downloadable.models.first { it.ref == ActiveModel.GeminiNano }
    assertTrue(downloadableCard.isBuiltInSystem)
    assertEquals(ModelManagerPresenter.GEMINI_NANO_TITLE, downloadableCard.title)
    assertEquals(ModelManagerPresenter.GEMINI_NANO_SIZE_LABEL, downloadableCard.sizeLabel)
    assertEquals(ModelStatus.NOT_DOWNLOADED, downloadableCard.status)

    val downloading = presenter.load(
      ramGb = 8,
      installed = emptyList(),
      geminiNano = GeminiNanoDownloadInput(GeminiNanoStatus.DOWNLOADING, fraction = 0.65f),
    )
    val downloadingCard = downloading.models.first { it.ref == ActiveModel.GeminiNano }
    assertEquals(ModelStatus.DOWNLOADING, downloadingCard.status)
    assertEquals(0.65f, downloadingCard.downloadFraction)

    val available = presenter.load(
      ramGb = 8,
      installed = emptyList(),
      geminiNano = GeminiNanoDownloadInput(GeminiNanoStatus.AVAILABLE),
    )
    val availableCard = available.models.first { it.ref == ActiveModel.GeminiNano }
    assertEquals(ModelStatus.DOWNLOADED, availableCard.status)
    assertEquals(ModelManagerPresenter.NO_MODEL_LABEL, available.activeModelLabel)
  }

  @Test fun geminiNanoActivationRespectsAvailabilityAndFallback() {
    store.save(ProfileRecord(model = ActiveModel.None, onboarded = true))

    // Cannot activate Gemini Nano while only DOWNLOADABLE
    val notReady = presenter.setActive(
      target = ActiveModel.GeminiNano,
      ramGb = 8,
      installed = emptyList(),
      geminiNano = GeminiNanoDownloadInput(GeminiNanoStatus.DOWNLOADABLE),
    )
    assertEquals(ActiveModel.None, store.load().model)
    assertEquals(ModelStatus.NOT_DOWNLOADED, notReady.models.first { it.ref == ActiveModel.GeminiNano }.status)

    // Activating when AVAILABLE marks it ACTIVE and updates activeModelLabel
    val activated = presenter.setActive(
      target = ActiveModel.GeminiNano,
      ramGb = 8,
      installed = emptyList(),
      geminiNano = GeminiNanoDownloadInput(GeminiNanoStatus.AVAILABLE),
    )
    assertEquals(ActiveModel.GeminiNano, store.load().model)
    assertEquals(ModelManagerPresenter.GEMINI_NANO_TITLE, activated.activeModelLabel)
    assertEquals(ModelStatus.ACTIVE, activated.models.first { it.ref == ActiveModel.GeminiNano }.status)

    // Downloading a catalog model while Nano is active and AVAILABLE keeps Nano active
    val installedE2b = listOf(InstalledModelRecord(ModelChoice.E2B.fileName, ModelChoice.E2B.bytes))
    presenter.activateIfNoneReady(ActiveModel.Catalog(ModelChoice.E2B), installedE2b, GeminiNanoStatus.AVAILABLE)
    assertEquals(ActiveModel.GeminiNano, store.load().model)

    // If Nano later becomes UNAVAILABLE, activeModelLabel does not claim Nano is ready
    assertEquals(
      ModelManagerPresenter.NO_MODEL_LABEL,
      presenter.activeModelLabel(emptyList(), ActiveModel.GeminiNano, GeminiNanoStatus.UNAVAILABLE),
    )

    // Deleting active Gemma falls back to AVAILABLE Gemini Nano when no other Gemma remains
    store.save(ProfileRecord(model = ActiveModel.Catalog(ModelChoice.E2B), onboarded = true))
    val afterDelete = presenter.deleteModel(
      deleted = ActiveModel.Catalog(ModelChoice.E2B),
      ramGb = 8,
      installedAfterDelete = emptyList(),
      geminiNano = GeminiNanoDownloadInput(GeminiNanoStatus.AVAILABLE),
    )
    assertEquals(ActiveModel.GeminiNano, store.load().model)
    assertEquals(ModelManagerPresenter.GEMINI_NANO_TITLE, afterDelete.activeModelLabel)

    // deleteModel(GeminiNano) is a no-op
    presenter.deleteModel(
      deleted = ActiveModel.GeminiNano,
      ramGb = 8,
      installedAfterDelete = emptyList(),
      geminiNano = GeminiNanoDownloadInput(GeminiNanoStatus.AVAILABLE),
    )
    assertEquals(ActiveModel.GeminiNano, store.load().model)
  }

  @Test fun queuedCardShowsQueuedStatusAndErrorStaysScopedToItsOwnCard() {
    val installed = listOf(
      InstalledModelRecord(ModelChoice.QWEN2_5_1_5B.fileName, bytes = 0L, partBytes = ModelChoice.QWEN2_5_1_5B.bytes / 4),
    )
    val active = DownloadProgressInput(ModelChoice.E2B, fraction = 0.5f, paused = false)
    val ui = presenter.load(
      ramGb = 12,
      installed = installed,
      download = active,
      queued = listOf(ModelChoice.E4B, ModelChoice.QWEN2_5_1_5B),
      downloadErrors = mapOf(ModelChoice.EMBEDDING_GEMMA_2 to "พื้นที่ไม่พอ"),
    )

    val e2b = ui.models.first { it.choice == ModelChoice.E2B }
    assertEquals(ModelStatus.DOWNLOADING, e2b.status)
    assertEquals(0.5f, e2b.downloadFraction)
    assertNull(e2b.error)

    val e4b = ui.models.first { it.choice == ModelChoice.E4B }
    assertEquals(ModelStatus.QUEUED, e4b.status)
    assertEquals(0f, e4b.downloadFraction)
    assertNull(e4b.error)

    val qwen = ui.models.first { it.choice == ModelChoice.QWEN2_5_1_5B }
    assertEquals(ModelStatus.QUEUED, qwen.status)
    assertEquals(0.25f, qwen.downloadFraction)
    assertNull(qwen.error)

    val emb = ui.models.first { it.choice == ModelChoice.EMBEDDING_GEMMA_2 }
    assertEquals(ModelStatus.NOT_DOWNLOADED, emb.status)
    assertEquals("พื้นที่ไม่พอ", emb.error)
  }

  @Test fun nanoCanBeActivatedWhileGemmaIsPartialDownloadingOrQueued() {
    store.save(ProfileRecord(model = ActiveModel.None, onboarded = true))
    val partialE2b = listOf(
      InstalledModelRecord(ModelChoice.E2B.fileName, bytes = 0L, partBytes = ModelChoice.E2B.bytes / 2),
    )
    val downloadingE2b = DownloadProgressInput(ModelChoice.E2B, fraction = 0.5f, paused = false)
    val ui = presenter.setActive(
      target = ActiveModel.GeminiNano,
      ramGb = 8,
      installed = partialE2b,
      download = downloadingE2b,
      queued = listOf(ModelChoice.E4B),
      geminiNano = GeminiNanoDownloadInput(GeminiNanoStatus.AVAILABLE),
    )

    assertEquals(ActiveModel.GeminiNano, store.load().model)
    assertEquals(ModelManagerPresenter.GEMINI_NANO_TITLE, ui.activeModelLabel)
    assertEquals(ModelStatus.ACTIVE, ui.models.first { it.ref == ActiveModel.GeminiNano }.status)
    assertEquals(ModelStatus.DOWNLOADING, ui.models.first { it.choice == ModelChoice.E2B }.status)
    assertEquals(ModelStatus.QUEUED, ui.models.first { it.choice == ModelChoice.E4B }.status)
  }

  @Test fun finishedGemmaDoesNotReplaceActiveAvailableNano() {
    store.save(ProfileRecord(model = ActiveModel.GeminiNano, onboarded = true))
    val installed = listOf(
      InstalledModelRecord(ModelChoice.E2B.fileName, ModelChoice.E2B.bytes),
    )
    presenter.activateIfNoneReady(ActiveModel.Catalog(ModelChoice.E2B), installed, GeminiNanoStatus.AVAILABLE)
    assertEquals(ActiveModel.GeminiNano, store.load().model)
  }

  @Test fun nanoExternalDownloadingExposesRetryFlag() {
    val ui = presenter.load(
      ramGb = 8,
      installed = emptyList(),
      geminiNano = GeminiNanoDownloadInput(GeminiNanoStatus.DOWNLOADING, fraction = 0f),
      nanoOwnedByHaku = false,
    )
    val nano = ui.models.first { it.ref == ActiveModel.GeminiNano }
    assertEquals(ModelStatus.DOWNLOADING, nano.status)
    assertFalse(nano.downloadOwnedByHaku)
  }
}
