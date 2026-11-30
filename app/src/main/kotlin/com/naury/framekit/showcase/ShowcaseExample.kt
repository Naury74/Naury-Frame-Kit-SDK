package com.naury.framekit.showcase

import androidx.annotation.StringRes
import com.naury.framekit.FrameKitRequest
import com.naury.framekit.ui.audioeditor.contract.AudioEditorConfig
import com.naury.framekit.ui.audioeditor.contract.RecordMode
import com.naury.framekit.ui.audioeditor.contract.RecorderPresentation
import com.naury.framekit.EditorChooser
import com.naury.framekit.motion.export.MotionExportConfig
import com.naury.framekit.motion.export.MotionFormat
import com.naury.framekit.ui.motion.contract.MotionEditorRequest
import com.naury.framekit.android.catalog.CatalogFile
import com.naury.framekit.android.catalog.CustomFilter
import com.naury.framekit.android.catalog.CustomSticker
import com.naury.framekit.android.catalog.CustomTextStyle
import com.naury.framekit.core.overlay.BackgroundSpec
import com.naury.framekit.core.overlay.TextStyleSpec
import com.naury.framekit.android.catalog.EditorCatalog
import com.naury.framekit.android.input.EditorInput
import com.naury.framekit.android.input.MediaKind
import com.naury.framekit.image.export.ImageExportConfig
import com.naury.framekit.image.export.ImageFormat
import com.naury.framekit.image.export.PdfOptions
import com.naury.framekit.core.pdf.PdfPageSize
import com.naury.framekit.ui.config.EditorUiConfig
import com.naury.framekit.ui.config.WatermarkConfig
import com.naury.framekit.core.overlay.WatermarkPattern
import com.naury.framekit.ui.config.ThemeMode
import com.naury.framekit.ui.image.contract.ImageEditorConfig
import com.naury.framekit.ui.image.contract.ImageTool
import com.naury.framekit.ui.video.contract.VideoEditorConfig
import com.naury.framekit.ui.video.contract.VideoTool
import com.naury.framekit.video.export.VideoExportConfig

/**
 * 홈 화면의 예제. 각 예제는 실제 요청으로 FrameKit을 실행한다. [motion]이 있으면 [request] 대신 움직이는 이미지 편집기로 연다.
 * [hostPick]이면 호스트 앱이 먼저 사진·영상을 고르고(호스트의 앨범 화면을 흉내 냄) 고른 파일을 [request]의 입력으로 넘긴다.
 */
