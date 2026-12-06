package com.bbpillow.haku.surface.chat

import com.bbpillow.haku.action.ActionDecision
import com.bbpillow.haku.action.ActionGate
import com.bbpillow.haku.action.ActionOrigin
import com.bbpillow.haku.action.ActionRequestInput
import com.bbpillow.haku.action.ActionStatus
import com.bbpillow.haku.action.BlockReason
import com.bbpillow.haku.thinking.device.DeviceActionIds
import com.bbpillow.haku.thinking.device.DeviceCommand
import com.bbpillow.haku.thinking.device.DeviceCommandParser

/**
 * P4.4 pre-check for the chat box: parses rule-based Thai device commands (no LLM) and routes
 * every one through [ActionGate]. Returns null when [text] is not a device command.
 */
class DeviceCommandHandler(private val gate: ActionGate) {
  suspend fun tryHandle(text: String): ChatAnswerOutput? {
    val command = DeviceCommandParser.parse(text) ?: return null
    val request = toRequest(command) ?: return null
    return when (val decision = gate.submit(request)) {
      is ActionDecision.Ran -> {
        val proposal = decision.proposal
        val message = proposal.message ?: if (proposal.status == ActionStatus.DONE) proposal.request.title else "ทำไม่สำเร็จ"
        ChatAnswerOutput(
          question = text,
          text = message,
          citations = emptyList(),
          source = ChatAnswerSource.RETRIEVAL,
          actionId = proposal.id,
        )
      }
      is ActionDecision.AwaitingUser -> ChatAnswerOutput(
        question = text,
        text = "ดูรายละเอียดในการ์ด แล้วกดยืนยันถ้าถูกต้อง",
        citations = emptyList(),
        source = ChatAnswerSource.RETRIEVAL,
        actionId = decision.proposal.id,
      )
      is ActionDecision.Blocked -> {
        val reason = when (decision.reason) {
          BlockReason.STOPPED -> "หยุดการทำงานชั่วคราวอยู่"
          BlockReason.RATE_LIMITED -> "สั่งบ่อยเกินไป ลองใหม่อีกครั้ง"
          BlockReason.UNKNOWN_ACTION -> "ยังไม่รองรับคำสั่งนี้"
        }
        ChatAnswerOutput(
          question = text,
          text = reason,
          citations = emptyList(),
          source = ChatAnswerSource.RETRIEVAL,
        )
      }
    }
  }

