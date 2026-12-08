package com.pengnini.app.data.forum

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat

/**
 * 이 기기 영상 디코더가 다룰 수 있는 크기. 받기 전에 '이 기기에선 재생이 어려울 수 있음'을 알려 주는 데 쓴다
 * (8K VR처럼 기기 한계를 넘는 영상은 받아도 재생되지 않는다).
 */
object DeviceVideo {
    private val MIMES = listOf(
        MediaFormat.MIMETYPE_VIDEO_AVC,
        MediaFormat.MIMETYPE_VIDEO_HEVC,
        MediaFormat.MIMETYPE_VIDEO_VP9,
        "video/av01",
    )

    private val caps: List<MediaCodecInfo.VideoCapabilities> by lazy {
        runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { !it.isEncoder }
                .flatMap { info ->
                    info.supportedTypes.filter { t -> MIMES.any { it.equals(t, ignoreCase = true) } }
                        .mapNotNull { t -> runCatching { info.getCapabilitiesForType(t).videoCapabilities }.getOrNull() }
                }
        }.getOrDefault(emptyList())
    }

    /** 세로 [height]줄(16:9로 본 가로 크기) 영상을 어떤 디코더도 못 다루면 true. 모르면 false. */
    fun tooBig(height: Int): Boolean {
        if (height <= 2160 || caps.isEmpty()) return false
        val h = (height + 15) / 16 * 16
        val w = (height * 16 / 9 + 15) / 16 * 16
        return caps.none { c -> runCatching { c.isSizeSupported(w, h) }.getOrDefault(false) }
    }
}
