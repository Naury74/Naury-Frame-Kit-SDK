package com.naury.framekit.faces

import android.os.Bundle
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.MlKit
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.naury.framekit.image.isolation.IsolatedWorkerService
import com.naury.framekit.image.isolation.PixelFiles
import java.io.File
import java.util.concurrent.ExecutionException

/**
 * ML Kit 얼굴 감지를 앱과 다른 프로세스(`:framekit_faces`)에서 돌리는 서비스.
 *
 * 모델의 네이티브 코드가 일부 기기·에뮬레이터에서 프로세스를 강제 종료시킬 수 있어(SIGILL) 앱 프로세스와 떼어 둔다.
 */
internal class FaceDetectionService : IsolatedWorkerService() {

    override fun onCreate() {
        super.onCreate()
        // ML Kit 초기화 provider는 앱의 기본 프로세스에서만 돈다. 이 프로세스에서는 직접 초기화한다.
        runCatching { MlKit.initialize(this) }
    }

    override fun handle(request: Bundle, progress: (Bundle) -> Unit): Bundle {
        val path = request.getString(FaceDetectionContract.KEY_INPUT) ?: return result(FaceDetectionContract.RESULT_FAILED)
        val width = request.getInt(FaceDetectionContract.KEY_WIDTH)
        val height = request.getInt(FaceDetectionContract.KEY_HEIGHT)
        if (width <= 0 || height <= 0) return result(FaceDetectionContract.RESULT_FAILED)
        // 단체 사진의 작은 얼굴도 가려야 하므로 정확도 우선으로, 짧은 변의 4% 크기 얼굴까지 찾는다.
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setMinFaceSize(MIN_FACE_SIZE)
            .build()
        val detector = FaceDetection.getClient(options)
        return try {
            val image = PixelFiles.readPixels(File(path), width, height)
            val faces = Tasks.await(detector.process(InputImage.fromBitmap(image, 0)))
            image.recycle()
            val boxes = FloatArray(faces.size * 4)
            faces.forEachIndexed { index, face ->
                val box = face.boundingBox
                boxes[index * 4] = box.left.toFloat()
                boxes[index * 4 + 1] = box.top.toFloat()
                boxes[index * 4 + 2] = box.right.toFloat()
                boxes[index * 4 + 3] = box.bottom.toFloat()
            }
            result(FaceDetectionContract.RESULT_OK).apply { putFloatArray(FaceDetectionContract.KEY_BOXES, boxes) }
        } catch (_: ExecutionException) {
            result(FaceDetectionContract.RESULT_FAILED)
        } catch (_: OutOfMemoryError) {
            result(FaceDetectionContract.RESULT_FAILED)
        } finally {
            detector.close()
        }
    }

    private fun result(code: Int) = Bundle().apply { putInt(FaceDetectionContract.KEY_RESULT, code) }

    private companion object {
        const val MIN_FACE_SIZE = 0.04f
    }
}

/** 앱 프로세스와 [FaceDetectionService] 사이에 주고받는 키와 값. */
internal object FaceDetectionContract {
    const val KEY_INPUT = "input"
    const val KEY_WIDTH = "width"
    const val KEY_HEIGHT = "height"

    /** 얼굴마다 left, top, right, bottom(px) 네 값. */
    const val KEY_BOXES = "boxes"

    const val KEY_RESULT = "result"
    const val RESULT_OK = 0
    const val RESULT_FAILED = 1
}
