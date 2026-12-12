package com.bbpillow.haku.surface.note

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.page.PageRules
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.meeting.MeetingPhase
import com.bbpillow.haku.surface.meeting.MeetingRecorderUiState
import com.bbpillow.haku.surface.meeting.formatMeetingDuration
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

private val StringSetSaver = listSaver<Set<String>, String>(
  save = { it.toList() },
  restore = { it.toSet() },
)

/**
 * Approved NWorkspace home screen (replaces the interim Notes tab):
 * header, search, today card, active goals card, recent 3 pages, nested category tree with lock chips,
 * databases section, and device/external-AI footer. State-hoisted.
 */
@Composable
fun WorkspaceScreen(
  state: WorkspaceUiState,
  query: String,
  onQueryChange: (String) -> Unit,
  onOpenTodayTimeline: () -> Unit,
  onOpenDiaryList: () -> Unit,
  onOpenPage: (String) -> Unit,
  onNewPage: () -> Unit,
  onNewPageInCategory: (String) -> Unit,
  onCreateCategory: (String) -> Unit,
  onRenameCategory: (String, String) -> Unit,
  onDeleteCategory: (String) -> Unit,
  onOpenTasks: () -> Unit,
  onOpenPlan: () -> Unit,
  onOpenMemory: () -> Unit,
  onOpenPlaces: () -> Unit,
  onOpenStats: () -> Unit,
  onOpenSettings: () -> Unit,
  modifier: Modifier = Modifier,
  onOpenGoals: (() -> Unit)? = null,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
  /** Page ids the full-text index matched (body text, tags); added after the title/category matches. */
  contentMatchIds: Set<String> = emptySet(),
  onOpenMeeting: (() -> Unit)? = null,
  meetingState: MeetingRecorderUiState? = null,
  onAddFilesToCategory: ((String) -> Unit)? = null,
) {
  var addCategoryOpen by rememberSaveable { mutableStateOf(false) }
  var renamingCategoryId by rememberSaveable { mutableStateOf<String?>(null) }
  var renamingInitialName by rememberSaveable { mutableStateOf("") }
  var expandedCategoryIds by rememberSaveable(stateSaver = StringSetSaver) { mutableStateOf(emptySet()) }
  var uncategorizedExpanded by rememberSaveable { mutableStateOf(true) }

  val searchResults = remember(state.allPages, query, contentMatchIds) {
    val byName = WorkspacePresenter.filterPages(state.allPages, query)
    if (query.isBlank()) byName else (byName + state.allPages.filter { it.id in contentMatchIds }).distinctBy { it.id }
  }

  LazyColumn(
    modifier = modifier.fillMaxWidth(),
    contentPadding = contentPadding,
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    item(key = "ws/header") {
      WorkspaceHeader(
        onOpenMemory = onOpenMemory,
        onOpenPlaces = onOpenPlaces,
        onOpenStats = onOpenStats,
        onOpenSettings = onOpenSettings,
      )
    }

    if (meetingState != null &&
      onOpenMeeting != null &&
      (meetingState.phase != MeetingPhase.IDLE || meetingState.hasPendingRecording)
    ) {
      item(key = "ws/meeting_banner") {
        MeetingStatusBanner(
          state = meetingState,
          onClick = onOpenMeeting,
        )
      }
    }

    item(key = "ws/search") {
      WorkspaceSearchField(query = query, onQueryChange = onQueryChange)
    }

    if (query.isNotBlank()) {
      if (searchResults.isEmpty()) {
        item(key = "ws/search_empty") {
          Text(
            text = "ไม่พบหน้าที่ตรงกัน",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Muted,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
          )
        }
      } else {
        item(key = "ws/search_label") {
          SectionLabel("ผลการค้นหา · ${searchResults.size} หน้า", Modifier.padding(top = 6.dp))
        }
        items(searchResults, key = { "ws/hit/${it.id}" }) { page ->
          SearchPageResultRow(page = page, onClick = { onOpenPage(page.id) })
        }
      }
      return@LazyColumn
    }

    item(key = "ws/today") {
      TodaySummaryCard(
        title = state.todayTitle,
        lineCount = state.todayLineCount,
        onClick = onOpenTodayTimeline,
      )
    }

    state.goals?.let { goals ->
      item(key = "ws/goals") {
        GoalsSummaryCard(goals = goals, onClick = onOpenGoals)
      }
    }

    item(key = "ws/recent_label") {
      SectionLabel("หน้าล่าสุด", Modifier.padding(top = 8.dp))
    }

    item(key = "ws/recent_cards") {
      RecentPagesStrip(pages = state.recentPages, onOpenPage = onOpenPage)
    }

    item(key = "ws/categories_header") {
      CategoriesSectionHeader(onAddCategory = { addCategoryOpen = true })
    }

    if (state.categories.isNotEmpty()) {
      item(key = "ws/categories_hint") {
        Text(
          text = "กดค้างที่หมวดเพื่อเพิ่มไฟล์ เปลี่ยนชื่อ หรือลบ",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
          modifier = Modifier.padding(horizontal = 4.dp),
        )
      }
    }

    workspaceTreeItems(
      categories = state.categories,
      uncategorizedPages = state.uncategorizedPages,
      expandedCategoryIds = expandedCategoryIds,
      uncategorizedExpanded = uncategorizedExpanded,
      onToggleCategory = { id ->
        expandedCategoryIds = if (id in expandedCategoryIds) {
          expandedCategoryIds - id
        } else {
          expandedCategoryIds + id
        }
      },
      onToggleUncategorized = { uncategorizedExpanded = !uncategorizedExpanded },
      onOpenPage = onOpenPage,
      onNewPageInCategory = onNewPageInCategory,
      onRenameCategory = { node ->
        renamingCategoryId = node.id
        renamingInitialName = node.name
      },
      onDeleteCategory = onDeleteCategory,
      onOpenDiaryList = onOpenDiaryList,
      onAddFilesToCategory = onAddFilesToCategory,
    )

    item(key = "ws/databases_label") {
      SectionLabel("ฐานข้อมูล", Modifier.padding(top = 10.dp))
    }

    item(key = "ws/databases") {
      DatabasesBlock(
        openTaskCount = state.openTaskCount,
        importantNotUrgentCount = state.importantNotUrgentCount,
        weekAppointmentCount = state.weekAppointmentCount,
        onOpenTasks = onOpenTasks,
        onOpenPlan = onOpenPlan,
        onNewPage = onNewPage,
        onOpenMeeting = onOpenMeeting,
      )
    }

    item(key = "ws/lock_footer") {
      LockFooter(
        lockedCount = state.lockedPageCount,
        externalAiCount = state.externalAiPageCount,
      )
    }
  }

  if (addCategoryOpen) {
    CategoryNameDialog(
      title = "เพิ่มหมวดใหม่",
      initialName = "",
      confirmText = "เพิ่ม",
      onConfirm = { name ->
        addCategoryOpen = false
        onCreateCategory(name)
      },
      onDismiss = { addCategoryOpen = false },
    )
  }

  renamingCategoryId?.let { catId ->
    CategoryNameDialog(
      title = "เปลี่ยนชื่อหมวด",
      initialName = renamingInitialName,
      confirmText = "บันทึก",
      onConfirm = { name ->
        renamingCategoryId = null
        onRenameCategory(catId, name)
      },
      onDismiss = { renamingCategoryId = null },
    )
  }
}

