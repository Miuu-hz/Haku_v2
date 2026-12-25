package com.bbpillow.haku.surface.memory

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.capture.stats.PLUS_FOR_SALE
import com.bbpillow.haku.surface.components.BackTitle
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.components.ConfirmDialog
import com.bbpillow.haku.surface.components.EgressCounter
import com.bbpillow.haku.surface.components.HakuCallout
import com.bbpillow.haku.surface.components.HakuIcons
import com.bbpillow.haku.surface.components.MemoryRow
import com.bbpillow.haku.surface.components.SectionHeader
import com.bbpillow.haku.surface.components.SectionLabel
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.components.SurfaceCard
import com.bbpillow.haku.surface.components.badge
import com.bbpillow.haku.surface.note.QuickNote
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.SemanticTone

/**
 * Screen 4 of haku-mockup.html (assets E1/E2/E3): egress counter, every remembered fact by category with its provenance,
 * forget per fact, the connection report, and where the data lives. State-hoisted: the caller owns [state]
 * (from TransparencyPresenter).
 */
@Composable
fun TransparencyScreen(
  state: TransparencyUiState,
  onForget: (MemoryFact) -> Unit,
  onBack: () -> Unit,
  onForgetCategory: (String) -> Unit = {},
  onForgetEverything: () -> Unit = {},
  /** Ask the OS for a place to save the export (Android: ACTION_CREATE_DOCUMENT); the user picks it, so it is not egress. */
  onExport: () -> Unit = {},
  /** P9.4: the Haku Plus screen. */
  onOpenPlus: () -> Unit = {},
  /** Mockup screen 6: the home node status (P7, coming soon). */
  onOpenHomeNode: () -> Unit = {},
  /** Opens the Settings screen ("ตั้งค่า") from the gear button in the header. */
  onOpenSettings: () -> Unit = {},
  /** P5.3 the standing-intentions list ("ความตั้งใจค้างไว้"). */
  onOpenIntentions: () -> Unit = {},
  /** Small action at the top-right of the title area that scrolls with the list (debug builds: the demo-data chip). */
  headerAction: (@Composable () -> Unit)? = null,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
  onAddStanding: (String) -> Unit = {},
  onDeleteStanding: (StandingItem) -> Unit = {},
  /** The diary writes this line type again. */
  onResumeLine: (StoppedLine) -> Unit = {},
  /** A change that failed, in Thai; null = nothing to say. */
  message: String? = null,
) {
  var forgetting by remember { mutableStateOf<MemoryFact?>(null) }
  var forgettingCategory by remember { mutableStateOf<MemoryCategoryItem?>(null) }
  var forgettingAll by remember { mutableStateOf(false) }
  var typed by remember { mutableStateOf("") }
  var query by rememberSaveable { mutableStateOf("") }
  var expanded by rememberSaveable { mutableStateOf(emptySet<String>()) }
  val shown = remember(state.categories, query) { filterCategories(state.categories, query) }
  val searching = query.isNotBlank()

  LazyColumn(modifier.fillMaxWidth(), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
    item {
      Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (headerAction != null) {
          Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            headerAction()
          }
        }
        val settingsButton: @Composable () -> Unit = {
          Box(
            Modifier
              .size(44.dp)
              .clip(HakuRadius.Button)
              .clickable(role = Role.Button, onClickLabel = "ตั้งค่า", onClick = onOpenSettings),
            contentAlignment = Alignment.Center,
          ) {
            Icon(HakuIcons.Settings, contentDescription = "ตั้งค่า", tint = HakuColors.Ink, modifier = Modifier.size(20.dp))
          }
        }
        BackTitle(
          title = "ความจำของ Haku",
          onBack = onBack,
          eyebrow = "เปิดดูและลบได้ทุกบรรทัด",
          trailing = settingsButton,
        )
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = HakuColors.OrangeInk, modifier = Modifier.padding(start = 4.dp)) }
      }
    }
    item {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        EgressCounter(state.egressToday)
        Text(
          "นับรวมการเข้าถึงจากคอมพิวเตอร์ที่เชื่อมไว้ (Haku Desktop) และแชท AI ด้วย",
          style = MaterialTheme.typography.bodySmall,
          color = HakuColors.Muted,
          modifier = Modifier.padding(horizontal = 4.dp),
        )
      }
    }
    item {
      OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        modifier = Modifier.fillMaxWidth(),
        placeholder = { Text("ค้นบันทึก คน สถานที่…", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted) },
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = HakuColors.Ink),
        singleLine = true,
      )
    }
    if (searching && shown.isEmpty()) {
      item { Text("ไม่พบที่ตรงกับ \"${query.trim()}\"", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(start = 4.dp)) }
    }
    items(shown, key = { it.slug }) { c ->
      val open = searching || c.slug in expanded
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (open) {
          CategoryHeader(c, onForgetCategory = { forgettingCategory = c }, onCollapse = if (searching) null else { { expanded = expanded - c.slug } })
          FactsCard(c, onForget = { forgetting = it })
        } else {
          CountRow(c) { expanded = expanded + c.slug }
        }
      }
    }
    item {
      SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Text("หน้าโน้ต", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink, modifier = Modifier.weight(1f))
          Text(state.pagesSummary, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
        }
      }
    }
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader("คำสั่งประจำ", Modifier.padding(top = 8.dp), trailing = "${state.standing.size} ข้อ")
        StandingCard(state.standing, onAddStanding, onDeleteStanding)
      }
    }
    if (state.stoppedLines.isNotEmpty()) {
      item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          SectionHeader("บรรทัดที่ Haku หยุดจด", Modifier.padding(top = 8.dp), trailing = "${state.stoppedLines.size} บรรทัด")
          SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 2.dp)) {
            state.stoppedLines.forEachIndexed { i, line ->
              TextActionRow(line.text, "จดต่อ", { onResumeLine(line) }, divider = i < state.stoppedLines.lastIndex)
            }
          }
        }
      }
    }
    if (state.dreamReports.isNotEmpty()) {
      item { SectionHeader("รายงานการย่อยความจำ", Modifier.padding(top = 8.dp), trailing = "${state.dreamReports.size} คืนล่าสุด") }
      items(state.dreamReports, key = { it.day }) { r ->
        HakuCallout(Modifier.fillMaxWidth(), label = "Haku") {
          Text(r.title, style = MaterialTheme.typography.titleSmall, color = HakuColors.Ink)
          Text(r.text, style = MaterialTheme.typography.bodySmall, color = HakuColors.Body, modifier = Modifier.padding(top = 4.dp))
        }
      }
    }
    item { SectionHeader("การเชื่อมต่อ", Modifier.padding(top = 8.dp), trailing = "30 วันล่าสุด") }
    item { ConnectionsCard(state) }
    item { WhereDataLivesCard(Modifier.padding(top = 8.dp)) }
    item { SectionLabel("ตั้งค่าและข้อมูล", Modifier.padding(top = 8.dp)) }
    item {
      SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 2.dp)) {
        ActionRow("ความตั้งใจค้างไว้", onOpenIntentions)
        if (PLUS_FOR_SALE) {
          ActionRow("Haku Plus", onOpenPlus)
        }
        ActionRow("ส่งออกความจำทั้งหมดเป็นไฟล์", onExport)
        ActionRow("ลืมทุกอย่าง", { typed = ""; forgettingAll = true }, danger = true, divider = false)
      }
    }
  }

  forgetting?.let { fact ->
    ConfirmDialog(
      title = "ลืมข้อนี้?",
      message = "\"${fact.text}\" จะถูกลบออกจากความจำในเครื่องทันที และเรียกคืนไม่ได้",
      confirmText = "ลืม",
      onConfirm = { onForget(fact); forgetting = null },
      onDismiss = { forgetting = null },
    )
  }

  forgettingCategory?.let { c ->
    ConfirmDialog(
      title = "ลืมทั้งหมวด \"${c.title}\"?",
      message = "ความจำ ${c.count} ข้อในหมวดนี้จะถูกลบออกจากเครื่องทันที และเรียกคืนไม่ได้",
      confirmText = "ลืมทั้งหมวด",
      onConfirm = { onForgetCategory(c.slug); forgettingCategory = null },
      onDismiss = { forgettingCategory = null },
    )
  }

  if (forgettingAll) {
    ConfirmDialog(
      title = "ลืมทุกอย่าง?",
      message = "ความจำ บันทึกประจำวัน สถานที่ สรุปรายวัน ประวัติแชท และข้อมูลที่จับได้ทั้งหมดจะถูกลบจากเครื่องนี้ และเรียกคืนไม่ได้ " +
        "การบันทึกอัตโนมัติและสรุปเช้า/บ่าย/เย็นจะถูกปิดด้วย (เปิดใหม่ได้ในตั้งค่า ส่วนการตั้งค่าอย่างรูปแบบคำพูด โมเดล และล็อกแอปยังอยู่) " +
        "พิมพ์ \"$FORGET_PHRASE\" เพื่อยืนยัน",
      confirmText = "ลบทุกอย่าง",
      onConfirm = { if (typed.trim() == FORGET_PHRASE) { onForgetEverything(); forgettingAll = false } },
      onDismiss = { forgettingAll = false },
    ) {
      OutlinedTextField(typed, { typed = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
  }
}

/** "Always do this" lines: the chat reads every one before it answers, so they are short and the user's own words. */
@Composable
private fun StandingCard(items: List<StandingItem>, onAdd: (String) -> Unit, onDelete: (StandingItem) -> Unit) {
  var draft by rememberSaveable { mutableStateOf("") }
  var deleting by remember { mutableStateOf<StandingItem?>(null) }
  val canAdd = QuickNote.clean(draft) != null
  val add = { if (canAdd) { onAdd(draft); draft = "" } }
  SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
    if (items.isEmpty()) {
      Text("บอกสิ่งที่อยากให้ Haku ทำทุกครั้ง เช่น ตอบสั้นๆ", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted)
    }
    items.forEach { item -> TextActionRow(item.text, "ลบ", { deleting = item }) }
    Row(
      Modifier.fillMaxWidth().padding(top = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      OutlinedTextField(
        value = draft,
        onValueChange = { draft = it.take(QuickNote.MAX_CHARS) },
        modifier = Modifier.weight(1f),
        placeholder = { Text("คำสั่งใหม่", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Muted) },
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = HakuColors.Ink),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { add() }),
      )
      CapsuleButton("เพิ่ม", { add() }, outline = true, enabled = canAdd)
    }
  }
  deleting?.let { item ->
    ConfirmDialog(
      title = "ลบคำสั่งนี้?",
      message = "\"${item.text}\" จะไม่ถูกใช้ในคำตอบอีก",
      confirmText = "ลบ",
      onConfirm = { onDelete(item); deleting = null },
      onDismiss = { deleting = null },
    )
  }
}

