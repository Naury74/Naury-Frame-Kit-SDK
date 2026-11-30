package com.naury.framekit.ui.video.contract

import com.naury.framekit.ui.config.CropConfig
import com.naury.framekit.ui.config.WatermarkConfig
import android.os.Parcelable
import com.naury.framekit.core.validation.ValidationCode
import com.naury.framekit.core.validation.ValidationIssue
import com.naury.framekit.core.validation.ValidationResult
import kotlinx.parcelize.Parcelize

/**
 * 영상 에디터의 동작.
 *
 * @property enabledTools 레일에 표시할 도구. 빈 집합이면 저장만 가능한 미리보기로 열린다.
 * @property minClipDurationUs 사용자가 트림이나 배속으로 줄일 수 있는 가장 짧은 결과 길이(출력 시간 기준).
 * @property maxTimelineDurationUs 가장 긴 결과 길이. 이보다 긴 소스는 이 길이로 트림된 상태로 열린다.
 * @property maxClipCount 타임라인에 둘 수 있는 클립 수, `1..MAX_CLIPS`. 1이면 클립 추가와 나누기를 숨긴다.
 * @property saveOptions 저장 버튼을 누르면 해상도·화질을 고르는 화면을 띄운다. `null`이면 [VideoEditorRequest.export] 설정으로 바로 저장한다.
 * @property maxFrameGrabs 사진으로 저장할 수 있는 장면 수, `0..MAX_FRAME_GRABS`. 0이면 사진 저장을 숨긴다. 사진은 영상을 저장할 때
 *   `FrameKitResult.Success.outputs`에 영상 뒤로 담은 순서대로 들어가며(JPEG, `MediaType.IMAGE`), 저장하지 않고 닫으면 지운다.
 * @property watermark 호스트가 정하는 워터마크(미리 채울 문구, 열 때 바로 얹기, 잠금). 영상 처음부터 끝까지 들어간다.
 * @property crop 자르기 비율·원 안내선·최소 크기 제약. 클립마다 따로 지키며, 최소 크기는 각 클립의 자른 영역(원본 px)이다.
 *   원본이 최소 크기를 채우지 못하면 처음 영상은 `SOURCE_TOO_SMALL`로 실패하고, 나중에 붙이는 영상은 붙이지 않고 알린다.
 *   [VideoEditorRequest.export]의 짧은 변 상한이 최소 너비·높이 중 큰 값보다 작으면 검증에 실패한다.
 */
@Parcelize
public data class VideoEditorConfig(
    val enabledTools: Set<VideoTool> = VideoTool.defaults,
    val allowUndo: Boolean = true,
    val allowRedo: Boolean = true,
    val minClipDurationUs: Long = 1_000_000L,
    val maxTimelineDurationUs: Long = 600_000_000L,
    val maxClipCount: Int = 10,
    val watermark: WatermarkConfig? = null,
    val saveOptions: VideoSaveOptions? = null,
    val maxFrameGrabs: Int = 10,
    val crop: CropConfig = CropConfig(),
) : Parcelable {
    /** 이전 판과 바이너리 호환을 위한 생성자. */
    @Deprecated("saveOptions·maxFrameGrabs를 받는 생성자를 쓴다.", level = DeprecationLevel.HIDDEN)
    public constructor(
        enabledTools: Set<VideoTool> = VideoTool.defaults,
        allowUndo: Boolean = true,
        allowRedo: Boolean = true,
        minClipDurationUs: Long = 1_000_000L,
        maxTimelineDurationUs: Long = 600_000_000L,
        maxClipCount: Int = 10,
        watermark: WatermarkConfig? = null,
    ) : this(enabledTools, allowUndo, allowRedo, minClipDurationUs, maxTimelineDurationUs, maxClipCount, watermark, null, 10)

    /** 이전 판과 바이너리 호환을 위한 생성자. */
    @Deprecated("crop을 받는 생성자를 쓴다.", level = DeprecationLevel.HIDDEN)
    public constructor(
        enabledTools: Set<VideoTool> = VideoTool.defaults,
        allowUndo: Boolean = true,
        allowRedo: Boolean = true,
        minClipDurationUs: Long = 1_000_000L,
        maxTimelineDurationUs: Long = 600_000_000L,
        maxClipCount: Int = 10,
        watermark: WatermarkConfig? = null,
        saveOptions: VideoSaveOptions? = null,
        maxFrameGrabs: Int = 10,
    ) : this(enabledTools, allowUndo, allowRedo, minClipDurationUs, maxTimelineDurationUs, maxClipCount, watermark, saveOptions, maxFrameGrabs, CropConfig())

    public fun validate(): ValidationResult {
        val issues = mutableListOf<ValidationIssue>()
        if (allowRedo && !allowUndo) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "video.allowRedo", "Redo requires undo")
        }
        if (minClipDurationUs < MIN_CLIP_US) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "video.minClipDurationUs", "Must be at least $MIN_CLIP_US")
        }
        if (maxTimelineDurationUs < minClipDurationUs || maxTimelineDurationUs > MAX_TIMELINE_US) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "video.maxTimelineDurationUs", "Expected minClipDurationUs..$MAX_TIMELINE_US")
        }
        if (maxClipCount !in 1..MAX_CLIPS) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "video.maxClipCount", "Expected 1..$MAX_CLIPS")
        }
        (watermark?.validate("video.watermark") as? ValidationResult.Invalid)?.let { issues += it.issues }
        (saveOptions?.validate("video.saveOptions") as? ValidationResult.Invalid)?.let { issues += it.issues }
        if (maxFrameGrabs !in 0..MAX_FRAME_GRABS) {
            issues += ValidationIssue(ValidationCode.OUT_OF_RANGE, "video.maxFrameGrabs", "Expected 0..$MAX_FRAME_GRABS")
        }
        (crop.validate("video.crop") as? ValidationResult.Invalid)?.let { issues += it.issues }
        return ValidationResult.of(issues)
    }

    public companion object {
        /** 30 fps 기준 약 3프레임. 이보다 짧은 클립은 안정적으로 인코딩할 수 없다. */
        public const val MIN_CLIP_US: Long = 100_000L

        /** 클립 수 상한. 미리보기와 저장의 디코더 사용량을 제한한다. */
        public const val MAX_CLIPS: Int = 20

        /** 1시간. */
        public const val MAX_TIMELINE_US: Long = 3_600_000_000L

        /** 한 번 편집에서 사진으로 저장할 수 있는 장면 수 상한. */
        public const val MAX_FRAME_GRABS: Int = 20
    }
}
