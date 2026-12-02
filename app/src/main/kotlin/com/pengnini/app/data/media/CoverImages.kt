package com.pengnini.app.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import com.pengnini.app.Container
import com.pengnini.app.data.db.CoverKind
import com.pengnini.app.data.smb.SmbManager
import com.pengnini.app.data.smb.SmbMediaDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/** 만화·음성 카드의 표지. 원본 대신 작게 줄인 JPEG을 캐시해 두고 그걸 보여준다. */
data class CoverData(val uri: String, val kind: Int)

/** 압축 파일 안의 한 쪽. */
data class ArchivePage(val archiveUri: String, val entry: String)

/** SMB 공유의 이미지 파일. */
data class SmbImage(val uri: String)

/**
 * 표지 캐시. 원본(수 MB짜리 쪽 이미지, 내장 앨범아트)을 목록에서 매번 디코드하지 않게
 * 긴 변 [TARGET_PX] 짜리 JPEG 한 장으로 줄여 cacheDir에 둔다. 총량 상한을 넘으면 오래된 것부터 지운다.
 */
object CoverCache {
    private const val DIR = "covers"
    private const val TARGET_PX = 420
    private const val MAX_BYTES = 60L * 1024 * 1024
    private const val TRIM_INTERVAL_BYTES = 4L * 1024 * 1024

    private val limit = Semaphore(3)
    private val sinceTrim = AtomicLong(0)
    private val failed = HashSet<String>()

    fun file(context: Context, key: String): File {
        val hash = MessageDigest.getInstance("MD5").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(File(context.cacheDir, DIR).apply { mkdirs() }, "$hash.jpg")
    }

    suspend fun get(context: Context, data: CoverData): File? {
        val out = file(context, data.uri)
        if (out.exists() && out.length() > 0) return out
        synchronized(failed) { if (data.uri in failed) return null }
        return limit.withPermit {
            withContext(Dispatchers.IO) {
                if (out.exists() && out.length() > 0) return@withContext out
                // 읽기 오류(네트워크 잠깐 끊김 등)는 기억하지 않아 다음에 다시 시도한다.
                // 그림이 아예 없는 경우만 실패로 기억해 스크롤할 때마다 파일을 열지 않게 한다.
                val bitmap = try {
                    decode(context, data)
                } catch (_: Exception) {
                    return@withContext null
                }
                if (bitmap == null) {
                    synchronized(failed) { failed.add(data.uri) }
                    return@withContext null
                }
                runCatching {
                    // 같은 표지를 동시에 만들어도 서로의 임시 파일을 덮지 않게 이름을 따로 쓴다.
                    val tmp = File.createTempFile(out.nameWithoutExtension, ".tmp", out.parentFile)
                    FileOutputStream(tmp).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                    if (!tmp.renameTo(out)) tmp.delete()
                }
                bitmap.recycle()
                if (sinceTrim.addAndGet(out.length()) > TRIM_INTERVAL_BYTES) {
                    sinceTrim.set(0)
                    trim(context)
                }
                out.takeIf { it.exists() }
            }
        }
    }

    fun clearAll(context: Context) {
        File(context.cacheDir, DIR).deleteRecursively()
        forgetFailures()
    }

    /** 원본이 바뀐 표지를 버린다. */
    fun removeAll(context: Context, uris: List<String>) {
        if (uris.isEmpty()) return
        uris.forEach { file(context, it).delete() }
        coil.Coil.imageLoader(context).memoryCache?.clear()
        synchronized(failed) { failed.removeAll(uris.toSet()) }
    }

    /** 재스캔 후 표지를 다시 만들 수 있게 실패 기록을 비운다. */
    fun forgetFailures() = synchronized(failed) { failed.clear() }

    private fun decode(context: Context, data: CoverData): Bitmap? {
        val smb = Container.smbManager
        if (data.kind == CoverKind.AUDIO_EMBED) return trackArt(context, data.uri)
        val bytes: ByteArray? = when (data.kind) {
            CoverKind.ARCHIVE -> ZipIndex.open(RandomAccessSource.open(context, smb, data.uri)).use { zip ->
                zip.entries.firstOrNull()?.let { zip.read(it) }
            }
            else -> readBytes(context, data.uri)
        }
        return bytes?.let { sampled(it) }
    }