/** One line of text with one quiet text button. */
@Composable
private fun TextActionRow(text: String, action: String, onAction: () -> Unit, divider: Boolean = true) {
  Column {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
      Text(text, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink, modifier = Modifier.weight(1f))
      Box(
        Modifier
          .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
          .clip(HakuRadius.Button)
          .clickable(role = Role.Button, onClickLabel = "$action $text", onClick = onAction)
          .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(action, style = MaterialTheme.typography.labelLarge, color = HakuColors.Ink)
      }
    }
    if (divider) HorizontalDivider(color = HakuColors.Line)
  }
}

/** .sec-lbl group label with its count and a quiet overflow holding "forget this whole category". */
@Composable
private fun CategoryHeader(c: MemoryCategoryItem, onForgetCategory: () -> Unit, onCollapse: (() -> Unit)? = null) {
  var menu by remember { mutableStateOf(false) }
  Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).then(if (onCollapse != null) Modifier.clickable(role = Role.Button, onClickLabel = "ย่อหมวด ${c.title}", onClick = onCollapse) else Modifier)) {
      SectionHeader(c.title, trailing = "${c.count} ข้อ")
      Text(c.description, style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(start = 4.dp, top = 2.dp))
    }
    if (c.count > 0) {
      Box {
        Box(
          Modifier.size(44.dp).clip(HakuRadius.Button).clickable(role = Role.Button, onClickLabel = "ตัวเลือกหมวด ${c.title}") { menu = true },
          contentAlignment = Alignment.Center,
        ) { Icon(HakuIcons.More, "ตัวเลือกเพิ่มเติม", tint = HakuColors.Muted, modifier = Modifier.size(20.dp)) }
        DropdownMenu(menu, { menu = false }, containerColor = HakuColors.Surface, shape = HakuRadius.Small) {
          DropdownMenuItem(
            text = { Text("ลืมทั้งหมวดนี้", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink) },
            onClick = { menu = false; onForgetCategory() },
          )
        }
      }
    } else {
      Spacer(Modifier.width(12.dp))
    }
  }
}

