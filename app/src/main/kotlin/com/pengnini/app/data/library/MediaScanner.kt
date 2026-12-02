package com.pengnini.app.data.library

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.pengnini.app.data.db.AudioTrackEntity
import com.pengnini.app.data.db.AudioWorkEntity
import com.pengnini.app.data.db.BookEntity
import com.pengnini.app.data.db.CoverKind
import com.pengnini.app.data.db.VideoEntity
import com.pengnini.app.data.media.NotZipException
import com.pengnini.app.data.media.RandomAccessSource
import com.pengnini.app.data.media.ZipIndex
import com.pengnini.app.data.media.ZipUri
import com.pengnini.app.data.smb.SmbManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * 등록한 폴더를 재귀 순회해 영상·만화·음성을 한 번에 수집한다.
 *
 * - 영상: 파일 하나가 한 항목. 분류는 **영상이 실제로 들어 있는 디렉토리** 단위(`bucketUri`/`bucketPath`).
 * - 음성: 오디오가 든 폴더를 작품으로 묶는다. RJ 코드 폴더가 있으면 그게 작품, 없으면
 *   `mp3/`·`wav/` 같은 형식 폴더를 한 단계 올라간 폴더가 작품이다. 작품 안의 이미지는 표지 후보.
 * - 만화: 작품에 속하지 않은 이미지 폴더(2장 이상) 하나가 한 권, zip/cbz 파일 하나가 한 권.
 * - 스캔은 MediaStore를 쓰지 않고 SAF(DocumentsContract)로 직접 순회하므로
 *   **`.nomedia`가 있어도 그대로 스캔한다.** 숨김 파일·숨김 폴더도 건너뛰지 않는다.
 * - zip 안에 오디오가 있으면 풀지 않고 압축 파일 하나를 음성 작품으로 본다.
 * - 음성 폴더로 지정한 곳(하위 포함)의 영상은 오디오와 똑같이 작품의 트랙으로 다룬다.
 * - 이미지는 파일마다 기억하지 않고 폴더별 요약(장 수·첫 장·표지 후보)만 남겨 메모리를 아낀다.
 */
class MediaScanner(private val context: Context, private val smb: SmbManager) {

    /**
     * 스캔 결과. [complete]가 false면 읽지 못한 폴더가 있었다는 뜻이라
     * 목록에 없는 항목을 "사라졌다"고 판단해 지우면 안 된다.
     */
    data class ScanResult(
        val videos: List<VideoEntity>,
        val books: List<BookEntity>,
        val works: List<AudioWorkEntity>,
        val tracks: List<AudioTrackEntity>,
        val complete: Boolean,
        /** 잠깐 열지 못한 압축 파일 — 무엇인지 모르므로 기존 항목을 지우지 않는다. */
        val unknown: Set<String> = emptySet(),
    ) {
        val isEmpty: Boolean get() = videos.isEmpty() && books.isEmpty() && works.isEmpty()
    }

    /** 스캔 중 만난 파일 하나. */
    private data class Entry(
        val name: String,
        val uri: String,
        val size: Long,
        val mimeType: String?,
        /** 이 파일이 들어 있는 디렉토리 URI */
        val dirUri: String,
        /** 등록한 폴더 기준 디렉토리 상대 경로. 루트 바로 아래면 "" */
        val dirPath: String,
    )

    /** 이미지 폴더 요약. 파일 목록은 뷰어가 열 때 다시 읽는다. */
    private class ImageDir(val dirUri: String) {
        var count = 0
        var size = 0L
        var firstName: String? = null
        var firstUri: String? = null
        var preferredUri: String? = null

        fun add(e: Entry) {
            count++
            size += e.size
            val first = firstName
            if (first == null || NaturalOrder.compare(e.name, first) < 0) {
                firstName = e.name
                firstUri = e.uri
            }
            if (preferredUri == null && COVER_HINTS.any { e.name.contains(it, ignoreCase = true) }) {
                preferredUri = e.uri
            }
        }
    }

