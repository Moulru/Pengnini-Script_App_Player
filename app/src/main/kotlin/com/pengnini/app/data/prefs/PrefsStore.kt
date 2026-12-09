package com.pengnini.app.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pengnini.app.data.library.LibraryViewMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore("pengnini_prefs")

class PrefsStore(context: Context) {
    private val ds = context.dataStore

    /** 다른 설정이 바뀔 때 같은 값이 다시 흘러나오지 않게 한다(받는 쪽이 '바뀜'으로 오해한다). */
    private fun <T> pref(read: (Preferences) -> T): Flow<T> = ds.data.map { read(it) }.distinctUntilChanged()

    val viewMode: Flow<LibraryViewMode> = pref {
        if (it[KEY_VIEW_MODE] == "list") LibraryViewMode.LIST else LibraryViewMode.GRID
    }
    val sortMode: Flow<String> = pref { it[KEY_SORT_MODE] ?: "added_desc" }

    // Playback
    val loopEnabled: Flow<Boolean> = pref { it[KEY_LOOP] ?: false }
    val keepScreenOn: Flow<Boolean> = pref { it[KEY_KEEP_SCREEN_ON] ?: true }
    val backgroundPlayback: Flow<Boolean> = pref { it[KEY_BACKGROUND] ?: false }
    val playbackSpeedX10: Flow<Int> = pref { it[KEY_PLAYBACK_SPEED_X10] ?: 10 }
    val playbackAspect: Flow<String> = pref { it[KEY_PLAYBACK_ASPECT] ?: "fit" }
    val alwaysStartFromBeginning: Flow<Boolean> = pref { it[KEY_ALWAYS_FROM_START] ?: false }

    // System
    val hwAccel: Flow<Boolean> = pref { it[KEY_HW_ACCEL] ?: true }
    val language: Flow<String> = pref { it[KEY_LANGUAGE] ?: "system" }

    // Subtitle
    val subtitleAuto: Flow<Boolean> = pref { it[KEY_SUBTITLE_AUTO] ?: true }
    val subtitleSize: Flow<String> = pref { it[KEY_SUBTITLE_SIZE] ?: "medium" }

    // Gesture
    val gestureSeekSec: Flow<Int> = pref { it[KEY_GESTURE_SEEK] ?: 10 }
    val gestureBrightness: Flow<Boolean> = pref { it[KEY_GESTURE_BRIGHTNESS] ?: true }
    val gestureVolume: Flow<Boolean> = pref { it[KEY_GESTURE_VOLUME] ?: true }
    val gestureZoom: Flow<Boolean> = pref { it[KEY_GESTURE_ZOOM] ?: true }

    // 기기 동기화
    val syncOffsetMs: Flow<Int> = pref { it[KEY_SYNC_OFFSET] ?: 0 }
    val strokeMin: Flow<Int> = pref { it[KEY_STROKE_MIN] ?: 0 }
    val strokeMax: Flow<Int> = pref { it[KEY_STROKE_MAX] ?: 100 }

    // Script
    val scriptAutoMatch: Flow<Boolean> = pref { it[KEY_SCRIPT_AUTO] ?: true }
    val scriptMultiExt: Flow<Boolean> = pref { it[KEY_SCRIPT_MULTI_EXT] ?: false }
    val scriptInvert: Flow<Boolean> = pref { it[KEY_SCRIPT_INVERT] ?: false }
    val defaultScriptEnabled: Flow<Boolean> = pref { it[KEY_DEFAULT_SCRIPT_ENABLED] ?: false }
    val defaultScriptCpm: Flow<Int> = pref { it[KEY_DEFAULT_SCRIPT_CPM] ?: 60 }

