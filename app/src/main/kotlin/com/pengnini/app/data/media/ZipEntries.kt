package com.pengnini.app.data.media

import android.content.Context
import android.media.MediaDataSource
import android.net.Uri
import android.util.LruCache
import com.pengnini.app.data.smb.SmbManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.Inflater
import kotlin.concurrent.thread

/** 압축 파일 안의 파일 하나를 가리키는 주소. 스크립트·대사·표지·트랙 어디서나 보통 주소처럼 쓴다. */
object ZipUri {
    private const val PREFIX = "pzip://e/"

    fun isZip(uri: String): Boolean = uri.startsWith(PREFIX)

    fun build(archiveUri: String, entry: String): String = PREFIX + Uri.encode(archiveUri) + "/" + Uri.encode(entry)

    /** 압축 파일 주소. 압축 파일 안의 주소가 아니면 그대로 돌려준다. */
    fun archive(uri: String): String = if (isZip(uri)) Uri.parse(uri).pathSegments[0] else uri

    fun entry(uri: String): String = Uri.parse(uri).pathSegments[1]
}

/**
 * 압축 파일 안의 항목을 아무 위치나 읽게 연다.
 * - 압축 없이 묶인 항목: 원본 파일의 그 구간을 바로 읽는다.
 * - 압축된 항목: 중간부터 읽을 수 없으므로 앱 캐시에 차례로 풀면서, 풀린 만큼 바로 읽는다.
 *   푼 파일은 총량 상한을 두고 오래된 것부터 지운다.
 */
object ZipEntries {
    private const val DIR = "zip_audio"
    private const val MAX_BYTES = 512L * 1024 * 1024
    private const val KEEP_FREE_BYTES = 200L * 1024 * 1024

    /** 재생 중 자리 이동은 닫고 다시 연다 — 그사이 풀던 작업을 버리지 않게 잠깐 기다린다. */
    private const val LINGER_MS = 15_000L

    private class Directory(val size: Long, val entries: Map<String, ZipIndex.Entry>)

    private val directories = LruCache<String, Directory>(8)
    private val active = HashMap<String, Inflating>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var cleaned = false

    /** @param lingerMs 닫은 뒤에도 푸는 작업을 이어 가는 시간. */
    fun open(context: Context, smb: SmbManager, uri: String, lingerMs: Long = LINGER_MS): RandomAccessSource {
        val archive = ZipUri.archive(uri)
        val src = RandomAccessSource.open(context, smb, archive)
        try {
            val entry = directory(archive, src).entries[ZipUri.entry(uri)] ?: throw IOException("no entry")
            val start = ZipIndex.dataStart(src, entry)
            if (entry.method == 0) return Slice(src, start, entry.compressedSize)
            return openInflated(context, src, start, entry, uri, lingerMs)
        } catch (e: Exception) {
            src.close()
            throw e
        }
    }

    /** 재생할 때마다 목차를 다시 읽지 않게 잠깐 기억한다. 파일 크기가 달라졌으면 다시 읽는다. */
    private fun directory(archive: String, src: RandomAccessSource): Directory {
        directories.get(archive)?.let { if (it.size == src.size) return it }
        val files = ZipIndex.open(KeepOpen(src)).files
        return Directory(src.size, files.associateBy { it.name }).also { directories.put(archive, it) }
    }

    private fun openInflated(
        context: Context,
        src: RandomAccessSource,
        start: Long,
        entry: ZipIndex.Entry,
        uri: String,
        lingerMs: Long,
    ): RandomAccessSource {
        val dir = File(context.cacheDir, DIR).apply { mkdirs() }
        val name = hash(uri + "|" + entry.crc + "|" + entry.size)
        val done = File(dir, "$name.bin")
        synchronized(this) {
            if (!cleaned) {
                cleaned = true
                // 지난 실행에서 풀다 만 조각
                dir.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
            }
            if (done.exists() && done.length() == entry.size) {
                done.setLastModified(System.currentTimeMillis())
                src.close()
                return FileSource(done)
            }
            active[name]?.let { job ->
                if (!job.failed) {
                    src.close()
                    return job.reader(lingerMs)
                }
                active.remove(name)
            }
            if (dir.usableSpace < entry.size + KEEP_FREE_BYTES) throw IOException("not enough space")
            val job = Inflating(src, start, entry, File.createTempFile(name, ".part", dir), done) { finished, ok ->
                synchronized(this) { if (active[name] === finished) active.remove(name) }
                if (ok) trim(dir, done)
            }
            active[name] = job
            return job.reader(lingerMs)
        }
    }

    private fun trim(dir: File, keep: File) {
        val files = dir.listFiles()?.filter { it.name.endsWith(".bin") } ?: return
        var total = files.sumOf { it.length() }
        files.filter { it != keep }.sortedBy { it.lastModified() }.forEach {
            if (total <= MAX_BYTES) return
            total -= it.length()
            it.delete() // 열려 있는 파일은 닫힐 때까지 계속 읽힌다
        }
    }

