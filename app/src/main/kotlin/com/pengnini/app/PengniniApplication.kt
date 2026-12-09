package com.pengnini.app

import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.room.Room
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.pengnini.app.data.db.MIGRATION_1_2
import com.pengnini.app.data.db.MIGRATION_2_3
import com.pengnini.app.data.db.MIGRATION_3_4
import com.pengnini.app.data.db.MIGRATION_4_5
import com.pengnini.app.data.db.MIGRATION_5_6
import com.pengnini.app.data.db.MIGRATION_6_7
import com.pengnini.app.data.db.MIGRATION_7_8
import com.pengnini.app.data.db.MIGRATION_8_9
import com.pengnini.app.data.db.PengniniDatabase
import com.pengnini.app.data.handy.HandyLinkMonitor
import com.pengnini.app.data.handy.HandyRepository
import com.pengnini.app.data.media.ArchivePageFetcher
import com.pengnini.app.data.media.ArchivePageKeyer
import com.pengnini.app.data.media.CoverCache
import com.pengnini.app.data.media.CoverFetcher
import com.pengnini.app.data.media.CoverKeyer
import com.pengnini.app.data.media.SmbImageFetcher
import com.pengnini.app.data.media.SmbImageKeyer
import com.pengnini.app.data.media.AudioLevels
import com.pengnini.app.data.media.ThumbnailCache
import com.pengnini.app.data.media.ZipEntries
import com.pengnini.app.data.online.Online
import com.pengnini.app.playback.PlaybackController
import com.pengnini.app.data.library.LibraryRepository
import com.pengnini.app.data.library.MediaScanner
import com.pengnini.app.data.prefs.PrefsStore
import com.pengnini.app.data.secure.HandyKeyStore
import com.pengnini.app.data.secure.LockPatternStore
import com.pengnini.app.data.secure.SmbCredentialStore
import com.pengnini.app.data.smb.SmbManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.Locale

class PengniniApplication : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Container.init(this)
        Online.init(this)
        com.pengnini.app.data.forum.Downloads.init(this)
        // 실험실 접속 차단 우회 설정을 따라 켜고 끈다.
        CoroutineScope(Dispatchers.Default).launch {
            Container.prefs.labBypass.collect { Online.bypass(it) }
        }
        // 저장된 언어 설정을 비동기로 적용 (잠시 깜빡일 수 있지만 가벼움 우선)
        CoroutineScope(Dispatchers.Main).launch {
            val lang = runCatching { Container.prefs.language.first() }.getOrDefault("system")
            applyAppLocale(this@PengniniApplication, lang)
        }
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .crossfade(true)
            .components {
                add(CoverFetcher.Factory())
                add(CoverKeyer())
                add(ArchivePageFetcher.Factory())
                add(ArchivePageKeyer())
                add(SmbImageFetcher.Factory())
                add(SmbImageKeyer())
            }
            // 온라인 만화 이미지용(Referer·DNS 우회). 처음 네트워크 이미지를 부를 때 만들어진다.
            // 이미지는 Coil 디스크 캐시에 두므로 HTTP 캐시는 뺀다(이중 저장 방지).
            .okHttpClient { Online.http.newBuilder().cache(null).build() }
            .memoryCache {
                MemoryCache.Builder(this).maxSizePercent(0.25).build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizePercent(0.02)
                    .maximumMaxSizeBytes(512L * 1024 * 1024)
                    .build()
            }
            .build()
}

private const val LOCALE_PREFS = "pengnini_locale"
private const val LOCALE_KEY = "lang"

/**
 * 언어 설정 적용. "system"이면 OS 언어 따라가기, 그 외 "ko"/"en".
 * 안드로이드 13+는 시스템에 맡기고(바로 반영), 그 아래는 화면을 만들 때([withAppLocale]) 입힌다.
 * @return 화면을 다시 만들어야 반영되면 true.
 */
fun applyAppLocale(context: Context, lang: String): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val manager = context.getSystemService(LocaleManager::class.java)
        val locales = if (lang == "system") LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(lang)
        if (manager.applicationLocales != locales) manager.applicationLocales = locales
        return false
    }
    val sp = context.getSharedPreferences(LOCALE_PREFS, Context.MODE_PRIVATE)
    if (sp.getString(LOCALE_KEY, "system") == lang) return false
    sp.edit().putString(LOCALE_KEY, lang).apply()
    return true
}

/** 안드로이드 12 이하에서 고른 언어를 화면에 입힌다. */
fun withAppLocale(base: Context): Context {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
    val lang = base.getSharedPreferences(LOCALE_PREFS, Context.MODE_PRIVATE).getString(LOCALE_KEY, "system")
    if (lang == null || lang == "system") return base
    val config = Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }
    return base.createConfigurationContext(config)
}

object Container {
    private var initialized = false
    lateinit var db: PengniniDatabase private set
    lateinit var libraryRepo: LibraryRepository private set
    lateinit var handyRepo: HandyRepository private set
    lateinit var keyStore: HandyKeyStore private set
    lateinit var prefs: PrefsStore private set
    lateinit var lockStore: LockPatternStore private set
    lateinit var smbManager: SmbManager private set
    lateinit var playback: PlaybackController private set
    lateinit var handyLink: HandyLinkMonitor private set

    /** 라이브러리 초기화(재생·목록·캐시). 도중에 화면을 떠나도 끝까지 진행한다. 다 지웠으면 true. */
    suspend fun resetLibrary(context: Context): Boolean = withContext(NonCancellable) {
        withContext(Dispatchers.Main) { playback.close() }
        // 디스크 정리는 블로킹 IO라 메인 스레드에서 하지 않는다.
        withContext(Dispatchers.IO) {
            runCatching {
                libraryRepo.clearLibrary()
                val loader = coil.Coil.imageLoader(context)
                loader.memoryCache?.clear()
                loader.diskCache?.clear()
                ThumbnailCache.clearAll(context)
                CoverCache.clearAll(context)
                ZipEntries.clear(context)
                AudioLevels.clear(context)
            }.isSuccess
        }
    }

    fun init(app: Application) {
        if (initialized) return
        initialized = true
        db = Room.databaseBuilder(app, PengniniDatabase::class.java, "pengnini.db")
            .addMigrations(
                MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4,
                MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
                MIGRATION_8_9,
            )
            .fallbackToDestructiveMigration()
            .build()
        keyStore = HandyKeyStore(app)
        prefs = PrefsStore(app)
        lockStore = LockPatternStore(app)
        val smbCredentials = SmbCredentialStore(app)
        smbManager = SmbManager(smbCredentials)
        libraryRepo = LibraryRepository(
            db = db,
            folderDao = db.folderDao(),
            videoDao = db.videoDao(),
            userDataDao = db.userDataDao(),
            scanner = MediaScanner(app, smbManager),
            smbCredentials = smbCredentials,
            smb = smbManager,
            context = app,
        )
        handyRepo = HandyRepository(keyStore)
        playback = PlaybackController(app, libraryRepo, prefs, handyRepo, smbManager)
        handyLink = HandyLinkMonitor(CoroutineScope(SupervisorJob() + Dispatchers.Main), handyRepo)
    }
}
