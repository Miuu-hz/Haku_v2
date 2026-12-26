package com.bbpillow.haku

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.theme.HakuColors

private const val SHEET_HEIGHT_FRACTION = 0.8f // NAskSheet: the page stays visible above the sheet
private val SHEET_MAX_WIDTH = 840.dp

/**
 * "ถาม Haku" as a sheet over the current tab (the tab and the nav stay visible behind the scrim). Swipe down, tap the
 * scrim, the header's close button and system back all call [onClose]. The sheet is always fully open (no half state), so
 * the input never sits behind the keyboard: the chat applies imePadding inside this fixed-height box.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AskHakuSheet(onClose: () -> Unit, content: @Composable () -> Unit) {
  ModalBottomSheet(
    onDismissRequest = onClose,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    sheetMaxWidth = SHEET_MAX_WIDTH, // the default 640 dp leaves no room for the topic list beside the chat on an unfolded Fold
    containerColor = HakuColors.Surface,
    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
  ) {
    Box(Modifier.fillMaxWidth().fillMaxHeight(SHEET_HEIGHT_FRACTION).navigationBarsPadding()) { content() }
  }
}