@Composable
private fun WorkspaceHeader(
  onOpenMemory: () -> Unit,
  onOpenPlaces: () -> Unit,
  onOpenStats: () -> Unit,
  onOpenSettings: () -> Unit,
) {
  var menuOpen by remember { mutableStateOf(false) }

  Row(
    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Box(
      modifier = Modifier.size(28.dp).background(HakuColors.Ink, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Text("ฉ", style = MaterialTheme.typography.titleSmall, color = HakuColors.Surface)
    }
    Text(
      text = "พื้นที่ของฉัน",
      style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
      color = HakuColors.Ink,
    )
    Icon(
      imageVector = HakuIcons.Chevron,
      contentDescription = null,
      tint = HakuColors.Muted,
      modifier = Modifier.size(16.dp).rotate(90f),
    )
    Spacer(Modifier.weight(1f))
    Box {
      Box(
        modifier = Modifier
          .size(44.dp)
          .clip(CircleShape)
          .clickable(role = Role.Button, onClickLabel = "เมนู") { menuOpen = true },
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = HakuIcons.More,
          contentDescription = "เมนู",
          tint = HakuColors.Body,
          modifier = Modifier.size(20.dp),
        )
      }
      DropdownMenu(
        expanded = menuOpen,
        onDismissRequest = { menuOpen = false },
        containerColor = HakuColors.Surface,
        shape = HakuRadius.Small,
      ) {
        DropdownMenuItem(
          text = { Text("ความจำของ Haku", style = MaterialTheme.typography.bodyMedium) },
          onClick = { menuOpen = false; onOpenMemory() },
        )
        DropdownMenuItem(
          text = { Text("สถานที่ของคุณ", style = MaterialTheme.typography.bodyMedium) },
          onClick = { menuOpen = false; onOpenPlaces() },
        )
        DropdownMenuItem(
          text = { Text("สรุปสัปดาห์", style = MaterialTheme.typography.bodyMedium) },
          onClick = { menuOpen = false; onOpenStats() },
        )
        DropdownMenuItem(
          text = { Text("ตั้งค่า", style = MaterialTheme.typography.bodyMedium) },
          onClick = { menuOpen = false; onOpenSettings() },
        )
      }
    }
  }
}