  private fun toRequest(command: DeviceCommand): ActionRequestInput? = when (command) {
    is DeviceCommand.Torch -> ActionRequestInput(
      action = DeviceActionIds.TORCH,
      arguments = mapOf("on" to command.on.toString()),
      title = if (command.on) "เปิดไฟฉาย" else "ปิดไฟฉาย",
      detail = if (command.on) "เปิดไฟแฟลช" else "ปิดไฟแฟลช",
      origin = ActionOrigin.CHAT_RULE,
    )
    is DeviceCommand.Alarm -> {
      val hhmm = "${command.hour.toString().padStart(2, '0')}:${command.minute.toString().padStart(2, '0')}"
      ActionRequestInput(
        action = DeviceActionIds.ALARM,
        arguments = buildMap {
          put("hour", command.hour.toString())
          put("minute", command.minute.toString())
          command.label?.let { put("label", it) }
        },
        title = "ตั้งปลุก $hhmm",
        detail = command.label ?: "นาฬิกาปลุก",
        origin = ActionOrigin.CHAT_RULE,
      )
    }
    is DeviceCommand.Timer -> ActionRequestInput(
      action = DeviceActionIds.TIMER,
      arguments = buildMap {
        put("seconds", command.seconds.toString())
        command.label?.let { put("label", it) }
      },
      title = "จับเวลา ${formatDuration(command.seconds)}",
      detail = command.label ?: "นับถอยหลัง",
      origin = ActionOrigin.CHAT_RULE,
    )
    is DeviceCommand.Volume -> ActionRequestInput(
      action = DeviceActionIds.VOLUME,
      arguments = mapOf("value" to command.directionOrPercent),
      title = "ปรับระดับเสียง",
      detail = when (command.directionOrPercent) {
        "up" -> "เพิ่มเสียง"
        "down" -> "ลดเสียง"
        "mute" -> "ปิดเสียง"
        "max" -> "เสียงสูงสุด"
        else -> "ระดับ ${command.directionOrPercent}%"
      },
      origin = ActionOrigin.CHAT_RULE,
    )
    is DeviceCommand.Silent -> ActionRequestInput(
      action = DeviceActionIds.SILENT,
      arguments = mapOf("enabled" to command.enabled.toString()),
      title = if (command.enabled) "เปิดโหมดสั่น" else "เปิดเสียงปกติ",
      detail = if (command.enabled) "เปลี่ยนเสียงเรียกเข้าเป็นระบบสั่น" else "กลับเป็นเสียงเรียกเข้าปกติ",
      origin = ActionOrigin.CHAT_RULE,
    )
    is DeviceCommand.OpenApp -> ActionRequestInput(
      action = DeviceActionIds.OPEN_APP,
      arguments = mapOf("appQuery" to command.appQuery),
      title = "เปิดแอป ${command.appQuery}",
      detail = command.appQuery,
      origin = ActionOrigin.CHAT_RULE,
    )
    is DeviceCommand.Dial -> ActionRequestInput(
      action = DeviceActionIds.DIAL,
      arguments = mapOf("number" to command.number),
      title = "โทรหา ${command.number}",
      detail = "เปิดหน้าปัดโทรศัพท์ (กดโทรเอง)",
      origin = ActionOrigin.CHAT_RULE,
    )
    is DeviceCommand.Sms -> ActionRequestInput(
      action = DeviceActionIds.SMS,
      arguments = mapOf("number" to command.number, "body" to command.body),
      title = "ส่งข้อความถึง ${command.number}",
      detail = command.body,
      origin = ActionOrigin.CHAT_RULE,
    )
    is DeviceCommand.OpenLink -> {
      val host = extractHttpHost(command.url) ?: return null
      ActionRequestInput(
        action = DeviceActionIds.OPEN_LINK,
        arguments = mapOf("url" to command.url),
        title = "เปิดลิงก์ $host",
        detail = command.url,
        origin = ActionOrigin.CHAT_RULE,
      )
    }
    is DeviceCommand.OpenSettings -> ActionRequestInput(
      action = DeviceActionIds.OPEN_SETTINGS,
      arguments = mapOf("page" to command.page),
      title = "เปิดการตั้งค่า",
      detail = settingsLabel(command.page),
      origin = ActionOrigin.CHAT_RULE,
    )
    is DeviceCommand.AddContact -> ActionRequestInput(
      action = DeviceActionIds.ADD_CONTACT,
      arguments = buildMap {
        put("name", command.name)
        command.phone?.let { put("phone", it) }
        command.email?.let { put("email", it) }
      },
      title = "เพิ่มผู้ติดต่อ ${command.name}",
      detail = listOfNotNull(command.phone, command.email).joinToString(" · ") + " (เปิดหน้าเพิ่มรายชื่อ กดบันทึกเอง)",
      origin = ActionOrigin.CHAT_RULE,
    )
    is DeviceCommand.ComposeEmail -> ActionRequestInput(
      action = DeviceActionIds.COMPOSE_EMAIL,
      arguments = buildMap {
        put("to", command.to)
        command.subject?.let { put("subject", it) }
        command.body?.let { put("body", it) }
      },
      title = "เขียนอีเมลถึง ${command.to}",
      detail = listOfNotNull(command.subject?.let { "เรื่อง: $it" }, command.body).joinToString("\n")
        .ifEmpty { "เปิดแอปอีเมล (กดส่งเอง)" },
      origin = ActionOrigin.CHAT_RULE,
    )
    is DeviceCommand.ShowMap -> ActionRequestInput(
      action = DeviceActionIds.SHOW_MAP,
      arguments = mapOf("query" to command.query),
      title = "ดูแผนที่ ${command.query}",
      detail = "เปิดแอปแผนที่ค้นหา \"${command.query}\"",
      origin = ActionOrigin.CHAT_RULE,
    )
    is DeviceCommand.CheckIn -> ActionRequestInput(
      action = DeviceActionIds.CHECK_IN,
      arguments = buildMap { command.placeName?.let { put("placeName", it) } },
      title = if (command.placeName != null) "เช็คอินที่ ${command.placeName}" else "เช็คอินสถานที่ปัจจุบัน",
      detail = "บันทึกลงไทม์ไลน์วันนี้",
      origin = ActionOrigin.CHAT_RULE,
    )
  }

  private fun extractHttpHost(url: String): String? {
    val scheme = url.substringBefore(":", "").lowercase()
    if (scheme != "http" && scheme != "https") return null
    val host = url.substringAfter("://", "")
      .substringBefore("/")
      .substringBefore("?")
      .substringBefore("#")
      .trim()
    return host.takeIf { it.isNotEmpty() }
  }

  private fun formatDuration(seconds: Int): String {
    val h = seconds / 3600
    val m = (seconds % 3600) / 60
    val s = seconds % 60
    return buildList {
      if (h > 0) add("$h ชั่วโมง")
      if (m > 0) add("$m นาที")
      if (s > 0) add("$s วินาที")
    }.joinToString(" ")
  }

  private fun settingsLabel(page: String): String = when (page) {
    "wifi" -> "Wi-Fi"
    "bluetooth" -> "Bluetooth"
    "sound" -> "เสียงและการสั่น"
    "display" -> "หน้าจอและความสว่าง"
    "battery" -> "แบตเตอรี่"
    "location" -> "ตำแหน่งที่ตั้ง"
    "notifications" -> "การแจ้งเตือน"
    else -> "การตั้งค่าหลัก"
  }
}
