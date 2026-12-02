package com.pengnini.app.ui.comic

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pengnini.app.Container
import com.pengnini.app.data.db.BookItem
import com.pengnini.app.data.db.HitomiSavedEntity
import com.pengnini.app.data.online.ComicFilters
import com.pengnini.app.data.online.GalleryBlock
import com.pengnini.app.data.online.HiddenFilters
import com.pengnini.app.data.online.HitomiApi
import com.pengnini.app.data.online.Online
import com.pengnini.app.data.online.Sort
import com.pengnini.app.data.online.Suggestion
import com.pengnini.app.data.online.Term
import com.pengnini.app.ui.common.InjectedText
import com.pengnini.app.ui.common.SimpleSort
import com.pengnini.app.ui.common.collectTags
import com.pengnini.app.ui.common.searchSort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** 만화 탭 상단 구분: 내 만화 / 온라인 / 온라인에서 저장한 것. */
enum class ComicSource { LOCAL, ONLINE, SAVED }

/** 온라인 목록 상태. 한 번에 [PAGE]개씩 이어 붙인다. */
data class OnlineState(
    val items: List<GalleryBlock> = emptyList(),
    /** 처음 요청하기 전 첫 화면에 '결과 없음'이 깜빡이지 않게 true로 시작한다. */
    val loading: Boolean = true,
    val error: String? = null,
    val total: Int? = null,
    val end: Boolean = false,
    /** 지금까지 훑은 작품 수(숨긴 것 포함). 보이는 항목이 안 늘어도 이어서 부를 수 있게 한다. */
    val scanned: Int = 0,
    /** 여러 쪽을 훑었는데 전부 숨겨졌다 — 계속 찾을지는 사용자가 정한다. */
    val stalled: Boolean = false,
)

