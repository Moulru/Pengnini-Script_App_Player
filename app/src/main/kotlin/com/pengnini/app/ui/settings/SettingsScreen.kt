package com.pengnini.app.ui.settings

import com.pengnini.app.R
import com.pengnini.app.data.online.Net
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.pengnini.app.ui.common.PageHeader
import com.pengnini.app.ui.common.isWide
import com.pengnini.app.ui.common.listRow
import com.pengnini.app.ui.common.pagePadding
import com.pengnini.app.ui.common.usesRail
import com.pengnini.app.ui.theme.Tone
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.ClosedCaption
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Loop
import androidx.compose.material.icons.outlined.Pattern
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pengnini.app.BuildConfig
import com.pengnini.app.Container
import com.pengnini.app.data.handy.HandyStatus
import com.pengnini.app.ui.player.findActivity
import com.pengnini.app.data.secure.LockPattern
import com.pengnini.app.ui.lock.PatternLock
import com.pengnini.app.ui.theme.Radius
import com.pengnini.app.ui.common.SectionCard
import com.pengnini.app.ui.theme.Space
import com.pengnini.app.ui.theme.TextSize
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.pengnini.app.data.handy.HandySync

// ─────────────────────────────────────────────────────────────
// Categories
// ─────────────────────────────────────────────────────────────

private data class Category(
    val key: String,
    val title: String,
    val icon: ImageVector,
)

private val Categories @Composable get() = listOf(
    Category("handy", "Handy Connect", Icons.Outlined.Link),
    Category("script", stringResource(R.string.settings_category_script), Icons.Outlined.Bolt),
    Category("playback", stringResource(R.string.settings_category_playback), Icons.Outlined.PlayCircle),
    Category("gesture", stringResource(R.string.settings_category_gesture), Icons.Outlined.Gesture),
    Category("subtitle", stringResource(R.string.settings_category_subtitle), Icons.Outlined.ClosedCaption),
    Category("comic", stringResource(R.string.settings_category_comic), Icons.AutoMirrored.Outlined.MenuBook),
    Category("security", stringResource(R.string.settings_category_security), Icons.Outlined.Security),
    Category("system", stringResource(R.string.settings_category_system), Icons.Outlined.Build),
    Category("lab", stringResource(R.string.settings_category_lab), Icons.Outlined.Science),
)

/**
 * 여덟 줄이 한 덩어리로 늘어서면 어느 것이 어느 것인지 매번 처음부터 읽게 된다.
 * 드릴다운 구조는 그대로 두고, 성격이 같은 것끼리만 묶어 훑는 단위를 줄인다.
 */
