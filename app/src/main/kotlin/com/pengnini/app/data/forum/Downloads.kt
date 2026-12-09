package com.pengnini.app.data.forum

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.pengnini.app.Container
import com.pengnini.app.data.online.Online
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/**
 * 영상·스크립트 내려받기. 사용자가 고른 폴더(SAF)에 같은 이름으로 저장하고,
 * 다 받으면 그 폴더를 라이브러리에 넣고(이미 있으면 다시 스캔) 자동 연결되게 한다.
 * 영상은 한 번에 하나씩 차례로 받고, 끊기면 받은 곳부터 이어받는다.
 */
object Downloads {
    @Serializable
    data class Task(
        val id: Long,
        val topicId: Int,
        val title: String,
        val base: String,
        val url: String,
        val folder: String,
        /** 쿠키는 넣지 않는다(요청마다 그 주소의 쿠키만 붙인다). */
        val headers: Map<String, String> = emptyMap(),
        val state: State = State.QUEUED,
        val done: Long = 0,
        val total: Long = -1,
        val error: String? = null,
        val part: String? = null,
        val fileName: String? = null,
        /** 이 파일을 찾은 원래 링크. 받기 주소가 만료되면 여기서 다시 찾는다. */
        val source: String? = null,
        /** MEGA 파일 복호화 키. */
        val mega: String? = null,
        val quality: Int = 0,
        /** 원래 파일 이름(확장자 판단용). */
        val hint: String? = null,
        /** 압축 파일(zip·7z): 앱 안에 받아 두었다가 풀어서 폴더에 넣는다. */
        val archive: Boolean = false,
        /** 압축을 푸는 중(받기는 끝남). */
        val extracting: Boolean = false,
        /** 받는 속도(바이트/초). 화면 표시용이라 저장하지 않는다. */
        @kotlinx.serialization.Transient val speed: Long = 0,
    )

    @Serializable
    enum class State { QUEUED, RUNNING, PAUSED, DONE, FAILED }

    enum class Added { QUEUED, EXISTS, ALREADY_QUEUED }

    private lateinit var app: Application
    private val store by lazy { app.filesDir.resolve("downloads.json") }
    private val doneStore by lazy { app.filesDir.resolve("downloads_done.txt") }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    val tasks: StateFlow<List<Task>> = _tasks

    /** 영상이나 스크립트를 받은 적 있는 글 번호(목록의 '받음' 표시). */
    private val _doneTopics = MutableStateFlow<Set<Int>>(emptySet())
    val doneTopics: StateFlow<Set<Int>> = _doneTopics

    /** 일꾼·현재 작업 정보는 이 자물쇠 안에서만 바꾼다(동시에 두 일꾼이 뜨거나 깨움을 놓치지 않게). */
    private val lock = Any()
    private var worker: Job? = null
    private var current: Job? = null
    @Volatile private var currentId: Long = 0
    @Volatile private var pausing: Long = 0
    @Volatile private var removing: Long = 0
    private val rescans = ConcurrentHashMap<String, Job>()
    @Volatile private var loaded = false

    /**
     * 작업 번호. 시각으로 만들되 앞 번호보다 반드시 크게 — '전체 받기'처럼 한순간에 여러 개를 넣으면
     * 같은 번호가 생겨 멈춤·지우기가 엉뚱한 항목까지 건드렸다.
     */
    private val lastId = java.util.concurrent.atomic.AtomicLong(0)
    private fun newId(): Long {
        while (true) {
            val prev = lastId.get()
            val next = maxOf(System.currentTimeMillis(), prev + 1)
            if (lastId.compareAndSet(prev, next)) return next
        }
    }

    /** 파일 쓰기는 한 줄로 — 겹쳐 쓰다 파일이 깨지지 않게. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val io = Dispatchers.IO.limitedParallelism(1)

    /** 요청마다 '그 주소'의 웹 화면 쿠키만 붙이고, 받은 쿠키는 웹 화면 저장소에 둔다(접근 토큰을 쿠키로 주는 곳이 있다). */
    private val client get() = WebHttp.client

    fun init(app: Application) {
        this.app = app
    }

