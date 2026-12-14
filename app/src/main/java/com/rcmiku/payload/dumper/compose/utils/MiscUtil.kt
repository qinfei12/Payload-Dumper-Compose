package com.rcmiku.payload.dumper.compose.utils

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import com.google.protobuf.ByteString
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.BufferedInputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.io.ByteArrayInputStream
import java.io.File

object MiscUtil {

    fun String.isValidUrl(): Boolean {
        return this.toHttpUrlOrNull() != null
    }

    fun ByteString.toHexString(): String {
        return joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    fun ByteArray.toLong(): Long {
        var result = 0L
        for (i in this.indices) {
            result = result shl 8
            result = result or (this[i].toLong() and 0xFF)
        }
        return result
    }

    fun ByteArray.toInt(): Int {
        return this.toLong().toInt()
    }

    fun ByteArray.toBufferedInputStream(): BufferedInputStream {
        val byteArrayInputStream = ByteArrayInputStream(this)
        return BufferedInputStream(byteArrayInputStream)
    }

    fun Long.sizeIn(): String {
        return when {
            this < 1000 -> "%d B".format(this)
            this < 1000 * 1000 -> "%d KB".format(this / 1024)
            this < 1000 * 1000 * 1000 -> "%d MB".format(this / (1024 * 1024))
            else -> "%.2f GB".format(this / (1024.0 * 1024 * 1024))
        }
    }

    fun String.isReadable(): Boolean {
        val file = File(this)
        return file.exists() && file.canRead()
    }

    fun isManageExternalStoragePermissionGranted(): Boolean {
        return Environment.isExternalStorageManager()
    }

    fun <T> getItemShape(
        prevItem: T?,
        nextItem: T?,
        corner: Dp,
        subCorner: Dp
    ): Shape {
        return when {
            prevItem != null && nextItem != null -> RoundedCornerShape(subCorner)
            prevItem == null && nextItem == null -> RoundedCornerShape(corner)
            prevItem == null -> RoundedCornerShape(
                topStart = corner, topEnd = corner,
                bottomStart = subCorner, bottomEnd = subCorner
            )

            else -> RoundedCornerShape(
                topStart = subCorner, topEnd = subCorner,
                bottomStart = corner, bottomEnd = corner
            )
        }
    }

    /**
     * 把 SAF 返回的 Uri 转成可直接给 RandomAccessFile 用的真实文件路径。
     *
     * 依次尝试：
     * 1. `file://` Uri
     * 2. DownloadProvider / MediaProvider 的 `raw:<绝对路径>`
     * 3. `primary:` / `home:`（内部存储）
     * 4. `1234-ABCD:`（SD 卡、U 盘）
     * 5. 打开 fd，用 /proc/self/fd/<n> 的 canonicalPath 解析真实路径
     *
     * 返回 null 表示拿不到路径（如 `msf:`、`msd:`、厂商自有 provider），
     * 这种情况请直接用 ContentResolver + openFileDescriptor 读取。
     */
    fun getRealPathFromUri(context: Context, uri: Uri): String? {
        if (uri.scheme == "file") {
            return uri.path?.takeIf { it.isReadable() }
        }

        val docId = when {
            DocumentsContract.isDocumentUri(context, uri) ->
                DocumentsContract.getDocumentId(uri)

            DocumentsContract.isTreeUri(uri) ->
                DocumentsContract.getTreeDocumentId(uri)

            else -> null
        }

        if (!docId.isNullOrEmpty()) {
            // DownloadProvider: raw:/storage/emulated/0/Download/xxx.zip
            if (docId.startsWith("raw:")) {
                val rawPath = docId.removePrefix("raw:")
                if (rawPath.isReadable()) return rawPath
            }

            val separator = docId.indexOf(':')
            if (separator > 0) {
                val volumeId = docId.substring(0, separator)
                val relativePath = docId.substring(separator + 1)
                if (relativePath.isNotEmpty()) {
                    val basePath = when {
                        volumeId.equals("primary", true) -> externalStoragePath()
                        volumeId.equals("home", true) -> externalStoragePath()
                        else -> getStorageVolumePath(context, volumeId)
                    }
                    if (basePath != null) {
                        val fullPath = "$basePath/$relativePath"
                        if (fullPath.isReadable()) return fullPath
                    }
                }
            }
        }

        return getPathFromFileDescriptor(context, uri)
    }

    private fun externalStoragePath(): String =
        Environment.getExternalStorageDirectory().absolutePath

    private fun getStorageVolumePath(context: Context, volumeId: String): String? {
        val storageManager =
            context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager ?: return null
        return storageManager.storageVolumes.firstOrNull { volume ->
            volume.uuid?.equals(volumeId, ignoreCase = true) == true ||
                    volume.directory?.name?.equals(volumeId, ignoreCase = true) == true
        }?.directory?.absolutePath
    }

    /** 用 readlink 解析 /proc/self/fd/<n>；拿不到真实路径就返回 null，由调用方改用 Uri 读取。 */
    private fun getPathFromFileDescriptor(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                // 注意：Android 上 File.canonicalPath 可能只把 /proc/self 解析成 /proc/<pid>，
                // 得到 /proc/19004/fd/151 这种进程内路径；这里直接 readlink 拿真实文件。
                val target = runCatching {
                    Files.readSymbolicLink(Paths.get("/proc/self/fd/${pfd.fd}")).toString()
                }.getOrNull()

                target?.takeIf {
                    it.startsWith("/") &&
                        !it.startsWith("/proc/") &&
                        !it.endsWith(" (deleted)") &&
                        File(it).canRead()
                }
            }
        } catch (throwable: Throwable) {
            null
        }
    }
}