private val CategoryGroups @Composable get() = listOf(
    stringResource(R.string.settings_group_device) to listOf("handy", "script"),
    stringResource(R.string.settings_category_playback) to listOf("playback", "gesture", "subtitle", "comic"),
    stringResource(R.string.settings_group_app) to listOf("security", "system", "lab"),
).map { (title, keys) -> title to keys.mapNotNull { k -> Categories.firstOrNull { it.key == k } } }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    showBack: Boolean = true,
    onBack: () -> Unit = {},
    onOpenCategory: (String) -> Unit = {},
) {
    Scaffold(topBar = { PageHeader(stringResource(R.string.settings_title)) }) { padding ->
        if (isWide()) {
            // 태블릿: 왼쪽 목록과 오른쪽 내용을 함께 보여준다.
            var picked by rememberSaveable { mutableStateOf("handy") }
            Row(Modifier.fillMaxSize().padding(padding)) {
                Column(
                    Modifier
                        .width(if (usesRail()) 310.dp else 270.dp)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(start = pagePadding() - 14.dp, end = 12.dp, top = Space.xs, bottom = 40.dp),
                ) {
                    Categories.forEach { cat ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.listRow(selected = cat.key == picked) { picked = cat.key }.padding(horizontal = 14.dp, vertical = 16.dp),
                        ) {
                            Icon(cat.icon, null, tint = if (cat.key == picked) Tone.text else Tone.text2, modifier = Modifier.size(21.dp))
                            Spacer(Modifier.width(14.dp))
                            Text(cat.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(Tone.line))
                // 분류를 바꾸면 스크롤도 처음부터.
                key(picked) {
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 28.dp, vertical = Space.xs),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        CategoryContent(picked)
                        Spacer(Modifier.height(120.dp))
                    }
                }
            }
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = pagePadding()),
        ) {
            CategoryGroups.forEach { (groupTitle, items) ->
                Text(
                    text = groupTitle,
                    fontSize = TextSize.support,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(
                        start = Space.xs,
                        top = Space.lg,
                        bottom = Space.sm,
                    ),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.panel))
                        .background(com.pengnini.app.ui.theme.Tone.s1),
                ) {
                    items.forEachIndexed { index, cat ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickableRow { onOpenCategory(cat.key) }
                                .padding(horizontal = Space.md, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                cat.icon,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(Space.md))
                            Text(
                                text = cat.title,
                                fontSize = TextSize.body,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        if (index != items.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 48.dp),
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(Space.xl))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsCategoryScreen(
    category: String,
    onBack: () -> Unit = {},
) {
    val title = Categories.firstOrNull { it.key == category }?.title ?: stringResource(R.string.settings_title)
    Scaffold(topBar = { PageHeader(title, onBack = onBack) }) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CategoryContent(category)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun CategoryContent(category: String) {
    when (category) {
        "handy" -> HandyConnectContent()
        "script" -> ScriptContent()
        "playback" -> PlaybackContent()
        "gesture" -> GestureContent()
        "subtitle" -> SubtitleContent()
        "comic" -> ComicVoiceContent()
        "security" -> SecurityContent()
        "system" -> SystemContent()
        "lab" -> LabContent()
    }
}

// ─────────────────────────────────────────────────────────────
// 기기 연결
// ─────────────────────────────────────────────────────────────

@Composable
private fun HandyConnectContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = Container.prefs
    val keyStore = remember { Container.keyStore }
    val handyRepo = remember { Container.handyRepo }

    var savedKey by remember { mutableStateOf(keyStore.read()) }
    var dialogOpen by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<HandyStatus?>(null) }
    var checking by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val offsetMs by prefs.syncOffsetMs.collectAsStateWithLifecycle(initialValue = 0)
    val strokeMin by prefs.strokeMin.collectAsStateWithLifecycle(initialValue = 0)
    val strokeMax by prefs.strokeMax.collectAsStateWithLifecycle(initialValue = 100)
    var offsetDialogOpen by remember { mutableStateOf(false) }
    var strokeDialogOpen by remember { mutableStateOf(false) }

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            colors = cardItemColors(),
            headlineContent = { Text("Connection Key") },
            supportingContent = {
                Text(if (savedKey != null) mask(savedKey!!) else stringResource(R.string.settings_handy_key_unset))
            },
            leadingContent = { Icon(Icons.Outlined.Key, null) },
            trailingContent = {
                TextButton(onClick = { dialogOpen = true }) {
                    Text(if (savedKey != null) stringResource(R.string.settings_edit) else stringResource(R.string.settings_register))
                }
            },
        )
    }

    val autoConnect by prefs.handyAutoConnect.collectAsStateWithLifecycle(initialValue = true)
    SectionCard(modifier = Modifier.fillMaxWidth()) {
        BoundSwitchRow(
            icon = Icons.Outlined.Link,
            title = stringResource(R.string.settings_auto_connect),
            subtitle = stringResource(R.string.settings_auto_connect_desc),
            checked = autoConnect,
            onCheckedChange = {
                scope.launch { prefs.setHandyAutoConnect(it) }
                if (it) Container.handyLink.connect()
            },
        )
    }

    if (savedKey != null) {
        SectionCard(modifier = Modifier.fillMaxWidth()) {
            ListItem(
            colors = cardItemColors(),
            headlineContent = { Text(stringResource(R.string.settings_handy_check)) },
                supportingContent = {
                    val s = status
                    val message = statusMessage
                    when {
                        checking -> Text(stringResource(R.string.settings_handy_checking))
                        message != null -> Text(message, color = MaterialTheme.colorScheme.error)
                        s == null -> Text(stringResource(R.string.settings_handy_check_hint))
                        s.connected -> Text(
                            buildString {
                                append(stringResource(R.string.settings_handy_connected))
                                s.battery?.let { append(" · ${it}%") }
                                s.firmware?.let { append(" · FW $it") }
                            },
                            color = MaterialTheme.colorScheme.primary,
                        )
                        else -> Text(stringResource(R.string.settings_handy_offline), color = MaterialTheme.colorScheme.error)
                    }
                },
                leadingContent = { Icon(Icons.Outlined.Refresh, null) },
                trailingContent = {
                    TextButton(onClick = {
                        scope.launch {
                            checking = true
                            statusMessage = null
                            handyRepo.fetchStatus()
                                .onSuccess { status = it }
                                .onFailure {
                                    status = null
                                    statusMessage = context.getString(R.string.settings_error, it.message ?: context.getString(R.string.settings_unknown))
                                }
                            checking = false
                        }
                    }) { Text(stringResource(R.string.settings_handy_test)) }
                },
            )
        }
    }

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            SelectableRow(
                icon = Icons.Outlined.Sync,
                title = stringResource(R.string.settings_sync_offset),
                value = "${if (offsetMs > 0) "+" else ""}$offsetMs ms",
                onClick = { offsetDialogOpen = true },
            )
            SelectableRow(
                icon = Icons.Outlined.Sync,
                title = stringResource(R.string.settings_stroke_range),
                value = "$strokeMin ~ $strokeMax",
                onClick = { strokeDialogOpen = true },
            )
        }
    }

    if (dialogOpen) {
        HandyKeyDialog(
            initial = savedKey.orEmpty(),
            onDismiss = { dialogOpen = false },
            onConfirm = { newKey ->
                val trimmed = newKey.trim()
                savedKey = trimmed
                Container.playback.sync.changeKey {
                    keyStore.write(trimmed)
                    Container.handyLink.connect(force = true)
                }
                dialogOpen = false
                status = null
                statusMessage = null
            },
            onClear = {
                savedKey = null
                Container.playback.sync.changeKey {
                    keyStore.clear()
                    Container.handyLink.refreshKeyState()
                }
                status = null
                statusMessage = null
                dialogOpen = false
            },
        )
    }

    if (offsetDialogOpen) {
        SliderDialog(
            title = stringResource(R.string.settings_sync_offset),
            initial = offsetMs,
            valueRange = -200..200,
            formatter = { "${if (it > 0) "+" else ""}$it ms" },
            onDismiss = { offsetDialogOpen = false },
            onConfirm = {
                scope.launch { prefs.setSyncOffsetMs(it) }
                offsetDialogOpen = false
            },
        )
    }
    if (strokeDialogOpen) {
        RangeSliderDialog(
            title = stringResource(R.string.settings_stroke_range),
            initialMin = strokeMin,
            initialMax = strokeMax,
            valueRange = 0..100,
            formatter = { lo, hi -> "$lo ~ $hi" },
            onDismiss = { strokeDialogOpen = false },
            onConfirm = { lo, hi ->
                // 재생 중이면 기기에도 바로 반영한다.
                Container.playback.sync.setStrokeRange(lo, hi)
                strokeDialogOpen = false
            },
        )
    }
}

// ─────────────────────────────────────────────────────────────
// Script
// ─────────────────────────────────────────────────────────────

@Composable
private fun ScriptContent() {
    val prefs = Container.prefs
    val scope = rememberCoroutineScope()
    val autoMatch by prefs.scriptAutoMatch.collectAsStateWithLifecycle(initialValue = true)
    val multiExt by prefs.scriptMultiExt.collectAsStateWithLifecycle(initialValue = false)
    val invert by prefs.scriptInvert.collectAsStateWithLifecycle(initialValue = false)
    val defaultEnabled by prefs.defaultScriptEnabled.collectAsStateWithLifecycle(initialValue = false)
    val defaultCpm by prefs.defaultScriptCpm.collectAsStateWithLifecycle(initialValue = 60)

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            BoundSwitchRow(
                icon = Icons.Outlined.Bolt,
                title = stringResource(R.string.settings_script_auto_match),
                subtitle = stringResource(R.string.settings_script_auto_match_desc),
                checked = autoMatch,
                onCheckedChange = { scope.launch { prefs.setScriptAutoMatch(it) } },
            )
            BoundSwitchRow(
                icon = Icons.Outlined.Bolt,
                title = stringResource(R.string.settings_script_multi_ext),
                subtitle = stringResource(R.string.settings_script_multi_ext_desc),
                checked = multiExt,
                onCheckedChange = { scope.launch { prefs.setScriptMultiExt(it) } },
            )
            BoundSwitchRow(
                icon = Icons.Outlined.Bolt,
                title = stringResource(R.string.settings_script_invert),
                subtitle = stringResource(R.string.settings_script_invert_desc),
                checked = invert,
                onCheckedChange = { scope.launch { prefs.setScriptInvert(it) } },
            )
            BoundSwitchRow(
                icon = Icons.Outlined.Bolt,
                title = stringResource(R.string.settings_default_script),
                subtitle = stringResource(R.string.settings_default_script_desc),
                checked = defaultEnabled,
                onCheckedChange = { scope.launch { prefs.setDefaultScriptEnabled(it) } },
            )
            if (defaultEnabled) {
                DefaultScriptSpeedRow(
                    cpm = defaultCpm,
                    onChange = { scope.launch { prefs.setDefaultScriptCpm(it) } },
                )
            }
        }
    }
}

