package com.pengnini.app.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import com.pengnini.app.data.media.ZipUri
import com.pengnini.app.data.smb.SmbDataSource
import com.pengnini.app.data.smb.SmbManager

/**
 * 주소 형식에 따라 압축 파일 안 / SMB / 기본(content·file) 데이터 소스로 나눠 보낸다.
 * 음성 작품처럼 한 재생목록에 로컬·네트워크가 섞여도 플레이어 하나로 이어 재생할 수 있다.
 */
@UnstableApi
class RoutingDataSource(context: Context, smb: SmbManager) : DataSource {
    private val local: DataSource = DefaultDataSource(context, false)
    private val network: DataSource = SmbDataSource(smb)
    private val zip: DataSource = ZipDataSource(context, smb)
    private var active: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        local.addTransferListener(transferListener)
        network.addTransferListener(transferListener)
        zip.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri.toString()
        val target = when {
            ZipUri.isZip(uri) -> zip
            SmbManager.isSmb(uri) -> network
            else -> local
        }
        active = target
        return target.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        active?.read(buffer, offset, length) ?: throw IllegalStateException("not opened")

    override fun getUri(): Uri? = active?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

    override fun close() {
        try {
            active?.close()
        } finally {
            active = null
        }
    }

    class Factory(private val context: Context, private val smb: SmbManager) : DataSource.Factory {
        override fun createDataSource(): DataSource = RoutingDataSource(context, smb)
    }
}
