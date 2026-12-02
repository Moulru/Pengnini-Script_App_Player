package com.pengnini.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        VideoEntity::class, FolderEntity::class, VideoUserDataEntity::class,
        BookEntity::class, AudioWorkEntity::class, AudioTrackEntity::class, HitomiSavedEntity::class,
        VoiceFolderEntity::class,
    ],
    version = 9,
    exportSchema = false,
)
abstract class PengniniDatabase : RoomDatabase() {
    abstract fun videoDao(): VideoDao
    abstract fun folderDao(): FolderDao
    abstract fun userDataDao(): VideoUserDataDao
    abstract fun bookDao(): BookDao
    abstract fun audioDao(): AudioDao
    abstract fun voiceFolderDao(): VoiceFolderDao
    abstract fun hitomiSavedDao(): HitomiSavedDao
}

val MIGRATION_1_2: Migration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE videos ADD COLUMN lastPositionMs INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_2_3: Migration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Room이 엔티티에서 생성하는 스키마와 정확히 일치해야 함(스키마 해시 검증).
        // Kotlin 기본값은 SQL DEFAULT가 아니므로 DEFAULT 절을 넣지 않는다.
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `video_user_data` (" +
                "`uri` TEXT NOT NULL, " +
                "`rating` INTEGER NOT NULL, " +
                "`favorite` INTEGER NOT NULL, " +
                "`tags` TEXT NOT NULL, " +
                "`lastPositionMs` INTEGER NOT NULL, " +
                "PRIMARY KEY(`uri`))",
        )
        // 기존 videos의 사용자 데이터를 새 테이블로 시드(업그레이드 시 1회 보존 이전)
        db.execSQL(
            "INSERT OR IGNORE INTO video_user_data (uri, rating, favorite, tags, lastPositionMs) " +
                "SELECT uri, rating, favorite, tags, lastPositionMs FROM videos",
        )
    }
}

val MIGRATION_3_4: Migration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // 표시이름 override 컬럼 추가(nullable TEXT — Room의 String? 스키마와 일치, DEFAULT 없음)
        db.execSQL("ALTER TABLE videos ADD COLUMN customTitle TEXT")
        db.execSQL("ALTER TABLE video_user_data ADD COLUMN customTitle TEXT")
    }
}

val MIGRATION_4_5: Migration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // 수동 연결 스크립트를 user_data에도 보존(폴더 재등록 복원용). nullable TEXT, DEFAULT 없음.
        db.execSQL("ALTER TABLE video_user_data ADD COLUMN funscriptUri TEXT")
    }
}

val MIGRATION_6_7: Migration = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // 폴더 화면에 "언제 스캔했는지"를 보여주기 위한 컬럼. nullable INTEGER, DEFAULT 없음.
        db.execSQL("ALTER TABLE folders ADD COLUMN lastScannedAt INTEGER")
    }
}

val MIGRATION_5_6: Migration = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // 하위 폴더별 분류용 컬럼. 기존 행은 null로 남고 재스캔 시 채워진다
        // (null이면 bucketKey가 folderUri로 폴백하므로 지금까지와 동일하게 동작).
        // nullable TEXT — Room의 String? 스키마와 일치, DEFAULT 없음.
        db.execSQL("ALTER TABLE videos ADD COLUMN bucketUri TEXT")
        db.execSQL("ALTER TABLE videos ADD COLUMN bucketPath TEXT")
    }
}

val MIGRATION_7_8: Migration = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // 2.0: 만화·음성·온라인 저장 테이블 추가. 기존 테이블은 건드리지 않는다.
        // Room이 엔티티에서 만드는 스키마와 같아야 하므로 생성된 SQL을 그대로 옮긴다.
        MIGRATION_7_8_SQL.forEach { db.execSQL(it) }
    }
}

val MIGRATION_8_9: Migration = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // 음성 폴더 지정 + 트랙이 영상인지.
        db.execSQL("CREATE TABLE IF NOT EXISTS `voice_folders` (`identity` TEXT NOT NULL, `rootUri` TEXT NOT NULL, `path` TEXT NOT NULL, PRIMARY KEY(`identity`))")
        db.execSQL("ALTER TABLE audio_tracks ADD COLUMN isVideo INTEGER NOT NULL DEFAULT 0")
        // 쪽 수를 아는 압축 파일은 스캔 때 다시 열지 않는다 → 음성 압축 파일을 가려내려고 한 번 비운다.
        db.execSQL("UPDATE books SET pageCount = 0 WHERE kind = 1")
    }
}

/** Room 생성 코드(PengniniDatabase_Impl.createAllTables)에서 옮겨 온 v8 신규 테이블 SQL. */
private val MIGRATION_7_8_SQL = listOf(
    "CREATE TABLE IF NOT EXISTS `books` (`uri` TEXT NOT NULL, `folderUri` TEXT NOT NULL, `title` TEXT NOT NULL, `kind` INTEGER NOT NULL, `pageCount` INTEGER NOT NULL, `sizeBytes` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, `path` TEXT NOT NULL, `coverUri` TEXT, PRIMARY KEY(`uri`))",
    "CREATE INDEX IF NOT EXISTS `index_books_folderUri` ON `books` (`folderUri`)",
    "CREATE TABLE IF NOT EXISTS `audio_works` (`uri` TEXT NOT NULL, `folderUri` TEXT NOT NULL, `title` TEXT NOT NULL, `rjCode` TEXT, `trackCount` INTEGER NOT NULL, `scriptCount` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, `path` TEXT NOT NULL, `coverUri` TEXT, `coverKind` INTEGER NOT NULL, PRIMARY KEY(`uri`))",
    "CREATE INDEX IF NOT EXISTS `index_audio_works_folderUri` ON `audio_works` (`folderUri`)",
    "CREATE TABLE IF NOT EXISTS `audio_tracks` (`uri` TEXT NOT NULL, `workUri` TEXT NOT NULL, `folderUri` TEXT NOT NULL, `title` TEXT NOT NULL, `section` TEXT NOT NULL, `position` INTEGER NOT NULL, `sizeBytes` INTEGER NOT NULL, `funscriptUri` TEXT, `transcriptUri` TEXT, PRIMARY KEY(`uri`))",
    "CREATE INDEX IF NOT EXISTS `index_audio_tracks_workUri` ON `audio_tracks` (`workUri`)",
    "CREATE INDEX IF NOT EXISTS `index_audio_tracks_folderUri` ON `audio_tracks` (`folderUri`)",
    "CREATE TABLE IF NOT EXISTS `hitomi_saved` (`id` INTEGER NOT NULL, `json` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))",
)
