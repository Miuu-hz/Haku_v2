package com.bbpillow.haku.surface.note.page

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.page.BlockType
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

private data class BlockTypeOption(val type: BlockType, val label: String)

private val EditableBlockTypes = listOf(
  BlockTypeOption(BlockType.TEXT, "ข้อความ"),
  BlockTypeOption(BlockType.H1, "หัวข้อ 1"),
  BlockTypeOption(BlockType.H2, "หัวข้อ 2"),
  BlockTypeOption(BlockType.TODO, "รายการเช็ก"),
  BlockTypeOption(BlockType.TOGGLE, "สลับซ่อน"),
)

internal fun blockTypeLabel(type: BlockType): String =
  EditableBlockTypes.firstOrNull { it.type == type }?.label ?: "ข้อความ"

/**
 * Editing toolbar shown ONLY above the soft keyboard while a block is focused.
 * Uses an inline expandable strip for block type selection so focus stays on the active field.
 */
@Composable
internal fun PageEditorToolbar(
  currentType: BlockType,
  canIndent: Boolean,
  canOutdent: Boolean,
  canMergeWithPrevious: Boolean,
  canUndo: Boolean,
  canRedo: Boolean,
  slashOpen: Boolean,
  onToggleSlash: () -> Unit,
  onChangeType: (BlockType) -> Unit,
  onIndent: () -> Unit,
  onOutdent: () -> Unit,
  onMergeWithPrevious: () -> Unit,
  onUndo: () -> Unit,
  onRedo: () -> Unit,
  onDeleteBlock: () -> Unit,
  /** Attach buttons; null hides them. */
  onAttachImage: (() -> Unit)? = null,
  onAttachFile: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  var typeMenuOpen by remember { mutableStateOf(false) }

  Column(modifier = modifier.fillMaxWidth().background(HakuColors.Surface)) {
    HorizontalDivider(color = HakuColors.Line)
    if (typeMenuOpen) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        EditableBlockTypes.forEach { option ->
          val selected = option.type == currentType
          Box(
            modifier = Modifier
              .defaultMinSize(minHeight = 44.dp)
              .clip(HakuRadius.Button)
              .background(if (selected) HakuColors.Ink else HakuColors.SurfaceSubtle, HakuRadius.Button)
              .then(if (!selected) Modifier.border(1.dp, HakuColors.Line, HakuRadius.Button) else Modifier)
              .clickable(role = Role.Button, onClickLabel = option.label) {
                typeMenuOpen = false
                onChangeType(option.type)
              }
              .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = option.label,
              style = MaterialTheme.typography.labelLarge,
              color = if (selected) HakuColors.Surface else HakuColors.Ink,
              maxLines = 1,
              softWrap = false,
            )
          }
        }
      }
      HorizontalDivider(color = HakuColors.Line)
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 8.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(
        modifier = Modifier
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Button)
          .background(if (typeMenuOpen) HakuColors.SurfaceSelected else HakuColors.SurfaceSubtle, HakuRadius.Button)
          .border(1.dp, HakuColors.Line, HakuRadius.Button)
          .clickable(role = Role.Button, onClickLabel = "เปลี่ยนชนิดบล็อก") { typeMenuOpen = !typeMenuOpen }
          .semantics { contentDescription = "เปลี่ยนชนิดบล็อก" }
          .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = blockTypeLabel(currentType),
          style = MaterialTheme.typography.labelLarge,
          color = HakuColors.Ink,
          maxLines = 1,
          softWrap = false,
        )
        Icon(
          imageVector = HakuIcons.Chevron,
          contentDescription = null,
          tint = HakuColors.Body,
          modifier = Modifier
            .size(16.dp)
            .graphicsLayer { rotationZ = if (typeMenuOpen) -90f else 90f },
        )
      }

      Box(
        modifier = Modifier
          .size(44.dp)
          .clip(HakuRadius.Button)
          .background(if (slashOpen) HakuColors.SurfaceSelected else HakuColors.SurfaceSubtle, HakuRadius.Button)
          .border(1.dp, HakuColors.Line, HakuRadius.Button)
          .clickable(role = Role.Button, onClickLabel = "เมนูเสริมบล็อก", onClick = onToggleSlash)
          .semantics { contentDescription = "เมนูเสริมบล็อก" },
        contentAlignment = Alignment.Center,
      ) {
        Text("/", style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink)
      }

      if (onAttachImage != null) ToolbarTextButton("รูป", "แนบรูป", onAttachImage)
      if (onAttachFile != null) ToolbarTextButton("ไฟล์", "แนบไฟล์", onAttachFile)

      ToolbarIconButton(
        icon = IndentIcon,
        contentDescription = "ย่อหน้าเข้า",
        enabled = canIndent,
        onClick = onIndent,
      )
      ToolbarIconButton(
        icon = OutdentIcon,
        contentDescription = "ย่อหน้าออก",
        enabled = canOutdent,
        onClick = onOutdent,
      )

      Box(
        modifier = Modifier
          .defaultMinSize(minHeight = 44.dp)
          .clip(HakuRadius.Button)
          .background(if (canMergeWithPrevious) HakuColors.Surface else HakuColors.SurfaceSubtle, HakuRadius.Button)
          .border(1.dp, if (canMergeWithPrevious) HakuColors.LineStrong else HakuColors.Line, HakuRadius.Button)
          .clickable(enabled = canMergeWithPrevious, role = Role.Button, onClickLabel = "รวมกับบรรทัดบน", onClick = onMergeWithPrevious)
          .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "รวมกับบรรทัดบน",
          style = MaterialTheme.typography.labelLarge,
          color = if (canMergeWithPrevious) HakuColors.Ink else HakuColors.Muted,
          maxLines = 1,
          softWrap = false,
        )
      }

      ToolbarIconButton(
        icon = UndoIcon,
        contentDescription = "ย้อนกลับ",
        enabled = canUndo,
        onClick = onUndo,
      )
      ToolbarIconButton(
        icon = RedoIcon,
        contentDescription = "ทำซ้ำ",
        enabled = canRedo,
        onClick = onRedo,
      )
      ToolbarIconButton(
        icon = DeleteBlockIcon,
        contentDescription = "ลบบล็อก",
        enabled = true,
        onClick = onDeleteBlock,
      )
    }
  }
}

