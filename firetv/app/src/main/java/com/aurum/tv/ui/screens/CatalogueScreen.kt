package com.aurum.tv.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aurum.tv.data.CategoryCount
import com.aurum.tv.data.Movie
import com.aurum.tv.data.Repository
import com.aurum.tv.data.Series
import com.aurum.tv.ui.AppState
import com.aurum.tv.ui.AurumIcons
import com.aurum.tv.ui.UiState
import com.aurum.tv.ui.components.*
import com.aurum.tv.ui.theme.Aurum
import com.aurum.tv.util.formatCount

private enum class Sort(val label: String, val key: String) {
    ADDED("Recently added", "added"),
    NAME("A – Z", "name"),
    RATING("Top rated", "rating"),
    YEAR("Newest first", "year"),
    PROVIDER("Provider order", "provider")
}

@Composable
fun MoviesScreen(state: AppState, ui: UiState) {
    val repo = state.repo
    val importing = ui.filmsAvailable != null && !ui.filmsImported
    val movieCount = ui.stats.movies
    var category by rememberSaveable { mutableStateOf(Repository.ALL) }
    var sortOverride by rememberSaveable { mutableStateOf<Sort?>(null) }

    if (movieCount == 0 && ui.filmsAvailable == null && !ui.catalogueReady && !ui.catalogueError) {
        LoadingState("Loading films…")
        return
    }

    val initialSort = remember { if (importing) Sort.PROVIDER else Sort.ADDED }
    val sort = sortOverride ?: initialSort
    val favourites = remember(ui.revision) { state.prefs.favouriteIds("movie") }
    val isFav = category == Repository.FAVOURITES
    val favouriteMovies = produceState(emptyList<String>(), isFav, favourites, movieCount, ui.filmsRevision) {
        value = if (isFav) repo.availableMovieIds(favourites) else emptyList()
    }.value
    val filmCategory = category.takeUnless { it == Repository.ALL || isFav }
    val sourceVersion = if (isFav) 0 else movieCount

    val paged = rememberPagedList<Movie>(
        category, sort, ui.filmsRevision, if (isFav) favouriteMovies else null,
        sourceVersion = sourceVersion,
        count = {
            when {
                isFav -> favouriteMovies.size
                importing || filmCategory == null -> movieCount
                else -> repo.titleCount("movie", filmCategory)
            }
        },
        fetch = { offset, limit ->
            if (isFav) repo.moviesByIds(favouriteMovies.subList(offset, (offset + limit).coerceAtMost(favouriteMovies.size)))
            else repo.movies(
                category = filmCategory, sort = sort.key, limit = limit, offset = offset
            )
        }
    )

    val categories = repo.movieCategories
    val countLabel = when {
        importing -> "${formatCount(movieCount)} films available · ${if (ui.syncing) "Loading…" else "Import paused"}"
        isFav -> "${formatCount(favouriteMovies.size)} films"
        filmCategory == null -> "${formatCount(movieCount)} films"
        else -> "${formatCount(categories.firstOrNull { it.id == filmCategory }?.count ?: paged.total)} films"
    }
    val gridState = key(category, sort) { rememberLazyGridState() }
    CatalogueScaffold(
        title = "Films",
        countLabel = countLabel,
        total = movieCount,
        favouriteCount = favourites.size,
        categories = categories,
        selectedCategory = category,
        onCategory = { category = it },
        sort = sort,
        onSort = { sortOverride = it },
        showSort = !importing,
        showCategoryCounts = !importing,
        onRetry = if (ui.catalogueError) ({ state.loadCatalogue(force = true) }) else null,
        emptyIcon = AurumIcons.Film,
        emptyIsFavourites = isFav,
        pendingText = if ((importing && ui.syncing && !isFav) || !paged.initialized || paged.loading)
            "Loading films…" else null,
        paged = paged,
        gridState = gridState,
        sourceVersion = sourceVersion
    ) {
        items(paged.items, key = { it.streamId }) { movie -> MoviePoster(state, movie) }
    }
}

