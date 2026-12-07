package com.pengnini.app.data.secure

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * 암호화 저장소를 연다. 기기를 옮기거나 백업을 복원하면 암호 키가 없어 열리지 않는데,
 * 앱 시작 때 여는 저장소라 그대로 두면 앱이 아예 켜지지 않는다 → 못 읽는 파일을 버리고 새로 만든다.
 */
internal fun openSecurePrefs(context: Context, name: String): SharedPreferences {
    fun create() = EncryptedSharedPreferences.create(
        context,
        name,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )
    return try {
        create()
    } catch (e: Exception) {
        // 키가 없거나 맞지 않아 못 읽는 경우(보안·파일 해석 오류)만 버린다.
        // 키 저장소가 잠깐 바쁜 것 같은 일시 오류에 지우면 잠금 패턴까지 사라진다 → 한 번 더 열어 본다.
        if (e is java.security.GeneralSecurityException || e is java.io.IOException) {
            context.deleteSharedPreferences(name)
            create()
        } else {
            Thread.sleep(200)
            create()
        }
    }
}
