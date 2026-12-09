package com.pengnini.app.data.online

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * 실험실 '접속 차단 우회'. 통신망이 연결을 시작할 때 보내는 사이트 이름을 보고 끊는 경우,
 * 그 첫 조각을 여러 개로 나눠 보내 이름을 읽지 못하게 한다.
 *
 * 앱 안에 작은 중계기(127.0.0.1)를 띄우고, 앱의 연결(OkHttp)과 앱 안 웹 화면을 그리로 보낸다.
 * 중계기는 첫 조각만 나눠 보내고 나머지는 그대로 이어 준다 — 받는 속도는 거의 같다.
 * VPN이 켜져 있으면 쓰지 않는다(이미 감싸져 있다).
 */
object Bypass {
    private lateinit var app: Application
    @Volatile private var enabled = false
    @Volatile private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "bypass").apply { isDaemon = true } }

    fun init(app: Application) {
        this.app = app
    }

    /** 설정이 바뀔 때. 켜면 중계기를 띄우고, 끄면 내린다. */
    fun setEnabled(on: Boolean) {
        enabled = on
        if (!on) stop()
        applyWebView()
    }

    /** 지금 우회를 쓸지(켜져 있고 VPN이 없을 때). */
    fun active(): Boolean = enabled && !vpnActive()

    @Volatile private var vpnAt = 0L
    @Volatile private var vpnCached = false

    private fun vpnActive(): Boolean {
        val now = System.currentTimeMillis()
        if (now - vpnAt < 2000) return vpnCached
        vpnCached = runCatching {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        }.getOrDefault(false)
        vpnAt = now
        return vpnCached
    }

    // ---- 앱 연결 ----

    /** OkHttp용: 우회 중이면 중계기로, 중계기가 안 되면 바로. */
    object Selector : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            if (!active()) return listOf(Proxy.NO_PROXY)
            val port = runCatching { start() }.getOrNull() ?: return listOf(Proxy.NO_PROXY)
            return listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(InetAddress.getLoopbackAddress(), port)), Proxy.NO_PROXY)
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
    }

    // ---- 웹 화면 ----

    /** 앱 안 웹 화면의 경로를 지금 상태에 맞춘다(웹 화면을 열 때마다 다시 부른다 — VPN을 켜고 끌 수 있어서). */
    fun applyWebView() {
        if (!::app.isInitialized) return
        val apply = {
            runCatching {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return@runCatching
                val exec = Executor { it.run() }
                if (active()) {
                    val port = start()
                    val cfg = ProxyConfig.Builder().addProxyRule("127.0.0.1:$port").addDirect().build()
                    ProxyController.getInstance().setProxyOverride(cfg, exec) {}
                } else {
                    ProxyController.getInstance().clearProxyOverride(exec) {}
                }
            }
            Unit
        }
        // 웹 화면이 첫 주소를 열기 전에 적용되도록, 화면 스레드면 바로 한다.
        if (Looper.myLooper() == Looper.getMainLooper()) apply() else Handler(Looper.getMainLooper()).post { apply() }
    }

    // ---- 중계기 ----

    @Synchronized
    private fun start(): Int {
        server?.takeIf { !it.isClosed }?.let { return it.localPort }
        val s = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        server = s
        thread(isDaemon = true, name = "bypass-accept") {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                pool.execute { runCatching { handle(c) }.onFailure { runCatching { c.close() } } }
            }
        }
        return s.localPort
    }

    @Synchronized
    private fun stop() {
        runCatching { server?.close() }
        server = null
    }

    /** 받아 주는 포트(다른 곳으로 새는 통로가 되지 않게 웹 포트만). */
    private val PORTS = setOf(80, 443, 8080, 8443)

    private fun handle(client: Socket) {
        client.soTimeout = 30_000
        val cin = client.getInputStream()
        val head = readHead(cin) ?: return client.close()
        val (headBytes, rest) = head
        val text = String(headBytes, Charsets.ISO_8859_1)
        val first = text.substringBefore("\r\n").split(' ')
        if (first.size < 3) return client.close()
        val method = first[0]
        val target = first[1]
        val cout = client.getOutputStream()
        if (method.equals("CONNECT", true)) {
            val host = target.substringBeforeLast(':').trim('[', ']')
            val port = target.substringAfterLast(':').toIntOrNull() ?: 443
            val up = open(host, port) ?: return fail(client, cout)
            cout.write("HTTP/1.1 200 Connection established\r\n\r\n".toByteArray())
            cout.flush()
            client.soTimeout = 0
            val upOut = up.getOutputStream()
            // 첫 조각(사이트 이름이 든 인사말)만 나눠 보낸다.
            val hello = readRecord(cin, rest)
            if (hello != null) sendSplit(upOut, hello, host)
            relay(client, up)
        } else {
            // 암호화 안 된 주소(드묾): 요청을 그대로 넘긴다.
            val uri = runCatching { URI(target) }.getOrNull() ?: return fail(client, cout)
            val host = uri.host ?: return fail(client, cout)
            val port = if (uri.port > 0) uri.port else 80
            val up = open(host, port) ?: return fail(client, cout)
            val path = (uri.rawPath ?: "/").ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
            val fixed = text.replaceFirst(target, path)
            up.getOutputStream().apply {
                write(fixed.toByteArray(Charsets.ISO_8859_1))
                write(rest)
                flush()
            }
            client.soTimeout = 0
            relay(client, up)
        }
    }

    private fun fail(client: Socket, out: OutputStream) {
        runCatching {
            out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n".toByteArray())
            out.flush()
        }
        client.close()
    }

    /** 이름을 찾아(통신망 DNS 차단을 피해 암호화 DNS 먼저) 연결한다. 기기 안·사설망 주소로는 잇지 않는다. */
    private fun open(host: String, port: Int): Socket? {
        if (port !in PORTS) return null
        val addrs = Doh.lookup(host).ifEmpty { runCatching { InetAddress.getAllByName(host).toList() }.getOrDefault(emptyList()) }
            .filter { !it.isLoopbackAddress && !it.isSiteLocalAddress && !it.isLinkLocalAddress && !it.isAnyLocalAddress }
            .sortedBy { it !is Inet4Address }
        for (a in addrs) {
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(a, port), 10_000)
                return s
            } catch (_: IOException) {
                runCatching { s.close() }
            }
        }
        return null
    }

    /** 요청 머리(빈 줄까지)와 그 뒤에 함께 온 바이트. */
    private fun readHead(input: InputStream): Pair<ByteArray, ByteArray>? {
        val buf = ByteArray(16 * 1024)
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) return null
            n += r
            for (i in 3 until n) {
                if (buf[i - 3] == '\r'.code.toByte() && buf[i - 2] == '\n'.code.toByte() && buf[i - 1] == '\r'.code.toByte() && buf[i] == '\n'.code.toByte()) {
                    return buf.copyOfRange(0, i + 1) to buf.copyOfRange(i + 1, n)
                }
            }
        }
        return null
    }

    /** 첫 TLS 기록 하나를 통째로 읽는다(TLS가 아니면 처음 온 만큼). */
    private fun readRecord(input: InputStream, already: ByteArray): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        out.write(already)
        val tmp = ByteArray(16 * 1024)
        fun fill(min: Int): Boolean {
            while (out.size() < min) {
                val r = input.read(tmp)
                if (r < 0) return false
                out.write(tmp, 0, r)
            }
            return true
        }
        if (!fill(5)) return out.toByteArray().takeIf { it.isNotEmpty() }
        val b = out.toByteArray()
        if (b[0] != 0x16.toByte()) return b
        val len = ((b[3].toInt() and 0xFF) shl 8) or (b[4].toInt() and 0xFF)
        fill(5 + len)
        return out.toByteArray()
    }

    /**
     * TLS 인사말을 사이트 이름 한가운데서 둘로 쪼개 두 기록으로, 각각 따로 보낸다.
     * (TLS는 인사말이 여러 기록에 나뉘어 와도 받도록 정해져 있어 서버는 그대로 알아듣는다.)
     */
    private fun sendSplit(out: OutputStream, data: ByteArray, host: String) {
        if (data.size < 6 || data[0] != 0x16.toByte()) {
            out.write(data)
            out.flush()
            return
        }
        val len = ((data[3].toInt() and 0xFF) shl 8) or (data[4].toInt() and 0xFF)
        val end = minOf(5 + len, data.size)
        val payload = data.copyOfRange(5, end)
        val name = host.toByteArray(Charsets.US_ASCII)
        val at = indexOf(payload, name).let { if (it >= 0) it + name.size / 2 else payload.size / 2 }.coerceIn(1, payload.size - 1)
        for ((from, to) in listOf(0 to at, at to payload.size)) {
            val part = payload.copyOfRange(from, to)
            val rec = byteArrayOf(0x16, data[1], data[2], (part.size shr 8).toByte(), part.size.toByte()) + part
            out.write(rec)
            out.flush()
            Thread.sleep(5)
        }
        // 첫 기록 뒤에 함께 온 나머지는 그대로.
        if (end < data.size) {
            out.write(data, end, data.size - end)
            out.flush()
        }
    }

    private fun indexOf(hay: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || needle.size > hay.size) return -1
        outer@ for (i in 0..hay.size - needle.size) {
            for (j in needle.indices) if (hay[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    /** 양쪽을 이어 준다. 한쪽이 닫히면 둘 다 닫는다. */
    private fun relay(a: Socket, b: Socket) {
        val t = thread(isDaemon = true, name = "bypass-up") { pipe(a, b) }
        pipe(b, a)
        t.join(1000)
    }

    private fun pipe(from: Socket, to: Socket) {
        try {
            val i = from.getInputStream()
            val o = to.getOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = i.read(buf)
                if (n < 0) break
                o.write(buf, 0, n)
                o.flush()
            }
        } catch (_: IOException) {
        } finally {
            runCatching { from.close() }
            runCatching { to.close() }
        }
    }
}
