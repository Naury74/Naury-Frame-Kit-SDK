package com.naury.framekit.android.output

import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.naury.framekit.android.result.EditedMedia
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.core.validation.ValidationResult
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [OutputTarget.AppFile]에 저장된 결과를 호스트가 고른 위치로 옮긴다. FrameKit 내부용 API다.
 *
 * 편집기·처리기는 늘 앱 내부 결과 폴더에 먼저 쓰고 확인한 뒤 옮기므로, 실패해도 갤러리나 호스트 폴더에 덜 쓴 파일이 남지 않는다.
 */
public object OutputDelivery {

    /**
     * 저장을 시작하기 전에 [target]을 쓸 수 있는지 확인한다.
     *
     * @throws FrameKitException 이름·경로가 잘못됐거나 API 28 이하에서 `WRITE_EXTERNAL_STORAGE`를 선언하지 않았으면
     *   `INVALID_CONFIGURATION`, 선언했지만 허용되지 않았으면 `PERMISSION_DENIED`.
     */
    public fun check(store: AppFileOutputStore, target: OutputTarget) {
        val context = store.appContext
        if (target.validate() is ValidationResult.Invalid) throw FrameKitException(EditorErrorCode.INVALID_CONFIGURATION, "Invalid output target")
        if (target !is OutputTarget.Gallery || Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return
        if (!declares(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
            throw FrameKitException(EditorErrorCode.INVALID_CONFIGURATION, "WRITE_EXTERNAL_STORAGE is needed below API 29")
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            throw FrameKitException(EditorErrorCode.PERMISSION_DENIED, "Storage permission is not granted")
        }
    }

    /**
     * [outputs]를 [target]으로 옮기고, 옮긴 위치의 Uri를 담은 목록을 같은 순서로 돌려준다. 디스크를 쓰므로 IO 스레드에서 부른다.
     * [OutputTarget.AppFile]이거나 원본 그대로 보낸 결과([EditedMedia.isOriginal])는 그대로 둔다.
     *
     * 하나라도 실패하면 이번에 옮긴 것과 앱 내부 결과 파일을 모두 지운다.
     *
     * @throws FrameKitException [check]의 코드, 쓸 수 없으면 `OUTPUT_WRITE_FAILED`, 공간이 없으면 `INSUFFICIENT_STORAGE`.
     */
    public fun deliver(store: AppFileOutputStore, outputs: List<EditedMedia>, target: OutputTarget, clock: () -> Long = System::currentTimeMillis): List<EditedMedia> {
        if (target is OutputTarget.AppFile || outputs.none { !it.isOriginal }) return outputs
        val context = store.appContext
        val baseName = fileName(target, clock())
        val delivered = mutableListOf<EditedMedia>()
        try {
            check(store, target)
            outputs.forEach { media ->
                if (media.isOriginal) {
                    delivered += media
                    return@forEach
                }
                val file = store.fileFor(media.uri) ?: throw FrameKitException(EditorErrorCode.OUTPUT_WRITE_FAILED, "Output is not an app file")
                val uri = when (target) {
                    is OutputTarget.Gallery -> toGallery(context, file, media, target.albumName, baseName)
                    is OutputTarget.Directory -> toDirectory(file, File(target.absolutePath), baseName)
                    OutputTarget.AppFile -> media.uri
                }
                delivered += media.copy(uri = uri)
                file.delete()
            }
            return delivered
        } catch (error: Exception) {
            delivered.filter { !it.isOriginal }.forEach { discard(store, it.uri) }
            outputs.forEach { store.delete(it.uri) }
            throw when (error) {
                is FrameKitException -> error
                is SecurityException -> FrameKitException(EditorErrorCode.PERMISSION_DENIED, "Output location is not writable", error)
                is IOException -> FrameKitException(if (isNoSpace(error)) EditorErrorCode.INSUFFICIENT_STORAGE else EditorErrorCode.OUTPUT_WRITE_FAILED, "Could not save output", error)
                else -> FrameKitException(EditorErrorCode.OUTPUT_WRITE_FAILED, "Could not save output", error)
            }
        }
    }

    /**
     * FrameKit이 만든 결과를 지운다. 저장을 취소하거나 일부만 성공해 되돌릴 때 쓴다. 앱 내부 결과, 이 앱이 넣은 MediaStore 항목,
     * `file://` 파일을 지운다. 실패는 무시한다.
     */
    public fun discard(store: AppFileOutputStore, uri: Uri) {
        val context = store.appContext
        runCatching {
            when (uri.scheme) {
                ContentResolver.SCHEME_FILE -> uri.path?.let(::File)?.delete()
                ContentResolver.SCHEME_CONTENT ->
                    if (uri.authority == MediaStore.AUTHORITY) context.contentResolver.delete(uri, null, null) else store.delete(uri)
            }
        }
    }

    /** [target]의 이름 규칙으로 만든 확장자 없는 이름. */
    internal fun fileName(target: OutputTarget, nowMillis: Long): String {
        val pattern = when (target) {
            is OutputTarget.Gallery -> target.fileNamePattern
            is OutputTarget.Directory -> target.fileNamePattern
            OutputTarget.AppFile -> OutputTarget.DEFAULT_FILE_NAME_PATTERN
        }
        val date = Date(nowMillis)
        return pattern
            .replace("{date}", SimpleDateFormat("yyyyMMdd", Locale.US).format(date))
            .replace("{time}", SimpleDateFormat("HHmmss", Locale.US).format(date))
    }

    private fun toDirectory(file: File, directory: File, baseName: String): Uri {
        if (!directory.isDirectory && !directory.mkdirs()) throw FrameKitException(EditorErrorCode.OUTPUT_WRITE_FAILED, "Could not create the directory")
        val target = uniqueFile(directory, baseName, file.extension)
        // 같은 volume이면 이름만 바꾸고, 아니면 복사한다.
        if (!file.renameTo(target)) {
            try {
                file.copyTo(target)
            } catch (error: IOException) {
                target.delete()
                throw error
            }
        }
        return Uri.fromFile(target)
    }

    private fun toGallery(context: Context, file: File, media: EditedMedia, album: String?, baseName: String): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) toMediaStore(context.contentResolver, file, media, album, baseName) else toPublicDirectory(context, file, media, album, baseName)

    // 쓰는 동안 IS_PENDING으로 다른 앱에 보이지 않게 하고, 다 쓴 뒤에 보이게 한다.
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun toMediaStore(resolver: ContentResolver, file: File, media: EditedMedia, album: String?, baseName: String): Uri {
        val kind = GalleryKind.of(media.mimeType)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$baseName.${file.extension}")
            put(MediaStore.MediaColumns.MIME_TYPE, media.mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, listOfNotNull(kind.directory, album).joinToString("/"))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(kind.collection(), values) ?: throw IOException("MediaStore refused the item")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("No output stream")).use { output -> file.inputStream().use { it.copyTo(output) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
        return uri
    }

    // API 28 이하: 공용 폴더에 파일을 쓰고 MediaStore에 경로로 등록한다.
    @Suppress("DEPRECATION")
    private fun toPublicDirectory(context: Context, file: File, media: EditedMedia, album: String?, baseName: String): Uri {
        val kind = GalleryKind.of(media.mimeType)
        val root = Environment.getExternalStoragePublicDirectory(kind.directory)
        val directory = album?.let { File(root, it) } ?: root
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Could not create the gallery folder")
        val target = uniqueFile(directory, baseName, file.extension)
        try {
            file.copyTo(target)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DATA, target.absolutePath)
                put(MediaStore.MediaColumns.DISPLAY_NAME, target.name)
                put(MediaStore.MediaColumns.MIME_TYPE, media.mimeType)
                put(MediaStore.MediaColumns.SIZE, target.length())
            }
            return context.contentResolver.insert(kind.collection(), values) ?: target.toUri()
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    private fun uniqueFile(directory: File, baseName: String, extension: String): File {
        var index = 0
        while (true) {
            val name = if (index == 0) baseName else "${baseName}_$index"
            val file = File(directory, if (extension.isEmpty()) name else "$name.$extension")
            if (!file.exists()) return file
            index++
        }
    }

    private fun declares(context: Context, permission: String): Boolean = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.contains(permission) == true
    }.getOrDefault(false)

    private fun isNoSpace(error: IOException): Boolean = error.message?.contains("ENOSPC") == true || error.message?.contains("No space") == true

    private enum class GalleryKind(val directory: String) {
        IMAGE(Environment.DIRECTORY_PICTURES),
        VIDEO(Environment.DIRECTORY_MOVIES),
        AUDIO(Environment.DIRECTORY_MUSIC),
        DOCUMENT(Environment.DIRECTORY_DOWNLOADS),
        ;

        fun collection(): Uri = when (this) {
            IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            DOCUMENT -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Downloads.EXTERNAL_CONTENT_URI else MediaStore.Files.getContentUri("external")
        }

        companion object {
            fun of(mimeType: String): GalleryKind = when {
                mimeType.startsWith("image/") -> IMAGE
                mimeType.startsWith("video/") -> VIDEO
                mimeType.startsWith("audio/") -> AUDIO
                else -> DOCUMENT
            }
        }
    }
}
