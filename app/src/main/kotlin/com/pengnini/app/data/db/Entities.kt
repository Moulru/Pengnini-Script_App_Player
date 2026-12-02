package com.pengnini.app.data.db

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "videos")
data class VideoEntity(
    @PrimaryKey val uri: String,
    val folderUri: String,
    val title: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val addedAt: Long,
    val funscriptUri: String?,
    val subtitleUri: String?,
    val rating: Int = 0,
    val favorite: Boolean = false,
    val tags: String = "",
    val mimeType: String? = null,
    val lastPositionMs: Long = 0L,
    /** 사용자가 지정한 표시 이름. null이면 파일명 기반 title 사용. 파일 자체는 변경하지 않음. */
    val customTitle: String? = null,
    /**
     * 영상이 실제로 들어 있는 디렉토리 URI(SAF document URI 또는 SMB 폴더 URI).
     * folderUri(등록한 최상위 폴더)와 달리 하위 폴더까지 구분한다.
     * null = 이 컬럼이 생기기 전에 스캔된 행 — 재스캔하면 채워진다.
     */
    val bucketUri: String? = null,
    /** 등록한 폴더 기준 상대 경로(예: `여행/2024`). 루트 바로 아래면 빈 문자열. */
    val bucketPath: String? = null,
)

/** 라이브러리·플레이어에서 보여줄 제목. customTitle이 있으면 우선. */
val VideoEntity.displayTitle: String
    get() = customTitle?.takeIf { it.isNotBlank() } ?: title

/**
 * 폴더 분류 키. 하위 폴더별로 나뉜다.
 * 재스캔 전 구버전 행은 bucketUri가 없으므로 등록한 폴더를 그대로 쓴다.
 */
val VideoEntity.bucketKey: String
    get() = bucketUri ?: folderUri

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey val uri: String,
    val displayName: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    /** 마지막으로 스캔을 끝낸 시각. 한 번도 안 했으면 null. */
    val lastScannedAt: Long? = null,
)

/**
 * 사용자 메타데이터의 영속 저장소(uri PK). videos 테이블과 분리돼 있어
 * 폴더 제거→재등록·캐시 삭제에도 보존되며, 스캔 시 videos로 다시 복원된다.
 */
@Entity(tableName = "video_user_data")
data class VideoUserDataEntity(
    @PrimaryKey val uri: String,
    val rating: Int = 0,
    val favorite: Boolean = false,
    val tags: String = "",
    val lastPositionMs: Long = 0L,
    val customTitle: String? = null,
    /** 수동 연결한 스크립트 URI. 폴더 제거→재등록 시 복원용(자동 매칭은 스캔이 다시 채움). */
    val funscriptUri: String? = null,
)

/**
 * 만화 한 권. 이미지가 든 폴더(kind=DIR) 또는 zip/cbz 압축 파일(kind=ZIP).
 * 평점·즐겨찾기·태그·마지막 쪽은 video_user_data(uri 키)에 둔다 — 영상과 같은 저장소를 공유한다.
 */
@Entity(tableName = "books", indices = [Index("folderUri")])
data class BookEntity(
    @PrimaryKey val uri: String,
    val folderUri: String,
    val title: String,
    val kind: Int,
    /** 쪽 수. 압축 파일은 열어 보기 전까지 모르므로 0. */
    val pageCount: Int,
    val sizeBytes: Long,
    val addedAt: Long,
    /** 등록 폴더 기준 상대 경로(표시·검색용). */
    val path: String,
    /** 표지 소스. DIR이면 첫 이미지, ZIP이면 압축 파일 자체(첫 이미지를 꺼내 쓴다). */
    val coverUri: String?,
) {
    companion object {
        const val KIND_DIR = 0
        const val KIND_ZIP = 1
    }
}

/** 음성 작품 한 개(트랙 묶음). 보통 RJ 코드 폴더 하나. */
@Entity(tableName = "audio_works", indices = [Index("folderUri")])
data class AudioWorkEntity(
    @PrimaryKey val uri: String,
    val folderUri: String,
    val title: String,
    val rjCode: String?,
    val trackCount: Int,
    val scriptCount: Int,
    val addedAt: Long,
    val path: String,
    val coverUri: String?,
    /** [CoverKind] — 이미지 파일인지, 트랙에 내장된 앨범아트인지. */
    val coverKind: Int,
)

@Entity(tableName = "audio_tracks", indices = [Index("workUri"), Index("folderUri")])
data class AudioTrackEntity(
    @PrimaryKey val uri: String,
    val workUri: String,
    val folderUri: String,
    val title: String,
    /** 작품 폴더 기준 하위 폴더(mp3/, SE無し/ 등). 루트면 빈 문자열. */
    val section: String,
    /** 작품 안에서의 재생 순서. */
    val position: Int,
    val sizeBytes: Long,
    val funscriptUri: String?,
    /** 같은 이름의 .lrc/.srt/.vtt — 재생 중 대사를 띄운다. */
    val transcriptUri: String?,
    /** 음성 폴더로 지정한 곳의 영상 파일. 재생할 때 화면을 함께 보여준다. */
    val isVideo: Boolean = false,
)

/** 음성 폴더로 지정한 폴더(하위 포함). 안의 영상은 영상 탭 대신 음성 작품의 트랙이 된다. */
@Entity(tableName = "voice_folders")
data class VoiceFolderEntity(
    /** [com.pengnini.app.data.library.fileIdentity] — 어느 등록 폴더를 거쳐 스캔해도 같은 폴더로 알아본다. */
    @PrimaryKey val identity: String,
    val rootUri: String,
    /** 등록 폴더 기준 상대 경로. 등록 폴더 자체면 빈 문자열. */
    val path: String,
)

/** 온라인 만화에서 '저장'한 작품. 목록 카드에 필요한 요약만 JSON으로 들고 있다. */
@Entity(tableName = "hitomi_saved")
data class HitomiSavedEntity(
    @PrimaryKey val id: Int,
    val json: String,
    val addedAt: Long,
)

/** 표지 소스 종류. */
object CoverKind {
    const val IMAGE = 0
    const val ARCHIVE = 1
    const val AUDIO_EMBED = 2
}

/** 목록용: 만화 + 사용자 데이터(LEFT JOIN). */
data class BookItem(
    @Embedded val book: BookEntity,
    val rating: Int,
    val favorite: Boolean,
    val tags: String,
    val progress: Long,
    val customTitle: String?,
) {
    val displayTitle: String get() = customTitle?.takeIf { it.isNotBlank() } ?: book.title
}

/** 목록용: 음성 작품 + 사용자 데이터(LEFT JOIN). */
data class AudioWorkItem(
    @Embedded val work: AudioWorkEntity,
    val rating: Int,
    val favorite: Boolean,
    val tags: String,
    val progress: Long,
    val customTitle: String?,
) {
    val displayTitle: String get() = customTitle?.takeIf { it.isNotBlank() } ?: work.title
}
