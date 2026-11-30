package com.naury.framekit.image.face

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import com.naury.framekit.android.result.FrameKitException

/**
 * 찾은 얼굴 하나. 좌표는 찾기에 넘긴 이미지의 픽셀 단위이며 왼쪽 위가 원점이다.
 *
 * @property left 얼굴 상자의 왼쪽(px).
 * @property top 상자의 위쪽(px).
 * @property right 상자의 오른쪽(px).
 * @property bottom 상자의 아래쪽(px).
 */
public data class DetectedFace(val left: Float, val top: Float, val right: Float, val bottom: Float)

/**
 * 사진 속 얼굴을 찾는다. 사진 편집기의 가리기 도구가 얼굴마다 모자이크·블러 마스크를 놓는 데 쓴다.
 *
 * FrameKit 자체는 모델을 포함하지 않는다. 선택 artifact인 `framekit-faces`를 추가하면 manifest meta-data로 구현이
 * 등록되며, 없으면 [FaceDetectors.find]가 `null`을 반환하고 편집기는 얼굴 찾기를 숨긴다.
 */
public interface FaceDetector {

    /** 이 기기에서 얼굴 찾기를 쓸 수 있으면 `true`. 모델이 이 기기에서 동작하지 못한 것을 알게 되면 `false`. 기본값은 `true`. */
    public val isAvailable: Boolean get() = true

    /**
     * @param image 찾을 정방향 이미지. 호출이 끝날 때까지 recycle하지 않는다.
     * @return 찾은 얼굴 목록. 없으면 빈 목록.
     * @throws FrameKitException 이 기기에서 쓸 수 없으면 `UNSUPPORTED_OPERATION`, 그 밖의 실패는 `UNKNOWN`.
     */
    public suspend fun detect(image: Bitmap): List<DetectedFace>
}

/** 선택 모듈이 등록한 [FaceDetector]를 찾는다. */
public object FaceDetectors {

    /** 값이 구현 클래스 이름인 application meta-data 키. */
    public const val META_DATA_KEY: String = "com.naury.framekit.FACE_DETECTOR"

    /** 등록된 구현을 `(Context)` 생성자로 만든다. 모듈이 없거나 만들 수 없거나 이 기기에서 쓸 수 없다고 알려졌으면 `null`. */
    public fun find(context: Context): FaceDetector? {
        val appContext = context.applicationContext
        val className = try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.getApplicationInfo(appContext.packageName, PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()))
            } else {
                @Suppress("DEPRECATION")
                appContext.packageManager.getApplicationInfo(appContext.packageName, PackageManager.GET_META_DATA)
            }
            info.metaData?.getString(META_DATA_KEY)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } ?: return null
        return runCatching {
            Class.forName(className).getConstructor(Context::class.java).newInstance(appContext) as FaceDetector
        }.getOrNull()?.takeIf { it.isAvailable }
    }
}
