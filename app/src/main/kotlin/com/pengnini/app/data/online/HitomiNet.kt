package com.pengnini.app.data.online

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException

/**
 * 연결 안정성 계층.
 * 평소(성공 경로)에는 거의 비용이 없고, 실패했을 때만 재시도 / DNS 우회 / 도메인 재탐색이 동작한다.
 */
object Net {
    const val DEFAULT_DOMAIN = "gold-usergeneratedcontent.net"

    /** 이미지·데이터 서버 도메인. 사이트가 바꾸면 실행 중에 새로 찾아 저장한다. */
    @Volatile var domain: String = DEFAULT_DOMAIN
        private set
    val ltn: String get() = "https://ltn.$domain"

    const val DEFAULT_SITE = "hitomi.la"

    /** 사용자가 정한 메인 사이트 주소. 비어 있으면 [DEFAULT_SITE]. */
    val customSite = MutableStateFlow("")
    val site: String get() = customSite.value.ifEmpty { DEFAULT_SITE }

    /** 지금까지 쓰인 도메인들. 옛 도메인으로 만들어진 주소(캐시된 URL 등)는 현재 도메인으로 바꿔 보낸다. */
    @Volatile private var known: List<String> = listOf(DEFAULT_DOMAIN)
    private var sp: android.content.SharedPreferences? = null

    private val domainRe = Regex("""^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$""")
    private val pageDomainRe = Regex("""//ltn\.([a-z0-9.-]+)/common\.js""")

    fun init(context: Context) {
        val s = context.getSharedPreferences("net", Context.MODE_PRIVATE)
        sp = s
        customSite.value = s.getString("site", null)?.takeIf { valid(it) }.orEmpty()
        val cur = s.getString("domain", null)
        if (cur != null && valid(cur)) {
            val saved = s.getString("known", null)?.split(',')?.filter { valid(it) } ?: emptyList()
            domain = cur
            known = (listOf(DEFAULT_DOMAIN) + saved + cur).distinct()
        }
    }

    private fun valid(d: String) = d.length <= 100 && domainRe.matches(d)

    /** 입력값(주소 전체여도 됨)에서 호스트만 뽑는다. 쓸 수 없는 값이면 null. */
    fun parseSite(input: String): String? =
        input.trim().lowercase().substringAfter("://").substringBefore('/').takeIf { valid(it) }

    /** 메인 사이트 주소를 바꾸고(빈 값 = 기본값) 바로 그 사이트에서 서버 도메인을 다시 찾는다. */
    fun setSite(host: String) {
        customSite.value = host
        sp?.edit()?.putString("site", host)?.apply()
        Online.scope.launch { runCatching { discover() } }
    }

    private fun setDomain(d: String) {
        known = (known + d).distinct()
        domain = d
        sp?.edit()?.putString("domain", d)?.putString("known", known.joinToString(","))?.apply()
    }

    /** 옛 도메인 주소를 현재 도메인으로 바꾼다. 도메인이 바뀐 적이 없으면 즉시 반환. */
    fun rewrite(req: Request): Request {
        // 예전에 저장된 북마크·기록의 썸네일 주소(옛 썸네일 호스트, 지금은 없는 서버)를 현재 썸네일 서버로
        if (req.url.host == "tn.hitomi.la") {
            return req.newBuilder().url(req.url.newBuilder().host("tn.$domain").build()).build()
        }
        val ks = known
        if (ks.size < 2) return req
        val cur = domain
        val host = req.url.host
        for (k in ks) {
            if (k != cur && host.endsWith(".$k")) {
                val nh = host.removeSuffix(k) + cur
                return req.newBuilder().url(req.url.newBuilder().host(nh).build()).build()
            }
        }
        return req
    }

    // ------------------------------------------------------------ 도메인 재탐색

    private val lastDiscover = AtomicLong(0)

