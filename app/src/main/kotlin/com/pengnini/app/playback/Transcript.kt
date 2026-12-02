package com.pengnini.app.playback

/** 대사 한 줄. [endMs]가 없으면(lrc) 다음 줄 시작까지. */
data class TranscriptLine(val startMs: Long, val endMs: Long?, val text: String)

/**
 * 음성 트랙 대사 파일(.lrc / .srt / .vtt)을 시간순 줄 목록으로 바꾼다.
 * 자막 렌더러를 거치지 않고 직접 파싱해 전체 대사를 스크롤 목록으로 보여줄 수 있게 한다.
 */
object TranscriptParser {
    // 안드로이드 정규식은 닫는 괄호(] })도 이스케이프해야 한다 — 안 하면 초기화에서 죽어 대사가 하나도 안 나온다.
    private val LRC_TIME = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]""")
    private val CUE_TIME = Regex(
        """(?:(\d{1,2}):)?(\d{1,2}):(\d{1,2})[.,](\d{1,3})\s*-->\s*(?:(\d{1,2}):)?(\d{1,2}):(\d{1,2})[.,](\d{1,3})""",
    )
    private val TAG = Regex("""<[^>]+>|\{\\[^\}]*\}""")

    fun parse(bytes: ByteArray): List<TranscriptLine> {
        val text = decode(bytes).replace("\r\n", "\n").replace('\r', '\n')
        val lines = if (CUE_TIME.containsMatchIn(text)) parseCues(text) else parseLrc(text)
        return lines.sortedBy { it.startMs }
    }

    private fun decode(bytes: ByteArray): String {
        // BOM 제거 + UTF-8 우선. 깨지면 일본어 음성에 흔한 Shift_JIS로 다시 읽는다.
        val utf8 = String(bytes, Charsets.UTF_8).removePrefix("﻿")
        if ('�' !in utf8) return utf8
        return runCatching { String(bytes, charset("Shift_JIS")) }.getOrDefault(utf8)
    }

    private fun parseLrc(text: String): List<TranscriptLine> {
        val out = ArrayList<TranscriptLine>()
        text.lineSequence().forEach { raw ->
            val stamps = LRC_TIME.findAll(raw).toList()
            if (stamps.isEmpty()) return@forEach
            val body = raw.substring(stamps.last().range.last + 1).trim()
            if (body.isEmpty()) return@forEach
            stamps.forEach { m ->
                val min = m.groupValues[1].toLong()
                val sec = m.groupValues[2].toLong()
                val frac = m.groupValues[3].let { if (it.isEmpty()) 0L else it.padEnd(3, '0').take(3).toLong() }
                out += TranscriptLine(min * 60_000 + sec * 1000 + frac, null, body)
            }
        }
        return out
    }

    private fun parseCues(text: String): List<TranscriptLine> {
        val out = ArrayList<TranscriptLine>()
        val blocks = text.split(Regex("\n\\s*\n"))
        blocks.forEach { block ->
            val lines = block.lines()
            val idx = lines.indexOfFirst { CUE_TIME.containsMatchIn(it) }
            if (idx < 0) return@forEach
            val m = CUE_TIME.find(lines[idx]) ?: return@forEach
            val g = m.groupValues
            fun ms(h: String, mm: String, s: String, f: String) =
                (h.ifEmpty { "0" }.toLong() * 3600 + mm.toLong() * 60 + s.toLong()) * 1000 +
                    f.padEnd(3, '0').take(3).toLong()
            val body = lines.drop(idx + 1).joinToString("\n") { it.replace(TAG, "").trim() }.trim()
            if (body.isNotEmpty()) {
                out += TranscriptLine(ms(g[1], g[2], g[3], g[4]), ms(g[5], g[6], g[7], g[8]), body)
            }
        }
        return out
    }

    /** 현재 위치에 해당하는 줄 번호(없으면 -1). 목록이 정렬돼 있으므로 이분 탐색. */
    fun indexAt(lines: List<TranscriptLine>, positionMs: Long): Int {
        var lo = 0
        var hi = lines.lastIndex
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].startMs <= positionMs) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (found < 0) return -1
        val end = lines[found].endMs
        return if (end != null && positionMs > end + 1500) -1 else found
    }
}
