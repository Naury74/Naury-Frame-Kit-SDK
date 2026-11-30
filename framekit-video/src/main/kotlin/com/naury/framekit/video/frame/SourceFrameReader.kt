package com.naury.framekit.video.frame

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import androidx.core.graphics.scale
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.android.source.SourceLocation
import com.naury.framekit.core.model.PixelSize

/** 원본 영상의 프레임 하나를 똑바로 선 방향, 원본 크기로 읽는다. 정지 화면과 프레임 사진이 같이 쓴다. */
internal object SourceFrameReader {

    /**
     * @param uprightSize 원본의 똑바로 선 크기. 결과는 정확히 이 크기다.
     * @throws FrameKitException 원본을 열거나 그 시각의 프레임을 읽지 못하면 `DECODE_FAILED`.
     */
    fun read(context: Context, location: SourceLocation, timeUs: Long, uprightSize: PixelSize): Bitmap {
        val retriever = MediaMetadataRetriever()
        try {
            when (location) {
                is SourceLocation.Content -> retriever.setDataSource(context, location.uri)
                is SourceLocation.LocalFile -> retriever.setDataSource(location.file.absolutePath)
            }
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val frame = retriever.getFrameAtTime(timeUs.coerceAtLeast(0), MediaMetadataRetriever.OPTION_CLOSEST)
                ?: throw FrameKitException(EditorErrorCode.DECODE_FAILED, "No frame at the time")
            return fit(upright(frame, uprightSize, rotation), uprightSize)
        } catch (error: FrameKitException) {
            throw error
        } catch (error: Exception) {
            throw FrameKitException(EditorErrorCode.DECODE_FAILED, "Frame read failed", error)
        } finally {
            runCatching { retriever.release() }
        }
    }

    // 기기에 따라 회전 메타데이터가 적용되지 않은 프레임이 오므로 가로·세로 방향이 다르면 직접 돌린다.
    private fun upright(frame: Bitmap, size: PixelSize, rotation: Int): Bitmap {
        val uprightLandscape = size.width > size.height
        if (rotation == 0 || (frame.width > frame.height) == uprightLandscape) return frame
        val rotated = Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
        if (rotated !== frame) frame.recycle()
        return rotated
    }

    // 자르기 비율 계산이 원본 크기를 기준으로 하므로 정확히 그 크기로 맞춘다.
    private fun fit(frame: Bitmap, size: PixelSize): Bitmap {
        if (frame.width == size.width && frame.height == size.height) return frame
        return frame.scale(size.width, size.height).also { if (it !== frame) frame.recycle() }
    }
}
