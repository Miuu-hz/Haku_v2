package com.bbpillow.haku.surface.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

/** Header of the "ถาม Haku" sheet: title, optional "ในเครื่อง" chip, topic/back button, overflow menu, and 44dp close. */
@Composable
internal fun AskSheetHeader(
  contextLabel: String?,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  engineLabel: String = "",
  hasHistory: Boolean = false,
  busy: Boolean = false,
  showTargets: Boolean = false,
  showNewTopic: Boolean = false,
  newTopicLabel: String = "＋ เรื่องใหม่",
  onNewTopic: () -> Unit = {},
  backToMainLabel: String? = null,
  onBackToMain: (() -> Unit)? = null,
  onOpenHistory: () -> Unit = {},
  onOpenLlmSettings: () -> Unit = {},
  onOpenPcTasks: () -> Unit = {},
  onImportFolder: (() -> Unit)? = null,
) {
  var menuOpen by remember { mutableStateOf(false) }

  BoxWithConstraints(modifier.fillMaxWidth()) {
    val narrow = maxWidth < 380.dp
    val compact = maxWidth < 340.dp
    val gap = if (compact) 4.dp else 8.dp

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(gap),
      ) {
        Row(
          Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            "ถาม Haku",
            style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
            color = HakuColors.Ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
          )
          if (!narrow) StatusChip("ในเครื่อง", SemanticTone.GREY)
        }
        if (onBackToMain != null && backToMainLabel != null) {
          CapsuleButton(text = backToMainLabel, onClick = onBackToMain, outline = true)
        } else if (showNewTopic) {
          CapsuleButton(text = newTopicLabel, onClick = onNewTopic, outline = true, onClickLabel = "เรื่องใหม่")
        }
        Box {
          Box(
            Modifier
              .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
              .clip(HakuRadius.Button)
              .clickable(role = Role.Button, onClickLabel = "ตัวเลือกแชท") { menuOpen = true },
            contentAlignment = Alignment.Center,
          ) {
            Icon(HakuIcons.More, contentDescription = "ตัวเลือกแชท", tint = HakuColors.Ink, modifier = Modifier.size(20.dp))
          }
          DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            if (hasHistory && !busy) {
              DropdownMenuItem(
                text = { Text("แชทก่อนหน้า") },
                onClick = { menuOpen = false; onOpenHistory() },
              )
            }
            DropdownMenuItem(
              text = { Text("AI ในเครื่อง · $engineLabel") },
              onClick = { menuOpen = false; onOpenLlmSettings() },
            )
            if (showTargets) {
              DropdownMenuItem(
                text = { Text("งานบนคอม") },
                onClick = { menuOpen = false; onOpenPcTasks() },
              )
            }
            if (onImportFolder != null) {
              DropdownMenuItem(
                text = { Text("นำเข้าไฟล์ AGENT.md") },
                onClick = { menuOpen = false; onImportFolder() },
              )
            }
          }
        }
        Box(
          Modifier
            .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
            .clip(HakuRadius.Button)
            .clickable(role = Role.Button, onClickLabel = "ปิด", onClick = onClose)
            .padding(horizontal = if (compact) 4.dp else 8.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text("ปิด", style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
        }
      }
      if (contextLabel != null) {
        Text("หน้านี้: $contextLabel", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      }
    }
  }
}
