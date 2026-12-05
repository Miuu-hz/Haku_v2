package com.bbpillow.haku

import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.runtime.Composable
import com.bbpillow.haku.surface.components.ConfirmDialog
import com.bbpillow.haku.surface.onboarding.ModelChoice

/** True on mobile data, a metered hotspot, or no network at all: the model files are 0.5–3.7 GB. */
fun isMeteredNetwork(context: Context): Boolean =
  context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true

/** A model download waiting for the user's yes; [metered] = not on Wi-Fi when it was asked. */
data class DownloadAsk(val choice: ModelChoice, val metered: Boolean)

/**
 * The question before a model download (onboarding + model manager). A new download always asks; a resume asks only
 * on mobile data. [onConfirm] gets allowMetered = the user said yes while on mobile data.
 */
@Composable
fun DownloadConfirmDialog(ask: DownloadAsk?, onConfirm: (ModelChoice, Boolean) -> Unit, onDismiss: () -> Unit) {
  ask ?: return
  val size = "${ask.choice.sizeGb} GB"
  ConfirmDialog(
    title = "ดาวน์โหลด ${ask.choice.title}",
    message = if (ask.metered) {
      "ตอนนี้ไม่ได้ต่อ Wi-Fi ไฟล์ $size จะใช้เน็ตมือถือ $size และกินแบตมาก แนะนำต่อ Wi-Fi ก่อน"
    } else {
      "ไฟล์ $size โหลดผ่าน Wi-Fi ถ้า Wi-Fi หลุดจะหยุดรอไว้ ไม่สลับไปใช้เน็ตมือถือเอง"
    },
    confirmText = if (ask.metered) "ใช้เน็ตมือถือ" else "ดาวน์โหลด",
    dismissText = if (ask.metered) "รอ Wi-Fi" else "ยกเลิก",
    onConfirm = { onConfirm(ask.choice, ask.metered) },
    onDismiss = onDismiss,
  )
}
