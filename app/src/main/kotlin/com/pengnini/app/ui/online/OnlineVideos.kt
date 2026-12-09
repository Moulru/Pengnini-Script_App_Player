package com.pengnini.app.ui.online

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Login
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.documentfile.provider.DocumentFile
import coil.compose.AsyncImage
import com.pengnini.app.R
import com.pengnini.app.data.forum.Archives
import com.pengnini.app.data.forum.DeviceVideo
import com.pengnini.app.data.forum.Downloads
import com.pengnini.app.data.forum.Forum
import com.pengnini.app.data.forum.LinkState
import com.pengnini.app.data.forum.Pairing
import com.pengnini.app.data.forum.Resolver
import com.pengnini.app.data.forum.PostParser
import com.pengnini.app.data.forum.ScriptPick
import com.pengnini.app.data.forum.VideoLinks
import com.pengnini.app.ui.comic.FilterPill
import com.pengnini.app.ui.common.CoverCard
import com.pengnini.app.ui.common.PillChip
import com.pengnini.app.ui.common.isWide
import com.pengnini.app.ui.common.pagePadding
import com.pengnini.app.ui.theme.Space
import com.pengnini.app.ui.theme.TextSize
import com.pengnini.app.ui.theme.Tone

/** 폴더가 정해진 뒤 할 일(처음 받을 때 폴더부터 고르게). */
private class Pending(val run: () -> Unit)

/** 영상 탭 > 온라인. 무료 스크립트 글을 훑고, 스크립트·영상을 같은 이름으로 받는다. */
@Composable
fun OnlineVideos(vm: ForumViewModel) {
    val login by vm.login.collectAsStateWithLifecycle()
    val folder by vm.folder.collectAsStateWithLifecycle()
    val detail by vm.detail.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<Pending?>(null) }
    var tagSheet by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.start() }

    // 상세 시트 위에서도 보이도록 알림은 토스트로, 덮어쓰기 확인은 대화상자로.
    val context = androidx.compose.ui.platform.LocalContext.current
    var confirm by remember { mutableStateOf<ForumViewModel.Message?>(null) }
    LaunchedEffect(Unit) {
        vm.messages.collect { m ->
            if (m.retry != null) confirm = m
            else android.widget.Toast.makeText(context, context.getString(m.text, m.arg), android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    confirm?.let { m ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            text = { Text(stringResource(m.text, m.arg)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    m.retry?.invoke()
                }) { Text(stringResource(m.action ?: R.string.dl_overwrite)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            vm.setFolder(uri)
            // 저장이 끝나기 전에 바로 쓰도록 값이 들어올 때까지 기다리지 않고 실행한다.
            pending?.let { p -> pendingAfterFolder = p }
        }
        pending = null
    }
    // 폴더 값이 실제로 바뀐 뒤 미뤄 둔 받기를 실행한다.
    LaunchedEffect(folder) {
        if (folder.isNotEmpty()) {
            pendingAfterFolder?.run?.invoke()
            pendingAfterFolder = null
        }
    }
    fun withFolder(action: () -> Unit) {
        if (folder.isNotEmpty()) action() else {
            pending = Pending(action)
            vm.emit(ForumViewModel.Message(R.string.dl_pick_folder))
            picker.launch(null)
        }
    }

    Column(Modifier.fillMaxSize()) {
    // 통신망 차단 안내(아주 작게).
    Text(
        stringResource(R.string.online_block_tip),
        fontSize = TextSize.caption,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth().padding(horizontal = pagePadding(), vertical = 2.dp),
    )
    Box(Modifier.weight(1f)) {
    when (val l = login) {
        ForumViewModel.Login.Checking -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        ForumViewModel.Login.Error -> Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Outlined.CloudOff, null, tint = Tone.text2, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(Space.md))
            Text(stringResource(R.string.online_error), color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { vm.checkLogin() }) { Text(stringResource(R.string.action_retry)) }
        }
        ForumViewModel.Login.Out -> Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Outlined.Login, null, tint = Tone.text2, modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(Space.lg))
            Text(stringResource(R.string.online_login_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.online_login_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Space.lg))
            FilledTonalButton(onClick = {
                // 닫힐 때(로그인 쿠키가 생겨 저절로 닫히거나 사용자가 닫거나) 로그인 상태를 다시 본다.
                Browser.open(Browser.Request(url = Forum.BASE + "/login", login = true, onClose = { vm.onLoggedIn() }))
            }) { Text(stringResource(R.string.online_login)) }
            Spacer(Modifier.height(Space.sm))
            // 패스키·보안 키 2단계 인증은 앱 안 웹 화면에서 안 된다 — Chrome에서 승인하는 방식.
            OutlinedButton(onClick = { vm.startKeyLogin() }) { Text(stringResource(R.string.online_key_login)) }
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.online_key_login_tip),
                fontSize = TextSize.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        is ForumViewModel.Login.In -> TopicList(vm, onTags = { tagSheet = true; vm.loadTags() })
    }
    }
    }

    KeyLoginDialog(vm)

    /** 웹 화면에서 찾기: 찾은 파일은 [base] 이름으로 받는다. */
    fun find(url: String, topic: Forum.Topic, base: String) {
        Browser.open(
            Browser.Request(
                url = url,
                onVideo = { m -> withFolder { vm.saveMedia(topic.id, topic.title, base, m) } },
                onScript = { m -> withFolder { vm.saveMediaScript(topic.id, topic.title, base, m) } },
            ),
        )
    }

    detail?.let { d ->
        TopicScreen(
            vm = vm,
            state = d,
            onScript = { base, files -> withFolder { vm.saveScript(d.topic.id, base, files) } },
            onMedia = { base, m -> withFolder { vm.saveMedia(d.topic.id, d.topic.title, base, m) } },
            onFind = { base, url -> find(url, d.topic, base) },
            onOpenPost = { base -> find(Forum.topicUrl(d.topic), d.topic, base) },
            onBack = { vm.closeDetail() },
        )
    }

    if (tagSheet) TagSheet(vm, onDismiss = { tagSheet = false })
}