/** The facts of one open category. */
@Composable
private fun FactsCard(c: MemoryCategoryItem, onForget: (MemoryFact) -> Unit) {
  SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 2.dp)) {
    if (c.facts.isEmpty()) {
      Text("ยังไม่มีข้อมูล", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(vertical = 12.dp))
    }
    c.facts.forEachIndexed { i, f ->
      MemoryRow(f.text, f.date, f.provenance.badge(), onForget = { onForget(f) }, divider = i < c.facts.lastIndex)
    }
  }
}

/** A collapsed category: "{หมวด} · {N} ข้อ", tap to open. */
@Composable
private fun CountRow(c: MemoryCategoryItem, onOpen: () -> Unit) {
  SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 2.dp)) {
    Row(
      Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).clickable(role = Role.Button, onClickLabel = "เปิดหมวด ${c.title}", onClick = onOpen).padding(vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text("${c.title} · ${c.count} ข้อ", style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink, modifier = Modifier.weight(1f))
      Icon(HakuIcons.Chevron, null, tint = HakuColors.Muted, modifier = Modifier.size(18.dp))
    }
  }
}

/** A settings row inside one card: label, optional chip, chevron. */
@Composable
private fun ActionRow(label: String, onClick: () -> Unit, chip: String? = null, danger: Boolean = false, divider: Boolean = true) {
  Column {
    Row(
      Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(label, style = MaterialTheme.typography.bodyMedium, color = HakuColors.Ink, modifier = Modifier.weight(1f))
      chip?.let { StatusChip(it, SemanticTone.GREY, Modifier.padding(end = 6.dp)) }
      Icon(HakuIcons.Chevron, null, tint = HakuColors.Muted, modifier = Modifier.size(18.dp))
    }
    if (divider) HorizontalDivider(color = HakuColors.Line)
  }
}

