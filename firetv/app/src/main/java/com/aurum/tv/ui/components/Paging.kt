package com.aurum.tv.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/**
 * Incremental paging for a list backed by the catalogue database.
 *
 * The whole point of moving the catalogue to SQLite is that the cost of a
 * screen should be the size of the screen, not the size of the line. This
 * holds only what has actually been scrolled to.
 */
@Stable
class PagedList<T>(
    private val pageSize: Int,
    private val fetch: suspend (offset: Int, limit: Int) -> List<T>,
    private val count: suspend () -> Int
) {
    private val loadedItems = mutableStateListOf<T>()
    val items: List<T> get() = loadedItems
    var total by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(false)
        private set
    var exhausted by mutableStateOf(false)
        private set

    private var offset = 0
    private var lastSourceVersion by mutableIntStateOf(0)
    var initialized by mutableStateOf(false)
        private set

    suspend fun reset(sourceVersion: Int) {
        offset = 0
        exhausted = false
        loadedItems.clear()
        initialized = true
        loadMore(sourceVersion)
        total = try { count() } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { 0 }
    }

    fun canLoad(sourceVersion: Int): Boolean =
        initialized && !loading && (!exhausted || lastSourceVersion != sourceVersion)

    suspend fun loadMore(sourceVersion: Int = 0) {
        if (!canLoad(sourceVersion)) return
        loading = true
        try {
            val page = try { fetch(offset, pageSize) } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { emptyList() }
            lastSourceVersion = sourceVersion
            exhausted = page.size < pageSize
            if (page.isNotEmpty()) {
                loadedItems.addAll(page)
                offset += page.size
            }
        } finally {
            loading = false
        }
    }
}

@Composable
fun <T> rememberPagedList(
    vararg keys: Any?,
    pageSize: Int = 60,
    sourceVersion: Int = 0,
    count: suspend () -> Int,
    fetch: suspend (offset: Int, limit: Int) -> List<T>
): PagedList<T> {
    val paged = remember(*keys) { PagedList(pageSize, fetch, count) }
    LaunchedEffect(paged) { paged.reset(sourceVersion) }
    return paged
}

/** Loads the next page when the user scrolls within [threshold] of the end. */
@Composable
fun LazyListState.PageWhenNearEnd(paged: PagedList<*>, threshold: Int = 12) {
    LaunchedEffect(this, paged) {
        snapshotFlow { layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .filter { it >= paged.items.size - threshold }
            .collect { paged.loadMore() }
    }
}

@Composable
fun LazyGridState.PageWhenNearEnd(paged: PagedList<*>, sourceVersion: Int = 0, threshold: Int = 18) {
    val currentVersion by rememberUpdatedState(sourceVersion)
    LaunchedEffect(this, paged) {
        snapshotFlow {
            val version = currentVersion
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            version.takeIf { lastVisible >= paged.items.size - threshold && paged.canLoad(version) }
        }.collect { version -> if (version != null) paged.loadMore(version) }
    }
}
