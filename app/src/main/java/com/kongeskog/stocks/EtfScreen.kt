package com.kongeskog.stocks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mudita.mmd.components.divider.HorizontalDividerMMD
import com.mudita.mmd.components.search_bar.SearchBarDefaultsMMD
import com.mudita.mmd.components.search_bar.SearchBarMMD
import com.mudita.mmd.components.text.TextMMD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Search all ETFs and fill the watchlist with the chosen fund's largest US-listed holdings. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun EtfScreen(onBack: () -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val list = remember { LazyListState() }
    var query by remember { mutableStateOf("") }
    var choices by remember { mutableStateOf<List<Etfs.Choice>>(emptyList()) }
    var results by remember { mutableStateOf<List<Etfs.Choice>>(emptyList()) }
    var full by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(true) }
    var applying by remember { mutableStateOf<Etfs.Choice?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val cat = Etfs.catalog(context)
        choices = cat.choices
        full = cat.full
        results = cat.choices
        loading = false
    }
    LaunchedEffect(query, choices) {
        if (query.isNotEmpty()) delay(350)
        val local = withContext(Dispatchers.Default) { Etfs.search(choices, query) }
        val global = if (query.trim().length >= 2) Etfs.searchJustEtf(query) else emptyList()
        val found = local + global.filter { g -> local.none { it.source == Etfs.Source.GLOBAL && it.id == g.id } }
        if (found != results) {
            results = found
            list.scrollToItem(0)
        }
    }

    Column(Modifier.fillMaxSize()) {
        AppBar(stringResource(R.string.etfs), onBack)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            SearchBarMMD(
                inputField = {
                    SearchBarDefaultsMMD.InputField(
                        query = query,
                        onQueryChange = { query = it },
                        onSearch = { focus.clearFocus() },
                        expanded = false,
                        onExpandedChange = {},
                        placeholder = { TextMMD(stringResource(R.string.etf_search_placeholder), style = MaterialTheme.typography.bodyMedium) },
                        leadingIcon = { Icon(Icons.Outlined.Search, null) },
                        trailingIcon = if (query.isEmpty()) null else {
                            { IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Clear, stringResource(R.string.clear)) } }
                        },
                    )
                },
                expanded = false,
                onExpandedChange = {},
                modifier = Modifier.weight(1f),
                content = {},
            )
        }
        HorizontalDividerMMD(thickness = 1.dp)
        val pending = applying
        if (pending != null) {
            Note(stringResource(R.string.etf_holdings_loading, pending.ticker))
            return@Column
        }
        val err = problem
        if (err != null) {
            Note(err, action = stringResource(R.string.etf_choose_other)) { problem = null }
            return@Column
        }
        if (loading) {
            Note(stringResource(R.string.etfs_loading))
            return@Column
        }
        if (!full) {
            TextMMD(
                stringResource(R.string.etf_catalog_offline),
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                style = MaterialTheme.typography.bodySmall, maxLines = 2,
            )
        }
        if (results.isEmpty()) {
            Note(stringResource(R.string.no_matches))
            return@Column
        }
        ScrollList(Modifier.weight(1f), list) {
            items(results, key = { it.ticker }) { ch ->
                Row(
                    Modifier.fillMaxWidth().height(64.dp).clickable {
                        if (applying != null) return@clickable
                        focus.clearFocus()
                        problem = null
                        applying = ch
                        scope.launch {
                            try {
                                val entries = when (ch.source) {
                                    Etfs.Source.US -> Etfs.topHoldings(context, ch.ticker)
                                    Etfs.Source.GLOBAL -> Etfs.globalHoldings(context, ch.id)
                                }
                                if (entries.isEmpty()) {
                                    problem = ui(R.string.etf_no_holdings, ch.ticker)
                                    applying = null
                                } else {
                                    Store.replaceWith(entries)
                                    applying = null
                                    onDone()
                                }
                            } catch (e: IOException) {
                                problem = ui(R.string.etf_offline)
                                applying = null
                            } catch (e: ApiError) {
                                problem = e.message ?: ui(R.string.error_unreadable)
                                applying = null
                            } catch (e: Exception) {
                                problem = ui(R.string.error_unreadable)
                                applying = null
                            }
                        }
                    }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        TextMMD(ch.ticker, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        TextMMD(
                            if (ch.source == Etfs.Source.GLOBAL) "${ch.name} · ${ch.market}" else ch.name,
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                HorizontalDividerMMD(thickness = 1.dp)
            }
        }
        TextMMD(
            stringResource(R.string.etf_credit),
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            style = MaterialTheme.typography.bodySmall, maxLines = 1,
        )
    }
}
