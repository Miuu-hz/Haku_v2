package com.bbpillow.haku.surface.onboarding

import com.bbpillow.haku.capture.diary.AddressForm
import com.bbpillow.haku.capture.diary.DiaryStyle
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.surface.settings.DailyBrief
import okio.FileSystem
import okio.Path

/** Reference to the active on-device model: a built-in catalog [ModelChoice], a user-imported `.litertlm` file, [GeminiNano], or [None]. */
sealed interface ActiveModel {
  data class Catalog(val choice: ModelChoice) : ActiveModel
  data class Imported(val fileName: String) : ActiveModel
  data object GeminiNano : ActiveModel
  data object None : ActiveModel

  fun encode(): String = when (this) {
    is Catalog -> choice.name
    is Imported -> "$IMPORT_PREFIX$fileName"
    GeminiNano -> GEMINI_NANO_VALUE
    None -> NONE_VALUE
  }

  companion object {
    const val IMPORT_PREFIX = "import:"
    const val GEMINI_NANO_VALUE = "gemini_nano"
    const val NONE_VALUE = "none"
    val DEFAULT: ActiveModel = Catalog(ModelChoice.E2B)

    /** Rejects path traversal (`/`, `\`, `..`), blank names and control characters. */
    fun isSafeFileName(name: String): Boolean =
      name.isNotBlank() && !name.contains('/') && !name.contains('\\') && !name.contains("..") && name.none { it.isISOControl() }

    fun parse(raw: String?): ActiveModel {
      if (raw == null) return DEFAULT
      if (raw == NONE_VALUE) return None
      if (raw == GEMINI_NANO_VALUE) return GeminiNano
      if (raw.startsWith(IMPORT_PREFIX)) {
        val name = raw.removePrefix(IMPORT_PREFIX)
        return if (isSafeFileName(name)) Imported(name) else DEFAULT
      }
      val choice = ModelChoice.entries.firstOrNull { it.name == raw }
      return if (choice != null) Catalog(choice) else DEFAULT
    }
  }
}

/** What onboarding decides once and the app reads on every start (D15 style, D7 model, D11 lock, completion flag). */
data class ProfileRecord(
  val style: DiaryStyle = DiaryStyle(),
  val model: ActiveModel = ActiveModel.Catalog(ModelChoice.E2B),
  val lockEnabled: Boolean = false,
  val onboarded: Boolean = false,
  /** P5.2 opt-in daily notifications: off until the user turns them on (PDPA s.19, no pre-ticked consent). */
  val morningBriefOn: Boolean = false,
  val morningBriefMinute: Int = DailyBrief.MORNING_DEFAULT_MINUTE,
  val eveningBriefOn: Boolean = false,
  val eveningBriefMinute: Int = DailyBrief.EVENING_DEFAULT_MINUTE,
  /** Most nudges Haku sends in a day (`brief_max_per_day`). */
  val briefMaxPerDay: Int = DEFAULT_BRIEF_MAX_PER_DAY,
  /** Quiet hours as minute of day; null = off (`quiet_from` / `quiet_to`, "HH:MM" or empty in the file). */
  val quietFromMinute: Int? = null,
  val quietToMinute: Int? = null,
  /** Kinds of nudge the user turned off (`muted_kinds`, CSV in the file). */
  val mutedKinds: List<String> = emptyList(),
  val afternoonBriefOn: Boolean = false,
  val afternoonBriefMinute: Int = DailyBrief.AFTERNOON_DEFAULT_MINUTE,
  val afternoonInviteDismissed: Boolean = false,
) {
  companion object {
    const val DEFAULT_BRIEF_MAX_PER_DAY = 4
  }
}

interface ProfileRepository {
  fun load(): ProfileRecord
  fun save(profile: ProfileRecord)
}

/**
 * The profile as a small `key=value` file, written by temp file + atomic rename (as MemoryStore).
 * Unknown or damaged values fall back to defaults, so a bad file re-runs onboarding instead of crashing.
 */
