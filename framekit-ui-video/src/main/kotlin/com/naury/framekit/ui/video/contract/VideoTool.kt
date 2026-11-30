package com.naury.framekit.ui.video.contract

/** 영상 에디터의 도구. 편집이 실제로 재생되고 내보내지는 도구만 나열한다. */
public enum class VideoTool {
    TRIM,
    CROP,
    ROTATE,
    CANVAS,
    ADJUST,
    FILTER,
    SPEED,
    AUDIO,
    TEXT,
    STICKER,
    PRIVACY,

    /** 글자 워터마크(한 곳·반복·대각선·띠). 영상 전체에 들어간다. 호스트가 [VideoEditorConfig.watermark]를 잠그면 숨겨진다. */
    WATERMARK,

    /** 클립 경계 전환(검은 화면·흰 화면으로). 도구 목록에는 없고, 타임라인의 클립 경계를 눌러 고친다. */
    TRANSITION,

    /** 재생 위치의 장면을 사진으로 저장하거나 정지 화면으로 넣는다. 사진은 [VideoEditorConfig.maxFrameGrabs]가 0이면 숨는다. */
    FRAME,
    ;

    /** 초안 도구는 통째로 적용하거나 취소하고, 나머지는 변경마다 커밋한다. */
    internal val isDraft: Boolean get() = this == TRIM || this == CROP || this == ROTATE || this == SPEED || this == TEXT || this == WATERMARK

    /** 기하 도구는 회전된 프레임 전체 위에 자르기 프레임을 표시한다. */
    internal val isGeometry: Boolean get() = this == CROP || this == ROTATE

    public companion object {
        public val defaults: Set<VideoTool> = entries.toSet()
    }
}
