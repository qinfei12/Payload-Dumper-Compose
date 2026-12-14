package com.rcmiku.payload.dumper.compose.utils

import com.rcmiku.payload.dumper.compose.utils.MiscUtil.toInt
import com.rcmiku.payload.dumper.compose.utils.MiscUtil.toLong
import java.io.Closeable
import java.io.EOFException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.Channels
import java.nio.channels.FileChannel

/**
 * 可随机读取的数据源。
 *
 * 解析层不再依赖“真实文件路径”：本地路径转成 [RandomAccessFileSource]，
 * SAF 返回的 content:// Uri 转成 [ParcelFileSource]。
 */
interface SeekableSource : Closeable {

    val length: Long

    val position: Long

    fun seek(position: Long)

    fun readFully(buffer: ByteArray)

    fun inputStream(): InputStream

    fun readLong(): Long {
        val bytes = ByteArray(8)
        readFully(bytes)
        return bytes.toLong()
    }

    fun readInt(): Int {
        val bytes = ByteArray(4)
        readFully(bytes)
        return bytes.toInt()
    }
}

/** 真实文件路径 */
class RandomAccessFileSource(private val raf: RandomAccessFile) : SeekableSource {

    override val length: Long
        get() = raf.length()

    override val position: Long
        get() = raf.filePointer

    override fun seek(position: Long) = raf.seek(position)

    override fun readFully(buffer: ByteArray) = raf.readFully(buffer)

    override fun inputStream(): InputStream = Channels.newInputStream(raf.channel)

    override fun close() = raf.close()
}

/**
 * SAF content:// Uri。
 *
 * 用 ContentResolver 打开 ParcelFileDescriptor，再拿 FileChannel 做随机读，
 * 不再关心 provider 返回的是 primary: / raw: / msf: / 数字 id。
 */
class ParcelFileSource(
    private val channel: FileChannel,
    private val owner: Closeable? = null,
    private val knownSize: Long = -1L
) : SeekableSource {

    override val length: Long
        get() = knownSize.takeIf { it >= 0L } ?: channel.size()

    override val position: Long
        get() = channel.position()

    override fun seek(position: Long) {
        channel.position(position)
    }

    override fun readFully(buffer: ByteArray) {
        val byteBuffer = ByteBuffer.wrap(buffer)
        while (byteBuffer.hasRemaining()) {
            if (channel.read(byteBuffer) < 0) {
                throw EOFException("Unexpected end of file")
            }
        }
    }

    override fun inputStream(): InputStream = Channels.newInputStream(channel)

    override fun close() {
        runCatching { channel.close() }
        runCatching { owner?.close() }
    }
}
