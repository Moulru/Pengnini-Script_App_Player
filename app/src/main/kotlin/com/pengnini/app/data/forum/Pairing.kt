package com.pengnini.app.data.forum

/** 글 안 영상 링크 하나의 주소 찾기 상태. */
sealed interface LinkState {
    data object Resolving : LinkState
    data class Found(val media: List<Resolver.Media>) : LinkState
    /** 자동으로 못 찾음 — 웹 화면에서 찾기. */
    data object Browser : LinkState
    data class Failed(val error: String) : LinkState
}

/**
 * 글 하나를 '받을 항목'들로 나눈다. 한 글에 영상·스크립트가 여러 개면
 * 이름이 비슷한 것끼리(없으면 순서대로) 짝지어 항목마다 같은 이름으로 저장되게 한다.
 */
object Pairing {
    enum class Status { READY, RESOLVING, BROWSER, FAILED, PAID }

    /** 항목에서 고를 수 있는 영상 하나(해상도·올린 곳별). */
    data class Option(
        val key: String,
        val link: Forum.VideoLink,
        val media: Resolver.Media?,
        val status: Status,
        val error: String? = null,
    )

    data class Entry(
        val key: String,
        /** 저장 이름 기본값. */
        val base: String,
        /** 고를 수 있는 스크립트(첫 번째가 기본). */
        val scripts: List<Forum.FileLink>,
        /** 고를 수 있는 영상(첫 번째가 기본). */
        val videos: List<Option>,
    )

    private class Group(val key: String, val name: String, val options: List<Option>)

    /** 받을 수 있는 스크립트 묶음 파일의 최대 크기(이보다 크면 게임·모드 묶음일 가능성이 크다). */
    private const val MAX_ARCHIVE = 30L * 1024 * 1024

    fun build(title: String, d: Forum.Detail, links: Map<String, LinkState>): List<Entry> {
        val groups = ArrayList<Group>()
        val found = ArrayList<Forum.FileLink>()
        val foundArchives = ArrayList<Forum.FileLink>()
        for (link in d.videos) {
            if (VideoLinks.unlikely(link.url)) continue
            if (VideoLinks.paid(link.url)) {
                groups += Group(link.url, link.label, listOf(Option(link.url, link, null, Status.PAID)))
                continue
            }
            when (val st = links[link.url]) {
                null, LinkState.Resolving -> groups += Group(link.url, link.label, listOf(Option(link.url, link, null, Status.RESOLVING)))
                LinkState.Browser -> groups += Group(link.url, link.label, listOf(Option(link.url, link, null, Status.BROWSER)))
                is LinkState.Failed -> groups += Group(link.url, link.label, listOf(Option(link.url, link, null, Status.FAILED, st.error)))
                is LinkState.Found -> {
                    st.media.forEach { m ->
                        when (m.kind) {
                            Resolver.Kind.SCRIPT -> found += Forum.FileLink(m.name, m.url, m.mega, m.size)
                            Resolver.Kind.ARCHIVE -> if (scriptPack(m)) foundArchives += Forum.FileLink(m.name, m.url, m.mega, m.size)
                            else -> Unit
                        }
                    }
                    // 큰 압축(zip·7z)은 영상이 들어 있다고 보고 영상 칸에 — 받은 뒤 풀어서 넣는다.
                    st.media.filter { it.kind == Resolver.Kind.ARCHIVE && !scriptPack(it) && PostParser.extOf(it.name) != "rar" }.forEach { m ->
                        val g = "${m.group}|${m.url}"
                        groups += Group(g, m.name.substringBeforeLast('.').ifEmpty { link.label }, listOf(Option(g, link, m, Status.READY)))
                    }
                    st.media.filter { it.kind == Resolver.Kind.VIDEO }.groupBy { it.group }.forEach { (g, ms) ->
                        val sorted = ms.sortedByDescending { it.quality }
                        val name = sorted.first().name.substringBeforeLast('.').ifEmpty { link.label }
                        groups += Group(g, name, sorted.map { Option("$g|${it.url}", link, it, Status.READY) })
                    }
                    // 받을 영상이 하나도 없으면(스크립트만 있는 목록 등) 영상 쪽에는 넣지 않는다.
                }
            }
        }

        val scripts = (d.scripts + found).distinctBy { it.name.lowercase() }
        val archives = (d.archives + foundArchives).distinctBy { it.name.lowercase() }
        val byStem = LinkedHashMap<String, MutableList<Forum.FileLink>>()
        scripts.forEach { f -> byStem.getOrPut(norm(stem(f.name))) { ArrayList() } += f }

        if (byStem.size <= 1) {
            return listOf(
                Entry(
                    key = "main",
                    base = Downloads.safeName(title),
                    scripts = ScriptPick.rank(scripts) + archives,
                    videos = flatten(groups),
                ),
            )
        }

        // 스크립트가 여러 편: 이름이 비슷한 영상과 짝짓는다.
        val sg = byStem.values.toList()
        class Draft(val order: Int, val scripts: MutableList<Forum.FileLink>, val groups: MutableList<Int>)
        val drafts = ArrayList<Draft>()
        val usedScript = BooleanArray(sg.size)
        val owner = HashMap<Int, Draft>()
        val best = sg.mapIndexed { si, files ->
            val s = tokens(stem(files.first().name))
            val scored = groups.indices.map { vi -> vi to score(s, tokens(groups[vi].name)) }
            si to scored.maxByOrNull { it.second }
        }
        best.filter { (it.second?.second ?: 0.0) >= 0.6 }
            .sortedByDescending { it.second!!.second }
            .forEach { (si, pick) ->
                val vi = pick!!.first
                val d0 = owner[vi]
                if (d0 != null) {
                    d0.scripts += sg[si] // 같은 영상의 다른 버전 스크립트(난이도 등)
                } else {
                    val nd = Draft(si, sg[si].toMutableList(), mutableListOf(vi))
                    drafts += nd
                    owner[vi] = nd
                }
                usedScript[si] = true
            }
        val restS = sg.indices.filterNot { usedScript[it] }
        val restV = groups.indices.filterNot { it in owner }
        when {
            restS.size == restV.size -> restS.zip(restV).forEach { (si, vi) -> drafts += Draft(si, sg[si].toMutableList(), mutableListOf(vi)) }
            restS.isEmpty() -> restV.forEach { vi -> drafts += Draft(Int.MAX_VALUE, mutableListOf(), mutableListOf(vi)) }
            // 짝이 안 맞으면 남은 영상은 남은 스크립트마다 고를 수 있게 둔다.
            else -> restS.forEach { si -> drafts += Draft(si, sg[si].toMutableList(), restV.toMutableList()) }
        }

        val bases = HashSet<String>()
        return drafts.sortedBy { it.order }.mapIndexed { i, dr ->
            val raw = dr.scripts.firstOrNull()?.let { stem(it.name) } ?: groups[dr.groups.first()].name
            var base = Downloads.safeName(raw)
            var n = 2
            while (!bases.add(base.lowercase())) base = Downloads.safeName("$raw ($n)").also { n++ }
            Entry(
                key = "e$i:" + (dr.scripts.firstOrNull()?.url ?: groups[dr.groups.first()].key),
                base = base,
                scripts = ScriptPick.rank(dr.scripts),
                videos = flatten(dr.groups.map { groups[it] }),
            )
        }
    }

