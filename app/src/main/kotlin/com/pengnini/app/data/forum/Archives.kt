package com.pengnini.app.data.forum

import android.content.Context
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import org.apache.commons.compress.MemoryLimitException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.zip.ZipFile
import org.apache.commons.compress.PasswordRequiredException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * 받은 압축 파일(zip·7z)에서 영상·스크립트를 꺼내 받을 폴더에 넣는다.
 *
 * 영상이 하나면 영상·스크립트 모두 저장 이름으로 맞춰(자동 연결) 넣고,
 * 여러 개면 압축 안의 이름을 그대로 쓴다(올린 사람이 이미 짝지어 둔 이름).
 */
object Archives {
    const val ERR_FORMAT = "archive_format"
    const val ERR_PASSWORD = "archive_password"
    const val ERR_EMPTY = "archive_empty"
    const val ERR_MEMORY = "archive_memory"

    private const val MAX_SCRIPT = 30 * 1024 * 1024

    /** 7z 풀 때 쓸 메모리 한도(KB). 넘는 압축은 오류로 알린다(앱이 죽지 않게). */
    private const val SEVEN_Z_MEMORY_KB = 200 * 1024

    private class Item(val path: String, val size: Long, val open: () -> InputStream) {
        val name: String get() = path.substringAfterLast('/').substringAfterLast('\\')
        val ext: String get() = PostParser.extOf(name)
    }

    /**
     * [file]을 풀어 [dir]에 넣는다. 대표 파일 이름(영상, 없으면 스크립트)을 돌려준다.
     * [alive]가 false가 되면 멈춘다(멈춤·지우기). [progress]는 (푼 양, 전체).
     */
    fun extract(
        context: Context,
        file: File,
        dir: DocumentFile,
        base: String,
        alive: () -> Boolean,
        progress: (Long, Long) -> Unit,
    ): String {
        val magic = ByteArray(6).also { b -> file.inputStream().use { it.read(b) } }
        try {
            return when {
                magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte() ->
                    ZipFile.builder().setFile(file).get().use { z ->
                        val items = z.entries.toList().filter { !it.isDirectory }.map { e -> Item(e.name, e.size) { z.getInputStream(e) } }
                        write(context, items, dir, base, alive, progress)
                    }
                magic.contentEquals(byteArrayOf('7'.code.toByte(), 'z'.code.toByte(), 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)) ->
                    SevenZFile.builder().setFile(file).setMaxMemoryLimitKb(SEVEN_Z_MEMORY_KB).get().use { z ->
                        val items = z.entries.filter { !it.isDirectory && it.hasStream() }.map { e -> Item(e.name, e.size) { z.getInputStream(e) } }
                        write(context, items, dir, base, alive, progress)
                    }
                else -> throw IOException(ERR_FORMAT)
            }
        } catch (e: PasswordRequiredException) {
            throw IOException(ERR_PASSWORD)
        } catch (e: MemoryLimitException) {
            throw IOException(ERR_MEMORY)
        }
    }

    private fun write(
        context: Context,
        items: List<Item>,
        dir: DocumentFile,
        base: String,
        alive: () -> Boolean,
        progress: (Long, Long) -> Unit,
    ): String {
        val videos = items.filter { it.ext in PostParser.VIDEO_EXT }
        val scripts = items.filter { it.ext == "funscript" }
        if (videos.isEmpty() && scripts.isEmpty()) throw IOException(ERR_EMPTY)

        // 꺼낼 것과 넣을 이름.
        val plan = ArrayList<Pair<Item, String>>()
        var mainScript: Item? = null
        if (videos.size <= 1) {
            videos.firstOrNull()?.let { plan += it to "$base.${it.ext}" }
            val side = scripts.filter { ScriptPick.isSideAxis(it.name) }
            val defaults = scripts - side.toSet()
            // 기본 스크립트가 여럿이면(난이도별 등) 영상 이름과 가장 닮은 것을 대표로.
            val v = videos.firstOrNull()?.let { Pairing.tokens(it.name.substringBeforeLast('.')) }
            mainScript = if (v == null) defaults.firstOrNull()
            else defaults.maxByOrNull { Pairing.score(v, Pairing.tokens(Pairing.stem(it.name))) }
            mainScript?.let { plan += it to "$base.funscript" }
            defaults.filter { it !== mainScript }.forEach { plan += it to Downloads.safeName(it.name) }
            side.groupBy { ScriptPick.axisOf(it.name).lowercase() }.forEach { (axis, list) ->
                plan += list.first() to "$base.$axis.funscript"
                list.drop(1).forEach { plan += it to Downloads.safeName(it.name) }
            }
        } else {
            (videos + scripts).forEach { plan += it to Downloads.safeName(it.name) }
        }
        // 같은 이름이 겹치면 뒤에 번호.
        val used = HashSet<String>()
        val named = plan.map { (item, name) ->
            var n = name
            var i = 2
            while (!used.add(n.lowercase())) n = "${name.substringBeforeLast('.')} ($i).${PostParser.extOf(name)}".also { i++ }
            item to n
        }

        val total = named.sumOf { it.first.size.coerceAtLeast(0) }
        var done = 0L
        var first: String? = null
        for ((item, name) in named) {
            if (!alive()) throw CancellationException("stopped")
            val isScript = item.ext == "funscript"
            dir.findFile(name)?.delete()
            val doc = dir.createFile(if (isScript) "application/octet-stream" else mimeOf(item.ext), name) ?: throw IOException("create")
            // 저장소가 이름을 바꿨으면(확장자가 두 번 붙는 등) 원래대로.
            if (!doc.name.equals(name, ignoreCase = true)) runCatching { DocumentsContract.renameDocument(context.contentResolver, doc.uri, name) }
            val target = dir.findFile(name) ?: doc
            context.contentResolver.openOutputStream(target.uri, "wt")!!.use { out ->
                item.open().use { input ->
                    if (isScript) {
                        // 스크립트는 작다 — 기본 축 하나로 맞춰(여러 축 파일 대비) 쓴다.
                        val raw = readCapped(input)
                        val bytes = if (item === mainScript) ScriptPick.normalize(raw)?.bytes ?: raw else raw
                        out.write(bytes)
                        done += item.size.coerceAtLeast(0)
                    } else {
                        val buf = ByteArray(256 * 1024)
                        var last = 0L
                        while (true) {
                            if (!alive()) throw CancellationException("stopped")
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (now - last > 500) {
                                last = now
                                progress(done, total)
                            }
                        }
                    }
                }
            }
            if (first == null || (!isScript && PostParser.extOf(first) == "funscript")) first = name
        }
        progress(total, total)
        return first ?: base
    }

    private fun readCapped(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_SCRIPT) throw IOException("too large")
        }
        return out.toByteArray()
    }

    fun mimeOf(ext: String) = when (ext) {
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "m4v" -> "video/x-m4v"
        "avi" -> "video/x-msvideo"
        "wmv" -> "video/x-ms-wmv"
        else -> "video/mp4"
    }
}
