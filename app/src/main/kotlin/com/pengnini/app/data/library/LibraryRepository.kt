package com.pengnini.app.data.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.room.withTransaction
import com.pengnini.app.data.db.AudioWorkItem
import com.pengnini.app.data.db.BookEntity
import com.pengnini.app.data.db.BookItem
import com.pengnini.app.data.db.FolderCount
import com.pengnini.app.data.db.FolderDao
import com.pengnini.app.data.db.FolderEntity
import com.pengnini.app.data.db.PengniniDatabase
import com.pengnini.app.data.db.VideoDao
import com.pengnini.app.data.db.VideoEntity
import com.pengnini.app.data.db.VideoUserDataDao
import com.pengnini.app.data.db.VideoUserDataEntity
import com.pengnini.app.data.db.VoiceFolderEntity
import com.pengnini.app.data.media.CoverCache
import com.pengnini.app.data.media.ThumbnailCache
import com.pengnini.app.data.media.ZipUri
import com.pengnini.app.data.secure.SmbCredential
import com.pengnini.app.data.secure.SmbCredentialStore
import com.pengnini.app.data.smb.SmbManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

enum class LibraryViewMode { GRID, LIST }

class LibraryRepository(
    private val db: PengniniDatabase,
    private val folderDao: FolderDao,
    private val videoDao: VideoDao,
    private val userDataDao: VideoUserDataDao,
    private val scanner: MediaScanner,
    private val smbCredentials: SmbCredentialStore,
    private val smb: SmbManager,
    private val context: Context,
) {
    private val bookDao = db.bookDao()
    private val audioDao = db.audioDao()
    private val voiceFolderDao = db.voiceFolderDao()

    val folders: Flow<List<FolderEntity>> = folderDao.observeAll()
    val videos: Flow<List<VideoEntity>> = videoDao.observeAll()
    val books: Flow<List<BookItem>> = bookDao.observeAll()
    val audioWorks: Flow<List<AudioWorkItem>> = audioDao.observeWorks()

    fun audioWork(uri: String): Flow<AudioWorkItem?> = audioDao.observeWork(uri)
    fun audioTracks(workUri: String) = audioDao.observeTracks(workUri)
    suspend fun getAudioTracks(workUri: String) = audioDao.getTracks(workUri)
    suspend fun getBook(uri: String) = bookDao.get(uri)
    suspend fun setBookPageCount(uri: String, count: Int) = bookDao.setPageCount(uri, count)

    /** 등록 폴더별 (영상, 만화, 음성) 수 — 폴더 탭 요약용. */
    val folderCounts: Flow<Map<String, Triple<Int, Int, Int>>> = combine(
        videoDao.observeCounts(),
        bookDao.observeCounts(),
        audioDao.observeCounts(),
    ) { v, b, a ->
        fun List<FolderCount>.map() = associate { it.folderUri to it.n }
        val vm = v.map()
        val bm = b.map()
        val am = a.map()
        (vm.keys + bm.keys + am.keys).associateWith { Triple(vm[it] ?: 0, bm[it] ?: 0, am[it] ?: 0) }
    }

    /** 음성 폴더로 지정한 폴더와 그 안의 트랙 수. */
    val voiceFolders: Flow<List<VoiceFolder>> = combine(
        voiceFolderDao.observeAll(),
        folders,
        audioDao.observeWorks(),
    ) { list, roots, works ->
        list.mapNotNull { v ->
            val root = roots.firstOrNull { it.uri == v.rootUri } ?: return@mapNotNull null
            VoiceFolder(
                identity = v.identity,
                label = (root.displayName ?: shortFolderName(root.uri)) + "/" + v.path,
                trackCount = works.filter { it.work.folderUri == v.rootUri && MediaScanner.isUnder(it.work.path, v.path) }
                    .sumOf { it.work.trackCount },
                rootUri = v.rootUri,
                path = v.path,
                isNetwork = SmbManager.isSmb(v.rootUri),
                lastScannedAt = root.lastScannedAt,
            )
        }.sortedBy { it.label.lowercase() }
    }

    /**
     * 폴더를 음성 폴더로 지정하거나 해제하고, 그 폴더가 걸친 등록 폴더를 다시 스캔한다.
     * @param dirUri 지정할 폴더. 등록 폴더 자체면 [rootUri]와 같다.
     */
    suspend fun setVoiceFolder(
        rootUri: String,
        dirUri: String,
        path: String,
        on: Boolean,
        matchScripts: Boolean,
        multiExt: Boolean,
        onProgress: (Int) -> Unit,
    ): Int {
        val identity = if (dirUri == rootUri) folderIdentity(rootUri) else fileIdentity(dirUri)
        if (on) voiceFolderDao.insert(VoiceFolderEntity(identity, rootUri, path)) else voiceFolderDao.delete(identity)
        return rescanAround(identity, rootUri, matchScripts, multiExt, onProgress)
    }

    suspend fun unsetVoiceFolder(
        folder: VoiceFolder,
        matchScripts: Boolean,
        multiExt: Boolean,
        onProgress: (Int) -> Unit,
    ): Int {
        voiceFolderDao.delete(folder.identity)
        return rescanAround(folder.identity, folder.rootUri, matchScripts, multiExt, onProgress)
    }

    private suspend fun rescanAround(
        identity: String,
        rootUri: String,
        matchScripts: Boolean,
        multiExt: Boolean,
        onProgress: (Int) -> Unit,
    ): Int {
        var total = 0
        folderDao.getAll().sortedBy { it.addedAt }.filter {
            val id = folderIdentity(it.uri)
            it.uri == rootUri || MediaScanner.isVoiceDir(id, setOf(identity)) || MediaScanner.isVoiceDir(identity, setOf(id))
        }.forEach { root ->
            val base = total
            total += scanFolder(root.uri, matchScripts, multiExt) { onProgress(base + it) }
        }
        return total
    }

    /** 하위 폴더까지 나눈 폴더 분류. 홈 필터와 폴더 탭이 같은 목록을 쓴다. */
    val folderBuckets: Flow<List<FolderBucket>> =
        combine(videos, folders) { vids, roots -> buildFolderBuckets(vids, roots) }

    /** 폴더 하나에 든 영상(제목순). */
    fun videosInBucket(bucketKey: String): Flow<List<VideoEntity>> =
        videoDao.observeByBucket(bucketKey)

    private val metadataStore = MetadataStore(context)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val flushJobs = ConcurrentHashMap<String, Job>()
    private val sidecarLock = Mutex()

    /**
     * 스캔하는 사이 사용자가 지운 영상(지운 시각) — 스캔 결과에 남아 있어도 다시 넣지 않는다.
     * 여러 스캔이 겹칠 수 있어 스캔 시작 때 비우지 않고, 오래된 것만 덜어 낸다.
     */
    private val recentlyDeleted = ConcurrentHashMap<String, Long>()

    /**
     * 스캔 결과 쓰기·폴더 제거를 한 줄로 세운다. 느린 폴더 읽기는 밖에서 하고,
     * '아직 등록돼 있나' 확인부터 쓰기까지는 이 안에서 — 제거와 겹쳐 고아 행이 생기거나
     * 두 스캔이 같은 파일을 서로 못 보고 둘 다 넣는 일이 없게.
     */
    private val writeLock = Mutex()

    /** 읽지 못해 결과가 비었을 때(권한 해제·연결 끊김). 화면은 '스캔 실패'로 알린다. */
    class ScanFailed : java.io.IOException("scan failed")

    /** 폴더를 등록하고 스캔한다. 반환값은 찾은 영상 수. */
    suspend fun addFolder(
        uri: Uri,
        matchScripts: Boolean = true,
        multiExt: Boolean = false,
        onProgress: (Int) -> Unit = {},
    ): Int {
        runCatching {
            // 사이드카 기록을 위해 쓰기 권한도 함께 영구화 (트리 선택은 보통 쓰기 포함)
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        // 이미 등록한 폴더를 다시 고르면(URI 표기가 달라도) 새로 등록하지 않고 그 폴더를 재스캔한다.
        findRegistered(uri.toString())?.let { return scanFolder(it.uri, matchScripts, multiExt, onProgress) }
        val displayName = runCatching {
            DocumentFile.fromTreeUri(context, uri)?.name
        }.getOrNull()
        folderDao.insert(FolderEntity(uri.toString(), displayName))
        return scanFolder(uri.toString(), matchScripts, multiExt, onProgress)
    }

    /**
     * 온라인 받기 폴더를 라이브러리에 반영한다. 이미 등록한 폴더(또는 그 하위)면 그 등록 폴더를 다시 스캔하고,
     * 아니면 새로 등록한다(상위·하위가 따로 등록돼 중복되지 않게).
     */
    suspend fun addDownloadFolder(uri: Uri): Int {
        val s = uri.toString()
        val prefs = com.pengnini.app.Container.prefs
        val match = prefs.scriptAutoMatch.first()
        val multi = prefs.scriptMultiExt.first()
        val root = folderDao.getAll().firstOrNull { containsTree(it.uri, s) }
        return if (root != null) scanFolder(root.uri, match, multi) else addFolder(uri, match, multi)
    }

    /** [child] 트리가 등록 폴더 [root]와 같거나 그 안에 있는지. */
    private fun containsTree(root: String, child: String): Boolean {
        if (SmbManager.isSmb(root) || SmbManager.isSmb(child)) return false
        val r = Uri.parse(root)
        val c = Uri.parse(child)
        if (r.authority != c.authority) return false
        val rid = runCatching { android.provider.DocumentsContract.getTreeDocumentId(r) }.getOrNull() ?: return false
        val cid = runCatching { android.provider.DocumentsContract.getTreeDocumentId(c) }.getOrNull() ?: return false
        if (cid == rid) return true
        return if (rid.endsWith(":")) cid.startsWith(rid) else cid.startsWith(rid.trimEnd('/') + "/")
    }

    private suspend fun findRegistered(uriStr: String): FolderEntity? {
        val id = folderIdentity(uriStr)
        return folderDao.getAll().firstOrNull { folderIdentity(it.uri) == id }
    }

    suspend fun addSmbFolder(
        host: String,
        share: String,
        path: String,
        username: String,
        password: String,
        domain: String,
        matchScripts: Boolean = true,
        multiExt: Boolean = false,
        onProgress: (Int) -> Unit = {},
    ): Int {
        val built = SmbManager.buildUri(host, share, path)
        // 계정은 실제 접속에 쓰는 이름(주소에서 뽑은 것)으로 저장한다.
        val key = SmbManager.parse(built).host
        val saved = smbCredentials.get(key)
        val cred = SmbCredential(username, password, domain)
        // 계정을 비우고 폴더를 더하면 같은 컴퓨터에 쓰던 계정을 그대로 쓴다.
        if (cred != saved && (username.isNotBlank() || saved == null)) {
            smbCredentials.save(key, cred)
            withContext(Dispatchers.IO) { runCatching { smb.resetCredentials(key) } }
        }
        val folderUri = findRegistered(built)?.uri ?: built.also {
            val displayName = listOf(host, share, path.trim('/'))
                .filter { it.isNotBlank() }.joinToString("/")
            folderDao.insert(FolderEntity(it, displayName))
        }
        return scanFolder(folderUri, matchScripts, multiExt, onProgress)
    }

    suspend fun removeFolder(uriStr: String) = writeLock.withLock { removeFolderLocked(uriStr) }

    private suspend fun removeFolderLocked(uriStr: String) {
        voiceFolderDao.deleteByRoot(uriStr)
        deleteOtherMedia(uriStr)
        if (SmbManager.isSmb(uriStr)) {
            folderDao.delete(uriStr)
            videoDao.deleteByFolder(uriStr)
            // 같은 host의 다른 폴더가 남아있지 않으면 자격증명 제거
            val host = runCatching { SmbManager.parse(uriStr).host }.getOrNull()
            if (host != null) {
                val stillUsed = folderDao.getAll().any {
                    SmbManager.isSmb(it.uri) &&
                        runCatching { SmbManager.parse(it.uri).host }.getOrNull() == host
                }
                if (!stillUsed) {
                    smbCredentials.remove(host)
                    // 열린 연결·세션이 앱이 끝날 때까지 남지 않게 정리
                    withContext(Dispatchers.IO) { runCatching { smb.releaseHost(host) } }
                }
            }
            return
        }
        // 온라인 받기 폴더로도 쓰는 곳이면 권한은 남긴다(풀면 이후 받기가 모두 실패).
        val forumFolder = runCatching { com.pengnini.app.Container.prefs.forumFolder.first() }.getOrDefault("")
        if (forumFolder != uriStr) {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(uriStr),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        folderDao.delete(uriStr)
        videoDao.deleteByFolder(uriStr)
        // video_user_data는 의도적으로 보존 → 같은 폴더 재등록 시 평점/태그 복원
    }

    private suspend fun deleteOtherMedia(folderUri: String) {
        db.withTransaction {
            bookDao.deleteByFolder(folderUri)
            audioDao.deleteTracksByFolder(folderUri)
            audioDao.deleteWorksByFolder(folderUri)
        }
    }

    /**
     * 폴더를 스캔해 DB에 반영하고, 찾은 항목 수(영상+만화+음성 작품)를 반환한다.
     *
     * - 같은 파일이 다른 등록 폴더에도 잡히면(상위·하위 폴더를 둘 다 등록, 같은 폴더를 다른 경로로 등록 등)
     *   먼저 등록한 폴더 쪽 한 줄만 남긴다.
     * - 끝까지 읽은 스캔이면 이 폴더에서 더 이상 보이지 않는 영상(삭제·이동·이름 변경)을 목록에서 뺀다.
     *   사용자 데이터(video_user_data)는 남겨 두므로 파일이 돌아오면 평점·태그도 돌아온다.
     */
    suspend fun scanFolder(
        uriStr: String,
        matchScripts: Boolean = true,
        multiExt: Boolean = false,
        onProgress: (Int) -> Unit = {},
    ): Int = withContext(Dispatchers.IO) { scanFolderInner(uriStr, matchScripts, multiExt, onProgress) }

    private suspend fun scanFolderInner(
        uriStr: String,
        matchScripts: Boolean,
        multiExt: Boolean,
        onProgress: (Int) -> Unit,
    ): Int {
        // 이 스캔이 읽기 시작한 뒤에 지운 것만 막는다(그 전에 지운 건 읽기 결과에 이미 없다).
        val startedAt = System.currentTimeMillis()
        val rootName = folderDao.getAll().firstOrNull { it.uri == uriStr }?.displayName
            ?: shortFolderName(uriStr)
        val voiceDirs = voiceFolderDao.getAll().mapTo(HashSet()) { it.identity }
        val knownComics = bookDao.getByFolder(uriStr)
            .filter { it.kind == BookEntity.KIND_ZIP && it.pageCount > 0 }
            .associate { it.uri to it.sizeBytes }
        val result = if (SmbManager.isSmb(uriStr)) {
            scanner.scanSmb(uriStr, rootName, matchScripts, multiExt, voiceDirs, knownComics, onProgress)
        } else {
            scanner.scan(Uri.parse(uriStr), rootName, matchScripts, multiExt, voiceDirs, knownComics, onProgress)
        }
        // 하나도 못 읽었으면(권한 해제·네트워크 끊김) 기존 목록을 건드리지 않고 실패로 알린다
        // ('방금 스캔함, 비어 있음'으로 보이면 권한을 다시 줘야 한다는 걸 알 수 없다).
        if (result.isEmpty && !result.complete) throw ScanFailed()
        // 결과가 비어도 "언제 확인했는지"는 남겨야 폴더 목록이 계속 '스캔 안 함'으로 보이지 않는다.
        folderDao.setLastScannedAt(uriStr, System.currentTimeMillis())
        return writeLock.withLock {
            applyScan(uriStr, result, startedAt).also {
                // 겹쳐 도는 다른 스캔이 아직 쓸 수 있으니 바로 지우지 않고 오래된 것만 덜어 낸다.
                recentlyDeleted.entries.removeIf { e -> e.value < startedAt - 3_600_000L }
            }
        }
    }

    private suspend fun applyScan(uriStr: String, result: MediaScanner.ScanResult, startedAt: Long): Int {
        // 스캔하는 동안 폴더가 제거됐으면 아무것도 쓰지 않는다(지울 수 없는 고아 행 방지).
        if (folderDao.getAll().none { it.uri == uriStr }) return 0
        val otherCount = applyOtherMedia(uriStr, result)

        // 등록 순서. 같은 파일이 여러 폴더에 걸치면 먼저 등록한 폴더가 갖는다.
        val order = folderDao.getAll().sortedBy { it.addedAt }.map { it.uri }
        fun rankOf(folderUri: String) = order.indexOf(folderUri).let { if (it < 0) Int.MAX_VALUE else it }
        val myRank = rankOf(uriStr)
        val elsewhere = videoDao.getOutsideFolder(uriStr).groupBy { fileIdentity(it.uri) }
        // 다른 등록 폴더에서 이미 음성 트랙이 된 영상.
        val voiceElsewhere = audioDao.videoTrackUrisOutsideFolder(uriStr).mapTo(HashSet()) { fileIdentity(it) }
        val seen = HashSet<String>()
        val evicted = ArrayList<String>() // 이 폴더가 우선이라 지울 다른 폴더의 중복 행
        val items = result.videos.filter { fresh ->
            val key = fileIdentity(fresh.uri)
            if (!seen.add(key) || key in voiceElsewhere) return@filter false
            val others = elsewhere[key].orEmpty()
            if (others.any { rankOf(it.folderUri) < myRank }) return@filter false
            others.mapTo(evicted) { it.uri }
            true
        }

        // 사이드카는 파일명으로 맞추므로 하위 폴더의 동명 파일끼리 섞일 수 있다 — 처음 등록할 때만 복원한다.
        val sidecar = if (videoDao.getByFolder(uriStr).isEmpty()) metadataStore.read(uriStr) else emptyMap()
        val removed = ArrayList<String>()
        val replaced = ArrayList<String>() // 이름은 그대로인데 다른 파일로 바뀐 영상
        // 스캔하는 동안 사용자가 바꾼 평점·태그나 지운 영상을 되돌리지 않게, 읽기부터 쓰기까지 한 번에 처리한다.
        val count = db.withTransaction {
            // 사용자 데이터 복원: 우선 DB(user_data, uri 정확 매칭) → 없으면 사이드카(title 매칭, 재설치·이식 대비)
            val userData = userDataDao.getAll().associateBy { it.uri }
            // 같은 파일이 다른 경로(다른 등록 폴더를 거친 URI)로 기록돼 있으면 그 평점·태그를 이어받는다.
            val userDataByIdentity = userData.values.associateBy { fileIdentity(it.uri) }
            val existing = videoDao.getByFolder(uriStr).associateBy { it.uri }
            val keptUris = items.mapTo(HashSet()) { it.uri }
            val voiceUris = result.tracks.filter { it.isVideo }.mapTo(HashSet()) { it.uri }
            val stale = existing.keys.filter { (result.complete && it !in keptUris) || it in voiceUris }
            val merged = items.filter { (recentlyDeleted[it.uri] ?: Long.MIN_VALUE) < startedAt }.map { fresh ->
                // 기존 행이 있으면 addedAt(정렬 기준)을 보존
                val prior = existing[fresh.uri]
                // 크기가 달라졌으면 같은 이름의 다른 파일이다 — 길이·해상도·썸네일을 다시 구한다.
                val same = prior?.takeIf { it.sizeBytes == fresh.sizeBytes }
                if (prior != null && same == null) replaced += fresh.uri
                val ud = userData[fresh.uri] ?: userDataByIdentity[fileIdentity(fresh.uri)]?.let { old ->
                    old.copy(uri = fresh.uri).also { userDataDao.ensure(it) }
                }
                val base = fresh.copy(
                    // 수동 연결(user_data)이 자동 매칭보다 우선 — 재스캔이 사용자가 고른 스크립트를 덮지 않는다.
                    // 기존 행의 값은 user_data에 백업되기 전(구버전)의 수동 연결일 때만 이어받는다.
                    // 이 폴더에서 자동 매칭됐던 값이면 이번 스캔 결과가 정답이므로 버린다(지워진 스크립트가 남지 않게).
                    funscriptUri = ud?.funscriptUri
                        ?: fresh.funscriptUri
                        ?: prior?.funscriptUri?.takeUnless { isScannedUnder(it, uriStr) },
                    addedAt = prior?.addedAt ?: fresh.addedAt,
                    // 스캔은 길이·해상도를 채우지 않으므로(파일을 열어야 함)
                    // 썸네일 생성·재생 때 확보해 둔 기존 값을 덮어쓰지 않는다.
                    durationMs = same?.durationMs?.takeIf { it > 0 } ?: fresh.durationMs,
                    width = same?.width?.takeIf { it > 0 } ?: fresh.width,
                    height = same?.height?.takeIf { it > 0 } ?: fresh.height,
                )
                if (ud != null) {
                    base.copy(
                        rating = ud.rating,
                        favorite = ud.favorite,
                        tags = ud.tags,
                        lastPositionMs = ud.lastPositionMs,
                        customTitle = ud.customTitle,
                    )
                } else {
                    val side = sidecar[base.title]
                    if (side != null) {
                        // 사이드카에서 복원하고 DB(user_data)에도 시드
                        userDataDao.ensure(
                            VideoUserDataEntity(
                                base.uri, side.rating, side.favorite, side.tags, 0L, side.customTitle,
                            ),
                        )
                        base.copy(
                            rating = side.rating,
                            favorite = side.favorite,
                            tags = side.tags,
                            customTitle = side.customTitle,
                        )
                    } else {
                        base
                    }
                }
            }
            removed += stale + evicted
            // SQLite 바인딩 변수 한도(999) 아래로 나눠 지운다.
            removed.chunked(500).forEach { videoDao.deleteAll(it) }
            videoDao.upsertAll(merged)
            merged.size
        }
        (removed + replaced).forEach { ThumbnailCache.remove(context, it) }
        return count + otherCount
    }

    /**
     * 만화·음성 반영. 사용자 데이터는 video_user_data(uri 키)에 따로 있으므로
     * 행 자체는 스캔 결과로 통째 교체해도 평점·즐겨찾기·이어보기가 사라지지 않는다.
     * 다른 등록 폴더가 이미 가진 같은 파일·폴더는 건너뛴다(겹쳐 등록한 경우).
     */
    private suspend fun applyOtherMedia(folderUri: String, result: MediaScanner.ScanResult): Int {
        val otherBooks = bookDao.urisOutsideFolder(folderUri).mapTo(HashSet()) { fileIdentity(it) }
        val otherWorks = audioDao.workUrisOutsideFolder(folderUri).mapTo(HashSet()) { fileIdentity(it) }
        val priorBooks = bookDao.getByFolder(folderUri).associateBy { it.uri }
        val priorWorks = audioDao.getWorksByFolder(folderUri).associateBy { it.uri }

        // 사용자 데이터가 다른 경로로 기록돼 있으면 새 URI로 복사(목록은 uri로 JOIN한다).
        val userByIdentity = userDataDao.getAll().associateBy { fileIdentity(it.uri) }
        suspend fun carryUserData(uri: String) {
            val old = userByIdentity[fileIdentity(uri)] ?: return
            if (old.uri != uri) userDataDao.ensure(old.copy(uri = uri))
        }
        val priorTracks = audioDao.getTracksByFolder(folderUri).associateBy { it.uri }
        val replacedCovers = ArrayList<String>() // 다른 파일로 바뀌어 표지를 다시 만들 것
        val books = result.books
            .filter { fileIdentity(it.uri) !in otherBooks }
            .map { b ->
                val prior = priorBooks[b.uri]
                val same = prior?.takeIf { it.sizeBytes == b.sizeBytes }
                if (prior != null && same == null) replacedCovers += listOfNotNull(b.uri, b.coverUri)
                // 압축 파일 쪽 수는 열어 봐야 알 수 있어 스캔이 0으로 준다. 이미 아는 값은 유지.
                b.copy(
                    addedAt = prior?.addedAt ?: b.addedAt,
                    pageCount = if (b.pageCount == 0) same?.pageCount ?: 0 else b.pageCount,
                )
            }
        val works = result.works
            .filter { fileIdentity(it.uri) !in otherWorks }
            .map { w -> w.copy(addedAt = priorWorks[w.uri]?.addedAt ?: w.addedAt) }
        val workUris = works.mapTo(HashSet()) { it.uri }
        val coverOf = works.associate { it.uri to it.coverUri }
        // 영상이었을 때 직접 연결해 둔 스크립트는 음성 트랙이 되어도 그대로 쓴다.
        val tracks = result.tracks.filter { it.workUri in workUris }.map { t ->
            if (!t.isVideo) t else t.copy(funscriptUri = userByIdentity[fileIdentity(t.uri)]?.funscriptUri ?: t.funscriptUri)
        }
        tracks.forEach { t ->
            if (priorTracks[t.uri]?.let { it.sizeBytes != t.sizeBytes } == true) {
                replacedCovers += t.uri
                if (ZipUri.isZip(t.uri)) replacedCovers += listOfNotNull(coverOf[t.workUri])
            }
        }

        books.forEach { carryUserData(it.uri) }
        works.forEach { carryUserData(it.uri) }
        val keepBooks = books.mapTo(HashSet()) { it.uri }
        val staleBooks = if (result.complete) priorBooks.keys.filter { it !in keepBooks && it !in result.unknown } else emptyList()
        val staleWorks = if (result.complete) priorWorks.keys.filter { it !in workUris && it !in result.unknown } else emptyList()
        db.withTransaction {
            staleBooks.chunked(500).forEach { bookDao.deleteAll(it) }
            // 일부 폴더를 못 읽은 스캔이면 기존 트랙을 지우지 않고 덮어쓰기만 한다(트랙 번호 이어듣기 보호).
            if (result.complete) {
                (staleWorks + workUris).chunked(500).forEach { audioDao.deleteTracksOfWorks(it) }
            }
            staleWorks.chunked(500).forEach { audioDao.deleteWorks(it) }
            bookDao.upsertAll(books)
            val scripted = tracks.filter { it.funscriptUri != null }.groupingBy { it.workUri }.eachCount()
            audioDao.upsertWorks(works.map { it.copy(scriptCount = scripted[it.uri] ?: 0) })
            audioDao.upsertTracks(tracks)
        }
        CoverCache.removeAll(context, replacedCovers)
        return books.size + works.size
    }

    suspend fun rescanAll(
        matchScripts: Boolean = true,
        multiExt: Boolean = false,
        onProgress: (Int) -> Unit = {},
    ): Int {
        var total = 0
        folderDao.getAll().forEach { folder ->
            // 진행률은 폴더별 개수가 아니라 전체 누적으로 보여준다.
            val base = total
            // 한 폴더를 못 읽어도(권한 해제 등) 나머지는 계속 스캔한다.
            total += try {
                scanFolder(folder.uri, matchScripts, multiExt) { onProgress(base + it) }
            } catch (_: ScanFailed) {
                0
            }
        }
        return total
    }

    suspend fun setRating(uri: String, rating: Int) {
        db.withTransaction {
            videoDao.setRating(uri, rating)
            userDataDao.ensure(VideoUserDataEntity(uri))
            userDataDao.updateRating(uri, rating)
        }
        scheduleSidecarFlush(uri)
    }

    suspend fun setFavorite(uri: String, favorite: Boolean) {
        db.withTransaction {
            videoDao.setFavorite(uri, favorite)
            userDataDao.ensure(VideoUserDataEntity(uri))
            userDataDao.updateFavorite(uri, favorite)
        }
        scheduleSidecarFlush(uri)
    }

    suspend fun setTags(uri: String, tags: String) {
        db.withTransaction {
            videoDao.setTags(uri, tags)
            userDataDao.ensure(VideoUserDataEntity(uri))
            userDataDao.updateTags(uri, tags)
        }
        scheduleSidecarFlush(uri)
    }

    suspend fun setLastPosition(uri: String, positionMs: Long) {
        db.withTransaction {
            videoDao.setLastPosition(uri, positionMs)
            userDataDao.ensure(VideoUserDataEntity(uri))
            userDataDao.updateLastPosition(uri, positionMs)
        }
        // 위치는 재생 중 5초마다 갱신되어 사이드카 플러시는 생략(DB에만 보존)
    }

    /** 앱 내 표시이름 변경(실제 파일은 그대로). 빈 문자열이면 null로 저장해 원래 파일명 사용. */
    suspend fun setCustomTitle(uri: String, title: String?) {
        val v = title?.trim()?.takeIf { it.isNotBlank() }
        db.withTransaction {
            videoDao.setCustomTitle(uri, v)
            userDataDao.ensure(VideoUserDataEntity(uri))
            userDataDao.updateCustomTitle(uri, v)
        }
        scheduleSidecarFlush(uri)
    }

    /** 스크립트 수동 연결/해제. scriptUri는 SAF로 영구 read 권한을 미리 확보해 둔다. */
    suspend fun setFunscript(uri: String, scriptUri: String?) {
        val previous = videoDao.get(uri)?.funscriptUri
        // videos(표시용) + user_data(영속 백업)에 함께 기록 → 폴더 재등록 시 수동 연결 복원
        db.withTransaction {
            videoDao.setFunscript(uri, scriptUri)
            userDataDao.ensure(VideoUserDataEntity(uri))
            userDataDao.updateFunscript(uri, scriptUri)
        }
        if (previous != null && previous != scriptUri) releaseScriptPermission(previous)
    }

    /**
     * 더 이상 어느 영상도 쓰지 않는 수동 연결 스크립트의 영구 읽기 권한을 반납한다.
     * 영구 권한은 앱당 개수 한도(구버전 안드로이드 128개)가 있어, 연결을 바꿀 때마다 쌓이면
     * 결국 새로 연결한 스크립트가 권한을 못 받아 앱 재시작 후 읽히지 않게 된다.
     * 폴더 트리로 얻은 권한(자동 매칭 스크립트)은 목록에 개별로 없으므로 건드리지 않는다.
     */
    private suspend fun releaseScriptPermission(scriptUri: String) {
        if (SmbManager.isSmb(scriptUri)) return
        if (videoDao.countByFunscript(scriptUri) > 0 || userDataDao.countByFunscript(scriptUri) > 0) return
        val u = Uri.parse(scriptUri)
        val resolver = context.contentResolver
        if (resolver.persistedUriPermissions.none { it.uri == u }) return
        runCatching { resolver.releasePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    /** 재생 중 확보된 길이·해상도를 DB에 기록(스캔 시 못 구한 SMB 영상 보완). */
    suspend fun updateMediaInfo(uri: String, durationMs: Long, width: Int, height: Int) {
        videoDao.updateMediaInfo(uri, durationMs, width, height)
    }

    /**
     * 영상 파일과 연결된 스크립트 파일을 저장소에서 삭제 후 DB/메타데이터 정리.
     * 파일 삭제에 실패하면(권한 없음 등) DB를 건드리지 않고 false 반환 — 재스캔 시 되살아나는 것 방지.
     */
    suspend fun deleteVideo(uri: String): Boolean {
        val video = videoDao.get(uri)
        recentlyDeleted[uri] = System.currentTimeMillis()
        val deleted = withContext(Dispatchers.IO) {
            runCatching {
                DocumentFile.fromSingleUri(context, Uri.parse(uri))?.delete() ?: false
            }.getOrDefault(false)
        }
        if (!deleted) {
            recentlyDeleted.remove(uri)
            return false
        }
        // 같은 스크립트를 다른 영상·트랙도 쓰고 있으면 파일은 남긴다(복구 불가 삭제 방지).
        video?.funscriptUri?.let { scriptUri ->
            val shared = videoDao.countByFunscript(scriptUri) > 1 ||
                userDataDao.countByFunscript(scriptUri) > 1 ||
                db.audioDao().countByFunscript(scriptUri) > 0
            if (!shared) {
                withContext(Dispatchers.IO) {
                    runCatching { DocumentFile.fromSingleUri(context, Uri.parse(scriptUri))?.delete() }
                }
            }
        }
        videoDao.delete(uri)
        userDataDao.delete(uri)
        ThumbnailCache.remove(context, uri)
        return true
    }

    /** 사용자가 바꾼 표시 이름. 없으면 null. */
    suspend fun customTitleOf(uri: String): String? = userDataDao.get(uri)?.customTitle

    suspend fun getVideo(uri: String): VideoEntity? = videoDao.get(uri)

    /** 이어보기 값(영상·트랙=위치 ms, 만화=쪽, 음성 작품=트랙 번호). 기록이 없으면 0. */
    suspend fun progressOf(uri: String): Long = userDataDao.get(uri)?.lastPositionMs ?: 0L

    /** 라이브러리 기본 순서에서 바로 앞/뒤 영상 URI (이전, 다음). */
    suspend fun getAdjacentUris(video: VideoEntity): Pair<String?, String?> =
        videoDao.getPrevUri(video.addedAt, video.title, video.uri) to
            videoDao.getNextUri(video.addedAt, video.title, video.uri)

    /** 라이브러리 완전 초기화: 폴더·영상 목록 + 평가(별점·태그) + 사이드카 백업까지 모두 제거. */
    suspend fun clearLibrary() = withContext(Dispatchers.IO) {
        // 디바운스 대기 중인 사이드카 기록을 먼저 취소(안 그러면 삭제 직후 되살아날 수 있음)
        flushJobs.values.forEach { it.cancel() }
        flushJobs.clear()
        // 사이드카(평가 백업)를 먼저 지워야 같은 폴더 재등록 시 평가가 되살아나지 않음
        sidecarLock.withLock { folderDao.getAll().forEach { runCatching { metadataStore.delete(it.uri) } } }
        videoDao.clear()
        bookDao.clear()
        audioDao.clearTracks()
        audioDao.clearWorks()
        voiceFolderDao.clear()
        db.hitomiSavedDao().clear()
        folderDao.clear()
        userDataDao.clear()
        // 등록된 폴더가 모두 사라졌으니 열려 있던 SMB 연결도 닫는다.
        runCatching { smb.release() }
    }

    /** rating/favorite/tags 변경 후 해당 폴더 사이드카를 디바운스 기록(백그라운드, best-effort). */
    private fun scheduleSidecarFlush(uri: String) {
        flushJobs.remove(uri)?.cancel()
        val job = ioScope.launch {
            delay(SIDECAR_FLUSH_DELAY_MS)
            val folderUri = videoDao.get(uri)?.folderUri ?: return@launch
            // 같은 파일을 두 작업이 동시에 바꿔 쓰지 않게 하나씩.
            sidecarLock.withLock { flushSidecar(folderUri) }
        }
        flushJobs[uri] = job
        // 완료 시 자기 자신일 때만 제거 → 디바운스 재등록된 새 job을 지우지 않도록
        job.invokeOnCompletion { flushJobs.remove(uri, job) }
    }

    /** 한 폴더의 모든 영상 사용자 데이터를 사이드카에 기록(기본값만 있는 영상은 제외). */
    private suspend fun flushSidecar(folderUri: String) {
        val vids = videoDao.getByFolder(folderUri)
        if (vids.isEmpty()) return
        val userData = userDataDao.getAll().associateBy { it.uri }
        val entries = HashMap<String, MetadataStore.Entry>()
        vids.forEach { v ->
            val ud = userData[v.uri] ?: return@forEach
            if (ud.rating != 0 || ud.favorite || ud.tags.isNotBlank() || ud.customTitle != null) {
                entries[v.title] = MetadataStore.Entry(ud.rating, ud.favorite, ud.tags, ud.customTitle)
            }
        }
        metadataStore.write(folderUri, entries)
    }

    private companion object {
        const val SIDECAR_FLUSH_DELAY_MS = 1500L
    }
}