/** 소리에 맞출 때의 기본 속도. 왼쪽이 천천히, 오른쪽이 빠르게. */
@Composable
private fun VoiceSyncSpeedRow(speed: Int, onChange: (Int) -> Unit) {
    var local by remember(speed) { mutableStateOf(speed.toFloat()) }
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        Text(stringResource(R.string.settings_lab_voice_sync_speed), style = MaterialTheme.typography.bodyMedium)
        Slider(
            colors = androidx.compose.material3.SliderDefaults.colors(inactiveTrackColor = Tone.s3),
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onChange(local.roundToInt()) },
            valueRange = 0f..100f,
            steps = 9, // 10단위
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(R.string.settings_lab_voice_sync_slow, R.string.settings_lab_voice_sync_fast).forEach {
                Text(
                    stringResource(it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DefaultScriptSpeedRow(cpm: Int, onChange: (Int) -> Unit) {
    var local by remember(cpm) { mutableStateOf(cpm.toFloat()) }
    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        Text(
            stringResource(R.string.settings_default_script_speed, local.roundToInt()),
            style = MaterialTheme.typography.bodyMedium,
        )
        Slider(
            colors = androidx.compose.material3.SliderDefaults.colors(inactiveTrackColor = Tone.s3),
            value = local,
            onValueChange = { local = it },
            onValueChangeFinished = { onChange(local.roundToInt()) },
            valueRange = 30f..200f,
            steps = 16, // 10단위 스냅 (30, 40, …, 200)
        )
    }
}

// ─────────────────────────────────────────────────────────────
// Playback
// ─────────────────────────────────────────────────────────────

private val AspectOptions @Composable get() = listOf(
    "fit" to stringResource(R.string.settings_playback_aspect_fit),
    "fill" to stringResource(R.string.settings_playback_aspect_fill),
    "stretch" to stringResource(R.string.settings_playback_aspect_stretch),
    "16:9" to "16:9",
    "4:3" to "4:3",
)

@Composable
private fun PlaybackContent() {
    val prefs = Container.prefs
    val scope = rememberCoroutineScope()
    val speedX10 by prefs.playbackSpeedX10.collectAsStateWithLifecycle(initialValue = 10)
    val aspect by prefs.playbackAspect.collectAsStateWithLifecycle(initialValue = "fit")
    val background by prefs.backgroundPlayback.collectAsStateWithLifecycle(initialValue = false)
    val keepScreenOn by prefs.keepScreenOn.collectAsStateWithLifecycle(initialValue = true)
    val loop by prefs.loopEnabled.collectAsStateWithLifecycle(initialValue = false)
    val alwaysFromStart by prefs.alwaysStartFromBeginning.collectAsStateWithLifecycle(initialValue = false)
    val miniOnBack by prefs.miniOnBack.collectAsStateWithLifecycle(initialValue = true)
    val pipAuto by prefs.pipAuto.collectAsStateWithLifecycle(initialValue = true)

    var speedDialogOpen by remember { mutableStateOf(false) }
    var aspectDialogOpen by remember { mutableStateOf(false) }

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            SelectableRow(
                icon = Icons.Outlined.Speed,
                title = stringResource(R.string.settings_playback_speed),
                value = String.format("%.2f×", speedX10 / 10.0),
                onClick = { speedDialogOpen = true },
            )
            SelectableRow(
                icon = Icons.Outlined.PlayCircle,
                title = stringResource(R.string.settings_playback_aspect),
                value = AspectOptions.firstOrNull { it.first == aspect }?.second ?: aspect,
                onClick = { aspectDialogOpen = true },
            )
            BoundSwitchRow(
                icon = Icons.Outlined.PlayCircle,
                title = stringResource(R.string.settings_playback_background),
                subtitle = stringResource(R.string.settings_playback_background_desc),
                checked = background,
                onCheckedChange = { scope.launch { prefs.setBackground(it) } },
            )
            BoundSwitchRow(
                icon = Icons.Outlined.PlayCircle,
                title = stringResource(R.string.settings_mini_on_back),
                subtitle = stringResource(R.string.settings_mini_on_back_desc),
                checked = miniOnBack,
                onCheckedChange = { scope.launch { prefs.setMiniOnBack(it) } },
            )
            BoundSwitchRow(
                icon = Icons.Outlined.PlayCircle,
                title = stringResource(R.string.settings_pip_auto),
                subtitle = stringResource(R.string.settings_pip_auto_desc),
                checked = pipAuto,
                onCheckedChange = { scope.launch { prefs.setPipAuto(it) } },
            )
            BoundSwitchRow(
                icon = Icons.Outlined.PlayCircle,
                title = stringResource(R.string.settings_playback_keep_screen_on),
                subtitle = stringResource(R.string.settings_playback_keep_screen_on_desc),
                checked = keepScreenOn,
                onCheckedChange = { scope.launch { prefs.setKeepScreenOn(it) } },
            )
            BoundSwitchRow(
                icon = Icons.Outlined.PlayCircle,
                title = stringResource(R.string.settings_from_start),
                subtitle = stringResource(R.string.settings_from_start_desc),
                checked = alwaysFromStart,
                onCheckedChange = { scope.launch { prefs.setAlwaysStartFromBeginning(it) } },
            )
            BoundSwitchRow(
                icon = Icons.Outlined.Loop,
                title = stringResource(R.string.settings_playback_loop),
                subtitle = stringResource(R.string.settings_playback_loop_desc),
                checked = loop,
                onCheckedChange = { scope.launch { prefs.setLoop(it) } },
            )
        }
    }

    if (speedDialogOpen) {
        SliderDialog(
            title = stringResource(R.string.settings_playback_speed),
            initial = speedX10,
            valueRange = 5..20,
            formatter = { String.format("%.2f×", it / 10.0) },
            onDismiss = { speedDialogOpen = false },
            onConfirm = {
                scope.launch { prefs.setPlaybackSpeedX10(it) }
                speedDialogOpen = false
            },
        )
    }
    if (aspectDialogOpen) {
        RadioDialog(
            title = stringResource(R.string.settings_playback_aspect),
            options = AspectOptions,
            selected = aspect,
            onDismiss = { aspectDialogOpen = false },
            onSelect = {
                scope.launch { prefs.setPlaybackAspect(it) }
                aspectDialogOpen = false
            },
        )
    }
}

// ─────────────────────────────────────────────────────────────
// 만화·음성
// ─────────────────────────────────────────────────────────────

private val ReaderModeOptions @Composable get() = listOf(
    "ltr" to stringResource(R.string.settings_reader_ltr),
    "rtl" to stringResource(R.string.settings_reader_rtl),
    "vertical" to stringResource(R.string.settings_reader_vertical),
)

private val HitomiLanguageOptions @Composable get() = listOf(
    "korean" to stringResource(R.string.settings_language_ko),
    "japanese" to "日本語",
    "english" to "English",
    "chinese" to "中文",
    "all" to stringResource(R.string.settings_language_all),
)

@Composable
private fun ComicVoiceContent() {
    val prefs = Container.prefs
    val scope = rememberCoroutineScope()
    val mode by prefs.readerMode.collectAsStateWithLifecycle(initialValue = "ltr")
    val volumeKeys by prefs.readerVolumeKeys.collectAsStateWithLifecycle(initialValue = true)
    val online by prefs.comicOnline.collectAsStateWithLifecycle(initialValue = true)
    val lang by prefs.hitomiLanguage.collectAsStateWithLifecycle(initialValue = "korean")
    val audioBg by prefs.audioBackground.collectAsStateWithLifecycle(initialValue = true)
    var modeDialog by remember { mutableStateOf(false) }
    var langDialog by remember { mutableStateOf(false) }
    val site by Net.customSite.collectAsStateWithLifecycle()
    var siteDialog by remember { mutableStateOf(false) }
    if (siteDialog) {
        OnlineSiteDialog(
            initial = site,
            onDismiss = { siteDialog = false },
            onConfirm = {
                Net.setSite(it)
                siteDialog = false
            },
        )
    }
    val hiddenFilters by prefs.hiddenFilters.collectAsStateWithLifecycle(initialValue = emptyList())
    var hiddenDialog by remember { mutableStateOf(false) }
    if (hiddenDialog) com.pengnini.app.ui.comic.HiddenFiltersDialog(onDismiss = { hiddenDialog = false })

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            SelectableRow(
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                title = stringResource(R.string.settings_reader_mode),
                value = ReaderModeOptions.firstOrNull { it.first == mode }?.second ?: mode,
                onClick = { modeDialog = true },
            )
            BoundSwitchRow(
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                title = stringResource(R.string.settings_volume_keys),
                subtitle = stringResource(R.string.settings_volume_keys_desc),
                checked = volumeKeys,
                onCheckedChange = { scope.launch { prefs.setReaderVolumeKeys(it) } },
            )
        }
    }
    SectionCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            BoundSwitchRow(
                icon = Icons.Outlined.Public,
                title = stringResource(R.string.settings_online),
                subtitle = stringResource(R.string.settings_online_desc),
                checked = online,
                onCheckedChange = { scope.launch { prefs.setComicOnline(it) } },
            )
            if (online) {
                SelectableRow(
                    icon = Icons.Outlined.Public,
                    title = stringResource(R.string.settings_online_language),
                    value = HitomiLanguageOptions.firstOrNull { it.first == lang }?.second ?: lang,
                    onClick = { langDialog = true },
                )
                SelectableRow(
                    icon = Icons.Outlined.Public,
                    title = stringResource(R.string.settings_online_site),
                    value = site.ifEmpty { stringResource(R.string.settings_online_site_default) },
                    onClick = { siteDialog = true },
                )
                SelectableRow(
                    icon = Icons.Outlined.VisibilityOff,
                    title = stringResource(R.string.settings_hidden_filters),
                    value = if (hiddenFilters.isEmpty()) stringResource(R.string.settings_none) else stringResource(R.string.settings_count, hiddenFilters.size),
                    onClick = { hiddenDialog = true },
                )
            }
        }
    }
    SectionCard(modifier = Modifier.fillMaxWidth()) {
        BoundSwitchRow(
            icon = Icons.Outlined.Headphones,
            title = stringResource(R.string.settings_audio_background),
            subtitle = stringResource(R.string.settings_audio_background_desc),
            checked = audioBg,
            onCheckedChange = { scope.launch { prefs.setAudioBackground(it) } },
        )
    }

    if (modeDialog) {
        RadioDialog(
            title = stringResource(R.string.settings_reader_mode),
            options = ReaderModeOptions,
            selected = mode,
            onDismiss = { modeDialog = false },
            onSelect = {
                scope.launch { prefs.setReaderMode(it) }
                modeDialog = false
            },
        )
    }
    if (langDialog) {
        RadioDialog(
            title = stringResource(R.string.settings_online_language),
            options = HitomiLanguageOptions,
            selected = lang,
            onDismiss = { langDialog = false },
            onSelect = {
                scope.launch { prefs.setHitomiLanguage(it) }
                langDialog = false
            },
        )
    }
}

