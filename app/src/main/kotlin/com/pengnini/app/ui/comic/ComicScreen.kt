package com.pengnini.app.ui.comic

import androidx.compose.foundation.layout.width
import com.pengnini.app.ui.common.PillChip
import com.pengnini.app.ui.common.Segmented
import com.pengnini.app.ui.common.SquareButton
import com.pengnini.app.ui.common.isWide
import com.pengnini.app.ui.common.usesRail
import com.pengnini.app.ui.common.pagePadding
import com.pengnini.app.ui.theme.Tone
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pengnini.app.R
import com.pengnini.app.data.db.BookEntity
import com.pengnini.app.data.db.BookItem
import com.pengnini.app.data.db.CoverKind
import com.pengnini.app.data.media.CoverData
import com.pengnini.app.data.online.GalleryBlock
import com.pengnini.app.data.online.Languages
import com.pengnini.app.data.online.TypeNames
import com.pengnini.app.data.online.filterKeys
import com.pengnini.app.ui.common.CoverCard
import com.pengnini.app.ui.common.EmptyState
import com.pengnini.app.ui.common.ItemActionsHost
import com.pengnini.app.ui.common.ItemTarget
import com.pengnini.app.ui.common.SortButton
import com.pengnini.app.ui.common.TabTopBar
import com.pengnini.app.ui.common.VideoGridSkeleton
import com.pengnini.app.ui.theme.Space
import com.pengnini.app.ui.theme.TextSize

private const val COVER_ASPECT = 0.72f

fun BookItem.cover(): CoverData? = book.coverUri?.let {
    CoverData(it, if (book.kind == BookEntity.KIND_ZIP) CoverKind.ARCHIVE else CoverKind.IMAGE)
}

