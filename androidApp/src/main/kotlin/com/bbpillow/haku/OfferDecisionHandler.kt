package com.bbpillow.haku

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.bbpillow.haku.platform.signals.CalendarWriter
import kotlinx.coroutines.launch

private const val OFFER_NOT_POSSIBLE = "เพิ่มนัดนี้ไม่ได้ ข้อเสนออาจหมดอายุ หรือคำสั่งถูกหยุดอยู่"
private const val CALENDAR_PERMISSION_NEEDED = "ต้องอนุญาตปฏิทินก่อนจึงจะเพิ่มนัดได้"

class OfferDecisionHandler(
  val onConfirm: (String) -> Unit,
  val onDismiss: (String) -> Unit,
  val message: String?,
)

@Composable
fun rememberOfferDecisionHandler(graph: AppGraph): OfferDecisionHandler {
  var decisionMessage by remember { mutableStateOf<String?>(null) }
  val context = LocalContext.current
  // graph.scope: a calendar write that has started must finish even if the user leaves this tab
  val confirm = { id: String ->
    graph.scope.launch { decisionMessage = graph.confirmOffer(id)?.message ?: OFFER_NOT_POSSIBLE }
    Unit
  }
  var waitingForPermission by remember { mutableStateOf<String?>(null) }
  val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
    val id = waitingForPermission ?: return@rememberLauncherForActivityResult
    waitingForPermission = null
    if (CalendarWriter.canWrite(context)) confirm(id) else decisionMessage = CALENDAR_PERMISSION_NEEDED
  }
  return OfferDecisionHandler(
    onConfirm = { id ->
      decisionMessage = null
      if (CalendarWriter.canWrite(context)) {
        confirm(id)
      } else {
        waitingForPermission = id
        calendarPermission.launch(arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR))
      }
    },
    onDismiss = { id ->
      decisionMessage = null
      graph.scope.launch { graph.dismissOffer(id) }
    },
    message = decisionMessage,
  )
}
