package com.pengnini.app.ui.online

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pengnini.app.R
import com.pengnini.app.data.forum.Forum
import com.pengnini.app.data.forum.PostParser
import com.pengnini.app.data.forum.Resolver
import com.pengnini.app.data.forum.VideoLinks
import com.pengnini.app.data.forum.WebHttp
import com.pengnini.app.ui.theme.TextSize
import com.pengnini.app.ui.theme.Tone
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 앱 안 웹 화면. 대화상자 창이 아니라 앱 화면 맨 위 층([BrowserHost])에 그린다
 * — 대화상자 안의 웹 화면은 아래에 붙는 메뉴(position: fixed), 선택 목록, 새 창, 전체 화면 영상이
 * 제대로 뜨지 않는 경우가 많았다.
 */
object Browser {
    class Request(
        val url: String,
        /** 로그인 화면: 로그인 쿠키가 생기면 저절로 닫는다. */
        val login: Boolean = false,
        /** 찾은 영상을 받기. */
        val onVideo: (Resolver.Media) -> Unit = {},
        /** 찾은 스크립트(또는 스크립트 묶음)를 받기. */
        val onScript: (Resolver.Media) -> Unit = {},
        val onClose: () -> Unit = {},
    )

    private val _request = MutableStateFlow<Request?>(null)
    val request: StateFlow<Request?> = _request

    fun open(r: Request) {
        _request.value = r
    }

    fun close() {
        val r = _request.value ?: return
        _request.value = null
        WebHttp.flush()
        r.onClose()
    }

    /** 떠 있는 받기 버튼 자리(열 때마다 같은 곳에). */
    internal var fabPos: Offset? = null
}

/** 앱 맨 위 층. 웹 화면 요청이 있을 때만 그린다. */
@Composable
fun BrowserHost() {
    val r by Browser.request.collectAsStateWithLifecycle()
    r?.let { key(it) { BrowserScreen(it) } }
}

