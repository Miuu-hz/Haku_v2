package com.bbpillow.haku.surface.habit

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.capture.PlaceRecord
import com.bbpillow.haku.goal.HabitCue
import com.bbpillow.haku.goal.HabitDay
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.HighlightCard
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * State-hoisted setup screen for P5.15 habits ("สร้างนิสัยที่ดี").
 * Uses semantic theme tokens only: green (habit active), grey (unlinked/done), violet (Haku drafted). No red.
 */
@Composable
fun HabitSetupScreen(
  state: HabitSetupUiState,
  onBack: () -> Unit,
  onToggleExpand: (String) -> Unit,
  onChangePerWeek: (minimumId: String, delta: Int) -> Unit,
  onAnchorChange: (String) -> Unit,
  onTinyChange: (text: String, fromHaku: Boolean) -> Unit,
  onSelectCue: (HabitCue) -> Unit,
  onTimeChange: (String) -> Unit,
  onPlaceChange: (String) -> Unit,
  onSaveEditor: () -> Unit,
  onClearHabit: (String) -> Unit,
  onAddMinimum: (AddMinimumInput) -> Unit,
  onShortenTiny: (suspend (String) -> String?)? = null,
  confirmedPlaces: List<PlaceRecord> = emptyList(),
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var addOpen by remember { mutableStateOf(false) }

  Column(
    modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("สร้างนิสัยที่ดี", onBack)
    Text(
      "ด้านอื่นไม่ต้องเป็นเป้า แค่ไม่ให้พัง · แตะแถวเพื่อผูกกับสิ่งที่ทำอยู่แล้ว ให้กลายเป็นนิสัย",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(horizontal = 4.dp),
    )

    if (state.rows.isEmpty()) {
      EmptyHabitsCard(onAdd = { addOpen = true })
    } else {
      state.rows.forEach { row ->
        val expanded = state.expandedId == row.id && state.editor?.minimumId == row.id
        HabitItemCard(
          row = row,
          editor = if (expanded) state.editor else null,
          onToggleExpand = { onToggleExpand(row.id) },
          onChangePerWeek = { delta -> onChangePerWeek(row.id, delta) },
          onAnchorChange = onAnchorChange,
          onTinyChange = onTinyChange,
          onSelectCue = onSelectCue,
          onTimeChange = onTimeChange,
          onPlaceChange = onPlaceChange,
          onSaveEditor = onSaveEditor,
          onClearHabit = { onClearHabit(row.id) },
          onShortenTiny = onShortenTiny,
          confirmedPlaces = confirmedPlaces,
        )
      }
      CapsuleButton(
        text = "+ เพิ่ม",
        onClick = { addOpen = true },
        outline = true,
        modifier = Modifier.fillMaxWidth(),
      )
    }

    HabitFooter(cuedCount = state.cuedCount, maxCued = state.maxCued)
  }

  if (addOpen) {
    AddMinimumDialog(
      areaOptions = HabitSetupPresenter.availableAreaOptions(state.areas),
      onAdd = { input ->
        addOpen = false
        onAddMinimum(input)
      },
      onDismiss = { addOpen = false },
    )
  }
}

@Composable
private fun EmptyHabitsCard(onAdd: () -> Unit) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text(
        "ยังไม่มีเรื่องขั้นต่ำที่ตั้งไว้",
        style = MaterialTheme.typography.titleSmall,
        color = HakuColors.Ink,
      )
      Text(
        "เพิ่มเรื่องเล็กๆ ที่อยากรักษาไว้ในแต่ละด้าน เช่น กินข้าวเย็นด้วยกัน หรือเดิน 10 นาที แล้วค่อยผูกกับสิ่งที่ทำอยู่แล้ว",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
      CapsuleButton("+ เพิ่ม", onClick = onAdd, modifier = Modifier.fillMaxWidth())
    }
  }
}