    /** 데이터 서버 연결이 실패하거나 거부됐을 때 호출. 3분에 한 번만, 백그라운드에서 사이트 메인 페이지로 새 도메인을 찾는다. */
    private fun maybeRediscover(host: String) {
        if (!host.endsWith(".$domain")) return
        val now = SystemClock.elapsedRealtime()
        val prev = lastDiscover.get()
        if (prev != 0L && now - prev < 3 * 60_000L) return
        if (!lastDiscover.compareAndSet(prev, now)) return
        Online.scope.launch { runCatching { discover() } }
    }

    private suspend fun discover() = withContext(Dispatchers.IO) {
        // 인터셉터 없는 가벼운 클라이언트 (재시도 루프에 다시 들어가지 않도록)
        val client = Online.http.newBuilder().apply {
            interceptors().clear()
            cache(null)
            connectTimeout(8, TimeUnit.SECONDS)
            readTimeout(10, TimeUnit.SECONDS)
        }.build()
        val req = Request.Builder().url("https://$site/").header("User-Agent", Online.USER_AGENT).build()
        val html = client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw HttpException(r.code, site)
            r.body!!.string()
        }
        val found = pageDomainRe.find(html)?.groupValues?.get(1)
        if (found != null && valid(found) && found != domain) setDomain(found)
    }

    // ------------------------------------------------------------ DNS 우회 선호 호스트

    private val dohUntil = ConcurrentHashMap<String, Long>()

    fun preferDoh(host: String) { dohUntil[host] = SystemClock.elapsedRealtime() + 10 * 60_000L }
    fun shouldPreferDoh(host: String): Boolean = dohUntil[host]?.let { SystemClock.elapsedRealtime() < it } == true

    /** 인터셉터가 연결 실패를 알려 주는 곳 */
    fun noteFailure(host: String, e: IOException) {
        if (e is SSLException || e is ConnectException) preferDoh(host)
        if (e is UnknownHostException || e is ConnectException || e is SSLException || e is SocketTimeoutException) maybeRediscover(host)
    }

    /** 옛 도메인이 살아 있는 채로 거부만 하는 경우 */
    fun noteStatus(host: String, code: Int) {
        if (code == 403 || code == 404) maybeRediscover(host)
    }

    fun isOnline(): Boolean = runCatching {
        val cm = Online.app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        cm.activeNetwork != null
    }.getOrDefault(true)
}

// ---------------------------------------------------------------- 재시도 인터셉터

/**
 * GET 요청만 대상으로, 일시적인 실패(연결 끊김·타임아웃·429/502/503/504)를 짧은 백오프로 최대 2번 다시 시도한다.
 * 성공 응답은 그대로 통과시키므로 정상 경로에는 영향이 없다. 취소된 호출은 절대 재시도하지 않는다.
 */
class ResilienceInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = Net.rewrite(chain.request())
        if (req.method != "GET") return chain.proceed(req)
        val call = chain.call()
        var attempt = 0
        while (true) {
            var resp: Response? = null
            var err: IOException? = null
            try {
                resp = chain.proceed(req)
            } catch (e: IOException) {
                err = e
            }

            val wait: Long
            if (resp != null) {
                Net.noteStatus(req.url.host, resp.code)
                if (resp.code !in RETRY_CODES || attempt >= MAX_RETRIES || call.isCanceled()) return resp
                wait = retryAfterMs(resp) ?: backoff(attempt)
                resp.close()
            } else {
                val e = err!!
                if (call.isCanceled()) throw e
                if (e is java.io.InterruptedIOException && e !is SocketTimeoutException) throw e
                Net.noteFailure(req.url.host, e)
                // 타임아웃·DNS 실패는 기다림이 길거나 의미가 적으므로 한 번만 더 시도
                val max = if (e is SocketTimeoutException || e is UnknownHostException) 1 else MAX_RETRIES
                if (attempt >= max) throw e
                wait = backoff(attempt)
            }

            try {
                Thread.sleep(wait)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw java.io.InterruptedIOException("interrupted")
            }
            if (call.isCanceled()) throw IOException("Canceled")
            attempt++
        }
    }

    private fun backoff(attempt: Int): Long = (250L shl attempt) + (0..120).random()

    private fun retryAfterMs(r: Response): Long? =
        r.header("Retry-After")?.trim()?.toLongOrNull()?.let { (it * 1000).coerceIn(250L, 3000L) }

    companion object {
        private const val MAX_RETRIES = 2
        private val RETRY_CODES = setOf(408, 429, 502, 503, 504)
    }
}