// ─────────────────────────────────────────────────────────────
// Gesture
// ─────────────────────────────────────────────────────────────

private val DoubleTapOptions @Composable get() = listOf(
    5 to stringResource(R.string.settings_seconds, 5),
    10 to stringResource(R.string.settings_seconds, 10),
    20 to stringResource(R.string.settings_seconds, 20),
    30 to stringResource(R.string.settings_seconds, 30),
)

@Composable
private fun GestureContent() {
    val prefs = Container.prefs
    val scope = rememberCoroutineScope()
    val seekSec by prefs.gestureSeekSec.collectAsStateWithLifecycle(initialValue = 10)
    val brightness by prefs.gestureBrightness.collectAsStateWithLifecycle(initialValue = true)
    val volume by prefs.gestureVolume.collectAsStateWithLifecycle(initialValue = true)
    val zoom by prefs.gestureZoom.collectAsStateWithLifecycle(initialValue = true)

    var dtDialogOpen by remember { mutableStateOf(false) }

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            SelectableRow(
                icon = Icons.Outlined.Gesture,
                title = stringResource(R.string.settings_gesture_seek_doubletap),
                value = stringResource(R.string.settings_seconds, seekSec),
                onClick = { dtDialogOpen = true },
            )
            BoundSwitchRow(
                icon = Icons.Outlined.Gesture,
                title = stringResource(R.string.settings_gesture_brightness),
                checked = brightness,
                onCheckedChange = { scope.launch { prefs.setGestureBrightness(it) } },
            )
            BoundSwitchRow(
                icon = Icons.Outlined.Gesture,
                title = stringResource(R.string.settings_gesture_volume),
                checked = volume,
                onCheckedChange = { scope.launch { prefs.setGestureVolume(it) } },
            )
            BoundSwitchRow(
                icon = Icons.Outlined.Gesture,
                title = stringResource(R.string.settings_gesture_zoom),
                subtitle = stringResource(R.string.settings_gesture_zoom_desc),
                checked = zoom,
                onCheckedChange = { scope.launch { prefs.setGestureZoom(it) } },
            )
        }
    }

    if (dtDialogOpen) {
        RadioDialog(
            title = stringResource(R.string.settings_gesture_seek_doubletap_time),
            options = DoubleTapOptions,
            selected = seekSec,
            onDismiss = { dtDialogOpen = false },
            onSelect = {
                scope.launch { prefs.setGestureSeekSec(it) }
                dtDialogOpen = false
            },
        )
    }
}