    /**
     * 같은 basename의 사이드카(스크립트·자막) 수집기.
     *
     * 1순위는 영상과 **같은 폴더**. 없으면 트리 전체에서 찾는다
     * (스크립트를 따로 모아 두는 사용자를 위한 기존 동작 호환).
     * 단 트리 안에 같은 이름이 둘 이상이면 어느 것이 맞는지 알 수 없으므로 폴백하지 않는다 —
     * 하위 폴더가 나뉘면서 `A/intro.mp4`가 `B/intro.funscript`를 잘못 물어 가는 걸 막는다.
     */
    private class SidecarIndex {
        private val sameDir = HashMap<Pair<String, String>, String>()
        /** base → (dirPath, uri) 목록. 음성 작품 안에서만 찾는 용도. */
        private val byBase = HashMap<String, MutableList<Pair<String, String>>>()

        fun put(e: Entry, base: String) {
            sameDir[e.dirUri to base] = e.uri
            byBase.getOrPut(base) { ArrayList(1) }.add(e.dirPath to e.uri)
        }

        fun find(dirUri: String, base: String, exclude: (String) -> Boolean = { false }): String? {
            sameDir[dirUri to base]?.let { return it }
            // 트리 전체 폴백은 후보가 하나뿐일 때만. 음성 작품 안의 스크립트는 영상 후보에서 뺀다.
            return byBase[base].orEmpty().filter { !exclude(it.first) }.distinctBy { it.second }
                .singleOrNull()?.second
        }

        /**
         * 음성 트랙용: 같은 폴더, 없으면 **같은 작품 안에서** 유일한 것만.
         * 트랙 이름은 `01`·`02`처럼 작품마다 겹치므로 트리 전체 폴백은 쓰지 않는다.
         */
        fun findInWork(dirUri: String, workPath: String, base: String): String? {
            sameDir[dirUri to base]?.let { return it }
            val inWork = byBase[base].orEmpty().filter { isUnder(it.first, workPath) }
            return inWork.singleOrNull()?.second
        }
    }

    /** 열어 본 zip. [audio]가 null이면 만화. */
    private class Zip(val imageCount: Int, val audio: Collected?, val lockedAudio: Boolean)

    /** 순회 중 모은 원재료. 분류는 [classify]가 한다. */
    private class Collected {
        val dirs = HashMap<String, String>()          // dirPath → dirUri
        val videos = ArrayList<Entry>()
        val audio = ArrayList<Entry>()
        val archives = ArrayList<Entry>()
        val images = HashMap<String, ImageDir>()      // dirPath → 요약
        val videoDirs = HashMap<String, Int>()        // dirPath → 영상 수
        val scripts = SidecarIndex()                  // .funscript (우선)
        val altScripts = SidecarIndex()               // .json (multiExt 시 보조)
        val subs = SidecarIndex()
        val lyrics = SidecarIndex()                   // .lrc
        val zips = HashMap<String, Zip>()             // 압축 파일 URI → 열어 본 결과
        val unreadable = HashSet<String>()            // 잠깐 열지 못한 압축 파일
        var seen = 0
    }

