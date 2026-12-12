package com.bbpillow.haku.surface.note

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

@Composable
internal fun PageLockChip(aiExternal: Boolean, modifier: Modifier = Modifier) {
  if (aiExternal) {
    StatusChip(
      text = "เปิดให้ Claude",
      tone = SemanticTone.ORANGE,
      icon = HakuIcons.Unlock,
      modifier = modifier,
    )
  } else {
    StatusChip(
      text = "ในเครื่อง",
      tone = SemanticTone.GREY,
      icon = HakuIcons.Lock,
      modifier = modifier,
    )
  }
}

@Composable
internal fun CategoriesSectionHeader(onAddCategory: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = "หมวดหมู่",
      style = MaterialTheme.typography.labelMedium,
      color = HakuColors.Muted,
      modifier = Modifier.weight(1f).padding(start = 4.dp),
    )
    Box(
      modifier = Modifier
        .size(44.dp)
        .clip(HakuRadius.Button)
        .clickable(role = Role.Button, onClickLabel = "เพิ่มหมวด", onClick = onAddCategory),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = HakuIcons.Plus,
        contentDescription = "เพิ่มหมวด",
        tint = HakuColors.Muted,
        modifier = Modifier.size(18.dp),
      )
    }
  }
}

internal fun LazyListScope.workspaceTreeItems(
  categories: List<WorkspaceCategoryNodeUi>,
  uncategorizedPages: List<WorkspacePageRowUi>,
  expandedCategoryIds: Set<String>,
  uncategorizedExpanded: Boolean,
  onToggleCategory: (String) -> Unit,
  onToggleUncategorized: () -> Unit,
  onOpenPage: (String) -> Unit,
  onNewPageInCategory: (String) -> Unit,
  onRenameCategory: (WorkspaceCategoryNodeUi) -> Unit,
  onDeleteCategory: (String) -> Unit,
  onOpenDiaryList: () -> Unit,
  onAddFilesToCategory: ((String) -> Unit)? = null,
) {
  categories.forEach { node ->
    categoryBranchItems(
      node = node,
      expandedCategoryIds = expandedCategoryIds,
      onToggleCategory = onToggleCategory,
      onOpenPage = onOpenPage,
      onNewPageInCategory = onNewPageInCategory,
      onRenameCategory = onRenameCategory,
      onDeleteCategory = onDeleteCategory,
      onAddFilesToCategory = onAddFilesToCategory,
    )
  }

  item(key = "tree/diary_fixed") {
    DiaryFixedRow(onClick = onOpenDiaryList)
  }

  if (uncategorizedPages.isNotEmpty()) {
    item(key = "tree/uncategorized_header") {
      UncategorizedHeaderRow(
        count = uncategorizedPages.size,
        expanded = uncategorizedExpanded,
        onClick = onToggleUncategorized,
      )
    }
    if (uncategorizedExpanded) {
      items(uncategorizedPages, key = { "tree/uncat_page/${it.id}" }) { page ->
        WorkspacePageTreeRow(
          page = page,
          indentDepth = 1,
          onClick = { onOpenPage(page.id) },
        )
      }
    }
  }
}