class ProfileStore(private val fs: FileSystem, private val file: Path) : ProfileRepository {
  override fun load(): ProfileRecord {
    if (!fs.exists(file)) return ProfileRecord()
    val kv = fs.read(file) { readUtf8() }.lines().mapNotNull { line ->
      line.indexOf('=').takeIf { it > 0 }?.let { line.substring(0, it) to line.substring(it + 1) }
    }.toMap()
    return ProfileRecord(
      style = DiaryStyle(
        particle = EndingParticle.entries.firstOrNull { it.name == kv["particle"] } ?: EndingParticle.NONE,
        address = AddressForm.entries.firstOrNull { it.name == kv["address"] } ?: AddressForm.NONE,
        nickname = kv["nickname"].orEmpty(),
      ),
      model = ActiveModel.parse(kv["model"]),
      lockEnabled = kv["lock"] == "true",
      onboarded = kv["onboarded"] == "true",
      // files written before P5.2 have none of these keys: briefs stay off at their default times
      morningBriefOn = kv["brief_morning"] == "true",
      morningBriefMinute = DailyBrief.parseMinute(kv["brief_morning_at"]) ?: DailyBrief.MORNING_DEFAULT_MINUTE,
      eveningBriefOn = kv["brief_evening"] == "true",
      eveningBriefMinute = DailyBrief.parseMinute(kv["brief_evening_at"]) ?: DailyBrief.EVENING_DEFAULT_MINUTE,
      afternoonBriefOn = kv["brief_afternoon"] == "true",
      afternoonBriefMinute = DailyBrief.parseMinute(kv["brief_afternoon_at"]) ?: DailyBrief.AFTERNOON_DEFAULT_MINUTE,
      afternoonInviteDismissed = kv["brief_afternoon_invite_dismissed"] == "true",
      briefMaxPerDay = kv["brief_max_per_day"]?.toIntOrNull()?.takeIf { it >= 0 } ?: ProfileRecord.DEFAULT_BRIEF_MAX_PER_DAY,
      quietFromMinute = DailyBrief.parseMinute(kv["quiet_from"]),
      quietToMinute = DailyBrief.parseMinute(kv["quiet_to"]),
      mutedKinds = kv["muted_kinds"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() },
    )
  }

  override fun save(profile: ProfileRecord) {
    val content = listOf(
      "particle" to profile.style.particle.name,
      "address" to profile.style.address.name,
      "nickname" to cleanNickname(profile.style.nickname),
      "model" to profile.model.encode(),
      "lock" to profile.lockEnabled.toString(),
      "onboarded" to profile.onboarded.toString(),
      "brief_morning" to profile.morningBriefOn.toString(),
      "brief_morning_at" to DailyBrief.formatMinute(profile.morningBriefMinute),
      "brief_evening" to profile.eveningBriefOn.toString(),
      "brief_evening_at" to DailyBrief.formatMinute(profile.eveningBriefMinute),
      "brief_afternoon" to profile.afternoonBriefOn.toString(),
      "brief_afternoon_at" to DailyBrief.formatMinute(profile.afternoonBriefMinute),
      "brief_afternoon_invite_dismissed" to profile.afternoonInviteDismissed.toString(),
      "brief_max_per_day" to profile.briefMaxPerDay.toString(),
      "quiet_from" to profile.quietFromMinute?.let(DailyBrief::formatMinute).orEmpty(),
      "quiet_to" to profile.quietToMinute?.let(DailyBrief::formatMinute).orEmpty(),
      "muted_kinds" to profile.mutedKinds.filter { isSafeKind(it) }.joinToString(","),
    ).joinToString("\n", postfix = "\n") { (k, v) -> "$k=$v" }
    file.parent?.let { fs.createDirectories(it) }
    val tmp = file.parent!! / "${file.name}.tmp"
    fs.write(tmp) { writeUtf8(content) }
    fs.atomicMove(tmp, file)
  }

  companion object {
    const val MAX_NICKNAME = 40

    /** One line, trimmed, bounded: the nickname is user input and ends up in every greeting. */
    fun cleanNickname(raw: String): String =
      raw.filterNot { it == '\n' || it == '\r' }.trim().take(MAX_NICKNAME)

    /** A kind name must not break the CSV or the line format. */
    private fun isSafeKind(kind: String): Boolean = kind.isNotBlank() && kind.none { it == ',' || it == '\n' || it == '\r' }
  }
}
