package com.pengnini.app.ui.online

import android.app.Application
import android.net.Uri
import android.webkit.CookieManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pengnini.app.Container
import com.pengnini.app.data.forum.Downloads
import com.pengnini.app.data.forum.Forum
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

    data class DetailState(val topic: Forum.Topic, val data: Forum.Detail? = null, val loading: Boolean = true, val error: Boolean = false)

    /** 화면에 띄울 짧은 알림. [retry]가 있으면 '덮어쓰기' 같은 버튼을 단다. */
    data class Message(val text: Int, val arg: String = "", val action: Int? = null, val retry: (() -> Unit)? = null)

    val login = MutableStateFlow<Login>(Login.Checking)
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

    fun logout() {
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
        detail.value = DetailState(t)
        viewModelScope.launch {
            val d = runCatching { Forum.detail(t.id) }.getOrNull()
            if (detail.value?.topic?.id != t.id) return@launch
            detail.value = if (d != null) DetailState(d.topic.copy(image = d.topic.image ?: t.image), d, loading = false)
            else DetailState(t, loading = false, error = true)
        }
    }

    fun closeDetail() {
        detail.value = null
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

    fun saveVideo(topicId: Int, title: String, base: String, url: String, headers: Map<String, String> = emptyMap(), overwrite: Boolean = false) {
        val tree = folder.value
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                Downloads.enqueue(topicId, title, base, url, tree, headers, overwrite)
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
                        saveVideo(topicId, title, base, url, headers, overwrite = true)
                    },
                )
            }
        }
    }

    fun emit(m: Message) {
        _messages.tryEmit(m)
    }
}
