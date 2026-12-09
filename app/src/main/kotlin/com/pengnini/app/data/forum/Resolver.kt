package com.pengnini.app.data.forum

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLDecoder
import kotlin.math.abs

/**
 * 링크 하나를 '바로 받을 수 있는 파일'들로 바꾼다. 앱 안 웹 화면을 열지 않고 받기 버튼만으로 받게 하는 핵심.
 *
 * - pixeldrain: 파일(/u/)·목록(/l/) — 공개 API로 이름·크기까지
 * - MEGA: 파일·폴더 — 링크의 키로 이름을 풀고, 받을 때 복호화
 * - KVS 계열 영상 사이트(rule34video 등): 페이지의 다운로드 링크·플레이어 설정에서 해상도별 주소
 * - 구글 드라이브·드롭박스: 직접 받기 주소로
 * - danbooru: 공개 API의 원본 파일 / iwara: 공개 API의 해상도별 주소 / mediafire: 받기 버튼 주소
 * - spankbang: 페이지의 해상도별 주소 / gofile·hanime 등 자동 받기를 막아 둔 곳: 웹 화면에서 받기
 * - 그 밖의 페이지: 다운로드 링크, video 태그, og:video, 스크립트 안의 영상 주소 순으로 찾는다
 *
 * 못 찾으면 [Result.Browser] — 그때만 웹 화면에서 찾는다.
 */
object Resolver {
    enum class Kind { VIDEO, SCRIPT, ARCHIVE, OTHER }

    data class Media(
        /** 받을 주소. MEGA는 `mega:` 주소(받을 때 실제 주소로 바꿈). */
        val url: String,
        /** 파일 이름(확장자 포함). 모르면 빈 문자열. */
        val name: String,
        val kind: Kind,
        /** 세로 해상도(1080 등). 모르면 0. */
        val quality: Int = 0,
        val size: Long = -1,
        /** 같은 영상의 다른 해상도끼리 같은 값. */
        val group: String,
        /** 이 파일을 찾은 원래 링크(주소가 만료되면 여기서 다시 찾는다). */
        val source: String,
        val referer: String? = null,
        /** MEGA 복호화 키. */
        val mega: String? = null,
        /** 폴더·목록 안에서의 상위 폴더 이름(같은 이름 파일 구분용). */
        val folder: String? = null,
    ) {
        val host: String get() = (if (url.startsWith("mega:")) "mega.nz" else PostParser.hostOf(url))
        /**
         * 미리보기 클립(관련 영상 썸네일 등)인지. 사람이 붙인 이름이 아니라 주소의 파일 이름으로만 본다
         * — 제목에 'preview'가 들어간 진짜 영상도 있다.
         */
        val preview: Boolean get() = !url.startsWith("mega:") && PREVIEW.containsMatchIn(PostParser.fileName(url))
    }

    sealed interface Result {
        data class Found(val media: List<Media>) : Result
        /** 자동으로 못 찾음 — 웹 화면에서 찾아야 한다. */
        data object Browser : Result
        data class Failed(val error: String) : Result
    }

    private val PREVIEW = Regex("(?i)(^|[_\\-. ])(preview|trailer|teaser|thumb)([_\\-. ]|$)")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private const val MAX_PAGE = 4 * 1024 * 1024

    val client: OkHttpClient get() = WebHttp.client

    // ---- 진입점 ----

