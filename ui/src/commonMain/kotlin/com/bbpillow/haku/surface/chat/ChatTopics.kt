package com.bbpillow.haku.surface.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.DEVELOPING_LABEL
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

data class RunningPcTask(
  val id: String,
  val title: String,
  val status: String,
  val topicId: Long?,
  val stopping: Boolean,
)

private const val MAX_STRIP_TASKS = 3

@Composable
fun RunningTasksStrip(
  tasks: List<RunningPcTask>,
  onStop: (String) -> Unit,
  onOpenAll: () -> Unit,
  modifier: Modifier = Modifier,
) {
  if (tasks.isEmpty()) return
  SurfaceCard(
    modifier = modifier.fillMaxWidth(),
    color = HakuColors.SurfaceSubtle,
    padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      tasks.take(MAX_STRIP_TASKS).forEach { task ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = task.title,
              style = MaterialTheme.typography.bodyMedium,
              color = HakuColors.Ink,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = task.status,
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Muted,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          CapsuleButton(
            text = if (task.stopping) "กำลังหยุด…" else "หยุด",
            onClick = { onStop(task.id) },
            outline = true,
            enabled = !task.stopping,
            onClickLabel = "หยุดงาน ${task.title}",
          )
        }
      }
      if (tasks.size > MAX_STRIP_TASKS) {
        Box(
          modifier = Modifier
            .defaultMinSize(minHeight = 44.dp)
            .clip(HakuRadius.Button)
            .clickable(role = Role.Button, onClick = onOpenAll)
            .padding(horizontal = 4.dp, vertical = 10.dp),
          contentAlignment = Alignment.CenterStart,
        ) {
          Text(
            text = "ดูอีก ${tasks.size - MAX_STRIP_TASKS} งาน",
            style = MaterialTheme.typography.labelLarge,
            color = HakuColors.Muted,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TopicRow(
  title: String,
  meta: String,
  open: Boolean,
  badge: String?,
  onClick: () -> Unit,
  onDelete: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  var menuOpen by remember { mutableStateOf(false) }
  var confirmDelete by remember { mutableStateOf(false) }

  Box(modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .clip(HakuRadius.Card)
        .background(if (open) HakuColors.SurfaceSelected else Color.Transparent, HakuRadius.Card)
        .semantics { stateDescription = if (open) "กำลังเปิดอยู่" else "พับอยู่" }
        .combinedClickable(
          role = Role.Button,
          onClick = onClick,
          onLongClick = if (onDelete != null) { { menuOpen = true } } else null,
          onLongClickLabel = if (onDelete != null) "ตัวเลือก" else null,
        )
        .padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = HakuIcons.Chevron,
        contentDescription = null,
        tint = HakuColors.Muted,
        modifier = Modifier.size(16.dp).rotate(if (open) 90f else 0f),
      )
      // the badge under the title, not beside it: in the narrow column nothing of the title was left
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = title,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = if (open) FontWeight.SemiBold else null,
          color = HakuColors.Ink,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (badge != null) StatusChip(badge, SemanticTone.GREEN)
      }
      Text(
        text = meta,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        maxLines = 1,
      )
    }
    if (onDelete != null) {
      DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        DropdownMenuItem(
          text = { Text("ลบเรื่องนี้", color = HakuColors.Red) },
          onClick = {
            menuOpen = false
            confirmDelete = true
          },
        )
      }
      if (confirmDelete) {
        AlertDialog(
          onDismissRequest = { confirmDelete = false },
          title = { Text("ลบเรื่องนี้", style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink) },
          text = {
            Text(
              "ข้อความในเรื่อง \"$title\" จะถูกลบจากเครื่องนี้ บันทึกในไดอารีและโน้ตไม่ถูกลบ",
              style = MaterialTheme.typography.bodyMedium,
              color = HakuColors.Body,
            )
          },
          confirmButton = {
            CapsuleButton(text = "ลบ", onClick = { confirmDelete = false; onDelete() })
          },
          dismissButton = {
            CapsuleButton(text = "ไม่ลบ", onClick = { confirmDelete = false }, outline = true)
          },
          containerColor = HakuColors.Surface,
          shape = HakuRadius.Card,
        )
      }
    }
  }
}

@Composable
fun TopicList(
  topics: List<ChatTopicSummary>,
  openId: Long?,
  running: List<RunningPcTask>,
  dateLabel: (Long) -> String,
  onOpen: (Long) -> Unit,
  onDelete: ((Long) -> Unit)?,
  modifier: Modifier = Modifier,
) {
  Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
    topics.forEach { topic ->
      val isOpen = topic.id == openId
      TopicRow(
        title = topic.title,
        meta = if (isOpen) "ตอนนี้" else dateLabel(topic.lastAtMs),
        open = isOpen,
        badge = topicBadge(topic.id, topic.lastSource, openId, running),
        onClick = { onOpen(topic.id) },
        onDelete = if (onDelete != null) { { onDelete(topic.id) } } else null,
      )
    }
  }
}

