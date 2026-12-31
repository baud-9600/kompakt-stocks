package com.kongeskog.stocks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mudita.mmd.components.buttons.OutlinedButtonMMD
import com.mudita.mmd.components.divider.HorizontalDividerMMD
import com.mudita.mmd.components.text.TextMMD
import com.mudita.mmd.components.text_field.TextFieldMMD

/** Settings: choose an ETF to fill the watchlist. */
@Composable
fun SettingsScreen(onBack: () -> Unit, onEtfs: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        AppBar(stringResource(R.string.settings), onBack)
        Row(
            Modifier.fillMaxWidth().height(72.dp).clickable(onClick = onEtfs).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextMMD(stringResource(R.string.etfs), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            TextMMD(stringResource(R.string.etf_choose), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
        }
        HorizontalDividerMMD(thickness = 1.dp)
    }
}