    suspend fun resolve(url: String): Result = withContext(Dispatchers.IO) {
        try {
            val list = resolveBlocking(url)
            if (list.isEmpty()) Result.Browser else Result.Found(list)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Mega.ApiError) {
            Result.Failed(e.message ?: "mega")
        } catch (e: Exception) {
            Result.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    fun resolveBlocking(url: String): List<Media> {
        val u = url.toHttpUrlOrNull() ?: return emptyList()
        val host = u.host.removePrefix("www.")
        return when {
            isPixeldrain(host) -> pixeldrain(u, url)
            Mega.isMega(host) -> Mega.list(client, url)
            host == "drive.google.com" || host == "docs.google.com" || host == "drive.usercontent.google.com" -> drive(u, url)
            host == "dropbox.com" || host.endsWith(".dropbox.com") ->
                probe(u.newBuilder().removeAllQueryParameters("dl").addQueryParameter("dl", "1").build().toString(), url) { _, _ -> emptyList() }
            host == "danbooru.donmai.us" || host == "safebooru.donmai.us" -> danbooru(u, url)
            host == "iwara.tv" || host.endsWith(".iwara.tv") -> iwara(u, url)
            host == "mediafire.com" -> probe(url, url) { html, finalUrl -> mediafire(html, finalUrl, url) }
            host == "spankbang.com" || host.endsWith(".spankbang.com") -> probe(url, url) { html, finalUrl -> spankbang(html, finalUrl, url) }
            // 사람이 웹 화면에서 받도록 막아 둔 곳(받기 토큰을 페이지 스크립트가 만든다): 웹 화면의 받기 버튼으로.
            host in WEB_ONLY || WEB_ONLY.any { host.endsWith(".$it") } -> emptyList()
            VideoLinks.isStream(url) -> emptyList()
            else -> page(url)
        }
    }

    private val WEB_ONLY = setOf("gofile.io", "hanime.tv", "workupload.com", "krakenfiles.com")

    // ---- danbooru ----

    private fun danbooru(u: HttpUrl, source: String): List<Media> {
        val s = u.pathSegments.filter { it.isNotEmpty() }
        val id = s.getOrNull(1)?.takeIf { s.firstOrNull() == "posts" && it.all(Char::isDigit) } ?: return page(source)
        val p = getJson("https://${u.host}/posts/$id.json")
        val file = p.str("file_url") ?: return emptyList()
        val ext = p.str("file_ext").orEmpty().ifEmpty { PostParser.extOf(PostParser.fileName(file)) }
        return listOf(media(file, "danbooru_$id.$ext", null, p.long("file_size") ?: -1, "danbooru:$id", source, referer = source))
            .filter { it.kind == Kind.VIDEO }
    }

    // ---- iwara ----

    /** 받기 주소 목록을 줄 때 확인용으로 붙이는 값(사이트가 바꾸면 다음 값도 시도). */
    private val IWARA_SALT = listOf("mSvL05GfEmeEmsEYfGCnVpEjYgTJraJN", "5nFp9kmbNnHdAFhaqMvt")

    private fun iwara(u: HttpUrl, source: String): List<Media> {
        val s = u.pathSegments.filter { it.isNotEmpty() }
        val id = s.getOrNull(1)?.takeIf { s.firstOrNull() == "video" } ?: return emptyList()
        val v = getJson("https://api.iwara.tv/video/$id")
        val title = v.str("title").orEmpty()
        val fileUrl = v.str("fileUrl")?.toHttpUrlOrNull() ?: return emptyList()
        val fileId = fileUrl.pathSegments.lastOrNull().orEmpty()
        val expires = fileUrl.queryParameter("expires").orEmpty()
        for (salt in IWARA_SALT) {
            val sig = java.security.MessageDigest.getInstance("SHA-1").digest("${fileId}_${expires}_$salt".toByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            val req = Request.Builder().url(fileUrl).header("X-Version", sig).header("Accept", "application/json").build()
            val arr = client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) null else json.parseToJsonElement(r.body?.string().orEmpty()) as? JsonArray
            } ?: continue
            return arr.mapNotNull { it as? JsonObject }.mapNotNull { o ->
                val label = o.str("name").orEmpty()
                val dl = (o["src"] as? JsonObject)?.str("download") ?: return@mapNotNull null
                val href = if (dl.startsWith("//")) "https:$dl" else dl
                val q = label.toIntOrNull() ?: if (label.equals("Source", true)) 1080 else 0
                media(href, Downloads.safeName(title.ifEmpty { id }) + (if (label.isNotEmpty()) " $label" else "") + ".mp4", null, -1, "iwara:$id", source, referer = source, quality = q)
            }.sortedByDescending { it.quality }
        }
        return emptyList()
    }

    // ---- mediafire ----

    private val MF_LINK = Regex("""https?://download\d*\.mediafire\.com/[^"'\s<>]+""")
    private val MF_SCRAMBLED = Regex("""data-scrambled-url\s*=\s*["']([A-Za-z0-9+/=]+)["']""")

    private fun mediafire(html: String, pageUrl: String, source: String): List<Media> {
        val href = MF_LINK.find(html)?.value
            ?: MF_SCRAMBLED.find(html)?.groupValues?.get(1)?.let { runCatching { String(android.util.Base64.decode(it, android.util.Base64.DEFAULT)) }.getOrNull() }
                ?.takeIf { it.startsWith("http") }
            ?: return emptyList()
        val name = decode(PostParser.fileName(href))
        return listOf(media(href, name, null, -1, "mf:$pageUrl", source, referer = pageUrl))
    }

    // ---- spankbang ----

    private val SB_STREAM = Regex("""['"](\d{3,4}p|4k)['"]\s*:\s*\[\s*['"](https?:[^'"]+\.mp4[^'"]*)['"]""")

    private fun spankbang(html: String, pageUrl: String, source: String): List<Media> {
        val title = OG_TITLE.find(html)?.groupValues?.get(1)?.let { Forum.unescape(it).trim() }.orEmpty()
        val list = SB_STREAM.findAll(html).map { m ->
            val q = quality(m.groupValues[1])
            val href = m.groupValues[2].replace("\\/", "/")
            media(href, Downloads.safeName(title.ifEmpty { "video" }) + " ${q}p.mp4", null, -1, "sb:$pageUrl", source, referer = pageUrl, quality = q)
        }.distinctBy { it.quality }.toList()
        return list.ifEmpty { parseHtml(html, pageUrl, source) }.sortedByDescending { it.quality }
    }

    // ---- pixeldrain ----

    private fun isPixeldrain(h: String) = h == "pixeldrain.com" || h == "pixeldrain.net" || h == "pixeldra.in"

    private fun pixeldrain(u: HttpUrl, source: String): List<Media> {
        val s = u.pathSegments.filter { it.isNotEmpty() }
        val base = "https://pixeldrain.com"
        return when {
            s.size >= 2 && (s[0] == "u" || (s[0] == "api" && s.getOrNull(1) == "file")) -> {
                val id = if (s[0] == "u") s[1] else s.getOrNull(2) ?: return emptyList()
                val info = getJson("$base/api/file/$id/info")
                // 내려받기 한도에 걸려 사람 확인이 필요한 파일은 웹 화면으로.
                if (info.str("availability").orEmpty().contains("captcha")) return emptyList()
                listOf(pdMedia(info, id, source))
            }
            s.size >= 2 && (s[0] == "l" || (s[0] == "api" && s.getOrNull(1) == "list")) -> {
                val id = if (s[0] == "l") s[1] else s.getOrNull(2) ?: return emptyList()
                val list = getJson("$base/api/list/$id")
                val files = (list["files"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                // 목록 주소 뒤에 #item=N 이 있으면 그 파일만.
                val item = u.fragment?.substringAfter("item=", "")?.toIntOrNull()
                val picked = if (item != null && item in files.indices) listOf(files[item]) else files
                picked.mapNotNull { f -> f.str("id")?.let { pdMedia(f, it, source) } }.filter { it.kind != Kind.OTHER }
            }
            else -> page(source)
        }
    }

    private fun pdMedia(o: JsonObject, id: String, source: String) = media(
        url = "https://pixeldrain.com/api/file/$id?download",
        name = o.str("name").orEmpty(),
        mime = o.str("mime_type"),
        size = o.long("size") ?: -1,
        group = "pd:$id",
        source = source,
    )

    // ---- 구글 드라이브 ----

    private fun drive(u: HttpUrl, source: String): List<Media> {
        val s = u.pathSegments
        if ("folders" in s) return emptyList()
        val id = s.indexOf("d").takeIf { it >= 0 && it + 1 < s.size }?.let { s[it + 1] } ?: u.queryParameter("id") ?: return emptyList()
        val first = "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
        // 큰 파일은 '바이러스 검사 못 함' 확인 화면이 먼저 온다 — 그 화면의 양식으로 실제 주소를 만든다.
        return probe(first, source) { html, _ ->
            val form = Regex("""<form[^>]+id="download-form"[^>]+action="([^"]+)"""").find(html)?.groupValues?.get(1)
                ?: return@probe emptyList()
            val inputs = Regex("""<input[^>]+type="hidden"[^>]+name="([^"]+)"[^>]+value="([^"]*)"""").findAll(html)
                .joinToString("&") { "${it.groupValues[1]}=${it.groupValues[2]}" }
            val url = Forum.unescape(form) + (if (form.contains('?')) "&" else "?") + inputs
            listOf(media(url, "", null, -1, "drive:$id", source))
        }.ifEmpty { listOf(media(first, "", null, -1, "drive:$id", source)) }
    }

    // ---- 일반 페이지 ----

    private fun page(url: String): List<Media> = probe(url, url) { html, finalUrl -> parseHtml(html, finalUrl, url) }

    /**
     * [url]을 열어 본다. 영상 같은 파일이 바로 오면 그 파일 하나, 웹 페이지면 [onHtml]로 넘긴다.
     * 페이지를 열 때 받은 쿠키는 웹 화면 저장소에 남아, 이어지는 내려받기에 쓰인다.
     */
    private fun probe(url: String, source: String, onHtml: (String, String) -> List<Media>): List<Media> {
        val req = Request.Builder().url(url)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val type = r.header("Content-Type").orEmpty().lowercase()
            val finalUrl = r.request.url.toString()
            if (!type.startsWith("text/") && !type.contains("html") && !type.contains("json") && !type.contains("xml")) {
                val name = fileNameFrom(r) ?: PostParser.fileName(finalUrl)
                val m = media(finalUrl, name, type, r.body?.contentLength() ?: -1, finalUrl, source)
                return if (m.kind == Kind.OTHER && !type.startsWith("application/octet-stream")) emptyList() else listOf(m)
            }
            val html = r.body?.byteStream()?.use { readText(it) } ?: return emptyList()
            return onHtml(html, finalUrl)
        }
    }

    private fun readText(input: java.io.InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        while (out.size() < MAX_PAGE) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toString("UTF-8")
    }

    private val ANCHOR = Regex("""<a\s[^>]*?href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TAG = Regex("<[^>]+>")
    private val VIDEO_TAG = Regex("""<(?:video|source)\b[^>]*?\bsrc\s*=\s*["']([^"']+)["'][^>]*>""", RegexOption.IGNORE_CASE)
    private val META = Regex("""<meta\s[^>]*?(?:property|name|itemprop)\s*=\s*["'](og:video(?::secure_url|:url)?|twitter:player:stream|contentUrl)["'][^>]*?content\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val META_REV = Regex("""<meta\s[^>]*?content\s*=\s*["']([^"']+)["'][^>]*?(?:property|name|itemprop)\s*=\s*["'](og:video(?::secure_url|:url)?|twitter:player:stream|contentUrl)["']""", RegexOption.IGNORE_CASE)
    private val SCRIPT_URL = Regex("""https?:(?:\\?/){2}[^"'\s<>()]+?\.(?:mp4|webm|mkv|mov|m4v)(?:/|\\?/)?(?:\?[^"'\s<>]*)?(?=["'\s<>]|\\")""", RegexOption.IGNORE_CASE)
    private val KVS_VAR = Regex("""\b(video_url|video_alt_url\d*)\s*:\s*'([^']+)'""")
    private val KVS_TEXT = Regex("""\b(video_url|video_alt_url\d*)_text\s*:\s*'([^']*)'""")
    private val KVS_LICENSE = Regex("""\blicense_code\s*:\s*'([^']+)'""")
    private val TITLE = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val OG_TITLE = Regex("""<meta\s[^>]*?property\s*=\s*["']og:title["'][^>]*?content\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)

    /**
     * 페이지에서 받을 영상 찾기. 앞의 방법에서 찾으면 뒤는 보지 않는다
     * (관련 영상 미리보기 같은 잡음이 섞이지 않게).
     */
    fun parseHtml(html: String, pageUrl: String, source: String = pageUrl): List<Media> {
        val title = (OG_TITLE.find(html)?.groupValues?.get(1) ?: TITLE.find(html)?.groupValues?.get(1))
            ?.let { Forum.unescape(it.replace(TAG, "")).trim() }.orEmpty()
        val group = "page:$pageUrl"

        // 1) 다운로드 링크: <a href="...영상..." download> 또는 download_filename=…, 이름·크기가 함께 붙은 경우가 많다.
        val downloads = ANCHOR.findAll(html).mapNotNull { m ->
            val href = absolute(Forum.unescape(m.groupValues[1]), pageUrl) ?: return@mapNotNull null
            val tagText = m.value.substringBefore('>')
            val text = Forum.unescape(m.groupValues[2].replace(TAG, " ")).replace(Regex("\\s+"), " ").trim()
            val u = href.toHttpUrlOrNull() ?: return@mapNotNull null
            val fname = u.queryParameter("download_filename")
            val ext = PostParser.extOf(fname ?: PostParser.fileName(href))
            val isDl = fname != null || u.queryParameter("download") == "true" ||
                Regex("""\sdownload(\s|=|$)""", RegexOption.IGNORE_CASE).containsMatchIn(tagText)
            if (!isDl || ext !in PostParser.VIDEO_EXT) return@mapNotNull null
            val name = fname ?: PostParser.fileName(href)
            media(href, decode(name), null, sizeIn(text), group, source, referer = pageUrl, quality = quality(text).takeIf { it > 0 } ?: quality(name))
        }.toList().distinctBy { it.url }
        if (downloads.isNotEmpty()) return downloads.withTitle(title)

        // 2) KVS 플레이어 설정(해상도별 주소, 필요하면 라이선스로 주소 복원).
        val license = KVS_LICENSE.find(html)?.groupValues?.get(1)
        val texts = KVS_TEXT.findAll(html).associate { it.groupValues[1] to it.groupValues[2] }
        val kvs = KVS_VAR.findAll(html).mapNotNull { m ->
            val raw = m.groupValues[2]
            val real = (if (license != null) kvsRealUrl(raw, license) else raw.removePrefix("function/0/")) ?: return@mapNotNull null
            val href = absolute(real, pageUrl) ?: return@mapNotNull null
            if (PostParser.extOf(PostParser.fileName(href)) !in PostParser.VIDEO_EXT) return@mapNotNull null
            val q = quality(texts[m.groupValues[1]].orEmpty()).takeIf { it > 0 } ?: quality(PostParser.fileName(href))
            media(href, PostParser.fileName(href), null, -1, group, source, referer = pageUrl, quality = q)
        }.toList().distinctBy { it.url }.filterNot { it.preview }
        if (kvs.isNotEmpty()) return kvs.withTitle(title)

        // 3) video 태그·메타 태그·영상 파일을 가리키는 링크.
        val tags = (VIDEO_TAG.findAll(html).map { it.groupValues[1] } + ANCHOR.findAll(html).map { it.groupValues[1] } +
            META.findAll(html).map { it.groupValues[2] } + META_REV.findAll(html).map { it.groupValues[1] })
            .mapNotNull { absolute(Forum.unescape(it), pageUrl) }
            .filter { PostParser.extOf(PostParser.fileName(it)) in PostParser.VIDEO_EXT && !it.startsWith("blob:") }
            .distinct()
            .map { media(it, PostParser.fileName(it), null, -1, group, source, referer = pageUrl) }
            .filterNot { it.preview }
            .toList()
        if (tags.isNotEmpty()) return tags.withTitle(title)

        // 4) 스크립트 안에 적힌 영상 주소(xvideos 계열 등).
        val inScript = SCRIPT_URL.findAll(html).map { it.value.replace("\\/", "/") }
            .mapNotNull { absolute(it, pageUrl) }
            .distinct()
            .map { media(it, PostParser.fileName(it), null, -1, group, source, referer = pageUrl) }
            .filterNot { it.preview }
            .take(12)
            .toList()
        return inScript.withTitle(title)
    }

    /** 같은 영상의 여러 해상도에는 페이지 제목을 이름으로(파일 이름이 숫자뿐인 곳이 많다). */
    private fun List<Media>.withTitle(title: String): List<Media> {
        if (title.isBlank()) return this
        return map { m ->
            val stem = m.name.substringBeforeLast('.')
            if (m.name.isEmpty() || stem.all { it.isDigit() || it == '_' || it == '-' || it == 'p' }) {
                val ext = PostParser.extOf(m.name).ifEmpty { "mp4" }
                m.copy(name = Downloads.safeName(title) + (if (m.quality > 0) " ${m.quality}p" else "") + ".$ext")
            } else m
        }.sortedByDescending { it.quality }
    }

    // ---- KVS ----

    /** KVS 플레이어의 가려진 주소(function/0/…)를 라이선스 코드로 되돌린다. 가려지지 않았으면 그대로. */
    fun kvsRealUrl(videoUrl: String, license: String): String? {
        if (!videoUrl.startsWith("function/0/")) return videoUrl
        val rest = videoUrl.removePrefix("function/0/")
        val scheme = rest.substringBefore("://", "")
        if (scheme.isEmpty()) return rest
        val afterScheme = rest.substringAfter("://")
        val hostPart = afterScheme.substringBefore('/')
        val pathAndQuery = afterScheme.substringAfter('/', "")
        val path = "/" + pathAndQuery.substringBefore('?')
        val query = pathAndQuery.substringAfter('?', "")
        val parts = path.split('/').toMutableList()
        if (parts.size < 4) return rest
        val token = kvsToken(license) ?: return rest
        val hash = parts[3].take(32)
        if (hash.length < 32 || token.size < 32) return rest
        val idx = IntArray(32) { it }
        var accum = 0
        for (src in 31 downTo 0) {
            accum += token[src]
            val dest = (src + accum) % 32
            val t = idx[src]
            idx[src] = idx[dest]
            idx[dest] = t
        }
        parts[3] = String(CharArray(32) { hash[idx[it]] }) + parts[3].drop(32)
        return "$scheme://$hostPart" + parts.joinToString("/") + (if (query.isNotEmpty()) "?$query" else "")
    }

    private fun kvsToken(license: String): IntArray? {
        val l = license.replace("$", "")
        if (l.isEmpty() || !l.all { it.isDigit() }) return null
        val values = l.map { it - '0' }
        val mod = l.replace('0', '1')
        val center = mod.length / 2
        val front = mod.substring(0, center + 1).toLongOrNull() ?: return null
        val back = mod.substring(center).toLongOrNull() ?: return null
        val m = (4 * abs(front - back)).toString().take(center + 1)
        val out = ArrayList<Int>()
        m.forEachIndexed { index, c ->
            for (offset in 0 until 4) {
                val v = values.getOrNull(index + offset) ?: return null
                out += (v + (c - '0')) % 10
            }
        }
        return out.toIntArray()
    }

    // ---- 도우미 ----

    fun media(
        url: String,
        name: String,
        mime: String? = null,
        size: Long = -1,
        group: String,
        source: String,
        referer: String? = null,
        quality: Int = 0,
        mega: String? = null,
        folder: String? = null,
    ): Media {
        val n = name.ifEmpty { PostParser.fileName(url).takeIf { PostParser.extOf(it).isNotEmpty() }.orEmpty() }
        return Media(
            url = url,
            name = n,
            kind = kindOf(n, mime),
            quality = quality.takeIf { it > 0 } ?: quality(n),
            size = size,
            group = group,
            source = source,
            referer = referer,
            mega = mega,
            folder = folder,
        )
    }

    fun kindOf(name: String, mime: String?): Kind {
        val ext = PostParser.extOf(name)
        val m = mime.orEmpty().lowercase()
        return when {
            ext == "funscript" -> Kind.SCRIPT
            ext in PostParser.VIDEO_EXT || m.startsWith("video/") -> Kind.VIDEO
            ext in setOf("zip", "7z", "rar") || m.contains("zip") -> Kind.ARCHIVE
            // 이름을 모르는 직접 받기(드라이브 등)는 영상으로 본다 — 받을 때 형식을 다시 확인한다.
            ext.isEmpty() && (m.isEmpty() || m.startsWith("application/octet-stream")) -> Kind.VIDEO
            else -> Kind.OTHER
        }
    }

    private val Q_P = Regex("""(?i)(?<![0-9])(2160|1440|1080|720|540|480|360|240)p?(?![0-9])""")

    /** 이름·문구에서 해상도 읽기(1080p, _720.mp4, 4K…). */
    fun quality(s: String): Int {
        // 5K·6K·8K(VR에 흔함)는 세로 줄 수로 맞춰 둔다 — 정렬과 '이 기기에서 재생 가능한지' 판단에 쓴다.
        Regex("(?i)\\b([5-8])k\\b").find(s)?.groupValues?.get(1)?.toIntOrNull()?.let { return it * 540 }
        if (Regex("(?i)\\b(4k|uhd)\\b").containsMatchIn(s)) return 2160
        return Q_P.findAll(s).mapNotNull { it.groupValues[1].toIntOrNull() }.maxOrNull() ?: 0
    }

    private fun sizeIn(text: String): Long {
        val m = Regex("""(?i)([0-9]+(?:[.,][0-9]+)?)\s*(KB|MB|GB)""").find(text) ?: return -1
        val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return -1
        val mul = when (m.groupValues[2].uppercase()) {
            "KB" -> 1024.0
            "MB" -> 1024.0 * 1024
            else -> 1024.0 * 1024 * 1024
        }
        return (v * mul).toLong()
    }

    private fun decode(s: String) = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    private fun absolute(href: String, base: String): String? {
        if (href.startsWith("javascript:") || href.startsWith("#") || href.startsWith("data:") || href.startsWith("blob:")) return null
        val b = base.toHttpUrlOrNull() ?: return href.takeIf { it.startsWith("http") }
        return b.resolve(href)?.toString()
    }

    private fun fileNameFrom(r: Response): String? {
        val d = r.header("Content-Disposition") ?: return null
        val star = Regex("""filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)""").find(d)?.groupValues?.get(1)
        val plain = Regex("""filename\s*=\s*"?([^";]+)"?""").find(d)?.groupValues?.get(1)
        return (star ?: plain)?.let(::decode)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun getJson(url: String): JsonObject {
        val req = Request.Builder().url(url).header("Accept", "application/json").build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            return json.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject ?: throw IOException("bad json")
        }
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull

    // ---- 받은 뒤 주소가 만료됐을 때 ----

    /** [old]와 같은 영상(같은 해상도·이름)을 원래 링크에서 다시 찾는다. */
    fun refind(source: String, old: Media?, quality: Int, name: String?): Media? {
        val list = runCatching { resolveBlocking(source) }.getOrNull().orEmpty().filter { it.kind == Kind.VIDEO || it.kind == Kind.ARCHIVE }
        if (list.isEmpty()) return null
        return list.firstOrNull { name != null && it.name == name }
            ?: list.firstOrNull { quality > 0 && it.quality == quality }
            ?: list.firstOrNull { old != null && it.group == old.group }
            ?: list.takeIf { it.size == 1 || it.map { m -> m.group }.distinct().size == 1 }?.maxByOrNull { it.quality }
    }
}
