package com.naury.framekit.image.overlay

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.util.Log
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.android.session.EditorSessionStore
import com.naury.framekit.android.session.ProjectAssetStore
import com.naury.framekit.core.overlay.StickerCatalog
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 사용자가 넣은 사진·로고 스티커([StickerCatalog.IMAGE_PREFIX] 에셋)를 세션 에셋 저장소에 두고 다시 불러온다.
 *
 * 고른 이미지는 긴 변 [MAX_LONG_EDGE]px 이하로 줄여 복사하므로 원본 권한이 사라져도 실행 취소·세션 복원·저장이 그대로 된다.
 * 파일은 [attach]한 저장소에서 먼저 찾고, 없으면 편집 세션 폴더(`files/framekit/sessions/<세션 id>/assets`)에서 찾는다. 에셋 파일
 * id는 저장소마다 새로 만드는 UUID라 겹치지 않는다. 미리보기·저장·영상 오버레이가 모두 이 객체로 같은 이미지를 읽는다.
 */
public object OverlayImages {

    /** 저장하는 이미지의 긴 변 상한(px). */
    public const val MAX_LONG_EDGE: Int = 1280

    /** 새 이미지 스티커가 차지하는 캔버스 너비 비율의 상한. */
    public const val DEFAULT_WIDTH_RATIO: Double = 0.4

    /** 새 이미지 스티커가 차지하는 캔버스 높이 비율의 상한. */
    public const val MAX_HEIGHT_RATIO: Double = 0.5

    private val lock = Any()
    private val stores = LinkedHashMap<File, ProjectAssetStore>()
    private val cache = object : LruCache<String, Bitmap>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private var sessions: Pair<Context, EditorSessionStore>? = null

    // 찾지 못한 id. 그릴 때마다 세션 폴더를 다시 뒤지지 않게 하고, 새 파일을 쓰거나 저장소를 붙이면 비운다.
    private val missing = HashSet<String>()

    /**
     * 저장소에 넣은 이미지.
     *
     * @property assetId 스티커 에셋 id([StickerCatalog.imageAssetId]).
     * @property aspectRatio 너비 / 높이.
     */
    public data class Imported(val assetId: String, val aspectRatio: Double)

    /** [assets]에서도 이미지를 찾게 한다. 세션 밖 임시 저장소를 쓰는 편집기가 부른다. 최근 [MAX_STORES]개만 기억한다. */
    public fun attach(assets: ProjectAssetStore) {
        synchronized(lock) {
            stores.remove(assets.directory)
            stores[assets.directory] = assets
            while (stores.size > MAX_STORES) stores.remove(stores.keys.first())
            missing.clear()
        }
    }

