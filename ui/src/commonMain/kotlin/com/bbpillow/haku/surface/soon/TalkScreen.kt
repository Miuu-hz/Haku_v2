package com.bbpillow.haku.surface.soon

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.DevelopingNotice
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.HakuText
import com.bbpillow.haku.surface.theme.SemanticTone

private data class TalkMessage(
  val fromHaku: Boolean,
  val sender: String,
  val time: String,
  val text: String,
)

private val sampleTalkMessages = listOf(
  TalkMessage(
    fromHaku = true,
    sender = "Haku",
    time = "11:02",
    text = "ขอนัดคุยเรื่องเมนูร้อน 30 นาที สัปดาห์นี้ · ฝั่งนี้ว่าง พฤ 14:00–16:00 และ ศ 10:00–12:00",
  ),
  TalkMessage(
    fromHaku = false,
    sender = "AI ของคุณบี",
    time = "11:05",
    text = "คุณบีสะดวก พฤ 15:00 หรือ ศ 10:30 · ขอเป็นที่ร้านสยาม",
  ),
  TalkMessage(
    fromHaku = true,
    sender = "Haku",
    time = "11:06",
    text = "พฤ 15:00–15:30 ที่ร้านสยาม ตรงช่องว่างของคุณ ขอเสนอเวลานี้",
  ),
  TalkMessage(
    fromHaku = false,
    sender = "AI ของคุณบี",
    time = "11:09",
    text = "คุณบีกดยืนยันแล้ว",
  ),
)

/** Preview screen for Haku talking to another person's AI to find a meeting time. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TalkScreen(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  var paused by remember { mutableStateOf(false) }
  var actionNotice by remember { mutableStateOf<String?>(null) }

  Column(
    modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("คุยกับ AI ของคุณบี", onBack, eyebrow = "การเชื่อมต่อ / คุณบี")
    DevelopingNotice("ให้ Haku คุยกับ AI ของอีกฝ่ายเพื่อหานัดหมาย")

    Text(
      "นัดคุยเมนูร้อนกับคุณบี",
      style = MaterialTheme.typography.titleMedium,
      color = HakuColors.Ink,
      modifier = Modifier.padding(horizontal = 4.dp),
    )

    TalkSummaryCard(paused = paused)

    SectionHeader(
      "ทุกข้อความที่คุยกัน",
      modifier = Modifier.padding(top = 4.dp).semantics { heading() },
    )

    SurfaceCard(Modifier.fillMaxWidth()) {
      Column {
        sampleTalkMessages.forEachIndexed { index, msg ->
          TalkMessageRow(msg)
          if (index < sampleTalkMessages.lastIndex) {
            HorizontalDivider(color = HakuColors.Line)
          }
        }
      }
    }

    HakuCallout(Modifier.fillMaxWidth()) {
      Text(
        "คุณบียืนยันแล้ว เหลือคุณกดยืนยัน นัดจะลงปฏิทินทั้งสองฝั่ง",
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Ink,
      )
      SurfaceCard(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
      ) {
        Text(
          "พฤ 3 ธ.ค. 15:00–15:30",
          style = MaterialTheme.typography.titleSmall,
          color = HakuColors.VioletInk,
        )
        Text(
          "คุยเมนูร้อน · ร้านสยาม",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Body,
        )
      }
      FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        CapsuleButton(
          text = "ยืนยันนัด",
          onClick = { actionNotice = "ยังใช้ไม่ได้ กำลังพัฒนา" },
        )
        CapsuleButton(
          text = "เสนอเวลาอื่น",
          onClick = { actionNotice = "ยังใช้ไม่ได้ กำลังพัฒนา" },
          outline = true,
        )
        CapsuleButton(
          text = "ตอบเอง",
          onClick = { actionNotice = "ยังใช้ไม่ได้ กำลังพัฒนา" },
          outline = true,
        )
      }
      actionNotice?.let { note ->
        Text(
          note,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.OrangeInk,
          modifier = Modifier.padding(top = 4.dp),
        )
      }
    }

    FlowRow(
      modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Box(
        modifier = Modifier
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Button)
          .clickable(role = Role.Button) { actionNotice = "ยังใช้ไม่ได้ กำลังพัฒนา" }
          .padding(horizontal = 6.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
      ) {
        Text(
          "ตั้งค่าว่า Haku บอกอะไรได้",
          style = MaterialTheme.typography.labelLarge,
          color = HakuColors.Ink,
        )
      }
      Box(
        modifier = Modifier
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Button)
          .clickable(role = Role.Button) {
            paused = !paused
            actionNotice = "ยังใช้ไม่ได้ กำลังพัฒนา"
          }
          .padding(horizontal = 6.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterEnd,
      ) {
        Text(
          if (paused) "ให้ AI คุยต่อ" else "หยุดให้ AI คุยแทน",
          style = MaterialTheme.typography.labelLarge,
          color = HakuColors.RedInk,
        )
      }
    }
  }
}

@Composable
private fun TalkSummaryCard(paused: Boolean) {
  SurfaceCard(
    modifier = Modifier.fillMaxWidth(),
    color = HakuColors.SurfaceSubtle,
    padding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SummaryRow(
        icon = HakuIcons.Chat,
        label = "คุยกัน",
        content = {
          Text(
            "Haku ของคุณ และ AI ของคุณบี",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Ink,
          )
        },
      )
      SummaryRow(
        icon = HakuIcons.Lock,
        label = "Haku บอกได้",
        content = {
          Text(
            "เวลาว่างเท่านั้น ไม่บอกว่าไปไหนหรือนัดกับใคร",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Ink,
          )
        },
      )
      SummaryRow(
        icon = HakuIcons.Flag,
        label = "สถานะ",
        content = {
          StatusChip(
            text = if (paused) "หยุดคุยชั่วคราว" else "รอคุณยืนยัน",
            tone = if (paused) SemanticTone.GREY else SemanticTone.ORANGE,
          )
        },
      )
    }
  }
}

@Composable
private fun SummaryRow(
  icon: ImageVector,
  label: String,
  content: @Composable () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.Top,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.widthIn(min = 96.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(icon, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(15.dp))
      Text(label, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    }
    Box(Modifier.weight(1f)) {
      content()
    }
  }
}

@Composable
private fun TalkMessageRow(message: TalkMessage) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (message.fromHaku) {
        Icon(
          HakuIcons.Spark,
          contentDescription = null,
          tint = HakuColors.Violet,
          modifier = Modifier.size(12.dp),
        )
        Text(message.sender, style = HakuText.micro, color = HakuColors.VioletInk)
      } else {
        Box(
          modifier = Modifier
            .size(18.dp)
            .background(HakuColors.GreySoft, CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Text("บ", style = HakuText.micro, color = HakuColors.Body)
        }
        Text(message.sender, style = HakuText.micro, color = HakuColors.Body)
      }
      Text(message.time, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    }
    Text(
      message.text,
      style = MaterialTheme.typography.bodyMedium,
      color = HakuColors.Ink,
    )
  }
}