@Composable
private fun WorkspaceSearchField(
  query: String,
  onQueryChange: (String) -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Button)
      .background(HakuColors.SurfaceSubtle, HakuRadius.Button)
      .padding(start = 14.dp, end = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
      imageVector = HakuIcons.Search,
      contentDescription = null,
      tint = HakuColors.Muted,
      modifier = Modifier.size(18.dp),
    )
    Box(Modifier.weight(1f).padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
      if (query.isEmpty()) {
        Text(
          text = "ค้นหาหน้า คน งาน…",
          style = MaterialTheme.typography.bodyLarge,
          color = HakuColors.Muted,
        )
      }
      BasicTextField(
        value = query,
        onValueChange = { onQueryChange(it.take(PageRules.MAX_TITLE_CHARS)) },
        modifier = Modifier.fillMaxWidth(),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = HakuColors.Ink),
        singleLine = true,
        cursorBrush = SolidColor(HakuColors.Ink),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
      )
    }
    if (query.isNotEmpty()) {
      Box(
        modifier = Modifier
          .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
          .clip(HakuRadius.Button)
          .clickable(role = Role.Button, onClickLabel = "ล้างคำค้น") { onQueryChange("") }
          .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text("ล้าง", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
      }
    }
  }
}

@Composable
private fun SearchPageResultRow(
  page: WorkspacePageRowUi,
  onClick: () -> Unit,
) {
  Column(Modifier.fillMaxWidth()) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .clip(HakuRadius.Small)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 8.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        imageVector = HakuIcons.File,
        contentDescription = null,
        tint = HakuColors.Body,
        modifier = Modifier.size(19.dp),
      )
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = page.title,
          style = MaterialTheme.typography.bodyLarge,
          color = if (page.isUntitled) HakuColors.Muted else HakuColors.Ink,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        page.categoryName?.let { categoryName ->
          Text(
            text = categoryName,
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      PageLockChip(aiExternal = page.aiExternal)
    }
    HorizontalDivider(color = HakuColors.Line)
  }
}

@Composable
private fun TodaySummaryCard(
  title: String,
  lineCount: Int,
  onClick: () -> Unit,
) {
  SurfaceCard(
    modifier = Modifier
      .fillMaxWidth()
      .padding(top = 4.dp)
      .clip(HakuRadius.Card)
      .clickable(role = Role.Button, onClick = onClick),
    padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(HakuIcons.Sun, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(22.dp))
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleSmall,
          color = HakuColors.Ink,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = "Haku จดให้แล้ว $lineCount รายการ · แก้ได้ทุกบรรทัด",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Icon(HakuIcons.Chevron, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(16.dp))
    }
  }
}

