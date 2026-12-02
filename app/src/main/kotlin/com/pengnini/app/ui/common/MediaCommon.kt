package com.pengnini.app.ui.common

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import com.pengnini.app.ui.theme.Tone
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.pengnini.app.Container
import com.pengnini.app.R
import com.pengnini.app.data.handy.HandyLink
import com.pengnini.app.ui.library.RenameDialog
import com.pengnini.app.ui.library.TagEditorDialog
import com.pengnini.app.ui.theme.Radius
import com.pengnini.app.ui.theme.Space
import com.pengnini.app.ui.theme.TextSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 검색창 글자를 밖에서 바꾸는 신호. 값이 같아도 새 객체면 다시 적용된다. */
class InjectedText(val text: String)

/**
 * 세 라이브러리 탭(영상·만화·음성)이 함께 쓰는 상단 막대.
 * 좌상단 로고(영문 고정) + 기기 상태 칩 + 화면별 버튼. 검색 모드에서는 검색창으로 바뀐다.
 */
@Composable
fun TabTopBar(
    title: String,
    searchMode: Boolean,
    search: String,
    onSearchChange: (String) -> Unit,
    onSearchMode: (Boolean) -> Unit,
    searchHint: String,
    onSubmit: (() -> Unit)? = null,
    injected: InjectedText? = null,
    onInjected: () -> Unit = {},
    titleExtra: @Composable () -> Unit = {},
    actions: @Composable () -> Unit = {},
) {
    val wide = isWide()
    // 검색어가 걸려 있으면 검색창을 계속 보여준다(다른 탭에 다녀와도 왜 목록이 줄었는지 알 수 있게).
    val showSearch = searchMode || search.isNotEmpty()
    // 입력값을 여기서 들고 있어야 커서·한글 조합이 안 깨진다. 밖에서 바꿀 때만 injected로 받는다.
    var field by remember(searchMode) { mutableStateOf(TextFieldValue(search, TextRange(search.length))) }
    LaunchedEffect(injected) {
        injected?.let {
            field = TextFieldValue(it.text, TextRange(it.text.length))
            onInjected() // 한 번만 적용 — 화면에 다시 들어올 때 옛 글자가 되살아나지 않게
        }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(searchMode) {
        if (searchMode && !wide) {
            delay(100)
            runCatching { focus.requestFocus() }
        }
    }
    val box: @Composable (Modifier) -> Unit = { m ->
        SearchBox(
            value = field,
            hint = searchHint,
            onChange = {
                field = it
                onSearchChange(it.text)
            },
            onSearch = {
                keyboard?.hide()
                onSubmit?.invoke()
            },
            onClear = {
                field = TextFieldValue("")
                onSearchMode(false)
                onSearchChange("")
            },
            modifier = m.focusRequester(focus),
        )
    }
    Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = pagePadding())
                .padding(top = if (wide) 22.dp else 10.dp, bottom = 10.dp)
                .heightIn(min = 44.dp),
        ) {
            if (wide || !showSearch) {
                Text(
                    title,
                    fontSize = if (wide) TextSize.pageTitle else TextSize.screenTitle,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
            }
            if (wide) {
                Spacer(Modifier.width(2.dp))
                titleExtra()
                Spacer(Modifier.weight(1f))
                box(Modifier.width(if (usesRail()) 250.dp else 200.dp))
            } else if (showSearch) {
                box(Modifier.weight(1f))
            } else {
                // 휴대폰: 좌상단 로고 자리는 화면 제목이 대신하고, 기기 상태는 작은 칩으로 둔다.
                HandyChip()
                Spacer(Modifier.weight(1f))
                SquareButton(Icons.Outlined.Search, stringResource(R.string.library_search), onClick = { onSearchMode(true) })
            }
            if (wide || !showSearch) actions()
        }
        if (!wide) titleExtra()
    }
}

