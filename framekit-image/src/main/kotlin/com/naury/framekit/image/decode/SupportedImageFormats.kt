package com.naury.framekit.image.decode

import android.os.Build

/**
 * 이 기기에서 FrameKit이 여는 이미지 입력 형식.
 *
 * JPEG·PNG·WEBP는 모든 기기, HEIF/HEIC는 API 28 이상, AVIF는 API 31 이상이다. 목록에 있어도 기기에 디코더가 없으면
 * (HEVC 디코더가 없는 기기 등) 열 때 `UNSUPPORTED_FORMAT`이다.
 */
public object SupportedImageFormats {
    public val mimeTypes: Set<String> = buildSet {
        addAll(listOf("image/jpeg", "image/png", "image/webp"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) addAll(listOf("image/heic", "image/heif"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add("image/avif")
    }

    public fun isSupported(mimeType: String): Boolean = mimeType.lowercase() in mimeTypes
}
