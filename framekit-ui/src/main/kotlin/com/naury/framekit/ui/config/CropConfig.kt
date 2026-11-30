package com.naury.framekit.ui.config

import android.os.Parcelable
import com.naury.framekit.core.geometry.CropAspectRatio
import com.naury.framekit.core.validation.ValidationCode
import com.naury.framekit.core.validation.ValidationIssue
import com.naury.framekit.core.validation.ValidationResult
import kotlinx.parcelize.Parcelize

/** 호스트가 허용하는 자르기 비율. core [CropAspectRatio]와 같은 뜻이며, 실행 Intent에 담기도록 Parcelable이다. */
public sealed interface CropAspect : Parcelable {
    /** 제약 없음. 이 값이 목록에 있으면 "직접 입력" 칩도 보인다. */
    @Parcelize
    public data object Free : CropAspect

    /** 90° 회전 이후, 수평 보정 이전의 원본 비율. */
    @Parcelize
    public data object Original : CropAspect

    /** 고정 가로:세로 비율. 두 값 모두 `1..`[CropConfig.MAX_ASPECT_SIDE]여야 하며, 아니면 검증에 실패한다. */
    @Parcelize
    public data class Fixed(val width: Int, val height: Int) : CropAspect

    public companion object {
        /** 기본 자르기 패널의 비율. [CropAspectRatio.presets]와 같은 순서다. */
        public val presets: List<CropAspect> = listOf(
            Free, Original, Fixed(1, 1), Fixed(4, 3), Fixed(3, 4), Fixed(16, 9), Fixed(9, 16), Fixed(3, 2), Fixed(2, 3),
        )
    }
}

/** core 비율로 바꾼다. 범위를 벗어난 [CropAspect.Fixed]는 [IllegalArgumentException]을 던지므로 검증한 뒤에 쓴다. */
public fun CropAspect.toCore(): CropAspectRatio = when (this) {
    CropAspect.Free -> CropAspectRatio.Free
    CropAspect.Original -> CropAspectRatio.Original
    is CropAspect.Fixed -> CropAspectRatio.Fixed(width, height)
}

/**
 * 자르기 제약. 프로필 사진처럼 결과 모양이 정해진 흐름에 쓴다.
 *
 * [aspects]에 [CropAspect.Free]가 없으면 결과는 항상 목록의 비율 중 하나다. 자르기 도구를 열지 않고 저장해도, 사진을
 * 열 때 목록 첫 비율의 가장 큰 가운데 자르기로 시작한다(원본 비율이 목록에 있으면 그대로 둔다).
 *
 * @property aspects 비율 칩에 보일 비율, 보일 순서대로. 1..[MAX_ASPECTS]개이고 같은 값이 두 번 나오면 안 된다.
 *   하나뿐이면 칩 줄을 숨긴다.
 * @property circleGuide 자르기 틀 안에 원 안내선을 그린다. 결과는 사각형 그대로이며, 원으로 오리는 것은 호스트가 한다.
 *   `true`면 [aspects]가 1:1 비율 하나여야 한다.
 * @property minWidthPx 자르기 영역의 최소 너비(원본 px), `0..`[MAX_MIN_SIDE_PX]. 손잡이는 이 크기에서 멈춘다.
 * @property minHeightPx 자르기 영역의 최소 높이(원본 px), `0..`[MAX_MIN_SIDE_PX]. 원본이 이 크기를 채우지 못하면 편집기는
 *   `SOURCE_TOO_SMALL`로 실패한다. 저장 크기 한도가 이보다 작으면 검증에 실패한다.
 */
@Parcelize
public data class CropConfig(
    val aspects: List<CropAspect> = CropAspect.presets,
    val circleGuide: Boolean = false,
    val minWidthPx: Int = 0,
    val minHeightPx: Int = 0,
) : Parcelable {

    /** [CropAspect.Free]가 있어 비율을 자유롭게 바꿀 수 있으면 `true`. */
    public val allowsFree: Boolean get() = CropAspect.Free in aspects

    /** 최소 크기가 있으면 `true`. */
    public val hasMinimumSize: Boolean get() = minWidthPx > 0 || minHeightPx > 0

    /** @param path 오류 경로 앞부분. 예: `image.crop`. */
    public fun validate(path: String): ValidationResult {
        val issues = mutableListOf<ValidationIssue>()
        if (aspects.isEmpty() || aspects.size > MAX_ASPECTS) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.aspects", "Expected 1..$MAX_ASPECTS ratios")
        }
        if (aspects.distinct().size != aspects.size) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.aspects", "Ratios must not repeat")
        }
        aspects.forEachIndexed { index, aspect ->
            if (aspect is CropAspect.Fixed && (aspect.width !in 1..MAX_ASPECT_SIDE || aspect.height !in 1..MAX_ASPECT_SIDE)) {
                issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.aspects[$index]", "Expected sides in 1..$MAX_ASPECT_SIDE")
            }
        }
        if (circleGuide && !(aspects.size == 1 && (aspects[0] as? CropAspect.Fixed)?.let { it.width == it.height } == true)) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.circleGuide", "A circle guide needs a single 1:1 ratio")
        }
        if (minWidthPx !in 0..MAX_MIN_SIDE_PX) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.minWidthPx", "Expected 0..$MAX_MIN_SIDE_PX")
        }
        if (minHeightPx !in 0..MAX_MIN_SIDE_PX) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.minHeightPx", "Expected 0..$MAX_MIN_SIDE_PX")
        }
        return ValidationResult.of(issues)
    }

    public companion object {
        public const val MAX_ASPECTS: Int = 16
        public const val MAX_ASPECT_SIDE: Int = 9999
        public const val MAX_MIN_SIDE_PX: Int = 16384
    }
}
