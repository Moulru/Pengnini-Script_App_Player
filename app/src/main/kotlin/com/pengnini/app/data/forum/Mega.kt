package com.pengnini.app.data.forum

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.math.BigInteger
import java.nio.ByteBuffer
import java.util.Base64
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * MEGA 공유 링크(파일·폴더). 파일은 서버에 암호화되어 있어 받으면서 링크 안의 키로 푼다(AES-CTR).
 * 내려받기 주소는 금방 만료되므로 저장할 때는 `mega:` 주소로 두고, 받기 시작할 때마다 새로 얻는다.
 */
object Mega {
    private const val API = "https://g.api.mega.co.nz/cs"
    private val seq = AtomicLong(System.currentTimeMillis() % 100000)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Link(val id: String, val key: ByteArray, val folder: Boolean, val node: String?)

    class ApiError(val code: Int) : IOException(
        when (code) {
            -9 -> "mega: not found"
            -11 -> "mega: access denied"
            -16 -> "mega: blocked"
            -17, -4 -> "mega: transfer quota exceeded"
            -18 -> "mega: temporarily unavailable"
            else -> "mega: $code"
        },
    )

    fun isMega(host: String) = host.removePrefix("www.").let { it == "mega.nz" || it == "mega.co.nz" || it == "mega.io" }

    /**
     * 링크 읽기. 지원 형식:
     * mega.nz/file/ID#KEY, mega.nz/embed/ID#KEY, mega.nz/folder/ID#KEY[/file/NODE | /folder/NODE],
     * 옛 형식 mega.nz/#!ID!KEY, mega.nz/#F!ID!KEY[!NODE].
     */
    fun parse(url: String): Link? {
        val s = url.trim()
        val afterHost = s.substringAfter("://").substringAfter('/', "")
        val path = afterHost.substringBefore('#')
        val frag = afterHost.substringAfter('#', "")
        return when {
            path.startsWith("file/") || path.startsWith("embed/") -> {
                val id = path.substringAfter('/').substringBefore('/').substringBefore('?')
                val key = b64(frag.substringBefore('/')) ?: return null
                if (key.size != 32 || id.isEmpty()) null else Link(id, key, false, null)
            }
            path.startsWith("folder/") -> {
                val id = path.removePrefix("folder/").substringBefore('/').substringBefore('?')
                val keyPart = frag.substringBefore('/')
                val key = b64(keyPart) ?: return null
                val rest = frag.substringAfter('/', "")
                val node = rest.substringAfter("file/", "").ifEmpty { rest.substringAfter("folder/", "") }.substringBefore('/').ifEmpty { null }
                if (key.size != 16 || id.isEmpty()) null else Link(id, key, true, node)
            }
            frag.startsWith("!") -> {
                val p = frag.removePrefix("!").split('!')
                val key = p.getOrNull(1)?.let(::b64) ?: return null
                if (key.size != 32) null else Link(p[0], key, false, null)
            }
            frag.startsWith("F!") -> {
                val p = frag.removePrefix("F!").split('!')
                val key = p.getOrNull(1)?.let(::b64) ?: return null
                if (key.size != 16) null else Link(p[0], key, true, p.getOrNull(2)?.ifEmpty { null })
            }
            else -> null
        }
    }

    /** 링크 하나를 받을 파일 목록으로 펼친다(폴더면 안의 파일들). */
    fun list(http: OkHttpClient, url: String): List<Resolver.Media> {
        val link = parse(url) ?: return emptyList()
        return if (link.folder) folder(http, link, url) else listOf(file(http, link, url))
    }

    private fun file(http: OkHttpClient, link: Link, source: String): Resolver.Media {
        val r = call(http, """[{"a":"g","p":"${link.id}"}]""", null)
        val (aes, iv) = fileKey(link.key)
        val name = r.str("at")?.let { attrName(it, aes) }.orEmpty()
        return Resolver.media(
            url = "mega:file/${link.id}",
            name = name,
            size = r.long("s") ?: -1,
            group = "mega:${link.id}",
            source = source,
            mega = keyString(aes, iv),
        )
    }