// ─────────────────────────────────────────────────────────────
// Subtitle
// ─────────────────────────────────────────────────────────────

private val SubtitleSizeOptions @Composable get() = listOf(
    "small" to stringResource(R.string.settings_subtitle_small),
    "medium" to stringResource(R.string.settings_subtitle_medium),
    "large" to stringResource(R.string.settings_subtitle_large),
)

@Composable
private fun SubtitleContent() {
    val prefs = Container.prefs
    val scope = rememberCoroutineScope()
    val auto by prefs.subtitleAuto.collectAsStateWithLifecycle(initialValue = true)
    val size by prefs.subtitleSize.collectAsStateWithLifecycle(initialValue = "medium")

    var sizeDialogOpen by remember { mutableStateOf(false) }

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            BoundSwitchRow(
                icon = Icons.Outlined.ClosedCaption,
                title = stringResource(R.string.settings_subtitle_auto),
                subtitle = stringResource(R.string.settings_subtitle_auto_desc),
                checked = auto,
                onCheckedChange = { scope.launch { prefs.setSubtitleAuto(it) } },
            )
            SelectableRow(
                icon = Icons.Outlined.ClosedCaption,
                title = stringResource(R.string.settings_subtitle_size),
                value = SubtitleSizeOptions.firstOrNull { it.first == size }?.second ?: size,
                onClick = { sizeDialogOpen = true },
            )
        }
    }

    if (sizeDialogOpen) {
        RadioDialog(
            title = stringResource(R.string.settings_subtitle_size),
            options = SubtitleSizeOptions,
            selected = size,
            onDismiss = { sizeDialogOpen = false },
            onSelect = {
                scope.launch { prefs.setSubtitleSize(it) }
                sizeDialogOpen = false
            },
        )
    }
}

// ─────────────────────────────────────────────────────────────
// Security (잠금화면)
// ─────────────────────────────────────────────────────────────

@Composable
private fun SecurityContent() {
    val prefs = Container.prefs
    val store = remember { Container.lockStore }
    val scope = rememberCoroutineScope()
    val enabled by prefs.appLockEnabled.collectAsStateWithLifecycle(initialValue = false)
    var hasPattern by remember { mutableStateOf(store.hasPattern()) }

    var registerOpen by remember { mutableStateOf(false) }
    var changeStep by remember { mutableStateOf(0) } // 0=닫힘, 1=현재 확인, 2=새 입력
    var deleteOpen by remember { mutableStateOf(false) }
    var disableOpen by remember { mutableStateOf(false) }
    var pendingEnable by remember { mutableStateOf(false) }

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        BoundSwitchRow(
            icon = Icons.Outlined.Lock,
            title = stringResource(R.string.settings_lock),
            subtitle = stringResource(R.string.settings_lock_desc),
            checked = enabled,
            onCheckedChange = { newVal ->
                if (newVal && !hasPattern) {
                    pendingEnable = true
                    registerOpen = true
                } else if (!newVal && hasPattern) {
                    disableOpen = true // 끄기 전에 현재 패턴 확인
                } else {
                    scope.launch { prefs.setAppLockEnabled(newVal) }
                }
            },
        )
    }
    SectionCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            ListItem(
            colors = cardItemColors(),
            headlineContent = { Text(stringResource(R.string.settings_lock_pattern)) },
                supportingContent = if (hasPattern) ({ Text(stringResource(R.string.settings_lock_registered)) }) else null,
                leadingContent = { Icon(Icons.Outlined.Pattern, null) },
                trailingContent = {
                    // 잠금을 쓰는 중이면 현재 패턴을 확인한 뒤에만 바꾼다.
                    TextButton(onClick = { if (enabled && hasPattern) changeStep = 1 else registerOpen = true }) {
                        Text(if (hasPattern) stringResource(R.string.settings_lock_reset) else stringResource(R.string.settings_register))
                    }
                },
            )
            ListItem(
            colors = cardItemColors(),
            headlineContent = {
                    Text(
                        stringResource(R.string.settings_lock_change),
                        color = if (enabled && hasPattern) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    )
                },
                leadingContent = { Icon(Icons.Outlined.Edit, null) },
                trailingContent = {
                    TextButton(
                        onClick = { changeStep = 1 },
                        enabled = enabled && hasPattern,
                    ) { Text(stringResource(R.string.settings_change)) }
                },
            )
            ListItem(
            colors = cardItemColors(),
            headlineContent = {
                    Text(
                        stringResource(R.string.settings_lock_delete),
                        color = if (enabled && hasPattern) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    )
                },
                leadingContent = { Icon(Icons.Outlined.DeleteForever, null) },
                trailingContent = {
                    TextButton(
                        onClick = { deleteOpen = true },
                        enabled = enabled && hasPattern,
                    ) { Text(stringResource(R.string.settings_delete)) }
                },
            )
        }
    }

    if (registerOpen) {
        PatternRegisterDialog(
            onDismiss = {
                registerOpen = false
                pendingEnable = false
            },
            onConfirm = { p ->
                store.write(p)
                hasPattern = true
                registerOpen = false
                if (pendingEnable) {
                    scope.launch { prefs.setAppLockEnabled(true) }
                    pendingEnable = false
                }
            },
        )
    }
    if (changeStep == 1) {
        PatternConfirmDialog(
            title = stringResource(R.string.settings_lock_confirm),
            onDismiss = { changeStep = 0 },
            onConfirmed = { changeStep = 2 },
        )
    }
    if (changeStep == 2) {
        PatternRegisterDialog(
            onDismiss = { changeStep = 0 },
            onConfirm = { p ->
                store.write(p)
                hasPattern = true
                changeStep = 0
            },
        )
    }
    if (disableOpen) {
        PatternConfirmDialog(
            title = stringResource(R.string.settings_lock_confirm),
            onDismiss = { disableOpen = false },
            onConfirmed = {
                disableOpen = false
                scope.launch { prefs.setAppLockEnabled(false) }
            },
        )
    }
    if (deleteOpen) {
        PatternConfirmDialog(
            title = stringResource(R.string.settings_lock_confirm_delete),
            onDismiss = { deleteOpen = false },
            onConfirmed = {
                store.clear()
                hasPattern = false
                deleteOpen = false
                scope.launch { prefs.setAppLockEnabled(false) }
            },
        )
    }
}

