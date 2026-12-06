package com.bbpillow.haku.platform.device

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import com.bbpillow.haku.action.ActionHandler
import com.bbpillow.haku.action.ActionResultOutput
import com.bbpillow.haku.action.PermissionLevel
import com.bbpillow.haku.thinking.device.DeviceActionIds
import kotlin.math.roundToInt

/**
 * P4.4 Android [ActionHandler] implementations for the 13 platform device actions
 * (`checkin` is handled in core by [com.bbpillow.haku.action.CheckInActionHandler]).
 * Never uses `CALL_PHONE`, `SEND_SMS`, `CAMERA`, `QUERY_ALL_PACKAGES`, or DND policy access.
 */
object DeviceActionHandlers {
  fun all(context: Context): List<ActionHandler> = listOf(
    TorchHandler(context),
    AlarmHandler(context),
    TimerHandler(context),
    VolumeHandler(context),
    SilentHandler(context),
    OpenAppHandler(context),
    DialHandler(context),
    SmsHandler(context),
    OpenLinkHandler(context),
    OpenSettingsHandler(context),
    AddContactHandler(context),
    ComposeEmailHandler(context),
    ShowMapHandler(context),
  )

  private fun startActivitySafely(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
  } catch (_: ActivityNotFoundException) {
    false
  } catch (_: SecurityException) {
    false
  }

  private fun sanitizePhone(raw: String?): String? {
    val trimmed = raw?.trim() ?: return null
    val hasPlus = trimmed.startsWith("+")
    val digits = trimmed.filter { it in '0'..'9' }
    if (digits.length < 3) return null
    return if (hasPlus) "+$digits" else digits
  }

  private class TorchHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.TORCH
    override val level: PermissionLevel = PermissionLevel.NOTIFY

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val on = arguments["on"]?.toBooleanStrictOrNull()
        ?: return ActionResultOutput(ok = false, message = "ระบุสถานะไฟฉายไม่ถูกต้อง")
      val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        ?: return ActionResultOutput(ok = false, message = "ไม่พบตัวควบคุมไฟฉาย")
      return try {
        val ids = cm.cameraIdList.filter { id ->
          cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        val backId = ids.firstOrNull { id ->
          cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: ids.firstOrNull()
          ?: return ActionResultOutput(ok = false, message = "เครื่องนี้ไม่มีไฟแฟลช")
        cm.setTorchMode(backId, on)
        ActionResultOutput(ok = true, message = if (on) "เปิดไฟฉายแล้ว" else "ปิดไฟฉายแล้ว")
      } catch (_: Exception) {
        ActionResultOutput(ok = false, message = "สั่งงานไฟฉายไม่สำเร็จ")
      }
    }
  }