    /**
     * [uri]의 이미지를 방향을 바로잡고 줄여 [assets]에 복사한다. 투명한 부분이 있으면 PNG, 없으면 JPEG로 쓴다.
     * 디스크와 디코딩을 쓰므로 백그라운드 스레드에서 호출한다.
     *
     * @throws FrameKitException 읽을 수 없으면 `SOURCE_UNAVAILABLE`, 이미지가 아니면 `UNSUPPORTED_FORMAT`,
     *   메모리가 모자라면 `INSUFFICIENT_MEMORY`, 쓸 수 없으면 `OUTPUT_WRITE_FAILED`.
     */
    public fun import(resolver: ContentResolver, uri: Uri, assets: ProjectAssetStore): Imported {
        val bitmap = try {
            decode(resolver, uri)
        } catch (error: OutOfMemoryError) {
            throw FrameKitException(EditorErrorCode.INSUFFICIENT_MEMORY, "Image too large", error)
        } catch (error: IOException) {
            throw FrameKitException(EditorErrorCode.SOURCE_UNAVAILABLE, "Image could not be read", error)
        } catch (error: SecurityException) {
            throw FrameKitException(EditorErrorCode.SOURCE_UNAVAILABLE, "Image could not be read", error)
        } ?: throw FrameKitException(EditorErrorCode.UNSUPPORTED_FORMAT, "Not an image")
        return try {
            save(bitmap, assets)
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * [image]를 긴 변 [MAX_LONG_EDGE]px 이하로 줄여 [assets]에 저장한다. 오려 낸 피사체처럼 편집기가 만든 이미지에 쓴다.
     *
     * @throws FrameKitException 이미지가 비어 있으면 `UNSUPPORTED_FORMAT`, 쓸 수 없으면 `OUTPUT_WRITE_FAILED`.
     */
    public fun save(image: Bitmap, assets: ProjectAssetStore): Imported {
        if (image.width <= 0 || image.height <= 0) throw FrameKitException(EditorErrorCode.UNSUPPORTED_FORMAT, "Empty image")
        val scaled = downscale(image)
        val opaque = !scaled.hasAlpha()
        try {
            val fileId = assets.write(if (opaque) "jpg" else "png") { stream ->
                val format = if (opaque) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
                if (!scaled.compress(format, if (opaque) JPEG_QUALITY else 100, stream)) throw IOException("Image could not be encoded")
            }
            attach(assets)
            return Imported(StickerCatalog.imageAssetId(fileId), scaled.width.toDouble() / scaled.height)
        } finally {
            if (scaled !== image) scaled.recycle()
        }
    }

    /**
     * 다른 저장소에 있는 이미지 스티커를 [target]에 복사해 새 에셋 id를 돌려준다. 이미 [target]에 있으면 그대로 돌려준다.
     * 백그라운드 스레드에서 호출한다.
     *
     * @return 원본 파일을 찾지 못하면 `null`.
     * @throws FrameKitException 쓸 수 없으면 `OUTPUT_WRITE_FAILED`.
     */
    public fun copy(assetId: String, target: ProjectAssetStore): String? {
        val fileId = StickerCatalog.imageFileOf(assetId) ?: return null
        if (target.file(fileId) != null) return assetId
        val source = file(assetId) ?: return null
        val copied = target.write(fileId.substringAfterLast('.')) { stream -> source.inputStream().use { it.copyTo(stream) } }
        attach(target)
        return StickerCatalog.imageAssetId(copied)
    }

    /** 이미지 스티커 파일. 형식이 틀렸거나 찾지 못하면 `null`. */
    public fun file(assetId: String): File? {
        val fileId = StickerCatalog.imageFileOf(assetId) ?: return null
        val attached = synchronized(lock) { stores.values.toList() }
        attached.asReversed().firstNotNullOfOrNull { it.file(fileId) }?.let { return it }
        val sessionStore = sessionStore() ?: return null
        return sessionStore.directory.listFiles()?.firstNotNullOfOrNull { dir ->
            if (dir.isDirectory) sessionStore.assets(dir.name).file(fileId) else null
        }
    }

    /** 이미지 스티커 비트맵. 찾지 못하거나 읽지 못하면 `null`. 반환한 비트맵은 공유되므로 recycle하지 않는다. */
    public fun bitmap(assetId: String): Bitmap? {
        cache.get(assetId)?.takeIf { !it.isRecycled }?.let { return it }
        if (synchronized(lock) { assetId in missing }) return null
        val file = file(assetId) ?: return null.also { synchronized(lock) { missing += assetId } }
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        return runCatching { BitmapFactory.decodeFile(file.absolutePath, options) }
            .onFailure { Log.w(TAG, "image sticker load failed: ${it.javaClass.simpleName}") }
            .getOrNull()
            ?.also { cache.put(assetId, it) }
    }

    /**
     * 너비 / 높이가 [aspectRatio]인 이미지를 너비 / 높이가 [canvasAspectRatio]인 캔버스에 처음 놓을 때의 스티커 너비 비율.
     * 너비는 [DEFAULT_WIDTH_RATIO], 높이는 [MAX_HEIGHT_RATIO]를 넘지 않는다. 값이 양수가 아니면 [DEFAULT_WIDTH_RATIO].
     */
    public fun initialWidthRatio(aspectRatio: Double, canvasAspectRatio: Double): Double {
        if (!(aspectRatio > 0.0) || !(canvasAspectRatio > 0.0) || !aspectRatio.isFinite() || !canvasAspectRatio.isFinite()) return DEFAULT_WIDTH_RATIO
        return min(DEFAULT_WIDTH_RATIO, MAX_HEIGHT_RATIO * aspectRatio / canvasAspectRatio)
    }

    private fun sessionStore(): EditorSessionStore? = synchronized(lock) {
        val context = CatalogContext.get() ?: return null
        sessions?.takeIf { it.first === context }?.second ?: EditorSessionStore(context).also { sessions = context to it }
    }

    private fun decode(resolver: ContentResolver, uri: Uri): Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        // ImageDecoder는 EXIF 방향을 적용해 준다.
        val source = ImageDecoder.createSource(resolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val longEdge = max(info.size.width, info.size.height)
            if (longEdge > MAX_LONG_EDGE) {
                val scale = MAX_LONG_EDGE.toDouble() / longEdge
                decoder.setTargetSize(max(1, (info.size.width * scale).roundToInt()), max(1, (info.size.height * scale).roundToInt()))
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: throw IOException("No stream")
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_LONG_EDGE) sample *= 2
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            val orientation = runCatching {
                resolver.openInputStream(uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
            decoded?.let { upright(it, orientation) }
        }
    }

    private fun upright(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> matrix.apply { setRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> matrix.apply { setRotate(-90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    private fun downscale(image: Bitmap): Bitmap {
        val longEdge = max(image.width, image.height)
        if (longEdge <= MAX_LONG_EDGE) return image
        val scale = MAX_LONG_EDGE.toDouble() / longEdge
        return Bitmap.createScaledBitmap(image, max(1, (image.width * scale).roundToInt()), max(1, (image.height * scale).roundToInt()), true)
    }

    private const val TAG = "FrameKit"
    private const val JPEG_QUALITY = 92
    private const val MAX_STORES = 32
    private const val CACHE_BYTES = 32 * 1024 * 1024
}

/** 세션 폴더를 찾을 때 쓰는 앱 Context. 편집기·처리기가 [com.naury.framekit.image.catalog.CatalogAssets]에 연결한 값이다. */
internal object CatalogContext {
    @Volatile
    private var context: Context? = null

    fun set(context: Context) {
        this.context = context.applicationContext
    }

    fun get(): Context? = context
}
