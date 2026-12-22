package com.bbpillow.haku.surface.note.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.page.CategoryRecord
import com.bbpillow.haku.page.PageProperties
import com.bbpillow.haku.page.PageProps
import com.bbpillow.haku.surface.tasks.DueDatePickerDialog
import com.bbpillow.haku.task.TaskRules
import com.bbpillow.haku.task.TaskStatus
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

internal const val AI_LOCKED_TEXT = "ล็อกในเครื่อง · ไม่ส่งออกนอกเครื่อง"
internal const val AI_OPEN_TEXT = "เปิดให้ Claude · ส่งได้เมื่อคุณกดยืนยันทุกครั้ง"
private val LabelWidth = 72.dp

/**
 * Property rows under the page title. Category and tags show only when they hold a value; a small
 * "+ เพิ่มคุณสมบัติ" button reveals the empty ones. "AI ภายนอก" is always shown.
 */
@Composable
internal fun PagePropertyRows(
  props: PageProps,
  categories: List<CategoryRecord>,
  onCategoryChange: (String?) -> Unit,
  onTagsChange: (List<String>) -> Unit,
  onAiExternalChange: (Boolean) -> Unit,
  onHideTitleChange: (Boolean) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  var revealed by remember { mutableStateOf(false) }
  var pickerOpen by remember { mutableStateOf(false) }
  val showCategory = props.hasCategory && (revealed || props.categoryId != null)
  val showTags = revealed || props.tags.isNotEmpty()

  Column(modifier = modifier.fillMaxWidth().padding(bottom = 8.dp)) {
    if (showCategory) {
      PropertyRow(label = "หมวด") {
        Text(
          text = PageProperties.breadcrumb(props.categoryId, categories),
          style = MaterialTheme.typography.bodyMedium,
          color = if (props.categoryId == null) HakuColors.Muted else HakuColors.Ink,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 44.dp)
            .clip(HakuRadius.Button)
            .clickable(role = Role.Button, onClickLabel = "เลือกหมวด") { pickerOpen = true }
            .padding(vertical = 12.dp),
        )
      }
    }
    if (showTags) TagsRow(tags = props.tags, onTagsChange = onTagsChange)
    AiExternalRow(aiExternal = props.aiExternal, onChange = onAiExternalChange)
    if (!props.aiExternal) {
      HideTitleRow(hideTitle = props.hideTitle, onChange = onHideTitleChange)
    }
    if (!(showCategory && showTags)) {
      Box(
        modifier = Modifier
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Button)
          .clickable(role = Role.Button, onClickLabel = "เพิ่มคุณสมบัติ") { revealed = true }
          .padding(horizontal = 4.dp),
        contentAlignment = Alignment.CenterStart,
      ) {
        Text("+ เพิ่มคุณสมบัติ", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
      }
    }
  }

  if (pickerOpen) {
    CategoryPickerDialog(
      selectedId = props.categoryId,
      categories = categories,
      onPick = { id ->
        pickerOpen = false
        onCategoryChange(id)
      },
      onDismiss = { pickerOpen = false },
    )
  }
}

@Composable
private fun PropertyRow(label: String, content: @Composable () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodyMedium,
      color = HakuColors.Muted,
      modifier = Modifier.width(LabelWidth),
    )
    Box(Modifier.weight(1f)) { content() }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagsRow(tags: List<String>, onTagsChange: (List<String>) -> Unit) {
  var editing by remember { mutableStateOf(false) }
  var draft by remember { mutableStateOf("") }
  val focusRequester = remember { FocusRequester() }
  var hadFocus by remember { mutableStateOf(false) }

  fun commit() {
    editing = false
    val next = PageProperties.parseTags(draft)
    if (next != tags) onTagsChange(next)
  }

  PropertyRow(label = "แท็ก") {
    if (editing) {
      BasicTextField(
        value = draft,
        onValueChange = { raw ->
          draft = raw.replace('\n', ',').take(PageProperties.MAX_TAGS * (PageProperties.MAX_TAG_CHARS + 2))
          if ('\n' in raw) commit()
        },
        singleLine = true,
        modifier = Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 44.dp)
          .focusRequester(focusRequester)
          .onFocusChanged { f ->
            if (f.isFocused) hadFocus = true else if (hadFocus && editing) commit()
          }
          .padding(vertical = 12.dp),
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = HakuColors.Ink),
        cursorBrush = SolidColor(HakuColors.Ink),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { commit() }),
        decorationBox = { inner ->
          Box {
            if (draft.isEmpty()) {
              Text("พิมพ์แท็ก คั่นด้วยจุลภาค", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
            }
            inner()
          }
        },
      )
      LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    } else {
      FlowRow(
        modifier = Modifier
          .fillMaxWidth()
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Button)
          .clickable(role = Role.Button, onClickLabel = "แก้แท็ก") {
            draft = PageProperties.formatTags(tags)
            hadFocus = false
            editing = true
          }
          .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (tags.isEmpty()) {
          Text("เพิ่มแท็ก", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
        }
        tags.forEach { StatusChip(text = it, tone = SemanticTone.GREY) }
      }
    }
  }
}

