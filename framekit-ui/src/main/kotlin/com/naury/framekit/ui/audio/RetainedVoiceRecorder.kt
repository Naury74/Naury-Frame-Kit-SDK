package com.naury.framekit.ui.audio

import android.app.Application
import androidx.activity.compose.LocalActivity
import androidx.annotation.RestrictTo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewmodel.compose.viewModel

/** 화면이 다시 만들어져도(회전, 다크 모드 전환, 폴드 펼침) 이어지는 녹음기. 화면이 완전히 사라질 때 녹음을 버린다. */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
public class RetainedVoiceRecorder(application: Application) : AndroidViewModel(application) {
    public val recorder: VoiceRecorder = VoiceRecorder(application)

    override fun onCleared() {
        recorder.cancel()
    }
}

/**
 * [key]마다 하나씩 이어지는 녹음기. 이 Composable이 사라질 때 Activity가 다시 만들어지는 중이 아니면 녹음을 버려 마이크를 놓는다.
 */
@RestrictTo(RestrictTo.Scope.LIBRARY_GROUP)
@Composable
public fun rememberRetainedVoiceRecorder(key: String): VoiceRecorder {
    val recorder = viewModel<RetainedVoiceRecorder>(key = key).recorder
    val activity = LocalActivity.current
    DisposableEffect(recorder) {
        onDispose { if (activity?.isChangingConfigurations != true) recorder.cancel() }
    }
    return recorder
}
