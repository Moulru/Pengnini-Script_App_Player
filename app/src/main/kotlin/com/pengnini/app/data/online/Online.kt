package com.pengnini.app.data.online

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Cache
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * 온라인 만화 계층. 온라인 탭을 처음 열 때까지 아무 것도 만들지 않는다(lazy) —
 * 로컬만 쓰는 사용자에게는 메모리·네트워크 비용이 0이다.
 */
object Online {
    lateinit var app: Application
        private set

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Mobile Safari/537.36"

    /** 온라인 소스 호스트에만 Referer·UA를 붙인다(이미지 서버가 Referer 없으면 404). */
    val headerInterceptor = Interceptor { chain ->
        val req = chain.request()
        val host = req.url.host
        if (host.endsWith(Net.site) || host.endsWith(Net.domain)) {
            chain.proceed(
                req.newBuilder()
                    .header("Referer", "https://${Net.site}/")
                    .header("User-Agent", USER_AGENT)
                    .build(),
            )
        } else {
            chain.proceed(req)
        }
    }

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply { maxRequests = 32; maxRequestsPerHost = 8 })
            .dns(FallbackDns)
            // 실험실 접속 차단 우회: 켜져 있고 VPN이 없으면 앱 안 중계기를 거친다(아니면 바로).
            .proxySelector(Bypass.Selector)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .cache(Cache(app.cacheDir.resolve("http"), 12L * 1024 * 1024))
            .addInterceptor(ResilienceInterceptor())
            .addInterceptor(headerInterceptor)
            // 온라인 영상 게시판: 그 주소에만 앱 안 웹 화면의 로그인 쿠키·UA를 붙인다.
            .addInterceptor(com.pengnini.app.data.forum.Forum.headers)
            .cookieJar(com.pengnini.app.data.forum.Forum.Cookies)
            .build()
    }

    val api: HitomiApi by lazy { HitomiApi(http) }
    val gg: GG by lazy { GG(http) }

    fun init(app: Application) {
        this.app = app
        Net.init(app)
        Bypass.init(app)
    }

    fun bypass(on: Boolean) = Bypass.setEnabled(on)

    private val blockLimit = Semaphore(6)

    /**
     * 목록 카드 정보를 여러 개 동시에 받는다. 삭제된 작품은 빠진다.
     * 연결 오류·서버 과부하면 오류를 던진다 — 그 작품만 빼고 넘어가면 목록에 영영 구멍이 남는다.
     */
    suspend fun blocks(ids: IntArray): List<GalleryBlock> = coroutineScope {
        val bad = AtomicInteger()
        val ok = ids.map { id ->
            async {
                blockLimit.withPermit {
                    try {
                        api.block(id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        throw e
                    } catch (e: Exception) {
                        if (e is HttpException && (e.code == 429 || e.code >= 500)) throw e
                        if (!(e is HttpException && e.code == 404)) bad.incrementAndGet()
                        null
                    }
                }
            }
        }.awaitAll().filterNotNull()
        // 하나도 못 읽었으면(형식 변경 등) 조용히 멈추지 말고 오류로 알린다.
        if (ok.isEmpty() && bad.get() > 0) error("blocks")
        ok
    }
}