/** 웹 화면에서 찾은 파일. [analyzed]는 페이지를 분석해 찾은 것(이름·해상도가 정확). */
private data class Found(val media: Resolver.Media, val stream: Boolean, val analyzed: Boolean)

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun BrowserScreen(req: Browser.Request) {
    // 실험실 접속 차단 우회: 지금 상태(VPN 켜짐 등)에 맞춰 웹 화면 경로를 정한 뒤 연다.
    remember(req) { com.pengnini.app.data.online.Bypass.applyWebView() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(req.url) }
    var progress by remember { mutableStateOf(0) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var popup by remember { mutableStateOf<WebView?>(null) }
    var popupPage by remember { mutableStateOf("") }
    var custom by remember { mutableStateOf<View?>(null) }
    var customCb by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var panel by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Resolver.Media?>(null) }
    var analyzing by remember { mutableStateOf(false) }
    val found = remember { mutableStateListOf<Found>() }
    val holder = remember { object { var analyzed = ""; var job: Job? = null; var done = false } }

    fun add(m: Resolver.Media, analyzed: Boolean) {
        if (req.login || m.url.startsWith("blob:") || m.url.startsWith("data:")) return
        val i = found.indexOfFirst { it.media.url == m.url }
        if (i >= 0) {
            if (analyzed && !found[i].analyzed) found[i] = Found(m, VideoLinks.isStream(m.url), true)
            return
        }
        found += Found(m, VideoLinks.isStream(m.url), analyzed)
    }

    /** 지금 페이지를 앱에서 직접 읽어 받을 파일을 찾는다(웹 화면에서 누르지 않아도 해상도별 주소가 잡히게). */
    fun analyze(u: String, force: Boolean = false) {
        if (req.login || (!force && u == holder.analyzed) || !u.startsWith("http")) return
        holder.analyzed = u
        holder.job?.cancel()
        holder.job = scope.launch {
            delay(500)
            analyzing = true
            val r = Resolver.resolve(u)
            analyzing = false
            if (r is Resolver.Result.Found) {
                r.media.filter { it.kind != Resolver.Kind.OTHER }.forEach { add(it, analyzed = true) }
            }
        }
    }

    fun mediaOf(u: String, from: String) = Resolver.media(u, PostParser.fileName(u), null, -1, group = u, source = from, referer = from)

    fun scanJs(view: WebView, from: String) {
        view.evaluateJavascript(FIND_MEDIA_JS) { r -> parseJsList(r).filter(::isMedia).forEach { add(mediaOf(it, from), false) } }
    }

    fun checkLogin() {
        if (req.login && !holder.done && Forum.loggedInCookie()) {
            holder.done = true
            Browser.close()
        }
    }

    fun closePopup() {
        popup?.let { w ->
            w.stopLoading()
            w.destroy()
        }
        popup = null
        popupPage = ""
    }

    fun onDownload(u: String, disposition: String?, mime: String?, length: Long, from: String) {
        if (u.startsWith("blob:") || u.startsWith("data:")) {
            Toast.makeText(context, R.string.web_blob, Toast.LENGTH_LONG).show()
            panel = true
            return
        }
        val parsed = Forum.parseUrl(u)
        val name = parsed?.queryParameter("download_filename")
            ?: PostParser.fileName(u).takeIf { PostParser.extOf(it).isNotEmpty() && PostParser.extOf(it) != "php" }
            ?: URLUtil.guessFileName(u, disposition, mime)
        val better = disposition?.let { Regex("""filename\*?=(?:UTF-8'')?"?([^";]+)""", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
            ?.let { Uri.decode(it) }
        val m = Resolver.media(u, better ?: name, mime, length, group = u, source = from, referer = from)
        add(m, analyzed = true)
        ask = m
    }

    /** 웹 화면 하나(본 창·새 창) 설정. */
    fun setup(w: WebView, isPopup: Boolean) {
        w.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(w, true)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        // 다른 스레드(요청 가로채기)에서 읽을 현재 주소.
        val current = object { @Volatile var url: String = req.url }
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                val s = u.scheme
                if (s == "http" || s == "https") return false
                // 앱 열기 주소(intent:)는 막되, 웹으로 대신 열 주소가 있으면 그리로.
                if (s == "intent") {
                    runCatching { Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME) }.getOrNull()
                        ?.getStringExtra("browser_fallback_url")?.takeIf { it.startsWith("http") }?.let { view.loadUrl(it) }
                }
                return true
            }

            override fun onPageStarted(view: WebView, u: String, favicon: Bitmap?) {
                current.url = u
                if (isPopup) popupPage = u else {
                    page = u
                    canBack = view.canGoBack()
                    canForward = view.canGoForward()
                }
            }

            override fun onPageFinished(view: WebView, u: String) {
                current.url = u
                if (isPopup) popupPage = u else {
                    page = u
                    canBack = view.canGoBack()
                    canForward = view.canGoForward()
                    checkLogin()
                }
                if (!req.login) {
                    scanJs(view, u)
                    analyze(u)
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, u: String, isReload: Boolean) {
                current.url = u
                if (isPopup) return
                page = u
                canBack = view.canGoBack()
                canForward = view.canGoForward()
                checkLogin()
                // 한 페이지 안에서 주소만 바뀌는 사이트(목록 안 파일 넘기기 등)도 다시 분석.
                analyze(u)
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url.toString()
                if (!req.login && isMedia(u)) {
                    val from = current.url
                    view.post { add(mediaOf(u, from), false) }
                }
                return null
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (!isPopup) progress = newProgress
                // 재생 버튼을 누른 뒤에야 주소가 정해지는 곳이 있어 다 읽은 뒤 한 번 더 훑는다.
                if (!req.login && newProgress == 100) view.postDelayed({ scanJs(view, current.url) }, 1500)
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                // 누르지도 않았는데 뜨는 창(광고)은 막는다. 누른 창은 위에 겹쳐 열고, 닫으면 원래 페이지로.
                if (!isUserGesture) return false
                closePopup()
                val p = WebView(view.context)
                setup(p, isPopup = true)
                popup = p
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                transport.webView = p
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                if (window == popup) closePopup()
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                customCb?.onCustomViewHidden()
                custom = view
                customCb = callback
            }

            override fun onHideCustomView() {
                custom = null
                customCb = null
            }
        }
        // 사이트 안의 받기 버튼을 누르면 바로 '받을까요?'를 묻는다.
        w.setDownloadListener { u, _, disposition, mime, length ->
            onDownload(u, disposition, mime, length, current.url)
        }
    }

    BackHandler {
        when {
            custom != null -> {
                customCb?.onCustomViewHidden()
                custom = null
                customCb = null
            }
            panel -> panel = false
            popup != null -> popup?.let { if (it.canGoBack()) it.goBack() else closePopup() }
            web?.canGoBack() == true -> web?.goBack()
            else -> Browser.close()
        }
    }

    Box(Modifier.fillMaxSize().background(Tone.bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp)) {
                IconButton(onClick = { Browser.close() }) { Icon(Icons.Outlined.Close, stringResource(R.string.action_close)) }
                IconButton(onClick = { web?.goBack() }, enabled = canBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back))
                }
                IconButton(onClick = { web?.goForward() }, enabled = canForward) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowForward, stringResource(R.string.web_forward))
                }
                Text(
                    PostParser.hostOf(page),
                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = TextSize.support,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(onClick = { web?.reload() }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.web_reload)) }
                if (!req.login) {
                    IconButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }
                    }) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.online_open_browser)) }
                }
            }
            Box(Modifier.fillMaxWidth().padding(top = 0.dp)) {
                if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            setup(this, isPopup = false)
                            loadUrl(req.url)
                            web = this
                        }
                    },
                )
                // 사용자가 누른 새 창: 원래 페이지 위에 겹친다(닫으면 원래 페이지 그대로).
                popup?.let { p ->
                    key(p) {
                        Column(Modifier.fillMaxSize().background(Tone.bg)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().background(Tone.s1).padding(horizontal = 4.dp),
                            ) {
                                IconButton(onClick = { closePopup() }) { Icon(Icons.Outlined.Close, stringResource(R.string.action_close)) }
                                Text(
                                    stringResource(R.string.web_popup) + " · " + PostParser.hostOf(popupPage),
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontSize = TextSize.support,
                                )
                            }
                            AndroidView(modifier = Modifier.weight(1f).fillMaxWidth(), factory = { p })
                        }
                    }
                }
            }
            if (req.login) {
                Text(
                    stringResource(R.string.online_login_tip),
                    fontSize = TextSize.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        if (!req.login) {
            val count = found.count { !it.stream && !it.media.preview }
            DraggableFab(count = count, busy = analyzing, onClick = { panel = true })
            AnimatedVisibility(visible = panel, enter = fadeIn(), exit = fadeOut()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { panel = false },
                )
            }
            AnimatedVisibility(
                visible = panel,
                enter = slideInVertically { it },
                exit = slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                FoundPanel(
                    found = found,
                    analyzing = analyzing,
                    onClose = { panel = false },
                    onRescan = {
                        web?.let { scanJs(it, page) }
                        popup?.let { scanJs(it, popupPage) }
                        analyze(page, force = true)
                    },
                    onPick = { m ->
                        when (m.kind) {
                            Resolver.Kind.SCRIPT, Resolver.Kind.ARCHIVE -> req.onScript(m)
                            else -> req.onVideo(m)
                        }
                    },
                )
            }
        }

        // 전체 화면 영상.
        custom?.let { v ->
            key(v) {
                AndroidView(factory = { v }, modifier = Modifier.fillMaxSize().background(Color.Black))
            }
        }
    }

    ask?.let { m ->
        val ok = m.kind != Resolver.Kind.OTHER
        AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text(stringResource(if (ok) R.string.web_ask_title else R.string.web_unsupported)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(m.name.ifEmpty { PostParser.fileName(m.url) }, fontWeight = FontWeight.Bold)
                    Text(
                        listOfNotNull(
                            kindLabel(m),
                            m.quality.takeIf { it > 0 }?.let { "${it}p" },
                            m.size.takeIf { it > 0 }?.let(::sizeText),
                            m.host,
                        ).joinToString(" · "),
                        fontSize = TextSize.caption,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                if (ok) {
                    TextButton(onClick = {
                        ask = null
                        if (m.kind == Resolver.Kind.VIDEO) req.onVideo(m) else req.onScript(m)
                    }) { Text(stringResource(R.string.online_download)) }
                }
            },
            dismissButton = { TextButton(onClick = { ask = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            holder.job?.cancel()
            customCb?.onCustomViewHidden()
            WebHttp.flush()
            popup?.destroy()
            web?.apply {
                stopLoading()
                destroy()
            }
        }
    }
}

/** 끌어서 옮길 수 있는 받기 버튼. 놓으면 가까운 옆 가장자리에 붙는다. */
@Composable
private fun DraggableFab(count: Int, busy: Boolean, onClick: () -> Unit) {
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        val size = 58.dp
        val sizePx = with(density) { size.toPx() }
        val margin = with(density) { 12.dp.toPx() }
        val maxX = (constraints.maxWidth - sizePx - margin).coerceAtLeast(margin)
        val maxY = (constraints.maxHeight - sizePx - margin).coerceAtLeast(margin)
        var pos by remember { mutableStateOf(Browser.fabPos ?: Offset(maxX, maxY * 0.62f)) }
        fun clamp(o: Offset) = Offset(o.x.coerceIn(margin, maxX), o.y.coerceIn(margin, maxY))
        val p = clamp(pos)
        Box(
            Modifier
                .offset { IntOffset(p.x.roundToInt(), p.y.roundToInt()) }
                .size(size)
                .pointerInput(maxX, maxY) {
                    detectDragGestures(
                        onDragEnd = {
                            // 가까운 쪽 가장자리로 붙인다(화면 가운데를 가리지 않게).
                            val snapped = clamp(pos).let { o -> o.copy(x = if (o.x + sizePx / 2 < (maxX + sizePx) / 2) margin else maxX) }
                            pos = snapped
                            Browser.fabPos = snapped
                        },
                    ) { change, drag ->
                        change.consume()
                        pos = clamp(pos + drag)
                    }
                },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .shadow(8.dp, CircleShape)
                    .clip(CircleShape)
                    .background(if (count > 0) Tone.accent else Tone.s2)
                    .clickable(onClick = onClick),
                contentAlignment = Alignment.Center,
            ) {
                if (busy && count == 0) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = Tone.text)
                } else {
                    Icon(Icons.Outlined.Download, stringResource(R.string.online_download_found), tint = if (count > 0) Tone.bg else Tone.text)
                }
            }
            if (count > 0) {
                Badge(Modifier.align(Alignment.TopEnd)) { Text("$count") }
            }
        }
    }
}

