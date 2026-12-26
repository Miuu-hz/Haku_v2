package com.bbpillow.haku.surface.note.page

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.page.BlockRecord
import com.bbpillow.haku.page.attachment.attachmentMeta
import com.bbpillow.haku.page.attachment.isMarkdown
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

/**
 * How the host shows attachment bytes: the editor never touches files. Both run off the main thread in the host.
 * [loadThumbnail] returns a downsampled picture (null = cannot open); [hasText] says whether text was extracted.
 */
class AttachmentRendering(
  val loadThumbnail: suspend (BlockRecord) -> ImageBitmap?,
  val hasText: suspend (BlockRecord) -> Boolean,
  /** Opens a FILE block: Markdown inside Haku, anything else in the app the phone uses for it. */
  val onOpenFile: (BlockRecord) -> Unit,
)

private val ThumbMaxHeight = 280.dp

/** IMAGE block: the picture above (the caption field is drawn by the caller below it). */
@Composable
internal fun ImageThumbnail(block: BlockRecord, rendering: AttachmentRendering?, onDelete: () -> Unit, modifier: Modifier = Modifier) {
  val attachmentId = block.attachmentMeta()?.attachmentId
  val bitmap by produceState<ImageBitmap?>(null, block.id, attachmentId) {
    value = if (rendering == null || attachmentId == null) null else rendering.loadThumbnail(block)
  }
  Box(modifier = modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.TopEnd) {
    val shape = HakuRadius.Card
    val bmp = bitmap
    if (bmp != null) {
      Image(
        bitmap = bmp,
        contentDescription = block.text.ifBlank { "รูปที่แนบ" },
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxWidth().heightIn(max = ThumbMaxHeight).clip(shape),
      )
    } else {
      Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp).background(HakuColors.SurfaceSubtle, shape).border(1.dp, HakuColors.Line, shape),
        contentAlignment = Alignment.Center,
      ) {
        Text(if (rendering == null || attachmentId == null) "เปิดรูปไม่ได้" else "กำลังโหลดรูป…", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      }
    }
    DeleteChip(onDelete, "ลบรูป")
  }
}

/** FILE block: name, size and whether its text was read (searchable). Tap opens it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FileAttachmentRow(block: BlockRecord, rendering: AttachmentRendering?, onDelete: () -> Unit, modifier: Modifier = Modifier) {
  val meta = block.attachmentMeta()
  val openLabel = if (meta?.isMarkdown == true) "แตะเพื่ออ่าน" else "แตะเพื่อเปิดในแอปอื่น"
  val textRead by produceState<Boolean?>(null, block.id, meta?.attachmentId) {
    value = if (rendering == null || meta == null) false else rendering.hasText(block)
  }
  val shape = HakuRadius.Card
  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(vertical = 6.dp)
      .background(HakuColors.SurfaceSubtle, shape)
      .border(1.dp, HakuColors.Line, shape)
      .clip(shape)
      .clickable(enabled = rendering != null && meta != null, role = Role.Button, onClickLabel = openLabel) { rendering?.onOpenFile?.invoke(block) }
      .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(block.text.ifBlank { meta?.name.orEmpty() }, style = MaterialTheme.typography.bodyLarge, color = HakuColors.Ink, maxLines = 2)
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text("${formatSize(meta?.sizeBytes ?: 0L)} · $openLabel", style = MaterialTheme.typography.labelMedium, color = HakuColors.Muted)
        when (textRead) {
          true -> StatusChip(text = "อ่านข้อความแล้ว", tone = SemanticTone.GREEN)
          false -> StatusChip(text = "อ่านข้อความไม่ได้", tone = SemanticTone.GREY)
          null -> Unit
        }
      }
    }
    Box(
      modifier = Modifier
        .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClickLabel = "ลบไฟล์", onClick = onDelete),
      contentAlignment = Alignment.Center,
    ) {
      Text("ลบ", style = MaterialTheme.typography.labelLarge, color = HakuColors.Body)
    }
  }
}

@Composable
private fun DeleteChip(onDelete: () -> Unit, label: String) {
  Box(
    modifier = Modifier
      .padding(6.dp)
      .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
      .clip(HakuRadius.Button)
      .background(HakuColors.Surface, HakuRadius.Button)
      .border(1.dp, HakuColors.Line, HakuRadius.Button)
      .clickable(role = Role.Button, onClickLabel = label, onClick = onDelete)
      .padding(horizontal = 12.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text("ลบ", style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
  }
}

internal fun formatSize(bytes: Long): String = when {
  bytes >= 1024 * 1024 -> "${(bytes * 10 / (1024 * 1024)) / 10.0} MB"
  bytes >= 1024 -> "${bytes / 1024} KB"
  else -> "$bytes B"
}