@Composable
fun SeriesScreen(state: AppState, revision: Int) {
    val repo = state.repo
    var category by rememberSaveable { mutableStateOf(Repository.ALL) }
    var sort by rememberSaveable { mutableStateOf(Sort.ADDED) }

    if (repo.stats.series == 0) {
        LoadingState("Loading box sets…")
        return
    }

    val favourites = remember(revision) { state.prefs.favouriteIds("series") }
    val isFav = category == Repository.FAVOURITES

    val paged = rememberPagedList<Series>(
        category, sort, revision,
        pageSize = 60,
        count = {
            if (isFav) favourites.size
            else repo.titleCount("series", category.takeIf { it != Repository.ALL })
        },
        fetch = { offset, limit ->
            if (isFav) repo.seriesByIds(favourites.drop(offset).take(limit))
            else repo.seriesPage(
                category = category.takeIf { it != Repository.ALL },
                sort = sort.key, limit = limit, offset = offset
            )
        }
    )

    CatalogueScaffold(
        title = "Box sets",
        countLabel = "${formatCount(paged.total)} titles",
        total = repo.stats.series,
        favouriteCount = favourites.size,
        categories = repo.seriesCategories,
        selectedCategory = category,
        onCategory = { category = it },
        sort = sort,
        onSort = { sort = it },
        emptyIcon = AurumIcons.SeriesIcon,
        emptyIsFavourites = isFav,
        paged = paged
    ) {
        items(paged.items, key = { it.seriesId }) { series -> SeriesPoster(state, series) }
    }
}

@Composable
private fun CatalogueScaffold(
    title: String,
    countLabel: String,
    total: Int,
    favouriteCount: Int,
    categories: List<CategoryCount>,
    selectedCategory: String,
    onCategory: (String) -> Unit,
    sort: Sort,
    onSort: (Sort) -> Unit,
    emptyIcon: androidx.compose.ui.graphics.vector.ImageVector,
    emptyIsFavourites: Boolean,
    paged: PagedList<*>,
    gridState: LazyGridState = rememberLazyGridState(),
    sourceVersion: Int = 0,
    showSort: Boolean = true,
    showCategoryCounts: Boolean = true,
    onRetry: (() -> Unit)? = null,
    pendingText: String? = null,
    gridContent: androidx.compose.foundation.lazy.grid.LazyGridScope.() -> Unit
) {
    gridState.PageWhenNearEnd(paged, sourceVersion)

    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = Aurum.OverscanH, end = Aurum.OverscanH, top = 10.dp, bottom = 14.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = Aurum.Text, style = MaterialTheme.typography.headlineLarge)
                Text(countLabel, color = Aurum.Text3, style = MaterialTheme.typography.bodyMedium)
            }
            if (onRetry != null) {
                TvButton("Retry catalogue", icon = AurumIcons.Refresh, onClick = onRetry)
            } else if (showSort) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Sort.entries.filter { it != Sort.PROVIDER || sort == Sort.PROVIDER }.forEach { option ->
                        TvChip(option.label, sort == option) { onSort(option) }
                    }
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(9.dp),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(start = Aurum.OverscanH, end = Aurum.OverscanH, bottom = 16.dp)
        ) {
            TvChip("All", selectedCategory == Repository.ALL, trailing = formatCount(total)) {
                onCategory(Repository.ALL)
            }
            TvChip("Favourites", selectedCategory == Repository.FAVOURITES, trailing = formatCount(favouriteCount)) {
                onCategory(Repository.FAVOURITES)
            }
            categories.forEach { cat ->
                key(cat.id) {
                    TvChip(cat.name, selectedCategory == cat.id, trailing = if (showCategoryCounts) formatCount(cat.count) else null) {
                        onCategory(cat.id)
                    }
                }
            }
        }

        if (paged.items.isEmpty() && (pendingText != null || paged.loading || !paged.initialized)) {
            LoadingState(pendingText ?: "Loading titles…")
        } else if (paged.items.isEmpty()) {
            EmptyState(
                emptyIcon, "Nothing here",
                if (emptyIsFavourites) "Open any title and choose Favourite to keep it here."
                else if (onRetry != null) "Catalogue loading stopped. Choose Retry catalogue to continue."
                else "This category is empty."
            )
        } else {
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 182.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
                contentPadding = PaddingValues(
                    start = Aurum.OverscanH, end = Aurum.OverscanH, bottom = Aurum.OverscanV + 30.dp
                ),
                modifier = Modifier.fillMaxSize(),
                content = gridContent
            )
        }
    }
}