// ─────────────────────────────────────────────────────────────
// System
// ─────────────────────────────────────────────────────────────

/** 앱 화면 방향. 자동 회전은 쓰지 않고 고른 방향으로 고정한다. */
private val OrientationOptions @Composable get() = listOf(
    "portrait" to stringResource(R.string.settings_orientation_portrait),
    "landscape" to stringResource(R.string.settings_orientation_landscape),
)

private val LanguageOptions @Composable get() = listOf(
    "system" to stringResource(R.string.settings_language_system),
    "ko" to stringResource(R.string.settings_language_ko),
    "en" to "English",
)

@Composable
private fun LabContent() {
    val prefs = Container.prefs
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val sharpen by prefs.labSharpen.collectAsStateWithLifecycle(initialValue = false)
    val strength by prefs.labSharpenStrength.collectAsStateWithLifecycle(initialValue = "medium")
    val shaderKey by prefs.labSharpenShader.collectAsStateWithLifecycle(initialValue = "cas")
    val heatmap by prefs.labScriptHeatmap.collectAsStateWithLifecycle(initialValue = false)
    val voiceSync by prefs.labVoiceSync.collectAsStateWithLifecycle(initialValue = HandySync.VOICE_SYNC_OFF)
    val voiceSyncSpeed by prefs.labVoiceSyncSpeed.collectAsStateWithLifecycle(initialValue = 40)
    val defaultCpm by prefs.defaultScriptCpm.collectAsStateWithLifecycle(initialValue = 60)
    var voiceSyncDialogOpen by remember { mutableStateOf(false) }
    val labForum by prefs.labForum.collectAsStateWithLifecycle(initialValue = false)
    val labBypass by prefs.labBypass.collectAsStateWithLifecycle(initialValue = false)
    var strengthDialogOpen by remember { mutableStateOf(false) }
    var shaderDialogOpen by remember { mutableStateOf(false) }
    // 설정 저장은 비동기라, 바꾸자마자 재시작하면 디스크에 닿기 전에 프로세스가 죽을 수 있다.
    // 마지막 쓰기를 붙잡아 두고 재시작 전에 기다린다.
    var pendingWrite by remember { mutableStateOf<Job?>(null) }
    fun write(block: suspend () -> Unit) {
        pendingWrite = scope.launch { block() }
    }

    Text(
        text = stringResource(R.string.settings_lab_notice),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            BoundSwitchRow(
                icon = Icons.Outlined.AutoAwesome,
                title = stringResource(R.string.settings_lab_sharpen),
                subtitle = stringResource(R.string.settings_lab_sharpen_desc),
                checked = sharpen,
                onCheckedChange = { write { prefs.setLabSharpen(it) } },
            )
            if (sharpen) {
                SelectableRow(
                    icon = Icons.Outlined.Category,
                    title = stringResource(R.string.settings_lab_shader),
                    value = SharpenShaderOptions.firstOrNull { it.first == shaderKey }?.second
                        ?: shaderKey,
                    onClick = { shaderDialogOpen = true },
                )
                SelectableRow(
                    icon = Icons.Outlined.Tune,
                    title = stringResource(R.string.settings_lab_strength),
                    value = SharpenStrengthOptions.firstOrNull { it.first == strength }?.second
                        ?: strength,
                    onClick = { strengthDialogOpen = true },
                )
            }
        }
    }

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        BoundSwitchRow(
            icon = Icons.Outlined.Public,
            title = stringResource(R.string.settings_lab_forum),
            subtitle = stringResource(R.string.settings_lab_forum_desc),
            checked = labForum,
            onCheckedChange = { write { prefs.setLabForum(it) } },
        )
    }

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        BoundSwitchRow(
            icon = Icons.Outlined.Shield,
            title = stringResource(R.string.settings_lab_bypass),
            subtitle = stringResource(R.string.settings_lab_bypass_desc),
            checked = labBypass,
            onCheckedChange = { write { prefs.setLabBypass(it) } },
        )
    }

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        BoundSwitchRow(
            icon = Icons.Outlined.BarChart,
            title = stringResource(R.string.settings_lab_heatmap),
            subtitle = stringResource(R.string.settings_lab_heatmap_desc),
            checked = heatmap,
            onCheckedChange = { write { prefs.setLabScriptHeatmap(it) } },
        )
    }

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            SelectableRow(
                icon = Icons.Outlined.Headphones,
                title = stringResource(R.string.settings_lab_voice_sync),
                value = VoiceSyncOptions.firstOrNull { it.first == voiceSync }?.second ?: voiceSync,
                onClick = { voiceSyncDialogOpen = true },
            )
            Text(
                text = stringResource(
                    when (voiceSync) {
                        HandySync.VOICE_SYNC_AUDIO -> R.string.settings_lab_voice_sync_audio_desc
                        HandySync.VOICE_SYNC_DEFAULT -> R.string.settings_lab_voice_sync_default_desc
                        else -> R.string.settings_lab_voice_sync_off_desc
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
            if (voiceSync == HandySync.VOICE_SYNC_AUDIO) {
                VoiceSyncSpeedRow(
                    speed = voiceSyncSpeed,
                    onChange = { write { prefs.setLabVoiceSyncSpeed(it) } },
                )
            }
            if (voiceSync == HandySync.VOICE_SYNC_DEFAULT) {
                DefaultScriptSpeedRow(cpm = defaultCpm, onChange = { write { prefs.setDefaultScriptCpm(it) } })
            }
        }
    }

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        ListItem(
            colors = cardItemColors(),
            headlineContent = { Text(stringResource(R.string.settings_restart)) },
            supportingContent = { Text(stringResource(R.string.settings_restart_desc)) },
            leadingContent = { Icon(Icons.Outlined.RestartAlt, null) },
            modifier = Modifier.clickableRow {
                scope.launch {
                    pendingWrite?.join()
                    // 프로세스를 바로 끝내므로 기기를 먼저 멈추고 보던 위치를 남긴다.
                    Container.playback.sync.stopDevice()
                    Container.playback.close()
                    delay(300)
                    restartApp(context)
                }
            },
        )
    }

    if (voiceSyncDialogOpen) {
        RadioDialog(
            title = stringResource(R.string.settings_lab_voice_sync),
            options = VoiceSyncOptions,
            selected = voiceSync,
            onDismiss = { voiceSyncDialogOpen = false },
            onSelect = {
                write { prefs.setLabVoiceSync(it) }
                voiceSyncDialogOpen = false
            },
        )
    }

    if (shaderDialogOpen) {
        RadioDialog(
            title = stringResource(R.string.settings_lab_shader),
            options = SharpenShaderOptions,
            selected = shaderKey,
            onDismiss = { shaderDialogOpen = false },
            onSelect = {
                write { prefs.setLabSharpenShader(it) }
                shaderDialogOpen = false
            },
        )
    }

    if (strengthDialogOpen) {
        RadioDialog(
            title = stringResource(R.string.settings_lab_strength),
            options = SharpenStrengthOptions,
            selected = strength,
            onDismiss = { strengthDialogOpen = false },
            onSelect = {
                write { prefs.setLabSharpenStrength(it) }
                strengthDialogOpen = false
            },
        )
    }
}