    // 실험실 — 기본 전부 꺼짐. 기기·환경에 따라 결과가 갈리는 기능만 둔다.
    val labSharpen: Flow<Boolean> = pref { it[KEY_LAB_SHARPEN] ?: false }
    val labSharpenStrength: Flow<String> = pref { it[KEY_LAB_SHARPEN_STRENGTH] ?: "medium" }
    val labSharpenShader: Flow<String> = pref { it[KEY_LAB_SHARPEN_SHADER] ?: "cas" }
    val labScriptHeatmap: Flow<Boolean> = pref { it[KEY_LAB_SCRIPT_HEATMAP] ?: false }
    /** 스크립트 없는 음성의 동기화 방식: off / audio(소리에 맞추기) / default(기본 스크립트). */
    val labVoiceSync: Flow<String> = pref { it[KEY_LAB_VOICE_SYNC] ?: "off" }
    /** 소리에 맞출 때의 기본 속도 0(천천히)..100(빠르게). */
    val labVoiceSyncSpeed: Flow<Int> = pref { it[KEY_LAB_VOICE_SYNC_SPEED] ?: 40 }

    // 2.0 — 미니 플레이어·기기 자동 연결·만화·음성
    /** 앱을 열 때(로비) 기기 연결을 미리 확인하고 시간 동기화까지 해 둔다. */
    val handyAutoConnect: Flow<Boolean> = pref { it[KEY_HANDY_AUTO_CONNECT] ?: true }
    /** 플레이어에서 뒤로가기 = 미니 플레이어로 내리기(끄면 재생 종료). */
    val miniOnBack: Flow<Boolean> = pref { it[KEY_MINI_ON_BACK] ?: true }
    /** 영상 재생 중 홈으로 나가면 작은 창으로 계속 보기. */
    val pipAuto: Flow<Boolean> = pref { it[KEY_PIP_AUTO] ?: true }
    /** 앱 화면 방향: landscape(가로, 기본) / portrait(세로). 기기 자동 회전과 상관없이 고정한다. */
    val orientation: Flow<String> = pref { it[KEY_ORIENTATION] ?: "landscape" }

    // 2.2 — 실험실: 온라인 영상(게시판에서 스크립트·영상 받기)
    val labForum: Flow<Boolean> = pref { it[KEY_LAB_FORUM] ?: false }
    val labBypass: Flow<Boolean> = pref { it[KEY_LAB_BYPASS] ?: false }
    /** 받을 폴더(SAF 트리 URI). 비어 있으면 처음 받을 때 묻는다. */
    val forumFolder: Flow<String> = pref { it[KEY_FORUM_FOLDER] ?: "" }
    val forumSort: Flow<String> = pref { it[KEY_FORUM_SORT] ?: "latest" }
    /** 포함·제외 태그. 줄바꿈으로 구분. */
    val forumInclude: Flow<List<String>> = pref { it[KEY_FORUM_INCLUDE].orEmpty().split('\n').filter { s -> s.isNotBlank() } }
    val forumExclude: Flow<List<String>> = pref { it[KEY_FORUM_EXCLUDE].orEmpty().split('\n').filter { s -> s.isNotBlank() } }
    /** 만화 보기 방식: ltr(왼→오) / rtl(오→왼, 일본 만화) / vertical(세로 스크롤). */
    val readerMode: Flow<String> = pref { it[KEY_READER_MODE] ?: "ltr" }
    val readerVolumeKeys: Flow<Boolean> = pref { it[KEY_READER_VOLUME_KEYS] ?: true }
    val comicOnline: Flow<Boolean> = pref { it[KEY_COMIC_ONLINE] ?: true }
    val hitomiLanguage: Flow<String> = pref { it[KEY_HITOMI_LANGUAGE] ?: "korean" }
    /** 온라인 만화에서 숨길 필터 / 즐겨찾는 필터(검색어). 넣은 순서를 지키려고 줄바꿈으로 이어 저장한다. */
    val hiddenFilters: Flow<List<String>> = pref { it[KEY_HIDDEN_FILTERS].toLines() }
    val favoriteFilters: Flow<List<String>> = pref { it[KEY_FAVORITE_FILTERS].toLines() }
    val comicSort: Flow<String> = pref { it[KEY_COMIC_SORT] ?: "added_desc" }
    val voiceSort: Flow<String> = pref { it[KEY_VOICE_SORT] ?: "added_desc" }
    /** 음성은 화면을 꺼도 계속 듣는 경우가 대부분이라 기본 켜짐(영상은 [backgroundPlayback]). */
    val audioBackground: Flow<Boolean> = pref { it[KEY_AUDIO_BACKGROUND] ?: true }

