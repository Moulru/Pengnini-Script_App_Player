package com.pengnini.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.first

/** 앱 잠금 상태. 프로세스가 새로 뜨면 항상 잠긴 상태에서 시작한다. */
object AppLock {
    /** 이번 실행에서 잠금을 통과했는지(잠금을 안 쓰면 바로 통과). */
    var passed by mutableStateOf(false)

    /** 잠금 화면을 거쳐야 하는지. 상태를 읽지 못하면 잠긴 것으로 본다. */
    suspend fun required(): Boolean =
        runCatching { Container.prefs.appLockEnabled.first() }.getOrDefault(true) &&
            runCatching { Container.lockStore.hasPattern() }.getOrDefault(true)
}
