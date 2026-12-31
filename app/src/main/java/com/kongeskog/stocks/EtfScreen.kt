package com.kongeskog.stocks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mudita.mmd.components.divider.HorizontalDividerMMD
import com.mudita.mmd.components.text.TextMMD

/** Pick a bundled ETF and fill the watchlist with its largest US-listed holdings. */
@Composable
fun EtfScreen(onBack: () -> Unit, onPick: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        AppBar(stringResource(R.string.etfs), onBack)
        Row(
            Modifier.fillMaxWidth().height(80.dp).clickable(onClick = onPick).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                TextMMD(stringResource(R.string.etf_acwi), fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                TextMMD(stringResource(R.string.etf_acwi_detail), style = MaterialTheme.typography.bodySmall, maxLines = 2)
            }
            TextMMD(stringResource(R.string.etf_choose), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
        HorizontalDividerMMD(thickness = 1.dp)
    }
}
