package com.bbpillow.haku.surface.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bbpillow.haku.surface.theme.HakuColors
import com.bbpillow.haku.surface.theme.HakuRadius
import com.bbpillow.haku.surface.theme.HakuText

/** One tab in the floating nav. */
data class NavItem(val icon: ImageVector, val label: String)

/** Total height of [FloatingNav]; screens pad their bottom by this plus the nav's margin and a gap. */
val FloatingNavHeight = 64.dp

/** Floating white navigation bar with 1dp hairline border and soft selected pill. */
@Composable
fun FloatingNav(items: List<NavItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
  Row(
    modifier
      .fillMaxWidth()
      .hakuShadow(HakuRadius.Nav, elevation = 6.dp)
      .clip(HakuRadius.Nav)
      .background(HakuColors.Surface, HakuRadius.Nav)
      .border(1.dp, HakuColors.Line, HakuRadius.Nav)
      .padding(6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    items.forEachIndexed { i, item ->
      val on = i == selected
      val tint = if (on) HakuColors.Ink else HakuColors.Muted
      Column(
        Modifier
          .weight(1f)
          .defaultMinSize(minHeight = 52.dp)
          .clip(HakuRadius.NavItem)
          .background(if (on) HakuColors.SurfaceSelected else Color.Transparent, HakuRadius.NavItem)
          .semantics { this.selected = on }
          .clickable(role = Role.Tab, onClickLabel = item.label) { onSelect(i) }
          .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
      ) {
        Icon(item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(2.dp))
        Text(item.label, style = HakuText.micro, color = tint, maxLines = 1)
      }
    }
  }
}