    // Security
    val appLockEnabled: Flow<Boolean> = pref { it[KEY_APP_LOCK_ENABLED] ?: false }
    /** 패턴 판정 로직(중간점 자동 포함) 변경에 따른 기존 패턴 1회 초기화 완료 여부. */
    val patternResetDone: Flow<Boolean> = pref { it[KEY_PATTERN_RESET_DONE] ?: false }

    // ───── Setters ─────

    suspend fun setViewMode(m: LibraryViewMode) {
        ds.edit { it[KEY_VIEW_MODE] = if (m == LibraryViewMode.GRID) "grid" else "list" }
    }
    suspend fun setSortMode(s: String) { ds.edit { it[KEY_SORT_MODE] = s } }

    suspend fun setLoop(v: Boolean) { ds.edit { it[KEY_LOOP] = v } }
    suspend fun setKeepScreenOn(v: Boolean) { ds.edit { it[KEY_KEEP_SCREEN_ON] = v } }
    suspend fun setBackground(v: Boolean) { ds.edit { it[KEY_BACKGROUND] = v } }
    suspend fun setPlaybackSpeedX10(v: Int) { ds.edit { it[KEY_PLAYBACK_SPEED_X10] = v.coerceIn(5, 20) } }
    suspend fun setPlaybackAspect(v: String) { ds.edit { it[KEY_PLAYBACK_ASPECT] = v } }
    suspend fun setAlwaysStartFromBeginning(v: Boolean) { ds.edit { it[KEY_ALWAYS_FROM_START] = v } }

    suspend fun setHwAccel(v: Boolean) { ds.edit { it[KEY_HW_ACCEL] = v } }
    suspend fun setLanguage(v: String) { ds.edit { it[KEY_LANGUAGE] = v } }

    suspend fun setSubtitleAuto(v: Boolean) { ds.edit { it[KEY_SUBTITLE_AUTO] = v } }
    suspend fun setSubtitleSize(v: String) { ds.edit { it[KEY_SUBTITLE_SIZE] = v } }

    suspend fun setGestureSeekSec(s: Int) { ds.edit { it[KEY_GESTURE_SEEK] = s } }
    suspend fun setGestureBrightness(v: Boolean) { ds.edit { it[KEY_GESTURE_BRIGHTNESS] = v } }
    suspend fun setGestureVolume(v: Boolean) { ds.edit { it[KEY_GESTURE_VOLUME] = v } }
    suspend fun setGestureZoom(v: Boolean) { ds.edit { it[KEY_GESTURE_ZOOM] = v } }

    suspend fun setSyncOffsetMs(ms: Int) { ds.edit { it[KEY_SYNC_OFFSET] = ms.coerceIn(-200, 200) } }
    suspend fun setStrokeRange(min: Int, max: Int) {
        ds.edit {
            val lo = min.coerceIn(0, 100)
            val hi = max.coerceIn(lo, 100)
            it[KEY_STROKE_MIN] = lo
            it[KEY_STROKE_MAX] = hi
        }
    }

    suspend fun setScriptAutoMatch(v: Boolean) { ds.edit { it[KEY_SCRIPT_AUTO] = v } }
    suspend fun setScriptMultiExt(v: Boolean) { ds.edit { it[KEY_SCRIPT_MULTI_EXT] = v } }
    suspend fun setScriptInvert(v: Boolean) { ds.edit { it[KEY_SCRIPT_INVERT] = v } }
    suspend fun setDefaultScriptEnabled(v: Boolean) { ds.edit { it[KEY_DEFAULT_SCRIPT_ENABLED] = v } }
    suspend fun setDefaultScriptCpm(v: Int) { ds.edit { it[KEY_DEFAULT_SCRIPT_CPM] = v.coerceIn(30, 200) } }

