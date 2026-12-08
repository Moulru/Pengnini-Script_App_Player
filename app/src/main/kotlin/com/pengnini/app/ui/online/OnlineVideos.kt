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

    KeyLoginDialog(vm)

    /** 웹 화면에서 찾기: 찾은 파일은 [base] 이름으로 받는다. */
    fun find(url: String, topic: Forum.Topic, base: String) {
        Browser.open(
            Browser.Request(
                url = url,
                onVideo = { m -> withFolder { vm.saveMedia(topic.id, topic.title, base, m) } },
                onScript = { m -> withFolder { vm.saveMediaScript(topic.id, base, m) } },
            ),
        )
    }

    detail?.let { d ->
        DetailSheet(
            vm = vm,
            state = d,
            onScript = { base, files -> withFolder { vm.saveScript(d.topic.id, base, files) } },
            onMedia = { base, m -> withFolder { vm.saveMedia(d.topic.id, d.topic.title, base, m) } },
            onFind = { base, url -> find(url, d.topic, base) },
            onAll = { picks, needBrowser, finding -> withFolder { vm.downloadAll(d.topic.id, d.topic.title, picks, needBrowser, finding) } },
            onOpenPost = { base -> find(Forum.topicUrl(d.topic), d.topic, base) },
            onDismiss = { vm.closeDetail() },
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun DetailSheet(
    vm: ForumViewModel,
    state: ForumViewModel.DetailState,
    onScript: (String, List<Forum.FileLink>) -> Unit,
    onMedia: (String, Resolver.Media) -> Unit,
    onFind: (String, String) -> Unit,
    onAll: (List<ForumViewModel.Pick>, Int, Int) -> Unit,
    onOpenPost: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val include by vm.include.collectAsStateWithLifecycle()
    val exclude by vm.exclude.collectAsStateWithLifecycle()
    val t = state.topic
    // 항목별로 사용자가 바꾼 이름·고른 스크립트·고른 영상(항목 키 → 값).
    val names = remember(t.id) { mutableStateMapOf<String, String>() }
    val pickedScript = remember(t.id) { mutableStateMapOf<String, Int>() }
    val pickedVideo = remember(t.id) { mutableStateMapOf<String, String>() }
    var manual by remember(t.id) { mutableStateOf(false) }
    val tasks by Downloads.tasks.collectAsStateWithLifecycle()
    val folder by vm.folder.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            val img = state.data?.image ?: t.image
            val meta = listOf(metaOf(t), t.created.take(10)).filter { it.isNotBlank() }.joinToString(" · ")
            // 가로 화면에선 16:9 그림이 화면을 다 덮어 받기 버튼이 한참 아래로 밀렸다 — 그림을 옆에 작게 둔다.
            val wide = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
            if (wide && img != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                    AsyncImage(
                        model = img,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.width(220.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Tone.s1),
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text(t.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(meta, fontSize = TextSize.support, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                if (img != null) {
                    AsyncImage(
                        model = img,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Tone.s1),
                    )
                }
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
                                onDismiss()
                            },
                            onLongClick = { vm.excludeTag(tag) },
                        )
                    }
                }
                Text(stringResource(R.string.online_tag_tip), fontSize = TextSize.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            when {
                state.loading -> Box(Modifier.fillMaxWidth().padding(Space.lg), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                }
                state.error || state.data == null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.online_error), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { vm.open(t) }) { Text(stringResource(R.string.action_retry)) }
                }
                else -> {
                    val d = state.data
                    val entries = remember(d, state.links) { Pairing.build(t.title, d, state.links) }
                    val resolving = state.links.values.count { it is LinkState.Resolving }
                    fun nameOf(e: Pairing.Entry) = Downloads.safeName(names[e.key] ?: e.base)
                    fun scriptsOf(e: Pairing.Entry): List<Forum.FileLink> {
                        val i = pickedScript[e.key] ?: 0
                        // 기본(첫 번째)을 고른 채면 나머지도 순서대로 시도한다(첫 파일이 깨졌을 때).
                        return if (i == 0) e.scripts else listOfNotNull(e.scripts.getOrNull(i))
                    }
                    fun videoOf(e: Pairing.Entry) = e.videos.firstOrNull { it.key == pickedVideo[e.key] } ?: e.videos.firstOrNull()

                    if (resolving > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Note(stringResource(R.string.online_resolving, resolving))
                        }
                    }
                    if (entries.size > 1) {
                        // 실제로 일어날 일과 같은 숫자로: 바로 받을 영상, 저장할 스크립트, 웹에서 찾아야 할 영상, 아직 찾는 중.
                        // (전엔 '항목 수 · 바로 받기'만 보여서, 스크립트만 있는 항목이나 찾는 중인 영상이 어디로 가는지 알 수 없었다.)
                        val ready = entries.count { videoOf(it)?.status == Pairing.Status.READY }
                        val scriptN = entries.count { it.scripts.isNotEmpty() }
                        val finding = entries.count { videoOf(it)?.status == Pairing.Status.RESOLVING }
                        val web = entries.count { e -> videoOf(e)?.status.let { it != null && it != Pairing.Status.READY && it != Pairing.Status.RESOLVING } }
                        Text(
                            stringResource(R.string.online_split_n, entries.size),
                            fontSize = TextSize.support,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FilledTonalButton(
                            onClick = {
                                val picks = entries.map { e ->
                                    ForumViewModel.Pick(nameOf(e), scriptsOf(e), videoOf(e)?.takeIf { it.status == Pairing.Status.READY }?.media)
                                }
                                onAll(picks, web, finding)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Outlined.Download, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                buildString {
                                    append(stringResource(R.string.online_get_all, ready, scriptN))
                                    if (web > 0) append(" · ").append(stringResource(R.string.online_get_all_web, web))
                                    if (finding > 0) append(" · ").append(stringResource(R.string.online_get_all_finding, finding))
                                },
                                maxLines = 2,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    }
                    entries.forEach { e ->
                        EntryCard(
                            entry = e,
                            single = entries.size == 1,
                            name = names[e.key] ?: e.base,
                            onName = { names[e.key] = it },
                            scriptIndex = pickedScript[e.key] ?: 0,
                            onScriptIndex = { pickedScript[e.key] = it },
                            video = videoOf(e),
                            onVideo = { pickedVideo[e.key] = it.key },
                            onGetScript = { onScript(nameOf(e), scriptsOf(e)) },
                            onGetVideo = { o ->
                                when {
                                    o.status == Pairing.Status.READY && o.media != null -> onMedia(nameOf(e), o.media)
                                    o.status == Pairing.Status.FAILED -> vm.retryLink(o.link.url)
                                    else -> onFind(nameOf(e), o.link.url)
                                }
                            },
                            onGetBoth = {
                                val o = videoOf(e)
                                val m = o?.takeIf { it.status == Pairing.Status.READY }?.media
                                onAll(listOf(ForumViewModel.Pick(nameOf(e), scriptsOf(e), m)), if (o != null && m == null) 1 else 0, 0)
                            },
                            onFindWeb = { o -> onFind(nameOf(e), o.link.url) },
                            // 이 항목 이름으로 받는 중이거나 받은 영상(가장 최근 것).
                            task = nameOf(e).let { n -> tasks.lastOrNull { it.base == n && it.folder == folder } },
                        )
                    }
                    if (d.scripts.isEmpty() && d.archives.isEmpty() && entries.all { it.scripts.isEmpty() }) Note(stringResource(R.string.online_no_script))
                    if (d.videos.isEmpty()) Note(stringResource(R.string.online_no_video))

                    // 짝짓기와 상관없이 링크를 하나씩 직접 고르기.
                    TextButton(onClick = { manual = !manual }) {
                        Text(stringResource(R.string.online_links_manual) + if (manual) "  ▲" else "  ▼")
                    }
                    if (manual) {
                        val name = entries.firstOrNull()?.let(::nameOf) ?: Downloads.safeName(t.title)
                        val scriptFiles = ScriptPick.rank(d.scripts) + d.archives
                        if (scriptFiles.isNotEmpty()) {
                            Section(stringResource(R.string.online_script_files))
                            scriptFiles.forEachIndexed { i, f ->
                                LinkRow(
                                    title = f.name,
                                    sub = when {
                                        i == 0 -> stringResource(R.string.online_script_default)
                                        ScriptPick.isSideAxis(f.name) -> stringResource(R.string.online_script_side)
                                        else -> null
                                    },
                                    action = stringResource(R.string.online_download),
                                    onClick = { onScript(name, listOf(f)) },
                                )
                            }
                        }
                        if (d.videos.isNotEmpty()) {
                            Section(stringResource(R.string.online_video_links))
                            d.videos.forEach { v ->
                                LinkRow(
                                    title = v.label,
                                    sub = listOfNotNull(
                                        PostParser.hostOf(v.url),
                                        stringResource(R.string.online_paid).takeIf { VideoLinks.paid(v.url) },
                                    ).joinToString(" · "),
                                    action = stringResource(R.string.online_find),
                                    onClick = { onFind(name, v.url) },
                                )
                            }
                        }
                        TextButton(onClick = { onOpenPost(name) }) {
                            Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.online_open_post))
                        }
                    }
                    if (d.excerpt.isNotBlank()) {
                        Text(d.excerpt, fontSize = TextSize.support, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 12, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(Space.lg))
        }
    }
}