@Composable
private fun AiExternalRow(aiExternal: Boolean, onChange: (Boolean) -> Unit) {
  PropertyRow(label = "AI ภายนอก") {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        StatusChip(
          text = if (aiExternal) AI_OPEN_TEXT else AI_LOCKED_TEXT,
          tone = if (aiExternal) SemanticTone.ORANGE else SemanticTone.GREY,
        )
        Text(
          text = "เปิดเมื่ออยากให้ AI ภายนอกช่วยอ่านหน้านี้",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
      Switch(
        checked = aiExternal,
        onCheckedChange = onChange,
        modifier = Modifier.semantics { contentDescription = "เปิดให้ AI ภายนอกอ่านหน้านี้" },
        colors = propertySwitchColors(),
      )
    }
  }
}

@Composable
private fun HideTitleRow(hideTitle: Boolean, onChange: (Boolean) -> Unit) {
  PropertyRow(label = "") {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "ซ่อนชื่อจาก AI ด้วย",
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Ink,
        )
        Text(
          text = "แม้เปิดให้ AI เห็นชื่อหน้าที่ล็อก หน้านี้จะไม่โผล่เลย",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
      Switch(
        checked = hideTitle,
        onCheckedChange = onChange,
        modifier = Modifier.semantics { contentDescription = "ซ่อนชื่อหน้านี้จาก AI ภายนอก" },
        colors = propertySwitchColors(),
      )
    }
  }
}

@Composable
private fun propertySwitchColors() = SwitchDefaults.colors(
  checkedThumbColor = HakuColors.Surface,
  checkedTrackColor = HakuColors.Orange,
  uncheckedThumbColor = HakuColors.Surface,
  uncheckedTrackColor = HakuColors.Grey,
  uncheckedBorderColor = HakuColors.Grey,
)

@Composable
private fun CategoryPickerDialog(
  selectedId: String?,
  categories: List<CategoryRecord>,
  onPick: (String?) -> Unit,
  onDismiss: () -> Unit,
) {
  val items = remember(categories) { PageProperties.pickerItems(categories) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("เลือกหมวด", style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink) },
    text = {
      Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
        PickerRow(PageProperties.NO_CATEGORY, depth = 0, selected = selectedId == null) { onPick(null) }
        items.forEach { PickerRow(it.name, it.depth, selected = it.id == selectedId) { onPick(it.id) } }
      }
    },
    confirmButton = { CapsuleButton(text = "ปิด", onClick = onDismiss, outline = true) },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}

@Composable
private fun PickerRow(name: String, depth: Int, selected: Boolean, onClick: () -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 48.dp)
      .clip(HakuRadius.Button)
      .background(if (selected) HakuColors.SurfaceSelected else HakuColors.Surface, HakuRadius.Button)
      .clickable(role = Role.Button, onClickLabel = name, onClick = onClick)
      .padding(start = (8 + depth * 16).dp, end = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Text(
      text = name,
      style = MaterialTheme.typography.bodyLarge,
      color = if (name == PageProperties.NO_CATEGORY && depth == 0) HakuColors.Muted else HakuColors.Ink,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (selected) Icon(HakuIcons.Check, contentDescription = "เลือกอยู่", tint = HakuColors.Ink, modifier = Modifier.size(16.dp))
  }
}

/**
 * TASK page rows (กำหนด · ผู้รับ · สถานะ). Pure view of the linked task: every change goes to the task
 * through the callbacks, nothing is kept on the page. Clock time stays in the full task editor.
 */
