package com.pengnini.app.data.media

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import com.pengnini.app.data.smb.SmbManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.CoroutineContext
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * 트랙을 미리 끝까지 디코드해 [FRAME_MS] 간격의 소리 세기(0..255)를 구한다.
 * 저음·중음·고음을 나눠 재고 고음(속삭임·마찰음)에 무게를 더 둔다. 소리는 기기 밖으로 나가지 않는다.
 * 결과는 앱 캐시에 저장해 같은 트랙을 다시 분석하지 않는다.
 */
object AudioLevels {
    const val FRAME_MS = 40
    private const val DIR = "audio_levels"
    private const val MAX_FILES = 300
    private const val LOW_HZ = 250.0
    private const val HIGH_HZ = 3000.0

    /** @param onProgress 분석이 진행된 비율(0..1). */
    suspend fun get(
        context: Context,
        smb: SmbManager,
        uri: String,
        onProgress: (Float) -> Unit,
    ): ByteArray? = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        val src = SourceMediaDataSource(RandomAccessSource.open(context, smb, uri))
        try {
            val dir = File(context.cacheDir, DIR).apply { mkdirs() }
            val file = File(dir, ZipEntries.hash(uri + "|" + src.size) + ".bin")
            if (file.exists()) {
                file.setLastModified(System.currentTimeMillis())
                return@withContext file.readBytes()
            }
            val levels = withContext(Dispatchers.Default) { analyze(src, ctx, onProgress) } ?: return@withContext null
            val tmp = File.createTempFile("levels", ".tmp", dir)
            FileOutputStream(tmp).use { it.write(levels) }
            if (!tmp.renameTo(file)) tmp.delete()
            val files = dir.listFiles().orEmpty()
            if (files.size > MAX_FILES) {
                files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES).forEach { it.delete() }
            }
            levels
        } finally {
            src.close()
        }
    }

    fun clear(context: Context) {
        File(context.cacheDir, DIR).deleteRecursively()
    }

    private fun analyze(src: SourceMediaDataSource, ctx: CoroutineContext, onProgress: (Float) -> Unit): ByteArray? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(src)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()

            val meter = Meter()
            meter.setFormat(format)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            while (true) {
                ctx.ensureActive()
                // 디코더가 쉬지 않게 빈 입력 칸을 모두 채운다.
                while (!inputDone) {
                    val i = decoder.dequeueInputBuffer(0)
                    if (i < 0) break
                    val n = extractor.readSampleData(decoder.getInputBuffer(i)!!, 0)
                    if (n < 0) {
                        decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
                val o = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    meter.setFormat(decoder.outputFormat)
                } else if (o >= 0) {
                    if (info.size > 0) {
                        val buf = decoder.getOutputBuffer(o)!!
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        meter.add(buf.order(ByteOrder.LITTLE_ENDIAN), info.presentationTimeUs)
                        if (durationUs > 0) onProgress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                    }
                    decoder.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            return meter.finish()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private const val TIMEOUT_US = 2_000L

    /** PCM을 받아 구간별 세기를 잰다. */
    private class Meter {
        private val out = ArrayList<Float>(4096)
        private var channels = 2
        private var encoding = AudioFormat.ENCODING_PCM_16BIT
        private var frameSamples = 1
        private var kLow = 0f
        private var kHigh = 0f
        private var lpLow = 0f
        private var lpHigh = 0f
        private var sumLow = 0.0
        private var sumMid = 0.0
        private var sumHigh = 0.0
        private var count = 0
        private var started = false

        fun setFormat(f: MediaFormat) {
            val rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING)
            else AudioFormat.ENCODING_PCM_16BIT
            frameSamples = (rate * FRAME_MS / 1000).coerceAtLeast(1)
            kLow = (1 - exp(-2 * PI * LOW_HZ / rate)).toFloat()
            kHigh = (1 - exp(-2 * PI * HIGH_HZ / rate)).toFloat()
        }

        fun add(buf: ByteBuffer, ptsUs: Long) {
            if (!started) {
                started = true
                // 영상처럼 소리가 늦게 시작하는 파일은 앞을 조용한 구간으로 채운다.
                repeat((ptsUs / 1000 / FRAME_MS).coerceIn(0, 10_000).toInt()) { out += 0f }
            }
            when {
                encoding == AudioFormat.ENCODING_PCM_16BIT -> {
                    val a = ShortArray(buf.remaining() / 2)
                    buf.asShortBuffer().get(a)
                    mix(a.size) { a[it] / 32768f }
                }
                encoding == AudioFormat.ENCODING_PCM_FLOAT -> {
                    val a = FloatArray(buf.remaining() / 4)
                    buf.asFloatBuffer().get(a)
                    mix(a.size) { a[it] }
                }
                Build.VERSION.SDK_INT >= 31 && encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
                    val a = ByteArray(buf.remaining())
                    buf.get(a)
                    mix(a.size / 3) {
                        val i = it * 3
                        val v = (a[i].toInt() and 0xFF) or ((a[i + 1].toInt() and 0xFF) shl 8) or (a[i + 2].toInt() shl 16)
                        v / 8388608f
                    }
                }
                Build.VERSION.SDK_INT >= 31 && encoding == AudioFormat.ENCODING_PCM_32BIT -> {
                    val a = IntArray(buf.remaining() / 4)
                    buf.asIntBuffer().get(a)
                    mix(a.size) { a[it] / 2147483648f }
                }
                else -> throw IOException("unsupported pcm $encoding")
            }
        }

        private inline fun mix(n: Int, sample: (Int) -> Float) {
            var i = 0
            while (i + channels <= n) {
                var x = 0f
                for (c in 0 until channels) x += sample(i + c)
                x /= channels
                i += channels
                lpLow += kLow * (x - lpLow)
                lpHigh += kHigh * (x - lpHigh)
                val mid = lpHigh - lpLow
                val high = x - lpHigh
                sumLow += lpLow * lpLow
                sumMid += mid * mid
                sumHigh += high * high
                if (++count >= frameSamples) flush()
            }
        }

        private fun flush() {
            out += (0.7 * sqrt(sumLow / count) + sqrt(sumMid / count) + 1.5 * sqrt(sumHigh / count)).toFloat()
            sumLow = 0.0
            sumMid = 0.0
            sumHigh = 0.0
            count = 0
        }

        fun finish(): ByteArray? {
            if (count > 0) flush()
            if (out.isEmpty()) return null
            // 작은 소리도 구별되게 제곱근으로 눌러 담는다.
            return ByteArray(out.size) { (sqrt(out[it]) * 255f).toInt().coerceIn(0, 255).toByte() }
        }
    }
}
