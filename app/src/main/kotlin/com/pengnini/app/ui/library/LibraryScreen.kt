package com.pengnini.app.ui.library

import com.pengnini.app.ui.common.PillChip
import com.pengnini.app.ui.common.SquareButton
import com.pengnini.app.ui.common.isWide
import com.pengnini.app.ui.common.pagePadding
import com.pengnini.app.ui.common.usesRail
import com.pengnini.app.ui.theme.Tone
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pengnini.app.R
import com.pengnini.app.data.db.VideoEntity
import com.pengnini.app.data.library.LibraryViewMode
import com.pengnini.app.ui.common.TabTopBar
import com.pengnini.app.ui.common.VideoGridSkeleton
import com.pengnini.app.ui.theme.Space
import com.pengnini.app.ui.theme.TextSize
import kotlinx.coroutines.delay

/**
 * 홈(라이브러리). 전체 영상을 훑는 화면 — 폴더별로 보는 건 폴더 탭이 맡는다.
 * 상단은 검색(돋보기 토글) · 보기 전환 · 필터·정렬 세 개만 둔다.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    onOpenPlayer: (String) -> Unit = {},
    vm: LibraryViewModel = viewModel(),
) {
    val videosOrNull by vm.videos.collectAsStateWithLifecycle()
    val videos = videosOrNull.orEmpty()
    val viewMode by vm.viewMode.collectAsStateWithLifecycle()
    val sort by vm.sortMode.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    val allTags by vm.allTags.collectAsStateWithLifecycle()
    val folderBuckets by vm.folderBuckets.collectAsStateWithLifecycle()
    val hasFoldersOrNull by vm.hasFolders.collectAsStateWithLifecycle()
    val hasFolders = hasFoldersOrNull == true
    // 목록과 폴더 유무를 둘 다 알기 전에는 스켈레톤 — 빈 화면 안내가 잠깐 비치지 않게.
    val initialLoaded = videosOrNull != null && hasFoldersOrNull != null

    var searchMode by remember { mutableStateOf(false) }
    var sheetOpen by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<VideoEntity?>(null) }

    val snackbarHost = remember { SnackbarHostState() }

    val activeFilterCount = countActiveFilters(filter)

    // 실험실 '온라인 영상'을 켜면 내 영상 / 온라인을 오간다. 끄면 온라인 쪽은 아예 열리지 않는다.
    val labForum by com.pengnini.app.Container.prefs.labForum.collectAsStateWithLifecycle(initialValue = false)
    var online by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(labForum) { if (!labForum) online = false }
    val forumVm: com.pengnini.app.ui.online.ForumViewModel = viewModel()
    val forumSearch by forumVm.searchText.collectAsStateWithLifecycle()
    val forumTasks by forumVm.tasks.collectAsStateWithLifecycle()
    val forumDetail by forumVm.detail.collectAsStateWithLifecycle()
    var forumSearchMode by remember { mutableStateOf(false) }
    var downloadsOpen by remember { mutableStateOf(false) }
    var accountOpen by remember { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHost) },
        topBar = {
            // 글을 열면 글 화면이 위 막대(뒤로 버튼)를 직접 그린다.
            if (online && forumDetail != null) {
                Unit
            } else if (online) {
                TabTopBar(
                    title = if (usesRail()) stringResource(R.string.nav_video) else "Pengnini",
                    titleExtra = { SourceSwitch(online, onSelect = { online = it }) },
                    searchMode = forumSearchMode,
                    search = forumSearch,
                    onSearchChange = { forumVm.searchText.value = it },
                    onSearchMode = {
                        forumSearchMode = it
                        if (!it) forumVm.submitQuery("")
                    },
                    searchHint = stringResource(R.string.online_video_search_hint),
                    onSubmit = { forumVm.submitQuery(forumVm.searchText.value) },
                    actions = {
                        val active = forumTasks.count { it.state == com.pengnini.app.data.forum.Downloads.State.RUNNING || it.state == com.pengnini.app.data.forum.Downloads.State.QUEUED }
                        BadgedBox(badge = { if (active > 0) Badge(containerColor = Tone.accent) { Text("$active") } }) {
                            SquareButton(Icons.Outlined.Download, stringResource(R.string.dl_title), onClick = { downloadsOpen = true })
                        }
                        SquareButton(Icons.Outlined.AccountCircle, stringResource(R.string.online_account), onClick = { accountOpen = true })
                    },
                )
            } else {
            TabTopBar(
                // 사이드바에 로고가 없는 화면에서는 좌상단에 영문 로고를 둔다.
                title = if (usesRail()) stringResource(R.string.nav_video) else "Pengnini",
                titleExtra = { if (labForum) SourceSwitch(online, onSelect = { online = it }) },
                searchMode = searchMode,
                search = search,
                onSearchChange = { vm.setSearch(it) },
                onSearchMode = { searchMode = it },
                searchHint = stringResource(R.string.library_search_hint),
                actions = {
                    val grid = viewMode == LibraryViewMode.GRID
                    SquareButton(
                        if (grid) Icons.Outlined.GridView else Icons.AutoMirrored.Outlined.ViewList,
                        stringResource(if (grid) R.string.library_view_grid else R.string.library_view_list),
                        onClick = { vm.toggleViewMode() },
                    )
                    BadgedBox(
                        badge = { if (activeFilterCount > 0) Badge(containerColor = Tone.accent) { Text("$activeFilterCount") } },
                    ) {
                        SquareButton(
                            Icons.Outlined.FilterList,
                            stringResource(R.string.library_filter_sort),
                            onClick = { sheetOpen = true },
                            tint = if (activeFilterCount > 0) Tone.accent else Tone.text,
                        )
                    }
                },
            )
            }
        },
    ) { padding ->
        if (online) {
            Box(Modifier.fillMaxSize().padding(padding)) { com.pengnini.app.ui.online.OnlineVideos(forumVm) }
            return@Scaffold
        }
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (initialLoaded && hasFolders) {
                QuickFilterRow(
                    filter = filter,
                    onAll = { vm.clearQuickFilters() },
                    onScript = { vm.toggleQuickScript() },
                    onFavorite = { vm.toggleQuickFavorite() },
                    onRating4 = { vm.toggleQuickRating4() },
                )
            }
            when {
                // 빈 배경 대신 자리 표시 — 실제 속도는 그대로지만 체감이 다르다.
                !initialLoaded -> VideoGridSkeleton(modifier = Modifier.fillMaxSize())
                videos.isEmpty() && !hasFolders ->
                    EmptyLibrary(modifier = Modifier.fillMaxSize())
                videos.isEmpty() ->
                    EmptyResult(modifier = Modifier.fillMaxSize())
                viewMode == LibraryViewMode.GRID -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = if (isWide()) 220.dp else 160.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = pagePadding(), end = pagePadding(), top = Space.sm, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(if (isWide()) 24.dp else Space.lg),
                    horizontalArrangement = Arrangement.spacedBy(if (isWide()) 18.dp else Space.md),
                ) {
                    items(videos, key = { it.uri }) { v ->
                        VideoGridCard(
                            video = v,
                            onClick = { onOpenPlayer(v.uri) },
                            onLongClick = { actionTarget = v },
                            onMoreClick = { actionTarget = v },
                            onMediaInfo = { d, w, h -> vm.saveMediaInfo(v.uri, d, w, h) },
                        )
                    }
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = pagePadding() - Space.sm, vertical = Space.xs),
                    verticalArrangement = Arrangement.spacedBy(Space.xs),
                ) {
                    items(videos, key = { it.uri }) { v ->
                        VideoListRow(
                            video = v,
                            onClick = { onOpenPlayer(v.uri) },
                            onLongClick = { actionTarget = v },
                            onMoreClick = { actionTarget = v },
                            onMediaInfo = { d, w, h -> vm.saveMediaInfo(v.uri, d, w, h) },
                        )
                    }
                }
            }
        }
    }

    if (downloadsOpen) com.pengnini.app.ui.online.DownloadsSheet(forumVm, onDismiss = { downloadsOpen = false })
    if (accountOpen) com.pengnini.app.ui.online.OnlineAccountDialog(forumVm, onDismiss = { accountOpen = false })

    if (sheetOpen) {
        FilterSortSheet(
            currentFilter = filter,
            currentSort = sort,
            allTags = allTags,
            buckets = folderBuckets,
            onApply = { f, m ->
                vm.applySheet(f, m)
                sheetOpen = false
            },
            onDismiss = { sheetOpen = false },
        )
    }

    // 별점·즐겨찾기를 시트에서 바꾸면 목록이 갱신되므로 uri로 최신 항목을 다시 찾는다.
    val liveTarget = actionTarget?.let { t -> videos.firstOrNull { it.uri == t.uri } ?: t }
    VideoActionsHost(
        target = liveTarget,
        allTags = allTags,
        actions = vm,
        snackbarHost = snackbarHost,
        onDismiss = { actionTarget = null },
        onPlay = onOpenPlayer,
    )
}

/** 가장 자주 쓰는 조건만 시트를 열지 않고 한 번에. 나머지는 상단 필터 버튼으로. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickFilterRow(
    filter: LibraryFilter,
    onAll: () -> Unit,
    onScript: () -> Unit,
    onFavorite: () -> Unit,
    onRating4: () -> Unit,
) {
    val noneActive = countActiveFilters(filter) == 0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = pagePadding(), vertical = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        PillChip(stringResource(R.string.quick_all), noneActive, onAll)
        PillChip(stringResource(R.string.quick_sync), filter.onlyWithScript, onScript, Icons.Outlined.Bolt)
        PillChip(stringResource(R.string.quick_favorite), filter.onlyFavorite, onFavorite, Icons.Outlined.Favorite)
        PillChip(stringResource(R.string.quick_rating4), filter.minRating >= 4, onRating4)
    }
}

/** 등록된 폴더가 아예 없을 때. 추가는 폴더 탭에서 한다. */
@Composable
private fun EmptyLibrary(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(32.dp),
        ) {
            Icon(
                Icons.Outlined.VideoLibrary,
                contentDescription = null,
                modifier = Modifier.size(80.dp),
                tint = Tone.text2,
            )
            Spacer(Modifier.height(20.dp))
            Text(
                stringResource(R.string.library_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.library_empty_go_folders),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 폴더는 있는데 검색·필터 결과가 비었을 때. */
@Composable
private fun EmptyResult(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(32.dp),
        ) {
            Icon(
                Icons.Outlined.Search,
                contentDescription = null,
                modifier = Modifier.size(64.dp),
                tint = Tone.text2,
            )
            Spacer(Modifier.height(16.dp))
            Text(
                stringResource(R.string.library_no_result),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.library_no_result_sub),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 내 영상 / 온라인 전환. 넓은 화면은 제목 옆, 좁은 화면은 제목 아래 한 줄. */
@Composable
private fun SourceSwitch(online: Boolean, onSelect: (Boolean) -> Unit) {
    com.pengnini.app.ui.common.Segmented(
        options = listOf(stringResource(R.string.video_mine), stringResource(R.string.video_online)),
        selected = if (online) 1 else 0,
        onSelect = { onSelect(it == 1) },
        modifier = if (isWide()) {
            Modifier.width(if (usesRail()) 230.dp else 200.dp)
        } else {
            Modifier.fillMaxWidth().padding(horizontal = pagePadding()).padding(bottom = Space.xs)
        },
    )
}
