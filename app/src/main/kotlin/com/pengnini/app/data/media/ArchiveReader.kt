package com.pengnini.app.data.media

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.pengnini.app.data.library.MediaTypes
import com.pengnini.app.data.library.NaturalOrder
import com.pengnini.app.data.smb.SmbManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.Inflater

/** 위치 지정 읽기. SAF(FileChannel)와 SMB(smbj File) 공통. 여러 스레드에서 불러도 된다. */
interface RandomAccessSource : Closeable {
    val size: Long
    fun readAt(position: Long, buf: ByteArray, off: Int, len: Int): Int

    fun readFully(position: Long, len: Int): ByteArray {
        val out = ByteArray(len)
        var done = 0
        while (done < len) {
            val n = readAt(position + done, out, done, len - done)
            if (n <= 0) throw IOException("unexpected EOF")
            done += n
        }
        return out
    }

    companion object {
        /** 로컬·SMB 파일, 또는 압축 파일 안의 한 항목([ZipUri]). */
        fun open(context: Context, smb: SmbManager, uri: String): RandomAccessSource = when {
            ZipUri.isZip(uri) -> ZipEntries.open(context, smb, uri)
            SmbManager.isSmb(uri) -> SmbSource(smb, uri)
            else -> SafSource(context, uri)
        }
    }
}

private class SafSource(context: Context, uri: String) : RandomAccessSource {
    private val pfd: ParcelFileDescriptor = context.contentResolver.openFileDescriptor(Uri.parse(uri), "r")
        ?: throw IOException("open failed")
    private val channel: FileChannel = FileInputStream(pfd.fileDescriptor).channel
    override val size: Long = try {
        channel.size()
    } catch (e: Exception) {
        close()
        throw e
    }

    override fun readAt(position: Long, buf: ByteArray, off: Int, len: Int): Int =
        channel.read(ByteBuffer.wrap(buf, off, len), position)

    override fun close() {
        runCatching { channel.close() }
        runCatching { pfd.close() }
    }
}

private class SmbSource(private val smb: SmbManager, private val uri: String) : RandomAccessSource {
    private val file = smb.openFile(uri)
    override val size: Long = try {
        file.fileInformation.standardInformation.endOfFile
    } catch (e: Exception) {
        close() // 핸들·열린 개수 기록을 남기지 않게
        throw e
    }

    // smbj 핸들은 동시 읽기를 보장하지 않는다. 쪽 미리 불러오기가 겹쳐도 순서대로 읽게 묶는다.
    @Synchronized
    override fun readAt(position: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (position >= size) return -1
        return file.read(buf, position, off, minOf(len.toLong(), size - position).toInt())
    }

    override fun close() {
        runCatching { file.close() }
        smb.notifyFileClosed(uri)
    }
}

/** 압축 파일이 아니거나 깨진 파일(잠깐의 읽기 오류와 구별). */
class NotZipException(message: String) : IOException(message)

/**
 * zip/cbz 를 풀지 않고 필요한 항목만 꺼내 읽는다.
 * 중앙 디렉토리만 읽어 목차를 만들고, 쪽을 요청받으면 그 항목만 inflate 한다 — 압축 파일 전체를 메모리에 올리지 않는다.
 * 암호화는 지원하지 않는다.
 */