    private fun folder(http: OkHttpClient, link: Link, source: String): List<Resolver.Media> {
        val r = call(http, """[{"a":"f","c":1,"r":1,"ca":1}]""", link.id)
        val nodes = (r["f"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val parents = nodes.associate { (it.str("h") ?: "") to it.str("p") }
        val names = HashMap<String, String>()
        data class F(val h: String, val p: String?, val name: String, val size: Long, val mega: String)
        val files = ArrayList<F>()
        for (n in nodes) {
            val h = n.str("h") ?: continue
            val type = n.int("t") ?: continue
            val keys = n.str("k") ?: continue
            val a = n.str("a") ?: continue
            // 키는 "소유자:키/소유자:키" 꼴. 속성이 풀리는 키를 고른다.
            for (seg in keys.split('/')) {
                val enc = b64(seg.substringAfter(':', "")) ?: continue
                if (enc.size != 16 && enc.size != 32) continue
                val nodeKey = runCatching { ecbDecrypt(link.key, enc) }.getOrNull() ?: continue
                if (type == 0 && nodeKey.size == 32) {
                    val (aes, iv) = fileKey(nodeKey)
                    val name = attrName(a, aes) ?: continue
                    files += F(h, n.str("p"), name, n.long("s") ?: -1, keyString(aes, iv))
                    break
                } else if (type == 1 && nodeKey.size == 16) {
                    val name = attrName(a, nodeKey) ?: continue
                    names[h] = name
                    break
                }
            }
        }
        fun under(h: String, root: String): Boolean {
            var cur: String? = h
            var guard = 0
            while (cur != null && guard++ < 64) {
                if (cur == root) return true
                cur = parents[cur]
            }
            return false
        }
        val node = link.node
        return files.asSequence()
            .filter { node == null || it.h == node || under(it.h, node) }
            .map {
                Resolver.media(
                    url = "mega:folder/${link.id}/${it.h}",
                    name = it.name,
                    size = it.size,
                    group = "mega:${it.h}",
                    source = source,
                    mega = it.mega,
                    folder = it.p?.let(names::get),
                )
            }
            .filter { it.kind != Resolver.Kind.OTHER }
            .take(300)
            .toList()
    }

    /** `mega:` 주소를 지금 받을 수 있는 실제 주소로 바꾼다. */
    fun downloadUrl(http: OkHttpClient, megaUrl: String): String {
        val p = megaUrl.removePrefix("mega:").split('/')
        val r = when (p.firstOrNull()) {
            "file" -> call(http, """[{"a":"g","g":1,"ssl":2,"p":"${p[1]}"}]""", null)
            "folder" -> call(http, """[{"a":"g","g":1,"ssl":2,"n":"${p[2]}"}]""", p[1])
            else -> throw IOException("mega: bad url")
        }
        return r.str("g") ?: throw IOException("mega: no download url")
    }

    private fun call(http: OkHttpClient, body: String, folder: String?): JsonObject {
        val url = "$API?id=${seq.incrementAndGet()}" + (folder?.let { "&n=$it" } ?: "")
        val req = Request.Builder().url(url).post(body.toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("mega: HTTP ${r.code}")
            val el = json.parseToJsonElement(r.body?.string().orEmpty())
            val first = when (el) {
                is JsonArray -> el.firstOrNull()
                is JsonPrimitive -> el
                else -> null
            }
            (first as? JsonPrimitive)?.intOrNull?.let { throw ApiError(it) }
            return first as? JsonObject ?: throw IOException("mega: bad response")
        }
    }

    // ---- 암호 ----

    /** 32바이트 파일 키 → (AES 키 16바이트, 카운터 시작값 16바이트). */
    fun fileKey(k: ByteArray): Pair<ByteArray, ByteArray> {
        val a = ByteBuffer.wrap(k).asIntBuffer().let { b -> IntArray(8) { b.get(it) } }
        val aes = ByteBuffer.allocate(16).putInt(a[0] xor a[4]).putInt(a[1] xor a[5]).putInt(a[2] xor a[6]).putInt(a[3] xor a[7]).array()
        val iv = ByteBuffer.allocate(16).putInt(a[4]).putInt(a[5]).putInt(0).putInt(0).array()
        return aes to iv
    }

    fun keyString(aes: ByteArray, iv: ByteArray) = hex(aes) + ":" + hex(iv)

    /** 파일 속성(이름)을 푼다. 키가 틀리면 null. */
    fun attrName(at: String, key: ByteArray): String? {
        val data = b64(at) ?: return null
        if (data.isEmpty() || data.size % 16 != 0) return null
        val c = Cipher.getInstance("AES/CBC/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ByteArray(16)))
        val text = c.doFinal(data).decodeToString().trimEnd('\u0000')
        if (!text.startsWith("MEGA{")) return null
        val obj = runCatching { json.parseToJsonElement(text.removePrefix("MEGA")) as? JsonObject }.getOrNull() ?: return null
        return obj.str("n")
    }

    private fun ecbDecrypt(key: ByteArray, data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/ECB/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return c.doFinal(data)
    }

    /** [offset]바이트째부터 푸는 해독기. 블록 중간이면 그만큼 미리 돌려 맞춘다. */
    fun cipher(keyString: String, offset: Long): Cipher {
        val aes = unhex(keyString.substringBefore(':'))
        val iv = unhex(keyString.substringAfter(':'))
        val counter = BigInteger(1, iv).add(BigInteger.valueOf(offset / 16))
        val ctr = counter.toByteArray().let { b ->
            // 16바이트로 맞춘다(넘치면 아래쪽 16바이트, 모자라면 앞을 0으로).
            when {
                b.size == 16 -> b
                b.size > 16 -> b.copyOfRange(b.size - 16, b.size)
                else -> ByteArray(16 - b.size) + b
            }
        }
        val c = Cipher.getInstance("AES/CTR/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(aes, "AES"), IvParameterSpec(ctr))
        val skip = (offset % 16).toInt()
        if (skip > 0) c.update(ByteArray(skip))
        return c
    }

    fun b64(s: String): ByteArray? {
        if (s.isEmpty()) return null
        val t = s.replace('-', '+').replace('_', '/').replace(",", "").trim()
        val padded = t + "=".repeat((4 - t.length % 4) % 4)
        return runCatching { Base64.getDecoder().decode(padded) }.getOrNull()
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
}
