package com.naury.framekit.ui.component

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.naury.framekit.ui.design.FrameKitTheme
import com.naury.kinetica.ui.KMaterialSnackbarHost
import com.naury.kinetica.ui.SurfaceStyle

/**
 * 편집기 테마 색·모서리를 따르는 안내 메시지. [state]의 `showSnackbar`로 띄우고, 실행 취소 같은 동작 버튼은 프라이머리 색으로 보인다.
 *
 * 창 맨 아래가 아니라 호출한 자리의 영역 안에 그린다. [modifier]는 메시지를 놓을 영역에 붙고, 메시지는 그 영역의 아래 가운데에 놓인다.
 * 영역 밖으로는 그리지 않으므로 아래 도구 패널을 덮지 않는다. 내비게이션 바 여백은 호출하는 쪽이 준다.
 */
@Composable
public fun FrameKitSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    val colors = FrameKitTheme.colors
    // 이전 안내 메시지와 같은 색을 쓴다.
    val surface = remember(colors) {
        SurfaceStyle.Solid(
            color = colors.raised,
            contentColor = colors.foreground,
            background = colors.background,
            contentMuted = colors.foregroundMuted,
            raised = colors.raised,
        )
    }
    KMaterialSnackbarHost(state, modifier, surface = surface, inline = true)
}