/** 폴더 고르기 결과를 기다리는 동안 들고 있는 일(구성 변경에도 살아남도록 화면 밖에 둔다). */
private var pendingAfterFolder: Pending? = null

@Composable
private fun TopicList(vm: ForumViewModel, onTags: () -> Unit) {
    val state by vm.list.collectAsStateWithLifecycle()
    val sort by vm.sort.collectAsStateWithLifecycle()
    val include by vm.include.collectAsStateWithLifecycle()
    val exclude by vm.exclude.collectAsStateWithLifecycle()
    val query by vm.query.collectAsStateWithLifecycle()
    val done by vm.doneTopics.collectAsStateWithLifecycle()
    var sortMenu by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = pagePadding(), vertical = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                PillChip(stringResource(sortLabel(sort)), true, { sortMenu = true }, icon = Icons.Outlined.Sort)
                DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                    Forum.Sort.entries.forEach { s ->
                        DropdownMenuItem(
                            text = { Text(stringResource(sortLabel(s)), fontWeight = if (s == sort) FontWeight.Bold else FontWeight.Normal) },
                            onClick = {
                                sortMenu = false
                                vm.setSort(s)
                            },
                        )
                    }
                }
            }
            val n = include.size + exclude.size
            PillChip(
                if (n > 0) stringResource(R.string.online_tags_n, n) else stringResource(R.string.online_tags),
                n > 0,
                onTags,
                icon = Icons.Outlined.Sell,
            )
            if (query.isNotEmpty()) {
                InputChip(
                    selected = true,
                    onClick = { vm.submitQuery("") },
                    label = { Text(query, maxLines = 1) },
                    trailingIcon = { Icon(Icons.Outlined.Close, null, Modifier.size(16.dp)) },
                )
            }
            include.forEach { t ->
                InputChip(
                    selected = true,
                    onClick = { vm.removeTag(t) },
                    label = { Text(t, maxLines = 1) },
                    trailingIcon = { Icon(Icons.Outlined.Close, null, Modifier.size(16.dp)) },
                )
            }
            exclude.forEach { t ->
                InputChip(
                    selected = false,
                    onClick = { vm.removeTag(t) },
                    label = { Text("−$t", maxLines = 1) },
                    trailingIcon = { Icon(Icons.Outlined.Close, null, Modifier.size(16.dp)) },
                )
            }
        }

        val grid = rememberLazyGridState()
        val nearEnd by remember {
            derivedStateOf {
                val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                last >= grid.layoutInfo.totalItemsCount - 6
            }
        }
        // 한 쪽이 모두 걸러져 새 항목이 없어도 다음 쪽을 이어 부르도록 쪽 번호도 지켜본다.
        LaunchedEffect(nearEnd, state.items.size, state.page) { if (nearEnd && state.items.isNotEmpty()) vm.loadMore() }
        LazyVerticalGrid(
            state = grid,
            columns = GridCells.Adaptive(minSize = if (isWide()) 220.dp else 160.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = pagePadding(), end = pagePadding(), top = Space.sm, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(if (isWide()) 24.dp else Space.lg),
            horizontalArrangement = Arrangement.spacedBy(if (isWide()) 18.dp else Space.md),
        ) {
            items(state.items, key = { it.id }) { t ->
                CoverCard(
                    cover = t.image,
                    title = t.title,
                    meta = metaOf(t),
                    aspect = 16f / 9f,
                    placeholder = Icons.Outlined.Movie,
                    badge = if (t.id in done) stringResource(R.string.online_got) else null,
                    onClick = { vm.open(t) },
                    onLongClick = { vm.open(t) },
                )
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                when {
                    state.noCategory -> Text(
                        stringResource(R.string.online_no_category),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(Space.xl),
                    )
                    state.error -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(Space.xl),
                    ) {
                        Icon(Icons.Outlined.CloudOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(Space.sm))
                        Text(stringResource(R.string.online_error), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = TextSize.support)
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
            }
        }
    }
}