    /** 처음 쓸 때 저장된 목록을 읽는다. 앱이 죽어 멈춘 받기는 '일시 정지'로 둔다. */
    @Synchronized
    fun load() {
        if (loaded) return
        loaded = true
        val list = runCatching { json.decodeFromString(ListSerializer(Task.serializer()), store.readText()) }.getOrDefault(emptyList())
        _tasks.value = list.map { t ->
            val clean = t.copy(headers = t.headers.filterKeys { !it.equals("Cookie", ignoreCase = true) })
            if (clean.state == State.RUNNING || clean.state == State.QUEUED) clean.copy(state = State.PAUSED) else clean
        }
        _doneTopics.value = runCatching { doneStore.readLines().mapNotNull { it.trim().toIntOrNull() }.toSet() }.getOrDefault(emptySet())
        list.maxOfOrNull { it.id }?.let { max -> lastId.updateAndGet { maxOf(it, max) } }
        // 예전에 확장자가 떨어진 채 저장된 영상을 고친다(라이브러리에 안 잡히고 재생도 안 되던 파일).
        if (list.any { it.state == State.DONE && it.fileName != null }) Online.scope.launch { runCatching { repairNames() } }
    }

    /** 다 받은 영상 중 저장소가 확장자를 떼어 버린 것('이름'만 남은 파일)을 원래 이름으로 고친다. */
    private fun repairNames() {
        _tasks.value.filter { it.state == State.DONE && it.fileName != null }.groupBy { it.folder }.forEach { (tree, ts) ->
            val dir = folderOf(tree) ?: return@forEach
            val files = dir.listFiles().associateBy { it.name.orEmpty() }
            var fixed = false
            ts.forEach { t ->
                val want = t.fileName ?: return@forEach
                if (files.containsKey(want)) return@forEach
                val bare = files[t.base]?.takeIf { it.isFile } ?: return@forEach
                fixName(dir, bare.uri, want)
                fixed = true
            }
            if (fixed) scheduleRescan(tree)
        }
    }

    /** 지금 받는 중이거나 기다리는 것이 있는지(알림 서비스가 내려가도 되는지). */
    fun active(): Boolean = _tasks.value.any { it.state == State.QUEUED || it.state == State.RUNNING }

    private fun save() {
        Online.scope.launch(io) {
            // 쓰는 순간의 최신 목록을 임시 파일에 쓰고 바꿔 끼운다.
            val text = json.encodeToString(ListSerializer(Task.serializer()), _tasks.value)
            runCatching {
                val tmp = store.resolveSibling("downloads.json.tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(store)) {
                    store.writeText(text)
                    tmp.delete()
                }
            }
        }
    }

    private fun markDone(topicId: Int) {
        if (topicId <= 0 || topicId in _doneTopics.value) return
        _doneTopics.update { it + topicId }
        Online.scope.launch(io) { runCatching { doneStore.writeText(_doneTopics.value.joinToString("\n")) } }
    }

    private fun edit(id: Long, f: (Task) -> Task) {
        _tasks.update { l -> l.map { if (it.id == id) f(it) else it } }
    }

    // ---- 파일 도우미 ----

