package com.pengnini.app.data.forum

import android.webkit.CookieManager
import com.pengnini.app.data.online.Online
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 앱 안 웹 화면과 같은 세션으로 보이는 HTTP. 주소 찾기와 내려받기가 함께 쓴다.
 *
 * 쿠키는 웹 화면 저장소(CookieManager)를 그대로 쓰고, 응답으로 받은 쿠키도 그곳에 되돌려 둔다
 * — 영상 사이트 가운데는 글 페이지를 열 때 받은 쿠키(예: 접근 토큰)가 있어야 파일을 내주는 곳이 있다.
 * 요청마다 '그 주소'의 쿠키만 붙으므로 다른 서버로 새지 않는다.
 */
object WebHttp {
    object Cookies : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val raw = runCatching { CookieManager.getInstance().getCookie(url.toString()) }.getOrNull() ?: return emptyList()
            return raw.split(';').mapNotNull { Cookie.parse(url, it.trim()) }
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
            cookies.forEach { cm.setCookie(url.toString(), it.toString()) }
        }
    }

    /** 웹 화면과 같은 UA. 이미 정한 요청은 그대로 둔다. */
    private val ua = Interceptor { chain ->
        val req = chain.request()
        if (req.header("User-Agent") != null) chain.proceed(req)
        else chain.proceed(req.newBuilder().header("User-Agent", Forum.userAgent).build())
    }

    val client: OkHttpClient by lazy {
        Online.http.newBuilder()
            .cache(null)
            .cookieJar(Cookies)
            .addInterceptor(ua)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun flush() {
        runCatching { CookieManager.getInstance().flush() }
    }
}