/** 검색창. 글자가 있으면(또는 휴대폰 검색 모드면) X로 지우고 닫는다. */
@Composable
private fun SearchBox(
    value: TextFieldValue,
    hint: String,
    onChange: (TextFieldValue) -> Unit,
    onSearch: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier,
) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(color = Tone.text, fontSize = TextSize.body),
        cursorBrush = SolidColor(Tone.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        modifier = modifier,
        decorationBox = { inner ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .height(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(Tone.s1)
                    .padding(start = 14.dp, end = 4.dp),
            ) {
                Icon(Icons.Outlined.Search, null, tint = Tone.text2, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.text.isEmpty()) {
                        Text(hint, color = Tone.text2, fontSize = TextSize.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    inner()
                }
                if (value.text.isNotEmpty() || !isWide()) {
                    Box(Modifier.bounceClick(scale = 0.85f, onClick = onClear).size(36.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.Close, stringResource(R.string.action_clear), tint = Tone.text2, modifier = Modifier.size(18.dp))
                    }
                }
            }
        },
    )
}

/**
 * 기기 연결 상태 칩(로비). 키가 없으면 숨긴다. 누르면 다시 연결을 확인한다.
 * 연결은 앱을 열 때 설정에 따라 자동으로 시도된다([com.pengnini.app.data.handy.HandyLinkMonitor]).
 */
@Composable
fun HandyChip() {
    val status = handyStatus() ?: return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .bounceClick(scale = 0.92f) { Container.handyLink.connect() }
            .clip(RoundedCornerShape(Radius.pill))
            .background(Tone.s1)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Box(Modifier.size(6.dp).background(status.second, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(status.first, fontSize = TextSize.caption, color = Tone.text2, fontWeight = FontWeight.SemiBold)
    }
}

/** 사이드바 아래·하단바 끝에 두는 세로형 상태. */
@Composable
fun HandyStatusDot(modifier: Modifier = Modifier) {
    val status = handyStatus() ?: return
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.bounceClick(scale = 0.92f) { Container.handyLink.connect() }.padding(8.dp),
    ) {
        Box(Modifier.size(7.dp).background(status.second, CircleShape))
        Spacer(Modifier.height(6.dp))
        Text(status.first.replace(' ', '\n'), fontSize = TextSize.caption, color = Tone.text2, textAlign = TextAlign.Center)
    }
}