@Composable
private fun HabitItemCard(
  row: HabitRowUi,
  editor: HabitEditorDraft?,
  onToggleExpand: () -> Unit,
  onChangePerWeek: (Int) -> Unit,
  onAnchorChange: (String) -> Unit,
  onTinyChange: (String, Boolean) -> Unit,
  onSelectCue: (HabitCue) -> Unit,
  onTimeChange: (String) -> Unit,
  onPlaceChange: (String) -> Unit,
  onSaveEditor: () -> Unit,
  onClearHabit: () -> Unit,
  onShortenTiny: (suspend (String) -> String?)?,
  confirmedPlaces: List<PlaceRecord>,
) {
  val content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
    HabitRowHeader(row = row, onToggleExpand = onToggleExpand, onChangePerWeek = onChangePerWeek)
    if (editor != null) {
      HorizontalDivider(color = HakuColors.Line, modifier = Modifier.padding(vertical = 12.dp))
      HabitEditorPanel(
        row = row,
        editor = editor,
        onAnchorChange = onAnchorChange,
        onTinyChange = onTinyChange,
        onSelectCue = onSelectCue,
        onTimeChange = onTimeChange,
        onPlaceChange = onPlaceChange,
        onSaveEditor = onSaveEditor,
        onClearHabit = onClearHabit,
        onShortenTiny = onShortenTiny,
        confirmedPlaces = confirmedPlaces,
      )
    }
  }
  if (editor != null) {
    HighlightCard(Modifier.fillMaxWidth(), content = content)
  } else {
    SurfaceCard(Modifier.fillMaxWidth(), content = content)
  }
}

@Composable
private fun HabitRowHeader(
  row: HabitRowUi,
  onToggleExpand: () -> Unit,
  onChangePerWeek: (Int) -> Unit,
) {
  val title = if (row.areaName.isBlank()) row.rule else "${row.areaName} · ${row.rule}"
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Column(
      modifier = Modifier
        .weight(1f)
        .defaultMinSize(minHeight = 44.dp)
        .clip(HakuRadius.Small)
        .clickable(role = Role.Button, onClick = onToggleExpand)
        .padding(vertical = 2.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Text(title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
      StatusChip(
        text = HabitSetupPresenter.rowChipText(row),
        tone = if (row.isHabit) SemanticTone.GREEN else SemanticTone.GREY,
      )
    }
    if (HabitDay.isDaily(row.cue, row.perWeek)) {
      Text("ทุกวัน", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(end = 8.dp))
    } else PerWeekStepper(
      perWeek = row.perWeek,
      areaLabel = row.areaName.ifBlank { row.rule },
      onChange = onChangePerWeek,
    )
  }
}

@Composable
private fun PerWeekStepper(
  perWeek: Int,
  areaLabel: String,
  onChange: (Int) -> Unit,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    StepButton(
      symbol = "−",
      description = "ลด $areaLabel",
      enabled = perWeek > HabitSetupPresenter.MIN_PER_WEEK,
      onClick = { onChange(-1) },
    )
    Text(
      "$perWeek ครั้ง",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Ink,
    )
    StepButton(
      symbol = "+",
      description = "เพิ่ม $areaLabel",
      enabled = perWeek < HabitSetupPresenter.MAX_PER_WEEK,
      onClick = { onChange(1) },
    )
  }
}

@Composable
private fun StepButton(
  symbol: String,
  description: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .size(44.dp)
      .clip(HakuRadius.Button)
      .background(if (enabled) HakuColors.SurfaceSubtle else HakuColors.Track, HakuRadius.Button)
      .border(1.dp, if (enabled) HakuColors.LineStrong else HakuColors.Line, HakuRadius.Button)
      .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
      .semantics { contentDescription = description },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      symbol,
      style = MaterialTheme.typography.titleSmall,
      color = if (enabled) HakuColors.Ink else HakuColors.Muted,
    )
  }
}

@Composable
private fun HabitEditorPanel(
  row: HabitRowUi,
  editor: HabitEditorDraft,
  onAnchorChange: (String) -> Unit,
  onTinyChange: (String, Boolean) -> Unit,
  onSelectCue: (HabitCue) -> Unit,
  onTimeChange: (String) -> Unit,
  onPlaceChange: (String) -> Unit,
  onSaveEditor: () -> Unit,
  onClearHabit: () -> Unit,
  onShortenTiny: (suspend (String) -> String?)?,
  confirmedPlaces: List<PlaceRecord>,
) {
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    OutlinedTextField(
      value = editor.anchor,
      onValueChange = onAnchorChange,
      modifier = Modifier.fillMaxWidth(),
      label = { Text("หลังจาก (สิ่งที่ทำอยู่แล้ว)") },
      placeholder = { Text("เช่น ปิดร้านตอนเย็น") },
      singleLine = true,
      textStyle = MaterialTheme.typography.bodyLarge,
      colors = habitFieldColors(),
    )

    TinyFieldRow(
      row = row,
      editor = editor,
      onTinyChange = onTinyChange,
      onShortenTiny = onShortenTiny,
    )

    CuePickerSection(
      editor = editor,
      onSelectCue = onSelectCue,
      onTimeChange = onTimeChange,
      onPlaceChange = onPlaceChange,
      confirmedPlaces = confirmedPlaces,
    )

    HabitPreviewCard(row = row, editor = editor)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      CapsuleButton("บันทึก", onClick = onSaveEditor, modifier = Modifier.fillMaxWidth())
      CapsuleButton("ไม่ทำเป็นนิสัย ใช้แค่นับ", onClick = onClearHabit, outline = true, modifier = Modifier.fillMaxWidth())
    }
  }
}

