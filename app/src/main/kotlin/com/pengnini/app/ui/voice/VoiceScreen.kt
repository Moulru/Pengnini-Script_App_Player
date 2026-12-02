package com.pengnini.app.ui.voice

import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.pengnini.app.ui.common.PageHeader
import com.pengnini.app.ui.common.PrimaryButton
import com.pengnini.app.ui.common.SquareButton
import com.pengnini.app.ui.common.glassEdge
import com.pengnini.app.ui.common.isWide
import com.pengnini.app.ui.common.listRow
import com.pengnini.app.ui.common.pagePadding
import com.pengnini.app.ui.common.usesRail
import com.pengnini.app.ui.theme.Tone
import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Equalizer
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.pengnini.app.Container
import com.pengnini.app.R
import com.pengnini.app.data.db.AudioTrackEntity
import com.pengnini.app.data.db.AudioWorkItem
import com.pengnini.app.data.media.CoverData
import com.pengnini.app.ui.common.CoverCard
import com.pengnini.app.ui.common.EmptyState
import com.pengnini.app.ui.common.ItemActionsHost
import com.pengnini.app.ui.common.ItemTarget
import com.pengnini.app.ui.common.SimpleSort
import com.pengnini.app.ui.common.SortButton
import com.pengnini.app.ui.common.TabTopBar
import com.pengnini.app.ui.common.UserData
import com.pengnini.app.ui.common.VideoGridSkeleton
import com.pengnini.app.ui.common.collectTags
import com.pengnini.app.ui.common.searchSort
import com.pengnini.app.ui.theme.Radius
import com.pengnini.app.ui.theme.Space
import com.pengnini.app.ui.theme.TextSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

fun AudioWorkItem.cover(): CoverData? = work.coverUri?.let { CoverData(it, work.coverKind) }