class ZipIndex private constructor(
    private val source: RandomAccessSource,
    /** 읽을 수 있는 모든 파일, 자연 정렬. */
    val files: List<Entry>,
    /** 암호 때문에 읽을 수 없는 오디오가 들어 있다. */
    val lockedAudio: Boolean,
) : Closeable {
    /** 이미지 항목만. */
    val entries: List<Entry> = files.filter { MediaTypes.isImage(it.name) }

    class Entry(
        val name: String,
        val method: Int,
        val compressedSize: Long,
        val size: Long,
        val localHeaderOffset: Long,
        val crc: Int,
    )

    fun read(entry: Entry): ByteArray {
        val dataStart = dataStart(source, entry)
        if (entry.compressedSize > MAX_ENTRY_BYTES || entry.size > MAX_ENTRY_BYTES) throw IOException("entry too large")
        val raw = source.readFully(dataStart, entry.compressedSize.toInt())
        return when (entry.method) {
            0 -> raw
            8 -> {
                val inflater = Inflater(true)
                try {
                    inflater.setInput(raw)
                    val out = ByteArray(entry.size.toInt())
                    var n = 0
                    while (n < out.size && !inflater.finished()) {
                        val r = inflater.inflate(out, n, out.size - n)
                        if (r == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                        n += r
                    }
                    // 덜 풀린 항목을 조용히 돌려주면 그림이 반쯤 깨져 보인다 — 실패로 알린다.
                    if (n != out.size) throw IOException("truncated entry")
                    out
                } finally {
                    inflater.end()
                }
            }
            else -> throw IOException("unsupported method ${entry.method}")
        }
    }

    override fun close() = source.close()

    companion object {
        private const val EOCD_SIG = 0x06054b50
        private const val ZIP64_LOCATOR_SIG = 0x07064b50
        private const val ZIP64_EOCD_SIG = 0x06064b50
        private const val CEN_SIG = 0x02014b50
        private const val LOCAL_SIG = 0x04034b50
        private const val LOCAL_HEADER_SIZE = 30
        private const val MAX_ENTRY_BYTES = 64L * 1024 * 1024

        fun open(source: RandomAccessSource): ZipIndex {
            try {
                val (files, locked) = readCentralDirectory(source)
                return ZipIndex(source, files, locked)
            } catch (e: Exception) {
                source.close()
                throw e
            }
        }

        /** 항목 데이터가 시작하는 위치. */
        fun dataStart(src: RandomAccessSource, entry: Entry): Long {
            val hb = ByteBuffer.wrap(src.readFully(entry.localHeaderOffset, LOCAL_HEADER_SIZE))
                .order(ByteOrder.LITTLE_ENDIAN)
            if (hb.getInt(0) != LOCAL_SIG) throw IOException("bad local header")
            val nameLen = hb.getShort(26).toInt() and 0xFFFF
            val extraLen = hb.getShort(28).toInt() and 0xFFFF
            return entry.localHeaderOffset + LOCAL_HEADER_SIZE + nameLen + extraLen
        }

        private fun readCentralDirectory(src: RandomAccessSource): Pair<List<Entry>, Boolean> {
            // EOCD는 끝에서 22바이트 + 주석(최대 64KB) 안에 있다.
            val tailLen = minOf(src.size, 22L + 65_535L).toInt()
            if (tailLen < 22) throw NotZipException("too small")
            val tail = src.readFully(src.size - tailLen, tailLen)
            val tb = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
            val tailStart = src.size - tailLen
            var eocd = -1
            var cdSize = 0L
            var cdOffset = 0L
            var total = 0
            // 뒤에서부터 서명을 찾되, 주석 안의 우연한 서명에 속지 않게 중앙 디렉토리 위치가 맞는지 확인한다.
            for (i in tailLen - 22 downTo 0) {
                if (tb.getInt(i) != EOCD_SIG) continue
                var size = tb.getInt(i + 12).toLong() and 0xFFFFFFFFL
                var offset = tb.getInt(i + 16).toLong() and 0xFFFFFFFFL
                if (size == 0xFFFFFFFFL || offset == 0xFFFFFFFFL) {
                    val big = zip64Directory(src, tailStart + i) ?: continue
                    offset = big.first
                    size = big.second
                }
                if (offset >= 0 && size >= 0 && offset + size <= tailStart + i) {
                    eocd = i
                    cdSize = size
                    cdOffset = offset
                    total = tb.getShort(i + 10).toInt() and 0xFFFF
                    break
                }
            }
            if (eocd < 0) throw NotZipException("not a zip")
            if (cdSize > 32L * 1024 * 1024) throw NotZipException("central directory too large")

            val cd = ByteBuffer.wrap(src.readFully(cdOffset, cdSize.toInt())).order(ByteOrder.LITTLE_ENDIAN)
            val out = ArrayList<Entry>(total)
            var lockedAudio = false
            var p = 0
            while (p + 46 <= cd.limit()) {
                if (cd.getInt(p) != CEN_SIG) break
                val flags = cd.getShort(p + 8).toInt() and 0xFFFF
                val method = cd.getShort(p + 10).toInt() and 0xFFFF
                val crc = cd.getInt(p + 16)
                var csize = cd.getInt(p + 20).toLong() and 0xFFFFFFFFL
                var usize = cd.getInt(p + 24).toLong() and 0xFFFFFFFFL
                val nameLen = cd.getShort(p + 28).toInt() and 0xFFFF
                val extraLen = cd.getShort(p + 30).toInt() and 0xFFFF
                val commentLen = cd.getShort(p + 32).toInt() and 0xFFFF
                var local = cd.getInt(p + 42).toLong() and 0xFFFFFFFFL
                if (p + 46 + nameLen + extraLen + commentLen > cd.limit()) break // 잘린 목차
                val nameBytes = ByteArray(nameLen)
                cd.position(p + 46)
                cd.get(nameBytes)
                val name = decodeName(nameBytes, utf8 = flags and 0x800 != 0)
                // 4GB가 넘는 값은 확장 필드에 따로 적혀 있다(원본 값 → 압축 값 → 위치 순, 필요한 것만).
                if (csize == 0xFFFFFFFFL || usize == 0xFFFFFFFFL || local == 0xFFFFFFFFL) {
                    var x = p + 46 + nameLen
                    val end = x + extraLen
                    while (x + 4 <= end) {
                        val id = cd.getShort(x).toInt() and 0xFFFF
                        val fieldEnd = x + 4 + (cd.getShort(x + 2).toInt() and 0xFFFF)
                        if (id == 1) {
                            var q = x + 4
                            fun next(old: Long): Long {
                                if (old != 0xFFFFFFFFL || q + 8 > minOf(fieldEnd, end)) return old
                                return cd.getLong(q).also { q += 8 }
                            }
                            usize = next(usize)
                            csize = next(csize)
                            local = next(local)
                        }
                        x = fieldEnd
                    }
                }
                val encrypted = flags and 0x1 != 0
                val leaf = name.replace('\\', '/').substringAfterLast('/')
                val real = leaf.isNotEmpty() && !leaf.startsWith("._")
                // 읽을 수 있는 방식(저장·deflate)만 센다 — 나머지는 깨진 쪽이 된다.
                if (real && !encrypted && (method == 0 || method == 8)) {
                    out += Entry(name, method, csize, usize, local, crc)
                } else if (real && MediaTypes.isAudio(leaf)) {
                    lockedAudio = true
                }
                p += 46 + nameLen + extraLen + commentLen
            }
            return out.sortedWith(compareBy(NaturalOrder) { it.name }) to lockedAudio
        }

        /** 4GB가 넘는 zip의 중앙 디렉토리 (위치, 크기). [eocdAt]은 일반 끝 레코드의 위치. */
        private fun zip64Directory(src: RandomAccessSource, eocdAt: Long): Pair<Long, Long>? {
            if (eocdAt < 20) return null
            val loc = ByteBuffer.wrap(src.readFully(eocdAt - 20, 20)).order(ByteOrder.LITTLE_ENDIAN)
            if (loc.getInt(0) != ZIP64_LOCATOR_SIG) return null
            val at = loc.getLong(8)
            if (at < 0 || at + 56 > src.size) return null
            val rec = ByteBuffer.wrap(src.readFully(at, 56)).order(ByteOrder.LITTLE_ENDIAN)
            if (rec.getInt(0) != ZIP64_EOCD_SIG) return null
            return rec.getLong(48) to rec.getLong(40)
        }

        /** UTF-8 플래그가 없으면 일본어 압축 파일에 흔한 Shift_JIS로 본다(정렬·표시에만 쓰인다). */
        private fun decodeName(bytes: ByteArray, utf8: Boolean): String {
            if (utf8) return String(bytes, Charsets.UTF_8)
            return try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                runCatching { String(bytes, Charset.forName("Shift_JIS")) }.getOrElse { String(bytes, Charsets.ISO_8859_1) }
            }
        }
    }
}