@Composable
private fun GoalsSummaryCard(
  goals: WorkspaceGoalsSummaryUi,
  onClick: (() -> Unit)?,
) {
  val tap = if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
  SurfaceCard(
    modifier = Modifier
      .fillMaxWidth()
      .clip(HakuRadius.Card)
      .then(tap),
    padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(HakuIcons.Target, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(22.dp))
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = goals.titlesLine,
          style = MaterialTheme.typography.titleSmall,
          color = HakuColors.Ink,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        goals.progressLine?.let { progress ->
          Text(
            text = progress,
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      if (onClick != null) {
        Icon(HakuIcons.Chevron, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(16.dp))
      }
    }
  }
}

@Composable
private fun RecentPagesStrip(
  pages: List<RecentPageCardUi>,
  onOpenPage: (String) -> Unit,
) {
  if (pages.isEmpty()) {
    Text(
      text = "ยังไม่มีหน้า กด + หน้าใหม่ ด้านล่างเพื่อเริ่มเขียน",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
    )
    return
  }

  val visible = pages.take(WorkspacePresenter.RECENT_LIMIT)
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    visible.forEach { page ->
      RecentPageSmallCard(
        page = page,
        onClick = { onOpenPage(page.id) },
        modifier = Modifier.weight(1f),
      )
    }
    repeat(WorkspacePresenter.RECENT_LIMIT - visible.size) {
      Spacer(Modifier.weight(1f))
    }
  }
}

@Composable
private fun RecentPageSmallCard(
  page: RecentPageCardUi,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Card)
      .background(HakuColors.Surface, HakuRadius.Card)
      .border(1.dp, HakuColors.Line, HakuRadius.Card)
      .clickable(role = Role.Button, onClick = onClick),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(36.dp)
        .background(HakuColors.SurfaceSubtle)
        .padding(horizontal = 10.dp, vertical = 8.dp),
      contentAlignment = Alignment.CenterStart,
    ) {
      Icon(HakuIcons.File, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(18.dp))
    }
    Column(
      modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = page.title,
        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
        color = if (page.isUntitled) HakuColors.Muted else HakuColors.Ink,
        maxLines = 2,
        minLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = page.relativeTime,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      PageLockChip(aiExternal = page.aiExternal, modifier = Modifier.padding(top = 4.dp))
    }
  }
}

@Composable
private fun MeetingStatusBanner(
  state: MeetingRecorderUiState,
  onClick: () -> Unit,
) {
  val label = when (state.phase) {
    MeetingPhase.RECORDING -> "กำลังอัดประชุม · ${formatMeetingDuration(state.elapsedSec)}"
    MeetingPhase.LOADING_MODEL -> "กำลังเตรียมโมเดล AI…"
    MeetingPhase.TRANSCRIBING -> if (state.totalClips > 0) {
      "กำลังถอดความ ${state.doneClips}/${state.totalClips}…"
    } else {
      "กำลังถอดความ…"
    }
    MeetingPhase.SUMMARIZING -> "กำลังสรุปประชุม…"
    MeetingPhase.SAVING -> "กำลังบันทึกหน้าประชุม…"
    MeetingPhase.DONE -> "บันทึกประชุมแล้ว · แตะเพื่อเปิด"
    MeetingPhase.FAILED -> "ถอดความไม่สำเร็จ · แตะเพื่อลองใหม่"
    MeetingPhase.IDLE -> "มีไฟล์เสียงค้างอยู่ · แตะเพื่อถอดความ"
  }
  SurfaceCard(
    modifier = Modifier
      .fillMaxWidth()
      .clip(HakuRadius.Card)
      .clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
    padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      when (state.phase) {
        MeetingPhase.RECORDING -> Box(
          modifier = Modifier
            .size(10.dp)
            .clip(CircleShape)
            .background(HakuColors.Red),
        )
        MeetingPhase.DONE -> Icon(
          HakuIcons.Check,
          contentDescription = null,
          tint = HakuColors.Green,
          modifier = Modifier.size(20.dp),
        )
        MeetingPhase.FAILED, MeetingPhase.IDLE -> Icon(
          HakuIcons.Mic,
          contentDescription = null,
          tint = HakuColors.Orange,
          modifier = Modifier.size(20.dp),
        )
        MeetingPhase.LOADING_MODEL,
        MeetingPhase.TRANSCRIBING,
        MeetingPhase.SUMMARIZING,
        MeetingPhase.SAVING,
        -> Icon(
          HakuIcons.Mic,
          contentDescription = null,
          tint = HakuColors.Blue,
          modifier = Modifier.size(20.dp),
        )
      }
      Text(
        text = label,
        style = MaterialTheme.typography.titleSmall,
        color = HakuColors.Ink,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Icon(HakuIcons.Chevron, contentDescription = null, tint = HakuColors.Muted, modifier = Modifier.size(16.dp))
    }
  }
}

