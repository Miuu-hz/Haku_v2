package com.bbpillow.haku.surface.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import kotlinx.coroutines.launch

private val ClipMaxWidth = 420.dp
private val TextMaxWidth = 480.dp

/**
 * How-to tour: a clip on top, one feature explained below. [clip] is drawn by the platform; `playing`
 * is true only for the settled page. [onSystemBack] is the platform's back handler: while enabled, back goes one page back;
 * on the first page it is off and the caller's own back closes the tour.
 */
@Composable
fun TutorialScreen(
  startIndex: Int,
  clip: @Composable (pageId: String, playing: Boolean, modifier: Modifier) -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  onSystemBack: @Composable (enabled: Boolean, back: () -> Unit) -> Unit,
) {
  val pages = ChatTutorial.PAGES
  val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, pages.lastIndex)) { pages.size }
  val scope = rememberCoroutineScope()
  // targetPage, not currentPage: a second tap during the scroll then moves one page further
  val page = pager.targetPage
  val go: (Int) -> Unit = { scope.launch { pager.animateScrollToPage(it.coerceIn(0, pages.lastIndex)) } }
  onSystemBack(page > 0) { go(page - 1) }

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(HakuColors.Bg)
      .padding(horizontal = 20.dp, vertical = 12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
      CapsuleButton("ข้าม", onClose, outline = true)
    }

    HorizontalPager(
      state = pager,
      modifier = Modifier.weight(1f).fillMaxWidth(),
      pageSpacing = 20.dp,
    ) { index ->
      TutorialPageContent(pages[index], playing = index == pager.settledPage, clip = clip)
    }

    Row(
      modifier = Modifier.clearAndSetSemantics { contentDescription = "หน้า ${page + 1} จาก ${pages.size}" },
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      repeat(pages.size) { index ->
        Box(Modifier.size(8.dp).background(if (index == page) HakuColors.Ink else HakuColors.LineStrong, CircleShape))
      }
    }

    Row(
      modifier = Modifier.widthIn(max = TextMaxWidth).fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      // the box stays on the first page so "ถัดไป" does not move
      Box(Modifier.weight(1f)) {
        if (page > 0) CapsuleButton("ย้อนกลับ", { go(page - 1) }, Modifier.fillMaxWidth(), outline = true)
      }
      val last = page == pages.lastIndex
      CapsuleButton(
        text = if (last) "เริ่มใช้งาน" else "ถัดไป",
        onClick = { if (last) onClose() else go(page + 1) },
        modifier = Modifier.weight(1f),
      )
    }
  }
}

@Composable
private fun TutorialPageContent(
  page: TutorialPage,
  playing: Boolean,
  clip: @Composable (pageId: String, playing: Boolean, modifier: Modifier) -> Unit,
) {
  Column(
    modifier = Modifier.fillMaxSize(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
      Box(
        Modifier
          .widthIn(max = ClipMaxWidth)
          .aspectRatio(1f)
          .clip(HakuRadius.Card)
          .border(1.dp, HakuColors.Line, HakuRadius.Card),
      ) {
        clip(page.id, playing, Modifier.fillMaxSize())
      }
    }

    Column(
      modifier = Modifier
        .weight(1f)
        .widthIn(max = TextMaxWidth)
        .fillMaxWidth()
        .verticalScroll(rememberScrollState()),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(page.title, style = MaterialTheme.typography.titleLarge, color = HakuColors.Ink, textAlign = TextAlign.Center)
      Text(page.body, style = MaterialTheme.typography.bodyLarge, color = HakuColors.Body, textAlign = TextAlign.Center)
      page.command?.let { command ->
        Text(
          text = command,
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Ink,
          textAlign = TextAlign.Center,
          modifier = Modifier
            .background(HakuColors.SurfaceSubtle, HakuRadius.NavItem)
            .border(1.dp, HakuColors.Line, HakuRadius.NavItem)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        )
      }
    }
  }
}
