package com.bbpillow.haku.surface.settings

import com.bbpillow.haku.capture.diary.AddressForm
import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.surface.onboarding.ActiveModel
import com.bbpillow.haku.surface.onboarding.ModelChoice
import com.bbpillow.haku.surface.onboarding.ModelKind
import com.bbpillow.haku.surface.onboarding.OnboardingPresenter
import com.bbpillow.haku.surface.onboarding.ProfileRepository
import com.bbpillow.haku.surface.onboarding.ProfileStore
import com.bbpillow.haku.thinking.GeminiNanoDownloadInput
import com.bbpillow.haku.thinking.GeminiNanoStatus
import kotlin.math.round

/** One `.litertlm` file (or catalog `.part` partial download) present on disk in the app's models or imports folder. */
data class InstalledModelRecord(
  val fileName: String,
  val bytes: Long,
  val imported: Boolean = false,
  val partBytes: Long = 0L,
)

/** Live download progress for a catalog model from the platform downloader. */
data class DownloadProgressInput(
  val choice: ModelChoice,
  val fraction: Float,
  val paused: Boolean,
  val done: Boolean = false,
  val error: String? = null,
)

enum class ModelStatus {
  NOT_DOWNLOADED,
  QUEUED,
  DOWNLOADING,
  DOWNLOADED,
  ACTIVE,
}

/** One card in the "AI ในเครื่อง" list (built-in catalog model or user-imported `.litertlm` file). */
data class ModelCardItem(
  val ref: ActiveModel,
  val choice: ModelChoice?,
  val fileName: String,
  val title: String,
  val sizeLabel: String,
  val note: String?,
  val minRamGb: Int?,
  val ramWarning: Boolean,
  val status: ModelStatus,
  val downloadFraction: Float = 0f,
  val downloadPaused: Boolean = false,
  val isImported: Boolean = false,
  val isBuiltInSystem: Boolean = false,
  val error: String? = null,
  val downloadOwnedByHaku: Boolean = true,
)

data class ModelManagerUiState(
  val ramGb: Int,
  val activeModel: ActiveModel,
  val activeModelLabel: String,
  val models: List<ModelCardItem>,
  val importingFileName: String? = null,
  val importFraction: Float = 0f,
  val message: String? = null,
)

data class SettingsUiState(
  val activeModelLabel: String,
  val style: DiaryStyle,
  val stylePreview: String,
  val lockEnabled: Boolean,
  val message: String? = null,
  /** P5.2 "สรุปประจำวัน": off by default; times as local "HH:MM". */
  val morningBriefOn: Boolean = false,
  val morningBriefTime: String = DailyBrief.formatMinute(DailyBrief.MORNING_DEFAULT_MINUTE),
  val eveningBriefOn: Boolean = false,
  val eveningBriefTime: String = DailyBrief.formatMinute(DailyBrief.EVENING_DEFAULT_MINUTE),
  val afternoonBriefOn: Boolean = false,
  val afternoonBriefTime: String = DailyBrief.formatMinute(DailyBrief.AFTERNOON_DEFAULT_MINUTE),
)

/**
 * Pure state assembly for Settings ("ตั้งค่า") and the on-device AI model manager ("AI ในเครื่อง").
 * File listing, HTTP downloads, SAF file copies and biometric prompts happen in `androidApp` and report in as values.
 */
