package com.toastcalendar.app.ui

import com.toastcalendar.app.R
import com.toastcalendar.app.localization.uiText

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun DelegationBadge(modifier: Modifier = Modifier) {
    Text(
        uiText(R.string.loc_board_screen_f537647c, "已委派"),
        modifier.background(LocalToastPalette.current.successSoft, RoundedCornerShape(6.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        color = LocalToastPalette.current.success,
        style = MaterialTheme.typography.labelSmall,
    )
}
