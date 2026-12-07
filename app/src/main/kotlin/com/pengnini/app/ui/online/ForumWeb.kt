package com.pengnini.app.ui.online

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pengnini.app.R
import com.pengnini.app.data.forum.Forum
import com.pengnini.app.data.forum.PostParser
import com.pengnini.app.data.forum.VideoLinks
import com.pengnini.app.ui.theme.TextSize
import com.pengnini.app.ui.theme.Tone

/** 웹 화면에서 찾은 영상 주소. */
data class FoundMedia(val url: String, val page: String, val stream: Boolean)

/**
 * 앱 안 웹 화면. 로그인([login])이면 로그인 쿠키가 생기는 순간 닫고,
 * 아니면 페이지가 부르는 영상 주소를 모아 아래에 '받기' 버튼으로 보여 준다.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ForumWeb(
    url: String,
    login: Boolean,
    onLoggedIn: () -> Unit,
    onDownload: (FoundMedia) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var page by remember { mutableStateOf(url) }
    var progress by remember { mutableStateOf(0) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var canBack by remember { mutableStateOf(false) }
    var listOpen by remember { mutableStateOf(false) }
    val found = remember { mutableStateListOf<FoundMedia>() }
    var done by remember { mutableStateOf(false) }

    fun add(u: String, from: String) {
        if (login || u.startsWith("blob:") || u.startsWith("data:")) return
        if (found.any { it.url == u }) return
        found += FoundMedia(u, from, VideoLinks.isStream(u))
    }

    fun checkLogin() {
        if (login && !done && Forum.loggedInCookie()) {
            done = true
            onLoggedIn()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // 뒤로가기는 먼저 웹 화면 안에서 뒤로, 더 갈 곳이 없으면 닫는다.
        BackHandler {
            val w = web
            if (w != null && w.canGoBack()) w.goBack() else onDismiss()
        }
        Column(Modifier.fillMaxSize().background(Tone.bg).statusBarsPadding().navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, stringResource(R.string.action_close)) }
                IconButton(onClick = { web?.goBack() }, enabled = canBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back))
                }
                Text(
                    PostParser.hostOf(page),
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontSize = TextSize.support,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!login) {
                    IconButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }
                    }) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.online_open_browser)) }
                }
            }
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            CookieManager.getInstance().setAcceptCookie(true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.setSupportMultipleWindows(false)
                            settings.mediaPlaybackRequiresUserGesture = true
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val s = request.url.scheme
                                    return s != "http" && s != "https" // 앱 열기(intent: 등)는 막는다
                                }

                                override fun onPageStarted(view: WebView, u: String, favicon: Bitmap?) {
                                    page = u
                                    canBack = view.canGoBack()
                                }

                                override fun onPageFinished(view: WebView, u: String) {
                                    page = u
                                    canBack = view.canGoBack()
                                    checkLogin()
                                    if (!login) view.evaluateJavascript(FIND_VIDEO_JS) { r -> parseJsList(r).forEach { add(it, u) } }
                                }

                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                    val u = request.url.toString()
                                    if (isMedia(u)) view.post { add(u, page) }
                                    return null
                                }

                                override fun doUpdateVisitedHistory(view: WebView, u: String, isReload: Boolean) {
                                    page = u
                                    canBack = view.canGoBack()
                                    checkLogin()
                                }
                            }
                            webChromeClient = object : android.webkit.WebChromeClient() {
                                override fun onProgressChanged(view: WebView, newProgress: Int) {
                                    progress = newProgress
                                    // 재생 버튼을 누른 뒤에야 주소가 정해지는 곳이 있어 진행 중에도 한 번씩 훑는다.
                                    if (!login && newProgress == 100) {
                                        view.postDelayed({
                                            view.evaluateJavascript(FIND_VIDEO_JS) { r -> parseJsList(r).forEach { add(it, page) } }
                                        }, 1500)
                                    }
                                }
                            }
                            setDownloadListener { u, _, _, mime, _ ->
                                if (mime.orEmpty().startsWith("video/") || isMedia(u)) add(u, page)
                            }
                            loadUrl(url)
                            web = this
                        }
                    },
                )
            }
            if (!login) {
                FoundBar(
                    found = found,
                    open = listOpen,
                    onToggle = { listOpen = !listOpen },
                    onPick = onDownload,
                    onRescan = {
                        web?.evaluateJavascript(FIND_VIDEO_JS) { r -> parseJsList(r).forEach { add(it, page) } }
                    },
                )
            } else {
                Text(
                    stringResource(R.string.online_login_tip),
                    fontSize = TextSize.caption,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            CookieManager.getInstance().flush()
            web?.apply {
                stopLoading()
                destroy()
            }
        }
    }
}

@Composable
private fun FoundBar(
    found: List<FoundMedia>,
    open: Boolean,
    onToggle: () -> Unit,
    onPick: (FoundMedia) -> Unit,
    onRescan: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Tone.s1).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (found.isEmpty()) stringResource(R.string.online_found_none) else stringResource(R.string.online_found_n, found.size),
                modifier = Modifier.weight(1f),
                fontSize = TextSize.support,
            )
            TextButton(onClick = onRescan) { Text(stringResource(R.string.online_find_again)) }
            if (found.isNotEmpty()) {
                FilledTonalButton(onClick = onToggle) {
                    Icon(Icons.Outlined.Download, null)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.online_download_found))
                }
            }
        }
        if (open && found.isNotEmpty()) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(found.reversed(), key = { it.url }) { m ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                PostParser.fileName(m.url).ifEmpty { m.url },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = TextSize.support,
                            )
                            Text(
                                if (m.stream) stringResource(R.string.online_stream_unsupported) else PostParser.hostOf(m.url),
                                maxLines = 1,
                                fontSize = TextSize.caption,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = { onPick(m) }, enabled = !m.stream) { Text(stringResource(R.string.online_download)) }
                    }
                }
            }
        } else {
            Text(
                stringResource(R.string.online_found_tip),
                fontSize = TextSize.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun isMedia(u: String): Boolean {
    val path = u.substringBefore('?').substringBefore('#').lowercase()
    val ext = path.substringAfterLast('.', "")
    return ext in PostParser.VIDEO_EXT || ext == "m3u8" || ext == "mpd"
}

/** 페이지의 video 요소가 가리키는 주소들(JSON 배열 문자열로 돌아온다). */
private const val FIND_VIDEO_JS = """(function(){var s=[];document.querySelectorAll('video,video source,source[type^="video"]').forEach(function(v){var u=v.currentSrc||v.src;if(u)s.push(u);});return s;})()"""

private fun parseJsList(r: String?): List<String> {
    if (r.isNullOrBlank() || r == "null") return emptyList()
    return Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(r).map { it.groupValues[1].replace("\\/", "/") }
        .filter { it.startsWith("http") }.toList()
}

/**
 * 웹 화면에서 찾은 주소를 받을 때 붙일 머리말(같은 세션으로 보이게).
 * 쿠키는 여기 넣지 않는다 — 받을 때 요청 주소마다 그 주소의 쿠키만 붙인다(다른 서버로 새지 않게).
 */
fun headersFor(m: FoundMedia): Map<String, String> = mapOf("User-Agent" to Forum.userAgent, "Referer" to m.page)