internal fun topicBadge(
  topicId: Long,
  lastSource: ChatAnswerSource?,
  openId: Long?,
  running: List<RunningPcTask>,
): String? = when {
  running.any { it.topicId == topicId } -> "คอมกำลังทำ"
  lastSource == ChatAnswerSource.PC && topicId != openId -> "คอมตอบแล้ว"
  else -> null
}

@Composable
internal fun TopicSidebar(
  topics: List<ChatTopicSummary>,
  openId: Long?,
  running: List<RunningPcTask>,
  dateLabel: (Long) -> String,
  onOpen: (Long) -> Unit,
  onDelete: ((Long) -> Unit)?,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .width(250.dp)
      .fillMaxHeight()
      .verticalScroll(rememberScrollState())
      .padding(end = 12.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(
      text = "เรื่องที่คุย",
      style = MaterialTheme.typography.titleSmall,
      color = HakuColors.Ink,
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp).semantics { heading() },
    )
    TopicList(topics, openId, running, dateLabel, onOpen, onDelete)
  }
}

@Composable
internal fun OlderTopicsButton(count: Int, onClick: () -> Unit) {
  Box(
    modifier = Modifier
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Button)
      .clickable(role = Role.Button, onClick = onClick)
      .padding(horizontal = 4.dp, vertical = 10.dp),
    contentAlignment = Alignment.CenterStart,
  ) {
    Text(
      text = "ดูเรื่องเก่ากว่านี้ ($count)",
      style = MaterialTheme.typography.labelLarge,
      color = HakuColors.Muted,
    )
  }
}

@Composable
internal fun TargetPickerButton(
  target: ChatTarget,
  onPick: (ChatTarget) -> Unit,
  onOpenTalk: () -> Unit,
) {
  var open by remember { mutableStateOf(false) }
  val short = when (target) {
    ChatTarget.HAKU -> "Haku"
    ChatTarget.PC -> "คอม"
    ChatTarget.JOB -> "จอง"
  }
  Box {
    Box(
      modifier = Modifier
        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClickLabel = "เลือกว่าจะส่งถึงใคร") { open = true }
        .padding(horizontal = 10.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text("$short ▾", style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
      ChatTarget.entries.forEach { t ->
        DropdownMenuItem(
          text = { Text(if (t == target) "✓ ${t.label}" else t.label) },
          onClick = { open = false; onPick(t) },
          modifier = Modifier.semantics { selected = t == target },
        )
      }
      HorizontalDivider()
      DropdownMenuItem(
        text = { Text("AI ของคนอื่น · $DEVELOPING_LABEL") },
        onClick = { open = false; onOpenTalk() },
      )
    }
  }
}

@Composable
internal fun TargetHintRow(
  target: ChatTarget,
  sectionLabel: String?,
  onOpenPcTasks: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = if (target == ChatTarget.PC) (if (sectionLabel == null) "ส่งข้อความและไฟล์ที่แนบไปที่คอม" else "เรื่องนี้คู่กับคอม $sectionLabel") else "เลือกสิ่งที่จะแนบได้ในขั้นถัดไป",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.weight(1f),
    )
    if (target == ChatTarget.PC) {
      CapsuleButton(text = "ดูงานบนคอม", onClick = onOpenPcTasks, outline = true)
    }
  }
}

/** One picked file; [note] says what leaves the phone ("ข้อความ 12,400 ตัวอักษร · 9 KB"). */
data class ChatFileChip(val name: String, val note: String)

@Composable
internal fun FileChips(files: List<ChatFileChip>, reading: Boolean, onRemove: (Int) -> Unit, modifier: Modifier = Modifier) {
  // one row however many files: stacked, they push the input off the screen once the keyboard is open (Fold5 26 Dec)
  Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    files.forEachIndexed { i, file ->
      Row(
        Modifier
          .widthIn(max = 280.dp)
          .clip(HakuRadius.Card)
          .background(HakuColors.SurfaceSubtle, HakuRadius.Card)
          .border(1.dp, HakuColors.Line, HakuRadius.Card)
          .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(HakuIcons.File, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(18.dp))
        Column(Modifier.weight(1f, fill = false)) {
          Text(file.name, style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text("ส่ง${file.note}", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
          Modifier.size(44.dp).clip(HakuRadius.Button).clickable(role = Role.Button, onClickLabel = "เอาไฟล์ ${file.name} ออก") { onRemove(i) },
          contentAlignment = Alignment.Center,
        ) {
          Text("✕", style = MaterialTheme.typography.labelLarge, color = HakuColors.Muted)
        }
      }
    }
    if (reading) Text("กำลังอ่านไฟล์…", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
  }
}

@Composable
internal fun ReadOnlyFooter(
  onBackToMain: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Text(
      text = "แชทงานเก่า อ่านได้อย่างเดียว",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.weight(1f),
    )
    if (onBackToMain != null) {
      CapsuleButton(text = "กลับแชทหลัก", onClick = onBackToMain, outline = true)
    }
  }
}
