package com.naury.framekit.ui.video.contract

import android.os.Parcelable
import com.naury.framekit.core.validation.ValidationCode
import com.naury.framekit.core.validation.ValidationIssue
import com.naury.framekit.core.validation.ValidationResult
import com.naury.framekit.core.video.VideoQuality
import com.naury.framekit.video.export.VideoExportConfig
import kotlinx.parcelize.Parcelize

/**
 * 저장할 때 사용자가 고르는 선택지. 처음 선택은 [VideoEditorRequest.export]의 값이고, 목표 파일 크기 등 나머지 설정은 그대로 쓴다.
 *
 * @property resolutions 짧은 변 상한(px) 선택지, 각각 [VideoExportConfig.MIN_SHORT_SIDE]..[VideoExportConfig.MAX_SHORT_SIDE].
 *   편집한 영상보다 커서 같은 크기가 되는 선택지는 하나로 합쳐 보여 준다.
 * @property qualities 화질 선택지. 비어 있으면 안 된다.
 * @property allowHevc HEVC(작은 파일) 선택을 보여 준다. 기기에 HEVC 인코더가 없으면 이 값과 상관없이 숨는다.
 */
@Parcelize
public data class VideoSaveOptions(
    val resolutions: List<Int> = listOf(480, 720, 1080),
    val qualities: List<VideoQuality> = VideoQuality.entries.toList(),
    val allowHevc: Boolean = true,
) : Parcelable {

    internal fun validate(path: String): ValidationResult {
        val issues = mutableListOf<ValidationIssue>()
        if (resolutions.isEmpty() || resolutions.any { it !in VideoExportConfig.MIN_SHORT_SIDE..VideoExportConfig.MAX_SHORT_SIDE }) {
            issues += ValidationIssue(
                ValidationCode.OUT_OF_RANGE,
                "$path.resolutions",
                "Expected 1+ values in ${VideoExportConfig.MIN_SHORT_SIDE}..${VideoExportConfig.MAX_SHORT_SIDE}",
            )
        }
        if (qualities.isEmpty()) issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "$path.qualities", "At least one quality")
        return ValidationResult.of(issues)
    }
}
