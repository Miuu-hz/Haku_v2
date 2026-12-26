package com.bbpillow.haku.surface.note.page

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.page.attachment.ReaderDocumentOutput
import com.bbpillow.haku.surface.components.BackIconButton
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.chat.MarkdownBlock
import com.bbpillow.haku.surface.chat.MdBlock
import com.bbpillow.haku.surface.components.StatusChip
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.SemanticTone

data class AttachmentReaderState(
  val title: String,
  val pageTitle: String? = null,
  val chunkBadge: String? = null,
  val loading: Boolean = false,
  val error: String? = null,
  val document: ReaderDocumentOutput? = null,
  /** A Markdown file opened to read; shown formatted in place of [document]. */
  val markdown: List<MdBlock>? = null,
  val canShareOriginal: Boolean = false,
  val sharing: Boolean = false,
)

/** State-hoisted full-text attachment reader with cited-passage scroll and highlight. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AttachmentReaderScreen(
  state: AttachmentReaderState,
  onBack: () -> Unit,
  onShareOriginal: () -> Unit,
  onOpenParentPage: (() -> Unit)? = null,
  contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxSize()
      .background(HakuColors.Bg)
      .padding(contentPadding),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      BackIconButton(onClick = onBack, label = "กลับ")
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        val eyebrow = state.pageTitle?.takeIf { it.isNotBlank() }
        if (eyebrow != null) {
          Text(
            text = eyebrow,
            style = MaterialTheme.typography.bodySmall,
            color = HakuColors.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Text(
          text = state.title,
          style = MaterialTheme.typography.titleLarge,
          color = HakuColors.Ink,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.semantics { heading() },
        )
      }
    }

    val badge = state.chunkBadge?.takeIf { it.isNotBlank() }
    if (badge != null || state.canShareOriginal || onOpenParentPage != null) {
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
      ) {
        if (badge != null) {
          StatusChip(text = badge, tone = SemanticTone.GREY)
        }
        if (state.canShareOriginal) {
          CapsuleButton(
            text = "แชร์ไฟล์ต้นฉบับ",
            onClick = onShareOriginal,
            enabled = !state.sharing,
            onClickLabel = "แชร์ไฟล์ต้นฉบับ",
          )
        }
        if (onOpenParentPage != null) {
          CapsuleButton(
            text = "เปิดหน้าโน้ต",
            onClick = onOpenParentPage,
            outline = true,
            onClickLabel = "เปิดหน้าโน้ต",
          )
        }
      }
    }

    HorizontalDivider(color = HakuColors.Line)

    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      when {
        state.loading -> {
          Text(
            text = "กำลังเปิดเอกสาร…",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Muted,
            modifier = Modifier.padding(top = 8.dp),
          )
        }
        state.error != null -> {
          Text(
            text = state.error,
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.RedInk,
            modifier = Modifier.padding(top = 8.dp),
          )
        }
        !state.markdown.isNullOrEmpty() -> LazyColumn(
          modifier = Modifier.fillMaxSize(),
          verticalArrangement = Arrangement.spacedBy(10.dp),
          contentPadding = PaddingValues(bottom = 24.dp),
        ) {
          items(state.markdown) { block -> SelectionContainer { MarkdownBlock(block) } }
        }
        state.document == null || state.document.paragraphs.isEmpty() -> {
          Text(
            text = "ไม่มีข้อความในเอกสารนี้",
            style = MaterialTheme.typography.bodyMedium,
            color = HakuColors.Muted,
            modifier = Modifier.padding(top = 8.dp),
          )
        }
        else -> {
          val doc = state.document
          val listState = rememberLazyListState()
          LaunchedEffect(doc) {
            val targetIndex = doc.firstHighlightedIndex?.let { (it - 1).coerceAtLeast(0) }
            if (targetIndex != null) {
              listState.scrollToItem(targetIndex)
            }
          }
          LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
          ) {
            items(doc.paragraphs, key = { it.index }) { para ->
              val highlightBg = HakuColors.OrangeSoft
              val highlightInk = HakuColors.Ink
              val annotated = remember(para, highlightBg, highlightInk) {
                if (!para.isHighlighted) {
                  AnnotatedString(para.text)
                } else {
                  val start = para.highlightStart!!.coerceIn(0, para.text.length)
                  val end = para.highlightEnd!!.coerceIn(start, para.text.length)
                  buildAnnotatedString {
                    append(para.text)
                    if (end > start) {
                      addStyle(
                        style = SpanStyle(background = highlightBg, color = highlightInk),
                        start = start,
                        end = end,
                      )
                    }
                  }
                }
              }
              SelectionContainer {
                Text(
                  text = annotated,
                  style = MaterialTheme.typography.bodyMedium,
                  color = HakuColors.Ink,
                  modifier = Modifier.fillMaxWidth(),
                )
              }
            }
          }
        }
      }
    }
  }
}
