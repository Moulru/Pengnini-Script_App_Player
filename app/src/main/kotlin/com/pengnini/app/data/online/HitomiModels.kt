package com.pengnini.app.data.online

import org.json.JSONArray
import org.json.JSONObject

/** 네임스페이스가 붙은 태그. key 는 "female:big breasts" 처럼 공백을 유지한 형태. */
data class Tag(val ns: String, val name: String) {
    val key: String get() = if (ns.isEmpty()) name else "$ns:$name"
    /** 검색어 형태 (공백 → _) */
    val term: String get() = key.replace(' ', '_')

    val isTagLike: Boolean get() = ns == "female" || ns == "male" || ns == "tag"

    companion object {
        /** "female:big_breasts" / "female:big breasts" / "incest" 등을 Tag 로 */
        fun parse(raw: String): Tag {
            val s = raw.trim().removePrefix("-").replace('_', ' ')
            val i = s.indexOf(':')
            return if (i > 0) Tag(s.substring(0, i), s.substring(i + 1)) else Tag("", s)
        }
    }
}

/** 검색어 한 개 (제외 여부 포함) */
data class Term(val text: String, val exclude: Boolean = false) {
    val tag: Tag get() = Tag.parse(text)
    val raw: String get() = (if (exclude) "-" else "") + text

    companion object {
        fun parseQuery(q: String): List<Term> = q.trim().split(Regex("\\s+")).filter { it.isNotBlank() && it != "-" }
            .map { if (it.startsWith("-")) Term(it.substring(1).lowercase(), true) else Term(it.lowercase()) }
            .distinctBy { it.text }

        fun toQuery(terms: List<Term>): String = terms.joinToString(" ") { it.raw }
    }
}

enum class Sort(val label: String, val orderby: String, val key: String, val random: Boolean = false) {
    ADDED("최신순", "date", "added"),
    PUBLISHED("발행일순", "date", "published"),
    POP_TODAY("인기 · 오늘", "popular", "today"),
    POP_WEEK("인기 · 이번 주", "popular", "week"),
    POP_MONTH("인기 · 이번 달", "popular", "month"),
    POP_YEAR("인기 · 올해", "popular", "year"),
    RANDOM("무작위", "date", "added", true),
}

data class ImageFile(val hash: String, val name: String, val width: Int, val height: Int, val hasAvif: Boolean) {
    val isWide: Boolean get() = width > height * 1.1f
    val ratio: Float get() = if (width > 0 && height > 0) width.toFloat() / height else 0.7f
}

/** 목록 카드용 요약 정보 (galleryblock) */
data class GalleryBlock(
    val id: Int,
    val type: String,
    val title: String,
    val thumb: String?,
    val language: String?,
    val languageLocal: String?,
    val artists: List<String>,
    val groups: List<String>,
    val series: List<String>,
    val characters: List<String>,
    val tags: List<Tag>,
    val date: String,
    val pages: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("type", type); put("title", title); put("thumb", thumb ?: "")
        put("lang", language ?: ""); put("langLocal", languageLocal ?: "")
        put("artists", JSONArray(artists)); put("groups", JSONArray(groups))
        put("series", JSONArray(series)); put("characters", JSONArray(characters))
        put("tags", JSONArray(tags.map { it.key })); put("date", date); put("pages", pages)
    }

    companion object {
        private fun JSONObject.strList(k: String): List<String> =
            optJSONArray(k)?.let { a -> List(a.length()) { a.getString(it) } } ?: emptyList()

        fun fromJson(o: JSONObject) = GalleryBlock(
            id = o.getInt("id"),
            type = o.optString("type"),
            title = o.optString("title"),
            thumb = o.optString("thumb").ifEmpty { null },
            language = o.optString("lang").ifEmpty { null },
            languageLocal = o.optString("langLocal").ifEmpty { null },
            artists = o.strList("artists"),
            groups = o.strList("groups"),
            series = o.strList("series"),
            characters = o.strList("characters"),
            tags = o.strList("tags").map { Tag.parse(it) },
            date = o.optString("date"),
            pages = o.optInt("pages"),
        )
    }
}

data class Gallery(
    val id: Int,
    val title: String,
    val japaneseTitle: String?,
    val type: String,
    val language: String?,
    val languageLocal: String?,
    val artists: List<String>,
    val groups: List<String>,
    val series: List<String>,
    val characters: List<String>,
    val tags: List<Tag>,
    val date: String,
    val files: List<ImageFile>,
    val related: List<Int>,
) {
    fun toBlock() = GalleryBlock(
        id, type, title, files.firstOrNull()?.let { Urls.bigThumb(it.hash) }, language, languageLocal,
        artists, groups, series, characters, tags, date, files.size,
    )
}

data class Suggestion(val tag: Tag, val count: Int)

object TypeNames {
    fun ko(type: String): String = when (type) {
        "doujinshi" -> "동인지"
        "manga" -> "망가"
        "artistcg" -> "아티스트 CG"
        "gamecg" -> "게임 CG"
        "imageset" -> "이미지셋"
        "anime" -> "애니"
        else -> type
    }
}

object NsNames {
    fun ko(ns: String): String = when (ns) {
        "female" -> "여성"
        "male" -> "남성"
        "tag" -> "태그"
        "artist" -> "작가"
        "group" -> "그룹"
        "series" -> "원작"
        "character" -> "캐릭터"
        "type" -> "유형"
        "language" -> "언어"
        "" -> "제목"
        else -> ns
    }
}

object Languages {
    /** 퀵스왑 대상으로 고를 수 있는 언어 (내부명 → 표시명) */
    val list = listOf(
        "korean" to "한국어", "japanese" to "日本語", "english" to "English", "chinese" to "中文",
        "spanish" to "Español", "russian" to "Русский", "french" to "Français", "german" to "Deutsch",
        "thai" to "ไทย", "vietnamese" to "Tiếng Việt", "portuguese" to "Português", "indonesian" to "Bahasa Indonesia",
    )

    fun label(code: String?): String = when (code) {
        null, "", "all" -> "전체"
        else -> list.firstOrNull { it.first == code }?.second ?: code
    }
}
