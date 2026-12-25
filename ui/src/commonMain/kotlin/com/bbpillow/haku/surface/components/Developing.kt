package com.bbpillow.haku.surface.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.SemanticTone

const val DEVELOPING_LABEL = "กำลังพัฒนา"

/** Marks a feature whose screen exists before its code. */
@Composable
fun DevelopingChip(modifier: Modifier = Modifier) = StatusChip(DEVELOPING_LABEL, SemanticTone.ORANGE, modifier)

/** Top of a screen drawn on sample data: the user must never take it for their own. [what] says what will work later. */
@Composable
fun DevelopingNotice(what: String, modifier: Modifier = Modifier) = HakuCallout(modifier.fillMaxWidth(), label = null) {
  DevelopingChip()
  Text(
    "$what · ข้อมูลบนหน้านี้เป็นตัวอย่าง ยังไม่บันทึกและไม่ส่งออกจากเครื่อง",
    style = MaterialTheme.typography.bodyMedium,
    color = HakuColors.Ink,
  )
}
