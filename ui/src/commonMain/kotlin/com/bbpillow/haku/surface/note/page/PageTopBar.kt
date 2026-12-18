package com.bbpillow.haku.surface.note.page

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.BackIconButton
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

internal const val DELETE_PAGE_CONFIRM = "ลบหน้านี้ถาวร? เนื้อหาจะหายจากเครื่องและจากการค้นหา"

/** Back, category breadcrumb (ellipsized), the live lock chip, and a ⋯ menu with "ลบหน้า". */
@Composable
internal fun PageTopBar(
  breadcrumb: String,
  aiExternal: Boolean,
  onBack: () -> Unit,
  onDeletePage: () -> Unit,
  onSendToPc: (() -> Unit)? = null,
) {
  var menuOpen by remember { mutableStateOf(false) }
  var confirmOpen by remember { mutableStateOf(false) }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    BackIconButton(onClick = onBack, label = "กลับ")
    Text(
      text = breadcrumb,
      style = MaterialTheme.typography.bodyMedium,
      color = HakuColors.Muted,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    StatusChip(
      text = if (aiExternal) "AI ภายนอก" else "ในเครื่อง",
      tone = if (aiExternal) SemanticTone.ORANGE else SemanticTone.GREY,
      icon = HakuIcons.Lock,
    )
    Box {
      Box(
        modifier = Modifier
          .size(44.dp)
          .clip(CircleShape)
          .clickable(role = Role.Button, onClickLabel = "เมนูหน้า") { menuOpen = true },
        contentAlignment = Alignment.Center,
      ) {
        Icon(HakuIcons.More, contentDescription = "เมนูหน้า", tint = HakuColors.Body, modifier = Modifier.size(20.dp))
      }
      DropdownMenu(
        expanded = menuOpen,
        onDismissRequest = { menuOpen = false },
        containerColor = HakuColors.Surface,
        shape = HakuRadius.Small,
      ) {
        if (onSendToPc != null) {
          DropdownMenuItem(
            text = { Text("ส่งให้คอมทำต่อ", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink) },
            onClick = {
              menuOpen = false
              onSendToPc()
            },
          )
        }
        DropdownMenuItem(
          text = { Text("ลบหน้า", style = MaterialTheme.typography.bodyMedium, color = HakuColors.RedInk) },
          onClick = {
            menuOpen = false
            confirmOpen = true
          },
        )
      }
    }
  }

  if (confirmOpen) {
    AlertDialog(
      onDismissRequest = { confirmOpen = false },
      title = { Text("ลบหน้า", style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink) },
      text = { Text(DELETE_PAGE_CONFIRM, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Body) },
      confirmButton = {
        CapsuleButton(
          text = "ลบหน้า",
          onClick = {
            confirmOpen = false
            onDeletePage()
          },
        )
      },
      dismissButton = { CapsuleButton(text = "ไม่ลบ", onClick = { confirmOpen = false }, outline = true) },
      containerColor = HakuColors.Surface,
      shape = HakuRadius.Card,
    )
  }
}
