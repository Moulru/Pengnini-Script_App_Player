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
    } catch (_: Exception) {
        context.deleteSharedPreferences(name)
        create()
    }
}
