package com.naury.framekit.video.frame

import android.content.Context
import android.graphics.Bitmap
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.android.source.SourceLocation
import com.naury.framekit.video.ResolvedClip
import com.naury.framekit.video.VideoRenderPlan
import java.io.File
import java.security.MessageDigest

/**
 * 정지 화면 클립이 보여 줄 원본 프레임 이미지를 앱 캐시 폴더에 만들어 둔다.
 *
 * 같은 원본·시각의 이미지는 한 번만 만들고 다시 쓴다. 이미지는 편집 전 프레임이며, 기하·색 편집은 미리보기와 저장이
 * 영상 클립과 같은 방식으로 적용한다. 캐시 폴더는 시스템이 비울 수 있으므로 [prepare]는 없는 파일을 다시 만든다.
 */
public class StillFrameStore(
    context: Context,
    private val directory: File = File(context.applicationContext.cacheDir, DIRECTORY),
) {
    private val appContext = context.applicationContext

    /**
     * [plan]의 정지 화면 클립마다 프레임 이미지를 [VideoRenderPlan.stillFrames]에 넣은 계획을 돌려준다. 디스크와 디코더를 쓰므로
     * 백그라운드 스레드에서 부른다.
     *
     * @throws FrameKitException 프레임을 읽지 못하면 `DECODE_FAILED`, 이미지를 쓰지 못하면 `OUTPUT_WRITE_FAILED`.
     */
    public fun prepare(plan: VideoRenderPlan): VideoRenderPlan {
        val stills = plan.clips.filter { it.clip.freezeFrame }
        if (stills.isEmpty()) return if (plan.stillFrames.isEmpty()) plan else plan.copy(stillFrames = emptyMap())
        val frames = stills.associate { resolved -> resolved.clip.id to SourceLocation.LocalFile(fileFor(resolved)) }
        return plan.copy(stillFrames = frames)
    }

    /** 만들어 둔 이미지를 모두 지운다. 편집을 끝낼 때 부른다. */
    public fun clear() {
        directory.listFiles()?.forEach { it.delete() }
    }

    private fun fileFor(resolved: ResolvedClip): File {
        val time = resolved.clip.sourceRange.startUs
        val size = resolved.source.metadata.uprightSize
        val file = File(directory, "${key(resolved.location, time, size.width, size.height)}.jpg")
        if (file.length() > 0) return file
        directory.mkdirs()
        val bitmap = SourceFrameReader.read(appContext, resolved.location, time, size)
        try {
            val partial = File(directory, "${file.name}.partial")
            runCatching {
                partial.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
                check(partial.renameTo(file))
            }.onFailure {
                partial.delete()
                throw FrameKitException(EditorErrorCode.OUTPUT_WRITE_FAILED, "Freeze frame write failed", it)
            }
        } finally {
            bitmap.recycle()
        }
        return file
    }

    private fun key(location: SourceLocation, timeUs: Long, width: Int, height: Int): String {
        val id = when (location) {
            is SourceLocation.Content -> location.uri.toString()
            is SourceLocation.LocalFile -> location.file.absolutePath
        }
        val digest = MessageDigest.getInstance("SHA-256").digest("$id|$timeUs|$width|$height".toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val DIRECTORY = "framekit-still-frames"
        const val JPEG_QUALITY = 95
    }
}