@Composable
private fun TinyFieldRow(
  row: HabitRowUi,
  editor: HabitEditorDraft,
  onTinyChange: (String, Boolean) -> Unit,
  onShortenTiny: (suspend (String) -> String?)?,
) {
  val scope = rememberCoroutineScope()
  val currentRowId by rememberUpdatedState(editor.minimumId)
  var shortening by remember(editor.minimumId) { mutableStateOf(false) }

  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(
      Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      OutlinedTextField(
        value = editor.tiny,
        onValueChange = { onTinyChange(it, false) },
        modifier = Modifier.weight(1f),
        label = { Text("ฉันจะ · รุ่น 2 นาที") },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge,
        colors = habitFieldColors(),
      )
      if (onShortenTiny != null) {
        ShortenButton(
          loading = shortening,
          onClick = {
            if (shortening) return@ShortenButton
            val requestRowId = editor.minimumId
            val source = editor.tiny.trim().ifEmpty { row.rule }
            shortening = true
            scope.launch {
              val raw = try {
                onShortenTiny(source)
              } catch (e: CancellationException) {
                throw e
              } catch (_: Exception) {
                null
              } finally {
                shortening = false
              }
              val cleaned = HabitSetupPresenter.cleanShortenedTiny(raw)
              if (cleaned != null && currentRowId == requestRowId) {
                onTinyChange(cleaned, true)
              }
            }
          },
        )
      }
    }
    if (editor.tinyDraftedByHaku) {
      StatusChip("Haku ร่าง · แก้ได้", SemanticTone.VIOLET, icon = HakuIcons.Spark)
    }
  }
}