enum class ShowcaseExample(
    @StringRes val title: Int,
    @StringRes val description: Int,
    val request: FrameKitRequest,
    val motion: MotionEditorRequest? = null,
    val hostPick: Boolean = false,
) {
    CHOOSER(
        R.string.example_chooser_title,
        R.string.example_chooser_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.ANY, maxItems = 10), chooser = EditorChooser.ASK),
    ),
    HOST_ALBUM(
        R.string.example_host_album_title,
        R.string.example_host_album_description,
        // 입력은 호스트가 고른 뒤 Multiple로 바꿔 넘긴다. 여기서는 설정만 둔다.
        FrameKitRequest(EditorInput.Pick(MediaKind.ANY, maxItems = 10), chooser = EditorChooser.ASK),
        hostPick = true,
    ),
    DEFAULT(
        R.string.example_default_title,
        R.string.example_default_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.IMAGE)),
    ),
    VIDEO(
        R.string.example_video_title,
        R.string.example_video_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.VIDEO), video = VideoEditorConfig(maxClipCount = 10)),
    ),
    ANY(
        R.string.example_any_title,
        R.string.example_any_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.ANY)),
    ),
    AUDIO_RECORD(
        R.string.example_audio_record_title,
        R.string.example_audio_record_description,
        FrameKitRequest(EditorInput.Capture(MediaKind.AUDIO)),
    ),
    AUDIO_HOLD(
        R.string.example_audio_hold_title,
        R.string.example_audio_hold_description,
        FrameKitRequest(EditorInput.Capture(MediaKind.AUDIO), audio = AudioEditorConfig(recordMode = RecordMode.HOLD, editAfterRecording = false)),
    ),
    AUDIO_SHEET(
        R.string.example_audio_sheet_title,
        R.string.example_audio_sheet_description,
        FrameKitRequest(
            EditorInput.Capture(MediaKind.AUDIO),
            audio = AudioEditorConfig(editAfterRecording = false, recorderPresentation = RecorderPresentation.SHEET),
        ),
    ),
    AUDIO_FILE(
        R.string.example_audio_file_title,
        R.string.example_audio_file_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.AUDIO, maxItems = 5)),
    ),
    MOTION_MAKE(
        R.string.example_motion_make_title,
        R.string.example_motion_make_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.IMAGE)),
        motion = MotionEditorRequest(EditorInput.Pick(MediaKind.IMAGE, maxItems = 20)),
    ),
    MOTION_EDIT(
        R.string.example_motion_edit_title,
        R.string.example_motion_edit_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.IMAGE)),
        motion = MotionEditorRequest(EditorInput.Pick(MediaKind.IMAGE), export = MotionExportConfig(format = MotionFormat.GIF)),
    ),
    MULTI_PHOTO(
        R.string.example_multi_photo_title,
        R.string.example_multi_photo_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.IMAGE, maxItems = 10)),
    ),
    DOCUMENT_PDF(
        R.string.example_document_title,
        R.string.example_document_description,
        FrameKitRequest(
            EditorInput.Pick(MediaKind.IMAGE, maxItems = 20),
            image = ImageEditorConfig(enabledTools = setOf(ImageTool.DOCUMENT, ImageTool.CROP, ImageTool.ROTATE, ImageTool.ADJUST, ImageTool.FILTER, ImageTool.PRIVACY)),
            imageExport = ImageExportConfig(format = ImageFormat.PDF, quality = 85, pdf = PdfOptions(pageSize = PdfPageSize.A4, marginMm = 8.0)),
        ),
    ),
    DOCUMENT_SCAN(
        R.string.example_scan_title,
        R.string.example_scan_description,
        FrameKitRequest(
            EditorInput.Capture(MediaKind.IMAGE),
            imageExport = ImageExportConfig(format = ImageFormat.PDF, quality = 85, pdf = PdfOptions(pageSize = PdfPageSize.A4, marginMm = 8.0)),
        ),
    ),
    CAMERA_PHOTO(
        R.string.example_camera_photo_title,
        R.string.example_camera_photo_description,
        FrameKitRequest(EditorInput.Capture(MediaKind.IMAGE)),
    ),
    CAMERA_VIDEO(
        R.string.example_camera_video_title,
        R.string.example_camera_video_description,
        FrameKitRequest(EditorInput.Capture(MediaKind.VIDEO)),
    ),
    MIXED_PICK(
        R.string.example_mixed_title,
        R.string.example_mixed_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.ANY, maxItems = 10)),
    ),
    SHORT_CLIP(
        R.string.example_short_clip_title,
        R.string.example_short_clip_description,
        FrameKitRequest(
            EditorInput.Pick(MediaKind.VIDEO),
            video = VideoEditorConfig(
                enabledTools = setOf(VideoTool.TRIM, VideoTool.SPEED, VideoTool.AUDIO, VideoTool.FILTER),
                maxTimelineDurationUs = 15_000_000,
            ),
            videoExport = VideoExportConfig(maxShortSide = 720),
        ),
    ),
    VIDEO_MOSAIC(
        R.string.example_video_mosaic_title,
        R.string.example_video_mosaic_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.VIDEO), video = VideoEditorConfig(enabledTools = setOf(VideoTool.PRIVACY, VideoTool.TRIM))),
    ),
    ROTATE_ONLY(
        R.string.example_rotate_only_title,
        R.string.example_rotate_only_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.IMAGE), image = ImageEditorConfig(enabledTools = setOf(ImageTool.ROTATE))),
    ),
    PNG(
        R.string.example_png_title,
        R.string.example_png_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.IMAGE), imageExport = ImageExportConfig(format = ImageFormat.PNG)),
    ),
    CUTOUT(
        R.string.example_cutout_title,
        R.string.example_cutout_description,
        FrameKitRequest(
            EditorInput.Pick(MediaKind.IMAGE),
            image = ImageEditorConfig(enabledTools = setOf(ImageTool.CUTOUT, ImageTool.CROP, ImageTool.STICKER)),
            imageExport = ImageExportConfig(format = ImageFormat.PNG),
        ),
    ),
    RESTRICTED(
        R.string.example_restricted_title,
        R.string.example_restricted_description,
        FrameKitRequest(
            EditorInput.Pick(MediaKind.IMAGE),
            image = ImageEditorConfig(enabledTools = setOf(ImageTool.CROP), allowUndo = false, allowRedo = false),
            imageExport = ImageExportConfig(maxWidth = 1080, maxHeight = 1080, quality = 85),
        ),
    ),
    HOST_CATALOG(
        R.string.example_catalog_title,
        R.string.example_catalog_description,
        FrameKitRequest(
            EditorInput.Pick(MediaKind.ANY),
            catalog = EditorCatalog(
                filters = listOf(
                    CustomFilter("brand-sunset", "Sunset", temperature = 0.45, saturation = 0.15, highlightTint = listOf(0.04, 0.01, -0.02), fade = 0.08),
                    CustomFilter("brand-ocean", "Ocean", temperature = -0.4, contrast = 0.1, shadowTint = listOf(0.0, 0.02, 0.05)),
                ),
                stickers = listOf(
                    CustomSticker("flower", "Flower", CatalogFile.Asset("stickers/flower.png")),
                    CustomSticker("heart", "Heart", CatalogFile.Asset("stickers/heart.png")),
                ),
                textStyles = listOf(
                    CustomTextStyle(
                        "brand-badge",
                        "Badge",
                        TextStyleSpec(fontId = "sans-bold", colorArgb = 0xFFFFFFFF.toInt(), background = BackgroundSpec(0xFF635BFF.toInt(), 0.012, 0.02)),
                    ),
                ),
            ),
        ),
    ),
    WATERMARK(
        R.string.example_watermark_title,
        R.string.example_watermark_description,
        FrameKitRequest(
            EditorInput.Pick(MediaKind.ANY),
            image = ImageEditorConfig(watermark = WATERMARK_SUGGESTED),
            video = VideoEditorConfig(watermark = WATERMARK_SUGGESTED),
        ),
    ),
    WATERMARK_LOCKED(
        R.string.example_watermark_locked_title,
        R.string.example_watermark_locked_description,
        FrameKitRequest(
            EditorInput.Pick(MediaKind.ANY),
            image = ImageEditorConfig(watermark = WATERMARK_LOCKED_CONFIG),
            video = VideoEditorConfig(watermark = WATERMARK_LOCKED_CONFIG),
        ),
    ),
    CUSTOM_BRAND(
        R.string.example_brand_title,
        R.string.example_brand_description,
        FrameKitRequest(
            EditorInput.Pick(MediaKind.IMAGE),
            ui = EditorUiConfig(themeMode = ThemeMode.LIGHT, primaryArgb = 0xFF1E6BFF.toInt(), cornerRadiusDp = 22),
        ),
    ),
    ENGLISH(
        R.string.example_english_title,
        R.string.example_english_description,
        FrameKitRequest(EditorInput.Pick(MediaKind.IMAGE), ui = EditorUiConfig(localeTag = "en")),
    ),
}

// 호스트가 문구 후보만 주고, 사용자가 편집기에서 고르고 꾸민다.
private val WATERMARK_SUGGESTED = WatermarkConfig(text = "© NauryLab", suggestions = listOf("© NauryLab", "@naurylab", "NauryLab Studio"))

// 호스트가 정한 반복 워터마크를 바꿀 수 없게 넣는다(예: 미리보기용 시안).
private val WATERMARK_LOCKED_CONFIG = WatermarkConfig(
    text = "SAMPLE · NauryLab",
    pattern = WatermarkPattern.TILE,
    opacity = 0.35,
    applyOnOpen = true,
    locked = true,
)