@Composable
private fun FoundPanel(
    found: List<Found>,
    analyzing: Boolean,
    onClose: () -> Unit,
    onRescan: () -> Unit,
    onPick: (Resolver.Media) -> Unit,
) {
    // 분석으로 찾은 것 → 해상도 높은 것 → 미리보기·스트리밍은 뒤로.
    val list = found.withIndex().sortedWith(
        compareBy<IndexedValue<Found>>(
            { if (it.value.stream) 2 else if (it.value.media.preview) 1 else 0 },
            { if (it.value.analyzed) 0 else 1 },
            { -it.value.media.quality },
            { -it.index },
        ),
    ).map { it.value }
    Surface(
        color = Tone.s1,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        // 가로 화면(높이가 낮음)에서 목록 380dp + 머리글이 화면을 넘어 위쪽 닫기 버튼이 잘렸다.
        modifier = Modifier.fillMaxWidth()
            .heightIn(max = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.85f).dp),
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (found.isEmpty()) stringResource(R.string.web_found_none) else stringResource(R.string.web_found_n, found.size),
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                if (analyzing) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                }
                TextButton(onClick = onRescan) { Text(stringResource(R.string.online_find_again)) }
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, stringResource(R.string.action_close)) }
            }
            Text(
                stringResource(if (analyzing) R.string.web_analyzing else R.string.web_found_tip),
                fontSize = TextSize.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp, bottom = 6.dp),
            )
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(list, key = { it.media.url }) { f ->
                    val m = f.media
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    ) {
                        Icon(
                            if (m.kind == Resolver.Kind.VIDEO) Icons.Outlined.Movie else Icons.Outlined.Description,
                            null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                m.name.ifEmpty { PostParser.fileName(m.url) }.ifEmpty { m.url },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = TextSize.support,
                            )
                            Text(
                                if (f.stream) stringResource(R.string.online_stream_unsupported)
                                else listOfNotNull(
                                    m.quality.takeIf { it > 0 }?.let { "${it}p" },
                                    m.size.takeIf { it > 0 }?.let(::sizeText),
                                    stringResource(R.string.web_preview).takeIf { m.preview },
                                    kindLabel(m).takeIf { m.kind != Resolver.Kind.VIDEO },
                                    m.host,
                                ).joinToString(" · "),
                                maxLines = 1,
                                fontSize = TextSize.caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(
                            onClick = { onPick(m) },
                            enabled = !f.stream && m.kind != Resolver.Kind.OTHER,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp),
                        ) { Text(stringResource(R.string.online_download)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun kindLabel(m: Resolver.Media): String? = when (m.kind) {
    Resolver.Kind.VIDEO -> null
    Resolver.Kind.SCRIPT -> stringResource(R.string.web_kind_script)
    Resolver.Kind.ARCHIVE -> stringResource(R.string.web_kind_archive)
    Resolver.Kind.OTHER -> null
}

fun sizeText(b: Long): String = when {
    b >= 1L shl 30 -> String.format(java.util.Locale.US, "%.1f GB", b / 1073741824.0)
    b >= 1L shl 20 -> String.format(java.util.Locale.US, "%.0f MB", b / 1048576.0)
    else -> String.format(java.util.Locale.US, "%.0f KB", b / 1024.0)
}

/** 영상(또는 스트리밍 목록) 주소인지. 경로 끝의 / 는 무시한다(…/영상.mp4/ 꼴로 주는 곳이 있다). */
private fun isMedia(u: String): Boolean {
    val path = u.substringBefore('?').substringBefore('#').trimEnd('/').lowercase()
    val ext = path.substringAfterLast('.', "")
    return ext in PostParser.VIDEO_EXT || ext == "m3u8" || ext == "mpd"
}

/** 페이지의 영상 요소와 영상 파일 링크(JSON 배열 문자열로 돌아온다). */
private const val FIND_MEDIA_JS = """(function(){var s=[];function a(u){if(u&&typeof u==='string'&&u.indexOf('http')===0)s.push(u);}
document.querySelectorAll('video,video source,source').forEach(function(v){a(v.currentSrc||v.src);});
document.querySelectorAll('a[href]').forEach(function(e){var h=e.href;if(/\.(mp4|webm|mkv|mov|m4v)(\/|\?|#|$)/i.test(h))a(h);});
return s;})()"""

private fun parseJsList(r: String?): List<String> {
    if (r.isNullOrBlank() || r == "null") return emptyList()
    return Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(r).map { it.groupValues[1].replace("\\/", "/") }
        .filter { it.startsWith("http") }.distinct().toList()
}