private fun LazyListScope.categoryBranchItems(
  node: WorkspaceCategoryNodeUi,
  expandedCategoryIds: Set<String>,
  onToggleCategory: (String) -> Unit,
  onOpenPage: (String) -> Unit,
  onNewPageInCategory: (String) -> Unit,
  onRenameCategory: (WorkspaceCategoryNodeUi) -> Unit,
  onDeleteCategory: (String) -> Unit,
  onAddFilesToCategory: ((String) -> Unit)? = null,
) {
  val expanded = node.id in expandedCategoryIds
  item(key = "tree/cat/${node.id}") {
    CategoryTreeRow(
      node = node,
      expanded = expanded,
      onToggle = { onToggleCategory(node.id) },
      onNewPageInCategory = { onNewPageInCategory(node.id) },
      onAddFiles = onAddFilesToCategory?.let { cb -> { cb(node.id) } },
      onRename = { onRenameCategory(node) },
      onDelete = { onDeleteCategory(node.id) },
    )
  }
  if (expanded) {
    node.children.forEach { child ->
      categoryBranchItems(
        node = child,
        expandedCategoryIds = expandedCategoryIds,
        onToggleCategory = onToggleCategory,
        onOpenPage = onOpenPage,
        onNewPageInCategory = onNewPageInCategory,
        onRenameCategory = onRenameCategory,
        onDeleteCategory = onDeleteCategory,
        onAddFilesToCategory = onAddFilesToCategory,
      )
    }
    items(node.pages, key = { "tree/page/${it.id}" }) { page ->
      WorkspacePageTreeRow(
        page = page,
        indentDepth = node.depth + 1,
        onClick = { onOpenPage(page.id) },
      )
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CategoryTreeRow(
  node: WorkspaceCategoryNodeUi,
  expanded: Boolean,
  onToggle: () -> Unit,
  onNewPageInCategory: () -> Unit,
  onAddFiles: (() -> Unit)? = null,
  onRename: () -> Unit,
  onDelete: () -> Unit,
) {
  var menuOpen by remember { mutableStateOf(false) }
  val startIndent = (8 + node.depth * 26).dp

  Box(Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 44.dp)
        .clip(HakuRadius.Small)
        .combinedClickable(
          onClick = onToggle,
          onClickLabel = if (expanded) "พับหมวด ${node.name}" else "กางหมวด ${node.name}",
          onLongClick = { menuOpen = true },
          onLongClickLabel = "จัดการหมวด ${node.name}",
        )
        .padding(start = startIndent, end = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = HakuIcons.Chevron,
        contentDescription = null,
        tint = HakuColors.Muted,
        modifier = Modifier
          .size(15.dp)
          .rotate(if (expanded) 90f else 0f),
      )
      Icon(
        imageVector = HakuIcons.File,
        contentDescription = null,
        tint = HakuColors.Body,
        modifier = Modifier.size(19.dp),
      )
      Text(
        text = node.name,
        style = MaterialTheme.typography.bodyLarge,
        color = HakuColors.Ink,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Text(
        text = "${node.pageCount} หน้า",
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
      )
    }

    DropdownMenu(
      expanded = menuOpen,
      onDismissRequest = { menuOpen = false },
      containerColor = HakuColors.Surface,
      shape = HakuRadius.Small,
    ) {
      DropdownMenuItem(
        text = { Text("หน้าใหม่ในหมวดนี้", style = MaterialTheme.typography.bodyMedium) },
        onClick = {
          menuOpen = false
          onNewPageInCategory()
        },
      )
      if (onAddFiles != null) {
        DropdownMenuItem(
          text = { Text("เพิ่มไฟล์", style = MaterialTheme.typography.bodyMedium) },
          onClick = {
            menuOpen = false
            onAddFiles()
          },
        )
      }
      DropdownMenuItem(
        text = { Text("เปลี่ยนชื่อ", style = MaterialTheme.typography.bodyMedium) },
        onClick = {
          menuOpen = false
          onRename()
        },
      )
      DropdownMenuItem(
        text = {
          Text(
            text = "ลบหมวด",
            style = MaterialTheme.typography.bodyMedium,
            color = if (node.canDelete) HakuColors.RedInk else HakuColors.Muted,
          )
        },
        enabled = node.canDelete,
        onClick = {
          menuOpen = false
          onDelete()
        },
      )
    }
  }
}

@Composable
private fun WorkspacePageTreeRow(
  page: WorkspacePageRowUi,
  indentDepth: Int,
  onClick: () -> Unit,
) {
  val startIndent = (8 + indentDepth * 26).dp
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Small)
      .clickable(role = Role.Button, onClick = onClick)
      .padding(start = startIndent, end = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Spacer(Modifier.width(15.dp))
    Icon(
      imageVector = HakuIcons.File,
      contentDescription = null,
      tint = HakuColors.Body,
      modifier = Modifier.size(19.dp),
    )
    Text(
      text = page.title,
      style = MaterialTheme.typography.bodyLarge,
      color = if (page.isUntitled) HakuColors.Muted else HakuColors.Ink,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    PageLockChip(aiExternal = page.aiExternal)
  }
}

@Composable
private fun DiaryFixedRow(onClick: () -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Small)
      .clickable(role = Role.Button, onClick = onClick)
      .padding(horizontal = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
      imageVector = HakuIcons.Chevron,
      contentDescription = null,
      tint = HakuColors.Muted,
      modifier = Modifier.size(15.dp),
    )
    Icon(
      imageVector = HakuIcons.File,
      contentDescription = null,
      tint = HakuColors.Body,
      modifier = Modifier.size(19.dp),
    )
    Text(
      text = "บันทึกประจำวัน",
      style = MaterialTheme.typography.bodyLarge,
      color = HakuColors.Ink,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    Text(
      text = "Haku จดทุกวัน",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
    )
  }
}

@Composable
private fun UncategorizedHeaderRow(
  count: Int,
  expanded: Boolean,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Small)
      .clickable(
        role = Role.Button,
        onClickLabel = if (expanded) "พับไม่มีหมวด" else "กางไม่มีหมวด",
        onClick = onClick,
      )
      .padding(horizontal = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
      imageVector = HakuIcons.Chevron,
      contentDescription = null,
      tint = HakuColors.Muted,
      modifier = Modifier
        .size(15.dp)
        .rotate(if (expanded) 90f else 0f),
    )
    Icon(
      imageVector = HakuIcons.File,
      contentDescription = null,
      tint = HakuColors.Muted,
      modifier = Modifier.size(19.dp),
    )
    Text(
      text = "ไม่มีหมวด",
      style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
      color = HakuColors.Body,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    Text(
      text = "$count หน้า",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
    )
  }
}