    fun clear(context: Context) {
        File(context.cacheDir, DIR).listFiles()?.filter { it.name.endsWith(".bin") }?.forEach { it.delete() }
    }

    internal fun hash(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** 목차만 읽고 원본은 계속 쓴다. */
    private class KeepOpen(private val src: RandomAccessSource) : RandomAccessSource by src {
        override fun close() = Unit
    }

    private class Slice(
        private val src: RandomAccessSource,
        private val start: Long,
        override val size: Long,
    ) : RandomAccessSource {
        override fun readAt(position: Long, buf: ByteArray, off: Int, len: Int): Int {
            if (position >= size) return -1
            return src.readAt(start + position, buf, off, minOf(len.toLong(), size - position).toInt())
        }

        override fun close() = src.close()
    }

    private class FileSource(file: File) : RandomAccessSource {
        private val raf = RandomAccessFile(file, "r")
        override val size: Long = raf.length()

        @Synchronized
        override fun readAt(position: Long, buf: ByteArray, off: Int, len: Int): Int {
            if (position >= size) return -1
            raf.seek(position)
            return raf.read(buf, off, len)
        }

        override fun close() {
            runCatching { raf.close() }
        }
    }

    /** 항목 하나를 앞에서부터 푸는 작업. 읽는 쪽은 자기 위치까지 풀리기를 기다린다. */
    private class Inflating(
        private val src: RandomAccessSource,
        private val start: Long,
        private val entry: ZipIndex.Entry,
        private val part: File,
        private val done: File,
        private val onEnd: (Inflating, Boolean) -> Unit,
    ) {
        private val lock = Object()
        private var produced = 0L
        private var ended = false
        private var error: IOException? = null
        private var readers = 0

        @Volatile private var cancelled = false
        val failed: Boolean get() = synchronized(lock) { error != null || cancelled }

        init {
            thread(name = "zip-inflate") { run() }
        }

        private fun run() {
            var ok = false
            val inflater = Inflater(true)
            try {
                RandomAccessFile(part, "rw").use { out ->
                    val input = ByteArray(256 * 1024)
                    val output = ByteArray(256 * 1024)
                    var readPos = 0L
                    while (!cancelled && !inflater.finished()) {
                        if (inflater.needsInput()) {
                            val want = minOf(input.size.toLong(), entry.compressedSize - readPos).toInt()
                            if (want <= 0) break
                            val n = src.readAt(start + readPos, input, 0, want)
                            if (n <= 0) throw IOException("unexpected EOF")
                            readPos += n
                            inflater.setInput(input, 0, n)
                        }
                        val n = inflater.inflate(output)
                        if (n == 0 && inflater.needsDictionary()) throw IOException("bad data")
                        if (n > 0) {
                            out.write(output, 0, n)
                            synchronized(lock) {
                                produced += n
                                lock.notifyAll()
                            }
                        }
                    }
                }
                if (!cancelled && produced != entry.size) throw IOException("bad size")
                ok = !cancelled
            } catch (e: Exception) {
                synchronized(lock) { error = e as? IOException ?: IOException(e) }
            } finally {
                inflater.end()
                runCatching { src.close() }
                // 실패해도 지금 읽는 중인 쪽은 연 파일로 계속 읽는다.
                if (!ok || !part.renameTo(done)) part.delete()
                synchronized(lock) {
                    ended = true
                    lock.notifyAll()
                }
                onEnd(this, ok)
            }
        }

        fun reader(lingerMs: Long): RandomAccessSource {
            synchronized(lock) { readers++ }
            return Reader(lingerMs)
        }

        private inner class Reader(private val lingerMs: Long) : RandomAccessSource {
            private val raf = try {
                RandomAccessFile(if (part.exists()) part else done, "r")
            } catch (e: IOException) {
                release()
                throw e
            }
            private var closed = false
            override val size: Long = entry.size

            override fun readAt(position: Long, buf: ByteArray, off: Int, len: Int): Int {
                if (position >= size) return -1
                val available = synchronized(lock) {
                    while (produced <= position && !ended) {
                        try {
                            lock.wait()
                        } catch (_: InterruptedException) {
                            throw InterruptedIOException()
                        }
                    }
                    if (produced <= position) throw error ?: IOException("closed")
                    produced - position
                }
                return synchronized(raf) {
                    raf.seek(position)
                    raf.read(buf, off, minOf(len.toLong(), available).toInt())
                }
            }

            override fun close() {
                if (closed) return
                closed = true
                runCatching { raf.close() }
                release()
            }

            private fun release() {
                val last = synchronized(lock) { --readers == 0 && !ended }
                if (!last) return
                scope.launch {
                    delay(lingerMs)
                    synchronized(lock) { if (readers == 0) cancelled = true }
                }
            }
        }
    }
}

/** 시스템 미디어 도구(표지 추출·디코딩)가 [RandomAccessSource]를 읽게 하는 어댑터. */
class SourceMediaDataSource(private val src: RandomAccessSource) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
        if (size == 0) 0 else src.readAt(position, buffer, offset, size)

    override fun getSize(): Long = src.size

    override fun close() = src.close()
}