/**
 * 열어 둔 압축 파일 목차를 잠깐 들고 있는 캐시. 뷰어가 쪽을 넘길 때마다 중앙 디렉토리를 다시 읽지 않는다.
 * 핸들(파일 디스크립터·SMB 연결)을 붙잡으므로 개수를 작게 둔다.
 */
object ArchiveCache {
    private val cache = object : LruCache<String, ZipIndex>(4) {
        override fun entryRemoved(evicted: Boolean, key: String, oldValue: ZipIndex, newValue: ZipIndex?) {
            if (oldValue !== newValue) closeLater(oldValue)
        }
    }

    // SMB 핸들은 닫을 때도 서버와 통신한다 — 화면을 닫는 메인 스레드에서 하지 않는다.
    private val closer = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun closeLater(index: ZipIndex) {
        closer.launch { runCatching { index.close() } }
    }

    /** 뷰어가 열어 둔(retain) 압축 파일의 목차. 여는 데 오래 걸릴 수 있어 잠금 밖에서 연다. */
    fun get(context: Context, smb: SmbManager, uri: String): ZipIndex {
        synchronized(this) { cache.get(uri)?.let { return it } }
        val index = ZipIndex.open(RandomAccessSource.open(context, smb, uri))
        synchronized(this) {
            val existing = cache.get(uri)
            if (existing != null || (refs[uri] ?: 0) == 0) {
                // 그사이 다른 요청이 먼저 열었거나 뷰어가 닫혔다.
                closeLater(index)
                return existing ?: throw IOException("closed")
            }
            cache.put(uri, index)
        }
        return index
    }

