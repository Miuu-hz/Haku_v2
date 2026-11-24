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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.capture.notification.NotificationApp
import com.bbpillow.haku.surface.components.BackIconButton
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.ScreenTitle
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
    BackIconButton(onBack)

    ScreenTitle("แจ้งเตือนจากแอปแชท")

    SurfaceCard(Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Icon(HakuIcons.Lock, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
        Text(
          text = "Haku อ่านเฉพาะแอปที่เปิดไว้ เพื่อเสนอนัดให้คุณกดเพิ่มเอง ข้อความไม่ออกนอกเครื่องและไม่ถูกเก็บ · ข้ามแจ้งเตือนไลฟ์เสมอ",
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
    Switch(
      checked = checked,
      onCheckedChange = null,
      colors = SwitchDefaults.colors(
        checkedTrackColor = HakuColors.Ink,
        checkedThumbColor = HakuColors.Surface,
        uncheckedTrackColor = HakuColors.Track,
        uncheckedThumbColor = HakuColors.Muted,
        uncheckedBorderColor = HakuColors.Muted,
      ),
    )
  }
}
