package com.pengnini.app.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.pengnini.app.data.media.RandomAccessSource
import com.pengnini.app.data.smb.SmbManager
import java.io.EOFException
import java.io.IOException

/** 압축 파일 안의 트랙([com.pengnini.app.data.media.ZipUri])을 풀지 않고 재생한다. */
@UnstableApi
class ZipDataSource(private val context: Context, private val smb: SmbManager) : BaseDataSource(false) {
    private var source: RandomAccessSource? = null
    private var uri: Uri? = null
    private var position = 0L
    private var remaining = 0L
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        uri = dataSpec.uri
        val src = try {
            RandomAccessSource.open(context, smb, dataSpec.uri.toString())
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e)
        }
        source = src
        position = dataSpec.position
        remaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else src.size - position
        if (remaining < 0) throw EOFException()
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val src = source ?: throw IllegalStateException("not opened")
        val n = try {
            src.readAt(position, buffer, offset, minOf(length.toLong(), remaining).toInt())
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException(e)
        }
        if (n <= 0) return C.RESULT_END_OF_INPUT
        position += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        runCatching { source?.close() }
        source = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }
}
