package com.bbpillow.haku.surface.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.capture.diary.AddressForm
import com.bbpillow.haku.capture.diary.EndingParticle
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors

/** One-level sub-screen of Settings: "คำลงท้ายและชื่อเรียก" (the form that used to sit inline). State-hoisted. */
@Composable
fun StyleSettingsScreen(
  state: SettingsUiState,
  onBack: () -> Unit,
  onParticle: (EndingParticle) -> Unit,
  onAddress: (AddressForm) -> Unit,
  onNickname: (String) -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("คำลงท้ายและชื่อเรียก", onBack)
    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("คำลงท้าย", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        StyleSegmented(
          options = listOf(EndingParticle.KRAP to "ครับ", EndingParticle.KA to "ค่ะ", EndingParticle.NONE to "ไม่ใช้"),
          selected = state.style.particle,
          onSelect = onParticle,
        )
        Text("เรียกคุณว่า", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        StyleSegmented(
          options = listOf(AddressForm.KHUN to "คุณ", AddressForm.NICKNAME to "ชื่อเล่น", AddressForm.NONE to "ไม่เรียก"),
          selected = state.style.address,
          onSelect = onAddress,
        )
        if (state.style.address == AddressForm.NICKNAME) {
          OutlinedTextField(
            value = state.style.nickname,
            onValueChange = onNickname,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("ชื่อเล่นของคุณ") },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium,
          )
        }
      }
    }
    HakuCallout(Modifier.fillMaxWidth(), label = "Haku") {
      Text("ตัวอย่าง", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      Text(state.stylePreview, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink)
    }
  }
}