@Composable
private fun ToolbarTextButton(label: String, description: String, onClick: () -> Unit) {
  Box(
    modifier = Modifier
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Button)
      .background(HakuColors.Surface, HakuRadius.Button)
      .border(1.dp, HakuColors.LineStrong, HakuRadius.Button)
      .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
      .semantics { contentDescription = description }
      .padding(horizontal = 12.dp, vertical = 10.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink, maxLines = 1, softWrap = false)
  }
}

@Composable
private fun ToolbarIconButton(
  icon: ImageVector,
  contentDescription: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .size(44.dp)
      .clip(HakuRadius.Button)
      .clickable(enabled = enabled, role = Role.Button, onClickLabel = contentDescription, onClick = onClick),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = contentDescription,
      tint = if (enabled) HakuColors.Ink else HakuColors.LineStrong,
      modifier = Modifier.size(20.dp),
    )
  }
}

private val IndentIcon: ImageVector by lazy {
  toolbarIcon("Indent", "M4 6h16", "M10 12h10", "M10 18h10", "M4 9l3 3-3 3")
}

private val OutdentIcon: ImageVector by lazy {
  toolbarIcon("Outdent", "M4 6h16", "M10 12h10", "M10 18h10", "M7 9l-3 3 3 3")
}

private val UndoIcon: ImageVector by lazy {
  toolbarIcon("Undo", "M9 14L4 9l5-5", "M4 9h10.5a5.5 5.5 0 0 1 0 11H11")
}

private val RedoIcon: ImageVector by lazy {
  toolbarIcon("Redo", "M15 14l5-5-5-5", "M20 9H9.5a5.5 5.5 0 0 0 0 11H13")
}

private val DeleteBlockIcon: ImageVector by lazy {
  toolbarIcon("DeleteBlock", "M4 7h16", "M9 7V4h6v3", "M6 7l1 13h10l1-13", "M10 11v5", "M14 11v5")
}

private fun toolbarIcon(name: String, vararg paths: String): ImageVector {
  val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
  paths.forEach {
    b.addPath(
      pathData = addPathNodes(it),
      stroke = SolidColor(Color.Black),
      strokeLineWidth = 1.9f,
      strokeLineCap = StrokeCap.Round,
      strokeLineJoin = StrokeJoin.Round,
    )
  }
  return b.build()
}