/**
 * 앱을 즉시 다시 띄운다. 실험실 설정 중에는 앱이 뜰 때 한 번만 읽는 값이 있어
 * (기기 미리 연결) 재시작해야 반영된다.
 *
 * 새 화면을 실제로 띄우는 데 성공했을 때만 프로세스를 끝낸다 —
 * 실패했는데 exit까지 하면 앱이 그냥 사라지고 돌아오지 않는다.
 */
private fun restartApp(context: Context) {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        ?: return
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    val launched = runCatching { context.startActivity(intent) }.isSuccess
    if (launched) Runtime.getRuntime().exit(0)
}

private val VoiceSyncOptions @Composable get() = listOf(
    HandySync.VOICE_SYNC_OFF to stringResource(R.string.settings_lab_voice_sync_off),
    HandySync.VOICE_SYNC_AUDIO to stringResource(R.string.settings_lab_voice_sync_audio),
    HandySync.VOICE_SYNC_DEFAULT to stringResource(R.string.settings_lab_voice_sync_default),
)

private val SharpenShaderOptions @Composable get() = listOf(
    "cas" to stringResource(R.string.settings_shader_cas),
    "rcas" to stringResource(R.string.settings_shader_rcas),
    "luma" to stringResource(R.string.settings_shader_luma),
    "unsharp" to stringResource(R.string.settings_shader_unsharp),
)

private val SharpenStrengthOptions @Composable get() = listOf(
    "low" to stringResource(R.string.settings_level_low),
    "medium" to stringResource(R.string.settings_level_medium),
    "high" to stringResource(R.string.settings_level_high),
)

@Composable
private fun SystemContent() {
    val context = LocalContext.current
    val prefs = Container.prefs
    val scope = rememberCoroutineScope()
    val hw by prefs.hwAccel.collectAsStateWithLifecycle(initialValue = true)
    val lang by prefs.language.collectAsStateWithLifecycle(initialValue = "system")
    var langDialogOpen by remember { mutableStateOf(false) }
    val orientation by prefs.orientation.collectAsStateWithLifecycle(initialValue = "landscape")
    var orientationDialogOpen by remember { mutableStateOf(false) }
    var clearedMessage by remember { mutableStateOf<String?>(null) }
    var resetDialogOpen by remember { mutableStateOf(false) }

    SectionCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            BoundSwitchRow(
                icon = Icons.Outlined.Videocam,
                title = stringResource(R.string.settings_video_hw_accel),
                subtitle = stringResource(R.string.settings_video_hw_accel_desc),
                checked = hw,
                onCheckedChange = { scope.launch { prefs.setHwAccel(it) } },
            )
            SelectableRow(
                icon = Icons.Outlined.ScreenRotation,
                title = stringResource(R.string.settings_orientation),
                value = OrientationOptions.firstOrNull { it.first == orientation }?.second ?: orientation,
                onClick = { orientationDialogOpen = true },
            )
            SelectableRow(
                icon = Icons.Outlined.Language,
                title = stringResource(R.string.settings_language),
                value = LanguageOptions.firstOrNull { it.first == lang }?.second ?: lang,
                onClick = { langDialogOpen = true },
            )
            ListItem(
            colors = cardItemColors(),
            headlineContent = { Text(stringResource(R.string.settings_data_clear_library)) },
                supportingContent = {
                    Text(clearedMessage ?: stringResource(R.string.settings_data_clear_library_desc))
                },
                leadingContent = { Icon(Icons.Outlined.DeleteForever, null) },
                trailingContent = {
                    TextButton(onClick = { resetDialogOpen = true }) { Text(stringResource(R.string.settings_reset)) }
                },
            )
            ListItem(
            colors = cardItemColors(),
            headlineContent = { Text(stringResource(R.string.settings_version)) },
                supportingContent = { Text("Pengnini / ${BuildConfig.VERSION_NAME}") },
                leadingContent = { Icon(Icons.Outlined.Info, null) },
            )
        }
    }

    if (orientationDialogOpen) {
        RadioDialog(
            title = stringResource(R.string.settings_orientation),
            options = OrientationOptions,
            selected = orientation,
            onDismiss = { orientationDialogOpen = false },
            onSelect = {
                orientationDialogOpen = false
                scope.launch { prefs.setOrientation(it) }
            },
        )
    }

    if (langDialogOpen) {
        RadioDialog(
            title = stringResource(R.string.settings_language),
            options = LanguageOptions,
            selected = lang,
            onDismiss = { langDialogOpen = false },
            onSelect = {
                langDialogOpen = false
                scope.launch {
                    prefs.setLanguage(it)
                    if (com.pengnini.app.applyAppLocale(context, it)) context.findActivity()?.recreate()
                }
            },
        )
    }

    if (resetDialogOpen) {
        AlertDialog(
            onDismissRequest = { resetDialogOpen = false },
            icon = { Icon(Icons.Outlined.DeleteForever, null) },
            title = { Text(stringResource(R.string.settings_reset_confirm)) },
            text = {
                Text(stringResource(R.string.settings_reset_confirm_desc))
            },
            confirmButton = {
                TextButton(onClick = {
                    resetDialogOpen = false
                    scope.launch {
                        val ok = Container.resetLibrary(context)
                        clearedMessage = context.getString(if (ok) R.string.settings_reset_done else R.string.settings_reset_failed)
                    }
                }) { Text(stringResource(R.string.settings_reset)) }
            },
            dismissButton = {
                TextButton(onClick = { resetDialogOpen = false }) { Text(stringResource(R.string.settings_cancel)) }
            },
        )
    }
}

