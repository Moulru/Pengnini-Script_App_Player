package com.pengnini.app.data.forum

import android.webkit.CookieManager
import android.webkit.WebSettings
import com.pengnini.app.data.online.Online
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder

/**
 * 온라인 영상 게시판(포럼 JSON API). 로그인은 앱 안 웹 화면에서 사용자가 직접 하고,
 * 그 웹 화면의 쿠키를 그대로 빌려 쓴다(앱이 비밀번호를 다루지 않음).
 * 실험실에서 켜기 전에는 이 객체가 아무 요청도 보내지 않는다.
 */
object Forum {
    const val HOST = "discuss.eroscripts.com"
    const val BASE = "https://$HOST"

    /** 웹 화면과 같은 UA를 써야 같은 세션으로 인정받는다. */
    val userAgent: String by lazy {
        runCatching { WebSettings.getDefaultUserAgent(Online.app) }.getOrDefault(Online.USER_AGENT)
    }

    fun isForumHost(host: String) = host == HOST || host.endsWith(".$HOST")

    /** 게시판 주소에만 웹 화면의 쿠키를 붙인다. 다른 곳으로는 절대 보내지 않는다. */
    object Cookies : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            if (!isForumHost(url.host)) return emptyList()
            val raw = runCatching { CookieManager.getInstance().getCookie(url.toString()) }.getOrNull() ?: return emptyList()
            return raw.split(';').mapNotNull { Cookie.parse(url, it.trim()) }
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (!isForumHost(url.host)) return
            val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
            cookies.forEach { cm.setCookie(url.toString(), it.toString()) }
        }
    }

    val headers = Interceptor { chain ->
        val req = chain.request()
        if (isForumHost(req.url.host)) {
            val b = req.newBuilder().header("User-Agent", userAgent)
            // Chrome으로 로그인했으면(사용자 API 키) 그 키를 붙인다. 이 게시판 주소에만.
            ForumAuth.key()?.let { b.header("User-Api-Key", it).header("User-Api-Client-Id", ForumAuth.clientId()) }
            chain.proceed(b.build())
        } else {
            chain.proceed(req)
        }
    }

    fun loggedInCookie(): Boolean =
        runCatching { CookieManager.getInstance().getCookie(BASE)?.contains("_t=") == true }.getOrDefault(false)

    /** 로그아웃: 이 게시판 쿠키만 지운다. */
    fun logout() {
        val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
        val raw = cm.getCookie(BASE) ?: return
        raw.split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }.forEach { name ->
            cm.setCookie(BASE, "$name=; Max-Age=0; Path=/")
            cm.setCookie(BASE, "$name=; Max-Age=0; Path=/; Domain=$HOST")
        }
        cm.flush()
        category = null
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    class HttpError(val code: Int) : IOException("HTTP $code")

    private suspend fun get(path: String): JsonObject = withContext(Dispatchers.IO) {
        val url = if (path.startsWith("http")) path else BASE + path
        val req = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("X-Requested-With", "XMLHttpRequest")
            .build()
        Online.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw HttpError(r.code)
            json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject
        }
    }

    // ---- 로그인 상태 ----

    /** 로그인한 사용자 이름. 로그인 안 했으면 null. */
    suspend fun currentUser(): String? = try {
        get("/session/current.json").obj("current_user")?.str("username")
    } catch (e: HttpError) {
        when {
            // 게시판에서 폐기되거나 만료된 키는 모든 요청을 거절당하게 만든다 — 지우고 쿠키 로그인으로 다시 본다.
            (e.code == 401 || e.code == 403) && ForumAuth.hasKey() -> {
                ForumAuth.clear()
                currentUser()
            }
            e.code == 404 || e.code == 403 -> null
            else -> throw e
        }
    }

    /** 지금 로그인이 Chrome 로그인(사용자 API 키)인지. */
    fun keyLogin(): Boolean = ForumAuth.hasKey()

    // ---- 분류 ----

    class Category(val id: Int, val path: String, val searchName: String)

    @Volatile private var category: Category? = null

    /** 무료 스크립트 분류. 비로그인에는 보이지 않으므로 로그인 뒤에 찾는다. */
    suspend fun category(): Category {
        category?.let { return it }
        val cats = get("/site.json").arr("categories").mapNotNull { it as? JsonObject }
        fun norm(s: String?) = s.orEmpty().lowercase().replace(Regex("[^a-z0-9]"), "")
        val c = cats.firstOrNull { norm(it.str("slug")) == "freescripts" }
            ?: cats.firstOrNull { norm(it.str("name")) == "freescripts" }
            ?: cats.firstOrNull { norm(it.str("name")).contains("freescript") }
            ?: throw NoCategory()
        val parent = c.int("parent_category_id")?.let { pid -> cats.firstOrNull { it.int("id") == pid } }
        val slug = c.str("slug").orEmpty()
        val id = c.int("id") ?: throw NoCategory()
        val path = listOfNotNull(parent?.str("slug"), slug).joinToString("/") + "/$id"
        val search = if (parent != null) "#${parent.str("slug")}:$slug" else "#$slug"
        return Category(id, path, search).also { category = it }
    }

    class NoCategory : IOException("category")

    // ---- 목록 ----

    enum class Sort(val key: String) { LATEST("latest"), CREATED("created"), LIKES("likes"), VIEWS("views"), TOP("top") }

    data class Topic(
        val id: Int,
        val title: String,
        val slug: String,
        val image: String?,
        val tags: List<String>,
        val likes: Int,
        val views: Int,
        val posts: Int,
        val created: String,
    )

    class Page(val topics: List<Topic>, val more: Boolean)

    suspend fun list(sort: Sort, include: List<String>, exclude: List<String>, page: Int): Page {
        val c = category()
        val q = StringBuilder()
        fun add(k: String, v: String) {
            q.append(if (q.isEmpty()) '?' else '&').append(k).append('=').append(enc(v))
        }
        val route = if (sort == Sort.TOP) "top" else "latest"
        when (sort) {
            Sort.TOP -> add("period", "all")
            Sort.CREATED, Sort.LIKES, Sort.VIEWS -> {
                add("order", sort.key)
                add("ascending", "false")
            }
            Sort.LATEST -> Unit
        }
        include.forEach { add("tags[]", it) }
        if (include.size > 1) add("match_all_tags", "true")
        exclude.firstOrNull()?.let { add("exclude_tag", it) }
        if (page > 0) add("page", page.toString())
        val root = get("/c/${c.path}/l/$route.json$q")
        val list = root.obj("topic_list")
        val topics = list?.arr("topics").orEmpty().mapNotNull { (it as? JsonObject)?.toTopic() }
            .filter { t -> exclude.none { it in t.tags } }
        return Page(topics, list?.str("more_topics_url") != null)
    }

    suspend fun search(text: String, include: List<String>, exclude: List<String>, sort: Sort, page: Int): Page {
        val c = category()
        val parts = mutableListOf(text.trim(), c.searchName)
        if (include.isNotEmpty()) parts += "tags:" + include.joinToString("+")
        exclude.forEach { parts += "-tags:$it" }
        when (sort) {
            Sort.CREATED, Sort.LATEST -> parts += "order:latest"
            Sort.LIKES -> parts += "order:likes"
            Sort.VIEWS -> parts += "order:views"
            Sort.TOP -> Unit
        }
        val root = get("/search.json?q=${enc(parts.filter { it.isNotBlank() }.joinToString(" "))}&page=${page + 1}")
        val topics = root.arr("topics").mapNotNull { (it as? JsonObject)?.toTopic() }
            .filter { t -> exclude.none { it in t.tags } }
        val more = root.obj("grouped_search_result")?.bool("more_full_page_results") == true
        return Page(topics, more)
    }

    data class Tag(val name: String, val count: Int)

    suspend fun tags(): List<Tag> =
        get("/tags.json").arr("tags").mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val name = o.str("name") ?: o.str("id") ?: return@mapNotNull null
            Tag(name, o.int("count") ?: 0)
        }.sortedByDescending { it.count }

    // ---- 글 ----

    /** 받을 스크립트 파일. MEGA에서 찾은 것은 [mega] 키로 풀어서 받는다. */
    data class FileLink(val name: String, val url: String, val mega: String? = null, val size: Long = -1)
    data class VideoLink(val label: String, val url: String)

    data class Detail(
        val topic: Topic,
        val image: String?,
        val scripts: List<FileLink>,
        val archives: List<FileLink>,
        val videos: List<VideoLink>,
        val excerpt: String,
    )

    suspend fun detail(id: Int): Detail {
        val root = get("/t/$id.json")
        val posts = root.obj("post_stream")?.arr("posts").orEmpty().mapNotNull { it as? JsonObject }
        val first = posts.firstOrNull()
        val cooked = first?.str("cooked").orEmpty()
        // 글쓴이가 뒤에 댓글로 올린 링크(새 버전·다른 해상도·빠진 스크립트 등)도 함께 본다.
        // 처음 불러온 댓글(보통 20개) 안에서만, 남의 글을 인용한 부분은 빼고.
        val op = first?.str("username")
        val later = if (op == null) "" else posts.drop(1)
            .filter { it.str("username") == op }
            .joinToString("\n") { PostParser.stripQuotes(it.str("cooked").orEmpty()) }
        val topic = Topic(
            id = id,
            title = unescape(root.str("title") ?: root.str("fancy_title").orEmpty()),
            slug = root.str("slug").orEmpty(),
            image = root.str("image_url")?.let(::absolute),
            tags = tagNames(root["tags"]),
            likes = root.int("like_count") ?: 0,
            views = root.int("views") ?: 0,
            posts = root.int("posts_count") ?: 0,
            created = root.str("created_at").orEmpty(),
        )
        return PostParser.parse(topic, cooked, later)
    }

    fun topicUrl(t: Topic) = "$BASE/t/${t.slug.ifEmpty { "-" }}/${t.id}"

    // ---- 도우미 ----

    fun absolute(u: String): String = when {
        u.startsWith("//") -> "https:$u"
        u.startsWith("/") -> BASE + u
        else -> u
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun JsonObject.toTopic(): Topic? {
        val id = int("id") ?: return null
        val thumb = (this["thumbnails"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            ?.filter { (it.int("width") ?: 0) in 1..800 }
            ?.maxByOrNull { it.int("width") ?: 0 }?.str("url")
        return Topic(
            id = id,
            title = unescape(str("title") ?: str("fancy_title").orEmpty()),
            slug = str("slug").orEmpty(),
            image = (thumb ?: str("image_url"))?.let(::absolute),
            tags = tagNames(this["tags"]),
            likes = int("like_count") ?: 0,
            views = int("views") ?: 0,
            posts = int("posts_count") ?: 0,
            created = str("created_at").orEmpty(),
        )
    }

    /** 태그는 판에 따라 문자열이거나 {name: …} 객체다. */
    private fun tagNames(e: JsonElement?): List<String> = (e as? JsonArray).orEmpty().mapNotNull {
        when (it) {
            is JsonPrimitive -> it.contentOrNull
            is JsonObject -> it.str("name")
            else -> null
        }
    }

    fun unescape(s: String) = s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&#x27;", "'")

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    private fun JsonObject.arr(k: String): List<JsonElement> = (this[k] as? JsonArray).orEmpty()

    fun parseUrl(u: String): HttpUrl? = runCatching { u.toHttpUrl() }.getOrNull()
}