@OptIn(FlowPreview::class)
class ComicViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = Container.libraryRepo
    private val prefs = Container.prefs
    private val savedDao = Container.db.hitomiSavedDao()

    val source = MutableStateFlow(ComicSource.LOCAL)
    val search = MutableStateFlow("")
    val favOnly = MutableStateFlow(false)

    val sort: StateFlow<SimpleSort> = prefs.comicSort.map { SimpleSort.of(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SimpleSort.ADDED_DESC)
    val onlineEnabled: StateFlow<Boolean> = prefs.comicOnline
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    /** 거르지 않은 전체 목록. */
    val allBooks: StateFlow<List<BookItem>?> = repo.books
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val loaded: StateFlow<Boolean> = allBooks.map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val books: StateFlow<List<BookItem>> = combine(
        allBooks,
        search.debounce { if (it.isEmpty()) 0L else 250L },
        favOnly,
        sort,
    ) { list, q, fav, s ->
        list.orEmpty().searchSort(
            q, fav, s,
            title = { it.displayTitle }, tags = { it.tags }, fav = { it.favorite },
            rating = { it.rating }, added = { it.book.addedAt },
        )
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allTags: StateFlow<List<String>> = allBooks.map { l -> collectTags(l.orEmpty().asSequence().map { it.tags }) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setSort(s: SimpleSort) {
        viewModelScope.launch { prefs.setComicSort(s.key) }
    }

    // ───────────── 온라인 ─────────────

    /** 언어: 설정 언어 ↔ 전체 를 칩 하나로 오간다. */
    val allLanguages = MutableStateFlow(false)
    val popular = MutableStateFlow(false)
    /** 확정된 검색어(검색창 엔터/태그 탭). 입력 중인 [search]와 분리해 타이핑마다 요청하지 않는다. */
    val query = MutableStateFlow("")

    private val _online = MutableStateFlow(OnlineState())
    val hidden: StateFlow<List<String>> = prefs.hiddenFilters
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val favorites: StateFlow<List<String>> = prefs.favoriteFilters
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 화면용 목록. 숨김 필터를 바꾸면 다시 받지 않고 바로 반영된다. */
    val online: StateFlow<OnlineState> = combine(_online, hidden) { st, h ->
        val f = HiddenFilters(h)
        st.copy(items = st.items.filterNot { f.hides(it) })
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OnlineState())

    fun setHidden(filter: String, on: Boolean) {
        viewModelScope.launch { prefs.setHiddenFilter(ComicFilters.normalize(filter), on) }
    }

    fun setFavorite(q: String, on: Boolean) {
        viewModelScope.launch { prefs.setFavoriteFilter(q, on) }
    }

    /** 입력 중인 마지막 낱말의 자동완성. 확정한 검색어와 같거나 내 만화를 볼 때는 비운다. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val suggestions: StateFlow<List<Suggestion>> = combine(search, source, query) { s, src, q ->
        if (src == ComicSource.LOCAL || s.trim() == q) "" else s.substringAfterLast(' ')
    }.distinctUntilChanged()
        .debounce { if (it.isEmpty()) 0L else 250L }
        .flatMapLatest { ComicFilters.suggest(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 검색창 글자를 밖에서 바꿀 때 쓰는 신호(자동완성 선택 등). 새 객체일 때마다 한 번 적용된다. */
    val injected = MutableStateFlow<InjectedText?>(null)

    fun setSearchText(text: String) {
        search.value = text
        injected.value = InjectedText(text)
    }

    /** 입력 중인 마지막 낱말을 고른 후보로 바꾼다. 제외(-) 표시는 유지. */
    fun acceptSuggestion(s: Suggestion) {
        val cur = search.value
        val last = cur.substringAfterLast(' ')
        val minus = if (last.startsWith("-")) "-" else ""
        setSearchText(cur.dropLast(last.length) + minus + s.tag.term + " ")
    }

    val savedIds: StateFlow<Set<Int>> = savedDao.observeIds().map { it.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    /** 아직 읽지 못했으면 null. */
    val saved: StateFlow<List<GalleryBlock>?> = savedDao.observeAll().map { list ->
        list.mapNotNull { runCatching { GalleryBlock.fromJson(JSONObject(it.json)) }.getOrNull() }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private var ids: IntArray? = null
    private var rangeAddress: String? = null
    private var offset = 0
    private var job: Job? = null

    init {
        // 설정에서 기본 언어를 바꾸면 이미 받은 목록을 새 언어로 다시 받는다.
        viewModelScope.launch {
            prefs.hitomiLanguage.drop(1).collect {
                if (!allLanguages.value && _online.value.items.isNotEmpty() && prefs.comicOnline.first()) refresh()
            }
        }
    }

    fun submitQuery(q: String) {
        query.value = q.trim()
        // 검색창 글자도 맞춰 둔다 — 어긋나면 자동완성이 결과를 다시 덮는다.
        setSearchText(query.value)
        refresh()
    }

    fun toggleLanguage() {
        allLanguages.value = !allLanguages.value
        refresh()
    }

    fun togglePopular() {
        popular.value = !popular.value
        refresh()
    }

    /** 처음부터 다시. 온라인 탭을 처음 열 때도 이걸로 시작한다. */
    fun refresh() {
        job?.cancel()
        ids = null
        rangeAddress = null
        offset = 0
        _online.value = OnlineState(loading = true)
        loadMore(force = true)
    }

    fun ensureStarted() {
        if (job == null || _online.value.items.isEmpty() && !_online.value.loading && _online.value.error == null) refresh()
    }

    fun loadMore(force: Boolean = false) {
        val st = _online.value
        if (!force && (st.loading || st.end || st.error != null || st.stalled)) return
        if (!force) _online.value = st.copy(loading = true)
        job = viewModelScope.launch {
            try {
                val lang = if (allLanguages.value) "all" else prefs.hitomiLanguage.first()
                val sort = if (popular.value) Sort.POP_WEEK else Sort.ADDED
                val terms = Term.parseQuery(query.value)
                var tries = 0
                while (true) {
                val (page, total) = if (terms.isEmpty()) {
                    // 검색어가 없으면 전체 목록을 내려받지 않고 Range로 필요한 만큼만 읽는다.
                    val addr = rangeAddress ?: Online.api.address(
                        HitomiApi.SearchState(language = lang, orderby = sort.orderby, orderbykey = sort.key),
                    ).also { rangeAddress = it }
                    Online.api.nozomiPage(addr, offset, PAGE)
                } else {
                    val all = ids ?: Online.api.search(terms, lang, sort).also { ids = it }
                    val end = minOf(all.size, offset + PAGE)
                    (if (offset >= end) IntArray(0) else all.copyOfRange(offset, end)) to all.size
                }
                val blocks = Online.blocks(page)
                // 성공한 뒤에 넘긴다 — 실패했을 때 다시 시도하면 같은 쪽을 다시 받게.
                offset += page.size
                val cur = _online.value
                val base = if (force && tries == 0) emptyList() else cur.items
                // 목록이 밀리면(새 작품 등록·순위 변동) 다음 쪽에 이미 받은 작품이 섞인다 — 같은 키는 목록을 죽인다.
                val seen = base.mapTo(HashSet()) { it.id }
                val end = page.isEmpty() || offset >= total
                val f = HiddenFilters(hidden.value)
                val anyVisible = blocks.any { !f.hides(it) }
                tries++
                // 한 쪽이 통째로 숨겨졌으면 조금 더 훑되, 끝없이 요청하지 않게 몇 쪽에서 멈춘다.
                val more = !anyVisible && !end && tries < MAX_HIDDEN_PAGES
                _online.value = cur.copy(
                    items = base + blocks.filter { seen.add(it.id) },
                    loading = more,
                    error = null,
                    total = total,
                    end = end,
                    scanned = offset,
                    stalled = !anyVisible && !end && !more,
                )
                if (!more) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive() // 새 검색으로 바뀌어 끊긴 요청의 오류를 새 목록에 쓰지 않는다
                _online.value = _online.value.copy(loading = false, error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** 숨김 때문에 멈춘 목록을 이어서 찾는다. */
    fun continueSearch() {
        _online.value = _online.value.copy(stalled = false)
        loadMore()
    }

    fun retry() {
        _online.value = _online.value.copy(error = null)
        if (_online.value.items.isEmpty()) refresh() else loadMore()
    }

    private val saveLock = Mutex()

    /** 화면 값은 늦게 따라오므로 실제 저장 상태를 보고, 빠르게 두 번 눌러도 누른 순서대로 처리한다. */
    fun toggleSaved(block: GalleryBlock) {
        viewModelScope.launch {
            saveLock.withLock {
                if (savedDao.exists(block.id)) {
                    savedDao.delete(block.id)
                } else {
                    savedDao.upsert(HitomiSavedEntity(block.id, block.toJson().toString(), System.currentTimeMillis()))
                }
            }
        }
    }

    private companion object {
        const val PAGE = 25
        const val MAX_HIDDEN_PAGES = 5
    }
}
