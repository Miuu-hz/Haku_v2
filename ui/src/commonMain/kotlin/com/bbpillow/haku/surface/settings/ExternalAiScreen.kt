package com.bbpillow.haku.surface.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.network.ExternalAiConfig
import com.bbpillow.haku.network.ExternalAiUrls
import com.bbpillow.haku.skill.McpKeys
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.ConfirmDialog
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.SemanticTone

/**
 * Settings screen ("AI ภายนอก") for configuring an OpenAI-compatible endpoint using the user's own API key.
 * The existing API key is never passed to this composable or displayed back; only [hasKey] is shown.
 */
@Composable
fun ExternalAiScreen(
  config: ExternalAiConfig?,
  hasKey: Boolean,
  onSave: (baseUrl: String, model: String, apiKey: String?) -> Unit,
  onRemove: () -> Unit,
  onBack: () -> Unit,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
  modifier: Modifier = Modifier,
) {
  var baseUrl by remember(config?.baseUrl) { mutableStateOf(config?.baseUrl.orEmpty()) }
  var model by remember(config?.model) { mutableStateOf(config?.model.orEmpty()) }
  var apiKeyInput by remember { mutableStateOf("") }
  var error by remember { mutableStateOf<String?>(null) }
  var confirmingRemove by remember { mutableStateOf(false) }

  Column(
    modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackTitle("AI ภายนอก", onBack, eyebrow = "เชื่อมต่อด้วยกุญแจ API ของคุณเอง")

    SurfaceCard(Modifier.fillMaxWidth(), leftBar = HakuColors.Orange) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        StatusChip("ส่งออกนอกเครื่อง", SemanticTone.ORANGE)
        if (config != null && hasKey) {
          StatusChip("ตั้งค่าแล้ว", SemanticTone.GREEN, showCheck = true)
        } else {
          StatusChip("ยังไม่พร้อมใช้", SemanticTone.GREY)
        }
      }
      Text(
        "ข้อความที่คุณเลือกส่งจะออกจากโทรศัพท์เครื่องนี้ไปยังผู้ให้บริการภายนอก (อาจอยู่นอกประเทศไทย) " +
          "Haku จะแสดงข้อความจริงและขอให้คุณยืนยันทุกครั้งก่อนส่ง",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Ink,
        modifier = Modifier.padding(top = 8.dp),
      )
    }

    SectionLabel("การเชื่อมต่อ (OpenAI-Compatible)")
    SurfaceCard(Modifier.fillMaxWidth()) {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
          value = baseUrl,
          onValueChange = { baseUrl = it; error = null },
          modifier = Modifier.fillMaxWidth(),
          label = { Text("Base URL (https:// เท่านั้น)") },
          placeholder = { Text("https://api.openai.com/v1") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
          textStyle = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
          value = model,
          onValueChange = { model = it; error = null },
          modifier = Modifier.fillMaxWidth(),
          label = { Text("ชื่อโมเดล") },
          placeholder = { Text("gpt-4o-mini") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
          textStyle = MaterialTheme.typography.bodyMedium,
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Icon(HakuIcons.Lock, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(16.dp))
          Text("กุญแจ API เก็บแบบเข้ารหัสในเครื่อง", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.weight(1f))
          if (hasKey) {
            StatusChip("มีกุญแจ", SemanticTone.GREY)
          }
        }
        OutlinedTextField(
          value = apiKeyInput,
          onValueChange = { apiKeyInput = it; error = null },
          modifier = Modifier.fillMaxWidth(),
          label = {
            Text(if (hasKey) "กุญแจ API ใหม่ (เว้นว่างเพื่อใช้กุญแจเดิม)" else "กุญแจ API")
          },
          singleLine = true,
          visualTransformation = PasswordVisualTransformation(),
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
          textStyle = MaterialTheme.typography.bodyMedium,
        )
        Text(
          "ใช้โปรโตคอล https:// เท่านั้น ห้ามใส่กุญแจใน URL และจะไม่แสดงกุญแจเดิมซ้ำบนหน้าจอ",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
        error?.let { msg ->
          Text(msg, style = MaterialTheme.typography.bodySmall, color = HakuColors.OrangeInk)
        }
        CapsuleButton(
          text = "บันทึก",
          onClick = {
            val validUrl = try {
              ExternalAiUrls.validateBaseUrl(baseUrl)
            } catch (e: IllegalArgumentException) {
              error = e.message ?: "URL ไม่ถูกต้อง"
              return@CapsuleButton
            }
            val cleanModel = model.trim()
            if (cleanModel.isEmpty() || cleanModel.any { it == '\r' || it == '\n' || it.isISOControl() }) {
              error = "กรุณาระบุชื่อโมเดลให้ถูกต้อง"
              return@CapsuleButton
            }
            val cleanedKey = McpKeys.clean(apiKeyInput)
            if (cleanedKey == null && !hasKey) {
              error = "กรุณาใส่กุญแจ API"
              return@CapsuleButton
            }
            if (cleanedKey != null && !McpKeys.isUsable(cleanedKey)) {
              error = "กุญแจ API มีอักขระที่ใช้ไม่ได้"
              return@CapsuleButton
            }
            apiKeyInput = ""
            error = null
            onSave(validUrl, cleanModel, cleanedKey)
          },
          modifier = Modifier.fillMaxWidth(),
        )
      }
    }

    if (config != null || hasKey) {
      CapsuleButton(
        text = "ลบการตั้งค่าและกุญแจ",
        onClick = { confirmingRemove = true },
        modifier = Modifier.fillMaxWidth(),
        outline = true,
      )
    }
  }

  if (confirmingRemove) {
    ConfirmDialog(
      title = "ลบการตั้งค่า AI ภายนอก?",
      message = "URL โมเดล และกุญแจ API ที่บันทึกไว้จะถูกลบออกจากเครื่องทันที",
      confirmText = "ลบ",
      onConfirm = {
        apiKeyInput = ""
        error = null
        confirmingRemove = false
        onRemove()
      },
      onDismiss = { confirmingRemove = false },
    )
  }
}
