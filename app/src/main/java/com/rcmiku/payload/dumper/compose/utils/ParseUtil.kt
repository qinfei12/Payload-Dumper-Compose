package com.rcmiku.payload.dumper.compose.utils

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.widget.Toast
import com.rcmiku.payload.dumper.compose.R
import com.rcmiku.payload.dumper.compose.model.Payload
import com.rcmiku.payload.dumper.compose.utils.AppContextUtil.context
import com.rcmiku.payload.dumper.compose.utils.MiscUtil.isReadable
import com.rcmiku.payload.dumper.compose.utils.MiscUtil.isValidUrl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

class ParseUtil {
    lateinit var payload: Payload

    /**
     * @param pathOrUrl 用于显示 / 保存 / URL 解析的字符串
     * @param uri 本地选取得到的 SAF Uri。非空时优先用 ContentResolver 读取，
     *            不再依赖 Uri → 文件路径的转换结果。
     */
    suspend fun parse(
        pathOrUrl: String,
        uri: Uri? = null,
        onSuccess: (Payload) -> Unit
    ) {
        when {
            uri != null -> {
                handleParsing(pathOrUrl, onSuccess) {
                    parseUri(uri)
                }
            }

            // 应用重启后从偏好设置里恢复的 content:// 路径
            pathOrUrl.startsWith("content://") -> {
                handleParsing(pathOrUrl, onSuccess) {
                    parseUri(Uri.parse(pathOrUrl))
                }
            }

            // 有的厂商选择器会直接返回 file://
            pathOrUrl.startsWith("file://") -> {
                val filePath = Uri.parse(pathOrUrl).path
                if (filePath.isNullOrEmpty() || !filePath.isReadable()) {
                    showToast(R.string.url_error_message)
                } else {
                    handleParsing(pathOrUrl, onSuccess) {
                        RandomAccessFileUtil.init(openFileSource(filePath))
                        val fileName = File(filePath).name
                        val payloadOffset = PayloadUtil.getPayloadOffset(
                            RandomAccessFileUtil.source,
                            fileName
                        )
                        PayloadUtil.initPayload(
                            fileName,
                            RandomAccessFileUtil.source,
                            payloadOffset
                        )
                    }
                }
            }

            pathOrUrl.isNotBlank() && pathOrUrl.isValidUrl() -> {
                handleParsing(pathOrUrl, onSuccess) {
                    HttpUtil.init(pathOrUrl)
                    val payloadOffset = PayloadUtil.getPayloadOffset(pathOrUrl)
                    PayloadUtil.initPayload(HttpUtil.getFileName(), HttpUtil, payloadOffset)
                }
            }

            // 旧版本可能把 /proc/<pid>/fd/<n> 存进了偏好设置；进程重启后它已失效
            pathOrUrl.startsWith("/proc/") -> showToast(R.string.url_error_message)

            pathOrUrl.isReadable() -> {
                handleParsing(pathOrUrl, onSuccess) {
                    val source = withContext(Dispatchers.IO) { openFileSource(pathOrUrl) }
                    RandomAccessFileUtil.init(source)
                    val fileName = File(pathOrUrl).name
                    val payloadOffset = PayloadUtil.getPayloadOffset(source, fileName)
                    PayloadUtil.initPayload(fileName, source, payloadOffset)
                }
            }

            else -> showToast(R.string.url_error_message)
        }
    }

    // 只读打开：只需解析/读取，用 "r" 才能在只读卷上工作
    private fun openFileSource(path: String): SeekableSource =
        RandomAccessFileSource(RandomAccessFile(path, "r"))

    /**
     * 通过 ContentResolver 打开所选文件，直接用 FileChannel 随机读。
     * 适用于 recent / 下载 / 文档等任何 provider 返回的 content:// Uri。
     */
    private suspend fun parseUri(uri: Uri): Payload {
        val fileName = getDisplayName(uri)
        val source = withContext(Dispatchers.IO) {
            val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                ?: throw IOException(context.getString(R.string.url_error_message))
            val stream = ParcelFileDescriptor.AutoCloseInputStream(pfd)
            ParcelFileSource(stream.channel, stream, pfd.statSize)
        }
        RandomAccessFileUtil.init(source)
        val payloadOffset = PayloadUtil.getPayloadOffset(source, fileName)
        return PayloadUtil.initPayload(fileName, source, payloadOffset)
    }

    private fun getDisplayName(uri: Uri): String {
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrEmpty()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "payload.zip"
    }

    private suspend fun handleParsing(
        pathOrUrl: String,
        onSuccess: (Payload) -> Unit,
        parseLogic: suspend () -> Payload
    ) {
        showToast(R.string.parse_message)

        kotlin.runCatching {
            parseLogic()
        }.onSuccess { parsedPayload ->
            onSuccess(parsedPayload)
            savePreference(pathOrUrl)
            showToast(R.string.parse_success_message)
        }.onFailure { exception ->
            showToast(exception.message ?: "Unknown error")
        }
    }

    private fun showToast(messageResId: Int) {
        Toast.makeText(context, context.getString(messageResId), Toast.LENGTH_SHORT).show()
    }

    private fun showToast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    private fun savePreference(pathOrUrl: String) {
        PreferencesUtil().perfSet("pathOrUrl", pathOrUrl)
    }

}