@Composable
fun TaskPropertyRows(
  dueDay: String?,
  dueLabel: String?,
  assignee: String?,
  status: TaskStatus,
  onDueDayChange: (String?) -> Unit,
  onAssigneeChange: (String?) -> Unit,
  onStatusChange: (TaskStatus) -> Unit,
  onOpenFullEditor: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var datePickerOpen by remember { mutableStateOf(false) }
  Column(modifier = modifier.fillMaxWidth().padding(bottom = 4.dp)) {
    PropertyRow(label = "กำหนด") {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = dueLabel ?: "ตั้งกำหนด",
          style = MaterialTheme.typography.bodyMedium,
          color = if (dueLabel == null) HakuColors.Muted else HakuColors.Ink,
          modifier = Modifier
            .weight(1f)
            .defaultMinSize(minHeight = 44.dp)
            .clip(HakuRadius.Button)
            .clickable(role = Role.Button, onClickLabel = "เลือกวันกำหนด") { datePickerOpen = true }
            .padding(vertical = 12.dp),
        )
        if (dueDay != null) {
          Text(
            text = "ล้าง",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Muted,
            modifier = Modifier
              .defaultMinSize(minHeight = 44.dp)
              .clip(HakuRadius.Button)
              .clickable(role = Role.Button, onClickLabel = "ล้างวันกำหนด") { onDueDayChange(null) }
              .padding(horizontal = 8.dp, vertical = 12.dp),
          )
        }
      }
    }
    AssigneeRow(assignee = assignee, onChange = onAssigneeChange)
    PropertyRow(label = "สถานะ") {
      FlowRowOfStatuses(status = status, onChange = onStatusChange)
    }
    Box(Modifier.padding(vertical = 4.dp)) {
      CapsuleButton(text = "ตามงาน / แก้รายละเอียดเต็ม", onClick = onOpenFullEditor, outline = true)
    }
    Text(
      text = "งานแยกจากหน้า: ล็อก AI ภายนอกของหน้าไม่คุมชื่อ ผู้รับ และกำหนดของงานนี้",
      style = MaterialTheme.typography.labelSmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(top = 2.dp),
    )
  }
  if (datePickerOpen) {
    DueDatePickerDialog(initialDay = dueDay, onSelectDay = onDueDayChange, onDismiss = { datePickerOpen = false })
  }
}

@Composable
private fun AssigneeRow(assignee: String?, onChange: (String?) -> Unit) {
  var draft by remember(assignee) { mutableStateOf(assignee.orEmpty()) }
  var hadFocus by remember { mutableStateOf(false) }
  fun commit() {
    val next = draft.trim().ifEmpty { null }
    if (next != assignee) onChange(next)
  }
  PropertyRow(label = "ผู้รับ") {
    BasicTextField(
      value = draft,
      onValueChange = { draft = it.replace('\n', ' ').take(TaskRules.MAX_ASSIGNEE_CHARS) },
      singleLine = true,
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 44.dp)
        .onFocusChanged { f -> if (f.isFocused) hadFocus = true else if (hadFocus) commit() }
        .padding(vertical = 12.dp),
      textStyle = MaterialTheme.typography.bodyMedium.copy(color = HakuColors.Ink),
      cursorBrush = SolidColor(HakuColors.Ink),
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
      keyboardActions = KeyboardActions(onDone = { commit() }),
      decorationBox = { inner ->
        Box {
          if (draft.isEmpty()) Text("ไม่ระบุ (ทำเอง)", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
          inner()
        }
      },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowOfStatuses(status: TaskStatus, onChange: (TaskStatus) -> Unit) {
  FlowRow(
    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    TaskStatus.entries.forEach { s ->
      Text(
        text = s.thai,
        style = MaterialTheme.typography.bodyMedium,
        color = if (s == status) HakuColors.Surface else HakuColors.Ink,
        modifier = Modifier
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Button)
          .background(if (s == status) HakuColors.Ink else HakuColors.SurfaceSubtle, HakuRadius.Button)
          .clickable(role = Role.Button, onClickLabel = s.thai) { if (s != status) onChange(s) }
          .padding(horizontal = 12.dp, vertical = 12.dp),
      )
    }
  }
}

/** JOURNAL page header: Haku's diary lines for the day (read only, the diary file is never written here), then the user's own section. */
@Composable
fun JournalHeaderRows(hakuLines: List<String>, modifier: Modifier = Modifier) {
  Column(modifier = modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Text("Haku จดให้", style = MaterialTheme.typography.labelLarge, color = HakuColors.Muted)
    if (hakuLines.isEmpty()) {
      Text("ยังไม่มีบรรทัดจาก Haku วันนี้", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted)
    }
    hakuLines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body) }
    Text("ที่ฉันเขียน", style = MaterialTheme.typography.labelLarge, color = HakuColors.Muted, modifier = Modifier.padding(top = 10.dp))
  }
}