// ponytail: one presenter owns both Settings and Model Manager; installed files come in as a plain list from androidApp.
class ModelManagerPresenter(
  private val profile: ProfileRepository,
) {
  fun loadSettings(
    installed: List<InstalledModelRecord>,
    message: String? = null,
    nanoStatus: GeminiNanoStatus = GeminiNanoStatus.UNAVAILABLE,
  ): SettingsUiState {
    val saved = profile.load()
    return SettingsUiState(
      activeModelLabel = activeModelLabel(installed, saved.model, nanoStatus),
      style = saved.style,
      stylePreview = OnboardingPresenter.preview(saved.style),
      lockEnabled = saved.lockEnabled,
      message = message,
      morningBriefOn = saved.morningBriefOn,
      morningBriefTime = DailyBrief.formatMinute(saved.morningBriefMinute),
      eveningBriefOn = saved.eveningBriefOn,
      eveningBriefTime = DailyBrief.formatMinute(saved.eveningBriefMinute),
      afternoonBriefOn = saved.afternoonBriefOn,
      afternoonBriefTime = DailyBrief.formatMinute(saved.afternoonBriefMinute),
    )
  }

  /** Call with true only after the OS granted POST_NOTIFICATIONS; the scheduler reads the saved profile. */
  fun setBrief(
    kind: BriefKind,
    on: Boolean,
    installed: List<InstalledModelRecord>,
    nanoStatus: GeminiNanoStatus = GeminiNanoStatus.UNAVAILABLE,
  ): SettingsUiState {
    val cur = profile.load()
    val updated = when (kind) {
      BriefKind.MORNING -> cur.copy(morningBriefOn = on)
      BriefKind.AFTERNOON -> cur.copy(
        afternoonBriefOn = on,
        afternoonInviteDismissed = if (on) true else cur.afternoonInviteDismissed,
      )
      BriefKind.EVENING -> cur.copy(eveningBriefOn = on)
    }
    profile.save(updated)
    return loadSettings(installed, nanoStatus = nanoStatus)
  }

  fun setBriefTime(
    kind: BriefKind,
    minuteOfDay: Int,
    installed: List<InstalledModelRecord>,
    nanoStatus: GeminiNanoStatus = GeminiNanoStatus.UNAVAILABLE,
  ): SettingsUiState {
    val m = minuteOfDay.coerceIn(0, 24 * 60 - 1)
    val cur = profile.load()
    val updated = when (kind) {
      BriefKind.MORNING -> cur.copy(morningBriefMinute = m)
      BriefKind.AFTERNOON -> cur.copy(afternoonBriefMinute = m)
      BriefKind.EVENING -> cur.copy(eveningBriefMinute = m)
    }
    profile.save(updated)
    return loadSettings(installed, nanoStatus = nanoStatus)
  }

  fun dismissAfternoonInvite(
    installed: List<InstalledModelRecord>,
    nanoStatus: GeminiNanoStatus = GeminiNanoStatus.UNAVAILABLE,
  ): SettingsUiState {
    val cur = profile.load()
    if (!cur.afternoonInviteDismissed) {
      profile.save(cur.copy(afternoonInviteDismissed = true))
    }
    return loadSettings(installed, nanoStatus = nanoStatus)
  }

  fun setParticle(
    particle: EndingParticle,
    installed: List<InstalledModelRecord>,
    nanoStatus: GeminiNanoStatus = GeminiNanoStatus.UNAVAILABLE,
  ): SettingsUiState {
    val cur = profile.load()
    profile.save(cur.copy(style = cur.style.copy(particle = particle)))
    return loadSettings(installed, nanoStatus = nanoStatus)
  }

  fun setAddress(
    address: AddressForm,
    installed: List<InstalledModelRecord>,
    nanoStatus: GeminiNanoStatus = GeminiNanoStatus.UNAVAILABLE,
  ): SettingsUiState {
    val cur = profile.load()
    profile.save(cur.copy(style = cur.style.copy(address = address)))
    return loadSettings(installed, nanoStatus = nanoStatus)
  }

  fun setNickname(
    nickname: String,
    installed: List<InstalledModelRecord>,
    nanoStatus: GeminiNanoStatus = GeminiNanoStatus.UNAVAILABLE,
  ): SettingsUiState {
    val cur = profile.load()
    profile.save(cur.copy(style = cur.style.copy(nickname = nickname.take(ProfileStore.MAX_NICKNAME))))
    return loadSettings(installed, nanoStatus = nanoStatus)
  }

  fun setLock(
    enabled: Boolean,
    installed: List<InstalledModelRecord>,
    nanoStatus: GeminiNanoStatus = GeminiNanoStatus.UNAVAILABLE,
  ): SettingsUiState {
    val cur = profile.load()
    profile.save(cur.copy(lockEnabled = enabled))
    return loadSettings(installed, nanoStatus = nanoStatus)
  }

  fun load(
    ramGb: Int,
    installed: List<InstalledModelRecord>,
    download: DownloadProgressInput? = null,
    importingFileName: String? = null,
    importFraction: Float = 0f,
    message: String? = null,
    geminiNano: GeminiNanoDownloadInput? = null,
    queued: List<ModelChoice> = emptyList(),
    downloadErrors: Map<ModelChoice, String> = emptyMap(),
    nanoOwnedByHaku: Boolean = true,
  ): ModelManagerUiState {
    val saved = profile.load()
    val catalogFiles = ModelChoice.entries.map { it.fileName }.toSet()
    val nanoStatus = geminiNano?.status ?: GeminiNanoStatus.UNAVAILABLE

    val nanoCards = if (geminiNano == null || nanoStatus == GeminiNanoStatus.UNAVAILABLE) {
      emptyList()
    } else {
      val cardStatus = when (nanoStatus) {
        GeminiNanoStatus.UNAVAILABLE -> ModelStatus.NOT_DOWNLOADED
        GeminiNanoStatus.DOWNLOADABLE -> ModelStatus.NOT_DOWNLOADED
        GeminiNanoStatus.DOWNLOADING -> ModelStatus.DOWNLOADING
        GeminiNanoStatus.AVAILABLE -> if (saved.model == ActiveModel.GeminiNano) ModelStatus.ACTIVE else ModelStatus.DOWNLOADED
      }
      listOf(
        ModelCardItem(
          ref = ActiveModel.GeminiNano,
          choice = null,
          fileName = "",
          title = GEMINI_NANO_TITLE,
          sizeLabel = GEMINI_NANO_SIZE_LABEL,
          note = GEMINI_NANO_NOTE,
          minRamGb = null,
          ramWarning = false,
          status = cardStatus,
          downloadFraction = if (cardStatus == ModelStatus.DOWNLOADING) geminiNano.fraction.coerceIn(0f, 1f) else 0f,
          downloadPaused = false,
          isImported = false,
          isBuiltInSystem = true,
          error = geminiNano.error,
          downloadOwnedByHaku = if (cardStatus == ModelStatus.DOWNLOADING) nanoOwnedByHaku else true,
        )
      )
    }

    val catalogCards = ModelChoice.entries.map { choice ->
      val entry = installed.firstOrNull { !it.imported && it.fileName == choice.fileName }
      val record = entry?.takeIf { it.bytes > 0L }
      val partBytes = entry?.partBytes?.coerceAtLeast(0L) ?: 0L
      val isInstalled = record != null
      val dl = download?.takeIf {
        it.choice == choice && !it.done && !(it.fraction <= 0f && it.error != null && partBytes == 0L)
      }
      val isQueued = !isInstalled && choice in queued && (dl == null || dl.paused)
      val hasPartial = !isInstalled && !isQueued && (dl != null || partBytes > 0L)
      val status = when {
        // ponytail: an embedding model has no "use this" choice; once on disk it is simply on (ACTIVE hides the button)
        isInstalled && choice.kind == ModelKind.EMBEDDING -> ModelStatus.ACTIVE
        isInstalled && saved.model == ActiveModel.Catalog(choice) -> ModelStatus.ACTIVE
        isInstalled -> ModelStatus.DOWNLOADED
        isQueued -> ModelStatus.QUEUED
        hasPartial -> ModelStatus.DOWNLOADING
        else -> ModelStatus.NOT_DOWNLOADED
      }
      val fraction = when {
        hasPartial -> (dl?.fraction?.takeIf { it > 0f } ?: (partBytes.toFloat() / choice.bytes)).coerceIn(0f, 1f)
        isQueued && partBytes > 0L -> (partBytes.toFloat() / choice.bytes).coerceIn(0f, 1f)
        else -> 0f
      }
      val cardError = downloadErrors[choice] ?: download?.takeIf { it.choice == choice }?.error
      ModelCardItem(
        ref = ActiveModel.Catalog(choice),
        choice = choice,
        fileName = choice.fileName,
        title = choice.title,
        sizeLabel = formatSize(record?.bytes ?: choice.bytes),
        note = choice.note,
        minRamGb = choice.minRamGb,
        ramWarning = ramGb < choice.minRamGb,
        status = status,
        downloadFraction = fraction,
        downloadPaused = if (hasPartial) (dl?.paused ?: true) else false,
        isImported = false,
        error = cardError,
      )
    }

    val importedCards = installed
      .filter { it.bytes > 0L && (it.imported || it.fileName !in catalogFiles) }
      .map { record ->
        val ref = ActiveModel.Imported(record.fileName)
        ModelCardItem(
          ref = ref,
          choice = null,
          fileName = record.fileName,
          title = displayNameOf(record.fileName),
          sizeLabel = formatSize(record.bytes),
          note = null,
          minRamGb = null,
          ramWarning = false,
          status = if (saved.model == ref) ModelStatus.ACTIVE else ModelStatus.DOWNLOADED,
          isImported = true,
        )
      }

    return ModelManagerUiState(
      ramGb = ramGb,
      activeModel = saved.model,
      activeModelLabel = activeModelLabel(installed, saved.model, nanoStatus),
      models = nanoCards + catalogCards + importedCards,
      importingFileName = importingFileName,
      importFraction = importFraction.coerceIn(0f, 1f),
      message = message ?: download?.error ?: geminiNano?.error,
    )
  }

  /** Marks [target] as the active model in [ProfileRepository] and returns the updated state. */
  fun setActive(
    target: ActiveModel,
    ramGb: Int,
    installed: List<InstalledModelRecord>,
    download: DownloadProgressInput? = null,
    geminiNano: GeminiNanoDownloadInput? = null,
    queued: List<ModelChoice> = emptyList(),
    downloadErrors: Map<ModelChoice, String> = emptyMap(),
    nanoOwnedByHaku: Boolean = true,
  ): ModelManagerUiState {
    val cur = profile.load()
    val canActivate = when (target) {
      ActiveModel.GeminiNano -> geminiNano?.status == GeminiNanoStatus.AVAILABLE
      else -> isChat(target)
    }
    if (canActivate) profile.save(cur.copy(model = target))
    return load(
      ramGb = ramGb,
      installed = installed,
      download = download,
      geminiNano = geminiNano,
      queued = queued,
      downloadErrors = downloadErrors,
      nanoOwnedByHaku = nanoOwnedByHaku,
    )
  }

  /** If no installed model is currently active, activates [candidate] once it finishes downloading or importing. */
  fun activateIfNoneReady(
    candidate: ActiveModel,
    installed: List<InstalledModelRecord>,
    nanoStatus: GeminiNanoStatus = GeminiNanoStatus.UNAVAILABLE,
  ) {
    if (!isChat(candidate)) return
    if (candidate == ActiveModel.GeminiNano && nanoStatus != GeminiNanoStatus.AVAILABLE) return
    val otherInstalled = installed.filterNot { matches(it, candidate, ModelChoice.entries.map { c -> c.fileName }.toSet()) }
    if (!isReady(profile.load().model, otherInstalled, nanoStatus)) {
      val cur = profile.load()
      profile.save(cur.copy(model = candidate))
    }
  }

  /**
   * Updates the active model when [deleted] is removed. If [deleted] was active, falls back to another installed
   * catalog or imported model, else [ActiveModel.GeminiNano] if available, else [ActiveModel.None]. Never touches memory or diary stores.
   */
  fun deleteModel(
    deleted: ActiveModel,
    ramGb: Int,
    installedAfterDelete: List<InstalledModelRecord>,
    download: DownloadProgressInput? = null,
    geminiNano: GeminiNanoDownloadInput? = null,
    queued: List<ModelChoice> = emptyList(),
    downloadErrors: Map<ModelChoice, String> = emptyMap(),
    nanoOwnedByHaku: Boolean = true,
  ): ModelManagerUiState {
    if (deleted == ActiveModel.GeminiNano) {
      return load(
        ramGb = ramGb,
        installed = installedAfterDelete,
        download = download,
        geminiNano = geminiNano,
        queued = queued,
        downloadErrors = downloadErrors,
        nanoOwnedByHaku = nanoOwnedByHaku,
      )
    }
    val cur = profile.load()
    val catalogFiles = ModelChoice.entries.map { it.fileName }.toSet()
    val remaining = installedAfterDelete.filterNot { (it.bytes <= 0L && it.partBytes <= 0L) || matches(it, deleted, catalogFiles) }
    if (cur.model == deleted) {
      val nextCatalog = ModelChoice.entries.firstOrNull { c ->
        c.kind == ModelKind.CHAT && remaining.any { !it.imported && it.fileName == c.fileName && it.bytes > 0L }
      }?.let { ActiveModel.Catalog(it) }
      val nextImported = remaining.firstOrNull { it.bytes > 0L && (it.imported || it.fileName !in catalogFiles) }
        ?.let { ActiveModel.Imported(it.fileName) }
      val nextNano = ActiveModel.GeminiNano.takeIf { geminiNano?.status == GeminiNanoStatus.AVAILABLE }
      val fallback = nextCatalog ?: nextImported ?: nextNano ?: ActiveModel.None
      profile.save(cur.copy(model = fallback))
    }
    return load(
      ramGb = ramGb,
      installed = remaining,
      download = download,
      geminiNano = geminiNano,
      queued = queued,
      downloadErrors = downloadErrors,
      nanoOwnedByHaku = nanoOwnedByHaku,
    )
  }

  /** Short display name of the active model when its file or built-in runtime is ready, or [NO_MODEL_LABEL] when none is ready. */
  fun activeModelLabel(
    installed: List<InstalledModelRecord>,
    active: ActiveModel = profile.load().model,
    nanoStatus: GeminiNanoStatus = GeminiNanoStatus.UNAVAILABLE,
  ): String {
    if (!isReady(active, installed, nanoStatus)) return NO_MODEL_LABEL
    return when (active) {
      is ActiveModel.Catalog -> active.choice.title
      is ActiveModel.Imported -> displayNameOf(active.fileName)
      ActiveModel.GeminiNano -> GEMINI_NANO_TITLE
      ActiveModel.None -> NO_MODEL_LABEL
    }
  }

  /** Only chat models may become [ProfileRecord.model]; embedding models run beside it. */
  private fun isChat(ref: ActiveModel): Boolean = (ref as? ActiveModel.Catalog)?.choice?.kind != ModelKind.EMBEDDING

  private fun isReady(
    active: ActiveModel,
    installed: List<InstalledModelRecord>,
    nanoStatus: GeminiNanoStatus = GeminiNanoStatus.UNAVAILABLE,
  ): Boolean {
    if (active == ActiveModel.GeminiNano) return nanoStatus == GeminiNanoStatus.AVAILABLE
    val catalogFiles = ModelChoice.entries.map { it.fileName }.toSet()
    return installed.any { it.bytes > 0L && matches(it, active, catalogFiles) }
  }

  private fun matches(record: InstalledModelRecord, ref: ActiveModel, catalogFiles: Set<String>): Boolean = when (ref) {
    is ActiveModel.Catalog -> !record.imported && record.fileName == ref.choice.fileName
    is ActiveModel.Imported -> (record.imported || record.fileName !in catalogFiles) && record.fileName == ref.fileName
    ActiveModel.GeminiNano, ActiveModel.None -> false
  }

  companion object {
    const val GEMINI_NANO_TITLE = "Gemini Nano"
    const val GEMINI_NANO_SIZE_LABEL = "0 MB"
    const val GEMINI_NANO_NOTE = "ใช้แชตได้ทันทีโดยไม่ต้องโหลดไฟล์ใหญ่ · งานเบื้องหลังและเครื่องมือยังใช้ Gemma"
    const val NO_MODEL_LABEL = "ยังไม่มีโมเดล"
    const val RAM_WARNING_TEXT = "เครื่องนี้ RAM น้อยกว่าที่แนะนำ อาจช้าหรือปิดเอง"
    const val INVALID_IMPORT_TEXT = "รองรับเฉพาะไฟล์ .litertlm (LiteRT-LM)"
    const val FOOTER_NOTE = "โมเดลทำงานในเครื่องนี้ทั้งหมด ข้อมูลของคุณไม่ถูกส่งออกไปไหน · ดาวน์โหลดจาก Hugging Face ครั้งเดียว"
    const val LITERTLM_SUFFIX = ".litertlm"

    /** An imported copy of a catalog model keeps the catalog's name; anything else is named after its file. */
    fun displayNameOf(fileName: String): String =
      ModelChoice.entries.firstOrNull { it.fileName.equals(fileName, ignoreCase = true) }?.title
        ?: if (fileName.endsWith(LITERTLM_SUFFIX, ignoreCase = true) && fileName.length > LITERTLM_SUFFIX.length) {
        fileName.dropLast(LITERTLM_SUFFIX.length)
      } else {
        fileName.substringBeforeLast('.').ifBlank { fileName }
      }

    fun formatSize(bytes: Long): String {
      if (bytes >= 100_000_000L) {
        val gb = round(bytes / 100_000_000.0) / 10.0
        return "$gb GB"
      }
      val mb = (bytes / 1_000_000L).coerceAtLeast(1L)
      return "$mb MB"
    }
  }
}