/** E3: every connection Haku opened, the total line first. */
@Composable
private fun ConnectionsCard(state: TransparencyUiState) {
  SurfaceCard(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 12.dp)) {
    Text(state.connectionsTotal, style = MaterialTheme.typography.bodySmall, color = HakuColors.Ink)
    if (state.connections.isEmpty()) {
      Text("ยังไม่มีการเชื่อมต่อออกนอกเครื่อง", style = MaterialTheme.typography.bodySmall, color = HakuColors.Muted, modifier = Modifier.padding(top = 8.dp))
    }
    state.connections.forEach { c ->
      HorizontalDivider(color = HakuColors.Line, modifier = Modifier.padding(vertical = 10.dp))
      Text(c.purpose, style = MaterialTheme.typography.bodyMedium)
      Text(
        listOfNotNull(c.time, c.host, c.received?.let { "รับเข้า $it" }, c.result).joinToString(" · "),
        style = MaterialTheme.typography.labelSmall,
        color = HakuColors.Muted,
        modifier = Modifier.padding(top = 2.dp),
      )
    }
    if (PLUS_FOR_SALE) {
      Text(
        "การซื้อ Haku Plus ทำผ่านแอป Google Play ซึ่งเชื่อมต่อแทน Haku จึงไม่แสดงที่นี่",
        style = MaterialTheme.typography.labelSmall,
        color = HakuColors.Muted,
        modifier = Modifier.padding(top = 10.dp),
      )
    }
  }
}

/** The words the user must type before "forget everything" runs. */
const val FORGET_PHRASE = "ลืมทุกอย่าง"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WhereDataLivesCard(modifier: Modifier = Modifier) {
  SurfaceCard(modifier.fillMaxWidth()) {
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(HakuIcons.Lock, contentDescription = null, tint = HakuColors.Body, modifier = Modifier.size(20.dp))
        Text("ข้อมูลของคุณอยู่ที่ไหน", style = MaterialTheme.typography.titleSmall)
      }
      StatusChip("ในเครื่อง", SemanticTone.GREEN)
    }
    Text(
      "ทุกอย่างที่ Haku จำเก็บเป็นไฟล์ในเครื่องนี้ ไม่มีบัญชีออนไลน์ ไม่สำรองขึ้นคลาวด์อัตโนมัติ " +
        "และการคิดทำด้วยโมเดลในเครื่อง ถ้ามีข้อมูลออกนอกเครื่องเมื่อไร ตัวเลขด้านบนจะนับให้เห็น",
      style = MaterialTheme.typography.bodySmall,
      color = HakuColors.Muted,
      modifier = Modifier.padding(top = 12.dp),
    )
  }
}