// ─────────────────────────────────────────────────────────────
// Reusable rows
// ─────────────────────────────────────────────────────────────

@Composable
private fun BoundSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        colors = cardItemColors(),
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        leadingContent = { Icon(icon, null) },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = Tone.track,
                    checkedBorderColor = Tone.track,
                    uncheckedThumbColor = Color.White,
                    uncheckedTrackColor = Tone.s3,
                    uncheckedBorderColor = Tone.s3,
                ),
            )
        },
        modifier = Modifier.clickableRow { onCheckedChange(!checked) },
    )
}

@Composable
private fun SelectableRow(
    icon: ImageVector,
    title: String,
    value: String,
    onClick: () -> Unit,
) {
    ListItem(
        colors = cardItemColors(),
        headlineContent = { Text(title) },
        supportingContent = { Text(value) },
        leadingContent = { Icon(icon, null) },
        trailingContent = {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null)
        },
        modifier = Modifier.clickableRow(onClick),
    )
}

// ─────────────────────────────────────────────────────────────
// Dialogs
// ─────────────────────────────────────────────────────────────

@Composable
private fun SliderDialog(
    title: String,
    initial: Int,
    valueRange: IntRange,
    formatter: (Int) -> String = { it.toString() },
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var value by remember { mutableStateOf(initial.toFloat()) }
    val steps = (valueRange.last - valueRange.first - 1).coerceAtLeast(0)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    formatter(value.roundToInt()),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Slider(
                    colors = androidx.compose.material3.SliderDefaults.colors(inactiveTrackColor = Tone.s3),
                    value = value,
                    onValueChange = { value = it },
                    valueRange = valueRange.first.toFloat()..valueRange.last.toFloat(),
                    steps = steps,
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        formatter(valueRange.first),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        formatter(valueRange.last),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(value.roundToInt()) }) { Text(stringResource(R.string.settings_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

@Composable
private fun RangeSliderDialog(
    title: String,
    initialMin: Int,
    initialMax: Int,
    valueRange: IntRange,
    formatter: (Int, Int) -> String = { a, b -> "$a ~ $b" },
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit,
) {
    var range by remember {
        mutableStateOf(initialMin.toFloat()..initialMax.toFloat())
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    formatter(range.start.roundToInt(), range.endInclusive.roundToInt()),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                RangeSlider(
                    colors = androidx.compose.material3.SliderDefaults.colors(inactiveTrackColor = Tone.s3),
                    value = range,
                    onValueChange = { range = it },
                    valueRange = valueRange.first.toFloat()..valueRange.last.toFloat(),
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "${valueRange.first}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${valueRange.last}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(range.start.roundToInt(), range.endInclusive.roundToInt())
            }) { Text(stringResource(R.string.settings_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

@Composable
private fun <T> RadioDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { (value, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickableRow { onSelect(value) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = value == selected, onClick = { onSelect(value) })
                        Spacer(Modifier.width(8.dp))
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_close)) } },
    )
}

@Composable
private fun PatternRegisterDialog(
    onDismiss: () -> Unit,
    onConfirm: (LockPattern) -> Unit,
) {
    var first by remember { mutableStateOf<LockPattern?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var resetTrigger by remember { mutableStateOf(0) }
    val minMsg = stringResource(R.string.settings_lock_min)
    val mismatchMsg = stringResource(R.string.settings_lock_mismatch_retry)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (first == null) stringResource(R.string.settings_lock_new) else stringResource(R.string.settings_lock_again)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.height(8.dp))
                }
                PatternLock(
                    size = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp - 210.dp).coerceIn(140.dp, 220.dp),
                    resetTrigger = resetTrigger,
                    onComplete = { points ->
                        val p = LockPattern.tryOf(points)
                        when {
                            p == null -> {
                                error = minMsg
                                resetTrigger++
                            }
                            first == null -> {
                                first = p
                                error = null
                                resetTrigger++
                            }
                            first!!.points == p.points -> onConfirm(p)
                            else -> {
                                error = mismatchMsg
                                first = null
                                resetTrigger++
                            }
                        }
                    },
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

@Composable
private fun PatternConfirmDialog(
    title: String,
    onDismiss: () -> Unit,
    onConfirmed: () -> Unit,
) {
    val store = remember { Container.lockStore }
    var error by remember { mutableStateOf(false) }
    var resetTrigger by remember { mutableStateOf(0) }

    LaunchedEffect(error) {
        if (error) {
            delay(500)
            error = false
            resetTrigger++
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    if (error) stringResource(R.string.lock_mismatch) else stringResource(R.string.settings_lock_draw_current),
                    color = if (error) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(12.dp))
                PatternLock(
                    size = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp - 210.dp).coerceIn(140.dp, 220.dp),
                    errorFlash = error,
                    resetTrigger = resetTrigger,
                    onComplete = { points ->
                        val input = LockPattern.tryOf(points)
                        val saved = store.read()
                        if (input != null && saved != null && input.points == saved.points) {
                            onConfirmed()
                        } else {
                            error = true
                        }
                    },
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

@Composable
private fun OnlineSiteDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val host = if (text.isBlank()) "" else Net.parseSite(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_online_site)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.settings_online_site_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    placeholder = { Text("example.com") },
                    isError = host == null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { host?.let(onConfirm) }, enabled = host != null) {
                Text(stringResource(R.string.settings_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

@Composable
private fun HandyKeyDialog(
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    onClear: () -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connection Key") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.settings_handy_key_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    label = { Text("Connection Key") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(text) },
                // 전송 헤더에 실리는 값이라 영문·숫자·기호만 받는다(붙여 넣을 때 섞인 글자 방지).
                enabled = text.trim().let { t -> t.length in 4..32 && t.all { it in '!'..'~' } },
            ) { Text(stringResource(R.string.settings_save)) }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (initial.isNotEmpty()) {
                    TextButton(onClick = onClear) { Text(stringResource(R.string.settings_delete)) }
                }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) }
            }
        },
    )
}

private fun mask(key: String): String {
    if (key.length <= 4) return "****"
    return key.take(4) + "****" + key.takeLast(4)
}

/** 묶음 판 위에 얹는 행은 판의 색을 그대로 비춘다. */
@Composable
private fun cardItemColors() = ListItemDefaults.colors(containerColor = Color.Transparent)