    /** 파일 이름에 못 쓰는 글자를 빼고 적당한 길이로. */
    fun safeName(title: String): String {
        val s = title.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), " ")
            .replace(Regex("\\s+"), " ").trim().trim('.')
        return s.take(120).trim().ifEmpty { "video" }
    }

    /**
     * 사용자가 적은 저장 이름을 파일 이름 앞부분으로 바꾼다. 비었으면 null.
     * 확장자는 받는 파일에서 붙이므로, 적어 넣은 영상·스크립트 확장자는 떼어 이중(.mp4.mp4)이 되지 않게 한다.
     */
    fun baseFromInput(input: String): String? {
        var s = input.trim()
        while (true) {
            val ext = PostParser.extOf(s)
            if (ext.isEmpty() || (ext !in PostParser.VIDEO_EXT && ext != "funscript" && ext != "zip")) break
            s = s.dropLast(ext.length + 1).trimEnd()
        }
        if (s.isBlank()) return null
        return safeName(s)
    }

    private fun folderOf(tree: String): DocumentFile? =
        if (tree.isEmpty()) null else runCatching { DocumentFile.fromTreeUri(app, Uri.parse(tree)) }.getOrNull()?.takeIf { it.canWrite() }

    /** 받을 폴더에 쓸 수 있는지(폴더가 지워졌거나 권한이 풀렸으면 false). IO 스레드에서. */
    fun canWrite(tree: String): Boolean = folderOf(tree) != null

    /** [base].영상확장자 파일이 이미 있으면 그 이름. 폴더를 훑으므로 IO 스레드에서 부른다. */
    fun existingVideo(tree: String, base: String): String? {
        val dir = folderOf(tree) ?: return null
        return dir.listFiles().firstOrNull { f ->
            val n = f.name ?: return@firstOrNull false
            n.startsWith("$base.") && PostParser.extOf(n) in PostParser.VIDEO_EXT && n.length == base.length + 1 + PostParser.extOf(n).length
        }?.name
    }

    /** 폴더 안 파일 이름들(소문자). 화면의 '받음' 표시용. IO 스레드에서. */
    fun namesIn(tree: String): Set<String> {
        if (tree.isEmpty()) return emptySet()
        val root = Uri.parse(tree)
        val children = runCatching {
            DocumentsContract.buildChildDocumentsUriUsingTree(root, DocumentsContract.getTreeDocumentId(root))
        }.getOrNull() ?: return emptySet()
        val out = HashSet<String>()
        runCatching {
            app.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
                while (c.moveToNext()) c.getString(0)?.let { out += it.lowercase() }
            }
        }
        return out
    }

    // ---- 스크립트 ----

    sealed interface ScriptResult {
        data class Saved(val name: String, val converted: Boolean) : ScriptResult
        data object Exists : ScriptResult
        data object NoFolder : ScriptResult
        data object Invalid : ScriptResult
        data class Failed(val error: String) : ScriptResult
    }

    private const val MAX_SCRIPT_BYTES = 30 * 1024 * 1024

    /**
     * 스크립트를 [base] 이름의 스크립트 파일로 저장한다. [files]를 차례로 시도해 처음 유효한 것을 쓴다
     * (압축 파일이면 안의 스크립트들 가운데 고른다).
     */
    suspend fun saveScript(topicId: Int, base: String, files: List<Forum.FileLink>, tree: String, overwrite: Boolean): ScriptResult =
        withContext(Dispatchers.IO) {
            val dir = folderOf(tree) ?: return@withContext ScriptResult.NoFolder
            val name = "$base.funscript"
            val existing = dir.findFile(name)
            if (existing != null && !overwrite) return@withContext ScriptResult.Exists
            var lastError: String? = null
            for (f in files) {
                val bytes = try {
                    fetch(f)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e.message ?: e.javaClass.simpleName
                    continue
                }
                val picked = if (PostParser.extOf(f.name) == "zip" || PostParser.extOf(PostParser.fileName(f.url)) == "zip") {
                    runCatching { fromZip(bytes) }.getOrNull()
                } else {
                    ScriptPick.normalize(bytes)
                } ?: continue
                existing?.delete()
                val doc = dir.createFile("application/octet-stream", name) ?: return@withContext ScriptResult.Failed("create")
                app.contentResolver.openOutputStream(doc.uri, "wt")?.use { it.write(picked.bytes) }
                    ?: return@withContext ScriptResult.Failed("write")
                markDone(topicId)
                scheduleRescan(tree)
                return@withContext ScriptResult.Saved(doc.name ?: name, picked.converted)
            }
            if (lastError != null) ScriptResult.Failed(lastError) else ScriptResult.Invalid
        }

    private fun fetch(f: Forum.FileLink): ByteArray {
        val url = if (f.url.startsWith("mega:")) Mega.downloadUrl(client, f.url) else f.url
        val req = Request.Builder().url(url).build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val body = r.body ?: throw IOException("empty")
            val bytes = body.byteStream().use { readCapped(it, MAX_SCRIPT_BYTES) }
            return f.mega?.let { Mega.cipher(it, 0).doFinal(bytes) } ?: bytes
        }
    }

    /** 최대 [limit]바이트까지만 읽는다(넘으면 오류). 압축 폭탄·거대 파일 방지. */
    private fun readCapped(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > limit) throw IOException("too large")
        }
        return out.toByteArray()
    }

    private fun fromZip(bytes: ByteArray): ScriptPick.Result? {
        val entries = mutableListOf<Pair<String, ByteArray>>()
        var total = 0L
        ZipInputStream(bytes.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (!e.isDirectory && e.name.lowercase().endsWith(".funscript")) {
                    val data = readCapped(z, MAX_SCRIPT_BYTES)
                    total += data.size
                    if (total > 2L * MAX_SCRIPT_BYTES) throw IOException("too large")
                    entries += e.name.substringAfterLast('/') to data
                }
            }
        }
        val order = ScriptPick.rank(entries.map { Forum.FileLink(it.first, it.first) })
        for (f in order) {
            val data = entries.first { it.first == f.name }.second
            ScriptPick.normalize(data)?.let { return it }
        }
        return null
    }

    // ---- 영상 ----

    /**
     * 영상 받기를 줄에 세운다. 같은 이름 파일이 이미 있으면 [overwrite] 없이는 넣지 않는다.
     * 폴더를 훑으므로 IO 스레드에서 부른다.
     */
    fun enqueue(
        topicId: Int,
        title: String,
        base: String,
        url: String,
        tree: String,
        headers: Map<String, String>,
        overwrite: Boolean,
        source: String? = null,
        mega: String? = null,
        quality: Int = 0,
        hint: String? = null,
        archive: Boolean = false,
    ): Added {
        load()
        val same = _tasks.value.filter { it.base == base && it.folder == tree }
        if (same.any { it.state == State.QUEUED || it.state == State.RUNNING }) return Added.ALREADY_QUEUED
        // 같은 주소로 멈춘 받기가 있으면 새로 시작하지 않고 이어받는다.
        same.firstOrNull { it.url == url && (it.state == State.PAUSED || it.state == State.FAILED) && it.part != null }?.let {
            resume(it.id)
            return Added.QUEUED
        }
        if (!overwrite && existingVideo(tree, base) != null) return Added.EXISTS
        val t = Task(
            id = newId(),
            topicId = topicId,
            title = title,
            base = base,
            url = url,
            folder = tree,
            headers = headers.filterKeys { !it.equals("Cookie", ignoreCase = true) },
            source = source,
            mega = mega,
            quality = quality,
            hint = hint,
            archive = archive,
        )
        // 같은 이름의 예전 항목은 조각 파일까지 지우고 바꾼다.
        same.forEach { dropPart(it) }
        _tasks.update { listOf(t) + it.filterNot { o -> o.base == base && o.folder == tree } }
        save()
        kick()
        return Added.QUEUED
    }

    fun resume(id: Long) {
        edit(id) { if (it.state == State.PAUSED || it.state == State.FAILED) it.copy(state = State.QUEUED, error = null) else it }
        save()
        kick()
    }

    fun pause(id: Long) {
        synchronized(lock) {
            if (id == currentId) {
                pausing = id
                current?.cancel()
                return
            }
        }
        edit(id) { if (it.state == State.QUEUED) it.copy(state = State.PAUSED) else it }
        save()
    }

    /** 목록에서 지운다. 다 받지 못한 조각 파일도 지운다(다 받은 파일은 그대로). */
    fun remove(id: Long) {
        synchronized(lock) {
            if (id == currentId) {
                removing = id
                current?.cancel()
                return
            }
        }
        val t = _tasks.value.firstOrNull { it.id == id } ?: return
        _tasks.update { l -> l.filterNot { it.id == id } }
        save()
        dropPart(t)
    }

    fun clearFinished() {
        _tasks.update { l -> l.filterNot { it.state == State.DONE } }
        save()
    }

    fun pauseAll() {
        _tasks.update { l -> l.map { if (it.state == State.QUEUED) it.copy(state = State.PAUSED) else it } }
        val running = currentId
        if (running != 0L) pause(running)
        save()
    }

    /** 조각 파일 지우기(저장소 작업이라 IO 스레드에서). */
    private fun dropPart(t: Task) {
        val p = t.part ?: return
        Online.scope.launch {
            runCatching {
                val u = Uri.parse(p)
                if (u.scheme == "file") java.io.File(u.path!!).delete() else DocumentsContract.deleteDocument(app.contentResolver, u)
            }
        }
    }

    /** 압축 파일을 풀기 전까지 받아 두는 곳(앱 전용 저장 공간). */
    private fun archiveTemp(id: Long): java.io.File {
        val dir = app.getExternalFilesDir("downloads") ?: app.filesDir.resolve("downloads")
        dir.mkdirs()
        return dir.resolve("$id.part")
    }

    private fun partDoc(p: String): DocumentFile? {
        val u = Uri.parse(p)
        return if (u.scheme == "file") DocumentFile.fromFile(java.io.File(u.path!!)) else DocumentFile.fromSingleUri(app, u)
    }

    private fun kick() {
        synchronized(lock) {
            if (worker != null) return
            worker = Online.scope.launch {
                DownloadService.start(app)
                var ok = 0
                var failed = 0
                while (true) {
                    // 할 일이 없음을 확인하고 일꾼을 비우는 것까지 한 번에 — 그 사이 들어온 일을 놓치지 않게.
                    val next = synchronized(lock) {
                        _tasks.value.lastOrNull { it.state == State.QUEUED }.also { n ->
                            if (n == null) worker = null else currentId = n.id
                        }
                    } ?: break
                    val job = launch { run(next.id) }
                    synchronized(lock) { current = job }
                    job.join()
                    synchronized(lock) {
                        current = null
                        currentId = 0
                    }
                    when (_tasks.value.firstOrNull { it.id == next.id }?.state) {
                        State.DONE -> ok++
                        State.FAILED -> failed++
                        else -> Unit
                    }
                }
                DownloadService.stop(app)
                // 다 끝나면 진행 알림이 사라지므로, 몇 개 받았고 몇 개 실패했는지 알림으로 남긴다.
                if (ok + failed > 0) DownloadService.finished(app, ok, failed)
            }
        }
    }

    private suspend fun run(id: Long) {
        // 고른 뒤 사이에 멈춤·지우기가 눌렸으면 시작하지 않는다.
        var claimed: Task? = null
        _tasks.update { l ->
            l.map {
                if (it.id == id && it.state == State.QUEUED) it.copy(state = State.RUNNING, error = null).also { c -> claimed = c } else it
            }
        }
        var t = claimed ?: return
        save()
        try {
            // 고르는 순간과 작업이 등록되는 순간 사이에 눌린 멈춤·지우기.
            if (id == pausing || id == removing) throw CancellationException("stopped")
            val dir = folderOf(t.folder) ?: throw IOException("folder")
            // 조각 파일(.part)에 받다가 다 받으면 이름을 바꾼다 — 받는 중인 파일이 라이브러리에 잡히지 않게.
            var part = t.part?.let(::partDoc)?.takeIf { it.exists() }
            var have = part?.length() ?: 0L
            if (part == null) {
                part = withContext(Dispatchers.IO) {
                    // 압축은 앱 안에 받아 두고 푼다(풀고 나면 지운다). 영상은 받을 폴더에 바로.
                    if (t.archive) archiveTemp(t.id).let { f -> f.delete(); f.createNewFile(); DocumentFile.fromFile(f) }
                    else dir.createFile("application/octet-stream", "${t.base}.part")
                } ?: throw IOException("create")
                have = 0L
                t = t.copy(part = part.uri.toString(), done = 0)
                edit(t.id) { it.copy(part = t.part, done = 0) }
                save()
            }
            var attempt = 0
            var retries = 0
            while (true) {
                try {
                    transfer(t, part, have)?.let { t = it }
                    break
                } catch (e: Exception) {
                    // 멈춤·지우기로 끊긴 연결은 다시 붙지 않는다.
                    currentCoroutineContext().ensureActive()
                    if (id == pausing || id == removing) throw e
                    // 받기 주소가 만료된 듯하면(거절·페이지가 옴) 원래 링크에서 한 번 다시 찾아 이어받는다.
                    val expired = e is NotVideo || (e is HttpStatus && e.code in setOf(401, 403, 404, 410, 498))
                    val src = t.source
                    if (expired && src != null && attempt++ == 0 && !t.url.startsWith("mega:")) {
                        val again = withContext(Dispatchers.IO) { Resolver.refind(src, null, t.quality, t.hint) } ?: throw e
                        t = t.copy(url = again.url, headers = again.referer?.let { mapOf("Referer" to it) } ?: t.headers)
                        val nt = t
                        edit(t.id) { it.copy(url = nt.url, headers = nt.headers) }
                        save()
                        have = part.length()
                        continue
                    }
                    // 잠깐 끊긴 연결·서버 오류는 몇 번 기다렸다 받은 곳부터 저절로 이어받는다(실패로 멈추지 않게).
                    val transient = (e is IOException && e !is HttpStatus && e !is NotVideo) ||
                        (e is HttpStatus && e.code in setOf(408, 429, 500, 502, 503, 504))
                    if (!transient || retries >= MAX_RETRIES) throw e
                    retries++
                    edit(t.id) { it.copy(speed = 0) }
                    delay(3000L * retries)
                    have = part.length()
                }
            }
            if (t.archive) {
                val file = java.io.File(part.uri.path!!)
                edit(t.id) { it.copy(extracting = true, done = 0, total = -1, speed = 0) }
                val ctx = currentCoroutineContext()
                val main = withContext(Dispatchers.IO) {
                    Archives.extract(app, file, dir, t.base, alive = { ctx.isActive && id != pausing && id != removing }) { d, total ->
                        edit(t.id) { it.copy(done = d, total = total) }
                        DownloadService.progress(app, t.base, d, total, queued(), 0)
                    }
                }
                file.delete()
                edit(t.id) { it.copy(state = State.DONE, part = null, error = null, speed = 0, extracting = false, fileName = main) }
                markDone(t.topicId)
                save()
                scheduleRescan(t.folder)
                return
            }
            // 이름 정리: 같은 이름이 있으면(덮어쓰기) 지우고 바꾼다.
            val finalName = t.fileName ?: "${t.base}.mp4"
            withContext(Dispatchers.IO) {
                dir.findFile(finalName)?.takeIf { it.uri.toString() != part.uri.toString() }?.delete()
                val renamed = runCatching { DocumentsContract.renameDocument(app.contentResolver, part.uri, finalName) }.getOrNull()
                    ?: if (part.renameTo(finalName)) part.uri else null
                if (renamed == null) throw IOException("rename")
                // 일부 기기의 저장소는 '.part'로 만든 파일(형식 미상)을 바꿀 때 확장자를 떼어 버린다 —
                // 확장자 없는 영상은 라이브러리에 안 잡히거나 재생되지 않는다. 실제 이름을 확인하고,
                // 틀렸으면 영상 형식으로 새 파일을 만들어 옮긴다.
                val got = runCatching { DocumentFile.fromSingleUri(app, renamed)?.name }.getOrNull()
                if (got != null && !got.equals(finalName, ignoreCase = true)) fixName(dir, renamed, finalName)
            }
            edit(t.id) { it.copy(state = State.DONE, part = null, error = null, speed = 0) }
            markDone(t.topicId)
            save()
            scheduleRescan(t.folder)
        } catch (e: Exception) {
            val cancelled = e is CancellationException || !currentCoroutineContext().isActive || id == pausing || id == removing
            if (!cancelled) {
                fail(id, e)
                return
            }
            if (id == removing) {
                removing = 0
                _tasks.value.firstOrNull { it.id == id }?.let { dropPart(it) }
                _tasks.update { l -> l.filterNot { it.id == id } }
            } else {
                if (id == pausing) pausing = 0
                edit(id) { it.copy(state = State.PAUSED, speed = 0, extracting = false) }
            }
            save()
        }
    }

    private const val MAX_RETRIES = 4

    /** [src]를 [name] 이름의 영상 파일로 다시 만든다(확장자에 맞는 형식으로 만들면 저장소가 이름을 지킨다). */
    private fun fixName(dir: DocumentFile, src: Uri, name: String) {
        // 한 번 더 이름만 바꿔 본다(이번엔 파일 형식이 정해져 있지 않아 대개 그대로 둔다).
        val again = runCatching { DocumentsContract.renameDocument(app.contentResolver, src, name) }.getOrNull()
        if (again != null && runCatching { DocumentFile.fromSingleUri(app, again)?.name }.getOrNull().equals(name, true)) return
        val cur = again ?: src
        val ext = PostParser.extOf(name)
        val mime = when (ext) {
            "webm" -> "video/webm"
            "mkv" -> "video/x-matroska"
            "mov" -> "video/quicktime"
            "m4v" -> "video/x-m4v"
            "avi" -> "video/x-msvideo"
            "wmv" -> "video/x-ms-wmv"
            else -> "video/mp4"
        }
        // 영상 형식으로 만들면 저장소가 확장자를 붙여 준다(이름에 확장자를 넣으면 두 번 붙는 저장소도 있어 뺀다).
        val target = dir.createFile(mime, name.substringBeforeLast('.')) ?: return
        val ok = runCatching {
            app.contentResolver.openInputStream(cur)!!.use { i ->
                app.contentResolver.openOutputStream(target.uri, "wt")!!.use { o -> i.copyTo(o, 1024 * 1024) }
            }
        }.isSuccess
        if (ok) runCatching { DocumentsContract.deleteDocument(app.contentResolver, cur) } else target.delete()
    }

    class HttpStatus(val code: Int) : IOException("HTTP $code")

    /** 한 번 연결해 [part]에 이어 쓴다. 바뀐 작업 정보(파일 이름·크기)를 돌려준다. */
    private suspend fun transfer(task: Task, part: DocumentFile, from: Long): Task? {
        var t = task
        var have = from
        val url = if (t.url.startsWith("mega:")) withContext(Dispatchers.IO) { Mega.downloadUrl(client, t.url) } else t.url
        val rb = Request.Builder().url(url)
        t.headers.forEach { (k, v) -> rb.header(k, v) }
        if (have > 0) rb.header("Range", "bytes=$have-")
        val call = client.newCall(rb.build())
        coroutineScope {
                // 멈춤·지우기(취소)가 오면 바로 연결을 끊어, 막혀 있던 읽기가 곧장 빠져나오게 한다.
                val watcher = launch {
                    try {
                        awaitCancellation()
                    } finally {
                        call.cancel()
                    }
                }
                try {
                    withContext(Dispatchers.IO) {
                        call.execute().use { r ->
                            if (r.code == 416 && have > 0) return@use // 이미 끝까지 받았다
                            if (!r.isSuccessful) throw HttpStatus(r.code)
                            val type = r.header("Content-Type").orEmpty().lowercase()
                            if (type.startsWith("text/html") || type.startsWith("application/json")) throw NotVideo()
                            val append = r.code == 206 && have > 0
                            if (!append) have = 0
                            val len = r.body?.contentLength() ?: -1
                            val total = if (len > 0) have + len else -1
                            val ext = extFrom(t.hint, r.request.url.toString(), r.header("Content-Disposition"), type)
                            t = t.copy(total = total, fileName = if (t.archive) null else "${t.base}.$ext")
                            val fileName = t.fileName
                            edit(t.id) { it.copy(total = total, done = have, fileName = fileName) }
                            // MEGA는 받으면서 푼다(이어받기면 그 위치의 카운터부터).
                            val cipher = t.mega?.let { Mega.cipher(it, have) }
                            app.contentResolver.openOutputStream(part.uri, if (append) "wa" else "wt")!!.use { out ->
                                r.body!!.byteStream().use { input ->
                                    val buf = ByteArray(256 * 1024)
                                    var last = System.currentTimeMillis()
                                    var lastDone = have
                                    var speed = 0L
                                    var done = have
                                    while (true) {
                                        coroutineContext.ensureActive()
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        if (cipher != null) out.write(cipher.update(buf, 0, n)) else out.write(buf, 0, n)
                                        done += n
                                        val now = System.currentTimeMillis()
                                        if (now - last > 1000) {
                                            // 1초마다 속도(바로 앞 값과 섞어 덜 출렁이게).
                                            val instant = (done - lastDone) * 1000 / (now - last)
                                            speed = if (speed == 0L) instant else (speed * 2 + instant) / 3
                                            last = now
                                            lastDone = done
                                            val d = done
                                            val sp = speed
                                            edit(t.id) { it.copy(done = d, speed = sp) }
                                            DownloadService.progress(app, t.fileName ?: t.base, d, total, queued(), sp)
                                        }
                                    }
                                    edit(t.id) { it.copy(done = done) }
                                    // 연결이 오류 없이 일찍 닫혀도(크기를 알 때) 덜 받은 파일을 '완료'로 넘기지 않는다 —
                                    // 덜 받은 영상은 재생되지 않는다. 오류로 던지면 받은 곳부터 저절로 이어받는다.
                                    if (total > 0 && done < total) throw IOException("unexpected end of stream")
                                }
                            }
                        }
                    }
                } finally {
                    watcher.cancel()
                }
            }
        return t
    }

    private fun fail(id: Long, e: Exception) {
        if (e is NotVideo) {
            _tasks.value.firstOrNull { it.id == id }?.let { dropPart(it) }
            edit(id) { it.copy(state = State.FAILED, error = ERR_NOT_VIDEO, part = null, done = 0) }
        } else if (e.message in ARCHIVE_ERRORS) {
            // 풀 수 없는 압축은 받아 둔 파일이 쓸모없다 — 지운다(다시 하면 처음부터 받는다).
            _tasks.value.firstOrNull { it.id == id }?.let { dropPart(it) }
            edit(id) { it.copy(state = State.FAILED, error = e.message, part = null, done = 0, speed = 0, extracting = false) }
        } else {
            edit(id) { it.copy(state = State.FAILED, error = errorCode(e), speed = 0, extracting = false) }
        }
        save()
    }

    private val ARCHIVE_ERRORS = setOf(Archives.ERR_FORMAT, Archives.ERR_PASSWORD, Archives.ERR_EMPTY, Archives.ERR_MEMORY)

    const val ERR_NOT_VIDEO = "not_video"
    const val ERR_FOLDER = "folder"
    const val ERR_NETWORK = "network"

    /** 화면에서 알아듣기 쉬운 말로 바꿀 수 있게 오류를 몇 가지로 나눠 둔다(HTTP는 'HTTP 403' 그대로). */
    private fun errorCode(e: Exception): String = when {
        e is HttpStatus -> e.message.orEmpty()
        e.message == "folder" -> ERR_FOLDER
        e is java.net.UnknownHostException || e is java.net.SocketTimeoutException ||
            e is java.net.ConnectException || e is javax.net.ssl.SSLException -> ERR_NETWORK
        e is IOException && e.message.orEmpty().let { it.contains("reset", true) || it.contains("closed", true) || it.contains("unexpected end", true) } -> ERR_NETWORK
        else -> e.message ?: e.javaClass.simpleName
    }

    private class NotVideo : IOException("not video")

    private fun queued() = _tasks.value.count { it.state == State.QUEUED }

    private fun extFrom(hint: String?, url: String, disposition: String?, type: String): String {
        hint?.let { PostParser.extOf(it) }?.takeIf { it in PostParser.VIDEO_EXT }?.let { return it }
        disposition?.let { d ->
            Regex("""filename\*?=(?:UTF-8'')?"?([^";]+)""", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)?.let {
                val e = PostParser.extOf(Uri.decode(it))
                if (e in PostParser.VIDEO_EXT) return e
            }
        }
        PostParser.extOf(PostParser.fileName(url)).takeIf { it in PostParser.VIDEO_EXT }?.let { return it }
        return when {
            "webm" in type -> "webm"
            "matroska" in type -> "mkv"
            "quicktime" in type -> "mov"
            "x-msvideo" in type -> "avi"
            else -> "mp4"
        }
    }

    /** 받은 폴더를 라이브러리에 넣는다(이미 있으면 다시 스캔). 같은 폴더가 잇따라 끝나면 한 번만. */
    private fun scheduleRescan(tree: String) {
        rescans.remove(tree)?.cancel()
        rescans[tree] = Online.scope.launch {
            delay(1500)
            runCatching { Container.libraryRepo.addDownloadFolder(Uri.parse(tree)) }
        }
    }
}
