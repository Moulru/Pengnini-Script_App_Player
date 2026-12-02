package com.pengnini.app.data.online

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 사이트 이미지 서버 규칙(gg.js). 사이트가 주기적으로 값을 바꾸므로
 * 앱에 하드코딩하지 않고 실행 중에 받아와 해석한다.
 */
class GG(private val http: OkHttpClient) {
    data class State(val defaultO: Int, val caseO: Int, val cases: Set<Int>, val b: String, val at: Long) {
        fun m(g: Int): Int = if (g in cases) caseO else defaultO
    }

    @Volatile var state: State? = null
        private set
    private val mutex = Mutex()
    @Volatile private var failedAt = 0L

    suspend fun get(force: Boolean = false): State {
        val cur = state
        if (!force && cur != null && System.currentTimeMillis() - cur.at < TTL) return cur
        return mutex.withLock {
            val again = state
            if (!force && again != null && System.currentTimeMillis() - again.at < TTL) return@withLock again
            // force 인 경우에도 직전 5초 안에 받아왔다면 재사용 (여러 이미지가 동시에 실패할 때 폭주 방지)
            if (force && again != null && System.currentTimeMillis() - again.at < 5_000) return@withLock again
            // 직전에 실패했고 쓸 수 있는 값이 있으면 잠시 다시 두드리지 않는다 (이미지마다 gg.js 를 요청하는 폭주 방지)
            if (again != null && failedAt != 0L && System.currentTimeMillis() - failedAt < 15_000) return@withLock again
            try {
                fetch().also { state = it; failedAt = 0L }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failedAt = System.currentTimeMillis()
                again ?: throw e
            }
        }
    }

    private suspend fun fetch(): State = withContext(Dispatchers.IO) {
        val req = Request.Builder().url("${Net.ltn}/gg.js?_=${System.currentTimeMillis()}").build()
        val js = http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw HttpException(r.code, "gg.js")
            r.body!!.string()
        }
        parse(js)
    }

    companion object {
        private const val TTL = 10 * 60 * 1000L

        fun parse(js: String): State {
            // 형식이 바뀌었는데 기본값으로 얼버무리면 잘못된 이미지 주소가 만들어지므로, 못 찾으면 실패로 처리한다
            fun num(re: String) = Regex(re).find(js)?.groupValues?.get(1)?.toInt()
            val defaultO = num("""var\s+o\s*=\s*(\d+)""")
            val caseO = num("""o\s*=\s*(\d+);\s*break;""")
            val b = Regex("""b:\s*'(\d+)/?'""").find(js)?.groupValues?.get(1)
            val cases = Regex("""case\s+(\d+):""").findAll(js).map { it.groupValues[1].toInt() }.toHashSet()
            if (defaultO == null || caseO == null || b == null || cases.isEmpty()) {
                throw ParseException("gg.js")
            }
            return State(defaultO, caseO, cases, b, System.currentTimeMillis())
        }
    }
}

object Urls {
    private fun g(hash: String): Int {
        val n = hash.length
        return (hash.substring(n - 1) + hash.substring(n - 3, n - 1)).toInt(16)
    }

    /** 원본 이미지 (webp 또는 avif) */
    fun image(s: GG.State, hash: String, ext: String = "webp"): String {
        val g = g(hash)
        val sub = (if (ext == "avif") "a" else "w") + (1 + s.m(g))
        return "https://$sub.${Net.domain}/${s.b}/$g/$hash.$ext"
    }

    private fun tnPath(hash: String): String {
        val n = hash.length
        return "${hash.substring(n - 1)}/${hash.substring(n - 3, n - 1)}/$hash"
    }

    /** 목록용 큰 썸네일 */
    fun bigThumb(hash: String): String = "https://tn.${Net.domain}/webpbigtn/${tnPath(hash)}.webp"

    /** 페이지 미리보기용 작은 썸네일 */
    fun smallThumb(hash: String): String = "https://tn.${Net.domain}/webpsmalltn/${tnPath(hash)}.webp"

    fun galleryPage(id: Int) = "https://${Net.site}/galleries/$id.html"
}

class HttpException(val code: Int, what: String) : Exception("HTTP $code ($what)")

/** 사이트 응답을 받았지만 예상한 형식이 아닐 때 (오류 페이지, 사이트 개편 등) */
class ParseException(what: String, cause: Throwable? = null) : Exception("응답 해석 실패 ($what)", cause)
