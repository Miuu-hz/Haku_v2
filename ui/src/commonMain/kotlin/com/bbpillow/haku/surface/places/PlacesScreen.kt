package com.bbpillow.haku.surface.places

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.capture.PlaceCategory
import com.bbpillow.haku.capture.PlaceLifeArea
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.ConfirmDialog
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.settings.StyleSegmented
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private const val UNNAMED = "ยังไม่มีชื่อ"
private val Categories = listOf(PlaceCategory.HOME to "บ้าน", PlaceCategory.WORK to "ที่ทำงาน", PlaceCategory.OTHER to "อื่น ๆ")

/** The places Haku recognized; a tap names one. State-hoisted: the caller owns [state] (from PlacesPresenter). */
@Composable
fun PlacesScreen(
  state: PlacesUiState,
  onRename: (id: String, name: String, category: PlaceCategory) -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  onLifeArea: (id: String, area: PlaceLifeArea) -> Unit = { _, _ -> },
  /** A save that failed, in Thai; null = nothing to say. */
  message: String? = null,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var naming by remember { mutableStateOf<PlaceRow?>(null) }
  LazyColumn(modifier.fillMaxWidth(), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    item { BackTitle("สถานที่ของคุณ", onBack = onBack, eyebrow = "นับจาก ${PlacesPresenter.WINDOW_DAYS} วันล่าสุด เก็บในเครื่องนี้เท่านั้น") }
    message?.let { item { Text(it, style = MaterialTheme.typography.bodySmall, color = HakuColors.OrangeInk, modifier = Modifier.padding(start = 4.dp)) } }
    item {
      SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 2.dp)) {
        if (state.rows.isEmpty()) {
          Text(
            "ยังไม่มีสถานที่ Haku จะเพิ่มให้เมื่อคุณอยู่ที่ไหนนานพอ",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Muted,
            modifier = Modifier.padding(vertical = 14.dp),
          )
        }
        state.rows.forEachIndexed { i, row ->
          PlaceListRow(row, onClick = { naming = row }, divider = i < state.rows.lastIndex)
        }
      }
    }
    item {
      Text(
        "พิกัดดิบไม่ออกจากเครื่อง ส่งออกเฉพาะตอนถามชื่อพื้นที่ของที่ใหม่ ครั้งเดียวต่อแห่ง",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        modifier = Modifier.padding(horizontal = 4.dp),
      )
    }
  }
  naming?.let { row ->
    NamePlaceDialog(
      row,
      onSave = { name, category -> onRename(row.id, name, category); naming = null },
      onLifeArea = { onLifeArea(row.id, it) },
      onDismiss = { naming = null },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaceListRow(row: PlaceRow, onClick: () -> Unit, divider: Boolean) {
  Column(Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 52.dp)
        .clip(HakuRadius.Small)
        .clickable(role = Role.Button, onClickLabel = "ตั้งชื่อ", onClick = onClick)
        .padding(vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      val icon = when (row.category.takeIf { row.confirmed } ?: row.guess) {
        PlaceCategory.HOME -> HakuIcons.Home
        PlaceCategory.WORK -> HakuIcons.Work
        else -> HakuIcons.Route
      }
      Icon(icon, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(row.name ?: UNNAMED, style = MaterialTheme.typography.titleSmall, color = if (row.name == null) HakuColors.Muted else HakuColors.Ink)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          StatusChip("ไป ${row.visits} ครั้ง", SemanticTone.GREY)
          when {
            row.confirmed -> StatusChip("คุณตั้งชื่อ", SemanticTone.GREY, showCheck = true)
            row.guess == PlaceCategory.HOME -> StatusChip("Haku คิดว่าเป็นบ้าน", SemanticTone.VIOLET)
            row.guess == PlaceCategory.WORK -> StatusChip("Haku คิดว่าเป็นที่ทำงาน", SemanticTone.VIOLET)
            row.name != null -> StatusChip("Haku ตั้งให้", SemanticTone.VIOLET)
          }
        }
      }
      Icon(HakuIcons.Chevron, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(18.dp))
    }
    if (divider) HorizontalDivider(color = HakuColors.Line)
  }
}

@Composable
private fun NamePlaceDialog(row: PlaceRow, onSave: (String, PlaceCategory) -> Unit, onLifeArea: (PlaceLifeArea) -> Unit, onDismiss: () -> Unit) {
  var lifeArea by remember(row) { mutableStateOf(row.lifeArea) }
  val start = row.category.takeIf { row.confirmed } ?: row.guess ?: PlaceCategory.OTHER
  var category by remember(row) { mutableStateOf(start) }
  var name by remember(row) { mutableStateOf(row.name ?: Categories.first { it.first == start }.second.takeIf { start != PlaceCategory.OTHER }.orEmpty()) }
  ConfirmDialog(
    title = "ตั้งชื่อสถานที่",
    message = "บันทึกที่เขียนไว้แล้วจะเปลี่ยนเป็นชื่อนี้ด้วย",
    confirmText = "บันทึก",
    onConfirm = { if (name.isNotBlank()) onSave(name, category) },
    onDismiss = onDismiss,
  ) {
    OutlinedTextField(
      value = name,
      onValueChange = { name = it.take(PlacesPresenter.MAX_NAME_CHARS) },
      modifier = Modifier.fillMaxWidth(),
      label = { Text("ชื่อ") },
      singleLine = true,
      textStyle = MaterialTheme.typography.bodyMedium,
    )
    StyleSegmented(options = Categories, selected = category, onSelect = { category = it })
    Text("นับเวลาที่นี่เป็นด้านไหน", style = MaterialTheme.typography.labelMedium, color = HakuColors.Ink)
    LifeAreaPicker(lifeArea) { lifeArea = it; onLifeArea(it) }
  }
}

private val LifeAreas = listOf(
  PlaceLifeArea.HEALTH to "สุขภาพ",
  PlaceLifeArea.FAMILY to "ครอบครัว",
  PlaceLifeArea.WORK to "งาน",
  PlaceLifeArea.FRIENDS to "เพื่อน",
  PlaceLifeArea.NONE to "ไม่นับ",
)

/** One tap saves; nothing is selected until the user chooses (null = not chosen yet). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LifeAreaPicker(selected: PlaceLifeArea?, onSelect: (PlaceLifeArea) -> Unit) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    LifeAreas.forEach { (area, label) -> FilterChip(label, selected = area == selected, onClick = { onSelect(area) }) }
  }
}