    /** 트랙에 내장된 앨범아트. 없고 영상이면 앞부분의 한 장면. */
    private fun trackArt(context: Context, uri: String): Bitmap? {
        val r = MediaMetadataRetriever()
        var source: MediaDataSource? = null
        return try {
            if (ZipUri.isZip(uri)) {
                source = SourceMediaDataSource(ZipEntries.open(context, Container.smbManager, uri, lingerMs = 0))
                r.setDataSource(source)
            } else if (SmbManager.isSmb(uri)) {
                source = SmbMediaDataSource(Container.smbManager, uri)
                r.setDataSource(source)
            } else {
                r.setDataSource(context, Uri.parse(uri))
            }
            r.embeddedPicture?.let { sampled(it) } ?: frame(r)
        } catch (e: Exception) {
            // 네트워크는 잠깐 끊긴 것일 수 있다 — '표지 없음'으로 기억하지 않게 오류로 알린다.
            if (SmbManager.isSmb(ZipUri.archive(uri))) throw e
            null
        } finally {
            runCatching { r.release() }
            runCatching { source?.close() }
        }
    }

    private fun frame(r: MediaMetadataRetriever): Bitmap? {
        if (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == null) return null
        val durationMs = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val full = r.getFrameAtTime(durationMs * 1000 / 3, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
        return shrink(full)
    }

    private fun sampled(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return null
        var sample = 1
        while (longest / (sample * 2) >= TARGET_PX) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        return shrink(decoded)
    }

    private fun shrink(decoded: Bitmap): Bitmap {
        val scale = TARGET_PX.toFloat() / maxOf(decoded.width, decoded.height)
        if (scale >= 1f) return decoded
        val scaled = Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * scale).toInt().coerceAtLeast(1),
            (decoded.height * scale).toInt().coerceAtLeast(1),
            true,
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    private fun trim(context: Context) {
        val files = File(context.cacheDir, DIR).listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_BYTES) return
        files.sortedBy { it.lastModified() }.forEach {
            if (total <= MAX_BYTES * 8 / 10) return
            total -= it.length()
            it.delete()
        }
    }
}

fun readBytes(context: Context, uri: String): ByteArray? =
    if (ZipUri.isZip(uri)) {
        val archive = ZipUri.archive(uri)
        ZipIndex.open(RandomAccessSource.open(context, Container.smbManager, archive)).use { zip ->
            val name = ZipUri.entry(uri)
            zip.files.firstOrNull { it.name == name }?.let { zip.read(it) }
        }
    } else if (SmbManager.isSmb(uri)) {
        Container.smbManager.readBytes(uri)
    } else {
        context.contentResolver.openInputStream(Uri.parse(uri))?.use { it.readBytes() }
    }

// ─────────────── Coil 연결 ───────────────

class CoverFetcher(private val data: CoverData, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val file = CoverCache.get(options.context, data) ?: throw IOException("no cover")
        return SourceResult(
            source = ImageSource(file.toOkioPath()),
            mimeType = "image/jpeg",
            dataSource = DataSource.DISK,
        )
    }

    class Factory : Fetcher.Factory<CoverData> {
        override fun create(data: CoverData, options: Options, imageLoader: ImageLoader) = CoverFetcher(data, options)
    }
}

class ArchivePageFetcher(private val data: ArchivePage, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        val bytes = ArchiveCache.readEntry(options.context, Container.smbManager, data.archiveUri, data.entry)
        SourceResult(
            source = ImageSource(Buffer().write(bytes), options.context),
            mimeType = null,
            dataSource = DataSource.DISK,
        )
    }

    class Factory : Fetcher.Factory<ArchivePage> {
        override fun create(data: ArchivePage, options: Options, imageLoader: ImageLoader) =
            ArchivePageFetcher(data, options)
    }
}

class SmbImageFetcher(private val data: SmbImage, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult = withContext(Dispatchers.IO) {
        SourceResult(
            source = ImageSource(Buffer().write(Container.smbManager.readBytes(data.uri)), options.context),
            mimeType = null,
            dataSource = DataSource.NETWORK,
        )
    }

    class Factory : Fetcher.Factory<SmbImage> {
        override fun create(data: SmbImage, options: Options, imageLoader: ImageLoader) =
            SmbImageFetcher(data, options)
    }
}

/** 사용자 정의 데이터도 메모리 캐시를 타게 키를 준다(키가 없으면 Coil이 매번 다시 불러온다). */
class CoverKeyer : Keyer<CoverData> {
    override fun key(data: CoverData, options: Options) = "cover:" + data.uri
}

class ArchivePageKeyer : Keyer<ArchivePage> {
    override fun key(data: ArchivePage, options: Options) = "zip:" + data.archiveUri + "#" + data.entry
}

class SmbImageKeyer : Keyer<SmbImage> {
    override fun key(data: SmbImage, options: Options) = "smb:" + data.uri
}
