package com.pengnini.app.data.online

import com.pengnini.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import java.util.zip.GZIPInputStream

/** 온라인 목록에서 뺄 조건. `종류:이름`은 정확히 일치, 낱말만 있으면 제목·태그에 들어 있는지 본다. */
class HiddenFilters(filters: Collection<String>) {
    private val exact = filters.filter { ':' in it }.toHashSet()
    private val words = filters.filter { ':' !in it }

    fun hides(b: GalleryBlock): Boolean {
        if (exact.isEmpty() && words.isEmpty()) return false
        val keys = b.filterKeys()
        if (exact.isNotEmpty() && keys.any { it in exact }) return true
        return words.any { w -> b.title.contains(w, ignoreCase = true) || keys.any { w in it.substringAfter(':') } }
    }
}

/** 작품에 붙은 모든 필터(`female:…`, `artist:…` 등). 소문자. */
fun GalleryBlock.filterKeys(): List<String> = buildList {
    artists.mapTo(this) { "artist:$it" }
    groups.mapTo(this) { "group:$it" }
    series.mapTo(this) { "series:$it" }
    characters.mapTo(this) { "character:$it" }
    tags.mapTo(this) { it.key }
    if (type.isNotEmpty()) add("type:$type")
    language?.let { add("language:$it") }
}.map { it.lowercase() }

object ComicFilters {
    private const val LIMIT = 20

    /** 미성년을 가리키는 낱말은 후보로 권하지 않는다(숨김 필터에 직접 입력하는 것은 된다). */
    private val EXCLUDED = listOf("loli", "shota", "toddler", "schoolgirl", "schoolboy", "school swimsuit", "kindergarten", "elementary")

    /** 저장·비교용 표기: 소문자, 밑줄 대신 공백. */
    fun normalize(s: String): String = s.trim().removePrefix("-").lowercase().replace('_', ' ').trim()

    private val builtin: List<Suggestion> by lazy {
        runCatching {
            GZIPInputStream(Online.app.resources.openRawResource(R.raw.filter_words)).bufferedReader().useLines { lines ->
                lines.mapNotNull { l ->
                    val i = l.lastIndexOf('\t')
                    if (i > 0) Suggestion(Tag.parse(l.substring(0, i)), l.substring(i + 1).toIntOrNull() ?: 0) else null
                }.toList()
            }
        }.getOrDefault(emptyList())
    }

    /**
     * 자동완성 후보. 앱이 아는 것(내장 목록 + 이미 본 작품)을 먼저 주고, 사이트 후보를 받으면 합친다 —
     * 사이트 자동완성 서버가 막힌 회선에서도 동작한다. 낱말 중간에 들어간 것도 찾는다.
     */
    fun suggest(input: String): Flow<List<Suggestion>> = flow {
        val q = normalize(input)
        if (q.isEmpty()) {
            emit(emptyList())
            return@flow
        }
        val local = withContext(Dispatchers.Default) { localMatches(q) }
        emit(rank(q, local))
        val remote = Online.api.suggest(q)
        if (remote.isNotEmpty()) emit(rank(q, remote + local))
    }

    private fun localMatches(q: String): List<Suggestion> {
        val ns = q.substringBefore(':', "")
        val word = q.substringAfter(':')
        val seen = Online.api.seenBlocks().flatMap { it.filterKeys() }.distinct()
            .map { Suggestion(Tag.parse(it), 0) }
        return (builtin + seen).filter { s ->
            (ns.isEmpty() || s.tag.ns == ns) && s.tag.name.contains(word)
        }
    }

    /** 앞부분이 맞는 것 → 작품 수 많은 것 순. 같은 태그는 먼저 온(수가 있는) 것만. */
    private fun rank(q: String, list: List<Suggestion>): List<Suggestion> {
        val word = q.substringAfter(':')
        return list.filter { s -> EXCLUDED.none { it in s.tag.name } }.distinctBy { it.tag.key.lowercase() }
            .sortedWith(compareBy<Suggestion> { !it.tag.name.startsWith(word) }.thenByDescending { it.count })
            .take(LIMIT)
    }
}