    suspend fun setLabSharpen(v: Boolean) { ds.edit { it[KEY_LAB_SHARPEN] = v } }
    suspend fun setLabSharpenStrength(v: String) { ds.edit { it[KEY_LAB_SHARPEN_STRENGTH] = v } }
    suspend fun setLabSharpenShader(v: String) { ds.edit { it[KEY_LAB_SHARPEN_SHADER] = v } }
    suspend fun setLabScriptHeatmap(v: Boolean) { ds.edit { it[KEY_LAB_SCRIPT_HEATMAP] = v } }
    suspend fun setLabVoiceSync(v: String) { ds.edit { it[KEY_LAB_VOICE_SYNC] = v } }
    suspend fun setLabVoiceSyncSpeed(v: Int) { ds.edit { it[KEY_LAB_VOICE_SYNC_SPEED] = v.coerceIn(0, 100) } }

    suspend fun setHandyAutoConnect(v: Boolean) { ds.edit { it[KEY_HANDY_AUTO_CONNECT] = v } }
    suspend fun setMiniOnBack(v: Boolean) { ds.edit { it[KEY_MINI_ON_BACK] = v } }
    suspend fun setPipAuto(v: Boolean) { ds.edit { it[KEY_PIP_AUTO] = v } }
    suspend fun setOrientation(v: String) { ds.edit { it[KEY_ORIENTATION] = v } }
    suspend fun setLabForum(v: Boolean) { ds.edit { it[KEY_LAB_FORUM] = v } }
    suspend fun setLabBypass(v: Boolean) { ds.edit { it[KEY_LAB_BYPASS] = v } }
    suspend fun setForumFolder(v: String) { ds.edit { it[KEY_FORUM_FOLDER] = v } }
    suspend fun setForumSort(v: String) { ds.edit { it[KEY_FORUM_SORT] = v } }
    suspend fun setForumTags(include: List<String>, exclude: List<String>) {
        ds.edit {
            it[KEY_FORUM_INCLUDE] = include.joinToString("\n")
            it[KEY_FORUM_EXCLUDE] = exclude.joinToString("\n")
        }
    }
    suspend fun setReaderMode(v: String) { ds.edit { it[KEY_READER_MODE] = v } }
    suspend fun setReaderVolumeKeys(v: Boolean) { ds.edit { it[KEY_READER_VOLUME_KEYS] = v } }
    suspend fun setComicOnline(v: Boolean) { ds.edit { it[KEY_COMIC_ONLINE] = v } }
    suspend fun setHitomiLanguage(v: String) { ds.edit { it[KEY_HITOMI_LANGUAGE] = v } }
    suspend fun setHiddenFilter(filter: String, on: Boolean) = toggleLine(KEY_HIDDEN_FILTERS, filter, on)
    suspend fun setFavoriteFilter(query: String, on: Boolean) = toggleLine(KEY_FAVORITE_FILTERS, query, on)

    private fun String?.toLines(): List<String> = orEmpty().split('\n').filter { it.isNotBlank() }

    private suspend fun toggleLine(key: Preferences.Key<String>, value: String, on: Boolean) {
        if (value.isBlank()) return
        ds.edit { p ->
            val rest = p[key].toLines() - value
            p[key] = (if (on) rest + value else rest).joinToString("\n")
        }
    }

    suspend fun setComicSort(v: String) { ds.edit { it[KEY_COMIC_SORT] = v } }
    suspend fun setVoiceSort(v: String) { ds.edit { it[KEY_VOICE_SORT] = v } }
    suspend fun setAudioBackground(v: Boolean) { ds.edit { it[KEY_AUDIO_BACKGROUND] = v } }

    suspend fun setAppLockEnabled(v: Boolean) { ds.edit { it[KEY_APP_LOCK_ENABLED] = v } }
    suspend fun setPatternResetDone(v: Boolean) { ds.edit { it[KEY_PATTERN_RESET_DONE] = v } }

