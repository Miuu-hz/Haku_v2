package com.bbpillow.haku.surface.soon

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.DevelopingNotice
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.SemanticTone

private enum class NotePrivacyLevel(val label: String) {
  SECRET("ลับ"),
  PUBLIC("ไม่ลับ"),
}

private data class SampleNotePrivacy(
  val id: String,
  val title: String,
  val subtitle: String,
)

private val sampleNotes = listOf(
  SampleNotePrivacy(
    id = "n1",
    title = "บันทึกความรู้สึกหลังคุยกับทีม",
    subtitle = "บันทึกส่วนตัว · อัปเดตวันนี้",
  ),
  SampleNotePrivacy(
    id = "n2",
    title = "รายละเอียดค่าใช้จ่ายบ้าน",
    subtitle = "ตัวเลขและเอกสาร · เมื่อวาน",
  ),
  SampleNotePrivacy(
    id = "n3",
    title = "รายการของต้องซื้อเข้าบ้าน",
    subtitle = "โน้ตทั่วไป · 3 วันก่อน",
  ),
)

/** Preview screen explaining secret vs non-secret note levels. */
@Composable
fun SecretScreen(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  val levels = remember {
    mutableStateMapOf<String, NotePrivacyLevel>().apply {
      sampleNotes.forEach { put(it.id, NotePrivacyLevel.SECRET) }
    }
  }
  var actionNotice by remember { mutableStateOf<String?>(null) }

  Column(
    modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("ส่วนลับและไม่ลับ", onBack)
    DevelopingNotice("การแยกระดับความลับของโน้ต")

    LevelExplainCard(
      title = "ลับ",
      tone = SemanticTone.BLUE,
      icon = HakuIcons.Lock,
      leftBar = HakuColors.Blue,
      description = "เข้ารหัสไว้ตลอด แม้ส่งออกไปแล้วก็ยังเปิดอ่านไม่ได้ ผู้รับต้องได้รับอนุญาตจากคุณก่อนจึงจะเปิดได้",
    )

    LevelExplainCard(
      title = "ไม่ลับ",
      tone = SemanticTone.GREY,
      icon = HakuIcons.Unlock,
      leftBar = null,
      description = "เปิดอ่านได้ตามปกติ เหมาะกับบันทึกทั่วไปหรือเรื่องที่พร้อมให้เปิดดูได้ทันที",
    )

    SectionHeader(
      "ตัวอย่างโน้ต",
      trailing = "ค่าเริ่มต้น: ลับ",
      modifier = Modifier.padding(top = 4.dp).semantics { heading() },
    )

    actionNotice?.let { note ->
      Text(
        note,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.OrangeInk,
        modifier = Modifier.padding(horizontal = 4.dp),
      )
    }

    sampleNotes.forEach { note ->
      val currentLevel = levels[note.id] ?: NotePrivacyLevel.SECRET
      SampleSecretNoteCard(
        note = note,
        selectedLevel = currentLevel,
        onSelectLevel = { chosen ->
          levels[note.id] = chosen
          actionNotice = "ยังใช้ไม่ได้ กำลังพัฒนา"
        },
      )
    }
  }
}

@Composable
private fun LevelExplainCard(
  title: String,
  tone: SemanticTone,
  icon: ImageVector,
  leftBar: Color?,
  description: String,
) {
  SurfaceCard(Modifier.fillMaxWidth(), leftBar = leftBar) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        StatusChip(text = title, tone = tone, icon = icon)
      }
      Text(
        description,
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Body,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SampleSecretNoteCard(
  note: SampleNotePrivacy,
  selectedLevel: NotePrivacyLevel,
  onSelectLevel: (NotePrivacyLevel) -> Unit,
) {
  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = if (selectedLevel == NotePrivacyLevel.SECRET) HakuIcons.Lock else HakuIcons.Unlock,
          contentDescription = null,
          tint = if (selectedLevel == NotePrivacyLevel.SECRET) HakuColors.Blue else HakuColors.Muted,
          modifier = Modifier.size(18.dp),
        )
        Column(Modifier.weight(1f)) {
          Text(note.title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
          Text(note.subtitle, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
      }
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        NotePrivacyLevel.entries.forEach { level ->
          FilterChip(
            text = level.label,
            selected = selectedLevel == level,
            onClick = { onSelectLevel(level) },
            role = Role.RadioButton,
          )
        }
      }
    }
  }
}