    /** 작은 zip은 스크립트 묶음으로 본다(스크립트 칸에서 받기). */
    fun scriptPack(m: Resolver.Media): Boolean = PostParser.extOf(m.name) == "zip" && m.size in 1..MAX_ARCHIVE

    private fun flatten(groups: List<Group>): List<Option> =
        groups.flatMap { it.options }.withIndex()
            .sortedWith(compareBy({ it.value.status.ordinal }, { it.index }))
            .map { it.value }

    /** 스크립트 이름에서 확장자와 축 표기(.roll 등)를 뺀 부분. */
    fun stem(name: String): String {
        val noExt = name.substringBeforeLast('.').ifEmpty { name }
        val axis = ScriptPick.axisOf(name)
        if (axis.isEmpty()) return noExt.trim()
        return noExt.replace(Regex("""[\s._\-(\[]*${Regex.escape(axis)}[)\]]*\s*$""", RegexOption.IGNORE_CASE), "").trim().ifEmpty { noExt }
    }

    private val NOISE = setOf(
        "mp4", "mkv", "webm", "mov", "m4v", "funscript", "hd", "fhd", "uhd", "4k", "av1", "h264", "h265", "hevc",
        "x264", "x265", "the", "a", "and", "script", "video", "vid", "funscripts",
    )

    fun tokens(s: String): Set<String> = s.lowercase()
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.isNotEmpty() && it !in NOISE && !Regex("\\d{3,4}p").matches(it) }
        .toSet()

    private fun norm(s: String) = tokens(s).sorted().joinToString(" ").ifEmpty { s.lowercase() }

    /** 이름 닮은 정도(0–1). 한쪽이 다른 쪽에 들어 있으면 높게, 같은 낱말 비율로 동점을 가른다. */
    fun score(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val common = a.intersect(b).size.toDouble()
        if (common == 0.0) return 0.0
        val contain = common / minOf(a.size, b.size)
        val jaccard = common / a.union(b).size
        return contain * 0.7 + jaccard * 0.3
    }
}
