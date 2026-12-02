package com.pengnini.app.data.library

/** 확장자 판별과 자연 정렬. 스캐너·만화 뷰어·음성 트랙 정렬이 함께 쓴다. */
object MediaTypes {
    val VIDEO = listOf(".mp4", ".mkv", ".webm", ".m4v", ".mov", ".avi", ".ts", ".flv")
    val AUDIO = listOf(".mp3", ".m4a", ".aac", ".flac", ".wav", ".ogg", ".opus")
    val IMAGE = listOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".avif", ".heic")
    val ARCHIVE = listOf(".zip", ".cbz")
    val SUBTITLE = listOf(".srt", ".vtt", ".ass", ".ssa")
    /** 음성 트랙 대사(가사) — 화면에 시간 맞춰 띄운다. */
    val TRANSCRIPT = listOf(".lrc", ".srt", ".vtt")

    private fun String.endsWithAny(exts: List<String>): Boolean {
        val lower = lowercase()
        return exts.any { lower.endsWith(it) }
    }

    fun isVideo(name: String) = name.endsWithAny(VIDEO)
    fun isAudio(name: String) = name.endsWithAny(AUDIO)
    fun isImage(name: String) = name.endsWithAny(IMAGE)
    fun isArchive(name: String) = name.endsWithAny(ARCHIVE)

    fun baseName(name: String): String = name.substringBeforeLast('.', name)

    // \b는 Android(ICU)에서 `_`·일본어·한글도 단어 문자로 봐서 `RJ123456_제목`을 놓친다 → 영숫자만 경계로.
    private val RJ = Regex("""(?i)(?<![A-Z0-9])([RBV]J\d{6,8})(?!\d)""")

    /** 폴더·파일 이름에서 DLsite 작품 코드(RJ/BJ/VJ) 추출. */
    fun workCode(name: String): String? = RJ.find(name)?.groupValues?.get(1)?.uppercase()
}

/**
 * 사람이 기대하는 순서의 문자열 비교: `2.jpg` < `10.jpg`.
 * 숫자 구간은 수 값으로, 나머지는 대소문자 무시로 비교한다.
 */
object NaturalOrder : Comparator<String> {
    // 전각 숫자(１２)까지 숫자로 보면 값 비교가 어긋나 정렬이 실패할 수 있다.
    private fun Char.isNum() = this in '0'..'9'

    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isNum() && cb.isNum()) {
                val si = i
                val sj = j
                while (i < a.length && a[i].isNum()) i++
                while (j < b.length && b[j].isNum()) j++
                val na = a.substring(si, i).trimStart('0')
                val nb = b.substring(sj, j).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}