    suspend fun scan(
        treeUri: Uri,
        rootName: String,
        matchScripts: Boolean = true,
        multiExt: Boolean = false,
        voiceDirs: Set<String> = emptySet(),
        knownComics: Map<String, Long> = emptyMap(),
        onProgress: (Int) -> Unit = {},
    ): ScanResult = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        val c = Collected()
        val complete = walkTree(treeUri, ctx, c.dirs) { e -> collect(c, e, matchScripts, multiExt, onProgress) }
        onProgress(c.seen)
        probeZips(c, ctx, matchScripts, multiExt, knownComics)
        classify(c, treeUri.toString(), rootName, complete, voiceDirs)
    }

    /** SMB 네트워크 폴더 스캔. 길이·해상도는 네트워크 비용 때문에 0으로 두고 재생 시 채운다. */
    suspend fun scanSmb(
        folderUri: String,
        rootName: String,
        matchScripts: Boolean = true,
        multiExt: Boolean = false,
        voiceDirs: Set<String> = emptySet(),
        knownComics: Map<String, Long> = emptyMap(),
        onProgress: (Int) -> Unit = {},
    ): ScanResult = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        val c = Collected()
        c.dirs[""] = folderUri
        val complete = walkSmb(folderUri, "", c.dirs) { e ->
            ctx.ensureActive()
            collect(c, e, matchScripts = matchScripts, multiExt = multiExt, onProgress = onProgress)
        }
        onProgress(c.seen)
        probeZips(c, ctx, matchScripts, multiExt, knownComics)
        classify(c, folderUri, rootName, complete, voiceDirs)
    }

    /**
     * zip 목차만 읽어 음성인지 만화인지 가린다(내용은 풀지 않는다).
     * cbz와, 크기가 그대로이고 이미 만화로 확인된 zip([knownComics])은 열지 않는다.
     */
    private fun probeZips(
        c: Collected,
        ctx: CoroutineContext,
        matchScripts: Boolean,
        multiExt: Boolean,
        knownComics: Map<String, Long>,
    ) {
        c.archives.forEach { a ->
            ctx.ensureActive()
            if (!a.name.endsWith(".zip", ignoreCase = true) || knownComics[a.uri] == a.size) return@forEach
            try {
                ZipIndex.open(RandomAccessSource.open(context, smb, a.uri)).use { zip ->
                    val inner = if (zip.files.any { MediaTypes.isAudio(it.name) }) Collected() else null
                    if (inner != null) {
                        zip.files.forEach { f ->
                            val path = f.name.replace('\\', '/').trim('/')
                            val dir = path.substringBeforeLast('/', "")
                            val name = path.substringAfterLast('/')
                            // 압축 파일 안의 영상·압축 파일은 다루지 않는다.
                            if (MediaTypes.isVideo(name) || MediaTypes.isArchive(name)) return@forEach
                            val e = Entry(name, ZipUri.build(a.uri, f.name), f.size, null, dir, dir)
                            collect(inner, e, matchScripts, multiExt) {}
                        }
                    }
                    c.zips[a.uri] = Zip(zip.entries.size, inner, zip.lockedAudio)
                }
            } catch (_: NotZipException) {
                c.zips[a.uri] = Zip(0, null, false) // 깨진 파일
            } catch (_: Exception) {
                c.unreadable += a.uri
            }
        }
    }

    private fun collect(
        c: Collected,
        e: Entry,
        matchScripts: Boolean,
        multiExt: Boolean,
        onProgress: (Int) -> Unit,
    ) {
        val name = e.name
        // 사이드카 메타데이터 파일(.pengnini.json / .pengnini.tmp)은 스크립트로 오인 안 되게 제외
        if (name.startsWith(".pengnini", ignoreCase = true)) return
        val lower = name.lowercase()
        val base = MediaTypes.baseName(name).lowercase()
        var media = true
        when {
            MediaTypes.isVideo(lower) -> {
                c.videos.add(e)
                c.videoDirs[e.dirPath] = (c.videoDirs[e.dirPath] ?: 0) + 1
            }
            MediaTypes.isAudio(lower) -> c.audio.add(e)
            MediaTypes.isImage(lower) -> c.images.getOrPut(e.dirPath) { ImageDir(e.dirUri) }.add(e)
            MediaTypes.isArchive(lower) -> c.archives.add(e)
            else -> {
                media = false
                when {
                    matchScripts && lower.endsWith(".funscript") -> c.scripts.put(e, base)
                    matchScripts && multiExt && lower.endsWith(".json") -> c.altScripts.put(e, base)
                    // `01.mp3.lrc` 는 base가 `01.mp3`라 트랙 파일 이름으로 찾으면 맞는다.
                    lower.endsWith(".lrc") -> c.lyrics.put(e, base)
                    MediaTypes.SUBTITLE.any { lower.endsWith(it) } -> c.subs.put(e, base)
                }
            }
        }
        if (media) {
            c.seen++
            // 파일마다 UI 상태를 바꾸면 재구성이 폭주한다. 일정 간격으로만 알린다.
            if (c.seen % PROGRESS_STEP == 0) onProgress(c.seen)
        }
    }

    private fun classify(
        c: Collected,
        folderUri: String,
        rootName: String,
        complete: Boolean,
        voiceDirs: Set<String>,
    ): ScanResult {
        val now = System.currentTimeMillis()
        var order = 0L

        val voiceByDir = HashMap<String, Boolean>()
        val (voiceVideos, plainVideos) = c.videos.partition { v ->
            voiceByDir.getOrPut(v.dirUri) { voiceDirs.isNotEmpty() && isVoiceDir(fileIdentity(v.dirUri), voiceDirs) }
        }
        val voiceUris = voiceVideos.mapTo(HashSet()) { it.uri }
        val audio = c.audio + voiceVideos

        val workPaths = audio.mapTo(HashSet()) { workPathOf(it.dirPath) }
        val inWork: (String) -> Boolean = { path -> workPaths.any { it.isNotEmpty() && isUnder(path, it) } }

        // ── 영상 ──
        // 발견 순서를 1ms씩 어긋나게 담는다. 전부 같은 값이면 '추가순' 정렬이
        // 동점 처리(제목순)로 떨어져 사실상 제목순과 구분이 안 된다.
        val videos = plainVideos.map { v ->
            val base = MediaTypes.baseName(v.name).lowercase()
            VideoEntity(
                uri = v.uri,
                folderUri = folderUri,
                title = MediaTypes.baseName(v.name),
                // 길이·해상도는 파일을 하나씩 열어야 해서 스캔에서 제외한다.
                // 썸네일 생성(ThumbnailCache) 또는 첫 재생 때 채워진다.
                durationMs = 0L,
                width = 0,
                height = 0,
                sizeBytes = v.size,
                addedAt = now + order++,
                funscriptUri = c.scripts.find(v.dirUri, base, inWork) ?: c.altScripts.find(v.dirUri, base, inWork),
                subtitleUri = c.subs.find(v.dirUri, base),
                mimeType = v.mimeType,
                bucketUri = v.dirUri,
                bucketPath = v.dirPath,
            )
        }

        // ── 음성 작품 ──
        val byWork = audio.groupBy { workPathOf(it.dirPath) }
        val works = ArrayList<AudioWorkEntity>(byWork.size)
        val tracks = ArrayList<AudioTrackEntity>(audio.size)

        /** [src]에서 모은 [files]를 작품 하나로 만든다(폴더 작품·압축 파일 작품 공통). */
        fun addWork(
            src: Collected,
            workUri: String,
            title: String,
            rjCode: String?,
            path: String,
            files: List<Entry>,
            workPath: String,
            sectionBase: String,
            claims: (String) -> Boolean,
        ) {
            val sorted = files.sortedWith(
                compareBy<Entry, String>(NaturalOrder) { sectionOf(it.dirPath, sectionBase) }
                    .thenBy(NaturalOrder) { it.name },
            )
            var scripts = 0
            sorted.forEachIndexed { index, t ->
                val base = MediaTypes.baseName(t.name).lowercase()
                val video = t.uri in voiceUris
                val script = src.scripts.findInWork(t.dirUri, workPath, base)
                    ?: src.altScripts.findInWork(t.dirUri, workPath, base)
                if (script != null) scripts++
                tracks += AudioTrackEntity(
                    uri = t.uri,
                    workUri = workUri,
                    folderUri = folderUri,
                    title = MediaTypes.baseName(t.name),
                    section = sectionOf(t.dirPath, sectionBase),
                    position = index,
                    sizeBytes = t.size,
                    funscriptUri = script,
                    transcriptUri = src.lyrics.findInWork(t.dirUri, workPath, base)
                        ?: src.lyrics.findInWork(t.dirUri, workPath, t.name.lowercase())
                        // 영상 트랙은 화면 자막으로도 쓰므로 대사 목록으로 못 읽는 형식도 받는다.
                        ?: src.subs.findInWork(t.dirUri, workPath, base)?.takeIf { video || isTimedText(it) },
                    isVideo = video,
                )
            }
            // 표지: 작품 안 이미지 중 cover·jacket 같은 이름 우선, 없으면 얕은 폴더의 첫 장, 그래도 없으면 내장 앨범아트
            val imageDirs = src.images.entries
                .filter { claims(it.key) }
                .sortedBy { it.key.count { ch -> ch == '/' } + if (it.key.isEmpty()) 0 else 1 }
            val cover = imageDirs.firstNotNullOfOrNull { it.value.preferredUri }
                ?: imageDirs.firstOrNull()?.value?.firstUri
            works += AudioWorkEntity(
                uri = workUri,
                folderUri = folderUri,
                title = title,
                rjCode = rjCode,
                trackCount = sorted.size,
                scriptCount = scripts,
                addedAt = now + order++,
                path = path,
                coverUri = cover ?: sorted.first().uri,
                coverKind = if (cover != null) CoverKind.IMAGE else CoverKind.AUDIO_EMBED,
            )
        }

        byWork.forEach { (workPath, files) ->
            addWork(
                src = c,
                workUri = c.dirs[workPath] ?: files.first().dirUri,
                title = if (workPath.isEmpty()) rootName else workPath.substringAfterLast('/'),
                rjCode = MediaTypes.workCode(workPath.ifEmpty { rootName }),
                path = workPath,
                files = files,
                workPath = workPath,
                sectionBase = workPath,
                claims = { claimsImages(workPath, it) },
            )
        }

        // 압축 파일 작품. 같은 작품을 풀어 둔 폴더가 옆에 있으면 두 번 나오지 않게 건너뛴다.
        c.archives.forEach { a ->
            val inner = c.zips[a.uri]?.audio ?: return@forEach
            val name = MediaTypes.baseName(a.name)
            val code = MediaTypes.workCode(name)
            val extracted = workPaths.any { p ->
                if (p.isEmpty()) return@any false
                val folder = p.substringAfterLast('/')
                val sameName = folder.equals(name, ignoreCase = true) ||
                    (code != null && code == MediaTypes.workCode(folder))
                val parent = p.substringBeforeLast('/', "")
                (isUnder(a.dirPath, p) && (sameName || MediaTypes.workCode(folder) != null)) ||
                    (sameName && parent == a.dirPath)
            }
            if (extracted) return@forEach
            // 압축 파일 전체를 감싼 폴더는 구역 이름에서 뺀다.
            val base = inner.audio.map { it.dirPath }.reduce(::commonDir)
            addWork(
                src = inner,
                workUri = a.uri,
                title = name,
                rjCode = code ?: MediaTypes.workCode(base),
                path = a.dirPath,
                files = inner.audio,
                workPath = "",
                sectionBase = base,
                claims = { true },
            )
        }

        // ── 만화 ──
        val books = ArrayList<BookEntity>()
        c.images.forEach { (dirPath, dir) ->
            if (workPaths.any { claimsImages(it, dirPath) }) return@forEach
            if (dir.count < MIN_PAGES) return@forEach
            // 영상 옆에 놓인 포스터·스크린샷 몇 장은 만화가 아니다.
            if ((c.videoDirs[dirPath] ?: 0) > 0 && dir.count < MIN_PAGES_WITH_VIDEO) return@forEach
            books += BookEntity(
                uri = dir.dirUri,
                folderUri = folderUri,
                title = bookTitle(dirPath, rootName),
                kind = BookEntity.KIND_DIR,
                pageCount = dir.count,
                sizeBytes = dir.size,
                addedAt = now + order++,
                path = dirPath,
                coverUri = dir.firstUri,
            )
        }
        c.archives.forEach { a ->
            if (workPaths.any { isUnder(a.dirPath, it) && it.isNotEmpty() }) return@forEach
            val zip = c.zips[a.uri]
            if (zip?.audio != null || a.uri in c.unreadable) return@forEach
            if (zip != null && zip.lockedAudio && zip.imageCount == 0) return@forEach // 암호 걸린 음성
            books += BookEntity(
                uri = a.uri,
                folderUri = folderUri,
                title = MediaTypes.baseName(a.name),
                kind = BookEntity.KIND_ZIP,
                pageCount = zip?.imageCount ?: 0,
                sizeBytes = a.size,
                addedAt = now + order++,
                path = a.dirPath,
                coverUri = a.uri,
            )
        }
        return ScanResult(videos, books, works, tracks, complete, c.unreadable)
    }

    /** 반환값: 모든 디렉토리를 읽었으면 true. */
    private fun walkSmb(
        dirUri: String,
        dirPath: String,
        dirs: HashMap<String, String>,
        depth: Int = 0,
        visit: (Entry) -> Unit,
    ): Boolean {
        if (depth > MAX_SCAN_DEPTH) return true // 심링크/DFS 순환에서 무한 재귀(StackOverflow) 방지
        val entries = runCatching { smb.list(dirUri) }.getOrNull() ?: return false
        var complete = true
        entries.forEach { entry ->
            val childUri = SmbManager.childUri(dirUri, entry.name)
            if (entry.isDirectory) {
                val childPath = if (dirPath.isEmpty()) entry.name else "$dirPath/${entry.name}"
                dirs[childPath] = childUri
                if (!walkSmb(childUri, childPath, dirs, depth + 1, visit)) complete = false
            } else {
                visit(Entry(entry.name, childUri, entry.size, null, dirUri, dirPath))
            }
        }
        return complete
    }

    /**
     * SAF 트리를 DocumentsContract 커서로 순회한다.
     * DocumentFile은 name·size·type을 각각 별도 ContentResolver 쿼리로 가져와서
     * 파일 수에 비례해 IPC가 폭증한다. 여기서는 디렉토리당 쿼리 1회로 끝낸다.
     * `.nomedia`·숨김 파일을 걸러내지 않는다(MediaStore를 거치지 않으므로 영향도 없다).
     * 반환값: 모든 디렉토리를 읽었으면 true.
     */
    private fun walkTree(
        treeUri: Uri,
        ctx: CoroutineContext,
        dirs: HashMap<String, String>,
        visit: (Entry) -> Unit,
    ): Boolean {
        val resolver = context.contentResolver
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return false
        var complete = true
        // (documentId, 깊이, 루트 기준 상대 경로)
        val queue = ArrayDeque<Triple<String, Int, String>>()
        queue.add(Triple(rootId, 0, ""))

        while (queue.isNotEmpty()) {
            ctx.ensureActive()
            val (docId, depth, relPath) = queue.removeFirst()
            if (depth > MAX_SCAN_DEPTH) continue
            val dirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId).toString()
            dirs[relPath] = dirUri
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            // 쿼리 실패(권한 해제된 하위 폴더 등)는 건너뛰되, 취소 예외는 그대로 전파한다.
            val cursor = runCatching {
                resolver.query(childrenUri, DOC_PROJECTION, null, null, null)
            }.getOrNull()
            if (cursor == null) {
                complete = false
                continue
            }
            cursor.use { cur ->
                while (cur.moveToNext()) {
                    ctx.ensureActive()
                    val id = cur.getString(0) ?: continue
                    val name = cur.getString(1) ?: continue
                    val mime = cur.getString(2)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        val childPath = if (relPath.isEmpty()) name else "$relPath/$name"
                        queue.add(Triple(id, depth + 1, childPath))
                    } else {
                        visit(
                            Entry(
                                name = name,
                                uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id).toString(),
                                size = if (cur.isNull(3)) 0L else cur.getLong(3),
                                mimeType = mime,
                                dirUri = dirUri,
                                dirPath = relPath,
                            ),
                        )
                    }
                }
            }
        }
        return complete
    }

    companion object {
        private const val MAX_SCAN_DEPTH = 16
        private const val PROGRESS_STEP = 25
        private const val MIN_PAGES = 2
        private const val MIN_PAGES_WITH_VIDEO = 10
        private val COVER_HINTS = listOf("cover", "jacket", "main", "folder", "表紙", "표지")

        /** 작품 폴더가 아니라 '형식' 폴더로 보이는 이름. 이런 폴더는 한 단계 위가 작품이다. */
        private val FORMAT_DIR = Regex(
            """(?i)^(mp3|wav|flac|m4a|aac|ogg|opus|audio|voice|sound|音声|音声ファイル|本編|おまけ|特典|se([有無ありなし_\- ].*)?|bgm([_\- ].*)?|.*(^|[^a-z])(mp3|wav|flac)([^a-z]|$).*|.*(se有|se無|seあり|seなし|効果音).*)$""",
        )

        private val IMAGE_DIR = Regex("""(?i)^(画像|イラスト|image|images|img|cover|jacket|illust.*|표지|이미지)$""")

        val DOC_PROJECTION = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )

        /** 폴더 [identity]가 음성 폴더로 지정된 폴더 자신이거나 그 아래인지. */
        fun isVoiceDir(identity: String, voiceDirs: Set<String>): Boolean = voiceDirs.any { d ->
            // 저장소 최상위는 `primary:`처럼 콜론으로 끝난다.
            identity == d || identity.startsWith(if (d.endsWith(':') || d.endsWith('/')) d else "$d/")
        }

        private fun commonDir(a: String, b: String): String {
            val x = a.split('/')
            val y = b.split('/')
            return x.zip(y).takeWhile { it.first == it.second }.joinToString("/") { it.first }
        }

        fun isUnder(path: String, parent: String): Boolean =
            parent.isEmpty() || path == parent || path.startsWith("$parent/")

        /**
         * 오디오 파일이 든 폴더 → 작품 폴더.
         * 1) 경로에 RJ 코드 폴더가 있으면 가장 안쪽 것. 2) 아니면 형식 폴더(mp3/ 등)를 거슬러 올라간 곳.
         */
        private fun workPathOf(dirPath: String): String {
            if (dirPath.isEmpty()) return ""
            val segs = dirPath.split('/')
            val rj = segs.indexOfLast { MediaTypes.workCode(it) != null }
            if (rj >= 0) return segs.subList(0, rj + 1).joinToString("/")
            var end = segs.size
            while (end > 0 && FORMAT_DIR.matches(segs[end - 1])) end--
            return segs.subList(0, end).joinToString("/")
        }

        private val CHAPTER = Regex("""(?i)^(ch(apter)?|vol(ume)?|ep(isode)?|part|第|제|권|화|#)?[\s._-]*\d+.*$|^.{0,3}$""")

        /** 챕터 폴더(`Ch1`, `01`, `第3話`…)는 이름만으로는 무슨 작품인지 몰라 상위 폴더 이름을 앞에 붙인다. */
        private fun bookTitle(dirPath: String, rootName: String): String {
            if (dirPath.isEmpty()) return rootName
            val name = dirPath.substringAfterLast('/')
            if (!CHAPTER.matches(name)) return name
            val parent = if ('/' in dirPath) dirPath.substringBeforeLast('/').substringAfterLast('/') else rootName
            return "$parent · $name"
        }

        private fun sectionOf(dirPath: String, workPath: String): String =
            if (workPath.isEmpty()) dirPath else dirPath.removePrefix(workPath).trimStart('/')

        /**
         * 작품이 이 폴더의 이미지를 표지·삽화로 가져가는지.
         * 루트 자체가 작품이면 트리 전체를 가져가지 않고 루트와 이미지 폴더(画像/ 등)만 가져간다 —
         * 여러 종류가 섞인 폴더에서 오디오 한 개 때문에 만화가 전부 사라지지 않게.
         */
        private fun claimsImages(workPath: String, imageDirPath: String): Boolean {
            if (workPath.isNotEmpty()) return isUnder(imageDirPath, workPath)
            // 루트 바로 아래 이미지 폴더만 — 트리 깊숙한 곳의 일러스트 모음까지 가져가지 않게.
            return imageDirPath.isEmpty() || ('/' !in imageDirPath && IMAGE_DIR.matches(imageDirPath))
        }

        private fun isTimedText(uri: String): Boolean {
            val lower = Uri.decode(uri).lowercase()
            return lower.endsWith(".srt") || lower.endsWith(".vtt")
        }
    }
}