/** 받을 항목 하나: 저장 이름, 고른 스크립트, 고른 영상(해상도·올린 곳), 받기 버튼. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun EntryCard(
    entry: Pairing.Entry,
    single: Boolean,
    name: String,
    onName: (String) -> Unit,
    scriptIndex: Int,
    onScriptIndex: (Int) -> Unit,
    video: Pairing.Option?,
    onVideo: (Pairing.Option) -> Unit,
    onGetScript: () -> Unit,
    onGetVideo: (Pairing.Option) -> Unit,
    onGetBoth: () -> Unit,
    onFindWeb: (Pairing.Option) -> Unit,
    task: Downloads.Task? = null,
) {
    var scriptMenu by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (single) Color.Transparent else Tone.s1)
            .padding(if (single) 0.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = onName,
            label = { Text(stringResource(R.string.online_save_name)) },
            supportingText = if (single) ({ Text(stringResource(R.string.online_save_name_tip)) }) else null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        // 스크립트
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Description, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(8.dp))
            val s = entry.scripts.getOrNull(scriptIndex)
            Text(
                s?.name ?: stringResource(R.string.online_no_script_entry),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = TextSize.support,
                color = if (s == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (entry.scripts.size > 1) {
                Box {
                    TextButton(onClick = { scriptMenu = true }) { Text(stringResource(R.string.online_change_script, entry.scripts.size)) }
                    DropdownMenu(expanded = scriptMenu, onDismissRequest = { scriptMenu = false }) {
                        entry.scripts.forEachIndexed { i, f ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(f.name, fontWeight = if (i == scriptIndex) FontWeight.Bold else FontWeight.Normal, maxLines = 2)
                                        if (ScriptPick.isSideAxis(f.name)) Note(stringResource(R.string.online_script_side))
                                    }
                                },
                                onClick = {
                                    scriptMenu = false
                                    onScriptIndex(i)
                                },
                            )
                        }
                    }
                }
            }
        }
        // 영상: 고를 수 있는 해상도·올린 곳
        if (entry.videos.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Movie, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Note(stringResource(R.string.online_no_video_entry))
            }
        } else {
            val manyGroups = entry.videos.mapNotNull { it.media?.group ?: it.link.url }.distinct().size > 1
            val manyHosts = entry.videos.map { it.media?.host ?: PostParser.hostOf(it.link.url) }.distinct().size > 1
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                entry.videos.forEach { o ->
                    FilterChip(
                        selected = o.key == video?.key,
                        onClick = { onVideo(o) },
                        label = { Text(optionLabel(o, manyGroups, manyHosts), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = if (o.status == Pairing.Status.RESOLVING) {
                            { CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp) }
                        } else null,
                        modifier = Modifier.heightIn(min = 32.dp),
                    )
                }
            }
            if (video?.status == Pairing.Status.FAILED && video.error != null) Note(video.error)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.xs), modifier = Modifier.fillMaxWidth()) {
            FilledTonalButton(
                onClick = onGetScript,
                enabled = entry.scripts.isNotEmpty(),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) { Text(stringResource(R.string.online_get_script_short), maxLines = 1) }
            FilledTonalButton(
                onClick = { video?.let(onGetVideo) },
                enabled = video != null && video.status != Pairing.Status.RESOLVING,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(
                    stringResource(
                        when (video?.status) {
                            Pairing.Status.RESOLVING -> R.string.online_finding
                            Pairing.Status.BROWSER, Pairing.Status.PAID -> R.string.online_find_web
                            Pairing.Status.FAILED -> R.string.action_retry
                            else -> R.string.online_get_video_short
                        },
                    ),
                    maxLines = 1,
                )
            }
            FilledTonalButton(
                onClick = onGetBoth,
                enabled = entry.scripts.isNotEmpty() && video?.status == Pairing.Status.READY,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Icon(Icons.Outlined.Download, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.online_get_both), maxLines = 1)
            }
        }
        if (video?.status == Pairing.Status.READY || video?.status == Pairing.Status.FAILED) {
            TextButton(onClick = { onFindWeb(video) }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text(stringResource(R.string.online_find_web_alt), fontSize = TextSize.caption)
            }
        }
        // 받기를 누른 뒤 어떻게 되고 있는지 — 받기 목록을 열지 않아도 여기서 보인다.
        if (task != null) {
            val failed = task.state == Downloads.State.FAILED
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (task.state == Downloads.State.RUNNING || task.state == Downloads.State.PAUSED) {
                    if (task.total > 0) {
                        LinearProgressIndicator(
                            progress = { (task.done.toFloat() / task.total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else if (task.state == Downloads.State.RUNNING) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                Text(
                    stateText(task),
                    fontSize = TextSize.caption,
                    color = when {
                        failed -> MaterialTheme.colorScheme.error
                        task.state == Downloads.State.DONE -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun optionLabel(o: Pairing.Option, withName: Boolean, withHost: Boolean): String {
    val m = o.media
    val host = m?.host ?: PostParser.hostOf(o.link.url)
    return when (o.status) {
        Pairing.Status.READY -> listOfNotNull(
            m?.name?.substringBeforeLast('.')?.take(28)?.takeIf { withName && it.isNotBlank() },
            m?.quality?.takeIf { it > 0 }?.let { "${it}p" },
            m?.size?.takeIf { it > 0 }?.let(::sizeText),
            host.takeIf { withHost || (m?.quality ?: 0) <= 0 },
        ).joinToString(" · ")
        Pairing.Status.RESOLVING -> stringResource(R.string.online_opt_finding, host)
        Pairing.Status.BROWSER -> stringResource(R.string.online_opt_browser, host)
        Pairing.Status.FAILED -> stringResource(R.string.online_opt_failed, host)
        Pairing.Status.PAID -> stringResource(R.string.online_opt_paid, host)
    }
}

@Composable
private fun Section(text: String) {
    Text(text, fontWeight = FontWeight.Bold, fontSize = TextSize.body, modifier = Modifier.padding(top = Space.sm))
}

@Composable
private fun Note(text: String) {
    Text(text, fontSize = TextSize.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun LinkRow(title: String, sub: String?, action: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = TextSize.support)
            if (!sub.isNullOrBlank()) {
                Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = TextSize.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        TextButton(onClick = onClick) { Text(action) }
    }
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
        Downloads.State.RUNNING -> {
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
