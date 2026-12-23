package com.bbpillow.haku.surface.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

@Composable
fun HelpCard(
  topics: List<HelpTopic>,
  onPick: (String) -> Unit,
  onTutorial: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (topics.isEmpty()) return
  val singleTopic = topics.size == 1
  var expandedId by remember(topics) {
    mutableStateOf(if (singleTopic) topics.first().id else null)
  }

  SurfaceCard(
    modifier = modifier.fillMaxWidth().animateContentSize(),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      if (!singleTopic) {
        CapsuleButton(text = "ดูวิธีใช้พร้อมคลิป", onClick = { onTutorial("connect") }, outline = true)
      }
      topics.forEachIndexed { index, topic ->
        if (index > 0) {
          HorizontalDivider(color = HakuColors.Line)
        }
        val expanded = singleTopic || expandedId == topic.id
        HelpTopicSection(
          topic = topic,
          expanded = expanded,
          collapsible = !singleTopic,
          onToggle = {
            expandedId = if (expandedId == topic.id) null else topic.id
          },
          onPick = onPick,
          onTutorial = onTutorial,
        )
      }
    }
  }
}

@Composable
private fun HelpTopicSection(
  topic: HelpTopic,
  expanded: Boolean,
  collapsible: Boolean,
  onToggle: () -> Unit,
  onPick: (String) -> Unit,
  onTutorial: (String) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val headerModifier = if (collapsible) {
      Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 44.dp)
        .clip(HakuRadius.Small)
        .clickable(
          role = Role.Button,
          onClickLabel = if (expanded) "ย่อหัวข้อ" else "ดูตัวอย่าง",
          onClick = onToggle,
        )
        .padding(vertical = 4.dp)
    } else {
      Modifier.fillMaxWidth()
    }

    Row(
      modifier = headerModifier,
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = topic.title,
          style = MaterialTheme.typography.titleSmall,
          color = HakuColors.Ink,
        )
        Text(
          text = topic.summary,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Body,
        )
      }
      if (collapsible) {
        Icon(
          imageVector = HakuIcons.Chevron,
          contentDescription = null,
          tint = HakuColors.Muted,
          modifier = Modifier
            .padding(top = 2.dp)
            .size(18.dp)
            .rotate(if (expanded) 90f else 0f),
        )
      }
    }

    if (expanded) {
      topic.needs?.let { needs ->
        Text(
          text = needs,
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
        )
      }
      if (topic.id == "pc" || topic.id == "job") {
        CapsuleButton(text = "ดูคลิปวิธีใช้", onClick = { onTutorial(topic.id) }, outline = true)
      }
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        topic.examples.forEach { example ->
          HelpExampleRow(
            example = example,
            onClick = { onPick(example.text) },
          )
        }
      }
    }
  }
}

@Composable
private fun HelpExampleRow(
  example: HelpExample,
  onClick: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Small)
      .background(HakuColors.SurfaceSubtle, HakuRadius.Small)
      .border(1.dp, HakuColors.Line, HakuRadius.Small)
      .clickable(
        role = Role.Button,
        onClickLabel = "ใส่ในช่องพิมพ์",
        onClick = onClick,
      )
      .padding(horizontal = 12.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = example.text,
      style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
      color = HakuColors.Ink,
    )
    if (example.note.isNotBlank()) {
      Text(
        text = example.note,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }
  }
}
