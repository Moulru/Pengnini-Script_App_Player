package com.pengnini.app.data.handy

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import com.pengnini.app.data.secure.HandyKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Response
import retrofit2.Retrofit
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class HandyRepository(private val keyStore: HandyKeyStore) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val contentType = "application/json".toMediaType()

    private val okHttp = OkHttpClient.Builder()
        .addInterceptor(
            HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.BASIC
                redactHeader("X-Connection-Key") // 로그 레벨을 올려도 키가 평문 노출되지 않게
            },
        )
        .addInterceptor { chain ->
            val key = keyStore.read()
            // 헤더에 실을 수 없는 글자가 섞이면 통신 스레드에서 앱이 죽는다 → 통신 오류로 처리.
            if (key != null && key.any { it !in '!'..'~' }) throw java.io.IOException("invalid key")
            val req = if (!key.isNullOrBlank()) {
                chain.request().newBuilder().header("X-Connection-Key", key).build()
            } else chain.request()
            chain.proceed(req)
        }
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val api: HandyApi = Retrofit.Builder()
        .baseUrl("https://www.handyfeeling.com/api/handy/v2/")
        .client(okHttp)
        .addConverterFactory(json.asConverterFactory(contentType))
        .build()
        .create(HandyApi::class.java)

    private val scriptApi: ScriptUploadApi = Retrofit.Builder()
        .baseUrl("https://scripts01.handyfeeling.com/api/script/v0/")
        .client(okHttp)
        .addConverterFactory(json.asConverterFactory(contentType))
        .build()
        .create(ScriptUploadApi::class.java)

    val hasKey: Boolean get() = !keyStore.read().isNullOrBlank()

    // 세션 캐시 — 느린 인터넷·반복 재생에서 노란 sync 시간 단축
    private val offsetTtlMs = 5 * 60 * 1000L
    @Volatile private var cachedServerOffset: Long? = null
    @Volatile private var cachedOffsetAt: Long = 0L
    @Volatile private var lastUpload: Pair<String, String>? = null  // sha256 → url

    /** runCatching과 같지만 취소는 삼키지 않는다(취소된 준비가 뒤늦게 오류를 띄우지 않게). */
    private inline fun <T> catching(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    suspend fun fetchStatus(): Result<HandyStatus> = catching {
        val connected = api.getConnected().connected
        // 배터리가 없는(유선) 모델은 값이 없거나 0으로 온다 — 0%로 잘못 보이지 않게 없는 것으로 본다.
        val battery = runCatching { api.getBattery().level }.getOrNull()?.takeIf { it > 0 }
        val info = runCatching { api.getInfo() }.getOrNull()
        HandyStatus(
            connected = connected,
            battery = battery,
            firmware = info?.fwVersion,
            model = info?.model,
        )
    }

    /**
     * 재생 전에 미리 해둘 수 있는 것만 먼저 처리한다 — 연결 확인과 서버 시각 오프셋 측정.
     *
     * 스크립트 업로드와 `/hssp/setup`은 어떤 영상을 틀지 알아야 해서 여기서 못 한다.
     * 대신 제일 오래 걸리는 시간 동기화(왕복 10회)를 미리 재두면 첫 재생이 눈에 띄게 빨라진다.
     * 실패는 조용히 무시 — 어디까지나 사전 준비라 실패해도 재생 시 정상 경로로 다시 시도된다.
     */
    suspend fun prewarm(): Boolean {
        if (!hasKey) return false
        val connected = runCatching { api.getConnected().connected }.getOrDefault(false)
        if (!connected) return false
        runCatching { syncOffset() }
        return true
    }

    suspend fun uploadScript(name: String, bytes: ByteArray, sha256: String): Result<String> = catching {
        // 같은 스크립트를 이 세션에서 이미 업로드했으면 재업로드 생략
        lastUpload?.let { (sha, url) -> if (sha == sha256) return Result.success(url) }
        val mediaType = "application/json".toMediaType()
        val safeName = if (name.endsWith(".funscript", ignoreCase = true)) name else "$name.funscript"
        val body = MultipartBody.Part.createFormData(
            "syncScript",
            safeName,
            bytes.toRequestBody(mediaType),
        )
        val url = scriptApi.upload(body).url.ifBlank { error("업로드 응답이 비어있습니다") }
        lastUpload = sha256 to url
        url
    }

    // Retrofit은 Response<T> 반환 시 4xx/5xx에 예외를 던지지 않으므로 직접 검사해야 한다.
    private fun Response<Unit>.orThrow() {
        if (!isSuccessful) error("HTTP ${code()}")
    }

    suspend fun setupHssp(url: String, sha256: String? = null): Result<Unit> = catching {
        // 동기 모드(HSSP) 전환 실패를 무시하면 스크립트가 동작하지 않으므로 응답 검사.
        api.setMode(ModeBody(1)).orThrow()
        // sha256 전달 시 디바이스 캐시에 있으면 재다운로드 생략
        api.hsspSetup(HsspSetupBody(url, sha256)).orThrow()
        Unit
    }.onFailure {
        // 업로드 URL은 임시 호스팅이라 만료될 수 있다. 실패한 URL을 캐시에 남겨 두면
        // 재시도해도 같은 죽은 URL을 다시 써서 앱을 껐다 켜기 전까지 복구되지 않는다.
        if (lastUpload?.second == url) lastUpload = null
    }

    suspend fun play(estimatedServerTime: Long, startTimeMs: Long): Result<Unit> = catching {
        api.hsspPlay(HsspPlayBody(estimatedServerTime, startTimeMs)).orThrow()
        Unit
    }

    suspend fun stop(): Result<Unit> = catching {
        api.hsspStop().orThrow()
        Unit
    }

    suspend fun setStrokeRange(min: Int, max: Int): Result<Unit> = catching {
        api.setSlide(SlideBody(min, max)).orThrow()
        Unit
    }

    /** 서버 시각 오프셋. 한 번도 못 재면 null(0으로 두면 어긋난 채 '준비됨'이 된다). */
    suspend fun syncOffset(samples: Int = 12): Long? {
        // 서버 클럭 오차는 몇 분간 안정적 → 세션 내 재측정 생략(영상마다 10회 왕복 제거)
        val now = System.currentTimeMillis()
        cachedServerOffset?.let { if (now - cachedOffsetAt < offsetTtlMs) return it }
        val offsets = mutableListOf<Long>()
        // 전체 시간 한도 — 응답이 느리면 몇 분씩 붙잡히지 않게, 잰 만큼만 쓴다.
        withTimeoutOrNull(OFFSET_BUDGET_MS) {
            withContext(Dispatchers.IO) {
                var failures = 0
                for (i in 0 until samples) {
                    // 연달아 실패하면 더 해 봐야 소용없다.
                    if (failures >= 3 && offsets.isEmpty()) break
                    try {
                        val tSend = System.currentTimeMillis()
                        val serverTime = api.getServerTime().serverTime
                        val tRecv = System.currentTimeMillis()
                        val rtt = tRecv - tSend
                        val estimated = serverTime + rtt / 2
                        synchronized(offsets) { offsets += estimated - tRecv }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failures++
                    }
                }
            }
        }
        val sampled = synchronized(offsets) {
            if (offsets.isEmpty()) {
                null
            } else {
                val sorted = offsets.sorted()
                val trimmed = if (sorted.size > 4) sorted.drop(1).dropLast(1) else sorted
                trimmed.average().toLong()
            }
        }
        // 측정 실패(네트워크 없음)는 캐시하지 않아 다음 시도에 재측정
        return if (sampled != null) {
            cachedServerOffset = sampled
            cachedOffsetAt = now
            sampled
        } else {
            null
        }
    }

    private companion object {
        const val OFFSET_BUDGET_MS = 8_000L
    }
}

data class HandyStatus(
    val connected: Boolean,
    val battery: Int?,
    val firmware: String?,
    val model: String?,
)