/**
 * 만화 탭. 내 만화(로컬·SMB 폴더와 zip/cbz)와 온라인(검색·저장)을 칩 하나로 오간다.
 * 버튼을 늘리지 않으려고 온라인 조작은 '언어'·'인기' 칩 두 개와 검색창만 둔다.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComicScreen(
    onOpenLocal: (String) -> Unit,
    onOpenOnline: (Int) -> Unit,
    vm: ComicViewModel = viewModel(),
) {
    val source by vm.source.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    val onlineEnabled by vm.onlineEnabled.collectAsStateWithLifecycle()
    val favOnly by vm.favOnly.collectAsStateWithLifecycle()
    val sort by vm.sort.collectAsStateWithLifecycle()
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    val injected by vm.injected.collectAsStateWithLifecycle()
    var searchMode by remember { mutableStateOf(false) }
    // 내 만화 검색과 온라인 검색은 따로다. 출처를 바꾸면 입력 중이던 글자가 다른 쪽에 걸리지 않게 비운다.
    fun switchTo(s: ComicSource) {
        if (s == source) return
        if ((s == ComicSource.LOCAL) != (source == ComicSource.LOCAL)) {
            searchMode = false
            vm.setSearchText("")
        }
        vm.source.value = s
    }

    LaunchedEffect(onlineEnabled) {
        if (!onlineEnabled) vm.source.value = ComicSource.LOCAL
    }

    Scaffold(
        topBar = {
            TabTopBar(
                title = stringResource(R.string.nav_comic),
                titleExtra = {
                    if (onlineEnabled) {
                        Segmented(
                            options = listOf(
                                stringResource(R.string.comic_local),
                                stringResource(R.string.comic_online),
                                stringResource(R.string.comic_saved),
                            ),
                            selected = source.ordinal,
                            onSelect = {
                                switchTo(ComicSource.entries[it])
                                if (it == ComicSource.ONLINE.ordinal) vm.ensureStarted()
                            },
                            modifier = if (isWide()) {
                                Modifier.width(if (usesRail()) 290.dp else 240.dp)
                            } else {
                                Modifier.fillMaxWidth().padding(horizontal = pagePadding()).padding(bottom = Space.xs)
                            },
                        )
                    }
                },
                searchMode = searchMode,
                search = search,
                onSearchChange = { vm.search.value = it },
                onSearchMode = {
                    // 온라인에서 다시 열면 지금 검색어를 이어서 고칠 수 있게 채워 준다.
                    if (it && source != ComicSource.LOCAL) vm.setSearchText(vm.query.value)
                    searchMode = it
                    if (!it && source == ComicSource.ONLINE && vm.query.value.isNotEmpty()) vm.submitQuery("")
                },
                searchHint = stringResource(
                    if (source == ComicSource.LOCAL) R.string.comic_search_hint else R.string.online_search_hint,
                ),
                onSubmit = {
                    if (source != ComicSource.LOCAL) {
                        vm.source.value = ComicSource.ONLINE
                        vm.submitQuery(vm.search.value)
                    }
                },
                injected = injected,
                onInjected = { vm.injected.value = null },
                actions = {
                    if (source == ComicSource.LOCAL) {
                        SquareButton(
                            if (favOnly) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                            stringResource(R.string.quick_favorite),
                            onClick = { vm.favOnly.value = !favOnly },
                            tint = if (favOnly) Tone.accent else Tone.text,
                        )
                        SortButton(sort) { vm.setSort(it) }
                    }
                },
            )
        },
    ) { padding ->
        // 검색 제안은 목록 위에 덮어 보여 준다 — 목록을 빼 버리면 스크롤 위치를 잃고 다시 불러온다.
        Box(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.fillMaxSize()) {
                when (source) {
                    ComicSource.LOCAL -> LocalComics(vm, onOpenLocal)
                    ComicSource.ONLINE -> OnlineComics(vm, onOpenOnline)
                    ComicSource.SAVED -> SavedComics(vm, onOpenOnline)
                }
            }
            if (source != ComicSource.LOCAL && suggestions.isNotEmpty()) {
                SuggestionList(
                    suggestions,
                    onPick = { vm.acceptSuggestion(it) },
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                )
            }
        }
    }
}

@Composable
private fun LocalComics(vm: ComicViewModel, onOpen: (String) -> Unit) {
    val books by vm.books.collectAsStateWithLifecycle()
    val all by vm.allBooks.collectAsStateWithLifecycle()
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val allTags by vm.allTags.collectAsStateWithLifecycle()
    var target by remember { mutableStateOf<ItemTarget?>(null) }

    when {
        !loaded -> VideoGridSkeleton(Modifier.fillMaxSize())
        books.isEmpty() -> EmptyState(
            Icons.Outlined.MenuBook,
            stringResource(R.string.comic_empty_title),
            stringResource(R.string.comic_empty_sub),
            Modifier.fillMaxSize(),
        )
        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = if (isWide()) 132.dp else 104.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = pagePadding(), end = pagePadding(), top = Space.sm, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(books, key = { it.book.uri }) { b ->
                val meta = metaOf(b)
                CoverCard(
                    cover = b.cover(),
                    title = b.displayTitle,
                    meta = meta,
                    aspect = COVER_ASPECT,
                    placeholder = Icons.Outlined.MenuBook,
                    favorite = b.favorite,
                    rating = b.rating,
                    onClick = { onOpen(b.book.uri) },
                    onLongClick = {
                        target = ItemTarget(
                            b.book.uri, b.displayTitle, b.book.title, b.rating, b.favorite, b.tags, b.cover(), meta,
                        )
                    },
                )
            }
        }
    }
    // 시트가 열린 채 평점을 바꾸면 목록이 갱신되므로 최신 값으로 다시 맞춘다.
    val live = target?.let { t ->
        all?.firstOrNull { it.book.uri == t.uri }?.let { b ->
            t.copy(rating = b.rating, favorite = b.favorite, tags = b.tags, title = b.displayTitle)
        } ?: t
    }
    ItemActionsHost(
        target = live,
        allTags = allTags,
        onOpen = {
            target = null
            onOpen(it.uri)
        },
        onDismiss = { target = null },
    )
}

@Composable
private fun metaOf(b: BookItem): String = when {
    b.book.pageCount > 0 -> stringResource(R.string.comic_pages, b.book.pageCount)
    b.book.kind == BookEntity.KIND_ZIP -> "ZIP"
    else -> ""
}

@Composable
private fun OnlineComics(vm: ComicViewModel, onOpen: (Int) -> Unit) {
    val state by vm.online.collectAsStateWithLifecycle()
    val allLang by vm.allLanguages.collectAsStateWithLifecycle()
    val popular by vm.popular.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val savedIds by vm.savedIds.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val hidden by vm.hidden.collectAsStateWithLifecycle()
    var info by remember { mutableStateOf<GalleryBlock?>(null) }

    LaunchedEffect(Unit) { vm.ensureStarted() }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = pagePadding(), vertical = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            PillChip(stringResource(if (allLang) R.string.online_lang_all else R.string.online_lang_mine), !allLang, { vm.toggleLanguage() })
            PillChip(stringResource(if (popular) R.string.online_popular else R.string.online_latest), popular, { vm.togglePopular() })
            if (query.isNotEmpty()) {
                val starred = query in favorites
                InputChip(
                    selected = true,
                    onClick = { vm.submitQuery("") },
                    label = { Text(query.replace('_', ' '), maxLines = 1) },
                    leadingIcon = {
                        Icon(
                            if (starred) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                            contentDescription = stringResource(R.string.filter_favorite),
                            modifier = Modifier.size(20.dp).clickable { vm.setFavorite(query, !starred) },
                        )
                    },
                    trailingIcon = { Icon(Icons.Outlined.Close, null, Modifier.size(16.dp)) },
                )
            }
            favorites.filter { it != query }.forEach { f ->
                key(f) {
                    PillChip(
                        text = f.replace('_', ' '),
                        selected = false,
                        onClick = { vm.submitQuery(f) },
                        icon = Icons.Outlined.Star,
                        onLongClick = { vm.setFavorite(f, false) },
                    )
                }
            }
        }
        OnlineGrid(
            items = state.items,
            savedIds = savedIds,
            scanned = state.scanned,
            footer = {
                when {
                    state.stalled -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(Space.xl),
                    ) {
                        Text(
                            stringResource(R.string.online_all_hidden),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = TextSize.support,
                        )
                        TextButton(onClick = { vm.continueSearch() }) { Text(stringResource(R.string.online_continue)) }
                    }
                    state.error != null -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(Space.xl),
                    ) {
                        Icon(Icons.Outlined.CloudOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(Space.sm))
                        Text(
                            stringResource(R.string.online_error),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = TextSize.support,
                        )
                        TextButton(onClick = { vm.retry() }) {
                            Icon(Icons.Outlined.Refresh, null)
                            Text(stringResource(R.string.action_retry))
                        }
                    }
                    state.loading -> Box(Modifier.fillMaxWidth().padding(Space.xl), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                    state.items.isEmpty() -> Text(
                        stringResource(R.string.library_no_result),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(Space.xl),
                    )
                }
            },
            onNearEnd = { vm.loadMore() },
            onOpen = onOpen,
            onInfo = { info = it },
        )
    }
    info?.let { b ->
        OnlineInfoSheet(
            block = b,
            saved = b.id in savedIds,
            onOpen = {
                info = null
                onOpen(b.id)
            },
            onToggleSave = { vm.toggleSaved(b) },
            onSearchTag = {
                info = null
                vm.source.value = ComicSource.ONLINE
                vm.submitQuery(it)
            },
            hidden = hidden,
            onToggleHidden = vm::setHidden,
            onDismiss = { info = null },
        )
    }
}

@Composable
private fun SavedComics(vm: ComicViewModel, onOpen: (Int) -> Unit) {
    val savedList by vm.saved.collectAsStateWithLifecycle()
    val saved = savedList ?: return
    val savedIds by vm.savedIds.collectAsStateWithLifecycle()
    val hidden by vm.hidden.collectAsStateWithLifecycle()
    var info by remember { mutableStateOf<GalleryBlock?>(null) }
    if (saved.isEmpty()) {
        EmptyState(
            Icons.Outlined.BookmarkBorder,
            stringResource(R.string.saved_empty_title),
            stringResource(R.string.saved_empty_sub),
            Modifier.fillMaxSize(),
        )
    } else {
        OnlineGrid(saved, savedIds, scanned = 0, footer = {}, onNearEnd = {}, onOpen = onOpen, onInfo = { info = it })
    }
    info?.let { b ->
        OnlineInfoSheet(
            block = b,
            saved = b.id in savedIds,
            onOpen = {
                info = null
                onOpen(b.id)
            },
            onToggleSave = { vm.toggleSaved(b) },
            onSearchTag = {
                info = null
                vm.source.value = ComicSource.ONLINE
                vm.submitQuery(it)
            },
            hidden = hidden,
            onToggleHidden = vm::setHidden,
            onDismiss = { info = null },
        )
    }
}

@Composable
private fun OnlineGrid(
    items: List<GalleryBlock>,
    savedIds: Set<Int>,
    scanned: Int,
    footer: @Composable () -> Unit,
    onNearEnd: () -> Unit,
    onOpen: (Int) -> Unit,
    onInfo: (GalleryBlock) -> Unit,
) {
    val grid = rememberLazyGridState()
    val nearEnd by remember {
        derivedStateOf {
            val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= grid.layoutInfo.totalItemsCount - 8
        }
    }
    LaunchedEffect(nearEnd, items.size, scanned) { if (nearEnd) onNearEnd() }
    LazyVerticalGrid(
        state = grid,
        columns = GridCells.Adaptive(minSize = if (isWide()) 132.dp else 104.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = pagePadding(), end = pagePadding(), top = Space.sm, bottom = 40.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(items, key = { it.id }) { b ->
            CoverCard(
                cover = b.thumb,
                title = b.title,
                meta = listOfNotNull(b.artists.firstOrNull(), Languages.label(b.language).takeIf { b.language != null })
                    .joinToString(" · "),
                aspect = COVER_ASPECT,
                placeholder = Icons.Outlined.MenuBook,
                badge = if (b.id in savedIds) "★" else null,
                onClick = { onOpen(b.id) },
                onLongClick = { onInfo(b) },
            )
        }
        item(span = { GridItemSpan(maxLineSpan) }) { footer() }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun OnlineInfoSheet(
    block: GalleryBlock,
    saved: Boolean,
    onOpen: () -> Unit,
    onToggleSave: () -> Unit,
    onSearchTag: (String) -> Unit,
    hidden: List<String>,
    onToggleHidden: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            Text(block.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                listOfNotNull(
                    TypeNames.ko(block.type).takeIf { it.isNotBlank() },
                    Languages.label(block.language).takeIf { block.language != null },
                    block.date.take(10).takeIf { it.isNotBlank() },
                ).joinToString(" · "),
                fontSize = TextSize.support,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                FilledTonalButton(onClick = onOpen, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.action_open))
                }
                OutlinedButton(onClick = onToggleSave, modifier = Modifier.weight(1f)) {
                    Icon(if (saved) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(Space.xs))
                    Text(stringResource(if (saved) R.string.online_unsave else R.string.online_save))
                }
            }
            // 작가·원작·태그를 누르면 그걸로 검색. 버튼 대신 칩만 둬서 단순하게.
            val chips = block.filterKeys().filterNot { it.startsWith("type:") || it.startsWith("language:") }
            if (chips.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Space.xs),
                    verticalArrangement = Arrangement.spacedBy(Space.xs),
                ) {
                    chips.forEach { c ->
                        val off = c in hidden
                        FilterPill(
                            text = c,
                            struck = off,
                            onClick = { onSearchTag(c.replace(' ', '_')) },
                            onLongClick = { onToggleHidden(c, !off) },
                        )
                    }
                }
                Text(
                    stringResource(R.string.hidden_tip),
                    fontSize = TextSize.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(Space.lg))
        }
    }
}
