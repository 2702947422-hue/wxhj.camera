package com.wxhj.camera.camera

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.Size
import com.wxhj.camera.R
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 读取本 App 拍过的照片。安卓 10 起，读自己存的照片不需要相册权限。 */
class PhotoStore(private val context: Context) {
    private val resolver = context.contentResolver

    /** 照片在系统相册里的文件夹。 */
    val folder: String = "Pictures/" + context.getString(R.string.app_name)

    data class Photo(val uri: Uri, val mimeType: String, val thumbnail: Bitmap?)

    /** 最近拍的一张，没有就返回 null。会读磁盘，不要在主线程调用。 */
    fun latest(): Photo? {
        val columns = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.MIME_TYPE,
        )
        val rows = resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            columns,
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
            arrayOf("$folder/"),
            "${MediaStore.MediaColumns.DATE_ADDED} DESC, ${MediaStore.MediaColumns._ID} DESC",
        )?.use { cursor ->
            buildList {
                // RAW + JPEG 会存成两个文件，所以最多看两条。
                while (size < 2 && cursor.moveToNext()) {
                    add(Row(cursor.getLong(0), cursor.getString(1).orEmpty(), cursor.getString(2).orEmpty()))
                }
            }
        }.orEmpty()

        val chosen = preferViewable(rows) ?: return null
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, chosen.id)
        return Photo(uri, chosen.mimeType, thumbnail(uri))
    }

    private fun thumbnail(uri: Uri): Bitmap? = try {
        resolver.loadThumbnail(uri, Size(160, 160), null)
    } catch (_: IOException) {
        // 有的手机解不开 RAW 的缩略图，照片本身没有问题。
        null
    }

    fun newName(): String = "IMG_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    /** 把做好的 JPEG 存进系统相册。会写磁盘，不要在主线程调用。 */
    fun save(jpeg: File) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, newName())
            put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            // 写完之前别的应用看不到，不会出现半张照片。
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("相册没有响应")
        try {
            val stream = resolver.openOutputStream(uri) ?: throw IOException("相册没有响应")
            stream.use { output -> jpeg.inputStream().use { it.copyTo(output) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /** 用系统相册打开照片。 */
    fun viewIntent(photo: Photo): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(photo.uri, photo.mimeType)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

    data class Row(val id: Long, val name: String, val mimeType: String)

    companion object {
        const val RAW_MIME_TYPE = "image/x-adobe-dng"

        /** 最新一张是 RAW 并且有同名的 JPEG 时，选 JPEG，因为很多相册打不开 RAW。 */
        fun preferViewable(newestFirst: List<Row>): Row? {
            val newest = newestFirst.firstOrNull() ?: return null
            if (newest.mimeType != RAW_MIME_TYPE) return newest
            val base = newest.name.substringBeforeLast('.')
            return newestFirst.firstOrNull { it.mimeType != RAW_MIME_TYPE && it.name.substringBeforeLast('.') == base }
                ?: newest
        }
    }
}
