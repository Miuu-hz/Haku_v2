package com.bbpillow.haku.surface.soon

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.DevelopingNotice
import com.bbpillow.haku.surface.components.FilterChip
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

private enum class SharePermission(val label: String, val detail: String) {
  READ_ONLY("อ่านอย่างเดียว", "เปิดอ่านเนื้อหาหน้านี้ได้ แต่แก้ไขไม่ได้"),
  CAN_EDIT("แก้ไขได้", "เพิ่มหรือแก้ข้อความในหน้านี้ร่วมกันได้"),
  KEEP_COPY("เก็บสำเนาได้", "บันทึกสำเนาเก็บไว้ในเครื่องของอีกฝ่ายได้"),
}

private data class SampleShareMember(
  val id: String,
  val displayName: String,
  val hakuId: String,
  val permission: SharePermission,
)

private val sampleInitialMembers = listOf(
  SampleShareMember("1", "คุณบี", "7c1e…b42a", SharePermission.READ_ONLY),
  SampleShareMember("2", "คุณต้น", "e05d…91f3", SharePermission.CAN_EDIT),
)

/** Preview screen for sharing one note with someone found by Haku ID. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ShareNoteScreen(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var hakuIdInput by remember { mutableStateOf("") }
  var selectedPermission by remember { mutableStateOf(SharePermission.READ_ONLY) }
  var actionNotice by remember { mutableStateOf<String?>(null) }
  val sharedWith = remember { mutableStateListOf(*sampleInitialMembers.toTypedArray()) }

  Column(
    modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("แชร์โน้ตด้วย Haku ID", onBack)
    DevelopingNotice("แชร์โน้ตหนึ่งหน้าให้คนที่หาเจอด้วย Haku ID")

    SurfaceCard(Modifier.fillMaxWidth()) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(HakuIcons.File, contentDescription = null, tint = HakuColors.Ink, modifier = Modifier.size(18.dp))
        Text("โน้ตที่กำลังจะแชร์", style = MaterialTheme.typography.labelMedium, color = HakuColors.Muted)
      }
      Text(
        "แผนเดินทางทริปเชียงใหม่",
        style = MaterialTheme.typography.titleMedium,
        color = HakuColors.Ink,
        modifier = Modifier.padding(top = 6.dp),
      )
      Text(
        "เช็กเวลาขึ้นเครื่อง ที่พัก 2 คืน และร้านอาหารที่อยากไป",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        modifier = Modifier.padding(top = 2.dp),
      )
    }

    SectionLabel("ส่งให้ใคร", Modifier.padding(top = 4.dp))
    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
          value = hakuIdInput,
          onValueChange = { hakuIdInput = it },
          modifier = Modifier.fillMaxWidth(),
          label = { Text("Haku ID ของผู้รับ") },
          placeholder = { Text("วางรหัส Haku ID ที่ได้จากเจ้าตัว") },
          singleLine = true,
          textStyle = MaterialTheme.typography.bodyLarge,
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = HakuColors.Ink,
            unfocusedBorderColor = HakuColors.LineStrong,
            focusedLabelColor = HakuColors.Ink,
          ),
        )
        Text(
          "Haku ID เป็นเพียงชื่อสำหรับค้นหา ไม่ใช่หลักฐานยืนยันตัวตน ควรเช็ก ID กับเจ้าตัวก่อนแชร์",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.OrangeInk,
        )
      }
    }

    SectionLabel("สิทธิ์ที่ให้ได้", Modifier.padding(top = 4.dp))
    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          SharePermission.entries.forEach { perm ->
            FilterChip(
              text = perm.label,
              selected = selectedPermission == perm,
              onClick = { selectedPermission = perm },
              role = Role.RadioButton,
            )
          }
        }
        Text(
          selectedPermission.detail,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
        Text(
          "ผู้รับต้องกดยอมรับคำขอก่อน จึงจะเปิดอ่านโน้ตนี้ได้",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Body,
        )
        CapsuleButton(
          text = "ส่งคำขอแชร์",
          onClick = { actionNotice = "ยังใช้ไม่ได้ กำลังพัฒนา" },
          modifier = Modifier.fillMaxWidth(),
        )
        actionNotice?.let { note ->
          Text(
            note,
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.OrangeInk,
          )
        }
      }
    }

    SectionHeader(
      "คนที่มีสิทธิ์อยู่ตอนนี้",
      trailing = "${sharedWith.size} คน",
      modifier = Modifier.padding(top = 4.dp).semantics { heading() },
    )

    SurfaceCard(Modifier.fillMaxWidth()) {
      if (sharedWith.isEmpty()) {
        Text(
          "ยังไม่มีใครเข้าถึงโน้ตนี้",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      } else {
        Column {
          sharedWith.forEachIndexed { index, member ->
            ShareMemberRow(
              member = member,
              onStopShare = {
                sharedWith.remove(member)
                actionNotice = "ยังใช้ไม่ได้ กำลังพัฒนา"
              },
            )
            if (index < sharedWith.lastIndex) {
              HorizontalDivider(color = HakuColors.Line)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ShareMemberRow(
  member: SampleShareMember,
  onStopShare: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(
        "${member.displayName} · ${member.hakuId}",
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Ink,
      )
      StatusChip(member.permission.label, SemanticTone.GREY)
    }
    Box(
      modifier = Modifier
        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClick = onStopShare)
        .padding(horizontal = 10.dp, vertical = 6.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        "หยุดแชร์",
        style = MaterialTheme.typography.labelLarge,
        color = HakuColors.RedInk,
      )
    }
  }
}
