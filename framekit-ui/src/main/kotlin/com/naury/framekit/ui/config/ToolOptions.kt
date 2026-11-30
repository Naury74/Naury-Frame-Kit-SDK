package com.naury.framekit.ui.config

import android.os.Parcelable
import com.naury.framekit.core.validation.ValidationCode
import com.naury.framekit.core.validation.ValidationIssue
import com.naury.framekit.core.validation.ValidationResult
import kotlinx.parcelize.Parcelize

/**
 * 도구별 한도와 기본값. `null`인 항목은 SDK 기본 동작을 따른다.
 *
 * @property maxTextLength 텍스트 하나의 최대 글자 수(UTF-16 문자 단위), `1..`[MAX_TEXT_LENGTH]. 넘게 입력하면 잘린다.
 * @property maxOverlayCount 한 사진에 넣을 수 있는 텍스트·스티커·도형 수의 합, `1..`[MAX_OVERLAY_COUNT]. 다 차면 새로
 *   넣지 않고 안내를 띄운다. 그리기 획과 가리기는 세지 않는다.
 * @property colorSwatches 텍스트·그리기 색 견본(0xAARRGGBB), 보일 순서대로. 1..[MAX_SWATCHES]개, 같은 색이 두 번 나오면
 *   안 된다. 알파는 무시하고 불투명하게 쓴다.
 */
@Parcelize
public data class ToolOptions(
    val maxTextLength: Int? = null,
    val maxOverlayCount: Int? = null,
    val colorSwatches: List<Int>? = null,
) : Parcelable {

    /** [colorSwatches]를 불투명하게 바꾼 목록. 없으면 `null`. */
    public val opaqueSwatches: List<Int>? get() = colorSwatches?.map { it or OPAQUE }

    /** @param path 오류 경로 앞부분. 예: `image.toolOptions`. */
    public fun validate(path: String): ValidationResult {
        val issues = mutableListOf<ValidationIssue>()
        if (maxTextLength != null && maxTextLength !in 1..MAX_TEXT_LENGTH) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.maxTextLength", "Expected 1..$MAX_TEXT_LENGTH")
        }
        if (maxOverlayCount != null && maxOverlayCount !in 1..MAX_OVERLAY_COUNT) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.maxOverlayCount", "Expected 1..$MAX_OVERLAY_COUNT")
        }
        val swatches = opaqueSwatches
        if (swatches != null && (swatches.size !in 1..MAX_SWATCHES || swatches.distinct().size != swatches.size)) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.colorSwatches", "Expected 1..$MAX_SWATCHES distinct colors")
        }
        return ValidationResult.of(issues)
    }

    public companion object {
        public const val MAX_TEXT_LENGTH: Int = 2000
        public const val MAX_OVERLAY_COUNT: Int = 200
        public const val MAX_SWATCHES: Int = 24
        private const val OPAQUE = -0x1000000 // 0xFF000000
    }
}
