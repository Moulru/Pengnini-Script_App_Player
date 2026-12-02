package com.pengnini.app.ui.comic

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.pengnini.app.Container
import com.pengnini.app.data.db.BookEntity
import com.pengnini.app.data.library.MediaScanner
import com.pengnini.app.data.library.MediaTypes
import com.pengnini.app.data.library.NaturalOrder
import com.pengnini.app.data.media.ArchiveCache
import com.pengnini.app.data.media.ArchivePage
import com.pengnini.app.data.media.SmbImage
import com.pengnini.app.data.online.Online
import com.pengnini.app.data.online.Urls
import com.pengnini.app.data.smb.SmbManager
import com.pengnini.app.ui.common.UserData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 쪽 하나. [model]은 Coil이 바로 받는 데이터(content Uri, ArchivePage, SmbImage, URL). */
data class ReaderPage(val model: Any, val ratio: Float?)

data class ReaderUi(
    val title: String = "",
    val pages: List<ReaderPage> = emptyList(),
    val startPage: Int = 0,
    val loading: Boolean = true,
    val error: String? = null,
)

/**
 * 만화 뷰어 상태. 로컬 폴더·압축 파일·SMB·온라인을 같은 쪽 목록 하나로 바꿔 화면은 출처를 모른다.
 * 라우트 인자: `src`=local|online, `key`=책 URI 또는 갤러리 번호.
 */
class ReaderViewModel(app: Application, handle: SavedStateHandle) : AndroidViewModel(app) {
    private val src: String = handle["src"] ?: "local"
    private val key: String = Uri.decode(handle["key"] ?: "")

    /** 이어보기 저장 키. 온라인은 `출처:번호`. */
    private val progressKey = if (src == "hitomi") "hitomi:$key" else key

    private val _ui = MutableStateFlow(ReaderUi())
    val ui: StateFlow<ReaderUi> = _ui

    val mode: StateFlow<String> = Container.prefs.readerMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, "ltr")
    val volumeKeys: StateFlow<Boolean> = Container.prefs.readerVolumeKeys
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    private var saveJob: Job? = null

    init {
        if (src != "hitomi") ArchiveCache.retain(key)
        load()
    }

    fun load() {
        _ui.value = ReaderUi(loading = true)
        viewModelScope.launch {
            try {
                val (title, pages) = withContext(Dispatchers.IO) {
                    if (src == "hitomi") hitomiPages(key.toInt()) else localPages(key)
                }
                if (pages.isEmpty()) {
                    _ui.value = ReaderUi(title = title, loading = false, error = "empty")
                    return@launch
                }
                val fromStart = Container.prefs.alwaysStartFromBeginning.first()
                val start = if (fromStart) 0 else Container.libraryRepo.progressOf(progressKey).toInt()
                _ui.value = ReaderUi(title, pages, start.coerceIn(0, pages.lastIndex), loading = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.value = ReaderUi(loading = false, error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    private suspend fun localPages(uri: String): Pair<String, List<ReaderPage>> {
        val repo = Container.libraryRepo
        val book = repo.getBook(uri) ?: return "" to emptyList()
        val title = repo.customTitleOf(uri) ?: book.title
        val pages: List<ReaderPage> = when {
            book.kind == BookEntity.KIND_ZIP -> {
                val zip = ArchiveCache.get(getApplication(), Container.smbManager, uri)
                if (book.pageCount != zip.entries.size) repo.setBookPageCount(uri, zip.entries.size)
                zip.entries.map { ReaderPage(ArchivePage(uri, it.name), null) }
            }
            SmbManager.isSmb(uri) -> Container.smbManager.list(uri)
                .filter { !it.isDirectory && MediaTypes.isImage(it.name) }
                .sortedWith(compareBy(NaturalOrder) { it.name })
                .map { ReaderPage(SmbImage(SmbManager.childUri(uri, it.name)), null) }
            else -> safImages(book)
        }
        return title to pages
    }

    /** SAF 폴더의 이미지 목록. 스캔과 같은 커서 한 번으로 끝낸다. */
    private fun safImages(book: BookEntity): List<ReaderPage> {
        val tree = Uri.parse(book.folderUri)
        val dirId = DocumentsContract.getDocumentId(Uri.parse(book.uri))
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId)
        val out = ArrayList<Pair<String, String>>()
        getApplication<Application>().contentResolver
            .query(children, MediaScanner.DOC_PROJECTION, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    if (MediaTypes.isImage(name)) {
                        out += name to DocumentsContract.buildDocumentUriUsingTree(tree, id).toString()
                    }
                }
            }
        return out.sortedWith(compareBy(NaturalOrder) { it.first }).map { ReaderPage(Uri.parse(it.second), null) }
    }

    private suspend fun hitomiPages(id: Int): Pair<String, List<ReaderPage>> {
        val g = Online.api.gallery(id)
        val gg = Online.gg.get()
        onlineFiles = g.files
        onlineRules = gg
        startRuleRefresh()
        return g.title to g.files.map { f -> ReaderPage(Urls.image(gg, f.hash), f.ratio) }
    }

    private var onlineFiles: List<com.pengnini.app.data.online.ImageFile> = emptyList()
    private var onlineRules: com.pengnini.app.data.online.GG.State? = null
    private var ruleJob: Job? = null

    /**
     * 이미지 서버 규칙(gg.js)은 사이트가 주기적으로 바꾼다. 오래 읽는 동안 바뀌면 아직 안 불러온 쪽이
     * 404가 나므로 4분마다 확인해 바뀌었을 때만 주소를 다시 만든다.
     */
    private fun startRuleRefresh() {
        if (ruleJob != null) return
        ruleJob = viewModelScope.launch {
            while (true) {
                delay(4 * 60_000L)
                applyRules(force = false)
            }
        }
    }

    private suspend fun applyRules(force: Boolean) {
        val fresh = try {
            Online.gg.get(force)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        val old = onlineRules
        if (old != null && fresh.b == old.b && fresh.cases == old.cases && fresh.defaultO == old.defaultO) return
        onlineRules = fresh
        val cur = _ui.value
        _ui.value = cur.copy(
            pages = onlineFiles.map { f -> ReaderPage(Urls.image(fresh, f.hash), f.ratio) },
            startPage = cur.startPage,
        )
    }

    /** 온라인 쪽을 못 불러왔을 때 이미지 서버 규칙을 새로 받는다. */
    suspend fun refreshRules() = applyRules(force = true)

    val isOnline: Boolean get() = src == "hitomi"

    /** 쪽 이동 시 이어보기 위치를 저장(1초 디바운스 — 빠르게 넘길 때 DB 쓰기를 줄인다). */
    fun onPage(page: Int) {
        lastPage = page
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(1000)
            Container.libraryRepo.setLastPosition(progressKey, progressValue(page))
        }
    }

    private var lastPage = -1

    /** 마지막 쪽까지 봤으면 다음엔 처음부터. */
    private fun progressValue(page: Int): Long = if (page >= _ui.value.pages.lastIndex) 0L else page.toLong()

    fun setMode(m: String) {
        viewModelScope.launch { Container.prefs.setReaderMode(m) }
    }

    override fun onCleared() {
        super.onCleared()
        if (src != "hitomi") ArchiveCache.release(key)
        // 디바운스 대기 중이던 저장이 화면을 닫으며 취소되므로 마지막 쪽을 따로 남긴다.
        if (lastPage >= 0) UserData.setProgress(progressKey, progressValue(lastPage))
    }
}
