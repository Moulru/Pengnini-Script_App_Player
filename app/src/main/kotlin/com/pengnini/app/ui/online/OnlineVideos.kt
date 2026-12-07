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

/** 웹 화면을 열 이유. */
private sealed interface WebTarget {
    data object Login : WebTarget
    /** 글이나 영상 링크를 열어 영상 주소를 찾는다. 찾은 것은 [topic] 이름으로 받는다. */
    data class Find(val url: String, val topic: Forum.Topic?, val base: String) : WebTarget
}

/** 폴더가 정해진 뒤 할 일(처음 받을 때 폴더부터 고르게). */
private class Pending(val run: () -> Unit)

/** 영상 탭 > 온라인. 무료 스크립트 글을 훑고, 스크립트·영상을 같은 이름으로 받는다. */
@Composable
fun OnlineVideos(vm: ForumViewModel) {
    val login by vm.login.collectAsStateWithLifecycle()
    val folder by vm.folder.collectAsStateWithLifecycle()
    val detail by vm.detail.collectAsStateWithLifecycle()
    var web by remember { mutableStateOf<WebTarget?>(null) }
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
            FilledTonalButton(onClick = { web = WebTarget.Login }) { Text(stringResource(R.string.online_login)) }
        }
        is ForumViewModel.Login.In -> TopicList(vm, onTags = { tagSheet = true; vm.loadTags() })
    }

    detail?.let { d ->
        DetailSheet(
            vm = vm,
            state = d,
            onScript = { base, files -> withFolder { vm.saveScript(d.topic.id, base, files) } },
            onVideo = { base, link ->
                val direct = VideoLinks.direct(link.url)
                if (direct != null) {
                    withFolder { vm.saveVideo(d.topic.id, d.topic.title, base, direct) }
                } else {
                    web = WebTarget.Find(link.url, d.topic, base)
                }
            },
            onOpenPost = { base -> web = WebTarget.Find(Forum.topicUrl(d.topic), d.topic, base) },
            onDismiss = { vm.closeDetail() },
        )
    }

    if (tagSheet) TagSheet(vm, onDismiss = { tagSheet = false })

    when (val w = web) {
        WebTarget.Login -> ForumWeb(
            url = Forum.BASE + "/login",
            login = true,
            onLoggedIn = {
                web = null
                vm.onLoggedIn()
            },
            onDownload = {},
            onDismiss = {
                web = null
                vm.onLoggedIn() // 닫기 전에 로그인을 마쳤을 수도 있다
            },
        )
        is WebTarget.Find -> ForumWeb(
            url = w.url,
            login = false,
            onLoggedIn = {},
            onDownload = { m ->
                val topic = w.topic
                withFolder {
                    vm.saveVideo(topic?.id ?: 0, topic?.title ?: w.base, w.base, m.url, headersFor(m))
                }
            },
            onDismiss = { web = null },
        )
        null -> Unit
    }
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
    onVideo: (String, Forum.VideoLink) -> Unit,
    onOpenPost: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val include by vm.include.collectAsStateWithLifecycle()
    val exclude by vm.exclude.collectAsStateWithLifecycle()
    val t = state.topic
    var base by remember(t.id) { mutableStateOf(Downloads.safeName(t.title)) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            val img = state.data?.image ?: t.image
            if (img != null) {
                AsyncImage(
                    model = img,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Tone.s1),
                )
            }
            Text(t.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                listOf(metaOf(t), t.created.take(10)).filter { it.isNotBlank() }.joinToString(" · "),
                fontSize = TextSize.support,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
                    OutlinedTextField(
                        value = base,
                        onValueChange = { base = it },
                        label = { Text(stringResource(R.string.online_save_name)) },
                        supportingText = { Text(stringResource(R.string.online_save_name_tip)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val name = Downloads.safeName(base)
                    val scriptFiles = ScriptPick.rank(d.scripts) + d.archives
                    val firstVideo = d.videos.firstOrNull { !VideoLinks.paid(it.url) && !VideoLinks.unlikely(it.url) }
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        FilledTonalButton(
                            onClick = { onScript(name, scriptFiles) },
                            enabled = scriptFiles.isNotEmpty(),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Outlined.Description, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.online_get_script), maxLines = 1)
                        }
                        FilledTonalButton(
                            onClick = { firstVideo?.let { onVideo(name, it) } },
                            enabled = firstVideo != null,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Outlined.Movie, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.online_get_video), maxLines = 1)
                        }
                    }
                    if (scriptFiles.isEmpty()) Note(stringResource(R.string.online_no_script))
                    if (d.videos.isEmpty()) Note(stringResource(R.string.online_no_video))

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
                            val direct = VideoLinks.direct(v.url) != null
                            LinkRow(
                                title = v.label,
                                sub = listOfNotNull(
                                    PostParser.hostOf(v.url),
                                    stringResource(R.string.online_paid).takeIf { VideoLinks.paid(v.url) },
                                    stringResource(R.string.online_via_browser).takeIf { !direct },
                                ).joinToString(" · "),
                                action = stringResource(if (direct) R.string.online_download else R.string.online_find),
                                onClick = { onVideo(name, v) },
                            )
                        }
                    }
                    TextButton(onClick = { onOpenPost(name) }) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.online_open_post))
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
                    modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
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
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp)) {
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
        Downloads.State.RUNNING -> listOf(stringResource(R.string.dl_state_running), size).filter { it.isNotEmpty() }.joinToString(" · ")
        Downloads.State.PAUSED -> listOf(stringResource(R.string.dl_state_paused), size).filter { it.isNotEmpty() }.joinToString(" · ")
        Downloads.State.DONE -> stringResource(R.string.dl_state_done)
        Downloads.State.FAILED -> if (t.error == Downloads.ERR_NOT_VIDEO) stringResource(R.string.dl_not_video)
        else stringResource(R.string.dl_state_failed, t.error.orEmpty())
    }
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
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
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