    private fun ZipIndex.find(name: String) = files.firstOrNull { it.name == name } ?: throw IOException("no entry")

    /**
     * 쪽 하나 읽기. 뷰어가 열어 둔(retain) 압축 파일이면 캐시를 쓰고,
     * 이미 닫힌 뒤 늦게 도착한 요청이면 잠깐 열었다 바로 닫는다(핸들을 붙잡아 두지 않게).
     */
    fun readEntry(context: Context, smb: SmbManager, uri: String, name: String): ByteArray {
        if (synchronized(this) { (refs[uri] ?: 0) > 0 }) {
            val cached = get(context, smb, uri)
            val entry = cached.find(name)
            try {
                return cached.read(entry)
            } catch (_: Exception) {
                // 네트워크가 끊겼다 이어지면 열어 둔 핸들은 죽어 있다 → 버리고 한 번만 다시 연다.
                synchronized(this) { if (cache.get(uri) === cached) cache.remove(uri) }
            }
            val fresh = get(context, smb, uri)
            return fresh.read(fresh.find(name))
        }
        return ZipIndex.open(RandomAccessSource.open(context, smb, uri)).use { zip -> zip.read(zip.find(name)) }
    }

    /** 뷰어별 사용 수. 같은 압축 파일을 연 뷰어가 둘이면 먼저 닫힌 쪽이 핸들을 닫지 않게 한다. */
    private val refs = HashMap<String, Int>()

    @Synchronized
    fun retain(uri: String) {
        refs[uri] = (refs[uri] ?: 0) + 1
    }

    @Synchronized
    fun release(uri: String) {
        val left = (refs[uri] ?: 1) - 1
        if (left > 0) {
            refs[uri] = left
        } else {
            refs.remove(uri)
            cache.remove(uri)
        }
    }
}