@Composable
private fun metaOf(t: Forum.Topic): String = stringResource(R.string.online_meta, count(t.likes), count(t.views))

private fun count(n: Int): String = when {
    n >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000f)
    n >= 1_000 -> String.format(java.util.Locale.US, "%.1fk", n / 1_000f)
    else -> n.toString()
}

private fun sortLabel(s: Forum.Sort) = when (s) {
    Forum.Sort.LATEST -> R.string.online_sort_activity
    Forum.Sort.CREATED -> R.string.online_sort_new
    Forum.Sort.LIKES -> R.string.online_sort_likes
    Forum.Sort.VIEWS -> R.string.online_sort_views
    Forum.Sort.TOP -> R.string.online_sort_top
}

/**
 * 글 상세: 목록 위에 화면 하나로 열린다(왼쪽 위 뒤로, 시스템 뒤로도 목록으로).
 * 스크립트는 '스크립트' 칸에, 영상은 '영상' 칸에 모아 두고 줄마다 받기 버튼 하나.
 * 저장 이름은 영상과 스크립트가 함께 재생되도록 글 제목(여러 편이면 이름이 비슷한 것끼리)에 맞춰 자동으로 정한다.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopicScreen(
    vm: ForumViewModel,
    state: ForumViewModel.DetailState,
    onScript: (String, List<Forum.FileLink>) -> Unit,
    onMedia: (String, Resolver.Media) -> Unit,
    onFind: (String, String) -> Unit,
    onOpenPost: (String) -> Unit,
    onBack: () -> Unit,
) {
    androidx.activity.compose.BackHandler(onBack = onBack)
    val include by vm.include.collectAsStateWithLifecycle()
    val exclude by vm.exclude.collectAsStateWithLifecycle()
    val tasks by Downloads.tasks.collectAsStateWithLifecycle()
    val folder by vm.folder.collectAsStateWithLifecycle()
    val t = state.topic
    var nameEdit by remember(t.id) { mutableStateOf<String?>(null) }
    // 폴더에 이미 있는 파일('받음' 표시). 글을 열 때·폴더를 바꿀 때·받기가 끝날 때마다 다시 본다.
    val saved by vm.savedNames.collectAsStateWithLifecycle()
    val doneCount = tasks.count { it.state == Downloads.State.DONE }
    LaunchedEffect(t.id, folder, doneCount) { vm.refreshSaved() }
    val d = state.data
    val entries = remember(d, state.links) { if (d == null) emptyList() else Pairing.build(t.title, d, state.links) }
    val single = entries.size <= 1
    // 저장 이름 칸: 영상·스크립트·웹 화면에서 받는 파일 모두 이 이름으로(같은 이름이라 자동으로 짝지어진다).
    // 여러 편이면 적은 이름 뒤에 편마다 다른 부분(자동 이름의 공통 앞부분을 뺀 나머지)을 붙인다.
    val common = remember(entries) { if (single) "" else commonStem(entries.map { it.base }) }
    val typed = nameEdit?.let(Downloads::baseFromInput)
    fun baseOf(e: Pairing.Entry): String = when {
        typed == null -> e.base
        single -> typed
        else -> Downloads.safeName("$typed ${e.base.removePrefix(common).trim()}")
    }
    val postBase = entries.firstOrNull()?.let(::baseOf) ?: typed ?: Downloads.safeName(t.title)

    androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            // 위 막대: 뒤로 · 제목 · 웹에서 글 보기
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back))
                }
                Text(
                    t.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onOpenPost(postBase) }) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.online_open_post))
                }
            }
            HorizontalDivider(color = Tone.s1)
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier
                        .widthIn(max = 840.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = Space.md),
                    verticalArrangement = Arrangement.spacedBy(Space.md),
                ) {
                    TopicHeader(vm, state, include, exclude, onBack)
                    when {
                        state.loading -> Box(Modifier.fillMaxWidth().padding(Space.lg), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(28.dp))
                        }
                        state.error || d == null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.online_error), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { vm.open(t) }) { Text(stringResource(R.string.action_retry)) }
                        }
                        else -> {
                            OutlinedTextField(
                                value = nameEdit ?: if (single) {
                                    entries.firstOrNull()?.base ?: Downloads.safeName(t.title)
                                } else {
                                    common.ifEmpty { Downloads.safeName(t.title) }
                                },
                                onValueChange = { nameEdit = it },
                                label = { Text(stringResource(R.string.online_save_name)) },
                                supportingText = {
                                    Text(
                                        if (single) stringResource(R.string.online_save_name_tip)
                                        else stringResource(R.string.online_names_auto, entries.size),
                                    )
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            // ---- 스크립트 ----
                            val scripts = entries.flatMap { e -> e.scripts.mapIndexed { i, f -> Triple(e, f, i) } }
                                .distinctBy { it.second.url + "|" + baseOf(it.first) }
                            SectionTitle(Icons.Outlined.Description, stringResource(R.string.online_section_scripts), scripts.size)
                            if (scripts.isEmpty()) {
                                Note(stringResource(R.string.online_no_script))
                            } else {
                                FileGroup {
                                    scripts.forEachIndexed { n, (e, f, i) ->
                                        if (n > 0) HorizontalDivider(color = Tone.s2)
                                        // 보조 축 파일은 파일 이름에 축 이름을 붙여야 기본 스크립트를 덮지 않는다.
                                        val axis = ScriptPick.axisOf(f.name).takeIf { ScriptPick.isSideAxis(f.name) }
                                        val save = baseOf(e) + (axis?.let { ".$it" } ?: "")
                                        val got = "$save.funscript".lowercase() in saved
                                        FileRow(
                                            icon = Icons.Outlined.Description,
                                            title = f.name,
                                            sub = listOfNotNull(
                                                stringResource(R.string.online_script_default).takeIf { i == 0 && axis == null && e.scripts.size > 1 },
                                                stringResource(R.string.online_script_side).takeIf { axis != null },
                                                f.size.takeIf { it > 0 }?.let(::sizeText),
                                                stringResource(R.string.online_save_as, "$save.funscript").takeIf { !single || axis != null },
                                            ).joinToString(" · "),
                                        ) {
                                            GetButton(got) { onScript(save, listOf(f)) }
                                        }
                                    }
                                }
                            }

                            // ---- 영상 ----
                            val videos = entries.flatMap { e -> e.videos.map { e to it } }.distinctBy { it.second.key }
                            val resolving = state.links.values.count { it is LinkState.Resolving }
                            SectionTitle(Icons.Outlined.Movie, stringResource(R.string.online_section_videos), videos.size)
                            if (resolving > 0) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Note(stringResource(R.string.online_resolving, resolving))
                                }
                            }
                            if (videos.isEmpty()) {
                                Note(stringResource(R.string.online_no_video))
                            } else {
                                val manyHosts = videos.map { (_, o) -> o.media?.host ?: PostParser.hostOf(o.link.url) }.distinct().size > 1
                                FileGroup {
                                    videos.forEachIndexed { n, (e, o) ->
                                        if (n > 0) HorizontalDivider(color = Tone.s2)
                                        val base = baseOf(e)
                                        // 같은 링크에서 나온 여러 해상도 줄이 한 작업을 같이 보여 주지 않게, 받은 주소·해상도까지 맞춘다.
                                        val task = tasks.lastOrNull { it.folder == folder && it.base == base && taskOf(it, o) }
                                        val baseHasTask = videos.any { (e2, o2) ->
                                            baseOf(e2) == base && tasks.any { tk -> tk.folder == folder && tk.base == base && taskOf(tk, o2) }
                                        }
                                        // 받은 기록이 없어도 같은 이름 영상이 이미 폴더에 있으면 '받음'.
                                        val got = task?.state == Downloads.State.DONE || (!baseHasTask && hasVideo(saved, base))
                                        VideoRow(
                                            option = o,
                                            saveAs = base.takeIf { !single },
                                            withHost = manyHosts,
                                            task = task,
                                            got = got,
                                            onGet = { m -> onMedia(base, m) },
                                            onFind = { onFind(base, o.link.url) },
                                            onRetry = { vm.retryLink(o.link.url) },
                                        )
                                    }
                                }
                            }
                            TextButton(onClick = { onOpenPost(postBase) }) {
                                Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.online_open_post))
                            }

                            if (d.excerpt.isNotBlank()) {
                                Text(stringResource(R.string.online_section_body), fontWeight = FontWeight.Bold, fontSize = TextSize.body)
                                Text(
                                    d.excerpt,
                                    fontSize = TextSize.support,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 20,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    // 아래 메뉴·미니 플레이어에 가리지 않게.
                    Spacer(Modifier.height(120.dp))
                }
            }
        }
    }
}

/** 그림·제목·정보·태그. 가로 화면에선 그림을 옆에 작게. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopicHeader(
    vm: ForumViewModel,
    state: ForumViewModel.DetailState,
    include: List<String>,
    exclude: List<String>,
    onBack: () -> Unit,
) {
    val t = state.topic
    val img = state.data?.image ?: t.image
    val meta = listOf(metaOf(t), t.created.take(10)).filter { it.isNotBlank() }.joinToString(" · ")
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    @Composable
    fun Image(modifier: Modifier) {
        AsyncImage(
            model = img,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Tone.s1),
        )
    }
    if (img != null && wide) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Image(Modifier.width(240.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(t.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(meta, fontSize = TextSize.support, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    } else {
        if (img != null) Image(Modifier.fillMaxWidth())
        Text(t.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(meta, fontSize = TextSize.support, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (t.tags.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            t.tags.forEach { tag ->
                FilterPill(
                    text = if (tag in exclude) "−$tag" else tag,
                    selected = tag in include,
                    struck = tag in exclude,
                    onClick = {
                        vm.includeOnly(tag)
                        onBack()
                    },
                    onLongClick = { vm.excludeTag(tag) },
                )
            }
        }
        Text(stringResource(R.string.online_tag_tip), fontSize = TextSize.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SectionTitle(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, count: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = Space.sm)) {
        Icon(icon, null, Modifier.size(20.dp), tint = Tone.accent)
        Spacer(Modifier.width(8.dp))
        Text(text, fontWeight = FontWeight.Bold, fontSize = TextSize.body)
        if (count > 0) {
            Spacer(Modifier.width(6.dp))
            Text("$count", fontSize = TextSize.support, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FileGroup(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Tone.s1),
    ) { content() }
}

/** 파일 한 줄: 아이콘 · 이름 · 설명 · 오른쪽 버튼. */
@Composable
private fun FileRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    sub: String?,
    below: (@Composable () -> Unit)? = null,
    action: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = TextSize.support, fontWeight = FontWeight.Medium)
                if (!sub.isNullOrBlank()) {
                    Text(sub, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = TextSize.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.width(8.dp))
            action()
        }
        below?.invoke()
    }
}

