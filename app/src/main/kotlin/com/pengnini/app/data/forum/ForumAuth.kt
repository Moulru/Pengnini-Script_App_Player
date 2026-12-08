package com.pengnini.app.data.forum

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.pengnini.app.data.online.Online
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Chrome(외부 브라우저)으로 로그인하기 — 게시판의 '기기 코드' 방식.
 *
 * 앱 안 웹 화면은 패스키·보안 키(WebAuthn)를 쓸 수 없어서, 2단계 인증을 패스키로 걸어 둔 계정은 로그인할 수 없었다.
 * 그래서 앱이 코드를 받아 보여 주고, 사용자는 Chrome에서 로그인(패스키 포함)한 뒤 그 코드를 승인한다.
 * 앱은 기다렸다가 '읽기 전용' 사용자 API 키를 받아(앱의 RSA 키로 암호화돼 옴) 게시판 요청에 붙인다.
 * 비밀번호는 앱을 거치지 않는다. 키는 안드로이드 키 저장소의 키로 암호화해 앱 안에만 둔다.
 */
object ForumAuth {
    private const val PREFS = "forum_auth"
    private const val P_KEY = "key"
    private const val P_CLIENT = "client_id"
    private const val ALIAS = "pengnini_forum_auth"
    private const val APP_NAME = "Pengnini Player"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val jsonType = "application/json".toMediaType()

    @Volatile private var loaded = false
    @Volatile private var cached: String? = null

    private val prefs get() = Online.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 저장된 사용자 API 키. 없으면 null. */
    fun key(): String? {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    cached = prefs.getString(P_KEY, null)?.let { open(it) }
                    loaded = true
                }
            }
        }
        return cached
    }

    fun hasKey() = key() != null

    /** 설치마다 하나. 다시 로그인하면 게시판이 같은 앱의 예전 키를 지운다. */
    fun clientId(): String = prefs.getString(P_CLIENT, null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString(P_CLIENT, it).apply()
    }

    private fun save(key: String) {
        val sealed = seal(key)
        synchronized(this) {
            cached = key
            loaded = true
        }
        // 키 저장소를 못 쓰는 기기면 이번 실행 동안만 기억한다(평문으로 남기지 않음).
        if (sealed != null) prefs.edit().putString(P_KEY, sealed).apply()
    }

    /** 앱에서 키를 지운다(게시판 쪽 폐기는 [revoke]). */
    fun clear() {
        synchronized(this) {
            cached = null
            loaded = true
        }
        prefs.edit().remove(P_KEY).apply()
    }

    /** 앱에서 키를 바로 지우고, 게시판에도 폐기를 알린다(뒤에서, 실패해도 그만). */
    fun signOut() {
        val k = key() ?: return
        val client = clientId()
        clear()
        Online.scope.launch {
            runCatching {
                val req = Request.Builder().url(Forum.BASE + "/user-api-key/revoke")
                    .header("Accept", "application/json")
                    .header("User-Api-Key", k)
                    .header("User-Api-Client-Id", client)
                    .post("{}".toRequestBody(jsonType))
                    .build()
                Online.http.newCall(req).execute().close()
            }
        }
    }

    // ---- 기기 코드 로그인 ----

    class Device(
        val deviceCode: String,
        /** 사용자가 Chrome에서 확인·입력할 코드(예: ABCD-EF23). */
        val userCode: String,
        /** Chrome으로 열 주소(이 요청이 미리 골라진 승인 화면). */
        val url: String,
        val expiresAt: Long,
        val intervalMs: Long,
        internal val nonce: String,
        internal val privateKey: PrivateKey,
    )

    sealed interface Poll {
        data object Pending : Poll
        data object Done : Poll
        data object Denied : Poll
        data object Expired : Poll
    }

    /** 게시판에 기기 코드를 요청한다. */
    suspend fun start(): Device = withContext(Dispatchers.IO) {
        // 예전 키가 남아 있으면(이미 폐기됐을 수 있음) 그 키를 붙인 요청이 거절되므로 먼저 지운다.
        clear()
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val pem = "-----BEGIN PUBLIC KEY-----\n" +
            Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP).chunked(64).joinToString("\n") +
            "\n-----END PUBLIC KEY-----\n"
        val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val body = buildJsonObject {
            put("nonce", nonce)
            put("scopes", "read")
            put("client_id", clientId())
            put("application_name", APP_NAME)
            put("public_key", pem)
        }
        val r = post("/user-api-key/device.json", body)
        val now = System.currentTimeMillis()
        Device(
            deviceCode = r.str("device_code") ?: throw java.io.IOException("no device_code"),
            userCode = r.str("user_code").orEmpty(),
            url = r.str("verification_uri_with_request") ?: r.str("verification_uri") ?: (Forum.BASE + "/user-api-key/activate"),
            expiresAt = now + ((r.str("expires_in")?.toLongOrNull() ?: 600L) * 1000),
            intervalMs = ((r.str("interval")?.toLongOrNull() ?: 5L).coerceAtLeast(3L)) * 1000,
            nonce = nonce,
            privateKey = pair.private,
        )
    }

    /** 승인됐는지 한 번 묻는다. 승인됐으면 키를 풀어 저장한다. */
    suspend fun poll(d: Device): Poll = withContext(Dispatchers.IO) {
        if (System.currentTimeMillis() > d.expiresAt) return@withContext Poll.Expired
        val r = post("/user-api-key/device/poll.json", buildJsonObject { put("device_code", d.deviceCode) })
        when (r.str("status")) {
            "authorized" -> {
                val payload = r.str("payload") ?: return@withContext Poll.Expired
                val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, d.privateKey) }
                val plain = String(cipher.doFinal(Base64.decode(payload, Base64.DEFAULT)), Charsets.UTF_8)
                val o = json.parseToJsonElement(plain).jsonObject
                // 다른 요청의 응답이 섞여 들어오지 않았는지.
                if (o.str("nonce") != d.nonce) throw java.io.IOException("nonce mismatch")
                val key = o.str("key") ?: throw java.io.IOException("no key")
                save(key)
                Poll.Done
            }
            "access_denied" -> Poll.Denied
            "expired_token" -> Poll.Expired
            else -> Poll.Pending
        }
    }

    private fun post(path: String, body: JsonObject): JsonObject {
        val req = Request.Builder().url(Forum.BASE + path)
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(jsonType))
            .build()
        Online.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw Forum.HttpError(r.code)
            return json.parseToJsonElement(r.body?.string().orEmpty()).jsonObject
        }
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

    // ---- 저장용 암호화(안드로이드 키 저장소의 AES-GCM) ----

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return g.generateKey()
    }

    private fun seal(text: String): String? = runCatching {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
        val out = c.iv + c.doFinal(text.toByteArray(Charsets.UTF_8))
        Base64.encodeToString(out, Base64.NO_WRAP)
    }.getOrNull()

    private fun open(sealed: String): String? = runCatching {
        val raw = Base64.decode(sealed, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, raw, 0, 12))
        String(c.doFinal(raw, 12, raw.size - 12), Charsets.UTF_8)
    }.getOrNull()
}