// ---------------------------------------------------------------- DNS

/**
 * 시스템 DNS 를 먼저 쓰고(평소 비용 없음), 실패하거나 직전에 연결이 막혔던 호스트만 DoH 로 다시 찾는다.
 * IPv4 를 앞에 두어 IPv6 경로가 막힌 망에서 접속 지연이 생기지 않게 한다.
 */
object FallbackDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val doh = true
        if (doh && Net.shouldPreferDoh(hostname)) {
            val r = Doh.lookup(hostname)
            if (r.isNotEmpty()) return order(r)
        }
        try {
            return order(Dns.SYSTEM.lookup(hostname))
        } catch (e: UnknownHostException) {
            if (!doh || !Net.isOnline()) throw e
            val r = Doh.lookup(hostname)
            if (r.isEmpty()) throw e
            return order(r)
        }
    }

    private fun order(l: List<InetAddress>): List<InetAddress> =
        if (l.size < 2) l else l.sortedBy { it is Inet6Address }
}

/** DNS-over-HTTPS (JSON API). IP 주소로 직접 접속하므로 시스템 DNS 에 의존하지 않는다. */
object Doh {
    private class Entry(val addrs: List<InetAddress>, val expires: Long)

    private val cache = ConcurrentHashMap<String, Entry>()
    private val failedAt = ConcurrentHashMap<String, Long>()
    private val endpoints = listOf("https://1.1.1.1/dns-query", "https://8.8.8.8/resolve")
    private val ipLiteral = Regex("""^[0-9a-fA-F:.]+$""")

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    fun lookup(host: String): List<InetAddress> {
        val now = SystemClock.elapsedRealtime()
        cache[host]?.let { if (it.expires > now) return it.addrs }
        // 직전에 실패했다면 잠시 건너뛴다 (오프라인에서 지연이 쌓이지 않도록)
        failedAt[host]?.let { if (now - it < 30_000L) return emptyList() }

        for (ep in endpoints) {
            val out = ArrayList<InetAddress>()
            var ttl = 300L
            for (type in listOf("A", "AAAA")) {
                if (type == "AAAA" && out.isNotEmpty()) break
                val r = query(ep, host, type) ?: continue
                out += r.first
                ttl = minOf(ttl, r.second)
            }
            if (out.isNotEmpty()) {
                cache[host] = Entry(out, SystemClock.elapsedRealtime() + ttl.coerceIn(30L, 600L) * 1000L)
                failedAt.remove(host)
                return out
            }
        }
        failedAt[host] = SystemClock.elapsedRealtime()
        return emptyList()
    }

    private fun query(endpoint: String, host: String, type: String): Pair<List<InetAddress>, Long>? = try {
        val url = endpoint.toHttpUrl().newBuilder().addQueryParameter("name", host).addQueryParameter("type", type).build()
        val req = Request.Builder().url(url).header("Accept", "application/dns-json").build()
        client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return@use null
            val o = JSONObject(r.body!!.string())
            if (o.optInt("Status", -1) != 0) return@use null
            val arr = o.optJSONArray("Answer") ?: return@use null
            val want = if (type == "A") 1 else 28
            val addrs = ArrayList<InetAddress>()
            var ttl = 300L
            for (i in 0 until arr.length()) {
                val a = arr.getJSONObject(i)
                val data = a.optString("data")
                if (a.optInt("type") != want || !ipLiteral.matches(data)) continue
                addrs += InetAddress.getByName(data) // IP 리터럴이라 DNS 조회 없음
                ttl = minOf(ttl, a.optLong("TTL", 300L))
            }
            if (addrs.isEmpty()) null else addrs to ttl
        }
    } catch (_: Exception) {
        null
    }
}