    private companion object {
        val KEY_VIEW_MODE = stringPreferencesKey("view_mode")
        val KEY_SORT_MODE = stringPreferencesKey("sort_mode")
        val KEY_LOOP = booleanPreferencesKey("loop")
        val KEY_KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val KEY_BACKGROUND = booleanPreferencesKey("background_playback")
        val KEY_PLAYBACK_SPEED_X10 = intPreferencesKey("playback_speed_x10")
        val KEY_PLAYBACK_ASPECT = stringPreferencesKey("playback_aspect")
        val KEY_ALWAYS_FROM_START = booleanPreferencesKey("always_start_from_beginning")
        val KEY_HW_ACCEL = booleanPreferencesKey("hw_accel")
        val KEY_LANGUAGE = stringPreferencesKey("language")
        val KEY_SUBTITLE_AUTO = booleanPreferencesKey("subtitle_auto")
        val KEY_SUBTITLE_SIZE = stringPreferencesKey("subtitle_size")
        val KEY_GESTURE_SEEK = intPreferencesKey("gesture_seek")
        val KEY_GESTURE_BRIGHTNESS = booleanPreferencesKey("gesture_brightness")
        val KEY_GESTURE_VOLUME = booleanPreferencesKey("gesture_volume")
        val KEY_GESTURE_ZOOM = booleanPreferencesKey("gesture_zoom")
        val KEY_SYNC_OFFSET = intPreferencesKey("sync_offset_ms")
        val KEY_STROKE_MIN = intPreferencesKey("stroke_min")
        val KEY_STROKE_MAX = intPreferencesKey("stroke_max")
        val KEY_SCRIPT_AUTO = booleanPreferencesKey("script_auto_match")
        val KEY_SCRIPT_MULTI_EXT = booleanPreferencesKey("script_multi_ext")
        val KEY_SCRIPT_INVERT = booleanPreferencesKey("script_invert")
        val KEY_DEFAULT_SCRIPT_ENABLED = booleanPreferencesKey("default_script_enabled")
        val KEY_DEFAULT_SCRIPT_CPM = intPreferencesKey("default_script_cpm")
        val KEY_LAB_SHARPEN = booleanPreferencesKey("lab_sharpen")
        val KEY_LAB_SHARPEN_STRENGTH = stringPreferencesKey("lab_sharpen_strength")
        val KEY_LAB_SHARPEN_SHADER = stringPreferencesKey("lab_sharpen_shader")
        val KEY_HANDY_AUTO_CONNECT = booleanPreferencesKey("handy_auto_connect")
        val KEY_MINI_ON_BACK = booleanPreferencesKey("mini_on_back")
        val KEY_PIP_AUTO = booleanPreferencesKey("pip_auto")
        val KEY_ORIENTATION = stringPreferencesKey("orientation")
        val KEY_LAB_FORUM = booleanPreferencesKey("lab_forum")
        val KEY_LAB_BYPASS = booleanPreferencesKey("lab_bypass")
        val KEY_FORUM_FOLDER = stringPreferencesKey("forum_folder")
        val KEY_FORUM_SORT = stringPreferencesKey("forum_sort")
        val KEY_FORUM_INCLUDE = stringPreferencesKey("forum_include")
        val KEY_FORUM_EXCLUDE = stringPreferencesKey("forum_exclude")
        val KEY_READER_MODE = stringPreferencesKey("reader_mode")
        val KEY_READER_VOLUME_KEYS = booleanPreferencesKey("reader_volume_keys")
        val KEY_COMIC_ONLINE = booleanPreferencesKey("comic_online")
        val KEY_HITOMI_LANGUAGE = stringPreferencesKey("hitomi_language")
        val KEY_HIDDEN_FILTERS = stringPreferencesKey("comic_hidden_filters")
        val KEY_FAVORITE_FILTERS = stringPreferencesKey("comic_favorite_filters")
        val KEY_COMIC_SORT = stringPreferencesKey("comic_sort")
        val KEY_VOICE_SORT = stringPreferencesKey("voice_sort")
        val KEY_AUDIO_BACKGROUND = booleanPreferencesKey("audio_background")
        val KEY_LAB_SCRIPT_HEATMAP = booleanPreferencesKey("lab_script_heatmap")
        val KEY_LAB_VOICE_SYNC = stringPreferencesKey("lab_voice_sync")
        val KEY_LAB_VOICE_SYNC_SPEED = intPreferencesKey("lab_voice_sync_speed")
        val KEY_APP_LOCK_ENABLED = booleanPreferencesKey("app_lock_enabled")
        val KEY_PATTERN_RESET_DONE = booleanPreferencesKey("pattern_reset_done_intermediate")
    }
}
