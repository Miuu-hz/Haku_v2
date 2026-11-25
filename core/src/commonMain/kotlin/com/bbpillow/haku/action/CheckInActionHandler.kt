package com.bbpillow.haku.action

import com.bbpillow.haku.memory.DailyEventInput
import com.bbpillow.haku.memory.MemoryRepository
import com.bbpillow.haku.memory.Provenance
import com.bbpillow.haku.thinking.device.DeviceActionIds

/**
 * P4.4 [ActionHandler] for `device.check_in`. Appends `"เช็คอินที่ <place>"` as a [Provenance.USER_TYPED]
 * daily line after user confirmation.
 */
class CheckInActionHandler(
  private val memory: MemoryRepository,
  private val nowPlace: () -> String?,
  private val clock: () -> Long,
) : ActionHandler {
  override val action: String = DeviceActionIds.CHECK_IN
  override val level: PermissionLevel = PermissionLevel.CONFIRM

  override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
    val place = arguments["placeName"]?.trim()?.takeIf { it.isNotEmpty() }
      ?: nowPlace()?.trim()?.takeIf { it.isNotEmpty() }
      ?: return ActionResultOutput(ok = false, message = "ยังไม่ทราบชื่อสถานที่ กรุณาระบุชื่อสถานที่")

    memory.appendDaily(
      DailyEventInput(
        text = "เช็คอินที่ $place",
        provenance = Provenance.USER_TYPED,
        atEpochMs = clock(),
      ),
    )
    return ActionResultOutput(ok = true, message = "เช็คอินที่ $place แล้ว")
  }
}
