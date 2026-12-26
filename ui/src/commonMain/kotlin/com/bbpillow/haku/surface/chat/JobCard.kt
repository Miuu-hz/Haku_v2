package com.bbpillow.haku.surface.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.job.AiJobRecord
import com.bbpillow.haku.job.AiJobRules
import com.bbpillow.haku.job.AiJobState
import com.bbpillow.haku.job.AiJobSuggestion
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import kotlinx.coroutines.delay

private const val PREVIEW_DELAY_MS = 400L

/** Work Haku offers to hand to a big AI, and the queue the user booked. */
@Composable
fun JobCard(
  suggestions: List<AiJobSuggestion>,
  jobs: List<AiJobRecord>,
  nowUtcMs: Long,
  /** Opens [BookJobDialog]; null = the user writes the job. */
  onBook: (AiJobSuggestion?) -> Unit,
  onSnooze: (AiJobSuggestion) -> Unit,
  onCancel: (AiJobRecord) -> Unit,
  modifier: Modifier = Modifier,
) {
  val clipboard = LocalClipboardManager.current
  SurfaceCard(modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("งานที่จองให้ AI", style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink, modifier = Modifier.weight(1f))
        Text("${jobs.size}/${AiJobRules.MAX_BOOKED}", style = MaterialTheme.typography.labelLarge, color = HakuColors.Muted)
      }
      jobs.forEach { job ->
        val actionLabel = if (job.state == AiJobState.ON_PC) "หยุด" else "ยกเลิก"
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          JobText(job.title, stateLabel(job, nowUtcMs), Modifier.weight(1f))
          CapsuleButton(actionLabel, onClick = { onCancel(job) }, outline = true, onClickLabel = "$actionLabel ${job.title}")
        }
      }
      if (jobs.any { it.isFree(nowUtcMs) }) {
        Text(
          "คอมทำให้เองเมื่อเชื่อมต่ออยู่ ถ้าคอมไม่ว่าง เปิดแชท AI ที่เชื่อมกับ Haku แล้วพิมพ์ “${AiJobRules.RUN_COMMAND}”",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
        CapsuleButton("คัดลอกข้อความ", onClick = { clipboard.setText(AnnotatedString(AiJobRules.RUN_COMMAND)) }, outline = true)
      }
      if (jobs.isNotEmpty() && suggestions.isNotEmpty()) HorizontalDivider(color = HakuColors.Line)
      if (suggestions.isNotEmpty()) Text("Haku เสนอให้ AI ช่วย", style = MaterialTheme.typography.labelSmall, color = HakuColors.Muted)
      suggestions.forEach { s ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          JobText(s.title, s.reason)
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CapsuleButton("ให้ AI ทำ", onClick = { onBook(s) }, onClickLabel = "ให้ AI ทำ ${s.title}")
            CapsuleButton("ไม่ใช่ตอนนี้", onClick = { onSnooze(s) }, outline = true, onClickLabel = "ยังไม่ให้ AI ทำ ${s.title}")
          }
        }
      }
      if (jobs.size < AiJobRules.MAX_BOOKED) CapsuleButton("เขียนงานเอง", onClick = { onBook(null) }, outline = true)
    }
  }
}

@Composable
private fun JobText(title: String, detail: String, modifier: Modifier = Modifier) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(title, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(detail, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
  }
}

private fun stateLabel(job: AiJobRecord, nowUtcMs: Long): String {
  val who = when {
    job.state == AiJobState.ON_PC -> "คอมทำอยู่"
    !job.isFree(nowUtcMs) -> "แชท AI ทำอยู่"
    job.pcFailed -> "คอมทำไม่ได้ รอแชท AI"
    else -> "รอคอมหรือแชท AI"
  }
  return "${AiJobRules.statusLabel(running = !job.isFree(nowUtcMs))} · $who"
}

/**
 * The user reads and can change the exact text, and picks the page categories the job may read: pressing จอง is the consent
 * to send both. No category is picked for them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookJobDialog(
  initialPrompt: String,
  /** Category id to its name. */
  categories: List<Pair<String, String>>,
  /** Titles of the pages that would go out with this text and these categories if the job started now. */
  preview: suspend (String, Set<String>) -> List<String>,
  onBook: (String, Set<String>) -> Unit,
  onDismiss: () -> Unit,
) {
  var prompt by remember(initialPrompt) { mutableStateOf(initialPrompt) }
  var picked by remember(initialPrompt) { mutableStateOf(emptySet<String>()) }
  var pages by remember(initialPrompt) { mutableStateOf<List<String>?>(null) }
  LaunchedEffect(prompt, picked) {
    pages = null
    if (picked.isEmpty() || prompt.isBlank()) return@LaunchedEffect
    delay(PREVIEW_DELAY_MS)
    pages = preview(prompt, picked)
  }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("จองงานให้ AI", style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink) },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = prompt,
          onValueChange = { prompt = it.take(AiJobRules.MAX_PROMPT_CHARS) },
          label = { Text("งานที่จะให้ทำ") },
          minLines = 4,
          maxLines = 10,
          modifier = Modifier.fillMaxWidth(),
          textStyle = MaterialTheme.typography.bodyMedium,
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = HakuColors.Ink,
            unfocusedBorderColor = HakuColors.Line,
            focusedLabelColor = HakuColors.Ink,
          ),
        )
        if (categories.isNotEmpty()) {
          Text("ให้อ่านความจำหมวดไหนได้ (ไม่เลือก = ไม่ให้อ่าน)", style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            categories.forEach { (id, name) ->
              FilterChip(name, selected = id in picked, onClick = { picked = if (id in picked) picked - id else picked + id }, role = Role.Checkbox)
            }
          }
          if (picked.isNotEmpty()) {
            val found = pages
            Text(
              when {
                found == null -> "กำลังดูว่าจะแนบอะไร"
                found.isEmpty() -> "ไม่พบเนื้อหาที่ตรงกับงานนี้ในหมวดที่เลือก"
                else -> "จะแนบส่วนที่ตรงกับงานจาก: ${found.joinToString(", ")}"
              },
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Body,
            )
          }
        }
        Text(
          "ข้อความนี้และส่วนที่แนบจะออกจากเครื่องไปให้ Claude บนคอมของคุณ หรือแชท AI ที่คุณเชื่อมไว้ถ้าคอมทำไม่ได้ " +
            "Haku ค้นส่วนที่แนบอีกครั้งตอนเริ่มงาน หน้าที่ล็อกและไดอารีไม่ถูกส่ง คอมอ่านไฟล์ในโฟลเดอร์งานได้แต่แก้ไม่ได้",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
    },
    confirmButton = { CapsuleButton("จอง", onClick = { onBook(prompt, picked) }, enabled = prompt.isNotBlank()) },
    dismissButton = { CapsuleButton("ยังไม่จอง", onClick = onDismiss, outline = true) },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}
