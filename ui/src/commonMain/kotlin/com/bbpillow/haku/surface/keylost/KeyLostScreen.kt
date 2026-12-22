package com.bbpillow.haku.surface.keylost

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.components.CapsuleButton
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius

/**
 * Shown instead of the app when the device key that opens the on-device data is gone (moved phone, screen lock removed,
 * credentials cleared). Haku keeps no copy of that key, so the data cannot be recovered; the only way on is to start
 * over. [onReset] runs only after the user confirmed in the dialog: nothing is ever deleted automatically.
 */
@Composable
fun KeyLostScreen(onReset: () -> Unit, modifier: Modifier = Modifier) {
  var confirming by remember { mutableStateOf(false) }
  Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.Start,
  ) {
    Text("เปิดข้อมูลในเครื่องไม่ได้", style = MaterialTheme.typography.headlineSmall, color = HakuColors.Ink)
    Text(
      "กุญแจที่ใช้เปิดข้อมูลของ Haku ในเครื่องนี้หายไป อาจเกิดจากการย้ายข้อมูลมาเครื่องใหม่ หรือลบการล็อกหน้าจอ / ล้างข้อมูลรับรองของเครื่อง",
      style = MaterialTheme.typography.bodyLarge,
      color = HakuColors.Body,
    )
    Text(
      "Haku ไม่มีสำเนากุญแจไว้ที่ไหนเลย (ไม่อยู่บนเซิร์ฟเวอร์ ไม่อยู่ในระบบสำรองของ Android) จึงกู้ข้อมูลเดิมไม่ได้ " +
        "ถ้าต้องการใช้งานต่อ ต้องเริ่มใหม่ ซึ่งจะลบข้อมูลเดิมในเครื่องนี้ทั้งหมด",
      style = MaterialTheme.typography.bodyMedium,
      color = HakuColors.Muted,
    )
    CapsuleButton("เริ่มใหม่ (ลบข้อมูลเดิม)", { confirming = true }, Modifier.fillMaxWidth())
  }
  if (confirming) {
    AlertDialog(
      onDismissRequest = { confirming = false },
      title = { Text("ลบข้อมูลเดิมทั้งหมดไหม", style = MaterialTheme.typography.titleMedium) },
      text = {
        Text(
          "ข้อมูลที่เก็บไว้ใน Haku บนเครื่องนี้จะถูกลบถาวร กู้คืนไม่ได้ แล้ว Haku จะเริ่มใหม่เหมือนติดตั้งใหม่ · เสียงประชุมที่ยังไม่ได้ถอดความ (ถ้ามี) จะเก็บไว้ให้",
          style = MaterialTheme.typography.bodyMedium,
          color = HakuColors.Muted,
        )
      },
      confirmButton = { CapsuleButton("ลบและเริ่มใหม่", { confirming = false; onReset() }) },
      dismissButton = { CapsuleButton("ยกเลิก", { confirming = false }, outline = true) },
      shape = HakuRadius.Card,
      containerColor = HakuColors.Surface,
    )
  }
}
