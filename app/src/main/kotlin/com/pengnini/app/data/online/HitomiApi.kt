package com.pengnini.app.data.online

import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** 사이트 데이터 접근. 사이트의 search.js / galleryblock.js / results.js 동작을 그대로 옮겼다. */
class HitomiApi(private val http: OkHttpClient) {

    private val blockCache = LruCache<Int, GalleryBlock>(800)
    private val galleryCache = LruCache<Int, Gallery>(48)
    private val nozomiCache = object : LruCache<String, IntArray>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: IntArray) = value.size * 4 + 64
    }
    private val nozomiAt = HashMap<String, Long>()
    @Volatile private var galleriesVersion: Pair<String, Long>? = null

    // ---------------------------------------------------------------- 저수준

    /** fresh = true 면 HTTP 캐시를 건너뛰고 서버에서 새로 받는다 (잘못 캐시된 응답 의심 시) */
    private suspend fun get(url: String, range: LongRange? = null, fresh: Boolean = false): Pair<ByteArray, Headers> {
        val req = Request.Builder().url(url).apply {
            if (range != null) header("Range", "bytes=${range.first}-${range.last}")
            if (fresh) cacheControl(CacheControl.FORCE_NETWORK)
        }.build()
        // 화면을 떠나거나 글자를 더 치면 요청도 바로 끊는다.
        return suspendCancellableCoroutine { cont ->
            val call = http.newCall(req)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = cont.resumeWith(Result.failure(e))

                override fun onResponse(call: Call, response: Response) = cont.resumeWith(
                    runCatching {
                        response.use { r ->
                            if (!r.isSuccessful) throw HttpException(r.code, url.substringAfterLast('/'))
                            r.body!!.bytes() to r.headers
                        }
                    },
                )
            })
        }
    }

    private suspend fun getText(url: String, fresh: Boolean = false): String = String(get(url, fresh = fresh).first, Charsets.UTF_8)

    private fun ints(bytes: ByteArray, offset: Int = 0, count: Int = (bytes.size - offset) / 4): IntArray {
        val buf = ByteBuffer.wrap(bytes, offset, count * 4).order(ByteOrder.BIG_ENDIAN)
        return IntArray(count) { buf.getInt() }
    }

    // ---------------------------------------------------------------- nozomi

    data class SearchState(
        val area: String = "all",
        val tag: String = "index",
        val language: String = "all",
        val orderby: String = "date",
        val orderbykey: String = "added",
    )

    fun address(s: SearchState): String {
        val base = "${Net.ltn}/n"
        val tag = Uri.encode(s.tag, ":")
        return if (s.orderby != "date" || s.orderbykey == "published") {
            if (s.area == "all") "$base/${s.orderby}/${s.orderbykey}-${s.language}.nozomi"
            else "$base/${s.area}/${s.orderby}/${s.orderbykey}/$tag-${s.language}.nozomi"
        } else {
            if (s.area == "all") "$base/$tag-${s.language}.nozomi"
            else "$base/${s.area}/$tag-${s.language}.nozomi"
        }
    }

    /** 전체 목록 캐시는 5분까지만 쓴다(그 뒤엔 새로 받아 최신 작품이 보이게). */
    private fun freshCached(address: String): IntArray? {
        val at = synchronized(nozomiAt) { nozomiAt[address] } ?: 0L
        return nozomiCache.get(address)?.takeIf { System.currentTimeMillis() - at < 5 * 60_000 }
    }

    private fun putCache(address: String, all: IntArray) {
        nozomiCache.put(address, all)
        synchronized(nozomiAt) { nozomiAt[address] = System.currentTimeMillis() }
    }

    /** nozomi 일부(페이지)만 Range 로 받는다. 반환: (id 목록, 전체 개수) */
    suspend fun nozomiPage(address: String, offset: Int, count: Int): Pair<IntArray, Int> {
        freshCached(address)?.let { all ->
            val end = minOf(all.size, offset + count)
            return (if (offset >= end) IntArray(0) else all.copyOfRange(offset, end)) to all.size
        }
        val (bytes, headers) = try {
            get(address, offset * 4L until (offset + count) * 4L)
        } catch (e: HttpException) {
            if (e.code == 416 || e.code == 404) return IntArray(0) to offset
            throw e
        }
        val total = headers["Content-Range"]?.substringAfter('/')?.toLongOrNull()?.let { (it / 4).toInt() }
        if (total == null) {
            // 서버가 Range 를 무시하고 전체를 보낸 경우
            val all = ints(bytes)
            putCache(address, all)
            val end = minOf(all.size, offset + count)
            return (if (offset >= end) IntArray(0) else all.copyOfRange(offset, end)) to all.size
        }
        return ints(bytes) to total
    }

    suspend fun nozomiAll(address: String): IntArray = withContext(Dispatchers.Default) { nozomiAllInner(address) }

    private suspend fun nozomiAllInner(address: String): IntArray {
        freshCached(address)?.let { return it }
        val all = try {
            ints(get(address).first)
        } catch (e: HttpException) {
            if (e.code == 404) IntArray(0) else throw e
        }
        putCache(address, all)
        return all
    }

    // ---------------------------------------------------------------- 제목 검색 (galleries B-tree 인덱스)

    private class Node(val keys: List<ByteArray>, val datas: List<Pair<Long, Int>>, val subs: LongArray)

    private suspend fun galleriesVersion(): String {
        galleriesVersion?.let { if (System.currentTimeMillis() - it.second < 10 * 60_000) return it.first }
        val v = getText("${Net.ltn}/galleriesindex/version?_=${System.currentTimeMillis()}").trim()
        galleriesVersion = v to System.currentTimeMillis()
        return v
    }

    private fun decodeNode(data: ByteArray): Node {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        val nKeys = buf.getInt()
        val keys = ArrayList<ByteArray>(nKeys)
        repeat(nKeys) {
            val size = buf.getInt()
            require(size in 1..32) { "bad key size" }
            keys += ByteArray(size).also { buf.get(it) }
        }
        val nDatas = buf.getInt()
        val datas = ArrayList<Pair<Long, Int>>(nDatas)
        repeat(nDatas) { datas += buf.getLong() to buf.getInt() }
        val subs = LongArray(17) { buf.getLong() }
        return Node(keys, datas, subs)
    }

    private suspend fun nodeAt(version: String, address: Long): Node =
        decodeNode(get("${Net.ltn}/galleriesindex/galleries.$version.index", address..address + 463).first)

    private fun compare(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val x = a[i].toInt() and 0xff
            val y = b[i].toInt() and 0xff
            if (x != y) return if (x < y) -1 else 1
        }
        return 0
    }

    private suspend fun idsForText(term: String): IntArray {
        val version = galleriesVersion()
        val key = MessageDigest.getInstance("SHA-256").digest(term.toByteArray(Charsets.UTF_8)).copyOf(4)
        var node = nodeAt(version, 0)
        var data: Pair<Long, Int>? = null
        while (true) {
            coroutineContext.ensureActive()
            if (node.keys.isEmpty()) break
            var cmp = -1
            var i = 0
            while (i < node.keys.size) {
                cmp = compare(key, node.keys[i])
                if (cmp <= 0) break
                i++
            }
            if (cmp == 0) { data = node.datas[i]; break }
            if (node.subs.all { it == 0L } || node.subs[i] == 0L) break
            node = nodeAt(version, node.subs[i])
        }
        val (offset, length) = data ?: return IntArray(0)
        if (length <= 0 || length > 100_000_000) return IntArray(0)
        val bytes = get("${Net.ltn}/galleriesindex/galleries.$version.data", offset until offset + length).first
        val n = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).getInt()
        if (n <= 0 || bytes.size != n * 4 + 4) return IntArray(0)
        return ints(bytes, 4, n)
    }

    // ---------------------------------------------------------------- 검색

    suspend fun idsForTerm(term: String, base: SearchState): IntArray {
        val q = term.replace('_', ' ')
        val i = q.indexOf(':')
        if (i > 0) {
            val left = q.substring(0, i)
            val right = q.substring(i + 1)
            val st = when (left) {
                "female", "male" -> base.copy(area = "tag", tag = q)
                "language" -> base.copy(language = right)
                else -> base.copy(area = left, tag = right)
            }
            return nozomiAll(address(st))
        }
        return idsForText(q)
    }

    private fun IntArray.keepIn(other: IntArray, keep: Boolean): IntArray {
        val sorted = other.copyOf().also { it.sort() }
        return filter { (sorted.binarySearch(it) >= 0) == keep }.toIntArray()
    }

    /** 검색 결과 전체 id (results.js 의 do_search 와 동일한 방식) */
    // 수백만 개 id 교집합·정렬이라 메인 스레드에서 돌리면 화면이 멈춘다.
    suspend fun search(terms: List<Term>, language: String, sort: Sort): IntArray = withContext(Dispatchers.Default) {
        val state = SearchState(language = language, orderby = sort.orderby, orderbykey = sort.key)
        val positives = terms.filter { !it.exclude }.map { it.text }
            .sortedBy { if (':' in it) 0 else 1 }.toMutableList()
        val negatives = terms.filter { it.exclude }.map { it.text }

        val useBase = positives.isEmpty() ||
            (':' !in positives[0] && (sort.key != "added" || language != "all")) ||
            (sort.orderby == "popular" && positives.none { ':' in it && !it.startsWith("language:") })
        val first = if (useBase) null else positives.removeAt(0)

        val baseJob = async { if (first == null) nozomiAll(address(state)) else idsForTerm(first, state) }
        val posJobs = positives.map { t -> async { idsForTerm(t, state) } }
        val negJobs = negatives.map { t -> async { idsForTerm(t, state) } }

        var results = baseJob.await()
        for (p in posJobs.awaitAll()) results = results.keepIn(p, true)
        for (n in negJobs.awaitAll()) results = results.keepIn(n, false)
        // 결과가 캐시 배열 그 자체일 수 있으니 복사본을 섞는다.
        if (sort.random) results = results.copyOf().also { it.shuffle() }
        results
    }

    /** 여러 태그 결과를 합친 피드 (최신순) */
    suspend fun union(terms: List<String>, language: String): IntArray = coroutineScope {
        val st = SearchState(language = language)
        val results = terms.map { t -> async { runCatching { idsForTerm(t, st) } } }.awaitAll()
        // 전부 실패했다면 "결과 없음"이 아니라 오류로 알려 다시 시도할 수 있게 한다
        if (results.isNotEmpty() && results.all { it.isFailure }) throw results.first().exceptionOrNull()!!
        val lists = results.map { it.getOrDefault(IntArray(0)) }
        val all = IntArray(lists.sumOf { it.size })
        var p = 0
        for (l in lists) { l.copyInto(all, p); p += l.size }
        all.sort()
        val out = ArrayList<Int>(all.size)
        var prev = Int.MIN_VALUE
        for (k in all.indices.reversed()) {
            val v = all[k]
            if (v != prev) out += v
            prev = v
        }
        out.toIntArray()
    }

    // ---------------------------------------------------------------- 자동완성

    suspend fun suggest(input: String): List<Suggestion> {
        val q = input.lowercase().replace('_', ' ').trim()
        if (q.isEmpty()) return emptyList()
        val i = q.indexOf(':')
        val field = if (i > 0) q.substring(0, i) else "global"
        val term = if (i > 0) q.substring(i + 1) else q
        if (term.isEmpty()) return emptyList()

        suspend fun fetch(f: String): List<Suggestion> {
            val b = HttpUrl.Builder().scheme("https").host("tagindex.${Net.site}").addPathSegment(f)
            val chars = term.map {
                when (it) { ' ' -> "_"; '/' -> "slash"; '.' -> "dot"; else -> it.toString() }
            }
            chars.forEachIndexed { idx, c -> b.addPathSegment(if (idx == chars.lastIndex) "$c.json" else c) }
            val arr = JSONArray(getText(b.build().toString()))
            return List(arr.length()) {
                val a = arr.getJSONArray(it)
                Suggestion(Tag(a.optString(2), a.getString(0)), a.optInt(1))
            }
        }

        if (field == "global") return runCatching { fetch("global") }.getOrDefault(emptyList())
        val direct = runCatching { fetch(field) }.getOrDefault(emptyList())
        if (direct.isNotEmpty()) return direct.map { if (it.tag.ns.isEmpty()) it.copy(tag = Tag(field, it.tag.name)) else it }
        return runCatching { fetch("global") }.getOrDefault(emptyList()).filter { it.tag.ns == field }
    }

    // ---------------------------------------------------------------- 갤러리

    suspend fun block(id: Int): GalleryBlock {
        blockCache.get(id)?.let { return it }
        galleryCache.get(id)?.let { return it.toBlock().also { b -> blockCache.put(id, b) } }
        val url = "${Net.ltn}/galleryblock/$id.html"
        val html = getText(url)
        val block = try {
            BlockParser.parse(id, html)
        } catch (e: ParseException) {
            // 오류 페이지나 잘못 캐시된 응답일 수 있으니 캐시를 건너뛰고 한 번만 다시 받아 본다
            BlockParser.parse(id, getText(url, fresh = true))
        }
        return block.also { blockCache.put(id, it) }
    }

    /** 이번 실행에서 본 작품들(자동완성 후보용). */
    fun seenBlocks(): Collection<GalleryBlock> = blockCache.snapshot().values

    fun cachedBlock(id: Int): GalleryBlock? = blockCache.get(id)

    suspend fun gallery(id: Int): Gallery {
        galleryCache.get(id)?.let { return it }
        val url = "${Net.ltn}/galleries/$id.js"
        val js = getText(url)
        val g = try {
            decodeGallery(js)
        } catch (e: ParseException) {
            decodeGallery(getText(url, fresh = true))
        }
        return g.also { galleryCache.put(id, it) }
    }

    private fun decodeGallery(js: String): Gallery {
        val i = js.indexOf('{')
        if (i < 0) throw ParseException("galleries.js")
        val o = try {
            JSONObject(js.substring(i))
        } catch (e: JSONException) {
            throw ParseException("galleries.js", e)
        }
        if (!o.has("files")) throw ParseException("galleries.js: files 없음")
        return try {
            parseGallery(o)
        } catch (e: JSONException) {
            throw ParseException("galleries.js", e)
        }
    }

    private fun parseGallery(o: JSONObject): Gallery {
        fun list(k: String, field: String): List<String> = o.optJSONArray(k)?.let { a ->
            List(a.length()) { a.getJSONObject(it).optString(field) }.filter { it.isNotEmpty() }
        } ?: emptyList()

        val tags = o.optJSONArray("tags")?.let { a ->
            List(a.length()) {
                val t = a.getJSONObject(it)
                val ns = when {
                    t.optString("female") == "1" -> "female"
                    t.optString("male") == "1" -> "male"
                    else -> "tag"
                }
                Tag(ns, t.getString("tag"))
            }
        } ?: emptyList()

        val files = o.optJSONArray("files")?.let { a ->
            List(a.length()) {
                val f = a.getJSONObject(it)
                ImageFile(f.getString("hash"), f.optString("name"), f.optInt("width"), f.optInt("height"), f.optInt("hasavif") == 1)
            }
        } ?: emptyList()

        val related = o.optJSONArray("related")?.let { a -> List(a.length()) { a.getInt(it) } } ?: emptyList()

        return Gallery(
            id = o.optString("id").toIntOrNull() ?: o.optInt("id"),
            title = o.optString("title"),
            japaneseTitle = o.optString("japanese_title").takeIf { it.isNotEmpty() && it != "null" },
            type = o.optString("type"),
            language = o.optString("language").takeIf { it.isNotEmpty() && it != "null" },
            languageLocal = o.optString("language_localname").takeIf { it.isNotEmpty() && it != "null" },
            artists = list("artists", "artist"),
            groups = list("groups", "group"),
            series = list("parodys", "parody"),
            characters = list("characters", "character"),
            tags = tags.sortedWith(compareBy({ nsOrder(it.ns) }, { it.name })),
            date = o.optString("date"),
            files = files,
            related = related,
        )
    }

    private fun nsOrder(ns: String) = when (ns) { "female" -> 0; "male" -> 1; else -> 2 }
}

