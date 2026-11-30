package com.naury.framekit.android.result

import com.naury.framekit.android.project.EditedProject

/**
 * 편집기 실행의 최종 결과. 실행 한 번당 정확히 한 번 전달된다.
 *
 * 진행 중인 export를 취소하면 편집기로 돌아갈 뿐 [Cancelled]를 만들지 않는다.
 * [Cancelled]는 편집기를 닫거나 picker를 닫았을 때만 전달된다.
 */
public sealed interface FrameKitResult {
    /**
     * @property output 첫 번째 결과. 결과가 하나뿐인 대부분의 경우 이것만 쓰면 된다.
     * @property outputs 모든 결과를 편집 순서대로. 여러 장 사진을 각각 저장하면 여러 개이고, 하나의 PDF로
     *   묶거나 단일 편집이면 [output] 하나다.
     * @property project 다시 편집할 때 넘길 편집 내용. 사진·영상 편집기가 호스트가 넘긴 원본(`UriSource`·`FileSource`·`Multiple`)만으로
     *   편집했을 때 채운다. 고르기·촬영 입력, 편집기 안에서 더한 원본(사진·클립·음악·녹음), 문서 펴기, [EditedProject.MAX_VALUE_LENGTH]를
     *   넘는 편집, 움직이는 이미지·음성 편집기는 `null`이다.
     */
    public data class Success(
        val output: EditedMedia,
        val outputs: List<EditedMedia> = listOf(output),
        val project: EditedProject? = null,
    ) : FrameKitResult {
        /** 이전 판과 바이너리 호환을 위한 생성자. */
        @Deprecated("project를 받는 생성자를 쓴다.", level = DeprecationLevel.HIDDEN)
        public constructor(output: EditedMedia, outputs: List<EditedMedia>) : this(output, outputs, null)

        init {
            require(outputs.isNotEmpty() && outputs.first() == output) { "outputs must start with output" }
        }
    }
    public data object Cancelled : FrameKitResult
    public data class Failure(val error: EditorError) : FrameKitResult
}
