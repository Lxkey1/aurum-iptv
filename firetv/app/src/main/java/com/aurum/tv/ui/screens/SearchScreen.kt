package com.aurum.tv.ui.screens

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.aurum.tv.data.CatalogueDb
import com.aurum.tv.data.Programme
import com.aurum.tv.ui.AppState
import com.aurum.tv.ui.AurumIcons
import com.aurum.tv.ui.components.*
import com.aurum.tv.ui.theme.Aurum
import com.aurum.tv.util.dayLabel
import com.aurum.tv.util.tidyChannelName
import com.aurum.tv.util.timeOfDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private enum class SearchFilter(val label: String) {
    ALL("All"), FILMS("Films"), BOX_SETS("Box sets"), LIVE("Live TV"), GUIDE("TV guide");

    fun includes(type: SearchFilter) = this == ALL || this == type
}

@Composable
fun SearchScreen(state: AppState, revision: Int) {
    var query by rememberSaveable { mutableStateOf(state.ui.value.searchQuery) }
    var filter by rememberSaveable { mutableStateOf(SearchFilter.ALL) }
    val repo = state.repo
    val needle = query.trim()
    val syncing = state.ui.value.syncing

    var results by remember(needle) { mutableStateOf<CatalogueDb.SearchResult?>(null) }
    var programmes by remember(needle) { mutableStateOf<List<Pair<String, Programme>>>(emptyList()) }
    var failed by remember(needle) { mutableStateOf(false) }
    var guideLoading by remember(needle) { mutableStateOf(true) }

    LaunchedEffect(needle, revision) {
        if (needle.length < 2) return@LaunchedEffect
        delay(200)
        try {
            results = repo.search(needle, 40)
            failed = false
        } catch (_: SQLiteException) {
            failed = true
        }
        programmes = withContext(Dispatchers.Default) { repo.epg.search(needle, 40) }
        guideLoading = false
    }

    val channels = if (filter.includes(SearchFilter.LIVE)) results?.channels.orEmpty() else emptyList()
    val movies = if (filter.includes(SearchFilter.FILMS)) results?.movies.orEmpty() else emptyList()
    val series = if (filter.includes(SearchFilter.BOX_SETS)) results?.series.orEmpty() else emptyList()
    val guide = if (filter.includes(SearchFilter.GUIDE)) programmes else emptyList()

    LazyColumn(
        contentPadding = PaddingValues(
            start = Aurum.OverscanH,
            end = Aurum.OverscanH,
            top = 10.dp,
            bottom = Aurum.OverscanV + 30.dp
        ),
        verticalArrangement = Arrangement.spacedBy(26.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Column {
                Text("Search", color = Aurum.Text, style = MaterialTheme.typography.headlineLarge)
                Spacer(Modifier.height(14.dp))
                TvTextField(
                    label = "Title, channel or programme",
                    value = query,
                    onValueChange = {
                        query = it
                        state.setSearchQuery(it)
                    },
                    placeholder = "Channels, films, box sets and the TV guide…",
                    keyboardType = KeyboardType.Text,
                    modifier = Modifier.widthIn(max = 900.dp)
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    SearchFilter.entries.forEach { option ->
                        TvChip(option.label, selected = filter == option) { filter = option }
                    }
                }
            }
        }

        if (needle.length < 2) {
            item {
                EmptyState(
                    AurumIcons.Search,
                    "Search your whole line",
                    "Results appear as you type two or more characters.",
                    modifier = Modifier.height(340.dp)
                )
            }
            return@LazyColumn
        }

        val total = channels.size + movies.size + series.size + guide.size
        if (total == 0) {
            item {
                when {
                    failed && filter != SearchFilter.GUIDE ->
                        EmptyState(AurumIcons.Search, "Search unavailable", "Edit the search to try again.")
                    (filter != SearchFilter.GUIDE && results == null) ||
                        (filter.includes(SearchFilter.GUIDE) && guideLoading) ->
                        LoadingState("Searching…", modifier = Modifier.height(340.dp))
                    syncing -> EmptyState(AurumIcons.Search, "Catalogue still loading", "More matches may appear as the import finishes.")
                    else -> EmptyState(AurumIcons.Search, "No matches", "Try a shorter or differently spelled title.")
                }
            }
            return@LazyColumn
        }

        if (movies.isNotEmpty()) {
            item {
                Column {
                    SectionHeader("Films · ${movies.size}")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(movies, key = { it.streamId }) { movie -> MoviePoster(state, movie) }
                    }
                }
            }
        }

        if (series.isNotEmpty()) {
            item {
                Column {
                    SectionHeader("Box sets · ${series.size}")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(series, key = { it.seriesId }) { item -> SeriesPoster(state, item) }
                    }
                }
            }
        }

        if (channels.isNotEmpty()) {
            item { SectionHeader("Live channels · ${channels.size}") }
            items(channels, key = { "chan-${it.streamId}" }) { channel ->
                val nowNext = remember(channel.streamId) { repo.epg.nowNext(channel.streamId) }
                ChannelRow(
                    number = channel.number,
                    name = tidyChannelName(channel.name),
                    logoUrl = channel.logo,
                    nowTitle = nowNext.now?.title,
                    nowProgress = 0f,
                    nowUntil = nowNext.now?.let { timeOfDay(it.end) },
                    favourite = state.prefs.isFavourite("live", channel.streamId),
                    onClick = { state.playChannel(channel, channels.map { c -> c.streamId }) }
                )
            }
        }

        if (guide.isNotEmpty()) {
            item { SectionHeader("Coming up in the guide · ${guide.size}") }
            items(guide, key = { "prog-${it.first}-${it.second.start}" }) { (streamId, programme) ->
                val channel = remember(streamId) { repo.db.channel(streamId) }
                ChannelRow(
                    number = channel?.number ?: 0,
                    name = programme.title,
                    logoUrl = channel?.logo,
                    nowTitle = "${dayLabel(programme.start)} ${timeOfDay(programme.start)} · ${channel?.let { tidyChannelName(it.name) }.orEmpty()}",
                    nowProgress = 0f,
                    nowUntil = null,
                    onClick = { channel?.let { c -> state.playChannel(c, listOf(c.streamId)) } }
                )
            }
        }
    }
}
