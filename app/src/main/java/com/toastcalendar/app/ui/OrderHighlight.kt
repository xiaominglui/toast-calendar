package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun OrderHighlight(rank: Int?, vip: Boolean, structure: Boolean, depth: Int, content: @Composable () -> Unit) {
    if (rank == null && !vip) {
        content()
        return
    }
    val palette = LocalToastPalette.current
    val gold = palette.rank
    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
        shape = if (palette.arcade) CutCornerShape(10.dp) else RoundedCornerShape(14.dp),
        color = if (rank != null) palette.rankPanel else Color.Transparent,
        border = BorderStroke(1.dp, if (rank != null) palette.rankOutline else Line),
    ) {
        Column(Modifier.padding(4.dp)) {
            Row(Modifier.padding(start = if (structure) (8 + depth.coerceAtMost(5) * 16).dp else 8.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rank != null) Surface(color = palette.rankSoft, shape = if (palette.arcade) CutCornerShape(3.dp) else RoundedCornerShape(6.dp)) {
                    Text("TOP $rank", Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        color = gold, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        fontFamily = if (palette.arcade) FontFamily.Monospace else FontFamily.Default)
                }
                if (vip) {
                    Icon(Icons.Rounded.Star, uiText(R.string.loc_detail_child_list_e156700b, "VIP 客户"), Modifier.size(14.dp), tint = gold)
                    Text("VIP", color = gold, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            content()
        }
    }
}

@Composable
internal fun ChildRankBadge(rank: Int) {
    Surface(color = LocalToastPalette.current.subRankSoft, shape = RoundedCornerShape(5.dp)) {
        Text(uiText(R.string.loc_order_highlight_bab403b9, "子 TOP %1\$s", rank), Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            color = LocalToastPalette.current.subRank, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, softWrap = false)
    }
}
