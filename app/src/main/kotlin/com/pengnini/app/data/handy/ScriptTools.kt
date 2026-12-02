package com.pengnini.app.data.handy

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.roundToInt

/**
 * 시크바 아래에 그릴 스크립트 강도. [buckets]는 0..[endMs]를 균등 분할한 구간별 강도(0..1).
 * 재생 위치 표시가 아니라 "어디가 격한 구간인지"를 미리 보여주는 용도다.
 */
data class ScriptHeatmap(val endMs: Long, val buckets: List<Float>)

/** 스크립트 가공. 영상·음성 어느 쪽에서 재생하든 같은 변환을 쓴다(순수 함수). */
object ScriptTools {
    private const val HEATMAP_BUCKETS = 180 // 시크바 폭 대비 충분한 해상도

    /**
     * 스크립트 JSON 변환:
     *  - invert: pos → (100 - pos)
     *  - speed≠1: at → (at / speed)로 스케일 → 기기가 1x로 재생해도 영상과 동기 유지(주기 재전송 불필요).
     *  변환이 필요한데 파싱할 수 없으면 null(원본을 보내면 반전·배속이 어긋난 채 움직인다).
     */
    fun transform(bytes: ByteArray, invert: Boolean, speed: Float): ByteArray? {
        val src = stripBom(bytes)
        if (!invert && speed == 1.0f) return src
        return try {
            val root = Json.parseToJsonElement(String(src)).jsonObject
            val transformed = root["actions"]!!.jsonArray.map { el ->
                val obj = el.jsonObject.toMutableMap()
                if (invert) {
                    val pos = obj["pos"]?.jsonPrimitive?.doubleOrNull
                    if (pos != null) obj["pos"] = JsonPrimitive((100 - pos).roundToInt().coerceIn(0, 100))
                }
                if (speed != 1.0f) {
                    val at = obj["at"]?.jsonPrimitive?.doubleOrNull
                    if (at != null) obj["at"] = JsonPrimitive((at / speed).toLong())
                }
                JsonObject(obj)
            }
            val out = root.toMutableMap()
            out["actions"] = JsonArray(transformed)
            JsonObject(out).toString().toByteArray()
        } catch (_: Exception) {
            null
        }
    }

    /** 파일 앞의 UTF-8 표식(BOM)이 있으면 JSON으로 읽히지 않는다. */
    private fun stripBom(bytes: ByteArray): ByteArray {
        val bom = bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        return if (bom) bytes.copyOfRange(3, bytes.size) else bytes
    }

    /** 스크립트 없는 미디어용 기본 패턴: 0↔99 위치 반복(cpm=분당 반복 수). 세기 범위는 기기의 /slide가 적용. */
    fun defaultScript(durationMs: Long, cpm: Int): ByteArray {
        val halfMs = (60000L / cpm.coerceIn(30, 200)) / 2 // 0→99 또는 99→0 한 구간
        val sb = StringBuilder("{\"actions\":[")
        var t = 0L
        var pos = 0
        var first = true
        var count = 0
        // 액션 수 상한 — 매우 빠른 속도 + 긴 영상에서 JSON 과대·업로드 부담 방지
        while (t <= durationMs && count < 60_000) {
            if (!first) sb.append(',')
            sb.append("{\"at\":").append(t).append(",\"pos\":").append(pos).append('}')
            first = false
            pos = if (pos == 0) 99 else 0
            t += halfMs
            count++
        }
        sb.append("]}")
        return sb.toString().toByteArray()
    }