@OptIn(FlowPreview::class)
class VoiceViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Container.prefs
    val search = MutableStateFlow("")
    val favOnly = MutableStateFlow(false)
    val sort: StateFlow<SimpleSort> = prefs.voiceSort.map { SimpleSort.of(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SimpleSort.ADDED_DESC)

    /** 거르지 않은 전체 목록. */
    val all: StateFlow<List<AudioWorkItem>?> = Container.libraryRepo.audioWorks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val loaded = all.map { it != null }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val works: StateFlow<List<AudioWorkItem>> = combine(
        all,
        search.debounce { if (it.isEmpty()) 0L else 250L },
        favOnly,
        sort,
    ) { list, q, fav, s ->
        list.orEmpty().searchSort(
            q, fav, s,
            // RJ 코드로도 찾을 수 있게 태그 쪽에 붙여 검색한다.
            title = { it.displayTitle }, tags = { it.tags + " " + (it.work.rjCode ?: "") },
            fav = { it.favorite }, rating = { it.rating }, added = { it.work.addedAt },
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allTags = all.map { l -> collectTags(l.orEmpty().asSequence().map { it.tags }) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setSort(s: SimpleSort) {
        viewModelScope.launch { prefs.setVoiceSort(s.key) }
    }
}

/** 음성 탭: 작품(RJ 폴더 등) 격자. 누르면 트랙 목록. */
@Composable
fun VoiceScreen(onOpenWork: (String) -> Unit, vm: VoiceViewModel = viewModel()) {
    val works by vm.works.collectAsStateWithLifecycle()
    val all by vm.all.collectAsStateWithLifecycle()
    val loaded by vm.loaded.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    val favOnly by vm.favOnly.collectAsStateWithLifecycle()
    val sort by vm.sort.collectAsStateWithLifecycle()
    val allTags by vm.allTags.collectAsStateWithLifecycle()
    var searchMode by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<ItemTarget?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val wide = isWide()

    Scaffold(
        topBar = {
            TabTopBar(
                title = stringResource(R.string.nav_voice),
                searchMode = searchMode,
                search = search,
                onSearchChange = { vm.search.value = it },
                onSearchMode = { searchMode = it },
                searchHint = stringResource(R.string.voice_search_hint),
                actions = {
                    SquareButton(
                        if (favOnly) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                        stringResource(R.string.quick_favorite),
                        onClick = { vm.favOnly.value = !favOnly },
                        tint = if (favOnly) Tone.accent else Tone.text,
                    )
                    SortButton(sort) { vm.setSort(it) }
                },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                !loaded -> VideoGridSkeleton(Modifier.fillMaxSize())
                works.isEmpty() -> EmptyState(
                    Icons.Outlined.Headphones,
                    stringResource(R.string.voice_empty_title),
                    stringResource(R.string.voice_empty_sub),
                    Modifier.fillMaxSize(),
                )
                isWide() -> Row(Modifier.fillMaxSize()) {
                    // 태블릿: 왼쪽 목록에서 고르면 오른쪽에 바로 트랙이 나온다.
                    val picked = works.firstOrNull { it.work.uri == selected } ?: works.first()
                    LazyColumn(
                        modifier = Modifier.width(if (usesRail()) 350.dp else 290.dp).fillMaxHeight(),
                        contentPadding = PaddingValues(start = pagePadding() - 12.dp, end = 12.dp, top = Space.xs, bottom = 120.dp),
                    ) {
                        items(works, key = { it.work.uri }) { w ->
                            val meta = workMeta(w)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .listRow(
                                        selected = w.work.uri == picked.work.uri,
                                        onLongClick = {
                                            target = ItemTarget(w.work.uri, w.displayTitle, w.work.title, w.rating, w.favorite, w.tags, w.cover(), meta)
                                        },
                                    ) { selected = w.work.uri }
                                    .padding(12.dp),
                            ) {
                                WorkCover(w, 54.dp, Radius.control)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(w.displayTitle, fontSize = TextSize.body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(meta, fontSize = TextSize.support, color = Tone.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (w.work.scriptCount > 0) Icon(Icons.Outlined.Bolt, null, tint = Tone.accent, modifier = Modifier.size(16.dp))
                                if (w.favorite) Icon(Icons.Outlined.Favorite, null, tint = Tone.heart, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                    Box(Modifier.width(1.dp).fillMaxHeight().background(Tone.line))
                    // 다른 작품을 고르면 스크롤을 처음부터.
                    key(picked.work.uri) { WorkDetail(picked.work.uri, Modifier.weight(1f).fillMaxHeight()) }
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 140.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = pagePadding(), end = pagePadding(), top = Space.sm, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(Space.md),
                    horizontalArrangement = Arrangement.spacedBy(Space.md),
                ) {
                    items(works, key = { it.work.uri }) { w ->
                        val meta = workMeta(w)
                        CoverCard(
                            cover = w.cover(),
                            title = w.displayTitle,
                            meta = meta,
                            aspect = 1f,
                            placeholder = Icons.Outlined.Headphones,
                            badge = if (w.work.scriptCount > 0) "⚡" else w.work.rjCode,
                            highlight = w.work.scriptCount > 0,
                            favorite = w.favorite,
                            rating = w.rating,
                            onClick = { onOpenWork(w.work.uri) },
                            onLongClick = {
                                target = ItemTarget(w.work.uri, w.displayTitle, w.work.title, w.rating, w.favorite, w.tags, w.cover(), meta)
                            },
                        )
                    }
                }
            }
        }
    }
    val live = target?.let { t ->
        all?.firstOrNull { it.work.uri == t.uri }?.let { w ->
            t.copy(rating = w.rating, favorite = w.favorite, tags = w.tags, title = w.displayTitle)
        } ?: t
    }
    ItemActionsHost(
        target = live,
        allTags = allTags,
        onOpen = {
            target = null
            if (wide) selected = it.uri else onOpenWork(it.uri)
        },
        onDismiss = { target = null },
    )
}

@Composable
private fun workMeta(w: AudioWorkItem): String =
    listOfNotNull(
        stringResource(R.string.voice_tracks, w.work.trackCount),
        w.work.rjCode?.takeIf { w.work.scriptCount > 0 },
    ).joinToString(" · ")

// ───────────────────────── 작품 상세 ─────────────────────────

/** 휴대폰용 상세 화면. 태블릿은 [VoiceScreen] 오른쪽에 같은 내용을 바로 보여준다. */
@Composable
fun VoiceWorkScreen(workUri: String, onBack: () -> Unit) {
    Scaffold(topBar = { PageHeader(stringResource(R.string.nav_voice), onBack = onBack) }) { padding ->
        WorkDetail(workUri, Modifier.fillMaxSize().padding(padding))
    }
}

@Composable
private fun WorkCover(w: AudioWorkItem?, size: Dp, radius: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(radius)).background(Tone.s2).glassEdge(RoundedCornerShape(radius)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.Headphones, null, tint = Tone.text2)
        w?.cover()?.let { AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

/**
 * 작품 상세: 표지 + 재생 버튼 + 트랙 목록(하위 폴더별 묶음).
 * 재생은 미니 플레이어로 시작해 목록을 계속 볼 수 있게 한다.
 */
@Composable
private fun WorkDetail(workUri: String, modifier: Modifier) {
    val repo = Container.libraryRepo
    val w by remember(workUri) { repo.audioWork(workUri) }.collectAsStateWithLifecycle(null)
    val tracks by remember(workUri) { repo.audioTracks(workUri) }.collectAsStateWithLifecycle(emptyList())
    val playback = Container.playback
    val nowItems by playback.items.collectAsStateWithLifecycle()
    val nowIndex by playback.index.collectAsStateWithLifecycle()
    val title = w?.displayTitle.orEmpty()
    val big = usesRail()
    val edge = if (isWide()) 28.dp else Space.lg

    fun play(index: Int?) = playback.playWorkTrack(workUri, title, w?.cover(), index)

    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 130.dp)) {
        item {
            Row(
                Modifier.padding(horizontal = edge, vertical = if (big) 24.dp else Space.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WorkCover(w, if (big) 190.dp else 116.dp, if (big) 20.dp else Radius.card)
                Spacer(Modifier.width(if (big) 28.dp else Space.lg))
                Column(Modifier.weight(1f)) {
                    w?.work?.rjCode?.let { Text(it, fontSize = TextSize.support, color = Tone.text2, fontWeight = FontWeight.SemiBold) }
                    Text(title, fontSize = if (big) TextSize.pageTitle else 18.sp, lineHeight = if (big) 36.sp else 24.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(Space.xs))
                    Text(
                        listOfNotNull(
                            stringResource(R.string.voice_tracks, tracks.size),
                            w?.work?.scriptCount?.takeIf { it > 0 }?.let { stringResource(R.string.voice_scripts, it) },
                        ).joinToString(" · "),
                        fontSize = TextSize.support,
                        color = Tone.text2,
                    )
                    Spacer(Modifier.height(Space.lg))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PrimaryButton(stringResource(R.string.action_play), onClick = { play(null) }, enabled = tracks.isNotEmpty())
                        w?.let { item ->
                            SquareButton(
                                if (item.favorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                                stringResource(R.string.quick_favorite),
                                onClick = { UserData.setFavorite(item.work.uri, !item.favorite) },
                                tint = if (item.favorite) Tone.heart else Tone.text,
                                size = 46.dp,
                            )
                        }
                    }
                }
            }
        }
        var lastSection: String? = null
        tracks.forEachIndexed { i, t ->
            if (t.section != lastSection && (t.section.isNotEmpty() || lastSection != null)) {
                val section = t.section
                item(key = "s-$i") {
                    Text(
                        section.ifEmpty { "/" },
                        fontSize = TextSize.support,
                        fontWeight = FontWeight.SemiBold,
                        color = Tone.text2,
                        modifier = Modifier.padding(start = edge, top = Space.md, bottom = Space.xs),
                    )
                }
            }
            lastSection = t.section
            item(key = t.uri) {
                val playing = nowItems.getOrNull(nowIndex)?.uri == t.uri
                Box(Modifier.padding(horizontal = edge - Space.lg)) { TrackRow(i + 1, t, playing) { play(i) } }
            }
        }
    }
}

@Composable
private fun TrackRow(number: Int, track: AudioTrackEntity, playing: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .listRow(selected = playing, onClick = onClick)
            .padding(horizontal = Space.lg, vertical = 17.dp),
    ) {
        Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
            if (playing) {
                Icon(Icons.Outlined.Equalizer, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            } else {
                Text("$number", fontSize = TextSize.support, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.width(Space.sm))
        Text(
            track.title,
            fontSize = TextSize.body,
            color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (track.transcriptUri != null) {
            Icon(Icons.Outlined.Subtitles, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(Space.xs))
        }
        if (track.funscriptUri != null) {
            Icon(Icons.Outlined.Bolt, null, tint = Tone.accent, modifier = Modifier.size(16.dp))
        }
    }
}