/** galleryblock HTML 파서 (정규식 기반, 가볍게) */
object BlockParser {
    private val reType = Regex("""^\s*<div class="([a-z]+)""")
    private val reTitle = Regex("""<h1 class="lillie"><a [^>]*>(.*?)</a></h1>""", RegexOption.DOT_MATCHES_ALL)
    // 오래된 작품은 썸네일 주소가 없어진 옛 서버(옛 썸네일 호스트)로 적혀 있다. 사이트도 JS 로 호스트를 바꿔 쓰므로 경로만 취한다.
    private val reThumb = Regex("""data-src="//[^/"]+/(webpbigtn/[^"]+?)"""")
    private val reLink = Regex("""href="/(artist|group|series|character)/([^"]+?)-all\.html">(.*?)</a>""")
    private val reLang = Regex("""href="/index-([a-z]+)\.html">(.*?)</a>""")
    private val reTag = Regex("""href="/tag/([^"]+?)-all\.html">""")
    private val reDate = Regex("""<p class="[^"]*date[^"]*"[^>]*>(.*?)</p>""")

    // &amp; 를 먼저 바꾸면 "&amp;lt;" 가 "<" 로 두 번 풀린다.
    fun unescape(s: String): String = s.replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&#039;", "'").replace("&apos;", "'")
        .replace("&amp;", "&").trim()

    fun parse(id: Int, html: String): GalleryBlock {
        val links = reLink.findAll(html).map { it.groupValues[1] to unescape(Uri.decode(it.groupValues[2])) }.toList()
        fun of(kind: String) = links.filter { it.first == kind }.map { it.second }.distinct()
        val lang = reLang.find(html)
        val tags = reTag.findAll(html).map {
            val raw = Uri.decode(it.groupValues[1])
            val i = raw.indexOf(':')
            if (i > 0) Tag(raw.substring(0, i), raw.substring(i + 1)) else Tag("tag", raw)
        }.distinct().sortedWith(compareBy({ when (it.ns) { "female" -> 0; "male" -> 1; else -> 2 } }, { it.name })).toList()

        val title = reTitle.find(html)?.groupValues?.get(1)?.let(::unescape)
        val thumb = reThumb.find(html)?.groupValues?.get(1)?.let { "https://tn.${Net.domain}/$it" }
        // 제목과 썸네일이 모두 없으면 오류 페이지거나 사이트 형식이 바뀐 것이다. 빈 카드를 캐시하지 말고 실패로 알린다.
        if (title == null && thumb == null) throw ParseException("galleryblock/$id")

        return GalleryBlock(
            id = id,
            type = reType.find(html)?.groupValues?.get(1) ?: "",
            title = title ?: "#$id",
            thumb = thumb,
            language = lang?.groupValues?.get(1),
            languageLocal = lang?.groupValues?.get(2)?.let(::unescape),
            artists = of("artist"),
            groups = of("group"),
            series = of("series"),
            characters = of("character"),
            tags = tags,
            date = reDate.find(html)?.groupValues?.get(1)?.trim() ?: "",
        )
    }
}