    /**
     * 소리 세기를 따라가는 움직임. 크게 들릴수록 크고 빠르게, 작을수록 작고 느리게, 조용하면 멈춘다.
     *
     * @param levels [frameMs] 간격의 소리 세기(0..255)
     * @param speed 기본 속도 0(천천히)..100(빠르게)
     */
    fun audioScript(levels: ByteArray, frameMs: Int, speed: Int): ByteArray {
        val raw = FloatArray(levels.size) { (levels[it].toInt() and 0xFF) / 255f }
        val sorted = raw.copyOf().also { it.sort() }
        fun pct(p: Int) = if (sorted.isEmpty()) 0f else sorted[(sorted.size - 1) * p / 100]
        val floor = pct(10)
        val span = pct(95) - floor
        // 트랙마다 녹음 크기가 다르므로 그 트랙 안에서의 크기로 본다. 켜지는 건 빠르게, 꺼지는 건 천천히.
        var env = 0f
        val norm = FloatArray(raw.size) { i ->
            val v = when {
                pct(95) < SILENT_LEVEL -> 0f
                span < FLAT_SPAN -> if (raw[i] < SILENT_LEVEL) 0f else 0.5f // 내내 같은 크기
                else -> ((raw[i] - floor) / span).coerceIn(0f, 1f)
            }
            env += (v - env) * if (v > env) 0.5f else 0.08f
            env
        }
        fun at(ms: Long) = norm[(ms / frameMs).toInt().coerceIn(0, norm.lastIndex)]
        fun mean(from: Long, to: Long): Float {
            val a = (from / frameMs).toInt().coerceIn(0, norm.lastIndex)
            val b = (to / frameMs).toInt().coerceIn(a, norm.lastIndex)
            var s = 0f
            for (i in a..b) s += norm[i]
            return s / (b - a + 1)
        }

        val endMs = levels.size.toLong() * frameMs
        val baseCpm = 20f + speed.coerceIn(0, 100)
        val sb = StringBuilder("{\"actions\":[{\"at\":0,\"pos\":0}")
        var t = 0L
        var lastAt = 0L
        var pos = 0
        var up = true
        var resting = false
        var count = 1
        fun add(ms: Long, p: Int) {
            if (ms <= lastAt) return
            sb.append(",{\"at\":").append(ms).append(",\"pos\":").append(p).append('}')
            lastAt = ms
            pos = p
            count++
        }
        while (norm.isNotEmpty() && t < endMs && count < MAX_ACTIONS) {
            val level = mean(t, t + (30_000f / (baseCpm * (0.75f + 0.6f * at(t)))).toLong())
            if (level < REST_LEVEL) {
                // 조용하면 제자리에서 쉰다.
                resting = true
                t += 200
                continue
            }
            if (resting) {
                add(t, pos)
                resting = false
            }
            val half = (30_000f / (baseCpm * (0.75f + 0.6f * level))).toLong()
            var next = t + half
            if (up) {
                // 올라간 끝을 근처의 가장 큰 소리에 맞춘다.
                val from = ((t + half * 3 / 4) / frameMs).toInt()
                val to = ((t + half * 5 / 4) / frameMs).toInt().coerceAtMost(raw.lastIndex)
                var best = -1f
                for (i in from..to) if (raw[i] > best) {
                    best = raw[i]
                    next = i.toLong() * frameMs
                }
            }
            // 너무 급하게 움직이지 않게 거리를 시간에 맞춰 줄인다.
            val reach = MAX_UNITS_PER_MS * (next - t)
            val travel = minOf(25f + 70f * level, reach)
            val aim = 50f + (if (up) travel else -travel) / 2f
            add(next, aim.coerceIn(pos - reach, pos + reach).roundToInt().coerceIn(0, 100))
            t = maxOf(next, t + 1)
            up = !up
        }
        sb.append("]}")
        return sb.toString().toByteArray()
    }

    private const val SILENT_LEVEL = 0.05f
    private const val FLAT_SPAN = 0.06f
    private const val REST_LEVEL = 0.08f
    private const val MAX_UNITS_PER_MS = 0.36f
    private const val MAX_ACTIONS = 60_000

    /**
     * 스크립트를 구간별 강도로 요약한다.
     * 강도 = 그 구간에서 위치가 움직인 총량. 구간 길이가 모두 같으므로 그대로 속도에 비례한다.
     * 정규화 기준은 최댓값이 아니라 상위 5% 지점 — 스파이크 하나 때문에 나머지가 전부 눌리는 걸 막는다.
     */
    fun heatmap(bytes: ByteArray): ScriptHeatmap? {
        val actions = runCatching {
            Json.parseToJsonElement(String(stripBom(bytes))).jsonObject["actions"]?.jsonArray
        }.getOrNull() ?: return null

        val points = actions.mapNotNull { el ->
            val obj = runCatching { el.jsonObject }.getOrNull() ?: return@mapNotNull null
            val at = obj["at"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: return@mapNotNull null
            val pos = obj["pos"]?.jsonPrimitive?.doubleOrNull?.roundToInt() ?: return@mapNotNull null
            at to pos
        }.sortedBy { it.first }
        if (points.size < 2) return null

        val endMs = points.last().first
        if (endMs <= 0L) return null

        val bucketMs = endMs.toDouble() / HEATMAP_BUCKETS
        if (bucketMs <= 0.0) return null
        val travel = DoubleArray(HEATMAP_BUCKETS)
        for (i in 1 until points.size) {
            val (at, pos) = points[i]
            val delta = kotlin.math.abs(pos - points[i - 1].second)
            val idx = (at / bucketMs).toInt().coerceIn(0, HEATMAP_BUCKETS - 1)
            travel[idx] += delta.toDouble()
        }

        val nonZero = travel.filter { it > 0.0 }.sorted()
        if (nonZero.isEmpty()) return null
        val ref = nonZero[(nonZero.size * 95 / 100).coerceAtMost(nonZero.size - 1)]
        if (ref <= 0.0) return null
        return ScriptHeatmap(endMs, travel.map { (it / ref).coerceIn(0.0, 1.0).toFloat() })
    }
}
