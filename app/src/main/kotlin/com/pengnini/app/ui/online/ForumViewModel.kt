package com.pengnini.app.ui.online

import android.app.Application
import android.net.Uri
import android.webkit.CookieManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pengnini.app.Container
import com.pengnini.app.data.forum.Downloads
import com.pengnini.app.data.forum.Forum
import com.pengnini.app.data.forum.ForumAuth
import com.pengnini.app.data.forum.LinkState
import com.pengnini.app.data.forum.Resolver
import com.pengnini.app.data.forum.VideoLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 온라인 영상 화면 상태. 실험실에서 켜고 이 화면을 열기 전에는 아무 요청도 보내지 않는다. */
class ForumViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Container.prefs

    sealed interface Login {
        data object Checking : Login
        data object Out : Login
        data class In(val name: String) : Login
        data object Error : Login
    }

    data class ListState(
        val items: List<Forum.Topic> = emptyList(),
        val page: Int = 0,
        val loading: Boolean = false,
        val error: Boolean = false,
        val noCategory: Boolean = false,
        val end: Boolean = false,
    )

    data class DetailState(
        val topic: Forum.Topic,
        val data: Forum.Detail? = null,
        val loading: Boolean = true,
        val error: Boolean = false,
        /** 영상 링크마다 받을 주소를 찾은 결과(링크 주소 → 상태). */
        val links: Map<String, LinkState> = emptyMap(),
    )

    /** 전체 받기에서 항목 하나: 이 이름으로 스크립트·영상을 받는다. */
    data class Pick(val base: String, val scripts: List<Forum.FileLink>, val media: Resolver.Media?)

    /** 화면에 띄울 짧은 알림. [retry]가 있으면 '덮어쓰기' 같은 버튼을 단다. */
    data class Message(val text: Int, val arg: String = "", val action: Int? = null, val retry: (() -> Unit)? = null)

    val login = MutableStateFlow<Login>(Login.Checking)

    /** Chrome으로 로그인(기기 코드) 진행 상태. */
    sealed interface KeyLogin {
        data object Idle : KeyLogin
        data object Starting : KeyLogin
        data class Waiting(val code: String, val url: String) : KeyLogin
    }
    val keyLogin = MutableStateFlow<KeyLogin>(KeyLogin.Idle)
    private var keyJob: Job? = null
    val sort = MutableStateFlow(Forum.Sort.LATEST)
    val include = MutableStateFlow<List<String>>(emptyList())
    val exclude = MutableStateFlow<List<String>>(emptyList())
    val searchText = MutableStateFlow("")
    val query = MutableStateFlow("")
    val list = MutableStateFlow(ListState())
    val tags = MutableStateFlow<List<Forum.Tag>?>(null)
    val detail = MutableStateFlow<DetailState?>(null)
    val folder: StateFlow<String> = prefs.forumFolder.stateIn(viewModelScope, SharingStarted.Eagerly, "")

    private val _messages = MutableSharedFlow<Message>(extraBufferCapacity = 4)
    val messages: SharedFlow<Message> = _messages

    val tasks = Downloads.tasks
    val doneTopics = Downloads.doneTopics

    private var started = false
    private var listJob: Job? = null

    /** 화면을 처음 열 때 한 번. */
    fun start() {
        if (started) return
        started = true
        viewModelScope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Downloads.load() }
            sort.value = Forum.Sort.entries.firstOrNull { it.key == prefs.forumSort.first() } ?: Forum.Sort.LATEST
            include.value = prefs.forumInclude.first()
            exclude.value = prefs.forumExclude.first()
            checkLogin()
        }
    }

    fun checkLogin() {
        login.value = Login.Checking
        viewModelScope.launch {
            login.value = try {
                Forum.currentUser()?.let { Login.In(it) } ?: Login.Out
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Login.Error
            }
            if (login.value is Login.In) refresh()
        }
    }

    fun onLoggedIn() {
        CookieManager.getInstance().flush()
        checkLogin()
    }

    /**
     * 패스키·보안 키로 2단계 인증을 거는 계정은 앱 안 웹 화면에서 로그인할 수 없다(웹 화면이 패스키를 못 씀).
     * 코드를 받아 Chrome에서 승인하게 하고, 승인될 때까지 기다린다.
     */
    fun startKeyLogin() {
        keyJob?.cancel()
        keyLogin.value = KeyLogin.Starting
        keyJob = viewModelScope.launch {
            val d = try {
                ForumAuth.start()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                keyLogin.value = KeyLogin.Idle
                emit(Message(com.pengnini.app.R.string.online_key_failed, e.message ?: e.javaClass.simpleName))
                return@launch
            }
            keyLogin.value = KeyLogin.Waiting(d.userCode, d.url)
            while (true) {
                kotlinx.coroutines.delay(d.intervalMs)
                val r = try {
                    ForumAuth.poll(d)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 잠깐 끊긴 연결·요청 한도는 다음 차례에 다시 묻는다. 만료는 poll이 알려 준다.
                    if (System.currentTimeMillis() > d.expiresAt) ForumAuth.Poll.Expired else ForumAuth.Poll.Pending
                }
                when (r) {
                    ForumAuth.Poll.Pending -> continue
                    ForumAuth.Poll.Done -> {
                        keyLogin.value = KeyLogin.Idle
                        emit(Message(com.pengnini.app.R.string.online_key_done))
                        checkLogin()
                    }
                    ForumAuth.Poll.Denied -> {
                        keyLogin.value = KeyLogin.Idle
                        emit(Message(com.pengnini.app.R.string.online_key_denied))
                    }
                    ForumAuth.Poll.Expired -> {
                        keyLogin.value = KeyLogin.Idle
                        emit(Message(com.pengnini.app.R.string.online_key_expired))
                    }
                }
                break
            }
        }
    }

    fun cancelKeyLogin() {
        keyJob?.cancel()
        keyJob = null
        keyLogin.value = KeyLogin.Idle
    }

    fun logout() {
        // Chrome 로그인 키는 앱에서 지우고 게시판에서도 폐기한다.
        ForumAuth.signOut()
        Forum.logout()
        list.value = ListState()
        tags.value = null
        login.value = Login.Out
    }

    fun refresh() {
        listJob?.cancel()
        list.value = ListState(loading = true)
        load(0)
    }

    fun loadMore() {
        val s = list.value
        if (s.loading || s.end || s.error || login.value !is Login.In) return
        list.update { it.copy(loading = true) }
        load(s.page + 1)
    }

    private fun load(page: Int) {
        listJob = viewModelScope.launch {
            try {
                val q = query.value
                val r = if (q.isBlank()) {
                    Forum.list(sort.value, include.value, exclude.value, page)
                } else {
                    Forum.search(q, include.value, exclude.value, sort.value, page)
                }
                list.update { s ->
                    val seen = s.items.mapTo(HashSet()) { it.id }
                    val merged = if (page == 0) r.topics else s.items + r.topics.filter { it.id !in seen }
                    s.copy(items = merged, page = page, loading = false, error = false, end = !r.more)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Forum.NoCategory) {
                list.update { it.copy(loading = false, noCategory = true, end = true) }
            } catch (e: Exception) {
                if (e is Forum.HttpError && (e.code == 403 || e.code == 401)) {
                    login.value = Login.Out
                }
                list.update { it.copy(loading = false, error = true) }
            }
        }
    }

    fun retry() {
        list.update { it.copy(error = false) }
        if (list.value.items.isEmpty()) refresh() else loadMore()
    }

    fun setSort(s: Forum.Sort) {
        if (s == sort.value) return
        sort.value = s
        viewModelScope.launch { prefs.setForumSort(s.key) }
        refresh()
    }

    /** 태그 누르기: 없음 → 포함 → 제외 → 없음. */
    fun cycleTag(name: String) {
        when (name) {
            in include.value -> {
                include.update { it - name }
                exclude.update { it + name }
            }
            in exclude.value -> exclude.update { it - name }
            else -> include.update { it + name }
        }
        saveTags()
    }

    fun includeOnly(name: String) {
        exclude.update { it - name }
        if (name !in include.value) include.update { it + name }
        saveTags()
    }

    fun excludeTag(name: String) {
        include.update { it - name }
        if (name !in exclude.value) exclude.update { it + name }
        saveTags()
    }

    fun removeTag(name: String) {
        include.update { it - name }
        exclude.update { it - name }
        saveTags()
    }

    fun clearTags() {
        include.value = emptyList()
        exclude.value = emptyList()
        saveTags()
    }

    private fun saveTags() {
        viewModelScope.launch { prefs.setForumTags(include.value, exclude.value) }
        refresh()
    }

    fun loadTags() {
        if (tags.value != null) return
        viewModelScope.launch {
            tags.value = runCatching { Forum.tags() }.getOrNull()
        }
    }

    fun submitQuery(q: String) {
        searchText.value = q
        if (q.trim() == query.value) return
        query.value = q.trim()
        refresh()
    }

    fun open(t: Forum.Topic) {
        resolveJob?.cancel()
        detail.value = DetailState(t)
        viewModelScope.launch {
            val d = runCatching { Forum.detail(t.id) }.getOrNull()
            if (detail.value?.topic?.id != t.id) return@launch
            detail.value = if (d != null) DetailState(d.topic.copy(image = d.topic.image ?: t.image), d, loading = false)
            else DetailState(t, loading = false, error = true)
            if (d != null) resolveLinks(t.id, d.videos.map { it.url })
        }
    }

    fun closeDetail() {
        resolveJob?.cancel()
        detail.value = null
    }

    /** 이번 실행 동안 찾아 둔 링크(같은 글을 다시 열면 바로 보이게). 실패는 남기지 않는다. */
    private val linkCache = HashMap<String, LinkState>()
    private val MAX_RESOLVE = 30
    private var resolveJob: Job? = null

    /** 글의 영상 링크들을 바로 받을 수 있는 주소로 바꿔 둔다 — 받기 버튼만 눌러도 받아지게. */
    private fun resolveLinks(topicId: Int, urls: List<String>) {
        val all = urls.filter { !VideoLinks.paid(it) && !VideoLinks.unlikely(it) }.distinct()
        val targets = all.take(MAX_RESOLVE)
        if (targets.isEmpty()) return
        // 너무 많으면 앞쪽만 미리 찾고, 나머지는 '찾는 중'에 영영 머물지 않게 브라우저로 열도록 둔다.
        val rest = all.drop(MAX_RESOLVE)
        setLinks(topicId) { m ->
            m + targets.associateWith { linkCache[it] ?: LinkState.Resolving } + rest.associateWith { linkCache[it] ?: LinkState.Browser }
        }
        resolveJob = viewModelScope.launch {
            val gate = Semaphore(3)
            targets.filter { linkCache[it] == null }.forEach { url ->
                launch {
                    gate.withPermit {
                        val st = when (val r = Resolver.resolve(url)) {
                            is Resolver.Result.Found -> LinkState.Found(r.media)
                            Resolver.Result.Browser -> LinkState.Browser
                            is Resolver.Result.Failed -> LinkState.Failed(r.error)
                        }
                        if (st !is LinkState.Failed) linkCache[url] = st
                        setLinks(topicId) { it + (url to st) }
                    }
                }
            }
        }
    }

    fun retryLink(url: String) {
        val id = detail.value?.topic?.id ?: return
        linkCache.remove(url)
        setLinks(id) { it + (url to LinkState.Resolving) }
        viewModelScope.launch {
            val st = when (val r = Resolver.resolve(url)) {
                is Resolver.Result.Found -> LinkState.Found(r.media)
                Resolver.Result.Browser -> LinkState.Browser
                is Resolver.Result.Failed -> LinkState.Failed(r.error)
            }
            if (st !is LinkState.Failed) linkCache[url] = st
            setLinks(id) { it + (url to st) }
        }
    }

    private fun setLinks(topicId: Int, f: (Map<String, LinkState>) -> Map<String, LinkState>) {
        detail.update { s -> if (s?.topic?.id == topicId) s.copy(links = f(s.links)) else s }
    }

    fun setFolder(uri: Uri) {
        runCatching {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        viewModelScope.launch { prefs.setForumFolder(uri.toString()) }
    }

    fun saveScript(topicId: Int, base: String, files: List<Forum.FileLink>, overwrite: Boolean = false) {
        val tree = folder.value
        if (files.isEmpty()) return
        viewModelScope.launch {
            emit(Message(com.pengnini.app.R.string.dl_script_working))
            when (val r = Downloads.saveScript(topicId, base, files, tree, overwrite)) {
                is Downloads.ScriptResult.Saved -> emit(
                    Message(if (r.converted) com.pengnini.app.R.string.dl_script_saved_single else com.pengnini.app.R.string.dl_script_saved, r.name),
                )
                Downloads.ScriptResult.Exists -> emit(
                    Message(com.pengnini.app.R.string.dl_exists, "$base.funscript", com.pengnini.app.R.string.dl_overwrite) {
                        saveScript(topicId, base, files, overwrite = true)
                    },
                )
                Downloads.ScriptResult.NoFolder -> emit(Message(com.pengnini.app.R.string.dl_no_folder))
                Downloads.ScriptResult.Invalid -> emit(Message(com.pengnini.app.R.string.dl_script_invalid))
                is Downloads.ScriptResult.Failed -> emit(Message(com.pengnini.app.R.string.dl_failed, r.error))
            }
        }
    }

    /** 찾아 둔 파일을 받는다(영상). */
    fun saveMedia(topicId: Int, title: String, base: String, m: Resolver.Media, overwrite: Boolean = false) {
        saveVideo(topicId, title, base, m.url, headersOf(m), overwrite, m.source, m.mega, m.quality, m.name.ifEmpty { null })
    }

    /** 찾아 둔 파일을 스크립트로 저장한다(스크립트 파일 또는 스크립트 묶음 zip). */
    fun saveMediaScript(topicId: Int, base: String, m: Resolver.Media) {
        saveScript(topicId, base, listOf(Forum.FileLink(m.name.ifEmpty { "script.funscript" }, m.url, m.mega, m.size)))
    }

    private fun headersOf(m: Resolver.Media): Map<String, String> =
        m.referer?.let { mapOf("Referer" to it) } ?: emptyMap()

    /**
     * 여러 항목을 한 번에: 영상은 받기 목록에 넣고 스크립트는 저장한다.
     * 이미 있는 파일은 덮어쓰지 않고 건너뛴다(한 번에 받을 때 확인 창이 줄줄이 뜨지 않게).
     */
    fun downloadAll(topicId: Int, title: String, picks: List<Pick>, needBrowser: Int, finding: Int = 0) {
        val tree = folder.value
        viewModelScope.launch {
            // 폴더가 없으면 영상만 줄에 들어가 줄줄이 실패하고 스크립트에서야 알려 줬다 — 먼저 확인한다.
            if (!withContext(Dispatchers.IO) { Downloads.canWrite(tree) }) {
                emit(Message(com.pengnini.app.R.string.dl_no_folder))
                return@launch
            }
            var videos = 0
            var scripts = 0
            var skipped = 0
            var failed = 0
            for (p in picks) {
                val m = p.media ?: continue
                val r = withContext(Dispatchers.IO) {
                    Downloads.enqueue(topicId, title, p.base, m.url, tree, headersOf(m), false, m.source, m.mega, m.quality, m.name.ifEmpty { null })
                }
                if (r == Downloads.Added.QUEUED) videos++ else skipped++
            }
            for (p in picks) {
                if (p.scripts.isEmpty()) continue
                when (Downloads.saveScript(topicId, p.base, p.scripts, tree, false)) {
                    is Downloads.ScriptResult.Saved -> scripts++
                    Downloads.ScriptResult.Exists -> skipped++
                    Downloads.ScriptResult.NoFolder -> {
                        emit(Message(com.pengnini.app.R.string.dl_no_folder))
                        return@launch
                    }
                    else -> failed++
                }
            }
            val app = getApplication<Application>()
            val text = buildString {
                append(app.getString(com.pengnini.app.R.string.dl_batch_summary, videos, scripts))
                if (skipped > 0) append(" · ").append(app.getString(com.pengnini.app.R.string.dl_batch_skipped, skipped))
                if (failed > 0) append(" · ").append(app.getString(com.pengnini.app.R.string.dl_batch_failed, failed))
                if (needBrowser > 0) append(" · ").append(app.getString(com.pengnini.app.R.string.dl_batch_browser, needBrowser))
                if (finding > 0) append(" · ").append(app.getString(com.pengnini.app.R.string.dl_batch_finding, finding))
            }
            emit(Message(com.pengnini.app.R.string.plain_text, text))
        }
    }

    fun saveVideo(
        topicId: Int,
        title: String,
        base: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        overwrite: Boolean = false,
        source: String? = null,
        mega: String? = null,
        quality: Int = 0,
        hint: String? = null,
    ) {
        val tree = folder.value
        viewModelScope.launch {
            if (!withContext(Dispatchers.IO) { Downloads.canWrite(tree) }) {
                emit(Message(com.pengnini.app.R.string.dl_no_folder))
                return@launch
            }
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                Downloads.enqueue(topicId, title, base, url, tree, headers, overwrite, source, mega, quality, hint)
            }
            when (r) {
                Downloads.Added.QUEUED -> emit(Message(com.pengnini.app.R.string.dl_video_queued, base))
                Downloads.Added.ALREADY_QUEUED -> emit(Message(com.pengnini.app.R.string.dl_already_queued))
                Downloads.Added.EXISTS -> emit(
                    Message(
                        com.pengnini.app.R.string.dl_exists,
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Downloads.existingVideo(tree, base) } ?: base,
                        com.pengnini.app.R.string.dl_overwrite,
                    ) {
                        saveVideo(topicId, title, base, url, headers, overwrite = true, source, mega, quality, hint)
                    },
                )
            }
        }
    }

    fun emit(m: Message) {
        _messages.tryEmit(m)
    }
}
