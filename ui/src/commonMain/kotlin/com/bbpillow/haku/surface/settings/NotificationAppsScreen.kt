package com.bbpillow.haku.surface.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.capture.notification.NotificationApp
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.HakuSwitch
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

@Composable
fun NotificationAppsScreen(
  apps: List<NotificationApp>,
  enabled: Set<String>,
  systemAccessOn: Boolean,
  onToggle: (packageName: String, on: Boolean) -> Unit,
  onOpenSystemAccess: () -> Unit,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("แจ้งเตือนจากแชทและเมล", onBack)

    SurfaceCard(Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Icon(HakuIcons.Lock, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
        Text(
          text = "Haku อ่านเฉพาะแอปที่เปิดไว้ เพื่อเสนอนัดให้คุณกดเพิ่มเอง อ่านคำตอบของงานที่คุณมอบหมาย (เฉพาะข้อความที่มีรหัส #งาน หรือจากชื่อผู้รับงาน เก็บไม่เกิน 200 ตัวอักษรในเครื่อง และลบเมื่อลบงาน) และจับสัญญาณงานจากแชทหรืออีเมล (เก็บเฉพาะวลีงานไม่เกิน 80 ตัวอักษร และชื่อผู้ส่งสั้นๆ ไม่เกิน 40 ตัวอักษร ไม่เก็บข้อความหรืออีเมลทั้งฉบับ สัญญาณที่ยังไม่ได้ทักจะลบอัตโนมัติภายใน 7 วัน ส่วนข้อความที่ Haku ทักให้ดูแล้วจะถูกลบจากคิวทันที และคงอยู่เฉพาะในแชท \"เตรียมงานกับ Haku\" จนกว่าคุณจะลบแชทนั้นหรือกด \"ลืมทุกอย่าง\") สำหรับเมล (Gmail, Outlook, Samsung Email ที่คุณเปิดไว้) เก็บผู้ส่ง หัวเรื่อง และข้อความช่วงต้นจากแจ้งเตือนของเมลทุกฉบับ ยกเว้นรหัส OTP และแจ้งเตือนธนาคารที่ตรวจพบ ไม่เกิน 200 ตัวอักษร แบบเข้ารหัสในเครื่อง ไม่เกิน 7 วัน ให้ AI ในเครื่องจัดหมวดและร่างคำตอบเมื่อคุณกด ไม่ส่งออกนอกเครื่อง ข้อความอื่นไม่ถูกเก็บ · ข้ามแจ้งเตือนไลฟ์เสมอ",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Ink,
          modifier = Modifier.weight(1f),
        )
      }
    }

    if (!systemAccessOn) {
      SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Orange) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          StatusChip("ยังไม่เปิดสิทธิ์", SemanticTone.ORANGE)
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Text(
              text = "ยังไม่ได้เปิดสิทธิ์อ่านแจ้งเตือนในระบบ สวิตช์ด้านล่างจะยังไม่ทำงาน",
              style = MaterialTheme.typography.bodySmall,
              color = HakuColors.Ink,
              modifier = Modifier.weight(1f),
            )
            CapsuleButton("เปิดสิทธิ์", onOpenSystemAccess)
          }
        }
      }
    }

    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        apps.forEach { app ->
          AppRow(
            app = app,
            checked = app.packageName in enabled,
            onToggle = { onToggle(app.packageName, it) },
          )
        }
      }
    }
  }
}

@Composable
private fun AppRow(
  app: NotificationApp,
  checked: Boolean,
  onToggle: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 48.dp)
      .toggleable(
        value = checked,
        role = Role.Switch,
        onValueChange = onToggle,
      ),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      modifier = Modifier
        .size(34.dp)
        .clip(HakuRadius.Button)
        .background(HakuColors.GreySoft),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = app.mono,
        color = HakuColors.GreyInk,
        fontWeight = FontWeight.Bold,
        style = MaterialTheme.typography.titleSmall,
      )
    }
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = app.name,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        color = HakuColors.Ink,
      )
      Text(
        text = app.note,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
    HakuSwitch(
      checked = checked,
      onCheckedChange = null,
    )
  }
}