@Composable
private fun ShortenButton(loading: Boolean, onClick: () -> Unit) {
  val shape = HakuRadius.Button
  Box(
    modifier = Modifier
      .defaultMinSize(minWidth = 72.dp, minHeight = 44.dp)
      .clip(shape)
      .background(if (loading) HakuColors.Track else HakuColors.VioletSoft, shape)
      .border(1.dp, if (loading) HakuColors.Line else HakuColors.Violet, shape)
      .clickable(enabled = !loading, role = Role.Button, onClick = onClick)
      .padding(horizontal = 12.dp, vertical = 10.dp),
    contentAlignment = Alignment.Center,
  ) {
    if (loading) {
      CircularProgressIndicator(
        modifier = Modifier.size(16.dp),
        strokeWidth = 2.dp,
        color = HakuColors.VioletInk,
      )
    } else {
      Text("ย่อให้", style = MaterialTheme.typography.labelMedium, color = HakuColors.VioletInk)
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CuePickerSection(
  editor: HabitEditorDraft,
  onSelectCue: (HabitCue) -> Unit,
  onTimeChange: (String) -> Unit,
  onPlaceChange: (String) -> Unit,
  confirmedPlaces: List<PlaceRecord>,
) {
  val options = listOf(
    HabitCue.TIME to "เวลา",
    HabitCue.PLACE to "ถึงที่",
    HabitCue.AFTER_APPOINTMENT to "หลังนัด",
    HabitCue.UNLOCK to "ปลดล็อก",
  )
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text("เตือนเมื่อ", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    FlowRow(
      Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      options.forEach { (cue, label) ->
        FilterChip(
          text = label,
          selected = editor.cue == cue,
          onClick = { onSelectCue(cue) },
          role = Role.RadioButton,
        )
      }
    }
    when (editor.cue) {
      HabitCue.TIME -> OutlinedTextField(
        value = editor.timeValue,
        onValueChange = onTimeChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("เวลา (HH:mm)") },
        placeholder = { Text(HabitSetupPresenter.DEFAULT_TIME) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        textStyle = MaterialTheme.typography.bodyLarge,
        colors = habitFieldColors(),
      )
      HabitCue.PLACE -> OutlinedTextField(
        value = editor.placeValue,
        onValueChange = onPlaceChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("สถานที่") },
        placeholder = { Text("เช่น บ้าน หรือ สวน") },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge,
        colors = habitFieldColors(),
      )
      HabitCue.AFTER_APPOINTMENT, HabitCue.UNLOCK, null -> Unit
    }
    editor.cue?.let { cue ->
      Text(
        HabitSetupPresenter.cueExplanation(cue, editor.timeValue, editor.placeValue, confirmedPlaces),
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
    editor.errorMessage?.let { msg ->
      Text(msg, style = MaterialTheme.typography.bodySmall, color = HakuColors.OrangeInk)
    }
  }
}

@Composable
private fun HabitPreviewCard(row: HabitRowUi, editor: HabitEditorDraft) {
  SurfaceCard(Modifier.fillMaxWidth(), color = HakuColors.SurfaceSubtle) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(
        HabitSetupPresenter.previewSentence(editor.anchor, editor.tiny, row.rule),
        style = MaterialTheme.typography.titleSmall,
        color = HakuColors.Ink,
      )
      Text(
        HabitSetupPresenter.previewFrequency(row.perWeek, editor.cue),
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
  }
}

@Composable
private fun HabitFooter(cuedCount: Int, maxCued: Int) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(
      "นิสัยที่มีตัวเตือน $cuedCount จาก $maxCued ข้อ · เริ่มน้อยไว้ก่อน",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
    )
    Text(
      "\"ย่อให้\" ใช้โมเดลในเครื่อง ข้อมูลไม่ออกจากเครื่อง",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddMinimumDialog(
  areaOptions: List<String>,
  onAdd: (AddMinimumInput) -> Unit,
  onDismiss: () -> Unit,
) {
  var selectedArea by remember { mutableStateOf(areaOptions.firstOrNull() ?: HabitSetupPresenter.DEFAULT_AREAS.first()) }
  var rule by remember { mutableStateOf("") }
  var perWeek by remember { mutableIntStateOf(HabitSetupPresenter.DEFAULT_PER_WEEK) }
  val canAdd = selectedArea.isNotBlank() && rule.isNotBlank()

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("เพิ่มเรื่องขั้นต่ำ", style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("ด้านชีวิต", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        FlowRow(
          Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          areaOptions.forEach { area ->
            FilterChip(
              text = area,
              selected = area == selectedArea,
              onClick = { selectedArea = area },
              role = Role.RadioButton,
            )
          }
        }
        if (selectedArea == HabitSetupPresenter.HEALTH_AREA_NAME) {
          Text(
            HabitSetupPresenter.HEALTH_AREA_NOTE,
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
          )
        }
        OutlinedTextField(
          value = rule,
          onValueChange = { rule = it.take(HabitSetupPresenter.MAX_RULE_CHARS) },
          modifier = Modifier.fillMaxWidth(),
          label = { Text("เรื่องที่อยากทำ") },
          placeholder = { Text("เช่น กินข้าวเย็นด้วยกัน") },
          singleLine = true,
          textStyle = MaterialTheme.typography.bodyLarge,
          colors = habitFieldColors(),
        )
        Row(
          Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text("สัปดาห์ละ", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
          PerWeekStepper(
            perWeek = perWeek,
            areaLabel = selectedArea,
            onChange = { delta ->
              perWeek = (perWeek + delta).coerceIn(HabitSetupPresenter.MIN_PER_WEEK, HabitSetupPresenter.MAX_PER_WEEK)
            },
          )
        }
      }
    },
    confirmButton = {
      CapsuleButton(
        text = "เพิ่ม",
        enabled = canAdd,
        onClick = { onAdd(AddMinimumInput(selectedArea, rule, perWeek)) },
      )
    },
    dismissButton = { CapsuleButton("ยกเลิก", onClick = onDismiss, outline = true) },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}

@Composable
private fun habitFieldColors() = OutlinedTextFieldDefaults.colors(
  focusedBorderColor = HakuColors.Ink,
  unfocusedBorderColor = HakuColors.LineStrong,
  focusedLabelColor = HakuColors.Ink,
)