/** 영상 한 줄. 상태에 따라 오른쪽 버튼이 바뀐다: 받기 / 확인 중 / 웹에서 찾기(+다시 시도). */
@Composable
private fun VideoRow(
    option: Pairing.Option,
    saveAs: String?,
    withHost: Boolean,
    task: Downloads.Task?,
    got: Boolean,
    onGet: (Resolver.Media) -> Unit,
    onFind: () -> Unit,
    onRetry: () -> Unit,
) {
    val m = option.media
    val host = m?.host ?: PostParser.hostOf(option.link.url)
    val title = m?.name?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: option.link.label.ifBlank { host }
    val tooBig = remember(m?.quality) { (m?.quality ?: 0) > 0 && DeviceVideo.tooBig(m!!.quality) }
    val sub = listOfNotNull(
        m?.quality?.takeIf { it > 0 }?.let { "${it}p" },
        m?.size?.takeIf { it > 0 }?.let(::sizeText),
        host.takeIf { withHost || m == null || m.quality <= 0 },
        when (option.status) {
            Pairing.Status.RESOLVING -> stringResource(R.string.online_finding)
            Pairing.Status.BROWSER -> stringResource(R.string.online_need_web)
            Pairing.Status.PAID -> stringResource(R.string.online_paid)
            Pairing.Status.FAILED -> option.error ?: stringResource(R.string.online_not_found)
            Pairing.Status.READY -> null
        },
        stringResource(R.string.online_archive_note).takeIf { m?.kind == Resolver.Kind.ARCHIVE },
        saveAs?.let { stringResource(R.string.online_save_as, it) },
        // 기기 디코더 한계를 넘는 해상도(8K VR 등)는 받기 전에 알린다.
        stringResource(R.string.online_too_big).takeIf { tooBig },
    ).joinToString(" · ")
    FileRow(
        icon = Icons.Outlined.Movie,
        title = title,
        sub = sub,
        below = task?.let { tk ->
            {
                Column(Modifier.padding(start = 32.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (tk.state == Downloads.State.RUNNING || tk.state == Downloads.State.PAUSED) {
                        if (tk.total > 0) {
                            LinearProgressIndicator(progress = { (tk.done.toFloat() / tk.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        } else if (tk.state == Downloads.State.RUNNING) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                    Text(
                        stateText(tk),
                        fontSize = TextSize.caption,
                        color = when (tk.state) {
                            Downloads.State.FAILED -> MaterialTheme.colorScheme.error
                            Downloads.State.DONE -> Tone.accent
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
    ) {
        when (option.status) {
            Pairing.Status.READY -> GetButton(got) { m?.let(onGet) }
            Pairing.Status.RESOLVING -> CircularProgressIndicator(Modifier.padding(horizontal = 16.dp).size(20.dp), strokeWidth = 2.dp)
            Pairing.Status.FAILED -> Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onRetry) { Icon(Icons.Outlined.Refresh, stringResource(R.string.action_retry)) }
                OutlinedButton(onClick = onFind, contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Text(stringResource(R.string.online_find_web), maxLines = 1)
                }
            }
            Pairing.Status.BROWSER, Pairing.Status.PAID -> OutlinedButton(onClick = onFind, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text(stringResource(R.string.online_find_web), maxLines = 1)
            }
        }
    }
}

/** 받기 버튼. 이미 받았으면 체크 표시 '받음'(눌러서 다시 받을 수 있다 — 덮어쓸지 묻는다). */
@Composable
private fun GetButton(got: Boolean, onClick: () -> Unit) {
    if (got) {
        OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Icon(Icons.Outlined.Check, null, Modifier.size(16.dp), tint = Tone.accent)
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.online_got), maxLines = 1, color = Tone.accent)
        }
    } else {
        FilledTonalButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Icon(Icons.Outlined.Download, null, Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(stringResource(R.string.online_download), maxLines = 1)
        }
    }
}

/** 받기 작업이 이 영상 줄의 것인지. 같은 링크의 다른 해상도와 섞이지 않게 주소나 해상도·파일 이름까지 본다. */
private fun taskOf(t: Downloads.Task, o: Pairing.Option): Boolean {
    val m = o.media ?: return t.source == o.link.url
    if (t.url == m.url) return true
    return t.source == o.link.url && t.quality == m.quality && t.hint == m.name.ifEmpty { null }
}

/** 폴더에 [base] 이름의 영상 파일이 있는지([names]는 소문자). */
private fun hasVideo(names: Set<String>, base: String): Boolean {
    val b = base.lowercase()
    return PostParser.VIDEO_EXT.any { "$b.$it" in names }
}

@Composable
private fun Note(text: String) {
    Text(text, fontSize = TextSize.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TagSheet(vm: ForumViewModel, onDismiss: () -> Unit) {
    val tags by vm.tags.collectAsStateWithLifecycle()
    val include by vm.include.collectAsStateWithLifecycle()
    val exclude by vm.exclude.collectAsStateWithLifecycle()
    var filter by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.online_tags), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (include.isNotEmpty() || exclude.isNotEmpty()) TextButton(onClick = { vm.clearTags() }) { Text(stringResource(R.string.online_tags_clear)) }
            }
            Text(stringResource(R.string.online_tags_tip), fontSize = TextSize.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                placeholder = { Text(stringResource(R.string.online_tags_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            val list = tags
            if (list == null) {
                Box(Modifier.fillMaxWidth().padding(Space.xl), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
            } else {
                val q = filter.trim().lowercase()
                val chosen = (include + exclude).toSet()
                val shown = list.filter { q.isEmpty() || it.name.lowercase().contains(q) }
                    .sortedBy { if (it.name in chosen) 0 else 1 }
                    .take(300)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Space.xs),
                    verticalArrangement = Arrangement.spacedBy(Space.xs),
                    modifier = Modifier.weight(1f, fill = false).heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                ) {
                    shown.forEach { t ->
                        val inc = t.name in include
                        val exc = t.name in exclude
                        FilterPill(
                            text = (if (exc) "−" else "") + t.name + if (t.count > 0) "  ${t.count}" else "",
                            selected = inc,
                            struck = exc,
                            onClick = { vm.cycleTag(t.name) },
                            onLongClick = { if (exc) vm.removeTag(t.name) else vm.excludeTag(t.name) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(Space.lg))
        }
    }
}

/** 받기 목록: 진행 중·멈춤·실패·완료. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsSheet(vm: ForumViewModel, onDismiss: () -> Unit) {
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.dl_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (tasks.any { it.state == Downloads.State.DONE }) {
                    TextButton(onClick = { Downloads.clearFinished() }) { Text(stringResource(R.string.dl_clear_done)) }
                }
            }
            if (tasks.isEmpty()) {
                Text(
                    stringResource(R.string.dl_empty),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = Space.xl),
                )
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 560.dp)) {
                items(tasks, key = { it.id }) { t ->
                    Column(Modifier.fillMaxWidth().padding(vertical = Space.sm)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(t.fileName ?: t.base, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = TextSize.support)
                                Text(
                                    stateText(t),
                                    fontSize = TextSize.caption,
                                    color = if (t.state == Downloads.State.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            when (t.state) {
                                Downloads.State.RUNNING, Downloads.State.QUEUED -> IconButton(onClick = { Downloads.pause(t.id) }) {
                                    Icon(Icons.Outlined.Pause, stringResource(R.string.dl_pause))
                                }
                                Downloads.State.PAUSED, Downloads.State.FAILED -> IconButton(onClick = { Downloads.resume(t.id) }) {
                                    Icon(Icons.Outlined.PlayArrow, stringResource(R.string.dl_resume))
                                }
                                Downloads.State.DONE -> Unit
                            }
                            IconButton(onClick = { Downloads.remove(t.id) }) { Icon(Icons.Outlined.Delete, stringResource(R.string.dl_remove)) }
                        }
                        if (t.state == Downloads.State.RUNNING || t.state == Downloads.State.PAUSED) {
                            if (t.total > 0) {
                                LinearProgressIndicator(progress = { (t.done.toFloat() / t.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                            } else if (t.state == Downloads.State.RUNNING) {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
            Spacer(Modifier.height(Space.lg))
        }
    }
}

@Composable
private fun stateText(t: Downloads.Task): String {
    fun mb(b: Long) = String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)
    val size = if (t.total > 0) "${mb(t.done)} / ${mb(t.total)}" else if (t.done > 0) mb(t.done) else ""
    return when (t.state) {
        Downloads.State.QUEUED -> stringResource(R.string.dl_state_queued)
        Downloads.State.RUNNING -> if (t.extracting) {
            listOf(stringResource(R.string.dl_state_extracting), size).filter { it.isNotEmpty() }.joinToString(" · ")
        } else {
            // 속도와 남은 시간(전체 크기를 알 때만).
            val rate = if (t.speed > 0) {
                val left = if (t.total > t.done) (t.total - t.done) / t.speed else -1
                if (left >= 0) stringResource(R.string.dl_speed_eta, mb(t.speed), clock(left)) else "${mb(t.speed)}/s"
            } else ""
            listOf(stringResource(R.string.dl_state_running), size, rate).filter { it.isNotEmpty() }.joinToString(" · ")
        }
        Downloads.State.PAUSED -> listOf(stringResource(R.string.dl_state_paused), size).filter { it.isNotEmpty() }.joinToString(" · ")
        Downloads.State.DONE -> stringResource(R.string.dl_state_done)
        Downloads.State.FAILED -> errorText(t.error)
    }
}

/** 받기 오류를 알아듣기 쉬운 말로. 모르는 오류는 그대로 보여 준다. */
@Composable
private fun errorText(e: String?): String {
    val code = e?.removePrefix("HTTP ")?.toIntOrNull()
    return when {
        e == Downloads.ERR_NOT_VIDEO -> stringResource(R.string.dl_not_video)
        e == Downloads.ERR_FOLDER -> stringResource(R.string.dl_err_folder)
        e == Downloads.ERR_NETWORK -> stringResource(R.string.dl_err_network)
        e == Archives.ERR_FORMAT -> stringResource(R.string.dl_err_archive_format)
        e == Archives.ERR_PASSWORD -> stringResource(R.string.dl_err_archive_password)
        e == Archives.ERR_EMPTY -> stringResource(R.string.dl_err_archive_empty)
        e == Archives.ERR_MEMORY -> stringResource(R.string.dl_err_archive_memory)
        code in setOf(401, 403, 404, 410, 498) -> stringResource(R.string.dl_err_expired, code!!)
        code in setOf(429, 509) -> stringResource(R.string.dl_err_limit)
        else -> stringResource(R.string.dl_state_failed, e.orEmpty())
    }
}

private fun clock(sec: Long): String {
    val h = sec / 3600
    val m = sec % 3600 / 60
    val s = sec % 60
    return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s) else String.format(java.util.Locale.US, "%d:%02d", m, s)
}

/** Chrome으로 로그인: 코드를 보여 주고, Chrome에서 승인될 때까지 기다린다. */
@Composable
private fun KeyLoginDialog(vm: ForumViewModel) {
    val st by vm.keyLogin.collectAsStateWithLifecycle()
    if (st == ForumViewModel.KeyLogin.Idle) return
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    fun openBrowser(url: String, code: String) {
        // 승인 화면에서 코드를 넣으라고 하면 바로 붙여 넣을 수 있게 복사해 둔다.
        clipboard.setText(androidx.compose.ui.text.AnnotatedString(code))
        runCatching {
            context.startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url))
                    .addCategory(android.content.Intent.CATEGORY_BROWSABLE)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { vm.emit(ForumViewModel.Message(R.string.online_key_no_browser)) }
    }
    val waiting = st as? ForumViewModel.KeyLogin.Waiting
    // 코드를 받으면 한 번 자동으로 브라우저를 연다.
    LaunchedEffect(waiting?.code) { waiting?.let { openBrowser(it.url, it.code) } }
    AlertDialog(
        onDismissRequest = {},
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.online_key_login)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                if (waiting == null) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) }
                } else {
                    Text(stringResource(R.string.online_key_steps))
                    Text(
                        waiting.code,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.online_key_waiting), fontSize = TextSize.support, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = {
            if (waiting != null) {
                TextButton(onClick = { openBrowser(waiting.url, waiting.code) }) { Text(stringResource(R.string.online_key_open)) }
            }
        },
        dismissButton = { TextButton(onClick = { vm.cancelKeyLogin() }) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** 계정·받을 폴더. */
@Composable
fun OnlineAccountDialog(vm: ForumViewModel, onDismiss: () -> Unit) {
    val login by vm.login.collectAsStateWithLifecycle()
    val folder by vm.folder.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    val folderName = remember(folder) {
        if (folder.isEmpty()) null else runCatching { DocumentFile.fromTreeUri(context, Uri.parse(folder))?.name }.getOrNull() ?: folder
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) vm.setFolder(uri)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_ok)) } },
        title = { Text(stringResource(R.string.online_account)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Text(
                    when (val l = login) {
                        is ForumViewModel.Login.In -> stringResource(R.string.online_logged_in_as, l.name)
                        else -> stringResource(R.string.online_logged_out)
                    },
                )
                if (login is ForumViewModel.Login.In) {
                    OutlinedButton(onClick = { vm.logout(); onDismiss() }) {
                        Icon(Icons.AutoMirrored.Outlined.Logout, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.online_logout))
                    }
                }
                HorizontalDivider()
                Text(stringResource(R.string.online_folder), fontWeight = FontWeight.Bold)
                Text(
                    folderName ?: stringResource(R.string.online_folder_none),
                    fontSize = TextSize.support,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.clickable { picker.launch(null) },
                )
                OutlinedButton(onClick = { picker.launch(null) }) {
                    Icon(Icons.Outlined.Folder, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.online_folder_change))
                }
                Text(stringResource(R.string.online_folder_tip), fontSize = TextSize.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}

/**
 * 여러 이름의 공통 앞부분(단어 경계까지). 'Title 1'·'Title 10'이면 'Title'.
 * 편마다 다른 부분을 남기려고 쓴다.
 */
private fun commonStem(names: List<String>): String {
    if (names.size < 2) return ""
    var n = names.minOf { it.length }
    for (s in names) n = minOf(n, names[0].commonPrefixWith(s).length)
    val seps = " _-.()[]"
    // 단어 한가운데서 자르지 않는다: 모든 이름이 그 자리에서 끝나거나 구분자가 오지 않으면 앞 구분자까지 물린다.
    val clean = names.all { it.length == n || it[n] in seps }
    if (!clean) n = names[0].lastIndexOfAny(seps.toCharArray(), n - 1).coerceAtLeast(0)
    return names[0].take(n).trimEnd { it in seps }
}