  private class AlarmHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.ALARM
    override val level: PermissionLevel = PermissionLevel.CONFIRM

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val hour = arguments["hour"]?.toIntOrNull()?.takeIf { it in 0..23 }
        ?: return ActionResultOutput(ok = false, message = "เวลาปลุกไม่ถูกต้อง")
      val minute = arguments["minute"]?.toIntOrNull()?.takeIf { it in 0..59 }
        ?: return ActionResultOutput(ok = false, message = "นาทีปลุกไม่ถูกต้อง")
      val label = arguments["label"]?.trim()?.takeIf { it.isNotEmpty() }
      val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
        putExtra(AlarmClock.EXTRA_HOUR, hour)
        putExtra(AlarmClock.EXTRA_MINUTES, minute)
        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        label?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
      }
      val hhmm = "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"
      return if (startActivitySafely(context, intent)) {
        ActionResultOutput(ok = true, message = "ตั้งปลุก $hhmm แล้ว")
      } else {
        ActionResultOutput(ok = false, message = "ไม่พบแอปนาฬิกาสำหรับตั้งปลุก")
      }
    }
  }

  private class TimerHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.TIMER
    override val level: PermissionLevel = PermissionLevel.CONFIRM // a sentence about time must not start one

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val seconds = arguments["seconds"]?.toIntOrNull()?.takeIf { it > 0 }
        ?: return ActionResultOutput(ok = false, message = "เวลาจับไม่ถูกต้อง")
      val label = arguments["label"]?.trim()?.takeIf { it.isNotEmpty() }
      val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
        putExtra(AlarmClock.EXTRA_LENGTH, seconds)
        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        label?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
      }
      return if (startActivitySafely(context, intent)) {
        ActionResultOutput(ok = true, message = "เริ่มจับเวลาแล้ว")
      } else {
        ActionResultOutput(ok = false, message = "ไม่พบแอปนาฬิกาสำหรับจับเวลา")
      }
    }
  }

  private class VolumeHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.VOLUME
    override val level: PermissionLevel = PermissionLevel.NOTIFY

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val value = arguments["value"]?.trim()?.lowercase()
        ?: return ActionResultOutput(ok = false, message = "ไม่พบระดับเสียงที่ต้องการ")
      val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        ?: return ActionResultOutput(ok = false, message = "ไม่พบตัวควบคุมเสียง")
      val stream = AudioManager.STREAM_MUSIC
      return try {
        when (value) {
          "up" -> {
            am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            ActionResultOutput(ok = true, message = "เพิ่มเสียงแล้ว")
          }
          "down" -> {
            am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            ActionResultOutput(ok = true, message = "ลดเสียงแล้ว")
          }
          "mute" -> {
            am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            ActionResultOutput(ok = true, message = "ปิดเสียงสื่อแล้ว")
          }
          "max" -> {
            val max = am.getStreamMaxVolume(stream)
            am.setStreamVolume(stream, max, AudioManager.FLAG_SHOW_UI)
            ActionResultOutput(ok = true, message = "ปรับเสียงสูงสุดแล้ว")
          }
          else -> {
            val pct = value.toIntOrNull()?.takeIf { it in 0..100 }
              ?: return ActionResultOutput(ok = false, message = "ระดับเสียงไม่ถูกต้อง")
            val max = am.getStreamMaxVolume(stream)
            val target = (max * pct / 100.0).roundToInt().coerceIn(0, max)
            am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
            ActionResultOutput(ok = true, message = "ปรับเสียงเป็น $pct% แล้ว")
          }
        }
      } catch (_: SecurityException) {
        ActionResultOutput(ok = false, message = "ปรับระดับเสียงไม่สำเร็จ")
      }
    }
  }

  private class SilentHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.SILENT
    override val level: PermissionLevel = PermissionLevel.CONFIRM

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val enabled = arguments["enabled"]?.toBooleanStrictOrNull()
        ?: return ActionResultOutput(ok = false, message = "ระบุโหมดเสียงไม่ถูกต้อง")
      val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        ?: return ActionResultOutput(ok = false, message = "ไม่พบตัวควบคุมเสียง")
      return try {
        if (enabled) {
          am.ringerMode = AudioManager.RINGER_MODE_VIBRATE
          ActionResultOutput(ok = true, message = "เปลี่ยนเป็นโหมดสั่นแล้ว")
        } else {
          am.ringerMode = AudioManager.RINGER_MODE_NORMAL
          ActionResultOutput(ok = true, message = "เปิดเสียงเรียกเข้าปกติแล้ว")
        }
      } catch (_: SecurityException) {
        ActionResultOutput(ok = false, message = "เปลี่ยนโหมดเสียงไม่สำเร็จ")
      }
    }
  }

  private class OpenAppHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.OPEN_APP
    override val level: PermissionLevel = PermissionLevel.CONFIRM

    private data class AppEntry(val label: String, val packageName: String)

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val rawQuery = arguments["appQuery"]?.trim()?.takeIf { it.isNotEmpty() }
        ?: return ActionResultOutput(ok = false, message = "กรุณาระบุชื่อแอป")
      val pm = context.packageManager
      val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
      @Suppress("DEPRECATION")
      val resolved = pm.queryIntentActivities(launcherIntent, 0)
      val apps = resolved.mapNotNull { info ->
        val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
        val label = info.loadLabel(pm)?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        AppEntry(label, pkg)
      }.distinctBy { it.packageName }

      val qLower = rawQuery.lowercase()
      val terms = buildSet {
        add(qLower)
        THAI_APP_ALIASES[qLower]?.let { addAll(it) }
      }

      val exact = apps.filter { entry -> terms.any { entry.label.equals(it, ignoreCase = true) } }
      val matches = if (exact.isNotEmpty()) {
        exact
      } else {
        apps.filter { entry -> terms.any { entry.label.contains(it, ignoreCase = true) } }
      }

      return when {
        matches.isEmpty() -> ActionResultOutput(ok = false, message = "ไม่พบแอป \"$rawQuery\"")
        matches.size > 1 -> ActionResultOutput(
          ok = false,
          message = "พบหลายแอปที่ตรงกัน: ${matches.joinToString(", ") { it.label }} กรุณาระบุให้ชัดขึ้น",
        )
        else -> {
          val target = matches.single()
          val launch = pm.getLaunchIntentForPackage(target.packageName)
            ?: return ActionResultOutput(ok = false, message = "เปิด ${target.label} ไม่ได้")
          if (startActivitySafely(context, launch)) {
            ActionResultOutput(ok = true, message = "เปิด ${target.label} แล้ว")
          } else {
            ActionResultOutput(ok = false, message = "เปิด ${target.label} ไม่สำเร็จ")
          }
        }
      }
    }

    private companion object {
      val THAI_APP_ALIASES = mapOf(
        "ไลน์" to listOf("line"),
        "ยูทูบ" to listOf("youtube"),
        "ยูทูป" to listOf("youtube"),
        "เฟซ" to listOf("facebook"),
        "เฟซบุ๊ก" to listOf("facebook"),
        "เฟส" to listOf("facebook"),
        "เฟสบุ๊ค" to listOf("facebook"),
        "ไอจี" to listOf("instagram"),
        "อินสตาแกรม" to listOf("instagram"),
        "ติ๊กต็อก" to listOf("tiktok"),
        "ติ๊กต๊อก" to listOf("tiktok"),
        "กูเกิล" to listOf("google"),
        "กูเกิ้ล" to listOf("google"),
        "โครม" to listOf("chrome"),
        "แผนที่" to listOf("maps"),
        "แมพ" to listOf("maps"),
        "กล้อง" to listOf("camera"),
        "ปฏิทิน" to listOf("calendar"),
        "นาฬิกา" to listOf("clock"),
        "เครื่องคิดเลข" to listOf("calculator"),
        "รูปภาพ" to listOf("photos", "gallery"),
        "แกลเลอรี" to listOf("gallery", "photos"),
        "ข้อความ" to listOf("messages"),
        "โทรศัพท์" to listOf("phone"),
        "จีเมล" to listOf("gmail"),
        "สปอติฟาย" to listOf("spotify"),
        "แกร็บ" to listOf("grab"),
        "ช้อปปี้" to listOf("shopee"),
        "ชอปปี้" to listOf("shopee"),
        "ลาซาด้า" to listOf("lazada"),
      )
    }
  }

  private class DialHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.DIAL
    override val level: PermissionLevel = PermissionLevel.CONFIRM

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val number = sanitizePhone(arguments["number"])
        ?: return ActionResultOutput(ok = false, message = "เบอร์โทรไม่ถูกต้อง")
      val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number"))
      return if (startActivitySafely(context, intent)) {
        ActionResultOutput(ok = true, message = "เปิดหน้าปัดโทรหา $number แล้ว")
      } else {
        ActionResultOutput(ok = false, message = "ไม่พบแอปโทรศัพท์")
      }
    }
  }

  private class SmsHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.SMS
    override val level: PermissionLevel = PermissionLevel.CONFIRM

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val number = sanitizePhone(arguments["number"])
        ?: return ActionResultOutput(ok = false, message = "เบอร์โทรไม่ถูกต้อง")
      val body = arguments["body"]?.trim()?.takeIf { it.isNotEmpty() }
        ?: return ActionResultOutput(ok = false, message = "กรุณาระบุข้อความที่จะส่ง")
      val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$number")).apply {
        putExtra("sms_body", body)
      }
      return if (startActivitySafely(context, intent)) {
        ActionResultOutput(ok = true, message = "เปิดหน้าส่งข้อความถึง $number แล้ว")
      } else {
        ActionResultOutput(ok = false, message = "ไม่พบแอปส่งข้อความ")
      }
    }
  }

  private class OpenLinkHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.OPEN_LINK
    override val level: PermissionLevel = PermissionLevel.CONFIRM

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val rawUrl = arguments["url"]?.trim()
        ?: return ActionResultOutput(ok = false, message = "ไม่พบลิงก์")
      val uri = runCatching { Uri.parse(rawUrl) }.getOrNull()
        ?: return ActionResultOutput(ok = false, message = "ลิงก์ไม่ถูกต้อง")
      val scheme = uri.scheme?.lowercase()
      if ((scheme != "http" && scheme != "https") || uri.host.isNullOrBlank()) {
        return ActionResultOutput(ok = false, message = "เปิดได้เฉพาะลิงก์ http หรือ https เท่านั้น")
      }
      val intent = Intent(Intent.ACTION_VIEW, uri)
      return if (startActivitySafely(context, intent)) {
        ActionResultOutput(ok = true, message = "เปิดลิงก์ ${uri.host} แล้ว")
      } else {
        ActionResultOutput(ok = false, message = "ไม่พบเบราว์เซอร์สำหรับเปิดลิงก์")
      }
    }
  }

  /** Opens the system "new contact" screen prefilled; never writes to Contacts itself (no WRITE_CONTACTS). */
  private class AddContactHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.ADD_CONTACT
    override val level: PermissionLevel = PermissionLevel.CONFIRM

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val name = arguments["name"]?.trim()?.takeIf { it.isNotEmpty() }
        ?: return ActionResultOutput(ok = false, message = "กรุณาระบุชื่อผู้ติดต่อ")
      val phone = sanitizePhone(arguments["phone"])
      val email = arguments["email"]?.trim()?.takeIf { it.isNotEmpty() }
      val intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
        type = ContactsContract.RawContacts.CONTENT_TYPE
        putExtra(ContactsContract.Intents.Insert.NAME, name)
        phone?.let { putExtra(ContactsContract.Intents.Insert.PHONE, it) }
        email?.let { putExtra(ContactsContract.Intents.Insert.EMAIL, it) }
      }
      return if (startActivitySafely(context, intent)) {
        ActionResultOutput(ok = true, message = "เปิดหน้าเพิ่มผู้ติดต่อ $name แล้ว กดบันทึกเอง")
      } else {
        ActionResultOutput(ok = false, message = "ไม่พบแอปรายชื่อผู้ติดต่อ")
      }
    }
  }

  /** mailto: draft only; the user presses send in the mail app. */
  private class ComposeEmailHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.COMPOSE_EMAIL
    override val level: PermissionLevel = PermissionLevel.CONFIRM

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val to = arguments["to"]?.trim()?.takeIf { it.contains('@') && it.none(Char::isWhitespace) }
        ?: return ActionResultOutput(ok = false, message = "อีเมลผู้รับไม่ถูกต้อง")
      val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
        putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
        arguments["subject"]?.trim()?.takeIf { it.isNotEmpty() }?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
        arguments["body"]?.trim()?.takeIf { it.isNotEmpty() }?.let { putExtra(Intent.EXTRA_TEXT, it) }
      }
      return if (startActivitySafely(context, intent)) {
        ActionResultOutput(ok = true, message = "เปิดหน้าเขียนอีเมลถึง $to แล้ว กดส่งเอง")
      } else {
        ActionResultOutput(ok = false, message = "ไม่พบแอปอีเมล")
      }
    }
  }

  private class ShowMapHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.SHOW_MAP
    override val level: PermissionLevel = PermissionLevel.CONFIRM // the place name leaves the phone to the maps app

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val query = arguments["query"]?.trim()?.takeIf { it.isNotEmpty() }
        ?: return ActionResultOutput(ok = false, message = "กรุณาระบุสถานที่")
      val intent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(query)}"))
      return if (startActivitySafely(context, intent)) {
        ActionResultOutput(ok = true, message = "เปิดแผนที่ $query แล้ว")
      } else {
        ActionResultOutput(ok = false, message = "ไม่พบแอปแผนที่")
      }
    }
  }

  private class OpenSettingsHandler(private val context: Context) : ActionHandler {
    override val action: String = DeviceActionIds.OPEN_SETTINGS
    override val level: PermissionLevel = PermissionLevel.NOTIFY

    override suspend fun run(arguments: Map<String, String>): ActionResultOutput {
      val page = arguments["page"]?.trim()?.lowercase().orEmpty()
      val actionName = when (page) {
        "wifi" -> Settings.ACTION_WIFI_SETTINGS
        "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
        "sound" -> Settings.ACTION_SOUND_SETTINGS
        "display" -> Settings.ACTION_DISPLAY_SETTINGS
        "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
        "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
        "notifications" -> Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS
        else -> Settings.ACTION_SETTINGS
      }
      val opened = startActivitySafely(context, Intent(actionName)) ||
        (actionName != Settings.ACTION_SETTINGS && startActivitySafely(context, Intent(Settings.ACTION_SETTINGS)))
      return if (opened) {
        ActionResultOutput(ok = true, message = "เปิดหน้าการตั้งค่าแล้ว")
      } else {
        ActionResultOutput(ok = false, message = "เปิดการตั้งค่าไม่สำเร็จ")
      }
    }
  }
}
