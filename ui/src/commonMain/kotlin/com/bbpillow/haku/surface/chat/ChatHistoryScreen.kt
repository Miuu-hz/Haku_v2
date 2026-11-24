package com.bbpillow.haku.surface.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.bbpillow.haku.surface.components.ScreenTitle
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

@Composable
fun ChatHistoryScreen(
  sessions: List<ChatSessionSummary>,
  /** e.g. "อ. 3 พ.ย." for a time; the caller knows the time zone. */
  dateLabel: (Long) -> String,
  onBack: () -> Unit,
  onOpen: (Long) -> Unit,
  onDelete: (Long) -> Unit,
  onTogglePin: (Long) -> Unit,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
) {
  Column(
    modifier = modifier
      .fillMaxSize()
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    BackIconButton(onBack)

    ScreenTitle("แชทก่อนหน้า", eyebrow = "เก็บในเครื่อง หายใน 7 วันถ้าไม่ปักหมุด")

    LazyColumn(
      modifier = Modifier.fillMaxWidth().weight(1f),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (sessions.isEmpty()) {
        item {
          Text(
            text = "ยังไม่มีแชทก่อนหน้า",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Muted,
            modifier = Modifier.padding(start = 6.dp),
          )
        }
      } else {
        items(sessions, key = { it.id }) { session ->
          ChatSessionCard(
            session = session,
            dateLabel = dateLabel,
            onOpen = onOpen,
            onDelete = onDelete,
            onTogglePin = onTogglePin,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatSessionCard(
  session: ChatSessionSummary,
  dateLabel: (Long) -> String,
  onOpen: (Long) -> Unit,
  onDelete: (Long) -> Unit,
  onTogglePin: (Long) -> Unit,
) {
  var confirmingDelete by remember(session.id) { mutableStateOf(false) }

  SurfaceCard(Modifier.fillMaxWidth()) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(HakuRadius.Small)
        .clickable(role = Role.Button, onClickLabel = "เปิดแชท") { onOpen(session.id) },
    ) {
      Text(
        text = session.title,
        style = MaterialTheme.typography.bodyMedium,
        color = HakuColors.Ink,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      FlowRow(
        modifier = Modifier.padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = "${dateLabel(session.lastAtMs)} · ${session.turns} ข้อความ",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
        if (session.pinned) {
          StatusChip("ปักหมุดแล้ว", SemanticTone.GREY)
        }
      }
    }

    FlowRow(
      modifier = Modifier
        .fillMaxWidth()
        .padding(top = 6.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      if (!confirmingDelete) {
        ActionTextButton(
          text = if (session.pinned) "เลิกปักหมุด" else "ปักหมุด",
          onClick = { onTogglePin(session.id) },
        )
        ActionTextButton(
          text = "ลบ",
          onClick = { confirmingDelete = true },
        )
      } else {
        Box(Modifier.defaultMinSize(minHeight = 44.dp), contentAlignment = Alignment.CenterStart) {
          Text(
            text = "ลบเรื่องนี้?",
            style = MaterialTheme.typography.labelLarge,
            color = HakuColors.Muted,
          )
        }
        ActionTextButton(
          text = "ลบ",
          onClick = {
            confirmingDelete = false
            onDelete(session.id)
          },
        )
        ActionTextButton(
          text = "ไม่ลบ",
          onClick = { confirmingDelete = false },
        )
      }
    }
  }
}

@Composable
private fun ActionTextButton(text: String, onClick: () -> Unit) {
  Box(
    modifier = Modifier
      .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
      .clip(HakuRadius.Button)
      .clickable(role = Role.Button, onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelLarge,
      color = HakuColors.Ink,
    )
  }
}