/** (문구, 점 색). 연결 키가 없으면 null. 배터리가 없는(유선) 기기는 숫자를 붙이지 않는다. */
@Composable
private fun handyStatus(): Pair<String, Color>? {
    val link by Container.handyLink.link.collectAsStateWithLifecycle()
    return when (val l = link) {
        HandyLink.NoKey -> null
        HandyLink.Checking -> stringResource(R.string.handy_chip_checking) to Tone.text2
        is HandyLink.Connected -> (l.battery?.let { "Handy $it%" } ?: "Handy") to Tone.accent
        HandyLink.Offline -> stringResource(R.string.handy_chip_offline) to Tone.s3
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit) = this.combinedClickable(onClick = onClick)

/**
 * 표지 카드(만화·음성·온라인 공용). 높이는 표지 + 제목 1줄 + 메타 1줄로 고정.
 * @param cover Coil이 받는 아무 데이터(CoverData, URL 등). null이면 [placeholder] 아이콘만.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CoverCard(
    cover: Any?,
    title: String,
    meta: String,
    aspect: Float,
    placeholder: ImageVector,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    badge: String? = null,
    favorite: Boolean = false,
    rating: Int = 0,
    highlight: Boolean = false,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .bounceClick(scale = 0.965f, onLongClick = onLongClick, onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(aspect)
                .clip(RoundedCornerShape(Radius.card))
                .background(Tone.s1)
                .glassEdge(RoundedCornerShape(Radius.card)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(placeholder, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
            if (cover != null) {
                AsyncImage(
                    model = cover,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (badge != null) {
                Surface(
                    color = Color.Black.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(Radius.small),
                    modifier = Modifier.align(Alignment.TopStart).padding(Space.sm),
                ) {
                    if (highlight) {
                        Icon(Icons.Outlined.Bolt, null, tint = Tone.accent, modifier = Modifier.padding(5.dp).size(14.dp))
                    } else {
                        Text(
                            badge,
                            color = Color.White,
                            fontSize = TextSize.caption,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
        Text(
            title,
            fontSize = TextSize.cardTitle,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = Space.xs, end = Space.xs, top = Space.sm),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = Space.xs).padding(bottom = Space.xs),
        ) {
            Text(
                meta,
                fontSize = TextSize.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (rating > 0) {
                Spacer(Modifier.width(Space.xs))
                Icon(Icons.Outlined.Star, null, tint = Tone.text2, modifier = Modifier.size(11.dp))
                Text("$rating", fontSize = TextSize.caption, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (favorite) {
                Spacer(Modifier.width(Space.xs))
                Icon(Icons.Outlined.Favorite, null, tint = Tone.heart, modifier = Modifier.size(11.dp))
            }
        }
    }
}

/** 영상 외 항목(만화·음성 작품)의 사용자 데이터 조작. 저장소는 영상과 같은 video_user_data. */
object UserData {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repo get() = Container.libraryRepo

    fun setRating(uri: String, r: Int) { scope.launch { repo.setRating(uri, r) } }
    fun setFavorite(uri: String, fav: Boolean) { scope.launch { repo.setFavorite(uri, fav) } }
    fun setTags(uri: String, tags: List<String>) {
        scope.launch { repo.setTags(uri, tags.joinToString(",") { it.trim() }.trim(',')) }
    }
    fun setTitle(uri: String, title: String?) { scope.launch { repo.setCustomTitle(uri, title) } }
    fun setProgress(uri: String, value: Long) { scope.launch { repo.setLastPosition(uri, value) } }
}

/** 카드 길게 누르기 → 평점·즐겨찾기·태그·이름 바꾸기. 영상 시트보다 단순하게(파일 조작 없음). */
data class ItemTarget(
    val uri: String,
    val title: String,
    val originalTitle: String,
    val rating: Int,
    val favorite: Boolean,
    val tags: String,
    val cover: Any?,
    val meta: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemActionsHost(
    target: ItemTarget?,
    allTags: List<String>,
    onOpen: (ItemTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    var tagTarget by remember { mutableStateOf<ItemTarget?>(null) }
    var renameTarget by remember { mutableStateOf<ItemTarget?>(null) }
    if (target != null) {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.lg),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(Radius.small))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        if (target.cover != null) {
                            AsyncImage(target.cover, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Spacer(Modifier.width(Space.md))
                    Column(Modifier.weight(1f)) {
                        Text(target.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2)
                        Text(target.meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                FilledTonalButton(onClick = { onOpen(target) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.action_open))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    (1..5).forEach { i ->
                        IconButton(onClick = { UserData.setRating(target.uri, if (target.rating == i) 0 else i) }) {
                            Icon(
                                if (i <= target.rating) Icons.Outlined.Star else Icons.Outlined.StarBorder,
                                contentDescription = null,
                                tint = if (i <= target.rating) Tone.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { UserData.setFavorite(target.uri, !target.favorite) }) {
                        Icon(
                            if (target.favorite) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
                            contentDescription = stringResource(if (target.favorite) R.string.action_unfavorite else R.string.action_favorite),
                            tint = if (target.favorite) Tone.heart else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                SheetRow(Icons.Outlined.Label, stringResource(R.string.action_edit_tags)) { tagTarget = target; onDismiss() }
                SheetRow(Icons.Outlined.Edit, stringResource(R.string.action_rename)) { renameTarget = target; onDismiss() }
                Spacer(Modifier.height(Space.sm))
            }
        }
    }
    tagTarget?.let { t ->
        TagEditorDialog(
            initialTags = t.tags.split(',').map { it.trim() }.filter { it.isNotBlank() },
            existingTags = allTags,
            onDismiss = { tagTarget = null },
            onConfirm = {
                UserData.setTags(t.uri, it)
                tagTarget = null
            },
        )
    }
    renameTarget?.let { t ->
        RenameDialog(
            initial = t.title,
            onDismiss = { renameTarget = null },
            onConfirm = {
                UserData.setTitle(t.uri, it?.takeIf { s -> s != t.originalTitle })
                renameTarget = null
            },
        )
    }
}

@Composable
private fun SheetRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.small))
            .combinedClickableCompat(onClick)
            .padding(vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null)
        Spacer(Modifier.width(Space.lg))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/** 만화·음성 정렬(단순). 저장 키는 `필드_방향`. */
enum class SimpleSort(val key: String, val labelRes: Int) {
    ADDED_DESC("added_desc", R.string.sort_added_desc),
    ADDED_ASC("added_asc", R.string.sort_added_asc),
    TITLE_ASC("title_asc", R.string.sort_title_asc),
    TITLE_DESC("title_desc", R.string.sort_title_desc),
    RATING_DESC("rating_desc", R.string.sort_rating_desc);

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: ADDED_DESC
    }
}

@Composable
fun SortButton(current: SimpleSort, onSelect: (SimpleSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SquareButton(Icons.AutoMirrored.Outlined.Sort, stringResource(R.string.library_sort), onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SimpleSort.entries.forEach { s ->
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(s.labelRes),
                            color = if (s == current) MaterialTheme.colorScheme.primary else Color.Unspecified,
                            fontWeight = if (s == current) FontWeight.Bold else FontWeight.Normal,
                        )
                    },
                    onClick = {
                        onSelect(s)
                        open = false
                    },
                )
            }
        }
    }
}

/** 빈 화면 공용. */
@Composable
fun EmptyState(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
            Icon(icon, null, modifier = Modifier.size(56.dp), tint = Tone.text2)
            Spacer(Modifier.height(Space.lg))
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 제목·태그 검색 + 즐겨찾기 + 정렬. 만화·음성 목록이 같은 규칙을 쓴다. */
fun <T> List<T>.searchSort(
    query: String,
    favOnly: Boolean,
    sort: SimpleSort,
    title: (T) -> String,
    tags: (T) -> String,
    fav: (T) -> Boolean,
    rating: (T) -> Int,
    added: (T) -> Long,
): List<T> {
    val q = query.trim().lowercase()
    val filtered = filter {
        (!favOnly || fav(it)) &&
            (q.isEmpty() || title(it).lowercase().contains(q) || tags(it).lowercase().contains(q))
    }
    val byTitle = compareBy<T, String>(com.pengnini.app.data.library.NaturalOrder) { title(it) }
    return when (sort) {
        SimpleSort.ADDED_DESC -> filtered.sortedWith(compareByDescending<T> { added(it) }.then(byTitle))
        SimpleSort.ADDED_ASC -> filtered.sortedWith(compareBy<T> { added(it) }.then(byTitle))
        SimpleSort.TITLE_ASC -> filtered.sortedWith(byTitle)
        SimpleSort.TITLE_DESC -> filtered.sortedWith(byTitle.reversed())
        SimpleSort.RATING_DESC -> filtered.sortedWith(compareByDescending<T> { rating(it) }.then(byTitle))
    }
}

/** 등록된 모든 태그(쉼표 구분 문자열들) → 중복 없는 정렬 목록. */
fun collectTags(all: Sequence<String>): List<String> =
    all.flatMap { it.split(',').asSequence() }.map { it.trim() }.filter { it.isNotBlank() }
        .distinct().sortedBy { it.lowercase() }.toList()
