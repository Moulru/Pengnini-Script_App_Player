package com.pengnini.app.data.forum

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 글 본문(HTML)에서 받을 파일과 영상 링크를 골라낸다. */
object PostParser {
    private val anchor = Regex("""<a\s[^>]*?href="([^"]+)"[^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val videoSrc = Regex("""(?:data-video-src|src)="([^"]+\.(?:mp4|webm|mkv|mov|m4v)(?:\?[^"]*)?)"""", RegexOption.IGNORE_CASE)
    private val img = Regex("""<img\s[^>]*?src="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val tag = Regex("<[^>]+>")

    val VIDEO_EXT = setOf("mp4", "mkv", "webm", "mov", "m4v", "avi", "wmv")
    private val IMAGE_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "bmp")
    private val ARCHIVE_EXT = setOf("zip")

    private val quote = Regex("""<aside\s[^>]*class="[^"]*quote[^"]*"[^>]*>.*?</aside>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val blockquote = Regex("""<blockquote[^>]*>.*?</blockquote>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /** 댓글에서 남의 글을 인용한 부분을 뺀다(인용된 링크를 글쓴이 링크로 잘못 집지 않게). */
    fun stripQuotes(cooked: String) = cooked.replace(quote, "").replace(blockquote, "")

    /**
     * [cooked]는 첫 글, [later]는 같은 글쓴이의 뒤 댓글들. 링크는 둘 다에서(첫 글 것이 앞),
     * 그림·요약은 첫 글에서만 가져온다.
     */
    fun parse(topic: Forum.Topic, cooked: String, later: String = ""): Forum.Detail {
        val html = if (later.isEmpty()) cooked else cooked + "\n" + later
        val scripts = mutableListOf<Forum.FileLink>()
        val archives = mutableListOf<Forum.FileLink>()
        val videos = mutableListOf<Forum.VideoLink>()
        val seen = HashSet<String>()

        anchor.findAll(html).forEach { m ->
            val href = Forum.unescape(m.groupValues[1])
            val text = Forum.unescape(m.groupValues[2].replace(tag, "")).trim()
            val url = Forum.absolute(href)
            if (!url.startsWith("http") || !seen.add(url)) return@forEach
            val raw = text.ifEmpty { fileName(url) }
            val ext = extOf(raw).ifEmpty { extOf(fileName(url)) }
            // 글자가 '스크립트 받기'처럼 확장자 없이 적힌 파일 링크: 확장자가 빠진 이름으로 저장되거나
            // 짝짓기가 어긋났다. 주소의 파일 이름을 쓰고, 포럼 첨부(짧은 주소는 이름이 무작위)면 글자 뒤에 확장자를 붙인다.
            val name = if (extOf(raw).isEmpty() && (ext == "funscript" || ext in ARCHIVE_EXT)) {
                if (url.contains("/uploads/short-url/") && text.isNotEmpty()) "$text.$ext"
                else runCatching { java.net.URLDecoder.decode(fileName(url), "UTF-8") }.getOrDefault(fileName(url))
            } else raw
            when {
                ext == "funscript" -> scripts += Forum.FileLink(name, url)
                ext in ARCHIVE_EXT && isForum(url) -> archives += Forum.FileLink(name, url)
                ext in VIDEO_EXT -> videos += Forum.VideoLink(name, url)
                ext in IMAGE_EXT -> Unit
                isForum(url) -> Unit // 다른 글·사용자·태그 링크
                text.startsWith("@") || href.startsWith("mailto:") -> Unit
                else -> videos += Forum.VideoLink(text.ifEmpty { hostOf(url) }, url)
            }
        }
        videoSrc.findAll(html).forEach { m ->
            val url = Forum.absolute(Forum.unescape(m.groupValues[1]))
            if (seen.add(url)) videos.add(0, Forum.VideoLink(fileName(url), url))
        }
        // 직접 받을 수 있는 링크를 앞으로, 영상이 아닐 법한 링크(코드 저장소·대화방·후원 등)는 뒤로.
        val sorted = videos.sortedBy {
            when {
                VideoLinks.direct(it.url) != null -> 0
                VideoLinks.unlikely(it.url) -> 2
                else -> 1
            }
        }
        val image = topic.image ?: img.findAll(cooked).map { Forum.absolute(it.groupValues[1]) }
            .firstOrNull { !it.contains("/emoji/") && !it.contains("/user_avatar/") }
        val excerpt = cooked.replace(Regex("<(script|style)[^>]*>.*?</\\1>", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<br\\s*/?>|</p>|</li>"), "\n").replace(tag, "")
            .let(Forum::unescape).lines().map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString("\n").take(600)
        return Forum.Detail(topic, image, scripts, archives, sorted, excerpt)
    }

    fun isForum(url: String) = Forum.parseUrl(url)?.host?.let(Forum::isForumHost) == true
    fun hostOf(url: String) = Forum.parseUrl(url)?.host?.removePrefix("www.") ?: url
    fun fileName(url: String) = url.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
    fun extOf(name: String) = name.substringAfterLast('.', "").lowercase().takeIf { it.length in 2..9 && it.all(Char::isLetterOrDigit) }.orEmpty()
}

/**
 * 여러 축 스크립트 가운데 기본(위아래) 축 하나만 쓰는 파일을 고르고,
 * 한 파일에 여러 축이 들어 있으면 기본 축만 남겨 단일 축 파일로 바꾼다.
 */
object ScriptPick {
    /** 기본 축이 아닌 보조 축 이름(파일 이름 끝 표기). */
    private val SIDE_AXES = setOf(
        "roll", "pitch", "twist", "surge", "sway", "suck", "valve", "vib", "vibe", "lube", "pump",
        "r0", "r1", "r2", "l1", "l2", "v0", "v1", "a0", "a1", "a2",
    )
    private val MAIN_AXES = setOf("l0", "stroke", "axis0", "main")

    /** 이름의 축 표기(이름.roll.스크립트 → roll). 없으면 빈 문자열. */
    fun axisOf(name: String): String {
        // 이름.roll / 이름_roll / 이름 - roll / 이름 (roll) 모두 마지막 낱말로 본다.
        val tail = name.substringBeforeLast('.').trimEnd(')', ']', ' ')
            .split('.', '_', ' ', '-', '(', '[').lastOrNull { it.isNotBlank() }.orEmpty().lowercase()
        return if (tail in SIDE_AXES || tail in MAIN_AXES) tail else ""
    }

    fun isSideAxis(name: String) = axisOf(name) in SIDE_AXES

    /** 받을 순서: 축 표기 없는 파일 → 기본 축 표기 → 나머지. 같은 무리 안에서는 글에 나온 순서. */
    fun rank(files: List<Forum.FileLink>): List<Forum.FileLink> =
        files.withIndex().sortedWith(
            compareBy({
                when (axisOf(it.value.name)) {
                    "" -> 0
                    in MAIN_AXES -> 1
                    else -> 2
                }
            }, { it.index }),
        ).map { it.value }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true; prettyPrint = false }

    class Result(val bytes: ByteArray, val converted: Boolean, val actions: Int)

    /**
     * 내용을 확인해 단일 축으로 맞춘다. 맨 위 동작 목록이 있으면 그것만 남기고(보조 축 제거),
     * 없으면 여러 축 가운데 기본 축(없으면 첫 축)을 맨 위로 올린다. 동작이 없으면 null.
     */
    fun normalize(raw: ByteArray): Result? {
        val root = runCatching { json.parseToJsonElement(raw.decodeToString()) as? JsonObject }.getOrNull() ?: return null
        val top = root["actions"] as? JsonArray
        val multi = root.containsKey("axes") || root.containsKey("channels") || root.containsKey("tracks")
        if (top != null && top.isNotEmpty()) {
            if (!multi) return Result(raw, false, top.size)
            val out = JsonObject(root.filterKeys { it != "axes" && it != "channels" && it != "tracks" })
            return Result(json.encodeToString(JsonElement.serializer(), out).toByteArray(), true, top.size)
        }
        val axis = pickAxis(root) ?: return null
        val actions = axis["actions"] as? JsonArray ?: return null
        if (actions.isEmpty()) return null
        val base = root.filterKeys { it != "axes" && it != "channels" && it != "tracks" && it != "actions" }.toMutableMap()
        base["actions"] = actions
        if (!base.containsKey("version")) base["version"] = JsonPrimitive("1.0")
        if (!base.containsKey("range")) base["range"] = JsonPrimitive(100)
        if (!base.containsKey("inverted")) base["inverted"] = JsonPrimitive(false)
        return Result(json.encodeToString(JsonElement.serializer(), JsonObject(base)).toByteArray(), true, actions.size)
    }

    private fun pickAxis(root: JsonObject): JsonObject? {
        val list: List<Pair<String, JsonObject>> = when (val a = root["axes"] ?: root["tracks"]) {
            is JsonArray -> a.mapNotNull { e -> (e as? JsonObject)?.let { (it.idOf() ?: "") to it } }
            is JsonObject -> a.entries.mapNotNull { (k, v) -> (v as? JsonObject)?.let { k to it } }
            else -> emptyList()
        } + when (val c = root["channels"]) {
            is JsonObject -> c.entries.mapNotNull { (k, v) -> (v as? JsonObject)?.let { k to it } }
            is JsonArray -> c.mapNotNull { e -> (e as? JsonObject)?.let { (it.idOf() ?: "") to it } }
            else -> emptyList()
        }
        return list.firstOrNull { it.first.lowercase() in MAIN_AXES }?.second ?: list.firstOrNull()?.second
    }

    private fun JsonObject.idOf(): String? =
        ((this["id"] ?: this["name"] ?: this["axis"]) as? JsonPrimitive)?.contentOrNull
}

/** 영상 링크를 바로 받을 수 있는 주소로 바꾼다. 못 바꾸면 null(→ 앱 안 브라우저에서 찾기). */
object VideoLinks {
    /** 결제·로그인이 필요해 받기 어려운 곳. */
    private val PAID = listOf("onlyfans.com", "fansly.com", "patreon.com", "manyvids.com", "clips4sale.com", "fanbox.cc", "fantia.jp", "subscribestar")

    /** 영상이 아닐 법한 곳. */
    private val NOT_VIDEO = listOf(
        "github.com", "gitlab.com", "discord.gg", "discord.com", "ko-fi.com", "buymeacoffee.com", "paypal.com", "paypal.me",
        "twitter.com", "x.com", "reddit.com", "imgur.com", "gumroad.com", "wikipedia.org", "google.com", "t.me",
    )

    // 구글 드라이브·문서는 google.com 아래지만 파일을 올리는 곳이라 빼지 않는다.
    fun unlikely(url: String) = PostParser.hostOf(url).let { h ->
        h != "drive.google.com" && h != "docs.google.com" && NOT_VIDEO.any { h == it || h.endsWith(".$it") }
    }

    fun paid(url: String) = PostParser.hostOf(url).let { h -> PAID.any { h == it || h.endsWith(".$it") || h.contains(it) } }

    fun isStream(url: String) = url.substringBefore('?').lowercase().let { it.endsWith(".m3u8") || it.endsWith(".mpd") }

    fun direct(url: String): String? {
        val u = Forum.parseUrl(url) ?: return null
        val host = u.host.removePrefix("www.")
        val ext = PostParser.extOf(PostParser.fileName(url))
        // 호스트별 바꾸기를 먼저 — 확장자가 보여도 미리보기 페이지인 곳(드롭박스 등)이 있다.
        return when {
            host == "pixeldrain.com" && u.pathSegments.size >= 2 && u.pathSegments[0] == "u" ->
                "https://pixeldrain.com/api/file/${u.pathSegments[1]}?download"
            host == "pixeldrain.com" && u.pathSegments.firstOrNull() == "api" -> url
            host == "drive.google.com" -> driveId(u)?.let { "https://drive.usercontent.google.com/download?id=$it&export=download&confirm=t" }
            host == "dropbox.com" || host.endsWith(".dropbox.com") ->
                u.newBuilder().removeAllQueryParameters("dl").addQueryParameter("dl", "1").build().toString()
            host == "files.catbox.moe" -> url
            ext in PostParser.VIDEO_EXT -> url
            else -> null
        }
    }

    private fun driveId(u: okhttp3.HttpUrl): String? {
        val s = u.pathSegments
        val i = s.indexOf("d")
        if (i >= 0 && i + 1 < s.size) return s[i + 1]
        return u.queryParameter("id")
    }
}