@Composable
private fun DatabasesBlock(
  openTaskCount: Int,
  importantNotUrgentCount: Int,
  weekAppointmentCount: Int,
  onOpenTasks: () -> Unit,
  onOpenPlan: () -> Unit,
  onNewPage: () -> Unit,
  onOpenMeeting: (() -> Unit)? = null,
) {
  Column(Modifier.fillMaxWidth()) {
    DatabaseRow(
      icon = HakuIcons.Table,
      title = "งาน",
      trailing = "$openTaskCount รายการ · สำคัญไม่ด่วน $importantNotUrgentCount",
      onClick = onOpenTasks,
    )
    DatabaseRow(
      icon = HakuIcons.Calendar,
      title = "นัดหมาย",
      trailing = "สัปดาห์นี้ $weekAppointmentCount นัด",
      onClick = onOpenPlan,
    )
    if (onOpenMeeting != null) {
      DatabaseRow(
        icon = HakuIcons.Mic,
        title = "อัดประชุม",
        trailing = null,
        onClick = onOpenMeeting,
        onClickLabel = "อัดประชุม",
      )
    }
    DatabaseRow(
      icon = HakuIcons.Plus,
      title = "หน้าใหม่",
      trailing = null,
      titleColor = HakuColors.Muted,
      onClick = onNewPage,
      onClickLabel = "สร้างหน้าใหม่",
    )
  }
}

@Composable
private fun DatabaseRow(
  icon: ImageVector,
  title: String,
  trailing: String?,
  onClick: () -> Unit,
  titleColor: androidx.compose.ui.graphics.Color = HakuColors.Ink,
  onClickLabel: String? = null,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 44.dp)
      .clip(HakuRadius.Small)
      .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
      .padding(horizontal = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Spacer(Modifier.width(15.dp))
    Icon(icon, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(19.dp))
    Text(
      text = title,
      style = MaterialTheme.typography.bodyLarge,
      color = titleColor,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    if (trailing != null) {
      Text(
        text = trailing,
        style = MaterialTheme.typography.bodySmall,
        color = HakuColors.Muted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun LockFooter(
  lockedCount: Int,
  externalAiCount: Int,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .defaultMinSize(minHeight = 44.dp)
      .padding(top = 6.dp, start = 4.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(HakuIcons.Lock, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(16.dp))
    Text(
      text = "ล็อกในเครื่อง $lockedCount หน้า · เปิดให้ AI ภายนอก $externalAiCount หน้า",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Body,
    )
  }
}

@Composable
private fun CategoryNameDialog(
  title: String,
  initialName: String,
  confirmText: String,
  onConfirm: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  var name by remember(initialName) { mutableStateOf(initialName) }
  val canSubmit = WorkspacePresenter.cleanCategoryName(name) != null

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title, style = MaterialTheme.typography.titleMedium, color = HakuColors.Ink) },
    text = {
      OutlinedTextField(
        value = name,
        onValueChange = { name = it.take(PageRules.MAX_TITLE_CHARS) },
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("ชื่อหมวด", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted) },
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = HakuColors.Ink),
        singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = HakuColors.Ink,
          unfocusedBorderColor = HakuColors.Line,
        ),
      )
    },
    confirmButton = {
      CapsuleButton(
        text = confirmText,
        onClick = { onConfirm(name) },
        enabled = canSubmit,
      )
    },
    dismissButton = {
      CapsuleButton(
        text = "ยกเลิก",
        onClick = onDismiss,
        outline = true,
      )
    },
    containerColor = HakuColors.Surface,
    shape = HakuRadius.Card,
  )
}
