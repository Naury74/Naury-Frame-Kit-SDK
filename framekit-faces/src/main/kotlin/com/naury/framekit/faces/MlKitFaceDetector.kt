package com.naury.framekit.faces

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import com.naury.framekit.android.result.EditorErrorCode
import com.naury.framekit.android.result.FrameKitException
import com.naury.framekit.image.face.DetectedFace
import com.naury.framekit.image.face.FaceDetector
import com.naury.framekit.image.isolation.IsolatedResult
import com.naury.framekit.image.isolation.IsolatedServiceClient
import com.naury.framekit.image.isolation.PixelFiles
import com.naury.framekit.image.isolation.ProcessCrashGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * 기기에서 동작하는 ML Kit 얼굴 감지 기반 [FaceDetector]다. 모델이 앱에 들어 있어 내려받지 않고, Google Play 서비스나
 * 인터넷 없이도 동작한다. 사진을 서버로 보내지 않는다. 얼굴 상자만 찾고 누구인지는 알아보지 않는다.
 *
 * 찾기는 앱과 다른 프로세스(`:framekit_faces`)에서 돈다. 찾는 동안 그 프로세스가 죽으면 앱은 그대로 두고 `UNKNOWN`으로
 * 실패한다. 연달아 두 번 죽으면 `UNSUPPORTED_OPERATION`으로 실패하며, 그 뒤로는 [isAvailable]이 `false`가 되어 편집기가
 * 얼굴 찾기를 숨긴다. 앱이나 OS가 업데이트되면 다시 시도한다.
 */
public class MlKitFaceDetector(context: Context) : FaceDetector {

    private val appContext = context.applicationContext
    private val client = IsolatedServiceClient(appContext, FaceDetectionService::class.java)
    private val guard = ProcessCrashGuard(appContext, CRASH_FEATURE)

    override val isAvailable: Boolean get() = !guard.isBlocked

    override suspend fun detect(image: Bitmap): List<DetectedFace> {
        if (!isAvailable) throw FrameKitException(EditorErrorCode.UNSUPPORTED_OPERATION, "Face detection is not supported on this device")
        val directory = File(appContext.cacheDir, WORK_DIRECTORY)
        val input = File(directory, "${UUID.randomUUID()}.in")
        try {
            withContext(Dispatchers.IO) {
                directory.mkdirs()
                PixelFiles.writePixels(image, input)
            }
            val request = Bundle().apply {
                putString(FaceDetectionContract.KEY_INPUT, input.absolutePath)
                putInt(FaceDetectionContract.KEY_WIDTH, image.width)
                putInt(FaceDetectionContract.KEY_HEIGHT, image.height)
            }
            val data = when (val result = client.call(request)) {
                is IsolatedResult.Success -> result.data.also { guard.recordSuccess() }
                IsolatedResult.Crashed -> if (guard.recordCrash()) {
                    throw FrameKitException(EditorErrorCode.UNSUPPORTED_OPERATION, "Face detection process stopped again; disabled on this device")
                } else {
                    throw FrameKitException(EditorErrorCode.UNKNOWN, "Face detection process stopped")
                }
                else -> throw FrameKitException(EditorErrorCode.UNKNOWN, "Face detection failed")
            }
            if (data.getInt(FaceDetectionContract.KEY_RESULT, FaceDetectionContract.RESULT_FAILED) != FaceDetectionContract.RESULT_OK) {
                throw FrameKitException(EditorErrorCode.UNKNOWN, "Face detection failed")
            }
            val boxes = data.getFloatArray(FaceDetectionContract.KEY_BOXES) ?: FloatArray(0)
            return (0 until boxes.size / 4).map { index ->
                DetectedFace(boxes[index * 4], boxes[index * 4 + 1], boxes[index * 4 + 2], boxes[index * 4 + 3])
            }
        } finally {
            // 취소돼도 임시 파일은 지운다.
            withContext(NonCancellable + Dispatchers.IO) { input.delete() }
        }
    }

    private companion object {
        const val WORK_DIRECTORY = "framekit_faces"
        const val CRASH_FEATURE = "faces"
    }
}
